import { trailPath } from "../public/map-data.js";
import { publicTrail } from "./trails.js";

const escape = (value) => String(value ?? "").replace(/[&<>"']/g, (c) => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" })[c]);
const titleCase = (value) => String(value ?? "").toLowerCase().replace(/_/g, " ").replace(/\b\w/g, (c) => c.toUpperCase());
const manager = (value) => value === "BLM" ? "BLM" : value && value !== "UNKNOWN" ? titleCase(value) : "Not listed";
const number = (value) => typeof value === "number" && Number.isFinite(value);
const distance = (m) => number(m) ? `${(m / 1609.344).toFixed(1)} mi` : "";
const height = (m) => number(m) ? `${Math.round(m * 3.28084).toLocaleString("en-US")} ft` : "";
const known = (value) => value === true ? "Yes" : value === false ? "No" : "Not listed; check local rules";
const date = (value) => {
  if (typeof value !== "string" || !/^\d{4}-\d{2}-\d{2}/.test(value)) return "";
  const parsed = Date.parse(value);
  return Number.isNaN(parsed) ? "" : new Intl.DateTimeFormat("en-US", { dateStyle: "medium", timeZone: "UTC" }).format(parsed);
};

export function trailRoute(path) {
  const match = /^\/trails\/([A-Za-z]{2})\/([rwuk]\d{1,20})(?:-([a-z0-9-]+))?\/?$/.exec(path);
  return match ? { state: match[1].toUpperCase(), id: match[2], slug: match[3] || "" } : null;
}

function facts(trail) {
  const fields = [
    ["Distance", distance(trail.length)], ["Elevation gain", height(trail.ascent)], ["Descent", height(trail.descent)],
    ["Difficulty", titleCase(trail.difficulty)], ["Route type", trail.shape === "LOOP" ? "Loop" : trail.shape === "POINT_TO_POINT" ? "Point-to-point / out-and-back" : ""],
    ["Land manager", manager(trail.manager)],
    ["Dogs", known(trail.dogs)], ["Permit", known(trail.permit)],
    ["Agency verification", trail.verified ? "Matches USGS National Digital Trails data" : "Not verified against USGS National Digital Trails data"],
    ["Data updated", date(trail.updated)],
  ];
  return fields.filter(([, value]) => value).map(([label, value]) => `<div><dt>${escape(label)}</dt><dd>${escape(value)}</dd></div>`).join("");
}

function shell(html, trail, state, status) {
  const name = trail?.name || (status === 404 ? "Trail not found" : "Trail unavailable");
  const title = trail ? `${trail.name} · ${state} trail` : name;
  const description = trail ? `${trail.name} in ${state}. ${[distance(trail.length), height(trail.ascent) && `${height(trail.ascent)} gain`, titleCase(trail.difficulty)].filter(Boolean).join(" · ")}. Explore the trail on Ridgeline GPS.` : "This trail could not be opened. Explore the Ridgeline Outdoors map.";
  const path = trail ? trailPath(state, trail.id, trail.name) : "/map";
  const map = trail ? `/map?state=${state}&trail=${encodeURIComponent(trail.id)}&lat=${trail.start[0]}&lon=${trail.start[1]}&z=13` : "/map";
  const osm = trail ? `https://www.openstreetmap.org/${trail.id.startsWith("r") ? "relation" : "way"}/${trail.id.slice(1)}` : "";
  const directions = trail?.start ? `https://www.google.com/maps/dir/?api=1&destination=${trail.start[0]},${trail.start[1]}` : "";
  const data = trail ? JSON.stringify({ id: trail.id, name: trail.name, start: trail.start, bounds: trail.bounds, geometry: trail.geometry }) : "null";
  return html.replaceAll("{{TITLE}}", escape(title)).replaceAll("{{DESCRIPTION}}", escape(description))
    .replaceAll("{{CANONICAL}}", escape(`https://ridgelinegps.com${path}`))
    .replaceAll("{{NAME}}", escape(name)).replaceAll("{{STATE}}", escape(state))
    .replaceAll("{{FACTS}}", trail ? facts(trail) : "")
    .replaceAll("{{ABOUT}}", trail?.description ? escape(trail.description) : "No trail description is available from the published data.")
    .replaceAll("{{MAP}}", escape(map)).replaceAll("{{OSM}}", escape(osm))
    .replaceAll("{{DIRECTIONS}}", escape(directions)).replaceAll("{{DATA}}", escape(data))
    .replaceAll("{{HIDE}}", trail ? "" : "hidden")
    .replaceAll("{{STATUS}}", trail ? "" : status === 404 ? "This trail was not found. It may have changed or may not be published in this state." : "Trail data is temporarily unavailable. Try again shortly.")
    .replaceAll("{{ROBOTS}}", trail ? "index, follow" : "noindex, follow");
}

export async function trailPage(request, env, route) {
  const url = new URL(request.url);
  if (request.method !== "GET" && request.method !== "HEAD") return new Response("Method not allowed", { status: 405 });
  let trail = null, status = 200;
  try { trail = await publicTrail(env, route.state, route.id); if (!trail) status = 404; }
  catch (error) { console.error("Trail profile failed", error); status = 503; }
  if (trail) {
    const canonical = trailPath(route.state, trail.id, trail.name);
    if (url.pathname !== canonical) {
      return new Response(null, { status: 301, headers: { Location: `${canonical}${url.search}`, "Cache-Control": "public, max-age=300" } });
    }
  }
  const asset = await env.ASSETS.fetch(new Request(new URL("/trail", url), request));
  if (!asset.ok) return new Response("Trail page unavailable", { status: 503 });
  const html = shell(await asset.text(), trail, route.state, status);
  return new Response(request.method === "HEAD" ? null : html, {
    status, headers: { "Content-Type": "text/html; charset=utf-8", "Cache-Control": status === 200 ? "public, max-age=300" : "no-store" },
  });
}
