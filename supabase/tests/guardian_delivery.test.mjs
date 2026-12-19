import test from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { randomUUID } from "node:crypto";
import { ANN, BEN, call, db, one } from "./setup.mjs";
import { deliveryKey, dispatchWarnings, expireDeliveries, providerOutcome, purgeDeliveries } from "../guardian-delivery.mjs";
import { queueWarning, reviewWarning } from "../guardian-matcher.mjs";

const sql = readFileSync(new URL("../staging/delivery.sql",import.meta.url),"utf8");
const place = "11111111-2222-4333-8444-555555555555";
let setup = false;
async function ready() {
  if (!setup) {
    await db.exec("create role guardian_preview_stage nologin; grant usage on schema guardian_private to guardian_preview_stage");
    await db.exec(sql); setup=true;
  }
  await db.query("insert into guardian_private.entitlements values($1,now()+interval '1 day')",[ANN]);
  await call(ANN,"guardian_place_save",{place,lat:44,lon:-121,miles:{WARNINGS:1},consent:true});
}
function alert(id, time) {
  return {id,event:"Fire Warning",kind:"Alert",issued:time,expires:time+600000,replaced:0,
    raw:JSON.stringify({properties:{id,event:"Fire Warning",messageType:"Alert",status:"Actual",senderName:"Exercise"},
      geometry:{type:"Polygon",coordinates:[[[-122,43],[-120,43],[-120,45],[-122,45],[-122,43]]]}})};
}
async function review(id, time) {
  const row=alert(id,time);
  const archive={prepare:()=>({bind:()=>({first:async()=>row})})};
  assert.equal((await queueWarning(db,archive,id,new Map(),()=>time)).added,1);
  assert.equal((await reviewWarning(db,archive,ANN,id,new Map(),()=>time,true)).owner,ANN);
  return archive;
}
const ledger = async id => (await db.query("select * from guardian_private.warning_deliveries where report_id=$1",[id])).rows[0];
const recheck = async candidate => candidate;

test("provider classifications preserve safe IDs and never imply device receipt", () => {
  assert.deepEqual(providerOutcome(200,{name:"projects/test/messages/1"}),{outcome:"accepted",providerId:"projects/test/messages/1"});
  assert.deepEqual(providerOutcome(200,{}),{outcome:"ambiguous"});
  assert.deepEqual(providerOutcome(429,{},"2"),{outcome:"retry",retryAfterMs:2000});
  assert.deepEqual(providerOutcome(503,{}),{outcome:"retry",retryAfterMs:undefined});
  assert.deepEqual(providerOutcome(404,{}),{outcome:"rejected"});
  assert.deepEqual(providerOutcome(401,{}),{outcome:"rejected"});
  assert.deepEqual(providerOutcome(302,{}),{outcome:"ambiguous"});
  assert.equal(deliveryKey(ANN,"r"),deliveryKey(ANN,"r"));
  assert.notEqual(deliveryKey(ANN,"r"),deliveryKey(BEN,"r"));
  assert.notEqual(deliveryKey(ANN,"r"),deliveryKey(ANN,"r2"));
});

test("review enqueues delivery atomically and replay does not reset accepted work", async () => {
  await ready();
  const time=Date.now()+1000,id=randomUUID();
  await review(id,time);
  assert.equal((await ledger(id)).state,"pending");
  const calls=[];
  const result=await dispatchWarnings(db,{clock:()=>time,recheck,send:async value=>{
    calls.push(value); return {outcome:"accepted",providerId:"provider-1"};
  }});
  assert.deepEqual(result,{expired:0,attempted:1,accepted:1,retried:0,failed:0,cancelled:0});
  assert.equal(calls[0].key,deliveryKey(ANN,id));
  assert.equal(calls[0].report,id);
  assert.equal(calls[0].attempt,1);
  assert.equal((await ledger(id)).state,"accepted");
  assert.equal((await ledger(id)).provider_id,"provider-1");
  assert.deepEqual((await ledger(id)).place_ids,[]);
  assert.equal((await dispatchWarnings(db,{clock:()=>time,recheck,send:async()=>assert.fail("replayed")})).attempted,0);
  assert.equal((await ledger(id)).attempts,1);
});

test("retry, permanent rejection and ambiguity are distinct and bounded", async () => {
  await ready();
  const time=Date.now()+1000,id=randomUUID();
  await review(id,time);
  const keys=[];
  for (const [i,outcome] of ["retry","ambiguous","retry"].entries()) {
    const now=time+i*10000;
    const result=await dispatchWarnings(db,{clock:()=>now,recheck,send:async value=>{
      keys.push(value.key); return {outcome,status:outcome==="retry"?503:undefined};
    }});
    assert.equal(result.attempted,1);
    assert.equal(result.failed,i===2?1:0);
  }
  assert.deepEqual(keys,[deliveryKey(ANN,id),deliveryKey(ANN,id),deliveryKey(ANN,id)]);
  assert.equal((await ledger(id)).state,"failed");
  assert.equal((await ledger(id)).attempts,3);
  const next=randomUUID(); await review(next,time);
  assert.equal((await dispatchWarnings(db,{clock:()=>time,recheck,send:async()=>({outcome:"rejected",status:404})})).failed,1);
  assert.equal((await ledger(next)).state,"failed");
  assert.equal((await ledger(next)).attempts,1);
});

test("leases recover crashed attempts, competing workers cannot overwrite, expiry blocks sends", async () => {
  await ready();
  const time=Date.now()+1000,id=randomUUID();
  await review(id,time);
  await db.query("update guardian_private.warning_deliveries set state='sending',attempts=1,attempt_id=$1,lease_until=$2 where report_id=$3",
    [randomUUID(),new Date(time-1),id]);
  const result=await dispatchWarnings(db,{clock:()=>time,recheck,send:async value=>{
    assert.equal(value.attempt,2);
    await db.query("update guardian_private.warning_deliveries set attempt_id=$1 where report_id=$2",[randomUUID(),id]);
    return {outcome:"accepted",providerId:"stale"};
  }});
  assert.equal(result.accepted,0);
  assert.equal((await ledger(id)).state,"sending");
  await db.query("update guardian_private.warning_deliveries set deadline=$1 where report_id=$2",[new Date(time-10000),id]);
  assert.equal(await expireDeliveries(db),1);
  assert.equal((await ledger(id)).state,"expired");
  assert.equal((await dispatchWarnings(db,{clock:()=>time,recheck,send:async()=>assert.fail("expired send")})).attempted,0);
  assert.equal(await purgeDeliveries(db),0);
  await db.query("update guardian_private.warning_deliveries set deadline=now()-interval '2 days' where report_id=$1",[id]);
  assert.equal(await purgeDeliveries(db),1);
});

test("no provider is opt-in and private ledger cannot be read by public or service roles", async () => {
  await ready();
  assert.deepEqual(await dispatchWarnings(db),{expired:0,attempted:0,accepted:0,retried:0,failed:0,cancelled:0});
  for (const role of ["anon","authenticated","service_role"]) {
    await db.exec(`set role ${role}`);
    try { await assert.rejects(one("select count(*) from guardian_private.warning_deliveries"),/permission denied/); }
    finally { await db.exec("reset role"); }
  }
});

test("cancellation or loss of all matched subscriptions prevents provider dispatch", async () => {
  await ready();
  const time=Date.now()+1000,id=randomUUID();
  await review(id,time);
  await assert.rejects(dispatchWarnings(db,{clock:()=>time,send:async()=>assert.fail("no recheck")}),/recheck/);
  const result=await dispatchWarnings(db,{clock:()=>time,recheck:async()=>null,send:async()=>assert.fail("cancelled send")});
  assert.equal(result.cancelled,1);
  assert.equal(result.attempted,0);
  assert.equal((await ledger(id)).state,"cancelled");
  assert.equal((await ledger(id)).attempts,0);
});

test("an owner can acknowledge only an accepted row using its per-delivery receipt secret", async () => {
  await ready();
  const time=Date.now()+1000,id=randomUUID();
  await review(id,time);
  const pending=await ledger(id);
  assert.equal(await call(ANN,"guardian_delivery_acknowledge",{report:id,receipt_key:pending.receipt_key}),false);
  await dispatchWarnings(db,{clock:()=>time,recheck,send:async()=>({outcome:"accepted",providerId:"synthetic"})});
  assert.equal(await call(BEN,"guardian_delivery_acknowledge",{report:id,receipt_key:pending.receipt_key}),false);
  assert.equal(await call(ANN,"guardian_delivery_acknowledge",{report:id,receipt_key:randomUUID()}),false);
  assert.equal(await call(ANN,"guardian_delivery_acknowledge",{report:id,receipt_key:pending.receipt_key}),true);
  const first=(await ledger(id)).receipt_at;
  assert.ok(first);
  assert.equal(await call(ANN,"guardian_delivery_acknowledge",{report:id,receipt_key:pending.receipt_key}),true);
  assert.equal((await ledger(id)).receipt_at.getTime(),first.getTime());
});
