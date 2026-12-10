/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
import { test } from "node:test";
import assert from "node:assert/strict";
import { deflateRawSync, inflateRawSync } from "node:zlib";
import worker, { route } from "../src/worker.js";
import { cleanReport, newReportId, polylinePoints, purgeReports, stripJpeg, validReportId } from "../src/reports.js";
import { decodePolyline } from "../public/static/report-data.js";

const BASE = "https://share.ridgelinegps.com";
const KEY = "k".repeat(40);
// Two points near Boulder, as the app encodes them (6 decimals): (40.0, -105.3) and (40.01, -105.29).
const LINE = "__lhkA~`_zgE_pR_pR";

const REPORT = {
  v: 1,
  title: "  Mount Sanitas loop  ",
  start: 1_765_000_000,
  end: 1_765_010_000,
  zone: "America/Denver",
  units: "imperial",
  distance: 5200,
  ascent: 400,
  descent: 400,
  moving: 7200,
  segments: [LINE, LINE],
  moments: [
    { t: 1_765_000_000, kind: "start", text: "Start", at: [40.0, -105.3] },
    { t: 1_765_005_000, kind: "photo", text: "Photo", photo: 1 },
    { t: 1_765_005_001, kind: "photo", text: "Photo", photo: 7 },
    { t: 1_765_006_000, kind: "nonsense", text: "x" },
    { t: 1_765_007_000, kind: "summit", text: "<script>alert(1)</script>" },
  ],
  photos: [{ n: 1, t: 1_765_005_000, at: [40.005, -105.295] }, { n: 7 }],
  extra: "dropped",
};

function jpeg(...segments) {
  const parts = [[0xff, 0xd8]];
  for (const [marker, body] of segments) parts.push([0xff, marker, (body.length + 2) >> 8, (body.length + 2) & 0xff, ...body]);
  parts.push([0xff, 0xda, 0, 2, 1, 2, 3, 0xff, 0xd9]);
  return new Uint8Array(parts.flat());
}

function memoryBucket() {
  const objects = new Map();
  return {
    objects,
    async put(key, value) { objects.set(key, typeof value === "string" ? value : new Uint8Array(value)); },
    async get(key) {
      if (!objects.has(key)) return null;
      const v = objects.get(key);
      return { body: typeof v === "string" ? v : v, text: async () => v };
    },
    async list({ prefix }) {
      return { objects: [...objects.keys()].filter((k) => k.startsWith(prefix)).map((key) => ({ key })), truncated: false };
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
    if (reply) return reply;
    return new Response("null", { status: 200 });
  };
}

const env = (extra = {}) => ({ SUPABASE_URL: "https://example.supabase.co", SUPABASE_KEY: "sb_publishable_x", REPORTS: memoryBucket(), REPORTS_KEY: KEY, ...extra });

function upload(report, photos, token = "a".repeat(40)) {
  const form = new FormData();
  form.set("report", JSON.stringify(report));
  photos.forEach((p, i) => form.set(`photo${i + 1}`, new Blob([p], { type: "image/jpeg" }), `${i + 1}.jpg`));
  const request = new Request(`${BASE}/api/reports`, { method: "POST", body: form, headers: token ? { Authorization: `Bearer ${token}` } : {} });
  return request;
}

async function withLength(request) {
  // Node's Request doesn't set Content-Length for FormData; Cloudflare does.
  const body = await request.arrayBuffer();
  const headers = new Headers(request.headers);
  headers.set("Content-Length", String(body.byteLength));
  return new Request(request.url, { method: "POST", body, headers });
}

test("polylines are counted and decoded", () => {
  assert.equal(polylinePoints(LINE), 2);
  assert.equal(polylinePoints("abc"), -1);
  assert.equal(polylinePoints("<script>"), -1);
  const [a, b] = decodePolyline(LINE);
  assert.deepEqual(a, [-105.3, 40.0]);
  assert.ok(Math.abs(b[1] - 40.01) < 1e-9 && Math.abs(b[0] + 105.29) < 1e-9);
});

test("cleanReport keeps only what the page shows", () => {
  const r = cleanReport(REPORT, 1);
  assert.equal(r.title, "Mount Sanitas loop");
  assert.equal(r.extra, undefined);
  assert.equal(r.zone, "America/Denver");
  assert.deepEqual(r.moments.map((m) => m.kind), ["start", "photo", "photo", "summit"]);
  assert.equal(r.moments[1].photo, 1);
  assert.equal(r.moments[2].photo, undefined, "a photo that didn't come is dropped");
  assert.deepEqual(r.photos, [{ n: 1, t: 1_765_005_000, at: [40.005, -105.295] }]);
  assert.equal(cleanReport({ ...REPORT, zone: "../../etc" }, 0).zone, "UTC");
  assert.throws(() => cleanReport({ ...REPORT, v: 2 }, 0));
  assert.throws(() => cleanReport({ ...REPORT, title: " " }, 0));
  assert.throws(() => cleanReport({ ...REPORT, segments: ["abc"] }, 0));
  assert.throws(() => cleanReport({ ...REPORT, segments: [LINE.repeat(3000)] }, 0));
});

test("a free report survives the link's deflate and base64url", () => {
  const fragment = deflateRawSync(Buffer.from(JSON.stringify({ ...REPORT, photos: [] }))).toString("base64url");
  const back = cleanReport(JSON.parse(inflateRawSync(Buffer.from(fragment, "base64url")).toString()), 0);
  assert.equal(back.title, "Mount Sanitas loop");
  assert.equal(back.photos.length, 0);
});

test("stripJpeg removes EXIF, XMP and comments but keeps the image and colour profile", () => {
  const exif = [0x45, 0x78, 0x69, 0x66, 0, 0, 1, 2, 3];
  const input = jpeg([0xe0, [0x4a, 0x46]], [0xe1, exif], [0xe2, [9, 9]], [0xfe, [0x41]], [0xdb, [7, 7, 7]]);
  const out = stripJpeg(input);
  const hex = Buffer.from(out).toString("hex");
  assert.ok(!hex.includes("ffe1"), "APP1 (EXIF) gone");
  assert.ok(!hex.includes("fffe"), "comment gone");
  assert.ok(hex.includes("ffe0") && hex.includes("ffe2") && hex.includes("ffdb") && hex.includes("ffda"));
  assert.ok(hex.endsWith("ffd9"));
  assert.equal(stripJpeg(new Uint8Array([0x89, 0x50, 0x4e, 0x47])), null);
  assert.equal(stripJpeg(new Uint8Array([0xff, 0xd8, 0xff, 0xe1, 0xff, 0xff])), null, "a segment longer than the file");
});

test("ids are 16 base64url characters", () => {
  const ids = new Set(Array.from({ length: 50 }, newReportId));
  assert.equal(ids.size, 50);
  for (const id of ids) assert.ok(validReportId(id), id);
  assert.ok(!validReportId("../../etc/passwd"));
});

test("a Pro hiker stores a report: checked, stripped, report.json written last", async () => {
  const calls = [];
  const e = env();
  const response = await route(await withLength(upload(REPORT, [jpeg([0xe1, [1, 2, 3]])])), e, null, supabase(calls));
  assert.equal(response.status, 200);
  const { id, url } = await response.json();
  assert.ok(validReportId(id));
  assert.equal(url, `${BASE}/h/${id}`);
  assert.equal(calls[0].name, "create_trip_report");
  assert.equal(calls[0].auth, `Bearer ${"a".repeat(40)}`, "as the hiker, so Pro is checked for them");
  assert.equal(calls[0].body.photo_count, 1);
  assert.equal(calls[0].body.title, "Mount Sanitas loop");
  const keys = [...e.REPORTS.objects.keys()];
  assert.deepEqual(keys, [`reports/${id}/1.jpg`, `reports/${id}/report.json`]);
  assert.ok(!Buffer.from(e.REPORTS.objects.get(`reports/${id}/1.jpg`)).toString("hex").includes("ffe1"));
  assert.equal(JSON.parse(e.REPORTS.objects.get(`reports/${id}/report.json`)).extra, undefined);
});

test("storing is refused without a token, without Pro, past the limit, or with a bad photo", async () => {
  const e = env();
  assert.equal((await route(await withLength(upload(REPORT, [], null)), e, null, supabase([]))).status, 401);
  const notPro = supabase([], { create_trip_report: new Response(JSON.stringify({ code: "42501", message: "Trip report pages need Pro" }), { status: 403 }) });
  const r1 = await route(await withLength(upload(REPORT, [])), e, null, notPro);
  assert.equal(r1.status, 403);
  assert.deepEqual(await r1.json(), { error: "pro" });
  const limited = supabase([], { create_trip_report: new Response(JSON.stringify({ code: "54000" }), { status: 400 }) });
  assert.equal((await route(await withLength(upload(REPORT, [])), e, null, limited)).status, 429);
  const calls = [];
  assert.equal((await route(await withLength(upload(REPORT, [new Uint8Array([1, 2, 3, 4])])), e, null, supabase(calls))).status, 400);
  assert.equal((await route(await withLength(upload({ ...REPORT, v: 9 }, [])), e, null, supabase(calls))).status, 400);
  assert.equal(calls.length, 0, "nothing is created for a bad upload");
  assert.equal(e.REPORTS.objects.size, 0);
});

test("a report's files are served only while it's visible", async () => {
  const e = env();
  e.REPORTS.objects.set("reports/AAAAAAAAAAAAAAAA/report.json", JSON.stringify(cleanReport(REPORT, 1)));
  e.REPORTS.objects.set("reports/AAAAAAAAAAAAAAAA/1.jpg", jpeg());
  let visible = true;
  const fetchImpl = supabase([], { trip_report_visible: () => new Response(JSON.stringify(visible)) });
  const page = await route(new Request(`${BASE}/h/AAAAAAAAAAAAAAAA`), e, null, fetchImpl);
  assert.equal(page.status, 200);
  assert.match(page.headers.get("Content-Type"), /text\/html/);
  assert.ok(!(await page.text()).includes("Sanitas"), "the shell carries no report text");
  const json = await route(new Request(`${BASE}/api/report/AAAAAAAAAAAAAAAA`), e, null, fetchImpl);
  assert.equal(json.status, 200);
  assert.equal(JSON.parse(await json.text()).title, "Mount Sanitas loop");
  assert.equal((await route(new Request(`${BASE}/h/AAAAAAAAAAAAAAAA/1.jpg`), e, null, fetchImpl)).status, 200);
  assert.equal((await route(new Request(`${BASE}/h/AAAAAAAAAAAAAAAA/11.jpg`), e, null, fetchImpl)).status, 404);
  visible = false;
  assert.equal((await route(new Request(`${BASE}/api/report/AAAAAAAAAAAAAAAA`), e, null, fetchImpl)).status, 404);
  assert.equal((await route(new Request(`${BASE}/h/AAAAAAAAAAAAAAAA/1.jpg`), e, null, fetchImpl)).status, 404);
  assert.equal((await route(new Request(`${BASE}/h`), e, null, fetchImpl)).status, 200, "a free report's page");
  assert.equal((await route(new Request(`${BASE}/h/not-an-id`), e, null, fetchImpl)).status, 404);
});

test("reporting a problem sends a hash of the address, never the address", async () => {
  const calls = [];
  const request = new Request(`${BASE}/api/report/AAAAAAAAAAAAAAAA/flag`, {
    method: "POST",
    body: JSON.stringify({ reason: "offensive" }),
    headers: { "Content-Type": "application/json", "CF-Connecting-IP": "203.0.113.9" },
  });
  const response = await route(request, env(), null, supabase(calls, { flag_trip_report: new Response("false") }));
  assert.equal(response.status, 200);
  assert.equal(calls[0].name, "flag_trip_report");
  assert.equal(calls[0].body.worker_key, KEY);
  assert.match(calls[0].body.reporter, /^[0-9a-f]{64}$/);
  assert.ok(!JSON.stringify(calls[0].body).includes("203.0.113.9"));
  const bad = new Request(`${BASE}/api/report/AAAAAAAAAAAAAAAA/flag`, { method: "POST", body: JSON.stringify({ reason: "boring" }) });
  assert.equal((await route(bad, env(), null, supabase([]))).status, 400);
});

test("the hourly purge deletes deleted reports' files and says so", async () => {
  const e = env();
  e.REPORTS.objects.set("reports/AAAAAAAAAAAAAAAA/report.json", "{}");
  e.REPORTS.objects.set("reports/AAAAAAAAAAAAAAAA/1.jpg", "x");
  e.REPORTS.objects.set("reports/BBBBBBBBBBBBBBBB/report.json", "{}");
  const calls = [];
  const fetchImpl = supabase(calls, { trip_report_purges_due: new Response(JSON.stringify(["AAAAAAAAAAAAAAAA", "../bad"])) });
  assert.equal(await purgeReports(e, fetchImpl), 1);
  assert.deepEqual([...e.REPORTS.objects.keys()], ["reports/BBBBBBBBBBBBBBBB/report.json"]);
  assert.deepEqual(calls.at(-1), { name: "trip_report_purged", body: { worker_key: KEY, ids: ["AAAAAAAAAAAAAAAA"] }, auth: "Bearer sb_publishable_x" });
  assert.equal(typeof worker.scheduled, "function");
});
