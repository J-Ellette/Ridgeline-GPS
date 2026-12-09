/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */

/**
 * Shared trail and route pages (Session 23F): /t/<trail id> and /r. Everything shown (the name, length, climb
 * and a simplified line) is in the link after "#", which browsers never send here, so the Worker serves one
 * fixed shell and stores nothing. With Ridgeline GPS installed, Android opens these links in the app instead
 * (App Links, verified by /.well-known/assetlinks.json).
 */

const TRAIL_ID = /^[a-z][0-9]{1,15}$/;

export const validTrailId = (id) => typeof id === "string" && TRAIL_ID.test(id);

export function linePageHtml() {
  return `<!doctype html>
<html lang="en">
<head>
  <meta charset="utf-8">
  <meta name="viewport" content="width=device-width, initial-scale=1">
  <meta name="referrer" content="no-referrer">
  <title>Shared from Ridgeline GPS</title>
  <link rel="stylesheet" href="/static/maplibre-gl/maplibre-gl.css">
  <link rel="stylesheet" href="/static/share.css">
</head>
<body>
  <main id="app">
    <section id="panel" aria-live="polite">
      <p class="brand">Ridgeline GPS</p>
      <p id="loading">Loading…</p>
    </section>
    <div id="map" role="region" aria-label="Map of the shared line"></div>
  </main>
  <script type="module" src="/static/line.js"></script>
</body>
</html>
`;
}

/**
 * The Digital Asset Links statement that lets Android open share links in the app. APP_LINKS (a Worker
 * variable) lists "package=SHA-256 fingerprint" pairs, separated by spaces: the debug build with the debug
 * key now, and the release package with the Play app signing key before release.
 */
export function assetLinks(env) {
  const byPackage = new Map();
  for (const pair of String(env.APP_LINKS ?? "").split(/\s+/)) {
    const [pkg, fingerprint] = pair.split("=");
    if (!/^[a-z][a-z0-9_]*(\.[a-z][a-z0-9_]*)+$/.test(pkg ?? "")) continue;
    const fp = String(fingerprint ?? "").toUpperCase();
    if (!/^([0-9A-F]{2}:){31}[0-9A-F]{2}$/.test(fp)) continue;
    byPackage.set(pkg, [...(byPackage.get(pkg) ?? []), fp]);
  }
  return [...byPackage].map(([pkg, fingerprints]) => ({
    relation: ["delegate_permission/common.handle_all_urls"],
    target: { namespace: "android_app", package_name: pkg, sha256_cert_fingerprints: fingerprints },
  }));
}