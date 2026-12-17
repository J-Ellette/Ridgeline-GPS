/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */

/**
 * The page a hiker's trusted contact opens (Session 22), a Cloudflare Worker at share.ridgelinegps.com:
 *
 *   GET /p/<token>                 the page (static shell; share.js fills it in)
 *   GET /api/plan/<token>?since=   the plan and live track, from Supabase's shared_plan function
 *   GET /p/<token>/trip.gpx        the trailhead, planned route and live track as GPX
 *   GET /api/map                   which Outdoors archive to draw, and its zoom range
 *   GET /tiles/<archive>/z/x/y.mvt one Outdoors map tile, read from the R2 bucket
 *   GET /delete-account            account deletion for someone without the app (Session 23E; see deletion.js)
 *   GET /t/<trail id>, GET /r      a shared trail or route, all from the link's "#" part (Session 23F; line.js)
 *   GET /g/<code>                  a group hike invite: the code and how to join (Session X4; group.js)
 *   GET /.well-known/assetlinks.json  lets Android open those links in the app
 *   GET /api/nps/alerts?lat=&lon=  park alerts for the national park at a point, cached (Session 23F; nps.js)
 *   GET /api/ridb/facilities?lat=&lon=  Recreation.gov campgrounds and permit offices nearby, cached (ridb.js)
 *   GET /h, /h/<id>, /h/<id>/<n>.jpg, GET /api/report/<id>, POST /api/reports, POST /api/report/<id>/flag
 *                                  trip report pages (Session W2; reports.js), and an hourly cron that deletes
 *                                  the files of deleted ones
 *   PUT /api/photos/<uid>, GET /api/photos/<uid>
 *                                  photo backup (Session W3, Pro; photos.js): the owner's original photos, sent
 *                                  and fetched with their own token; the same cron deletes deleted ones' files
 *   PUT, GET /api/board/photos/<uuid>, GET /api/members/<id>/picture
 *                                  the community board's photos and profile pictures (Session W5A; board.js), for
 *                                  ridgelinegps.com; the same cron deletes deleted ones' files
 *   /static/*                      MapLibre, fonts, share.js and share.css (Workers static assets)
 *
 * Configuration: SUPABASE_URL and SUPABASE_KEY (the project's publishable key; public) and the MAPS R2
 * binding; for trip reports (Session W2), the REPORTS R2 binding and the REPORTS_KEY secret; for photo
 * backup (Session W3), the PHOTOS R2 binding. Apart from Pro trip reports, backed-up photos and the board's
 * photos, it stores nothing, and it logs no tokens: the link is the only secret, and it's kept out of logs and Referer headers.
 */

import { boardPhoto, memberPicture, purgeBoardPhotos, storeBoardPhoto, validMemberId } from "./board.js";
import { deletionHeaders, deletionPageHtml } from "./deletion.js";
import { groupCode, groupPageHtml } from "./group.js";
import { assetLinks, linePageHtml, validTrailId } from "./line.js";
import { npsAlerts } from "./nps.js";
import { ridbFacilities } from "./ridb.js";
import { Archive, decompress } from "./pmtiles.js";
import { fetchPlan, gpxFileName, pageHtml, planGpx, validToken } from "./plan.js";
import { photoFile, purgePhotos, storePhoto, validPhotoUid } from "./photos.js";
import { flagReport, purgeReports, reportPageHtml, reportVisible, storeReport, validReportId } from "./reports.js";

const ARCHIVE_PATTERN = /^[a-z0-9][a-z0-9-]{0,63}$/;
const MANIFEST_KEY = "outdoors/manifest.json";
const archives = new Map();
let manifest = null;

const PAGE_HEADERS = {
  "Content-Type": "text/html; charset=utf-8",
  "Cache-Control": "no-store",
  "Referrer-Policy": "no-referrer",
  "X-Robots-Tag": "noindex, nofollow",
  "X-Content-Type-Options": "nosniff",
  "X-Frame-Options": "DENY",
  "Content-Security-Policy":
    "default-src 'none'; script-src 'self'; worker-src 'self' blob:; style-src 'self' 'unsafe-inline'; " +
    "img-src 'self' data: blob:; connect-src 'self'; font-src 'self'; base-uri 'none'; form-action 'none'; " +
    "frame-ancestors 'none'",
};

export default {
  async fetch(request, env, ctx) {
    try {
      return await route(request, env, ctx);
    } catch (e) {
      // A plain message only: never echo the request, which carries the link token.
      return new Response("Something went wrong. Try again in a minute.", { status: 500, headers: plainHeaders() });
    }
  },

  // Session W2: the files of deleted trip reports go within the hour; Session W3: deleted photos' too; Session W5A: the board's.
  async scheduled(event, env, ctx) {
    ctx.waitUntil(Promise.allSettled([purgeReports(env, fetch), purgePhotos(env, fetch), purgeBoardPhotos(env, fetch)]));
  },
};

export async function route(request, env, ctx, fetchImpl = fetch) {
  const url = new URL(request.url);
  const path = url.pathname.split("/").filter(Boolean);

  // Session W3: photo backup, the owner's own photos with their own token.
  if (path[0] === "api" && path[1] === "photos" && path.length === 3) {
    if (!validPhotoUid(path[2])) return json({ error: "not_found" }, 404);
    if (request.method === "PUT") {
      const [status, body] = await storePhoto(request, env, fetchImpl, path[2]);
      return json(body, status);
    }
    if (request.method === "GET" || request.method === "HEAD") {
      const result = await photoFile(request, env, fetchImpl, path[2]);
      return result instanceof Response ? result : json(result[1], result[0]);
    }
    return text("Not found", 404);
  }

  // Session W5A: the community board's photos, and public profiles' pictures.
  if (path[0] === "api" && path[1] === "board" && path[2] === "photos" && path.length === 4 && validPhotoUid(path[3])) {
    if (request.method === "PUT") {
      const [status, body] = await storeBoardPhoto(request, env, fetchImpl, path[3]);
      return json(body, status);
    }
    if (request.method === "GET" || request.method === "HEAD") {
      const result = await boardPhoto(request, env, fetchImpl, path[3]);
      return result instanceof Response ? result : json(result[1], result[0]);
    }
    return text("Not found", 404);
  }
  if (path[0] === "api" && path[1] === "members" && path[3] === "picture" && path.length === 4 && validMemberId(path[2]) && request.method === "GET") {
    const result = await memberPicture(env, fetchImpl, path[2]);
    return result instanceof Response ? result : json(result[1], result[0]);
  }

  // Session W2: the app stores a trip report; anyone may report a problem with one.
  if (request.method === "POST") {
    if (path[0] === "api" && path[1] === "reports" && path.length === 2) {
      const [status, body] = await storeReport(request, env, fetchImpl);
      return json(body, status);
    }
    if (path[0] === "api" && path[1] === "report" && path[3] === "flag" && path.length === 4 && validReportId(path[2])) {
      const [status, body] = await flagReport(request, env, fetchImpl, path[2]);
      return json(body, status);
    }
    return text("Not found", 404);
  }
  if (request.method !== "GET" && request.method !== "HEAD") return text("Not found", 404);

  if (path.length === 0) return text("Ridgeline GPS shared trip plans.");

  if (path[0] === "delete-account" && path.length === 1) {
    return new Response(deletionPageHtml(env), { headers: deletionHeaders(env) });
  }

  // Session 23F: shared trails and routes (the details ride in the link's "#" part), and App Links.
  if ((path[0] === "t" && path.length === 2 && validTrailId(path[1])) || (path[0] === "r" && path.length === 1)) {
    return new Response(linePageHtml(), { headers: { ...PAGE_HEADERS, "X-Robots-Tag": "noindex" } });
  }
  // Session X4: group hike invites. The app opens these itself when it's installed.
  if (path[0] === "g" && path.length === 2) {
    const code = groupCode(path[1]);
    if (!code) return text("This invite link isn't valid.", 404);
    return new Response(groupPageHtml(code), { headers: PAGE_HEADERS });
  }
  // Session W2: trip reports. /h alone is a free one, all in the link's "#" part.
  if (path[0] === "h" && (path.length === 1 || (path.length === 2 && validReportId(path[1])))) {
    return new Response(reportPageHtml(), { headers: PAGE_HEADERS });
  }
  if (path[0] === "h" && path.length === 3 && validReportId(path[1]) && /^([1-9]|10)\.jpg$/.test(path[2])) {
    return reportFile(env, fetchImpl, path[1], path[2], "image/jpeg", "private, max-age=300");
  }
  if (path[0] === "api" && path[1] === "report" && path.length === 3 && validReportId(path[2])) {
    return reportFile(env, fetchImpl, path[2], "report.json", "application/json; charset=utf-8", "no-store");
  }
  if (path[0] === ".well-known" && path[1] === "assetlinks.json" && path.length === 2) {
    return json(assetLinks(env), 200, "public, max-age=3600");
  }
  if (path[0] === "api" && path[1] === "nps" && path[2] === "alerts" && path.length === 3) {
    const result = await npsAlerts(url, env, ctx, fetchImpl);
    return json(result.body, result.status, result.maxAge ? `public, max-age=${result.maxAge}` : "no-store");
  }

  if (path[0] === "api" && path[1] === "ridb" && path[2] === "facilities" && path.length === 3) {
    const result = await ridbFacilities(url, env, ctx, fetchImpl);
    return json(result.body, result.status, result.maxAge ? `public, max-age=${result.maxAge}` : "no-store");
  }

  if (path[0] === "p" && path.length === 2) {
    if (!validToken(path[1])) return text("This link isn't valid.", 404);
    return new Response(pageHtml(), { headers: PAGE_HEADERS });
  }

  if (path[0] === "p" && path.length === 3 && path[2] === "trip.gpx") {
    if (!validToken(path[1])) return text("This link isn't valid.", 404);
    const plan = await fetchPlan(env, fetchImpl, path[1], null);
    if (!plan) return text("This trip plan has ended.", 404);
    return new Response(planGpx(plan), {
      headers: {
        ...plainHeaders(),
        "Content-Type": "application/gpx+xml; charset=utf-8",
        "Content-Disposition": `attachment; filename="${gpxFileName(plan.title)}"`,
      },
    });
  }

  if (path[0] === "api" && path[1] === "plan" && path.length === 3) {
    if (!validToken(path[2])) return json({ error: "not_found" }, 404);
    const since = url.searchParams.get("since");
    if (since !== null && !/^\d{4}-\d\d-\d\dT\d\d:\d\d:\d\d(\.\d+)?Z$/.test(since)) return json({ error: "bad_request" }, 400);
    const plan = await fetchPlan(env, fetchImpl, path[2], since);
    return plan ? json(plan) : json({ error: "ended" }, 404);
  }

  if (path[0] === "api" && path[1] === "map" && path.length === 2) {
    const archive = await currentArchive(env);
    const { header } = await openArchive(env, archive).header();
    return json(
      { archive, minzoom: header.minZoom, maxzoom: header.maxZoom, bounds: [header.minLon, header.minLat, header.maxLon, header.maxLat] },
      200,
      "public, max-age=300",
    );
  }

  if (path[0] === "tiles" && path.length === 5) return tile(request, env, ctx, path);

  return text("Not found", 404);
}

/** One file of a visible trip report; a deleted or hidden report's files are never served. */
async function reportFile(env, fetchImpl, id, name, type, cacheControl) {
  if (!env.REPORTS || !(await reportVisible(env, fetchImpl, id))) return json({ error: "not_found" }, 404);
  const object = await env.REPORTS.get(`reports/${id}/${name}`);
  if (!object) return json({ error: "not_found" }, 404);
  return new Response(object.body, {
    headers: {
      "Content-Type": type,
      "Cache-Control": cacheControl,
      "Referrer-Policy": "no-referrer",
      "X-Content-Type-Options": "nosniff",
      "X-Robots-Tag": "noindex, nofollow",
    },
  });
}

async function currentArchive(env) {
  if (manifest && Date.now() - manifest.at < 5 * 60_000) return manifest.archive;
  const object = await env.MAPS.get(MANIFEST_KEY);
  if (!object) throw new Error("No map manifest");
  const parsed = JSON.parse(await object.text());
  const stem = String(parsed.archive).replace(/^outdoors\//, "").replace(/\.pmtiles$/, "");
  if (!ARCHIVE_PATTERN.test(stem)) throw new Error("Bad manifest");
  manifest = { archive: stem, at: Date.now() };
  return stem;
}

function openArchive(env, stem) {
  let archive = archives.get(stem);
  if (!archive) {
    const key = `outdoors/${stem}.pmtiles`;
    archive = new Archive(async (offset, length) => {
      const object = await env.MAPS.get(key, { range: { offset, length } });
      if (!object) throw new Error("Map archive missing");
      return object.arrayBuffer();
    });
    if (archives.size >= 4) archives.delete(archives.keys().next().value);
    archives.set(stem, archive);
  }
  return archive;
}

async function tile(request, env, ctx, path) {
  const [, stem, zs, xs, file] = path;
  const ys = file.endsWith(".mvt") ? file.slice(0, -4) : null;
  if (!ARCHIVE_PATTERN.test(stem) || ![zs, xs, ys].every((s) => s !== null && /^\d{1,8}$/.test(s))) {
    return text("Not found", 404);
  }
  const [z, x, y] = [Number(zs), Number(xs), Number(ys)];
  if (z > 14 || x >= 2 ** z || y >= 2 ** z) return text("Not found", 404);

  const cache = globalThis.caches?.default;
  const cacheKey = new Request(new URL(request.url).toString(), { method: "GET" });
  const cached = cache ? await cache.match(cacheKey) : null;
  if (cached) return cached;

  // An archive's name changes whenever its contents do, so a tile never changes under its URL.
  const found = await openArchive(env, stem).tile(z, x, y);
  const headers = {
    "Cache-Control": "public, max-age=604800, immutable",
    "Access-Control-Allow-Origin": "*",
  };
  let response;
  if (!found) {
    response = new Response(null, { status: 204, headers });
  } else {
    // Unpacked, and Cloudflare compresses this type on the way out: the edge cache drops the Content-Encoding of
    // bytes sent already gzipped, and a map can't read what comes back (found in Session W4).
    headers["Content-Type"] = "application/x-protobuf";
    response = new Response(await decompress(found.data, found.header.tileCompression), { headers });
  }
  if (cache && ctx) ctx.waitUntil(cache.put(cacheKey, response.clone()));
  return response;
}

function plainHeaders() {
  return {
    "Content-Type": "text/plain; charset=utf-8",
    "Cache-Control": "no-store",
    "Referrer-Policy": "no-referrer",
    "X-Robots-Tag": "noindex, nofollow",
    "X-Content-Type-Options": "nosniff",
  };
}

function text(body, status = 200) {
  return new Response(body, { status, headers: plainHeaders() });
}

function json(body, status = 200, cacheControl = "no-store") {
  return new Response(JSON.stringify(body), {
    status,
    headers: {
      "Content-Type": "application/json; charset=utf-8",
      "Cache-Control": cacheControl,
      "Referrer-Policy": "no-referrer",
      "X-Content-Type-Options": "nosniff",
    },
  });
}
