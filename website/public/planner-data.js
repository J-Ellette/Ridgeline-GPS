export const DRAFT_KEY = "ridgeline-planner-v1";
export const MAX_POINTS = 1000;

export function point(lat, lon, name = "", extra = {}) {
  if (typeof lat !== "number" || typeof lon !== "number" || !Number.isFinite(lat) || !Number.isFinite(lon) || Math.abs(lat) > 85 || Math.abs(lon) > 180) return null;
  return { lat, lon, ...(typeof name === "string" && name ? { name: name.slice(0, 120) } : {}),
    ...(typeof extra.ele === "number" && Number.isFinite(extra.ele) ? { ele: extra.ele } : {}),
    ...(typeof extra.poi === "string" && extra.poi ? { poi: extra.poi } : {}) };
}

export function draft(value) {
  if (!value || !Array.isArray(value.points) || value.points.length > MAX_POINTS) throw new Error("Invalid route draft.");
  const points = value.points.map((p) => p && point(p.lat, p.lon, p.name, p));
  if (points.some((p) => !p)) throw new Error("Invalid route coordinates.");
  const account = value.account;
  const elevation = value.elevation;
  const geometry = encodeLine(points);
  return { name: typeof value.name === "string" ? value.name.slice(0, 120) : "", points,
    ...(account && accountUid(account.uid) && typeof account.updated === "string" ? { account: { uid: account.uid, updated: account.updated } } : {}),
    ...(elevation?.geometry === geometry && Number.isFinite(elevation.ascent) && elevation.ascent >= 0 && Number.isFinite(elevation.descent) && elevation.descent >= 0 ? { elevation: { geometry, ascent: elevation.ascent, descent: elevation.descent } } : {}) };
}

export const accountUid = (value) => typeof value === "string" && /^[a-zA-Z0-9_-]{1,64}$/.test(value);

const encodeValue = (value) => {
  let n = value < 0 ? -value * 2 - 1 : value * 2, out = "";
  while (n >= 32) { out += String.fromCharCode(63 + 32 + n % 32); n = Math.floor(n / 32); }
  return out + String.fromCharCode(63 + n);
};

/** Android's PolylineCodec: six decimals, deltas, latitude then longitude. */
export function encodeLine(points) {
  let lat = 0, lon = 0, out = "";
  for (const p of points) {
    const nextLat = Math.round(p.lat * 1e6), nextLon = Math.round(p.lon * 1e6);
    out += encodeValue(nextLat - lat) + encodeValue(nextLon - lon);
    lat = nextLat; lon = nextLon;
  }
  return out;
}

const same = (a, b) => !!a && !!b && Math.round(a.lat * 1e6) === Math.round(b.lat * 1e6) && Math.round(a.lon * 1e6) === Math.round(b.lon * 1e6);

export function editableAccountRoute(payload) {
  if (!payload || payload.mode !== "STRAIGHT_LINE" || !Array.isArray(payload.waypoints) || payload.waypoints.length < 2 || payload.waypoints.length > MAX_POINTS || payload.stages?.length) return false;
  if (payload.waypoints.some((p) => !p || !point(p.lat, p.lon) || (p.legMode && p.legMode !== "STRAIGHT_LINE") || (p.legSource && p.legSource !== "STRAIGHT") || p.legFlags)) return false;
  if (payload.waypoints.some((p, i) => i > 0 && p.legLine && p.legLine !== encodeLine([payload.waypoints[i - 1], p]))) return false;
  if (typeof payload.geometry !== "string") return false;
  return payload.geometry === encodeLine(payload.waypoints);
}

export function accountRoute(row, decode) {
  const payload = row?.payload;
  if (!payload || !accountUid(row.uid) || typeof row.updated_at !== "string") throw new Error("This route is unavailable on your account.");
  const editable = editableAccountRoute(payload);
  const waypoints = Array.isArray(payload.waypoints) ? payload.waypoints.filter((w) => w && point(w.lat, w.lon)).sort((a, b) => (a.order ?? 0) - (b.order ?? 0)) : [];
  let points;
  if (editable) points = waypoints.map((w) => point(w.lat, w.lon, w.name, w));
  else {
    const lines = decode(payload.geometry);
    if (lines.length > 1) throw new Error("This route has disconnected sections. Export it from the phone to keep those sections separate.");
    if (lines.length === 0 && payload.geometry) throw new Error("This route's geometry could not be read. Export it from the phone instead.");
    if (lines.length === 0 && payload.mode !== "STRAIGHT_LINE") throw new Error("This route has no readable geometry. Export it from the phone instead.");
    points = lines.length ? lines[0].map(([lon, lat]) => point(lat, lon)) : waypoints.map((w) => point(w.lat, w.lon, w.name, w));
    for (const w of waypoints) {
      if (!w.name) continue;
      const match = points.find((p) => same(p, w));
      if (match) match.name = w.name.slice(0, 120);
    }
  }
  const route = draft({ name: payload.name, points });
  if (route.points.length < 2) throw new Error("This route has fewer than two readable waypoints.");
  return { route: editable ? { ...route, account: { uid: row.uid, updated: row.updated_at } } : route, editable };
}

export function accountPayload(value, original = null, now = Date.now()) {
  const route = draft(value);
  if (route.points.length < 2) throw new Error("Add at least two waypoints to save a route.");
  const sameGeometry = original && original.geometry === encodeLine(route.points);
  const previous = Array.isArray(original?.waypoints) ? original.waypoints : [];
  const waypoints = route.points.map((p, order) => {
    const old = previous.find((w) => same(w, p));
    const w = { order, lat: p.lat, lon: p.lon };
    if (p.name) w.name = p.name;
    if (old?.ele !== undefined && old.ele !== null) w.ele = old.ele;
    else if (p.ele !== undefined) w.ele = p.ele;
    if (old?.poi) w.poi = old.poi;
    if (order) {
      w.legMode = "STRAIGHT_LINE"; w.legSource = "STRAIGHT"; w.legLine = encodeLine([route.points[order - 1], p]);
    }
    return w;
  });
  return { ...(original ?? {}), name: route.name.trim() || "Untitled route", mode: "STRAIGHT_LINE", geometry: encodeLine(route.points),
    distance: distance(route.points), ascent: route.elevation?.ascent ?? (sameGeometry ? original.ascent ?? 0 : 0), descent: route.elevation?.descent ?? (sameGeometry ? original.descent ?? 0 : 0),
    created: original?.created ?? now, updated: now, waypoints, stages: original?.stages ?? [] };
}

export function distance(points) {
  const rad = Math.PI / 180;
  let total = 0;
  for (let i = 1; i < points.length; i++) {
    const a = points[i - 1], b = points[i];
    const h = Math.sin((b.lat - a.lat) * rad / 2) ** 2 + Math.cos(a.lat * rad) * Math.cos(b.lat * rad) * Math.sin((b.lon - a.lon) * rad / 2) ** 2;
    total += 2 * 6371008.8 * Math.asin(Math.min(1, Math.sqrt(h)));
  }
  return total;
}

export function routeGeojson(points) {
  return {
    type: "FeatureCollection",
    features: [
      ...(points.length > 1 ? [{ type: "Feature", properties: { kind: "line" }, geometry: { type: "LineString", coordinates: points.map((p) => [p.lon, p.lat]) } }] : []),
      ...points.map((p, i) => ({ type: "Feature", properties: { kind: "point", index: i, label: String(i + 1) }, geometry: { type: "Point", coordinates: [p.lon, p.lat] } })),
    ],
  };
}

export function routeBounds(points) {
  if (!points.length) return null;
  return points.reduce((b, p) => [[Math.min(b[0][0], p.lon), Math.min(b[0][1], p.lat)], [Math.max(b[1][0], p.lon), Math.max(b[1][1], p.lat)]], [[points[0].lon, points[0].lat], [points[0].lon, points[0].lat]]);
}

const xml = (value) => String(value).replace(/[<>&"']/g, (c) => ({ "<": "&lt;", ">": "&gt;", "&": "&amp;", '"': "&quot;", "'": "&apos;" })[c]);
const unxml = (value) => value.replace(/&(#x[0-9a-f]+|#\d+|amp|lt|gt|quot|apos);/gi, (all, key) => {
  if (key[0] === "#") {
    const n = key[1].toLowerCase() === "x" ? parseInt(key.slice(2), 16) : Number(key.slice(1));
    return n > 0 && n <= 0x10ffff && !(n >= 0xd800 && n <= 0xdfff) ? String.fromCodePoint(n) : all;
  }
  return ({ amp: "&", lt: "<", gt: ">", quot: '"', apos: "'" })[key] ?? all;
});
const number = (value) => String(Math.round(value * 1e7) / 1e7);

export function exportGpx(value) {
  const route = draft(value);
  if (route.points.length < 2) throw new Error("Add at least two waypoints to export a route.");
  return `<?xml version="1.0" encoding="UTF-8"?>\n<gpx version="1.1" creator="Ridgeline GPS" xmlns="http://www.topografix.com/GPX/1/1"><metadata><name>${xml(route.name || "Ridgeline route")}</name></metadata><rte><name>${xml(route.name || "Ridgeline route")}</name>${route.points.map((p) => `<rtept lat="${number(p.lat)}" lon="${number(p.lon)}">${p.ele !== undefined ? `<ele>${number(p.ele)}</ele>` : ""}${p.name ? `<name>${xml(p.name)}</name>` : ""}</rtept>`).join("")}</rte></gpx>`;
}

const attr = (text, name) => {
  const match = text.match(new RegExp(`(?:^|\\s)${name}\\s*=\\s*(?:"([^"]*)"|'([^']*)')`, "i"));
  return match ? unxml(match[1] ?? match[2]) : null;
};
const inner = (text, tag) => text.match(new RegExp(`<${tag}(?=[\\s>])[^>]*>([\\s\\S]*?)<\\/${tag}\\s*>`, "i"))?.[1] ?? "";
const text = (value) => unxml(value.replace(/<[^>]*>/g, "").trim());
const tag = (name) => `(?:[\\w.-]+:)?${name}`;
const block = (source, name) => {
  const t = tag(name);
  return Array.from(source.matchAll(new RegExp(`<${t}(?=[\\s>])[^>]*>([\\s\\S]*?)<\\/${t}\\s*>`, "gi")), (m) => m[1]);
};

export function importGpx(source) {
  if (typeof source !== "string" || source.length > 2_000_000) throw new Error("Choose a GPX file smaller than 2 MB.");
  if (!/<(?:[\w.-]+:)?gpx(?=[\s>])/.test(source) || /<!DOCTYPE|<!ENTITY/i.test(source)) throw new Error("This file is not a supported GPX route.");
  const routes = block(source, "rte"), tracks = block(source, "trk");
  const chosen = routes[0] ?? tracks[0] ?? "";
  const kind = routes.length ? "rtept" : tracks.length ? "trkpt" : "wpt";
  const t = tag(kind);
  const matches = Array.from((chosen || source).matchAll(new RegExp(`<${t}(?=[\\s/>])([^>]*?)(?:\\/>|>([\\s\\S]*?)<\\/${t}\\s*>)`, "gi")));
  if (matches.length < 2) throw new Error("The GPX file needs at least two route, track or waypoint coordinates.");
  if (matches.length > MAX_POINTS) throw new Error(`This GPX file has more than ${MAX_POINTS} points. Simplify it before importing.`);
  const points = matches.map((m) => {
    const lat = attr(m[1], "lat"), lon = attr(m[1], "lon");
    const ele = text(inner(m[2] ?? "", tag("ele")));
    return lat === null || lon === null || !lat.trim() || !lon.trim() ? null : point(Number(lat), Number(lon), text(inner(m[2] ?? "", tag("name"))), { ele: ele ? Number(ele) : undefined });
  });
  if (points.some((p) => !p)) throw new Error("The GPX file contains invalid coordinates.");
  const name = text(inner(chosen || source, tag("name"))) || text(inner(source, tag("name"))) || "Imported route";
  return draft({ name, points });
}
