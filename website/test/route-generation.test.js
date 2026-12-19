import {encodeLine} from "../public/planner-data.js";
import test from "node:test";
import assert from "node:assert/strict";
import {gzipSync} from "node:zlib";
import {generateRoute} from "../src/route-generation.js";

const owner = crypto.randomUUID();
const base = {requestId:crypto.randomUUID(),prompt:"Day hike with my dog within 10 miles",state:"CO",origin:[40,-105]};
const day = {days:1,radiusMiles:10,dogs:true,camping:false,fire:"any"};
const region = {code:"CO",name:"Colorado",bounds:[37,-109,41,-102],path:"trails/test/CO.ndjson.gz"};
const row = {id:"w1",name:"Loop",start:[40.01,-105],geometry:encodeLine([{lat:40.01,lon:-105},{lat:40.02,lon:-105}]),length_m:4500,dogs:true};
const file = gzipSync([{format:"ridgeline-trails",region:"CO",count:5},row,
  {...row,id:"w5",geometry:row.geometry+" "+row.geometry},{...row,id:"w2",dogs:null},{...row,id:"w3",dogs:false},{...row,id:"w4",start:[41,-105]}].map(r=>JSON.stringify(r)).join("\n"));

async function run({input=base,pro=true,claim=4,criteria=day,signed=true,auth=200,pilot="enabled",method="POST"}={}) {
  const calls = [], parser = [];
  const env = {ROUTE_PILOT:pilot,OUTDOORS_SERVER_KEY:"private",MAPS:{get:async path => path === region.path
    ? {body:new Blob([file]).stream()} : {json:async()=>({format:"ridgeline-trails",regions:[region]})}},
    ROUTE_PARSER:{fetch:async (_,opts) => {
      parser.push(JSON.parse(opts.body));
      return Response.json(criteria);
    }}};
  const request = new Request("https://ridgelinegps.com/api/routes/generate", {method,
    headers:signed ? {Authorization:"Bearer client"} : {},...(method==="POST" ? {body:JSON.stringify(input)} : {})});
  const response = await generateRoute(request,env,async (url,opts) => {
    const name = new URL(url).pathname.split("/").pop();
    if (name === "user") return Response.json({id:owner},{status:auth});
    if (name === "is_pro") return Response.json(pro);
    calls.push({name,...JSON.parse(opts.body),headers:opts.headers});
    return name === "claim_outdoors_use" ? Response.json(claim) : new Response(null,{status:204});
  });
  return {status:response.status,result:await response.json(),calls,parser};
}

test("availability is explicit and disabled Pro cannot reach quota or the model", async () => {
  for (const [pilot,enabled] of [["disabled",false],["enabled",true]]) {
    const out = await run({pilot,method:"GET"});
    assert.equal(out.status,200);
    assert.deepEqual(out.result,{enabled});
    assert.deepEqual(out.calls,[]);
    assert.deepEqual(out.parser,[]);
  }
  const disabled = await run({pilot:"disabled"});
  assert.equal(disabled.status,503);
  assert.deepEqual(disabled.calls,[]);
  assert.deepEqual(disabled.parser,[]);
  const free = await run({pilot:"disabled",pro:false});
  assert.equal(free.status,503);
  assert.deepEqual(free.parser,[]);
  for (const options of [{pilot:"disabled",signed:false},{pilot:"disabled",input:{}}]) {
    const out = await run(options);
    assert.equal(out.status,503);
    assert.deepEqual(out.calls,[]);
    assert.deepEqual(out.parser,[]);
  }
});

test("signed out, invalid, Free, unavailable entitlement, duplicate and exhausted never reach the model", async () => {
  for (const [options,status] of [[{signed:false},401],[{auth:401},401],[{input:{...base,origin:[90,0]}},400],
    [{pro:false},403],[{pro:null},503],[{claim:-1},429],[{claim:-2},409],[{claim:null},503]]) {
    const out = await run(options);
    assert.equal(out.status,status);
    assert.equal(out.parser.length,0);
    if (options.claim === undefined) assert.equal(out.calls.length,0);
  }
});

test("fifth generation uses stored geometry and filters unknown, forbidden and distant trails", async () => {
  const out = await run({input:{...base,member_id:crypto.randomUUID()},claim:0});
  assert.equal(out.status,200);
  assert.deepEqual(out.parser,[{prompt:base.prompt}]);
  assert.equal(out.calls[0].member_id,owner);
  assert.equal(out.calls[1].succeeded,true);
  for (const call of out.calls) {
    assert.equal(call.headers.apikey,"private");
    assert.equal(call.headers.Authorization,"Bearer private");
  }
  assert.equal(out.result.remaining,0);
  assert.deepEqual(out.result.routes.map(r=>r.id),["w1"]);
  assert.equal(out.result.routes[0].geometry,row.geometry);
  assert.equal(out.result.routes[0].trailheadMeters,1112);
  assert.match(out.result.routes[0].url,/^\/trails\/CO\/w1/);
  assert.deepEqual(out.result.gaps,["Dog access unknown"]);
});

test("three-day example cannot assume legal camping or unrestricted fires", async () => {
  const input = {...base,prompt:"Plan a 3-day hike with camping, no fire restrictions and dogs allowed within 150 miles"};
  for (const fire of ["verified_none","no_known"]) {
    const out = await run({input,criteria:{...day,days:3,camping:true,radiusMiles:150,fire}});
    assert.equal(out.result.routes.length,0);
    assert.equal(out.result.gaps.length,2);
    assert.equal(out.calls[1].succeeded,false);
  }
});

test("invented model coordinates and invalid distances are rejected", async () => {
  for (const criteria of [{...day,geometry:"invented"},{...day,radiusMiles:-1}]) {
    const out = await run({criteria});
    assert.equal(out.status,503);
    assert.equal(out.calls[1].succeeded,false);
  }
});
