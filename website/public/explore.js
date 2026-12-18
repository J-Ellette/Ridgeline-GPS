import { DESTINATIONS, US, findDestination, formatCoordinates, parseCoordinates, readView, trailFilters, trailPath, trailStateAt, trailStats, viewUrl } from "./map-data.js";
import { POI_GROUPS, TERRAIN_TILES, addMapLayers, poiCategory, poiFilter, poiLabel } from "./map-layers.js";

const $ = (id) => document.getElementById(id);
const publicMap = $("public-map");
const homeMap = $("home-map");
const layers = {
  trails: ["trail", "trail-name"],
  protected: ["protected", "protected-line"],
  labels: ["place", "trail-name", "protected-label"],
};

async function mapLibrary(rich = false) {
  const [maplibre, { outdoorsStyle }, response] = await Promise.all([
    import("/static/maplibre-gl/maplibre-gl.mjs"), import("/static/map-style.js"), fetch("/api/map"),
  ]);
  if (!response.ok) throw new Error(`Map archive: ${response.status}`);
  const archive = await response.json();
  const style = outdoorsStyle(archive);
  style.layers.push({
    id: "protected-label", type: "symbol", source: "outdoors", "source-layer": "protected_label", minzoom: 8,
    layout: { "text-field": ["get", "name"], "text-font": ["Noto Sans Regular"], "text-size": 12, "text-max-width": 8 },
    paint: { "text-color": "#285C3B", "text-halo-color": "#F2EFE7", "text-halo-width": 1.5 },
  });
  if (rich) addMapLayers(style);
  return { maplibre, style };
}

const status = (el, text) => { if (el) el.textContent = text; };
const say = (text) => status($("search-message"), text);

async function preview() {
  if (!homeMap) return;
  const message = $("home-map-status");
  const load = async () => {
    try {
      const { maplibre, style } = await mapLibrary();
      const map = new maplibre.Map({
        container: homeMap, style, center: [-105.68, 40.34], zoom: 10, interactive: false,
        attributionControl: false, renderWorldCopies: false,
      });
      map.on("load", () => message.hidden = true);
      map.on("error", (e) => {
        if (e.error?.message?.includes("WebGL") || e.sourceId === "outdoors") {
          message.hidden = false;
          status(message, "The map preview is unavailable. Open the full map to explore.");
        }
      });
    } catch {
      status(message, "The map preview is unavailable. Open the full map to try again.");
    }
  };
  if ("IntersectionObserver" in window) {
    const observer = new IntersectionObserver((entries) => {
      if (!entries.some((e) => e.isIntersecting)) return;
      observer.disconnect();
      load();
    }, { rootMargin: "300px" });
    observer.observe(homeMap);
  } else load();
}

async function main() {
  if (!publicMap) return;
  const panel = $("map-panel"), toggle = $("panel-toggle");
  const panelOpen = (open, focus = false) => {
    panel.hidden = !open;
    toggle.setAttribute("aria-expanded", String(open));
    if (open && focus) panel.querySelector("input").focus();
  };
  toggle.addEventListener("click", () => panelOpen(panel.hidden, true));
  $("panel-close").addEventListener("click", () => { panelOpen(false); toggle.focus(); });
  if (matchMedia("(max-width: 760px)").matches) panelOpen(false);
  const list = $("destinations");
  for (const d of DESTINATIONS) {
    const button = document.createElement("button");
    button.type = "button";
    button.textContent = d.name;
    const region = document.createElement("small");
    region.textContent = d.region;
    button.append(region);
    button.addEventListener("click", () => go(d, true));
    list.append(button);
  }

  let map, pending = null, failed = false, loaded = false, trailStates = [], trailRequest = 0, detailRequest = 0, selectedId = "", selectedTrail = null;
  let manualState = false;
  const stateSelect = $("trail-state");
  const params = new URLSearchParams(location.search);
  const hill = $("hillshade-layer"), poi = $("poi-layer"), poiInputs = Array.from(document.querySelectorAll("#poi-filters input"));
  if (params.get("hillshade") === "0") hill.checked = false;
  if (params.has("pois")) {
    const enabled = params.get("pois").split(",").filter((key) => POI_GROUPS[key]);
    poi.checked = enabled.length > 0;
    for (const input of poiInputs) input.checked = enabled.includes(input.value);
  }
  const syncLayers = () => {
    const next = new URL(location.href);
    if (hill.checked) next.searchParams.delete("hillshade"); else next.searchParams.set("hillshade", "0");
    if (poi.checked) next.searchParams.set("pois", poiInputs.filter((i) => i.checked).map((i) => i.value).join(",")); else next.searchParams.delete("pois");
    history.replaceState(null, "", `${next.pathname}${next.search}${next.hash}`);
    $("open-planner").href = `/plan${next.search}`;
  };
  $("open-planner").href = `/plan${location.search}`;
  $("open-planner").addEventListener("click", (event) => {
    if (!map) return;
    const center = map.getCenter();
    const next = viewUrl(location.href, { lat: center.lat, lon: center.lng, zoom: map.getZoom() });
    event.currentTarget.href = `/plan${next.search}`;
  });
  const applyPoi = () => {
    if (!map || !loaded) return;
    const filter = poiFilter(poiInputs.filter((i) => i.checked).map((i) => i.value));
    for (const id of ["poi-points", "poi-symbols", "poi-names"]) {
      map.setFilter(id, filter);
      map.setLayoutProperty(id, "visibility", poi.checked ? "visible" : "none");
    }
  };
  const applyHill = () => {
    if (!map || !loaded) return;
    map.setLayoutProperty("hillshade", "visibility", hill.checked ? "visible" : "none");
    if (!hill.checked) { $("terrain-status").textContent = ""; $("retry-terrain").hidden = true; }
  };
  hill.addEventListener("change", () => { applyHill(); syncLayers(); });
  poi.addEventListener("change", () => {
    if (poi.checked && !poiInputs.some((input) => input.checked)) for (const input of poiInputs) input.checked = true;
    applyPoi(); syncLayers();
  });
  for (const input of poiInputs) input.addEventListener("change", () => {
    if (input.checked) poi.checked = true;
    else if (!poiInputs.some((i) => i.checked)) poi.checked = false;
    applyPoi(); syncLayers();
  });
  $("retry-terrain").addEventListener("click", () => {
    if (!map || !loaded) return;
    $("terrain-status").textContent = "Retrying hillshade…";
    $("retry-terrain").hidden = true;
    map.getSource("terrain").setTiles([`${TERRAIN_TILES}?retry=${Date.now()}`]);
  });
  const filters = new FormData();
  for (const [name, id] of Object.entries({ difficulty: "trail-difficulty", shape: "trail-shape", maxDistance: "trail-max-distance", maxGain: "trail-max-gain" })) {
    if (params.has(name)) { $(id).value = params.get(name); filters.set(name, params.get(name)); }
    $(id).addEventListener("change", () => {
      if ($(id).value) filters.set(name, $(id).value); else filters.delete(name);
      if (stateSelect.value) findTrails($("search").value.trim(), lastNearby);
    });
  }
  let lastNearby = false;
  if (/^[A-Z]{2}$/.test(params.get("state") || "")) { manualState = true; stateSelect.value = params.get("state"); }
  const addOption = (state) => {
    if (!state || Array.from(stateSelect.options).some((o) => o.value === state)) return;
    const option = document.createElement("option");
    option.value = state;
    option.textContent = state;
    stateSelect.append(option);
  };
  if (manualState) { addOption(params.get("state")); stateSelect.value = params.get("state"); }
  const stateName = (state) => trailStates.find((s) => s.code === state)?.name ?? state;
  const setState = (state, manual = false) => {
    if (!state) return;
    addOption(state);
    stateSelect.value = state;
    if (manual) manualState = true;
  };
  const trailMessage = (text) => status($("trail-message"), text);
  const clearResults = () => $("trail-results").replaceChildren();
  const resultButton = (trail) => {
    const row = document.createElement("div");
    const button = document.createElement("button");
    button.type = "button";
    button.textContent = trail.name;
    const meta = document.createElement("small");
    meta.textContent = [stateName(trail.state), trailStats(trail)].filter(Boolean).join(" · ");
    button.append(meta);
    button.addEventListener("click", () => openTrail(trail.state, trail.id));
    const link = document.createElement("a");
    link.href = trailPath(trail.state, trail.id, trail.name);
    link.textContent = "Trail profile →";
    link.setAttribute("aria-label", `Open ${trail.name} trail profile`);
    row.append(button, link);
    return row;
  };
  const openTrail = async (state, id) => {
    const mine = ++detailRequest;
    try {
      const response = await fetch(`/api/trails/${state}/${encodeURIComponent(id)}`);
      if (!response.ok) { if (mine === detailRequest) trailMessage(response.status === 404 ? "This trail is no longer available." : "This trail couldn't load. Try again."); return; }
      const trail = await response.json();
      if (mine !== detailRequest) return;
      setState(state, true);
      selectTrail(trail);
      const next = new URL(location.href);
      next.searchParams.set("state", state);
      next.searchParams.set("trail", id);
      history.replaceState(null, "", `${next.pathname}${next.search}${next.hash}`);
      if (trail.bounds?.length === 4 && map) {
        const [south, west, north, east] = trail.bounds;
        map.fitBounds([[west, south], [east, north]], { padding: { top: 60, bottom: 60, left: 45, right: 45 }, maxZoom: 15, duration: matchMedia("(prefers-reduced-motion: reduce)").matches ? 0 : 650 });
      } else if (trail.start && map) go({ lat: trail.start[0], lon: trail.start[1], zoom: 13 });
    } catch {
      if (mine === detailRequest) trailMessage("This trail couldn't load. Check your connection and try again.");
    }
  };
  const findTrails = async (query = "", nearby = false) => {
    const state = stateSelect.value;
    if (!state) { trailMessage("Choose a state to find trails."); stateSelect.focus(); return; }
    const active = trailFilters(filters);
    if (!query && !nearby && !Object.keys(active).length) { trailMessage("Enter a trail name, choose trails near the map center or select a filter."); return; }
    if (nearby && !map) { trailMessage("Wait for the map to load, then try again."); return; }
    lastNearby = nearby;
    const current = new URL(location.href);
    if (query) current.searchParams.set("q", query); else current.searchParams.delete("q");
    for (const name of ["difficulty", "shape", "maxDistance", "maxGain"]) {
      if (active[name]) current.searchParams.set(name, active[name]); else current.searchParams.delete(name);
    }
    history.replaceState(null, "", `${current.pathname}${current.search}${current.hash}`);
    const mine = ++trailRequest;
    clearResults();
    trailMessage("Looking for trails…");
    const url = new URL("/api/trails", location.origin);
    url.searchParams.set("state", state);
    if (query) url.searchParams.set("q", query);
    for (const [name, value] of Object.entries(active)) url.searchParams.set(name, value);
    if (nearby && map) {
      const c = position();
      url.searchParams.set("lat", c.lat);
      url.searchParams.set("lon", c.lon);
    }
    try {
      const response = await fetch(url);
      if (!response.ok) throw new Error(`Trail search: ${response.status}`);
      const data = await response.json();
      if (mine !== trailRequest) return;
      if (!data.trails.length) { trailMessage("No trails found. Try a shorter name, a different state or fewer filters."); return; }
      trailMessage(`${data.trails.length} ${data.trails.length === 1 ? "trail" : "trails"} found in ${stateName(state)}.`);
      for (const trail of data.trails) $("trail-results").append(resultButton(trail));
    } catch {
      if (mine === trailRequest) trailMessage("Trail search is unavailable. Check your connection and try again.");
    }
  };
  stateSelect.addEventListener("change", () => {
    manualState = true;
    ++trailRequest;
    clearResults();
    $("selection-close").click();
    trailMessage(stateSelect.value ? `Search trails in ${stateName(stateSelect.value)}.` : "Choose a state to search by trail name.");
    const next = new URL(location.href);
    if (stateSelect.value) next.searchParams.set("state", stateSelect.value); else next.searchParams.delete("state");
    next.searchParams.delete("trail");
    history.replaceState(null, "", `${next.pathname}${next.search}${next.hash}`);
  });
  $("nearby-trails").addEventListener("click", () => findTrails("", true));
  $("trail-clear-filters").addEventListener("click", () => {
    for (const [name, id] of Object.entries({ difficulty: "trail-difficulty", shape: "trail-shape", maxDistance: "trail-max-distance", maxGain: "trail-max-gain" })) { filters.delete(name); $(id).value = ""; }
    if (stateSelect.value) findTrails($("search").value.trim(), lastNearby);
  });
  fetch("/api/trails").then((r) => {
    if (!r.ok) throw new Error(`Trail states: ${r.status}`);
    return r.json();
  }).then((data) => {
    trailStates = data.states;
    for (const state of trailStates) {
      let option = Array.from(stateSelect.options).find((o) => o.value === state.code);
      if (!option) { option = document.createElement("option"); option.value = state.code; stateSelect.append(option); }
      option.textContent = state.name;
    }
    if (stateSelect.value) trailMessage(`Search trails in ${stateName(stateSelect.value)}.`);
    if (stateSelect.value && (params.has("q") || Object.keys(trailFilters(filters)).length)) {
      if (params.has("q")) $("search").value = params.get("q");
      findTrails(params.get("q") || "", false);
    }
    if (!manualState && map && map.getZoom() >= 8) {
      const c = position();
      setState(trailStateAt(trailStates, c.lat, c.lon));
    }
    if (params.get("trail") && stateSelect.value) openTrail(stateSelect.value, params.get("trail"));
  }).catch(() => { trailMessage("State and trail data is unavailable. Try again shortly."); });
  const position = () => {
    const c = map.getCenter();
    return { lat: c.lat, lon: c.lng, zoom: map.getZoom() };
  };
  const update = () => {
    if (!map) return;
    const c = position();
    $("map-coordinates").textContent = formatCoordinates(c.lat, c.lon);
    $("map-zoom").textContent = `Zoom ${c.zoom.toFixed(1)}`;
  };
  const writeView = () => {
    if (!map) return;
    const next = viewUrl(location.href, position());
    history.replaceState(null, "", `${next.pathname}${next.search}${next.hash}`);
    update();
  };
  const go = (d, clear = false) => {
    if (!d) return;
    if (clear) $("selection-close").click();
    if (d.state) setState(d.state);
    if (!map) { pending = d; return; }
    map.flyTo({ center: [d.lon, d.lat], zoom: d.zoom, duration: matchMedia("(prefers-reduced-motion: reduce)").matches ? 0 : 650 });
    say(d.name ? `Showing ${d.name}.` : `Showing ${formatCoordinates(d.lat, d.lon)}.`);
    if (matchMedia("(max-width: 760px)").matches) panelOpen(false);
  };
  $("map-search").addEventListener("submit", (e) => {
    e.preventDefault();
    const query = $("search").value.trim();
    if (!query) { say("Enter a place or coordinates."); return; }
    const d = parseCoordinates(query) ?? findDestination(query);
    if (d) go(d, true);
    else {
      say("Searching trail names in the selected state.");
      findTrails(query);
    }
  });
  $("reset-map").addEventListener("click", () => go(US));
  $("locate").addEventListener("click", () => {
    if (!navigator.geolocation) { say("This browser doesn't provide location. Enter coordinates instead."); return; }
    say("Finding your location…");
    navigator.geolocation.getCurrentPosition(
      (p) => go({ lat: p.coords.latitude, lon: p.coords.longitude, zoom: 13 }),
      (e) => say(e.code === 1 ? "Location permission was denied. You can still enter coordinates." : "Your location couldn't be found. Enter coordinates instead."),
      { timeout: 10000, maximumAge: 60000 },
    );
  });
  $("share-map").addEventListener("click", async () => {
    if (!map) return;
    const url = viewUrl(location.href, position());
    try {
      await navigator.clipboard.writeText(url.href);
      say("Map link copied.");
    } catch {
      if (location.protocol === "https:" || location.hostname === "localhost") say("Couldn't copy automatically. Copy the address from your browser.");
      else say("Copy the address from your browser to share this map.");
      history.replaceState(null, "", `${url.pathname}${url.search}${url.hash}`);
    }
  });
  const select = (feature) => {
    const p = feature.properties ?? {};
    ++detailRequest;
    selectedId = "";
    selectedTrail = null;
    if (map?.getSource("trail-detail")) map.getSource("trail-detail").setData({ type: "FeatureCollection", features: [] });
    $("selection-description").textContent = "";
    $("selection-profile").hidden = true;
    $("selection-title").textContent = p.name || "Unnamed trail";
    const detail = [];
    if (p.surface) detail.push(`Surface: ${String(p.surface).replaceAll("_", " ")}`);
    if (p.sac_scale) detail.push(`Hiking scale: ${p.sac_scale}`);
    if (p.visibility) detail.push(`Visibility: ${String(p.visibility).replaceAll("_", " ")}`);
    $("selection-info").textContent = detail.join(" · ") || "Trail data from OpenStreetMap. Check local conditions before heading out.";
    $("selection").hidden = false;
    if (matchMedia("(max-width: 760px)").matches) panelOpen(true);
  };
  const selectPoi = (feature) => {
    const p = feature.properties ?? {};
    ++detailRequest;
    selectedId = ""; selectedTrail = null;
    if (map?.getSource("trail-detail")) map.getSource("trail-detail").setData({ type: "FeatureCollection", features: [] });
    if (map?.getLayer("selected-trail")) map.setFilter("selected-trail", ["==", ["get", "name"], ""]);
    $("selection-title").textContent = p.name || poiLabel(p.class);
    const detail = [poiLabel(p.class)];
    if (p.ele !== undefined && p.ele !== null && p.ele !== "" && Number.isFinite(Number(p.ele))) detail.push(`${Math.round(Number(p.ele) * 3.28084).toLocaleString("en-US")} ft`);
    if (p.fee === true || p.fee === "true") detail.push("Fee reported");
    if (p.seasonal === true || p.seasonal === "true") detail.push("Seasonal");
    if (p.drinkable === "no") detail.push("Not marked potable");
    if (p.drinkable === "yes") detail.push("Marked potable");
    $("selection-info").textContent = detail.join(" · ");
    $("selection-description").textContent = "OpenStreetMap data. Check current access and conditions locally.";
    $("selection-profile").hidden = true;
    $("selection").hidden = false;
    if (matchMedia("(max-width: 760px)").matches) panelOpen(true);
  };
  const selectTrail = (trail) => {
    selectedId = trail.id;
    selectedTrail = trail;
    $("selection-title").textContent = trail.name;
    $("selection-info").textContent = [trailStats(trail), trail.verified ? "Verified against USGS trail data" : ""].filter(Boolean).join(" · ");
    $("selection-description").textContent = trail.description || "Trail data from OpenStreetMap. Check local conditions before heading out.";
    $("selection-profile").href = trailPath(trail.state, trail.id, trail.name);
    $("selection-profile").hidden = false;
    $("selection").hidden = false;
    if (map?.getLayer("selected-trail")) map.setFilter("selected-trail", ["==", ["get", "name"], ""]);
    drawSelectedTrail();
    if (matchMedia("(max-width: 760px)").matches) panelOpen(true);
  };
  const drawSelectedTrail = () => {
    if (selectedTrail && map?.getSource("trail-detail")) {
      import("./account-js/data.js").then(({ decodeLines }) => {
        if (!selectedTrail || selectedId !== selectedTrail.id) return;
        const coordinates = decodeLines(selectedTrail.geometry);
        map.getSource("trail-detail").setData(coordinates.length ? { type: "Feature", properties: {}, geometry: { type: "MultiLineString", coordinates } } : { type: "FeatureCollection", features: [] });
      });
    }
  };
  $("selection-close").addEventListener("click", () => {
    ++detailRequest;
    selectedId = "";
    selectedTrail = null;
    $("selection").hidden = true;
    $("selection-profile").hidden = true;
    if (map?.getLayer("selected-trail")) map.setFilter("selected-trail", ["==", ["get", "name"], ""]);
    if (map?.getSource("trail-detail")) map.getSource("trail-detail").setData({ type: "FeatureCollection", features: [] });
    const next = new URL(location.href);
    next.searchParams.delete("trail");
    history.replaceState(null, "", `${next.pathname}${next.search}${next.hash}`);
  });
  const setLayer = (key, checked) => {
    if (!map || !loaded) return;
    for (const id of layers[key]) map.setLayoutProperty(id, "visibility", checked ? "visible" : "none");
    if (key === "trails" && checked && !$("labels-layer").checked) map.setLayoutProperty("trail-name", "visibility", "none");
    if (key === "labels" && checked && !$("trails-layer").checked) map.setLayoutProperty("trail-name", "visibility", "none");
  };
  for (const [key, id] of Object.entries({ trails: "trails-layer", protected: "protected-layer", labels: "labels-layer" })) {
    $(id).addEventListener("change", (e) => setLayer(key, e.target.checked));
  }
  try {
    const result = await mapLibrary(true);
    const { maplibre } = result;
    const start = readView(location.search);
    map = new maplibre.Map({
      container: publicMap, style: result.style, center: [start.lon, start.lat], zoom: start.zoom,
      minZoom: 2, maxZoom: 18, renderWorldCopies: false, attributionControl: { compact: true },
      cooperativeGestures: matchMedia("(pointer: coarse)").matches,
    });
    map.addControl(new maplibre.NavigationControl({ showCompass: true }), "top-right");
    map.addControl(new maplibre.ScaleControl({ unit: "imperial" }), "bottom-right");
    map.on("load", () => {
      loaded = true;
      if (!failed) $("map-status").hidden = true;
      map.addLayer({
        id: "selected-trail", type: "line", source: "outdoors", "source-layer": "trail",
        filter: ["==", ["get", "name"], ""],
        layout: { "line-cap": "round", "line-join": "round" },
        paint: { "line-color": "#E58A38", "line-width": 4 },
      });
      map.addSource("trail-detail", { type: "geojson", data: { type: "FeatureCollection", features: [] } });
      map.addLayer({ id: "trail-detail-halo", type: "line", source: "trail-detail", layout: { "line-cap": "round", "line-join": "round" }, paint: { "line-color": "#fff", "line-width": 8 } });
      map.addLayer({ id: "trail-detail", type: "line", source: "trail-detail", layout: { "line-cap": "round", "line-join": "round" }, paint: { "line-color": "#E58A38", "line-width": 4 } });
      drawSelectedTrail();
      setLayer("trails", $("trails-layer").checked);
      setLayer("protected", $("protected-layer").checked);
      setLayer("labels", $("labels-layer").checked);
      applyHill(); applyPoi();
      if (pending) { go(pending); pending = null; }
      update();
    });
    map.on("error", (e) => {
      if (e.sourceId === "terrain") {
        $("terrain-status").textContent = "Hillshade is unavailable. The base map still works.";
        $("retry-terrain").hidden = false;
        return;
      }
      if (failed || !e.error) return;
      if (e.error.message?.includes("WebGL") || (!loaded && e.error.message?.includes("Failed to fetch")) || e.sourceId === "outdoors") {
        failed = true;
        $("map-status").hidden = false;
        status($("map-status"), e.sourceId === "outdoors" ? "Some map tiles couldn't load. Check your connection and reload to try again." : "The map couldn't load. Check your connection and reload to try again.");
      }
    });
    map.on("moveend", () => {
      writeView();
      if (!manualState && map.getZoom() >= 8) {
        const c = position();
        setState(trailStateAt(trailStates, c.lat, c.lon));
      }
    });
    map.on("move", update);
    map.on("click", (e) => {
      if (!loaded) return;
      if (poi.checked) {
        const point = map.queryRenderedFeatures(e.point, { layers: ["poi-points", "poi-symbols"] })[0];
        if (point && poiCategory(point.properties?.class)) { selectPoi(point); return; }
      }
      if (!$("trails-layer").checked) return;
      const feature = map.queryRenderedFeatures(e.point, { layers: ["trail"] })[0];
      if (!feature) return;
      select(feature);
      const name = feature.properties?.name;
      map.setFilter("selected-trail", name ? ["==", ["get", "name"], name] : ["==", ["get", "name"], ""]);
    });
    map.on("mousemove", (e) => {
      if (!loaded) return;
      const ids = [...(poi.checked ? ["poi-points", "poi-symbols"] : []), ...($("trails-layer").checked ? ["trail"] : [])];
      publicMap.style.cursor = ids.length && map.queryRenderedFeatures(e.point, { layers: ids }).length ? "pointer" : "";
    });
    const resize = new ResizeObserver(() => map.resize());
    resize.observe(publicMap);
  } catch {
    status($("map-status"), "The map couldn't load. Check your connection and reload to try again.");
  }
}

preview();
main();
