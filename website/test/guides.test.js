import { test } from "node:test";
import assert from "node:assert/strict";
import { gzipSync } from "node:zlib";
import { readFile } from "node:fs/promises";
import worker from "../src/worker.js";
import { guideApi, isFreeJourney } from "../src/guides.js";
import { encodeLine } from "../public/planner-data.js";
import { safeNext } from "../public/account-js/session.js";

const points = [{ lat: 40, lon: -105 }, { lat: 40.1, lon: -105.1 }];
const route = { id: "at", name: "Appalachian Trail", official_name: "Appalachian National Scenic Trail", start: [40, -105], length_m: 1609.344, ascent_m: 100, descent_m: 90, bounds: [40, -105.1, 40.1, -105], agency_match: .9, sections: [{ name: "Georgia", trail_id: "r1", length_m: 1609.344, ascent_m: 100, descent_m: 90, gap_before_m: 0, geometry: encodeLine(points) }], towns: [{ name: "Trail Town", along_m: 100, off_m: 500, services: { GROCERY: { name: "Shop" } } }] };
const journey = (id, pro) => ({ id, title: pro ? "A Pro Journey" : "A Free Journey", author: "A Writer", book: "A Public Book", published: 1900, year: 1880, travelled: "1880", method: "foot", categories: ["JOHN_MUIR"], summary: "A real story <not markup>", pro, stops: [{ id: "a", name: "Start", date: "1880", at: [40, -105], passage: "A public-domain passage" }], segments: [{ from: "a", to: "b", tier: "approximate", line: [[40, -105], [40.1, -105.1]] }], walkToday: { name: "Walk today", note: "A short walk", points: [{ name: "Start", at: [40, -105] }, { name: "End", at: [40.1, -105.1] }] } });
const manifest = { format: "ridgeline-trails", long_distance: { path: "trails/test/long-distance.ndjson.gz", routes: [{ id: route.id, name: route.name, length_m: route.length_m }] } };
const history = { format: "ridgeline-journeys", format_version: 2, path: "journeys/v2/test.json.gz", count: 4 };
const gzip = (value) => gzipSync(value);
const env = {
  MAPS: { get: async (path) => {
    if (path === "trails/manifest.json") return { json: async () => manifest };
    if (path === manifest.long_distance.path) return { body: new Blob([gzip(`${JSON.stringify({ format: "ridgeline-long-distance", count: 1 })}\n${JSON.stringify(route)}\n`)]).stream() };
    if (path === "journeys/v2/manifest.json") return { json: async () => history };
    if (path === history.path) return { body: new Blob([gzip(JSON.stringify({ journeys: [journey("muir-thousand-mile-walk", false), journey("pro-journey", true), journey("not-in-v1", false), journey("unmarked", undefined)] }))]).stream() };
    return null;
  } },
  ASSETS: { fetch: async (request) => {
    const path = new URL(request.url).pathname;
    if (path === "/guides" || path === "/guide") return new Response(await readFile(new URL(`../public${path}.html`, import.meta.url), "utf8"));
    return new Response("Not found", { status: 404 });
  } },
};
const request = (path, headers) => worker.fetch(new Request(`https://ridgelinegps.com${path}`, { headers }), env);

test("guide directories render published routes and historical previews before delivery", async () => {
  const page = await request("/guides");
  assert.equal(page.status, 200); assert.match(page.headers.get("content-security-policy"), /font-src 'self'/);
  const html = await page.text();
  assert.match(html, /Appalachian Trail/); assert.match(html, /A Free Journey/); assert.match(html, /A Pro Journey/);
  assert.match(html, /id="guide-search"/); assert.doesNotMatch(html, /A public-domain passage/);
  const historical = await request("/historical");
  assert.match(await historical.text(), /Historical journeys/);
  assert.equal((await request("/guides/long-trails")).headers.get("location"), "/guides#long-trails");
  assert.equal((await request("/guide.html")).status, 404);
  const sitemap = await request("/sitemap.xml");
  assert.equal(sitemap.status, 200); assert.match(await sitemap.text(), /\/historical\/pro-journey/);
});

test("long-trail guides have canonical URLs, sections, towns, map data and GPX", async () => {
  const redirect = await request("/guides/long-trails/at");
  assert.equal(redirect.status, 301); assert.equal(redirect.headers.get("location"), "/guides/long-trails/at-appalachian-trail");
  const page = await request("/guides/long-trails/at-appalachian-trail");
  const html = await page.text(); assert.match(html, /Georgia/); assert.match(html, /Trail Town/); assert.match(html, /1.0 mi/); assert.doesNotMatch(html, /undefined/);
  assert.match(html, /id="locate" class="embedded-locate"/);
  assert.match(html, /id="share-map" class="embedded-share"/);
  assert.match(page.headers.get("permissions-policy"), /geolocation=\(self\)/);
  const data = await (await request("/api/guides/long-trails/at")).json();
  assert.equal(data.sections[0].name, "Georgia"); assert.deepEqual(data.lines[0][0], [-105, 40]);
  const gpx = await request("/api/guides/long-trails/at/gpx");
  assert.match(gpx.headers.get("content-type"), /gpx/); assert.match(await gpx.text(), /<trkseg><trkpt lat="40" lon="-105"/);
  assert.equal((await request("/api/guides/long-trails/missing")).status, 404);
});

test("historical guides keep Pro content gated while free journeys are public", async () => {
  const free = await request("/historical/muir-thousand-mile-walk");
  assert.match(await free.text(), /A public-domain passage/);
  const pro = await request("/historical/pro-journey");
  const html = await pro.text(); assert.match(html, /Part of the Pro collection/); assert.doesNotMatch(html, /A public-domain passage/); assert.doesNotMatch(html, /id="guide-action"/);
  const publicApi = await request("/api/guides/historical/pro-journey");
  assert.deepEqual(await publicApi.json(), { journey: { kind: "historical", id: "pro-journey", title: "A Pro Journey", author: "A Writer", book: "A Public Book", published: 1900, year: 1880, travelled: "1880", method: "foot", categories: ["JOHN_MUIR"], summary: "A real story <not markup>", pro: true }, access: "pro" });
  const get = async (url, init) => { assert.match(url, /rpc\/is_pro/); assert.equal(init.headers.Authorization, "Bearer pro"); return Response.json(true); };
  const full = await guideApi(new Request("https://ridgelinegps.com/api/guides/historical/pro-journey", { headers: { Authorization: "Bearer pro" } }), env, get);
  assert.equal(full.status, 200); assert.equal((await full.json()).journey.stops[0].passage, "A public-domain passage");
  const denied = await guideApi(new Request("https://ridgelinegps.com/api/guides/historical/pro-journey/gpx"), env, get);
  assert.equal(denied.status, 403);
  const freeAccount = await guideApi(new Request("https://ridgelinegps.com/api/guides/historical/pro-journey/gpx", { headers: { Authorization: "Bearer free" } }), env, async () => Response.json(false));
  assert.equal(freeAccount.status, 403);
  const download = await guideApi(new Request("https://ridgelinegps.com/api/guides/historical/pro-journey/gpx", { headers: { Authorization: "Bearer pro" } }), env, get);
  assert.equal(download.headers.get("cache-control"), "private, no-store"); const text = await download.text(); assert.match(text, /Walk today/); assert.match(text, /<wpt lat="40" lon="-105"/); assert.doesNotMatch(text, /<trk>/);
  assert.equal(safeNext("/historical/pro-journey"), "/historical/pro-journey");
});

test("only the exact nine Android v1 journeys are Free, and missing or new flags fail closed", async () => {
  const v1 = JSON.parse(await readFile(new URL("../../tools/historic/v1/journeys.json", import.meta.url), "utf8"));
  assert.equal(v1.journeys.length, 9);
  for (const j of v1.journeys) assert.equal(isFreeJourney({ ...j, pro: false }), true, j.id);
  assert.equal(isFreeJourney({ id: "muir-thousand-mile-walk" }), false);
  assert.equal(isFreeJourney({ id: "not-in-v1", pro: false }), false);
  assert.equal(isFreeJourney({ id: "unmarked" }), false);
  for (const id of ["not-in-v1", "unmarked"]) {
    const page = await request(`/historical/${id}`);
    const html = await page.text(); assert.match(html, /Part of the Pro collection/); assert.doesNotMatch(html, /id="guide-action"/);
    assert.equal((await request(`/api/guides/historical/${id}/gpx`)).status, 403);
  }
  const free = await request("/api/guides/historical/muir-thousand-mile-walk/gpx");
  assert.equal(free.status, 200);
});
