import { test } from "node:test";
import assert from "node:assert/strict";
import { messageEmail, noticeEmail, supportEmail } from "./community_email.mjs";

test("support's email lists reports first, then new posts with where to read them", () => {
  const { subject, text } = supportEmail({
    posts: [{ id: 7, kind: "bug", title: "Crash\non start", body: "It closes.", app_version: "Outdoors 1.0", author: "Ann" }],
    reports: [{ about: "reply", reason: "unsafe", note: "", text: "Light a fire", hidden: true }],
  });
  assert.equal(subject, "Community: 1 new post, 1 report");
  assert.ok(text.indexOf("REPORTED REPLY: Dangerous or illegal (now hidden)") < text.indexOf("BUG: Crash on start"));
  assert.match(text, /From Ann, Outdoors 1\.0/);
  assert.match(text, /https:\/\/ridgelinegps\.com\/community\/7$/);
  assert.match(text, /community\/reports/);
});

test("one new post is named in the subject, on one line", () => {
  const { subject } = supportEmail({ posts: [{ id: 1, kind: "idea", title: `a\r\nBcc: x ${"y".repeat(200)}`, body: "", author: "B" }], reports: [] });
  assert.match(subject, /^Community: Idea: a Bcc: x y+…$/);
  assert.ok(subject.length < 110);
});

test("a member's email says what's new, not what was written, and how to stop", () => {
  const both = noticeEmail({ post_id: 7, title: "Sunset", replies: 2, status: "planned", stop_token: "tok" });
  assert.equal(both.subject, "2 new replies to “Sunset”");
  assert.match(both.text, /2 new replies, and its status is now Planned\./);
  assert.match(both.text, /community\/7\n/);
  assert.match(both.text, /community\/stop\?t=tok$/);
  assert.equal(noticeEmail({ post_id: 7, title: "Sunset", replies: 1, status: null, stop_token: "t" }).subject, "New reply to “Sunset”");
  assert.equal(noticeEmail({ post_id: 7, title: "Sunset", replies: 0, status: "done", stop_token: "t" }).subject, "Done: “Sunset”");
});

test("an email about messages says how many conversations, where to read them, and how to stop", () => {
  const mail = (conversations, requests) => messageEmail({ conversations, requests, stop_token: "tok" });
  assert.equal(mail(1, 1).subject, "You have a message request");
  assert.match(mail(3, 3).text, /^You have 3 message requests on/);
  assert.equal(mail(1, 0).subject, "You have new messages");
  assert.match(mail(1, 0).text, /^You have new messages in 1 conversation on/);
  assert.match(mail(3, 1).text, /new messages in 3 conversations, with 1 request from someone new on/);
  assert.match(mail(1, 0).text, /https:\/\/ridgelinegps\.com\/messages\n/);
  assert.match(mail(1, 0).text, /community\/stop\?t=tok$/);
});
