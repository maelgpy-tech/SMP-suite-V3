'use strict';
/**
 * Trouve un Java assez récent. Ordre : chemin choisi dans les réglages → runtimes du launcher officiel Minecraft
 * (déjà installés si tu as joué avec) → JAVA_HOME → PATH. On n'embarque ni ne télécharge de JVM ici.
 */
const fs = require('node:fs');
const path = require('node:path');
const { execFile } = require('node:child_process');

/** `java -version` écrit sur stderr : « openjdk version "25.0.1" … » ou « java version "1.8.0_391" ». */
function parseJavaMajor(text) {
  const m = /version "(\d+)(?:\.(\d+))?/.exec(text || '');
  if (!m) return null;
  return m[1] === '1' ? Number(m[2]) : Number(m[1]);
}

function probe(javaPath) {
  return new Promise((resolve) => {
    execFile(javaPath, ['-version'], { timeout: 8000, windowsHide: true }, (err, stdout, stderr) => {
      resolve(parseJavaMajor(`${stdout}\n${stderr}`));
    });
  });
}

function officialRuntimeCandidates(env = process.env) {
  const exe = process.platform === 'win32' ? 'javaw.exe' : 'java';
  const bases = [];
  if (env.LOCALAPPDATA) {
    bases.push(path.join(env.LOCALAPPDATA, 'Packages', 'Microsoft.4297127D64EC6_8wekyb3d8bbwe', 'LocalCache', 'Local', 'runtime'));
  }
  if (env.APPDATA) bases.push(path.join(env.APPDATA, '.minecraft', 'runtime'));
  const out = [];
  for (const base of bases) {
    let comps = [];
    try { comps = fs.readdirSync(base); } catch { continue; }
    for (const comp of comps) {
      for (const arch of safeReaddir(path.join(base, comp))) {
        for (const inner of safeReaddir(path.join(base, comp, arch))) {
          out.push(path.join(base, comp, arch, inner, 'bin', exe));
        }
      }
    }
  }
  return out;
}

function safeReaddir(dir) {
  try { return fs.readdirSync(dir); } catch { return []; }
}

/** @returns {{path, major}|null} */
async function findJava({ minMajor, preferred, env = process.env, probeImpl = probe }) {
  const candidates = [];
  if (preferred) candidates.push(preferred);
  candidates.push(...officialRuntimeCandidates(env));
  if (env.JAVA_HOME) candidates.push(path.join(env.JAVA_HOME, 'bin', process.platform === 'win32' ? 'java.exe' : 'java'));
  candidates.push(process.platform === 'win32' ? 'java.exe' : 'java');

  for (const c of candidates) {
    if (path.isAbsolute(c) && !fs.existsSync(c)) continue;
    const major = await probeImpl(c);
    if (major && major >= minMajor) return { path: c, major };
  }
  return null;
}

module.exports = { parseJavaMajor, findJava, officialRuntimeCandidates };
