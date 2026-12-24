const tokenUrl = "https://oauth2.googleapis.com/token";
const scope = "https://www.googleapis.com/auth/firebase.messaging";
const header = { "Cache-Control":"no-store" };
const failure = (status,reason) => Response.json({error:reason},{status,headers:header});
const encode = value => btoa(String.fromCharCode(...new TextEncoder().encode(value)))
  .replaceAll("+","-").replaceAll("/","_").replaceAll("=","");

function account(raw) {
  if (typeof raw !== "string" || raw.length > 16000) throw Error("Missing account");
  const value = JSON.parse(raw);
  if (value.type !== "service_account" || typeof value.project_id !== "string" ||
      !/^[a-z][a-z0-9-]{4,28}[a-z0-9]$/.test(value.project_id) ||
      typeof value.client_email !== "string" || !/^[a-zA-Z0-9_.+-]+@[a-zA-Z0-9.-]+\.gserviceaccount\.com$/.test(value.client_email) ||
      typeof value.private_key !== "string" || value.private_key.length > 8000) throw Error("Invalid account");
  const match = /^-----BEGIN PRIVATE KEY-----\s*([A-Za-z0-9+/=\s]+)-----END PRIVATE KEY-----\s*$/.exec(value.private_key);
  if (!match) throw Error("Invalid key");
  return {value,key:Uint8Array.from(atob(match[1].replace(/\s/g,"")),c=>c.charCodeAt(0))};
}

async function sign(value,key,crypto,now) {
  const privateKey = await crypto.subtle.importKey("pkcs8",key,{name:"RSASSA-PKCS1-v1_5",hash:"SHA-256"},false,["sign"]);
  const header = {alg:"RS256",typ:"JWT"};
  if (typeof value.private_key_id === "string" && /^[a-zA-Z0-9_-]{1,128}$/.test(value.private_key_id)) header.kid = value.private_key_id;
  const claims = {iss:value.client_email,sub:value.client_email,aud:tokenUrl,iat:now,exp:now+3600,scope};
  const input = `${encode(JSON.stringify(header))}.${encode(JSON.stringify(claims))}`;
  const signature = await crypto.subtle.sign("RSASSA-PKCS1-v1_5",privateKey,new TextEncoder().encode(input));
  return `${input}.${btoa(String.fromCharCode(...new Uint8Array(signature))).replaceAll("+","-").replaceAll("/","_").replaceAll("=","")}`;
}

export function createTokenWorker({get=fetch,clock=Date.now,crypto=globalThis.crypto}={}) {
  let cached;
  return {async fetch(request,env) {
    if (request.method !== "POST" || new URL(request.url).pathname !== "/token") return failure(404,"not-found");
    if (request.body && request.headers.get("content-length") !== "0") return failure(400,"request-body");
    let data;
    try { data=account(env.GUARDIAN_FCM_SERVICE_ACCOUNT); }
    catch { return failure(503,"missing-or-invalid-credential"); }
    const expected = env.GUARDIAN_FCM_PROJECT;
    if (env.GUARDIAN_FCM_REQUIRE_PROJECT === "true" && !expected) return failure(503,"project-required");
    if (expected && expected !== data.value.project_id) return failure(503,"project-mismatch");
    const now = Math.floor(clock()/1000);
    if (cached?.email === data.value.client_email && cached.project === data.value.project_id &&
        cached.keyId === data.value.private_key_id && cached.until > now+60)
      return Response.json({access_token:cached.token,expires_in:cached.until-now},{headers:header});
    let jwt;
    try { jwt=await sign(data.value,data.key,crypto,now); }
    catch { return failure(503,"signing-failed"); }
    let response;
    try {
      response = await get(tokenUrl,{method:"POST",redirect:"manual",signal:AbortSignal.timeout(8000),
        headers:{"Content-Type":"application/x-www-form-urlencoded"},
        body:new URLSearchParams({grant_type:"urn:ietf:params:oauth:grant-type:jwt-bearer",assertion:jwt}).toString()});
    } catch (error) { return failure(503,error.name==="TimeoutError"?"network-timeout":"network-failed"); }
    if (!response.ok) return failure(502,`google-${response.status}`);
    try {
      const reply = await response.json();
      if (typeof reply.access_token !== "string" || !reply.access_token || !Number.isInteger(reply.expires_in) ||
          reply.expires_in < 1 || reply.expires_in > 3600) return failure(502,"invalid-google-response");
      const until = now+reply.expires_in;
      if (reply.expires_in > 60) cached={email:data.value.client_email,project:data.value.project_id,
        keyId:data.value.private_key_id,token:reply.access_token,until};
      return Response.json({access_token:reply.access_token,expires_in:reply.expires_in},{headers:header});
    } catch { return failure(502,"invalid-google-response"); }
  }};
}

export default createTokenWorker();
