// ridgelinegps.com (Sessions W1, W4 and W5): www. redirects to the apex; the account page's map tiles and the member's
// own photos, and the community board's pictures, come from the share Worker (the SHARE binding), so the pages talk to
// one address; /community/..., /messages/... and /u/<id> are all the board's one page; the rest is files.

import { preview, validate } from "./guardian-push.js";
import { guardianApi, poll } from "./guardian.js";

const SHARED = /^\/(tiles\/[^/]+\/\d+\/\d+\/\d+\.mvt|api\/map|api\/(board\/)?photos\/[0-9a-f-]{36}|api\/members\/[0-9a-f]{12}\/picture)$/;
const BOARD = /^\/(community(\/(\d{1,15}|new|reports|stop))?|messages(\/(new|[0-9a-f-]{36}))?|u\/[0-9a-f]{12})\/?$/;
const SUPABASE = "https://qnvpwiercwyguxycrchz.supabase.co";

// The account page and the community board talk to Supabase and draw maps and photos; no other page may.
export const ACCOUNT_CSP = [
  "default-src 'none'", "script-src 'self'", "worker-src 'self' blob:", "style-src 'self' 'unsafe-inline'", "img-src 'self' data: blob:",
  `connect-src 'self' ${SUPABASE}`, "base-uri 'none'", "form-action 'none'", "frame-ancestors 'none'",
].join("; ");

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
    if (url.pathname === "/api/guardian") return guardianApi(request, env);
    const admin = /^\/admin\/guardian\/?$/.test(url.pathname);
    const board = BOARD.test(url.pathname);
    const response = await env.ASSETS.fetch((board || admin) ? new Request(new URL(admin ? "/guardian-admin" : "/community", url), request) : request);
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
