/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */

/**
 * Trip report pages (Session W2).
 *
 *   GET  /h                      a free report: everything rides in the link after "#" (deflated JSON), so
 *                                nothing reaches or stays on the server
 *   GET  /h/<id>                 a Pro report's page (a fixed shell; report.js fills it in)
 *   GET  /api/report/<id>        its report.json, from the REPORTS bucket, if the page is visible
 *   GET  /h/<id>/<n>.jpg         one of its photos
 *   POST /api/reports            the app stores a report: multipart, "report" (JSON) and photo1..photo10 (JPEG),
 *                                with the hiker's Supabase token; Pro is checked by create_trip_report
 *   POST /api/report/<id>/flag   report a problem with a page ({"reason": "wrong" | "offensive" | "spam" | "private"})
 *   cron (hourly)                delete the files of deleted reports
 *
 * Deleting a report is done by the app straight in Supabase (row-level security lets a hiker delete their
 * own); the page stops at once because trip_report_visible says no, and the files follow within the hour.
 */

import { cleanReport } from "../public/static/report-data.js";

export { cleanReport, polylinePoints } from "../public/static/report-data.js";
export const REPORT_ID = /^[A-Za-z0-9_-]{16}$/;
export const MAX_PHOTOS = 10;
export const MAX_PHOTO_BYTES = 3 * 1024 * 1024;
export const MAX_REPORT_BYTES = 512 * 1024;
export const MAX_UPLOAD_BYTES = 32 * 1024 * 1024;
const REASONS = new Set(["wrong", "offensive", "spam", "private"]);

export const validReportId = (id) => typeof id === "string" && REPORT_ID.test(id);

/** A new report's id: 12 random bytes, base64url (16 characters). */
export function newReportId() {
  const bytes = crypto.getRandomValues(new Uint8Array(12));
  return btoa(String.fromCharCode(...bytes)).replaceAll("+", "-").replaceAll("/", "_");
}

/**
 * The JPEG without its metadata: every APPn segment but APP0 (JFIF) and APP2 (the colour profile), and
 * comments, go, so no location, camera or time leaves with it. The app already sends photos re-encoded
 * without EXIF; this makes sure. Returns null if it isn't a JPEG.
 */
export function stripJpeg(bytes) {
  const b = bytes instanceof Uint8Array ? bytes : new Uint8Array(bytes);
  if (b.length < 4 || b[0] !== 0xff || b[1] !== 0xd8) return null;
  const parts = [b.subarray(0, 2)];
  let i = 2;
  while (i + 4 <= b.length) {
    if (b[i] !== 0xff) return null;
    const marker = b[i + 1];
    if (marker === 0xff) { i++; continue; }
    if (marker === 0xda) { parts.push(b.subarray(i)); i = b.length; break; } // start of scan: the image itself
    if (marker === 0xd9) { parts.push(b.subarray(i, i + 2)); i = b.length; break; }
    if ((marker >= 0xd0 && marker <= 0xd7) || marker === 0x01) { parts.push(b.subarray(i, i + 2)); i += 2; continue; }
    const length = (b[i + 2] << 8) | b[i + 3];
    if (length < 2 || i + 2 + length > b.length) return null;
    const drop = (marker >= 0xe1 && marker <= 0xef && marker !== 0xe2) || marker === 0xfe;
    if (!drop) parts.push(b.subarray(i, i + 2 + length));
    i += 2 + length;
  }
  if (i < b.length) return null;
  const out = new Uint8Array(parts.reduce((n, p) => n + p.length, 0));
  let at = 0;
  for (const p of parts) { out.set(p, at); at += p.length; }
  return out;
}

async function supabase(env, fetchImpl, name, args, token) {
  return fetchImpl(`${env.SUPABASE_URL}/rest/v1/rpc/${name}`, {
    method: "POST",
    headers: {
      apikey: env.SUPABASE_KEY,
      Authorization: `Bearer ${token ?? env.SUPABASE_KEY}`,
      "Content-Type": "application/json",
      Accept: "application/json",
    },
    body: JSON.stringify(args),
  });
}

/** Is the page there and not hidden? Asked before anything of a report is served. */
export async function reportVisible(env, fetchImpl, id) {
  const response = await supabase(env, fetchImpl, "trip_report_visible", { report_id: id });
  if (!response.ok) throw new Error(`trip_report_visible: HTTP ${response.status}`);
  return (await response.json()) === true;
}

/** Stores a report sent by the app. Returns [status, body]. */
export async function storeReport(request, env, fetchImpl) {
  const auth = request.headers.get("Authorization") ?? "";
  const token = /^Bearer ([A-Za-z0-9._-]{20,4096})$/.exec(auth)?.[1];
  if (!token) return [401, { error: "signed_out" }];
  if (!env.REPORTS) return [503, { error: "not_set_up" }];
  const length = Number(request.headers.get("Content-Length") ?? "0");
  if (!(length > 0) || length > MAX_UPLOAD_BYTES) return [413, { error: "too_big" }];
  if (!(request.headers.get("Content-Type") ?? "").startsWith("multipart/form-data")) return [400, { error: "bad_request" }];

  let form;
  try {
    form = await request.formData();
  } catch {
    return [400, { error: "bad_request" }];
  }
  const photos = [];
  for (let n = 1; n <= MAX_PHOTOS; n++) {
    const file = form.get(`photo${n}`);
    if (!file) break;
    if (typeof file === "string" || file.size > MAX_PHOTO_BYTES) return [413, { error: "photo_too_big" }];
    const clean = stripJpeg(new Uint8Array(await file.arrayBuffer()));
    if (!clean) return [400, { error: "not_jpeg" }];
    photos.push(clean);
  }
  const text = form.get("report");
  if (typeof text !== "string" || text.length > MAX_REPORT_BYTES) return [400, { error: "bad_report" }];
  let report;
  try {
    report = cleanReport(JSON.parse(text), photos.length);
  } catch {
    return [400, { error: "bad_report" }];
  }
  const body = JSON.stringify(report);
  const bytes = body.length + photos.reduce((n, p) => n + p.length, 0);

  const id = newReportId();
  const created = await supabase(env, fetchImpl, "create_trip_report", {
    report_id: id,
    title: report.title,
    hike_started_at: new Date(report.start * 1000).toISOString(),
    photo_count: photos.length,
    bytes,
  }, token);
  if (!created.ok) {
    const error = await created.json().catch(() => ({}));
    if (created.status === 401 || error.code === "PGRST301" || error.code === "PGRST303") return [401, { error: "signed_out" }];
    if (error.code === "42501") return [403, { error: "pro" }];
    if (error.code === "54000") return [429, { error: "limit" }];
    return [502, { error: "server" }];
  }

  try {
    for (let n = 1; n <= photos.length; n++) {
      await env.REPORTS.put(`reports/${id}/${n}.jpg`, photos[n - 1], { httpMetadata: { contentType: "image/jpeg" } });
    }
    // Last, so a page never shows half a report.
    await env.REPORTS.put(`reports/${id}/report.json`, body, { httpMetadata: { contentType: "application/json" } });
  } catch {
    // The row stays, so the hourly purge removes whatever was written; the hiker deletes the row from the app.
    return [502, { error: "storage", id }];
  }
  return [200, { id, url: `https://share.ridgelinegps.com/h/${id}` }];
}

/** The reporter as a hash of their address and the Worker's key, so the database never sees the address. */
export async function reporterHash(request, env) {
  const ip = request.headers.get("CF-Connecting-IP") ?? "unknown";
  const data = new TextEncoder().encode(`${env.REPORTS_KEY}|${ip}`);
  const digest = new Uint8Array(await crypto.subtle.digest("SHA-256", data));
  return [...digest].map((x) => x.toString(16).padStart(2, "0")).join("");
}

/** Someone reported a problem with a page. Returns [status, body]. */
export async function flagReport(request, env, fetchImpl, id) {
  if (!env.REPORTS_KEY) return [503, { error: "not_set_up" }];
  let reason;
  try {
    reason = (await request.json())?.reason;
  } catch {
    return [400, { error: "bad_request" }];
  }
  if (!REASONS.has(reason)) return [400, { error: "bad_request" }];
  const response = await supabase(env, fetchImpl, "flag_trip_report", {
    worker_key: env.REPORTS_KEY,
    report_id: id,
    reporter: await reporterHash(request, env),
    reason,
  });
  if (response.status === 404 || response.status === 400) return [404, { error: "not_found" }];
  if (!response.ok) return [502, { error: "server" }];
  return [200, { ok: true }];
}

/** Deletes the files of deleted reports (the Worker's hourly cron). Returns how many reports were cleared. */
export async function purgeReports(env, fetchImpl) {
  if (!env.REPORTS || !env.REPORTS_KEY) return 0;
  const due = await supabase(env, fetchImpl, "trip_report_purges_due", { worker_key: env.REPORTS_KEY, max_items: 100 });
  if (!due.ok) throw new Error(`trip_report_purges_due: HTTP ${due.status}`);
  const ids = (await due.json()).filter(validReportId);
  const done = [];
  for (const id of ids) {
    let cursor;
    do {
      const listed = await env.REPORTS.list({ prefix: `reports/${id}/`, cursor });
      if (listed.objects.length > 0) await env.REPORTS.delete(listed.objects.map((o) => o.key));
      cursor = listed.truncated ? listed.cursor : undefined;
    } while (cursor);
    done.push(id);
  }
  if (done.length > 0) {
    const marked = await supabase(env, fetchImpl, "trip_report_purged", { worker_key: env.REPORTS_KEY, ids: done });
    if (!marked.ok) throw new Error(`trip_report_purged: HTTP ${marked.status}`);
  }
  return done.length;
}

/** The page shell for /h and /h/<id>. Nothing of the report is put into this HTML; report.js fetches or decodes it. */
export function reportPageHtml() {
  return `<!doctype html>
<html lang="en">
<head>
  <meta charset="utf-8">
  <meta name="viewport" content="width=device-width, initial-scale=1">
  <meta name="robots" content="noindex, nofollow">
  <meta name="referrer" content="no-referrer">
  <title>Trip report · Ridgeline GPS</title>
  <link rel="stylesheet" href="/static/maplibre-gl/maplibre-gl.css">
  <link rel="stylesheet" href="/static/share.css">
</head>
<body>
  <main id="app">
    <section id="panel" aria-live="polite">
      <p class="brand">Ridgeline GPS · Trip report</p>
      <p id="loading">Loading the trip report…</p>
    </section>
    <div id="map" role="region" aria-label="Map of the hike"></div>
  </main>
  <script type="module" src="/static/report.js"></script>
</body>
</html>
`;
}
