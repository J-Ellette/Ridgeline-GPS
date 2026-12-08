// node --test test/
import { test } from "node:test";
import assert from "node:assert/strict";
import { route } from "../src/worker.js";
import { gpxFileName, planGpx, validToken } from "../src/plan.js";

const BASE = "https://share.ridgelinegps.com";
const TOKEN = "AbCdEfGhIjKlMnOpQrStUv-_";
const env = { SUPABASE_URL: "https://example.supabase.co", SUPABASE_KEY: "sb_publishable_test", MAPS: null };

const plan = {
  title: "Hall Ridge <loop>",
  hiker: "Sam",
  trailhead: { name: "Hall Ridge Road", lat: 39.1234567, lon: -122.7654321 },
  route: [[-122.76, 39.12], [-122.75, 39.13]],
  time_zone: "America/Los_Angeles",
  starts_at: "2026-12-06T16:00:00Z",
  return_by: "2026-12-07T01:00:00Z",
  alert_after_minutes: 60,
  contact_name: "Alex",
  instructions: null,
  status: "planned",
  back_at: null,
  overdue_alert_sent: false,
  live: true,
  positions: [[1796572800, 39.121, -122.761, 8.5]],
  last_received_at: "2026-12-06T17:00:05Z",
  now: "2026-12-06T17:01:00Z",
};

function supabase(result, calls = []) {
  return async (url, init) => {
    calls.push({ url, init });
    return new Response(JSON.stringify(result), { status: 200, headers: { "Content-Type": "application/json" } });
  };
}

const get = (path, fetchImpl) => route(new Request(BASE + path), env, null, fetchImpl);

test("tokens are 24 base64url characters", () => {
  assert.ok(validToken(TOKEN));
  for (const bad of ["", "short", `${TOKEN}x`, "AbCdEfGhIjKlMnOpQrStUv+/", "../../../../../etc/passwd", null]) {
    assert.ok(!validToken(bad), String(bad));
  }
});

test("the page is a fixed shell with strict headers", async () => {
  const response = await get(`/p/${TOKEN}`);
  assert.equal(response.status, 200);
  assert.match(response.headers.get("Content-Security-Policy"), /script-src 'self'/);
  assert.equal(response.headers.get("Referrer-Policy"), "no-referrer");
  assert.equal(response.headers.get("Cache-Control"), "no-store");
  assert.match(response.headers.get("X-Robots-Tag"), /noindex/);
  const html = await response.text();
  assert.match(html, /\/static\/share\.js/);
  assert.doesNotMatch(html, new RegExp(TOKEN));
  assert.equal((await get("/p/not-a-token")).status, 404);
});

test("the deletion page talks only to Supabase, and never fetches anything itself", async () => {
  const calls = [];
  const response = await get("/delete-account", supabase({}, calls));
  assert.equal(response.status, 200);
  const csp = response.headers.get("Content-Security-Policy");
  assert.match(csp, new RegExp(`connect-src ${new URL(env.SUPABASE_URL).origin};`));
  assert.match(csp, /script-src 'self';/);
  assert.match(csp, /frame-ancestors 'none'/);
  const html = await response.text();
  assert.match(html, /\/static\/delete-account\.js/);
  assert.match(html, new RegExp(`name="supabase-key" content="${env.SUPABASE_KEY}"`));
  assert.equal(calls.length, 0);
  assert.equal((await get("/delete-account/x")).status, 404);
});

test("the plan comes from shared_plan with the publishable key", async () => {
  const calls = [];
  const response = await get(`/api/plan/${TOKEN}?since=2026-12-06T16:30:00Z`, supabase(plan, calls));
  assert.equal(response.status, 200);
  assert.deepEqual(await response.json(), plan);
  assert.equal(calls[0].url, "https://example.supabase.co/rest/v1/rpc/shared_plan");
  assert.equal(calls[0].init.headers.apikey, "sb_publishable_test");
  assert.deepEqual(JSON.parse(calls[0].init.body), { token: TOKEN, since: "2026-12-06T16:30:00Z" });
});

test("an ended plan is a 404, and odd input is refused before Supabase", async () => {
  assert.equal((await get(`/api/plan/${TOKEN}`, supabase(null))).status, 404);
  const calls = [];
  assert.equal((await get(`/api/plan/${TOKEN}?since=yesterday`, supabase(plan, calls))).status, 400);
  assert.equal((await get(`/api/plan/bad`, supabase(plan, calls))).status, 404);
  assert.equal(calls.length, 0);
  assert.equal((await route(new Request(`${BASE}/api/plan/${TOKEN}`, { method: "POST" }), env, null, supabase(plan, calls))).status, 404);
});

test("GPX download", async () => {
  const response = await get(`/p/${TOKEN}/trip.gpx`, supabase(plan));
  assert.equal(response.status, 200);
  assert.match(response.headers.get("Content-Disposition"), /filename="hall-ridge-loop\.gpx"/);
  const gpx = await response.text();
  assert.match(gpx, /<name>Hall Ridge &lt;loop&gt;<\/name>/);
  assert.match(gpx, /<wpt lat="39\.123457" lon="-122\.765432"><name>Hall Ridge Road<\/name>/);
  assert.match(gpx, /<trk><name>Planned route<\/name><trkseg>\n {4}<trkpt lat="39\.120000" lon="-122\.760000"\/>/);
  assert.match(gpx, /<trkpt lat="39\.121000" lon="-122\.761000"><time>2026-12-06T16:00:00\.000Z<\/time><\/trkpt>/);
});

test("GPX without a route or track", () => {
  const gpx = planGpx({ ...plan, route: null, positions: [] });
  assert.doesNotMatch(gpx, /<trk>/);
  assert.equal(gpxFileName("!!!"), "trip-plan.gpx");
});

test("tile paths are checked before any read", async () => {
  for (const path of ["/tiles/us-2026-12b/15/0/0.mvt", "/tiles/us-2026-12b/2/4/0.mvt", "/tiles/../2/0/0.mvt", "/tiles/us/1/0/0.png"]) {
    assert.equal((await get(path)).status, 404, path);
  }
});

test("unknown paths", async () => {
  assert.equal((await get("/")).status, 200);
  assert.equal((await get("/nothing")).status, 404);
});
