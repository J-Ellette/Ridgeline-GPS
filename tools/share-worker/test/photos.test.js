/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
import { test } from "node:test";
import assert from "node:assert/strict";
import worker, { route } from "../src/worker.js";
import { imageType, photoDetails, purgePhotos, validPhotoUid } from "../src/photos.js";

const BASE = "https://share.ridgelinegps.com";
const KEY = "k".repeat(40);
const TOKEN = "a".repeat(40);
const USER = "11111111-2222-3333-4444-555555555555";
const UID = "0f8e7d6c-5b4a-4938-a727-161514131211";
const JPEG = new Uint8Array([0xff, 0xd8, 0xff, 0xe1, 0, 4, 1, 2, 0xff, 0xd9]);
const QUERY = "hike=4c1d3e2f-aaaa-bbbb-cccc-000000000001&taken=2026-12-01T17:03:00Z&lat=40.01&lon=-105.29&placed=CAMERA";

function memoryBucket() {
  const objects = new Map();
  return {
    objects,
    async put(key, value) { objects.set(key, new Uint8Array(value)); },
    async get(key) {
      if (!objects.has(key)) return null;
      const v = objects.get(key);
      return { body: v, size: v.length };
    },
    async delete(keys) { for (const k of [].concat(keys)) objects.delete(k); },
  };
}

function supabase(calls, replies = {}) {
  return async (url, init) => {
    const name = url.split("/rpc/")[1];
    const body = JSON.parse(init.body);
    calls.push({ name, body, auth: init.headers.Authorization });
    const reply = replies[name];
    if (typeof reply === "function") return reply(body);
    if (reply) return reply.clone();
    return new Response("null", { status: 200 });
  };
}

const ok = (value) => new Response(JSON.stringify(value), { status: 200 });
const env = (extra = {}) => ({ SUPABASE_URL: "https://example.supabase.co", SUPABASE_KEY: "sb_publishable_x", PHOTOS: memoryBucket(), REPORTS_KEY: KEY, ...extra });

function put(bytes, { query = QUERY, token = TOKEN, uid = UID } = {}) {
  const headers = { "Content-Length": String(bytes.length) };
  if (token) headers.Authorization = `Bearer ${token}`;
  return new Request(`${BASE}/api/photos/${uid}?${query}`, { method: "PUT", body: bytes, headers });
}

test("image types are told from their first bytes", () => {
  assert.equal(imageType(JPEG), "image/jpeg");
  assert.equal(imageType(new Uint8Array([0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a])), "image/png");
  const riff = new TextEncoder().encode("RIFF\0\0\0\0WEBPVP8 ");
  assert.equal(imageType(riff), "image/webp");
  const heic = new Uint8Array([0, 0, 0, 24, ...new TextEncoder().encode("ftypheic")]);
  assert.equal(imageType(heic), "image/heic");
  assert.equal(imageType(new TextEncoder().encode("<svg onload=alert(1)>")), null);
  assert.equal(imageType(new Uint8Array([])), null);
});

test("photo details are checked", () => {
  const d = photoDetails(new URL(`${BASE}/x?${QUERY}`));
  assert.deepEqual(d, { hike: "4c1d3e2f-aaaa-bbbb-cccc-000000000001", taken: "2026-12-01T17:03:00Z", lat: 40.01, lon: -105.29, placed: "CAMERA" });
  assert.equal(photoDetails(new URL(`${BASE}/x?hike=h1&taken=2026-12-01T17:03:00.123Z&placed=NOT_PLACED`)).lat, null, "no place is fine");
  for (const bad of [
    "hike=h1&taken=2026-12-01T17:03:00Z&placed=SOMEWHERE",
    "hike=../x&taken=2026-12-01T17:03:00Z&placed=CAMERA",
    "hike=h1&taken=yesterday&placed=CAMERA",
    "hike=h1&taken=2026-12-01T17:03:00Z&placed=CAMERA&lat=91&lon=0",
    "hike=h1&taken=2026-12-01T17:03:00Z&placed=CAMERA&lat=40",
  ]) {
    assert.equal(photoDetails(new URL(`${BASE}/x?${bad}`)), null, bad);
  }
  assert.ok(validPhotoUid(UID));
  assert.ok(!validPhotoUid("../../etc/passwd"));
});

test("a Pro member backs up a photo: reserved as them, written as it came, then marked stored", async () => {
  const calls = [];
  const e = env();
  const fetchImpl = supabase(calls, { reserve_photo_backup: ok([{ user_id: USER, already: false }]), photo_backup_stored: ok(true) });
  const response = await route(put(JPEG), e, null, fetchImpl);
  assert.equal(response.status, 200);
  assert.deepEqual(await response.json(), { ok: true, bytes: JPEG.length });
  assert.deepEqual(calls.map((c) => c.name), ["reserve_photo_backup", "photo_backup_stored"]);
  assert.equal(calls[0].auth, `Bearer ${TOKEN}`, "as the member, so Pro and the cap are theirs");
  assert.deepEqual(calls[0].body, {
    photo_uid: UID, hike_uid: "4c1d3e2f-aaaa-bbbb-cccc-000000000001", bytes: JPEG.length, content_type: "image/jpeg",
    taken_at: "2026-12-01T17:03:00Z", lat: 40.01, lon: -105.29, placed_by: "CAMERA",
  });
  assert.deepEqual([...e.PHOTOS.objects.keys()], [`${USER}/${UID}`]);
  assert.deepEqual(e.PHOTOS.objects.get(`${USER}/${UID}`), JPEG, "the original, metadata and all (it's a backup)");
});

test("a photo already stored isn't written again", async () => {
  const calls = [];
  const e = env();
  const response = await route(put(JPEG), e, null, supabase(calls, { reserve_photo_backup: ok([{ user_id: USER, already: true }]) }));
  assert.equal(response.status, 200);
  assert.equal(e.PHOTOS.objects.size, 0);
  assert.deepEqual(calls.map((c) => c.name), ["reserve_photo_backup"]);
});

test("backing up is refused without a token, Pro, room, a synced hike, or an image", async () => {
  const refuse = (code, status = 400) => supabase([], { reserve_photo_backup: new Response(JSON.stringify({ code }), { status }) });
  const e = env();
  assert.equal((await route(put(JPEG, { token: null }), e, null, supabase([]))).status, 401);
  const cases = [["42501", 403, "pro"], ["54000", 507, "full"], ["P0002", 409, "hike_not_synced"], ["PGRST303", 401, "signed_out"]];
  for (const [code, status, error] of cases) {
    const r = await route(put(JPEG), e, null, refuse(code, code.startsWith("PGRST") ? 401 : 400));
    assert.equal(r.status, status, code);
    assert.deepEqual(await r.json(), { error });
  }
  const calls = [];
  assert.equal((await route(put(new TextEncoder().encode("<html>")), e, null, supabase(calls))).status, 415);
  assert.equal((await route(put(JPEG, { query: "hike=h1&placed=CAMERA" }), e, null, supabase(calls))).status, 400);
  assert.equal((await route(put(JPEG, { uid: "not-a-uid" }), e, null, supabase(calls))).status, 404);
  assert.equal(calls.length, 0, "nothing is reserved for a bad upload");
  assert.equal(e.PHOTOS.objects.size, 0);
  assert.equal((await route(put(JPEG), env({ PHOTOS: undefined }), null, supabase([]))).status, 503);
});

test("a photo goes back only to its owner, with Pro", async () => {
  const e = env();
  e.PHOTOS.objects.set(`${USER}/${UID}`, JPEG);
  const get = (token = TOKEN) => new Request(`${BASE}/api/photos/${UID}`, { headers: token ? { Authorization: `Bearer ${token}` } : {} });
  const calls = [];
  const mine = supabase(calls, { photo_backup_file: ok([{ user_id: USER, content_type: "image/jpeg" }]) });
  const r = await route(get(), e, null, mine);
  assert.equal(r.status, 200);
  assert.equal(r.headers.get("Content-Type"), "image/jpeg");
  assert.equal(r.headers.get("Cache-Control"), "private, max-age=3600");
  assert.deepEqual(new Uint8Array(await r.arrayBuffer()), JPEG);
  assert.equal(calls[0].auth, `Bearer ${TOKEN}`);
  // Someone else's, not stored yet, or Pro ended: the database returns no row.
  assert.equal((await route(get(), e, null, supabase([], { photo_backup_file: ok([]) }))).status, 404);
  assert.equal((await route(get(null), e, null, mine)).status, 401);
  assert.equal((await route(new Request(`${BASE}/api/photos/${UID}`, { method: "DELETE", headers: { Authorization: `Bearer ${TOKEN}` } }), e, null, mine)).status, 404);
});

test("the hourly purge deletes the files whose row is gone", async () => {
  const e = env();
  const other = "99999999-8888-7777-6666-555555555555";
  e.PHOTOS.objects.set(`${USER}/${UID}`, JPEG);
  e.PHOTOS.objects.set(`${USER}/${other}`, JPEG);
  const calls = [];
  const fetchImpl = supabase(calls, { photo_backup_purges_due: ok([`${USER}/${UID}`, "../../etc/passwd"]) });
  assert.equal(await purgePhotos(e, fetchImpl), 1);
  assert.deepEqual([...e.PHOTOS.objects.keys()], [`${USER}/${other}`]);
  assert.equal(calls[0].body.worker_key, KEY);
  assert.deepEqual(calls[1], { name: "photo_backup_purged", body: { worker_key: KEY, keys: [`${USER}/${UID}`] }, auth: "Bearer sb_publishable_x" });
  assert.equal(await purgePhotos(env({ REPORTS_KEY: undefined }), fetchImpl), 0);
});

test("the cron runs every purge, and one failing doesn't stop the other", async () => {
  const waits = [];
  const e = env({ REPORTS: undefined });
  const original = globalThis.fetch;
  globalThis.fetch = async () => new Response("[]", { status: 200 });
  try {
    await worker.scheduled({}, e, { waitUntil: (p) => waits.push(p) });
    const results = await Promise.all(waits);
    assert.equal(results.length, 1);
    assert.deepEqual(results[0].map((r) => r.status), ["fulfilled", "fulfilled", "fulfilled"]);
  } finally {
    globalThis.fetch = original;
  }
});
