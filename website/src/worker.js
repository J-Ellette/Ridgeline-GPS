// ridgelinegps.com (Sessions W1 and W4): www. redirects to the apex; the account page's map tiles and the member's
// own photos come from the share Worker (the SHARE binding), so the page talks to one address; the rest is files.

const SHARED = /^\/(tiles\/[^/]+\/\d+\/\d+\/\d+\.mvt|api\/map|api\/photos\/[0-9a-f-]{36})$/;
const SUPABASE = "https://qnvpwiercwyguxycrchz.supabase.co";

// The account page signs in with Supabase and draws maps and photos; no other page may do any of that.
export const ACCOUNT_CSP = [
  "default-src 'none'", "script-src 'self'", "worker-src 'self' blob:", "style-src 'self' 'unsafe-inline'", "img-src 'self' data: blob:",
  `connect-src 'self' ${SUPABASE}`, "base-uri 'none'", "form-action 'none'", "frame-ancestors 'none'",
].join("; ");

export default {
  async fetch(request, env) {
    const url = new URL(request.url);
    if (url.hostname.startsWith("www.")) {
      url.hostname = url.hostname.slice(4);
      return Response.redirect(url.toString(), 301);
    }
    if (SHARED.test(url.pathname)) {
      if (request.method !== "GET" && request.method !== "HEAD") return new Response("Not found", { status: 404 });
      return env.SHARE.fetch(request);
    }
    const response = await env.ASSETS.fetch(request);
    if (url.pathname !== "/account") return response;
    const headers = new Headers(response.headers);
    headers.set("Content-Security-Policy", ACCOUNT_CSP);
    // Google sends the member back here with a one-time code in the address: it never leaves in a Referer.
    headers.set("Referrer-Policy", "no-referrer");
    headers.set("Cache-Control", "no-cache");
    return new Response(response.body, { status: response.status, headers });
  },
};
