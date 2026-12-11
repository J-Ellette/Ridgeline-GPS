/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */

/**
 * The community board's pictures (Session W5A). The board itself is ridgelinegps.com talking to the database;
 * ridgelinegps.com's Worker hands these addresses over, so its pages load them from their own site.
 *
 *   PUT /api/board/photos/<uuid>    a member sends a JPEG for a post or reply they're writing, with their own token
 *   GET /api/board/photos/<uuid>    shown while its post is; its author and staff still see a hidden one
 *   GET /api/members/<id>/picture   a public profile's picture, through the member-picture function
 *   cron (hourly)                   delete the files of deleted photos
 *
 * Photos are kept in the REPORTS bucket as board/<uuid>.jpg. The name says nothing about who sent it.
 */

import { bearer, rpc, validPhotoUid } from "./photos.js";
import { MAX_PHOTO_BYTES, stripJpeg } from "./reports.js";

const MEMBER_ID = /^[0-9a-f]{12}$/;
export const validMemberId = (id) => typeof id === "string" && MEMBER_ID.test(id);
const fileOf = (uid) => `board/${uid}.jpg`;

const pictureHeaders = (cacheControl) => ({
  "Content-Type": "image/jpeg",
  "Cache-Control": cacheControl,
  "Referrer-Policy": "no-referrer",
  "X-Content-Type-Options": "nosniff",
  "X-Robots-Tag": "noindex",
});

/** Stores one photo, without its metadata (location, camera, time). Returns [status, body]. */
export async function storeBoardPhoto(request, env, fetchImpl, uid) {
  const token = bearer(request);
  if (!token) return [401, { error: "signed_out" }];
  if (!env.REPORTS) return [503, { error: "not_set_up" }];
  const length = Number(request.headers.get("Content-Length") ?? "0");
  if (!(length > 0) || length > MAX_PHOTO_BYTES) return [413, { error: "too_big" }];
  const sent = new Uint8Array(await request.arrayBuffer());
  if (sent.length > MAX_PHOTO_BYTES) return [413, { error: "too_big" }];
  const bytes = stripJpeg(sent);
  if (!bytes) return [415, { error: "not_jpeg" }];

  // Checks that they may post and haven't sent too many today; the name can't be one already used.
  const reserved = await rpc(env, fetchImpl, "community_photo_reserve", { photo: uid, bytes: bytes.length }, token);
  if (!reserved.ok) {
    const error = await reserved.json().catch(() => ({}));
    if (reserved.status === 401) return [401, { error: "signed_out" }];
    if (["banned", "limit", "photos"].includes(error.message)) return [reserved.status, { error: error.message }];
    return [502, { error: "server" }];
  }
  try {
    await env.REPORTS.put(fileOf(uid), bytes, { httpMetadata: { contentType: "image/jpeg" } });
  } catch {
    return [502, { error: "storage" }]; // never posted, so the daily clean-up drops its row
  }
  const stored = await rpc(env, fetchImpl, "community_photo_stored", { photo: uid }, token);
  return stored.ok && (await stored.json()) === true ? [200, { ok: true }] : [502, { error: "server" }];
}

/** A photo, if whoever asks may see it. */
export async function boardPhoto(request, env, fetchImpl, uid) {
  if (!env.REPORTS) return [503, { error: "not_set_up" }];
  const visible = await rpc(env, fetchImpl, "community_photo_visible", { photo: uid }, bearer(request));
  if (visible.status === 401) return [401, { error: "signed_out" }];
  if (!visible.ok) return [502, { error: "server" }];
  const object = (await visible.json()) === true ? await env.REPORTS.get(fileOf(uid)) : null;
  if (!object) return [404, { error: "not_found" }];
  return new Response(request.method === "HEAD" ? null : object.body, { headers: pictureHeaders("private, max-age=300") });
}

/** A public profile's picture. The function finds it: the database never tells us whose account it is. */
export async function memberPicture(env, fetchImpl, id) {
  const found = await fetchImpl(`${env.SUPABASE_URL}/functions/v1/member-picture?id=${id}`, { headers: { apikey: env.SUPABASE_KEY } });
  if (found.status === 404) return [404, { error: "not_found" }];
  if (!found.ok) return [502, { error: "server" }];
  const bytes = stripJpeg(new Uint8Array(await found.arrayBuffer()));
  if (!bytes) return [404, { error: "not_found" }];
  return new Response(bytes, { headers: pictureHeaders("public, max-age=300") });
}

/** Deletes the files of deleted photos (the hourly cron). Returns how many. */
export async function purgeBoardPhotos(env, fetchImpl) {
  if (!env.REPORTS || !env.REPORTS_KEY) return 0;
  const due = await rpc(env, fetchImpl, "community_photo_purges_due", { worker_key: env.REPORTS_KEY, max_items: 1000 });
  if (!due.ok) throw new Error(`community_photo_purges_due: HTTP ${due.status}`);
  const ids = (await due.json()).filter(validPhotoUid);
  if (ids.length === 0) return 0;
  await env.REPORTS.delete(ids.map(fileOf));
  const marked = await rpc(env, fetchImpl, "community_photos_purged", { worker_key: env.REPORTS_KEY, ids });
  if (!marked.ok) throw new Error(`community_photos_purged: HTTP ${marked.status}`);
  return ids.length;
}
