const TILE = /^\/api\/terrain\/(\d{1,2})\/(\d{1,8})\/(\d{1,8})\.webp$/;
const HOST = "https://tiles.mapterhorn.com";

export async function terrainTile(request, get = fetch) {
  if (request.method !== "GET" && request.method !== "HEAD") return new Response("Method not allowed", { status: 405 });
  const match = TILE.exec(new URL(request.url).pathname);
  if (!match) return new Response("Not found", { status: 404 });
  const [z, x, y] = match.slice(1).map(Number);
  if (z > 15 || x >= 2 ** z || y >= 2 ** z) return new Response("Not found", { status: 404 });
  const response = await get(`${HOST}/${z}/${x}/${y}.webp`, { signal: AbortSignal.timeout(10000) });
  if (response.status === 204 || response.status === 404) return new Response(null, { status: 204, headers: { "Cache-Control": "public, max-age=300" } });
  if (!response.ok) return new Response("Terrain tiles are unavailable", { status: 502, headers: { "Cache-Control": "no-store" } });
  return new Response(request.method === "HEAD" ? null : response.body, { headers: {
    "Content-Type": "image/webp", "Cache-Control": "public, max-age=604800", "X-Content-Type-Options": "nosniff",
  } });
}
