// Deletes the signed-in user's account and everything tied to it. Trip plans, positions, queued emails, the
// Pro record, the profile, synced body stats, trail name suggestions and hazard reports cascade from
// auth.users; the profile picture and photos of trail signs and hazards are storage objects, so they're
// removed first (Supabase won't delete a user who still owns objects). Called from the app's Account screen
// with the user's own access token; Google Play requires in-app account deletion.
//
// Deployed with --no-verify-jwt: the token is checked here, by asking Supabase Auth who it belongs to.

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

Deno.serve(async (request) => {
  if (request.method !== "POST") return new Response("POST only", { status: 405 });
  const authorization = request.headers.get("Authorization") ?? "";
  if (!authorization.startsWith("Bearer ")) return new Response("Sign in first", { status: 401 });

  const who = await fetch(`${SUPABASE_URL}/auth/v1/user`, {
    headers: { apikey: SERVICE_KEY, Authorization: authorization },
  });
  if (!who.ok) return new Response("Sign in again", { status: 401 });
  const user = await who.json() as { id?: string };
  if (!user.id) return new Response("Sign in again", { status: 401 });

  if (!await deletePictures(user.id)) return new Response("Couldn't delete the account", { status: 502 });

  const deleted = await fetch(`${SUPABASE_URL}/auth/v1/admin/users/${user.id}`, { method: "DELETE", headers: ADMIN });
  if (!deleted.ok) {
    console.error(`Deleting ${user.id}: HTTP ${deleted.status} ${await deleted.text()}`);
    return new Response("Couldn't delete the account", { status: 502 });
  }
  return new Response(null, { status: 204 });
});
