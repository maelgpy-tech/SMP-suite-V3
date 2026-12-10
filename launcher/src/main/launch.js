'use strict';
/**
 * Construit la ligne de commande Java à partir du JSON de version (fusionné avec le profil Fabric).
 * Pur : ne lance rien, ne touche pas au disque (sauf `loadVersion`), donc testable.
 */
const fs = require('node:fs');
const path = require('node:path');
const { libraryKey, mavenPath, rulesAllow, currentOs, safeJoin } = require('./util');

/** Charge versions/<id>/<id>.json et résout `inheritsFrom` (profil Fabric → Minecraft vanilla). */
function loadVersion(root, id) {
  const read = (v) => JSON.parse(fs.readFileSync(safeJoin(root, 'versions', v, `${v}.json`), 'utf8'));
  const child = read(id);
  if (!child.inheritsFrom) return { ...child, jarId: id };
  const parent = loadVersion(root, child.inheritsFrom);
  return mergeVersions(parent, child);
}

function mergeVersions(parent, child) {
  const seen = new Set();
  const libraries = [];
  for (const lib of [...(child.libraries || []), ...(parent.libraries || [])]) {
    const key = libraryKey(lib.name);
    if (seen.has(key)) continue; // la version de l'enfant (Fabric) gagne
    seen.add(key);
    libraries.push(lib);
  }
  return {
    ...parent,
    ...child,
    libraries,
    mainClass: child.mainClass || parent.mainClass,
    arguments: {
      game: [...(parent.arguments?.game || []), ...(child.arguments?.game || [])],
      jvm: [...(parent.arguments?.jvm || []), ...(child.arguments?.jvm || [])],
    },
    jarId: parent.jarId || parent.id,
  };
}

/** Résout une liste d'arguments Mojang (chaînes + objets à règles) en chaînes. */
function flattenArgs(list, ctx) {
  const out = [];
  for (const a of list || []) {
    if (typeof a === 'string') { out.push(a); continue; }
    if (!rulesAllow(a.rules, ctx)) continue;
    out.push(...(Array.isArray(a.value) ? a.value : [a.value]));
  }
  return out;
}

function substitute(arg, vars) {
  return arg.replace(/\$\{(\w+)\}/g, (m, k) => (k in vars ? String(vars[k]) : m));
}

function classpathFor(json, root, os) {
  const ctx = { os, features: {} };
  const entries = [];
  for (const lib of json.libraries) {
    if (!rulesAllow(lib.rules, ctx)) continue;
    const rel = lib.downloads?.artifact?.path || (lib.url || !lib.downloads ? mavenPath(lib.name) : null);
    if (rel) entries.push(safeJoin(root, 'libraries', rel));
  }
  entries.push(safeJoin(root, 'versions', json.jarId, `${json.jarId}.jar`));
  return entries;
}

/**
 * @param {object} p
 * @param {object} p.version     JSON fusionné
 * @param {string} p.root        dossier du jeu partagé (versions/libraries/assets)
 * @param {string} p.gameDir     dossier de l'instance (saves, config, mods)
 * @param {string} p.nativesDir
 * @param {{name,uuid,accessToken,xuid}} p.session
 * @param {string} p.javaPath
 * @param {number} p.memoryMb
 * @param {string} [p.server]    "hote[:port]" : rejoint directement le serveur (si la version le gère)
 * @param {string} [p.extraJvmArgs]
 */
function buildLaunchPlan(p) {
  const os = p.os || currentOs();
  const server = (p.server || '').trim();
  const features = {
    has_quick_plays_support: Boolean(server),
    is_quick_play_multiplayer: Boolean(server),
    has_custom_resolution: false,
    is_demo_user: false,
  };
  const ctx = { os, features };
  const sep = os.name === 'windows' ? ';' : ':';
  const classpath = classpathFor(p.version, p.root, os).join(sep);

  const vars = {
    auth_player_name: p.session.name,
    auth_uuid: p.session.uuid,
    auth_access_token: p.session.accessToken,
    auth_xuid: p.session.xuid || '',
    clientid: '',
    user_type: 'msa',
    version_name: p.version.id,
    version_type: p.version.type || 'release',
    game_directory: p.gameDir,
    assets_root: path.join(p.root, 'assets'),
    assets_index_name: p.version.assetIndex.id,
    natives_directory: p.nativesDir,
    launcher_name: 'smp-launcher',
    launcher_version: '0.1.0',
    classpath,
    classpath_separator: sep,
    library_directory: path.join(p.root, 'libraries'),
    quickPlayMultiplayer: server,
  };

  const jvm = flattenArgs(p.version.arguments?.jvm, ctx).map((a) => substitute(a, vars));
  const game = flattenArgs(p.version.arguments?.game, ctx).map((a) => substitute(a, vars));

  // Anciens JSON (avant 1.13) : chaîne `minecraftArguments` et pas de classpath dans les arguments JVM.
  if (!p.version.arguments && p.version.minecraftArguments) {
    game.push(...p.version.minecraftArguments.split(' ').map((a) => substitute(a, vars)));
  }
  if (!jvm.includes(classpath)) jvm.push('-cp', classpath);

  const args = [
    `-Xmx${p.memoryMb}M`,
    `-Xms${Math.min(512, p.memoryMb)}M`,
    ...jvm,
    ...(p.extraJvmArgs ? p.extraJvmArgs.split(/\s+/).filter(Boolean) : []),
    p.version.mainClass,
    ...game,
  ];
  return { javaPath: p.javaPath, args, cwd: p.gameDir };
}

/** Pour les journaux : masque le jeton d'accès. */
function redact(args, token) {
  return args.map((a) => (token && a === token ? '***' : a));
}

module.exports = { loadVersion, mergeVersions, flattenArgs, classpathFor, buildLaunchPlan, redact };
