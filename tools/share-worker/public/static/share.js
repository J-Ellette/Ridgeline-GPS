/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */

// The shared trip plan page: the plan, its status, and (with a live track) where the hiker was last seen,
// refreshed every minute. Plan text is only ever put on the page with textContent.

import * as maplibregl from "./maplibre-gl/maplibre-gl.mjs";

const token = location.pathname.split("/")[2];
const panel = document.getElementById("panel");
const POLL_MS = 60_000;
const FULL_RELOAD_EVERY = 10;

let plan = null;
let track = [];
let polls = 0;
let clockSkew = 0;
let lastLoadedAt = 0;
let map = null;
let mapReady = false;
let fitted = false;

// --- Formatting -----------------------------------------------------------------------------------------

function timeIn(iso, timeZone) {
  const options = { weekday: "short", month: "short", day: "numeric", hour: "numeric", minute: "2-digit", timeZoneName: "short" };
  try {
    return new Intl.DateTimeFormat(undefined, { ...options, timeZone }).format(new Date(iso));
  } catch {
    return new Intl.DateTimeFormat(undefined, options).format(new Date(iso));
  }
}

function ago(ms) {
  const minutes = Math.round(ms / 60_000);
  if (minutes < 1) return "just now";
  if (minutes < 60) return `${minutes} min ago`;
  const hours = Math.floor(minutes / 60);
  if (hours < 48) return minutes % 60 === 0 || hours >= 10 ? `${hours} h ago` : `${hours} h ${minutes % 60} min ago`;
  return `${Math.floor(hours / 24)} days ago`;
}

function grace(minutes) {
  if (minutes <= 0) return "right after it";
  if (minutes % 60 === 0) return minutes === 60 ? "1 hour after it" : `${minutes / 60} hours after it`;
  return `${minutes} minutes after it`;
}

const serverNow = () => Date.now() + clockSkew;

// --- Page -----------------------------------------------------------------------------------------------

function el(tag, attrs = {}, ...children) {
  const node = document.createElement(tag);
  for (const [k, v] of Object.entries(attrs)) {
    if (k === "class") node.className = v;
    else node.setAttribute(k, v);
  }
  for (const child of children) {
    if (child === null || child === undefined || child === false) continue;
    node.append(child instanceof Node ? child : document.createTextNode(String(child)));
  }
  return node;
}

/** Replaces [node]'s children, skipping the absent ones (replaceChildren would print "null"). */
function fill(node, ...children) {
  node.replaceChildren(...children.filter((c) => c !== null && c !== undefined && c !== false));
}

function row(label, ...value) {
  return el("div", { class: "row" }, el("dt", {}, label), el("dd", {}, ...value));
}

/** { tone, headline, detail } for the plan as it stands now. */
function status(p) {
  const now = serverNow();
  const zone = p.time_zone;
  if (p.status === "back") {
    return { tone: "good", headline: `${p.hiker} is back`, detail: `Checked in ${timeIn(p.back_at, zone)}.` };
  }
  const returnBy = Date.parse(p.return_by);
  if (p.overdue_alert_sent) {
    return {
      tone: "alert",
      headline: `${p.hiker} hasn't checked in`,
      detail: `They planned to be back by ${timeIn(p.return_by, zone)}. ${p.contact_name} has been sent an overdue alert.`,
    };
  }
  if (now >= returnBy) {
    return {
      tone: "warn",
      headline: "Past the planned return time",
      detail: `${p.hiker} planned to be back by ${timeIn(p.return_by, zone)} and hasn't checked in yet. ` +
        `If there's still no check-in, ${p.contact_name} is emailed ${grace(p.alert_after_minutes)}.`,
    };
  }
  if (now < Date.parse(p.starts_at)) {
    return { tone: "neutral", headline: "Trip not started yet", detail: `Starts ${timeIn(p.starts_at, zone)}.` };
  }
  return { tone: "neutral", headline: `${p.hiker} is out on the trail`, detail: `Due back by ${timeIn(p.return_by, zone)}.` };
}

function render() {
  const p = plan;
  const s = status(p);
  const zone = p.time_zone;
  const last = track.at(-1);
  const th = p.trailhead;
  const worried = s.tone === "alert" || s.tone === "warn";

  fill(panel,
    el("p", { class: "brand" }, "Ridgeline GPS · Trip plan"),
    el("h1", {}, p.title),
    el("div", { class: `status ${s.tone}` }, el("strong", {}, s.headline), el("p", {}, s.detail)),
    worried
      ? el("p", { class: "emergency" },
        `If you can't reach ${p.hiker} and you're worried, call 911 (or the local emergency number) and give them this page's link or the GPX file below.`)
      : null,
    el("dl", {},
      row("Hiker", p.hiker),
      row("Starts", timeIn(p.starts_at, zone)),
      row("Due back by", timeIn(p.return_by, zone)),
      th ? row("Trailhead", th.name ? `${th.name} · ` : "", el("span", { class: "mono" }, `${th.lat.toFixed(5)}, ${th.lon.toFixed(5)}`)) : null,
      row("Contact", p.contact_name),
      p.live
        ? row("Last position",
          last
            ? el("span", {},
              `${ago(serverNow() - last[0] * 1000)} (${timeIn(new Date(last[0] * 1000).toISOString(), zone)}) · `,
              el("span", { class: "mono" }, `${last[1].toFixed(5)}, ${last[2].toFixed(5)}`),
              last[3] ? ` · ±${Math.round(last[3])} m` : "")
            : "None yet. Positions arrive when the phone has signal.")
        : null,
    ),
    p.instructions ? el("section", { class: "instructions" }, el("h2", {}, `What ${p.hiker} asked you to do`), el("p", {}, p.instructions)) : null,
    el("p", { class: "actions" }, el("a", { href: `/p/${token}/trip.gpx`, class: "button", download: "" }, "Download GPX")),
    el("p", { class: "small" },
      `Updated ${ago(Date.now() - lastLoadedAt)}. This page refreshes itself. ` +
      "The link stops working 7 days after the return time. Map © OpenStreetMap contributors."),
  );
}

function ended() {
  panel.replaceChildren(
    el("p", { class: "brand" }, "Ridgeline GPS · Trip plan"),
    el("h1", {}, "This trip plan has ended"),
    el("p", {}, "The hiker cancelled it, or it's more than 7 days past its return time. Trip plans are deleted then."),
  );
  document.getElementById("map").hidden = true;
}

// --- Data -----------------------------------------------------------------------------------------------

async function load() {
  const full = !plan || polls % FULL_RELOAD_EVERY === 0;
  const lastEpoch = track.at(-1)?.[0];
  const query = !full && lastEpoch ? `?since=${encodeURIComponent(new Date(lastEpoch * 1000).toISOString())}` : "";
  polls++;
  const response = await fetch(`/api/plan/${token}${query}`, { cache: "no-store" });
  if (response.status === 404) {
    ended();
    return "ended";
  }
  if (!response.ok) throw new Error(`HTTP ${response.status}`);
  const p = await response.json();
  clockSkew = Date.parse(p.now) - Date.now();
  lastLoadedAt = Date.now();
  if (full) {
    track = p.positions;
  } else {
    const seen = new Set(track.map((x) => x[0]));
    track = track.concat(p.positions.filter((x) => !seen.has(x[0]))).sort((a, b) => a[0] - b[0]);
  }
  plan = p;
  render();
  draw();
  return p.status === "planned" ? "open" : "closed";
}

async function poll() {
  let result;
  try {
    result = await load();
  } catch {
    result = "error";
    if (plan) render();
    else panel.querySelector("#loading")?.replaceChildren("Couldn't load the trip plan. Retrying…");
  }
  if (result === "ended") return;
  // After check-in, keep looking now and then (the link may end, or a late position arrive).
  setTimeout(poll, result === "closed" ? POLL_MS * 5 : POLL_MS);
}

// --- Map ------------------------------------------------------------------------------------------------

function outdoorsStyle(m) {
  const font = ["Noto Sans Regular"];
  return {
    version: 8,
    glyphs: `${location.origin}/static/glyphs/{fontstack}/{range}.pbf`,
    sources: {
      outdoors: {
        type: "vector",
        tiles: [`${location.origin}/tiles/${m.archive}/{z}/{x}/{y}.mvt`],
        minzoom: m.minzoom,
        maxzoom: m.maxzoom,
        attribution: '<a href="https://www.openstreetmap.org/copyright" target="_blank" rel="noopener">© OpenStreetMap contributors</a>',
      },
    },
    layers: [
      { id: "land", type: "background", paint: { "background-color": "#F2EFE7" } },
      {
        id: "landcover", type: "fill", source: "outdoors", "source-layer": "landcover",
        paint: {
          "fill-color": ["match", ["get", "class"],
            "wood", "#C7DDB5", "scrub", "#D5E3BF", "grass", "#E1EBC8", "rock", "#E2DED7", "ice", "#F3F8FB",
            "wetland", "#D2E6DF", "#EFE6C6"],
        },
      },
      { id: "protected", type: "fill", source: "outdoors", "source-layer": "protected", paint: { "fill-color": "#3C8D40", "fill-opacity": 0.07 } },
      { id: "protected-line", type: "line", source: "outdoors", "source-layer": "protected", paint: { "line-color": "#3C8D40", "line-opacity": 0.45, "line-width": 1.2 } },
      { id: "water", type: "fill", source: "outdoors", "source-layer": "water", paint: { "fill-color": "#A9D0EC" } },
      { id: "waterway", type: "line", source: "outdoors", "source-layer": "waterway", paint: { "line-color": "#6FAEDB", "line-width": ["interpolate", ["linear"], ["zoom"], 10, 0.6, 15, 1.6] } },
      {
        id: "road-casing", type: "line", source: "outdoors", "source-layer": "road",
        filter: ["!=", ["get", "class"], "track"],
        layout: { "line-cap": "round", "line-join": "round" },
        paint: { "line-color": "#B9B1A6", "line-width": ["interpolate", ["linear"], ["zoom"], 8, 1.2, 14, 6, 17, 14] },
      },
      {
        id: "road", type: "line", source: "outdoors", "source-layer": "road",
        filter: ["!=", ["get", "class"], "track"],
        layout: { "line-cap": "round", "line-join": "round" },
        paint: {
          "line-color": ["match", ["get", "class"], "motorway", "#E9A66C", "trunk", "#F0BE77", "primary", "#F6D689", "secondary", "#FBE7A9", "#FFFFFF"],
          "line-width": ["interpolate", ["linear"], ["zoom"], 8, 0.6, 14, 4, 17, 11],
        },
      },
      {
        id: "road-track", type: "line", source: "outdoors", "source-layer": "road",
        filter: ["==", ["get", "class"], "track"],
        paint: { "line-color": "#8A6A45", "line-width": 1.4, "line-dasharray": [3, 1.5] },
      },
      {
        id: "trail", type: "line", source: "outdoors", "source-layer": "trail",
        paint: { "line-color": "#A0522D", "line-width": ["interpolate", ["linear"], ["zoom"], 11, 0.8, 16, 2], "line-dasharray": [2.5, 1.5] },
      },
      {
        id: "trail-name", type: "symbol", source: "outdoors", "source-layer": "trail", minzoom: 13,
        layout: { "symbol-placement": "line", "text-field": ["get", "name"], "text-font": font, "text-size": 11 },
        paint: { "text-color": "#6B3A1E", "text-halo-color": "#FFFFFF", "text-halo-width": 1.4 },
      },
      {
        id: "place", type: "symbol", source: "outdoors", "source-layer": "place",
        layout: {
          "text-field": ["get", "name"], "text-font": font,
          "text-size": ["match", ["get", "class"], "city", 15, "town", 13, 11.5],
        },
        paint: { "text-color": "#33302B", "text-halo-color": "#FFFFFF", "text-halo-width": 1.5 },
      },
    ],
  };
}

const empty = () => ({ type: "FeatureCollection", features: [] });

function draw() {
  if (!mapReady || !plan) return;
  const route = Array.isArray(plan.route) && plan.route.length > 1
    ? { type: "Feature", geometry: { type: "LineString", coordinates: plan.route }, properties: {} } : null;
  const line = track.length > 1
    ? { type: "Feature", geometry: { type: "LineString", coordinates: track.map((x) => [x[2], x[1]]) }, properties: {} } : null;
  const last = track.at(-1);
  const th = plan.trailhead;
  map.getSource("route").setData(route ? { type: "FeatureCollection", features: [route] } : empty());
  map.getSource("track").setData(line ? { type: "FeatureCollection", features: [line] } : empty());
  map.getSource("trailhead").setData({ type: "FeatureCollection", features: [{ type: "Feature", geometry: { type: "Point", coordinates: [th.lon, th.lat] }, properties: {} }] });
  map.getSource("last").setData(last
    ? { type: "FeatureCollection", features: [{ type: "Feature", geometry: { type: "Point", coordinates: [last[2], last[1]] }, properties: {} }] }
    : empty());

  if (!fitted) {
    fitted = true;
    const points = [[th.lon, th.lat], ...(plan.route ?? []), ...track.map((x) => [x[2], x[1]])];
    const bounds = points.reduce((b, pt) => b.extend(pt), new maplibregl.LngLatBounds(points[0], points[0]));
    map.fitBounds(bounds, { padding: 48, maxZoom: 14, duration: 0 });
  }
}

async function startMap() {
  const m = await (await fetch("/api/map")).json();
  map = new maplibregl.Map({
    container: "map",
    style: outdoorsStyle(m),
    center: [plan?.trailhead.lon ?? -98, plan?.trailhead.lat ?? 39],
    zoom: plan ? 12 : 4,
    minZoom: 4,
    attributionControl: { compact: true },
  });
  map.addControl(new maplibregl.NavigationControl({ showCompass: false }), "top-right");
  map.addControl(new maplibregl.ScaleControl({ unit: navigator.language === "en-US" ? "imperial" : "metric" }));
  map.on("load", () => {
    for (const id of ["route", "track", "trailhead", "last"]) map.addSource(id, { type: "geojson", data: empty() });
    map.addLayer({ id: "route-halo", type: "line", source: "route", layout: { "line-cap": "round", "line-join": "round" }, paint: { "line-color": "#FFFFFF", "line-width": 7, "line-opacity": 0.8 } });
    map.addLayer({ id: "route", type: "line", source: "route", layout: { "line-cap": "round", "line-join": "round" }, paint: { "line-color": "#2F6B4F", "line-width": 4 } });
    map.addLayer({ id: "track", type: "line", source: "track", layout: { "line-cap": "round", "line-join": "round" }, paint: { "line-color": "#1E88E5", "line-width": 3.5 } });
    map.addLayer({ id: "trailhead", type: "circle", source: "trailhead", paint: { "circle-radius": 7, "circle-color": "#2F6B4F", "circle-stroke-color": "#FFFFFF", "circle-stroke-width": 2.5 } });
    map.addLayer({ id: "last-halo", type: "circle", source: "last", paint: { "circle-radius": 16, "circle-color": "#1E88E5", "circle-opacity": 0.22 } });
    map.addLayer({ id: "last", type: "circle", source: "last", paint: { "circle-radius": 8, "circle-color": "#1E88E5", "circle-stroke-color": "#FFFFFF", "circle-stroke-width": 3 } });
    mapReady = true;
    draw();
  });
}

if (!/^[A-Za-z0-9_-]{24}$/.test(token ?? "")) {
  ended();
} else {
  await poll();
  if (plan) startMap().catch(() => { document.getElementById("map").hidden = true; });
  // Keep "x min ago" honest between refreshes.
  setInterval(() => { if (plan) render(); }, 30_000);
}
