// A public profile's picture (Session W5A): GET ?id=<member id>. The same file the app and the website keep in the
// private avatars bucket, so it's always the current one, and gone as soon as the profile is turned off. Its address
// holds the account's id, which nobody outside may learn (see migrations/20261210000300_community.sql), so it's looked
// up and read here. The share Worker asks, removes any metadata and caches it for a few minutes.
//
// Deployed with --no-verify-jwt: anyone may see a public profile. Anything else answers 404.

const SUPABASE_URL = Deno.env.get("SUPABASE_URL")!;
const SERVICE_KEY = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY")!;
const ADMIN = { apikey: SERVICE_KEY, Authorization: `Bearer ${SERVICE_KEY}` };

/** Returns an empty HTTP response without exposing the private avatar path or upstream error details. */
const none = (status: number) => new Response(null, { status });

Deno.serve(async (request) => {
  if (request.method !== "GET") return none(405);
  const id = new URL(request.url).searchParams.get("id") ?? "";
  if (!/^[0-9a-f]{12}$/.test(id)) return none(404);
  const found = await fetch(`${SUPABASE_URL}/rest/v1/rpc/community_picture_path`, {
    method: "POST",
    headers: { ...ADMIN, "Content-Type": "application/json" },
    body: JSON.stringify({ member_id: id }),
  });
  if (!found.ok) {
    console.error(`community_picture_path: HTTP ${found.status} ${await found.text()}`);
    return none(502);
  }
  const path = await found.json() as string | null;
  // Only ever "<account id>/avatar.jpg" (migrations/20261220000100_security_fixes.sql): never follow anything else
  // with the service key.
  if (!path || !/^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}\/avatar\.jpg$/.test(path)) return none(404);
  const file = await fetch(`${SUPABASE_URL}/storage/v1/object/avatars/${path}?t=${Date.now()}`, { headers: ADMIN });
  if (!file.ok) {
    await file.body?.cancel();
    return none(404);
  }
  return new Response(file.body, {
    headers: { "Content-Type": "image/jpeg", "Cache-Control": "public, max-age=300", "X-Content-Type-Options": "nosniff" },
  });
});
