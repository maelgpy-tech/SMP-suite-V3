'use strict';
/**
 * Authentification Minecraft OFFICIELLE : Microsoft (flux « device code ») → Xbox Live → XSTS → services Minecraft.
 * Aucun contournement : sans compte Microsoft possédant Minecraft Java, cette chaîne échoue et le jeu ne se lance pas.
 *
 * Tout est injectable (fetch, sleep, now) pour pouvoir tester sans réseau.
 */

const MS = 'https://login.microsoftonline.com/consumers/oauth2/v2.0';
const SCOPE = 'XboxLive.signin offline_access';

class AuthError extends Error {
  constructor(code, message) {
    super(message);
    this.name = 'AuthError';
    this.code = code;
  }
}

/** Erreurs XSTS connues, avec un message utile en français. */
const XSTS_ERRORS = {
  2148916233: "Ce compte Microsoft n'a pas de profil Xbox. Connecte-toi une fois sur xbox.com pour en créer un.",
  2148916235: "Xbox Live n'est pas disponible dans le pays de ce compte.",
  2148916236: 'Vérification de l\'âge requise sur ce compte (adulte).',
  2148916237: 'Vérification de l\'âge requise sur ce compte (adulte).',
  2148916238: 'Compte enfant : il doit être ajouté à une famille Microsoft par un adulte.',
};

async function postForm(fetchImpl, url, params) {
  const res = await fetchImpl(url, {
    method: 'POST',
    headers: { 'Content-Type': 'application/x-www-form-urlencoded' },
    body: new URLSearchParams(params).toString(),
  });
  return { status: res.status, json: await safeJson(res) };
}

async function postJson(fetchImpl, url, body, headers = {}) {
  const res = await fetchImpl(url, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json', Accept: 'application/json', ...headers },
    body: JSON.stringify(body),
  });
  return { status: res.status, json: await safeJson(res) };
}

async function safeJson(res) {
  try {
    return await res.json();
  } catch {
    return {};
  }
}

/** Étape 1 : demande un code à saisir sur https://microsoft.com/link. */
async function startDeviceLogin({ clientId, fetchImpl = fetch }) {
  if (!clientId) throw new AuthError('no_client_id', "Identifiant d'application Azure manquant (réglages avancés).");
  const { status, json } = await postForm(fetchImpl, `${MS}/devicecode`, { client_id: clientId, scope: SCOPE });
  if (status !== 200 || !json.device_code) {
    throw new AuthError('devicecode_failed', json.error_description || `Échec de la demande de code (HTTP ${status}).`);
  }
  return {
    deviceCode: json.device_code,
    userCode: json.user_code,
    verificationUri: json.verification_uri,
    intervalMs: (json.interval || 5) * 1000,
    expiresAt: Date.now() + (json.expires_in || 900) * 1000,
  };
}

/** Étape 2 : attend que l'utilisateur valide dans son navigateur. @returns {accessToken, refreshToken} */
async function pollDeviceLogin({ clientId, login, fetchImpl = fetch, sleep = (ms) => new Promise((r) => setTimeout(r, ms)),
  now = Date.now, isCancelled = () => false }) {
  let interval = login.intervalMs;
  for (;;) {
    if (isCancelled()) throw new AuthError('cancelled', 'Connexion annulée.');
    if (now() > login.expiresAt) throw new AuthError('expired', 'Le code a expiré. Recommence la connexion.');
    await sleep(interval);
    const { json } = await postForm(fetchImpl, `${MS}/token`, {
      grant_type: 'urn:ietf:params:oauth:grant-type:device_code',
      client_id: clientId,
      device_code: login.deviceCode,
    });
    if (json.access_token) return { accessToken: json.access_token, refreshToken: json.refresh_token };
    switch (json.error) {
      case 'authorization_pending': break;
      case 'slow_down': interval += 5000; break;
      case 'authorization_declined': throw new AuthError('declined', 'Connexion refusée.');
      case 'expired_token': throw new AuthError('expired', 'Le code a expiré. Recommence la connexion.');
      default: throw new AuthError('token_failed', json.error_description || `Erreur d'authentification : ${json.error}`);
    }
  }
}

async function refreshMicrosoftToken({ clientId, refreshToken, fetchImpl = fetch }) {
  const { json } = await postForm(fetchImpl, `${MS}/token`, {
    grant_type: 'refresh_token', client_id: clientId, refresh_token: refreshToken, scope: SCOPE,
  });
  if (!json.access_token) throw new AuthError('refresh_failed', 'Session expirée : reconnecte-toi.');
  return { accessToken: json.access_token, refreshToken: json.refresh_token || refreshToken };
}

/** Microsoft → profil Minecraft. */
async function minecraftFromMicrosoft({ msAccessToken, fetchImpl = fetch }) {
  const xbl = await postJson(fetchImpl, 'https://user.auth.xboxlive.com/user/authenticate', {
    Properties: { AuthMethod: 'RPS', SiteName: 'user.auth.xboxlive.com', RpsTicket: `d=${msAccessToken}` },
    RelyingParty: 'http://auth.xboxlive.com',
    TokenType: 'JWT',
  });
  if (!xbl.json.Token) throw new AuthError('xbl_failed', `Échec Xbox Live (HTTP ${xbl.status}).`);
  const uhs = xbl.json.DisplayClaims?.xui?.[0]?.uhs;

  const xsts = await postJson(fetchImpl, 'https://xsts.auth.xboxlive.com/xsts/authorize', {
    Properties: { SandboxId: 'RETAIL', UserTokens: [xbl.json.Token] },
    RelyingParty: 'rp://api.minecraftservices.com/',
    TokenType: 'JWT',
  });
  if (!xsts.json.Token) {
    const msg = XSTS_ERRORS[xsts.json.XErr] || `Échec XSTS (HTTP ${xsts.status}).`;
    throw new AuthError('xsts_failed', msg);
  }

  const mc = await postJson(fetchImpl, 'https://api.minecraftservices.com/authentication/login_with_xbox', {
    identityToken: `XBL3.0 x=${uhs || xsts.json.DisplayClaims?.xui?.[0]?.uhs};${xsts.json.Token}`,
  });
  if (!mc.json.access_token) throw new AuthError('mc_login_failed', `Échec de connexion Minecraft (HTTP ${mc.status}).`);

  const res = await fetchImpl('https://api.minecraftservices.com/minecraft/profile', {
    headers: { Authorization: `Bearer ${mc.json.access_token}` },
  });
  if (res.status === 404) {
    throw new AuthError('no_game', "Ce compte ne possède pas Minecraft Java Edition.");
  }
  const profile = await safeJson(res);
  if (!profile.id) throw new AuthError('profile_failed', `Profil Minecraft introuvable (HTTP ${res.status}).`);

  return {
    accessToken: mc.json.access_token,
    expiresAt: Date.now() + (mc.json.expires_in || 86400) * 1000,
    uuid: profile.id,
    name: profile.name,
    xuid: uhs || '',
  };
}

/**
 * Session prête à lancer le jeu : réutilise le jeton Minecraft s'il est encore valable (>5 min),
 * sinon rafraîchit via le refresh token. @returns {session, refreshToken}
 */
async function ensureSession({ clientId, account, fetchImpl = fetch, now = Date.now }) {
  if (account?.session && account.session.expiresAt - now() > 5 * 60 * 1000) {
    return { session: account.session, refreshToken: account.refreshToken };
  }
  if (!account?.refreshToken) throw new AuthError('not_logged_in', "Pas connecté : clique sur « Se connecter ».");
  const ms = await refreshMicrosoftToken({ clientId, refreshToken: account.refreshToken, fetchImpl });
  const session = await minecraftFromMicrosoft({ msAccessToken: ms.accessToken, fetchImpl });
  return { session, refreshToken: ms.refreshToken };
}

module.exports = {
  AuthError, startDeviceLogin, pollDeviceLogin, refreshMicrosoftToken, minecraftFromMicrosoft, ensureSession,
};
