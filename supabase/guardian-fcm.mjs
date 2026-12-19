import { providerOutcome } from "./guardian-delivery.mjs";

const projectId = /^[a-z][a-z0-9-]{4,28}[a-z0-9]$/;
const endpoint = "https://fcm.googleapis.com/v1/projects/";

export function guardianFcm({project,token,recipient,live=false,get=fetch,clock=Date.now}={}) {
  if (!projectId.test(project || "")) throw Error("Invalid staging Firebase project ID");
  if (typeof token !== "function" || typeof recipient !== "function") throw Error("Firebase token and recipient lookup required");
  return async ({key,report,deadline,attempt,receipt}) => {
    if (typeof key !== "string" || !/^[0-9a-f]{64}$/.test(key) ||
        typeof report !== "string" || !report.trim() || report.length > 1024 ||
        !Number.isFinite(deadline) || deadline <= clock() || !Number.isInteger(attempt) || attempt < 1 ||
        typeof receipt !== "string" || !/^[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}$/.test(receipt))
      return {outcome:"rejected"};
    const target = await recipient({key,report});
    if (typeof target !== "string" || !target.trim() || target.length > 4096) return {outcome:"rejected"};
    const auth = await token();
    if (typeof auth !== "string" || !auth.trim()) throw Error("Firebase access token unavailable");
    const ttl = Math.floor((deadline-clock())/1000);
    if (ttl < 1) return {outcome:"rejected"};
    const body = {
      validate_only:!live,
      message:{
        token:target,
        data:{type:"guardian_nws_refresh",id:report,key,receipt,deadline:String(deadline)},
        android:{ttl:`${ttl}s`,priority:"NORMAL"},
      },
    };
    const response = await get(`${endpoint}${project}/messages:send`,{
      method:"POST",redirect:"error",signal:AbortSignal.timeout(8000),
      headers:{Authorization:`Bearer ${auth}`,"Content-Type":"application/json"},
      body:JSON.stringify(body),
    });
    const data = await response.json().catch(()=>null);
    const status = response.status;
    return {...providerOutcome(status,data,response.headers.get("Retry-After")),status};
  };
}
