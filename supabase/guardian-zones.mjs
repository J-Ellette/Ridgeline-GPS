import { polygonBounds } from "../website/public/guardian-review.js";

// Resolve only typed links supplied by NWS. A bare Z code cannot tell us
// whether the publisher intended a fire or a forecast zone.
const official = /^https:\/\/api\.weather\.gov\/zones\/(county|forecast|fire|public|marine|coastal|offshore|land)\/([A-Z]{2}[CZ]\d{3})$/;

export function createZoneResolver(get = fetch, clock = Date.now) {
  const cache = new Map();
  async function load(url, code) {
    const hit = cache.get(url);
    if (hit?.until > clock()) return hit.geometry;
    cache.delete(url);
    try {
      const response = await get(url, {
        redirect:"error", signal:AbortSignal.timeout(5000),
        headers:{"User-Agent":"RidgelineGuardian (https://ridgelinegps.com)", Accept:"application/geo+json"},
      });
      if (!response.ok) return;
      const feature = await response.json();
      if (feature?.type !== "Feature" || feature.properties?.id !== code ||
          !polygonBounds(feature.geometry)) return;
      if (cache.size >= 128) cache.delete(cache.keys().next().value);
      cache.set(url, {geometry:feature.geometry, until:clock()+300000});
      return feature.geometry;
    } catch {
      // A failed zone stays missing for this pass and can retry on the next.
    }
  }

  return async references => {
    const urls = new Map(), result = new Map();
    for (const url of Array.isArray(references) ? references : []) {
      const match = typeof url === "string" && official.exec(url);
      if (!match) continue;
      const [, type, code] = match;
      if ((type === "county") !== (code[2] === "C")) continue;
      urls.set(code, urls.has(code) && urls.get(code) !== url ? null : url);
    }
    const entries = [...urls].filter(([,url]) => url);
    for (let i = 0; i < entries.length; i += 4) {
      await Promise.all(entries.slice(i,i+4).map(async ([code,url]) => {
        const geometry = await load(url, code);
        if (geometry) result.set(code, geometry);
      }));
    }
    return result;
  };
}
