/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */

/**
 * National Park Service alerts for a point (Session 23F): GET /api/nps/alerts?lat=&lon=.
 *
 * The NPS API needs a key (a Worker secret, NPS_API_KEY, set by the owner) and allows 1,000 requests an
 * hour per key, so phones ask here and everything is cached: the list of parks for a day, a park's boundary
 * for 30 days, a park's alerts for an hour. The park is found by its boundary: the nearest few park centres,
 * then a point-in-polygon test on each one's boundary from the NPS map data.
 *
 * Answers { park: { code, name } | null, alerts: [{ id, category, title, description, url, updated }] }, only
 * the Park Closure, Danger and Caution alerts.
 */

const API = "https://developer.nps.gov/api/v1";
const CACHE_ORIGIN = "https://nps-cache.ridgelinegps.invalid";
const DAY = 86_400;
const CANDIDATES = 4;
const CANDIDATE_KM = 250;
const SHOWN = new Set(["park closure", "danger", "caution"]);

export async function npsAlerts(url, env, ctx, fetchImpl = fetch, cache = globalThis.caches?.default) {
  const lat = Number(url.searchParams.get("lat"));
  const lon = Number(url.searchParams.get("lon"));
  if (!Number.isFinite(lat) || !Number.isFinite(lon) || Math.abs(lat) > 90 || Math.abs(lon) > 180) {
    return { status: 400, body: { error: "bad_request" } };
  }
  if (!env.NPS_API_KEY) return { status: 503, body: { error: "not_set_up" } };
  const point = [Math.round(lon * 1000) / 1000, Math.round(lat * 1000) / 1000];
  const get = (path, maxAge) => cachedJson(`${API}${path}`, env, ctx, fetchImpl, cache, maxAge);

  const parks = await get("/parks?limit=600&fields=parkCode,fullName,latitude,longitude", DAY);
  const nearest = (parks?.data ?? [])
    .map((p) => ({ code: String(p.parkCode ?? ""), name: String(p.fullName ?? ""), km: km(point, [Number(p.longitude), Number(p.latitude)]) }))
    .filter((p) => /^[a-z]{4,10}$/.test(p.code) && Number.isFinite(p.km) && p.km <= CANDIDATE_KM)
    .sort((a, b) => a.km - b.km)
    .slice(0, CANDIDATES);

  let park = null;
  for (const candidate of nearest) {
    const boundary = await get(`/mapdata/parkboundaries/${candidate.code}`, 30 * DAY);
    if (boundary && polygonsOf(boundary).some((rings) => insidePolygon(rings, point))) {
      park = candidate;
      break;
    }
  }
  if (!park) return { status: 200, body: { park: null, alerts: [] }, maxAge: DAY };

  const alerts = await get(`/alerts?parkCode=${park.code}&limit=50`, 3600);
  const shown = (alerts?.data ?? [])
    .filter((a) => SHOWN.has(String(a.category ?? "").toLowerCase()))
    .map((a) => ({
      id: String(a.id ?? ""),
      category: String(a.category),
      title: String(a.title ?? "").slice(0, 200),
      description: String(a.description ?? "").slice(0, 2000),
      url: /^https:\/\//.test(a.url ?? "") ? a.url : null,
      updated: a.lastIndexedDate ?? null,
    }));
  return { status: 200, body: { park: { code: park.code, name: park.name }, alerts: shown }, maxAge: 600 };
}

/** A GET to the NPS API, from the cache when there; the key goes in a header, never in the cache's URL. */
async function cachedJson(target, env, ctx, fetchImpl, cache, maxAge) {
  const key = new Request(CACHE_ORIGIN + target.slice(API.length), { method: "GET" });
  const hit = cache ? await cache.match(key) : null;
  if (hit) return hit.json();
  const response = await fetchImpl(target, { headers: { "X-Api-Key": env.NPS_API_KEY, "User-Agent": "RidgelineGPS-worker/1.0" } });
  if (!response.ok) return null;
  const text = await response.text();
  let parsed;
  try {
    parsed = JSON.parse(text);
  } catch {
    return null;
  }
  if (cache) {
    const stored = new Response(text, { headers: { "Content-Type": "application/json", "Cache-Control": `public, max-age=${maxAge}` } });
    const put = cache.put(key, stored);
    if (ctx) ctx.waitUntil(put);
    else await put;
  }
  return parsed;
}

/** Every polygon (a list of rings, the first the outline) in a GeoJSON object, however it's wrapped. */
export function polygonsOf(json) {
  const out = [];
  const visit = (o) => {
    if (!o || typeof o !== "object") return;
    if (Array.isArray(o)) return o.forEach(visit);
    if (o.type === "Polygon" && Array.isArray(o.coordinates)) out.push(o.coordinates);
    else if (o.type === "MultiPolygon" && Array.isArray(o.coordinates)) o.coordinates.forEach((p) => out.push(p));
    else if (o.type === "GeometryCollection") visit(o.geometries);
    else {
      if (o.geometry) visit(o.geometry);
      if (o.features) visit(o.features);
      if (o.data) visit(o.data);
    }
  };
  visit(json);
  return out;
}

/** Inside the outline and outside its holes; [lon, lat] points. */
export function insidePolygon(rings, p) {
  if (!rings.length || !inRing(rings[0], p)) return false;
  return !rings.slice(1).some((hole) => inRing(hole, p));
}

function inRing(ring, [x, y]) {
  let inside = false;
  for (let i = 0, j = ring.length - 1; i < ring.length; j = i++) {
    const [xi, yi] = ring[i];
    const [xj, yj] = ring[j];
    if ((yi > y) !== (yj > y) && x < ((xj - xi) * (y - yi)) / (yj - yi) + xi) inside = !inside;
  }
  return inside;
}

function km([lon1, lat1], [lon2, lat2]) {
  const r = Math.PI / 180;
  const a = Math.sin(((lat2 - lat1) * r) / 2) ** 2 + Math.cos(lat1 * r) * Math.cos(lat2 * r) * Math.sin(((lon2 - lon1) * r) / 2) ** 2;
  return 12_742 * Math.asin(Math.sqrt(a));
}
