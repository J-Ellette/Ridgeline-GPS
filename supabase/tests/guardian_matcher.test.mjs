import test from "node:test";
import { DatabaseSync } from "node:sqlite";
import { readFileSync } from "node:fs";
import assert from "node:assert/strict";
import { ANN, BEN, US, as, call, db, one } from "./setup.mjs";
import { matchWarning, previewPlaces, recheckPlace, queueWarning, reviewWarning, pendingWarnings, purgeWarningPreviews } from "../guardian-matcher.mjs";
import { decide } from "../../website/src/guardian-push.js";

const box = (x,y,d) => [[x-d,y-d],[x+d,y-d],[x+d,y+d],[x-d,y+d],[x-d,y-d]];
const polygon = (...coordinates) => ({type:"Polygon",coordinates});
const area = polygon(box(-121,44,0.1));
const now = Date.now();
const watch = {user_id:ANN, place_id:"one", kind:"WARNINGS", consent_at:new Date(now-60000),
  latitude:44, longitude:-121, radius_miles:1};
function alert(geometry, issued = now-5000, props = {}) {
  const properties = {id:"report",status:"Actual",messageType:"Alert",event:"Evacuation Immediate",
    senderName:"Synthetic agency", affectedZones:["https://api.weather.gov/zones/county/ORC001"], ...props};
  return {id:properties.id,event:properties.event,kind:properties.messageType,issued,expires:issued+3600000,
    replaced:0,raw:JSON.stringify({properties,geometry})};
}
const match = (row, watches = [watch], zones = new Map()) => matchWarning(row,watches,zones,now);

test("polygon outranks the zone, holes exclude centers and the radius can reach a boundary", () => {
  const zones = new Map([["ORC001",area]]);
  const hole = polygon(box(-121,44,0.5),box(-121,44,0.05));
  assert.equal(match(alert(hole),[watch],zones).candidates.length,0);
  assert.equal(match(alert(hole),[{...watch,radius_miles:4}]).candidates.length,1);
  const bad = polygon(box(-121,44,1).slice(1));
  assert.deepEqual(match(alert(bad),[watch],zones),{state:"incomplete",candidates:[]});
  assert.equal(match(alert(null)).state,"incomplete");
  assert.equal(match(alert(null),[watch],zones).candidates.length,1);
  const noZone = alert(area,now-1000,{affectedZones:[]});
  assert.equal(decide(noZone,now),"no-zone");
  assert.equal(match(noZone).candidates.length,1);
});

test("multipolygons near the date line do not span the mainland", () => {
  const geometry = {type:"MultiPolygon", coordinates:[
    [box(20,10,1)], [[[179,50],[-179,50],[-179,52],[179,52],[179,50]]]
  ]};
  for (const lon of [-179.8,179.8,-120]) {
    assert.equal(match(alert(geometry),[{...watch,latitude:51,longitude:lon}]).candidates.length,
      lon === -120 ? 0 : 1);
  }
});

test("rejects test, cancelled, superseded, expired, pre-consent and wrong-kind reports", () => {
  const row = alert(area);
  for (const invalid of [{...row,expires:now},{...row,replaced:1},{...row,issued:now+1},
      alert(area,now-900000),alert(area,now,{messageType:"Cancel"}),alert(area,now,{status:"Test"})]) {
    assert.equal(match(invalid).state,"ineligible");
  }
  assert.equal(match(row,[{...watch,kind:"FIRES"},{...watch,consent_at:new Date(now)}]).candidates.length,0);
  assert.equal(match(alert(area,now,{messageType:"Update"})).candidates.length,1);
});

test("private view groups only within each owner and rechecks expiry, consent and cancellation", async () => {
  const a = "11111111-2222-4333-8444-555555555555", b = "22222222-2222-4333-8444-555555555555";
  const save = (owner,place,lat=44) => call(owner,"guardian_place_save",{
    place,lat,lon:-121,miles:{WARNINGS:2,FIRES:10},consent:true
  });
  for (const owner of [ANN,BEN]) {
    await db.query("insert into guardian_private.entitlements values ($1,now()+interval '1 day')",[owner]);
    await save(owner,a);
  }
  await save(ANN,b);
  const time = Date.now()+500;
  const row = alert(area,time);
  const sqlite = new DatabaseSync(":memory:");
  sqlite.exec(readFileSync(new URL("../../website/guardian.sql", import.meta.url), "utf8"));
  const insert = sqlite.prepare("INSERT INTO reports VALUES(?,?,?,?,?,?,?,?,?,?)");
  insert.run(row.id,row.event,"Exercise","Example",row.kind,"Severe",time,row.expires,time,row.raw);
  const archive = {prepare:sql => ({bind:id => ({first:async () => sqlite.prepare(sql).get(id)})})};
  const zones = new Map(), clock = () => time;
  const result = await previewPlaces(db,archive,row.id,zones,clock);
  assert.equal(result.candidates.length,2);
  const ann = result.candidates.find(c => c.owner === ANN);
  const ben = result.candidates.find(c => c.owner === BEN);
  assert.deepEqual(ann.places,[a,b]);
  assert.deepEqual(ben.places,[a]);
  assert.deepEqual(Object.keys(ann).sort(),["deadline","owner","places","report"]);
  const recheck = candidate => recheckPlace(db,archive,candidate,zones,clock);
  await call(ANN,"guardian_place_remove",{place:a});
  assert.deepEqual((await recheck(ann)).places,[b]);
  await save(ANN,b,40);
  assert.equal(await recheck(ann),null);
  assert.deepEqual(await recheck(ben),ben);
  insert.run("cancel",row.event,"Exercise","Example","Cancel","Severe",time,row.expires,time,"{}");
  sqlite.prepare("INSERT INTO supersedes VALUES(?,?)").run("cancel",row.id);
  assert.equal(await recheck(ben),null);
  assert.equal((await previewPlaces(db,archive,row.id,zones,clock)).state,"ineligible");
  sqlite.exec("DELETE FROM supersedes");
  assert.equal(await recheckPlace(db,archive,ben,zones,()=>ben.deadline),null);
  await db.query("update guardian_private.entitlements set valid_until=now() where user_id=$1",[BEN]);
  assert.equal(await recheck(ben),null);
  sqlite.close();
});

async function rehearsal() {
  const place = "11111111-2222-4333-8444-555555555555";
  const save = owner => call(owner,"guardian_place_save",{
    place,lat:44,lon:-121,miles:{WARNINGS:1},consent:true
  });
  for (const owner of [ANN,BEN]) {
    await db.query("insert into guardian_private.entitlements values ($1,now()+interval '1 day')",[owner]);
    await save(owner);
  }
  const time = Date.now()+1000;
  const clock = () => time;
  const row = alert(area,time);
  const archive = {prepare:() => ({bind:() => ({first:async () => row})})};
  const enqueue = () => queueWarning(db,archive,row.id,new Map(),clock);
  const review = (owner, source=archive) => reviewWarning(db,source,owner,row.id,new Map(),clock);
  return {row,place,enqueue,review};
}

test("overlapping polls and reviewers produce one preview per owner, including after replay", async () => {
  const {enqueue,review} = await rehearsal();
  const results = await Promise.all([enqueue(),enqueue()]);
  assert.equal(results.reduce((total,r)=>total+r.added,0),2);
  const attempts = await Promise.all([review(ANN),review(ANN)]);
  assert.equal(attempts.filter(Boolean).length,1);
  assert.equal((await review(BEN)).owner,BEN);
  assert.equal((await enqueue()).added,0);
  assert.equal(await review(ANN),null);
  assert.equal(await one("select sum(cardinality(place_ids))::int from guardian_private.warning_previews"),0);
  assert.equal(await purgeWarningPreviews(db),0);
});

test("archive outage is retryable and cancellation, subscription lapse and deletion block review", async () => {
  const {row,place,enqueue,review} = await rehearsal();
  await enqueue();
  await assert.rejects(review(ANN,{prepare(){throw Error("archive offline");}}), /offline/);
  assert.equal((await review(ANN)).owner,ANN);
  row.replaced = 1;
  assert.equal(await review(BEN),null);
  row.replaced = 0;
  await db.query("update guardian_private.entitlements set valid_until=now() where user_id=$1",[BEN]);
  assert.equal(await review(BEN),null);
  await db.query("update guardian_private.entitlements set valid_until=now()+interval '1 day' where user_id=$1",[BEN]);
  await call(BEN,"guardian_place_remove",{place});
  assert.equal(await review(BEN),null);
});

test("queue is private, account deletion cascades and expired records are purged", async () => {
  const {enqueue,review} = await rehearsal();
  await enqueue();
  for (const who of ["anon",ANN,US,"service_role"]) {
    await assert.rejects(as(who,()=>one("select count(*) from guardian_private.warning_previews")),/permission denied/);
  }
  await db.query("delete from auth.users where id=$1",[ANN]);
  assert.equal(await one("select count(*)::int from guardian_private.warning_previews"),1);
  await db.query("update guardian_private.warning_previews set deadline=now()-interval '1 second'");
  assert.equal(await review(BEN),null);
  assert.equal(await purgeWarningPreviews(db),1);
});

test("a removal during the archive recheck blocks the final transition", async () => {
  const {row,place,enqueue,review} = await rehearsal();
  await enqueue();
  const archive = {prepare:()=>({bind:()=>({first:async()=>{
    await call(ANN,"guardian_place_remove",{place});
    return row;
  }})})};
  assert.equal(await review(ANN,archive),null);
  assert.equal(await one("select count(*)::int from guardian_private.warning_previews where reviewed_at is null"),2);
});

test("a fresh reader can resume pending work and a new NWS revision gets its own key", async () => {
  const {row,enqueue,review} = await rehearsal();
  await enqueue();
  const first = await pendingWarnings(db);
  assert.deepEqual(first,[{owner:ANN,report:row.id},{owner:BEN,report:row.id}]);
  assert.deepEqual(await pendingWarnings(db,first[0]),[first[1]]);
  await review(ANN);
  assert.deepEqual(await pendingWarnings(db),[first[1]]);
  Object.assign(row,alert(area,row.issued,{id:"update-2",messageType:"Update"}));
  assert.equal((await enqueue()).added,2);
  assert.equal((await enqueue()).added,0);
  assert.equal((await review(ANN)).report,"update-2");
});

import { createZoneResolver } from "../guardian-zones.mjs";

test("typed NWS links only, isolated failures, bounded freshness and retry", async () => {
  let time = now, calls = 0, offline = false;
  const county = "https://api.weather.gov/zones/county/ORC001";
  const resolve = createZoneResolver(async (url, options) => {
    calls++;
    if (offline) throw Error("offline");
    return {ok:options.redirect === "error", json:async () =>
      ({type:"Feature",properties:{id:"ORC001"},geometry:area})};
  }, () => time);
  const refs = [county, county, county.replace("001","003"), county+"?x",
    county.replace("api.weather.gov","example.org"), county.replace("county","fire")];
  assert.deepEqual(await resolve(refs),new Map([["ORC001",area]]));
  assert.equal(calls,2);
  offline = true;
  assert.equal((await resolve([county])).size,1);
  time += 300001;
  assert.equal((await resolve([county])).size,0);
  offline = false;
  assert.equal((await resolve([county])).size,1);
  assert.equal(calls,4);
});

test("zone review sees cancellation during lookup and skips lookup for issued polygons", async () => {
  let row = alert(null), calls = 0;
  const archive = {prepare:()=>({bind:()=>({first:async()=>row})})};
  const database = {query:async()=>({rows:[watch]})};
  const resolve = async refs => {
    assert.deepEqual(refs,["https://api.weather.gov/zones/county/ORC001"]);
    if (++calls === 2) row = {...row,replaced:1};
    return new Map([["ORC001",area]]);
  };
  const preview = () => previewPlaces(database,archive,"report",resolve,()=>now);
  const [candidate] = (await preview()).candidates;
  assert.equal(await recheckPlace(database,archive,candidate,resolve,()=>now),null);
  row = alert(area);
  assert.equal((await preview()).candidates.length,1);
  assert.equal(calls,2);
});

import { createPreviewWorker } from "../guardian-preview-worker.mjs";

test("private sweep pages through D1, retries zones and resumes pending work after restart", async t => {
  const {row} = await rehearsal();
  const clock = () => row.issued;
  const sqlite = new DatabaseSync(":memory:");
  t.after(()=>sqlite.close());
  sqlite.exec(readFileSync(new URL("../../website/guardian.sql", import.meta.url), "utf8"));
  const insert = sqlite.prepare("INSERT INTO reports VALUES(?,?,?,?,?,?,?,?,?,?)");
  function add(r) {
    insert.run(r.id,r.event,"Exercise","Example",r.kind,"Severe",r.issued,r.expires,r.issued,r.raw);
  }
  for (let i=0;i<51;i++) add(alert(null,row.issued,{id:"zone-"+i}));
  add(alert(area,row.issued-900000,{id:"old"}));
  add(alert(area,row.issued+1,{id:"future"}));
  let unavailable = true, requests = 0;
  const get = async () => {
    requests++;
    return {ok:!unavailable,json:async()=>({type:"Feature",properties:{id:"ORC001"},geometry:area})};
  };
  let failReview = true;
  const client = {query:async (sql,args)=>{
    if (failReview && sql.includes("UPDATE guardian_private.warning_previews")) {
      failReview = false;
      throw Error("temporary review failure");
    }
    return db.query(sql,args);
  }};
  const archive = {prepare:sql=>({bind:(...args)=>({
    all:async()=>({results:sqlite.prepare(sql).all(...args)}),
    first:async()=>{
      return sqlite.prepare(sql).get(...args);
    }
  })})};
  const start = () => createPreviewWorker(client,archive,{clock,get});
  const sweep = start();
  assert.deepEqual(await sweep(),{purged:0,scanned:51,incomplete:51,added:0,checked:0,reviewed:0,failed:0});
  unavailable = false;
  requests = 0;
  assert.deepEqual(await sweep(),{purged:0,scanned:51,incomplete:0,added:102,checked:102,reviewed:101,failed:1});
  assert.equal(requests,1);
  assert.deepEqual(await start()(),{purged:0,scanned:51,incomplete:0,added:0,checked:1,reviewed:1,failed:0});
  assert.deepEqual(await pendingWarnings(db),[]);
});
