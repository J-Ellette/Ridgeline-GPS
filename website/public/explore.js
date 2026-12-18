import { DESTINATIONS, US, findDestination, formatCoordinates, parseCoordinates, readView, viewUrl } from "./map-data.js";

const $ = (id) => document.getElementById(id);
const publicMap = $("public-map");
const homeMap = $("home-map");
const layers = {
  trails: ["trail", "trail-name"],
  protected: ["protected", "protected-line"],
  labels: ["place", "trail-name", "protected-label"],
};

async function mapLibrary() {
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
    button.addEventListener("click", () => go(d));
    list.append(button);
  }

  let map, pending = null, failed = false, loaded = false;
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
  const go = (d) => {
    if (!d) return;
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
    if (d) go(d);
    else say("Try a starting point below, or enter latitude, longitude (for example 40.34, -105.68).");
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
    $("selection-title").textContent = p.name || "Unnamed trail";
    const detail = [];
    if (p.surface) detail.push(`Surface: ${String(p.surface).replaceAll("_", " ")}`);
    if (p.sac_scale) detail.push(`Hiking scale: ${p.sac_scale}`);
    if (p.visibility) detail.push(`Visibility: ${String(p.visibility).replaceAll("_", " ")}`);
    $("selection-info").textContent = detail.join(" · ") || "Trail data from OpenStreetMap. Check local conditions before heading out.";
    $("selection").hidden = false;
    if (matchMedia("(max-width: 760px)").matches) panelOpen(true);
  };
  $("selection-close").addEventListener("click", () => {
    $("selection").hidden = true;
    if (map?.getLayer("selected-trail")) map.setFilter("selected-trail", ["==", ["get", "name"], ""]);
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
    const result = await mapLibrary();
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
      setLayer("trails", $("trails-layer").checked);
      setLayer("protected", $("protected-layer").checked);
      setLayer("labels", $("labels-layer").checked);
      if (pending) { go(pending); pending = null; }
      update();
    });
    map.on("error", (e) => {
      if (failed || !e.error) return;
      if (e.error.message?.includes("WebGL") || (!loaded && e.error.message?.includes("Failed to fetch")) || e.sourceId === "outdoors") {
        failed = true;
        $("map-status").hidden = false;
        status($("map-status"), e.sourceId === "outdoors" ? "Some map tiles couldn't load. Check your connection and reload to try again." : "The map couldn't load. Check your connection and reload to try again.");
      }
    });
    map.on("moveend", writeView);
    map.on("move", update);
    map.on("click", (e) => {
      if (!loaded || !$("trails-layer").checked) return;
      const feature = map.queryRenderedFeatures(e.point, { layers: ["trail"] })[0];
      if (!feature) return;
      select(feature);
      const name = feature.properties?.name;
      map.setFilter("selected-trail", name ? ["==", ["get", "name"], name] : ["==", ["get", "name"], ""]);
    });
    map.on("mousemove", (e) => {
      if (loaded && $("trails-layer").checked) publicMap.style.cursor = map.queryRenderedFeatures(e.point, { layers: ["trail"] }).length ? "pointer" : "";
    });
    const resize = new ResizeObserver(() => map.resize());
    resize.observe(publicMap);
  } catch {
    status($("map-status"), "The map couldn't load. Check your connection and reload to try again.");
  }
}

preview();
main();
