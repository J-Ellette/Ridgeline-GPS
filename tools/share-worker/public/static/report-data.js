/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */

// A trip report's data (Session W2), checked the same way by the Worker (before storing a Pro report) and by
// the page (a free report decoded from the link). Only the fields the page shows survive.

const MAX_POINTS = 5000;
const MAX_MOMENTS = 200;
const KINDS = new Set(["start", "finish", "place", "summit", "high", "marker", "photo", "gap", "weather"]);
const POLYLINE = /^[\x3F-\x7E]*$/;
const FIRST = 946684800; // 2000-01-01
const LAST = 4102444800; // 2100-01-01

/** Counts the points in an encoded polyline (one per pair of numbers), or -1 if it isn't one. */
export function polylinePoints(text) {
  if (typeof text !== "string" || !POLYLINE.test(text)) return -1;
  if (text.length > 0 && text.charCodeAt(text.length - 1) - 63 >= 0x20) return -1; // cut off mid-number
  let numbers = 0;
  for (let i = 0; i < text.length; i++) if (text.charCodeAt(i) - 63 < 0x20) numbers++;
  return numbers % 2 === 0 ? numbers / 2 : -1;
}

/** Google's encoded polyline at 6 decimals (as the app writes it), as [lon, lat] pairs. */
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

const str = (v, max) => (typeof v === "string" ? v.trim().slice(0, max) : "");
const num = (v, lo, hi) => (typeof v === "number" && Number.isFinite(v) && v >= lo && v <= hi ? v : null);
const point = (p) => (Array.isArray(p) && p.length === 2 && num(p[0], -90, 90) !== null && num(p[1], -180, 180) !== null ? [p[0], p[1]] : null);

/**
 * The report as stored and shown: only known fields, checked and trimmed. Throws on anything that isn't a
 * report. [photoCount] is how many photos came with it; references to others are dropped.
 */
export function cleanReport(raw, photoCount) {
  if (!raw || typeof raw !== "object" || raw.v !== 1) throw new Error("not a report");
  const title = str(raw.title, 120);
  if (!title) throw new Error("no title");
  const start = num(raw.start, FIRST, LAST);
  if (start === null) throw new Error("no start");
  const segments = Array.isArray(raw.segments) ? raw.segments.filter((s) => polylinePoints(s) >= 2) : [];
  if (segments.length === 0 || segments.length > 200) throw new Error("no line");
  if (segments.reduce((n, s) => n + polylinePoints(s), 0) > MAX_POINTS) throw new Error("line too long");
  const zone = str(raw.zone, 64);
  const moments = (Array.isArray(raw.moments) ? raw.moments : []).slice(0, MAX_MOMENTS).flatMap((m) => {
    if (!m || typeof m !== "object" || !KINDS.has(m.kind)) return [];
    const t = num(m.t, FIRST, LAST);
    const text = str(m.text, 200);
    if (t === null || !text) return [];
    const out = { t, kind: m.kind, text };
    const at = point(m.at);
    if (at) out.at = at;
    const photo = num(m.photo, 1, photoCount);
    if (photo !== null && Number.isInteger(photo)) out.photo = photo;
    return [out];
  });
  const photos = (Array.isArray(raw.photos) ? raw.photos : []).flatMap((p) => {
    const n = num(p?.n, 1, photoCount);
    if (n === null || !Number.isInteger(n)) return [];
    const out = { n };
    const t = num(p.t, FIRST, LAST);
    if (t !== null) out.t = t;
    const at = point(p.at);
    if (at) out.at = at;
    return [out];
  });
  const end = num(raw.end, start, LAST);
  return {
    v: 1,
    title,
    start,
    ...(end !== null ? { end } : {}),
    zone: /^[A-Za-z_]+(\/[A-Za-z0-9_+-]+){0,2}$/.test(zone) ? zone : "UTC",
    units: raw.units === "metric" ? "metric" : "imperial",
    distance: num(raw.distance, 0, 1e7) ?? 0,
    ascent: num(raw.ascent, 0, 1e6) ?? 0,
    descent: num(raw.descent, 0, 1e6) ?? 0,
    moving: num(raw.moving, 0, 1e7) ?? 0,
    segments,
    moments,
    photos: [...new Map(photos.map((p) => [p.n, p])).values()],
  };
}
