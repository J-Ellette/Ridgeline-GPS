import { US, formatCoordinates, readView, viewUrl } from "./map-data.js";
import { addMapLayers } from "./map-layers.js";
import { DRAFT_KEY, MAX_POINTS, distance, draft, exportGpx, importGpx, point, routeBounds, routeGeojson } from "./planner-data.js";

const $ = (id) => document.getElementById(id);
const empty = () => ({ name: "", points: [] });
const clone = (value) => JSON.parse(JSON.stringify(value));
let route = empty(), past = [], future = [], map, ready = false, dragging = null, suppressClick = 0, storage = true, mapFailed = false, renameTimer;
const status = (message) => { $("planner-status").textContent = message; };
const panel = $("map-panel"), toggle = $("panel-toggle");
const panelOpen = (open, focus = false) => {
  panel.hidden = !open; toggle.setAttribute("aria-expanded", String(open));
  if (open && focus) $("route-name").focus();
};
toggle.addEventListener("click", () => panelOpen(panel.hidden, true));
$("panel-close").addEventListener("click", () => { panelOpen(false); toggle.focus(); });
if (matchMedia("(max-width: 760px)").matches) panelOpen(false);

try {
  const stored = localStorage.getItem(DRAFT_KEY);
  if (stored) route = draft(JSON.parse(stored));
} catch { storage = false; status("Your saved draft could not be opened. You can still plan and export a route."); }

function save() {
  if (!storage) return;
  try { localStorage.setItem(DRAFT_KEY, JSON.stringify(route)); }
  catch { storage = false; status("This browser could not save the draft. Export GPX to keep your route."); }
}

function change(next) {
  if (JSON.stringify(route) === JSON.stringify(next)) return;
  past.push(clone(route)); if (past.length > 100) past.shift();
  future = []; route = clone(next); save(); render();
}

function updatePoints(points) { change({ ...route, points }); }

function render() {
  $("route-name").value = route.name;
  $("point-count").textContent = route.points.length;
  $("distance").textContent = `${(distance(route.points) / 1609.344).toFixed(1)} mi`;
  $("undo").disabled = !past.length; $("redo").disabled = !future.length; $("clear").disabled = !route.points.length && !route.name;
  $("export").disabled = route.points.length < 2;
  const list = $("waypoints");
  list.replaceChildren();
  route.points.forEach((p, index) => {
    const item = document.createElement("li"), button = document.createElement("button"), small = document.createElement("small"), remove = document.createElement("button");
    button.type = "button"; button.textContent = p.name || `Waypoint ${index + 1}`;
    small.textContent = formatCoordinates(p.lat, p.lon); button.append(small);
    button.addEventListener("click", () => { if (map) map.flyTo({ center: [p.lon, p.lat], zoom: Math.max(map.getZoom(), 13) }); if (matchMedia("(max-width: 760px)").matches) panelOpen(false); });
    remove.type = "button"; remove.textContent = "×"; remove.title = `Remove waypoint ${index + 1}`; remove.setAttribute("aria-label", `Remove waypoint ${index + 1}`);
    remove.addEventListener("click", () => updatePoints(route.points.filter((_, i) => i !== index)));
    const row = document.createElement("div"); row.append(button, remove); item.append(row); list.append(item);
  });
  if (map && ready) map.getSource("planner-route").setData(routeGeojson(route.points));
}

function undo() {
  if (!past.length) return;
  future.push(clone(route)); route = past.pop(); save(); render();
}
function redo() {
  if (!future.length) return;
  past.push(clone(route)); route = future.pop(); save(); render();
}
$("undo").addEventListener("click", undo);
$("redo").addEventListener("click", redo);
$("clear").addEventListener("click", () => { if (route.points.length || route.name) change(empty()); });
$("route-name").addEventListener("input", (event) => {
  const name = event.target.value;
  clearTimeout(renameTimer);
  renameTimer = setTimeout(() => change({ ...route, name }), 350);
});
$("route-name").addEventListener("change", () => { clearTimeout(renameTimer); change({ ...route, name: $("route-name").value }); });
document.addEventListener("keydown", (event) => {
  if (event.target.matches("input, textarea, select") || !((event.ctrlKey || event.metaKey) && event.key.toLowerCase() === "z")) return;
  event.preventDefault(); if (event.shiftKey) redo(); else undo();
});

$("import").addEventListener("click", () => $("gpx-file").click());
$("gpx-file").addEventListener("change", async (event) => {
  const file = event.target.files[0]; event.target.value = "";
  if (!file) return;
  if (file.size > 2_000_000) { status("Choose a GPX file smaller than 2 MB."); return; }
  try {
    const next = importGpx(await file.text());
    change(next); fit(); status(`Imported ${next.points.length} points. The draft was replaced; use Undo to restore it.`);
  } catch (error) { status(error.message || "The GPX file could not be read."); }
});
$("export").addEventListener("click", () => {
  try {
    const url = URL.createObjectURL(new Blob([exportGpx(route)], { type: "application/gpx+xml" }));
    const a = document.createElement("a"); a.href = url; a.download = `${route.name.replace(/[^a-z0-9_-]+/gi, "-").replace(/^-|-$/g, "").slice(0, 80) || "ridgeline-route"}.gpx`; a.hidden = true; document.body.append(a); a.click(); a.remove();
    setTimeout(() => URL.revokeObjectURL(url), 1000);
  } catch (error) { status(error.message || "The route could not be exported."); }
});

function fit() {
  const bounds = routeBounds(route.points);
  if (map && bounds) map.fitBounds(bounds, { padding: 65, maxZoom: 15, duration: 0 });
}

function add(lngLat) {
  if (route.points.length >= MAX_POINTS) { status(`A route can have up to ${MAX_POINTS} waypoints.`); return; }
  const p = point(lngLat.lat, lngLat.lng);
  if (p) updatePoints([...route.points, p]);
}

async function start() {
  try {
    const [maplibre, { outdoorsStyle }, response] = await Promise.all([import("/static/maplibre-gl/maplibre-gl.mjs"), import("/static/map-style.js"), fetch("/api/map")]);
    if (!response.ok) throw new Error(`Map archive: ${response.status}`);
    const style = addMapLayers(outdoorsStyle(await response.json()), true);
    const view = readView(location.search);
    map = new maplibre.Map({ container: $("planner-map"), style, center: [view.lon, view.lat], zoom: view.zoom, minZoom: 2, maxZoom: 18, renderWorldCopies: false, attributionControl: { compact: true }, cooperativeGestures: matchMedia("(pointer: coarse)").matches });
    map.addControl(new maplibre.NavigationControl({ showCompass: true }), "top-right");
    map.addControl(new maplibre.ScaleControl({ unit: "imperial" }), "bottom-right");
    const draw = () => {
      if (ready || !map.isStyleLoaded()) return;
      ready = true;
      if (!mapFailed) $("map-status").hidden = true;
      map.addSource("planner-route", { type: "geojson", data: routeGeojson(route.points) });
      map.addLayer({ id: "planner-line", type: "line", source: "planner-route", filter: ["==", ["get", "kind"], "line"], layout: { "line-cap": "round", "line-join": "round" }, paint: { "line-color": "#e8480f", "line-width": 4 } });
      map.addLayer({ id: "planner-points", type: "circle", source: "planner-route", filter: ["==", ["get", "kind"], "point"], paint: { "circle-radius": 9, "circle-color": "#e58a38", "circle-stroke-width": 2, "circle-stroke-color": "#fff" } });
      map.addLayer({ id: "planner-labels", type: "symbol", source: "planner-route", filter: ["==", ["get", "kind"], "point"], layout: { "text-field": ["get", "label"], "text-font": ["Noto Sans Regular"], "text-size": 11, "text-allow-overlap": true }, paint: { "text-color": "#142b25" } });
      if (route.points.length) fit();
    };
    map.on("style.load", draw);
    map.on("load", draw);
    if (map.isStyleLoaded()) draw();
    map.on("click", (event) => { if (!dragging && Date.now() > suppressClick) add(event.lngLat); });
    map.on("mousedown", "planner-points", (event) => {
      if (event.features?.length) {
        event.preventDefault(); dragging = { index: Number(event.features[0].properties.index), before: clone(route) }; map.getCanvas().style.cursor = "grabbing"; map.dragPan.disable();
      }
    });
    const move = (event) => {
      if (dragging === null) return;
      const p = point(event.lngLat.lat, event.lngLat.lng, route.points[dragging.index].name);
      if (p) { route.points[dragging.index] = p; if (ready) map.getSource("planner-route").setData(routeGeojson(route.points)); }
    };
    map.on("mousemove", move);
    const endDrag = () => {
      if (dragging === null) return;
      if (JSON.stringify(dragging.before) !== JSON.stringify(route)) {
        past.push(dragging.before); if (past.length > 100) past.shift(); future = [];
      }
      dragging = null; map.dragPan.enable(); map.getCanvas().style.cursor = "";
      suppressClick = Date.now() + 250;
      save(); render();
    };
    map.on("mouseup", endDrag);
    map.on("mouseleave", endDrag);
    map.on("touchstart", "planner-points", (event) => {
      if (!event.features?.length) return;
      event.preventDefault(); dragging = { index: Number(event.features[0].properties.index), before: clone(route) }; map.dragPan.disable();
    });
    map.on("touchmove", move);
    map.on("touchend", endDrag);
    map.on("touchcancel", endDrag);
    map.on("mouseenter", "planner-points", () => { map.getCanvas().style.cursor = "grab"; });
    map.on("mouseleave", "planner-points", () => { if (dragging === null) map.getCanvas().style.cursor = ""; });
    map.on("moveend", () => {
      const center = map.getCenter();
      $("map-coordinates").textContent = formatCoordinates(center.lat, center.lng);
      const next = viewUrl(location.href, { lat: center.lat, lon: center.lng, zoom: map.getZoom() });
      history.replaceState(null, "", `${next.pathname}${next.search}${next.hash}`);
    });
    map.on("error", (event) => {
      if (event.sourceId === "outdoors" || event.error?.message?.includes("WebGL")) {
        mapFailed = true; $("map-status").hidden = false; $("map-status").textContent = "The map is unavailable. Your draft can still be edited and exported.";
      }
    });
    $("reset-map").addEventListener("click", () => map.flyTo({ center: [US.lon, US.lat], zoom: US.zoom }));
  } catch {
    $("map-status").textContent = "The map could not load. You can still import and export GPX.";
  }
}

render();
start();
