// A real Postgres with the project's migrations, for the board's and the messages' tests. Supabase's own parts are stood
// in for below. Importing this sets it up before the file's tests, with five members before each.
import { before, beforeEach } from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { PGlite } from "@electric-sql/pglite";

const migration = (name) => readFileSync(new URL(`../migrations/${name}.sql`, import.meta.url), "utf8");
const user = (n) => `${String(n).repeat(8)}-1111-4111-8111-111111111111`;
export const [ANN, BEN, CAT, DAN, US] = [1, 2, 3, 4, 5].map(user);
export const ALL = [ANN, BEN, CAT, DAN, US];
export const KEY = "k".repeat(40);
export let db;

export const rows = async (sql, args) => (await db.query(sql, args)).rows;
export const one = async (sql, args) => Object.values((await rows(sql, args))[0] ?? {})[0];

export async function as(who, block) {
  await db.query("select set_config('test.uid', $1, false)", [ALL.includes(who) ? who : ""]);
  await db.exec(`set role ${ALL.includes(who) ? "authenticated" : who ?? "anon"}`);
  try {
    return await block();
  } finally {
    await db.exec("reset role");
    await db.query("select set_config('test.uid', '', false)");
  }
}

/** Calls public.<name> as [who] with named arguments, as PostgREST does. */
export const call = (who, name, args = {}) => as(who, () => {
  const names = Object.keys(args);
  return one(`select public.${name}(${names.map((n, i) => `${n} => $${i + 1}`).join(", ")})`, Object.values(args));
});
export const refused = (promise, word) => assert.rejects(promise, (e) => { assert.equal(e.message, word); return true; });
export const idOf = async (who) => (await call(who, "community_me")).id;

before(async () => {
  db = new PGlite();
  await db.exec(`
    create role anon; create role authenticated; create role service_role;
    create schema auth; create schema vault; create schema cron; create schema storage;
    grant usage on schema auth, public to anon, authenticated, service_role;
    create table auth.users (id uuid primary key, email text);
    create function auth.uid() returns uuid language sql stable as $$ select nullif(current_setting('test.uid', true), '')::uuid $$;
    create table vault.decrypted_secrets (name text, decrypted_secret text);
    insert into vault.decrypted_secrets values ('ridgeline_reports_worker_key', '${KEY}');
    create function cron.schedule(a text, b text, c text) returns void language sql as $$ $$;
    create table storage.buckets (id text primary key, name text, public boolean, file_size_limit bigint, allowed_mime_types text[]);
    create table storage.objects (bucket_id text, name text);
    create function storage.foldername(name text) returns text[] language sql as $$ select string_to_array(name, '/') $$;
    create table public.entitlements (user_id uuid primary key references auth.users on delete cascade, pro_until timestamptz not null);
    -- As the Live Locator migration has it (that migration needs pgcrypto, which PGlite lacks).
    create function public.is_pro() returns boolean language sql stable security definer set search_path = ''
      as $$ select exists (select 1 from public.entitlements e where e.user_id = auth.uid() and e.pro_until > now()) $$;
    -- As Supabase does: everything new starts open to its API roles, and the migrations close it.
    alter default privileges in schema public grant all on tables to anon, authenticated, service_role;
    alter default privileges in schema public grant execute on functions to anon, authenticated, service_role;
  `);
  for (const name of ["20261206000200_profiles", "20261208000100_sync_items", "20261209000100_trip_reports",
    "20261210000100_photo_backups", "20261210000200_web_account", "20261210000300_community", "20261211000100_messages", "20261216000100_group_hikes", "20261218000100_guardian_places", "20261218000200_outdoors_quota",
    "20261219000100_guardian_warning_previews"]) {
    await db.exec(migration(name));
  }
});

beforeEach(async () => {
  await db.exec("delete from auth.users; delete from public.community_photo_purges; delete from public.community_conversations;");
  for (const [i, u] of ALL.entries()) {
    await db.query("insert into auth.users values ($1, $2)", [u, `member${i}@example.com`]);
    await db.query("insert into public.profiles (user_id, display_name) values ($1, $2)", [u, ["Ann", "Ben", "Cat", "Dan", "James"][i]]);
  }
  await db.query("insert into public.community_members (user_id, staff) values ($1, true)", [US]);
});
