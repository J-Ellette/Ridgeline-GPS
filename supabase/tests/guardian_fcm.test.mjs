import test from "node:test";
import assert from "node:assert/strict";
import { randomUUID } from "node:crypto";
import { guardianFcm } from "../guardian-fcm.mjs";

const key="a".repeat(64), receipt=randomUUID(), time=100000;
const input={key,report:"urn:oid:synthetic",deadline:time+900000,attempt:1,receipt};
const options=(extra={})=>({project:"guardian-stage-example",token:async()=>"token",recipient:async()=>"target",clock:()=>time,...extra});

test("FCM adapter defaults to validation-only and sends only a data hint to an explicit target",async()=>{
  let call;
  const send=guardianFcm(options({get:async(url,init)=>{
    call={url,init}; return Response.json({name:"projects/example/messages/1"});
  }}));
  assert.deepEqual(await send(input),{outcome:"accepted",providerId:"projects/example/messages/1",status:200});
  assert.equal(call.url,"https://fcm.googleapis.com/v1/projects/guardian-stage-example/messages:send");
  assert.equal(call.init.redirect,"error");
  assert.equal(call.init.headers.Authorization,"Bearer token");
  const body=JSON.parse(call.init.body);
  assert.equal(body.validate_only,true);
  assert.equal(body.message.token,"target");
  assert.deepEqual(body.message.data,{type:"guardian_nws_refresh",id:input.report,key,receipt,deadline:String(input.deadline)});
  assert.equal(body.message.android.ttl,"900s");
  assert.equal(body.message.notification,undefined);
});

test("FCM adapter refuses unsafe targets and never falls back to a topic",async()=>{
  for(const recipient of [async()=>null,async()=>"",async()=>"x".repeat(4097)]) {
    const send=guardianFcm(options({recipient,get:async()=>assert.fail("provider reached")}));
    assert.deepEqual(await send(input),{outcome:"rejected"});
  }
  const send=guardianFcm(options({get:async()=>assert.fail("provider reached")}));
  for(const value of [{...input,key:"bad"},{...input,receipt:"bad"},{...input,deadline:time}])
    assert.deepEqual(await send(value),{outcome:"rejected"});
});

test("FCM adapter preserves retry headers and distinguishes rejected and ambiguous responses",async()=>{
  const responses=[[429,{}, "2","retry"],[503,{},"","retry"],[404,{},"","rejected"],[200,{},"","ambiguous"]];
  for(const [status,body,after,outcome] of responses) {
    const send=guardianFcm(options({get:async()=>Response.json(body,{status,headers:{'Retry-After':after}})}));
    const result=await send(input);
    assert.equal(result.outcome,outcome);
    assert.equal(result.status,status);
    if(status===429) assert.equal(result.retryAfterMs,2000);
  }
  const send=guardianFcm(options({get:async()=>{throw Error("offline");}}));
  await assert.rejects(send(input),/offline/);
});
