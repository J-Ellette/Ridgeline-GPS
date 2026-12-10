import { test } from "node:test";
import assert from "node:assert/strict";
import { flagEmail } from "./flag_email.mjs";

test("a flag email names the page, the reason and whether it's hidden", () => {
  const { subject, text } = flagEmail({
    report_id: "AAAAAAAAAAAAAAAA", reporter_short: "0123abcd", reason: "private",
    flagged_at: "2026-12-09T10:00:00Z", title: "Mount Sanitas loop", flags: 3, hidden: true,
  });
  assert.equal(subject, "Trip report flagged: Shows private information (hidden)");
  assert.match(text, /https:\/\/share\.ridgelinegps\.com\/h\/AAAAAAAAAAAAAAAA/);
  assert.match(text, /HIDDEN/);
  assert.match(text, /Mount Sanitas loop/);
});

test("a first flag leaves the page up", () => {
  const { subject, text } = flagEmail({ report_id: "B".repeat(16), reporter_short: "x", reason: "spam", flags: 1, hidden: false });
  assert.equal(subject, "Trip report flagged: Spam");
  assert.match(text, /still up \(1 of 3/);
});
