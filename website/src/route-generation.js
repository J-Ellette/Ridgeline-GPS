import { evidence } from "./itinerary.js";
import { auth, publishable } from "./supabase.js";
import { routeCandidates } from "./trails.js";
import { trailPath } from "../public/map-data.js";

const rpc = new URL("/rest/v1/rpc/", auth);
const reply = (status, body) => Response.json(body, {status, headers:{"Cache-Control":"private, no-store"}});
const fail = (status, error) => reply(status, {error});
const uuid = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

function valid(input) {
  const p = input?.origin;
  return typeof input?.requestId === "string" && uuid.test(input.requestId) &&
    typeof input.prompt === "string" && input.prompt.trim().length > 0 && input.prompt.length <= 1000 &&
    typeof input.state === "string" && /^[A-Z]{2}$/.test(input.state) &&
    Array.isArray(p) && p.length === 2 && p.every(Number.isFinite) &&
    Math.abs(p[0]) <= 85 && Math.abs(p[1]) <= 180;
}

// No model-sourced facts. Until overnight and fire evidence are connected,
// decline those requests explicitly rather than silently dropping constraints.
export function criteriaGaps(c, data = {}) {
  if (c?.clarify === "radius") return ["Specify how far trailheads can be from the map center."];
  if (c?.clarify === "duration") return ["Specify the number of hiking days."];
  if (c?.clarify === "unsupported") return ["Some requested constraints cannot be checked. Try a day hike with a search radius."];
  if ((c?.clarify !== undefined && c.clarify !== "none") || !Number.isInteger(c?.days) || c.days < 1 || !Number.isFinite(c.radiusMiles) ||
      c.radiusMiles <= 0 || typeof c.dogs !== "boolean" || typeof c.camping !== "boolean" ||
      !["any","no_known","verified_none"].includes(c.fire) ||
      Object.keys(c).some(k => !["days","radiusMiles","dogs","camping","fire","clarify"].includes(k)))
    throw Error("Invalid criteria");
  const gaps = [];
  if (c.days > 7 || (c.days === 1 && c.camping)) gaps.push("Specify a trip of two to seven days for camping");
  else if (c.days > 1 && (!c.camping || !data.camps?.length)) gaps.push("Overnight stages and legal camping are unverified");
  if (c.fire !== "any" && !data.fire) gaps.push("Current fire restrictions are unverified");
  return gaps;
}

// Only server bindings can authorize a reservation or invoke the parser.
export async function generateRoute(request, env, get = fetch) {
  const enabled = env.ROUTE_PILOT === "enabled" && Boolean(env.OUTDOORS_SERVER_KEY && env.ROUTE_PARSER && env.MAPS);
  if (request.method === "GET") return reply(200, {enabled});
  if (request.method !== "POST") return fail(405,"POST required");
  if (!enabled) return fail(503,"Route generation unavailable");
  const token = request.headers.get("Authorization");
  if (!/^Bearer [^ ]+$/.test(token || "")) return fail(401,"Sign in");
  if (Number(request.headers.get("Content-Length")) > 8192) return fail(413,"Request too large");
  // Chunked clients may omit Content-Length. Cap the actual body as well.
  if (!request.body) return fail(400,"Missing request");
  const reader = request.body.getReader();
  const decoder = new TextDecoder();
  let bytes = 0, text = "", input;
  try {
    while (true) {
      const {done,value} = await reader.read();
      if (done) break;
      bytes += value.byteLength;
      if (bytes > 8192) {
        await reader.cancel();
        return fail(413,"Request too large");
      }
      text += decoder.decode(value,{stream:true});
    }
    input = JSON.parse(text + decoder.decode());
  } catch {
    return fail(400,"Invalid request");
  }
  if (!valid(input)) return fail(400,"Check request ID, prompt, state and start point");
  const options = () => ({redirect:"manual",signal:AbortSignal.timeout(10000)});
  let step = "identity";
  try {
    const headers = {Authorization:token,apikey:publishable};
    const user = await get(auth,{...options(),headers});
    if (!user.ok) return fail([401,403].includes(user.status) ? 401 : 503,"Account unavailable");
    const {id} = await user.json();
    if (!uuid.test(id)) return fail(401,"Sign in");
    step = "entitlement";
    const pro = await get(new URL("is_pro",rpc),{...options(),method:"POST",
      headers:{...headers,"Content-Type":"application/json"},body:"{}"});
    if (!pro.ok) throw Error("Entitlement unavailable");
    const eligible = await pro.json();
    if (eligible === false) return fail(403,"Upgrade to Pro to use this feature");
    if (eligible !== true || !enabled)
      return fail(503,"Route generation unavailable");

    const args = {member_id:id, action_name:"ai_route", request_id:input.requestId};
    const quota = async (name, extra = {}) => {
      const response = await get(new URL(name,rpc),{...options(),method:"POST",
        headers:{apikey:env.OUTDOORS_SERVER_KEY,Authorization:"Bearer "+env.OUTDOORS_SERVER_KEY,"Content-Type":"application/json"},
        body:JSON.stringify({...args,...extra})});
      if (!response.ok) {
        const key = env.OUTDOORS_SERVER_KEY;
        const keyFormat = typeof key !== "string" ? "missing" : key.startsWith("sb_secret_") ? "secret" :
          key.startsWith("sb_publishable_") ? "publishable" : key.startsWith("eyJ") ? "legacy" : "unrecognized";
        console.warn("Outdoors quota HTTP",name,response.status,keyFormat);
        if (response.status === 401) {
          const data = await response.clone().json().catch(()=>null);
          if (data?.message === "Invalid API key" || data?.message === "No API key found in request")
            console.warn("Outdoors quota auth",data.message);
        }
      }
      return response;
    };
    step = "quota-claim";
    const claim = await quota("claim_outdoors_use");
    if (!claim.ok) throw Error("Quota unavailable");
    const remaining = await claim.json();
    if (remaining === -2) return fail(409,"Request already reserved");
    if (remaining === -1) return fail(429,"Daily limit reached. Resets at 00:00 UTC.");
    if (!Number.isInteger(remaining) || remaining < 0 || remaining > 4) throw Error("Invalid quota");

    let result;
    try {
      // Only the prompt goes to the private model adapter. Coordinates and
      // account data are separate fields and stay out of its request.
      step = "parser";
      const response = await env.ROUTE_PARSER.fetch("https://parser/criteria", {
        ...options(), method:"POST", headers:{"Content-Type":"application/json"},
        body:JSON.stringify({prompt:input.prompt.trim()})
      });
      if (!response.ok) throw Error("Parser unavailable");
      const criteria = await response.json();
      criteriaGaps(criteria); // Reject malformed parser output before touching the map archive.
      step = "evidence";
      const data = await evidence(env,criteria);
      const gaps = criteriaGaps(criteria,data);
      step = "candidates";
      result = gaps.length ? {routes:[],gaps} : await routeCandidates(env,input.state,input.origin,criteria,data);
      for (const route of result.routes) route.url = trailPath(route.state,route.id,route.name);
    } finally {
      if (result) step = "quota-finish";
      const finished = await quota("finish_outdoors_use",{succeeded:Boolean(result?.routes.length)});
      if (!finished.ok) throw Error("Reservation unavailable");
    }
    return reply(200,{...result,remaining:remaining + (result.routes.length ? 0 : 1)});
  } catch {
    console.warn("Route generation failed", step);
    return fail(503,"Route generation unavailable");
  }
}
