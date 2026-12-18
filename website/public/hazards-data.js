export const HAZARD_RADIUS = 50;
export const MAX_HAZARD_RADIUS = 150;
export const ROUTE_SAMPLES = 8;
const RAD = Math.PI / 180;

export function hazardDistance(a, b) {
  const h = Math.sin((b[0] - a[0]) * RAD / 2) ** 2 + Math.cos(a[0] * RAD) * Math.cos(b[0] * RAD) * Math.sin((b[1] - a[1]) * RAD / 2) ** 2;
  return 6371.0088 * 2 * Math.asin(Math.min(1, Math.sqrt(h)));
}

function segmentDistance(p, a, b) {
  const scale = Math.cos(p[0] * RAD), x = (p[1] - a[1]) * scale, y = p[0] - a[0];
  const dx = (b[1] - a[1]) * scale, dy = b[0] - a[0], d = dx * dx + dy * dy;
  const t = d ? Math.max(0, Math.min(1, (x * dx + y * dy) / d)) : 0;
  return hazardDistance(p, [a[0] + t * dy, a[1] + t * (b[1] - a[1])]);
}

export function distanceToRoute(point, route) {
  if (!route.length) return Infinity;
  let best = hazardDistance(point, route[0]);
  for (let i = 1; i < route.length; i++) best = Math.min(best, segmentDistance(point, route[i - 1], route[i]));
  return best;
}

function inside(point, ring) {
  let yes = false;
  for (let i = 0, j = ring.length - 1; i < ring.length; j = i++) {
    const [xi, yi] = ring[i], [xj, yj] = ring[j];
    if ((yi > point[0]) !== (yj > point[0]) && point[1] < (xj - xi) * (point[0] - yi) / (yj - yi) + xi) yes = !yes;
  }
  return yes;
}

const crosses = (a, b, c, d) => {
  const side = (p, q, r) => (q[0] - p[0]) * (r[1] - p[1]) - (q[1] - p[1]) * (r[0] - p[0]);
  return side(a, b, c) * side(a, b, d) < 0 && side(c, d, a) * side(c, d, b) < 0;
};

export function routeGeometry(geometry, route) {
  if (!geometry || !route.length) return { intersects: false, distance: Infinity };
  const polygons = geometry.type === "Polygon" ? [geometry.coordinates] : geometry.type === "MultiPolygon" ? geometry.coordinates : [];
  let best = Infinity;
  for (const polygon of polygons) {
    const rings = polygon.filter((ring) => ring.length >= 3);
    if (!rings.length) continue;
    const outer = rings[0], holes = rings.slice(1);
    const contained = (point) => inside(point, outer) && !holes.some((hole) => inside(point, hole));
    if (route.some(contained)) return { intersects: true, distance: 0 };
    for (const ring of rings) for (let i = 1; i < ring.length; i++) {
      const a = [ring[i - 1][1], ring[i - 1][0]], b = [ring[i][1], ring[i][0]];
      for (const p of route) best = Math.min(best, segmentDistance(p, a, b));
      for (let j = 1; j < route.length; j++) {
        if (crosses(a, b, route[j - 1], route[j])) return { intersects: true, distance: 0 };
        best = Math.min(best, segmentDistance(a, route[j - 1], route[j]));
      }
    }
  }
  return { intersects: false, distance: best };
}

export function routeSamples(points, max = ROUTE_SAMPLES) {
  if (points.length < 2) return { points: [], partial: false };
  const route = points.map((p) => [p.lat, p.lon]);
  const lengths = route.slice(1).map((p, i) => hazardDistance(route[i], p));
  const total = lengths.reduce((a, b) => a + b, 0);
  if (!total) return { points: [], partial: false };
  const count = Math.min(max - 1, Math.max(1, Math.ceil(total / 48.28))), step = total / count, samples = new Map();
  let segment = 0, start = 0;
  for (let i = 0; i <= count; i++) {
    const target = i === count ? total : i * step;
    while (segment < lengths.length - 1 && start + lengths[segment] < target) { start += lengths[segment]; segment++; }
    const t = lengths[segment] ? Math.max(0, Math.min(1, (target - start) / lengths[segment])) : 0;
    const a = route[segment], b = route[segment + 1];
    const lat = Math.round((a[0] + (b[0] - a[0]) * t) * 2) / 2, lon = Math.round((a[1] + (b[1] - a[1]) * t) * 2) / 2;
    samples.set(`${lat},${lon}`, { lat, lon });
  }
  return { points: [...samples.values()], partial: step > 65 };
}

export function routeAdvisories(hazards, points) {
  const route = points.map((p) => [p.lat, p.lon]);
  return hazards.flatMap((h) => {
    if (h.kind === "fire" && h.point) {
      const distance = distanceToRoute([h.point[1], h.point[0]], route);
      return distance <= 24.14 ? [{ ...h, relation: "near", distance }] : [];
    }
    if (h.kind !== "nws") return [];
    const match = routeGeometry(h.geometry, route);
    if (match.intersects) return [{ ...h, relation: "route", distance: 0 }];
    if (!h.geometry) return [{ ...h, relation: "area", distance: null }];
    return match.distance <= 24.14 ? [{ ...h, relation: "near", distance: match.distance }] : [];
  }).sort((a, b) => (a.distance ?? Infinity) - (b.distance ?? Infinity) || a.name.localeCompare(b.name));
}

export function hazardCategory(event) {
  const text = String(event || "").toLowerCase();
  if (/flood|flash flood|river/.test(text)) return "flood";
  if (/fire|smoke|red flag/.test(text)) return "fire";
  if (/storm|tornado|wind|hail|thunder|hurricane|winter|snow|ice|heat|cold|freeze|weather/.test(text)) return "weather";
  return "other";
}
