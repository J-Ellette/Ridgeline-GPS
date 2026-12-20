// The December 20 security fixes (migrations/20261220000100_security_fixes.sql) on a real Postgres: a profile picture
// path can't reach another account's folder, and trip plans can't be used to flood someone with overdue emails.
import { before, beforeEach, test } from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { PGlite } from "@electric-sql/pglite";

const migration = (name) => readFileSync(new URL(`../migrations/${name}.sql`, import.meta.url), "utf8");
const A = "11111111-1111-4111-8111-111111111111";
const B = "22222222-2222-4222-8222-222222222222";
let db;

const rows = async (sql, args) => (await db.query(sql, args)).rows;
const one = async (sql, args) => Object.values((await rows(sql, args))[0] ?? {})[0];

async function as(user, block) {
  await db.query("select set_config('test.uid', $1, false)", [user ?? ""]);
  await db.exec(user ? "set role authenticated" : "set role anon");
  try {
    return await block();
  } finally {
    await db.exec("reset role");
    await db.query("select set_config('test.uid', '', false)");
  }
}

const hours = (n) => new Date(Date.now() + n * 3_600_000).toISOString();
const plan = (user, { startsIn = 0, backIn = 4, email = "friend@example.com" } = {}) => as(user, () => db.query(
  `insert into public.trip_plans (hiker_name, title, trailhead_lat, trailhead_lon, starts_at, return_by, contact_name, contact_email)
   values ('Ann', 'Loop', 35, -97, $1, $2, 'Friend', $3)`, [hours(startsIn), hours(backIn), email]));
const status = (e) => e.code;

before(async () => {
  db = new PGlite();
  await db.exec(`
    create role anon; create role authenticated; create role service_role;
    create schema auth; create schema vault; create schema cron; create schema storage; create schema extensions;
    grant usage on schema auth, public, extensions to anon, authenticated, service_role;
    create table auth.users (id uuid primary key, email text);
    create function auth.uid() returns uuid language sql stable as $$ select nullif(current_setting('test.uid', true), '')::uuid $$;
    create function auth.role() returns text language sql stable as $$ select current_user::text $$;
    create table vault.decrypted_secrets (name text, decrypted_secret text);
    create function cron.schedule(a text, b text, c text) returns void language sql as $$ $$;
    create table storage.buckets (id text primary key, name text, public boolean, file_size_limit bigint, allowed_mime_types text[]);
    create table storage.objects (bucket_id text, name text);
    create function storage.foldername(name text) returns text[] language sql as $$ select string_to_array(name, '/') $$;
    -- pgcrypto's one function the Live Locator migration uses (PGlite has no pgcrypto).
    create function extensions.gen_random_bytes(n integer) returns bytea language sql volatile
      as $$ select decode(substr(md5(random()::text) || md5(random()::text), 1, n * 2), 'hex') $$;
    alter default privileges in schema public grant all on tables to anon, authenticated, service_role;
    alter default privileges in schema public grant execute on functions to anon, authenticated, service_role;
  `);
  await db.exec(migration("20261206000000_live_locator").replace(/^create extension.*$/m, ""));
  for (const name of ["20261206000200_profiles", "20261208000100_sync_items", "20261209000100_trip_reports",
    "20261210000100_photo_backups", "20261210000200_web_account", "20261210000300_community", "20261220000100_security_fixes"]) {
    await db.exec(migration(name));
  }
});

beforeEach(async () => {
  await db.exec("delete from auth.users");
  for (const u of [A, B]) {
    await db.query("insert into auth.users values ($1, $2)", [u, `${u.slice(0, 1)}@example.com`]);
    await db.query("insert into public.profiles (user_id, display_name) values ($1, 'Hiker')", [u]);
    await db.query("insert into public.community_members (user_id, profile_public) values ($1, true)", [u]);
  }
});

// --- Profile pictures ------------------------------------------------------------------------------------

test("a picture path must be the owner's own avatar.jpg", async () => {
  await as(A, () => db.query("update public.profiles set avatar_path = $1", [`${A}/avatar.jpg`]));
  for (const path of [`${A}/../${B}/avatar.jpg`, `${A}/x/../../${B}/avatar.jpg`, `${A}/other.jpg`, `${B}/avatar.jpg`]) {
    await assert.rejects(as(A, () => db.query("update public.profiles set avatar_path = $1", [path])),
      (e) => status(e) === "23514", path);
  }
  assert.equal(await one("select avatar_path from public.profiles where user_id = $1", [A]), `${A}/avatar.jpg`);
});

test("the public picture lookup only gives the member's own file", async () => {
  await as(A, () => db.query("update public.profiles set avatar_path = $1", [`${A}/avatar.jpg`]));
  const id = await one("select id from public.community_members where user_id = $1", [A]);
  await db.exec("set role service_role");
  try {
    assert.equal(await one("select public.community_picture_path($1)", [id]), `${A}/avatar.jpg`);
  } finally {
    await db.exec("reset role");
  }
  // Nobody else may ask.
  await assert.rejects(as(B, () => one("select public.community_picture_path($1)", [id])));
});

// --- Trip plans -------------------------------------------------------------------------------------------

test("a plan whose return time has passed is refused", async () => {
  await assert.rejects(plan(A, { startsIn: -5, backIn: -1 }), (e) => status(e) === "23514");
  assert.equal(await one("select count(*)::int from public.trip_plans"), 0);
});

test("at most 3 plans wait at once", async () => {
  for (let i = 0; i < 3; i++) await plan(A);
  await assert.rejects(plan(A), (e) => status(e) === "PT429");
  // Another hiker isn't held up, and checking in frees a place.
  await plan(B);
  const first = await one("select id from public.trip_plans where owner_id = $1 order by created_at limit 1", [A]);
  await as(A, () => db.query("select public.check_in($1)", [first]));
  await plan(A);
});

test("at most 10 plans a day", async () => {
  for (let i = 0; i < 10; i++) {
    await plan(A);
    await db.query("update public.trip_plans set status = 'cancelled' where owner_id = $1", [A]);
  }
  await assert.rejects(plan(A), (e) => status(e) === "PT429");
  await db.query("update public.trip_plans set created_at = now() - interval '25 hours' where owner_id = $1", [A]);
  await plan(A);
});
