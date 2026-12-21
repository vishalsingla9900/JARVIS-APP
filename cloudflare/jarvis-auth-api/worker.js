const enc = new TextEncoder();
const REDIRECT_URI = "https://jarvis-auth-api.vishal1604422.workers.dev/oauth/google/callback";
const SCOPES = [
  "openid",
  "email",
  "profile",
  "https://www.googleapis.com/auth/gmail.readonly",
  "https://www.googleapis.com/auth/gmail.send",
  "https://www.googleapis.com/auth/drive.file"
].join(" ");

function json(data, status = 200) {
  return new Response(JSON.stringify(data), {
    status,
    headers: {
      "Content-Type": "application/json",
      "Cache-Control": "no-store",
      "Access-Control-Allow-Origin": "*",
      "Access-Control-Allow-Methods": "GET,POST,OPTIONS",
      "Access-Control-Allow-Headers": "Content-Type,Authorization"
    }
  });
}
function html(message, ok = true) {
  return new Response(`<!doctype html><html><meta name="viewport" content="width=device-width,initial-scale=1"><title>JARVIS Google connection</title><body style="font:16px system-ui;background:#171923;color:#fff;padding:32px"><h2>${ok ? "Google connection" : "Setup required"}</h2><p>${message}</p><p>You can return to JARVIS now.</p></body></html>`, {
    status: ok ? 200 : 503,
    headers: { "Content-Type": "text/html; charset=utf-8", "Cache-Control": "no-store" }
  });
}
function randomToken(bytes = 32) {
  const b = new Uint8Array(bytes);
  crypto.getRandomValues(b);
  return btoa(String.fromCharCode(...b)).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/g, "");
}
async function sha(value) {
  const b = await crypto.subtle.digest("SHA-256", enc.encode(value));
  return Array.from(new Uint8Array(b), x => x.toString(16).padStart(2, "0")).join("");
}
async function tokenKey(secret) {
  const raw = await crypto.subtle.digest("SHA-256", enc.encode("JARVIS-GOOGLE-TOKEN-ENCRYPTION:" + secret));
  return crypto.subtle.importKey("raw", raw, "AES-GCM", false, ["encrypt", "decrypt"]);
}
async function seal(value, secret) {
  const iv = crypto.getRandomValues(new Uint8Array(12));
  const key = await tokenKey(secret);
  const cipher = await crypto.subtle.encrypt({ name: "AES-GCM", iv }, key, enc.encode(value));
  const bytes = new Uint8Array(iv.length + cipher.byteLength);
  bytes.set(iv);
  bytes.set(new Uint8Array(cipher), iv.length);
  return btoa(String.fromCharCode(...bytes));
}
async function unseal(value, secret) {
  const bytes = Uint8Array.from(atob(value), c => c.charCodeAt(0));
  const key = await tokenKey(secret);
  const plain = await crypto.subtle.decrypt({ name: "AES-GCM", iv: bytes.slice(0, 12) }, key, bytes.slice(12));
  return new TextDecoder().decode(plain);
}
function safeDeviceId(value) {
  return typeof value === "string" && /^[0-9a-f-]{36}$/i.test(value);
}
function setupReady(env) {
  return !!(env.GOOGLE_CLIENT_ID && env.GOOGLE_CLIENT_SECRET);
}
async function googleUser(accessToken) {
  const response = await fetch("https://openidconnect.googleapis.com/v1/userinfo", {
    headers: { Authorization: "Bearer " + accessToken }
  });
  if (!response.ok) throw new Error("Google profile lookup failed");
  return response.json();
}
async function handleGoogleCallback(request, env) {
  if (!setupReady(env)) return html("Google OAuth is not configured on this JARVIS backend yet. Add GOOGLE_CLIENT_ID and GOOGLE_CLIENT_SECRET as Worker secrets.", false);
  const url = new URL(request.url);
  const code = url.searchParams.get("code");
  const state = url.searchParams.get("state");
  const providerError = url.searchParams.get("error");
  if (providerError) return html("Google authorization was cancelled or denied: " + providerError, false);
  if (!code || !state) return html("Missing authorization code or state.", false);
  const stateHash = await sha(state);
  const record = await env.USERS_DB.prepare(
    "SELECT device_id,expires_at,consumed_at FROM google_oauth_states WHERE state_hash=?"
  ).bind(stateHash).first();
  const now = Date.now();
  if (!record || record.consumed_at || Number(record.expires_at) < now) return html("This connection request expired. Return to JARVIS and try again.", false);
  await env.USERS_DB.prepare("UPDATE google_oauth_states SET consumed_at=? WHERE state_hash=? AND consumed_at IS NULL")
    .bind(now, stateHash).run();

  const form = new URLSearchParams({
    code,
    client_id: env.GOOGLE_CLIENT_ID,
    client_secret: env.GOOGLE_CLIENT_SECRET,
    redirect_uri: REDIRECT_URI,
    grant_type: "authorization_code"
  });
  const tokenResponse = await fetch("https://oauth2.googleapis.com/token", {
    method: "POST",
    headers: { "Content-Type": "application/x-www-form-urlencoded" },
    body: form
  });
  const tokens = await tokenResponse.json();
  if (!tokenResponse.ok || !tokens.access_token) return html("Google token exchange failed. Check the OAuth client and redirect URI.", false);
  const profile = await googleUser(tokens.access_token);
  const previous = await env.USERS_DB.prepare(
    "SELECT refresh_token_enc FROM google_connections WHERE device_id=?"
  ).bind(record.device_id).first();
  const refreshToken = tokens.refresh_token || (previous?.refresh_token_enc ? await unseal(previous.refresh_token_enc, env.GOOGLE_CLIENT_SECRET) : null);
  const accessEnc = await seal(tokens.access_token, env.GOOGLE_CLIENT_SECRET);
  const refreshEnc = refreshToken ? await seal(refreshToken, env.GOOGLE_CLIENT_SECRET) : null;
  const expiry = now + Math.max(60, Number(tokens.expires_in || 3600)) * 1000;
  await env.USERS_DB.prepare(
    "INSERT INTO google_connections(device_id,google_email,access_token_enc,refresh_token_enc,token_expiry,scopes,connected_at,updated_at) VALUES(?,?,?,?,?,?,?,?) ON CONFLICT(device_id) DO UPDATE SET google_email=excluded.google_email,access_token_enc=excluded.access_token_enc,refresh_token_enc=COALESCE(excluded.refresh_token_enc,google_connections.refresh_token_enc),token_expiry=excluded.token_expiry,scopes=excluded.scopes,updated_at=excluded.updated_at"
  ).bind(record.device_id, profile.email || "Google account", accessEnc, refreshEnc, expiry, tokens.scope || SCOPES, now, now).run();
  return html("Connected successfully as " + (profile.email || "your Google account") + ". Gmail and Google Drive permissions were granted.");
}
export default {
  async fetch(request, env) {
    if (request.method === "OPTIONS") return new Response(null, { headers: {
      "Access-Control-Allow-Origin": "*",
      "Access-Control-Allow-Methods": "GET,POST,OPTIONS",
      "Access-Control-Allow-Headers": "Content-Type,Authorization"
    }});
    const url = new URL(request.url);
    try {
      if (url.pathname === "/health" && request.method === "GET") return json({ ok: true, service: "JARVIS Auth API" });
      if (url.pathname === "/oauth/google/start" && request.method === "GET") {
        if (!setupReady(env)) return html("Google OAuth is not configured yet. The backend needs GOOGLE_CLIENT_ID and GOOGLE_CLIENT_SECRET.", false);
        const deviceId = url.searchParams.get("device_id") || "";
        if (!safeDeviceId(deviceId)) return json({ success: false, error: "Valid device_id required." }, 400);
        const state = randomToken(32);
        const now = Date.now();
        await env.USERS_DB.prepare("INSERT INTO google_oauth_states(state_hash,device_id,created_at,expires_at) VALUES(?,?,?,?)")
          .bind(await sha(state), deviceId, now, now + 10 * 60 * 1000).run();
        const auth = new URL("https://accounts.google.com/o/oauth2/v2/auth");
        auth.search = new URLSearchParams({
          client_id: env.GOOGLE_CLIENT_ID,
          redirect_uri: REDIRECT_URI,
          response_type: "code",
          scope: SCOPES,
          access_type: "offline",
          prompt: "consent",
          include_granted_scopes: "true",
          state
        }).toString();
        return Response.redirect(auth.toString(), 302);
      }
      if (url.pathname === "/oauth/google/callback" && request.method === "GET") return await handleGoogleCallback(request, env);
      if (url.pathname === "/google/status" && request.method === "GET") {
        const deviceId = url.searchParams.get("device_id") || "";
        if (!safeDeviceId(deviceId)) return json({ success: false, error: "Valid device_id required." }, 400);
        const row = await env.USERS_DB.prepare("SELECT google_email,token_expiry,scopes,connected_at FROM google_connections WHERE device_id=?").bind(deviceId).first();
        return json({ success: true, connected: !!row, email: row?.google_email || null, scopes: row?.scopes || null, connectedAt: row?.connected_at || null });
      }
      if (url.pathname === "/auth/signup" && request.method === "POST") {
        const x = await request.json(), email = String(x.email || "").trim().toLowerCase(), name = String(x.name || "").trim(), password = String(x.password || "");
        if (!/^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$/.test(email) || name.length < 2 || name.length > 60 || password.length < 10 || password.length > 128) return json({ success: false, error: "Valid email, name and password (10–128 characters) required." }, 400);
        if (await env.USERS_DB.prepare("SELECT id FROM users WHERE email=?").bind(email).first()) return json({ success: false, error: "An account with this email already exists." }, 409);
        const id = crypto.randomUUID(), salt = randomToken(16), hash = await sha(password + ":" + salt), now = String(Date.now());
        await env.USERS_DB.prepare("INSERT INTO users(id,email,display_name,password_hash,password_salt,created_at,updated_at) VALUES(?,?,?,?,?,?,?)").bind(id, email, name, hash, salt, now, now).run();
        await env.USERS_DB.prepare("INSERT INTO user_profiles(user_id,updated_at) VALUES(?,?)").bind(id, now).run();
        return json({ success: true, message: "Account created. Please log in." }, 201);
      }
      if (url.pathname === "/auth/login" && request.method === "POST") {
        const x = await request.json(), email = String(x.email || "").trim().toLowerCase(), password = String(x.password || "");
        const u = await env.USERS_DB.prepare("SELECT id,email,display_name,password_hash,password_salt,status FROM users WHERE email=?").bind(email).first();
        if (!u || u.status !== "active" || await sha(password + ":" + u.password_salt) !== u.password_hash) return json({ success: false, error: "Email or password is incorrect." }, 401);
        const token = randomToken(32), now = Date.now(), expires = now + 2592000000;
        await env.USERS_DB.prepare("INSERT INTO sessions(id_hash,user_id,created_at,expires_at,last_seen_at,user_agent) VALUES(?,?,?,?,?,?)").bind(await sha(token), u.id, String(now), String(expires), String(now), (request.headers.get("User-Agent") || "").slice(0, 300)).run();
        return json({ success: true, token, expiresAt: expires, user: { id: u.id, email: u.email, name: u.display_name } });
      }
      if (url.pathname === "/auth/me" && request.method === "GET") return json({ success: false, error: "Unauthorized" }, 401);
      if (url.pathname === "/auth/logout" && request.method === "POST") return json({ success: true });
      return json({ success: false, error: "Not found" }, 404);
    } catch (error) {
      return json({ success: false, error: "JARVIS service error", detail: String(error?.message || error) }, 500);
    }
  }
};
