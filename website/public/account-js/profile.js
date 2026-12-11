/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */

// The member's profile (Session W5A): name, bio and picture, the same ones the app shows; whether others can see them,
// with which totals; emails about replies; and who they've blocked.

import { el, note, redraw } from "./dom.js";

const STATS = { hikes: "Hikes", distance: "Distance", climb: "Climb", moving: "Moving time", done: "Trails done" };
const PICTURE_SIZE = 512; // the app's

/** The page's parts. [changed] is told when something was saved; [failed] gives the words for an error. */
export function profilePage({ session, profile, me, showPicture, changed, failed }) {
  const status = el("p", { class: "status-line", role: "status" });

  /** Runs [block] with [control] locked, and says how it went. */
  async function save(control, block, done = "Saved.") {
    control.disabled = true;
    status.textContent = "Saving…";
    try {
      await block();
      changed();
      status.textContent = done;
      return true;
    } catch (e) {
      status.textContent = failed(e);
      return false;
    } finally {
      control.disabled = false;
    }
  }

  // --- Name, bio and picture
  const name = el("input", { id: "name", type: "text", maxlength: "50", autocomplete: "nickname" });
  name.value = profile.display_name ?? "";
  const bio = el("textarea", { id: "bio", rows: "3", maxlength: "300" });
  bio.value = profile.bio ?? "";
  const picture = el("div", { class: "avatar", "aria-hidden": "true" });
  const letter = () => picture.replaceChildren((name.value || session.email || "?").trim().slice(0, 1).toUpperCase());
  const choose = el("input", {
    id: "picture", type: "file", accept: "image/*", class: "away",
    onchange: async () => {
      const file = choose.files[0];
      choose.value = "";
      if (!file) return;
      const jpeg = await redraw(file, PICTURE_SIZE, true);
      if (!jpeg) {
        status.textContent = "This browser can't read that picture. Try a JPEG or PNG.";
        return;
      }
      if (!(await save(choose, () => session.savePicture(jpeg), "Picture saved. The app shows it the next time you open it."))) return;
      remove.hidden = false;
      const url = URL.createObjectURL(jpeg);
      picture.replaceChildren(el("img", { src: url, alt: "", onload: () => URL.revokeObjectURL(url) }));
    },
  });
  const remove = el("button", {
    type: "button", class: "btn",
    onclick: async () => {
      if (!(await save(remove, () => session.savePicture(null), "Picture removed."))) return;
      remove.hidden = true;
      letter();
    },
  }, "Remove");
  remove.hidden = !profile.avatar_path;
  const button = el("button", { type: "submit", class: "btn btn-main" }, "Save name and bio");
  const about = el("form", {
    onsubmit: async (e) => {
      e.preventDefault();
      await save(button, () => session.saveProfile({ display_name: name.value.trim(), bio: bio.value.trim() }));
    },
  },
  el("div", { class: "who" }, picture, el("div", { class: "actions" }, choose, el("label", { class: "btn", for: "picture" }, "Change picture"), remove)),
  el("label", { for: "name" }, "Name"), name,
  el("label", { for: "bio" }, "Bio"), bio, button);
  letter();
  showPicture(picture, profile);

  // --- What others see
  const link = el("p", {});
  const showLink = () => link.replaceChildren(...(me.public && me.id ? [el("a", { href: `/u/${me.id}` }, "See your public profile")] : []));
  async function set(box, args) {
    const ok = await save(box, async () => { me = await session.rpc("community_save", args); });
    if (!ok) box.checked = !box.checked;
    showLink();
  }
  const tick = (id, label, on, args) => {
    const box = el("input", { id, type: "checkbox", onchange: () => set(box, args(box.checked)) });
    box.checked = on;
    return el("label", { class: "check" }, box, ` ${label}`);
  };
  const stats = Object.entries(STATS).map(([key, label]) => tick(`stat-${key}`, label, me.stats.includes(key),
    (on) => ({ show_stats: [...me.stats.filter((s) => s !== key), ...(on ? [key] : [])] })));
  showLink();

  const blocked = el("ul", { class: "rows" });
  const listBlocked = () => blocked.replaceChildren(...me.blocked.map((m) => {
    const unblock = el("button", {
      type: "button", class: "btn",
      onclick: async () => {
        if (!(await save(unblock, () => session.rpc("community_block", { member_id: m.id, blocked: false }), `${m.name} is unblocked.`))) return;
        me = { ...me, blocked: me.blocked.filter((x) => x.id !== m.id) };
        listBlocked();
      },
    }, "Unblock");
    return el("li", { class: "row-link" }, el("strong", {}, m.name), unblock);
  }));
  listBlocked();

  return [
    el("h1", {}, "Your profile"), status, about,
    el("h2", {}, "Public profile"),
    me.staff ? note("This is a Ridgeline GPS account: what it posts shows as Ridgeline GPS, with no public profile.") : [
      note("Off until you turn it on. Anyone can then see your name, picture, bio, your latest posts on the community board and the totals you pick. Never your email address, your hikes or where they were."),
      tick("public", "Show my public profile", me.public, (on) => ({ make_public: on })),
      el("fieldset", { class: "stat-picks" }, el("legend", {}, "Totals to show, from your synced hikes"), stats), link],
    el("h2", {}, "Community board"),
    me.staff ? null : note("Your name shows with what you post, whether or not your profile is public."),
    tick("replies", "Email me about replies to my posts, and when their status changes", me.reply_emails, (on) => ({ email_replies: on })),
    me.blocked.length ? [el("h2", {}, "Blocked members"), blocked] : null,
  ].flat(2).filter(Boolean);
}
