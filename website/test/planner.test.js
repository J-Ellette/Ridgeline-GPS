import { test } from "node:test";
import assert from "node:assert/strict";
import { readFile } from "node:fs/promises";
import worker from "../src/worker.js";
import { MAP_CSP, PLANNER_CSP } from "../src/policy.js";
import { MAX_POINTS, accountPayload, accountRoute, distance, draft, editableAccountRoute, encodeLine, exportGpx, importGpx, point, routeBounds, routeGeojson } from "../public/planner-data.js";
import { PlannerSync } from "../public/planner-sync.js";
import { decodeLines } from "../public/account-js/data.js";
import { safeNext } from "../public/account-js/session.js";
import { CLIMB_THRESHOLD, ElevationSampler, MAX_SAMPLES, decodeTerrain, elevationChart, elevationStats, elevationZoom, profilePositions, sampleElevation, terrainPixel, terrainTile } from "../public/planner-elevation.js";
import { PACES, formatMovingTime, hikingPace, movingTime, profileGrades, speedKmh } from "../public/planner-time.js";
import { AI_ROUTE_SEARCH_ENABLED, setupRouteSearch } from "../public/planner-ai.js";

const asset = (path) => new URL(`../public/${path}`, import.meta.url);

test("planner serves extensionless with the map policy and links from the public map", async () => {
  const seen = [];
  const env = { ASSETS: { fetch: async (request) => { const path = new URL(request.url).pathname; seen.push(path); if (path.endsWith(".html")) return new Response(null, { status: 307, headers: { Location: path.slice(0, -5) } }); return new Response("planner"); } } };
  for (const path of ["/plan?lat=40", "/plan/"]) {
    const r = await worker.fetch(new Request(`https://ridgelinegps.com${path}`), env);
    assert.equal(r.status, 200); assert.equal(await r.text(), "planner"); assert.equal(r.headers.get("content-security-policy"), PLANNER_CSP);
    assert.equal(r.headers.get("referrer-policy"), "no-referrer"); assert.equal(r.headers.get("cache-control"), "no-cache");
    assert.equal(r.headers.get("permissions-policy"), "camera=(), microphone=(), geolocation=(self)");
  }
  assert.ok(PLANNER_CSP.includes("supabase")); assert.ok(PLANNER_CSP.includes("font-src 'self'")); assert.ok(!MAP_CSP.includes("supabase"));
  assert.deepEqual(seen, ["/plan", "/plan"]);
  const page = await readFile(asset("plan.html"), "utf8");
  assert.match(page, /id="planner-pro-limits" hidden>Outdoors Pro · 5 AI route generations per day, shared with Android\. Limit resets at 00:00 UTC\./);
  assert.match(page, /id="ai-planner" class="panel-section" hidden/);
  assert.doesNotMatch(page, /Web trail snapping is planned separately/);
  assert.match(page, /straight lines, not trail snapping/); assert.match(page, /Sign in to save routes to your account and sync them to your phone/);
  assert.match(page, /id="ai-submit" class="planner-action" type="submit">Find hikes/);
  assert.match(page, /id="locate" class="map-locate" type="button" title="Locate me" aria-label="Locate me" disabled>◎<\/button>/);
  assert.match(page, /id="share-map" type="button" title="Copy a link to this map" aria-label="Copy a link to this map" disabled>↗<\/button>/);
  assert.doesNotMatch(page, /id="reset-map"|Show the United States/);
  assert.match(page, /Use Locate me or center the map on your search area/);
  assert.match(page, /id="gpx-file"/);
  assert.match(page, /id="save-route"/); assert.match(page, /id="account-routes"/);
  assert.match(page, /id="elevation-chart"/); assert.match(page, /id="retry-elevation"/);
  assert.match(page, /id="pace"/); assert.match(page, /id="moving-time"/);
  assert.equal(safeNext("/plan"), "/plan"); assert.equal(safeNext("/plan?route=abc-123"), "/plan?route=abc-123"); assert.equal(safeNext("/plan?route=abc&next=evil"), null);
  assert.match(await readFile(asset("map.html"), "utf8"), /href="\/plan" id="open-planner"/);
  assert.match(await readFile(asset("index.html"), "utf8"), /href="\/plan"/);
  assert.match(await readFile(asset("index.html"), "utf8"), /sign in to sync routes to the Android app/);
});

test("waypoint labels take the available width while only the remove button has a fixed width", async () => {
  const css = await readFile(asset("planner.css"), "utf8");
  const rule = (selector) => css.split("}").find((part) => part.includes(selector))?.split("{")[1] ?? "";
  assert.doesNotMatch(rule(".waypoints button {"), /\bwidth\s*:/);
  assert.match(rule(".waypoints li > div > button:first-child"), /flex:\s*1/);
  assert.match(rule(".waypoints li > div > button:last-child"), /flex:\s*0 0 34px/);
  assert.match(rule(".waypoints li > div > button:last-child"), /width:\s*34px/);
});

test("AI search and candidate buttons share the existing planner button style", async () => {
  const css = await readFile(asset("planner.css"), "utf8");
  const js = await readFile(asset("planner-ai.js"), "utf8");
  const rule = (selector) => css.split("}").find((part) => part.includes(selector))?.split("{")[1] ?? "";
  assert.match(rule(".planner-actions button, .waypoints button, .planner-action {"), /background: #274238; color: var\(--snow\); border: 1px solid #537264; border-radius: 6px; padding: 6px 9px; font: inherit; font-size: 13px; cursor: pointer/);
  assert.match(rule(".planner-actions button:hover, .waypoints button:hover, .planner-action:hover"), /border-color: var\(--expedition\)/);
  assert.match(rule(".planner-actions button:disabled, .planner-action:disabled"), /opacity: \.45; cursor: not-allowed/);
  assert.match(js, /button\.className = "planner-action"/);
});

test("paused AI does not initialize its panel or call availability", async () => {
  assert.equal(AI_ROUTE_SEARCH_ENABLED,false);
  await setupRouteSearch(null,null,null);
});

test("drafts reject invalid coordinates and limit points; distance and geometry are explicit", () => {
  assert.equal(point(86, 0), null); assert.equal(point(0, 181), null); assert.equal(point(null, 0), null);
  assert.deepEqual(draft({ name: "A", points: [{ lat: 0, lon: 0 }, { lat: 0, lon: 1, name: "End" }] }), { name: "A", points: [{ lat: 0, lon: 0 }, { lat: 0, lon: 1, name: "End" }] });
  assert.throws(() => draft({ points: [{ lat: 0, lon: 181 }] }), /coordinates/);
  assert.throws(() => draft({ points: Array(MAX_POINTS + 1).fill({ lat: 0, lon: 0 }) }), /draft/);
  assert.equal(distance([]), 0);
  assert.ok(Math.abs(distance([{ lat: 0, lon: 0 }, { lat: 0, lon: 1 }]) - 111195) < 5);
  assert.deepEqual(routeBounds([{ lat: 2, lon: -3 }, { lat: -1, lon: 4 }]), [[-3, -1], [4, 2]]);
  assert.deepEqual(routeGeojson([{ lat: 2, lon: -3 }]).features.map((f) => f.geometry.type), ["Point"]);
  assert.deepEqual(routeGeojson([{ lat: 2, lon: -3 }, { lat: -1, lon: 4 }]).features.map((f) => f.geometry.type), ["LineString", "Point", "Point"]);
});

test("GPX export and import preserve route names and coordinates and escape content", () => {
  const route = { name: `A & <B> "C"`, points: [{ lat: 40.1, lon: -105.2, name: "Start & end" }, { lat: 40.2, lon: -105.3 }] };
  const gpx = exportGpx(route);
  assert.match(gpx, /A &amp; &lt;B&gt; &quot;C&quot;/);
  assert.match(gpx, /Start &amp; end/);
  assert.deepEqual(importGpx(gpx), route);
  assert.throws(() => exportGpx({ points: [] }), /at least two/);
});

test("GPX import prefers routes, supports namespaced tracks and standalone waypoints, and reports invalid files", () => {
  const wrap = (body) => `<gpx xmlns="http://www.topografix.com/GPX/1/1">${body}</gpx>`;
  const track = `<ns:trk><ns:name>Track</ns:name><ns:trkseg><ns:trkpt lat="1" lon="2"/><ns:trkpt lat="3" lon="4"/></ns:trkseg></ns:trk>`;
  assert.deepEqual(importGpx(wrap(track)), { name: "Track", points: [{ lat: 1, lon: 2 }, { lat: 3, lon: 4 }] });
  assert.deepEqual(importGpx(wrap(`<wpt lat="1" lon="2"/><wpt lat="3" lon="4"/>`)), { name: "Imported route", points: [{ lat: 1, lon: 2 }, { lat: 3, lon: 4 }] });
  const route = `<rte><name>Route</name><rtept lat="5" lon="6"/><rtept lat="7" lon="8"/></rte>`;
  assert.equal(importGpx(wrap(`${track}${route}`)).name, "Route");
  assert.throws(() => importGpx("nope"), /not a supported GPX/);
  assert.throws(() => importGpx(wrap(`<wpt lat="1" lon="2"/>`)), /at least two/);
  assert.throws(() => importGpx(wrap(`<wpt lat="" lon="2"/><wpt lat="3" lon="4"/>`)), /invalid coordinates/);
  assert.throws(() => importGpx(wrap(`<wpt lat="1" lon="2"/><wpt lat="3" lon="181"/>`)), /invalid coordinates/);
  assert.throws(() => importGpx(`<!DOCTYPE gpx><gpx>${route}</gpx>`), /not a supported GPX/);
});

test("planner routes encode Android's exact polyline and save compatible manual legs", () => {
  const points = [{ lat: 38.5, lon: -120.2 }, { lat: 40.7, lon: -120.95, name: "End" }];
  assert.equal(encodeLine(points), "_izlhA~rlgdF_{geC~ywl@");
  const payload = accountPayload({ name: "Manual", points }, null, 123);
  assert.equal(payload.geometry, "_izlhA~rlgdF_{geC~ywl@");
  assert.equal(payload.mode, "STRAIGHT_LINE"); assert.equal(payload.created, 123); assert.equal(payload.updated, 123);
  assert.equal(payload.waypoints[1].legSource, "STRAIGHT"); assert.equal(payload.waypoints[1].legMode, "STRAIGHT_LINE");
  assert.equal(payload.waypoints[1].legLine, encodeLine(points)); assert.deepEqual(payload.stages, []);
  assert.deepEqual(decodeLines(payload.geometry), [[[-120.2, 38.5], [-120.95, 40.7]]]);
  assert.equal(editableAccountRoute(payload), true);
  const changed = accountPayload({ name: "Manual", points: [{ lat: 38.5, lon: -120.2 }, { lat: 41, lon: -121 }] }, { ...payload, ascent: 42 }, 456);
  assert.equal(changed.created, 123); assert.equal(changed.updated, 456); assert.equal(changed.ascent, 0);
  assert.equal(accountPayload({ name: "Renamed", points }, { ...payload, ascent: 42 }, 456).ascent, 42);
});

test("phone routes with snapped legs or stages open as copies and never silently replace their originals", () => {
  const points = [{ lat: 38.5, lon: -120.2 }, { lat: 39, lon: -120.5 }, { lat: 40.7, lon: -120.95 }];
  const row = { uid: "abc-123", updated_at: "2026-12-18T00:00:00Z", payload: { name: "Phone", mode: "SNAP_TO_TRAILS", geometry: encodeLine(points), waypoints: [{ order: 0, lat: points[0].lat, lon: points[0].lon, name: "Start" }, { order: 1, lat: points[2].lat, lon: points[2].lon }], stages: [{ name: "Day 1" }] } };
  const opened = accountRoute(row, decodeLines);
  assert.equal(opened.editable, false); assert.equal(opened.route.account, undefined);
  assert.deepEqual(opened.route.points, [{ ...points[0], name: "Start" }, points[1], points[2]]);
  assert.equal(editableAccountRoute(row.payload), false);
  assert.throws(() => accountRoute({ ...row, payload: { ...row.payload, geometry: `${encodeLine(points)} ${encodeLine(points)}` } }, decodeLines), /disconnected/);
  assert.throws(() => accountRoute({ ...row, payload: { ...row.payload, geometry: "" } }, decodeLines), /no readable geometry/);
  const simple = accountPayload({ name: "Phone", points: [points[0], points[2]] });
  assert.equal(accountRoute({ ...row, payload: simple }, decodeLines).editable, true);
});

test("account sync saves once, conditionally edits, and reports conflicts and Free limits without claiming success", async () => {
  const calls = [], uid = "abc-123", updated = "2026-12-18T00:00:00Z";
  let current = null, reply = [{ uid, updated_at: updated }];
  const session = { url: "https://account.example", rows: async (query) => { calls.push(query); return current ? [current] : []; }, request: async (url, init) => { calls.push([url, init]); return { status: 200, json: async () => reply }; } };
  const sync = new PlannerSync(session), points = [{ lat: 38.5, lon: -120.2 }, { lat: 40.7, lon: -120.95 }];
  const saved = await sync.save({ name: "New", points }, uid, 123);
  assert.deepEqual(saved.account, { uid, updated });
  assert.equal(calls[0][1].method, "POST"); assert.equal(JSON.parse(calls[0][1].body).uid, uid);
  current = { uid, updated_at: updated, payload: accountPayload({ name: "New", points }, null, 123) };
  await sync.save(saved, uid, 456);
  assert.equal(calls[2][1].method, "PATCH"); assert.match(calls[2][0], /updated_at=eq/);
  current = { ...current, updated_at: "2026-12-18T01:00:00Z" };
  await assert.rejects(sync.save(saved, uid, 456), /changed elsewhere/);
  reply = [];
  await assert.rejects(sync.save({ name: "New", points }, uid, 456), /100 routes/);
  assert.throws(() => accountPayload({ points: [] }), /at least two/);
});

test("elevation samples the route evenly and uses Android's zoom and three-metre climb threshold", () => {
  const points = [{ lat: 0, lon: 0 }, { lat: 0, lon: 0.01 }];
  const samples = profilePositions(points);
  assert.equal(samples.length, 46); assert.equal(samples[0].at, 0); assert.equal(samples.at(-1).at, distance(points));
  assert.equal(profilePositions(points, 25, 3).length, 3);
  assert.equal(profilePositions([{ lat: 0, lon: 0 }, { lat: 0, lon: 0 }]).length, 0);
  assert.equal(profilePositions([{ lat: 0, lon: 0 }, { lat: 0, lon: 1 }], 25, MAX_SAMPLES).length, MAX_SAMPLES);
  assert.deepEqual([elevationZoom(100000), elevationZoom(100001), elevationZoom(400001), elevationZoom(2000000)], [13, 12, 11, 9]);
  assert.equal(CLIMB_THRESHOLD, 3);
  assert.deepEqual(elevationStats([100, 102, 105, 103, 99, 101].map((ele) => ({ ele }))), { ascent: 5, descent: 6, min: 99, max: 105 });
  assert.deepEqual(terrainPixel(0, 0, 0), { x: 256, y: 256 });
  assert.deepEqual(terrainTile(0, 0, 0), { z: 0, x: 0, y: 0 });
});

test("Terrarium pixels decode and bilinearly sample the 512-to-256 Android grid", () => {
  const rgba = new Uint8ClampedArray(4 * 4 * 4);
  for (let y = 0; y < 4; y++) for (let x = 0; x < 4; x++) {
    const i = (y * 4 + x) * 4, ele = x < 2 ? 100 : 200;
    rgba[i] = 128; rgba[i + 1] = ele; rgba[i + 2] = 0; rgba[i + 3] = 255;
  }
  // 128*256 + G - 32768 is G at 128 red.
  const tile = { z: 0, x: 0, y: 0, ...decodeTerrain(rgba, 4) };
  assert.deepEqual([...tile.grid], [100, 200, 100, 200]);
  assert.equal(sampleElevation(tile, 0, 0), 150);
  rgba[3] = 0; rgba[7] = 0; rgba[19] = 0; rgba[23] = 0;
  assert.equal(Number.isNaN(decodeTerrain(rgba, 4).grid[0]), true);
  assert.equal(decodeTerrain(rgba, 4).grid[1], 200);
  assert.throws(() => decodeTerrain(new Uint8ClampedArray(3)), /Invalid terrain tile/);
});

test("elevation profiles retry coarser tiles and chart and sync only use measured values", async () => {
  const calls = [], points = [{ lat: 40, lon: -105 }, { lat: 40.01, lon: -105.01 }];
  const sampler = new ElevationSampler(async (tile) => {
    calls.push(tile.z);
    if (tile.z === 13) return null;
    return { size: 2, grid: new Float32Array([100, 100, 100, 100]) };
  });
  const profile = await sampler.profile(points);
  assert.equal(profile.points.length, profilePositions(points).length); assert.equal(profile.ascent, 0); assert.equal(profile.min, 100);
  assert.ok(calls.includes(13)); assert.ok(calls.includes(12)); assert.ok(calls.length <= 4);
  const chart = elevationChart(profile.points);
  assert.match(chart.line, /^M8.0,50.0/); assert.match(chart.area, /L272.0,92 L8.0,92 Z/);
  const geometry = encodeLine(points);
  const saved = accountPayload({ name: "Measured", points, elevation: { geometry, ascent: 22, descent: 12 } });
  assert.equal(saved.ascent, 22); assert.equal(saved.descent, 12);
  assert.equal(accountPayload({ name: "Changed", points: [points[0], { lat: 41, lon: -105 }], elevation: { geometry, ascent: 22, descent: 12 } }).ascent, 0);
  assert.equal(draft({ name: "Measured", points, elevation: { geometry, ascent: 22, descent: 12 } }).elevation.ascent, 22);
  const unavailable = new ElevationSampler(async () => null);
  await assert.rejects(unavailable.profile(points), /unavailable/);
});

test("moving time matches Android paces and Tobler grades, with a 100 m window", () => {
  assert.deepEqual(PACES, { relaxed: { label: "Relaxed", speed: 3.2 }, average: { label: "Average", speed: 4 }, brisk: { label: "Brisk", speed: 4.8 } });
  assert.equal(hikingPace("invalid"), "average");
  assert.equal(movingTime(4000, "average"), 3600);
  assert.equal(movingTime(4000, "brisk"), 3000);
  assert.equal(movingTime(4000, "relaxed"), 4500);
  assert.ok(speedKmh(-0.05, "average") > speedKmh(0, "average"));
  const flat = Array.from({ length: 161 }, (_, i) => ({ at: i * 25, ele: 1600 }));
  const up = flat.map((p) => ({ ...p, ele: 1600 + p.at * 0.15 }));
  assert.equal(movingTime(4000, "average", { points: flat }), 3600);
  assert.ok(movingTime(4000, "average", { points: up }) > 3600);
  assert.ok(movingTime(4000, "average", { points: up }) > movingTime(4000, "average", { points: up.map((p) => ({ ...p, ele: 2200 - p.ele })) }));
  assert.ok(Math.abs(profileGrades(up)[0] - 0.15) < 1e-10);
  assert.equal(formatMovingTime(59), "< 1 min"); assert.equal(formatMovingTime(60), "1 min"); assert.equal(formatMovingTime(3605), "1 h 00 min");
});

test("moving time never drops missing terrain spans and keeps a flat fallback", () => {
  const points = [{ at: 100, ele: 100 }, { at: 200, ele: 100 }, { at: 400, ele: 100 }];
  assert.equal(movingTime(500, "average", { points, missing: 1, spacing: 100 }), 450);
  assert.equal(movingTime(0), 0); assert.equal(movingTime(500, "invalid"), 450);
});
