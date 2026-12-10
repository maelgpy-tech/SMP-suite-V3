'use strict';
const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const config = require('../src/main/config');
const { Store } = require('../src/main/store');
const { parseJavaMajor, findJava } = require('../src/main/java');
const { tmpDir } = require('./helpers');

test('la config par défaut du launcher = celle du mod (même fichier)', () => {
  const modDefault = path.join(__dirname, '..', '..', 'mod', 'src', 'main', 'resources', 'smpcompanion.default.json');
  if (!fs.existsSync(modDefault)) return; // launcher testé seul
  assert.deepEqual(config.DEFAULTS, JSON.parse(fs.readFileSync(modDefault, 'utf8')));
});

test('normalize : bornes, types, champs parasites supprimés, clé API jamais écrite', () => {
  const { config: c, errors } = config.normalize({
    ai: { temperature: 99, maxTokens: '5', apiKey: 'sk-SECRET', apiKeyFile: 'C:\\k.txt', provider: 'nimporte' },
    persona: { maxReplyChars: 5000 },
    triggers: { randomReplyChance: 3, reactionDelayMinMs: 5000, reactionDelayMaxMs: 10 },
    radar: { mode: 'tricheur', maxEntries: 0 },
    nav: { maxFallBlocks: 20, turnSpeedDegPerTick: 1000 },
    inconnu: { x: 1 },
  });
  assert.deepEqual(errors, []);
  assert.equal(c.ai.temperature, 2);
  assert.equal(c.ai.maxTokens, 16);
  assert.equal(c.ai.provider, 'openai_compatible');
  assert.equal(c.ai.apiKeyFile, '');
  assert.equal(c.persona.maxReplyChars, 240);
  assert.equal(c.triggers.randomReplyChance, 1);
  assert.equal(c.triggers.reactionDelayMaxMs, 5000);
  assert.equal(c.radar.mode, 'fair_play');
  assert.equal(c.radar.maxEntries, 1);
  assert.equal(c.nav.maxFallBlocks, 3);
  assert.equal(c.nav.turnSpeedDegPerTick, 90);
  assert.ok(!('inconnu' in c));
  assert.ok(!JSON.stringify(c).includes('sk-SECRET'));
});

test('regex : invalide, sans groupes, non ancrée → erreurs bloquantes', () => {
  assert.match(config.regexIssue('(', false), /invalide/);
  assert.match(config.regexIssue('^(?<sender>\\w+) (.+)$', true), /groupes/);
  assert.match(config.regexIssue('(?<sender>\\w+) (?<message>.+)', true), /Ancre/);
  assert.equal(config.regexIssue('^(?<sender>\\w+) > (?<message>.+)$', true), null);
  const { errors } = config.normalize({ chatPatterns: { publicChat: ['(?<sender>a) (?<message>b)'], sendPrivateCommand: 'msg x' }, ai: { baseUrl: 'http://evil.example' } });
  assert.equal(errors.length, 3);
});

test('http:// accepté uniquement pour localhost (Ollama, LM Studio)', () => {
  assert.deepEqual(config.normalize({ ai: { baseUrl: 'http://localhost:11434/v1' } }).errors, []);
  assert.equal(config.normalize({ ai: { baseUrl: 'http://192.168.1.5/v1' } }).errors.length, 1);
});

test('writeConfig : atomique, relisible, et refuse d’écrire si invalide', () => {
  const gameDir = tmpDir();
  const bad = config.writeConfig(gameDir, { chatPatterns: { publicChat: ['('] } });
  assert.equal(bad.ok, false);
  assert.equal(fs.existsSync(config.configPath(gameDir)), false);

  const ok = config.writeConfig(gameDir, { persona: { botName: 'Jarvis' }, ai: { model: 'gpt-4o' } });
  assert.equal(ok.ok, true);
  const back = config.readConfig(gameDir);
  assert.equal(back.persona.botName, 'Jarvis');
  assert.equal(back.ai.model, 'gpt-4o');
  assert.deepEqual(fs.readdirSync(path.dirname(config.configPath(gameDir))), ['smpcompanion.json'], 'pas de fichier temporaire restant');
});

test('store : secrets chiffrés sur disque, jamais en clair', () => {
  const dir = tmpDir();
  const crypto = { available: () => true, encrypt: (s) => 'ENC:' + Buffer.from(s).toString('base64'), decrypt: (s) => Buffer.from(s.slice(4), 'base64').toString() };
  const file = path.join(dir, 'launcher.json');
  const s = new Store(file, crypto);
  s.setSecret('apiKey', 'sk-TRES-SECRET');
  s.setAccount({ name: 'Alex', uuid: 'u', refreshToken: 'REFRESH-XYZ', session: { accessToken: 'MC-TOKEN', expiresAt: 1 } });
  const raw = fs.readFileSync(file, 'utf8');
  for (const secret of ['sk-TRES-SECRET', 'REFRESH-XYZ', 'MC-TOKEN']) assert.ok(!raw.includes(secret), `${secret} en clair`);
  const s2 = new Store(file, crypto);
  assert.equal(s2.getSecret('apiKey'), 'sk-TRES-SECRET');
  assert.equal(s2.getAccount().refreshToken, 'REFRESH-XYZ');
  assert.equal(s2.getAccount().session.accessToken, 'MC-TOKEN');
  s2.clearAccount();
  assert.equal(s2.getAccount(), null);
});

test('store : refuse d’enregistrer un secret si le chiffrement est indisponible', () => {
  const s = new Store(path.join(tmpDir(), 'l.json'), { available: () => false, encrypt: () => '', decrypt: () => '' });
  assert.throws(() => s.setSecret('apiKey', 'x'), /chiffrement/);
});

test('store : réglages bornés', () => {
  const s = new Store(path.join(tmpDir(), 'l.json'), { available: () => true, encrypt: (x) => x, decrypt: (x) => x });
  assert.equal(s.setSettings({ memoryMb: 10 }).memoryMb, 1024);
  assert.equal(s.setSettings({ mcVersion: '../../x' }).mcVersion, '26.3');
});

test('java : lecture de version et recherche', async () => {
  assert.equal(parseJavaMajor('openjdk version "25.0.1" 2026-01-20'), 25);
  assert.equal(parseJavaMajor('java version "1.8.0_391"'), 8);
  assert.equal(parseJavaMajor('rien'), null);
  const found = await findJava({ minMajor: 25, preferred: '', env: {}, probeImpl: async (p) => (p === 'java.exe' || p === 'java' ? 25 : null) });
  assert.equal(found.major, 25);
  const none = await findJava({ minMajor: 25, env: {}, probeImpl: async () => 21 });
  assert.equal(none, null);
});
