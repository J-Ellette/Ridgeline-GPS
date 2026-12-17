/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */

// The community board and public profiles (Session W5A): ridgelinegps.com/community and /u/<id>. Anyone reads; members
// sign in (on the account page, which sends them back) to post, vote and reply. The database decides what each reader
// gets and may do (supabase/migrations/20261210000300_community.sql); the owner's tools here only ask it. Members'
// messages (Session W5B) are pages here too, in messages.js.

import { Session, SignedOut } from "/account-js/session.js";
import { dots, el, note, redraw } from "/account-js/dom.js";
import { formats } from "/account-js/data.js";
import { AGAIN, wording } from "/account-js/words.js";
import { messagePages } from "./messages.js";
import { address, choices, KINDS, pieces, place, REASONS, STATUSES, when } from "./text.js";

const meta = (name) => document.querySelector(`meta[name="${name}"]`).content;
const session = new Session({ url: meta("supabase-url"), key: meta("supabase-key") });
const view = document.getElementById("view");
const here = () => location.pathname + location.search;
const signInAt = (next = here()) => `/account?next=${encodeURIComponent(next)}`;
const show = (...nodes) => view.replaceChildren(...nodes.flat(2).filter(Boolean));
const title = (text) => { document.title = `${text} · Ridgeline GPS`; };
const MAX_PHOTOS = 4;
const PHOTO_SIZE = 1600;
const DRAFT = "ridgeline-draft";

let me = null; // community_me's answer, or null when signed out

// --- Parts -----------------------------------------------------------------------------------------------------

const button = (text, onclick, kind = "") => el("button", { type: "button", class: `btn ${kind}`, onclick }, text);
const submit = (text) => el("button", { type: "submit", class: "btn btn-main" }, text);
const statusLine = () => el("p", { class: "status-line", role: "status" });
const tag = (text, kind) => el("span", { class: `pill tag-${kind}` }, text);
const statusTag = (s) => (s ? tag(STATUSES[s], s) : null);
const backToBoard = () => el("p", { class: "back" }, el("a", { href: "/community" }, "← Community"));
const options = (words) => Object.entries(words).map(([value, text]) => el("option", { value }, text));
const written = (text) => el("div", { class: "written" }, pieces(text).map((p) => (p.href
  ? el("a", { href: p.href, rel: "nofollow ugc noopener noreferrer", target: "_blank" }, p.text) : p.text)));
const CANT_POST = "Your account can't post on the board. Write to support@ridgelinegps.com if you think that's a mistake.";

function byline(author, at) {
  return el("p", { class: "byline" },
    author.public ? el("a", { href: `/u/${author.id}` }, author.name) : el("strong", {}, author.name),
    author.staff ? tag("Official", "staff") : null, author.banned ? tag("Banned", "hidden") : null,
    " ", el("time", { datetime: at, title: new Date(at).toLocaleString() }, when(at)));
}

/** Runs [block] with [controls] locked; what went wrong goes on [status]. True if it worked. */
async function tell(status, controls, block) {
  controls.forEach((c) => { c.disabled = true; });
  status.textContent = "";
  try {
    await block();
    return true;
  } catch (e) {
    if (e instanceof SignedOut) status.replaceChildren(`${AGAIN} `, el("a", { href: signInAt() }, "Sign in"));
    else status.textContent = wording(e);
    return false;
  } finally {
    controls.forEach((c) => { c.disabled = false; });
  }
}

/** A vote button, with the line that says what went wrong. */
function voting(post, big = false) {
  const status = statusLine();
  const count = el("b", {});
  const draw = () => {
    count.textContent = String(post.votes);
    vote.setAttribute("aria-pressed", String(post.voted));
    vote.setAttribute("aria-label", `Vote for this. ${post.votes === 1 ? "1 vote" : `${post.votes} votes`}`);
  };
  const vote = el("button", {
    type: "button", class: big ? "vote vote-big" : "vote",
    onclick: async () => {
      if (!me) {
        location.assign(signInAt(`/community/${post.id}`));
        return;
      }
      await tell(status, [vote], async () => {
        post.votes = await session.rpc("community_vote", { post: post.id, vote: !post.voted });
        post.voted = !post.voted;
      });
      draw();
    },
  }, el("span", { "aria-hidden": "true" }, "▲"), count);
  draw();
  return [vote, status];
}

/** Photos on a post or reply. A hidden one's are asked for as the reader: only its author and we may see them. */
function photoStrip(ids, hidden) {
  if (!ids.length) return null;
  return el("div", { class: "photos" }, ids.map((id, i) => {
    const label = `Photo ${i + 1} of ${ids.length}`;
    const img = el("img", { alt: label, loading: "lazy" });
    const link = el("a", { class: "photo", target: "_blank", rel: "noopener", "aria-label": label }, img);
    const use = (url) => { img.src = url; link.href = url; };
    const file = `/api/board/photos/${id}`;
    if (hidden) session.request(file).then((r) => r.blob()).then((b) => use(URL.createObjectURL(b))).catch(() => link.remove());
    else use(file);
    return link;
  }));
}

/** Photos to send with a post or reply, made smaller here and without their location. */
function photoPicker(status) {
  let chosen = []; // {id, blob, url, sent}
  const strip = el("div", { class: "picked" });
  const input = el("input", {
    type: "file", id: "photos", accept: "image/*", multiple: "", class: "away",
    onchange: async () => {
      const files = [...input.files];
      input.value = "";
      status.textContent = "";
      for (const file of files) {
        if (chosen.length >= MAX_PHOTOS) {
          status.textContent = `${MAX_PHOTOS} photos at most.`;
          break;
        }
        const blob = await redraw(file, PHOTO_SIZE);
        if (blob) chosen.push({ id: crypto.randomUUID(), blob, url: URL.createObjectURL(blob), sent: false });
        else status.textContent = `This browser can't read ${file.name}. Try a JPEG or PNG.`;
      }
      draw();
    },
  });
  const add = el("label", { class: "btn", for: "photos" }, "Add photos");
  function takeOff(p) {
    URL.revokeObjectURL(p.url);
    chosen = chosen.filter((x) => x !== p);
    draw();
  }
  function draw() {
    strip.replaceChildren(...chosen.map((p, i) => el("div", { class: "photo" }, el("img", { src: p.url, alt: `Photo ${i + 1}` }),
      el("button", { type: "button", "aria-label": `Take off photo ${i + 1}`, onclick: () => takeOff(p) }, "×"))));
    add.hidden = input.disabled = chosen.length >= MAX_PHOTOS;
  }
  return {
    node: el("div", { class: "picker" }, strip, input, add, note(`Up to ${MAX_PHOTOS}. Their location and camera details are removed.`)),
    /** Sends those not sent yet, and gives the ids to post with. */
    async send() {
      for (const p of chosen.filter((x) => !x.sent)) {
        try {
          await session.request(`/api/board/photos/${p.id}`, { method: "PUT", headers: { "Content-Type": "image/jpeg" }, body: p.blob });
        } catch (e) {
          p.id = crypto.randomUUID(); // each can be used once, and this one may have been
          throw e;
        }
        p.sent = true;
      }
      return chosen.map((p) => p.id);
    },
  };
}

/** Says under which name this will show, or asks for one. */
function nameLine() {
  if (me.staff) return { node: note("Posting as Ridgeline GPS."), save: async () => {} };
  if (me.named) {
    return {
      node: note("Posting as ", el("strong", {}, me.shown_as), ". Anyone can read it. ", el("a", { href: "/account#/profile" }, "Change your name")),
      save: async () => {},
    };
  }
  const input = el("input", { id: "name", type: "text", maxlength: "50", required: "", autocomplete: "nickname" });
  return {
    node: el("div", {}, el("label", { for: "name" }, "Your name"), input,
      note("Shows with what you post and send, and in your profile in the app. It doesn't have to be your real name. Anyone can read the board.")),
    save: () => session.saveProfile({ display_name: input.value.trim() }),
  };
}

// What was typed is there again after signing in again.
function keepDraft(values) {
  try { sessionStorage.setItem(DRAFT, JSON.stringify({ path: here(), ...values })); } catch { /* storage is off */ }
}
function takeDraft() {
  try {
    const draft = JSON.parse(sessionStorage.getItem(DRAFT));
    if (draft?.path !== here()) return {};
    sessionStorage.removeItem(DRAFT);
    return draft;
  } catch {
    return {};
  }
}

/** A box over the page to report a post, a reply, a member or a conversation. [about] is what the database calls it. */
function report(what, about, how = "community_report", more_to_know = null) {
  if (!me) {
    location.assign(signInAt());
    return;
  }
  const status = statusLine();
  const reason = el("select", { id: "reason" }, options(REASONS));
  const more = el("textarea", { id: "more", rows: "3", maxlength: "300" });
  const send = submit("Send report");
  const box = el("dialog", { onclose: () => box.remove() }, el("form", {
    onsubmit: async (e) => {
      e.preventDefault();
      const sent = await tell(status, [send], () => session.rpc(how, { ...about, reason: reason.value, note: more.value }));
      if (sent) box.replaceChildren(el("h2", {}, "Thanks"), note("We'll look at it. They aren't told who reported it."), button("Close", () => box.close()));
    },
  },
  el("h2", {}, `Report this ${what}`),
  el("label", { for: "reason" }, "What's wrong with it?"), reason,
  el("label", { for: "more" }, "Anything else we should know (optional)"), more,
  more_to_know ? note(more_to_know) : null,
  status, el("div", { class: "actions" }, send, button("Cancel", () => box.close()))));
  document.body.append(box);
  box.showModal();
}

/** Block or unblock a member; [after] when it's done. */
function blockButton(member, blocked, status, after) {
  const b = button(blocked ? "Unblock" : "Block", () => {
    if (!blocked && !confirm(`Block ${member.name}? You won't see what they post, and neither of you can message the other. They aren't told.`)) return;
    tell(status, [b], async () => {
      await session.rpc("community_block", { member_id: member.id, blocked: !blocked });
      await after();
    });
  }, "quiet");
  return b;
}

const messageLink = (member) => el("a", { class: "btn quiet", href: `/messages/new?to=${member.id}` }, "Message");

/** Message, delete, report and block, under a post or a reply. */
function tools(item, what, about, deleted) {
  const status = statusLine();
  const remove = button("Delete", () => {
    if (!confirm(what === "post" ? "Delete this post and all its replies? This can't be undone." : "Delete this reply? This can't be undone.")) return;
    tell(status, [remove], async () => {
      await session.rpc("community_delete", about);
      await deleted();
    });
  }, "quiet");
  return el("div", { class: "tools" },
    item.author.messages && !item.mine ? messageLink(item.author) : null,
    item.mine || me?.staff ? remove : null,
    item.mine ? null : button("Report", () => report(what, about), "quiet"),
    me && !item.mine && item.author.id ? blockButton(item.author, item.author.blocked, status, open) : null, status);
}

function banButtons(author, act) {
  if (author.banned) return [button("Unban", () => act("unban", { member_id: author.id }))];
  return [
    button("Ban", () => {
      if (confirm(`Ban ${author.name}? They can still read, but not post, reply, vote or report.`)) act("ban", { member_id: author.id });
    }),
    button("Ban and hide everything", () => {
      if (confirm(`Ban ${author.name} and hide everything they posted?`)) act("ban", { member_id: author.id, value: "hide" });
    }),
  ];
}

/** Ours, under a post or a reply: hide, lock, merge, status and ban. */
function staffTools(item, about) {
  if (!me?.staff) return null;
  const status = statusLine();
  const act = (action, args) => tell(status, [...box.querySelectorAll("button, select")], async () => {
    await session.rpc("community_moderate", { action, ...args });
    await open();
  });
  const state = el("select", { "aria-label": "Status", onchange: () => act("status", { ...about, value: state.value }) }, el("option", { value: "" }, "No status"), options(STATUSES));
  state.value = item.status ?? "";
  const box = el("details", { class: "staff" }, el("summary", {}, "Manage"), el("div", { class: "actions" },
    item.hidden ? button("Show", () => act("show", about)) : button("Hide", () => act("hide", about)),
    about.post ? [
      item.locked ? button("Unlock", () => act("unlock", about)) : button("Lock", () => act("lock", about)),
      button("Merge into…", () => {
        const into = prompt("The number at the end of the other post's address. This one is locked, and its votes count there.");
        if (into) act("merge", { ...about, value: into.trim() });
      }),
      state,
    ] : null,
    item.author.id ? banButtons(item.author, act) : null), status);
  return box;
}

// --- The board -------------------------------------------------------------------------------------------------

async function list() {
  title("Community");
  let want = choices(location.search);
  if (!me) want.mine = false;
  let turn = 0; // a slow answer to an earlier choice is dropped
  const posts = el("ul", { class: "posts" });
  const status = statusLine();
  const more = button("Show more", () => load(true));
  more.hidden = true;

  const row = (p) => {
    const [vote, trouble] = voting(p);
    return el("li", {}, vote, el("div", { class: "post-row" },
      el("h2", {}, el("a", { href: `/community/${p.id}` }, p.title)),
      el("p", { class: "excerpt" }, p.excerpt),
      el("p", { class: "byline" }, tag(KINDS[p.kind], p.kind), statusTag(p.status),
        dots(p.author.name, when(p.created_at), p.replies === 1 ? "1 reply" : `${p.replies} replies`, p.locked && "Locked")),
      trouble));
  };

  async function load(add = false) {
    const mine = ++turn;
    if (!add) history.replaceState(null, "", address(want));
    draw();
    more.disabled = true;
    try {
      const got = await session.open("community_list", { ...want, skip: add ? posts.children.length : 0 });
      if (mine !== turn) return;
      if (!add) posts.replaceChildren();
      posts.append(...got.posts.map(row));
      more.hidden = !got.more;
      const chosen = want.search || want.kind || want.status || want.mine;
      status.textContent = posts.children.length ? "" : chosen ? "Nothing matches." : "Nothing here yet. Be the first to post.";
    } catch (e) {
      if (mine === turn) status.textContent = wording(e);
    } finally {
      if (mine === turn) more.disabled = false;
    }
  }
  const pick = (change) => {
    want = { ...want, ...change };
    load();
  };

  const chip = (label, onclick) => el("button", { type: "button", class: "chip", onclick }, label);
  const kinds = [[null, "All"], ["idea", "Ideas"], ["bug", "Bugs"], ["question", "Questions"]].map(([kind, label]) => [kind, chip(label, () => pick({ kind }))]);
  const own = me ? chip("My posts", () => pick({ mine: !want.mine })) : null;
  const state = el("select", { "aria-label": "Status", onchange: () => pick({ status: state.value || null }) }, el("option", { value: "" }, "Any status"), options(STATUSES));
  const sort = el("select", { "aria-label": "Order", onchange: () => pick({ sort: sort.value }) }, options({ active: "Latest activity", new: "Newest", votes: "Most votes" }));
  let typing = 0;
  const words = el("input", {
    type: "search", "aria-label": "Search posts", placeholder: "Search", maxlength: "80",
    oninput: () => {
      clearTimeout(typing);
      typing = setTimeout(() => pick({ search: words.value.trim() }), 350);
    },
  });
  words.value = want.search;
  function draw() {
    for (const [kind, b] of kinds) b.setAttribute("aria-pressed", String(want.kind === kind));
    own?.setAttribute("aria-pressed", String(want.mine));
    state.value = want.status ?? "";
    sort.value = want.sort;
  }

  show(
    el("div", { class: "board-head" }, el("div", {}, el("h1", {}, "Community"),
      note("Ideas, bugs and questions about the Ridgeline GPS apps. Search first: if it's already here, vote for it.")),
    el("a", { class: "btn btn-main", href: me ? "/community/new" : signInAt("/community/new") }, "New post")),
    me?.staff ? el("p", {}, el("a", { href: "/community/reports" }, "Reports and bans"), " · ", el("a", { href: "/admin/guardian" }, "Guardian alerts")) : null,
    el("div", { class: "filters" }, kinds.map(([, b]) => b), own, state, sort, words),
    posts, status, more);
  await load();
}

async function newPost() {
  title("New post");
  if (!me) {
    location.replace(signInAt());
    return;
  }
  const q = new URLSearchParams(location.search);
  const draft = takeDraft();
  const status = statusLine();
  const name = nameLine();
  const photos = photoPicker(status);
  const radios = Object.entries({ idea: "An idea", bug: "Something's broken", question: "A question" }).map(([value, label]) => {
    const r = el("input", { type: "radio", name: "kind", value, required: "" });
    r.checked = value === (draft.kind ?? q.get("kind"));
    return el("label", { class: "check" }, r, ` ${label}`);
  });
  const heading = el("input", { id: "title", type: "text", required: "", minlength: "5", maxlength: "120" });
  heading.value = draft.title ?? "";
  const body = el("textarea", { id: "body", required: "", rows: "8", maxlength: "5000" });
  body.value = draft.body ?? "";
  const version = el("input", { id: "version", type: "text", maxlength: "60", placeholder: "For example: Outdoors 1.0" });
  version.value = (draft.version ?? q.get("version") ?? "").slice(0, 60);
  const send = submit("Post");
  const form = el("form", {
    class: "write",
    onsubmit: async (e) => {
      e.preventDefault();
      const values = { kind: form.elements.kind.value, title: heading.value, body: body.value, version: version.value };
      keepDraft(values);
      let id = null;
      const sent = await tell(status, [send], async () => {
        await name.save();
        id = await session.rpc("community_create", {
          kind: values.kind, title: values.title, body: values.body, app_version: values.version, photos: await photos.send(),
        });
      });
      if (!sent) return;
      takeDraft();
      location.replace(`/community/${id}`);
    },
  },
  el("fieldset", {}, el("legend", {}, "What is it?"), radios),
  el("label", { for: "title" }, "Title"), heading,
  el("label", { for: "body" }, "Details"), body,
  note("For something broken: what you did, what happened, and which phone you have. Leave out anything private: anyone can read this."),
  el("label", { for: "version" }, "App version (optional)"), version, note("Shows with your post."),
  photos.node, name.node, status, send);
  show(backToBoard(), el("h1", {}, "New post"), me.banned ? note(CANT_POST) : form);
}

// --- A post ----------------------------------------------------------------------------------------------------

async function onePost(id) {
  const post = await session.open("community_post", { post: id });
  if (!post) {
    missing("This post isn't here", "It may have been deleted, or hidden after reports.");
    return;
  }
  title(post.title);
  /** What a blocked member wrote is covered until asked for. */
  const covered = (author, ...content) => {
    if (!author.blocked) return content;
    const box = el("div", {}, note("You blocked this member."), button("Show anyway", () => box.replaceChildren(...content.filter(Boolean)), "quiet"));
    return [box];
  };
  const onlyYou = "Hidden. Only its author and Ridgeline GPS can see this, until we've looked at it.";

  const reply = (r) => {
    const about = { reply: r.id };
    return el("li", { class: r.author.staff ? "reply official" : "reply", id: `reply-${r.id}` },
      byline(r.author, r.created_at), r.hidden ? note(onlyYou) : null,
      covered(r.author, written(r.body), photoStrip(r.photos, post.hidden || r.hidden)),
      tools(r, "reply", about, open), staffTools(r, about));
  };

  const about = { post: post.id };
  show(
    backToBoard(),
    post.merged_into ? el("p", { class: "box" }, "Merged into ", el("a", { href: `/community/${post.merged_into.id}` }, post.merged_into.title), ". Vote and reply there.") : null,
    post.hidden ? el("p", { class: "box" }, onlyYou) : null,
    el("article", { class: "post" },
      el("p", {}, tag(KINDS[post.kind], post.kind), statusTag(post.status), post.locked ? tag("Locked", "locked") : null),
      el("h1", {}, post.title), byline(post.author, post.created_at),
      covered(post.author, written(post.body), photoStrip(post.photos, post.hidden), post.app_version ? note(`App version: ${post.app_version}`) : null),
      post.merged_into || post.hidden ? null : voting(post, true),
      tools(post, "post", about, () => location.assign("/community")), staffTools(post, about)),
    el("h2", {}, post.replies.length === 1 ? "1 reply" : `${post.replies.length} replies`),
    el("ul", { class: "replies" }, post.replies.map(reply)),
    replyForm(post));
}

function replyForm(post) {
  if ((post.hidden || post.locked) && !me?.staff) return post.locked ? note("This post is locked: no new replies.") : null;
  if (!me) return el("p", {}, el("a", { class: "btn btn-main", href: signInAt() }, "Sign in to reply"));
  if (me.banned) return note(CANT_POST);
  const status = statusLine();
  const name = nameLine();
  const photos = photoPicker(status);
  const body = el("textarea", { id: "body", required: "", rows: "4", maxlength: "3000" });
  body.value = takeDraft().body ?? "";
  const send = submit("Reply");
  return el("form", {
    class: "write",
    onsubmit: async (e) => {
      e.preventDefault();
      keepDraft({ body: body.value });
      const sent = await tell(status, [send], async () => {
        await name.save();
        await session.rpc("community_reply", { post: post.id, body: body.value, photos: await photos.send() });
      });
      if (!sent) return;
      takeDraft();
      await open();
    },
  }, el("label", { for: "body" }, "Your reply"), body, photos.node, name.node, status, send);
}

// --- A member, the owner's queue, and stopping emails ----------------------------------------------------------

async function member(id) {
  const p = await session.open("community_profile", { member_id: id });
  if (!p) {
    missing("No public profile here", "This member keeps their profile to themselves, or it's gone.");
    return;
  }
  title(p.name);
  const writable = me?.messages_on && !p.mine && await session.rpc("community_find", { member_id: p.id });
  const f = formats(/-(US|GB|LR|MM)$/i.test(navigator.language));
  const picture = el("div", { class: "avatar", "aria-hidden": "true" }, p.name.slice(0, 1).toUpperCase());
  if (p.picture) {
    const img = el("img", { alt: "", onload: () => picture.replaceChildren(img) }); // until then, the letter
    img.src = `/api/members/${p.id}/picture?v=${p.picture}`;
  }
  const s = p.stats;
  const totals = [
    ["hikes", () => f.whole(s.hikes), s.hikes === 1 ? "hike" : "hikes"], ["distance", () => f.distance(s.distance), "distance"],
    ["climb", () => f.height(s.climb), "climbed"], ["moving", () => (s.moving > 0 ? f.duration(s.moving / 1000) : "0 min"), "moving"],
    ["done", () => f.whole(s.done), s.done === 1 ? "trail done" : "trails done"],
  ].filter(([key]) => key in s).map(([, value, label]) => el("div", { class: "stat" }, el("b", {}, value()), el("span", {}, label)));
  const status = statusLine();
  show(
    backToBoard(),
    el("div", { class: "who" }, picture, el("div", {}, el("h1", {}, p.name), p.bio ? el("p", { class: "bio" }, p.bio) : null)),
    p.mine ? note("This is what others see. ", el("a", { href: "/account#/profile" }, "Change it")) : null,
    totals.length ? el("div", { class: "stats" }, totals) : null,
    p.posts.length ? [el("h2", {}, "Latest posts"), el("ul", { class: "rows" }, p.posts.map((x) => el("li", {},
      el("a", { class: "row-link", href: `/community/${x.id}` }, el("strong", {}, x.title), el("span", {}, dots(KINDS[x.kind], when(x.created_at)))))))] : null,
    p.mine ? null : el("div", { class: "tools" }, writable ? messageLink(p) : null, button("Report", () => report("member", { member_id: p.id }), "quiet"),
      me ? blockButton(p, p.blocked, status, open) : null, status));
}

async function reports() {
  if (!me?.staff) {
    nowhere();
    return;
  }
  title("Reports and bans");
  const queue = await session.rpc("community_queue", {});
  /** A line with buttons that decide something, then show what's left. */
  const deciding = (make) => {
    const status = statusLine();
    const node = make((action, args) => tell(status, [...node.querySelectorAll("button")], async () => {
      await session.rpc("community_moderate", { action, ...args });
      await open();
    }));
    node.append(status);
    return node;
  };
  show(
    backToBoard(), el("h1", {}, "Reports and bans"),
    queue.reports.length ? queue.reports.map((r) => deciding((act) => {
      const about = r.reply ? { reply: r.reply } : { post: r.post };
      return el("div", { class: "box" },
        el("p", {}, el("strong", {}, r.member ? "Member" : r.reply ? "Reply" : "Post"), r.member ? `: ${r.author.name} ` : ` by ${r.author.name} `, r.hidden ? tag("Hidden", "hidden") : null),
        r.text ? el("p", {}, el("a", { href: `/community/${r.post}${r.reply ? `#reply-${r.reply}` : ""}` }, r.text)) : null,
        el("ul", {}, r.said.map((s) => el("li", {}, dots(REASONS[s.reason], s.note, when(s.at))))),
        el("div", { class: "actions" },
          r.member ? [button("Read reported messages", (e) => reported(r.author, e.target)), button("Dismiss", () => act("dismiss", { member_id: r.author.id }))] : [
            button(r.hidden ? "Show it again" : "Keep it", () => act("show", about)),
            button(r.hidden ? "Keep it hidden" : "Hide it", () => act("hide", about))],
          r.author.id ? banButtons(r.author, act) : null));
    })) : note("No reports waiting."),
    el("h2", {}, "Banned"),
    queue.banned.length ? el("ul", { class: "rows" }, queue.banned.map((m) => deciding((act) => el("li", { class: "row-link" }, el("strong", {}, m.name), banButtons(m, act))))) : note("Nobody."));
}

/** The copies of conversations sent with reports about a member, in place of the button that asked. */
async function reported(member, asked) {
  const status = statusLine();
  asked.after(status);
  await tell(status, [asked], async () => {
    const copies = await session.rpc("community_reported_messages", { member_id: member.id });
    asked.remove();
    status.replaceWith(el("div", { class: "reported" }, copies.length ? copies.map((copy) => el("div", { class: "talk" }, copy.map((m) => el("div", { class: m.them ? "said" : "said mine" },
      el("div", { class: "written" }, m.body), el("p", { class: "byline" }, dots(m.them ? member.name : "Who reported it", when(m.at))))))) : note("No messages were sent with this.")));
  });
}

/** From an email's link, signed in or not. It asks first: mail programs open links by themselves. */
async function stop() {
  title("Community emails");
  const token = new URLSearchParams(location.search).get("t") ?? "";
  const status = statusLine();
  const b = button("Stop these emails", () => tell(status, [b], async () => {
    const done = /^[0-9a-f-]{36}$/i.test(token) && await session.open("community_stop_emails", { token });
    b.remove();
    status.textContent = done ? "Done. You won't get emails about replies or messages. You can turn them on again in your profile and in Messages."
      : "That link isn't right. Turn the emails off in your profile and in Messages instead.";
  }), "btn-main");
  show(el("h1", {}, "Community emails"), note("Stop emails about replies to your posts on the community board, and about new messages?"), b, status,
    el("p", {}, el("a", { href: "/account#/profile" }, "Your profile")));
}

function missing(heading, text) {
  title(heading);
  show(el("h1", {}, heading), note(text), el("p", {}, el("a", { href: "/community" }, "To the community board")));
}
const nowhere = () => missing("There's nothing here", "That page doesn't exist.");

// --- Start -----------------------------------------------------------------------------------------------------

const messages = messagePages({ session, show, title, button, submit, statusLine, tell, written, nameLine, blockButton, report, missing, signInAt, open, reader: () => me, keepDraft, takeDraft });
const PAGES = { list, new: newPost, post: onePost, member, reports, stop, missing: nowhere, ...messages.pages };

async function open() {
  const [name, id] = place(location.pathname);
  messages.leave();
  try {
    me = null;
    if (session.signedIn) {
      try {
        me = await session.rpc("community_me", {});
      } catch (e) {
        if (!(e instanceof SignedOut)) throw e;
      }
    }
    const account = document.getElementById("account");
    account.textContent = me ? "Your account" : "Sign in";
    account.href = me ? "/account" : signInAt(name === "stop" ? "/community" : here());
    const mail = document.getElementById("messages");
    mail.hidden = !me;
    mail.textContent = me?.unread ? `Messages (${me.unread})` : "Messages";
    await PAGES[name](id);
    if (/^#reply-\d+$/.test(location.hash)) document.getElementById(location.hash.slice(1))?.scrollIntoView();
  } catch (e) {
    show(el("h1", {}, "Couldn't load this"), note(wording(e)), button("Try again", open));
  }
}

open();
