// node --test supabase/functions/_shared
import { test } from "node:test";
import assert from "node:assert/strict";
import { alertEmail, duration, escapeHtml, localTime } from "./alert_email.mjs";

const plan = {
  hiker_name: "Sam",
  title: "Hall Ridge loop",
  trailhead_name: "Hall Ridge Road",
  time_zone: "America/Denver",
  return_by: "2026-12-06T01:30:00Z",
  alert_after_minutes: 60,
  contact_name: "Alex",
  instructions: "Call the ranger station <first>.",
  link_token: "abc-_123",
  back_at: null,
  live: false,
};

test("times read in the plan's zone", () => {
  assert.equal(localTime("2026-12-06T01:30:00Z", "America/Denver"), "Sat, Dec 5, 6:30 PM MST");
  assert.equal(localTime("2026-12-06T01:30:00Z", "Not/AZone"), "Sun, Dec 6, 1:30 AM UTC");
});

test("durations", () => {
  assert.equal(duration(0), "no time");
  assert.equal(duration(60), "1 hour");
  assert.equal(duration(120), "2 hours");
  assert.equal(duration(90), "90 minutes");
});

test("overdue email names the time, grace, link and instructions", () => {
  const { subject, text, html } = alertEmail({ ...plan, kind: "overdue" });
  assert.equal(subject, "Sam hasn't checked in from Hall Ridge loop");
  assert.match(text, /back from Hall Ridge loop by Sat, Dec 5, 6:30 PM MST, and hasn't checked in 1 hour later/);
  assert.match(text, /https:\/\/share\.ridgelinegps\.com\/p\/abc-_123/);
  assert.match(text, /Call the ranger station <first>\./);
  assert.match(text, /call 911/);
  assert.match(text, /\(Hall Ridge Road\)/);
  assert.doesNotMatch(text, /live track/);
  assert.match(html, /Call the ranger station &lt;first&gt;\./);
  assert.doesNotMatch(html, /<first>/);
});

test("overdue with no grace and a live track", () => {
  const { text } = alertEmail({ ...plan, kind: "overdue", alert_after_minutes: 0, live: true, instructions: null });
  assert.match(text, /6:30 PM MST, and hasn't checked in\. /);
  assert.match(text, /with their live track/);
  assert.doesNotMatch(text, /asked you to do/);
});

test("back, extended and cancelled", () => {
  const back = alertEmail({ ...plan, kind: "back", back_at: "2026-12-06T03:05:00Z" });
  assert.equal(back.subject, "Sam is back from Hall Ridge loop");
  assert.match(back.text, /checked in at Sat, Dec 5, 8:05 PM MST/);
  assert.doesNotMatch(back.text, /share\.ridgelinegps/);

  const extended = alertEmail({ ...plan, kind: "extended", return_by: "2026-12-06T04:00:00Z" });
  assert.match(extended.text, /new return time for Hall Ridge loop: Sat, Dec 5, 9:00 PM MST/);
  assert.match(extended.text, /share\.ridgelinegps\.com/);

  const cancelled = alertEmail({ ...plan, kind: "cancelled" });
  assert.match(cancelled.text, /cancelled their trip plan/);
  assert.doesNotMatch(cancelled.text, /share\.ridgelinegps/);
});

test("unknown kinds are refused", () => {
  assert.throws(() => alertEmail({ ...plan, kind: "spam" }));
});

test("names are escaped in HTML", () => {
  assert.equal(escapeHtml(`<a href="x">'&'</a>`), "&lt;a href=&quot;x&quot;&gt;&#39;&amp;&#39;&lt;/a&gt;");
  const { html } = alertEmail({ ...plan, kind: "back", hiker_name: "<b>Sam</b>", back_at: plan.return_by });
  assert.doesNotMatch(html, /<b>Sam/);
});
