import { test } from "node:test";
import assert from "node:assert/strict";
import { gzipSync } from "node:zlib";
import { readFile } from "node:fs/promises";
import worker from "../src/worker.js";
import { searchTrails, stateAt } from "../src/trails.js";
import { trailRoute } from "../src/trail-page.js";

const region = { code: "CO", name: "Colorado", path: "trails/2026-12/CO.ndjson.gz", bounds: [37, -109, 41, -102] };
const trail = (id, name, start, extra = {}) => ({ id, name, start, length_m: 1609.344, ascent_m: 100, difficulty: "MODERATE", shape: "LOOP", bounds: [start[0] - .01, start[1] - .01, start[0] + .01, start[1] + .01], ...extra });
const records = [
  trail("w1", "Royal Arch", [40, -105], { geometry: "abc", description: "A trail", aliases: ["w99"] }),
  trail("w2", "Royal Arch Loop", [39.9, -105]),
  trail("w3", "Royal Meadow", [39.8, -105]),
  trail("w4", "Bear Peak", [40.1, -105]),
];
records[1].shape = "POINT_TO_POINT";
records[1].difficulty = "HARD";
records[1].length_m = 5000;
records[1].ascent_m = 500;
const manifest = { format: "ridgeline-trails", regions: [region] };
const file = [ { format: "ridgeline-trails", region: "CO", count: records.length }, ...records, { poi: "p1" } ];
const gzip = gzipSync(file.map((r) => JSON.stringify(r)).join("\n") + "\n");
const calls = [];
const env = {
  MAPS: { get: async (path) => {
    calls.push(path);
    if (path === "trails/manifest.json") return { json: async () => manifest };
    if (path === region.path) return { body: new Blob([gzip]).stream() };
    return null;
  } },
};
const request = (path, method = "GET") => worker.fetch(new Request(`https://ridgelinegps.com${path}`, { method }), env);

test("trail state listing and name search read the published Android file and are public", async () => {
  const states = await request("/api/trails");
  assert.equal(states.status, 200);
  assert.deepEqual(await states.json(), { states: [{ code: "CO", name: "Colorado", bounds: region.bounds }] });
  const response = await request("/api/trails?state=CO&q=royal");
  assert.equal(response.status, 200);
  assert.equal(response.headers.get("cache-control"), "public, max-age=300");
  const result = await response.json();
  assert.deepEqual(result.trails.map((r) => r.id), ["w1", "w2", "w3"]);
  assert.equal(result.trails[0].verified, false);
  assert.equal("geometry" in result.trails[0], false);
  assert.equal(calls.filter((p) => p === region.path).length, 1);
  await request("/api/trails?state=CO&q=royal");
  assert.equal(calls.filter((p) => p === region.path).length, 1);
});

test("nearby results sort by distance and trail details include geometry and aliases", async () => {
  const nearby = await (await request("/api/trails?state=CO&lat=40.1&lon=-105")).json();
  assert.equal(nearby.trails[0].id, "w4");
  const detail = await request("/api/trails/CO/w99");
  assert.equal(detail.status, 200);
  const row = await detail.json();
  assert.equal(row.id, "w1");
  assert.equal(row.geometry, "abc");
  assert.equal(row.description, "A trail");
  assert.equal((await request("/api/trails/CO/w99")).status, 200);
  const head = await request("/api/trails/CO/w99", "HEAD");
  assert.equal(head.status, 200);
  assert.equal(await head.text(), "");
  assert.equal((await request("/api/trails/CO/w77")).status, 404);
});

test("invalid requests are rejected and failed data is explicit", async () => {
  assert.equal((await request("/api/trails?state=ZZ")).status, 404);
  assert.equal((await request("/api/trails?state=CO")).status, 400);
  assert.equal((await request("/api/trails?state=CO&q=abc&lat=100&lon=0")).status, 400);
  assert.equal((await request("/api/trails/CO/w1", "POST")).status, 405);
  assert.equal((await request("/api/trails/CO/bad")).status, 400);
  const broken = await worker.fetch(new Request("https://ridgelinegps.com/api/trails"), { MAPS: { get: async () => null } });
  assert.equal(broken.status, 200); // the manifest is cached from the earlier public requests
  const noData = await worker.fetch(new Request("https://ridgelinegps.com/api/trails?state=CO&q=missing"), { MAPS: { get: async () => null } });
  assert.equal(noData.status, 200); // cached state data remains valid
});

test("search and state inference handle exact, partial and overlapping bounds", () => {
  const rows = [{ id: "w1", name: "Royal Arch", start: [40, -105] }, { id: "w2", name: "Royal Arch Loop", start: [39.9, -105] }, { id: "w3", name: "Arch Royal", start: [40, -105] }];
  assert.deepEqual(searchTrails(rows, "royal arch").map((r) => r.id), ["w1", "w2", "w3"]);
  assert.deepEqual(searchTrails(rows, "royal arch", [39.9, -105]).map((r) => r.id), ["w1", "w2", "w3"]);
  assert.equal(stateAt([region, { code: "UT", bounds: [37, -114, 42, -109] }], [40, -105]), "CO");
});

test("trail filters apply difficulty, route type, maximum distance and maximum gain", async () => {
  const filtered = await (await request("/api/trails?state=CO&q=royal&difficulty=HARD&shape=LINE&maxDistance=4&maxGain=2000")).json();
  assert.deepEqual(filtered.trails.map((t) => t.id), ["w2"]);
  assert.equal((await (await request("/api/trails?state=CO&maxDistance=1&maxGain=100")).json()).trails.length, 0);
  assert.equal((await request("/api/trails?state=CO&difficulty=UNKNOWN")).status, 400);
  assert.equal((await request("/api/trails?state=CO&shape=BAD")).status, 400);
  assert.equal((await request("/api/trails?state=CO&maxDistance=-1")).status, 400);
  assert.equal((await request("/api/trails?state=CO&maxGain=Infinity")).status, 400);
  assert.equal((await (await request("/api/trails?state=CO&shape=LOOP")).json()).trails.length, 3);
});

test("trail profiles are canonical, rendered before delivery and do not expose their shell", async () => {
  const html = await readFile(new URL("../public/trail.html", import.meta.url), "utf8");
  const withAssets = { ...env, ASSETS: { fetch: async (req) => {
    assert.equal(new URL(req.url).pathname, "/trail");
    return new Response(html);
  } } };
  const page = (path) => worker.fetch(new Request(`https://ridgelinegps.com${path}`), withAssets);
  assert.deepEqual(trailRoute("/trails/CO/w1-royal-arch"), { state: "CO", id: "w1", slug: "royal-arch" });
  assert.deepEqual(trailRoute("/trails/CO/u42-unnamed"), { state: "CO", id: "u42", slug: "unnamed" });
  assert.deepEqual(trailRoute("/trails/CO/k43-park-track"), { state: "CO", id: "k43", slug: "park-track" });
  assert.equal(trailRoute("/trails/CO/bad"), null);
  const redirect = await page("/trails/CO/w1?from=map");
  assert.equal(redirect.status, 301);
  assert.equal(redirect.headers.get("location"), "/trails/CO/w1-royal-arch?from=map");
  const alias = await page("/trails/CO/w99");
  assert.equal(alias.headers.get("location"), "/trails/CO/w1-royal-arch");
  const response = await page("/trails/CO/w1-royal-arch");
  assert.equal(response.status, 200);
  assert.match(response.headers.get("content-security-policy"), /font-src 'self'/);
  assert.match(response.headers.get("permissions-policy"), /geolocation=\(self\)/);
  assert.equal(response.headers.get("cache-control"), "public, max-age=300");
  const text = await response.text();
  assert.match(text, /id="locate" class="embedded-locate"/);
  assert.match(text, /id="share-map" class="embedded-share"/);
  assert.match(text, /<title>Royal Arch · CO trail · Ridgeline GPS/);
  assert.match(text, /<h1>Royal Arch<\/h1>/);
  assert.match(text, /<dt>Elevation gain<\/dt><dd>328 ft<\/dd>/);
  assert.match(text, /<p>A trail<\/p>/);
  assert.match(text, /https:\/\/www.openstreetmap.org\/way\/1/);
  assert.match(text, /data-trail="[^"]+&quot;geometry&quot;:/);
  assert.ok(!text.includes("{{"));
  const missing = await page("/trails/CO/w77");
  assert.equal(missing.status, 404);
  assert.match(await missing.text(), /Trail not found/);
  assert.equal((await page("/trail")).status, 404);
  assert.equal((await page("/trail.html")).status, 404);
});
