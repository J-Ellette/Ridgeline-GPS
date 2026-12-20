// Sends the queued emails to trusted contacts through Resend. Called every 5 minutes by pg_cron (see
// migrations/20261206000100_alert_timers.sql); deployed with --no-verify-jwt, since all it can do is send
// what the database has already queued. It also removes photos of deleted hazard reports (Session 23), and
// emails support when someone reports a problem with a trip report page (Session W2), and sends the community board's
// emails (Sessions W5A and W5B): what's new to support, and replies and new messages to members who asked. Overdue alerts always go first; the
// database keeps members' to a part of Resend's daily allowance.
//
// Secrets (set by the owner with `supabase secrets set`): RESEND_API_KEY, and optionally ALERT_FROM and SUPPORT_EMAIL.
// SUPABASE_URL and SUPABASE_SERVICE_ROLE_KEY are provided by Supabase.

import { alertEmail } from "../_shared/alert_email.mjs";
import { messageEmail, noticeEmail, supportEmail } from "../_shared/community_email.mjs";
import { flagEmail } from "../_shared/flag_email.mjs";

const SUPABASE_URL = Deno.env.get("SUPABASE_URL")!;
const SERVICE_KEY = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY")!;
const RESEND_API_KEY = Deno.env.get("RESEND_API_KEY");
const FROM = Deno.env.get("ALERT_FROM") ?? "Ridgeline GPS <alerts@ridgelinegps.com>";
const SUPPORT = Deno.env.get("SUPPORT_EMAIL") ?? "support@ridgelinegps.com";

/** Calls a Supabase function with service credentials. Returns parsed JSON or null for an empty body and throws on HTTP errors. */
async function rpc(name: string, args: Record<string, unknown>): Promise<unknown> {
  const response = await fetch(`${SUPABASE_URL}/rest/v1/rpc/${name}`, {
    method: "POST",
    headers: {
      apikey: SERVICE_KEY,
      Authorization: `Bearer ${SERVICE_KEY}`,
      "Content-Type": "application/json",
    },
    body: JSON.stringify(args),
  });
  if (!response.ok) throw new Error(`${name}: HTTP ${response.status} ${await response.text()}`);
  const text = await response.text();
  return text ? JSON.parse(text) : null;
}

/** Submits one trusted-contact alert to Resend using the job ID as the retry key. Throws on rejection. Acceptance does not confirm inbox delivery. */
async function send(job: Record<string, unknown>): Promise<void> {
  const { subject, text, html } = alertEmail(job);
  const response = await fetch("https://api.resend.com/emails", {
    method: "POST",
    headers: {
      Authorization: `Bearer ${RESEND_API_KEY}`,
      "Content-Type": "application/json",
      // Resend drops a repeat within 24 hours, so a retry after a lost reply never sends twice.
      "Idempotency-Key": `ridgeline-outbox-${job.job_id}`,
    },
    body: JSON.stringify({ from: FROM, to: [job.contact_email], subject, text, html }),
  });
  if (!response.ok) throw new Error(`Resend: HTTP ${response.status} ${await response.text()}`);
}

/**
 * Removes photos of deleted hazard reports (Session 23): the database queues them in storage_trash, since
 * storage objects must go through the Storage API. Best effort: what fails stays queued for next time.
 */
async function emptyTrash(): Promise<void> {
  const items = (await rpc("claim_storage_trash", { max_items: 100 })) as { bucket: string; path: string }[];
  const byBucket = new Map<string, string[]>();
  for (const { bucket, path } of items) byBucket.set(bucket, [...(byBucket.get(bucket) ?? []), path]);
  for (const [bucket, paths] of byBucket) {
    const removed = await fetch(`${SUPABASE_URL}/storage/v1/object/${bucket}`, {
      method: "DELETE",
      headers: { apikey: SERVICE_KEY, Authorization: `Bearer ${SERVICE_KEY}`, "Content-Type": "application/json" },
      body: JSON.stringify({ prefixes: paths }),
    });
    if (removed.ok) await rpc("done_storage_trash", { bucket, paths });
    else console.error(`Emptying ${bucket} trash: HTTP ${removed.status} ${await removed.text()}`);
  }
}

/** Session W2: one email to support for each problem reported on a trip report page. */
async function sendFlags(): Promise<number> {
  const flags = (await rpc("claim_flag_emails", { max_items: 20 })) as Record<string, unknown>[];
  let sent = 0;
  for (const flag of flags) {
    try {
      const { subject, text } = flagEmail(flag);
      const response = await fetch("https://api.resend.com/emails", {
        method: "POST",
        headers: {
          Authorization: `Bearer ${RESEND_API_KEY}`,
          "Content-Type": "application/json",
          "Idempotency-Key": `ridgeline-flag-${flag.report_id}-${flag.reporter_short}`,
        },
        body: JSON.stringify({ from: FROM, to: [SUPPORT], subject, text }),
      });
      if (!response.ok) throw new Error(`Resend: HTTP ${response.status} ${await response.text()}`);
      await rpc("done_flag_email", { report_id: flag.report_id, reporter_short: flag.reporter_short });
      sent++;
    } catch (error) {
      // Left unsent: claimed for two minutes, then tried again on a later run.
      console.error(`Flag email for ${flag.report_id}:`, error);
    }
  }
  return sent;
}

/** A plain email. [key] makes a retry of the same one, after a lost reply, send nothing twice. */
async function sendPlain(to: string, email: { subject: string; text: string }, key: string): Promise<void> {
  const response = await fetch("https://api.resend.com/emails", {
    method: "POST",
    headers: { Authorization: `Bearer ${RESEND_API_KEY}`, "Content-Type": "application/json", "Idempotency-Key": key },
    body: JSON.stringify({ from: FROM, to: [to], reply_to: SUPPORT, subject: email.subject, text: email.text }),
  });
  if (!response.ok) throw new Error(`Resend: HTTP ${response.status} ${await response.text()}`);
}

/** Sessions W5A and W5B: the community's emails. What fails is tried again on a later run: after two minutes, or for
 *  messages an hour. */
async function sendCommunity(): Promise<number> {
  let sent = 0;
  const news = (await rpc("claim_community_support", { max_items: 50 })) as { posts: { id: number }[]; reports: { id: number }[] } | null;
  if (news) {
    const posts = news.posts.map((p) => p.id);
    const reports = news.reports.map((r) => r.id);
    try {
      await sendPlain(SUPPORT, supportEmail(news), `ridgeline-board-p${posts.at(-1) ?? 0}-${posts.length}-r${reports.at(-1) ?? 0}-${reports.length}`);
      await rpc("done_community_support", { posts, reports });
      sent++;
    } catch (error) {
      console.error("Community email to support:", error);
    }
  }
  const notices = (await rpc("claim_community_notices", { max_emails: 10 })) as { ids: number[]; email: string; post_id: number }[];
  for (const notice of notices) {
    try {
      await sendPlain(notice.email, noticeEmail(notice), `ridgeline-notice-${notice.ids.at(-1)}-${notice.ids.length}`);
      await rpc("done_community_notices", { ids: notice.ids });
      sent++;
    } catch (error) {
      console.error(`Reply email for post ${notice.post_id}:`, error);
    }
  }
  const mails = (await rpc("claim_community_message_emails", { max_emails: 10 })) as
    { member: string; email: string; conversations: number; requests: number; up_to: number; stop_token: string }[];
  for (const mail of mails) {
    try {
      await sendPlain(mail.email, messageEmail(mail), `ridgeline-messages-${mail.member}-${mail.up_to}`);
      await rpc("done_community_message_email", { member: mail.member, up_to: mail.up_to });
      sent++;
    } catch (error) {
      console.error("Message email:", error);
    }
  }
  return sent;
}

Deno.serve(async () => {
  await emptyTrash().catch((error) => console.error("Emptying the storage trash:", error));
  if (!RESEND_API_KEY) return new Response("RESEND_API_KEY is not set", { status: 500 });
  const jobs = (await rpc("claim_outbox", { max_jobs: 20 })) as Record<string, unknown>[];
  let sent = 0;
  let failed = 0;
  for (const job of jobs) {
    try {
      await send(job);
      await rpc("finish_outbox", { job: job.job_id, ok: true });
      sent++;
    } catch (error) {
      failed++;
      console.error(`Outbox ${job.job_id} (try ${job.attempts}):`, error);
      await rpc("finish_outbox", { job: job.job_id, ok: false, error: String(error) }).catch(() => {});
    }
  }
  const flags = await sendFlags().catch((error) => {
    console.error("Flag emails:", error);
    return 0;
  });
  const community = await sendCommunity().catch((error) => {
    console.error("Community emails:", error);
    return 0;
  });
  return Response.json({ sent, failed, flags, community });
});
