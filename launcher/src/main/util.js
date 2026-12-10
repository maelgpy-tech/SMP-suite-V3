'use strict';
const crypto = require('node:crypto');
const fs = require('node:fs');
const path = require('node:path');

/** « g:a:v[:classifier][@ext] » → chemin Maven « g/a/v/a-v[-classifier].ext ». */
function mavenPath(name) {
  const [coords, ext = 'jar'] = name.split('@');
  const [group, artifact, version, classifier] = coords.split(':');
  const file = `${artifact}-${version}${classifier ? '-' + classifier : ''}.${ext}`;
  return `${group.replace(/\./g, '/')}/${artifact}/${version}/${file}`;
}

/** « g:a:v:c » → « g:a:c » : sert à dédupliquer les versions d'une même bibliothèque. */
function libraryKey(name) {
  const [coords] = name.split('@');
  const [group, artifact, , classifier] = coords.split(':');
  return `${group}:${artifact}${classifier ? ':' + classifier : ''}`;
}

/**
 * Règles Mojang : sans règle → autorisé ; sinon la dernière règle qui correspond décide, et par défaut c'est refusé.
 * ctx = { os: {name, arch, version}, features: {…} }
 */
function rulesAllow(rules, ctx) {
  if (!rules || rules.length === 0) return true;
  let allowed = false;
  for (const rule of rules) {
    if (ruleMatches(rule, ctx)) allowed = rule.action === 'allow';
  }
  return allowed;
}

function ruleMatches(rule, ctx) {
  if (rule.os) {
    if (rule.os.name && rule.os.name !== ctx.os.name) return false;
    if (rule.os.arch && rule.os.arch !== ctx.os.arch) return false;
    if (rule.os.version && !new RegExp(rule.os.version).test(ctx.os.version || '')) return false;
  }
  if (rule.features) {
    for (const [feature, wanted] of Object.entries(rule.features)) {
      if (Boolean(ctx.features?.[feature]) !== wanted) return false;
    }
  }
  return true;
}

function currentOs() {
  const name = { win32: 'windows', darwin: 'osx', linux: 'linux' }[process.platform] || 'linux';
  return { name, arch: process.arch === 'ia32' ? 'x86' : 'x86_64', version: name === 'windows' ? '10.0' : '' };
}

function sha1OfFile(file) {
  return new Promise((resolve, reject) => {
    const h = crypto.createHash('sha1');
    fs.createReadStream(file).on('data', (d) => h.update(d)).on('end', () => resolve(h.digest('hex'))).on('error', reject);
  });
}

/** Un chemin construit à partir de données externes ne doit jamais sortir de sa racine (zip slip, noms piégés). */
function safeJoin(root, ...parts) {
  const full = path.resolve(root, ...parts);
  const base = path.resolve(root) + path.sep;
  if (!full.startsWith(base) && full !== path.resolve(root)) {
    throw new Error(`Chemin refusé (hors du dossier) : ${parts.join('/')}`);
  }
  return full;
}

/** Écriture atomique : le mod ne lit jamais un fichier à moitié écrit. */
function writeFileAtomic(file, data) {
  fs.mkdirSync(path.dirname(file), { recursive: true });
  const tmp = `${file}.${process.pid}.tmp`;
  fs.writeFileSync(tmp, data);
  fs.renameSync(tmp, file);
}

module.exports = { mavenPath, libraryKey, rulesAllow, currentOs, sha1OfFile, safeJoin, writeFileAtomic };
