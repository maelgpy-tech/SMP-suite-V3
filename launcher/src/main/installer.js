'use strict';
/**
 * Installe dans `root` (le dossier du jeu) : version Minecraft vanilla, profil Fabric, Fabric API, et notre mod.
 * Les URLs viennent des services officiels (Mojang piston-meta, Fabric meta, Modrinth). Tout est vérifié par sha1
 * quand l'API le fournit, et rien ne s'écrit hors de `root`.
 */
const fs = require('node:fs');
const path = require('node:path');
const { fetchJson, downloadFile, downloadAll } = require('./download');
const { mavenPath, rulesAllow, currentOs, safeJoin, writeFileAtomic } = require('./util');
const zip = require('./zip');

const MANIFEST_URL = 'https://piston-meta.mojang.com/mc/game/version_manifest_v2.json';
const FABRIC_META = 'https://meta.fabricmc.net/v2';
const ASSET_BASE = 'https://resources.download.minecraft.net';
const MODRINTH = 'https://api.modrinth.com/v2';

const featuresForInstall = {};

function versionDir(root, id) {
  return safeJoin(root, 'versions', id);
}

/** Télécharge le JSON de version vanilla + le client.jar. @returns {json} */
async function installVanillaMetadata({ root, mcVersion, fetchImpl = fetch }) {
  const manifest = await fetchJson(MANIFEST_URL, fetchImpl);
  const entry = manifest.versions.find((v) => v.id === mcVersion);
  if (!entry) throw new Error(`Minecraft ${mcVersion} introuvable dans le manifeste Mojang.`);
  const dir = versionDir(root, mcVersion);
  const jsonPath = path.join(dir, `${mcVersion}.json`);
  await downloadFile(entry.url, jsonPath, { sha1: entry.sha1, fetchImpl });
  const json = JSON.parse(fs.readFileSync(jsonPath, 'utf8'));
  const client = json.downloads.client;
  await downloadFile(client.url, path.join(dir, `${mcVersion}.jar`), { sha1: client.sha1, size: client.size, fetchImpl });
  return json;
}

/** Bibliothèques applicables à cet OS, avec leur URL/sha1/chemin. */
function libraryTasks(json, root, os = currentOs()) {
  const ctx = { os, features: featuresForInstall };
  const tasks = [];
  for (const lib of json.libraries) {
    if (!rulesAllow(lib.rules, ctx)) continue;
    const a = lib.downloads?.artifact;
    if (a) {
      tasks.push({ url: a.url, dest: safeJoin(root, 'libraries', a.path), sha1: a.sha1, size: a.size });
    } else if (lib.url) { // format Fabric : dépôt Maven + coordonnées
      const rel = mavenPath(lib.name);
      tasks.push({ url: lib.url.replace(/\/?$/, '/') + rel, dest: safeJoin(root, 'libraries', rel), sha1: lib.sha1 });
    }
  }
  return tasks;
}

async function installLibraries({ json, root, onProgress, fetchImpl = fetch }) {
  await downloadAll(libraryTasks(json, root), { onProgress, fetchImpl });
}

/** Index des assets + objets (sons, langues…). */
async function installAssets({ json, root, onProgress, fetchImpl = fetch }) {
  const idx = json.assetIndex;
  const indexPath = safeJoin(root, 'assets', 'indexes', `${idx.id}.json`);
  await downloadFile(idx.url, indexPath, { sha1: idx.sha1, size: idx.size, fetchImpl });
  const index = JSON.parse(fs.readFileSync(indexPath, 'utf8'));
  const tasks = Object.values(index.objects).map((o) => ({
    url: `${ASSET_BASE}/${o.hash.slice(0, 2)}/${o.hash}`,
    dest: safeJoin(root, 'assets', 'objects', o.hash.slice(0, 2), o.hash),
    size: o.size, // taille seulement : des dizaines de milliers de fichiers, un sha1 chacun serait trop lent à revérifier
  }));
  await downloadAll(tasks, { concurrency: 16, onProgress, fetchImpl });
}

/** Extrait les natives (LWJGL…) des bibliothèques « natives-<os> » dans `nativesDir`. */
function extractNatives({ json, root, nativesDir, os = currentOs() }) {
  fs.rmSync(nativesDir, { recursive: true, force: true });
  fs.mkdirSync(nativesDir, { recursive: true });
  const ctx = { os, features: featuresForInstall };
  const ext = { windows: '.dll', linux: '.so', osx: '.dylib' }[os.name];
  for (const lib of json.libraries) {
    if (!rulesAllow(lib.rules, ctx)) continue;
    const a = lib.downloads?.artifact;
    const isNative = /:natives-/.test(lib.name) || lib.natives;
    if (!a || !isNative) continue;
    const jar = safeJoin(root, 'libraries', a.path);
    if (fs.existsSync(jar)) {
      zip.extract(jar, nativesDir, { flat: true, filter: (n) => n.endsWith(ext) && !n.startsWith('META-INF/') });
    }
  }
}

/** Profil Fabric (JSON « inheritsFrom ») pour ce couple Minecraft/loader. @returns {id} */
async function installFabricProfile({ root, mcVersion, fetchImpl = fetch }) {
  const loaders = await fetchJson(`${FABRIC_META}/versions/loader/${encodeURIComponent(mcVersion)}`, fetchImpl);
  const best = loaders.find((l) => l.loader?.stable) || loaders[0];
  if (!best) throw new Error(`Fabric ne propose pas encore de loader pour Minecraft ${mcVersion}.`);
  const loaderVersion = best.loader.version;
  const profile = await fetchJson(
    `${FABRIC_META}/versions/loader/${encodeURIComponent(mcVersion)}/${encodeURIComponent(loaderVersion)}/profile/json`, fetchImpl);
  const id = profile.id || `fabric-loader-${loaderVersion}-${mcVersion}`;
  writeFileAtomic(path.join(versionDir(root, id), `${id}.json`), JSON.stringify(profile, null, 2));
  return { id, loaderVersion };
}

/** Dernière Fabric API compatible, via Modrinth. Remplace l'ancienne version gérée par le launcher. */
async function installFabricApi({ gameDir, mcVersion, fetchImpl = fetch }) {
  const q = `game_versions=${encodeURIComponent(JSON.stringify([mcVersion]))}&loaders=${encodeURIComponent('["fabric"]')}`;
  const versions = await fetchJson(`${MODRINTH}/project/fabric-api/version?${q}`, fetchImpl);
  const v = versions[0];
  if (!v) throw new Error(`Aucune Fabric API publiée pour Minecraft ${mcVersion}.`);
  const file = v.files.find((f) => f.primary) || v.files[0];
  const modsDir = path.join(gameDir, 'mods');
  const name = file.filename; // pas de basename() : un nom contenant « / » ou « .. » est refusé, pas « corrigé »
  if (!/^[\w.+\-]+\.jar$/.test(name) || name.includes('..')) throw new Error(`Nom de fichier inattendu : ${name}`);
  fs.mkdirSync(modsDir, { recursive: true });
  for (const old of fs.readdirSync(modsDir)) {
    if (/^fabric-api-.*\.jar$/.test(old) && old !== name) fs.rmSync(path.join(modsDir, old), { force: true });
  }
  await downloadFile(file.url, path.join(modsDir, name), { sha1: file.hashes?.sha1, size: file.size, fetchImpl });
  return name;
}

/** Copie le jar du mod fourni avec le launcher. @returns {boolean} false si le jar est absent. */
function installBundledMod({ gameDir, bundledDir }) {
  if (!bundledDir || !fs.existsSync(bundledDir)) return false;
  const jars = fs.readdirSync(bundledDir).filter((f) => /^smp-companion.*\.jar$/.test(f) && !/-sources\.jar$/.test(f));
  if (jars.length === 0) return false;
  const modsDir = path.join(gameDir, 'mods');
  fs.mkdirSync(modsDir, { recursive: true });
  for (const old of fs.readdirSync(modsDir)) {
    if (/^smp-companion.*\.jar$/.test(old)) fs.rmSync(path.join(modsDir, old), { force: true });
  }
  fs.copyFileSync(path.join(bundledDir, jars[0]), path.join(modsDir, jars[0]));
  return true;
}

module.exports = {
  installVanillaMetadata, libraryTasks, installLibraries, installAssets, extractNatives,
  installFabricProfile, installFabricApi, installBundledMod,
};
