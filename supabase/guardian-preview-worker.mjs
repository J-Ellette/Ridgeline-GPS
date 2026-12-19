import { pendingWarnings, purgeWarningPreviews, queueWarning, recheckPlace, reviewWarning } from "./guardian-matcher.mjs";
import { createZoneResolver } from "./guardian-zones.mjs";
import { dispatchWarnings, purgeDeliveries } from "./guardian-delivery.mjs";

// Private staging only. Supply a PostgreSQL query client and the D1 archive.
// A new sweep revisits the entire eligibility window, including late arrivals.
// Never export candidates, identifiers or database errors in the counters.
export function createPreviewWorker(db, archive, {get = fetch, clock = Date.now, delivery = null} = {}) {
  const zones = createZoneResolver(get, clock);
  return async function sweep() {
    const now = clock();
    const counts = {purged:await purgeWarningPreviews(db), scanned:0, incomplete:0,
      added:0, checked:0, reviewed:0, failed:0};
    let last = "";
    for (;;) {
      // Keep the lower bound aligned with warningEligibility's 15-minute window.
      const {results} = await archive.prepare(`
        SELECT id FROM reports r WHERE issued > ? AND issued <= ? AND expires > ?
          AND kind IN ('Alert','Update') AND id > ?
          AND NOT EXISTS (SELECT 1 FROM supersedes WHERE previous=r.id)
        ORDER BY id LIMIT 50`).bind(now-900000,now,now,last).all();
      for (const {id} of results) {
        counts.scanned++;
        try {
          const result = await queueWarning(db, archive, id, zones, clock);
          counts.added += result.added;
          if (result.state === "incomplete") counts.incomplete++;
        } catch {
          counts.failed++;
        }
      }
      if (results.length < 50) break;
      last = results.at(-1).id;
    }

    // Advance even past unresolved entries. They remain pending for the next sweep.
    let after = null;
    for (;;) {
      const page = await pendingWarnings(db, after);
      for (const {owner, report} of page) {
        counts.checked++;
        try {
          if (await reviewWarning(db, archive, owner, report, zones, clock, Boolean(delivery))) counts.reviewed++;
        } catch {
          counts.failed++;
        }
      }
      if (page.length < 100) break;
      after = page.at(-1);
    }
    if (delivery) {
      if (typeof delivery.send !== "function") throw Error("Delivery requires an explicit provider");
      await purgeDeliveries(db);
      const result = await dispatchWarnings(db,{...delivery,recheck:candidate=>recheckPlace(db,archive,candidate,zones,clock),clock});
      Object.assign(counts,{dispatchExpired:result.expired,attempted:result.attempted,accepted:result.accepted,
        retried:result.retried,deliveryFailed:result.failed,deliveryCancelled:result.cancelled});
    }
    return counts;
  };
}
