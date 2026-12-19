import { createHash, randomUUID } from "node:crypto";

const MAX_ATTEMPTS = 3;
const LEASE_MS = 30000;
const MAX_RETRY_MS = 300000;
const states = new Set(["accepted","retry","rejected","ambiguous","cancelled"]);

export function deliveryKey(owner, report) {
  return createHash("sha256").update(JSON.stringify([owner,report])).digest("hex");
}

export function providerOutcome(status, body, retryAfter) {
  if (status >= 200 && status < 300) {
    const id = typeof body?.name === "string" ? body.name : typeof body?.id === "string" ? body.id : null;
    return id && id.length <= 256 ? {outcome:"accepted",providerId:id} : {outcome:"ambiguous"};
  }
  if (status === 429 || status === 408 || status >= 500 && status < 600)
    return {outcome:"retry",retryAfterMs:retryDelay(retryAfter)};
  if (status >= 400 && status < 500) return {outcome:"rejected"};
  return {outcome:"ambiguous"};
}

function retryDelay(value) {
  if (typeof value === "number" && Number.isFinite(value)) return Math.max(0,Math.min(MAX_RETRY_MS,value*1000));
  if (typeof value !== "string") return undefined;
  if (/^\d+(\.\d+)?$/.test(value)) return Math.min(MAX_RETRY_MS,Number(value)*1000);
  const date = Date.parse(value);
  return Number.isFinite(date) ? Math.max(0,Math.min(MAX_RETRY_MS,date-Date.now())) : undefined;
}

function normalized(result) {
  if (!result || !states.has(result.outcome)) return {outcome:"ambiguous"};
  const status = Number.isInteger(result.status) && result.status >= 100 && result.status <= 599 ? result.status : null;
  if (result.outcome === "accepted") {
    const id = typeof result.providerId === "string" && result.providerId.trim() ? result.providerId : null;
    if (!id || id.length > 256) return {outcome:"ambiguous",status};
    return {outcome:"accepted",providerId:id,status};
  }
  if (result.outcome !== "retry") return {outcome:result.outcome,status};
  const delay = typeof result.retryAfterMs === "number" && Number.isFinite(result.retryAfterMs) ?
    Math.max(0,Math.min(MAX_RETRY_MS,result.retryAfterMs)) : undefined;
  return {outcome:"retry",status,retryAfterMs:delay};
}

export async function expireDeliveries(db) {
  const result = await db.query(`UPDATE guardian_private.warning_deliveries SET
    state='expired',attempt_id=null,lease_until=null,last_outcome='expired',place_ids='{}'
    WHERE deadline<=clock_timestamp() AND state IN ('pending','retry','sending')
    RETURNING 1`);
  return result.rows.length;
}

export async function purgeDeliveries(db) {
  const result = await db.query(`DELETE FROM guardian_private.warning_deliveries
    WHERE deadline<=clock_timestamp()-interval '1 day' RETURNING 1`);
  return result.rows.length;
}

async function exhaustDeliveries(db) {
  const result = await db.query(`UPDATE guardian_private.warning_deliveries SET
    state='failed',attempt_id=null,lease_until=null,last_outcome='ambiguous',place_ids='{}'
    WHERE state='sending' AND lease_until<=clock_timestamp() AND attempts>=3 AND deadline>clock_timestamp()
    RETURNING 1`);
  return result.rows.length;
}

async function claim(db, now, attempt, lease) {
  const result = await db.query(`WITH next AS (
    SELECT user_id,report_id FROM guardian_private.warning_deliveries
    WHERE deadline>$1::timestamptz AND attempts<$2 AND
      ((state IN ('pending','retry') AND next_attempt_at<=$1::timestamptz) OR
       (state='sending' AND lease_until<=$1::timestamptz))
    ORDER BY next_attempt_at,user_id,report_id FOR UPDATE SKIP LOCKED LIMIT 1
  ) UPDATE guardian_private.warning_deliveries d
    SET state='sending',attempts=d.attempts+1,attempt_id=$3::uuid,lease_until=$4::timestamptz
    FROM next WHERE d.user_id=next.user_id AND d.report_id=next.report_id
    RETURNING d.user_id AS owner,d.report_id AS report,d.deadline,d.attempts,d.attempt_id AS attempt,d.place_ids AS places,d.receipt_key AS receipt`,
    [new Date(now),MAX_ATTEMPTS,attempt,new Date(now+lease)]);
  return result.rows[0];
}

async function complete(db, row, result, now) {
  const value = normalized(result);
  const retry = value.outcome === "retry" || value.outcome === "ambiguous";
  const terminal = retry && row.attempts >= MAX_ATTEMPTS;
  const delay = value.retryAfterMs ?? Math.min(MAX_RETRY_MS,1000*2**(row.attempts-1));
  const state = value.outcome === "cancelled" ? "cancelled" : value.outcome === "accepted" ? "accepted" : retry && !terminal ? "retry" : "failed";
  const outcome = state === "failed" && retry ? "ambiguous" : value.outcome;
  const updated = await db.query(`UPDATE guardian_private.warning_deliveries SET
    state=CASE WHEN deadline<=$2::timestamptz THEN 'expired' ELSE $3 END,
    attempts=CASE WHEN $3='cancelled' THEN greatest(attempts-1,0) ELSE attempts END,
    last_outcome=CASE WHEN deadline<=$2::timestamptz THEN 'expired' ELSE $4 END,
    last_status=$5,provider_id=CASE WHEN deadline>$2::timestamptz AND $3='accepted' THEN $6 ELSE null END,
    accepted_at=CASE WHEN deadline>$2::timestamptz AND $3='accepted' THEN $2::timestamptz ELSE null END,
    place_ids=CASE WHEN deadline<=$2::timestamptz OR $3 IN ('accepted','failed','cancelled') THEN '{}'::uuid[] ELSE place_ids END,
    attempt_id=null,lease_until=null,next_attempt_at=$7::timestamptz
    WHERE user_id=$1 AND report_id=$8 AND attempt_id=$9::uuid AND state='sending' RETURNING 1`,
    [row.owner,new Date(now),state,outcome,value.status ?? null,value.providerId ?? null,new Date(now+delay),row.report,row.attempt]);
  return updated.rows.length > 0;
}

async function release(db,row,now) {
  await db.query(`UPDATE guardian_private.warning_deliveries SET
    state='retry',attempts=greatest(attempts-1,0),attempt_id=null,lease_until=null,
    next_attempt_at=$2::timestamptz WHERE user_id=$1 AND report_id=$3 AND attempt_id=$4::uuid AND state='sending'`,
    [row.owner,new Date(now+1000),row.report,row.attempt]);
}

export async function dispatchWarnings(db, {send,recheck,clock=Date.now,max=20,leaseMs=LEASE_MS}={}) {
  return dispatch(db,{send,recheck,clock,max,leaseMs});
}

async function dispatch(db, {send,recheck,clock=Date.now,max=20,leaseMs=LEASE_MS}={}) {
  if (typeof send !== "function") return {expired:0,attempted:0,accepted:0,retried:0,failed:0,cancelled:0};
  if (typeof recheck !== "function") throw Error("Delivery requires archive and subscription recheck");
  if (!Number.isInteger(max) || max < 1 || max > 100 || !Number.isInteger(leaseMs) || leaseMs < 1000 || leaseMs > 120000)
    throw Error("Invalid delivery limits");
  const counts = {expired:await expireDeliveries(db),attempted:0,accepted:0,retried:0,failed:await exhaustDeliveries(db),cancelled:0};
  for (let i=0;i<max;i++) {
    const now = clock();
    const row = await claim(db,now,randomUUID(),leaseMs);
    if (!row) break;
    let result;
    try {
      const candidate = {owner:row.owner,report:row.report,places:row.places,deadline:new Date(row.deadline).getTime()};
      let current;
      try { current = row.places?.length && await recheck(candidate); }
      catch { await release(db,row,clock()); continue; }
      if (!current) {
        if (await complete(db,row,{outcome:"cancelled"},clock())) counts.cancelled++;
        continue;
      }
      result = await send({key:deliveryKey(row.owner,row.report),report:row.report,
        deadline:new Date(row.deadline).getTime(),attempt:row.attempts,receipt:row.receipt});
    } catch { result = {outcome:"ambiguous"}; }
    const end = clock();
    if (end >= new Date(row.deadline).getTime()) {
      await complete(db,row,{outcome:"ambiguous"},end);
      counts.expired++;
      continue;
    }
    const value = normalized(result);
    if (!await complete(db,row,value,end)) continue;
    counts.attempted++;
    if (value.outcome === "accepted") counts.accepted++;
    else if (["retry","ambiguous"].includes(value.outcome) && row.attempts < MAX_ATTEMPTS) counts.retried++;
    else counts.failed++;
  }
  return counts;
}
