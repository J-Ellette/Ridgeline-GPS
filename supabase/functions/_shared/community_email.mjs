// Sessions W5A and W5B: the community's emails. One to support for everything new since the last, and to members who
// asked, one about replies to their posts and one about new messages (how many conversations, never who or what). Plain text, and what a reply says stays on the board: it may have been
// hidden by the time the email is read.

const SITE = "https://ridgelinegps.com";
const BOARD = `${SITE}/community`;
const KINDS = { idea: "Idea", bug: "Bug", question: "Question" };
const REASONS = { offensive: "Offensive", spam: "Spam", private: "Shows private information", unsafe: "Dangerous or illegal", other: "Something else" };
const STATUSES = { planned: "Planned", in_progress: "In progress", done: "Done", not_planned: "Not planned" };

/** A title for a subject line: one line, not too long. */
const short = (s, max = 80) => {
  const line = String(s ?? "").replace(/\s+/g, " ").trim();
  return line.length > max ? `${line.slice(0, max - 1)}…` : line;
};
const count = (n, one, many) => `${n} ${n === 1 ? one : many}`;

export function supportEmail({ posts = [], reports = [] }) {
  const parts = [posts.length && count(posts.length, "new post", "new posts"), reports.length && count(reports.length, "report", "reports")].filter(Boolean);
  const subject = posts.length === 1 && !reports.length
    ? `Community: ${KINDS[posts[0].kind] ?? "Post"}: ${short(posts[0].title)}`
    : `Community: ${parts.join(", ")}`;
  const lines = [];
  for (const r of reports) {
    lines.push(`REPORTED ${String(r.about).toUpperCase()}: ${REASONS[r.reason] ?? r.reason}${r.hidden ? " (now hidden)" : ""}`,
      short(r.text, 200), ...(r.note ? [`They said: ${short(r.note, 300)}`] : []), "");
  }
  if (reports.length) lines.push(`Decide: ${BOARD}/reports`, "");
  for (const p of posts) {
    lines.push(`${(KINDS[p.kind] ?? "Post").toUpperCase()}: ${short(p.title, 120)}`,
      `From ${short(p.author, 50)}${p.app_version ? `, ${short(p.app_version, 60)}` : ""}`, "", String(p.body ?? ""), "", `${BOARD}/${p.id}`, "");
  }
  return { subject, text: lines.join("\n").trim() };
}

export function noticeEmail(n) {
  const news = [
    n.replies > 0 && count(n.replies, "new reply", "new replies"),
    n.status && `its status is now ${STATUSES[n.status] ?? n.status}`,
  ].filter(Boolean).join(", and ");
  const title = short(n.title);
  return {
    subject: n.replies > 0 ? `${n.replies === 1 ? "New reply" : `${n.replies} new replies`} to “${title}”` : `${STATUSES[n.status] ?? "Updated"}: “${title}”`,
    text: [
      `Your post “${title}” on the Ridgeline GPS board: ${news}.`, "", `Read it: ${BOARD}/${n.post_id}`, "", "--",
      "You get these because you asked to hear about replies to your posts.", `Stop them: ${BOARD}/stop?t=${n.stop_token}`,
    ].join("\n"),
  };
}

export function messageEmail({ conversations, requests, stop_token }) {
  const asked = requests === conversations;
  const news = asked ? count(requests, "message request", "message requests")
    : `new messages in ${count(conversations, "conversation", "conversations")}${requests ? `, with ${count(requests, "request", "requests")} from someone new` : ""}`;
  return {
    subject: asked ? `You have ${requests === 1 ? "a message request" : news}` : "You have new messages",
    text: [
      `You have ${news} on Ridgeline GPS.`, "", `Read them: ${SITE}/messages`, "", "--",
      "You get these because you asked to hear about new messages.", `Stop them: ${BOARD}/stop?t=${stop_token}`,
    ].join("\n"),
  };
}
