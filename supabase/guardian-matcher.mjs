// Private X8G worker logic. No HTTP route, device tokens, location logs or sends.
// Only the trusted matcher may read active_watches. The website never receives its rows.
import { warningEligibility } from "../website/src/guardian-push.js";
import { polygonBounds } from "../website/public/guardian-review.js";
import { routeGeometry } from "../website/public/hazards-data.js";

const milesToKm = 1.609344;

// Never substitute an entire zone for a malformed or nonmatching issued polygon.
function polygons(geometry) {
  if (!polygonBounds(geometry)) return null;
  const parts = geometry.type === "Polygon" ? [geometry.coordinates] : geometry.coordinates;
  for (const rings of parts) {
    for (const ring of rings) {
      const last = ring.at(-1);
      if (ring[0][0] !== last[0] || ring[0][1] !== last[1]) return null;
      if (new Set(ring.map(([x,y]) => x + "," + y)).size < 3) return null;
    }
  }
  return parts;
}

// Give each component a continuous longitude range around its first vertex. Otherwise
// an Aleutian ring crossing 180 degrees can appear to cover the rest of the world.
function intersects(watch, parts) {
  return parts.some(rings => {
    const origin = rings[0][0][0];
    const unwrap = x => origin + ((x - origin + 540) % 360) - 180;
    const coordinates = rings.map(ring => ring.map(([x,y]) => [unwrap(x), y]));
    const point = [watch.latitude, unwrap(watch.longitude)];
    const result = routeGeometry({type:"Polygon", coordinates}, [point]);
    return result.distance <= watch.radius_miles * milesToKm;
  });
}

function eligible(row, now) {
  if (!row || !Number.isFinite(now) || !Number.isFinite(row.issued) ||
      !Number.isFinite(row.expires) || ![0,false].includes(row.replaced)) return null;
  let feature;
  try { feature = JSON.parse(row.raw); } catch { return null; }
  const p = feature?.properties;
  if (!p || p.id !== row.id || p.event !== row.event || p.messageType !== row.kind) return null;
  const decision = warningEligibility(row, now);
  if (typeof decision === "string") return null;
  return {geometry: feature.geometry, ...decision};
}

// Caller supplies previously resolved official zone polygons by UGC code. An unavailable
// zone is an incomplete check, never evidence that an unmatched watch is outside.
export function matchWarning(row, watches, zones, now) {
  const warning = eligible(row, now);
  if (!warning) return {state:"ineligible", candidates:[]};
  const issued = warning.geometry != null;
  const shapes = issued ? [polygons(warning.geometry)] :
    warning.zones.map(code => polygons(zones.get(code)));
  const incomplete = !shapes.length || shapes.some(shape => !shape);
  const owners = new Map();
  for (const watch of watches) {
    if (watch.kind !== "WARNINGS" || !watch.user_id || !watch.place_id ||
        !Number.isInteger(watch.radius_miles) || watch.radius_miles < 1 || watch.radius_miles > 100 ||
        !Number.isFinite(watch.latitude) || Math.abs(watch.latitude) > 90 ||
        !Number.isFinite(watch.longitude) || Math.abs(watch.longitude) > 180 ||
        !watch.consent_at || !(new Date(watch.consent_at).getTime() <= row.issued)) continue;
    if (!shapes.some(parts => parts && intersects(watch, parts))) continue;
    if (!owners.has(watch.user_id)) owners.set(watch.user_id, new Set());
    owners.get(watch.user_id).add(watch.place_id);
  }
  const candidates = Array.from(owners, ([owner, ids]) => ({
    owner, places:[...ids].sort(), report:row.id, deadline:warning.deadline,
  }));
  return {state: incomplete ? "incomplete" : "complete", candidates};
}

async function report(archive, id) {
  return archive.prepare(`SELECT r.id,r.raw,r.event,r.kind,r.issued,r.expires,
    EXISTS(SELECT 1 FROM supersedes WHERE previous=r.id) replaced
    FROM reports r WHERE r.id=?`).bind(id).first();
}

async function active(db, owner) {
  const sql = `SELECT user_id,place_id,latitude,longitude,kind,radius_miles,consent_at
    FROM guardian_private.active_watches WHERE kind='WARNINGS'`;
  const result = owner ? await db.query(sql + " AND user_id=$1", [owner]) : await db.query(sql);
  return result.rows;
}

// Only public zone references leave the matcher. Re-read after network I/O so a
// cancellation during lookup wins and a changed report cannot reuse old shapes.
async function boundaries(archive, id, zones, clock) {
  const row = await report(archive, id);
  const warning = eligible(row, clock());
  if (!warning || warning.geometry != null || typeof zones !== "function") return [row, zones];
  const shapes = await zones(JSON.parse(row.raw).properties.affectedZones);
  const latest = await report(archive, id);
  return [latest, latest?.raw === row.raw ? shapes : new Map()];
}

// Read-only preview. The private queue below handles repeated polls.
export async function previewPlaces(db, archive, id, zones, clock = Date.now) {
  const [row, shapes] = await boundaries(archive, id, zones, clock);
  if (!eligible(row, clock())) return {state:"ineligible", candidates:[]};
  return matchWarning(row, await active(db), shapes, clock());
}

// Repeat both reads immediately before handoff. Never add a place that was not selected
// originally, or extend a preview's expiry because its cached candidate was retried.
export async function recheckPlace(db, archive, candidate, zones, clock = Date.now) {
  if (!candidate.owner || !(candidate.deadline > clock())) return null;
  const [initial, shapes] = await boundaries(archive, candidate.report, zones, clock);
  const watches = await active(db, candidate.owner);
  const row = await report(archive, candidate.report);
  if (!row || row.raw !== initial?.raw) return null;
  const now = clock();
  if (candidate.deadline <= now) return null;
  const result = matchWarning(row, watches, shapes, now);
  const fresh = result.candidates.find(c => c.owner === candidate.owner && c.report === candidate.report);
  if (!fresh) return null;
  const places = fresh.places.filter(id => candidate.places.includes(id));
  return places.length ? {...fresh, places, deadline:Math.min(candidate.deadline, fresh.deadline)} : null;
}

// Local dry run only. A completed preview must never count as a provider acknowledgement.
// One atomic insert per owner lets a partially failed poll resume without duplicating work.
export async function queueWarning(db, archive, id, zones, clock = Date.now) {
  const preview = await previewPlaces(db, archive, id, zones, clock);
  let added = 0;
  for (const candidate of preview.candidates) {
    const now = clock();
    if (candidate.deadline <= now) continue;
    const result = await db.query(`
      INSERT INTO guardian_private.warning_previews(user_id,report_id,deadline,place_ids)
      SELECT user_id, $2, $3::timestamptz, array_agg(place_id ORDER BY place_id)
      FROM guardian_private.active_watches
      WHERE user_id=$1 AND kind='WARNINGS' AND place_id=ANY($4::uuid[])
        AND $3::timestamptz > clock_timestamp()
      GROUP BY user_id
      ON CONFLICT (user_id,report_id) DO NOTHING
      RETURNING 1`, [candidate.owner, candidate.report, new Date(candidate.deadline), candidate.places]);
    added += result.rows.length;
  }
  return {state: preview.state, added};
}

// Read without holding a transaction across the archive call. Only one reviewer can
// transition a pending row and receive the result. Exceptions leave the row retryable.
export async function reviewWarning(db, archive, owner, id, zones, clock = Date.now, delivery = false) {
  const {rows} = await db.query(`
    SELECT place_ids, deadline, clock_timestamp()::text AS started FROM guardian_private.warning_previews
    WHERE user_id=$1 AND report_id=$2 AND reviewed_at IS NULL
      AND deadline > clock_timestamp()`, [owner,id]);
  if (!rows.length) return null;
  const candidate = {owner, report:id, places:rows[0].place_ids,
    deadline:new Date(rows[0].deadline).getTime()};
  const fresh = await recheckPlace(db, archive, candidate, zones, clock);
  if (!fresh || fresh.deadline <= clock()) return null;

  // Recheck the private view in the same statement as the transition. If any selected
  // subscription changed during archive I/O, retry the match on the next pass.
  const changed = await db.query(delivery ? `
    WITH completed AS (
      UPDATE guardian_private.warning_previews q
      SET reviewed_at=clock_timestamp(), place_ids='{}'
      WHERE q.user_id=$1 AND q.report_id=$2 AND q.reviewed_at IS NULL
        AND least(q.deadline,$3::timestamptz) > clock_timestamp()
        AND cardinality($4::uuid[]) = (
          SELECT count(*) FROM guardian_private.active_watches w
          WHERE w.user_id=q.user_id AND w.kind='WARNINGS' AND w.place_id=ANY($4::uuid[])
            AND w.consent_at <= $5::timestamptz)
      RETURNING q.user_id,q.report_id,q.deadline
    ), recorded AS (
      INSERT INTO guardian_private.warning_deliveries(user_id,report_id,deadline,state,place_ids)
      SELECT user_id,report_id,least(deadline,$3::timestamptz),'pending',$4::uuid[] FROM completed
      ON CONFLICT(user_id,report_id) DO UPDATE SET user_id=excluded.user_id
      RETURNING 1
    ) SELECT 1 FROM completed WHERE EXISTS (SELECT 1 FROM recorded)` : `
    UPDATE guardian_private.warning_previews q
    SET reviewed_at=clock_timestamp(), place_ids='{}'
    WHERE q.user_id=$1 AND q.report_id=$2 AND q.reviewed_at IS NULL
      AND least(q.deadline,$3::timestamptz) > clock_timestamp()
      AND cardinality($4::uuid[]) = (
        SELECT count(*) FROM guardian_private.active_watches w
        WHERE w.user_id=q.user_id AND w.kind='WARNINGS' AND w.place_id=ANY($4::uuid[])
          AND w.consent_at <= $5::timestamptz)
    RETURNING 1`, [owner,id,new Date(fresh.deadline),fresh.places,rows[0].started]);
  return changed.rows.length ? fresh : null;
}

// Recover pending work without storing place coordinates or requiring an in-memory poll cursor.
// Callers still need to resolve zones and run reviewWarning on each key.
export async function pendingWarnings(db, after = null) {
  const result = await db.query(`
    SELECT user_id AS owner, report_id AS report FROM guardian_private.warning_previews
    WHERE reviewed_at IS NULL AND deadline > clock_timestamp()
      AND ($1::uuid IS NULL OR (user_id,report_id) > ($1::uuid,$2::text))
    ORDER BY user_id,report_id LIMIT 100`, [after?.owner ?? null,after?.report ?? null]);
  return result.rows;
}

export async function purgeWarningPreviews(db) {
  const result = await db.query(`
    DELETE FROM guardian_private.warning_previews WHERE deadline <= clock_timestamp()`);
  return result.affectedRows ?? result.rowCount;
}
