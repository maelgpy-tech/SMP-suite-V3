'use strict';
/* Interface : lit/écrit des champs repérés par data-cfg (config partagée avec le mod) et data-set (réglages du launcher). */
const $ = (sel, root = document) => root.querySelector(sel);
const $$ = (sel, root = document) => [...root.querySelectorAll(sel)];

const PRESETS = {
  openai: { 'ai.provider': 'openai_compatible', 'ai.baseUrl': 'https://api.openai.com/v1', 'ai.model': 'gpt-4o-mini', 'ai.maxTokensField': 'max_tokens' },
  anthropic: { 'ai.provider': 'anthropic', 'ai.baseUrl': 'https://api.anthropic.com', 'ai.model': 'claude-sonnet-5-5' },
  ollama: { 'ai.provider': 'openai_compatible', 'ai.baseUrl': 'http://localhost:11434/v1', 'ai.model': 'llama3.1', 'ai.maxTokensField': 'max_tokens' },
};

let state = null;

const get = (obj, path) => path.split('.').reduce((o, k) => (o == null ? undefined : o[k]), obj);
function set(obj, path, value) {
  const keys = path.split('.');
  const last = keys.pop();
  const target = keys.reduce((o, k) => (o[k] = o[k] || {}), obj);
  target[last] = value;
}

async function call(channel, payload) {
  const r = await window.smp.invoke(channel, payload);
  if (!r.ok) throw new Error(r.error);
  return r.data;
}

function fill(el, value) {
  if (el.type === 'checkbox') el.checked = Boolean(value);
  else if (el.dataset.type === 'lines') el.value = (value || []).join('\n');
  else el.value = value ?? '';
}

function read(el) {
  if (el.type === 'checkbox') return el.checked;
  if (el.dataset.type === 'lines') return el.value.split('\n').map((s) => s.trim()).filter(Boolean);
  if (el.type === 'number') return el.value === '' ? undefined : Number(el.value);
  return el.value;
}

function render() {
  $$('[data-cfg]').forEach((el) => fill(el, get(state.config, el.dataset.cfg)));
  $$('[data-set]').forEach((el) => fill(el, state.settings[el.dataset.set]));
  $('#apiKey').placeholder = state.hasApiKey ? '•••••••• (enregistrée)' : 'sk-…';
  $('#accountName').textContent = state.account ? state.account.name : 'Non connecté';
  $('#btnLogin').hidden = Boolean(state.account);
  $('#btnLogout').hidden = !state.account;
  $('#modWarn').hidden = state.modBundled;
  setPlaying(state.playing);
}

function setPlaying(playing) {
  $('#btnPlay').hidden = playing;
  $('#btnStop').hidden = !playing;
}

function collectConfig() {
  const cfg = structuredClone(state.config); // conserve les champs sans contrôle dans l'interface (ex. ai.apiKeyEnv)
  $$('[data-cfg]').forEach((el) => {
    const v = read(el);
    if (v !== undefined) set(cfg, el.dataset.cfg, v);
  });
  return cfg;
}

function collectSettings() {
  const s = {};
  $$('[data-set]').forEach((el) => { s[el.dataset.set] = read(el); });
  return s;
}

function showErrors(text) {
  const ul = $('#errors');
  ul.replaceChildren();
  if (!text) return;
  for (const line of text.split('\n')) {
    const li = document.createElement('li');
    li.textContent = line;
    ul.append(li);
  }
}

async function saveAll() {
  showErrors('');
  try {
    state = await call('settings:save', collectSettings());
    const key = $('#apiKey').value.trim();
    if (key) {
      state = await call('apikey:set', key);
      $('#apiKey').value = '';
    }
    state = await call('config:save', collectConfig());
    render();
    $('#saveHint').textContent = 'Enregistré. Le mod relit la config en jeu (≈ 2 s).';
  } catch (e) {
    showErrors(e.message);
    $('#saveHint').textContent = 'Non enregistré : corrige les erreurs ci-dessous.';
  }
}

function appendLog(line) {
  const pre = $('#logs');
  pre.textContent += line + '\n';
  if (pre.textContent.length > 60000) pre.textContent = pre.textContent.slice(-40000);
  pre.scrollTop = pre.scrollHeight;
}

async function init() {
  state = await call('state:get');
  render();

  $$('#tabs button').forEach((b) => b.addEventListener('click', () => {
    $$('#tabs button').forEach((x) => x.classList.toggle('on', x === b));
    $$('.tab').forEach((t) => t.classList.toggle('on', t.id === 'tab-' + b.dataset.tab));
  }));

  $$('[data-preset]').forEach((b) => b.addEventListener('click', () => {
    for (const [path, value] of Object.entries(PRESETS[b.dataset.preset])) {
      const el = $(`[data-cfg="${path}"]`);
      if (el) fill(el, value);
    }
  }));

  $('#saveAll').addEventListener('click', saveAll);

  $('#btnLogin').addEventListener('click', async () => {
    try {
      await call('settings:save', collectSettings()); // l'identifiant Azure saisi dans Avancé doit être pris en compte
      await call('account:login');
      state = await call('state:get');
      render();
    } catch (e) {
      $('#loginBox').hidden = true;
      appendLog('Connexion : ' + e.message);
      $('#progressLabel').textContent = e.message;
    }
  });
  $('#btnCancelLogin').addEventListener('click', () => call('account:cancel'));
  $('#btnLogout').addEventListener('click', async () => { state = await call('account:logout'); render(); });

  $('#btnPlay').addEventListener('click', async () => {
    try {
      await saveAll();
      $('#btnPlay').disabled = true;
      await call('game:play');
    } catch (e) {
      $('#progressLabel').textContent = e.message;
      appendLog('Erreur : ' + e.message);
    } finally {
      $('#btnPlay').disabled = false;
    }
  });
  $('#btnStop').addEventListener('click', () => call('game:stop'));
  $('#btnFolder').addEventListener('click', () => call('folder:open'));
  $('#btnJava').addEventListener('click', async () => {
    const found = await call('java:detect');
    $('#javaInfo').textContent = found ? 'Trouvé : ' + found : 'Aucun Java 21+ trouvé : installe Eclipse Temurin (JDK 25 recommandé).';
  });

  window.smp.on('log', appendLog);
  window.smp.on('progress', ({ label, done, total }) => {
    $('#progressLabel').textContent = total ? `${label} — ${done}/${total}` : label;
    $('#bar').style.width = total ? `${Math.round((done / total) * 100)}%` : '0%';
  });
  window.smp.on('login-code', (c) => {
    $('#loginBox').hidden = !c;
    if (c) $('#userCode').textContent = c.userCode;
  });
  window.smp.on('game-state', (g) => setPlaying(g.playing));
}

init().catch((e) => { document.body.textContent = 'Erreur au démarrage : ' + e.message; });
