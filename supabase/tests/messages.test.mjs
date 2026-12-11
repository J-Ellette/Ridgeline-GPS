// Messages between members (Session W5B) on a real Postgres, as members, staff and the Edge Function use them.
import { test } from "node:test";
import assert from "node:assert/strict";
import { ALL, ANN, BEN, CAT, DAN, US, as, call, db, idOf, one, refused, rows } from "./setup.mjs";

const on = (who, more = {}) => call(who, "community_messages_save", { turn_on: true, birth: "1980-05-17", ...more });
const write = async (who, to, body = "Hi, want to hike Bear Peak?") => call(who, "community_write_to", { member_id: await idOf(to), body });
const send = (who, conversation, body = "And another thing") => call(who, "community_send", { conversation, body });
const open = (who, conversation, before = null) => call(who, "community_conversation", { conversation, before });
const inbox = (who) => call(who, "community_conversations");
const answer = (who, conversation, accept) => call(who, "community_answer", { conversation, accept });
const unread = async (who) => (await call(who, "community_me")).unread;
const block = async (who, whom, blocked = true) => call(who, "community_block", { member_id: await idOf(whom), blocked });
const bodies = async (who, id) => (await open(who, id)).messages.map((m) => m.body);

/** Ann and Ben, talking. */
async function talking() {
  await on(ANN);
  await on(BEN);
  const id = await write(ANN, BEN);
  await answer(BEN, id, true);
  return id;
}

test("off until turned on, which takes a birth date of 18 or over that isn't kept", async () => {
  const me = await call(ANN, "community_me");
  assert.deepEqual([me.adult, me.messages_on, me.message_emails, me.unread], [false, false, false, 0]);
  await on(BEN);
  await refused(write(ANN, BEN), "off");
  await refused(write(BEN, ANN), "closed");
  assert.equal(await call(BEN, "community_find", { member_id: await idOf(ANN) }), null);

  for (const birth of [null, "2999-01-01", "1850-01-01"]) await refused(on(ANN, { birth }), "birth");
  const years = (n, days = 0) => one("select (current_date - make_interval(years => $1) + make_interval(days => $2))::date::text", [n, days]);
  assert.equal((await on(ANN, { birth: await years(18, 1) })).messages_on, false, "18 tomorrow");
  assert.equal((await call(ANN, "community_me")).adult, false);
  const saved = await on(ANN, { birth: await years(18), emails: true });
  assert.deepEqual([saved.adult, saved.messages_on, saved.message_emails], [true, true, true], "18 today");
  await on(CAT, { birth: "2015-01-01" });
  await on(CAT, { birth: "2014-01-01" });
  await refused(on(CAT), "limit");

  await call(ANN, "community_messages_save", { turn_on: false });
  await refused(write(BEN, ANN), "closed");
  assert.equal((await call(ANN, "community_messages_save", { turn_on: true })).messages_on, true, "asked only once");
  const columns = await rows("select table_name, column_name from information_schema.columns where table_schema = 'public' and data_type = 'date'");
  assert.deepEqual(columns, [], "nowhere to keep one");
  await db.query("update public.profiles set display_name = null where user_id = $1", [DAN]);
  await refused(on(DAN), "name");
  await assert.rejects(call(null, "community_messages_save", { turn_on: true }), /permission denied/);
});

test("a first message is a request: one, until it's accepted", async () => {
  await on(ANN);
  await on(BEN);
  const id = await write(ANN, BEN);
  await refused(send(ANN, id), "waiting");
  await refused(write(ANN, BEN), "waiting");
  assert.equal((await open(ANN, id)).state, "asked");
  const [seen] = await inbox(BEN);
  assert.equal(seen.state, "request");
  assert.equal(seen.unread, true);
  assert.equal(seen.with.name, "Ann");
  assert.equal(await unread(BEN), 1);
  assert.equal(await unread(ANN), 0);
  await refused(answer(ANN, id, true), "gone");
  await answer(BEN, id, true);
  await send(ANN, id, "Saturday?");
  await send(BEN, id, "Yes");
  const c = await open(BEN, id);
  assert.deepEqual(c.messages.map((m) => [m.body, m.mine]), [["Hi, want to hike Bear Peak?", false], ["Saturday?", false], ["Yes", true]]);
  assert.equal(c.state, "active");
  assert.equal(String(await write(BEN, ANN, "Same place")), String(id), "one conversation, whoever writes");
  assert.equal((await inbox(ANN)).length, 1);
});

test("answering a request accepts it; ignoring it is silent, and can be undone by writing", async () => {
  await on(ANN);
  await on(BEN);
  await on(CAT);
  const id = await write(ANN, BEN);
  await send(BEN, id, "Sure");
  await send(ANN, id, "Great");

  const other = await write(CAT, BEN);
  await answer(BEN, other, false);
  assert.deepEqual((await inbox(BEN)).map((c) => c.id), [id]);
  assert.equal((await open(CAT, other)).state, "asked", "they aren't told");
  assert.equal((await open(CAT, other)).open, true);
  await refused(send(CAT, other), "waiting");
  assert.equal((await call(BEN, "community_find", { member_id: await idOf(CAT) })).conversation, null);
  await write(BEN, CAT, "Sorry, missed this");
  await send(CAT, other, "No problem");
  assert.equal((await open(CAT, other)).state, "active");
});

test("blocking stops both, hides the conversation from the one who blocked, and reads like messages being off", async () => {
  const id = await talking();
  await send(ANN, id);
  await block(BEN, ANN);
  assert.equal((await inbox(BEN)).length, 0);
  assert.equal(await unread(BEN), 0);
  assert.equal((await inbox(ANN)).length, 1);
  await refused(send(ANN, id), "closed");
  await refused(send(BEN, id), "closed");
  await refused(write(ANN, BEN), "closed");
  const blocked = await open(ANN, id);
  await block(BEN, ANN, false);
  await call(BEN, "community_messages_save", { turn_on: false });
  assert.deepEqual(await open(ANN, id), blocked, "nothing tells them apart");
  await refused(send(ANN, id), "closed");
  await on(BEN);
  await send(ANN, id);
  await call(US, "community_moderate", { action: "ban", member_id: await idOf(ANN) });
  await refused(send(ANN, id), "banned");
  await refused(send(BEN, id), "closed");
});

test("a conversation is only for the two in it, and says nothing of accounts", async () => {
  const id = await talking();
  await on(CAT);
  await on(US);
  for (const who of [CAT, US]) {
    assert.equal(await open(who, id), null);
    await refused(send(who, id), "gone");
    await refused(answer(who, id, true), "gone");
    await refused(call(who, "community_report_conversation", { conversation: id, reason: "spam" }), "gone");
    await call(who, "community_read", { conversation: id, message: 1 });
    await call(who, "community_conversation_delete", { conversation: id });
  }
  assert.equal((await inbox(ANN)).length, 1);
  await assert.rejects(call(null, "community_conversations"), /permission denied/);
  const all = JSON.stringify([await inbox(ANN), await open(ANN, id), await call(ANN, "community_find", { member_id: await idOf(BEN) })]);
  for (const u of ALL) assert.ok(!all.includes(u), "an account id");
  assert.ok(!all.includes("@example.com"));
});

test("who can be written to shows only to a member who could", async () => {
  await on(ANN);
  const post = await call(ANN, "community_create", { kind: "idea", title: "Hike together", body: "Anyone?" });
  const author = async (who) => (await call(who, "community_post", { post })).author;
  assert.equal((await author(null)).messages, undefined);
  assert.equal((await author(BEN)).messages, undefined, "their own are off");
  await on(BEN);
  assert.equal((await author(BEN)).messages, true);
  assert.equal((await author(ANN)).messages, undefined, "not oneself");
  await refused(write(ANN, ANN), "closed");
  await refused(call(ANN, "community_write_to", { member_id: "nobody", body: "x" }), "closed");
  await on(US);
  await refused(write(ANN, US), "closed");
  const id = await write(US, ANN, "Thanks for your help");
  assert.deepEqual((await inbox(ANN))[0].with, { name: "Ridgeline GPS", staff: true });
  await answer(ANN, id, true);
  await send(ANN, id, "Any time");
});

test("what's written is checked, and limited by the day", async () => {
  await on(ANN);
  await on(BEN);
  for (const body of ["", " \n ", null, "x".repeat(2001)]) await refused(write(ANN, BEN, body), "message");
  assert.equal(await one("select count(*)::int from public.community_conversations"), 0, "nothing is left behind");
  await db.query("insert into public.community_actions (user_id, action) select $1, 'request' from generate_series(1, 10)", [ANN]);
  await refused(write(ANN, BEN), "limit");
  const id = await write(BEN, ANN, "x".repeat(2000));
  await send(ANN, id, "Not a request");
  await db.query("insert into public.community_actions (user_id, action) select $1, 'message' from generate_series(1, 299)", [ANN]);
  await refused(send(ANN, id), "limit");
});

test("fifty messages at a time, and read up to where they've been seen", async () => {
  const id = await talking();
  for (let i = 1; i <= 60; i++) await db.query("insert into public.community_messages (conversation_id, sender, body) values ($1, $2, $3)", [id, ANN, `n${i}`]);
  const last = await open(BEN, id);
  assert.equal(last.messages.length, 50);
  assert.equal(last.more, true);
  assert.equal(last.messages.at(-1).body, "n60");
  const first = await open(BEN, id, last.messages[0].id);
  assert.equal(first.messages.length, 11);
  assert.equal(first.more, false);
  assert.equal(await unread(BEN), 1);
  await call(BEN, "community_read", { conversation: id, message: last.messages[10].id });
  assert.equal(await unread(BEN), 1, "not all of it yet");
  await call(BEN, "community_read", { conversation: id, message: 999999 });
  assert.equal(await unread(BEN), 0);
  await send(ANN, id);
  assert.equal(await unread(BEN), 1, "a number from nowhere doesn't hide what comes next");
});

test("deleting: a message for both, a conversation for oneself, and for good once both have", async () => {
  const id = await talking();
  await send(BEN, id, "Oops");
  const oops = (await open(BEN, id)).messages.at(-1).id;
  await refused(call(ANN, "community_message_delete", { message: oops }), "gone");
  await call(BEN, "community_message_delete", { message: oops });
  assert.deepEqual(await bodies(ANN, id), ["Hi, want to hike Bear Peak?"]);

  await call(ANN, "community_conversation_delete", { conversation: id });
  assert.deepEqual(await inbox(ANN), []);
  assert.deepEqual(await bodies(ANN, id), []);
  assert.equal((await bodies(BEN, id)).length, 1);
  await one("select public.purge_community()");
  assert.equal((await bodies(BEN, id)).length, 1);
  await send(BEN, id, "Still there?");
  assert.deepEqual(await bodies(ANN, id), ["Still there?"], "only what came after");
  for (const who of [ANN, BEN]) await call(who, "community_conversation_delete", { conversation: id });
  await one("select public.purge_community()");
  assert.equal(await one("select count(*)::int from public.community_messages"), 0);
});

test("deleting a request doesn't allow another", async () => {
  await on(ANN);
  await on(BEN);
  const id = await write(ANN, BEN);
  await call(ANN, "community_message_delete", { message: (await open(ANN, id)).messages[0].id });
  await one("select public.purge_community()");
  await refused(write(ANN, BEN), "waiting");
  assert.equal((await inbox(BEN)).length, 0);
});

test("a report carries a copy for staff, and it goes 90 days after they decide", async () => {
  const id = await talking();
  for (let i = 1; i <= 35; i++) await send(ANN, id, `rude ${i}`);
  await send(BEN, id, "Stop");
  await refused(call(BEN, "community_report_conversation", { conversation: id, reason: "meh" }), "reason");
  await call(BEN, "community_report_conversation", { conversation: id, reason: "offensive", note: "See this" });
  const ann = await idOf(ANN);
  await assert.rejects(call(BEN, "community_reported_messages", { member_id: ann }), /Staff only/);
  const [copy, ...others] = await call(US, "community_reported_messages", { member_id: ann });
  assert.equal(others.length, 0);
  assert.equal(copy.length, 30);
  assert.deepEqual([copy.at(-1).body, copy.at(-1).them, copy.at(-2).them], ["Stop", false, true]);
  const queue = await call(US, "community_queue");
  assert.equal(queue.reports.length, 1);
  assert.ok(!JSON.stringify(queue).includes("rude"), "the list itself doesn't show them");
  const mail = await call("service_role", "claim_community_support");
  assert.deepEqual([mail.reports[0].about, mail.reports[0].text, mail.reports[0].note], ["member", "Ann", "See this"]);
  assert.ok(!JSON.stringify(mail).includes("rude"), "nor the email");

  await db.exec("update public.community_reports set resolved_at = now() - interval '89 days'");
  await one("select public.purge_community()");
  assert.equal(await one("select count(*)::int from public.community_reports where messages is not null"), 1);
  assert.deepEqual(await call(US, "community_reported_messages", { member_id: ann }), []);
  await db.exec("update public.community_reports set resolved_at = now() - interval '91 days'");
  await one("select public.purge_community()");
  assert.equal(await one("select count(*)::int from public.community_reports where messages is not null"), 0);
  await send(ANN, id, "rude again");
  await call(BEN, "community_report_conversation", { conversation: id, reason: "offensive" });
  assert.equal((await call(US, "community_reported_messages", { member_id: ann })).length, 1, "a second report is looked at too");
});

test("deleting an account takes its messages, and its id from the conversation", async () => {
  const id = await talking();
  await send(BEN, id, "Mine stays");
  await call(BEN, "community_report_conversation", { conversation: id, reason: "spam" });
  await db.query("delete from auth.users where id = $1", [ANN]);
  const left = await open(BEN, id);
  assert.deepEqual(left.messages.map((m) => m.body), ["Mine stays"]);
  assert.deepEqual([left.with.name, left.open], ["Former member", false]);
  assert.equal((await inbox(BEN))[0].with.name, "Former member");
  await refused(send(BEN, id), "closed");
  const everything = JSON.stringify([await rows("select * from public.community_conversations"), await rows("select * from public.community_reports")]);
  assert.ok(!everything.includes(ANN));
  await db.query("delete from auth.users where id = $1", [BEN]);
  await one("select public.purge_community()");
  assert.equal(await one("select count(*)::int from public.community_conversations"), 0);
});

const emails = () => as("service_role", () => rows("select * from public.claim_community_message_emails()"));
const later = (time) => db.exec(`update public.community_messages set sent_at = sent_at - interval '${time}'; update public.community_actions set at = at - interval '${time}'`);

test("emails only if asked for, once for what's new, saying neither who nor what", async () => {
  const id = await talking();
  await on(CAT);
  await send(ANN, id, "Quiet");
  await later("10 minutes");
  assert.equal((await emails()).length, 0, "not asked for");
  await call(BEN, "community_messages_save", { emails: true });
  await write(CAT, BEN);
  await send(ANN, id, "Just now");
  await db.exec("update public.community_messages set sent_at = now() where body = 'Just now'");
  const [mail, ...more] = await emails();
  assert.equal(more.length, 0);
  assert.deepEqual([mail.email, mail.conversations, mail.requests], ["member1@example.com", 1, 0]);
  assert.deepEqual(Object.keys(mail).sort(), ["conversations", "email", "member", "requests", "stop_token", "up_to"]);
  await as("service_role", () => rows("select public.done_community_message_email($1, $2)", [mail.member, mail.up_to]));
  await later("30 minutes");
  assert.equal((await emails()).length, 0, "within the hour");
  await later("40 minutes");
  const [next] = await emails();
  assert.deepEqual([next.conversations, next.requests], [2, 1]);
  await as("service_role", () => rows("select public.done_community_message_email($1, $2)", [next.member, next.up_to]));
  await later("2 hours");
  assert.equal((await emails()).length, 0, "nothing new");
  await send(ANN, id, "Third");
  await later("2 hours");
  assert.equal((await emails()).length, 1);
  await later("2 hours");
  assert.equal((await emails()).length, 0, "three a day, sent or not");
  assert.equal(await call(null, "community_stop_emails", { token: mail.stop_token }), true);
  assert.equal((await call(BEN, "community_me")).message_emails, false);
});

test("no email for what's been read, is blocked or ignored, and the day's share is the board's too", async () => {
  const id = await talking();
  await call(BEN, "community_messages_save", { emails: true });
  await send(ANN, id);
  await later("10 minutes");
  await block(BEN, ANN);
  assert.equal((await emails()).length, 0);
  await block(BEN, ANN, false);
  await call(BEN, "community_read", { conversation: id, message: 999999 });
  assert.equal((await emails()).length, 0);
  await send(ANN, id);
  await later("10 minutes");
  await db.query("insert into public.community_actions (user_id, action) select $1, 'message_email' from generate_series(1, 40)", [DAN]);
  assert.equal((await emails()).length, 0);
  await call(ANN, "community_save", { email_replies: true });
  const post = await call(ANN, "community_create", { kind: "idea", title: "Show sunset", body: "Please" });
  await call(BEN, "community_reply", { post, body: "Yes" });
  assert.equal((await as("service_role", () => rows("select * from public.claim_community_notices()"))).length, 0);
  await later("25 hours");
  assert.equal((await emails()).length, 1);
  assert.equal((await as("service_role", () => rows("select * from public.claim_community_notices()"))).length, 1);
});
