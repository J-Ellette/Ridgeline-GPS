/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */

// What the app syncs (core:data's KeptItems), read back for the account pages: tracks, lines and the hike's
// timeline by the same rules as the phone's (core:model's HikeTimeline), and numbers in the member's units.

const num = (v) => (typeof v === "number" && Number.isFinite(v) ? v : null);
export const inWorld = (lat, lon) => num(lat) !== null && num(lon) !== null && Math.abs(lat) <= 90 && Math.abs(lon) <= 180;

/** Encoded polylines at 6 decimals as [lon, lat] lines: parts split by spaces, "!" for a part with heights. */
export function decodeLines(text) {
  if (typeof text !== "string") return [];
  return text.split(" ").map((part) => {
    const size = part.startsWith("!") ? 3 : 2;
    const numbers = [];
    let value = 0;
    let shift = 0;
    for (let i = size - 2; i < part.length; i++) {
      const b = part.charCodeAt(i) - 63;
      if (b < 0 || b > 63 || shift > 30) return [];
      value += (b & 0x1f) * 2 ** shift;
      shift += 5;
      if (b < 0x20) {
        numbers.push(value % 2 === 1 ? -(value + 1) / 2 : value / 2);
        value = 0;
        shift = 0;
      }
    }
    const line = [];
    let lat = 0;
    let lon = 0;
    for (let i = 0; i + size <= numbers.length; i += size) {
      lat += numbers[i];
      lon += numbers[i + 1];
      if (inWorld(lat / 1e6, lon / 1e6)) line.push([lon / 1e6, lat / 1e6]);
    }
    return line;
  }).filter((l) => l.length >= 2);
}

/** A hike's track from its payload: gzipped columns in base64. */
export async function decodeTrack(text) {
  const bytes = Uint8Array.from(atob(text), (c) => c.charCodeAt(0));
  const o = JSON.parse(await new Response(new Blob([bytes]).stream().pipeThrough(new DecompressionStream("gzip"))).text());
  const start = num(o.start) ?? 0;
  return (o.t ?? []).flatMap((t, i) => (inWorld(o.lat?.[i], o.lon?.[i])
    ? [{ time: start + t, lat: o.lat[i], lon: o.lon[i], ele: num(o.ele?.[i]), segment: o.seg?.[i] ?? 0 }]
    : [])).sort((a, b) => a.time - b.time);
}

export function meters(a, b) {
  const rad = Math.PI / 180;
  const h = Math.sin(((b.lat - a.lat) * rad) / 2) ** 2 + Math.cos(a.lat * rad) * Math.cos(b.lat * rad) * Math.sin(((b.lon - a.lon) * rad) / 2) ** 2;
  return 2 * 6371008.8 * Math.asin(Math.min(1, Math.sqrt(h)));
}

/** The track as lines, one per stretch, and the dashed gaps between them. */
export function trackLines(track) {
  const stretches = new Map();
  const gaps = [];
  track.forEach((p, i) => {
    if (!stretches.has(p.segment)) stretches.set(p.segment, []);
    stretches.get(p.segment).push([p.lon, p.lat]);
    const before = track[i - 1];
    if (before && before.segment !== p.segment) gaps.push([[before.lon, before.lat], [p.lon, p.lat]]);
  });
  return { lines: [...stretches.values()].filter((l) => l.length >= 2), gaps };
}

const PLACE_WORDS = {
  PEAK: "Passed ", SPRING: "Water: ", DRINKING_WATER: "Water: ", VIEWPOINT: "Viewpoint: ", FIRE_LOOKOUT: "Viewpoint: ",
  SHELTER: "Shelter: ", WARMING_HUT: "Shelter: ", YURT: "Shelter: ", BACKCOUNTRY_CAMPSITE: "Camp: ", STREAM_CROSSING: "Crossing: ",
};
const MIN_CLIMB_FOR_HIGH_POINT = 60;
const MIN_GAP_METERS = 50;

/** The hike's timeline, in the phone's order and words. [f] is formats(). */
export function timeline(hike, track, photos, f) {
  const out = [];
  const places = (hike.story?.places ?? []).filter((p) => p.name && inWorld(p.lat, p.lon));
  const weather = hike.story?.weather;
  if (track.length > 0) {
    const first = track[0];
    const last = track.at(-1);
    out.push({ order: 0, time: first.time, kind: "start", text: "Started", at: first });
    if (weather) out.push({ time: first.time, kind: "weather", text: `Forecast at the start: ${f.temperature(weather.celsius)}, ${weather.summary}`, at: null });
    for (const p of places) {
      out.push({ time: p.time, kind: p.summit ? "summit" : "place", text: (p.summit ? "Summit: " : PLACE_WORDS[p.category] ?? "") + p.name, at: p });
    }
    const top = track.reduce((best, p) => (p.ele !== null && (best === null || p.ele > best.ele) ? p : best), null);
    if (top && !places.some((p) => p.summit) && (hike.ascent ?? 0) >= MIN_CLIMB_FOR_HIGH_POINT) {
      out.push({ time: top.time, kind: "high", text: `High point, ${f.height(top.ele)}`, at: top });
    }
    for (let i = 1; i < track.length; i++) {
      const [a, b] = [track[i - 1], track[i]];
      const gap = a.segment === b.segment ? 0 : meters(a, b);
      if (gap >= MIN_GAP_METERS) out.push({ time: a.time, kind: "gap", text: `Track gap: ${f.distance(gap)} (${f.duration((b.time - a.time) / 1000)})`, at: a });
    }
    out.push({ order: 2, time: last.time, kind: "finish", text: "Back", at: last });
  }
  for (const m of hike.markers ?? []) out.push({ time: m.time, kind: "marker", text: m.label || "Marker", at: inWorld(m.lat, m.lon) ? m : null });
  for (const p of photos) {
    const placed = inWorld(p.lat, p.lon);
    out.push({ time: Date.parse(p.taken_at), kind: "photo", text: placed ? "Photo" : "Photo (not on the track)", at: placed ? p : null });
  }
  return out.sort((a, b) => (a.order ?? 1) - (b.order ?? 1) || a.time - b.time);
}

/** Numbers as the app writes them, in miles or kilometers. */
export function formats(imperial, locale) {
  const whole = new Intl.NumberFormat(locale, { maximumFractionDigits: 0 });
  const one = new Intl.NumberFormat(locale, { minimumFractionDigits: 1, maximumFractionDigits: 1 });
  const day = new Intl.DateTimeFormat(locale, { year: "numeric", month: "short", day: "numeric" });
  const time = new Intl.DateTimeFormat(locale, { hour: "numeric", minute: "2-digit" });
  return {
    imperial,
    whole: (n) => whole.format(n),
    distance: (m) => {
      if (imperial) return m > 0 && m / 1609.344 < 0.1 ? `${whole.format(m * 3.28084)} ft` : `${one.format(m / 1609.344)} mi`;
      return m > 0 && m < 100 ? `${whole.format(m)} m` : `${one.format(m / 1000)} km`;
    },
    height: (m) => (imperial ? `${whole.format(m * 3.28084)} ft` : `${whole.format(m)} m`),
    temperature: (c) => (imperial ? `${Math.round((c * 9) / 5 + 32)}°F` : `${Math.round(c)}°C`),
    duration: (seconds) => {
      const min = Math.floor(seconds / 60);
      if (min < 1) return "< 1 min";
      return min < 60 ? `${min} min` : `${Math.floor(min / 60)} h ${String(min % 60).padStart(2, "0")} min`;
    },
    day: (ms) => day.format(new Date(ms)),
    time: (ms) => time.format(new Date(ms)),
  };
}

/** A collection's contents with their names; what the account doesn't have is left out. [names] is by "kind/uid". */
export function collectionItems(collection, names) {
  return (collection.items ?? []).flatMap((i) => {
    const kind = String(i.kind).toLowerCase();
    const name = names.get(`${kind}/${i.uid}`);
    return name ? [{ kind, uid: i.uid, name }] : [];
  });
}

/** What a saved trail is called: an older app version didn't send names. */
export const trailName = (payload) => payload?.info?.name || "Unnamed trail";
