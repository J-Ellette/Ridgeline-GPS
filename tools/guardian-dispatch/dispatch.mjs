import { warningEligibility } from "../../website/src/guardian-push.js";
import { providerOutcome } from "../../guardian/provider.mjs";

const hour = 3600000;
const leaseMs = 30000;
const maxAttempts = 3;
const maxRetry = 300000;
const projectId = /^[a-z][a-z0-9-]{4,28}[a-z0-9]$/;

async function key(report, zone) {
  const bytes = await crypto.subtle.digest("SHA-256", new TextEncoder().encode(JSON.stringify([report,zone])));
  return Array.from(new Uint8Array(bytes), n => n.toString(16).padStart(2,"0")).join("");
}

export function deliveryBody(report, zone, deadline, now, key) {
  const ttl = Math.floor((deadline-now)/1000);
  if (ttl < 1 || !Number.isFinite(ttl)) throw Error("expired");
  return {validate_only:false,message:{topic:"guardian_nws_"+zone,
    data:{type:"guardian_nws_refresh",id:report,deadline:String(deadline),key},
    android:{ttl:ttl+"s",priority:"NORMAL"}}};
}

async function eligible(db, report, zone, deadline, now) {
  const row = await db.prepare(`SELECT r.*,EXISTS(SELECT 1 FROM supersedes WHERE previous=r.id) replaced
    FROM reports r WHERE id=?`).bind(report).first();
  if (!row || row.replaced || row.kind === "Cancel") return "cancelled";
  const result = warningEligibility(row,now);
  if (typeof result === "string") return ["expired","too-old"].includes(result) ? "expired" : "cancelled";
  if (!result.zones.includes(zone)) return "cancelled";
  const end = Math.min(deadline,result.deadline);
  return end <= now ? "expired" : end;
}

async function queue(db, mode, now) {
  const {results} = await db.prepare(`SELECT p.report,p.zone,p.deadline,r.*,EXISTS(SELECT 1 FROM supersedes WHERE previous=r.id) replaced
    FROM push_checks p JOIN reports r ON r.id=p.report
    WHERE p.mode='preview' AND p.outcome='eligible' AND p.checked>=? AND p.deadline>?
    AND NOT EXISTS(SELECT 1 FROM supersedes WHERE previous=p.report)
    AND NOT EXISTS(SELECT 1 FROM push_deliveries d WHERE d.report=p.report AND d.zone=p.zone)
    ORDER BY p.deadline LIMIT 100`).bind(now-hour,now).all();
  let queued = 0;
  for (const row of results) {
    const end = await eligible(db,row.report,row.zone,row.deadline,now);
    if (typeof end !== "number") continue;
    const result = await db.prepare(`INSERT INTO push_deliveries
      (report,zone,state,next_attempt,checked,deadline) VALUES(?,?,?,?,?,?)
      ON CONFLICT(report,zone) DO NOTHING`).bind(row.report,row.zone,mode==="live"?"pending":"dry-run",now,now,end).run();
    queued += result.meta.changes || 0;
  }
  return queued;
}

async function cleanup(db, now) {
  const expired = await db.prepare(`UPDATE push_deliveries SET state='expired',checked=?,
    attempt_id=CASE WHEN state='sending' THEN attempt_id ELSE NULL END,
    lease_until=CASE WHEN state='sending' THEN lease_until ELSE NULL END
    WHERE deadline<=? AND state IN ('pending','retry','sending','dry-run')`).bind(now,now).run();
  const cancelled = await db.prepare(`UPDATE push_deliveries SET state='cancelled',checked=?,
    attempt_id=CASE WHEN state='sending' THEN attempt_id ELSE NULL END,
    lease_until=CASE WHEN state='sending' THEN lease_until ELSE NULL END
    WHERE state IN ('pending','retry','sending','dry-run')
    AND EXISTS(SELECT 1 FROM supersedes WHERE previous=push_deliveries.report)`).bind(now).run();
  const exhausted = await db.prepare(`UPDATE push_deliveries SET state='failed',last_outcome='ambiguous',checked=?,attempt_id=NULL,lease_until=NULL
    WHERE state='sending' AND lease_until<=? AND attempts>=?`).bind(now,now,maxAttempts).run();
  await db.prepare(`UPDATE push_deliveries SET attempt_id=NULL,lease_until=NULL
    WHERE state IN ('cancelled','expired') AND lease_until<=?`).bind(now).run();
  const purged = await db.prepare(`DELETE FROM push_deliveries WHERE deadline<=? AND state IN ('accepted','failed','cancelled','expired')`)
    .bind(now-24*hour).run();
  return {expired:expired.meta.changes||0,cancelled:cancelled.meta.changes||0,failed:exhausted.meta.changes||0,purged:purged.meta.changes||0};
}

async function claim(db, row, now) {
  const attempt = crypto.randomUUID();
  return db.prepare(`UPDATE push_deliveries SET state='sending',attempts=attempts+1,attempt_id=?,lease_until=?,checked=?
    WHERE report=? AND zone=? AND attempts<? AND deadline>?
    AND ((state IN ('pending','retry','dry-run') AND next_attempt<=?) OR (state='sending' AND lease_until<=?))
    RETURNING *`).bind(attempt,now+leaseMs,now,row.report,row.zone,maxAttempts,now,now,now).first();
}

async function finish(db, row, outcome, now, retryAfter) {
  const retry = outcome.outcome === "retry" || outcome.outcome === "ambiguous";
  const failed = retry && row.attempts >= maxAttempts;
  const state = outcome.outcome === "accepted" ? "accepted" : outcome.outcome === "cancelled" ? "cancelled" :
    outcome.outcome === "expired" ? "expired" : retry && !failed ? "retry" : "failed";
  const delay = retryAfter ?? Math.min(maxRetry,1000*2**(row.attempts-1));
  const result = await db.prepare(`UPDATE push_deliveries SET
    state=CASE WHEN state IN ('cancelled','expired') THEN state ELSE ? END,
    provider_id=CASE WHEN ?='accepted' THEN ? ELSE provider_id END,last_status=?,last_outcome=?,
    checked=?,next_attempt=?,attempt_id=NULL,lease_until=NULL
    WHERE report=? AND zone=? AND attempt_id=? AND state IN ('sending','cancelled','expired')`)
    .bind(state,outcome.outcome,outcome.providerId??null,outcome.status??null,
      failed?"ambiguous":outcome.outcome,now,now+delay,row.report,row.zone,row.attempt_id).run();
  return {state,changed:result.meta.changes||0,providerAccepted:outcome.outcome==="accepted"};
}

async function release(db,row,now) {
  await db.prepare(`UPDATE push_deliveries SET state='retry',attempts=max(attempts-1,0),attempt_id=NULL,lease_until=NULL,
    next_attempt=?,checked=? WHERE report=? AND zone=? AND attempt_id=? AND state='sending'`)
    .bind(now+1000,now,row.report,row.zone,row.attempt_id).run();
}

export async function dispatch(db, {mode="dry-run",project,auth,get=fetch,clock=Date.now,max=20}={}) {
  if (!db) throw Error("Dispatch database required");
  if (!["dry-run","live"].includes(mode)) throw Error("Invalid dispatch mode");
  if (!Number.isInteger(max) || max<1 || max>100) throw Error("Invalid dispatch limit");
  if (mode==="live" && (!projectId.test(project||"") || typeof auth?.fetch!=="function"))
    throw Error("Live dispatch requires a Firebase project and private token binding");
  const now=clock();
  const counts={queued:0,attempted:0,accepted:0,retried:0,failed:0,cancelled:0,expired:0,purged:0};
  const cleaned=await cleanup(db,now);
  for (const [name,value] of Object.entries(cleaned)) counts[name]+=value;
  counts.queued=await queue(db,mode,now);
  if (mode!=="live") return counts;
  const {results} = await db.prepare(`SELECT * FROM push_deliveries WHERE deadline>? AND attempts<? AND
    ((state IN ('pending','retry','dry-run') AND next_attempt<=?) OR (state='sending' AND lease_until<=?))
    ORDER BY next_attempt,report,zone LIMIT ?`).bind(now,maxAttempts,now,now,max).all();
  let token;
  for (const candidate of results) {
    const row=await claim(db,candidate,clock());
    if (!row) continue;
    const start=clock();
    const end=await eligible(db,row.report,row.zone,row.deadline,start);
    if (typeof end!=="number") {
      const done=await finish(db,row,{outcome:end},start);
      if (done.changed) counts[end]++;
      continue;
    }
    if (end<=start) {
      const done=await finish(db,row,{outcome:"expired"},start);
      if (done.changed) counts.expired++;
      continue;
    }
    if (!token) {
      const response=await auth.fetch("https://internal/token",{method:"POST"});
      if (!response.ok) { await release(db,row,clock()); throw Error("Guardian dispatch authorization unavailable"); }
      const data=await response.json();
      if (typeof data.access_token!=="string" || !data.access_token) {
        await release(db,row,clock()); throw Error("Guardian dispatch authorization unavailable");
      }
      token=data.access_token;
    }
    const checked=clock();
    if (end<=checked) {
      const done=await finish(db,row,{outcome:"expired"},checked);
      if (done.changed) counts.expired++;
      continue;
    }
    const latest=await eligible(db,row.report,row.zone,end,checked);
    if (typeof latest!=="number") {
      const done=await finish(db,row,{outcome:latest},checked);
      if (done.changed) counts[latest]++;
      continue;
    }
    let outcome;
    try {
      const body=deliveryBody(row.report,row.zone,latest,checked,await key(row.report,row.zone));
      const response=await get("https://fcm.googleapis.com/v1/projects/"+project+"/messages:send",{
        method:"POST",redirect:"manual",signal:AbortSignal.timeout(8000),
        headers:{Authorization:"Bearer "+token,"Content-Type":"application/json"},body:JSON.stringify(body)});
      const data=await response.json().catch(()=>null);
      outcome={...providerOutcome(response.status,data,response.headers.get("Retry-After"),checked),status:response.status};
    } catch { outcome={outcome:"ambiguous"}; }
    const done=await finish(db,row,outcome,clock(),outcome.retryAfterMs);
    if (!done.changed) continue;
    counts.attempted++;
    if (done.providerAccepted) counts.accepted++;
    else if (done.state==="accepted") counts.accepted++;
    else if (done.state==="retry") counts.retried++;
    else if (done.state==="failed") counts.failed++;
    else if (done.state==="cancelled") counts.cancelled++;
    else if (done.state==="expired") counts.expired++;
  }
  return counts;
}
