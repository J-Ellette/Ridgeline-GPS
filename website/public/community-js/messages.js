/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */

// Messages between members (Session W5B): ridgelinegps.com/messages, one of the board's pages. The database decides who
// may write to whom (supabase/migrations/20261211000100_messages.sql). A conversation left open asks for what's new.

import { dots, el, note } from "/account-js/dom.js";
import { wording } from "/account-js/words.js";
import { merge, when } from "./text.js";

const REFRESH_MS = 15000;
const MAX = 2000;

/** The pages, made from the board's [kit]: its session, parts and who's reading. */
export function messagePages({ session, show, title, button, submit, statusLine, tell, written, nameLine, blockButton, report, missing, signInAt, open, reader, keepDraft, takeDraft }) {
  let timer = 0;
  const back = () => el("p", { class: "back" }, el("a", { href: "/messages" }, "← Messages"));
  const signIn = () => location.replace(signInAt());

  // --- Turning them on and off

  /** Asks for a birth date the first time, and a name if there's none yet. */
  function turnOn() {
    const me = reader();
    if (me.banned) return note("Your account can't send messages. Write to support@ridgelinegps.com if you think that's a mistake.");
    const status = statusLine();
    const name = me.named ? null : nameLine();
    const birth = me.adult ? null : el("input", { id: "birth", type: "date", required: "", autocomplete: "bday", min: "1900-01-01", max: new Date().toISOString().slice(0, 10) });
    const emails = el("input", { id: "emails", type: "checkbox" });
    emails.checked = me.message_emails;
    const send = submit("Turn on messages");
    return el("form", {
      class: "write box",
      onsubmit: async (e) => {
        e.preventDefault();
        let now = null;
        const asked = await tell(status, [send], async () => {
          await name?.save();
          now = await session.rpc("community_messages_save", { turn_on: true, birth: birth?.value || null, emails: emails.checked });
        });
        if (!asked) return;
        if (now.messages_on) await open();
        else status.textContent = "Messages are for members 18 and over. You can still use the community board.";
      },
    },
    el("h2", {}, "Messages are off"),
    note("Turn them on to write to other members, to plan a hike or share ideas. Members with messages on can then send you one message as a request, and nothing more until you accept."),
    birth ? [el("label", { for: "birth" }, "Your date of birth"), birth,
      note("Messages are for members 18 and over. We check the date and don't keep it, only that you're 18 or over.")] : null,
    name?.node ?? null,
    el("label", { class: "check" }, emails, " Email me when I have new messages"),
    status, send);
  }

  function settings() {
    const me = reader();
    const status = statusLine();
    const emails = el("input", {
      type: "checkbox",
      onchange: async () => {
        const on = emails.checked;
        if (await tell(status, [emails], () => session.rpc("community_messages_save", { emails: on }))) status.textContent = "Saved.";
        else emails.checked = !on;
      },
    });
    emails.checked = me.message_emails;
    const off = button("Turn off messages", () => {
      if (!confirm("Turn off messages? Nobody can write to you until you turn them on again. Your conversations stay.")) return;
      tell(status, [off], async () => {
        await session.rpc("community_messages_save", { turn_on: false });
        await open();
      });
    });
    return el("details", { class: "staff" }, el("summary", {}, "Message settings"),
      el("label", { class: "check" }, emails, " Email me when I have new messages"),
      note("The email doesn't say who wrote or what."), off, status);
  }

  // --- The list

  async function inbox() {
    title("Messages");
    const me = reader();
    if (!me) {
      signIn();
      return;
    }
    const all = await session.rpc("community_conversations", {});
    const row = (c) => el("li", {}, el("a", { class: c.unread ? "row-link talk-row unread" : "row-link talk-row", href: `/messages/${c.id}` },
      el("strong", {}, c.with.name, c.unread ? el("span", { class: "pill tag-new" }, "New") : null),
      el("span", { class: "excerpt" }, c.last.mine ? `You: ${c.last.text}` : c.last.text),
      el("span", {}, dots(when(c.last.at), c.state === "asked" && "Waiting for an answer"))));
    const requests = all.filter((c) => c.state === "request");
    const others = all.filter((c) => c.state !== "request");
    show(
      el("h1", {}, "Messages"), me.messages_on && !me.banned ? null : turnOn(),
      requests.length ? [el("h2", {}, "Requests"), el("ul", { class: "rows" }, requests.map(row))] : null,
      others.length ? [requests.length ? el("h2", {}, "Conversations") : null, el("ul", { class: "rows" }, others.map(row))] : null,
      me.messages_on && !all.length ? note("No messages yet. To write to someone, choose Message under something they posted on the ",
        el("a", { href: "/community" }, "community board"), " or on their public profile. It shows for members who have messages on.") : null,
      me.messages_on ? settings() : null);
  }

  // --- Writing to someone new

  async function write() {
    title("New message");
    const me = reader();
    if (!me) {
      signIn();
      return;
    }
    if (!me.messages_on || me.banned) {
      show(back(), el("h1", {}, "New message"), turnOn());
      return;
    }
    const to = new URLSearchParams(location.search).get("to") ?? "";
    const them = await session.rpc("community_find", { member_id: to });
    if (!them) {
      missing("This member isn't taking messages", "They may have messages turned off.");
      return;
    }
    if (them.conversation) {
      location.replace(`/messages/${them.conversation}`);
      return;
    }
    show(back(), el("h1", {}, `Message ${them.name}`),
      note("If you haven't talked before, this goes as a request: you can write again once they accept or answer. Meeting someone? Choose a public place and tell a friend where you'll be."),
      composer("Send", async (body) => {
        const id = await session.rpc("community_write_to", { member_id: to, body });
        takeDraft();
        location.replace(`/messages/${id}`);
      }));
  }

  function composer(label, deliver) {
    const status = statusLine();
    const body = el("textarea", { id: "body", required: "", rows: "3", maxlength: String(MAX), "aria-label": "Your message", placeholder: "Write a message" });
    body.value = takeDraft().body ?? "";
    const send = submit(label);
    return el("form", {
      class: "write",
      onsubmit: async (e) => {
        e.preventDefault();
        keepDraft({ body: body.value });
        const sent = await tell(status, [send], () => deliver(body.value));
        if (!sent) return;
        takeDraft();
        body.value = "";
        body.focus();
      },
    }, body, status, send);
  }

  // --- A conversation

  async function conversation(id) {
    title("Messages");
    const me = reader();
    if (!me) {
      signIn();
      return;
    }
    let c = await session.rpc("community_conversation", { conversation: id });
    if (!c) {
      missing("This conversation isn't here", "It may belong to another account.");
      return;
    }
    const them = c.with;
    title(them.name);
    let messages = c.messages;
    let seen = 0;
    const log = el("div", { class: "talk", role: "log", "aria-label": `Messages with ${them.name}` });
    const status = statusLine();
    const below = el("div", {});
    const earlier = button("Show earlier messages", () => tell(status, [earlier], async () => {
      const older = await session.rpc("community_conversation", { conversation: id, before: messages[0].id });
      messages = [...older.messages, ...messages];
      earlier.hidden = !older.more;
      draw();
    }));
    earlier.hidden = !c.more;

    function draw() {
      log.replaceChildren(...messages.map((m) => {
        const remove = m.mine ? button("Delete", () => {
          if (!confirm("Delete this message for both of you? This can't be undone.")) return;
          tell(status, [remove], async () => {
            await session.rpc("community_message_delete", { message: m.id });
            messages = messages.filter((x) => x.id !== m.id);
            draw();
          });
        }, "quiet") : null;
        return el("div", { class: m.mine ? "said mine" : "said" },
          el("span", { class: "away" }, m.mine ? "You: " : `${them.name}: `),
          // Links in a request from someone new stay plain text until it's accepted.
          c.state === "request" ? el("div", { class: "written" }, m.body) : written(m.body),
          el("p", { class: "byline" }, el("time", { datetime: m.at, title: new Date(m.at).toLocaleString() }, when(m.at)), remove));
      }));
      if (!messages.length) log.append(note("No messages here."));
    }

    /** What can be done now: answer a request, write, or neither. */
    function drawBelow() {
      const act = (accept, then) => tell(status, [...below.querySelectorAll("button")], async () => {
        await session.rpc("community_answer", { conversation: id, accept });
        await then();
      });
      if (c.state === "request" && c.open) {
        below.replaceChildren(el("div", { class: "box" },
          el("p", {}, el("strong", {}, them.name), " would like to write to you. They can't send more unless you accept, and aren't told if you ignore this."),
          el("div", { class: "actions" },
            el("button", { type: "button", class: "btn btn-main", onclick: () => act(true, open) }, "Accept"),
            button("Ignore", () => act(false, () => location.assign("/messages"))))));
      } else if (!me.messages_on || me.banned) below.replaceChildren(turnOn());
      else if (them.blocked) below.replaceChildren(note(`You blocked ${them.name}. Unblock them to write.`));
      else if (!c.open) below.replaceChildren(note(`${them.name} isn't taking messages.`));
      else if (c.state === "asked") below.replaceChildren(note(`Sent as a request. You can write again once ${them.name} accepts or answers.`));
      else {
        below.replaceChildren(composer("Send", async (body) => {
          await session.rpc("community_send", { conversation: id, body });
          await refresh();
        }));
      }
    }

    async function read() {
      const last = messages.at(-1)?.id ?? 0;
      if (last <= seen || document.hidden) return;
      seen = last;
      await session.rpc("community_read", { conversation: id, message: last }).catch(() => { seen = 0; });
    }

    async function refresh() {
      const now = await session.rpc("community_conversation", { conversation: id });
      if (!now || !log.isConnected) return;
      const atEnd = innerHeight + scrollY > document.documentElement.scrollHeight - 80;
      const changed = now.state !== c.state || now.open !== c.open;
      const merged = merge(messages, now);
      const fresh = JSON.stringify(merged) !== JSON.stringify(messages);
      c = now;
      messages = merged;
      if (fresh || changed) draw();
      if (changed) drawBelow();
      if (fresh && atEnd) scrollTo(0, document.documentElement.scrollHeight);
      await read();
    }

    const tools = el("div", { class: "tools" },
      them.staff || !them.id ? null : [
        button("Report", () => report("conversation", { conversation: id }, "community_report_conversation",
          "A copy of the latest 30 messages goes with your report, so we can see what happened. We can't read your messages otherwise."), "quiet"),
        blockButton(them, them.blocked, status, open)],
      button("Delete conversation", () => {
        if (!confirm(`Delete this conversation for you? ${them.name} keeps their copy.`)) return;
        tell(status, [], async () => {
          await session.rpc("community_conversation_delete", { conversation: id });
          location.assign("/messages");
        });
      }, "quiet"));

    draw();
    drawBelow();
    show(back(), el("h1", { class: "name" }, them.public ? el("a", { href: `/u/${them.id}` }, them.name) : them.name),
      earlier, log, status, below, tools);
    if (messages.length > 5) scrollTo(0, document.documentElement.scrollHeight);
    await read();
    timer = setInterval(() => { if (!document.hidden) refresh().catch((e) => { status.textContent = wording(e); }); }, REFRESH_MS);
  }

  return { pages: { inbox, write, conversation }, leave: () => clearInterval(timer) };
}
