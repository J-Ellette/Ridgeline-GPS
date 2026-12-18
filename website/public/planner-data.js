export const DRAFT_KEY = "ridgeline-planner-v1";
export const MAX_POINTS = 1000;

export function point(lat, lon, name = "") {
  if (typeof lat !== "number" || typeof lon !== "number" || !Number.isFinite(lat) || !Number.isFinite(lon) || Math.abs(lat) > 85 || Math.abs(lon) > 180) return null;
  return { lat, lon, ...(typeof name === "string" && name ? { name: name.slice(0, 120) } : {}) };
}

export function draft(value) {
  if (!value || !Array.isArray(value.points) || value.points.length > MAX_POINTS) throw new Error("Invalid route draft.");
  const points = value.points.map((p) => p && point(p.lat, p.lon, p.name));
  if (points.some((p) => !p)) throw new Error("Invalid route coordinates.");
  return { name: typeof value.name === "string" ? value.name.slice(0, 120) : "", points };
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
  return `<?xml version="1.0" encoding="UTF-8"?>\n<gpx version="1.1" creator="Ridgeline GPS" xmlns="http://www.topografix.com/GPX/1/1"><metadata><name>${xml(route.name || "Ridgeline route")}</name></metadata><rte><name>${xml(route.name || "Ridgeline route")}</name>${route.points.map((p) => `<rtept lat="${number(p.lat)}" lon="${number(p.lon)}">${p.name ? `<name>${xml(p.name)}</name>` : ""}</rtept>`).join("")}</rte></gpx>`;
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
    return lat === null || lon === null || !lat.trim() || !lon.trim() ? null : point(Number(lat), Number(lon), text(inner(m[2] ?? "", tag("name"))));
  });
  if (points.some((p) => !p)) throw new Error("The GPX file contains invalid coordinates.");
  const name = text(inner(chosen || source, tag("name"))) || text(inner(source, tag("name"))) || "Imported route";
  return draft({ name, points });
}
