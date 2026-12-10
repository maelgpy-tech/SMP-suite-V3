'use strict';
/**
 * Réglages du launcher + secrets (clé API, jeton de rafraîchissement Microsoft).
 * Les secrets sont chiffrés par le système (Electron safeStorage = DPAPI sous Windows) via `crypto` injecté ;
 * ils ne sont jamais écrits en clair et ne sont jamais renvoyés à l'interface.
 */
const fs = require('node:fs');
const path = require('node:path');
const { writeFileAtomic } = require('./util');

const DEFAULT_SETTINGS = {
  mcVersion: '26.3',
  server: '',            // ex. « play.mon-smp.fr:25565 » : rejoint directement
  memoryMb: 4096,
  javaPath: '',
  extraJvmArgs: '',
  azureClientId: '',     // identifiant de TON application Azure (voir README)
  keepLauncherOpen: true,
};

class Store {
  /** @param {{encrypt:(s:string)=>string, decrypt:(s:string)=>string, available:()=>boolean}} crypto */
  constructor(file, crypto) {
    this.file = file;
    this.crypto = crypto;
    this.data = { settings: {}, secrets: {}, account: null };
    try {
      this.data = { ...this.data, ...JSON.parse(fs.readFileSync(file, 'utf8')) };
    } catch { /* premier lancement ou fichier illisible : on repart de zéro */ }
  }

  save() {
    writeFileAtomic(this.file, JSON.stringify(this.data, null, 2));
  }

  getSettings() {
    return { ...DEFAULT_SETTINGS, ...this.data.settings };
  }

  setSettings(patch) {
    const s = { ...this.getSettings() };
    for (const k of Object.keys(DEFAULT_SETTINGS)) {
      if (patch[k] === undefined) continue;
      s[k] = typeof DEFAULT_SETTINGS[k] === 'number' ? Number(patch[k])
        : typeof DEFAULT_SETTINGS[k] === 'boolean' ? Boolean(patch[k]) : String(patch[k]).trim();
    }
    s.memoryMb = Math.max(1024, Math.min(32768, Math.round(s.memoryMb) || 4096));
    if (!/^[\w.\-]+$/.test(s.mcVersion)) s.mcVersion = DEFAULT_SETTINGS.mcVersion;
    this.data.settings = s;
    this.save();
    return s;
  }

  setSecret(name, value) {
    if (!value) { delete this.data.secrets[name]; this.save(); return; }
    if (!this.crypto.available()) throw new Error("Le chiffrement du système n'est pas disponible : secret non enregistré.");
    this.data.secrets[name] = this.crypto.encrypt(value);
    this.save();
  }

  getSecret(name) {
    const v = this.data.secrets[name];
    if (!v) return null;
    try { return this.crypto.decrypt(v); } catch { return null; }
  }

  hasSecret(name) {
    return Boolean(this.data.secrets[name]);
  }

  /** Compte : jeton de rafraîchissement chiffré, session Minecraft (courte durée) chiffrée aussi. */
  getAccount() {
    const a = this.data.account;
    if (!a) return null;
    const refreshToken = this.getSecret('msRefreshToken');
    let session = null;
    try { session = a.session ? JSON.parse(this.crypto.decrypt(a.session)) : null; } catch { /* session expirée/illisible */ }
    return { name: a.name, uuid: a.uuid, refreshToken, session };
  }

  setAccount({ name, uuid, refreshToken, session }) {
    this.setSecret('msRefreshToken', refreshToken);
    this.data.account = {
      name, uuid,
      session: session && this.crypto.available() ? this.crypto.encrypt(JSON.stringify(session)) : null,
    };
    this.save();
  }

  clearAccount() {
    this.data.account = null;
    delete this.data.secrets.msRefreshToken;
    this.save();
  }
}

module.exports = { Store, DEFAULT_SETTINGS };
