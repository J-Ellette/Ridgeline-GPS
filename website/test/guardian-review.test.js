import {readFileSync} from "node:fs";
import {test} from "node:test";
import assert from "node:assert/strict";
import {deliveryEvidence,notification,polygonBounds,zoneOptions,examples} from "../public/guardian-review.js";

test("simulated orders link to their cancellation and reviews reset between sessions",()=>{
  const records=examples(Date.now());
  assert.equal(records.get("order").related[0].id,"cancel");
  assert.equal(records.get("cancel").related[0].id,"order");
  assert.equal(records.get("duplicate").duplicate.repeats,2);
  assert.equal(records.get("offline").checks[0].mode,"preview");
  records.get("offline").history.push({note:"simulation"});
  assert.equal(examples(Date.now()).get("offline").history.length,0);
});
test("Android preview includes civil instructions once and omits them on weather alerts",()=>{
  const p={headline:"Training",description:"Training",instruction:"Exercise only"};
  const item={event:"Evacuation Immediate",kind:"Alert",agency:"Test agency"};
  const preview=notification(item,p);
  assert.equal(preview.split("Training").length,2);
  assert.match(preview,/Exercise only/);
  assert.doesNotMatch(notification({...item,event:"Flash Flood Warning"},p),/Exercise only/);
  assert.match(notification({...item,kind:"Cancel"},p),/No new warning/);
  assert.match(notification({...item,event:"Unknown"},p),/Outside/);
});
test("multisurface bounds include all parts and exclude malformed coordinates",()=>{
  const geometry=JSON.parse(examples(0).get("order").item.raw).geometry;
  const other=[[[0,0],[1,0],[1,1],[0,0]]];
  assert.deepEqual(polygonBounds({type:"MultiPolygon",coordinates:[geometry.coordinates,other]}),[-109,0,1,39.25]);
  assert.equal(polygonBounds(null),null);
  assert.equal(polygonBounds({type:"Polygon",coordinates:[[[999,0],[1,1],[2,2],[999,0]]]}),null);
});
test("zone labels distinguish source coverage from historical preview matches",()=>{
  const codes=["CAZ101","CAZ102","CAZ103"];
  const p={affectedZones:codes.map(z=>"https://api.weather.gov/zones/forecast/"+z)};
  const options=zoneOptions(p,[{mode:"preview",zone:"CAZ102",outcome:"eligible"}]);
  assert.deepEqual(options.map(o=>o.matched),[true,false,false]);
  assert.equal(options[0].code,"CAZ102");
});
test("panel preview matches the Android exercise fixture",()=>{
  const expected = readFileSync(new URL("../../core/guardian/src/test/resources/guardian-exercise.txt", import.meta.url),"utf8")
    .trimEnd().replaceAll("\r\n","\n");
  const item = {kind:"Alert",event:"Evacuation Immediate",agency:"Exercise agency"};
  const text = notification(item,{headline:"Exercise only",description:"Practice message",instruction:"Training instruction"});
  assert.equal(text,expected);
});
test("the handset exercise uses the shared fixture and a minute-aligned expiry",()=>{
  const expected = readFileSync(new URL("../../core/guardian/src/test/resources/guardian-exercise.txt", import.meta.url),"utf8")
    .trimEnd().replaceAll("\r\n","\n");
  const {item}=examples(100001).get("exercise");
  assert.equal(item.expires%60000,0);
  assert.ok(item.expires>100001);
  assert.equal(notification({...item,expires:null},JSON.parse(item.raw).properties),expected);
  assert.match(notification(item,JSON.parse(item.raw).properties),/\nExpires /);
});
test("dispatch evidence separates dry-run, provider acceptance and handset receipt",()=>{
  assert.equal(deliveryEvidence(), "Provider acceptance unknown · Device receipt unknown");
  assert.equal(deliveryEvidence([{state:"dry-run"}]), "Dry-run only · Provider not contacted · Device receipt unknown");
  assert.equal(deliveryEvidence([{state:"accepted"}]), "Provider accepted · Device receipt unknown");
  assert.equal(deliveryEvidence([{state:"cancelled",provider_id:"provider"}]), "Provider accepted · Device receipt unknown");
  assert.equal(deliveryEvidence([{state:"failed",last_outcome:"rejected"}]), "Provider rejected · Device receipt unknown");
  assert.equal(deliveryEvidence([{state:"cancelled",last_outcome:"rejected"}]), "Provider rejected · Device receipt unknown");
});
