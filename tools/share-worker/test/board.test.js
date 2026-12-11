import { test } from "node:test";
import assert from "node:assert/strict";
import { route } from "../src/worker.js";
import { purgeBoardPhotos } from "../src/board.js";

const BASE = "https://share.ridgelinegps.com";
const KEY = "k".repeat(40);
const TOKEN = "a".repeat(40);
const UID = "0f8e7d6c-5b4a-4938-a727-161514131211";
// A JPEG with an EXIF segment ("GPS") before the image itself.
const JPEG = new Uint8Array([0xff, 0xd8, 0xff, 0xe1, 0, 5, 0x47, 0x50, 0x53, 0xff, 0xda, 0, 2, 9, 0xff, 0xd9]);
const CLEAN = [0xff, 0xd8, 0xff, 0xda, 0, 2, 9, 0xff, 0xd9];

function bucket() {
  const objects = new Map();
  return {
    objects,
    async put(key, value) { objects.set(key, new Uint8Array(value)); },
    async get(key) { return objects.has(key) ? { body: objects.get(key) } : null; },
    async delete(keys) { for (const k of keys) objects.delete(k); },
  };
}
const answer = (value, status = 200) => new Response(JSON.stringify(value), { status });
function server(calls, replies) {
  return async (url, init = {}) => {
    const name = url.split("/rpc/")[1] ?? url.split("/functions/v1/")[1];
    calls.push({ name, body: init.body ? JSON.parse(init.body) : null, auth: init.headers.Authorization });
    return replies[name]?.clone() ?? answer(null);
  };
}
const env = () => ({ SUPABASE_URL: "https://example.supabase.co", SUPABASE_KEY: "sb_publishable_x", REPORTS: bucket(), REPORTS_KEY: KEY });
const put = (bytes, token = TOKEN, length = bytes.length) => new Request(`${BASE}/api/board/photos/${UID}`, {
  method: "PUT", body: bytes, headers: { "Content-Length": String(length), ...(token ? { Authorization: `Bearer ${token}` } : {}) },
});
const get = (path, token) => new Request(`${BASE}${path}`, token ? { headers: { Authorization: `Bearer ${token}` } } : {});

test("a member's photo is kept without its location, under a name that doesn't say whose it is", async () => {
  const calls = [];
  const e = env();
  const r = await route(put(JPEG), e, null, server(calls, { community_photo_reserve: new Response(null, { status: 200 }), community_photo_stored: answer(true) }));
  assert.equal(r.status, 200);
  assert.deepEqual([...e.REPORTS.objects.keys()], [`board/${UID}.jpg`]);
  assert.deepEqual([...e.REPORTS.objects.get(`board/${UID}.jpg`)], CLEAN);
  assert.deepEqual(calls.map((c) => [c.name, c.auth]), [["community_photo_reserve", `Bearer ${TOKEN}`], ["community_photo_stored", `Bearer ${TOKEN}`]]);
  assert.deepEqual(calls[0].body, { photo: UID, bytes: CLEAN.length });
});

test("nothing is written when it's refused, not a JPEG, too big or not signed in", async () => {
  const e = env();
  const no = async (request, reply) => {
    const r = await route(request, e, null, server([], { community_photo_reserve: reply ?? answer(null) }));
    return [r.status, (await r.json()).error];
  };
  assert.deepEqual(await no(put(JPEG, null)), [401, "signed_out"]);
  assert.deepEqual(await no(put(new TextEncoder().encode("<svg/>"))), [415, "not_jpeg"]);
  assert.deepEqual(await no(put(JPEG, TOKEN, 4 * 1024 * 1024)), [413, "too_big"]);
  assert.deepEqual(await no(put(JPEG), answer({ message: "limit" }, 429)), [429, "limit"]);
  assert.deepEqual(await no(put(JPEG), answer({ message: "banned" }, 403)), [403, "banned"]);
  assert.deepEqual(await no(put(JPEG), answer({ message: "secret detail" }, 500)), [502, "server"]);
  assert.equal(e.REPORTS.objects.size, 0);
});

test("a photo is sent only while the database says it shows, asked as whoever wants it", async () => {
  const e = env();
  e.REPORTS.objects.set(`board/${UID}.jpg`, new Uint8Array(CLEAN));
  const calls = [];
  const ok = await route(get(`/api/board/photos/${UID}`), e, null, server(calls, { community_photo_visible: answer(true) }));
  assert.equal(ok.status, 200);
  assert.equal(ok.headers.get("content-type"), "image/jpeg");
  assert.equal(calls[0].auth, "Bearer sb_publishable_x");
  await route(get(`/api/board/photos/${UID}`, TOKEN), e, null, server(calls, { community_photo_visible: answer(true) }));
  assert.equal(calls[1].auth, `Bearer ${TOKEN}`);
  assert.equal((await route(get(`/api/board/photos/${UID}`), e, null, server([], { community_photo_visible: answer(false) }))).status, 404);
  assert.equal((await route(get("/api/board/photos/..%2Freports"), e, null, server([], {}))).status, 404);
});

test("a public profile's picture comes through without its metadata; an unknown one is a plain 404", async () => {
  const calls = [];
  const r = await route(get("/api/members/0123456789ab/picture"), env(), null, server(calls, { "member-picture?id=0123456789ab": new Response(JPEG) }));
  assert.equal(r.status, 200);
  assert.deepEqual([...new Uint8Array(await r.arrayBuffer())], CLEAN);
  assert.equal((await route(get("/api/members/0123456789ab/picture"), env(), null, server([], { "member-picture?id=0123456789ab": new Response(null, { status: 404 }) }))).status, 404);
  const asked = [];
  assert.equal((await route(get("/api/members/11111111-2222-3333-4444-555555555555/picture"), env(), null, server(asked, {}))).status, 404);
  assert.equal(asked.length, 0);
});

test("the cron deletes the files of deleted photos, and only those", async () => {
  const e = env();
  e.REPORTS.objects.set(`board/${UID}.jpg`, new Uint8Array(CLEAN));
  e.REPORTS.objects.set("reports/x/1.jpg", new Uint8Array(CLEAN));
  const calls = [];
  assert.equal(await purgeBoardPhotos(e, server(calls, { community_photo_purges_due: answer([UID, "../reports/x"]) })), 1);
  assert.deepEqual([...e.REPORTS.objects.keys()], ["reports/x/1.jpg"]);
  assert.deepEqual(calls[1].body, { worker_key: KEY, ids: [UID] });
});
