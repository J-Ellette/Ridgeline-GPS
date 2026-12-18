import test from "node:test";
import assert from "node:assert/strict";
import {ANN, BEN, as, call, db, one, refused} from "./setup.mjs";

const claim = (who, action, role = "service_role", id = crypto.randomUUID()) =>
  call(role, "claim_outdoors_use", {member_id:who, action_name:action, request_id:id});
const left = who => call(who,"outdoors_remaining");
const pro = who => db.query("insert into public.entitlements values ($1, now()+interval '1 day')",[who]);

test("Free, Guardian Pro and unsigned clients cannot spend an Outdoors slot", async () => {
  await db.query("insert into guardian_private.entitlements values ($1, now()+interval '1 day')",[ANN]);
  assert.deepEqual(await left(ANN), {ai_route:0,web_snap:0});
  for (const action of ["ai_route","web_snap"]) await refused(claim(ANN,action),"outdoors-pro");
  await pro(ANN);
  for (const role of [ANN,null]) {
    await assert.rejects(claim(ANN,"ai_route",role),/permission denied/);
    await assert.rejects(as(role,()=>one("select * from outdoors_private.daily_usage")),/permission denied/);
  }
  await refused(claim(ANN,"other"),"feature");
  assert.deepEqual(await left(ANN), {ai_route:5,web_snap:5});
});

test("independent counters stop at five, expire in UTC and check Pro on every claim", async () => {
  await pro(ANN);
  await pro(BEN);
  for (const action of ["ai_route","web_snap"]) {
    for (const result of [4,3,2,1,0,-1,-1]) assert.equal(await claim(ANN,action), result);
    assert.equal((await left(ANN))[action],0);
  }
  assert.deepEqual(await left(BEN), {ai_route:5,web_snap:5});
  await db.exec("update outdoors_private.daily_usage set utc_day=utc_day-1");
  assert.deepEqual(await left(ANN), {ai_route:5,web_snap:5});
  assert.equal(await claim(ANN,"ai_route"),4);
  await db.query("update public.entitlements set pro_until=now() where user_id=$1",[ANN]);
  await refused(claim(ANN,"web_snap"),"outdoors-pro");
  assert.deepEqual(await left(ANN), {ai_route:0,web_snap:0});
});

test("a duplicate never starts new paid work and only a failed pending job restores its slot", async () => {
  await pro(ANN);
  const id = crypto.randomUUID();
  const finish = (succeeded,role="service_role") => call(role,"finish_outdoors_use",
    {member_id:ANN,action_name:"ai_route",request_id:id,succeeded});
  const reserve = () => claim(ANN,"ai_route","service_role",id);
  assert.equal(await reserve(),4);
  assert.equal(await reserve(),-2);
  await assert.rejects(finish(false,ANN), /permission denied/);
  await finish(false);
  assert.equal((await left(ANN)).ai_route,5);
  assert.equal(await reserve(),4);
  await finish(true);
  await finish(false);
  assert.equal(await reserve(),-2);
  assert.equal((await left(ANN)).ai_route,4);
});
