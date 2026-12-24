import test from "node:test";
import assert from "node:assert/strict";
import { webcrypto } from "node:crypto";
import { createTokenWorker } from "../worker.mjs";

const crypto=webcrypto;
const key=await crypto.subtle.generateKey({name:"RSASSA-PKCS1-v1_5",modulusLength:2048,publicExponent:new Uint8Array([1,0,1]),hash:"SHA-256"},true,["sign","verify"]);
const pem=Buffer.from(await crypto.subtle.exportKey("pkcs8",key.privateKey)).toString("base64").match(/.{1,64}/g).join("\n");
const account={type:"service_account",project_id:"guardian-staging-example",client_email:"guardian@guardian-staging-example.iam.gserviceaccount.com",
  private_key_id:"example-key",private_key:`-----BEGIN PRIVATE KEY-----\n${pem}\n-----END PRIVATE KEY-----\n`,
  token_uri:"https://example.org/do-not-use"};
const env={GUARDIAN_FCM_SERVICE_ACCOUNT:JSON.stringify(account)};
const request=(path="/token",method="POST",body=null)=>new Request(`https://internal${path}`,{method,...(body?{body}:{})});
const decode=value=>Buffer.from(value,"base64url").toString();

test("private route mints and caches a short-lived Google token without following redirects",async()=>{
  let calls=0,clock=1000000000;
  const worker=createTokenWorker({crypto,clock:()=>clock,get:async(url,init)=>{
    calls++;
    assert.equal(url,"https://oauth2.googleapis.com/token");
    assert.equal(init.redirect,"manual");
    assert.equal(init.headers["Content-Type"],"application/x-www-form-urlencoded");
    const params=new URLSearchParams(init.body);
    assert.equal(params.get("grant_type"),"urn:ietf:params:oauth:grant-type:jwt-bearer");
    const [head,payload,signature]=params.get("assertion").split(".");
    assert.deepEqual(JSON.parse(decode(head)),{alg:"RS256",typ:"JWT",kid:"example-key"});
    assert.deepEqual(JSON.parse(decode(payload)),{iss:account.client_email,sub:account.client_email,
      aud:"https://oauth2.googleapis.com/token",iat:1000000,exp:1003600,scope:"https://www.googleapis.com/auth/firebase.messaging"});
    assert.equal(await crypto.subtle.verify("RSASSA-PKCS1-v1_5",key.publicKey,Buffer.from(signature,"base64url"),Buffer.from(head+"."+payload)),true);
    return Response.json({access_token:"short-lived",expires_in:3600});
  }});
  assert.equal((await worker.fetch(request("/other"),env)).status,404);
  assert.equal((await worker.fetch(request("/token","GET"),env)).status,404);
  assert.equal((await worker.fetch(request("/token","POST","bad"),env)).status,400);
  assert.equal((await worker.fetch(new Request("https://internal/token",{method:"POST",headers:{"Content-Length":"0"}}),env)).status,200);
  const result=await worker.fetch(request(),env);
  assert.equal(result.headers.get("cache-control"),"no-store");
  assert.deepEqual(await result.json(),{access_token:"short-lived",expires_in:3600});
  clock+=30000;
  assert.deepEqual(await (await worker.fetch(request(),env)).json(),{access_token:"short-lived",expires_in:3570});
  assert.equal(calls,1);
});

test("misconfigured accounts and provider failures never expose credentials or upstream errors",async()=>{
  const worker=createTokenWorker({crypto,get:async()=>new Response("private upstream text",{status:403})});
  for(const bad of [{},{GUARDIAN_FCM_SERVICE_ACCOUNT:"bad"},{...env,GUARDIAN_FCM_PROJECT:"wrong-project-id"}]) {
    const response=await worker.fetch(request(),bad);
    assert.equal(response.status,503);
    assert.deepEqual(await response.json(),{error:bad.GUARDIAN_FCM_PROJECT?"project-mismatch":"missing-or-invalid-credential"});
  }
  const response=await worker.fetch(request(),env);
  assert.equal(response.status,502);
  assert.deepEqual(await response.json(),{error:"google-403"});
  const missing=await worker.fetch(request(),{...env,GUARDIAN_FCM_REQUIRE_PROJECT:"true"});
  assert.equal(missing.status,503);
  assert.deepEqual(await missing.json(),{error:"project-required"});
  const invalid=createTokenWorker({crypto,get:async()=>Response.json({access_token:"x",expires_in:999999})});
  assert.equal((await invalid.fetch(request(),env)).status,502);
});
