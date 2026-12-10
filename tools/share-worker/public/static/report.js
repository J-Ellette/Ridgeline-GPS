/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */

// A trip report page (Session W2). /h/<id> is a Pro report, fetched from /api/report/<id> with its photos;
// /h is a free one, read from the link after "#" ("1." and deflated JSON, base64url), so nothing about it is
// fetched or stored. Either way, text goes on the page only with textContent.

import * as maplibregl from "./maplibre-gl/maplibre-gl.mjs";
import { outdoorsStyle } from "./map-style.js";
import { cleanReport, decodePolyline } from "./report-data.js";

const panel = document.getElementById("panel");
const parts = location.pathname.split("/").filter(Boolean);
const id = parts.length === 2 ? parts[1] : null;
const GREEN = "#2F6B4F";
const PHOTO = "#00897B";
let map = null;

const el = (tag, attrs = {}, ...children) => {
  const node = document.createElement(tag);
  for (const [k, v] of Object.entries(attrs)) {
    if (k === "onclick") node.addEventListener("click", v);
    else node.setAttribute(k, v);
  }
  for (const c of children) if (c !== null && c !== undefined) node.append(c);
  return node;
};

/** A free report's link part: "1." then base64url of deflate-raw JSON. */
export async function readFragment(hash) {
  const m = /^#1\.([A-Za-z0-9_-]{8,20000})$/.exec(hash);
  if (!m) throw new Error("not a report link");
  const b64 = m[1].replaceAll("-", "+").replaceAll("_", "/");
  const bytes = Uint8Array.from(atob(b64 + "=".repeat((4 - (b64.length % 4)) % 4)), (c) => c.charCodeAt(0));
  const stream = new Blob([bytes]).stream().pipeThrough(new DecompressionStream("deflate-raw"));
  const text = await new Response(stream).text();
  if (text.length > 200_000) throw new Error("too big");
  return cleanReport(JSON.parse(text), 0);
}

async function load() {
  if (id === null) return readFragment(location.hash);
  const response = await fetch(`/api/report/${id}`);
  if (response.status === 404) return null;
  if (!response.ok) throw new Error(`HTTP ${response.status}`);
  const raw = await response.json();
  return cleanReport(raw, Array.isArray(raw.photos) ? raw.photos.length && Math.max(...raw.photos.map((p) => p.n)) : 0);
}

function formats(report) {
  const imperial = report.units !== "metric";
  const zone = report.zone || "UTC";
  const timeOf = new Intl.DateTimeFormat(undefined, { hour: "numeric", minute: "2-digit", timeZone: zone });
  const dayOf = new Intl.DateTimeFormat(undefined, { weekday: "long", year: "numeric", month: "long", day: "numeric", timeZone: zone });
  return {
    imperial,
    distance: (m) => (imperial ? `${(m / 1609.344).toFixed(1)} mi` : `${(m / 1000).toFixed(1)} km`),
    height: (m) => (imperial ? `${Math.round(m * 3.28084).toLocaleString()} ft` : `${Math.round(m).toLocaleString()} m`),
    duration: (s) => {
      const h = Math.floor(s / 3600);
      const min = Math.round((s % 3600) / 60);
      return h > 0 ? `${h} h ${min} min` : `${min} min`;
    },
    time: (t) => timeOf.format(new Date(t * 1000)),
    day: (t) => dayOf.format(new Date(t * 1000)),
  };
}

const photoUrl = (n) => `/h/${id}/${n}.jpg`;

function render(report) {
  const f = formats(report);
  document.title = `${report.title} · Ridgeline GPS`;
  const stats = el("dl");
  const row = (label, value) => stats.append(el("div", { class: "row" }, el("dt", {}, label), el("dd", {}, value)));
  row("Date", f.day(report.start));
  if (report.distance > 0) row("Distance", f.distance(report.distance));
  if (report.moving > 0) row("Moving time", f.duration(report.moving));
  if (report.end) row("Total time", f.duration(report.end - report.start));
  if (report.ascent > 0) row("Climb", f.height(report.ascent));
  if (report.descent > 0) row("Descent", f.height(report.descent));

  const photos = id === null ? [] : report.photos;
  const gallery = photos.length === 0 ? null : el("div", { class: "gallery" }, ...photos.map((p) =>
    el("a", { href: photoUrl(p.n), target: "_blank", rel: "noopener" },
      el("img", { src: photoUrl(p.n), alt: `Photo ${p.n}${p.t ? `, ${f.time(p.t)}` : ""}`, loading: "lazy" }))));

  const timeline = report.moments.length === 0 ? null : el("ol", { class: "timeline" }, ...report.moments.map((m) => {
    const item = el("li", { class: `moment ${m.kind}` },
      el("span", { class: "when" }, f.time(m.t)),
      el("span", { class: "dot", "aria-hidden": "true" }),
      el("span", { class: "what" }, m.text),
      m.photo && id !== null ? el("img", { src: photoUrl(m.photo), alt: "", loading: "lazy", class: "thumb" }) : null);
    if (m.at) {
      item.tabIndex = 0;
      item.classList.add("placed");
      const show = () => map?.flyTo({ center: [m.at[1], m.at[0]], zoom: Math.max(map.getZoom(), 14) });
      item.addEventListener("click", show);
      item.addEventListener("keydown", (e) => { if (e.key === "Enter" || e.key === " ") { e.preventDefault(); show(); } });
    }
    return item;
  }));

  panel.replaceChildren(...[
    el("p", { class: "brand" }, "Ridgeline GPS · Trip report"),
    el("h1", {}, report.title),
    stats,
    gallery,
    timeline ? el("h2", {}, "The hike") : null,
    timeline,
    el("p", { class: "small" }, id === null
      ? "This report is all in the link: nothing about it is stored on our servers."
      : "Shared by the hiker from Ridgeline GPS. Photo locations are shown only if the hiker chose to keep them."),
    el("p", { class: "small" }, "Conditions change: check them before you go. ",
      el("a", { href: "https://ridgelinegps.com/", rel: "noopener" }, "Made with Ridgeline GPS: Outdoors")),
    id === null ? null : problemForm(),
  ].filter(Boolean));
}

function problemForm() {
  const box = el("details", { class: "problem" }, el("summary", {}, "Report a problem with this page"));
  const reasons = [["wrong", "Wrong or misleading"], ["offensive", "Offensive"], ["spam", "Spam"], ["private", "Shows private information"]];
  const select = el("select", { "aria-label": "What's wrong" }, ...reasons.map(([v, label]) => el("option", { value: v }, label)));
  const status = el("p", { class: "small", role: "status" });
  const send = el("button", { type: "button", class: "button" }, "Send");
  send.addEventListener("click", async () => {
    send.disabled = true;
    try {
      const response = await fetch(`/api/report/${id}/flag`, {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({ reason: select.value }),
      });
      status.textContent = response.ok ? "Thanks. We'll take a look." : "That didn't go through. Try again later.";
    } catch {
      status.textContent = "That didn't go through. Try again later.";
      send.disabled = false;
    }
  });
  box.append(el("p", { class: "small" }, "Tell us if this page shouldn't be here. We read every report."), select, " ", send, status);
  return box;
}

function gone(title, body) {
  panel.replaceChildren(el("p", { class: "brand" }, "Ridgeline GPS"), el("h1", {}, title), el("p", {}, body));
  document.getElementById("map").hidden = true;
}

async function startMap(report) {
  const segments = report.segments.map(decodePolyline).filter((s) => s.length >= 2);
  const all = segments.flat();
  const gaps = segments.slice(1).map((s, i) => [segments[i].at(-1), s[0]]);
  const photos = id === null ? [] : report.photos.filter((p) => p.at);
  const m = await (await fetch("/api/map")).json();
  const imperial = report.units !== "metric";
  map = new maplibregl.Map({ container: "map", style: outdoorsStyle(m), center: all[0], zoom: 12, minZoom: 4, attributionControl: { compact: true } });
  map.addControl(new maplibregl.NavigationControl({ showCompass: false }), "top-right");
  map.addControl(new maplibregl.ScaleControl({ unit: imperial ? "imperial" : "metric" }));
  map.on("load", () => {
    const lines = (coords) => ({ type: "FeatureCollection", features: coords.map((c) => ({ type: "Feature", geometry: { type: "LineString", coordinates: c }, properties: {} })) });
    const points = (list) => ({ type: "FeatureCollection", features: list.map(([c, props]) => ({ type: "Feature", geometry: { type: "Point", coordinates: c }, properties: props })) });
    map.addSource("track", { type: "geojson", data: lines(segments) });
    map.addSource("gaps", { type: "geojson", data: lines(gaps) });
    map.addSource("ends", { type: "geojson", data: points([[all[0], { end: "start" }], [all.at(-1), { end: "finish" }]]) });
    map.addSource("photos", { type: "geojson", data: points(photos.map((p) => [[p.at[1], p.at[0]], { n: p.n }])) });
    const round = { "line-cap": "round", "line-join": "round" };
    map.addLayer({ id: "track-halo", type: "line", source: "track", layout: round, paint: { "line-color": "#FFFFFF", "line-width": 7, "line-opacity": 0.8 } });
    map.addLayer({ id: "track", type: "line", source: "track", layout: round, paint: { "line-color": GREEN, "line-width": 4 } });
    map.addLayer({ id: "gaps", type: "line", source: "gaps", paint: { "line-color": GREEN, "line-width": 3, "line-dasharray": [1.5, 1.5], "line-opacity": 0.8 } });
    map.addLayer({ id: "ends", type: "circle", source: "ends", paint: { "circle-radius": 7, "circle-color": ["match", ["get", "end"], "start", GREEN, "#9B2C1F"], "circle-stroke-color": "#FFFFFF", "circle-stroke-width": 2.5 } });
    map.addLayer({ id: "photos", type: "circle", source: "photos", paint: { "circle-radius": 6, "circle-color": PHOTO, "circle-stroke-color": "#FFFFFF", "circle-stroke-width": 2 } });
    map.on("click", "photos", (e) => {
      const n = e.features?.[0]?.properties?.n;
      if (Number.isInteger(n)) window.open(photoUrl(n), "_blank", "noopener");
    });
    const bounds = all.reduce((b, p) => b.extend(p), new maplibregl.LngLatBounds(all[0], all[0]));
    map.fitBounds(bounds, { padding: 48, maxZoom: 15, duration: 0 });
  });
}

let report = null;
try {
  report = await load();
  if (report === null) gone("This trip report isn't here", "The hiker may have deleted it.");
} catch {
  if (id === null) gone("This link isn't complete", "Part of the link may have been cut off. Ask for it to be sent again.");
  else gone("Couldn't load the trip report", "Check your connection and try again.");
}
if (report) {
  render(report);
  startMap(report).catch(() => { document.getElementById("map").hidden = true; });
}
