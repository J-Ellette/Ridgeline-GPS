/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */

// A shared trail or route (Session 23F): its name, length, climb and line, all read from the link's "#" part.
// Nothing is fetched about it; text goes on the page only with textContent.

import * as maplibregl from "./maplibre-gl/maplibre-gl.mjs";
import { outdoorsStyle } from "./map-style.js";

const panel = document.getElementById("panel");
const kind = location.pathname.startsWith("/t/") ? "trail" : "route";
const imperial = navigator.language === "en-US";

export function decodePolyline(text) {
  const points = [];
  let index = 0;
  let lat = 0;
  let lon = 0;
  const next = () => {
    let result = 0;
    let shift = 0;
    let b;
    do {
      if (index >= text.length) throw new Error("short");
      b = text.charCodeAt(index++) - 63;
      result |= (b & 0x1f) << shift;
      shift += 5;
    } while (b >= 0x20 && shift < 35);
    return result & 1 ? ~(result >> 1) : result >> 1;
  };
  while (index < text.length) {
    lat += next();
    lon += next();
    points.push([lon / 1e6, lat / 1e6]);
  }
  return points;
}

function read() {
  const params = new URLSearchParams(location.hash.slice(1));
  const line = decodePolyline(params.get("p") ?? "");
  if (line.length < 2 || line.length > 600 || line.some(([x, y]) => Math.abs(x) > 180 || Math.abs(y) > 90)) throw new Error("bad line");
  return {
    name: (params.get("n") ?? "").slice(0, 80).trim(),
    meters: Math.max(0, Number(params.get("d")) || 0),
    climb: Math.max(0, Number(params.get("a")) || 0),
    line,
  };
}

const el = (tag, attrs = {}, ...children) => {
  const node = document.createElement(tag);
  for (const [k, v] of Object.entries(attrs)) node.setAttribute(k, v);
  for (const c of children) node.append(c);
  return node;
};

const distance = (m) => imperial ? `${(m / 1609.344).toFixed(1)} mi` : `${(m / 1000).toFixed(1)} km`;
const height = (m) => imperial ? `${Math.round(m * 3.28084).toLocaleString()} ft` : `${Math.round(m).toLocaleString()} m`;

function render(shared) {
  const what = kind === "trail" ? "Trail" : "Route";
  document.title = `${shared.name || what} · Ridgeline GPS`;
  const stats = el("dl");
  const row = (label, value) => stats.append(el("div", { class: "row" }, el("dt", {}, label), el("dd", {}, value)));
  if (shared.meters > 0) row("Length", distance(shared.meters));
  if (shared.climb > 0) row("Climb", height(shared.climb));
  const start = shared.line[0];
  row("Starts at", `${start[1].toFixed(5)}, ${start[0].toFixed(5)}`);
  const directions = el("a", {
    class: "button",
    href: `https://www.google.com/maps/dir/?api=1&destination=${start[1]},${start[0]}`,
    target: "_blank",
    rel: "noopener noreferrer",
  }, "Directions to the start");
  panel.replaceChildren(
    el("p", { class: "brand" }, `Ridgeline GPS · Shared ${kind}`),
    el("h1", {}, shared.name || what),
    stats,
    el("p", { class: "actions" }, directions),
    el("p", { class: "small" }, `Open this link on an Android phone with Ridgeline GPS to see the ${kind} in the app, with offline maps and navigation.`),
    el("p", { class: "small" }, "The line is simplified to fit in the link. Check conditions and land rules before you go."),
  );
}

function broken() {
  panel.replaceChildren(
    el("p", { class: "brand" }, "Ridgeline GPS"),
    el("h1", {}, "This link isn't complete"),
    el("p", {}, "Part of the link may have been cut off. Ask for it to be sent again."),
  );
  document.getElementById("map").hidden = true;
}

async function startMap(shared) {
  const m = await (await fetch("/api/map")).json();
  const map = new maplibregl.Map({ container: "map", style: outdoorsStyle(m), center: shared.line[0], zoom: 12, minZoom: 4, attributionControl: { compact: true } });
  map.addControl(new maplibregl.NavigationControl({ showCompass: false }), "top-right");
  map.addControl(new maplibregl.ScaleControl({ unit: imperial ? "imperial" : "metric" }));
  map.on("load", () => {
    map.addSource("line", { type: "geojson", data: { type: "Feature", geometry: { type: "LineString", coordinates: shared.line }, properties: {} } });
    map.addSource("start", { type: "geojson", data: { type: "Feature", geometry: { type: "Point", coordinates: shared.line[0] }, properties: {} } });
    map.addLayer({ id: "line-halo", type: "line", source: "line", layout: { "line-cap": "round", "line-join": "round" }, paint: { "line-color": "#FFFFFF", "line-width": 7, "line-opacity": 0.8 } });
    map.addLayer({ id: "line", type: "line", source: "line", layout: { "line-cap": "round", "line-join": "round" }, paint: { "line-color": "#2F6B4F", "line-width": 4 } });
    map.addLayer({ id: "start", type: "circle", source: "start", paint: { "circle-radius": 7, "circle-color": "#2F6B4F", "circle-stroke-color": "#FFFFFF", "circle-stroke-width": 2.5 } });
    const bounds = shared.line.reduce((b, p) => b.extend(p), new maplibregl.LngLatBounds(shared.line[0], shared.line[0]));
    map.fitBounds(bounds, { padding: 48, maxZoom: 15, duration: 0 });
  });
}

let shared = null;
try {
  shared = read();
} catch {
  broken();
}
if (shared) {
  render(shared);
  startMap(shared).catch(() => { document.getElementById("map").hidden = true; });
}
