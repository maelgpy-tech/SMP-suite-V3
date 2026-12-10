'use strict';
const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const { mavenPath, libraryKey, rulesAllow, safeJoin } = require('../src/main/util');
const zip = require('../src/main/zip');
const { downloadFile, downloadAll } = require('../src/main/download');
const { tmpDir, fakeFetch, makeZip, sha1 } = require('./helpers');

test('mavenPath et libraryKey', () => {
  assert.equal(mavenPath('net.fabricmc:fabric-loader:0.19.5'), 'net/fabricmc/fabric-loader/0.19.5/fabric-loader-0.19.5.jar');
  assert.equal(mavenPath('org.lwjgl:lwjgl:3.3.3:natives-windows'), 'org/lwjgl/lwjgl/3.3.3/lwjgl-3.3.3-natives-windows.jar');
  assert.equal(libraryKey('org.ow2.asm:asm:9.6'), 'org.ow2.asm:asm');
  assert.equal(libraryKey('org.lwjgl:lwjgl:3.3.3:natives-windows'), 'org.lwjgl:lwjgl:natives-windows');
});

test('règles Mojang : défaut refusé, dernière règle gagnante, os et features', () => {
  const win = { os: { name: 'windows', arch: 'x86_64', version: '10.0' }, features: {} };
  assert.equal(rulesAllow(undefined, win), true);
  assert.equal(rulesAllow([{ action: 'allow', os: { name: 'osx' } }], win), false);
  assert.equal(rulesAllow([{ action: 'allow' }, { action: 'disallow', os: { name: 'windows' } }], win), false);
  assert.equal(rulesAllow([{ action: 'allow', os: { name: 'windows', version: '^10\\.' } }], win), true);
  assert.equal(rulesAllow([{ action: 'allow', os: { name: 'windows', arch: 'x86' } }], win), false);
  const qp = { ...win, features: { has_quick_plays_support: true } };
  const rule = [{ action: 'allow', features: { has_quick_plays_support: true } }];
  assert.equal(rulesAllow(rule, qp), true);
  assert.equal(rulesAllow(rule, win), false);
});

test('safeJoin refuse de sortir du dossier', () => {
  const root = tmpDir();
  assert.ok(safeJoin(root, 'a', 'b').startsWith(root));
  assert.throws(() => safeJoin(root, '..', 'evil'));
  assert.throws(() => safeJoin(root, 'a/../../evil'));
});

test('zip : extrait stored et deflate, filtre, à plat', () => {
  const dir = tmpDir();
  const file = path.join(dir, 'natives.jar');
  fs.writeFileSync(file, makeZip([
    { name: 'windows/x64/org/lwjgl/lwjgl.dll', data: Buffer.from('DLL-A'), deflate: true },
    { name: 'META-INF/MANIFEST.MF', data: Buffer.from('m') },
    { name: 'glfw.dll', data: Buffer.from('DLL-B') },
  ]));
  const out = path.join(dir, 'out');
  const written = zip.extract(file, out, { flat: true, filter: (n) => n.endsWith('.dll') });
  assert.equal(written.length, 2);
  assert.equal(fs.readFileSync(path.join(out, 'lwjgl.dll'), 'utf8'), 'DLL-A');
  assert.equal(fs.readFileSync(path.join(out, 'glfw.dll'), 'utf8'), 'DLL-B');
});

test('zip : refuse un nom piégé « ../ » (zip slip)', () => {
  const dir = tmpDir();
  const file = path.join(dir, 'evil.jar');
  fs.writeFileSync(file, makeZip([{ name: '../../evil.dll', data: Buffer.from('x') }]));
  assert.throws(() => zip.extract(file, path.join(dir, 'out')), /refusé/);
  assert.equal(fs.existsSync(path.join(dir, 'evil.dll')), false);
});

test('download : vérifie le sha1, réessaie, ne retélécharge pas un fichier valide', async () => {
  const dir = tmpDir();
  const body = Buffer.from('contenu');
  let calls = 0;
  const f = fakeFetch({ 'https://x/a': () => { calls++; return { body }; } });
  const dest = path.join(dir, 'a.bin');
  assert.equal(await downloadFile('https://x/a', dest, { sha1: sha1(body), fetchImpl: f }), true);
  assert.equal(await downloadFile('https://x/a', dest, { sha1: sha1(body), fetchImpl: f }), false);
  assert.equal(calls, 1);

  const bad = fakeFetch({ 'https://x/b': { body: Buffer.from('corrompu') } });
  await assert.rejects(downloadFile('https://x/b', path.join(dir, 'b.bin'), { sha1: sha1(body), fetchImpl: bad, retries: 2 }), /Somme/);
  assert.equal(fs.existsSync(path.join(dir, 'b.bin')), false, 'aucun fichier corrompu laissé');
});

test('downloadAll : progression et concurrence bornée', async () => {
  const dir = tmpDir();
  const routes = {};
  const tasks = [];
  for (let i = 0; i < 20; i++) {
    routes[`https://x/${i}`] = { body: Buffer.from(String(i)) };
    tasks.push({ url: `https://x/${i}`, dest: path.join(dir, `${i}.bin`) });
  }
  const seen = [];
  await downloadAll(tasks, { concurrency: 4, fetchImpl: fakeFetch(routes), onProgress: (d, t) => seen.push([d, t]) });
  assert.equal(seen.length, 20);
  assert.deepEqual(seen.at(-1), [20, 20]);
});
