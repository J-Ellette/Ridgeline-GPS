import { HAZARD_RADIUS, MAX_HAZARD_RADIUS, hazardCategory, hazardDistance } from "../public/hazards-data.js";

const NWS = "https://api.weather.gov/alerts/active";
const FIRES = "https://services3.arcgis.com/T4QMspbfLg3qTGWY/arcgis/rest/services/WFIGS_Incident_Locations_Current/FeatureServer/0/query";
const agent = "RidgelineGuardian (https://ridgelinegps.com)";
const cache = new Map();
const ttl = 3 * 60_000;
const number = (n) => typeof n === "number" && Number.isFinite(n);
const safe = (v) => typeof v === "string" ? v : "";
const time = (v) => typeof v === "number" && Number.isFinite(v) ? new Date(v).toISOString() : typeof v === "string" && Number.isFinite(Date.parse(v)) ? v : null;
const key = (lat, lon, radius) => `${lat}:${lon}:${radius}`;
const reply = (data, status = 200) => Response.json(data, { status, headers: { "Cache-Control": status === 200 ? "public, max-age=180" : "no-store" } });

function geometry(value) {
  if (!value || !["Polygon", "MultiPolygon"].includes(value.type) || !Array.isArray(value.coordinates)) return null;
  let count = 0;
  const point = (p) => Array.isArray(p) && p.length >= 2 && number(p[0]) && number(p[1]) && Math.abs(p[0]) <= 180 && Math.abs(p[1]) <= 90 && ++count <= 20000;
  const ring = (r) => Array.isArray(r) && r.length >= 4 && r.every(point);
  const polygon = (p) => Array.isArray(p) && p.length > 0 && p.every(ring);
  return (value.type === "Polygon" ? polygon(value.coordinates) : value.coordinates.every(polygon)) ? value : null;
}

async function read(url, get) {
  const r = await get(url, { headers: { "User-Agent": agent, Accept: "application/geo+json" }, redirect: "manual", signal: AbortSignal.timeout(10000) });
  if (!r.ok) throw new Error(`HTTP ${r.status}`);
  const data = await r.json();
  if (data.error || !Array.isArray(data.features)) throw new Error("Invalid official feed");
  return data;
}

function nwsItem(f, now) {
  const p = f?.properties;
  if (!p || p.status !== "Actual" || !["Alert", "Update"].includes(p.messageType) || !safe(p.id) || !safe(p.event)) return null;
  const expires = Date.parse(p.expires);
  const ends = Date.parse(p.ends);
  if ((Number.isFinite(expires) && expires < now) || (Number.isFinite(ends) && ends < now)) return null;
  const url = safe(p["@id"]) || safe(p.id);
  return { id: p.id, kind: "nws", name: p.event, category: hazardCategory(p.event), severity: safe(p.severity), urgency: safe(p.urgency),
    area: safe(p.areaDesc), headline: safe(p.headline), description: safe(p.description).slice(0, 5000), instruction: safe(p.instruction).slice(0, 4000),
    issued: time(p.sent), expires: time(p.expires), ends: time(p.ends), source: "NWS", url: url.startsWith("https://api.weather.gov/alerts/") ? url : "https://www.weather.gov/",
    geometry: geometry(f.geometry) };
}

function fireItem(f, center) {
  const p = f?.properties, xy = f?.geometry?.coordinates;
  if (!p || f.geometry?.type !== "Point" || !Array.isArray(xy) || !number(xy[0]) || !number(xy[1])) return null;
  if (p.IncidentTypeCategory !== "WF" || p.ActiveFireCandidate !== 1 && p.ActiveFireCandidate !== "1" || p.IsValid === 0 || p.IsValid === "0" || p.FireOutDateTime) return null;
  const id = safe(p.IrwinID).trim().replace(/[{}]/g, "").toLowerCase();
  if (!id) return null;
  return { id: `fire:${id}`, kind: "fire", name: safe(p.IncidentName) || "Wildfire", category: "fire", severity: "Unknown",
    area: "", acres: number(p.IncidentSize) ? p.IncidentSize : number(p.DiscoveryAcres) ? p.DiscoveryAcres : null,
    contained: number(p.PercentContained) && p.PercentContained >= 0 && p.PercentContained <= 100 ? p.PercentContained : null,
    issued: time(p.FireDiscoveryDateTime), source: "NIFC WFIGS", url: "https://www.nifc.gov/fire-information/nfn", point: xy,
    distance: hazardDistance([center.lat, center.lon], [xy[1], xy[0]]) };
}

async function load(lat, lon, radius, get) {
  const now = Date.now();
  const nws = new URL(NWS); nws.search = new URLSearchParams({ point: `${lat},${lon}` });
  const dlat = radius / 111.32, dlon = dlat / Math.max(.2, Math.cos(lat * Math.PI / 180));
  const fire = new URL(FIRES);
  fire.search = new URLSearchParams({ where: "IncidentTypeCategory='WF'", geometry: `${Math.max(-180, lon - dlon)},${Math.max(-85, lat - dlat)},${Math.min(180, lon + dlon)},${Math.min(85, lat + dlat)}`, geometryType: "esriGeometryEnvelope", inSR: "4326", spatialRel: "esriSpatialRelIntersects", outFields: "IrwinID,IncidentName,IncidentSize,DiscoveryAcres,PercentContained,FireDiscoveryDateTime,ActiveFireCandidate,FireOutDateTime,IsValid,IncidentTypeCategory", returnGeometry: "true", geometryPrecision: "5", outSR: "4326", f: "geojson", resultRecordCount: "100" });
  const [weather, fires] = await Promise.allSettled([read(nws, get), read(fire, get)]);
  const result = { checked: new Date(now).toISOString(), center: { lat, lon }, radius, nws: { status: "unavailable", items: [], partial: false }, fires: { status: "unavailable", items: [], partial: false } };
  if (weather.status === "fulfilled") {
    const raw = weather.value;
    result.nws = { status: "ok", items: raw.features.slice(0, 100).map((f) => nwsItem(f, now)).filter(Boolean), partial: raw.features.length > 100 || !!raw.pagination?.next };
  } else result.nws.error = "NWS alerts are unavailable. This does not mean there are no alerts.";
  if (fires.status === "fulfilled") {
    const raw = fires.value;
    const items = raw.features.map((f) => fireItem(f, { lat, lon })).filter(Boolean).filter((f) => f.distance <= radius * 1.609344);
    result.fires = { status: "ok", items: [...new Map(items.map((f) => [f.id, f])).values()].sort((a, b) => a.distance - b.distance), partial: raw.exceededTransferLimit === true || raw.properties?.exceededTransferLimit === true || raw.features.length >= 100 };
  } else result.fires.error = "NIFC wildfire locations are unavailable. This does not mean there are no fires.";
  return result;
}

export async function hazardsApi(request, get = fetch) {
  if (request.method !== "GET" && request.method !== "HEAD") return reply({ error: "Method not allowed" }, 405);
  const p = new URL(request.url).searchParams;
  if (!p.has("lat") || !p.has("lon")) return reply({ error: "Choose a location" }, 400);
  const lat = Number(p.get("lat")), lon = Number(p.get("lon")), radius = p.has("radius") ? Number(p.get("radius")) : HAZARD_RADIUS;
  if (!Number.isFinite(lat) || !Number.isFinite(lon) || !Number.isFinite(radius) || lat < 18 || lat > 72 || lon < -180 || lon > -65 || radius < 1 || radius > MAX_HAZARD_RADIUS) return reply({ error: "Choose a US location and a radius from 1 to 150 miles" }, 400);
  const coarseLat = Math.round(lat * 4) / 4, coarseLon = Math.round(lon * 4) / 4, roundedRadius = Math.ceil(radius);
  const cacheKey = key(coarseLat, coarseLon, roundedRadius), old = cache.get(cacheKey);
  if (!p.has("refresh") && old && Date.now() - old.at < ttl) return request.method === "HEAD" ? new Response(null, { status: 200, headers: { "Cache-Control": "public, max-age=180" } }) : reply(old.value);
  const value = await load(coarseLat, coarseLon, roundedRadius, get);
  if (cache.size >= 40) cache.delete(cache.keys().next().value);
  if (value.nws.status === "ok" || value.fires.status === "ok") cache.set(cacheKey, { at: Date.now(), value });
  return request.method === "HEAD" ? new Response(null, { status: 200, headers: { "Cache-Control": "public, max-age=180" } }) : reply(value);
}
