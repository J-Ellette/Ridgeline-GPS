import { decodeLines } from "./account-js/data.js";
import { addMapLayers } from "./map-layers.js";
import { sharedMapView, wireMapLocation, wireMapShare } from "./map-controls.js";

const $ = (id) => document.getElementById(id);
const trail = JSON.parse(document.body.dataset.trail);
const share = $("share-trail");
let map;
const mapStatus = (message) => { $("trail-location-status").textContent = message; };
wireMapLocation($("locate"), () => map, mapStatus);
wireMapShare($("share-map"), () => map, mapStatus);
share.addEventListener("click", async () => {
  try {
    await navigator.clipboard.writeText(location.href);
    share.textContent = "Link copied";
  } catch {
    $("trail-status").textContent = "Copy the address from your browser to share this trail.";
  }
});

if (trail) {
  try {
    let terrainFailed = false;
    const view = sharedMapView(location.search);
    const [maplibre, { outdoorsStyle }, response] = await Promise.all([
      import("/static/maplibre-gl/maplibre-gl.mjs"), import("/static/map-style.js"), fetch("/api/map"),
    ]);
    if (!response.ok) throw new Error(`Map archive: ${response.status}`);
    const m = new maplibre.Map({
      container: $("trail-map"), style: addMapLayers(outdoorsStyle(await response.json()), true),
      center: view ? [view.lon, view.lat] : [trail.start[1], trail.start[0]], zoom: view?.zoom ?? 12,
      minZoom: 2, maxZoom: 18, renderWorldCopies: false, attributionControl: { compact: true },
      cooperativeGestures: matchMedia("(pointer: coarse)").matches,
    });
    map = m;
    $("locate").disabled = false;
    $("share-map").disabled = false;
    m.addControl(new maplibre.NavigationControl({ showCompass: false }), "top-right");
    m.addControl(new maplibre.ScaleControl({ unit: "imperial" }), "bottom-right");
    m.on("load", () => {
      if (!terrainFailed) $("trail-map-status").hidden = true;
      const coordinates = decodeLines(trail.geometry);
      if (coordinates.length) {
        m.addSource("profile-trail", { type: "geojson", data: { type: "Feature", properties: {}, geometry: { type: "MultiLineString", coordinates } } });
        m.addLayer({ id: "profile-halo", type: "line", source: "profile-trail", layout: { "line-cap": "round", "line-join": "round" }, paint: { "line-color": "#fff", "line-width": 8 } });
        m.addLayer({ id: "profile-line", type: "line", source: "profile-trail", layout: { "line-cap": "round", "line-join": "round" }, paint: { "line-color": "#E58A38", "line-width": 4 } });
      }
      m.addSource("profile-start", { type: "geojson", data: { type: "Feature", properties: {}, geometry: { type: "Point", coordinates: [trail.start[1], trail.start[0]] } } });
      m.addLayer({ id: "profile-start", type: "circle", source: "profile-start", paint: { "circle-radius": 7, "circle-color": "#E58A38", "circle-stroke-color": "#fff", "circle-stroke-width": 2 } });
      if (!view && trail.bounds?.length === 4) {
        const [south, west, north, east] = trail.bounds;
        m.fitBounds([[west, south], [east, north]], { padding: 45, maxZoom: 15, duration: 0 });
      }
    });
    m.on("error", (e) => {
      if (e.sourceId === "terrain") {
        terrainFailed = true;
        $("trail-map-status").hidden = false;
        $("trail-map-status").textContent = "Hillshade is unavailable. The base map still works.";
        return;
      }
      if (e.sourceId === "outdoors" || e.error?.message?.includes("WebGL")) {
        $("trail-map-status").hidden = false;
        $("trail-map-status").textContent = "The map couldn't load. Check your connection and reload to try again.";
      }
    });
  } catch {
    $("trail-map-status").textContent = "The map couldn't load. Check your connection and reload to try again.";
  }
}
