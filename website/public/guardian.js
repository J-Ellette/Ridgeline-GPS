import { DESTINATIONS, findDestination, formatCoordinates, parseCoordinates, readView, viewUrl } from "./map-data.js";
import { addMapLayers } from "./map-layers.js";
import { DRAFT_KEY, draft } from "./planner-data.js";
import { routeAdvisories, routeSamples } from "./hazards-data.js";
import { wireMapShare } from "./map-controls.js";

const $ = (id) => document.getElementById(id);
const panel = $("map-panel"), toggle = $("panel-toggle");
const panelOpen = (open, focus = false) => { panel.hidden = !open; toggle.setAttribute("aria-expanded", String(open)); if (open && focus) $("hazard-location").focus(); };
toggle.addEventListener("click", () => panelOpen(panel.hidden, true));
$("panel-close").addEventListener("click", () => { panelOpen(false); toggle.focus(); });
if (matchMedia("(max-width: 760px)").matches) panelOpen(false);

let map, ready = false, hazards = [], filter = "all", requestId = 0, routeRequest = 0, route = [];
const params = new URLSearchParams(location.search);
const initialView = params.has("lat") && params.has("lon") ? readView(location.search) : { ...DESTINATIONS[0], zoom: 8 };
let place = params.has("lat") && params.has("lon") ? initialView : DESTINATIONS[0];
const say = (id, value) => { $(id).textContent = value; };
const mapStatus = (message) => {
  $("map-location-status").textContent = message;
  $("map-location-status").hidden = !message;
};
wireMapShare($("share-map"), () => map, mapStatus);
const date = (value) => value ? new Date(value).toLocaleString([], { month: "short", day: "numeric", hour: "numeric", minute: "2-digit" }) : "";
const distance = (n) => Number.isFinite(n) ? `~${Math.round(n / 1.609344)} mi` : "";

function element(tag, text, cls) { const el = document.createElement(tag); if (text) el.textContent = text; if (cls) el.className = cls; return el; }

function card(h, advisory = false) {
  const button = element("button", null, "hazard-card"); button.type = "button"; button.dataset.kind = h.kind;
  button.append(element("strong", h.name));
  const bits = [h.source, h.severity && h.severity !== "Unknown" ? h.severity : "", h.area, h.issued ? date(h.issued) : "", advisory && h.relation === "route" ? "Intersects route" : advisory && h.relation === "area" ? "Area alert; exact boundary unavailable" : advisory && h.relation === "near" ? `${distance(h.distance)} from route` : h.kind === "fire" ? distance(h.distance) : ""];
  button.append(element("small", bits.filter(Boolean).join(" · ")));
  button.addEventListener("click", () => show(h));
  return button;
}

function renderList() {
  const list = $("hazards"); list.replaceChildren();
  const shown = hazards.filter((h) => filter === "all" || h.category === filter);
  if (!shown.length) { list.append(element("p", "No matching reports were returned for this area.", "panel-note")); return; }
  for (const h of shown) list.append(card(h));
}

function show(h) {
  $("hazard-detail").hidden = false; say("hazard-title", h.name);
  say("hazard-meta", [h.source, h.severity && h.severity !== "Unknown" ? h.severity : "", h.area, h.issued ? `Issued ${date(h.issued)}` : "", h.expires ? `Expires ${date(h.expires)}` : "", h.kind === "fire" && Number.isFinite(h.acres) ? `${Math.round(h.acres).toLocaleString("en-US")} acres` : "", h.kind === "fire" && Number.isFinite(h.contained) ? `${h.contained}% contained` : ""].filter(Boolean).join(" · "));
  say("hazard-description", h.description || h.headline || (h.kind === "fire" ? "Reported wildfire location; this is not a perimeter. Check the issuing agency for current conditions." : "The issuing agency has not supplied a description."));
  say("hazard-instruction", h.instruction || "");
  $("hazard-source").href = h.url || "https://www.weather.gov/"; $("hazard-source").hidden = !h.url;
  if (map && h.point) map.flyTo({ center: h.point, zoom: Math.max(map.getZoom(), 9) });
  else if (map && h.geometry) {
    const coords = h.geometry.type === "Polygon" ? h.geometry.coordinates[0] : h.geometry.coordinates.flat(2);
    if (coords?.length) {
      const bounds = coords.reduce((b, p) => [[Math.min(b[0][0], p[0]), Math.min(b[0][1], p[1])], [Math.max(b[1][0], p[0]), Math.max(b[1][1], p[1])]], [[coords[0][0], coords[0][1]], [coords[0][0], coords[0][1]]]);
      map.fitBounds(bounds, { padding: 45, maxZoom: 11 });
    }
  }
  if (matchMedia("(max-width: 760px)").matches) panelOpen(true);
}

function featureCollection(items, route = []) {
  return { type: "FeatureCollection", features: [
    ...items.filter((h) => h.geometry).map((h) => ({ type: "Feature", properties: { id: h.id, kind: h.kind }, geometry: h.geometry })),
    ...items.filter((h) => h.point).map((h) => ({ type: "Feature", properties: { id: h.id, kind: h.kind }, geometry: { type: "Point", coordinates: h.point } })),
    ...(route.length > 1 ? [{ type: "Feature", properties: { kind: "route" }, geometry: { type: "LineString", coordinates: route.map((p) => [p.lon, p.lat]) } }] : []),
  ] };
}

function draw() {
  if (!map || !ready) return;
  map.getSource("hazards").setData(featureCollection(hazards, route));
}

function fitRoute() {
  if (!map || route.length < 2) return;
  const bounds = route.reduce((b, p) => [[Math.min(b[0][0], p.lon), Math.min(b[0][1], p.lat)], [Math.max(b[1][0], p.lon), Math.max(b[1][1], p.lat)]], [[route[0].lon, route[0].lat], [route[0].lon, route[0].lat]]);
  map.fitBounds(bounds, { padding: 45, maxZoom: 12, duration: 0 });
}

async function fetchHazards(p, radius = 50, refresh = false) {
  const q = new URLSearchParams({ lat: p.lat, lon: p.lon, radius });
  if (refresh) q.set("refresh", Date.now());
  const response = await fetch(`/api/hazards?${q}`);
  if (!response.ok) throw new Error((await response.json().catch(() => ({}))).error || "Hazards are unavailable.");
  return response.json();
}

async function load(p, refresh = false) {
  place = p; const mine = ++requestId;
  say("location-status", p.name ? `Checking near ${p.name}.` : `Checking near ${formatCoordinates(p.lat, p.lon)}.`);
  say("nws-status", "Checking NWS alerts…"); say("fire-status", "Checking NIFC wildfire locations…");
  try {
    const data = await fetchHazards(p, 50, refresh);
    if (mine !== requestId) return;
    hazards = [...data.nws.items, ...data.fires.items];
    say("nws-status", data.nws.status === "ok" ? `NWS: ${data.nws.items.length} active ${data.nws.items.length === 1 ? "alert" : "alerts"}${data.nws.partial ? " (results capped)" : ""}. Checked ${date(data.checked)}.` : data.nws.error);
    say("fire-status", data.fires.status === "ok" ? `NIFC: ${data.fires.items.length} reported wildfire ${data.fires.items.length === 1 ? "location" : "locations"}${data.fires.partial ? " (results capped)" : ""}.` : data.fires.error);
    say("location-status", `${p.name || formatCoordinates(p.lat, p.lon)} · Within about 50 mi; area-level checks, not exact boundaries.`);
    renderList(); draw();
  } catch (error) { if (mine === requestId) { say("nws-status", error.message); say("fire-status", "Hazards could not be refreshed."); } }
}

function go(p) {
  if (map) map.flyTo({ center: [p.lon, p.lat], zoom: p.zoom || 8, duration: 0 });
  const next = viewUrl(location.href, { ...p, zoom: p.zoom || 8 });
  history.replaceState(null, "", `${next.pathname}${next.search}${next.hash}`);
  load(p);
}

for (const button of document.querySelectorAll("[data-filter]")) button.addEventListener("click", () => {
  filter = button.dataset.filter;
  for (const b of document.querySelectorAll("[data-filter]")) b.setAttribute("aria-pressed", String(b === button));
  renderList();
});
$("hazard-search").addEventListener("submit", (e) => {
  e.preventDefault(); const value = $("hazard-location").value.trim();
  const p = parseCoordinates(value) ?? findDestination(value);
  if (!p) { say("location-status", "Enter coordinates or choose a starting point such as Tulsa, Yosemite or Rocky Mountain."); return; }
  go(p);
});
$("locate").addEventListener("click", () => {
  const status = (message) => {
    say("location-status", message);
    mapStatus(message);
  };
  if (!navigator.geolocation) { status("This browser doesn't provide location. Enter coordinates instead."); return; }
  status("Finding your location…");
  navigator.geolocation.getCurrentPosition((p) => {
    go({ lat: p.coords.latitude, lon: p.coords.longitude, zoom: 9 });
    status("Location centered. Checking nearby hazards…");
  }, (e) => status(e.code === 1 ? "Location permission was denied. Enter coordinates instead." : "Location was unavailable. Enter coordinates instead."),
  { timeout: 10000, maximumAge: 60000 });
});
$("center").addEventListener("click", () => { if (map) { const c = map.getCenter(); go({ lat: c.lat, lon: c.lng, zoom: map.getZoom() }); } });
$("refresh").addEventListener("click", () => { if (place) load(place, true); });
for (const button of document.querySelectorAll("[data-place]")) button.addEventListener("click", () => { const p = findDestination(button.dataset.place); if (p) go(p); });

async function checkRoute() {
  const mine = ++routeRequest;
  try { route = draft(JSON.parse(localStorage.getItem(DRAFT_KEY))).points; }
  catch { route = []; }
  if (route.length < 2) { say("route-status", "No route draft is available in this browser. Open Route planner from the top navigation and add at least two waypoints."); return; }
  const sample = routeSamples(route);
  say("route-status", sample.partial ? "Checking sampled areas only. This route is too long for a continuous check; split it into shorter sections." : `Checking ${sample.points.length} coarse ${sample.points.length === 1 ? "area" : "areas"} along your route…`);
  if (ready) { draw(); fitRoute(); }
  const replies = await Promise.allSettled(sample.points.map((p) => fetchHazards(p, 25)));
  if (mine !== routeRequest) return;
  const reports = [], failed = [];
  for (const result of replies) {
    if (result.status === "rejected") { failed.push("Hazard data"); continue; }
    const value = result.value;
    if (value.nws.status !== "ok") failed.push("NWS");
    if (value.fires.status !== "ok") failed.push("NIFC");
    reports.push(...value.nws.items, ...value.fires.items);
  }
  const unique = [...new Map(reports.map((h) => [h.id, h])).values()];
  const matched = routeAdvisories(unique, route);
  const list = $("route-hazards"); list.replaceChildren();
  for (const h of matched) list.append(card(h, true));
  const prefix = sample.partial ? "Sampled areas only; split this route for a more complete check. " : "Checked the sampled route areas. ";
  say("route-status", `${prefix}${matched.length ? `${matched.length} ${matched.length === 1 ? "advisory" : "advisories"} found. ` : "No matching reports were returned. "}${failed.length ? `${[...new Set(failed)].join(" and ")} unavailable; this check is incomplete. ` : ""}This is not an all-clear or a guarantee of safety.`);
}
$("route-check").addEventListener("click", checkRoute);

async function start() {
  try {
    const [maplibre, { outdoorsStyle }, response] = await Promise.all([import("/static/maplibre-gl/maplibre-gl.mjs"), import("/static/map-style.js"), fetch("/api/map")]);
    if (!response.ok) throw new Error("Map archive unavailable");
    map = new maplibre.Map({ container: $("guardian-map"), style: addMapLayers(outdoorsStyle(await response.json()), true), center: [initialView.lon, initialView.lat], zoom: initialView.zoom, minZoom: 2, maxZoom: 18, renderWorldCopies: false, attributionControl: { compact: true }, cooperativeGestures: matchMedia("(pointer: coarse)").matches });
    $("share-map").disabled = false;
    map.addControl(new maplibre.NavigationControl({ showCompass: true }), "top-right");
    map.addControl(new maplibre.ScaleControl({ unit: "imperial" }), "bottom-right");
    const setup = () => {
      if (ready || !map.isStyleLoaded()) return; ready = true; $("map-status").hidden = true;
      map.addSource("hazards", { type: "geojson", data: featureCollection([], []) });
      map.addLayer({ id: "hazard-fill", type: "fill", source: "hazards", filter: ["==", ["get", "kind"], "nws"], paint: { "fill-color": "#f2c14e", "fill-opacity": .2 } });
      map.addLayer({ id: "hazard-outline", type: "line", source: "hazards", filter: ["==", ["get", "kind"], "nws"], paint: { "line-color": "#b87916", "line-width": 2 } });
      map.addLayer({ id: "hazard-fires", type: "circle", source: "hazards", filter: ["==", ["get", "kind"], "fire"], paint: { "circle-radius": 7, "circle-color": "#e8480f", "circle-stroke-width": 2, "circle-stroke-color": "#fff" } });
      map.addLayer({ id: "hazard-route", type: "line", source: "hazards", filter: ["==", ["get", "kind"], "route"], layout: { "line-cap": "round", "line-join": "round" }, paint: { "line-color": "#1683ad", "line-width": 4 } });
      draw(); if (route.length) fitRoute();
    };
    map.on("style.load", setup); map.on("load", setup); if (map.isStyleLoaded()) setup();
    map.on("click", (event) => {
      if (!ready) return;
      const feature = map.queryRenderedFeatures(event.point, { layers: ["hazard-fires", "hazard-fill"] })[0];
      const h = hazards.find((h) => h.id === feature?.properties?.id);
      if (h) show(h);
    });
    map.on("moveend", () => { const c = map.getCenter(); say("map-coordinates", formatCoordinates(c.lat, c.lng)); });
    map.on("error", (e) => { if (e.sourceId === "outdoors" || e.error?.message?.includes("WebGL")) { $("map-status").hidden = false; say("map-status", "The map couldn't load. Hazard lists are still available."); } });
  } catch { say("map-status", "The map couldn't load. Hazard lists are still available."); }
}

start();
if (place) load(place);
if (params.get("route") === "local") checkRoute();
