'use strict';
const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const launch = require('../src/main/launch');
const installer = require('../src/main/installer');
const { tmpDir, fakeFetch, makeZip, sha1 } = require('./helpers');

const WIN = { name: 'windows', arch: 'x86_64', version: '10.0' };

const vanilla = {
  id: '26.3', type: 'release', mainClass: 'net.minecraft.client.main.Main',
  assetIndex: { id: '30', url: 'https://x/idx', sha1: 'aa', size: 1 },
  javaVersion: { majorVersion: 25 },
  downloads: { client: { url: 'https://x/client.jar', sha1: 'bb', size: 3 } },
  libraries: [
    { name: 'com.mojang:brigadier:1.3.10', downloads: { artifact: { path: 'com/mojang/brigadier/1.3.10/brigadier-1.3.10.jar', url: 'https://x/b.jar', sha1: 'c', size: 1 } } },
    { name: 'org.ow2.asm:asm:9.6', downloads: { artifact: { path: 'org/ow2/asm/asm/9.6/asm-9.6.jar', url: 'https://x/asm96.jar', sha1: 'd', size: 1 } } },
    { name: 'org.lwjgl:lwjgl:3.3.3:natives-windows', rules: [{ action: 'allow', os: { name: 'windows' } }],
      downloads: { artifact: { path: 'org/lwjgl/lwjgl/3.3.3/lwjgl-3.3.3-natives-windows.jar', url: 'https://x/n.jar', sha1: 'e', size: 1 } } },
    { name: 'org.lwjgl:lwjgl:3.3.3:natives-linux', rules: [{ action: 'allow', os: { name: 'linux' } }],
      downloads: { artifact: { path: 'org/lwjgl/lwjgl/3.3.3/lwjgl-3.3.3-natives-linux.jar', url: 'https://x/l.jar', sha1: 'f', size: 1 } } },
  ],
  arguments: {
    jvm: [
      { rules: [{ action: 'allow', os: { name: 'windows' } }], value: '-XX:HeapDumpPath=MojangTricksIntelDriversForPerformance_javaw.exe_minecraft.exe.heapdump' },
      '-Djava.library.path=${natives_directory}', '-cp', '${classpath}',
    ],
    game: [
      '--username', '${auth_player_name}', '--version', '${version_name}', '--gameDir', '${game_directory}',
      '--assetsDir', '${assets_root}', '--assetIndex', '${assets_index_name}', '--uuid', '${auth_uuid}',
      '--accessToken', '${auth_access_token}', '--userType', '${user_type}',
      { rules: [{ action: 'allow', features: { has_quick_plays_support: true } }], value: ['--quickPlayMultiplayer', '${quickPlayMultiplayer}'] },
      { rules: [{ action: 'allow', features: { has_custom_resolution: true } }], value: ['--width', '${resolution_width}'] },
    ],
  },
};

const fabric = {
  id: 'fabric-loader-0.19.5-26.3', inheritsFrom: '26.3', type: 'release',
  mainClass: 'net.fabricmc.loader.impl.launch.knot.KnotClient',
  arguments: { game: [], jvm: ['-DFabricMcEmu= net.minecraft.client.main.Main '] },
  libraries: [
    { name: 'net.fabricmc:fabric-loader:0.19.5', url: 'https://maven.fabricmc.net/' },
    { name: 'org.ow2.asm:asm:9.9', url: 'https://maven.fabricmc.net/' },
  ],
};

function setup() {
  const root = tmpDir();
  for (const j of [vanilla, fabric]) {
    fs.mkdirSync(path.join(root, 'versions', j.id), { recursive: true });
    fs.writeFileSync(path.join(root, 'versions', j.id, `${j.id}.json`), JSON.stringify(j));
  }
  return root;
}

test('fusion Fabric + vanilla : mainClass de Fabric, asm dédoublonné (version Fabric gagne), jar vanilla', () => {
  const root = setup();
  const v = launch.loadVersion(root, fabric.id);
  assert.equal(v.mainClass, 'net.fabricmc.loader.impl.launch.knot.KnotClient');
  assert.equal(v.jarId, '26.3');
  assert.equal(v.libraries.filter((l) => l.name.startsWith('org.ow2.asm:asm:')).length, 1);
  assert.equal(v.libraries.find((l) => l.name.startsWith('org.ow2.asm:asm:')).name, 'org.ow2.asm:asm:9.9');
  const cp = launch.classpathFor(v, root, WIN);
  assert.ok(cp.some((p) => p.endsWith(path.join('fabric-loader', '0.19.5', 'fabric-loader-0.19.5.jar'))));
  assert.ok(cp.at(-1).endsWith(path.join('versions', '26.3', '26.3.jar')));
  assert.ok(!cp.some((p) => p.includes('natives-linux')), 'natives Linux exclues sous Windows');
});

function plan(server) {
  const root = setup();
  const version = launch.loadVersion(root, fabric.id);
  return launch.buildLaunchPlan({
    version, root, gameDir: path.join(root, 'instance'), nativesDir: path.join(root, 'natives'),
    session: { name: 'Alex', uuid: 'abc', accessToken: 'SECRET-TOKEN', xuid: '1' },
    javaPath: 'java', memoryMb: 4096, server, os: WIN,
  });
}

test('ligne de commande : mémoire, classpath, mainClass avant les arguments du jeu, placeholders remplacés', () => {
  const { args } = plan('');
  assert.equal(args[0], '-Xmx4096M');
  const mainIdx = args.indexOf('net.fabricmc.loader.impl.launch.knot.KnotClient');
  assert.ok(mainIdx > args.indexOf('-cp'), 'les options JVM précèdent la classe principale');
  assert.equal(args[args.indexOf('--username') + 1], 'Alex');
  assert.equal(args[args.indexOf('--version') + 1], 'fabric-loader-0.19.5-26.3');
  assert.ok(args.every((a) => !/\$\{\w+\}/.test(a)), 'aucun placeholder non résolu');
  assert.ok(args.includes('-XX:HeapDumpPath=MojangTricksIntelDriversForPerformance_javaw.exe_minecraft.exe.heapdump'));
  assert.ok(!args.includes('--quickPlayMultiplayer'));
  assert.ok(!args.includes('--width'));
});

test('connexion directe au serveur via quickPlayMultiplayer', () => {
  const { args } = plan('play.exemple.fr:25565');
  assert.equal(args[args.indexOf('--quickPlayMultiplayer') + 1], 'play.exemple.fr:25565');
});

test('le jeton n’apparaît pas dans les logs', () => {
  const { args } = plan('');
  assert.ok(args.includes('SECRET-TOKEN'));
  assert.ok(!launch.redact(args, 'SECRET-TOKEN').includes('SECRET-TOKEN'));
});

test('tâches de bibliothèques : URL officielles et dépôt Maven Fabric', () => {
  const root = setup();
  const v = launch.loadVersion(root, fabric.id);
  const tasks = installer.libraryTasks(v, root, WIN);
  const loader = tasks.find((t) => t.dest.endsWith('fabric-loader-0.19.5.jar'));
  assert.equal(loader.url, 'https://maven.fabricmc.net/net/fabricmc/fabric-loader/0.19.5/fabric-loader-0.19.5.jar');
  assert.ok(tasks.some((t) => t.url === 'https://x/n.jar'));
  assert.ok(!tasks.some((t) => t.url === 'https://x/l.jar'));
});

test('extraction des natives Windows', () => {
  const root = setup();
  const jar = path.join(root, 'libraries', 'org/lwjgl/lwjgl/3.3.3/lwjgl-3.3.3-natives-windows.jar');
  fs.mkdirSync(path.dirname(jar), { recursive: true });
  fs.writeFileSync(jar, makeZip([{ name: 'lwjgl.dll', data: Buffer.from('D'), deflate: true }, { name: 'META-INF/x.txt', data: Buffer.from('t') }]));
  const natives = path.join(root, 'natives');
  installer.extractNatives({ json: launch.loadVersion(root, fabric.id), root, nativesDir: natives, os: WIN });
  assert.deepEqual(fs.readdirSync(natives), ['lwjgl.dll']);
});

test('profil Fabric : choisit le loader stable et enregistre le JSON', async () => {
  const root = tmpDir();
  const f = fakeFetch({
    'https://meta.fabricmc.net/v2/versions/loader/26.3/0.19.5/profile/json': { json: fabric },
    'https://meta.fabricmc.net/v2/versions/loader/26.3': { json: [{ loader: { version: '0.20.0-beta', stable: false } }, { loader: { version: '0.19.5', stable: true } }] },
  });
  // l'URL la plus longue doit être testée avant son préfixe : fakeFetch prend la première clé qui « commence par »
  const routes = {};
  const log = [];
  const ff = async (url, init) => {
    log.push(url);
    return url.endsWith('/profile/json')
      ? f('https://meta.fabricmc.net/v2/versions/loader/26.3/0.19.5/profile/json', init)
      : f('https://meta.fabricmc.net/v2/versions/loader/26.3', init);
  };
  void routes;
  const r = await installer.installFabricProfile({ root, mcVersion: '26.3', fetchImpl: ff });
  assert.equal(r.loaderVersion, '0.19.5');
  assert.ok(fs.existsSync(path.join(root, 'versions', fabric.id, `${fabric.id}.json`)));
});

test('Fabric API : télécharge la dernière, supprime l’ancienne, refuse un nom suspect', async () => {
  const gameDir = tmpDir();
  fs.mkdirSync(path.join(gameDir, 'mods'));
  fs.writeFileSync(path.join(gameDir, 'mods', 'fabric-api-0.100.0+26.3.jar'), 'old');
  fs.writeFileSync(path.join(gameDir, 'mods', 'autre-mod.jar'), 'keep');
  const body = Buffer.from('JARDATA');
  const f = fakeFetch({
    'https://api.modrinth.com/v2/project/fabric-api/version': { json: [{ files: [{ primary: true, filename: 'fabric-api-0.156.1+26.3.jar', url: 'https://cdn/f.jar', size: body.length, hashes: { sha1: sha1(body) } }] }] },
    'https://cdn/f.jar': { body },
  });
  const name = await installer.installFabricApi({ gameDir, mcVersion: '26.3', fetchImpl: f });
  assert.equal(name, 'fabric-api-0.156.1+26.3.jar');
  assert.deepEqual(fs.readdirSync(path.join(gameDir, 'mods')).sort(), ['autre-mod.jar', 'fabric-api-0.156.1+26.3.jar']);

  const evil = fakeFetch({ 'https://api.modrinth.com/v2/project/fabric-api/version': { json: [{ files: [{ filename: '../../x.jar', url: 'https://cdn/x' }] }] } });
  await assert.rejects(installer.installFabricApi({ gameDir, mcVersion: '26.3', fetchImpl: evil }), /inattendu/);
});

test('mod fourni : copié, ancienne version remplacée, absent → false', () => {
  const gameDir = tmpDir();
  const bundled = tmpDir();
  assert.equal(installer.installBundledMod({ gameDir, bundledDir: bundled }), false);
  fs.writeFileSync(path.join(bundled, 'smp-companion-0.1.0.jar'), 'jar');
  fs.writeFileSync(path.join(bundled, 'smp-companion-0.1.0-sources.jar'), 'src');
  fs.mkdirSync(path.join(gameDir, 'mods'));
  fs.writeFileSync(path.join(gameDir, 'mods', 'smp-companion-0.0.9.jar'), 'old');
  assert.equal(installer.installBundledMod({ gameDir, bundledDir: bundled }), true);
  assert.deepEqual(fs.readdirSync(path.join(gameDir, 'mods')), ['smp-companion-0.1.0.jar']);
});
