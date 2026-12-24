// Guardian monitoring is independent of Android notification delivery.
import { auth, publishable } from "./supabase.js";
const hour = 3600000;
const lastGood = "SELECT max(at) AS at FROM polls WHERE success=1";
const string = x => typeof x === "string" ? x.trim() : "";

export function archiveLatency(rows) {
  const delays = rows.map(r => r.delay).filter(n => Number.isFinite(n) && n >= 0).sort((a,b) => a-b);
  if (!delays.length) return null;
  const percentile = p => delays[Math.min(delays.length-1, Math.ceil(delays.length*p)-1)];
  return { samples: delays.length, median: percentile(0.5), p95: percentile(0.95), max: delays.at(-1) };
}

export async function poll(db, now = Date.now(), get = fetch) {
  const last = (await db.prepare(lastGood).first()).at;
  // Bound initial work. Later runs overlap by ten minutes for late postings.
  const start = Math.max(now - 24 * hour, (last ?? now - hour) - 10 * 60000);
  let url = new URL("https://api.weather.gov/alerts");
  url.search = new URLSearchParams({ start: new Date(start).toISOString(), end: new Date(now).toISOString(),
    status: "actual", limit: "500" });
  let scanned = 0, added = 0, rejected = 0, problem = null;
  try {
    const visited = new Set();
    for (let page = 0; url; page++) {
      // Distinguish a loop from a large backlog without logging upstream cursors.
      if (url.origin !== "https://api.weather.gov" || url.pathname !== "/alerts" || url.username || url.password)
        throw Error("Incomplete pagination: unexpected endpoint");
      url.hash = "";
      if (visited.has(url.href)) throw Error("Incomplete pagination: repeated page");
      if (page >= 12) throw Error("Incomplete pagination: 12-page limit");
      visited.add(url.href);
      const r = await get(url, { headers: { "User-Agent": "RidgelineGuardian (https://ridgelinegps.com)",
        Accept: "application/geo+json" }, redirect: "manual", signal: AbortSignal.timeout(20000) });
      if (!r.ok) throw Error("NWS HTTP " + r.status);
      const body = await r.json();
      if (!Array.isArray(body.features)) throw Error("Invalid collection");
      let statements = [];
      async function flush() {
        if (!statements.length) return;
        for (const result of await db.batch(statements))
          added += result.results?.length || 0;
        statements = [];
      }
      for (const feature of body.features) {
        scanned++;
        const p = feature?.properties;
        const issued = Date.parse(p?.sent);
        const expires = Date.parse(p?.expires);
        if (p?.status !== "Actual" || !["Alert","Update","Cancel"].includes(p.messageType) ||
          !string(p.id) || !string(p.event) || !Number.isFinite(issued) ||
          (p.messageType !== "Cancel" && !Number.isFinite(expires))) {
          rejected++;
          continue;
        }
        statements.push(db.prepare(`INSERT INTO reports VALUES(?,?,?,?,?,?,?,?,?,?)
          ON CONFLICT(id) DO NOTHING RETURNING id`).bind(p.id, p.event, string(p.senderName) || string(p.sender),
          string(p.areaDesc), p.messageType, string(p.severity), issued, Number.isFinite(expires) ? expires : null,
          now, JSON.stringify(feature)));
        if (p.messageType !== "Alert" && Array.isArray(p.references)) {
          for (const ref of p.references) {
            const id = string(ref?.identifier);
            if (id && id !== p.id) statements.push(db.prepare(
              "INSERT OR IGNORE INTO supersedes VALUES(?,?)").bind(p.id, id));
          }
        }
        if (statements.length >= 40) await flush();
      }
      await flush();
      const next = body.pagination?.next;
      if (next && (typeof next !== "string" || !URL.canParse(next, url)))
        throw Error("Incomplete pagination: invalid link");
      url = next ? new URL(next, url) : null;
    }
  } catch (e) {
    problem = String(e.message).slice(0, 160);
  }
  await db.prepare("INSERT OR REPLACE INTO polls VALUES(?,?,?,?,?,?)")
    .bind(now, problem ? 0 : 1, scanned, added, rejected, problem).run();
  if (problem) throw Error(problem);
  return { rejected };
}

const reply = (body, status = 200) => Response.json(body, { status, headers: { "Cache-Control": "private, no-store" } });
const fail = (message, status) => reply({ message }, status);
export async function guardianApi(request, env, get = fetch) {
  const token = request.headers.get("Authorization");
  if (!/^Bearer \S+$/.test(token || "")) return fail("Sign in", 401);
  const admins = (env.GUARDIAN_ADMINS || "").split(",").map(s => s.trim()).filter(Boolean);
  if (!admins.length) return fail("Administrator access required", 403);
  try {
    const user = await get(auth, { headers: { Authorization: token, apikey: publishable }, redirect: "manual" });
    if (!user.ok) return fail("Authentication failed", [401,403].includes(user.status) ? 401 : 503);
    const { id } = await user.json();
    if (!admins.includes(id)) return fail("Administrator access required", 403);
    const db = env.GUARDIAN_DB;
    if (!db) return fail("Monitoring database is not configured", 503);
    const q = new URL(request.url).searchParams;
    const report = q.get("id");
    if (q.get("fcm") === "health") {
      if (request.method !== "GET") return fail("Method not allowed", 405);
      if (!env.GUARDIAN_FCM_PROJECT || !env.GUARDIAN_FCM_AUTH) return reply({configured:false,available:false},503);
      let response;
      try { response = await env.GUARDIAN_FCM_AUTH.fetch("https://internal/token",{method:"POST",signal:AbortSignal.timeout(10000)}); }
      catch { return reply({configured:true,available:false,reason:"binding-unavailable",message:"binding-unavailable"},503); }
      if (!response.ok) {
        const detail = await response.json().catch(()=>({}));
        const reason = /^(missing-or-invalid-credential|project-mismatch|google-\d{3}|invalid-google-response|signing-failed|network-failed|network-timeout|request-body)$/.test(detail.error) ? detail.error : "private-worker-error";
        return reply({configured:true,available:false,reason,message:reason},503);
      }
      const data = await response.json();
      if (typeof data.access_token !== "string" || !data.access_token.trim()) return reply({configured:true,available:false,reason:"invalid-token",message:"invalid-token"},503);
      return reply({configured:true,available:true});
    }
    if (request.method === "POST") {
      if (!report || !request.headers.get("content-type")?.startsWith("application/json"))
        return fail("Report and JSON required", 400);
      const data = await request.json().catch(() => null);
      if (!["Reviewed","Flagged","Resolved"].includes(data?.verdict) ||
          typeof data.note !== "string" || data.note.length > 2000 ||
          (data.verdict === "Flagged" && !data.note.trim())) return fail("Check verdict and note", 400);
      const result = await db.prepare(`INSERT INTO reviews(report,actor,at,verdict,note)
        SELECT id,?,?,?,? FROM reports WHERE id=?`).bind(id, Date.now(), data.verdict, data.note.trim(), report).run();
      return result.meta.changes ? reply({ saved: true }) : fail("Unknown report", 404);
    }
    if (request.method !== "GET") return fail("Method not allowed", 405);
    const rows = async (sql,...params) => (await db.prepare(sql).bind(...params).all()).results;
    if (report) {
      const item = await db.prepare("SELECT * FROM reports WHERE id=?").bind(report).first();
      if (!item) return fail("Unknown report", 404);
      // Never proxy arbitrary URLs. Only serve a zone listed on this archived record.
      const zone = q.get("zone");
      if (zone !== null) {
        const allowed = JSON.parse(item.raw).properties.affectedZones;
        if (!Array.isArray(allowed) || !allowed.includes(zone) ||
            !/^https:\/\/api\.weather\.gov\/zones\/(forecast|county|fire|public|marine|coastal|offshore|land)\/[A-Z]{2}[CZ]\d{3}$/.test(zone))
          return fail("Unknown zone",400);
        const boundary = await get(zone,{redirect:"manual",signal:AbortSignal.timeout(8000),
          headers:{"User-Agent":"RidgelineGuardian (https://ridgelinegps.com)",Accept:"application/geo+json"}});
        if (!boundary.ok) return fail("Zone unavailable",502);
        return reply({geometry:(await boundary.json()).geometry});
      }
      const history = await rows("SELECT * FROM reviews WHERE report=? ORDER BY seq DESC", report);
      const related = await rows(`SELECT id,event,issued,kind FROM reports WHERE id IN (
        SELECT previous FROM supersedes WHERE successor=? UNION SELECT successor FROM supersedes WHERE previous=?)
        ORDER BY issued DESC`,report,report);
      const checks = await rows("SELECT * FROM push_checks WHERE report=? ORDER BY checked DESC,zone",report);
      const deliveries = await rows(`SELECT zone,state,attempts,last_status,last_outcome,checked,deadline,provider_id
        FROM push_deliveries WHERE report=? ORDER BY zone`,report);
      const duplicate = await db.prepare("SELECT repeats,last_seen FROM duplicate_reports WHERE report=?").bind(report).first();
      const lastGoodAt = (await db.prepare(lastGood).first()).at;
      return reply({ item, history, related, checks, deliveries, duplicate, lastGoodAt });
    }
    const term = string(q.get("q")).slice(0,120);
    const offset = Math.max(0, parseInt(q.get("offset"),10) || 0);
    const items = await rows(`WITH archive AS (
      SELECT id,event,agency,area,kind,severity,issued,expires,received,
      COALESCE((SELECT verdict FROM reviews WHERE report=r.id ORDER BY seq DESC LIMIT 1),'Unreviewed') verdict,
      CASE WHEN kind='Cancel' THEN 'Cancellation'
        WHEN EXISTS(SELECT 1 FROM supersedes JOIN reports next ON next.id=successor
          WHERE previous=r.id AND next.kind='Cancel') THEN 'Cancelled'
        WHEN EXISTS(SELECT 1 FROM supersedes WHERE previous=r.id) THEN 'Updated'
        WHEN expires<=? THEN 'Expired' ELSE 'Current' END state FROM reports r)
      SELECT * FROM archive WHERE (?='' OR instr(lower(event||' '||agency||' '||area||' '||id),lower(?))>0)
      AND (?='' OR verdict=?) AND (?='' OR state=?) ORDER BY issued DESC,id LIMIT 51 OFFSET ?`,
      Date.now(), term, term, q.get("review") || "", q.get("review") || "", q.get("state") || "", q.get("state") || "", offset);
    const totals = await db.prepare(`SELECT count(*) archived,
      count(CASE WHEN issued >= ? THEN 1 END) recent,
      count(CASE WHEN verdict IS NULL THEN 1 END) pending,
      count(CASE WHEN verdict='Flagged' THEN 1 END) flagged
      FROM reports r LEFT JOIN reviews v ON v.seq=(
        SELECT max(seq) FROM reviews WHERE report=r.id)`).bind(Date.now()-24*hour).first();
    const push = await rows(`SELECT mode,outcome,count(*) n,count(DISTINCT report) reports
      FROM push_checks WHERE checked>=? GROUP BY mode,outcome ORDER BY mode,outcome`,Date.now()-24*hour);
    const dispatch = await rows(`SELECT state outcome,count(*) n,count(DISTINCT report) reports
      FROM push_deliveries WHERE checked>=? GROUP BY state ORDER BY state`,Date.now()-24*hour);
    const recentPolls = (await db.prepare("SELECT * FROM polls ORDER BY at DESC LIMIT 10").all()).results;
    const latency = archiveLatency(await rows(`SELECT received-issued delay FROM reports
      WHERE received>=? AND issued<=received ORDER BY received DESC LIMIT 1000`, Date.now()-24*hour));
    return reply({ items: items.slice(0,50), more: items.length > 50, totals, push,
      dispatch,
      lastGood: (await db.prepare(lastGood).first()).at,
      lastAttempt: recentPolls[0]?.at ?? null, cadenceSeconds: 60, latency, polls: recentPolls });
  } catch {
    return fail("Monitoring unavailable", 503);
  }
}
