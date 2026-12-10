'use strict';
const test = require('node:test');
const assert = require('node:assert/strict');
const auth = require('../src/main/auth');
const { fakeFetch } = require('./helpers');

const MS = 'https://login.microsoftonline.com/consumers/oauth2/v2.0';

function happyRoutes(extra = {}) {
  return {
    'https://user.auth.xboxlive.com/user/authenticate': { json: { Token: 'XBL', DisplayClaims: { xui: [{ uhs: 'UHS1' }] } } },
    'https://xsts.auth.xboxlive.com/xsts/authorize': { json: { Token: 'XSTS' } },
    'https://api.minecraftservices.com/authentication/login_with_xbox': { json: { access_token: 'MCTOKEN', expires_in: 86400 } },
    'https://api.minecraftservices.com/minecraft/profile': { json: { id: 'abc123', name: 'Alex' } },
    ...extra,
  };
}

test('chaîne complète Microsoft → Xbox → XSTS → Minecraft', async () => {
  const log = [];
  const s = await auth.minecraftFromMicrosoft({ msAccessToken: 'MSTOKEN', fetchImpl: fakeFetch(happyRoutes(), log) });
  assert.deepEqual([s.name, s.uuid, s.accessToken, s.xuid], ['Alex', 'abc123', 'MCTOKEN', 'UHS1']);
  const xbl = JSON.parse(log[0].init.body);
  assert.equal(xbl.Properties.RpsTicket, 'd=MSTOKEN');
  const mc = JSON.parse(log[2].init.body);
  assert.equal(mc.identityToken, 'XBL3.0 x=UHS1;XSTS');
  assert.equal(log[3].init.headers.Authorization, 'Bearer MCTOKEN');
});

test('compte sans Minecraft Java → erreur claire', async () => {
  const routes = happyRoutes({ 'https://api.minecraftservices.com/minecraft/profile': { status: 404 } });
  await assert.rejects(auth.minecraftFromMicrosoft({ msAccessToken: 'x', fetchImpl: fakeFetch(routes) }),
    (e) => e.code === 'no_game');
});

test('erreur XSTS 2148916233 → message « pas de profil Xbox »', async () => {
  const routes = happyRoutes({ 'https://xsts.auth.xboxlive.com/xsts/authorize': { status: 401, json: { XErr: 2148916233 } } });
  await assert.rejects(auth.minecraftFromMicrosoft({ msAccessToken: 'x', fetchImpl: fakeFetch(routes) }),
    (e) => e.code === 'xsts_failed' && /profil Xbox/.test(e.message));
});

test('device code : attend, gère slow_down, puis réussit', async () => {
  let polls = 0;
  const routes = {
    [`${MS}/devicecode`]: { json: { device_code: 'DC', user_code: 'ABCD', verification_uri: 'https://microsoft.com/link', interval: 5, expires_in: 900 } },
    [`${MS}/token`]: () => {
      polls++;
      if (polls === 1) return { status: 400, json: { error: 'authorization_pending' } };
      if (polls === 2) return { status: 400, json: { error: 'slow_down' } };
      return { json: { access_token: 'MSA', refresh_token: 'REFRESH' } };
    },
  };
  const f = fakeFetch(routes);
  const login = await auth.startDeviceLogin({ clientId: 'cid', fetchImpl: f });
  assert.equal(login.userCode, 'ABCD');
  const waits = [];
  const r = await auth.pollDeviceLogin({ clientId: 'cid', login, fetchImpl: f, sleep: async (ms) => waits.push(ms) });
  assert.deepEqual(r, { accessToken: 'MSA', refreshToken: 'REFRESH' });
  assert.deepEqual(waits, [5000, 5000, 10000], "slow_down allonge l'intervalle");
});

test('device code : refus, expiration, annulation, client id manquant', async () => {
  const f = fakeFetch({ [`${MS}/token`]: { status: 400, json: { error: 'authorization_declined' } } });
  const login = { deviceCode: 'DC', intervalMs: 1, expiresAt: Date.now() + 60000 };
  await assert.rejects(auth.pollDeviceLogin({ clientId: 'c', login, fetchImpl: f, sleep: async () => {} }), (e) => e.code === 'declined');
  await assert.rejects(auth.pollDeviceLogin({ clientId: 'c', login: { ...login, expiresAt: 0 }, fetchImpl: f, sleep: async () => {} }),
    (e) => e.code === 'expired');
  await assert.rejects(auth.pollDeviceLogin({ clientId: 'c', login, fetchImpl: f, sleep: async () => {}, isCancelled: () => true }),
    (e) => e.code === 'cancelled');
  await assert.rejects(auth.startDeviceLogin({ clientId: '' }), (e) => e.code === 'no_client_id');
});

test('ensureSession : réutilise une session valide, sinon rafraîchit', async () => {
  const valid = { session: { accessToken: 'OLD', expiresAt: Date.now() + 3600_000 }, refreshToken: 'R' };
  const same = await auth.ensureSession({ clientId: 'c', account: valid, fetchImpl: fakeFetch({}) });
  assert.equal(same.session.accessToken, 'OLD');

  const stale = { session: { accessToken: 'OLD', expiresAt: Date.now() + 1000 }, refreshToken: 'R' };
  const routes = happyRoutes({ [`${MS}/token`]: { json: { access_token: 'MS2', refresh_token: 'R2' } } });
  const fresh = await auth.ensureSession({ clientId: 'c', account: stale, fetchImpl: fakeFetch(routes) });
  assert.equal(fresh.session.accessToken, 'MCTOKEN');
  assert.equal(fresh.refreshToken, 'R2');

  await assert.rejects(auth.ensureSession({ clientId: 'c', account: null }), (e) => e.code === 'not_logged_in');
});
