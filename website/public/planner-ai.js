import { candidateDraft } from "./planner-candidate.js";

export const AI_ROUTE_SEARCH_ENABLED = false;
const endpoint = "/api/routes/generate";
const upgrade = "Upgrade to Pro to use this feature";

export async function setupRouteSearch(session, center, open) {
  if (!AI_ROUTE_SEARCH_ENABLED) return;
  const el = id => document.getElementById(id);
  const panel = el("ai-planner");
  if (!panel) return;
  try {
    const response = await fetch(endpoint, {cache:"no-store"});
    if (!response.ok || (await response.json()).enabled !== true) return;
  } catch { return; }
  const form = el("ai-search"), submit = el("ai-submit"), results = el("ai-results");
  const status = el("ai-status"), balance = el("ai-balance");
  let revision = 0;
  async function refresh() {
    const version = ++revision;
    results.replaceChildren();
    status.textContent = "";
    form.hidden = true;
    submit.disabled = true;
    el("ai-sign-in").hidden = session.signedIn;
    balance.textContent = "";
    if (!panel.open || !session.signedIn) return;
    balance.textContent = "Checking allowance…";
    try {
      const pro = await session.rpc("is_pro",{});
      if (version !== revision) return;
      if (pro !== true) { balance.textContent = upgrade; return; }
      const usage = await session.rpc("outdoors_remaining",{});
      if (version !== revision) return;
      const left = usage.ai_route;
      if (!Number.isInteger(left) || left < 0 || left > 5) throw Error();
      balance.textContent = left + " of 5 AI generations left. Resets at 00:00 UTC.";
      form.hidden = false;
      submit.disabled = left === 0;
    } catch {
      if (version === revision) balance.textContent = "Allowance unavailable. Reopen to retry.";
    }
  }
  panel.addEventListener("toggle",refresh);
  window.addEventListener("storage", event => {
    if (event.key === "ridgeline-session" || event.key === null) {
      form.reset();
      refresh();
    }
  });
  form.addEventListener("submit",async event => {
    event.preventDefault();
    if (submit.disabled || form.hidden || !session.signedIn) return;
    const origin = center();
    if (!origin) { status.textContent = "Wait for the map to load."; return; }
    const version = revision;
    const owner = session.email;
    const input = {prompt:el("ai-prompt").value.trim(),state:el("ai-state").value.toUpperCase(),
      requestId:crypto.randomUUID(),origin};
    if (!input.prompt) return;
    submit.disabled = true;
    results.replaceChildren();
    status.textContent = "Searching nearby trailheads…";
    try {
      const response = await session.request(endpoint,{method:"POST",headers:{"Content-Type":"application/json"},
        body:JSON.stringify(input)});
      const data = await response.json();
      if (version !== revision || owner !== session.email || !session.signedIn) return;
      await refresh();
      if (version + 1 !== revision || form.hidden || owner !== session.email) return;
      status.textContent = [data.routes.length ? "Closest trailheads first. Check current access before leaving." :
        "No matching routes. No generation used.", ...data.gaps].join(" ");
      for (const row of data.routes) {
        const item = document.createElement("p");
        const link = document.createElement("a");
        link.href = row.url;
        link.textContent = row.name;
        item.append(link, " · " + (row.trailheadMeters/1609.344).toFixed(1) + " mi to trailhead · " +
          (row.lengthMeters/1609.344).toFixed(1) + " mi trail");
        if (row.fireNote) item.append(document.createElement("br"), row.fireNote);
        for (const stage of row.stages ?? []) {
          item.append(document.createElement("br"), "Day " + stage.day + " · " +
            (stage.meters/1609.344).toFixed(1) + " mi ");
          if (stage.camp) {
            const camp = document.createElement("a");
            camp.href = stage.url;
            camp.textContent = stage.camp + " (" + stage.offsetMeters + " m from route)";
            item.append(camp);
          }
        }
        if (row.stages?.length) item.append(document.createElement("br"), "Verify permits, availability and access. Only the trail line opens in the editor.");
        const next = candidateDraft(row);
        if (next) {
          const button = document.createElement("button");
          button.type = "button";
          button.className = "planner-action";
          button.textContent = "Open in planner";
          button.onclick = () => open(next);
          item.append(" ",button);
        }
        results.append(item);
      }
    } catch (error) {
      if (version !== revision) return;
      await refresh();
      if (version + 1 === revision) status.textContent = error.status === 403 ? upgrade :
        error.status === 429 ? "Daily limit reached. Resets at 00:00 UTC." : "Search unavailable. Check your allowance before retrying.";
    }
  });
  panel.hidden = false;
}
