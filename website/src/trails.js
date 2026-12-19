import { fireCheck, stages } from "./itinerary.js";
import { candidateDraft } from "../public/planner-candidate.js";

const MANIFEST = "trails/manifest.json";
const TTL = 5 * 60_000;
const STATE_TTL = 15 * 60_000;
const MAX_STATES = 2;
const MAX_DETAILS = 30;
const states = new Map();
const details = new Map();
let manifest;

const failure = (status, message) => Response.json({ error: message }, { status, headers: { "Cache-Control": "no-store" } });
const number = (n) => typeof n === "number" && Number.isFinite(n);
const coordinate = (n) => number(n) && Math.abs(n) <= 180;
const key = (region) => `${region.code}:${region.path}`;

async function list(env) {
  if (manifest && Date.now() - manifest.at < TTL) return manifest.regions;
  const object = await env.MAPS?.get(MANIFEST);
  if (!object) throw new Error("Trail manifest unavailable");
  const data = await object.json();
  if (data.format !== "ridgeline-trails" || !Array.isArray(data.regions)) throw new Error("Invalid trail manifest");
  const regions = data.regions.filter((r) => /^[A-Z]{2}$/.test(r.code) && typeof r.name === "string" &&
    /^trails\/[a-zA-Z0-9_.-]+\/[A-Z]{2}\.ndjson\.gz$/.test(r.path) && Array.isArray(r.bounds) && r.bounds.length === 4 && r.bounds.every(coordinate));
  if (!regions.length) throw new Error("No trail regions");
  manifest = { regions, at: Date.now() };
  return regions;
}

async function read(env, region, onRecord, onCamp) {
  const object = await env.MAPS?.get(region.path);
  if (!object) throw new Error(`Trail file unavailable: ${region.code}`);
  const stream = object.body.pipeThrough(new DecompressionStream("gzip"));
  const reader = stream.getReader();
  const decoder = new TextDecoder();
  let remainder = "";
  let count = 0;
  const line = (text) => {
    if (!text.trim()) return false;
    const record = JSON.parse(text);
    if (!count++) {
      if (record.format !== "ridgeline-trails" || record.region !== region.code || !Number.isInteger(record.count)) throw new Error("Invalid trail file header");
      return false;
    }
    if (onCamp && record.poi && record.category === "BACKCOUNTRY_CAMPSITE" &&
        number(record.lat) && number(record.lon)) onCamp(record);
    if (record.id && record.name) return onRecord(record);
    return false;
  };
  try {
    while (true) {
      const { value, done } = await reader.read();
      remainder += decoder.decode(value, { stream: !done });
      const lines = remainder.split("\n");
      remainder = lines.pop();
      for (const text of lines) if (line(text)) return;
      if (done) { if (remainder) line(remainder); break; }
    }
  } finally {
    await reader.cancel().catch(() => {});
    reader.releaseLock();
  }
}

const summary = (r, state) => ({
  id: r.id, name: r.name, state, length: r.length_m, ascent: r.ascent_m, descent: r.descent_m,
  difficulty: r.difficulty, shape: r.shape, start: r.start, bounds: r.bounds,
  manager: r.land_manager, verified: r.verification === "VERIFIED", aliases: r.aliases ?? [],
});

async function index(env, region) {
  const id = key(region);
  const cached = states.get(id);
  if (cached && Date.now() - cached.at < STATE_TTL) return cached.rows;
  const rows = [];
  await read(env, region, (r) => {
    if (Array.isArray(r.start) && r.start.length === 2 && r.start.every(coordinate) && number(r.length_m)) rows.push(summary(r, region.code));
    return false;
  });
  if (states.size >= MAX_STATES) states.delete(states.keys().next().value);
  states.set(id, { rows, at: Date.now() });
  return rows;
}

function distance(a, b) {
  const rad = Math.PI / 180;
  const h = Math.sin((b[0] - a[0]) * rad / 2) ** 2 + Math.cos(a[0] * rad) * Math.cos(b[0] * rad) * Math.sin((b[1] - a[1]) * rad / 2) ** 2;
  return 2 * 6371008.8 * Math.asin(Math.min(1, Math.sqrt(h)));
}

const words = (text) => text.toLowerCase().normalize("NFD").replace(/\p{Diacritic}/gu, "").split(/[^a-z0-9]+/).filter(Boolean);
const searchable = (text) => words(text).join(" ");

export function searchTrails(rows, query, point, filters = {}) {
  const terms = words(query);
  return rows.filter((r) => terms.every((term) => searchable(r.name).includes(term)) &&
    (!filters.difficulty || r.difficulty === filters.difficulty) &&
    (!filters.shape || (filters.shape === "LINE" ? ["POINT_TO_POINT", "OUT_AND_BACK"].includes(r.shape) : r.shape === "LOOP")) &&
    (filters.maxDistance === undefined || r.length <= filters.maxDistance) &&
    (filters.maxGain === undefined || (number(r.ascent) && r.ascent <= filters.maxGain))).map((r) => {
    const name = searchable(r.name);
    const rank = terms.length && name === terms.join(" ") ? 0 : terms.length && name.startsWith(terms.join(" ")) ? 1 : 2;
    return { row: r, rank, distance: point ? distance(point, r.start) : Infinity };
  }).sort((a, b) => a.rank - b.rank || a.distance - b.distance || a.row.name.localeCompare(b.row.name) || a.row.id.localeCompare(b.row.id))
    .slice(0, 30).map(({ row }) => row);
}

export function stateAt(regions, point) {
  return regions.filter((r) => r.bounds[0] <= point[0] && point[0] <= r.bounds[2] && r.bounds[1] <= point[1] && point[1] <= r.bounds[3])
    .sort((a, b) => distance(point, [(a.bounds[0] + a.bounds[2]) / 2, (a.bounds[1] + a.bounds[3]) / 2]) -
      distance(point, [(b.bounds[0] + b.bounds[2]) / 2, (b.bounds[1] + b.bounds[3]) / 2]))[0]?.code ?? "";
}

async function detail(env, region, id) {
  const cacheKey = `${key(region)}:${id}`;
  const cached = details.get(cacheKey);
  if (cached && Date.now() - cached.at < STATE_TTL) return cached.row;
  let found = null;
  await read(env, region, (r) => {
    if (r.id !== id && !r.aliases?.includes(id)) return false;
    if (!Array.isArray(r.start) || r.start.length !== 2 || !r.start.every(coordinate) || Math.abs(r.start[0]) > 85) throw new Error("Invalid trail start");
    found = { ...summary(r, region.code), description: r.description || "", geometry: r.geometry || "", source: r.sources ?? [], updated: r.updated,
      dogs: typeof r.dogs === "boolean" ? r.dogs : null, permit: typeof r.permit === "boolean" ? r.permit : null };
    return true;
  });
  if (found) {
    if (details.size >= MAX_DETAILS) details.delete(details.keys().next().value);
    details.set(cacheKey, { row: found, at: Date.now() });
  }
  return found;
}

function filtersFrom(url) {
  const filters = {};
  const difficulty = url.searchParams.get("difficulty");
  const shape = url.searchParams.get("shape");
  if (difficulty) {
    if (!["EASY", "MODERATE", "HARD", "STRENUOUS"].includes(difficulty)) throw new Error("Invalid difficulty");
    filters.difficulty = difficulty;
  }
  if (shape) {
    if (!["LOOP", "LINE"].includes(shape)) throw new Error("Invalid route type");
    filters.shape = shape;
  }
  for (const [name, factor, max] of [["maxDistance", 1609.344, 1000], ["maxGain", 1 / 3.28084, 100000]]) {
    if (!url.searchParams.has(name)) continue;
    const raw = url.searchParams.get(name);
    const value = Number(raw);
    if (!/^\d+(\.\d+)?$/.test(raw) || !Number.isFinite(value) || value < 0 || value > max) throw new Error("Invalid trail filter");
    filters[name] = value * factor;
  }
  return filters;
}

export async function publicTrail(env, state, id) {
  const region = (await list(env)).find((r) => r.code === state);
  if (!region) return null;
  return detail(env, region, id);
}

export async function trailsApi(request, env) {
  if (request.method !== "GET" && request.method !== "HEAD") return failure(405, "Method not allowed");
  if (request.method === "HEAD") {
    const response = await trailsApi(new Request(request, { method: "GET" }), env);
    return new Response(null, { status: response.status, headers: response.headers });
  }
  const url = new URL(request.url);
  const parts = url.pathname.split("/").filter(Boolean);
  const state = (parts[2] || url.searchParams.get("state") || "").toUpperCase();
  const id = parts[3] || url.searchParams.get("id") || "";
  const query = (url.searchParams.get("q") || "").trim();
  if (parts.length > 4 || state && !/^[A-Z]{2}$/.test(state) || id && !/^[rwuk]\d{1,20}$/.test(id) || query.length > 120) return failure(400, "Invalid trail request");
  if (id && !state) return failure(400, "Choose a state");
  const lat = url.searchParams.has("lat") ? Number(url.searchParams.get("lat")) : null;
  const lon = url.searchParams.has("lon") ? Number(url.searchParams.get("lon")) : null;
  if ((lat !== null || lon !== null) && (lat === null || lon === null || !coordinate(lat) || !coordinate(lon) || Math.abs(lat) > 85)) return failure(400, "Invalid coordinates");
  let filters;
  try { filters = filtersFrom(url); } catch (error) { return failure(400, error.message); }
  try {
    const regions = await list(env);
    if (!state) {
      if (id) return failure(400, "Choose a state");
      return Response.json({ states: regions.map(({ code, name, bounds }) => ({ code, name, bounds })) }, { headers: { "Cache-Control": "public, max-age=300" } });
    }
    const region = regions.find((r) => r.code === state);
    if (!region) return failure(404, "Trail state not found");
    if (id) {
      const row = await detail(env, region, id);
      return row ? Response.json(row, { headers: { "Cache-Control": "public, max-age=300" } }) : failure(404, "Trail not found");
    }
    if (!query && lat === null && !Object.keys(filters).length) return failure(400, "Enter a trail name, choose a location or select a filter");
    const point = lat === null ? null : [lat, lon];
    const rows = searchTrails(await index(env, region), query, point, filters);
    return Response.json({ state, trails: rows }, { headers: { "Cache-Control": "public, max-age=300" } });
  } catch (error) {
    console.error("Trail discovery failed", error);
    return failure(503, "Trail data is temporarily unavailable. Try again shortly.");
  }
}

// X9 searches a selected state in one streaming pass. Ranking uses distance to
// the stored trailhead. The model cannot supply a route ID or its geometry.
export async function routeCandidates(env, state, origin, criteria, evidence = {}) {
  const region = (await list(env)).find(r => r.code === state);
  if (!region) throw Error("Region unavailable");
  const routes = [];
  const gaps = new Set();
  const overnight = criteria.days > 1;
  const sites = [];
  if (overnight) {
    const permissions = new Map(evidence.camps.map(site=>[site.poi,site]));
    await read(env,region,()=>false,poi=>{
      const approved = permissions.get(poi.poi);
      if (approved) sites.push({...approved,lat:poi.lat,lon:poi.lon});
    });
    if (sites.length < criteria.days-1) return {routes:[],gaps:["No verified overnight stops in this state"]};
  }
  await read(env, region, r => {
    if (!Array.isArray(r.start) || r.start.length !== 2 || !r.start.every(coordinate) ||
        Math.abs(r.start[0]) > 85 || !number(r.length_m) || r.length_m <= 0 ||
        typeof r.geometry !== "string" || !r.geometry || !r.name || !r.id) return false;
    const meters = distance(origin, r.start);
    if (meters > criteria.radiusMiles * 1609.344) return false;
    if (criteria.dogs && r.dogs !== true) {
      if (r.dogs !== false) gaps.add("Dog access unknown");
      return false;
    }
    if (routes.length === 3 && Math.round(meters) > routes[2].trailheadMeters) return false;
    const candidate = candidateDraft(r);
    if (!candidate) return false;
    const itinerary = overnight ? stages(candidate.points,sites,criteria.days,distance) : [];
    if (!itinerary) { gaps.add("No verified camping stops near the daily splits"); return false; }
    const fire = fireCheck(candidate.points,evidence.fire,criteria.fire ?? "any");
    if (fire.gap) { gaps.add(fire.gap); return false; }
    routes.push({id:r.id, name:r.name, state, lengthMeters:r.length_m, stages:itinerary,fireNote:fire.note,
      trailheadMeters:Math.round(meters), geometry:r.geometry, dogs:typeof r.dogs === "boolean" ? r.dogs : null});
    routes.sort((a,b) => a.trailheadMeters-b.trailheadMeters || a.id.localeCompare(b.id));
    if (routes.length > 3) routes.pop();
    return false;
  });
  return {routes, gaps:[...gaps]};
}
