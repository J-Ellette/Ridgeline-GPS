// Group hikes (Session X4) on a real Postgres, as members call them.
import { test } from "node:test";
import assert from "node:assert/strict";
import { ANN, BEN, CAT, DAN, US, as, call, db, one, refused, rows } from "./setup.mjs";

const ROUTE = JSON.stringify([[-105.10, 39.30], [-105.09, 39.31], [-105.08, 39.32]]);
const pro = (who) => db.query("insert into public.entitlements values ($1, now() + interval '30 days') on conflict do nothing", [who]);
const start = (who, more = {}) =>
  call(who, "group_start", { title: "Devils Head", route: ROUTE, trail_id: "osm-1", hours: 8, display_name: "Ann", ...more });
const codeOf = (id) => one("select invite_code from public.group_hikes where id = $1", [id]);
const join = (who, code, name = "Ben") => call(who, "group_join", { code, display_name: name });
const state = (who, grp) => call(who, "group_state", { grp });
const send = (who, grp, at = "now()", lat = 39.305, lon = -105.095) =>
  as(who, () => one(`select public.group_position($1, ${at}, $2, $3, 5)`, [grp, lat, lon]));

/** Ann (Pro) leads; Ben joins. */
async function group() {
  await pro(ANN);
  const id = await start(ANN);
  await join(BEN, await codeOf(id));
  return id;
}

test("starting needs Pro and sign-in; joining doesn't need Pro", async () => {
  await refused(start(ANN), "pro");
  await assert.rejects(call(null, "group_start", { title: "x", route: ROUTE, trail_id: null, hours: 8, display_name: "A" }), /permission denied/);
  await pro(ANN);
  const id = await start(ANN);
  const code = await codeOf(id);
  assert.match(code, /^[A-HJKMNP-Z2-9]{8}$/);
  assert.equal(await join(BEN, code.toLowerCase().slice(0, 4) + "-" + code.slice(4)), id, "dash and case don't matter");
  assert.equal(await join(BEN, code), id, "joining twice is fine");
  await refused(join(CAT, "AAAA-AAAA"), "gone");
  await assert.rejects(call(null, "group_join", { code, display_name: "X" }), /permission denied/);
});

test("checks on the hike's length, title and line", async () => {
  await pro(ANN);
  await refused(start(ANN, { hours: 0 }), "hours");
  await refused(start(ANN, { hours: 73 }), "hours");
  await refused(start(ANN, { title: "" }), "group");
  await refused(start(ANN, { route: JSON.stringify([[-105, 39]]) }), "group");
  await refused(start(ANN, { display_name: "" }), "group");
  assert.equal(await one("select count(*)::int from public.group_hikes"), 0);
});

test("one open group at a time", async () => {
  const id = await group();
  await refused(start(ANN), "busy");
  await pro(BEN);
  await refused(start(BEN), "busy");
  await pro(CAT);
  const other = await start(CAT, { display_name: "Cat" });
  await refused(join(BEN, await codeOf(other)), "busy");
  await call(BEN, "group_leave", { grp: id });
  assert.equal(await join(BEN, await codeOf(other)), other);
  assert.equal(await call(BEN, "group_mine"), other);
  assert.equal(await call(DAN, "group_mine"), null);
});

test("members see each other's newest position; others see nothing", async () => {
  const id = await group();
  await send(ANN, id, "now() - interval '2 minutes'", 39.30, -105.10);
  await send(BEN, id);
  await send(BEN, id, "now() - interval '5 minutes'", 1, 1);
  const seen = await state(ANN, id);
  assert.equal(seen.me, ANN);
  assert.equal(seen.leader, ANN);
  assert.equal(seen.title, "Devils Head");
  assert.equal(seen.route.length, 3);
  assert.equal(seen.ended_at, null);
  assert.deepEqual(seen.members.map((m) => m.name), ["Ann", "Ben"]);
  assert.equal(seen.members[1].position.lat, 39.305, "an older fix doesn't replace a newer one");
  assert.equal(await state(CAT, id), null);
  assert.equal(await state(null, id).catch(() => "refused"), "refused");
  await assert.rejects(send(CAT, id), /gone/);
  await assert.rejects(send(BEN, id, "now() + interval '1 hour'"), /time/);
  await assert.rejects(send(BEN, id, "now()", 91), /place/);
  for (const table of ["group_hikes", "group_members", "group_positions"]) {
    await assert.rejects(as(BEN, () => rows(`select * from public.${table}`)), /permission denied/);
  }
});

test("leaving takes your position with you; the leader leaving ends it", async () => {
  const id = await group();
  await send(BEN, id);
  await call(BEN, "group_leave", { grp: id });
  assert.equal(await state(BEN, id), null);
  assert.deepEqual((await state(ANN, id)).members.map((m) => m.name), ["Ann"]);
  assert.equal(await one("select count(*)::int from public.group_positions where user_id = $1", [BEN]), 0);
  assert.equal(await join(BEN, await codeOf(id), "Benjamin"), id, "can come back");
  await send(BEN, id);
  await call(ANN, "group_leave", { grp: id });
  const ended = await state(BEN, id);
  assert.notEqual(ended.ended_at, null);
  assert.equal(await one("select count(*)::int from public.group_positions"), 0);
  await refused(join(CAT, await codeOf(id)), "gone");
});

test("only the leader ends, removes and drops the regroup point", async () => {
  const id = await group();
  await join(CAT, await codeOf(id), "Cat");
  await refused(call(BEN, "group_end", { grp: id }), "leader");
  await refused(call(BEN, "group_remove", { grp: id, member: CAT }), "leader");
  await refused(call(BEN, "group_regroup", { grp: id, lat: 39.31, lon: -105.09, name: "Saddle" }), "leader");
  await refused(call(ANN, "group_remove", { grp: id, member: ANN }), "leader");

  await call(ANN, "group_regroup", { grp: id, lat: 39.31, lon: -105.09, name: " Saddle " });
  const r = (await state(BEN, id)).regroup;
  assert.deepEqual([r.lat, r.lon, r.name], [39.31, -105.09, "Saddle"]);
  await call(ANN, "group_regroup", { grp: id, lat: null, lon: null, name: null });
  assert.equal((await state(BEN, id)).regroup, null);

  await send(CAT, id);
  await call(ANN, "group_remove", { grp: id, member: CAT });
  assert.equal(await state(CAT, id), null);
  await refused(join(CAT, await codeOf(id), "Cat"), "removed");
  assert.equal(await one("select count(*)::int from public.group_positions where user_id = $1", [CAT]), 0);

  await send(BEN, id);
  await call(ANN, "group_end", { grp: id });
  const ended = await state(BEN, id);
  assert.notEqual(ended.ended_at, null);
  assert.ok(ended.members.every((m) => m.position === null));
  await assert.rejects(send(BEN, id), /gone/);
  await refused(call(ANN, "group_regroup", { grp: id, lat: 39.31, lon: -105.09, name: null }), "leader");
});

test("at most 20 at once", async () => {
  await pro(ANN);
  const id = await start(ANN);
  const code = await codeOf(id);
  const others = Array.from({ length: 20 }, (_, i) => `${String(i).padStart(8, "0")}-2222-4222-8222-222222222222`);
  for (const u of others) await db.query("insert into auth.users values ($1, null)", [u]);
  for (const u of others.slice(0, 19)) {
    await db.query("select set_config('test.uid', $1, false)", [u]);
    await db.exec("set role authenticated");
    await db.query("select public.group_join($1, 'Hiker')", [code]);
    await db.exec("reset role");
  }
  await db.query("select set_config('test.uid', $1, false)", [others[19]]);
  await db.exec("set role authenticated");
  await assert.rejects(db.query("select public.group_join($1, 'Hiker')", [code]), /full/);
  await db.exec("reset role");
  await db.query("select set_config('test.uid', '', false)");
});

test("time running out stops sharing; the clean-up deletes positions, then the group a day later", async () => {
  const id = await group();
  await send(BEN, id);
  await db.query("update public.group_hikes set starts_at = now() - interval '9 hours', ends_at = now() - interval '1 minute' where id = $1", [id]);
  const over = await state(ANN, id);
  assert.notEqual(over.ended_at, null);
  assert.ok(over.members.every((m) => m.position === null));
  await assert.rejects(send(BEN, id), /gone/);
  assert.equal(await call(ANN, "group_mine"), null);
  await db.exec("select public.purge_group_hikes()");
  assert.equal(await one("select count(*)::int from public.group_positions"), 0);
  assert.equal(await one("select count(*)::int from public.group_hikes"), 1);
  await db.query("update public.group_hikes set starts_at = now() - interval '2 days', ends_at = now() - interval '25 hours' where id = $1", [id]);
  await db.exec("select public.purge_group_hikes()");
  assert.equal(await one("select count(*)::int from public.group_hikes"), 0);
  await assert.rejects(as(BEN, () => one("select public.purge_group_hikes()")), /permission denied/);
});

test("deleting an account takes its groups and memberships with it", async () => {
  const id = await group();
  await send(BEN, id);
  await db.query("delete from auth.users where id = $1", [BEN]);
  assert.deepEqual((await state(ANN, id)).members.map((m) => m.name), ["Ann"]);
  await db.query("delete from auth.users where id = $1", [ANN]);
  assert.equal(await one("select count(*)::int from public.group_hikes"), 0);
  void US;
});
