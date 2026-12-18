import { decodeLines } from "../public/account-js/data.js";
import { trailSlug } from "../public/map-data.js";

const TTL = 15 * 60_000;
const SUPABASE = "https://qnvpwiercwyguxycrchz.supabase.co";
const KEY = "sb_publishable_XqIfg-ycM0HiqsezD2WU2g_2v0WbJp2";
const cache = new Map();
const id = (value) => typeof value === "string" && /^[a-z0-9-]{1,80}$/.test(value);
const number = (value) => typeof value === "number" && Number.isFinite(value);
// The Android v1 collection is the explicit Free set. A missing flag or a new v2 journey must never grant access.
const FREE_JOURNEYS = new Set(["muir-thousand-mile-walk", "muir-first-summer", "thoreau-wachusett", "thoreau-ktaadn", "washburn-yellowstone", "bird-longs-peak", "king-tyndall", "james-bright-angel", "lewis-clark-lolo"]);
export const isFreeJourney = (journey) => FREE_JOURNEYS.has(journey?.id) && journey.pro === false;
const escape = (value) => String(value ?? "").replace(/[&<>"']/g, (c) => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" })[c]);
const xml = (value) => String(value ?? "").replace(/[&<>"']/g, (c) => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&apos;" })[c]);
const safe = (value) => typeof value === "string" ? value : "";
const json = (value) => JSON.stringify(value).replace(/[<>&\u2028\u2029]/g, (c) => ({ "<": "\\u003c", ">": "\\u003e", "&": "\\u0026", "\u2028": "\\u2028", "\u2029": "\\u2029" })[c]);

export const longPath = (route) => `/guides/long-trails/${route.id}-${trailSlug(route.name) || route.id}`;
export const historicPath = (journey) => `/historical/${journey.id}`;

async function cached(key, env, read) {
  const hit = cache.get(key);
  if (hit && Date.now() - hit.at < TTL) return hit.value;
  const value = await read(env);
  cache.set(key, { at: Date.now(), value });
  return value;
}

async function object(env, path) {
  const entry = await env.MAPS?.get(path);
  if (!entry) throw new Error(`Guide data unavailable: ${path}`);
  return entry;
}

async function gzip(env, path) {
  const entry = await object(env, path);
  return new Response(entry.body.pipeThrough(new DecompressionStream("gzip"))).text();
}

async function trailManifest(env) {
  return cached("trail-manifest", env, async () => {
    const data = await (await object(env, "trails/manifest.json")).json();
    if (data.format !== "ridgeline-trails" || !/^trails\/[a-zA-Z0-9_.-]+\/long-distance\.ndjson\.gz$/.test(data.long_distance?.path ?? "")) throw new Error("Long-trail manifest unavailable");
    return data.long_distance;
  });
}

async function routes(env) {
  const manifest = await trailManifest(env);
  const key = `routes:${manifest.path}`;
  for (const old of cache.keys()) if (old.startsWith("routes:") && old !== key) cache.delete(old);
  return cached(key, env, async () => {
    const lines = (await gzip(env, manifest.path)).trim().split("\n").map((line) => JSON.parse(line));
    const header = lines.shift();
    if (header?.format !== "ridgeline-long-distance" || !Array.isArray(lines) || (number(header.count) && header.count !== lines.length)) throw new Error("Invalid long-trail data");
    return lines.filter((route) => id(route.id) && typeof route.name === "string");
  });
}

async function journeys(env) {
  return cached("journeys", env, async () => {
    const manifest = await (await object(env, "journeys/v2/manifest.json")).json();
    if (manifest.format !== "ridgeline-journeys" || manifest.format_version !== 2 || !/^journeys\/v2\/[a-zA-Z0-9_.-]+\.json\.gz$/.test(manifest.path ?? "")) throw new Error("Historical manifest unavailable");
    const data = JSON.parse(await gzip(env, manifest.path));
    if (!Array.isArray(data.journeys) || !data.journeys.length || (number(manifest.count) && data.journeys.length !== manifest.count)) throw new Error("Invalid historical data");
    return data.journeys.filter((j) => id(j.id) && typeof j.title === "string");
  });
}

export function journeyPreview(j) {
  return { id: j.id, title: j.title, author: j.author, book: j.book, published: j.published, year: j.year, travelled: j.travelled,
    method: j.method, categories: j.categories ?? [], summary: j.summary, context: j.context, pro: !isFreeJourney(j) };
}

function simplify(line, limit) {
  if (line.length <= limit) return line;
  return Array.from({ length: limit }, (_, i) => line[Math.round(i * (line.length - 1) / (limit - 1))]);
}

function routeData(r) {
  const sections = (r.sections ?? []).map((s, index) => ({
    index, name: safe(s.name), trail: safe(s.trail_id), length: number(s.length_m) ? s.length_m : null,
    ascent: number(s.ascent_m) ? s.ascent_m : null, descent: number(s.descent_m) ? s.descent_m : null,
    gap: number(s.gap_before_m) ? s.gap_before_m : 0,
  }));
  const lines = (r.sections ?? []).map((s) => decodeLines(s.geometry)[0] ?? []);
  const weights = lines.map((line) => Math.max(2, line.length));
  const total = weights.reduce((a, b) => a + b, 0);
  let remaining = 1800;
  const used = lines.map((line, index) => {
    const count = index === lines.length - 1 ? remaining : Math.max(2, Math.min(line.length, Math.floor(1800 * weights[index] / Math.max(total, 1))));
    remaining = Math.max(0, remaining - count);
    return simplify(line, Math.max(2, Math.min(line.length, count)));
  });
  return { kind: "long", id: r.id, name: r.name, official: safe(r.official_name), length: r.length_m, ascent: r.ascent_m, descent: r.descent_m,
    start: r.start, bounds: r.bounds, match: r.agency_match, sections, lines: used,
    towns: (r.towns ?? []).map((t) => ({ name: t.name, along: t.along_m, off: t.off_m, services: Object.keys(t.services ?? {}) })),
    wikipedia: typeof r.wikipedia?.title === "string" ? { title: r.wikipedia.title, url: `https://en.wikipedia.org/wiki/${encodeURIComponent(r.wikipedia.title.replaceAll(" ", "_"))}` } : null };
}

function journeyData(j, full) {
  if (!full) return { kind: "historical", ...journeyPreview(j) };
  return { kind: "historical", ...journeyPreview(j), length: j.lengthMeters, url: j.url, edition: j.edition, publicDomain: j.publicDomain,
    stops: (j.stops ?? []).map((s) => ({ id: s.id, name: s.name, date: s.date, at: s.at, placed: s.placed, chapter: s.chapter, passage: s.passage })),
    segments: (j.segments ?? []).map((s) => ({ from: s.from, to: s.to, tier: s.tier, why: s.why, line: (s.line ?? []).map(([lat, lon]) => [lon, lat]) })),
    sections: j.sections ?? [], walk: j.walkToday ?? null, how: j.how ?? [] };
}

async function pro(request, get) {
  const authorization = request.headers.get("Authorization");
  if (!authorization) return false;
  if (!/^Bearer \S+$/.test(authorization)) return null;
  const r = await get(`${SUPABASE}/rest/v1/rpc/is_pro`, { method: "POST", headers: { Authorization: authorization, apikey: KEY, "Content-Type": "application/json" }, body: "{}", redirect: "manual", signal: AbortSignal.timeout(8000) });
  if (r.status === 401 || r.status === 403) return null;
  if (!r.ok) throw new Error("Entitlement unavailable");
  return (await r.json()) === true;
}

const miles = (value) => number(value) ? `${(value / 1609.344).toFixed(1)} mi` : "";
const feet = (value) => number(value) ? `${Math.round(value * 3.28084).toLocaleString("en-US")} ft` : "";
const categories = { JOHN_MUIR: "John Muir", APPALACHIAN: "Appalachian", ROCKIES: "Rockies", CALIFORNIA: "California", PACIFIC_NORTHWEST: "Pacific Northwest", SOUTHWEST: "Southwest", ALASKA: "Alaska", OVERLAND: "Overland", EXPLORATION: "Exploration", PLAINS: "Great Plains", SOUTH: "South", HAWAII: "Hawaii", CAMPING: "Camping", ROUTES: "Historic routes", PERIODICALS: "Periodicals" };
const link = (href, text) => `<a href="${escape(href)}">${escape(text)}</a>`;

function routeCards(list) {
  return list.map((r) => `<a class="guide-card" href="${escape(longPath(r))}" data-search="${escape(`${r.name} ${r.id}`.toLowerCase())}"><span>Long-distance trail</span><h3>${escape(r.name)}</h3><p>${escape(miles(r.length_m) || "Explore route details")}</p><b>Open guide →</b></a>`).join("");
}

function journeyCards(list) {
  return list.map((j) => `<a class="guide-card" href="${escape(historicPath(j))}" data-search="${escape(`${j.title} ${j.author} ${j.book} ${(j.categories ?? []).join(" ")}`.toLowerCase())}"><span>${escape(isFreeJourney(j) ? "Historical journey · Free" : "Historical journey · Pro")}</span><h3>${escape(j.title)}</h3><p>${escape([j.author, j.travelled].filter(Boolean).join(" · "))}</p><b>Open guide →</b></a>`).join("");
}

function facts(fields) {
  return fields.filter(([, v]) => v).map(([k, v]) => `<div><dt>${escape(k)}</dt><dd>${escape(v)}</dd></div>`).join("");
}

function longDetail(r) {
  const data = routeData(r);
  const sections = data.sections.map((s) => `<li><button type="button" data-section="${s.index}"><strong>${escape(s.name || `Section ${s.index + 1}`)}</strong><small>${escape([miles(s.length), feet(s.ascent) && `${feet(s.ascent)} gain`, s.gap > 500 && `${miles(s.gap)} gap before`].filter(Boolean).join(" · "))}</small></button></li>`).join("");
  const towns = data.towns.map((t) => `<li><strong>${escape(t.name)}</strong><small>${escape([miles(t.off) && `${miles(t.off)} from trail`, t.services.map((s) => s.toLowerCase().replaceAll("_", " ")).join(", ")].filter(Boolean).join(" · "))}</small></li>`).join("");
  return { kind: "long", title: `${r.name} · Long-distance trail guide`, description: `${r.name}: ${miles(r.length_m)}. Explore sections, elevation and resupply towns on Ridgeline GPS.`, data,
    facts: facts([["Distance", miles(r.length_m)], ["Elevation gain", feet(r.ascent_m)], ["Descent", feet(r.descent_m)], ["Sections", data.sections.length], ["Agency match", number(r.agency_match) ? `${Math.round(r.agency_match * 100)}% on USGS National Scenic Trail data` : ""]]),
    intro: r.official_name && r.official_name !== r.name ? r.official_name : "A long-distance trail guide from Ridgeline GPS.",
    body: `<section class="guide-box"><h2>Sections</h2><p>Lengths are mapped data, not official trail miles; some routes are incomplete. Gaps are shown separately, not bridged.</p><ol class="guide-sections">${sections}</ol></section>${towns ? `<section class="guide-box"><h2>Resupply towns</h2><p>Distances are straight-line from the trail. Check current hours and access.</p><ul class="guide-towns">${towns}</ul></section>` : ""}${data.wikipedia ? `<section class="guide-box"><h2>More reading</h2><p>${link(data.wikipedia.url, `Wikipedia: ${data.wikipedia.title}`)}</p></section>` : ""}`,
    action: `/api/guides/long-trails/${r.id}/gpx`, actionLabel: "Download GPX", actionHidden: "", credit: "OpenStreetMap contributors (ODbL) and USGS National Digital Trails. Towns may include Overture Maps data.", source: "https://www.openstreetmap.org/copyright", sourceHidden: "" };
}

function historicalDetail(j, full) {
  const data = journeyData(j, full);
  const stops = full ? (data.stops ?? []).map((s) => `<li><strong>${escape(s.name)}</strong><small>${escape([s.date, s.placed].filter(Boolean).join(" · "))}</small>${s.passage ? `<p>${escape(s.passage)}</p>` : ""}</li>`).join("") : "";
  const how = full ? (j.how ?? []).map((h) => `<li><strong>${escape(h.about)}</strong><small>${escape([h.author, h.book, h.chapter].filter(Boolean).join(" · "))}</small><p>${escape(h.passage)}</p></li>`).join("") : "";
  return { kind: "historical", title: `${j.title} · Historical journey`, description: safe(j.summary), data,
    facts: facts([["Author", j.author], ["Book", j.book], ["Published", j.published], ["Travelled", j.travelled], ["Method", j.method], ["Distance", miles(j.lengthMeters)], ["Collection", isFreeJourney(j) ? "Free" : "Pro"]]),
    intro: j.summary || "", body: full ? `<section class="guide-box"><h2>Stops and passages</h2><ol class="guide-stops">${stops}</ol></section>${j.walkToday ? `<section class="guide-box"><h2>Walk it today: ${escape(j.walkToday.name)}</h2><p>${escape(j.walkToday.note)}</p><p>${escape(j.walkToday.differs)}</p></section>` : ""}${j.context ? `<section class="guide-box"><h2>Historical context</h2><p>${escape(j.context)}</p></section>` : ""}${how ? `<section class="guide-box"><h2>How they did it</h2><p>History, not advice.</p><ul class="guide-stops">${how}</ul></section>` : ""}` : `<section class="guide-box" id="journey-lock"><h2>Part of the Pro collection</h2><p>Only the nine Free journeys include downloads. Sign in with Pro to read this journey and download its walk-today waypoints.</p><a class="btn-primary" id="journey-signin" href="/account?next=${encodeURIComponent(historicPath(j))}">Sign in to read</a></section><section id="journey-full" hidden></section>`,
    action: full && j.walkToday?.points?.length >= 2 ? `/api/guides/historical/${j.id}/gpx` : "", actionLabel: "Download walk-today waypoints", actionHidden: full && j.walkToday?.points?.length >= 2 ? "" : "hidden",
    credit: `${j.publicDomain || "Public-domain source"}${j.book ? ` · ${j.book}` : ""}`, source: j.url || "", sourceHidden: j.url ? "" : "hidden" };
}

function render(html, values) {
  return html.replace(/\{\{([A-Z_]+)\}\}/g, (_, key) => key === "DATA" ? json(values[key] ?? null) : key === "ACTION_HTML" ? (values.ACTION ? `<a id="guide-action" class="btn-primary" href="${escape(values.ACTION)}">${escape(values.ACTION_LABEL)}</a>` : "") : key === "FACTS" || key === "BODY" || key === "LONG" || key === "HISTORICAL" ? values[key] ?? "" : escape(values[key] ?? ""));
}

const notFound = () => new Response("Guide not found", { status: 404 });
const response = (body, status = 200, headers = {}) => new Response(body, { status, headers: { "Content-Type": "text/html; charset=utf-8", "Cache-Control": status === 200 ? "public, max-age=300" : "no-store", ...headers } });
const api = (data, status = 200) => Response.json(data, { status, headers: { "Cache-Control": "private, no-store" } });

export async function guideSitemap(env) {
  try {
    const [m, js] = await Promise.all([trailManifest(env), journeys(env)]);
    const paths = ["/guides", "/historical", "/guardian", ...(m.routes ?? []).map(longPath), ...js.map(historicPath)];
    const body = `<?xml version="1.0" encoding="UTF-8"?><urlset xmlns="http://www.sitemaps.org/schemas/sitemap/0.9">${paths.map((p) => `<url><loc>https://ridgelinegps.com${escape(p)}</loc></url>`).join("")}</urlset>`;
    return new Response(body, { headers: { "Content-Type": "application/xml; charset=utf-8", "Cache-Control": "public, max-age=300" } });
  } catch (error) { console.error("Guide sitemap failed", error); return new Response("Guide sitemap unavailable", { status: 503, headers: { "Cache-Control": "no-store" } }); }
}

export async function guideApi(request, env, get = fetch) {
  if (request.method !== "GET" && request.method !== "HEAD") return api({ error: "Method not allowed" }, 405);
  if (request.method === "HEAD") {
    const result = await guideApi(new Request(request, { method: "GET" }), env, get);
    return new Response(null, { status: result.status, headers: result.headers });
  }
  const parts = new URL(request.url).pathname.split("/").filter(Boolean);
  try {
    if (parts[2] === "long-trails") {
      if (!parts[3]) return api({ routes: (await trailManifest(env)).routes ?? [] });
      if (!id(parts[3])) return api({ error: "Invalid guide" }, 400);
      const route = (await routes(env)).find((r) => r.id === parts[3]);
      if (!route) return api({ error: "Guide not found" }, 404);
      if (parts[4] === "gpx") return gpx(route.name, (route.sections ?? []).map((s) => ({ name: s.name, points: decodeLines(s.geometry).flat().map(([lon, lat]) => ({ lat, lon })) })), request.method);
      return api(routeData(route));
    }
    if (parts[2] === "historical") {
      if (!parts[3]) return api({ journeys: (await journeys(env)).map(journeyPreview) });
      if (!id(parts[3])) return api({ error: "Invalid guide" }, 400);
      const j = (await journeys(env)).find((j) => j.id === parts[3]);
      if (!j) return api({ error: "Guide not found" }, 404);
      let allowed = isFreeJourney(j);
      if (!allowed && request.headers.has("Authorization")) {
        allowed = await pro(request, get);
        if (allowed === null) return api({ error: "Sign in again" }, 401);
      }
      if (parts[4] === "gpx") {
        if (!allowed) return api({ error: "Pro required" }, 403);
        return gpx(j.walkToday?.name || j.title, [{ name: j.walkToday?.name || j.title, points: (j.walkToday?.points ?? []).map((p) => ({ lat: p.at?.[0], lon: p.at?.[1], name: p.name })) }], request.method, !isFreeJourney(j), true);
      }
      return api({ journey: journeyData(j, allowed), access: allowed ? "full" : "pro" });
    }
    return api({ error: "Not found" }, 404);
  } catch (error) { console.error("Guide data failed", error); return api({ error: "Guide data is temporarily unavailable. Try again shortly." }, 503); }
}

function gpx(name, segments, method, privateData = false, waypoints = false) {
  const clean = segments.map((s) => ({ ...s, points: s.points.filter((p) => Number.isFinite(p.lat) && Number.isFinite(p.lon) && Math.abs(p.lat) <= 90 && Math.abs(p.lon) <= 180) })).filter((s) => s.points.length >= 2);
  const tracks = clean.map((s) => `<trkseg>${s.points.map((p) => `<trkpt lat="${Number(p.lat)}" lon="${Number(p.lon)}">${p.name ? `<name>${xml(p.name)}</name>` : ""}</trkpt>`).join("")}</trkseg>`).join("");
  const marks = clean.flatMap((s) => s.points).map((p) => `<wpt lat="${Number(p.lat)}" lon="${Number(p.lon)}">${p.name ? `<name>${xml(p.name)}</name>` : ""}</wpt>`).join("");
  if (!tracks) return api({ error: "No downloadable route is available" }, 404);
  const text = `<?xml version="1.0" encoding="UTF-8"?><gpx version="1.1" creator="Ridgeline GPS" xmlns="http://www.topografix.com/GPX/1/1"><metadata><name>${xml(name)}</name></metadata>${waypoints ? marks : `<trk><name>${xml(name)}</name>${tracks}</trk>`}</gpx>`;
  return new Response(method === "HEAD" ? null : text, { headers: { "Content-Type": "application/gpx+xml; charset=utf-8", "Content-Disposition": `attachment; filename="${trailSlug(name) || "ridgeline-guide"}.gpx"`, "Cache-Control": privateData ? "private, no-store" : "public, max-age=300" } });
}

export async function guidePage(request, env) {
  if (request.method !== "GET" && request.method !== "HEAD") return new Response("Method not allowed", { status: 405 });
  const url = new URL(request.url), parts = url.pathname.split("/").filter(Boolean);
  const asset = async (name) => {
    const r = await env.ASSETS.fetch(new Request(new URL(name, url), request));
    if (!r.ok) throw new Error("Guide shell unavailable");
    return r.text();
  };
  try {
    if (parts[0] === "guides" && parts[1] === "long-trails" && !parts[2]) return new Response(null, { status: 301, headers: { Location: "/guides#long-trails" } });
    if (parts.length === 1) {
      const historical = parts[0] === "historical";
      const [rs, js] = historical ? [[], await journeys(env)] : await Promise.all([trailManifest(env), journeys(env)]);
      const html = await asset("/guides");
      return response(request.method === "HEAD" ? null : render(html, { TITLE: historical ? "Historical journeys" : "Trail and historical guides", DESCRIPTION: historical ? "Explore historical journeys from public-domain books, with maps and walk-today notes." : "Explore long-distance trails and historical journeys with maps, sections and sources.", INTRO: historical ? "Walk through the stories behind the landscape. Read the sources, see the reconstructed routes and find a walk today." : "Discover long trails and the journeys that shaped them. Start with a route or follow a story from a public-domain book.", LONG: historical ? "" : routeCards(rs.routes ?? []), LONG_HIDDEN: historical ? "hidden" : "", HISTORICAL: journeyCards(js), CANONICAL: `https://ridgelinegps.com/${historical ? "historical" : "guides"}`, DATA: { directory: true, historical } }));
    }
    if (parts[0] === "guides" && parts[1] === "long-trails") {
      const token = parts[2] || "", route = (await routes(env)).find((r) => token === r.id || token.startsWith(`${r.id}-`));
      if (!route) return notFound();
      const canonical = longPath(route);
      if (url.pathname !== canonical) return new Response(null, { status: 301, headers: { Location: canonical } });
      const detail = longDetail(route), html = await asset("/guide");
      return response(request.method === "HEAD" ? null : render(html, { ...detail, TITLE: detail.title, DESCRIPTION: detail.description, NAME: route.name, INTRO: detail.intro, FACTS: detail.facts, BODY: detail.body, ACTION: detail.action, ACTION_LABEL: detail.actionLabel, ACTION_HIDDEN: detail.actionHidden, CREDIT: detail.credit, SOURCE: detail.source, SOURCE_HIDDEN: detail.sourceHidden, CANONICAL: `https://ridgelinegps.com${canonical}`, KIND: "Long-distance trail", DATA: detail.data }));
    }
    if (parts[0] === "historical" && parts[1]) {
      if (!id(parts[1])) return notFound();
      const j = (await journeys(env)).find((j) => j.id === parts[1]);
      if (!j) return notFound();
      const detail = historicalDetail(j, isFreeJourney(j)), html = await asset("/guide");
      return response(request.method === "HEAD" ? null : render(html, { ...detail, TITLE: detail.title, DESCRIPTION: detail.description, NAME: j.title, INTRO: detail.intro, FACTS: detail.facts, BODY: detail.body, ACTION: detail.action, ACTION_LABEL: detail.actionLabel, ACTION_HIDDEN: detail.actionHidden, CREDIT: detail.credit, SOURCE: detail.source, SOURCE_HIDDEN: detail.sourceHidden, CANONICAL: `https://ridgelinegps.com${historicPath(j)}`, KIND: "Historical journey", DATA: detail.data }));
    }
    return notFound();
  } catch (error) { console.error("Guide page failed", error); return response("Guide data is temporarily unavailable. Try again shortly.", 503); }
}
