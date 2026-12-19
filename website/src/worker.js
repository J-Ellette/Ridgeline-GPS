// ridgelinegps.com (Sessions W1, W4 and W5): www. redirects to the apex; the account page's map tiles and the member's
// own photos, and the community board's pictures, come from the share Worker (the SHARE binding), so the pages talk to
// one address; /community/..., /messages/... and /u/<id> are all the board's one page; the rest is files.

import { ACCOUNT_CSP, MAP_CSP, PLANNER_CSP } from "./policy.js";
import { preview, validate } from "./guardian-push.js";
import { guardianApi, poll } from "./guardian.js";
import { trailsApi } from "./trails.js";
import { trailPage, trailRoute } from "./trail-page.js";
import { terrainTile } from "./terrain.js";
import { guideApi, guidePage, guideSitemap } from "./guides.js";
import { generateRoute } from "./route-generation.js";
import { hazardsApi } from "./hazards.js";

const SHARED = /^\/(tiles\/[^/]+\/\d+\/\d+\/\d+\.mvt|api\/map|api\/(board\/)?photos\/[0-9a-f-]{36}|api\/members\/[0-9a-f]{12}\/picture)$/;
const BOARD = /^\/(community(\/(\d{1,15}|new|reports|stop))?|messages(\/(new|[0-9a-f-]{36}))?|u\/[0-9a-f]{12})\/?$/;

export default {
  async scheduled(event, env) {
    const db = env.GUARDIAN_DB;
    if (!db) return;
    const { rejected } = await poll(db, event.scheduledTime);
    // A rejected record might be a cancellation. Wait for another complete poll.
    if (rejected) return;
    // Failed or partial fetches throw before the push stage.
    await preview(db, Date.now());
    await validate(db, env);
  },
  async fetch(request, env) {
    const url = new URL(request.url);
    if (url.hostname.startsWith("www.")) {
      url.hostname = url.hostname.slice(4);
      return Response.redirect(url.toString(), 301);
    }
    if (SHARED.test(url.pathname)) {
      const sending = request.method === "PUT" && url.pathname.startsWith("/api/board/photos/");
      if (request.method !== "GET" && request.method !== "HEAD" && !sending) return new Response("Not found", { status: 404 });
      return env.SHARE.fetch(request);
    }
    if (url.pathname === "/api/routes/generate") return generateRoute(request, env);
    if (url.pathname === "/api/guardian") return guardianApi(request, env);
    if (url.pathname === "/api/hazards") return hazardsApi(request);
    if (url.pathname === "/sitemap.xml") return guideSitemap(env);
    if (url.pathname.startsWith("/api/guides/")) return guideApi(request, env);
    if (/^\/api\/trails(?:\/|$)/.test(url.pathname)) return trailsApi(request, env);
    if (/^\/(?:guide(?:\.html)?|guides\.html)\/?$/.test(url.pathname)) return new Response("Not found", { status: 404 });
    if (/^\/(?:guides(?:\/long-trails(?:\/[a-z0-9-]+)?)?|historical(?:\/[a-z0-9-]+)?)\/?$/.test(url.pathname)) {
      const page = await guidePage(request, env);
      const headers = new Headers(page.headers);
      headers.set("Content-Security-Policy", PLANNER_CSP);
      if (/^\/(?:guides\/long-trails|historical)\/[^/]+\/?$/.test(url.pathname)) headers.set("Permissions-Policy", "camera=(), microphone=(), geolocation=(self)");
      return new Response(page.body, { status: page.status, headers });
    }
    if (url.pathname.startsWith("/api/terrain/")) {
      try { return await terrainTile(request); }
      catch (error) { console.error("Terrain tile failed", error); return new Response("Terrain tiles are unavailable", { status: 502, headers: { "Cache-Control": "no-store" } }); }
    }
    if (/^\/trail(?:\.html)?\/?$/.test(url.pathname)) return new Response("Not found", { status: 404 });
    if (url.pathname.startsWith("/trails/")) {
      const route = trailRoute(url.pathname);
      if (!route) return new Response("Trail not found", { status: 404 });
      const page = await trailPage(request, env, route);
      const headers = new Headers(page.headers);
      headers.set("Content-Security-Policy", MAP_CSP);
      headers.set("Permissions-Policy", "camera=(), microphone=(), geolocation=(self)");
      return new Response(page.body, { status: page.status, headers });
    }
    const admin = /^\/admin\/guardian\/?$/.test(url.pathname);
    const board = BOARD.test(url.pathname);
    const map = /^\/map\/?$/.test(url.pathname);
    const plan = /^\/plan\/?$/.test(url.pathname);
    const guardian = /^\/guardian(?:\/map)?\/?$/.test(url.pathname);
    if (guardian && url.pathname !== "/guardian") return new Response(null, { status: 301, headers: { Location: `/guardian${url.search}` } });
    const home = url.pathname === "/" || url.pathname === "/index.html";
    // The asset layer's HTML handling resolves /map to map.html itself; asking it for /map.html
    // produces a canonical redirect back to /map and would loop through this Worker.
    const asset = admin ? "/guardian-admin" : board ? "/community" : map ? "/map" : plan ? "/plan" : guardian ? "/guardian" : null;
    const response = await env.ASSETS.fetch(asset ? new Request(new URL(asset, url), request) : request);
    if (map || plan || guardian || home) {
      const headers = new Headers(response.headers);
      headers.set("Content-Security-Policy", plan ? PLANNER_CSP : MAP_CSP);
      if (map || plan || guardian) headers.set("Permissions-Policy", "camera=(), microphone=(), geolocation=(self)");
      if (plan) { headers.set("Referrer-Policy", "no-referrer"); headers.set("Cache-Control", "no-cache"); }
      return new Response(response.body, { status: response.status, headers });
    }
    if (url.pathname !== "/account" && !board && !admin) return response;
    const headers = new Headers(response.headers);
    headers.set("Content-Security-Policy", ACCOUNT_CSP);
    // Google sends the member back to the account page with a one-time code in the address, and the link in an email
    // that stops more of them has one too: neither leaves in a Referer.
    headers.set("Referrer-Policy", "no-referrer");
    headers.set("Cache-Control", "no-cache");
    // Search engines may list the board and its posts, not members' profiles, messages or the pages with nothing to read.
    if (admin || board && !/^\/community(\/\d+)?\/?$/.test(url.pathname)) headers.set("X-Robots-Tag", "noindex");
    return new Response(response.body, { status: response.status, headers });
  },
};
