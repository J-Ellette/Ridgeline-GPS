import test from "node:test";
import assert from "node:assert/strict";
import { DatabaseSync } from "node:sqlite";
import { readFileSync } from "node:fs";
import { parse } from "../../tools/route-parser/worker.mjs";
import { criteriaGaps } from "../src/route-generation.js";
import { candidateDraft } from "../public/planner-candidate.js";
import { encodeLine } from "../public/planner-data.js";

function budget() {
  const db = new DatabaseSync(":memory:");
  db.exec(readFileSync(new URL("../../tools/route-parser/budget.sql",import.meta.url),"utf8"));
  return {prepare: sql => ({bind: limit => ({first:()=>db.prepare(sql).get(limit)})})};
}
const req = (extra={}) => new Request("https://parser/criteria",{method:"POST",
  body:JSON.stringify({prompt:"Day hike within 5 miles",...extra})});
const config = () => ({GEMINI_KEY:"fixture",GEMINI_MODEL:"gemini-test",DAILY_ATTEMPTS:"2",BUDGET:budget()});
const day = {days:1,radiusMiles:5,dogs:false,camping:false,fire:"any",clarify:"none"};

test("private adapter counts failed attempts and stops at the UTC spending guard",async()=>{
  let calls=0;
  const env=config();
  const send = async (url,options) => {
    calls++;
    assert.equal(options.headers["x-goog-api-key"],"fixture");
    assert.equal(new URL(url).hostname,"generativelanguage.googleapis.com");
    const body=JSON.parse(options.body);
    assert.deepEqual(body.contents,[{role:"user",parts:[{text:"Day hike within 5 miles"}]}]);
    assert.equal(body.generationConfig.responseJsonSchema.additionalProperties,false);
    if (calls===1) return new Response(null,{status:500});
    return Response.json({candidates:[{finishReason:"STOP",content:{parts:[{text:JSON.stringify(day)}]}}]});
  };
  assert.equal((await parse(req({origin:[40,-105]}),env,send)).status,400);
  assert.equal((await parse(req(),env,send)).status,502);
  assert.deepEqual(await (await parse(req(),env,send)).json(),day);
  assert.equal((await parse(req(),env,send)).status,429);
  assert.equal(calls,2);
});

test("missing budget or key fails closed, unsupported constraints require clarification",async()=>{
  for(const key of ["BUDGET","GEMINI_KEY","GEMINI_MODEL","DAILY_ATTEMPTS"]) {
    const env=config();
    delete env[key];
    assert.equal((await parse(req(),env,()=>assert.fail())).status,503);
  }
  for(const clarify of ["unsupported","duration","radius"]) assert.equal(criteriaGaps({...day,clarify}).length,1);
  assert.deepEqual(criteriaGaps(day),[]);
});

test("planner opens a new local route without connecting disconnected trail sections",()=>{
  const points=[{lat:40,lon:-105},{lat:40.02,lon:-105.02}];
  const geometry=encodeLine(points);
  const result=candidateDraft({geometry,name:"Test"});
  assert.deepEqual(result.points,points);
  assert.ok(!result.account);
  assert.equal(candidateDraft({geometry:geometry+" "+geometry}),null);
});
