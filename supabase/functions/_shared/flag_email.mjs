// Session W2: the email support gets when someone reports a problem with a trip report page. Plain text: it
// goes to us, not to hikers. It names the page and what was said, never who said it (the database only
// keeps a hash of the reporter's address; the first 8 characters tell repeat reporters apart).

const REASONS = {
  wrong: "Wrong or misleading",
  offensive: "Offensive",
  spam: "Spam",
  private: "Shows private information",
};

export function flagEmail(flag) {
  const id = String(flag.report_id);
  const url = `https://share.ridgelinegps.com/h/${id}`;
  const reason = REASONS[flag.reason] ?? String(flag.reason);
  const state = flag.hidden ? "The page is now HIDDEN (3 or more reports)." : `The page is still up (${flag.flags} of 3 reports).`;
  const subject = `Trip report flagged: ${reason}${flag.hidden ? " (hidden)" : ""}`;
  const text = [
    `A trip report page was reported: ${reason}.`,
    "",
    `Title: ${String(flag.title ?? "").slice(0, 120)}`,
    `Page: ${url}`,
    `Report id: ${id}`,
    `Reporter: ${flag.reporter_short} (a hash, not an address)`,
    `When: ${flag.flagged_at}`,
    "",
    state,
    "",
    "To look at a hidden page, show it again in the SQL editor:",
    `  update public.trip_reports set hidden = false where id = '${id}';`,
    "To take it down for good:",
    `  delete from public.trip_reports where id = '${id}';`,
    "(its files are deleted within the hour).",
  ].join("\n");
  return { subject, text };
}
