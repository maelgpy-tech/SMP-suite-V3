'use strict';
/**
 * Processus principal Electron : fenêtre, IPC, et orchestration « se connecter → installer → lancer ».
 * La logique métier est dans les modules voisins (testés sous Node) ; ce fichier ne fait que les relier à l'interface.
 *
 * Sécurité : contextIsolation + sandbox, aucune intégration Node dans la page, CSP stricte, canaux IPC listés
 * dans preload.js, ouverture externe limitée aux domaines Microsoft, secrets chiffrés (safeStorage) et jamais renvoyés à la page.
 */
const { app, BrowserWindow, ipcMain, shell, safeStorage } = require('electron');
const { spawn } = require('node:child_process');
const fs = require('node:fs');
const path = require('node:path');

const auth = require('./auth');
const config = require('./config');
const installer = require('./installer');
const launch = require('./launch');
const { findJava } = require('./java');
const { Store } = require('./store');

let win = null;
let store = null;
let game = null;            // processus Minecraft en cours
let loginCancelled = false;
let busy = false;

const ROOT = () => path.join(app.getPath('appData'), 'SMPLauncher');
const GAME_DIR = () => path.join(ROOT(), 'instance');
const NATIVES_DIR = () => path.join(ROOT(), 'natives');
const bundledModsDir = () => (app.isPackaged ? path.join(process.resourcesPath, 'mods') : path.join(__dirname, '..', '..', 'resources', 'mods'));

const send = (channel, payload) => { if (win && !win.isDestroyed()) win.webContents.send(channel, payload); };
const log = (line) => send('log', String(line));

function createWindow() {
  win = new BrowserWindow({
    width: 1020, height: 720, minWidth: 860, minHeight: 600,
    backgroundColor: '#14161c', title: 'SMP Launcher', autoHideMenuBar: true,
    webPreferences: {
      preload: path.join(__dirname, 'preload.js'),
      contextIsolation: true, nodeIntegration: false, sandbox: true, webSecurity: true,
    },
  });
  win.removeMenu();
  win.loadFile(path.join(__dirname, '..', 'renderer', 'index.html'));
  // La page ne navigue jamais ailleurs et n'ouvre pas de fenêtres.
  win.webContents.on('will-navigate', (e) => e.preventDefault());
  win.webContents.setWindowOpenHandler(() => ({ action: 'deny' }));
}

function openExternalSafe(url) {
  try {
    const u = new URL(url);
    const ok = u.protocol === 'https:' && /(^|\.)(microsoft\.com|microsoftonline\.com|live\.com)$/.test(u.hostname);
    if (ok) shell.openExternal(url);
  } catch { /* URL invalide : on n'ouvre rien */ }
}

function publicState() {
  const account = store.getAccount();
  return {
    settings: store.getSettings(),
    account: account ? { name: account.name, uuid: account.uuid } : null,
    hasApiKey: store.hasSecret('apiKey'),
    config: config.readConfig(GAME_DIR()),
    modBundled: fs.existsSync(bundledModsDir()) && fs.readdirSync(bundledModsDir()).some((f) => /^smp-companion.*\.jar$/.test(f)),
    gameDir: GAME_DIR(),
    playing: Boolean(game),
  };
}

// ---------------------------------------------------------------------------------------------- compte

async function login() {
  const settings = store.getSettings();
  loginCancelled = false;
  const dev = await auth.startDeviceLogin({ clientId: settings.azureClientId });
  send('login-code', { userCode: dev.userCode, verificationUri: dev.verificationUri });
  openExternalSafe(dev.verificationUri);
  const ms = await auth.pollDeviceLogin({ clientId: settings.azureClientId, login: dev, isCancelled: () => loginCancelled });
  const session = await auth.minecraftFromMicrosoft({ msAccessToken: ms.accessToken });
  store.setAccount({ name: session.name, uuid: session.uuid, refreshToken: ms.refreshToken, session });
  send('login-code', null);
  return { name: session.name, uuid: session.uuid };
}

// ---------------------------------------------------------------------------------------------- jeu

async function play() {
  if (busy || game) throw new Error('Une partie ou une installation est déjà en cours.');
  busy = true;
  try {
    const settings = store.getSettings();
    const root = ROOT();
    const gameDir = GAME_DIR();
    fs.mkdirSync(gameDir, { recursive: true });
    const step = (label, done = 0, total = 0) => send('progress', { label, done, total });

    step('Connexion au compte…');
    const { session, refreshToken } = await auth.ensureSession({ clientId: settings.azureClientId, account: store.getAccount() });
    store.setAccount({ name: session.name, uuid: session.uuid, refreshToken, session });

    step('Minecraft ' + settings.mcVersion + '…');
    const vanilla = await installer.installVanillaMetadata({ root, mcVersion: settings.mcVersion });

    const needJava = vanilla.javaVersion?.majorVersion || 21;
    let javaExe = await findJava({ minMajor: needJava, preferred: settings.javaPath });
    if (!javaExe) {
      throw new Error(`Java ${needJava} ou plus récent est requis et introuvable. Installe-le (ex. Eclipse Temurin ${needJava}) `
        + 'ou indique son chemin dans Avancé.');
    }
    let javaPath = javaExe.path;
    if (/javaw\.exe$/i.test(javaPath) && fs.existsSync(javaPath.replace(/javaw\.exe$/i, 'java.exe'))) {
      javaPath = javaPath.replace(/javaw\.exe$/i, 'java.exe'); // java.exe pour récupérer la sortie du jeu
    }

    await installer.installLibraries({ json: vanilla, root, onProgress: (d, t) => step('Bibliothèques', d, t) });
    await installer.installAssets({ json: vanilla, root, onProgress: (d, t) => step('Ressources du jeu', d, t) });

    step('Fabric…');
    const fabric = await installer.installFabricProfile({ root, mcVersion: settings.mcVersion });
    const merged = launch.loadVersion(root, fabric.id);
    await installer.installLibraries({ json: merged, root, onProgress: (d, t) => step('Bibliothèques Fabric', d, t) });
    installer.extractNatives({ json: merged, root, nativesDir: NATIVES_DIR() });

    step('Mods…');
    try {
      await installer.installFabricApi({ gameDir, mcVersion: settings.mcVersion });
    } catch (e) {
      const hasApi = fs.existsSync(path.join(gameDir, 'mods')) && fs.readdirSync(path.join(gameDir, 'mods')).some((f) => /^fabric-api-/.test(f));
      if (!hasApi) throw new Error(`Fabric API introuvable pour ${settings.mcVersion} : ${e.message}`);
      log(`Fabric API : mise à jour impossible (${e.message}), version locale conservée.`);
    }
    if (!installer.installBundledMod({ gameDir, bundledDir: bundledModsDir() })) {
      log('⚠ Le mod SMP Companion n\'est pas fourni avec ce launcher : le jeu démarre sans IA ni radar.');
    }
    if (!fs.existsSync(config.configPath(gameDir))) config.writeConfig(gameDir, config.DEFAULTS);

    const cfg = config.readConfig(gameDir);
    const env = { ...process.env };
    const apiKey = store.getSecret('apiKey');
    if (apiKey) env[cfg.ai.apiKeyEnv] = apiKey;

    const plan = launch.buildLaunchPlan({
      version: merged, root, gameDir, nativesDir: NATIVES_DIR(), session, javaPath,
      memoryMb: settings.memoryMb, server: settings.server, extraJvmArgs: settings.extraJvmArgs,
    });
    log('Lancement : ' + [plan.javaPath, ...launch.redact(plan.args, session.accessToken)].join(' ').slice(0, 400) + '…');
    step('Lancement du jeu…');

    game = spawn(plan.javaPath, plan.args, { cwd: plan.cwd, env, windowsHide: true });
    const pipe = (s) => s.on('data', (d) => d.toString().split(/\r?\n/).filter(Boolean).forEach((l) => log(l)));
    pipe(game.stdout); pipe(game.stderr);
    game.on('exit', (code) => { game = null; send('game-state', { playing: false, code }); log(`Jeu fermé (code ${code}).`); });
    game.on('error', (e) => { game = null; send('game-state', { playing: false }); log('Erreur au lancement : ' + e.message); });
    send('game-state', { playing: true });
    step('En jeu');
    if (!settings.keepLauncherOpen && win) win.minimize();
  } finally {
    busy = false;
  }
}

// ---------------------------------------------------------------------------------------------- IPC

function handle(channel, fn) {
  ipcMain.handle(channel, async (_e, payload) => {
    try {
      return { ok: true, data: await fn(payload) };
    } catch (e) {
      return { ok: false, error: e.message || String(e) };
    }
  });
}

function registerIpc() {
  handle('state:get', () => publicState());
  handle('settings:save', (p) => { store.setSettings(p || {}); return publicState(); });
  handle('config:save', (p) => {
    const r = config.writeConfig(GAME_DIR(), p || {});
    if (!r.ok) throw new Error(r.errors.join('\n'));
    return publicState();
  });
  handle('apikey:set', (key) => { store.setSecret('apiKey', String(key || '').trim()); return publicState(); });
  handle('account:login', () => login());
  handle('account:cancel', () => { loginCancelled = true; });
  handle('account:logout', () => { store.clearAccount(); return publicState(); });
  handle('game:play', () => play());
  handle('game:stop', () => { if (game) game.kill(); });
  handle('java:detect', async () => {
    const j = await findJava({ minMajor: 21, preferred: store.getSettings().javaPath });
    return j ? `${j.path} (Java ${j.major})` : null;
  });
  handle('folder:open', () => { fs.mkdirSync(GAME_DIR(), { recursive: true }); return shell.openPath(GAME_DIR()); });
}

app.whenReady().then(() => {
  store = new Store(path.join(app.getPath('userData'), 'launcher.json'), {
    available: () => safeStorage.isEncryptionAvailable(),
    encrypt: (s) => safeStorage.encryptString(s).toString('base64'),
    decrypt: (s) => safeStorage.decryptString(Buffer.from(s, 'base64')),
  });
  registerIpc();
  createWindow();
});

app.on('window-all-closed', () => { if (game) game.kill(); app.quit(); });
