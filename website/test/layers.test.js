import { test } from "node:test";
import assert from "node:assert/strict";
import { readFile } from "node:fs/promises";
import { addMapLayers, poiCategory, poiFilter, poiLabel, TERRAIN_TILES } from "../public/map-layers.js";
import { terrainTile } from "../src/terrain.js";

test("terrain is opt-in per map, uses the same-origin DEM and sits below vector features", () => {
  const style = { sources: { outdoors: {} }, layers: [{ id: "land" }, { id: "landcover" }, { id: "water" }] };
  addMapLayers(style);
  assert.equal(style.sources.terrain.encoding, "terrarium");
  assert.equal(style.sources.terrain.tileSize, 512);
  assert.deepEqual(style.sources.terrain.tiles, [TERRAIN_TILES]);
  assert.deepEqual(style.layers.slice(0, 4).map((l) => l.id), ["land", "landcover", "hillshade", "water"]);
  assert.equal(style.layers[2].layout.visibility, "none");
  assert.equal(style.layers.filter((l) => l.id.startsWith("poi-")).length, 3);
  assert.ok(style.layers.filter((l) => l.id.startsWith("poi-")).every((l) => l.layout.visibility === "none"));
  const profile = addMapLayers({ sources: {}, layers: [] }, true);
  assert.equal(profile.layers[0].layout.visibility, "visible");
});

test("hiker places use distinct labels and category filters, without guessing unknown classes", () => {
  assert.equal(poiCategory("spring"), "water");
  assert.equal(poiCategory("trailhead"), "access");
  assert.equal(poiCategory("peak"), "views");
  assert.equal(poiCategory("unknown"), null);
  assert.equal(poiLabel("spring"), "Spring");
  assert.equal(poiLabel("unknown"), "Point of interest");
  assert.deepEqual(poiFilter(["water", "access"]), ["in", ["get", "class"], ["literal", ["spring", "drinking_water", "trailhead", "parking"]]]);
  assert.deepEqual(poiFilter([]), ["in", ["get", "class"], ["literal", ["__none__"]]]);
});

test("the terrain proxy validates tile coordinates and keeps upstream errors explicit", async () => {
  const requests = [];
  const upstream = async (url) => { requests.push(url); return new Response("tile", { headers: { "Content-Type": "image/webp" } }); };
  const request = (path, method = "GET") => new Request(`https://ridgelinegps.com${path}`, { method });
  const tile = await terrainTile(request("/api/terrain/10/171/395.webp"), upstream);
  assert.equal(tile.status, 200);
  assert.equal(await tile.text(), "tile");
  assert.equal(tile.headers.get("content-type"), "image/webp");
  assert.equal(tile.headers.get("cache-control"), "public, max-age=604800");
  assert.equal(requests[0], "https://tiles.mapterhorn.com/10/171/395.webp");
  assert.equal((await terrainTile(request("/api/terrain/10/1024/1.webp"), upstream)).status, 404);
  assert.equal((await terrainTile(request("/api/terrain/16/1/1.webp"), upstream)).status, 404);
  assert.equal((await terrainTile(request("/api/terrain/10/171/395.png"), upstream)).status, 404);
  assert.equal((await terrainTile(request("/api/terrain/10/171/395.webp", "POST"), upstream)).status, 405);
  const head = await terrainTile(request("/api/terrain/10/171/395.webp", "HEAD"), upstream);
  assert.equal(await head.text(), "");
  assert.equal((await terrainTile(request("/api/terrain/10/171/395.webp"), async () => new Response(null, { status: 404 }))).status, 204);
  const failed = await terrainTile(request("/api/terrain/10/171/395.webp"), async () => new Response(null, { status: 503 }));
  assert.equal(failed.status, 502);
  assert.equal(failed.headers.get("cache-control"), "no-store");
});

test("the public map exposes hillshade and hiker place controls without changing the default trail layers", async () => {
  const html = await readFile(new URL("../public/map.html", import.meta.url), "utf8");
  assert.match(html, /id="hillshade-layer" type="checkbox" checked/);
  assert.match(html, /id="poi-layer" type="checkbox"/);
  assert.match(html, /value="water" checked/);
  assert.match(html, /value="camps" checked/);
  assert.match(html, /value="access" checked/);
  assert.match(html, /value="views" checked/);
  assert.match(html, /value="services" checked/);
});
