import { Session, SignedOut } from "./account-js/session.js";
import { addMapLayers } from "./map-layers.js";
import { sharedMapView, wireMapLocation, wireMapShare } from "./map-controls.js";

const $ = (id) => document.getElementById(id);
const data = JSON.parse($("guide-data").textContent);
const status = (message) => { if ($("guide-status")) $("guide-status").textContent = message; };
let map, ready = false, current = data;
const sharedView = sharedMapView(location.search);
const mapStatus = (message) => { if ($("guide-location-status")) $("guide-location-status").textContent = message; };
wireMapLocation($("locate"), () => map, mapStatus);
wireMapShare($("share-map"), () => map, mapStatus);

if (data.directory) {
  const cards = [...document.querySelectorAll(".guide-card")];
  const filter = () => {
    const query = $("guide-search").value.trim().toLowerCase();
    let visible = 0;
    for (const card of cards) { card.hidden = !!query && !card.dataset.search.includes(query); if (!card.hidden) visible++; }
    for (const section of document.querySelectorAll(".guide-section")) {
      const list = [...section.querySelectorAll(".guide-card")];
      if (list.length) section.hidden = !list.some((card) => !card.hidden);
    }
    $("guide-count").textContent = query ? `${visible} ${visible === 1 ? "guide" : "guides"} found.` : `${cards.length} guides to explore.`;
  };
  $("guide-search").addEventListener("input", filter); filter();
}

function element(tag, text, cls) {
  const el = document.createElement(tag); if (text) el.textContent = text; if (cls) el.className = cls; return el;
}

function journeyAction(j) {
  let action = $("guide-action");
  if (!action) {
    action = element("a", "Download walk-today waypoints", "btn-primary"); action.id = "guide-action";
    $("guide-share").before(action);
  }
  action.href = `/api/guides/historical/${j.id}/gpx`; action.hidden = false; action.onclick = downloadJourney;
}

function fullJourney(j) {
  const lock = $("journey-lock"), body = $("journey-full");
  if (lock) lock.hidden = true;
  if (!body) return;
  body.hidden = false; body.replaceChildren();
  const stops = element("section", null, "guide-box"); stops.append(element("h2", "Stops and passages"));
  const list = element("ol", null, "guide-stops");
  for (const s of j.stops ?? []) {
    const item = element("li"); item.append(element("strong", s.name), element("small", [s.date, s.placed].filter(Boolean).join(" · ")));
    if (s.passage) item.append(element("p", s.passage)); list.append(item);
  }
  stops.append(list); body.append(stops);
  if (j.walk) {
    const walk = element("section", null, "guide-box"); walk.append(element("h2", `Walk it today: ${j.walk.name || ""}`), element("p", j.walk.note), element("p", j.walk.differs)); body.append(walk);
  }
  if (j.context) { const context = element("section", null, "guide-box"); context.append(element("h2", "Historical context"), element("p", j.context)); body.append(context); }
  if (j.how?.length) {
    const how = element("section", null, "guide-box"), list = element("ul", null, "guide-stops");
    how.append(element("h2", "How they did it"), element("p", "History, not advice."));
    for (const h of j.how) { const item = element("li"); item.append(element("strong", h.about), element("small", [h.author, h.book, h.chapter].filter(Boolean).join(" · ")), element("p", h.passage)); list.append(item); }
    how.append(list); body.append(how);
  }
  if (j.walk?.points?.length >= 2) journeyAction(j);
}

async function downloadJourney(event) {
  event.preventDefault();
  const meta = (name) => document.querySelector(`meta[name="${name}"]`).content;
  const session = new Session({ url: meta("supabase-url"), key: meta("supabase-key") });
  try {
    const response = session.signedIn ? await session.request(event.currentTarget.href) : await fetch(event.currentTarget.href);
    if (!response.ok) throw new Error("GPX unavailable");
    const url = URL.createObjectURL(await response.blob()), a = document.createElement("a");
    a.href = url; a.download = `${data.id}-walk-today.gpx`; a.hidden = true; document.body.append(a); a.click(); a.remove(); setTimeout(() => URL.revokeObjectURL(url), 1000);
  } catch { status("The walk-today waypoints couldn't download. Try again."); }
}

function geo(lines, stops = [], tiers = []) {
  return { type: "FeatureCollection", features: [
    ...lines.map((line, index) => ({ type: "Feature", properties: { kind: "line", index, tier: tiers[index] || "verified" }, geometry: { type: "LineString", coordinates: line } })).filter((f) => f.geometry.coordinates.length >= 2),
    ...stops.filter((s) => Array.isArray(s.at) && s.at.length === 2).map((s) => ({ type: "Feature", properties: { kind: "stop", name: s.name }, geometry: { type: "Point", coordinates: [s.at[1], s.at[0]] } })),
  ] };
}

function linesFor(d) {
  return d.kind === "long" ? d.lines ?? [] : (d.segments ?? []).map((s) => s.line ?? []);
}

function fit(lines) {
  const all = lines.flat();
  if (!map || !all.length) return;
  const bounds = all.reduce((b, p) => [[Math.min(b[0][0], p[0]), Math.min(b[0][1], p[1])], [Math.max(b[1][0], p[0]), Math.max(b[1][1], p[1])]], [[all[0][0], all[0][1]], [all[0][0], all[0][1]]]);
  map.fitBounds(bounds, { padding: 35, maxZoom: 13, duration: 0 });
}

function draw() {
  if (!map || !ready) return;
  const lines = linesFor(current), stops = current.kind === "historical" ? current.stops ?? [] : [];
  const tiers = current.kind === "historical" ? (current.segments ?? []).map((s) => s.tier) : [];
  map.getSource("guide").setData(geo(lines, stops, tiers));
  if (!sharedView) fit([...lines, stops.filter((s) => Array.isArray(s.at) && s.at.length === 2).map((s) => [s.at[1], s.at[0]])]);
  if ($("guide-legend")) $("guide-legend").hidden = current.kind !== "historical" || !lines.length;
  if (!lines.some((line) => line.length >= 2) && !stops.some((s) => Array.isArray(s.at) && s.at.length === 2)) {
    $("guide-map-status").hidden = false; $("guide-map-status").textContent = current.pro ? "Sign in with Pro to show the full historical map." : "No map geometry is available for this guide.";
  } else $("guide-map-status").hidden = true;
}

async function startMap() {
  if (!$("guide-map")) return;
  try {
    const [maplibre, { outdoorsStyle }, response] = await Promise.all([import("/static/maplibre-gl/maplibre-gl.mjs"), import("/static/map-style.js"), fetch("/api/map")]);
    if (!response.ok) throw new Error("Map archive unavailable");
    const center = sharedView ? [sharedView.lon, sharedView.lat] : current.kind === "long" && current.start ? [current.start[1], current.start[0]] : [-98, 39];
    map = new maplibre.Map({ container: $("guide-map"), style: addMapLayers(outdoorsStyle(await response.json()), true), center, zoom: sharedView?.zoom ?? 4, minZoom: 2, maxZoom: 18, renderWorldCopies: false, attributionControl: { compact: true }, cooperativeGestures: matchMedia("(pointer: coarse)").matches });
    $("locate").disabled = false;
    $("share-map").disabled = false;
    map.addControl(new maplibre.NavigationControl({ showCompass: false }), "top-right");
    map.addControl(new maplibre.ScaleControl({ unit: "imperial" }), "bottom-right");
    const setup = () => {
      if (ready || !map.isStyleLoaded()) return; ready = true;
      map.addSource("guide", { type: "geojson", data: geo([], []) });
      map.addLayer({ id: "guide-halo", type: "line", source: "guide", filter: ["==", ["get", "kind"], "line"], layout: { "line-cap": "round", "line-join": "round" }, paint: { "line-color": "#fff", "line-width": 7 } });
      map.addLayer({ id: "guide-line", type: "line", source: "guide", filter: ["==", ["get", "kind"], "line"], layout: { "line-cap": "round", "line-join": "round" }, paint: { "line-color": "#e58a38", "line-width": 4, "line-dasharray": ["match", ["get", "tier"], "approximate", ["literal", [1, 2]], "reconstructed", ["literal", [3, 2]], ["literal", [1, 0]]] } });
      map.addLayer({ id: "guide-stop", type: "circle", source: "guide", filter: ["==", ["get", "kind"], "stop"], paint: { "circle-radius": 5, "circle-color": "#142b25", "circle-stroke-width": 2, "circle-stroke-color": "#fff" } });
      draw();
    };
    map.on("style.load", setup); map.on("load", setup); if (map.isStyleLoaded()) setup();
    map.on("click", "guide-stop", (event) => { const p = event.features?.[0]?.properties; if (p?.name) status(p.name); });
    map.on("mouseenter", "guide-stop", () => { map.getCanvas().style.cursor = "pointer"; });
    map.on("mouseleave", "guide-stop", () => { map.getCanvas().style.cursor = ""; });
    map.on("error", (e) => { if (e.sourceId === "outdoors" || e.error?.message?.includes("WebGL")) { $("guide-map-status").hidden = false; $("guide-map-status").textContent = "The map couldn't load. The guide details are still available."; } });
  } catch { $("guide-map-status").textContent = "The map couldn't load. The guide details are still available."; }
}

if (!data.directory) {
  $("guide-share").addEventListener("click", async () => {
    try { await navigator.clipboard.writeText(location.href); status("Guide link copied."); }
    catch { status("Copy the address from your browser to share this guide."); }
  });
  for (const button of document.querySelectorAll("[data-section]")) button.addEventListener("click", () => {
    const index = Number(button.dataset.section), line = current.lines?.[index];
    if (line?.length) fit([line]);
  });
  if (data.kind === "historical" && data.pro) {
    const meta = (name) => document.querySelector(`meta[name="${name}"]`).content;
    const session = new Session({ url: meta("supabase-url"), key: meta("supabase-key") });
    if (session.signedIn) {
      session.request(`/api/guides/historical/${data.id}`).then(async (response) => {
        const result = await response.json();
        if (result.access !== "full") {
          const link = $("journey-signin"); link.textContent = "Upgrade to Pro to use this feature"; link.href = "/#pro";
          $("journey-lock").querySelector("p").textContent = "This journey is Pro. Free accounts cannot download its GPX.";
          status("This journey is part of the Pro collection.");
          return;
        }
        current = result.journey; fullJourney(current); draw(); status("Full journey opened with your Pro account.");
      }).catch((error) => { if (error instanceof SignedOut) status("Sign in again to read the full journey."); else status("The full journey couldn't load. Try again."); });
    }
  }
  if (data.kind === "historical" && $("guide-action")) $("guide-action").onclick = downloadJourney;
  startMap();
}
