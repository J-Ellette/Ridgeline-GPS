import { Session, SignedOut } from "/account-js/session.js";
const session = new Session({ url: "https://qnvpwiercwyguxycrchz.supabase.co",
  key: "sb_publishable_XqIfg-ycM0HiqsezD2WU2g_2v0WbJp2" });
const $ = selector => document.querySelector(selector);
const dialog = $("dialog");
const time = ms => ms ? new Date(ms).toLocaleString() : "none";
function node(tag, text) {
  const el = document.createElement(tag);
  el.textContent = text;
  return el;
}
const api = async (query, init) => (await session.request("/api/guardian?" + query, init)).json();
let offset = 0, chosen, requestNumber = 0;
let filters = new URLSearchParams();
function failure(e) {
  if (e instanceof SignedOut || e.status === 403) {
    $("main").hidden = true;
    dialog.close();
    $("#login").hidden = false;
    $("#list").replaceChildren();
    $("#detail").replaceChildren();
    $("#health").replaceChildren();
    $("#push").replaceChildren();
    $("#totals").replaceChildren();
  }
  $(dialog.open ? "#result" : "#status").textContent =
    e instanceof SignedOut ? "Please sign in as an administrator." : e.word || "Could not refresh. Previously loaded data may be stale.";
}
function link(row) {
  const button = node("button", row.kind + " · " + row.event + " · " + time(row.issued));
  button.onclick = () => show(row.id);
  return button;
}
async function refresh() {
  const n = ++requestNumber;
  try {
    const data = await api(new URLSearchParams([...filters, ["offset", offset]]));
    if (n !== requestNumber) return;
    $("main").hidden = false;
    $("#login").hidden = true;
    const { archived, recent, pending, flagged } = data.totals;
    $("#totals").textContent = [archived+" archived", recent+" issued in 24h",pending+" unreviewed",flagged+" flagged"].join(" · ");
    $("#push").replaceChildren(...data.push.map(c => node("p",
      [c.mode, c.outcome, c.reports+" reports", c.n+" checks"].join(" · "))));
    if (!data.push.length) $("#push").textContent = "No checks recorded in this period.";
    const stale = !data.lastGood || Date.now() - data.lastGood > 900000 || data.polls[0]?.problem;
    $("#status").textContent = (stale ? "Feed unavailable or delayed · " : "NWS · ") + "Last successful check " + time(data.lastGood);
    $("#health").replaceChildren(...data.polls.map(p => node("p",
      [time(p.at), p.problem || "OK", p.scanned + " checked", p.added + " archived", p.rejected + " rejected"].join(" · "))));
    $("#list").replaceChildren(...data.items.map(r => {
      const row = node("article", "");
      row.append(link(r),node("div",[r.state,r.severity,r.verdict,r.agency].join(" · ")),node("div",r.area));
      return row;
    }));
    if (!data.items.length) $("#list").textContent = "No matching reports.";
    $("#prev").disabled = offset === 0;
    $("#next").disabled = !data.more;
  } catch(e) { if (n === requestNumber) failure(e); }
}
async function show(id) {
  chosen = id;
  $("#result").textContent = "";
  $("#review").hidden = true;
  $("#detail").textContent = "Loading…";
  if (!dialog.open) dialog.showModal();
  dialog.scrollTop = 0;
  try {
    const { item, history, related, checks } = await api(new URLSearchParams({id}));
    if (chosen !== id) return;
    const p = JSON.parse(item.raw).properties;
    const raw = node("details","");
    raw.append(node("summary","Original NWS record"),node("pre",JSON.stringify(JSON.parse(item.raw),null,2)));
    $("#detail").replaceChildren(node("h2",p.headline || item.event),
      node("p",[item.kind,item.agency,item.severity,item.area].join(" · ")),
      node("p","Issued " + time(item.issued) + " · Recorded " + time(item.received) + " · Expires " + time(item.expires)),
      node("p",p.description || ""),node("p",p.instruction || ""),raw,
      node("h3","Linked reports"),...related.map(link),
      node("h3","Push checks · no live sends"),
      ...checks.map(c => node("p",[time(c.checked),c.mode,c.zone || "Report",c.outcome,
        c.deadline ? "Deadline "+time(c.deadline) : ""].filter(Boolean).join(" · "))),
      node("h3","Review log"),
      ...history.map(r => node("p",[time(r.at),r.verdict,r.actor,r.note].join(" · "))));
    $("#review").reset();
    $("#review").hidden = false;
  } catch(e) { failure(e); }
}
$("#review").onsubmit = async e => {
  e.preventDefault();
  const id = chosen;
  const button = $("#review button");
  button.disabled = true;
  try {
    await api(new URLSearchParams({id}), { method:"POST", headers:{"Content-Type":"application/json"},
      body:JSON.stringify(Object.fromEntries(new FormData(e.target))) });
    if (chosen === id && dialog.open) await show(id);
    refresh();
  } catch(e) { failure(e); } finally { button.disabled = false; }
};
$("#close").onclick = () => dialog.close();
$("#filters").onsubmit = e => {
  e.preventDefault();
  filters = new URLSearchParams(new FormData(e.target));
  offset = 0;
  refresh();
};
$("#prev").onclick = () => { offset = Math.max(0,offset-50); refresh(); };
$("#next").onclick = () => { offset += 50; refresh(); };
setInterval(() => { if (!document.hidden && !dialog.open && !offset) refresh(); },60000);
refresh();
