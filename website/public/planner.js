import { formatCoordinates, readView, trailStateAt, viewUrl } from "./map-data.js";
import { addMapLayers } from "./map-layers.js";
import { AI_ROUTE_SEARCH_ENABLED, setupRouteSearch } from "./planner-ai.js";
import { requestPlannerLocation } from "./planner-location.js";
import { wireMapShare } from "./map-controls.js";
import { DRAFT_KEY, MAX_POINTS, accountUid, distance, draft, encodeLine, exportGpx, importGpx, point, routeBounds, routeGeojson } from "./planner-data.js";
import { ElevationSampler, browserTerrain, elevationChart } from "./planner-elevation.js";
import { PACE_KEY, formatMovingTime, hikingPace, movingTime } from "./planner-time.js";
import { Offline, Refused, Session, SignedOut } from "./account-js/session.js";
import { wording } from "./account-js/words.js";
import { PlannerSync } from "./planner-sync.js";

const $ = (id) => document.getElementById(id);
const empty = () => ({ name: "", points: [] });
const clone = (value) => JSON.parse(JSON.stringify(value));
let route = empty(), past = [], future = [], map, ready = false, dragging = null, suppressClick = 0, storage = true, mapFailed = false, renameTimer;
const status = (message) => { $("planner-status").textContent = message; };
const accountStatus = (message) => { $("account-status").textContent = message; };
const meta = (name) => document.querySelector(`meta[name="${name}"]`).content;
const session = new Session({ url: meta("supabase-url"), key: meta("supabase-key") });
const sync = new PlannerSync(session);
let syncing = false;
const elevations = new ElevationSampler(browserTerrain);
let elevationKey = null, elevationController = null, elevationPending = null, elevationProfile = null, elevationIndex = 0;
let pace = "average", elevationState = "none";
let locating = false;
try { pace = hikingPace(localStorage.getItem(PACE_KEY)); } catch { /* browser storage can be disabled */ }
$("pace").value = pace;
$("pace").addEventListener("change", () => {
  pace = hikingPace($("pace").value);
  try { localStorage.setItem(PACE_KEY, pace); } catch { status("This browser couldn't remember your pace."); }
  renderMovingTime();
});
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
  future = []; route = draft(next); save(); render();
}

function updatePoints(points) { change({ ...route, points }); }

function render() {
  $("route-name").value = route.name;
  $("point-count").textContent = route.points.length;
  $("distance").textContent = `${(distance(route.points) / 1609.344).toFixed(1)} mi`;
  $("undo").disabled = !past.length; $("redo").disabled = !future.length; $("clear").disabled = !route.points.length && !route.name;
  $("export").disabled = route.points.length < 2;
  $("save-route").disabled = syncing || route.points.length < 2;
  $("save-route").textContent = route.account ? "Save changes" : "Save to account";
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
  refreshElevation();
  renderMovingTime();
}

const feet = (meters) => `${Math.round(meters * 3.28084).toLocaleString("en-US")} ft`;
const miles = (meters) => `${(meters / 1609.344).toFixed(1)} mi`;

function renderMovingTime() {
  const length = distance(route.points);
  $("moving-time").textContent = length > 0 ? formatMovingTime(movingTime(length, pace, elevationProfile)) : "—";
  $("moving-time-note").textContent = length > 0
    ? elevationState === "ready" ? (elevationProfile?.missing ? "Includes available elevation; gaps use flat-ground time. Stops not included." : "Includes elevation. Stops not included.")
      : elevationState === "loading" ? "Flat-ground estimate while elevation loads. Stops not included."
      : "Flat-ground estimate; elevation is unavailable. Stops not included."
    : "Add two waypoints for an estimate. Stops are not included.";
}

function elevationStats(value) {
  $("elevation-gain").textContent = value ? `Gain: ${feet(value.ascent)}` : "";
  $("elevation-loss").textContent = value ? `Loss: ${feet(value.descent)}` : "";
}

function drawElevation(profile) {
  const chart = $("elevation-chart"), scale = $("elevation-scale"), marker = $("elevation-marker");
  const shape = profile && elevationChart(profile.points);
  chart.toggleAttribute("hidden", !shape); scale.hidden = !shape; marker.toggleAttribute("hidden", true);
  $("elevation-hover").textContent = "";
  if (!shape) return;
  $("elevation-area").setAttribute("d", shape.area); $("elevation-line").setAttribute("d", shape.line);
  $("elevation-min").textContent = `Low: ${feet(shape.min)}`; $("elevation-max").textContent = `High: ${feet(shape.max)}`;
  chart.setAttribute("aria-label", `Elevation profile: ${feet(shape.min)} low, ${feet(shape.max)} high. Use arrow keys to inspect.`);
}

function hoverElevation(index) {
  if (!elevationProfile) return;
  const samples = elevationProfile.points;
  elevationIndex = Math.max(0, Math.min(samples.length - 1, index));
  const p = samples[elevationIndex], chart = elevationChart(samples), marker = $("elevation-marker"), x = chart.x(p.at);
  marker.setAttribute("x1", x); marker.setAttribute("x2", x); marker.toggleAttribute("hidden", false);
  $("elevation-hover").textContent = `${miles(p.at)} · ${feet(p.ele)}`;
}

$("elevation-chart").addEventListener("pointermove", (e) => {
  if (!elevationProfile) return;
  const rect = e.currentTarget.getBoundingClientRect(), fraction = (e.clientX - rect.left) / rect.width;
  hoverElevation(Math.round(Math.max(0, Math.min(1, (fraction * 280 - 8) / 264)) * (elevationProfile.points.length - 1)));
});
$("elevation-chart").addEventListener("keydown", (e) => {
  if (!elevationProfile || !["ArrowLeft", "ArrowRight", "Home", "End"].includes(e.key)) return;
  e.preventDefault(); hoverElevation(e.key === "Home" ? 0 : e.key === "End" ? elevationProfile.points.length - 1 : elevationIndex + (e.key === "ArrowRight" ? 1 : -1));
});
$("retry-elevation").addEventListener("click", () => refreshElevation(true));

function refreshElevation(force = false) {
  const key = encodeLine(route.points);
  if (!force && elevationKey === key) return;
  elevationKey = key; elevationController?.abort(); elevationController = new AbortController();
  elevationProfile = null; elevationIndex = 0; drawElevation(null);
  $("retry-elevation").hidden = true;
  if (route.elevation?.geometry !== key) delete route.elevation;
  elevationStats(route.elevation);
  if (route.points.length < 2) {
    elevationState = "none"; elevationPending = null; $("elevation-status").textContent = "Add at least two waypoints to see elevation."; renderMovingTime(); return;
  }
  elevationState = "loading"; renderMovingTime();
  $("elevation-status").textContent = "Loading elevation…";
  const controller = elevationController;
  elevationPending = elevations.profile(route.points, controller.signal).then((profile) => {
    if (controller.signal.aborted || elevationKey !== key) return null;
    if (!profile) { elevationState = "unavailable"; renderMovingTime(); $("elevation-status").textContent = "Elevation needs two distinct waypoints."; return null; }
    elevationProfile = profile; drawElevation(profile); elevationStats(profile);
    elevationState = "ready"; renderMovingTime();
    route.elevation = { geometry: key, ascent: profile.ascent, descent: profile.descent }; save();
    $("elevation-status").textContent = profile.missing ? `Partial terrain coverage: ${profile.missing} ${profile.missing === 1 ? "sample" : "samples"} unavailable. Terrain: Mapterhorn / USGS 3DEP.` : "Terrain: Mapterhorn / USGS 3DEP.";
    return profile;
  }).catch((error) => {
    if (controller.signal.aborted) return null;
    elevationState = "unavailable"; renderMovingTime();
    $("elevation-status").textContent = error.message || "Elevation couldn't load. Try again.";
    $("retry-elevation").hidden = false;
    return null;
  });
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
$("new-route").addEventListener("click", () => {
  if ((route.points.length || route.name) && !confirm("Start a new route? This replaces the draft in this browser; your saved account route stays unchanged.")) return;
  change(empty()); const next = new URL(location.href); next.searchParams.delete("route"); history.replaceState(null, "", `${next.pathname}${next.search}${next.hash}`);
  accountStatus("New local draft. Save it to your account when you're ready.");
});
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

function accountView() {
  const signed = session.signedIn;
  $("save-route").hidden = !signed; $("account-routes").hidden = !signed; $("account-signin").hidden = signed;
  $("planner-account").href = signed ? "/account" : "/account?next=/plan";
  $("planner-account").textContent = "Account";
  if (signed) $("account-note").textContent = "Save routes to your account. Turn on sync in the Android app to bring them to your phone. Free includes 100 routes; Pro is unlimited.";
}

const syncError = (error) => {
  if (error instanceof SignedOut) { accountView(); accountStatus("Sign in again to access your account."); }
  else if (error instanceof Offline || error instanceof Refused) accountStatus(wording(error));
  else if (error instanceof Error && error.message && !error.message.startsWith("HTTP ")) accountStatus(error.message);
  else accountStatus(wording(error));
};

async function listRoutes() {
  $("account-routes").disabled = true;
  accountStatus("Loading your routes…");
  try {
    const rows = await sync.list();
    const list = $("account-route-list"); list.replaceChildren();
    if (!rows.length) accountStatus("No routes have synced to your account yet.");
    else {
      accountStatus(`${rows.length} ${rows.length === 1 ? "route" : "routes"} on your account.`);
      for (const row of rows) {
        const button = document.createElement("button"), small = document.createElement("small");
        button.type = "button"; button.textContent = row.summary?.name || "Untitled route";
        small.textContent = row.summary?.mode === "STRAIGHT_LINE" ? "Open route" : "Open as a manual copy";
        button.append(small); button.addEventListener("click", () => openRoute(row.uid)); list.append(button);
      }
    }
  } catch (error) { syncError(error); }
  finally { $("account-routes").disabled = false; }
}

async function openRoute(uid) {
  if (route.account?.uid !== uid && (route.points.length || route.name) && !confirm("Open this saved route? It replaces the draft in this browser. Unsaved changes will be lost.")) return;
  try {
    const { route: next, editable } = await sync.load(uid);
    change(next); fit();
    const url = new URL(location.href); if (editable) url.searchParams.set("route", uid); else url.searchParams.delete("route"); history.replaceState(null, "", `${url.pathname}${url.search}${url.hash}`);
    accountStatus(editable ? "Opened from your account. Changes are sent only when you save." : "Opened as a manual copy. The phone's original route stays unchanged; save to create a separate route.");
  } catch (error) { syncError(error); }
}

$("account-routes").addEventListener("click", listRoutes);
$("save-route").addEventListener("click", async () => {
  if (syncing) return;
  clearTimeout(renameTimer);
  const named = { ...route, name: $("route-name").value };
  if (named.name !== route.name) change(named);
  syncing = true; render(); accountStatus("Saving to your account…");
  try {
    if (elevationPending) await elevationPending;
    const saved = await sync.save(route);
    route = saved; save(); render();
    const url = new URL(location.href); url.searchParams.set("route", saved.account.uid); history.replaceState(null, "", `${url.pathname}${url.search}${url.hash}`);
    accountStatus("Saved to your account. Turn on sync in the Android app to bring it to your phone.");
  } catch (error) { syncError(error); }
  finally { syncing = false; render(); }
});
accountView();

function fit() {
  const bounds = routeBounds(route.points);
  if (map && bounds) map.fitBounds(bounds, { padding: 65, maxZoom: 15, duration: 0 });
}

function add(lngLat) {
  if (route.points.length >= MAX_POINTS) { status(`A route can have up to ${MAX_POINTS} waypoints.`); return; }
  const p = point(lngLat.lat, lngLat.lng);
  if (p) updatePoints([...route.points, p]);
}

const locationStatus = (message) => {
  $("planner-location-status").textContent = message;
  $("planner-location-status").hidden = !message;
};
wireMapShare($("share-map"), () => map, locationStatus);

$("locate").addEventListener("click", () => {
  if (!map || locating) return;
  locating = true;
  $("locate").disabled = true;
  const previousState = $("ai-state").value;
  const finish = () => { locating = false; $("locate").disabled = false; };
  requestPlannerLocation(navigator.geolocation, async (position) => {
    map.flyTo({ center: [position.lon, position.lat], zoom: position.zoom, duration: 0 });
    const next = viewUrl(location.href, position);
    history.replaceState(null, "", `${next.pathname}${next.search}${next.hash}`);
    if (!AI_ROUTE_SEARCH_ENABLED) {
      locationStatus("Location centered.");
      finish();
      return;
    }
    locationStatus("Location centered. Checking the state for AI search…");
    try {
      const response = await fetch("/api/trails", { signal: AbortSignal.timeout(8000) });
      if (!response.ok) throw Error("Trail states unavailable");
      const data = await response.json();
      const state = Array.isArray(data.states) ? trailStateAt(data.states, position.lat, position.lon) : "";
      if (state && $("ai-state").value === previousState) $("ai-state").value = state;
      locationStatus(state ? `Location centered. State: ${state}.` : "Location centered. Choose a state for AI search.");
    } catch {
      locationStatus("Location centered. Choose a state for AI search if it is not filled in.");
    } finally { finish(); }
  }, (message) => { locationStatus(message); finish(); });
});

async function start() {
  try {
    const [maplibre, { outdoorsStyle }, response] = await Promise.all([import("/static/maplibre-gl/maplibre-gl.mjs"), import("/static/map-style.js"), fetch("/api/map")]);
    if (!response.ok) throw new Error(`Map archive: ${response.status}`);
    const style = addMapLayers(outdoorsStyle(await response.json()), true);
    const view = readView(location.search);
    map = new maplibre.Map({ container: $("planner-map"), style, center: [view.lon, view.lat], zoom: view.zoom, minZoom: 2, maxZoom: 18, renderWorldCopies: false, attributionControl: { compact: true }, cooperativeGestures: matchMedia("(pointer: coarse)").matches });
    $("locate").disabled = false;
    $("share-map").disabled = false;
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
  } catch {
    $("map-status").textContent = "The map could not load. You can still import and export GPX.";
  }
}

render();
start();
const requested = new URLSearchParams(location.search).get("route");
if (accountUid(requested) && session.signedIn && route.account?.uid !== requested) openRoute(requested);
else if (accountUid(requested) && session.signedIn) accountStatus("This draft is linked to your account. Save changes when you're ready.");
else if (accountUid(requested)) {
  $("account-signin").href = `/account?next=${encodeURIComponent(`/plan?route=${requested}`)}`;
  $("planner-account").href = $("account-signin").href;
  accountStatus("Sign in to open this route from your account.");
}


setupRouteSearch(session, () => {
  if (!ready || !map) return null;
  const center = map.getCenter();
  return [center.lat, center.lng];
}, next => {
  if ((route.points.length || route.name) && !confirm("Replace the local draft with this trail? Your saved routes stay unchanged.")) return;
  clearTimeout(renameTimer);
  change(next);
  fit();
  status("Opened as a local draft. Review the route before saving.");
});
