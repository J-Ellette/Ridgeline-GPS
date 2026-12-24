import { Session, SignedOut } from "/account-js/session.js";
import { deliveryEvidence, examples, notification } from "./guardian-review.js";
import { boundary } from "./guardian-boundary.js";
const session = new Session({ url: "https://qnvpwiercwyguxycrchz.supabase.co",
  key: "sb_publishable_XqIfg-ycM0HiqsezD2WU2g_2v0WbJp2" });
const $ = selector => document.querySelector(selector);
const dialog = $("dialog");
const time = ms => ms ? new Date(ms).toLocaleString() : "none";
const duration = ms => ms == null ? "unknown" : ms < 60000 ? Math.round(ms/1000)+" s" : (ms/60000).toFixed(1)+" min";
function node(tag, text) {
  const el = document.createElement(tag);
  el.textContent = text;
  return el;
}
const api = async (query, init) => (await session.request("/api/guardian?" + query, init)).json();
$("#fcm-health").onclick = async () => {
  const button=$("#fcm-health"), status=$("#fcm-health-status");
  button.disabled=true;
  status.textContent="Checking the private Firebase credential…";
  try {
    const response=await session.request("/api/guardian?fcm=health",{cache:"no-store"});
    const result=await response.json();
    status.textContent=result.available ? "Firebase staging credential accepted. No message was sent." : "Firebase staging credential unavailable.";
  } catch (error) {
    status.textContent=error instanceof SignedOut ? "Sign in as an administrator." :
      error.status===403 ? "Administrator access required." :
      "Firebase staging credential unavailable. No message was sent." +
      (error.word && /^guardian|^private|^project|^missing|^invalid|^signing|^network|^binding|^google/.test(error.word) ? " "+error.word : "");
  } finally { button.disabled=false; }
};
let offset = 0, chosen, requestNumber = 0;
const samples = examples(Date.now());
let practice = false, releaseMap = () => {}, detailRequest = 0;
dialog.onclose = () => { detailRequest++; releaseMap(); };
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
function link(row, simulated=false) {
  const button = node("button", row.kind + " · " + row.event + " · " + time(row.issued));
  button.onclick = () => show(row.id,simulated);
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
      [c.mode, c.outcome, c.reports+" reports", c.n+" checks"].join(" · "))),
      ...(data.dispatch||[]).map(c=>node("p",["dispatch",c.outcome,c.reports+" reports",c.n+" zones"].join(" · "))));
    if (!data.push.length && !(data.dispatch||[]).length) $("#push").textContent = "No checks recorded in this period.";
    const stale = !data.lastGood || Date.now() - data.lastGood > 180000 || data.polls[0]?.problem;
    $("#status").textContent = (stale ? "Feed unavailable or delayed · " : "NWS · ") +
      "Last successful check " + time(data.lastGood) + " · Last attempt " + time(data.lastAttempt) +
      " · Cadence " + (data.cadenceSeconds || 60) + " s";
    const latency = data.latency;
    $("#latency").textContent = latency ? "Agency issue to archive (past 24h): median " + duration(latency.median) +
      " · 95th " + duration(latency.p95) + " · " + latency.samples + " reports. Not handset delivery." :
      "Agency-to-archive latency is unknown; no recent reports.";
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
for (const [id,title] of [["duplicate","Repeated alert"],["cancel","Cancelled order"],["offline","Offline phone"],["exercise","Handset exercise"]]) {
  const button=node("button",title);
  button.onclick=()=>show(id,true);
  $("#examples").append(button);
}
async function show(id, simulated=false) {
  const request = ++detailRequest;
  releaseMap();
  practice = simulated;
  dialog.classList.toggle("practice", simulated);
  chosen = id;
  $("#result").textContent = "";
  $("#review").hidden = true;
  $("#detail").textContent = "Loading…";
  if (!dialog.open) dialog.showModal();
  dialog.scrollTop = 0;
  try {
    const record = simulated ? samples.get(id) : await api(new URLSearchParams({id}));
    if (request !== detailRequest) return;
    const {item,history,related,checks,deliveries=[],duplicate,lastGoodAt}=record;
    const p = JSON.parse(item.raw).properties;
    const area = node("section","");
    const comparison = node("p",notification(item,p));
    comparison.className="preview";
    const raw = node("details","");
    raw.append(node("summary","Original NWS record"),node("pre",JSON.stringify(JSON.parse(item.raw),null,2)));
    $("#detail").replaceChildren(node("h2",(simulated?"Practice · ":"")+(p.headline || item.event)),
      node("p","Source ID · "+id),
      node("p","Last successful feed check · "+time(lastGoodAt)),
      node("p",duplicate ? duplicate.repeats+" duplicate records ignored · last seen "+time(duplicate.last_seen) : "No duplicate recorded since tracking began."),
      node("p",simulated && id==="offline" ? "Simulation · Provider accepted. Phone offline. Receipt unknown." :
        deliveryEvidence(deliveries)),
      node("p",[item.kind,item.agency,item.severity,item.area].join(" · ")),
      node("p","Issued " + time(item.issued) + " · Recorded " + time(item.received) + " · Expires " + time(item.expires)),
      node("p",p.description || ""),node("p",p.instruction || ""),raw,
      node("h3","Area comparison"),area,
      node("h3","Android notification preview"),
      node("p","Reconstructed from the source in English using this browser’s time zone. Actual device text is unavailable."),
      comparison,
      node("h3","Linked reports"),...related.map(r=>link(r,simulated)),
      node("h3","Push checks · staging and provider evidence"),
      ...checks.map(c => node("p",[time(c.checked),c.mode,c.zone || "Report",c.outcome,
        c.deadline ? "Deadline "+time(c.deadline) : ""].filter(Boolean).join(" · "))),
      ...deliveries.map(c=>node("p",["dispatch",c.zone,c.state,c.attempts+" attempts",
        c.last_status ? "HTTP "+c.last_status : "",c.provider_id ? "Provider ID "+c.provider_id : ""].filter(Boolean).join(" · "))),
      node("h3","Review log"),
      ...history.map(r => node("p",[time(r.at),r.verdict,r.actor,r.note].join(" · "))));
    releaseMap=boundary(area,record,async zone=>(await api(new URLSearchParams({id,zone}))).geometry);
    $("#review button").textContent=simulated?"Save practice review":"Save review";
    $("#review").reset();
    $("#review").hidden = false;
  } catch(e) { if (request === detailRequest) failure(e); }
}
$("#review").onsubmit = async e => {
  e.preventDefault();
  const id = chosen;
  const data=Object.fromEntries(new FormData(e.target));
  if (data.verdict==="Flagged" && !data.note.trim()) {
    $("#result").textContent="Add a note describing the issue.";
    return;
  }
  if (practice) {
    samples.get(id).history.unshift({...data,at:Date.now(),actor:"Practice only"});
    await show(id,true);
    return;
  }
  const request=detailRequest;
  const button = $("#review button");
  button.disabled = true;
  try {
    await api(new URLSearchParams({id}), { method:"POST", headers:{"Content-Type":"application/json"},
      body:JSON.stringify(data) });
    if (request === detailRequest && dialog.open) await show(id);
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
