import { test } from "node:test";
import assert from "node:assert/strict";
import { readFile } from "node:fs/promises";
import worker from "../src/worker.js";
import { MAP_CSP } from "../src/policy.js";
import { MAX_POINTS, distance, draft, exportGpx, importGpx, point, routeBounds, routeGeojson } from "../public/planner-data.js";

const asset = (path) => new URL(`../public/${path}`, import.meta.url);

test("planner serves extensionless with the map policy and links from the public map", async () => {
  const seen = [];
  const env = { ASSETS: { fetch: async (request) => { const path = new URL(request.url).pathname; seen.push(path); if (path.endsWith(".html")) return new Response(null, { status: 307, headers: { Location: path.slice(0, -5) } }); return new Response("planner"); } } };
  for (const path of ["/plan?lat=40", "/plan/"]) {
    const r = await worker.fetch(new Request(`https://ridgelinegps.com${path}`), env);
    assert.equal(r.status, 200); assert.equal(await r.text(), "planner"); assert.equal(r.headers.get("content-security-policy"), MAP_CSP);
  }
  assert.deepEqual(seen, ["/plan", "/plan"]);
  const page = await readFile(asset("plan.html"), "utf8");
  assert.match(page, /straight lines, not trail snapping/); assert.match(page, /phone sync is not connected yet/);
  assert.match(page, /id="gpx-file"/);
  assert.match(await readFile(asset("map.html"), "utf8"), /href="\/plan" id="open-planner"/);
  assert.match(await readFile(asset("index.html"), "utf8"), /href="\/plan"/);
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
