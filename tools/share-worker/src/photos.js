/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */

/**
 * Photo backup (Session W3, Pro). The original photo files of a member's hikes, kept in the private PHOTOS
 * bucket under <user id>/<photo uid>, readable only with the owner's own Supabase token.
 *
 *   PUT /api/photos/<uid>?hike=&taken=&lat=&lon=&placed=   the app stores one photo: the file as the body,
 *                                                           where it goes on which hike in the query
 *   GET /api/photos/<uid>                                   the owner gets it back (another phone, the website)
 *   cron (hourly)                                           delete the files whose row is gone
 *
 * The database decides: reserve_photo_backup checks Pro, that the hike is synced and the 10 GB cap before
 * anything is written; photo_backup_stored makes the photo visible once the file is in; photo_backup_file
 * checks ownership (and Pro) before a file is sent. Deleting a photo is done by the app straight in Supabase.
 */

export const PHOTO_UID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/;
export const MAX_PHOTO_FILE_BYTES = 40 * 1024 * 1024;
const PLACED = new Set(["CAMERA", "PHOTO_GPS", "TRACK_TIME", "NOT_PLACED"]);
const HIKE_UID = /^[A-Za-z0-9_-]{1,64}$/;
const PURGE_KEY = /^[0-9a-f-]{36}\/[0-9a-f-]{36}$/;

export const validPhotoUid = (uid) => typeof uid === "string" && PHOTO_UID.test(uid);

/** What kind of image the bytes are, from their first bytes; null if not one we keep. */
export function imageType(bytes) {
  const b = bytes;
  if (b.length >= 3 && b[0] === 0xff && b[1] === 0xd8 && b[2] === 0xff) return "image/jpeg";
  if (b.length >= 8 && b[0] === 0x89 && b[1] === 0x50 && b[2] === 0x4e && b[3] === 0x47) return "image/png";
  const ascii = (from, to) => String.fromCharCode(...b.subarray(from, to));
  if (b.length >= 12 && ascii(0, 4) === "RIFF" && ascii(8, 12) === "WEBP") return "image/webp";
  if (b.length >= 12 && ascii(4, 8) === "ftyp" && ["heic", "heix", "heim", "heis", "hevc", "hevx", "mif1", "msf1"].includes(ascii(8, 12))) {
    return "image/heic";
  }
  return null;
}

export function bearer(request) {
  const auth = request.headers.get("Authorization") ?? "";
  return /^Bearer ([A-Za-z0-9._-]{20,4096})$/.exec(auth)?.[1] ?? null;
}

export async function rpc(env, fetchImpl, name, args, token) {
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

/** The database's refusal as [status, body]. */
async function refused(response) {
  const error = await response.json().catch(() => ({}));
  if (response.status === 401 || error.code === "PGRST301" || error.code === "PGRST303") return [401, { error: "signed_out" }];
  if (error.code === "42501") return [403, { error: "pro" }];
  if (error.code === "54000") return [507, { error: "full" }];
  if (error.code === "P0002") return [409, { error: "hike_not_synced" }];
  if (error.code === "22023" || error.code === "23514" || error.code === "22P02") return [400, { error: "bad_request" }];
  return [502, { error: "server" }];
}

/** The photo's details from the query, checked; null if anything is wrong. */
export function photoDetails(url) {
  const q = url.searchParams;
  const hike = q.get("hike") ?? "";
  const taken = q.get("taken") ?? "";
  const placed = q.get("placed") ?? "";
  if (!HIKE_UID.test(hike) || !PLACED.has(placed)) return null;
  if (!/^\d{4}-\d\d-\d\dT\d\d:\d\d:\d\d(\.\d{1,9})?Z$/.test(taken) || Number.isNaN(Date.parse(taken))) return null;
  const number = (name, limit) => {
    const text = q.get(name);
    if (text === null || text === "") return null;
    const n = Number(text);
    return Number.isFinite(n) && Math.abs(n) <= limit ? n : undefined;
  };
  const lat = number("lat", 90);
  const lon = number("lon", 180);
  if (lat === undefined || lon === undefined || (lat === null) !== (lon === null)) return null;
  return { hike, taken, lat, lon, placed };
}

/** Stores one photo sent by the app. Returns [status, body]. */
export async function storePhoto(request, env, fetchImpl, uid) {
  const token = bearer(request);
  if (!token) return [401, { error: "signed_out" }];
  if (!env.PHOTOS) return [503, { error: "not_set_up" }];
  const details = photoDetails(new URL(request.url));
  if (!details) return [400, { error: "bad_request" }];
  const length = Number(request.headers.get("Content-Length") ?? "0");
  if (!(length > 0) || length > MAX_PHOTO_FILE_BYTES) return [413, { error: "too_big" }];

  const bytes = new Uint8Array(await request.arrayBuffer());
  if (bytes.length === 0 || bytes.length > MAX_PHOTO_FILE_BYTES) return [413, { error: "too_big" }];
  const type = imageType(bytes);
  if (!type) return [415, { error: "not_image" }];

  const reserved = await rpc(env, fetchImpl, "reserve_photo_backup", {
    photo_uid: uid,
    hike_uid: details.hike,
    bytes: bytes.length,
    content_type: type,
    taken_at: details.taken,
    lat: details.lat,
    lon: details.lon,
    placed_by: details.placed,
  }, token);
  if (!reserved.ok) return refused(reserved);
  const row = (await reserved.json())?.[0];
  if (!row?.user_id) return [502, { error: "server" }];
  if (row.already) return [200, { ok: true, bytes: bytes.length }];

  try {
    await env.PHOTOS.put(`${row.user_id}/${uid}`, bytes, { httpMetadata: { contentType: type } });
  } catch {
    // The row stays unstored, so no phone sees it; it's dropped after a day, or the next try writes it.
    return [502, { error: "storage" }];
  }
  const stored = await rpc(env, fetchImpl, "photo_backup_stored", { photo_uid: uid }, token);
  if (!stored.ok) return refused(stored);
  return [200, { ok: true, bytes: bytes.length }];
}

/** One of the owner's photos. A Response, or [status, body] when there's nothing to send. */
export async function photoFile(request, env, fetchImpl, uid) {
  const token = bearer(request);
  if (!token) return [401, { error: "signed_out" }];
  if (!env.PHOTOS) return [503, { error: "not_set_up" }];
  const found = await rpc(env, fetchImpl, "photo_backup_file", { photo_uid: uid }, token);
  if (!found.ok) return refused(found);
  const row = (await found.json())?.[0];
  if (!row?.user_id) return [404, { error: "not_found" }];
  const object = await env.PHOTOS.get(`${row.user_id}/${uid}`);
  if (!object) return [404, { error: "not_found" }];
  const headers = {
    "Content-Type": row.content_type,
    // The owner's own photo: kept by their browser for an hour, never by a shared cache.
    "Cache-Control": "private, max-age=3600",
    "Referrer-Policy": "no-referrer",
    "X-Content-Type-Options": "nosniff",
    "X-Robots-Tag": "noindex, nofollow",
  };
  if (Number.isFinite(object.size)) headers["Content-Length"] = String(object.size);
  return new Response(request.method === "HEAD" ? null : object.body, { headers });
}

/** Deletes the files whose row is gone (the Worker's hourly cron). Returns how many were deleted. */
export async function purgePhotos(env, fetchImpl) {
  if (!env.PHOTOS || !env.REPORTS_KEY) return 0;
  const due = await rpc(env, fetchImpl, "photo_backup_purges_due", { worker_key: env.REPORTS_KEY, max_items: 1000 });
  if (!due.ok) throw new Error(`photo_backup_purges_due: HTTP ${due.status}`);
  const keys = (await due.json()).filter((k) => typeof k === "string" && PURGE_KEY.test(k));
  for (let i = 0; i < keys.length; i += 500) {
    const batch = keys.slice(i, i + 500);
    await env.PHOTOS.delete(batch);
    const marked = await rpc(env, fetchImpl, "photo_backup_purged", { worker_key: env.REPORTS_KEY, keys: batch });
    if (!marked.ok) throw new Error(`photo_backup_purged: HTTP ${marked.status}`);
  }
  return keys.length;
}
