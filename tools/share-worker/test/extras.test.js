/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
import { test } from "node:test";
import assert from "node:assert/strict";
import { route } from "../src/worker.js";
import { assetLinks } from "../src/line.js";
import { insidePolygon, npsAlerts, polygonsOf } from "../src/nps.js";

const BASE = "https://share.ridgelinegps.com";
const env = { SUPABASE_URL: "https://example.supabase.co", SUPABASE_KEY: "sb_publishable_x", NPS_API_KEY: "test-key" };
const get = (path, fetchImpl) => route(new Request(BASE + path), env, null, fetchImpl);

// A square park around (-119.5, 37.75) and a neighbour whose centre is nearer the test point but whose
// boundary doesn't hold it.
const square = (x0, y0, x1, y1) => ({ type: "Feature", geometry: { type: "Polygon", coordinates: [[[x0, y0], [x1, y0], [x1, y1], [x0, y1], [x0, y0]]] } });
const PARKS = {
  data: [
    { parkCode: "yose", fullName: "Yosemite National Park", latitude: "37.85", longitude: "-119.55" },
    { parkCode: "nbor", fullName: "Neighbour National Monument", latitude: "37.70", longitude: "-119.30" },
    { parkCode: "far", fullName: "Far Away Park", latitude: "44.4", longitude: "-110.6" },
  ],
};
const BOUNDARIES = { yose: square(-120, 37.5, -119.4, 38.2), nbor: { type: "FeatureCollection", features: [square(-119.35, 37.6, -119.2, 37.8)] } };
const ALERTS = {
  data: [
    { id: "a1", category: "Park Closure", title: "Mist Trail closed", description: "Rockfall.", url: "https://www.nps.gov/yose/x.htm", lastIndexedDate: "2026-12-07 10:00:00.0" },
    { id: "a2", category: "Information", title: "Shuttle times", description: "", url: "" },
    { id: "a3", category: "Caution", title: "Icy trails", description: "", url: "javascript:alert(1)" },
  ],
};

function nps(calls) {
  return async (url, init) => {
    calls.push({ url, key: init?.headers?.["X-Api-Key"] });
    const u = new URL(url);
    let body = null;
    if (u.pathname.endsWith("/parks")) body = PARKS;
    else if (u.pathname.includes("/mapdata/parkboundaries/")) body = BOUNDARIES[u.pathname.split("/").at(-1)] ?? null;
    else if (u.pathname.endsWith("/alerts")) body = ALERTS;
    return body ? new Response(JSON.stringify(body)) : new Response("not found", { status: 404 });
  };
}

function memoryCache() {
  const store = new Map();
  return {
    store,
    async match(request) {
      const hit = store.get(request.url);
      return hit ? new Response(hit) : undefined;
    },
    async put(request, response) {
      store.set(request.url, await response.text());
    },
  };
}

test("park alerts: the park whose boundary holds the point, closures and warnings only, cached", async () => {
  const calls = [];
  const cache = memoryCache();
  const url = new URL(`${BASE}/api/nps/alerts?lat=37.7123&lon=-119.4567`);
  const first = await npsAlerts(url, env, null, nps(calls), cache);
  assert.equal(first.status, 200);
  assert.deepEqual(first.body.park, { code: "yose", name: "Yosemite National Park" });
  assert.deepEqual(first.body.alerts.map((a) => [a.id, a.category]), [["a1", "Park Closure"], ["a3", "Caution"]]);
  assert.equal(first.body.alerts[1].url, null);
  assert.ok(calls.every((c) => c.key === "test-key"));
  // The key never lands in the cache's keys.
  assert.ok([...cache.store.keys()].every((k) => !k.includes("test-key")));

  const before = calls.length;
  await npsAlerts(url, env, null, nps(calls), cache);
  assert.equal(calls.length, before, "a second ask is answered from the cache");
});

test("park alerts: outside every park, unset key and bad input", async () => {
  const outside = await npsAlerts(new URL(`${BASE}/api/nps/alerts?lat=40.0&lon=-100.0`), env, null, nps([]), memoryCache());
  assert.deepEqual(outside.body, { park: null, alerts: [] });
  const noKey = await npsAlerts(new URL(`${BASE}/api/nps/alerts?lat=37.7&lon=-119.5`), { ...env, NPS_API_KEY: "" }, null, nps([]), memoryCache());
  assert.equal(noKey.status, 503);
  const bad = await npsAlerts(new URL(`${BASE}/api/nps/alerts?lat=x&lon=-119.5`), env, null, nps([]), memoryCache());
  assert.equal(bad.status, 400);
});

test("polygons in any GeoJSON wrapping, with holes", () => {
  const multi = { type: "MultiPolygon", coordinates: [[[[0, 0], [10, 0], [10, 10], [0, 10], [0, 0]], [[4, 4], [6, 4], [6, 6], [4, 6], [4, 4]]]] };
  const polys = polygonsOf({ data: [{ geometry: multi }] });
  assert.equal(polys.length, 1);
  assert.ok(insidePolygon(polys[0], [2, 2]));
  assert.ok(!insidePolygon(polys[0], [5, 5]));
  assert.ok(!insidePolygon(polys[0], [11, 5]));
});

test("shared trail and route pages are one fixed shell; others are 404", async () => {
  for (const path of ["/t/w73591190", "/r"]) {
    const response = await get(path);
    assert.equal(response.status, 200, path);
    assert.match(response.headers.get("Content-Security-Policy"), /connect-src 'self'/);
    assert.match(await response.text(), /\/static\/line\.js/);
  }
  for (const path of ["/t/../etc", "/t/W1", "/t/w1/x", "/r/x"]) assert.equal((await get(path)).status, 404, path);
});

test("group hike invites show the code; bad codes are 404", async () => {
  for (const [path, code] of [["/g/ABCD-EFGH", "ABCD-EFGH"], ["/g/abcdefgh", "ABCD-EFGH"], ["/g/2345-6789", "2345-6789"]]) {
    const response = await get(path);
    assert.equal(response.status, 200, path);
    assert.match(response.headers.get("Cache-Control"), /no-store/);
    assert.ok((await response.text()).includes(`<p class="code">${code}</p>`), path);
  }
  for (const path of ["/g/ABCD-EFG1", "/g/ABCDEFGHI", "/g/<script>", "/g", "/g/ABCD-EFGH/x", "/g/OOOO-0000"]) {
    assert.equal((await get(path)).status, 404, path);
  }
});

test("asset links list each package with its fingerprints, and skip bad entries", async () => {
  const fp = "B3:3F:36:45:96:EE:AA:4E:7E:09:C3:8D:16:FD:A9:1F:59:46:A2:DA:4F:A8:33:1C:F0:4B:84:10:70:5C:31:98";
  const links = assetLinks({ APP_LINKS: `com.example.app.debug=${fp} com.example.app=nope bad=${fp}` });
  assert.deepEqual(links, [{
    relation: ["delegate_permission/common.handle_all_urls"],
    target: { namespace: "android_app", package_name: "com.example.app.debug", sha256_cert_fingerprints: [fp] },
  }]);
  const response = await route(new Request(`${BASE}/.well-known/assetlinks.json`), { ...env, APP_LINKS: `com.example.app=${fp}` }, null);
  assert.equal(response.headers.get("Content-Type"), "application/json; charset=utf-8");
  assert.equal((await response.json())[0].target.package_name, "com.example.app");
});
