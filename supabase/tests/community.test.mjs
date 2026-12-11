// The community board's migration (Session W5A) on a real Postgres, as members, visitors, staff and the Edge Functions
// use it. Supabase's own parts are stood in for below.
import { before, beforeEach, test } from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { PGlite } from "@electric-sql/pglite";

const migration = (name) => readFileSync(new URL(`../migrations/${name}.sql`, import.meta.url), "utf8");
const user = (n) => `${String(n).repeat(8)}-1111-4111-8111-111111111111`;
const [ANN, BEN, CAT, DAN, US] = [1, 2, 3, 4, 5].map(user);
const ALL = [ANN, BEN, CAT, DAN, US];
const KEY = "k".repeat(40);
let db;

const rows = async (sql, args) => (await db.query(sql, args)).rows;
const one = async (sql, args) => Object.values((await rows(sql, args))[0] ?? {})[0];

async function as(who, block) {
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
const call = (who, name, args = {}) => as(who, () => {
  const names = Object.keys(args);
  return one(`select public.${name}(${names.map((n, i) => `${n} => $${i + 1}`).join(", ")})`, Object.values(args));
});
const refused = (promise, word) => assert.rejects(promise, (e) => { assert.equal(e.message, word); return true; });
const create = (who, title = "Show sunset times", more = {}) => call(who, "community_create", { kind: "idea", title, body: "On the hike page.", ...more });
const list = (who, args) => call(who, "community_list", args);
const read = (who, post) => call(who, "community_post", { post });
const idOf = async (who) => (await call(who, "community_me")).id;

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
    -- As Supabase does: everything new starts open to its API roles, and the migrations close it.
    alter default privileges in schema public grant all on tables to anon, authenticated, service_role;
    alter default privileges in schema public grant execute on functions to anon, authenticated, service_role;
  `);
  for (const name of ["20261206000200_profiles", "20261208000100_sync_items", "20261209000100_trip_reports",
    "20261210000100_photo_backups", "20261210000200_web_account", "20261210000300_community"]) {
    await db.exec(migration(name));
  }
});

beforeEach(async () => {
  await db.exec("delete from auth.users; delete from public.community_photo_purges;");
  for (const [i, u] of ALL.entries()) {
    await db.query("insert into auth.users values ($1, $2)", [u, `member${i}@example.com`]);
    await db.query("insert into public.profiles (user_id, display_name) values ($1, $2)", [u, ["Ann", "Ben", "Cat", "Dan", "James"][i]]);
  }
  await db.query("insert into public.community_members (user_id, staff) values ($1, true)", [US]);
});

test("anyone reads the board; only members write, and the tables themselves are closed", async () => {
  const id = await create(ANN, "  Show   sunset times ");
  const seen = await list(null);
  assert.equal(seen.posts.length, 1);
  assert.equal(seen.posts[0].title, "Show sunset times");
  assert.equal(seen.posts[0].votes, 1, "the author's own vote");
  assert.equal(seen.posts[0].voted, false);
  assert.equal((await read(null, id)).body, "On the hike page.");
  assert.equal((await read(null, id)).mine, false);
  await assert.rejects(create(null), /permission denied/);
  await assert.rejects(call(null, "community_vote", { post: id, vote: true }), /permission denied/);
  const tables = (await rows("select tablename from pg_tables where schemaname = 'public' and tablename like 'community%'")).map((r) => r.tablename);
  assert.equal(tables.length, 10);
  for (const who of [null, BEN]) for (const t of tables) {
    await assert.rejects(as(who, () => rows(`select * from public.${t}`)), /permission denied/, t);
  }
});

test("only the functions meant for the web can be called from it", async () => {
  const can = async (role) => (await rows(`select p.proname as name from pg_proc p join pg_namespace n on n.oid = p.pronamespace
    where n.nspname = 'public' and (p.proname like '%community%') and has_function_privilege('${role}', p.oid, 'execute') order by 1`)).map((r) => r.name);
  const open = ["community_list", "community_photo_purges_due", "community_photo_visible", "community_photos_purged", "community_post", "community_profile", "community_stop_emails"];
  assert.deepEqual(await can("anon"), open);
  assert.deepEqual(await can("authenticated"), [...open, "community_block", "community_create", "community_delete", "community_me", "community_moderate",
    "community_photo_reserve", "community_photo_stored", "community_queue", "community_reply", "community_report", "community_save", "community_vote"].sort());
  for (const f of ["claim_community_support", "done_community_support", "claim_community_notices", "done_community_notices", "community_picture_path"]) {
    assert.ok((await can("service_role")).includes(f), f);
  }
});

test("nothing the board sends carries an account's id or email", async () => {
  const id = await create(ANN);
  await call(BEN, "community_reply", { post: id, body: "Yes please" });
  await call(BEN, "community_save", { make_public: true, show_stats: ["hikes"] });
  await call(CAT, "community_block", { member_id: await idOf(BEN), blocked: true });
  await call(CAT, "community_report", { reason: "spam", post: id });
  await call(CAT, "community_report", { reason: "spam", member_id: await idOf(BEN) });
  await call(US, "community_moderate", { action: "ban", member_id: await idOf(ANN) });
  const all = JSON.stringify([
    await list(null), await list(CAT), await read(null, id), await read(CAT, id), await read(US, id), await call(CAT, "community_me"),
    await call(null, "community_profile", { member_id: await idOf(BEN) }), await call(US, "community_queue"),
  ]);
  for (const u of ALL) assert.ok(!all.includes(u), "an account id");
  assert.ok(!all.includes("@example.com"), "an email address");
});

test("names: one is needed to post, none can pass for us, and hidden characters go", async () => {
  const name = (who, text) => db.query("update public.profiles set display_name = $2 where user_id = $1", [who, text]);
  for (const bad of [null, "  ", "​", "Ridgeline GPS", "R i d g e-line support", "ridge​line"]) {
    await name(ANN, bad);
    await refused(create(ANN), "name");
    assert.equal((await call(ANN, "community_me")).named, false);
  }
  await name(ANN, "Ann");
  const id = await create(ANN);
  await name(ANN, "Ridgeline Support");
  assert.equal((await read(null, id)).author.name, "Member", "a later change is checked too");
  await name(ANN, "Ann ‮eve\nX");
  assert.equal((await read(null, id)).author.name, "Ann eve X");
  const ours = await create(US, "Welcome to the board");
  assert.deepEqual((await read(null, ours)).author, { name: "Ridgeline GPS", staff: true });
});

test("a post is checked, and five a day is the limit even if they're deleted", async () => {
  await refused(create(ANN, "Hi"), "text");
  await refused(create(ANN, "x".repeat(121)), "text");
  await refused(create(ANN, "Fine title", { body: " \n " }), "text");
  await refused(create(ANN, "Fine title", { kind: "rant" }), "text");
  await refused(create(ANN, "Fine title", { kind: null }), "text");
  for (let i = 0; i < 5; i++) await call(ANN, "community_delete", { post: await create(ANN) });
  await refused(create(ANN), "limit");
  await create(BEN);
  for (let i = 0; i < 6; i++) await create(US, "From us");
  await db.exec("update public.community_actions set at = at - interval '25 hours'");
  await create(ANN);
});

test("lists: by kind, status, votes, words and whose, twenty at a time", async () => {
  const bug = await create(ANN, "Crash on 100% zoom", { kind: "bug", app_version: "Outdoors 1.0" });
  const idea = await create(BEN, "Dark_mode maps");
  await call(CAT, "community_vote", { post: bug, vote: true });
  const ids = async (who, args) => (await list(who, args)).posts.map((p) => Number(p.id));
  assert.deepEqual(await ids(null), [Number(idea), Number(bug)]);
  assert.deepEqual(await ids(null, { sort: "votes" }), [Number(bug), Number(idea)]);
  assert.deepEqual(await ids(null, { kind: "bug" }), [Number(bug)]);
  assert.deepEqual(await ids(null, { search: "100%" }), [Number(bug)]);
  assert.deepEqual(await ids(null, { search: "k_m" }), [Number(idea)], "wildcards are plain characters");
  assert.deepEqual(await ids(null, { search: "0_" }), []);
  assert.deepEqual(await ids(ANN, { mine: true }), [Number(bug)]);
  assert.deepEqual(await ids(null, { mine: true }), []);
  await call(US, "community_moderate", { action: "status", post: idea, value: "planned" });
  assert.deepEqual(await ids(null, { status: "planned" }), [Number(idea)]);
  await refused(call(US, "community_moderate", { action: "status", post: idea, value: "maybe" }), "status");
  for (let i = 0; i < 20; i++) await create(US, `Number ${i}`);
  const first = await list(null);
  assert.equal(first.posts.length, 20);
  assert.equal(first.more, true);
  const second = await list(null, { skip: 20 });
  assert.equal(second.posts.length, 2);
  assert.equal(second.more, false);
  assert.equal(new Set([...first.posts, ...second.posts].map((p) => p.id)).size, 22);
});

test("one vote each, taken back, and gone with the member", async () => {
  const id = await create(ANN);
  assert.equal(await call(BEN, "community_vote", { post: id, vote: true }), 2);
  assert.equal(await call(BEN, "community_vote", { post: id, vote: true }), 2);
  assert.equal(await call(BEN, "community_vote", { post: id, vote: false }), 1);
  await call(BEN, "community_vote", { post: id, vote: true });
  await db.query("delete from auth.users where id = $1", [BEN]);
  assert.equal((await read(null, id)).votes, 1);
});

test("three members' reports hide a post until staff decide; the same people can't hide it again", async () => {
  const id = await create(ANN);
  await refused(call(ANN, "community_report", { reason: "spam", post: id }), "gone");
  await refused(call(BEN, "community_report", { reason: "meh", post: id }), "reason");
  await refused(call(BEN, "community_report", { reason: "spam" }), "reason");
  await call(BEN, "community_report", { reason: "spam", post: id });
  await call(BEN, "community_report", { reason: "offensive", post: id, note: "again" });
  await call(CAT, "community_report", { reason: "spam", post: id, note: "ads" });
  assert.ok(await read(null, id), "two people aren't three");
  await call(DAN, "community_report", { reason: "spam", post: id });
  assert.equal(await read(null, id), null);
  assert.equal((await list(null)).posts.length, 0);
  assert.equal((await read(ANN, id)).hidden, true, "its author still sees it, marked");
  await refused(call(BEN, "community_reply", { post: id, body: "x" }), "gone");
  await refused(call(BEN, "community_vote", { post: id, vote: true }), "gone");

  const queue = await call(US, "community_queue");
  assert.equal(queue.reports.length, 1);
  assert.deepEqual(queue.reports[0].said.map((s) => s.reason), ["spam", "spam", "spam"]);
  assert.equal(queue.reports[0].hidden, true);
  await call(US, "community_moderate", { action: "show", post: id });
  assert.ok(await read(null, id));
  assert.equal((await call(US, "community_queue")).reports.length, 0);
  for (const who of [BEN, CAT, DAN]) await call(who, "community_report", { reason: "spam", post: id });
  assert.ok(await read(null, id));

  const ours = await create(US, "News from us");
  for (const who of [BEN, CAT, DAN]) await call(who, "community_report", { reason: "spam", post: ours });
  assert.ok(await read(null, ours), "ours isn't hidden by reports");
});

test("a reported reply hides on its own", async () => {
  const id = await create(ANN);
  const reply = await call(BEN, "community_reply", { post: id, body: "Rude words" });
  for (const who of [ANN, CAT, DAN]) await call(who, "community_report", { reason: "offensive", reply });
  assert.equal((await read(null, id)).replies.length, 0);
  assert.equal((await read(BEN, id)).replies[0].hidden, true);
  assert.equal((await read(US, id)).replies.length, 1);
  assert.equal((await list(null)).posts[0].replies, 0);
  await call(US, "community_moderate", { action: "show", reply });
  assert.equal((await read(null, id)).replies.length, 1);
});

test("staff tools are for staff, and lock, merge and ban do what they say", async () => {
  const a = await create(ANN, "Sunset times");
  const b = await create(BEN, "Show the sunset");
  await call(CAT, "community_vote", { post: a, vote: true });
  await call(CAT, "community_vote", { post: b, vote: true });
  for (const action of ["hide", "lock", "merge", "status"]) {
    await assert.rejects(call(CAT, "community_moderate", { action, post: a, value: "1" }), /Staff only/);
  }
  await assert.rejects(call(CAT, "community_queue"), /Staff only/);
  await call(US, "community_moderate", { action: "lock", post: a });
  await refused(call(CAT, "community_reply", { post: a, body: "x" }), "locked");
  await call(US, "community_reply", { post: a, body: "Closing this." });
  await call(US, "community_moderate", { action: "unlock", post: a });

  await refused(call(US, "community_moderate", { action: "merge", post: b, value: String(b) }), "merge");
  await refused(call(US, "community_moderate", { action: "merge", post: b, value: "x1" }), "merge");
  await refused(call(US, "community_moderate", { action: "merge", post: b, value: "999999" }), "merge");
  await call(US, "community_moderate", { action: "merge", post: b, value: String(a) });
  const merged = await read(null, b);
  assert.deepEqual(merged.merged_into, { id: Number(a), title: "Sunset times" });
  assert.equal(merged.locked, true);
  assert.equal((await read(null, a)).votes, 3, "each voter counts once");
  assert.deepEqual((await list(null)).posts.map((p) => Number(p.id)), [Number(a)]);
  await refused(call(US, "community_moderate", { action: "merge", post: a, value: String(b) }), "merge");
  const c = await create(DAN, "When is sunset");
  await call(US, "community_moderate", { action: "merge", post: c, value: String(b) });
  assert.equal(Number((await read(null, c)).merged_into.id), Number(a), "into where that one went");

  const reply = await call(CAT, "community_reply", { post: a, body: "spam spam" });
  const cat = await idOf(CAT);
  await call(CAT, "community_save", { make_public: true });
  await call(US, "community_moderate", { action: "ban", member_id: cat, value: "hide" });
  assert.equal((await read(null, a)).replies.some((r) => r.id === reply), false);
  await refused(create(CAT), "banned");
  await refused(call(CAT, "community_reply", { post: a, body: "x" }), "banned");
  await refused(call(CAT, "community_report", { reason: "spam", post: a }), "banned");
  assert.equal(await call(null, "community_profile", { member_id: cat }), null);
  assert.deepEqual((await call(US, "community_queue")).banned.map((m) => m.id), [cat]);
  await call(US, "community_moderate", { action: "unban", member_id: cat });
  await create(CAT, "Back again");
  await refused(call(US, "community_moderate", { action: "ban", member_id: await idOf(US) }), "gone");
});

test("a public profile is off until turned on, and shows only the totals chosen", async () => {
  const send = (kind, uid, payload) => as(ANN, () => rows("insert into public.sync_items (kind, uid, payload) values ($1, $2, $3)", [kind, uid, JSON.stringify(payload)]));
  await send("recording", "h1", { name: "Secret spot", started: 1, distance: 5000, ascent: 100, moving: 60000, track: "x" });
  await send("recording", "h2", { name: "Other", started: 2, distance: 7000, ascent: 200, moving: 60000 });
  await send("trail", "t1", { lists: { DONE: 5 }, info: { name: "Bear Peak" } });
  await send("trail", "t2", { lists: { WISHLIST: 5 } });
  await db.query("update public.profiles set bio = 'Hi', avatar_path = user_id || '/avatar.jpg' where user_id = $1", [ANN]);
  const id = await create(ANN);
  const ann = await idOf(ANN);
  const author = (await read(null, id)).author;
  assert.deepEqual(author, { id: ann, name: "Ann" });
  assert.equal(await call(null, "community_profile", { member_id: ann }), null);
  assert.equal(await call("service_role", "community_picture_path", { member_id: ann }), null);

  await refused(call(ANN, "community_save", { show_stats: ["weight"] }), "stats");
  await call(ANN, "community_save", { make_public: true, show_stats: ["hikes", "distance", "done"] });
  const p = await call(null, "community_profile", { member_id: ann });
  assert.deepEqual(p.stats, { hikes: 2, distance: 12000, done: 1 });
  assert.equal(p.bio, "Hi");
  assert.ok(p.picture > 0);
  assert.equal(p.posts.length, 1);
  assert.ok(!/Secret|Bear Peak/.test(JSON.stringify(p)));
  assert.equal((await read(null, id)).author.public, true);
  assert.equal(await call("service_role", "community_picture_path", { member_id: ann }), `${ANN}/avatar.jpg`);
  await assert.rejects(call(BEN, "community_picture_path", { member_id: ann }), /permission denied/);

  await call(ANN, "community_save", { make_public: false });
  assert.equal(await call(null, "community_profile", { member_id: ann }), null);
  assert.deepEqual((await call(ANN, "community_me")).stats, ["hikes", "distance", "done"], "the choice is kept");
  await db.query("update public.profiles set display_name = null where user_id = $1", [BEN]);
  await refused(call(BEN, "community_save", { make_public: true }), "name");
});

test("blocking hides a member's posts from the one who blocked, and nobody else", async () => {
  const id = await create(ANN);
  const ann = await idOf(ANN);
  await call(BEN, "community_block", { member_id: ann, blocked: true });
  await call(BEN, "community_block", { member_id: ann, blocked: true });
  assert.equal((await list(BEN)).posts.length, 0);
  assert.equal((await read(BEN, id)).author.blocked, true);
  assert.equal((await list(CAT)).posts.length, 1);
  assert.equal((await read(ANN, id)).author.blocked, undefined, "and isn't told");
  assert.deepEqual((await call(BEN, "community_me")).blocked, [{ id: ann, name: "Ann" }]);
  await refused(call(ANN, "community_block", { member_id: ann, blocked: true }), "gone");
  await call(BEN, "community_block", { member_id: ann, blocked: false });
  assert.equal((await list(BEN)).posts.length, 1);
});

const P = (n) => `aaaaaaaa-0000-4000-8000-00000000000${n}`;
async function photo(who, n) {
  await call(who, "community_photo_reserve", { photo: P(n), bytes: 1000 });
  assert.equal(await call(who, "community_photo_stored", { photo: P(n) }), true);
}

test("photos: the member's own, four at most, shown only while their post is, and their files queued when gone", async () => {
  for (let n = 1; n <= 6; n++) await photo(ANN, n);
  await refused(call(BEN, "community_photo_reserve", { photo: P(1), bytes: 5 }), "photos");
  assert.equal(await call(BEN, "community_photo_stored", { photo: P(1) }), false);
  const visible = (who, n) => call(who, "community_photo_visible", { photo: P(n) });
  assert.equal(await visible(null, 1), false, "not before it's posted");
  await refused(create(BEN, "Not mine", { photos: [P(1)] }), "photos");
  await refused(create(ANN, "Too many", { photos: [1, 2, 3, 4, 5].map(P) }), "photos");
  const id = await create(ANN, "With photos", { photos: [P(2), P(1)] });
  assert.deepEqual((await read(null, id)).photos, [P(2), P(1)], "in the order given");
  await refused(create(ANN, "Used already", { photos: [P(1)] }), "photos");
  const reply = await call(ANN, "community_reply", { post: id, body: "More", photos: [P(3)] });
  assert.equal(await visible(null, 1), true);
  assert.equal(await visible(null, 3), true);
  await call(US, "community_moderate", { action: "hide", reply });
  assert.equal(await visible(null, 3), false);
  assert.equal(await visible(US, 3), true);
  await call(US, "community_moderate", { action: "hide", post: id });
  assert.equal(await visible(null, 1), false);
  await assert.rejects(call(BEN, "community_delete", { post: id }), /gone/);
  await call(ANN, "community_delete", { post: id });
  const due = async () => (await as(null, () => rows("select * from public.community_photo_purges_due($1)", [KEY]))).map((r) => r.community_photo_purges_due).sort();
  assert.deepEqual(await due(), [P(1), P(2), P(3)]);
  await assert.rejects(as(null, () => rows("select * from public.community_photo_purges_due('wrong')")), /Not allowed/);
  await call(null, "community_photos_purged", { worker_key: KEY, ids: [P(1), P(2), P(3)] });
  await db.query("update public.community_photos set created_at = now() - interval '2 days' where id = $1", [P(4)]);
  await one("select public.purge_community()");
  assert.deepEqual(await due(), [P(4)], "sent but never posted");
});

test("deleting an account takes its posts, replies, votes, photos and reports, and leaves the rest", async () => {
  const mine = await create(ANN);
  const other = await create(BEN, "Ben's idea");
  await photo(ANN, 1);
  await call(ANN, "community_reply", { post: other, body: "Nice", photos: [P(1)] });
  await call(ANN, "community_vote", { post: other, vote: true });
  await call(ANN, "community_report", { reason: "spam", post: other });
  await call(ANN, "community_block", { member_id: await idOf(BEN), blocked: true });
  await call(BEN, "community_reply", { post: mine, body: "Hello" });
  await db.query("delete from auth.users where id = $1", [ANN]);
  assert.equal(await read(null, mine), null);
  const left = await read(null, other);
  assert.equal(left.replies.length, 0);
  assert.equal(left.votes, 1);
  assert.equal(await one("select count(*)::int from public.community_photo_purges"), 1);
  for (const t of ["reports", "blocks", "photos"]) assert.equal(await one(`select count(*)::int from public.community_${t}`), 0, t);
});

const support = () => call("service_role", "claim_community_support");
const notices = () => as("service_role", () => rows("select * from public.claim_community_notices()"));

test("support hears about new posts and reports, once, in one email an hour", async () => {
  const id = await create(ANN, "Crash on start", { kind: "bug", app_version: "Outdoors 1.0" });
  await create(US, "Not news to us");
  await call(BEN, "community_report", { reason: "spam", post: id, note: "looks odd" });
  const first = await support();
  assert.deepEqual(first.posts.map((p) => [p.title, p.author, p.app_version]), [["Crash on start", "Ann", "Outdoors 1.0"]]);
  assert.deepEqual(first.reports.map((r) => [r.about, r.reason, r.note, r.text]), [["post", "spam", "looks odd", "Crash on start"]]);
  assert.equal(await support(), null, "claimed");
  await call("service_role", "done_community_support", { posts: first.posts.map((p) => p.id), reports: first.reports.map((r) => r.id) });
  await create(BEN, "Another one");
  assert.equal(await support(), null, "within the hour");
  await db.exec("update public.community_posts set emailed_at = emailed_at - interval '2 hours' where isfinite(emailed_at); update public.community_reports set emailed_at = emailed_at - interval '2 hours'");
  assert.deepEqual((await support()).posts.map((p) => p.title), ["Another one"]);
});

test("members hear about replies only if they asked, in one email, and the link stops them", async () => {
  const id = await create(ANN);
  await call(BEN, "community_reply", { post: id, body: "Before" });
  assert.equal((await notices()).length, 0);
  await call(ANN, "community_save", { email_replies: true });
  await call(ANN, "community_reply", { post: id, body: "My own" });
  await call(BEN, "community_reply", { post: id, body: "One" });
  const rude = await call(CAT, "community_reply", { post: id, body: "Two" });
  await call(DAN, "community_reply", { post: id, body: "Three" });
  await call(US, "community_moderate", { action: "hide", reply: rude });
  await call(US, "community_moderate", { action: "status", post: id, value: "planned" });
  const [n, ...more] = await notices();
  assert.equal(more.length, 0);
  assert.equal(n.email, "member0@example.com");
  assert.equal(n.status, "planned");
  assert.equal(n.replies, 2, "not the hidden one");
  assert.equal((await notices()).length, 0, "claimed");
  await call("service_role", "done_community_notices", { ids: n.ids });
  await call(BEN, "community_reply", { post: id, body: "Four" });
  assert.equal((await notices()).length, 0, "within the hour");
  await db.exec("update public.community_notices set emailed_at = emailed_at - interval '2 hours'");
  await call(ANN, "community_block", { member_id: await idOf(BEN), blocked: true });
  await call(BEN, "community_reply", { post: id, body: "Five" });
  const [again] = await notices();
  assert.equal(again.replies, 1, "nothing from someone they blocked");
  assert.equal(again.status, null);
  await db.exec("update public.community_notices set claimed_until = null");
  assert.equal(await call(null, "community_stop_emails", { token: P(1) }), false);
  assert.equal(await call(null, "community_stop_emails", { token: n.stop_token }), true);
  assert.equal((await notices()).length, 0);
  assert.equal((await call(ANN, "community_me")).reply_emails, false);
});

test("the board's emails stop at their share of the day", async () => {
  await call(ANN, "community_save", { email_replies: true });
  const post = await create(ANN);
  await db.query(`insert into public.community_notices (user_id, post_id, emailed_at) select $1, $2, now() - interval '2 hours' - n * interval '1 minute' from generate_series(1, 40) n`, [ANN, post]);
  await call(BEN, "community_reply", { post, body: "Waits" });
  assert.equal((await notices()).length, 0);
  await db.exec("update public.community_notices set emailed_at = emailed_at - interval '1 day'");
  assert.equal((await notices()).length, 1);
});
