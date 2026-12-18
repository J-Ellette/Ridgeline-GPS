export const US = { lat: 39, lon: -98, zoom: 3.5 };
export const DESTINATIONS = [
  { name: "Rocky Mountain National Park", region: "Colorado", lat: 40.34, lon: -105.68, zoom: 10 },
  { name: "Yosemite National Park", region: "California", lat: 37.75, lon: -119.59, zoom: 10 },
  { name: "Turkey Mountain", region: "Tulsa, Oklahoma", lat: 36.06, lon: -96.00, zoom: 13 },
  { name: "Great Smoky Mountains", region: "Tennessee / North Carolina", lat: 35.61, lon: -83.49, zoom: 10 },
  { name: "Zion National Park", region: "Utah", lat: 37.30, lon: -113.02, zoom: 11 },
  { name: "Acadia National Park", region: "Maine", lat: 44.32, lon: -68.27, zoom: 11 },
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
