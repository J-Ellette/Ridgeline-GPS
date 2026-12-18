import { test } from "node:test";
import assert from "node:assert/strict";
import { readFile } from "node:fs/promises";
import worker from "../src/worker.js";
import { MAP_CSP, PLANNER_CSP } from "../src/policy.js";
import { MAX_POINTS, accountPayload, accountRoute, distance, draft, editableAccountRoute, encodeLine, exportGpx, importGpx, point, routeBounds, routeGeojson } from "../public/planner-data.js";
import { PlannerSync } from "../public/planner-sync.js";
import { decodeLines } from "../public/account-js/data.js";
import { safeNext } from "../public/account-js/session.js";

const asset = (path) => new URL(`../public/${path}`, import.meta.url);

test("planner serves extensionless with the map policy and links from the public map", async () => {
  const seen = [];
  const env = { ASSETS: { fetch: async (request) => { const path = new URL(request.url).pathname; seen.push(path); if (path.endsWith(".html")) return new Response(null, { status: 307, headers: { Location: path.slice(0, -5) } }); return new Response("planner"); } } };
  for (const path of ["/plan?lat=40", "/plan/"]) {
    const r = await worker.fetch(new Request(`https://ridgelinegps.com${path}`), env);
    assert.equal(r.status, 200); assert.equal(await r.text(), "planner"); assert.equal(r.headers.get("content-security-policy"), PLANNER_CSP);
    assert.equal(r.headers.get("referrer-policy"), "no-referrer"); assert.equal(r.headers.get("cache-control"), "no-cache");
  }
  assert.ok(PLANNER_CSP.includes("supabase")); assert.ok(PLANNER_CSP.includes("font-src 'self'")); assert.ok(!MAP_CSP.includes("supabase"));
  assert.deepEqual(seen, ["/plan", "/plan"]);
  const page = await readFile(asset("plan.html"), "utf8");
  assert.match(page, /straight lines, not trail snapping/); assert.match(page, /Sign in to save routes to your account and sync them to your phone/);
  assert.match(page, /id="gpx-file"/);
  assert.match(page, /id="save-route"/); assert.match(page, /id="account-routes"/);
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
