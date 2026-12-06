// Deletes the signed-in user's account and everything tied to it (trip plans, positions, queued emails and
// Pro record all cascade from auth.users). Called from the app's Account screen with the user's own access
// token; Google Play requires in-app account deletion once accounts exist.
//
// Deployed with --no-verify-jwt: the token is checked here, by asking Supabase Auth who it belongs to.

const SUPABASE_URL = Deno.env.get("SUPABASE_URL")!;
const SERVICE_KEY = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY")!;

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

  const deleted = await fetch(`${SUPABASE_URL}/auth/v1/admin/users/${user.id}`, {
    method: "DELETE",
    headers: { apikey: SERVICE_KEY, Authorization: `Bearer ${SERVICE_KEY}` },
  });
  if (!deleted.ok) {
    console.error(`Deleting ${user.id}: HTTP ${deleted.status} ${await deleted.text()}`);
    return new Response("Couldn't delete the account", { status: 502 });
  }
  return new Response(null, { status: 204 });
});
