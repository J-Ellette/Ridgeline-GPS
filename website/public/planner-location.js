import { validCoordinate } from "./map-data.js";

export function requestPlannerLocation(geolocation, found, status) {
  if (!geolocation) {
    status("This browser doesn't provide location. Move the map to choose a search center.");
    return;
  }
  status("Finding your location…");
  try {
    geolocation.getCurrentPosition((position) => {
      const lat = position?.coords?.latitude, lon = position?.coords?.longitude;
      if (!validCoordinate(lat, lon)) {
        status("Your location couldn't be found. Move the map to choose a search center.");
        return;
      }
      found({ lat, lon, zoom: 13 });
    }, (error) => {
      status(error?.code === 1 ? "Location permission was denied. Move the map to choose a search center." :
        "Your location couldn't be found. Move the map to choose a search center.");
    }, { timeout: 10000, maximumAge: 60000 });
  } catch {
    status("Your location couldn't be found. Move the map to choose a search center.");
  }
}
