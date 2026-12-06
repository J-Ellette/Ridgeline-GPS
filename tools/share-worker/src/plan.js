/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */

/** A trip plan's link token: 18 random bytes, base64url (24 characters). Anything else is refused unread. */
export const TOKEN_PATTERN = /^[A-Za-z0-9_-]{24}$/;

export function validToken(token) {
  return typeof token === "string" && TOKEN_PATTERN.test(token);
}

/** The plan as the shared page sees it (from the shared_plan function), or null when the link has ended. */
export async function fetchPlan(env, fetchImpl, token, since) {
  const response = await fetchImpl(`${env.SUPABASE_URL}/rest/v1/rpc/shared_plan`, {
    method: "POST",
    headers: {
      apikey: env.SUPABASE_KEY,
      "Content-Type": "application/json",
      Accept: "application/json",
    },
    body: JSON.stringify({ token, since: since ?? null }),
  });
  if (!response.ok) throw new Error(`shared_plan: HTTP ${response.status}`);
  return response.json();
}

function xml(text) {
  return String(text)
    .replaceAll("&", "&amp;").replaceAll("<", "&lt;").replaceAll(">", "&gt;")
    .replaceAll('"', "&quot;").replaceAll("'", "&apos;");
}

const coord = (n) => Number(n).toFixed(6);

/** GPX 1.1 with the trailhead, the planned route and the live track (with times), for a rescuer's GPS. */
export function planGpx(plan) {
  const lines = [
    `<?xml version="1.0" encoding="UTF-8"?>`,
    `<gpx version="1.1" creator="Ridgeline GPS" xmlns="http://www.topografix.com/GPX/1/1">`,
    `  <metadata><name>${xml(plan.title)}</name><desc>${xml(`Trip plan for ${plan.hiker}`)}</desc></metadata>`,
  ];
  const th = plan.trailhead;
  if (th && Number.isFinite(th.lat) && Number.isFinite(th.lon)) {
    lines.push(`  <wpt lat="${coord(th.lat)}" lon="${coord(th.lon)}"><name>${xml(th.name || "Trailhead")}</name><sym>Trailhead</sym></wpt>`);
  }
  if (Array.isArray(plan.route) && plan.route.length > 1) {
    lines.push(`  <trk><name>Planned route</name><trkseg>`);
    for (const [lon, lat] of plan.route) lines.push(`    <trkpt lat="${coord(lat)}" lon="${coord(lon)}"/>`);
    lines.push(`  </trkseg></trk>`);
  }
  if (Array.isArray(plan.positions) && plan.positions.length > 0) {
    lines.push(`  <trk><name>Live track</name><trkseg>`);
    for (const [epoch, lat, lon] of plan.positions) {
      lines.push(`    <trkpt lat="${coord(lat)}" lon="${coord(lon)}"><time>${new Date(epoch * 1000).toISOString()}</time></trkpt>`);
    }
    lines.push(`  </trkseg></trk>`);
  }
  lines.push(`</gpx>`, ``);
  return lines.join("\n");
}

/** "hall-ridge-loop.gpx" */
export function gpxFileName(title) {
  const slug = String(title).toLowerCase().normalize("NFKD").replace(/[^a-z0-9]+/g, "-").replace(/^-+|-+$/g, "").slice(0, 60);
  return `${slug || "trip-plan"}.gpx`;
}

/** The page shell. Everything it shows is fetched by share.js, so no plan text is ever put into this HTML. */
export function pageHtml() {
  return `<!doctype html>
<html lang="en">
<head>
  <meta charset="utf-8">
  <meta name="viewport" content="width=device-width, initial-scale=1">
  <meta name="robots" content="noindex, nofollow">
  <meta name="referrer" content="no-referrer">
  <title>Trip plan · Ridgeline GPS</title>
  <link rel="stylesheet" href="/static/maplibre-gl/maplibre-gl.css">
  <link rel="stylesheet" href="/static/share.css">
</head>
<body>
  <main id="app">
    <section id="panel" aria-live="polite">
      <p class="brand">Ridgeline GPS · Trip plan</p>
      <p id="loading">Loading the trip plan…</p>
    </section>
    <div id="map" role="region" aria-label="Map of the planned route and live track"></div>
  </main>
  <script type="module" src="/static/share.js"></script>
</body>
</html>
`;
}
