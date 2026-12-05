/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */

/**
 * Ridgeline GPS sign-in service (Session 19B), a Cloudflare Worker at auth.ridgelinegps.com.
 *
 * Strava's sign-in finishes with a step that needs the app's client secret, which can't ship inside an
 * app (anyone could pull it out). This Worker holds the secret and does only that step, for the app:
 *
 *   GET  /strava/callback  Strava sends the browser here after the user says yes or no; we hand the
 *                          one-time code straight back to the app (ridgelinegps://strava-auth?...).
 *   POST /strava/token     code          -> access token, refresh token, expiry, scope
 *   POST /strava/refresh   refresh_token -> a fresh access token (and maybe a new refresh token)
 *   POST /strava/revoke    token         -> Strava forgets the app's access (Disconnect)
 *
 * It stores nothing, logs no tokens or codes, and passes back only what the app needs (not the
 * athlete's profile). Configuration: STRAVA_CLIENT_ID (a plain variable) and STRAVA_CLIENT_SECRET (a
 * Worker secret, set with `wrangler secret put`; never in this repository).
 */

const STRAVA_TOKEN = "https://www.strava.com/oauth/token";
const STRAVA_REVOKE = "https://www.strava.com/oauth/revoke";
const APP_REDIRECT = "ridgelinegps://strava-auth";

/** Codes, tokens and our state values: letters, digits and a few separators, nothing longer than this. */
const TOKEN_PATTERN = /^[A-Za-z0-9._~-]{8,512}$/;
const MAX_BODY_BYTES = 4096;

export default {
  async fetch(request, env) {
    try {
      return await route(request, env);
    } catch (e) {
      // Never echo the request (it may hold a token): a plain message only.
      return json({ error: "server_error" }, 500);
    }
  },
};

export async function route(request, env, fetchImpl = fetch) {
  const url = new URL(request.url);
  if (request.method === "GET" && url.pathname === "/strava/callback") return callback(url);
  if (request.method === "GET" && url.pathname === "/") return text("Ridgeline GPS sign-in service.");
  if (request.method !== "POST") return json({ error: "not_found" }, 404);
  if (!env.STRAVA_CLIENT_ID || !env.STRAVA_CLIENT_SECRET) return json({ error: "not_configured" }, 503);

  const form = await readForm(request);
  if (form === null) return json({ error: "bad_request" }, 400);

  switch (url.pathname) {
    case "/strava/token": {
      const code = form.get("code");
      if (!valid(code)) return json({ error: "bad_request" }, 400);
      return exchange(env, fetchImpl, { grant_type: "authorization_code", code });
    }
    case "/strava/refresh": {
      const refresh = form.get("refresh_token");
      if (!valid(refresh)) return json({ error: "bad_request" }, 400);
      return exchange(env, fetchImpl, { grant_type: "refresh_token", refresh_token: refresh });
    }
    case "/strava/revoke": {
      const token = form.get("token");
      if (!valid(token)) return json({ error: "bad_request" }, 400);
      return revoke(env, fetchImpl, token, form.get("token_type_hint"));
    }
    default:
      return json({ error: "not_found" }, 404);
  }
}

/**
 * The browser comes back from Strava: send it on to the app with the code (or the refusal) and our
 * state value. The code is useless without the secret, and the app checks the state is the one it sent.
 */
function callback(url) {
  const out = new URLSearchParams();
  for (const key of ["code", "state", "scope", "error"]) {
    const v = url.searchParams.get(key);
    if (v !== null && v.length <= 512) out.set(key, v);
  }
  if (!out.has("code") && !out.has("error")) out.set("error", "no_code");
  const target = `${APP_REDIRECT}?${out.toString()}`;
  return new Response(callbackPage(target), {
    status: 302,
    headers: {
      Location: target,
      "Content-Type": "text/html; charset=utf-8",
      "Cache-Control": "no-store",
      "Referrer-Policy": "no-referrer",
    },
  });
}

/** Shown only if the browser won't follow the redirect to the app by itself. */
function callbackPage(target) {
  const href = target.replace(/&/g, "&amp;").replace(/"/g, "&quot;").replace(/</g, "&lt;");
  return `<!doctype html><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>Back to Ridgeline GPS</title>
<body style="font-family:sans-serif;padding:2em;text-align:center">
<p>Almost done.</p><p><a href="${href}" style="font-size:1.2em;font-weight:bold">Return to Ridgeline GPS</a></p></body>`;
}

async function exchange(env, fetchImpl, params) {
  const body = new URLSearchParams({ client_id: env.STRAVA_CLIENT_ID, client_secret: env.STRAVA_CLIENT_SECRET, ...params });
  let response;
  try {
    response = await fetchImpl(STRAVA_TOKEN, {
      method: "POST",
      headers: { "Content-Type": "application/x-www-form-urlencoded", Accept: "application/json" },
      body,
    });
  } catch (e) {
    return json({ error: "strava_unreachable" }, 502);
  }
  if (response.status === 429) return json({ error: "rate_limited" }, 429);
  if (response.status >= 500) return json({ error: "strava_unavailable" }, 502);
  // 400/401: the code was used or expired, or the refresh token was revoked: the user must sign in again.
  if (!response.ok) return json({ error: "invalid_grant" }, 401);
  const data = await response.json();
  if (typeof data.access_token !== "string" || typeof data.refresh_token !== "string") return json({ error: "strava_bad_response" }, 502);
  // Only what the app needs; the athlete's profile stays out of it.
  return json({
    access_token: data.access_token,
    refresh_token: data.refresh_token,
    expires_at: Number(data.expires_at) || 0,
    scope: typeof data.scope === "string" ? data.scope : undefined,
  });
}

/** Strava's revocation endpoint, which takes the client ID and secret as Basic authentication. */
async function revoke(env, fetchImpl, token, hint) {
  const body = new URLSearchParams({ token });
  if (hint === "access_token" || hint === "refresh_token") body.set("token_type_hint", hint);
  let response;
  try {
    response = await fetchImpl(STRAVA_REVOKE, {
      method: "POST",
      headers: {
        "Content-Type": "application/x-www-form-urlencoded",
        Authorization: "Basic " + btoa(`${env.STRAVA_CLIENT_ID}:${env.STRAVA_CLIENT_SECRET}`),
      },
      body,
    });
  } catch (e) {
    return json({ error: "strava_unreachable" }, 502);
  }
  if (response.ok) return json({ revoked: true });
  return json({ error: response.status === 503 ? "strava_unavailable" : "revoke_failed" }, response.status === 503 ? 503 : 502);
}

async function readForm(request) {
  const length = Number(request.headers.get("Content-Length") || "0");
  if (length > MAX_BODY_BYTES) return null;
  const type = request.headers.get("Content-Type") || "";
  if (!type.startsWith("application/x-www-form-urlencoded")) return null;
  const raw = await request.text();
  if (raw.length > MAX_BODY_BYTES) return null;
  return new URLSearchParams(raw);
}

function valid(value) {
  return typeof value === "string" && TOKEN_PATTERN.test(value);
}

function json(value, status = 200) {
  return new Response(JSON.stringify(value), {
    status,
    headers: { "Content-Type": "application/json", "Cache-Control": "no-store" },
  });
}

function text(value) {
  return new Response(value, { headers: { "Content-Type": "text/plain; charset=utf-8" } });
}
