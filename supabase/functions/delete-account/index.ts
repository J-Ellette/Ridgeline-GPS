// Deletes the signed-in user's account and everything tied to it. Trip plans, positions, queued emails, the
// Pro record, the profile, synced body stats, synced routes, recordings, places, saved trails and
// collections (sync_items), trail name suggestions, hazard reports, water reports and everything on the community board
// (Session W5A: posts, replies, votes, reports, blocks; the share Worker deletes the photos' files within the hour), and their messages (Session W5B: those they sent, and reports with copies of their conversations)
// and group hikes (Session X4: those they lead, and their membership and position in others)
// cascade from auth.users; the profile
// picture and photos of trail signs and hazards are storage objects, so they're removed first (Supabase won't
// delete a user who still owns objects). Called with the user's own access token from the app's Account
// screen and from the deletion web page at share.ridgelinegps.com/delete-account (Google Play requires both).
//
// Deployed with --no-verify-jwt: the token is checked here, by asking Supabase Auth who it belongs to.
// CORS: the web page calls from the browser. Without a valid token a call does nothing, so any origin may ask.

const SUPABASE_URL = Deno.env.get("SUPABASE_URL")!;
const SERVICE_KEY = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY")!;
const ADMIN = { apikey: SERVICE_KEY, Authorization: `Bearer ${SERVICE_KEY}` };

/** Removes everything in the user's folder of each bucket that holds their pictures. */
async function deletePictures(userId: string): Promise<boolean> {
  for (const bucket of ["avatars", "name-photos", "hazard-photos"]) {
    if (!await deleteFolder(bucket, userId)) return false;
  }
  return true;
}

/** Removes everything in the user's folder of [bucket] (up to 1,000 objects: the daily limits keep it small). */
async function deleteFolder(bucket: string, userId: string): Promise<boolean> {
  const listed = await fetch(`${SUPABASE_URL}/storage/v1/object/list/${bucket}`, {
    method: "POST",
    headers: { ...ADMIN, "Content-Type": "application/json" },
    body: JSON.stringify({ prefix: `${userId}/`, limit: 1000 }),
  });
  if (!listed.ok) {
    console.error(`Listing ${bucket} of ${userId}: HTTP ${listed.status} ${await listed.text()}`);
    return false;
  }
  const names = (await listed.json() as { name: string }[]).map((o) => `${userId}/${o.name}`);
  if (names.length === 0) return true;
  const removed = await fetch(`${SUPABASE_URL}/storage/v1/object/${bucket}`, {
    method: "DELETE",
    headers: { ...ADMIN, "Content-Type": "application/json" },
    body: JSON.stringify({ prefixes: names }),
  });
  if (!removed.ok) console.error(`Deleting ${bucket} of ${userId}: HTTP ${removed.status} ${await removed.text()}`);
  return removed.ok;
}

const CORS = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Methods": "POST, OPTIONS",
  "Access-Control-Allow-Headers": "authorization, apikey, content-type, x-client-info",
  "Access-Control-Max-Age": "600",
};

/** Returns the account deletion response with shared CORS headers. Pass null for a bodyless 204 response. */
const reply = (body: string | null, status: number) => new Response(body, { status, headers: CORS });

Deno.serve(async (request) => {
  if (request.method === "OPTIONS") return reply(null, 204);
  if (request.method !== "POST") return reply("POST only", 405);
  const authorization = request.headers.get("Authorization") ?? "";
  if (!authorization.startsWith("Bearer ")) return reply("Sign in first", 401);

  const who = await fetch(`${SUPABASE_URL}/auth/v1/user`, {
    headers: { apikey: SERVICE_KEY, Authorization: authorization },
  });
  if (!who.ok) return reply("Sign in again", 401);
  const user = await who.json() as { id?: string };
  if (!user.id) return reply("Sign in again", 401);

  if (!await deletePictures(user.id)) return reply("Couldn't delete the account", 502);

  const deleted = await fetch(`${SUPABASE_URL}/auth/v1/admin/users/${user.id}`, { method: "DELETE", headers: ADMIN });
  if (!deleted.ok) {
    console.error(`Deleting ${user.id}: HTTP ${deleted.status} ${await deleted.text()}`);
    return reply("Couldn't delete the account", 502);
  }
  return reply(null, 204);
});
