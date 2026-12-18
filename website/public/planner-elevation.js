import { distance } from "./planner-data.js";

export const ELEVATION_SPACING = 25;
export const MAX_SAMPLES = 2000;
export const MAX_TILES = 64;
export const CLIMB_THRESHOLD = 3;

export function profilePositions(points, spacing = ELEVATION_SPACING, max = MAX_SAMPLES) {
  if (!Array.isArray(points) || points.length < 2) return [];
  const lengths = points.slice(1).map((p, i) => distance([points[i], p]));
  const total = lengths.reduce((a, b) => a + b, 0);
  if (!total) return [];
  const count = Math.min(max - 1, Math.max(1, Math.ceil(total / spacing))), step = total / count, result = [];
  let segment = 0, start = 0;
  for (let i = 0; i <= count; i++) {
    const target = i === count ? total : i * step;
    while (segment < lengths.length - 1 && start + lengths[segment] < target) { start += lengths[segment]; segment++; }
    const a = points[segment], b = points[segment + 1], t = lengths[segment] ? Math.max(0, Math.min(1, (target - start) / lengths[segment])) : 0;
    result.push({ at: target, lat: a.lat + (b.lat - a.lat) * t, lon: a.lon + (b.lon - a.lon) * t });
  }
  return result;
}

export function elevationZoom(length) {
  return length <= 100000 ? 13 : length <= 400000 ? 12 : Math.max(9, 11 - Math.floor(length / 1e6));
}

export function terrainPixel(lat, lon, zoom) {
  const size = 512 * 2 ** zoom, bounded = Math.max(-85.05112878, Math.min(85.05112878, lat)) * Math.PI / 180;
  return { x: (lon + 180) / 360 * size, y: (1 - Math.log(Math.tan(bounded) + 1 / Math.cos(bounded)) / Math.PI) / 2 * size };
}

export function terrainTile(lat, lon, z) {
  const p = terrainPixel(lat, lon, z), n = 2 ** z;
  return { z, x: ((Math.floor(p.x / 512) % n) + n) % n, y: Math.max(0, Math.min(n - 1, Math.floor(p.y / 512))) };
}

export function decodeTerrain(rgba, width = 512) {
  if (!Number.isInteger(width) || width < 2 || width % 2 || rgba.length !== width * width * 4) throw new Error("Invalid terrain tile size.");
  const size = width / 2, grid = new Float32Array(size * size);
  for (let y = 0; y < size; y++) for (let x = 0; x < size; x++) {
    let total = 0, count = 0;
    for (let dy = 0; dy < 2; dy++) for (let dx = 0; dx < 2; dx++) {
      const i = ((y * 2 + dy) * width + x * 2 + dx) * 4;
      if (!rgba[i + 3]) continue;
      total += rgba[i] * 256 + rgba[i + 1] + rgba[i + 2] / 256 - 32768; count++;
    }
    grid[y * size + x] = count ? total / count : NaN;
  }
  return { size, grid };
}

export function sampleElevation(tile, lat, lon) {
  if (!tile) return null;
  const p = terrainPixel(lat, lon, tile.z), size = tile.size;
  if (size === 1) return Number.isFinite(tile.grid[0]) ? tile.grid[0] : null;
  let tileX = p.x / 512 - tile.x;
  if (tileX > 2 ** tile.z / 2) tileX -= 2 ** tile.z;
  if (tileX < -(2 ** tile.z) / 2) tileX += 2 ** tile.z;
  const x = Math.max(0, Math.min(size - 1, tileX * size - 0.5));
  const y = Math.max(0, Math.min(size - 1, (p.y / 512 - tile.y) * size - 0.5));
  const x0 = Math.min(size - 2, Math.floor(x)), y0 = Math.min(size - 2, Math.floor(y)), dx = x - x0, dy = y - y0;
  const at = (a, b) => tile.grid[b * size + a];
  const values = [at(x0, y0), at(x0 + 1, y0), at(x0, y0 + 1), at(x0 + 1, y0 + 1)];
  if (values.some((v) => !Number.isFinite(v))) return null;
  return (values[0] * (1 - dx) + values[1] * dx) * (1 - dy) + (values[2] * (1 - dx) + values[3] * dx) * dy;
}

export function elevationStats(points) {
  let ascent = 0, descent = 0, reference = points[0]?.ele;
  const heights = points.map((p) => p.ele);
  for (const ele of heights) {
    if (ele - reference >= CLIMB_THRESHOLD) { ascent += ele - reference; reference = ele; }
    else if (reference - ele >= CLIMB_THRESHOLD) { descent += reference - ele; reference = ele; }
  }
  return { ascent, descent, min: heights.length ? Math.min(...heights) : null, max: heights.length ? Math.max(...heights) : null };
}

export function elevationChart(points) {
  if (points.length < 2) return null;
  const first = points[0].at, last = points.at(-1).at, { min, max } = elevationStats(points);
  if (last === first) return null;
  const low = min === max ? min - 5 : min, high = min === max ? max + 5 : max;
  const x = (at) => 8 + (at - first) / (last - first) * 264;
  const y = (ele) => 86 - (ele - low) / (high - low) * 72;
  const coords = points.map((p) => `${x(p.at).toFixed(1)},${y(p.ele).toFixed(1)}`);
  const line = `M${coords.join(" L")}`;
  return { line, area: `${line} L${x(last).toFixed(1)},92 L${x(first).toFixed(1)},92 Z`, min, max, x, y };
}

const key = (tile) => `${tile.z}/${tile.x}/${tile.y}`;

export class ElevationSampler {
  constructor(load) { this.load = load; this.cache = new Map(); }

  get(tile) {
    const id = key(tile);
    if (this.cache.has(id)) return this.cache.get(id);
    const promise = this.load(tile).then((result) => result ? { ...tile, ...result } : null).catch((e) => { this.cache.delete(id); throw e; });
    if (this.cache.size >= MAX_TILES) this.cache.delete(this.cache.keys().next().value);
    this.cache.set(id, promise);
    return promise;
  }

  async profile(points, signal) {
    const positions = profilePositions(points);
    if (positions.length < 2) return null;
    const z = elevationZoom(positions.at(-1).at);
    const primary = new Map(positions.map((p) => { const t = terrainTile(p.lat, p.lon, z); return [key(t), t]; }));
    if (primary.size > MAX_TILES) throw new Error("Elevation is limited to 64 terrain tiles per route. Try a shorter route.");
    const requested = new Set(primary.keys());
    const all = [...primary.values()];
    for (let start = 0; start < all.length; start += 4) {
      if (signal?.aborted) throw new Error("Elevation request was cancelled.");
      await Promise.all(all.slice(start, start + 4).map((t) => this.get(t)));
    }
    const samples = [], missing = [];
    for (const p of positions) {
      if (signal?.aborted) throw new Error("Elevation request was cancelled.");
      let ele = null;
      for (let level = z; level >= Math.max(0, z - 3); level--) {
        const t = terrainTile(p.lat, p.lon, level), id = key(t);
        if (!requested.has(id)) {
          if (requested.size >= MAX_TILES) break;
          requested.add(id);
        }
        const tile = await this.get(t);
        ele = sampleElevation(tile, p.lat, p.lon);
        if (ele !== null) break;
      }
      if (ele === null) missing.push(p); else samples.push({ ...p, ele });
    }
    if (samples.length < 2 || missing.length > positions.length * 0.1) throw new Error("Elevation is unavailable for too much of this route.");
    return { points: samples, missing: missing.length, spacing: positions[1].at - positions[0].at, ...elevationStats(samples) };
  }
}

export async function browserTerrain(tile) {
  const response = await fetch(`/api/terrain/${tile.z}/${tile.x}/${tile.y}.webp`, { signal: AbortSignal.timeout(10000) });
  if (response.status === 204 || response.status === 404) return null;
  if (!response.ok) throw new Error("Elevation tiles couldn't load. Try again.");
  const bitmap = await createImageBitmap(await response.blob());
  try {
    const canvas = document.createElement("canvas"); canvas.width = bitmap.width; canvas.height = bitmap.height;
    const context = canvas.getContext("2d", { willReadFrequently: true });
    if (!context) throw new Error("This browser can't read elevation tiles.");
    context.drawImage(bitmap, 0, 0);
    return decodeTerrain(context.getImageData(0, 0, bitmap.width, bitmap.height).data, bitmap.width);
  } finally { bitmap.close(); }
}
