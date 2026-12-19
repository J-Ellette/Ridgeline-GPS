import { test } from "node:test";
import assert from "node:assert/strict";
import { readFile } from "node:fs/promises";
import { spawnSync } from "node:child_process";
import { fileURLToPath } from "node:url";
import worker from "../src/worker.js";
import { hazardsApi } from "../src/hazards.js";
import { distanceToRoute, hazardCategory, routeAdvisories, routeGeometry, routeSamples } from "../public/hazards-data.js";

const nws = { features: [{ properties: { id: "n1", status: "Actual", messageType: "Alert", event: "Flood Warning", severity: "Severe", areaDesc: "County", sent: "2026-12-18T10:00:00Z", expires: new Date(Date.now() + 3600000).toISOString() }, geometry: { type: "Polygon", coordinates: [[[-105.2, 40], [-105, 40], [-105, 40.2], [-105.2, 40.2], [-105.2, 40]]] } }, { properties: { id: "old", status: "Actual", messageType: "Alert", event: "Test", expires: "2020-01-01T00:00:00Z" } }] };
const fires = { features: [{ geometry: { type: "Point", coordinates: [-105.1, 40.1] }, properties: { IrwinID: "{ABC}", IncidentName: "Test Fire", IncidentTypeCategory: "WF", ActiveFireCandidate: 1, IsValid: 1, IncidentSize: 100, PercentContained: 25 } }, { geometry: { type: "Point", coordinates: [-105.1, 40.1] }, properties: { IrwinID: "RX", IncidentTypeCategory: "RX", ActiveFireCandidate: 1 } }] };
const fake = async (url) => {
  if (url.hostname === "api.weather.gov") { assert.equal(url.searchParams.has("limit"), false); return Response.json(nws); }
  assert.equal(url.hostname, "services3.arcgis.com"); assert.match(url.searchParams.get("where"), /WF/); return Response.json(fires);
};

test("public Guardian page is separate from staff review and permits optional location", async () => {
  const env = { ASSETS: { fetch: async (r) => new Response(new URL(r.url).pathname) } };
  const page = await worker.fetch(new Request("https://ridgelinegps.com/guardian"), env);
  assert.equal(await page.text(), "/guardian"); assert.match(page.headers.get("permissions-policy"), /geolocation=\(self\)/);
  const alias = await worker.fetch(new Request("https://ridgelinegps.com/guardian/map?lat=40"), env);
  assert.equal(alias.status, 301); assert.equal(alias.headers.get("location"), "/guardian?lat=40");
  const admin = await worker.fetch(new Request("https://ridgelinegps.com/api/guardian"), env);
  assert.equal(admin.status, 401);
  const html = await readFile(new URL("../public/guardian.html", import.meta.url), "utf8");
  assert.match(html, /route-check/); assert.match(html, /not an emergency service/);
  assert.match(html, /id="locate" class="map-locate" type="button" title="Locate me" aria-label="Locate me">◎<\/button>/);
  assert.match(html, /id="share-map" type="button" title="Copy a link to this map"/);
  assert.doesNotMatch(html, /id="reset-map"|Show the United States/);
  assert.doesNotMatch(html, /Open route planner →/);
  const syntax = spawnSync(process.execPath, ["--check", fileURLToPath(new URL("../public/guardian.js", import.meta.url))], { encoding: "utf8" });
  assert.equal(syntax.status, 0, syntax.stderr);
});

test("hazard API validates location, queries official sources and preserves independent failures", async () => {
  const req = (query) => new Request(`https://ridgelinegps.com/api/hazards?${query}`);
  assert.equal((await hazardsApi(req("lat=100&lon=0"), fake)).status, 400);
  const ok = await hazardsApi(req("lat=40.1&lon=-105.1&radius=50"), fake);
  assert.equal(ok.status, 200);
  const data = await ok.json(); assert.equal(data.nws.items.length, 1); assert.equal(data.fires.items.length, 1);
  assert.equal(data.nws.items[0].category, "flood"); assert.equal(data.fires.items[0].id, "fire:abc");
  const failed = await hazardsApi(req("lat=35.1&lon=-98.1"), async (url) => url.hostname === "api.weather.gov" ? new Response("", { status: 503 }) : Response.json(fires));
  const partial = await failed.json(); assert.equal(partial.nws.status, "unavailable"); assert.equal(partial.fires.status, "ok"); assert.match(partial.nws.error, /does not mean/);
});

test("route checks are coarse, bounded and distinguish intersects, nearby and area-only alerts", () => {
  const route = [{ lat: 40.05, lon: -105.1 }, { lat: 40.15, lon: -105.1 }];
  const samples = routeSamples(route); assert.ok(samples.points.length >= 1); assert.equal(samples.partial, false);
  assert.ok(samples.points.every((p) => p.lat % .5 === 0 && p.lon % .5 === 0));
  const long = routeSamples([{ lat: 40, lon: -120 }, { lat: 40, lon: -100 }]); assert.ok(long.points.length <= 8); assert.equal(long.partial, true);
  assert.equal(routeGeometry(nws.features[0].geometry, route.map((p) => [p.lat, p.lon])).intersects, true);
  assert.ok(distanceToRoute([40.1, -105.1], route.map((p) => [p.lat, p.lon])) < .1);
  const reports = routeAdvisories([{ id: "a", kind: "nws", name: "Area alert", geometry: null }, { id: "f", kind: "fire", name: "Fire", point: [-105.1, 40.1] }], route);
  assert.deepEqual(reports.map((r) => r.relation), ["near", "area"]);
  assert.equal(hazardCategory("Red Flag Warning"), "fire");
});
