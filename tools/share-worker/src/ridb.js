/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */

/**
 * Recreation.gov campgrounds and permit offices near a point: GET /api/ridb/facilities?lat=&lon=.
 *
 * Asks the RIDB API (https://ridb.recreation.gov/api/v1), which needs a key (a Worker secret, RIDB_API_KEY,
 * set by the owner). The key goes in an `apikey` header, never in the URL or the cache key. Answers are cached
 * for a day by point rounded to 0.05 degrees (about 5 km), so phones nearby share one upstream call.
 *
 * Answers { facilities: [{ id, name, type, lat, lon, km, reservable, url, phone }] }, nearest first, only
 * campgrounds and permit offices.
 */

const API = "https://ridb.recreation.gov/api/v1";
const CACHE_ORIGIN = "https://ridb-cache.ridgelinegps.invalid";
const RADIUS_MILES = 25;
const SHOWN_TYPES = new Set(["campground", "permit"]);
const MAX_SHOWN = 12;

export async function ridbFacilities(url, env, ctx, fetchImpl = fetch, cache = globalThis.caches?.default) {
  const lat = Number(url.searchParams.get("lat"));
  const lon = Number(url.searchParams.get("lon"));
  if (!Number.isFinite(lat) || !Number.isFinite(lon) || Math.abs(lat) > 90 || Math.abs(lon) > 180) {
    return { status: 400, body: { error: "bad_request" } };
  }
  if (!env.RIDB_API_KEY) return { status: 503, body: { error: "not_set_up" } };
  const gridLat = (Math.round(lat * 20) / 20).toFixed(2);
  const gridLon = (Math.round(lon * 20) / 20).toFixed(2);
  const query = `latitude=${gridLat}&longitude=${gridLon}&radius=${RADIUS_MILES}&limit=100&sort=Distance`;
  const data = await cachedJson(`${API}/facilities?${query}`, env, ctx, fetchImpl, cache, 86_400);
  if (!data) return { status: 502, body: { error: "upstream" } };

  const here = [lon, lat];
  const facilities = (data.RECDATA ?? [])
    .map((f) => ({
      id: String(f.FacilityID ?? ""),
      name: String(f.FacilityName ?? "").trim().slice(0, 120),
      type: String(f.FacilityTypeDescription ?? "").toLowerCase(),
      lat: Number(f.FacilityLatitude),
      lon: Number(f.FacilityLongitude),
      reservable: f.Reservable === true,
      reservationUrl: String(f.FacilityReservationURL ?? ""),
      phone: String(f.FacilityPhone ?? "").slice(0, 30),
    }))
    .filter((f) => /^\d{1,9}$/.test(f.id) && f.name && SHOWN_TYPES.has(f.type) && Number.isFinite(f.lat) && Number.isFinite(f.lon) && (f.lat !== 0 || f.lon !== 0))
    .map((f) => ({ ...f, km: Math.round(km(here, [f.lon, f.lat]) * 10) / 10 }))
    .sort((a, b) => a.km - b.km)
    .slice(0, MAX_SHOWN)
    .map((f) => ({
      id: f.id,
      name: f.name,
      type: f.type,
      lat: f.lat,
      lon: f.lon,
      km: f.km,
      reservable: f.reservable,
      url: pageUrl(f),
      phone: f.phone || null,
    }));
  return { status: 200, body: { facilities }, maxAge: 3600 };
}

/** The facility's Recreation.gov page: its own https link when it gives one, else the page for its kind. */
function pageUrl(f) {
  if (/^https:\/\/(www\.)?recreation\.gov\//.test(f.reservationUrl)) return f.reservationUrl;
  return `https://www.recreation.gov/${f.type === "permit" ? "permits" : "camping/campgrounds"}/${f.id}`;
}

async function cachedJson(target, env, ctx, fetchImpl, cache, maxAge) {
  const key = new Request(CACHE_ORIGIN + target.slice(API.length), { method: "GET" });
  const hit = cache ? await cache.match(key) : null;
  if (hit) return hit.json();
  const response = await fetchImpl(target, { headers: { apikey: env.RIDB_API_KEY, Accept: "application/json", "User-Agent": "RidgelineGPS-worker/1.0" } });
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

function km([lon1, lat1], [lon2, lat2]) {
  const r = Math.PI / 180;
  const a = Math.sin(((lat2 - lat1) * r) / 2) ** 2 + Math.cos(lat1 * r) * Math.cos(lat2 * r) * Math.sin(((lon2 - lon1) * r) / 2) ** 2;
  return 12_742 * Math.asin(Math.sqrt(a));
}
