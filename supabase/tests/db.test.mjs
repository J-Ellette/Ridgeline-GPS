// The sync, photo backup and web account migrations on a real Postgres, as members use them: signed in,
// through row-level security. Supabase's own parts (auth, vault, cron, its roles) are stood in for below.
import { before, beforeEach, test } from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { PGlite } from "@electric-sql/pglite";

const migration = (name) => readFileSync(new URL(`../migrations/${name}.sql`, import.meta.url), "utf8");
const A = "11111111-1111-4111-8111-111111111111";
const B = "22222222-2222-4222-8222-222222222222";
const KEY = "k".repeat(40);
let db;

const rows = async (sql, args) => (await db.query(sql, args)).rows;
const one = async (sql, args) => Object.values((await rows(sql, args))[0] ?? {})[0];

/** Runs [block] as a signed-in member, as PostgREST does. */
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

/** Sends things as the app does (an upsert); returns the uids that were saved. */
const send = (kind, uids, payload = (uid) => ({ name: uid }), deleted = false) => rows(
  `insert into public.sync_items (kind, uid, payload, deleted)
   select $1, u.uid, case when $3 then null else u.payload end, $3 from jsonb_to_recordset($2::jsonb) u(uid text, payload jsonb)
   on conflict (user_id, kind, uid) do update set kind = excluded.kind, uid = excluded.uid, payload = excluded.payload, deleted = excluded.deleted
   returning uid`,
  [kind, JSON.stringify(uids.map((uid) => ({ uid, payload: payload(uid) }))), deleted],
).then((r) => r.map((x) => x.uid));

const ids = (from, to) => Array.from({ length: to - from + 1 }, (_, i) => `h${String(from + i).padStart(3, "0")}`);
const pro = (user, until) => db.query(
  "insert into public.entitlements (user_id, pro_until) values ($1, $2::timestamptz) on conflict (user_id) do update set pro_until = excluded.pro_until", [user, until]);
const daysAgo = (n) => new Date(Date.now() - n * 86_400_000).toISOString();
const allowance = (user) => as(user, () => one("select public.sync_allowance()"));

before(async () => {
  db = new PGlite();
  await db.exec(`
    create role anon; create role authenticated; create role service_role;
    create schema auth; create schema vault; create schema cron;
    grant usage on schema auth, public to anon, authenticated;
    create table auth.users (id uuid primary key);
    create function auth.uid() returns uuid language sql stable as $$ select nullif(current_setting('test.uid', true), '')::uuid $$;
    create table vault.decrypted_secrets (name text, decrypted_secret text);
    insert into vault.decrypted_secrets values ('ridgeline_reports_worker_key', '${KEY}');
    create table cron.job (name text, schedule text, command text);
    create function cron.schedule(a text, b text, c text) returns void language sql as $$ insert into cron.job values (a, b, c) $$;
    create table public.entitlements (user_id uuid primary key references auth.users on delete cascade, pro_until timestamptz not null);
    -- As Supabase does: every new table starts open to its API roles, and the migrations close it.
    alter default privileges in schema public grant all on tables to anon, authenticated, service_role;
    insert into auth.users values ('${A}'), ('${B}');
  `);
  await db.exec(migration("20261208000100_sync_items"));
  // A thing saved before the limit existed keeps its place.
  await as(A, () => send("route", ["old"]));
  await db.exec(migration("20261209000100_trip_reports"));
  await db.exec(migration("20261210000100_photo_backups"));
  const before = await one("select updated_at::text from public.sync_items");
  await db.exec(migration("20261210000200_web_account"));
  assert.equal(await one("select updated_at::text from public.sync_items"), before, "phones aren't made to read everything again");
  assert.equal(await one("select saved_at = updated_at from public.sync_items"), true);
});

beforeEach(async () => {
  await db.exec("delete from public.sync_items; delete from public.photo_backups; delete from public.photo_backup_purges; delete from public.photo_backup_tombstones; delete from public.entitlements;");
});

test("Free keeps the first 100 hikes; the rest of a batch is skipped, not refused", async () => {
  await as(A, async () => {
    assert.equal((await send("recording", ids(1, 98))).length, 98);
    assert.deepEqual(await send("recording", ids(99, 103)), ["h099", "h100"]);
    assert.deepEqual(await send("recording", ["h200"]), []);
    assert.deepEqual(await send("recording", ["h050"], () => ({ name: "renamed" })), ["h050"], "what's synced can still change");
    assert.equal((await send("route", ["r1"])).length, 1, "routes have their own 100");
    assert.equal((await send("place", ids(1, 150))).length, 150, "places aren't limited");
  });
  assert.equal((await as(B, () => send("recording", ["h200"]))).length, 1, "each member has their own");
  // Deleting makes room, and the one that comes back after deletion goes to the end.
  await as(A, async () => {
    assert.deepEqual(await send("recording", ["h001"], undefined, true), ["h001"]);
    assert.deepEqual(await send("recording", ["h101"]), ["h101"]);
    assert.deepEqual(await send("recording", ["h001"]), [], "full again");
  });
});

test("when Pro ends the hikes past 100 are paused, kept, and come back with Pro", async () => {
  await pro(A, "infinity");
  await as(A, async () => { await send("recording", ids(1, 60)); await send("recording", ids(61, 130)); });
  assert.deepEqual((await allowance(A)).paused, []);
  await pro(A, daysAgo(1));
  const a = await allowance(A);
  assert.equal(a.pro, false);
  assert.equal(a.recordings, 130);
  assert.deepEqual(a.paused.map((p) => p.uid).sort(), ids(101, 130));
  await as(A, async () => {
    assert.deepEqual(await send("recording", ["h005", "h120"], () => ({ name: "x" })), ["h005"], "a paused one doesn't change");
    assert.equal(await one("select payload ->> 'name' from public.sync_items where uid = 'h120'"), "h120", "but is kept, and still its owner's to read");
    assert.deepEqual(await send("recording", ["h130"], undefined, true), ["h130"], "and can be deleted");
  });
  await pro(A, "infinity");
  assert.deepEqual((await allowance(A)).paused, []);
  assert.deepEqual(await as(A, () => send("recording", ["h120"], () => ({ name: "y" }))), ["h120"]);
});

test("a year after Pro ended, only what's past the limit goes, without tombstones", async () => {
  await pro(A, "infinity");
  await pro(B, "infinity");
  for (const u of [A, B]) await as(u, async () => { await send("recording", ids(1, 110)); await send("place", ids(1, 120)); });
  await pro(A, daysAgo(366));
  await pro(B, daysAgo(364));
  assert.equal(await one("select public.purge_lapsed_sync_items()"), 10);
  assert.equal(await one("select count(*)::int from public.sync_items where user_id = $1 and kind = 'recording'", [A]), 100);
  assert.equal(await one("select count(*)::int from public.sync_items where user_id = $1 and kind = 'place'", [A]), 120);
  assert.equal(await one("select count(*)::int from public.sync_items where user_id = $1 and kind = 'recording'", [B]), 110);
  assert.equal(await one("select count(*)::int from public.sync_items where deleted"), 0);
  assert.equal(await one("select public.purge_lapsed_sync_items()"), 0);
});

test("a phone without a state's trail file doesn't lose the trail's name or a hike's places", async () => {
  await as(A, async () => {
    await send("trail", ["t1"], () => ({ trail: "t1", lists: { WISHLIST: 1 }, info: { name: "Bear Peak" } }));
    await send("trail", ["t1"], () => ({ trail: "t1", lists: { DONE: 2 } }));
    const p = await one("select payload from public.sync_items where uid = 't1'");
    assert.deepEqual(p, { trail: "t1", lists: { DONE: 2 }, info: { name: "Bear Peak" } });
    await send("recording", ["h1"], () => ({ name: "a", story: { places: [1] } }));
    await send("recording", ["h1"], () => ({ name: "b" }));
    assert.deepEqual((await one("select payload from public.sync_items where uid = 'h1'")).story, { places: [1] });
  });
});

test("a hike's summary leaves out the track; the account page adds up totals and lists what's done", async () => {
  const now = Date.now();
  const hike = (distance, started) => () => ({ name: "Hike", started, distance, ascent: 100, moving: 3_600_000, track: "x".repeat(5000), markers: [], line: "abc" });
  await as(A, async () => {
    await send("recording", ["h1"], hike(5000, now));
    await send("recording", ["h2"], hike(7000, now - 400 * 86_400_000));
    await send("trail", ["t1"], () => ({ lists: { DONE: 5 }, info: { name: "First" } }));
    await send("trail", ["t2"], () => ({ lists: { DONE: 9 } }));
    await send("trail", ["t3"], () => ({ lists: { WISHLIST: 9 } }));
    assert.deepEqual(Object.keys(await one("select summary from public.sync_items where uid = 'h1'")).sort(), ["ascent", "distance", "line", "moving", "name", "started"]);
    const w = await one("select public.web_account('America/Denver')");
    assert.equal(w.plan, "free");
    assert.deepEqual(w.totals.all, { hikes: 2, climb: 200, moving: 7_200_000, distance: 12_000 });
    assert.equal(w.totals.year.hikes, 1);
    assert.deepEqual(w.done.map((d) => [d.trail, d.info?.name ?? null]), [["t2", null], ["t1", "First"]]);
    assert.equal((await one("select public.web_account('Not/AZone')")).totals.all.hikes, 2);
  });
  await as(B, async () => {
    const w = await one("select public.web_account()");
    assert.equal(w.totals.all.hikes, 0, "nobody sees another member's");
    assert.equal(w.synced, false);
    assert.equal((await rows("select * from public.sync_items")).length, 0);
  });
  await pro(B, "infinity");
  assert.equal((await as(B, () => one("select public.web_account()"))).plan, "lifetime");
  await assert.rejects(as(null, () => one("select public.web_account()")), /permission denied/);
  await assert.rejects(as(A, () => one("select * from public.sync_items_past_limit($1)", [B])), /permission denied/);
});

// --- Photo backup (Session W3) -----------------------------------------------------------------------------

const P1 = "aaaaaaaa-0000-4000-8000-000000000001";
const P2 = "aaaaaaaa-0000-4000-8000-000000000002";
const reserve = (uid, hike = "h1", bytes = 1000) => rows(
  "select * from public.reserve_photo_backup($1, $2, $3, 'image/jpeg', now(), 40, -105, 'CAMERA')", [uid, hike, bytes]);

test("photo backup: Pro and a synced hike, only its owner's, gone with the hike", async () => {
  await as(A, () => send("recording", ["h1"]));
  await assert.rejects(as(A, () => reserve(P1)), /needs Pro/);
  await pro(A, "infinity");
  await assert.rejects(as(A, () => reserve(P1, "nope")), /Sync the hike first/);
  await as(A, async () => {
    assert.deepEqual(await reserve(P1), [{ user_id: A, already: false }]);
    assert.equal((await rows("select * from public.photo_backup_file($1)", [P1])).length, 0, "not until it's stored");
    await one("select public.photo_backup_stored($1)", [P1]);
    assert.deepEqual(await reserve(P1), [{ user_id: A, already: true }]);
    assert.equal((await rows("select * from public.photo_backup_file($1)", [P1])).length, 1);
    assert.deepEqual(await rows("select photos::int, bytes::int from public.photo_backup_usage()"), [{ photos: 1, bytes: 1000 }]);
  });
  await pro(B, "infinity");
  await as(B, async () => {
    assert.equal((await rows("select uid from public.photo_backups")).length, 0);
    assert.equal((await rows("select * from public.photo_backup_file($1)", [P1])).length, 0);
  });
  await as(A, () => send("recording", ["h1"], undefined, true));
  assert.equal(await one("select count(*)::int from public.photo_backups"), 0);
  assert.deepEqual(await as(null, () => rows("select * from public.photo_backup_purges_due($1)", [KEY])), [{ photo_backup_purges_due: `${A}/${P1}` }]);
  await assert.rejects(as(null, () => rows("select * from public.photo_backup_purges_due('wrong')")), /Not allowed/);
});

test("photo backup: the cap, deletions, and the year after Pro", async () => {
  await pro(A, "infinity");
  await as(A, async () => { await send("recording", ["h1"]); await reserve(P1); await one("select public.photo_backup_stored($1)", [P1]); });
  await db.query("alter table public.photo_backups drop constraint photo_backups_bytes_check");
  await db.query("update public.photo_backups set bytes = public.photo_backup_cap() - 500");
  await assert.rejects(as(A, () => reserve(P2)), /storage is full/);
  await as(A, async () => {
    assert.equal(await one("select public.delete_photo_backups(array[$1]::uuid[])", [P1]), 1);
    assert.deepEqual(await rows("select uid from public.photo_backup_tombstones"), [{ uid: P1 }]);
    await reserve(P2); await one("select public.photo_backup_stored($1)", [P2]);
  });
  await pro(A, daysAgo(364));
  assert.equal(await one("select public.purge_lapsed_photo_backups()"), 0);
  await pro(A, daysAgo(366));
  assert.equal(await one("select public.purge_lapsed_photo_backups()"), 1);
  assert.equal(await one("select count(*)::int from public.photo_backup_tombstones"), 1, "the purge leaves no marker that would delete phone copies");
});
