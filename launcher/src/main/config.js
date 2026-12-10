'use strict';
/**
 * Configuration PARTAGÉE avec le mod : <instance>/config/smpcompanion.json.
 * Le mod la relit toutes les 2 s ; l'écriture est donc atomique. La clé API n'y figure JAMAIS.
 */
const fs = require('node:fs');
const path = require('node:path');
const { writeFileAtomic } = require('./util');

const DEFAULTS = JSON.parse(fs.readFileSync(path.join(__dirname, 'defaultConfig.json'), 'utf8'));

function isPlainObject(v) {
  return v !== null && typeof v === 'object' && !Array.isArray(v);
}

/** Fusionne `over` sur `base` ; seules les clés connues de `base` sont conservées (pas de champ parasite). */
function mergeKnown(base, over) {
  const out = {};
  for (const [k, def] of Object.entries(base)) {
    const v = over?.[k];
    if (isPlainObject(def)) out[k] = mergeKnown(def, isPlainObject(v) ? v : {});
    else if (v === undefined || v === null) out[k] = structuredClone(def);
    else if (Array.isArray(def)) out[k] = Array.isArray(v) ? v.map(String) : structuredClone(def);
    else if (typeof def === 'number') out[k] = Number.isFinite(Number(v)) ? Number(v) : def;
    else if (typeof def === 'boolean') out[k] = Boolean(v);
    else out[k] = String(v);
  }
  return out;
}

const clamp = (n, lo, hi) => Math.max(lo, Math.min(hi, n));

/** Compile une regex en vérifiant les groupes nommés. Syntaxe JS ≈ syntaxe Java pour ce qu'on utilise ici. */
function regexIssue(src, needsGroups) {
  try {
    new RegExp(src);
  } catch (e) {
    return `Regex invalide « ${src} » : ${e.message}`;
  }
  if (needsGroups && (!src.includes('(?<sender>') || !src.includes('(?<message>'))) {
    return `Il faut les groupes (?<sender>…) et (?<message>…) : ${src}`;
  }
  if (needsGroups && !(src.startsWith('^') && src.endsWith('$'))) {
    return `Ancre la regex avec ^ et $ (sinon un joueur peut falsifier un MP) : ${src}`;
  }
  return null;
}

/**
 * Normalise une config venue de l'interface. @returns {{config, errors}}
 * Les bornes reprennent celles du mod (ConfigManager.sanitize) : on n'écrit jamais une valeur que le mod corrigerait.
 */
function normalize(input) {
  const c = mergeKnown(DEFAULTS, input);
  c.version = 1;
  c.ai.temperature = clamp(c.ai.temperature, 0, 2);
  c.ai.maxTokens = clamp(Math.round(c.ai.maxTokens), 16, 2000);
  c.ai.timeoutSeconds = clamp(Math.round(c.ai.timeoutSeconds), 3, 120);
  c.persona.maxReplyChars = clamp(Math.round(c.persona.maxReplyChars), 20, 240);
  c.triggers.randomReplyChance = clamp(c.triggers.randomReplyChance, 0, 1);
  c.triggers.maxRepliesPerMinute = Math.max(0, Math.round(c.triggers.maxRepliesPerMinute));
  c.triggers.cooldownSecondsPerPlayer = Math.max(0, Math.round(c.triggers.cooldownSecondsPerPlayer));
  c.triggers.reactionDelayMinMs = Math.max(0, Math.round(c.triggers.reactionDelayMinMs));
  c.triggers.reactionDelayMaxMs = Math.max(c.triggers.reactionDelayMinMs, Math.round(c.triggers.reactionDelayMaxMs));
  c.memory.maxMessages = clamp(Math.round(c.memory.maxMessages), 0, 100);
  c.radar.maxEntries = clamp(Math.round(c.radar.maxEntries), 1, 20);
  c.radar.alertRadius = Math.max(4, c.radar.alertRadius);
  c.radar.mode = c.radar.mode === 'full' ? 'full' : 'fair_play';
  c.nav.maxFallBlocks = clamp(Math.round(c.nav.maxFallBlocks), 0, 3);
  c.nav.maxSearchMs = clamp(Math.round(c.nav.maxSearchMs), 100, 10000);
  c.nav.turnSpeedDegPerTick = clamp(c.nav.turnSpeedDegPerTick, 5, 90);
  c.nav.followDistance = Math.max(1.5, c.nav.followDistance);
  if (!['openai_compatible', 'anthropic'].includes(c.ai.provider)) c.ai.provider = 'openai_compatible';
  if (!/^[A-Za-z_][A-Za-z0-9_]*$/.test(c.ai.apiKeyEnv)) c.ai.apiKeyEnv = 'SMP_AI_API_KEY';
  c.ai.apiKeyFile = ''; // le launcher passe la clé par variable d'environnement, jamais par fichier

  const errors = [];
  for (const [list, groups] of [['privateIncoming', true], ['publicChat', true], ['ignore', false]]) {
    c.chatPatterns[list] = c.chatPatterns[list].map((s) => s.trim()).filter(Boolean);
    for (const src of c.chatPatterns[list]) {
      const issue = regexIssue(src, groups);
      if (issue) errors.push(issue);
    }
  }
  if (!/\{player\}/.test(c.chatPatterns.sendPrivateCommand) || !/\{text\}/.test(c.chatPatterns.sendPrivateCommand)) {
    errors.push('La commande MP doit contenir {player} et {text} (ex. « msg {player} {text} »).');
  }
  if (!c.ai.baseUrl.startsWith('https://') && !/^http:\/\/(localhost|127\.0\.0\.1)(:\d+)?(\/|$)/.test(c.ai.baseUrl)) {
    errors.push("L'URL de l'API doit être en https:// (http:// n'est accepté que pour localhost, ex. Ollama).");
  }
  return { config: c, errors };
}

function configPath(gameDir) {
  return path.join(gameDir, 'config', 'smpcompanion.json');
}

function readConfig(gameDir) {
  try {
    return normalize(JSON.parse(fs.readFileSync(configPath(gameDir), 'utf8'))).config;
  } catch {
    return structuredClone(DEFAULTS);
  }
}

/** @returns {{ok, errors, config}} ; n'écrit rien si des erreurs bloquantes existent. */
function writeConfig(gameDir, input) {
  const { config, errors } = normalize(input);
  if (errors.length) return { ok: false, errors, config };
  writeFileAtomic(configPath(gameDir), JSON.stringify(config, null, 2) + '\n');
  return { ok: true, errors: [], config };
}

module.exports = { DEFAULTS, normalize, readConfig, writeConfig, configPath, regexIssue };
