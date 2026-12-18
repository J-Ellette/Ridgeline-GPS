/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */

// Signing in on the website (Session W4): the same Supabase account as the app, by a code sent to the email or
// with Google. The session is kept for this tab only, or on this computer if the member ticks "Keep me signed
// in". Signing out ends this session alone, not the phone's.

const KEY = "ridgeline-session";
const VERIFIER = "ridgeline-verifier";
const NEXT = "ridgeline-next";
const EARLY_S = 60;

export class SignedOut extends Error {}
export class Offline extends Error {}
/** Turned down by the server; [word] is its reason when it gives one ("limit", "banned", ...). */
export class Refused extends Error {
  constructor(status, word = "") {
    super(`HTTP ${status}`);
    this.status = status;
    this.word = word;
  }
}

/** Where to go back to after signing in: only our own pages, whatever the address says. */
export const safeNext = (path) => (path === "/admin/guardian" || typeof path === "string" && (/^\/(community|messages|u)(\/[\w-]+)*(\?[^#\\\s]*)?$/.test(path) || /^\/plan(?:\?route=[A-Za-z0-9_-]{1,64})?$/.test(path) || /^\/historical\/[a-z0-9-]{1,80}$/.test(path)) ? path : null);

const base64url = (bytes) => btoa(String.fromCharCode(...bytes)).replaceAll("+", "-").replaceAll("/", "_").replaceAll("=", "");

export class Session {
  constructor({ url, key, fetch = (...a) => globalThis.fetch(...a), tab = globalThis.sessionStorage, computer = globalThis.localStorage, now = () => Date.now() / 1000 }) {
    Object.assign(this, { url, key, fetch, tab, computer, now });
    this.renewing = null;
  }

  #read() {
    for (const [store, keep] of [[this.tab, false], [this.computer, true]]) {
      try {
        const s = JSON.parse(store.getItem(KEY));
        if (s?.access && s?.refresh) return { ...s, keep };
      } catch { /* not ours */ }
    }
    return null;
  }

  #save(reply, keep) {
    if (!reply?.access_token || !reply.refresh_token || !reply.user?.id) throw new Error("No session in the reply");
    const s = {
      access: reply.access_token,
      refresh: reply.refresh_token,
      expires: reply.expires_at ?? this.now() + (reply.expires_in ?? 3600),
      email: reply.user.email ?? "",
    };
    this.forget();
    (keep ? this.computer : this.tab).setItem(KEY, JSON.stringify(s));
    return s;
  }

  forget() {
    this.tab.removeItem(KEY);
    this.computer.removeItem(KEY);
  }

  get signedIn() { return this.#read() !== null; }
  get email() { return this.#read()?.email ?? ""; }

  /** Kept for this tab while signing in, which for Google leaves the site and comes back. */
  get next() { return safeNext(this.tab.getItem(NEXT)); }
  set next(path) {
    if (safeNext(path)) this.tab.setItem(NEXT, path);
    else this.tab.removeItem(NEXT);
  }

  async #post(path, body, token) {
    const headers = { apikey: this.key, "Content-Type": "application/json" };
    if (token) headers.Authorization = `Bearer ${token}`;
    try {
      return await this.fetch(`${this.url}${path}`, { method: "POST", headers, body: JSON.stringify(body) });
    } catch {
      throw new Offline("No connection");
    }
  }

  /** Sends a code. Never makes an account, and never says whether the address has one. */
  async sendCode(email) {
    const r = await this.#post("/auth/v1/otp", { email, create_user: false });
    if (r.status === 429 || r.status >= 500) throw new Refused(r.status);
  }

  /** Signs in with the code; false if it was wrong or too old. */
  async useCode(email, code, keep) {
    const r = await this.#post("/auth/v1/verify", { type: "email", email, token: code });
    if (r.status === 429 || r.status >= 500) throw new Refused(r.status);
    if (!r.ok) return false;
    this.#save(await r.json(), keep);
    return true;
  }

  /** The address to go to for Google; it comes back to [back] with ?code=. */
  async googleUrl(back, keep) {
    const verifier = base64url(crypto.getRandomValues(new Uint8Array(48)));
    this.tab.setItem(VERIFIER, JSON.stringify({ verifier, keep }));
    const hash = await crypto.subtle.digest("SHA-256", new TextEncoder().encode(verifier));
    const query = new URLSearchParams({ provider: "google", redirect_to: back, code_challenge: base64url(new Uint8Array(hash)), code_challenge_method: "s256" });
    return `${this.url}/auth/v1/authorize?${query}`;
  }

  /** Back from Google: swaps the code for a session. Only the tab that asked can. */
  async finishGoogle(code) {
    let asked = null;
    try { asked = JSON.parse(this.tab.getItem(VERIFIER)); } catch { /* handled below */ }
    this.tab.removeItem(VERIFIER);
    if (!asked?.verifier) return false;
    const r = await this.#post("/auth/v1/token?grant_type=pkce", { auth_code: code, code_verifier: asked.verifier });
    if (!r.ok) return false;
    this.#save(await r.json(), asked.keep === true);
    return true;
  }

  async signOut() {
    const s = this.#read();
    this.forget();
    if (s) await this.#post("/auth/v1/logout?scope=local", {}, s.access).catch(() => {});
  }

  /** A working access token, renewed when it's about to run out or [refused] was turned down. */
  async token(refused = null) {
    const s = this.#read();
    if (!s) throw new SignedOut();
    if (s.access !== refused && s.expires - EARLY_S > this.now()) return s.access;
    this.renewing ??= this.#alone(() => this.#renew(s.access)).finally(() => { this.renewing = null; });
    return this.renewing;
  }

  /** Open tabs renew one at a time: a refresh token works once. */
  #alone(block) {
    return globalThis.navigator?.locks ? navigator.locks.request(KEY, block) : block();
  }

  async #renew(old) {
    const s = this.#read();
    if (!s) throw new SignedOut();
    if (s.access !== old) return s.access; // another tab did it
    const r = await this.#post("/auth/v1/token?grant_type=refresh_token", { refresh_token: s.refresh });
    if (r.status === 429 || r.status >= 500) throw new Refused(r.status);
    if (!r.ok) {
      this.forget();
      throw new SignedOut();
    }
    const reply = await r.json();
    if (!this.signedIn) throw new SignedOut(); // signed out meanwhile
    return this.#save(reply, s.keep).access;
  }

  /** A request as the member, tried once more with a new token if the old one was refused. */
  async request(url, init = {}) {
    let refused = null;
    for (;;) {
      const token = await this.token(refused);
      const headers = { ...init.headers, Authorization: `Bearer ${token}` };
      if (url.startsWith(this.url)) headers.apikey = this.key;
      let r;
      try {
        r = await this.fetch(url, { ...init, headers });
      } catch {
        throw new Offline("No connection");
      }
      if (r.ok) return r;
      if (r.status !== 401) {
        const why = await r.json().catch(() => null);
        throw new Refused(r.status, String(why?.message ?? why?.error ?? ""));
      }
      if (refused !== null) {
        this.forget();
        throw new SignedOut();
      }
      refused = token;
    }
  }

  async rpc(name, args) {
    const r = await this.request(`${this.url}/rest/v1/rpc/${name}`, { method: "POST", headers: { "Content-Type": "application/json" }, body: JSON.stringify(args) });
    const text = await r.text();
    return text ? JSON.parse(text) : null;
  }

  /** What anyone may read, as the member when there is one. */
  async open(name, args) {
    if (this.signedIn) {
      try {
        return await this.rpc(name, args);
      } catch (e) {
        if (!(e instanceof SignedOut)) throw e;
      }
    }
    const r = await this.#post(`/rest/v1/rpc/${name}`, args);
    if (!r.ok) throw new Refused(r.status);
    return r.json();
  }

  /** Saves part of the member's profile: the app's own row, so both show the same. */
  async saveProfile(values) {
    await this.request(`${this.url}/rest/v1/profiles`, {
      method: "POST",
      headers: { "Content-Type": "application/json", Prefer: "resolution=merge-duplicates,return=minimal" },
      body: JSON.stringify({ ...values, updated_at: new Date(this.now() * 1000).toISOString() }),
    });
  }

  /** The profile picture, in the file the app uses; null takes it away. */
  async savePicture(jpeg) {
    const token = await this.token();
    const id = JSON.parse(atob(token.split(".")[1].replaceAll("-", "+").replaceAll("_", "/"))).sub;
    const file = `${this.url}/storage/v1/object/avatars/${id}/avatar.jpg`;
    if (jpeg) {
      await this.request(file, { method: "POST", headers: { "Content-Type": "image/jpeg", "x-upsert": "true", "Cache-Control": "no-cache" }, body: jpeg });
      await this.saveProfile({ avatar_path: `${id}/avatar.jpg` });
    } else {
      await this.saveProfile({ avatar_path: null });
      await this.request(file, { method: "DELETE" });
    }
  }

  /** Every row of [query], a page at a time ([query] needs an order). */
  async rows(query, page = 500) {
    const out = [];
    for (;;) {
      const list = await (await this.request(`${this.url}/rest/v1/${query}&limit=${page}&offset=${out.length}`)).json();
      out.push(...list);
      if (list.length < page) return out;
    }
  }
}
