// X8D. Never post an Android notification directly from an unverified push.
// A small data message requests a local refresh using the same NWS ID as GuardianWatch.
const events = new Set([
  "Red Flag Warning", "Flash Flood Warning", "Fire Weather Watch",
  "Evacuation Immediate", "Shelter In Place Warning", "Fire Warning",
  "Civil Emergency Message", "Civil Danger Warning", "Local Area Emergency",
  "Tsunami Warning", "Tsunami Advisory",
]);
const minute = 60000;
const maxAge = 15 * minute;

// Saved places can use an issued polygon even when there is no Android topic.
export function warningEligibility(row, now) {
  const p = JSON.parse(row.raw).properties;
  if (p.status !== "Actual" || !["Alert","Update"].includes(row.kind)) return "cancel-or-test";
  if (!events.has(row.event)) return "outside-watch";
  if (row.replaced) return "superseded";
  if ((p.ends != null && !Number.isFinite(Date.parse(p.ends))) ||
      (p.effective != null && !Number.isFinite(Date.parse(p.effective)))) return "invalid-time";
  if (row.issued > now || Date.parse(p.effective) > now) return "not-effective";
  if (!row.expires || row.expires <= now || Date.parse(p.ends) <= now) return "expired";
  if (row.issued + maxAge <= now) return "too-old";
  if (![p.senderName,p.sender].some(value => typeof value === "string" && value.trim())) return "missing-issuer";
  const zones = new Set();
  const codes = [...(Array.isArray(p.affectedZones) ? p.affectedZones : []),
    ...(Array.isArray(p.geocode?.UGC) ? p.geocode.UGC : [])];
  for (const value of codes) {
    const code = typeof value === "string" && value.split("/").pop();
    if (/^[A-Z]{2}[CZ][0-9]{3}$/.test(code)) zones.add(code);
  }
  const deadline = Math.min(row.expires, Date.parse(p.ends) || Infinity, row.issued + maxAge);
  if (deadline - now < 1000) return "expired";
  return { zones: [...zones], deadline };
}

export function decide(row, now) {
  const decision = warningEligibility(row, now);
  if (typeof decision !== "string" && !decision.zones.length) return "no-zone";
  return decision;
}

export function validationBody(report, zone, deadline, now) {
  const ttl = Math.floor((deadline-now)/1000);
  if (ttl < 1 || !Number.isFinite(ttl)) throw Error("expired");
  return {
    validate_only: true,
    message: {
      topic: "guardian_nws_" + zone,
      data: { type:"guardian_nws_refresh", id:report, deadline:String(deadline) },
      android: { ttl:ttl+"s", priority:"NORMAL" }
    }
  };
}

// Preview all eligible zones after a complete poll. The review queue never gates processing.
// Only the most recent hour is considered, so activation cannot replay the entire archive.
export async function preview(db, now) {
  const { results } = await db.prepare(`SELECT r.*,
    EXISTS(SELECT 1 FROM supersedes WHERE previous=r.id) replaced
    FROM reports r WHERE issued>=? AND issued<=? AND NOT EXISTS
    (SELECT 1 FROM push_checks WHERE report=r.id AND mode='preview')
    ORDER BY (event IN (${[...events].map(()=>"?").join(",")})) DESC, issued DESC LIMIT 100`)
    .bind(now-60*minute,now,...events).all();
  let writes = [];
  const flush = async () => {
    if (writes.length) await db.batch(writes);
    writes = [];
  };
  for (const row of results) {
    const plan = decide(row,now);
    // A future effective time may become eligible on a later poll.
    if (plan === "not-effective") continue;
    const skip = typeof plan === "string";
    for (const zone of skip ? [""] : plan.zones) {
      writes.push(db.prepare(`INSERT OR IGNORE INTO push_checks VALUES(?,?,'preview',?,?,?)`)
        .bind(row.id,zone,skip ? plan : "eligible",now,skip ? null : plan.deadline));
    }
    // Keep all zones for one report in a single transaction.
    if (writes.length >= 40) await flush();
  }
  await flush();
}

// Optional staging check via a private Worker service binding. Its only job is to
// supply a short-lived Firebase access token. No long-lived Google key on the site.
export async function validate(db, env, clock = Date.now, get = fetch) {
  if (!env.GUARDIAN_FCM_AUTH || !/^[a-z][a-z0-9-]{4,28}[a-z0-9]$/.test(env.GUARDIAN_FCM_PROJECT || "")) return;
  const { results } = await db.prepare(`SELECT p.* FROM push_checks p
    WHERE mode='preview' AND outcome='eligible' AND deadline>?
    AND NOT EXISTS (SELECT 1 FROM supersedes WHERE previous=p.report)
    AND NOT EXISTS (SELECT 1 FROM push_checks v WHERE v.report=p.report AND v.zone=p.zone AND v.mode='validate')
    ORDER BY deadline LIMIT 10`).bind(clock()+1000).all();
  if (!results.length) return;
  const auth = await env.GUARDIAN_FCM_AUTH.fetch("https://internal/token", { method:"POST" });
  if (!auth.ok) throw Error("Guardian validation authorization unavailable");
  const { access_token } = await auth.json();
  if (!access_token) throw Error("Missing validation token");
  for (const row of results) {
    const now = clock();
    if (row.deadline <= now+1000) continue;
    const claim = await db.prepare(`INSERT OR IGNORE INTO push_checks
      SELECT ?,?,'validate','checking',?,? WHERE NOT EXISTS
      (SELECT 1 FROM supersedes WHERE previous=?)`).bind(row.report,row.zone,now,row.deadline,row.report).run();
    if (!claim.meta.changes) continue;
    let outcome;
    try {
      const response = await get("https://fcm.googleapis.com/v1/projects/"+env.GUARDIAN_FCM_PROJECT+"/messages:send", {
        method:"POST",redirect:"manual",signal:AbortSignal.timeout(5000),
        headers:{ Authorization:"Bearer "+access_token, "Content-Type":"application/json" },
        body:JSON.stringify(validationBody(row.report,row.zone,row.deadline,clock()))
      });
      outcome = response.ok ? "validated" : "http-"+response.status;
    } catch { outcome = "validation-failed"; }
    await db.prepare(`UPDATE push_checks SET outcome=?,checked=? WHERE report=? AND zone=? AND mode='validate'`)
      .bind(outcome,clock(),row.report,row.zone).run();
  }
}
