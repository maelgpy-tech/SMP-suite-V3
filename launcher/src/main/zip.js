'use strict';
/**
 * Lecteur de zip minimal (jar/zip, méthodes « stored » et « deflate »), sans dépendance : sert à extraire les
 * bibliothèques natives (.dll) de LWJGL. Lit le répertoire central, donc fiable même avec des données en fin d'entrée.
 */
const fs = require('node:fs');
const path = require('node:path');
const zlib = require('node:zlib');
const { safeJoin } = require('./util');

function readEntries(buf) {
  // Fin du répertoire central (EOCD) : signature 0x06054b50, dans les 65 557 derniers octets.
  let eocd = -1;
  for (let i = buf.length - 22; i >= Math.max(0, buf.length - 65557); i--) {
    if (buf.readUInt32LE(i) === 0x06054b50) { eocd = i; break; }
  }
  if (eocd < 0) throw new Error('Archive zip invalide (fin de répertoire introuvable).');
  const count = buf.readUInt16LE(eocd + 10);
  let p = buf.readUInt32LE(eocd + 16);
  const entries = [];
  for (let n = 0; n < count; n++) {
    if (buf.readUInt32LE(p) !== 0x02014b50) throw new Error('Archive zip invalide (entrée corrompue).');
    const method = buf.readUInt16LE(p + 10);
    const compSize = buf.readUInt32LE(p + 20);
    const nameLen = buf.readUInt16LE(p + 28);
    const extraLen = buf.readUInt16LE(p + 30);
    const commentLen = buf.readUInt16LE(p + 32);
    const localOffset = buf.readUInt32LE(p + 42);
    const name = buf.toString('utf8', p + 46, p + 46 + nameLen);
    entries.push({ name, method, compSize, localOffset });
    p += 46 + nameLen + extraLen + commentLen;
  }
  return entries;
}

function readData(buf, entry) {
  const p = entry.localOffset;
  if (buf.readUInt32LE(p) !== 0x04034b50) throw new Error('Archive zip invalide (en-tête local).');
  const start = p + 30 + buf.readUInt16LE(p + 26) + buf.readUInt16LE(p + 28);
  const raw = buf.subarray(start, start + entry.compSize);
  if (entry.method === 0) return raw;
  if (entry.method === 8) return zlib.inflateRawSync(raw);
  throw new Error(`Méthode de compression zip non gérée : ${entry.method}`);
}

/**
 * Extrait les entrées dont le nom passe `filter(name)` dans `destDir` (à plat si `flat`).
 * @returns {string[]} chemins écrits
 */
function extract(zipFile, destDir, { filter = () => true, flat = false } = {}) {
  const buf = fs.readFileSync(zipFile);
  const written = [];
  for (const e of readEntries(buf)) {
    if (e.name.endsWith('/') || !filter(e.name)) continue;
    const rel = flat ? path.basename(e.name) : e.name;
    const target = safeJoin(destDir, rel); // refuse « ../ »
    fs.mkdirSync(path.dirname(target), { recursive: true });
    fs.writeFileSync(target, readData(buf, e));
    written.push(target);
  }
  return written;
}

module.exports = { readEntries, extract };
