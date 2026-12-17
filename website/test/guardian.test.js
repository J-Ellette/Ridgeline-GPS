import { test } from "node:test";
import assert from "node:assert/strict";
import { DatabaseSync } from "node:sqlite";
import { readFileSync } from "node:fs";
import { guardianApi, poll } from "../src/guardian.js";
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
test("archive deduplicates pages, links updates, preserves records and audits review changes", async () => {
  const db = database();
  const initial = feature("a","Alert");
  await poll(db,now,feed(initial,initial,{properties:{status:"Test"}}));
  const first = await (await api(db,"state=Current")).json();
  assert.equal(first.items.length,1);
  assert.equal(first.polls[0].added,1);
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
