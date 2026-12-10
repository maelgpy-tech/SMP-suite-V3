'use strict';
const fs = require('node:fs');
const path = require('node:path');
const { sha1OfFile } = require('./util');

const UA = 'SMP-Launcher/0.1 (private SMP launcher)';

async function fetchJson(url, fetchImpl = fetch) {
  const res = await fetchImpl(url, { headers: { 'User-Agent': UA, Accept: 'application/json' } });
  if (!res.ok) throw new Error(`HTTP ${res.status} pour ${url}`);
  return res.json();
}

/** Déjà là et conforme ? (sha1 si connu, sinon taille si connue, sinon simple présence) */
async function isValid(dest, { sha1, size }) {
  if (!fs.existsSync(dest)) return false;
  if (sha1) return (await sha1OfFile(dest)) === sha1;
  if (size) return fs.statSync(dest).size === size;
  return true;
}

/** Télécharge vers un fichier temporaire puis renomme : jamais de fichier à moitié écrit. Vérifie le sha1. */
async function downloadFile(url, dest, { sha1, size, fetchImpl = fetch, retries = 3 } = {}) {
  if (await isValid(dest, { sha1, size })) return false;
  fs.mkdirSync(path.dirname(dest), { recursive: true });
  let lastErr;
  for (let attempt = 1; attempt <= retries; attempt++) {
    const tmp = `${dest}.${process.pid}.part`;
    try {
      const res = await fetchImpl(url, { headers: { 'User-Agent': UA } });
      if (!res.ok) throw new Error(`HTTP ${res.status} pour ${url}`);
      fs.writeFileSync(tmp, Buffer.from(await res.arrayBuffer()));
      if (sha1 && (await sha1OfFile(tmp)) !== sha1) throw new Error(`Somme de contrôle invalide : ${url}`);
      fs.renameSync(tmp, dest);
      return true;
    } catch (e) {
      lastErr = e;
      fs.rmSync(tmp, { force: true });
    }
  }
  throw lastErr;
}

/** Exécute les tâches avec une concurrence bornée ; `onProgress(done, total)`. */
async function downloadAll(tasks, { concurrency = 8, onProgress = () => {}, fetchImpl = fetch } = {}) {
  let next = 0;
  let done = 0;
  const total = tasks.length;
  async function worker() {
    while (next < total) {
      const t = tasks[next++];
      await downloadFile(t.url, t.dest, { sha1: t.sha1, size: t.size, fetchImpl });
      onProgress(++done, total);
    }
  }
  await Promise.all(Array.from({ length: Math.min(concurrency, total) }, worker));
}

module.exports = { fetchJson, downloadFile, downloadAll, UA };
