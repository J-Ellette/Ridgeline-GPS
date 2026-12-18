import test from "node:test";
import assert from "node:assert/strict";
import { ANN, BEN, US, as, call, db, one, refused } from "./setup.mjs";

const place = "11111111-2222-4333-8444-555555555555";
const pro = user => db.query("insert into guardian_private.entitlements values ($1, now()+interval '1 day')", [user]);
const save = (user, args = {}) => call(user, "guardian_place_save", {
  place, lat: 44, lon: -121, miles: { FIRES: 50, FLOODS: 10 }, consent: true, ...args
});
const list = user => call(user, "guardian_place_list");
const remove = user => call(user, "guardian_place_remove", {place});
const active = () => one("select count(*)::int from guardian_private.active_watches");

test("Guardian purchase and consent are both required, including for staff", async () => {
  await db.query("insert into public.entitlements values ($1, now()+interval '1 day')", [ANN]);
  await refused(save(ANN), "guardian-pro");
  await refused(save(US), "guardian-pro");
  for (const op of [list, save, remove]) await assert.rejects(op(null), /permission denied/);
  await pro(ANN);
  for (const consent of [false, null]) await refused(save(ANN,{consent}), "consent");
  for (const table of ["places", "entitlements", "active_watches"]) {
    await assert.rejects(as(ANN, () => one("select * from guardian_private." + table)), /permission denied/);
  }
  assert.deepEqual(await list(ANN), []);
});

test("invalid replacement preserves the prior watch and each kind has its own radius", async () => {
  await pro(ANN);
  await save(ANN);
  assert.equal(await active(), 2);
  const before = await list(ANN);
  for (const miles of [null, {}, [], {BAD:10}, {AIR:101}, {AIR:0}, {AIR:1.5}, {AIR:"1"}, {AIR:null}])
    await refused(save(ANN,{miles}), "radii");
  for (const args of [{lat:91},{lon:-181},{lat:null}]) await assert.rejects(save(ANN,args));
  assert.deepEqual(await list(ANN), before);
  await save(ANN,{miles:{WARNINGS:100}});
  assert.deepEqual((await list(ANN))[0].miles,{WARNINGS:100});
  assert.equal(await active(), 1);
});

test("same place ID stays isolated, expiry stops matching and removal still works", async () => {
  for (const user of [ANN,BEN]) await pro(user);
  await save(ANN);
  assert.deepEqual(await list(BEN), []);
  await save(BEN,{lat:10});
  await db.query("update guardian_private.entitlements set valid_until=now() where user_id=$1",[ANN]);
  assert.equal(await active(), 2);
  assert.equal((await list(ANN))[0].active,false);
  await refused(save(ANN), "guardian-pro");
  await remove(ANN);
  await remove(ANN);
  assert.deepEqual(await list(ANN), []);
  assert.equal((await list(BEN))[0].lat, 10);
  await db.query("delete from auth.users where id=$1",[BEN]);
  assert.equal(await active(), 0);
  assert.equal(await one("select count(*)::int from guardian_private.places"),0);
});

test("renewal resumes retained watches with original consent and never restores deleted places", async () => {
  const second = "22222222-2222-4333-8444-555555555555";
  await pro(ANN);
  await save(ANN);
  const original = await list(ANN);
  await save(ANN, {place:second, miles:{AIR:25}});
  assert.equal(await active(), 3);

  await db.query("update guardian_private.entitlements set valid_until=now() where user_id=$1", [ANN]);
  assert.equal(await active(), 0);
  assert.deepEqual((await list(ANN)).map(p => p.active), [false, false]);
  await call(ANN, "guardian_place_remove", {place:second});
  assert.deepEqual(await list(ANN), [{...original[0], active:false}]);

  await db.query("update guardian_private.entitlements set valid_until=now()+interval '1 day' where user_id=$1", [ANN]);
  assert.deepEqual(await list(ANN), original);
  assert.equal(await active(), 2);
});
