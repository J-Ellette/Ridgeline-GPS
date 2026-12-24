import { test } from "node:test";
import assert from "node:assert/strict";
import { DatabaseSync } from "node:sqlite";
import { readFileSync } from "node:fs";
import { preview, validate, validationBody } from "../src/guardian-push.js";
import { archiveLatency, guardianApi, poll } from "../src/guardian.js";
import worker from "../src/worker.js";
import { safeNext } from "../public/account-js/session.js";

function database() {
  const db = new DatabaseSync(":memory:");
  db.exec(readFileSync(new URL("../guardian.sql",import.meta.url),"utf8"));
  return {
    prepare(sql) {
      const statement = db.prepare(sql);
      let args = [];
      return {
        bind(...values) { args = values; return this; },
        first: () => statement.get(...args),
        all: () => ({results: statement.all(...args)}),
        run: () => ({meta: statement.run(...args)})
      };
    },
    batch: statements => statements.map(s => s.all())
  };
}
const now = Date.now();
function feature(id,type,ref) {
  return {properties:{id,status:"Actual",event:"Flood Warning",sent:new Date(now).toISOString(),
    expires:new Date(now+3600000).toISOString(),areaDesc:"County",messageType:type,
    references:ref ? [{identifier:ref}] : []}};
}
const feed = (...features) => async () => Response.json({features});
function api(db, query, body, user="owner") {
  const request = new Request("https://ridgelinegps.com/api/guardian?" + query,{
    method:body ? "POST" : "GET", headers: {Authorization:"Bearer example","Content-Type":"application/json"},
    body:body ? JSON.stringify(body) : undefined
  });
  return guardianApi(request,{GUARDIAN_DB:db,GUARDIAN_ADMINS:"owner"}, async () => Response.json({id:user}));
}
test("admin route, sign-in return and server-side authorization", async () => {
  const response = await worker.fetch(new Request("https://ridgelinegps.com/admin/guardian"),{
    ASSETS:{fetch:r => new Response(new URL(r.url).pathname)}
  });
  assert.equal(await response.text(),"/guardian-admin");
  assert.equal(response.headers.get("X-Robots-Tag"),"noindex");
  assert.equal(safeNext("/admin/guardian"),"/admin/guardian");
  assert.equal(safeNext("/admin/guardian/other"),null);
  assert.equal((await worker.fetch(new Request("https://ridgelinegps.com/api/guardian"),{})).status,401);
  assert.equal((await api(null,"",null,"member")).status,403);
  assert.equal((await api(null,"id=a",{verdict:"Reviewed",note:""},"member")).status,403);
  assert.equal((await api(null,"")).status,503);
});
test("Firebase credential health is admin-only and never returns the token",async()=>{
  const request=(user="owner")=>new Request("https://ridgelinegps.com/api/guardian?fcm=health",{headers:{Authorization:"Bearer "+user}});
  const auth=async (_,options)=>Response.json({id:options.headers.Authorization==="Bearer owner"?"owner":"member"});
  const base={GUARDIAN_DB:database(),GUARDIAN_ADMINS:"owner",GUARDIAN_FCM_PROJECT:"ridgeline-guardian-staging"};
  assert.equal((await guardianApi(request("member"),base,auth)).status,403);
  assert.equal((await guardianApi(request(),base,auth)).status,503);
  let calls=0;
  const binding={fetch:async(url,init)=>{calls++; assert.equal(url,"https://internal/token"); assert.equal(init.method,"POST"); return Response.json({access_token:"private-token"});}};
  const good=await guardianApi(request(),{...base,GUARDIAN_FCM_AUTH:binding},auth);
  assert.deepEqual(await good.json(),{configured:true,available:true});
  assert.equal(calls,1);
  const failed=await guardianApi(request(),{...base,GUARDIAN_FCM_AUTH:{fetch:async()=>new Response("private error",{status:502})}},auth);
  assert.equal(failed.status,503);
  assert.deepEqual(await failed.json(),{configured:true,available:false,reason:"private-worker-error",message:"private-worker-error"});
});
test("archive deduplicates pages, links updates, preserves records and audits review changes", async () => {
  const db = database();
  const initial = feature("a","Alert");
  await poll(db,now,feed(initial,initial,{properties:{status:"Test"}}));
  const first = await (await api(db,"state=Current")).json();
  assert.equal(first.items.length,1);
  assert.equal(first.polls[0].added,1);
  assert.equal((await (await api(db,"id=a")).json()).duplicate.repeats,1);
  assert.equal(first.polls[0].rejected,1);
  await poll(db,now+1,feed(feature("b","Update","a"),feature("c","Cancel","b")));
  const result = await (await api(db,"q=county")).json();
  assert.deepEqual(result.items.map(x=>x.state),["Updated","Cancelled","Cancellation"]);
  assert.equal((await api(db,"id=a",{verdict:"Flagged",note:""})).status,400);
  for (const verdict of ["Flagged","Resolved"]) {
    assert.equal((await api(db,"id=a",{verdict,note:"Check area", actor:"other"})).status,200);
    const queue = await (await api(db,"review="+verdict)).json();
    assert.equal(queue.items.length,1);
    assert.equal(queue.totals.flagged,verdict === "Flagged" ? 1 : 0);
    assert.equal(queue.totals.pending,2);
  }
  const detail = await (await api(db,"id=a")).json();
  assert.deepEqual(JSON.parse(detail.item.raw),initial);
  assert.equal(detail.related[0].id,"b");
  assert.deepEqual(detail.history.map(x => x.actor),["owner","owner"]);
});
test("failed poll does not erase alerts, advance checkpoint or assume cancellation",async () => {
  const db = database();
  await poll(db,now,feed(feature("a","Alert")));
  await assert.rejects(poll(db,now+1,async()=>new Response("",{status:503})),/503/);
  await assert.rejects(poll(db,now+2,async()=>Response.json({features:[],pagination:{next:"https://invalid.example/alerts"}})),/pagination/);
  const result = await (await api(db,"")).json();
  assert.equal(result.lastGood,now);
  assert.equal(result.items[0].state,"Current");
  assert.equal(result.polls[0].success,0);
});

test("archive latency and last attempt are separate from successful polling",async () => {
  const db = database();
  await poll(db,now,feed(feature("a","Alert")));
  await assert.rejects(poll(db,now+60000,async()=>new Response("",{status:503})),/503/);
  const result = await (await api(db,"")).json();
  assert.equal(result.lastGood,now);
  assert.equal(result.lastAttempt,now+60000);
  assert.equal(result.cadenceSeconds,60);
  assert.deepEqual(result.latency,{samples:1,median:0,p95:0,max:0});
  assert.deepEqual(archiveLatency([{delay:100},{delay:200},{delay:300},{delay:-1}]),{samples:3,median:200,p95:300,max:300});
  assert.equal(archiveLatency([]),null);
});

test("follow NWS cursors and page the archive without dropping a row",async () => {
  const db = database();
  let calls = 0;
  await poll(db,now,async url => {
    calls++;
    if (url.searchParams.has("cursor")) return Response.json({features:[feature("z","Alert")]});
    return Response.json({features:Array.from({length:50},(_,i)=>feature(String(i),"Alert")),
      pagination:{next:"https://api.weather.gov/alerts?cursor=123"}});
  });
  assert.equal(calls,2);
  const first = await (await api(db,"")).json();
  const last = await (await api(db,"offset=50")).json();
  assert.equal(first.more,true);
  assert.equal(first.items.length,50);
  assert.deepEqual(last.items.map(i=>i.id),["z"]);
  assert.equal(last.more,false);
});

function warning(id, overrides={}) {
  const alert = feature(id,"Alert");
  Object.assign(alert.properties, { event:"Flash Flood Warning", senderName:"NWS",
    affectedZones:["https://api.weather.gov/zones/forecast/CAZ264"],
    geocode:{UGC:["CAZ264","CAC067","invalid"]}, ...overrides });
  return alert;
}
const staging = {
  GUARDIAN_FCM_PROJECT:"example-project",
  GUARDIAN_FCM_AUTH:{ fetch:async () => Response.json({access_token:"fake"}) }
};
test("preview is idempotent across overlapping polls, uses coarse zones, and requires no review",async () => {
  const db = database();
  const source = feed(warning("nws-id"));
  await poll(db,now,source);
  await preview(db,now);
  await poll(db,now+1,source);
  await preview(db,now+1);
  const detail = await (await api(db,"id=nws-id")).json();
  assert.deepEqual(detail.checks.map(c=>c.zone),["CAC067","CAZ264"]);
  assert.equal(detail.history.length,0);
  const summary = await (await api(db,"")).json();
  assert.deepEqual(summary.push,[{mode:"preview",outcome:"eligible",n:2,reports:1}]);
  let attempts = 0;
  await validate(db,{},()=>now,async()=>{ attempts++; });
  assert.equal(attempts,0);
  const provider = async (url,init) => {
    attempts++;
    const request = JSON.parse(init.body);
    assert.equal(request.validate_only,true);
    assert.equal(request.message.notification,undefined);
    assert.match(request.message.topic,/^guardian_nws_CA[CZ][0-9]{3}$/);
    assert.deepEqual(request.message.data,{type:"guardian_nws_refresh",id:"nws-id",deadline:String(now+900000)});
    assert.equal(request.message.android.ttl,"840s");
    return Response.json({});
  };
  await validate(db,staging,()=>now+60000,provider);
  await validate(db,staging,()=>now+60001,provider);
  assert.equal(attempts,2);
  const checked = await (await api(db,"id=nws-id")).json();
  assert.equal(checked.checks.filter(c=>c.outcome==="validated").length,2);
});
test("admin dispatch evidence separates provider acceptance from unknown handset receipt",async()=>{
  const db=database();
  await poll(db,now,feed(warning("dispatch")));
  await db.prepare(`INSERT INTO push_deliveries(report,zone,state,next_attempt,checked,deadline,provider_id)
    VALUES(?,?,?,?,?,?,?)`).bind("dispatch","CAZ264","accepted",now,now,now+900000,"provider").run();
  const detail=await (await api(db,"id=dispatch")).json();
  assert.equal(detail.deliveries[0].state,"accepted");
  assert.equal(detail.deliveries[0].provider_id,"provider");
  assert.equal(Object.hasOwn(detail.deliveries[0],"receipt_at"),false);
  const summary=await (await api(db,"")).json();
  assert.deepEqual(summary.dispatch,[{outcome:"accepted",n:1,reports:1}]);
});
test("expired, stale, unsupported and superseded warnings are never validated",async () => {
  const db = database();
  await poll(db,now,feed(
    warning("expired",{ends:new Date(now-1).toISOString()}),
    warning("stale",{sent:new Date(now-901000).toISOString()}),
    warning("unknown",{affectedZones:[],geocode:null}),
    warning("old"),feature("c","Cancel","old"),feature("other","Alert")
  ));
  await preview(db,now);
  const summary = await (await api(db,"")).json();
  assert.deepEqual(summary.push.map(c=>c.outcome),["cancel-or-test","expired","no-zone","outside-watch","superseded","too-old"]);
  let requests = 0;
  await validate(db,staging,()=>now,async()=>{requests++;});
  assert.equal(requests,0);
  assert.throws(()=>validationBody("old","CAZ264",now,now),/expired/);
});
test("updates and subsequent cancellation prevent validation of queued candidates",async () => {
  const db = database();
  await poll(db,now,feed(warning("original")));
  await preview(db,now);
  await poll(db,now+1,feed(warning("replacement",{messageType:"Update",references:[{identifier:"original"}]})));
  await preview(db,now+1);
  await poll(db,now+2,feed(feature("stop","Cancel","replacement")));
  let attempts=0;
  await validate(db,staging,()=>now+3,async()=>{attempts++;});
  assert.equal(attempts,0);
});
test("clock advances while waiting for credentials and provider failures stay separate from receipt",async () => {
  const db=database();
  await poll(db,now,feed(warning("soon",{ends:new Date(now+5000).toISOString()})));
  await preview(db,now);
  let calls=0;
  await validate(db,staging,()=>calls++ ? now+6000 : now,async()=>Response.json({}));
  assert.equal((await (await api(db,"id=soon")).json()).checks.length,2);
  await validate(db,staging,()=>now,async()=>new Response("",{status:429}));
  const info=await (await api(db,"id=soon")).json();
  assert.equal(info.checks.filter(c=>c.outcome==="http-429").length,2);
});

test("the Worker only exports handlers and refuses upstream redirects",async () => {
  const entry = await import("../src/worker.js");
  assert.deepEqual(Object.keys(entry),["default"]);
  const db=database();
  const redirects=[];
  const redirect = async (url,options) => {
    redirects.push(options.redirect);
    return Response.redirect("https://invalid.example/",302);
  };
  await assert.rejects(poll(db,now,redirect),/NWS HTTP 302/);
  const request=new Request("https://ridgelinegps.com/api/guardian",{headers:{Authorization:"Bearer example"}});
  const denied=await guardianApi(request,{GUARDIAN_DB:db,GUARDIAN_ADMINS:"owner"},redirect);
  assert.equal(denied.status,503);
  await poll(db,now+1,feed(warning("abc")));
  await preview(db,now+1);
  await validate(db,staging,()=>now+1,redirect);
  assert.deepEqual(redirects,["manual","manual","manual","manual"]);
  const summary=await (await api(db,"")).json();
  assert.equal(summary.push.find(c=>c.mode==="validate").outcome,"http-302");
});

test("admin zone requests are limited to NWS URLs in this report",async () => {
  const db=database();
  await poll(db,now,feed(warning("local")));
  const allowed="https://api.weather.gov/zones/forecast/CAZ264";
  const calls=[];
  const get=async (url,init)=>{
    if (url.endsWith("/auth/v1/user")) return Response.json({id:"owner"});
    assert.equal(init.headers.Authorization,undefined);
    calls.push(url);
    return Response.json({geometry:{type:"Polygon",coordinates:[]}});
  };
  for (const zone of [allowed,allowed+"0","https://invalid.example/zones/forecast/CAZ264"]) {
    const request=new Request("https://ridgelinegps.com/api/guardian?"+new URLSearchParams({id:"local",zone}),
      {headers:{Authorization:"Bearer example"}});
    const result=await guardianApi(request,{GUARDIAN_DB:db,GUARDIAN_ADMINS:"owner"},get);
    assert.equal(result.status,zone===allowed?200:400);
  }
  assert.deepEqual(calls,[allowed]);
});

test("an overlapping poll preserves notes and original source text",async()=>{
  const db=database();
  await poll(db,now,feed(warning("same")));
  await api(db,"id=same",{verdict:"Flagged",note:"verify polygon"});
  await poll(db,now+1,feed(warning("same",{event:"unexpected change"})));
  const record=await (await api(db,"id=same")).json();
  assert.equal(record.history[0].note,"verify polygon");
  assert.equal(record.item.event,"Flash Flood Warning");
  assert.equal(record.duplicate.last_seen,now+1);
  assert.equal(record.lastGoodAt,now+1);
});

test("a stuck NWS cursor stops early and the next scheduled window repairs a partial archive", async () => {
  const db = database();
  const tick = 300000;
  await poll(db, now, feed());
  let calls = 0;
  await assert.rejects(poll(db, now + tick, async url => {
    calls++;
    assert.equal(url.origin, "https://api.weather.gov");
    return Response.json({features:[feature("first","Alert")],pagination:{next:"?cursor=stuck"}});
  }), /repeated page/);
  assert.equal(calls, 2);
  assert.equal(db.prepare("SELECT success FROM polls ORDER BY at DESC LIMIT 1").first().success, 0);
  await poll(db, now + 2*tick, async url => {
    assert.equal(Date.parse(url.searchParams.get("start")), now - 2*tick);
    return Response.json({features:[feature("first","Alert"),feature("end","Cancel","first")]});
  });
  assert.equal(db.prepare("SELECT count(*) n FROM reports").first().n, 2);
  assert.equal(db.prepare("SELECT successor FROM supersedes WHERE previous='first'").first().successor, "end");
  assert.equal(db.prepare("SELECT added FROM polls ORDER BY at DESC LIMIT 1").first().added, 1);
});
