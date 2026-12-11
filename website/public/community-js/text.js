/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */

// What the community board and messages write: words for its kinds and statuses, dates, links in what members wrote, and its
// addresses. Nothing here touches the page, so it's tested on its own.

export const KINDS = { idea: "Idea", bug: "Bug", question: "Question" };
export const STATUSES = { planned: "Planned", in_progress: "In progress", done: "Done", not_planned: "Not planned" };
export const REASONS = { offensive: "Offensive or harassing", spam: "Spam", private: "Shows private information", unsafe: "Dangerous or illegal", other: "Something else" };

/** What was written, cut into plain text and web addresses: [{text}, {text, href}]. */
export function pieces(text) {
  const out = [];
  let at = 0;
  for (const m of text.matchAll(/https?:\/\/[^\s<>"“”]+/gi)) {
    // The end of a sentence isn't part of the address, nor is a bracket opened before it.
    let found = m[0].replace(/[.,;:!?'’]+$/, "");
    if (found.endsWith(")") && !found.includes("(")) found = found.replace(/[).,;:!?]+$/, "");
    let href;
    try {
      href = new URL(found).href;
    } catch {
      continue;
    }
    if (m.index > at) out.push({ text: text.slice(at, m.index) });
    out.push({ text: found, href });
    at = m.index + found.length;
  }
  if (at < text.length) out.push({ text: text.slice(at) });
  return out;
}

/** "5 min ago", "3 hours ago", or the day. */
export function when(iso, now = Date.now(), locale = undefined) {
  const minutes = Math.floor((now - Date.parse(iso)) / 60000);
  if (minutes < 1) return "just now";
  if (minutes < 60) return `${minutes} min ago`;
  if (minutes < 120) return "1 hour ago";
  if (minutes < 24 * 60) return `${Math.floor(minutes / 60)} hours ago`;
  return new Intl.DateTimeFormat(locale, { day: "numeric", month: "short", year: "numeric" }).format(Date.parse(iso));
}

/** The list's choices, from its address, with anything unknown left out. */
export function choices(query) {
  const q = new URLSearchParams(query);
  const among = (name, words) => (Object.hasOwn(words, q.get(name) ?? "") ? q.get(name) : null);
  return {
    kind: among("kind", KINDS),
    status: among("status", STATUSES),
    sort: ["votes", "new"].includes(q.get("sort")) ? q.get("sort") : "active",
    search: (q.get("q") ?? "").slice(0, 80),
    mine: q.get("mine") === "1",
  };
}

export function address({ kind, status, sort, search, mine }) {
  const q = new URLSearchParams();
  if (kind) q.set("kind", kind);
  if (status) q.set("status", status);
  if (sort !== "active") q.set("sort", sort);
  if (search) q.set("q", search);
  if (mine) q.set("mine", "1");
  const text = q.toString();
  return text ? `/community?${text}` : "/community";
}

/** A conversation's [messages] with its latest page [now] put in: new ones added, and ones deleted since taken out. */
export function merge(messages, now) {
  const from = now.more ? now.messages[0].id : 0;
  return [...messages.filter((m) => m.id < from), ...now.messages];
}

/** Which page an address is: [name, id]. */
export function place(path) {
  const talk = /^\/messages(?:\/(new|[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}))?\/?$/.exec(path);
  if (talk) return talk[1] === "new" ? ["write", null] : talk[1] ? ["conversation", talk[1]] : ["inbox", null];
  const post = /^\/community\/(\d{1,15})\/?$/.exec(path);
  if (post) return ["post", Number(post[1])];
  const member = /^\/u\/([0-9a-f]{12})\/?$/.exec(path);
  if (member) return ["member", member[1]];
  const named = /^\/community(?:\/(new|reports|stop))?\/?$/.exec(path);
  return named ? [named[1] ?? "list", null] : ["missing", null];
}
