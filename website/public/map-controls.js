import { validCoordinate, viewUrl } from "./map-data.js";
import { requestPlannerLocation } from "./planner-location.js";

export function sharedMapView(search) {
  const params = new URLSearchParams(search);
  const lat = Number(params.get("lat")), lon = Number(params.get("lon"));
  if (!params.has("lat") || !params.has("lon") || !validCoordinate(lat, lon)) return null;
  const zoom = params.has("z") ? Number(params.get("z")) : 13;
  return { lat, lon, zoom: Number.isFinite(zoom) && zoom >= 2 && zoom <= 18 ? zoom : 13 };
}

export function wireMapLocation(button, getMap, status, browser = globalThis) {
  if (!button) return;
  button.addEventListener("click", () => {
    const map = getMap();
    if (!map || button.disabled) return;
    button.disabled = true;
    requestPlannerLocation(browser.navigator.geolocation, (position) => {
      map.flyTo({ center: [position.lon, position.lat], zoom: position.zoom, duration: 0 });
      status("Location centered.");
      button.disabled = false;
    }, (message) => { status(message); button.disabled = false; });
  });
}

export function wireMapShare(button, getMap, status, browser = globalThis) {
  if (!button) return;
  button.addEventListener("click", async () => {
    const map = getMap();
    if (!map) { status("Wait for the map to load."); return; }
    const center = map.getCenter(), url = viewUrl(browser.location.href, { lat: center.lat, lon: center.lng, zoom: map.getZoom() });
    try {
      await browser.navigator.clipboard.writeText(url.href);
      status("Map link copied.");
    } catch {
      browser.history.replaceState(null, "", `${url.pathname}${url.search}${url.hash}`);
      status("Couldn't copy automatically. Copy the address from your browser.");
    }
  });
}
