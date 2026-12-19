import { test } from "node:test";
import assert from "node:assert/strict";
import { readFile } from "node:fs/promises";
import worker from "../src/worker.js";
import { ACCOUNT_CSP, MAP_CSP } from "../src/policy.js";
import { DESTINATIONS, US, findDestination, formatCoordinates, parseCoordinates, readView, trailFilters, trailPath, trailSlug, trailStateAt, trailStats, validCoordinate, viewUrl } from "../public/map-data.js";

const asset = (path) => new URL(`../public/${path}`, import.meta.url);
const env = { ASSETS: { fetch: async (req) => new Response(new URL(req.url).pathname, { headers: { "X-Content-Type-Options": "nosniff" } }) } };
const site = (path) => worker.fetch(new Request(`https://ridgelinegps.com${path}`), env);

test("the public map has its own shell and permits optional browser location", async () => {
  for (const path of ["/map", "/map/"]) {
    const response = await site(path);
    assert.equal(await response.text(), "/map");
    assert.equal(response.headers.get("content-security-policy"), MAP_CSP);
    assert.match(response.headers.get("permissions-policy"), /geolocation=\(self\)/);
  }
  const home = await site("/");
  assert.equal(home.headers.get("content-security-policy"), MAP_CSP);
  assert.equal(home.headers.get("permissions-policy"), null);
  assert.notEqual(MAP_CSP, ACCOUNT_CSP);
  assert.ok(!MAP_CSP.includes("supabase"));
  assert.ok(MAP_CSP.includes("worker-src 'self' blob:"));
  assert.ok(MAP_CSP.includes("font-src 'self'"));
  assert.ok(!MAP_CSP.includes("unsafe-eval"));
  assert.equal((await site("/account")).headers.get("content-security-policy"), ACCOUNT_CSP);
});

test("the map asks Cloudflare for the extensionless asset so HTML canonicalization cannot loop", async () => {
  const seen = [];
  const cloudflare = { ASSETS: { fetch: async (request) => {
    const path = new URL(request.url).pathname;
    seen.push(path);
    if (path.endsWith(".html")) return new Response(null, { status: 307, headers: { Location: path.slice(0, -5) } });
    return new Response("map shell");
  } } };
  for (const path of ["/map?lat=40", "/map/"]) {
    const response = await worker.fetch(new Request(`https://ridgelinegps.com${path}`), cloudflare);
    assert.equal(response.status, 200);
    assert.equal(await response.text(), "map shell");
  }
  assert.deepEqual(seen, ["/map", "/map"]);
});

test("the homepage and public map use the same real assets and do not advertise unsupported search or planning", async () => {
  const home = await readFile(asset("index.html"), "utf8");
  const map = await readFile(asset("map.html"), "utf8");
  assert.match(home, /href="\/map"/);
  assert.match(home, /id="home-map"/);
  assert.match(map, /id="public-map"/);
  assert.match(map, /id="trails-layer" type="checkbox" checked/);
  assert.match(map, /Find a trail, place or coordinates/);
  assert.match(map, /id="locate" class="map-locate" type="button" title="Locate me" aria-label="Locate me">◎<\/button>/);
  assert.match(map, /id="share-map" type="button" title="Copy a link to this map"/);
  assert.doesNotMatch(map, /id="reset-map"|Show the United States/);
  for (const html of [home, map]) {
    assert.match(html, /src="\/explore.js"/);
    assert.match(html, /href="\/static\/maplibre-gl\/maplibre-gl.css"/);
  }
});

test("the homepage distinguishes free Guardian Lite from standalone Guardian Pro", async () => {
  const home = await readFile(asset("index.html"), "utf8");
  assert.match(home, /<li><b>Guardian Lite:<\/b> free alerts for where you are now<\/li>/);
  assert.match(home, /<b>Guardian Pro<\/b> is separate: it will be available in the standalone Ridgeline GPS: Guardian app, not included with Outdoors Pro/);
  assert.match(home, /Guardian Lite is free; Guardian Pro will be available in this separate app/);
});

test("coordinates, map view and share URLs are validated and round-trip", () => {
  assert.deepEqual(parseCoordinates("40.34, -105.68"), { lat: 40.34, lon: -105.68, zoom: 13 });
  assert.deepEqual(parseCoordinates("  -41.5 ; 179.99 "), { lat: -41.5, lon: 179.99, zoom: 13 });
  for (const bad of ["12, 181", "86, 0", "12, nope", "12, 15, 22", "", "Infinity, 1"]) assert.equal(parseCoordinates(bad), null);
  assert.equal(validCoordinate(0, 0), true);
  assert.equal(validCoordinate(90, 0), false);
  assert.equal(findDestination("Yosemite"), DESTINATIONS[1]);
  assert.equal(findDestination("Tulsa"), DESTINATIONS[2]);
  assert.equal(findDestination("unknown"), null);
  assert.deepEqual(readView("?lat=40.34&lon=-105.68&z=10"), { lat: 40.34, lon: -105.68, zoom: 10 });
  assert.deepEqual(readView("?lat=0&lon=0&z=3"), { lat: 0, lon: 0, zoom: 3 });
  for (const bad of ["", "?lat=0&lon=0&z=90", "?lat=100&lon=1&z=8", "?lat=1&lon=2&z=no"]) assert.equal(readView(bad), US);
  const url = viewUrl("https://ridgelinegps.com/map?keep=1#main", { lat: 40.34, lon: -105.68, zoom: 10.12345 });
  assert.equal(url.searchParams.get("keep"), "1");
  assert.equal(url.hash, "#main");
  assert.equal(url.searchParams.get("z"), "10.12");
  assert.deepEqual(readView(url.search), { lat: 40.34, lon: -105.68, zoom: 10.12 });
  assert.equal(formatCoordinates(-1.25, -105.68), "1.2500° S, 105.6800° W");
});

test("trail state inference and stats use the app's published fields", () => {
  const states = [{ code: "CO", bounds: [37, -109, 41, -102] }, { code: "UT", bounds: [37, -114, 42, -109] }];
  assert.equal(trailStateAt(states, 40, -105), "CO");
  assert.equal(trailStateAt(states, 39, -112), "UT");
  assert.equal(trailStateAt(states, 20, -80), "");
  assert.equal(trailStats({ length: 1609.344, ascent: 100, difficulty: "MODERATE", shape: "LOOP" }), "1.0 mi · 328 ft gain · Moderate · Loop");
  assert.equal(trailStats({}), "");
});

test("trail profile links are stable and filters preserve only their supported values", () => {
  assert.equal(trailSlug("  John Muir & Élan! "), "john-muir-elan");
  assert.equal(trailPath("CO", "w1", "Royal Arch"), "/trails/CO/w1-royal-arch");
  assert.equal(trailPath("CO", "w1", "!!!"), "/trails/CO/w1");
  assert.deepEqual(trailFilters(new FormData()), {});
  const filters = new FormData();
  filters.set("difficulty", "HARD");
  filters.set("shape", "LINE");
  filters.set("unrelated", "x");
  assert.deepEqual(trailFilters(filters), { difficulty: "HARD", shape: "LINE" });
});
