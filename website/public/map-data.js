export const US = { lat: 39, lon: -98, zoom: 3.5 };
export const DESTINATIONS = [
  { name: "Rocky Mountain National Park", region: "Colorado", state: "CO", lat: 40.34, lon: -105.68, zoom: 10 },
  { name: "Yosemite National Park", region: "California", state: "CA", lat: 37.75, lon: -119.59, zoom: 10 },
  { name: "Turkey Mountain", region: "Tulsa, Oklahoma", state: "OK", lat: 36.06, lon: -96.00, zoom: 13 },
  { name: "Great Smoky Mountains", region: "Tennessee / North Carolina", state: "TN", lat: 35.61, lon: -83.49, zoom: 10 },
  { name: "Zion National Park", region: "Utah", state: "UT", lat: 37.30, lon: -113.02, zoom: 11 },
  { name: "Acadia National Park", region: "Maine", state: "ME", lat: 44.32, lon: -68.27, zoom: 11 },
];

export function validCoordinate(lat, lon) {
  return Number.isFinite(lat) && Number.isFinite(lon) && lat >= -85 && lat <= 85 && lon >= -180 && lon <= 180;
}

export function parseCoordinates(text) {
  const parts = text.trim().split(/\s*[,;]\s*|\s+/);
  if (parts.length !== 2 || parts.some((v) => !/^[+-]?(?:\d+\.?\d*|\.\d+)$/.test(v))) return null;
  const [lat, lon] = parts.map(Number);
  return validCoordinate(lat, lon) ? { lat, lon, zoom: 13 } : null;
}

export function findDestination(text) {
  const query = text.trim().toLowerCase();
  if (!query) return null;
  return DESTINATIONS.find((d) => `${d.name} ${d.region}`.toLowerCase().includes(query)) ?? null;
}

export function readView(search) {
  const p = new URLSearchParams(search);
  const lat = p.has("lat") ? Number(p.get("lat")) : NaN;
  const lon = p.has("lon") ? Number(p.get("lon")) : NaN;
  const zoom = p.has("z") ? Number(p.get("z")) : US.zoom;
  return validCoordinate(lat, lon) && Number.isFinite(zoom) && zoom >= 2 && zoom <= 18 ? { lat, lon, zoom } : US;
}

export function viewUrl(url, view) {
  const next = new URL(url);
  if (validCoordinate(view.lat, view.lon) && Number.isFinite(view.zoom)) {
    next.searchParams.set("lat", view.lat.toFixed(5));
    next.searchParams.set("lon", view.lon.toFixed(5));
    next.searchParams.set("z", Math.max(2, Math.min(18, view.zoom)).toFixed(2));
  }
  return next;
}

export function formatCoordinates(lat, lon) {
  return `${Math.abs(lat).toFixed(4)}° ${lat < 0 ? "S" : "N"}, ${Math.abs(lon).toFixed(4)}° ${lon < 0 ? "W" : "E"}`;
}

export function trailStateAt(states, lat, lon) {
  if (!validCoordinate(lat, lon)) return "";
  const d = (s) => ((s.bounds[0] + s.bounds[2]) / 2 - lat) ** 2 + ((s.bounds[1] + s.bounds[3]) / 2 - lon) ** 2;
  return states.filter((s) => s.bounds[0] <= lat && lat <= s.bounds[2] && s.bounds[1] <= lon && lon <= s.bounds[3]).sort((a, b) => d(a) - d(b))[0]?.code ?? "";
}

export function trailStats(trail) {
  const text = [];
  if (typeof trail.length === "number") text.push(`${(trail.length / 1609.344).toFixed(1)} mi`);
  if (typeof trail.ascent === "number") text.push(`${Math.round(trail.ascent * 3.28084).toLocaleString("en-US")} ft gain`);
  if (trail.difficulty) text.push(trail.difficulty.toLowerCase().replace(/^./, (c) => c.toUpperCase()));
  if (trail.shape === "LOOP") text.push("Loop");
  return text.join(" · ");
}

export function trailSlug(name) {
  return String(name).normalize("NFD").replace(/\p{Diacritic}/gu, "").toLowerCase().replace(/[^a-z0-9]+/g, "-").replace(/^-|-$/g, "").slice(0, 80).replace(/-$/g, "");
}

export function trailPath(state, id, name) {
  const slug = trailSlug(name);
  return `/trails/${state}/${id}${slug ? `-${slug}` : ""}`;
}

export function trailFilters(form) {
  const values = {};
  for (const name of ["difficulty", "shape", "maxDistance", "maxGain"]) if (form.get(name)) values[name] = form.get(name);
  return values;
}
