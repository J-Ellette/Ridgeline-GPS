import { accountPayload, accountRoute, accountUid, draft } from "./planner-data.js";
import { decodeLines } from "./account-js/data.js";

export class PlannerSync {
  constructor(session) { this.session = session; }

  async list() {
    return this.session.rows("sync_items?select=uid,summary&kind=eq.route&deleted=is.false&order=uid.asc");
  }

  async open(uid) {
    if (!accountUid(uid)) throw new Error("Invalid route ID.");
    const rows = await this.session.rows(`sync_items?select=uid,payload,updated_at&kind=eq.route&deleted=is.false&uid=eq.${encodeURIComponent(uid)}&order=uid.asc`);
    if (!rows.length) throw new Error("This route is no longer on your account.");
    return rows[0];
  }

  async load(uid) { return accountRoute(await this.open(uid), decodeLines); }

  async save(value, uid = globalThis.crypto.randomUUID(), now = Date.now()) {
    const route = draft(value), linked = route.account;
    let original = null;
    if (linked) {
      const current = await this.open(linked.uid);
      if (current.updated_at !== linked.updated) throw new Error("This route changed elsewhere. Open it again before saving.");
      const opened = accountRoute(current, decodeLines);
      if (!opened.editable) throw new Error("This route now has routed geometry or stages. Open it as a manual copy instead.");
      original = current.payload;
    }
    const payload = accountPayload(route, original, now);
    const base = `${this.session.url}/rest/v1/sync_items`;
    const query = linked ? `?kind=eq.route&uid=eq.${encodeURIComponent(linked.uid)}&updated_at=eq.${encodeURIComponent(linked.updated)}&select=uid,updated_at` : "?select=uid,updated_at";
    const response = await this.session.request(`${base}${query}`, {
      method: linked ? "PATCH" : "POST",
      headers: { "Content-Type": "application/json", Prefer: "return=representation" + (linked ? "" : ",resolution=merge-duplicates") },
      body: JSON.stringify(linked ? { payload } : { kind: "route", uid, payload, deleted: false }),
    });
    const rows = response.status === 204 ? [] : await response.json();
    if (!rows.length) throw new Error(linked ? "This route changed elsewhere or is paused. Open it again before saving." : "The route wasn't saved. Free accounts can sync up to 100 routes; check your account limit.");
    return { ...route, name: payload.name, account: { uid: rows[0].uid, updated: rows[0].updated_at } };
  }
}
