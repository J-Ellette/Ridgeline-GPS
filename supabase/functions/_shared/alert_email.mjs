// The emails a trusted contact gets about a trip plan. Pure, so it's tested with `node --test` and used by
// the send-alerts Edge Function (Deno) unchanged.

export const SHARE_BASE = "https://share.ridgelinegps.com/p/";

/** "Sat, Dec 5, 6:30 PM MST" in the plan's own time zone (UTC if the zone isn't known). */
export function localTime(iso, timeZone) {
  const date = new Date(iso);
  const options = {
    weekday: "short", month: "short", day: "numeric", hour: "numeric", minute: "2-digit", timeZoneName: "short",
  };
  try {
    return new Intl.DateTimeFormat("en-US", { ...options, timeZone }).format(date);
  } catch {
    return new Intl.DateTimeFormat("en-US", { ...options, timeZone: "UTC" }).format(date);
  }
}

/** "1 hour", "90 minutes", "2 hours"; "no time" for 0. */
export function duration(minutes) {
  if (minutes <= 0) return "no time";
  if (minutes % 60 === 0) {
    const hours = minutes / 60;
    return hours === 1 ? "1 hour" : `${hours} hours`;
  }
  return minutes === 1 ? "1 minute" : `${minutes} minutes`;
}

export function escapeHtml(text) {
  return String(text)
    .replaceAll("&", "&amp;").replaceAll("<", "&lt;").replaceAll(">", "&gt;")
    .replaceAll('"', "&quot;").replaceAll("'", "&#39;");
}

/**
 * The email for one outbox job: { subject, text, html }. [job] has the columns claim_outbox returns:
 * kind ('overdue', 'back', 'extended' or 'cancelled'), hiker_name, title, trailhead_name, time_zone,
 * return_by, alert_after_minutes, contact_name, instructions, link_token, back_at, live.
 */
export function alertEmail(job) {
  const hiker = job.hiker_name;
  const trip = job.title;
  const zone = job.time_zone;
  const link = SHARE_BASE + encodeURIComponent(job.link_token);
  const paragraphs = [];
  let subject;
  let showLink = true;
  let showInstructions = false;

  switch (job.kind) {
    case "overdue": {
      subject = `${hiker} hasn't checked in from ${trip}`;
      const late = job.alert_after_minutes > 0
        ? `, and hasn't checked in ${duration(job.alert_after_minutes)} later`
        : `, and hasn't checked in`;
      paragraphs.push(
        `Hi ${job.contact_name},`,
        `${hiker} planned to be back from ${trip} by ${localTime(job.return_by, zone)}${late}. ` +
          `They may just be running late or out of phone signal.`,
        `Their trip plan${job.live ? ", with their live track," : ""} is here, with the route and the trailhead` +
          `${job.trailhead_name ? ` (${job.trailhead_name})` : ""}:`,
      );
      showInstructions = true;
      break;
    }
    case "back":
      subject = `${hiker} is back from ${trip}`;
      paragraphs.push(
        `Hi ${job.contact_name},`,
        `${hiker} checked in at ${localTime(job.back_at ?? new Date().toISOString(), zone)}. ` +
          `They're back from ${trip}, so there's nothing more to do.`,
      );
      showLink = false;
      break;
    case "extended":
      subject = `${hiker} extended ${trip}`;
      paragraphs.push(
        `Hi ${job.contact_name},`,
        `${hiker} has set a new return time for ${trip}: ${localTime(job.return_by, zone)}. ` +
          `If they haven't checked in by then, you'll get another email.`,
        `Their trip plan:`,
      );
      break;
    case "cancelled":
      subject = `${hiker} cancelled the plan for ${trip}`;
      paragraphs.push(
        `Hi ${job.contact_name},`,
        `${hiker} has cancelled their trip plan for ${trip}, so the earlier alert no longer applies ` +
          `and the trip plan link has closed.`,
      );
      showLink = false;
      break;
    default:
      throw new Error(`Unknown alert kind: ${job.kind}`);
  }

  const footer =
    `You're getting this because ${hiker} named you as their contact in Ridgeline GPS. ` +
    `Trip plans and their links are deleted 7 days after the return time.`;
  const emergency =
    `If you can't reach ${hiker} and you're worried, call 911 (or the local emergency number) and give them ` +
    `the trip plan link.`;

  const text = [
    ...paragraphs,
    ...(showLink ? [link] : []),
    ...(showInstructions && job.instructions ? [`What ${hiker} asked you to do:\n${job.instructions}`] : []),
    ...(job.kind === "overdue" ? [emergency] : []),
    "--",
    footer,
  ].join("\n\n");

  const p = (s) => `<p>${escapeHtml(s)}</p>`;
  const html = [
    `<div style="font-family:system-ui,-apple-system,Segoe UI,Roboto,sans-serif;font-size:16px;line-height:1.5;color:#1b1f1d;max-width:560px">`,
    ...paragraphs.map(p),
    ...(showLink
      ? [`<p><a href="${escapeHtml(link)}" style="display:inline-block;background:#2f6b4f;color:#ffffff;padding:10px 18px;border-radius:6px;text-decoration:none">Open the trip plan</a></p>`]
      : []),
    ...(showInstructions && job.instructions
      ? [
          p(`What ${hiker} asked you to do:`),
          `<blockquote style="margin:0 0 16px;padding:8px 12px;border-left:3px solid #2f6b4f;white-space:pre-wrap">${escapeHtml(job.instructions)}</blockquote>`,
        ]
      : []),
    ...(job.kind === "overdue" ? [`<p><strong>${escapeHtml(emergency)}</strong></p>`] : []),
    `<p style="font-size:13px;color:#5b625e">${escapeHtml(footer)}</p>`,
    `</div>`,
  ].join("\n");

  return { subject, text, html };
}
