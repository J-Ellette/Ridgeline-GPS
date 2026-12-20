import test from "node:test";
import assert from "node:assert/strict";
import { DatabaseSync } from "node:sqlite";
import { readFileSync } from "node:fs";
import { preview } from "../../../website/src/guardian-push.js";
import { deliveryBody, dispatch } from "../dispatch.mjs";

const now=Date.now();
const schema=readFileSync(new URL("../../../website/guardian.sql",import.meta.url),"utf8");
function database() {
  const sql=new DatabaseSync(":memory:");
  sql.exec(schema);
  return {sql,batch:statements=>statements.map(statement=>statement.all()),prepare(query) {
    const statement=sql.prepare(query);
    let args=[];
    return {bind(...values){args=values;return this;},
      first:()=>statement.get(...args),all:()=>({results:statement.all(...args)}),
      run:()=>({meta:statement.run(...args)})};
  }};
}
function seed(db,id="nws",overrides={}) {
  const p={id,status:"Actual",event:"Flash Flood Warning",messageType:"Alert",senderName:"NWS",
    sent:new Date(now).toISOString(),expires:new Date(now+900000).toISOString(),
    affectedZones:["https://api.weather.gov/zones/forecast/CAZ264"],geocode:{UGC:["CAC067","CAZ264"]},...overrides};
  db.sql.prepare(`INSERT INTO reports VALUES(?,?,?,?,?,?,?,?,?,?)`).run(id,p.event,"NWS","County",p.messageType,"Severe",
    Date.parse(p.sent),Date.parse(p.expires),now,JSON.stringify({properties:p}));
}
const rows=db=>db.sql.prepare("SELECT * FROM push_deliveries ORDER BY zone").all();
const auth={fetch:async()=>Response.json({access_token:"private"})};
const live={mode:"live",project:"example-project",auth,clock:()=>now};

test("dry-run queues eligible zones without contacting Firebase and is idempotent",async()=>{
  const db=database(); seed(db); await preview(db,now);
  let calls=0;
  const result=await dispatch(db,{mode:"dry-run",clock:()=>now,auth:{fetch:async()=>{calls++;}},get:async()=>{calls++;}});
  assert.equal(result.queued,2);
  assert.deepEqual(rows(db).map(r=>r.state),["dry-run","dry-run"]);
  assert.equal((await dispatch(db,{mode:"dry-run",clock:()=>now})).queued,0);
  assert.equal(calls,0);
  assert.equal(rows(db)[0].provider_id,null);
});

test("live dispatch is separate from reviews and deduplicates overlapping runs per report and zone",async()=>{
  const db=database(); seed(db); await preview(db,now);
  db.sql.prepare("INSERT INTO reviews(report,actor,at,verdict,note) VALUES(?,?,?,?,?)").run("nws","owner",now,"Flagged","No gate");
  const calls=[];
  const result=await dispatch(db,{...live,get:async(url,init)=>{
    calls.push(JSON.parse(init.body)); return Response.json({name:"projects/example/messages/"+calls.length});
  }});
  assert.equal(result.accepted,2);
  assert.equal(calls.length,2);
  for (const call of calls) {
    assert.equal(call.validate_only,false);
    assert.equal(call.message.notification,undefined);
    assert.equal(call.message.data.id,"nws");
    assert.match(call.message.data.key,/^[a-f0-9]{64}$/);
    assert.match(call.message.topic,/^guardian_nws_CA[CZ][0-9]{3}$/);
  }
  assert.notEqual(calls[0].message.data.key,calls[1].message.data.key);
  assert.equal((await dispatch(db,{...live,get:async()=>assert.fail("replayed")})).attempted,0);
  assert.deepEqual(rows(db).map(r=>r.state),["accepted","accepted"]);
  assert.ok(rows(db).every(r=>r.provider_id && r.attempts===1));
  assert.equal(Object.hasOwn(rows(db)[0],"receipt_at"),false);
});

test("retry, permanent rejection, malformed acceptance and lease recovery stay distinct",async()=>{
  const db=database(); seed(db,"retry",{geocode:{UGC:["CAZ264"]},affectedZones:["https://api.weather.gov/zones/forecast/CAZ264"]});
  await preview(db,now);
  let calls=0;
  const retry=await dispatch(db,{...live,get:async()=>{calls++;return new Response("",{status:429,headers:{"Retry-After":"2"}});}});
  assert.equal(retry.retried,1);
  assert.equal(rows(db)[0].next_attempt,now+2000);
  assert.equal((await dispatch(db,{...live,get:async()=>assert.fail("too soon")})).attempted,0);
  assert.equal((await dispatch(db,{...live,clock:()=>now+2000,get:async()=>Response.json({})})).retried,1);
  assert.equal(rows(db)[0].attempts,2);
  assert.equal((await dispatch(db,{...live,clock:()=>now+4000,get:async()=>new Response("",{status:404})})).failed,1);
  assert.equal(rows(db)[0].state,"failed");
  assert.equal(rows(db)[0].last_outcome,"rejected");
  assert.equal(calls,1);
  const lease=database(); seed(lease,"lease"); await preview(lease,now); await dispatch(lease,{mode:"dry-run",clock:()=>now});
  lease.sql.prepare("UPDATE push_deliveries SET state='sending',attempts=1,attempt_id='old',lease_until=? WHERE report='lease' AND zone='CAZ264'").run(now-1);
  assert.equal((await dispatch(lease,{...live,get:async()=>Response.json({name:"provider"})})).accepted,2);
  assert.equal(rows(lease).find(r=>r.zone==="CAZ264").attempts,2);
});

test("expiry and cancellation prevent sends and a cancellation during token lookup is rechecked",async()=>{
  const db=database(); seed(db,"old"); await preview(db,now); await dispatch(db,{mode:"dry-run",clock:()=>now});
  seed(db,"new"); db.sql.prepare("INSERT INTO supersedes VALUES(?,?)").run("new","old");
  assert.equal((await dispatch(db,{...live,get:async()=>assert.fail("cancelled send")})).cancelled,2);
  assert.deepEqual(rows(db).map(r=>r.state),["cancelled","cancelled"]);
  const exp=database(); seed(exp,"expired"); await preview(exp,now); await dispatch(exp,{mode:"dry-run",clock:()=>now});
  exp.sql.prepare("UPDATE push_deliveries SET deadline=?").run(now-1);
  assert.equal((await dispatch(exp,{...live,get:async()=>assert.fail("expired send")})).expired,2);
  const race=database(); seed(race,"race",{geocode:{UGC:["CAZ264"]},affectedZones:["https://api.weather.gov/zones/forecast/CAZ264"]});
  await preview(race,now);
  const binding={fetch:async()=>{seed(race,"replacement");race.sql.prepare("INSERT INTO supersedes VALUES(?,?)").run("replacement","race");return Response.json({access_token:"private"});}};
  assert.equal((await dispatch(race,{...live,auth:binding,get:async()=>assert.fail("race send")})).cancelled,1);
});

test("provider acceptance is retained if cancellation occurs while FCM is in flight",async()=>{
  const db=database(); seed(db,"race",{geocode:{UGC:["CAZ264"]},affectedZones:["https://api.weather.gov/zones/forecast/CAZ264"]});
  await preview(db,now);
  const result=await dispatch(db,{...live,get:async()=>{
    seed(db,"replacement"); db.sql.prepare("INSERT INTO supersedes VALUES(?,?)").run("replacement","race");
    await dispatch(db,{mode:"dry-run",clock:()=>now});
    return Response.json({name:"provider-accepted"});
  }});
  assert.equal(result.accepted,1);
  assert.equal(rows(db)[0].state,"cancelled");
  assert.equal(rows(db)[0].provider_id,"provider-accepted");
  assert.equal(rows(db)[0].attempt_id,null);
});

test("live mode fails closed and the message TTL never exceeds the deadline",async()=>{
  const db=database();
  await assert.rejects(dispatch(db,{mode:"live",clock:()=>now}),/Firebase project/);
  await assert.rejects(dispatch(db,{mode:"invalid",clock:()=>now}),/Invalid dispatch mode/);
  assert.throws(()=>deliveryBody("nws","CAZ264",now,now,"key"),/expired/);
  assert.equal(deliveryBody("nws","CAZ264",now+900000,now,"key").message.android.ttl,"900s");
});
