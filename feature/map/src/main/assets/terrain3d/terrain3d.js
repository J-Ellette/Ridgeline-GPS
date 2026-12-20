// Ridgeline GPS 3D view: MapLibre GL JS with terrain, driven by the app through window.ridgeline.
// The app calls in with evaluateJavascript; we report back through window.RidgelineBridge.
import * as maplibregl from '../maplibre-gl/maplibre-gl.mjs';

const bridge = window.RidgelineBridge;
/** Calls the named Android bridge method, ignoring failures if the app has detached. */
const send = (name, ...args) => { try { bridge?.[name]?.(...args); } catch (e) { /* the app has gone */ } };

const FLY_PITCH = 62;
const FLY_ZOOM = 15.2;
const FLY_MIN_ZOOM = 12.5;  // pinching during a flyover stays within these
const FLY_MAX_ZOOM = 17.5;
const LOOK_AHEAD_M = 250;     // the camera faces the trail this far ahead
const TURN_RATE_MS = 700;     // bearing smoothing: about this long to swing round
const MS_PER_METRE = 9;       // flyover pace at 1×
const MIN_DURATION_MS = 20000;
// No upper limit: a long-distance trail flies at the same pace as a short one (Dec 3), so it doesn't
// race past looking like a glitch. The speed menu (0.25× to 4×) is for going faster.
const PROGRESS_EVERY_MS = 200;

let map = null;
let route = null;   // { coords: [[lon, lat]], cumulative: [m], total: m }
let fly = null;     // { elapsed, duration, speed, playing, bearing, lastFrame, lastReport }
const EMPTY = { type: 'FeatureCollection', features: [] };
let routeData = EMPTY; // what the route source shows; carried into every new style
let flyZoom = FLY_ZOOM; // the flyover's zoom: the user can pinch it closer or farther, and it's kept
let dot = null;          // the flyover's position on the trail, a marker that sits on the terrain
const clampFlyZoom = z => Math.max(FLY_MIN_ZOOM, Math.min(FLY_MAX_ZOOM, z));

// --- Geometry -------------------------------------------------------------------------------

const toRad = d => d * Math.PI / 180;
const toDeg = r => r * 180 / Math.PI;

/** Returns the great-circle distance in metres between two [longitude, latitude] pairs in degrees. */
function distance([lon1, lat1], [lon2, lat2]) {
  const dLat = toRad(lat2 - lat1);
  const dLon = toRad(lon2 - lon1);
  const h = Math.sin(dLat / 2) ** 2 + Math.cos(toRad(lat1)) * Math.cos(toRad(lat2)) * Math.sin(dLon / 2) ** 2;
  return 2 * 6371008.8 * Math.asin(Math.min(1, Math.sqrt(h)));
}

/** Returns the initial heading between two [longitude, latitude] points in degrees clockwise from north. */
function bearing([lon1, lat1], [lon2, lat2]) {
  const y = Math.sin(toRad(lon2 - lon1)) * Math.cos(toRad(lat2));
  const x = Math.cos(toRad(lat1)) * Math.sin(toRad(lat2)) -
    Math.sin(toRad(lat1)) * Math.cos(toRad(lat2)) * Math.cos(toRad(lon2 - lon1));
  return (toDeg(Math.atan2(y, x)) + 360) % 360;
}

/** Pairs the original vertices with cumulative distances and total route length in metres. */
function prepareRoute(coords) {
  const cumulative = [0];
  for (let i = 1; i < coords.length; i++) cumulative.push(cumulative[i - 1] + distance(coords[i - 1], coords[i]));
  return { coords, cumulative, total: cumulative[cumulative.length - 1] };
}

/** The point [distanceM] along the route, interpolated between vertices. */
function pointAt(distanceM) {
  const { coords, cumulative, total } = route;
  const d = Math.max(0, Math.min(total, distanceM));
  let lo = 0, hi = cumulative.length - 1;
  while (hi - lo > 1) {
    const mid = (lo + hi) >> 1;
    if (cumulative[mid] <= d) lo = mid; else hi = mid;
  }
  const span = cumulative[hi] - cumulative[lo];
  const t = span > 0 ? (d - cumulative[lo]) / span : 0;
  return [coords[lo][0] + (coords[hi][0] - coords[lo][0]) * t, coords[lo][1] + (coords[hi][1] - coords[lo][1]) * t];
}

/** Shortest signed turn from bearing a to b, in degrees (-180..180]. */
const turn = (a, b) => ((b - a + 540) % 360) - 180;

/** Puts the dot at [distanceM] along the route (creating it the first time). */
function showDot(distanceM) {
  if (!map || !route) return;
  if (!dot) {
    const el = document.createElement('div');
    el.className = 'fly-dot';
    dot = new maplibregl.Marker({ element: el });
  }
  dot.setLngLat(pointAt(distanceM)).addTo(map);
}

/** Removes the flyover marker from the map and keeps it available for reuse. */
function hideDot() { dot?.remove(); }

// --- Flyover --------------------------------------------------------------------------------

/** Returns the centre and look-ahead heading at a route distance in metres, retaining the last heading near the end. */
function cameraAt(distanceM) {
  const center = pointAt(distanceM);
  const ahead = pointAt(Math.min(route.total, distanceM + LOOK_AHEAD_M));
  // At the very end there's nothing ahead: keep the last heading.
  const heading = distance(center, ahead) > 1 ? bearing(center, ahead) : fly.bearing;
  return { center, heading };
}

/** Uses the animation timestamp in milliseconds to advance the camera and marker and report progress or completion to Android. */
function frame(now) {
  if (!fly || !fly.playing) return;
  const dt = fly.lastFrame == null ? 0 : now - fly.lastFrame;
  fly.lastFrame = now;
  fly.elapsed = Math.min(fly.duration, fly.elapsed + dt * fly.speed);
  const progress = fly.duration > 0 ? fly.elapsed / fly.duration : 1;
  const { center, heading } = cameraAt(progress * route.total);
  fly.bearing = (fly.bearing + turn(fly.bearing, heading) * Math.min(1, (dt * fly.speed) / TURN_RATE_MS) + 360) % 360;
  map.jumpTo({ center, bearing: fly.bearing, pitch: FLY_PITCH, zoom: flyZoom });
  showDot(progress * route.total);

  if (progress >= 1) {
    fly.playing = false;
    send('onFlyover', 1, false);
    send('onFlyoverFinished');
    return;
  }
  if (now - (fly.lastReport ?? 0) >= PROGRESS_EVERY_MS) {
    fly.lastReport = now;
    send('onFlyover', progress, true);
  }
  requestAnimationFrame(frame);
}

/** Starts or resumes playback, resetting the frame clock so paused time does not advance the flyover. */
function startFrames() {
  fly.playing = true;
  fly.lastFrame = null;
  send('onFlyover', fly.elapsed / fly.duration, true);
  requestAnimationFrame(frame);
}

// --- API for the app ------------------------------------------------------------------------

window.ridgeline = {
  /** Creates the map. camera: { lat, lon, zoom, bearing, pitch }. */
  init(styleJson, camera) {
    map = new maplibregl.Map({
      container: 'map',
      style: JSON.parse(styleJson),
      center: [camera.lon, camera.lat],
      zoom: camera.zoom,
      bearing: camera.bearing ?? 0,
      pitch: camera.pitch ?? 60,
      maxPitch: 80,
      attributionControl: false,
      maxTileCacheZoomLevels: 6,
    });
    map.on('load', () => send('onMapLoaded'));
    map.on('error', e => send('onError', String(e?.error?.message ?? e?.error ?? 'map error')));
    // Dragging with one finger takes the camera back from the flyover. Pinching doesn't: it moves
    // the flyover closer to the ground or farther away, and the flyover keeps going.
    map.on('dragstart', e => {
      const fingers = e.originalEvent?.touches?.length ?? 1;
      if (fly?.playing && fingers < 2) window.ridgeline.pause();
    });
    map.on('zoom', e => { if (fly?.playing && e.originalEvent) flyZoom = clampFlyZoom(map.getZoom()); });
  },

  /** Swaps layers without reloading: MapLibre diffs the new style against the old. */
  setStyle(styleJson) {
    const style = JSON.parse(styleJson);
    // The app's style comes with an empty route source; keep the route on screen.
    if (style.sources?.route) style.sources.route.data = routeData;
    map?.setStyle(style, { diff: true });
  },

  /** Shows a route and frames it, tilted, from its start. coords: [[lon, lat], ...]. */
  setRoute(coordsJson) {
    route = prepareRoute(JSON.parse(coordsJson));
    fly = null;
    routeData = { type: 'Feature', properties: {}, geometry: { type: 'LineString', coordinates: route.coords } };
    /** Writes the latest route data to the map source, even if the route changed while the style loaded. */
    const apply = () => map.getSource('route')?.setData(routeData);
    if (map.isStyleLoaded()) apply(); else map.once('load', apply);
    const bounds = route.coords.reduce((b, c) => b.extend(c), new maplibregl.LngLatBounds(route.coords[0], route.coords[0]));
    const start = bearing(route.coords[0], pointAt(Math.min(route.total, LOOK_AHEAD_M)));
    map.fitBounds(bounds, { padding: 80, pitch: 55, bearing: start, duration: 1200, maxZoom: 15 });
    showDot(0);
    send('onFlyover', 0, false);
  },

  clearRoute() {
    this.pause();
    route = null;
    fly = null;
    routeData = EMPTY;
    map?.getSource('route')?.setData(routeData);
    hideDot();
  },

  /** Plays the flyover from where it stopped (or the start), at speed × normal pace. */
  play(speed) {
    if (!route) return;
    if (!fly || fly.elapsed >= fly.duration) {
      const heading = bearing(route.coords[0], pointAt(Math.min(route.total, LOOK_AHEAD_M)));
      fly = {
        elapsed: 0,
        duration: Math.max(MIN_DURATION_MS, route.total * MS_PER_METRE),
        speed,
        playing: false,
        bearing: heading,
      };
      showDot(0);
      // Swoop down to the start before setting off.
      map.easeTo({ center: route.coords[0], zoom: flyZoom, pitch: FLY_PITCH, bearing: heading, duration: 1500 });
      map.once('moveend', () => { if (fly && !fly.playing) startFrames(); });
      return;
    }
    fly.speed = speed;
    // Zoomed in or out while paused: carry on at that distance from the ground.
    flyZoom = clampFlyZoom(map.getZoom());
    startFrames();
  },

  pause() {
    if (fly?.playing) {
      fly.playing = false;
      send('onFlyover', fly.elapsed / fly.duration, false);
    }
  },

  setSpeed(speed) { if (fly) fly.speed = speed; },
};

send('onReady');
