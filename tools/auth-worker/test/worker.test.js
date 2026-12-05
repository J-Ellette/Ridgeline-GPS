/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */

// Run with: node --test tools/auth-worker/test (Node 18+). Strava is faked; nothing leaves the machine.
import { test } from "node:test";
import assert from "node:assert/strict";
import { route } from "../src/worker.js";

const env = { STRAVA_CLIENT_ID: "12345", STRAVA_CLIENT_SECRET: "test-secret-not-real" };
const BASE = "https://auth.ridgelinegps.com";

function post(path, fields) {
  return new Request(BASE + path, {
    method: "POST",
    headers: { "Content-Type": "application/x-www-form-urlencoded" },
    body: new URLSearchParams(fields).toString(),
  });
}

/** A fake Strava that records what it was sent and answers [status] with [body]. */
function strava(status, body) {
  const calls = [];
  const impl = async (url, init) => {
    calls.push({ url, init, form: new URLSearchParams(init.body.toString()) });
    return new Response(JSON.stringify(body), { status, headers: { "Content-Type": "application/json" } });
  };
  return { impl, calls };
}

test("callback hands the code and state to the app", async () => {
  const r = await route(new Request(`${BASE}/strava/callback?state=abcdefgh123&code=c0de12345678&scope=read,activity:write`), env);
  assert.equal(r.status, 302);
  const to = new URL(r.headers.get("Location"));
  assert.equal(to.protocol, "ridgelinegps:");
  assert.equal(to.host, "strava-auth");
  assert.equal(to.searchParams.get("code"), "c0de12345678");
  assert.equal(to.searchParams.get("state"), "abcdefgh123");
  assert.equal(to.searchParams.get("scope"), "read,activity:write");
  assert.equal(r.headers.get("Cache-Control"), "no-store");
});

test("callback passes a refusal on", async () => {
  const r = await route(new Request(`${BASE}/strava/callback?state=abcdefgh123&error=access_denied`), env);
  const to = new URL(r.headers.get("Location"));
  assert.equal(to.searchParams.get("error"), "access_denied");
  assert.equal(to.searchParams.get("code"), null);
});

test("token exchange adds the secret and returns only the tokens", async () => {
  const fake = strava(200, {
    token_type: "Bearer", access_token: "acc3ss-token-1", refresh_token: "refr3sh-token-1",
    expires_at: 1790000000, expires_in: 21600, scope: "read,activity:write",
    athlete: { id: 99, firstname: "Pat", city: "Boulder" },
  });
  const r = await route(post("/strava/token", { code: "c0de12345678" }), env, fake.impl);
  assert.equal(r.status, 200);
  const body = await r.json();
  assert.deepEqual(body, { access_token: "acc3ss-token-1", refresh_token: "refr3sh-token-1", expires_at: 1790000000, scope: "read,activity:write" });
  assert.equal(fake.calls.length, 1);
  assert.equal(fake.calls[0].url, "https://www.strava.com/oauth/token");
  assert.equal(fake.calls[0].form.get("client_secret"), "test-secret-not-real");
  assert.equal(fake.calls[0].form.get("client_id"), "12345");
  assert.equal(fake.calls[0].form.get("grant_type"), "authorization_code");
  assert.equal(fake.calls[0].form.get("code"), "c0de12345678");
  assert.ok(!JSON.stringify(body).includes("test-secret"));
});

test("refresh uses the refresh grant", async () => {
  const fake = strava(200, { access_token: "acc3ss-token-2", refresh_token: "refr3sh-token-2", expires_at: 1790021600 });
  const r = await route(post("/strava/refresh", { refresh_token: "refr3sh-token-1" }), env, fake.impl);
  assert.equal(r.status, 200);
  assert.equal(fake.calls[0].form.get("grant_type"), "refresh_token");
  assert.equal(fake.calls[0].form.get("refresh_token"), "refr3sh-token-1");
  assert.equal((await r.json()).refresh_token, "refr3sh-token-2");
});

test("a refused grant means sign in again; Strava down or busy is retryable", async () => {
  assert.equal((await route(post("/strava/refresh", { refresh_token: "refr3sh-token-1" }), env, strava(400, { message: "Bad Request" }).impl)).status, 401);
  assert.equal((await route(post("/strava/refresh", { refresh_token: "refr3sh-token-1" }), env, strava(503, {}).impl)).status, 502);
  assert.equal((await route(post("/strava/refresh", { refresh_token: "refr3sh-token-1" }), env, strava(429, {}).impl)).status, 429);
});

test("revoke sends Basic authentication with the client ID and secret", async () => {
  const fake = strava(200, {});
  const r = await route(post("/strava/revoke", { token: "refr3sh-token-1", token_type_hint: "refresh_token" }), env, fake.impl);
  assert.equal(r.status, 200);
  assert.equal(fake.calls[0].url, "https://www.strava.com/oauth/revoke");
  assert.equal(fake.calls[0].init.headers.Authorization, "Basic " + btoa("12345:test-secret-not-real"));
  assert.equal(fake.calls[0].form.get("token"), "refr3sh-token-1");
  assert.equal(fake.calls[0].form.get("token_type_hint"), "refresh_token");
});

test("bad input is turned away before Strava is called", async () => {
  const fake = strava(200, {});
  assert.equal((await route(post("/strava/token", {}), env, fake.impl)).status, 400);
  assert.equal((await route(post("/strava/token", { code: "has spaces and <tags>" }), env, fake.impl)).status, 400);
  assert.equal((await route(post("/strava/token", { code: "x".repeat(5000) }), env, fake.impl)).status, 400);
  const json = new Request(BASE + "/strava/token", { method: "POST", headers: { "Content-Type": "application/json" }, body: "{}" });
  assert.equal((await route(json, env, fake.impl)).status, 400);
  assert.equal((await route(new Request(BASE + "/strava/token"), env, fake.impl)).status, 404);
  assert.equal((await route(post("/elsewhere", { code: "c0de12345678" }), env, fake.impl)).status, 404);
  assert.equal(fake.calls.length, 0);
});

test("without the secret configured it says so", async () => {
  const r = await route(post("/strava/token", { code: "c0de12345678" }), { STRAVA_CLIENT_ID: "12345" });
  assert.equal(r.status, 503);
});
