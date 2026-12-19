import test from "node:test";
import { DatabaseSync } from "node:sqlite";
import { readFileSync } from "node:fs";
import assert from "node:assert/strict";
import { ANN, BEN, call, db } from "./setup.mjs";
import { matchWarning, previewPlaces, recheckPlace } from "../guardian-matcher.mjs";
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
