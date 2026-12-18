/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */

// Your account on the web (Session W4), ridgelinegps.com/account: what the phone has synced, read only, and
// only for the member who signed in (row-level security on every table). Free sees the profile, totals and the
// Done list; Pro sees hikes with their maps, timelines and photos, routes, lists and Your map. The profile itself
// can be changed here (Session W5A, profile.js). Also where the community board sends people to sign in.

import { Session, SignedOut } from "./session.js";
import { AGAIN, wording } from "./words.js";
import { dots, el, note } from "./dom.js";
import { profilePage } from "./profile.js";
import { collectionItems, decodeLines, decodeTrack, formats, inWorld, timeline, trackLines, trailName } from "./data.js";

const meta = (name) => document.querySelector(`meta[name="${name}"]`).content;
const session = new Session({ url: meta("supabase-url"), key: meta("supabase-key") });
const $ = (id) => document.getElementById(id);
const view = $("view");
const UNITS = "ridgeline-units";
const GREEN = "#2F6B4F";
const TRACK = "#E8480F";
const YEAR_MS = 365 * 864e5;

let account = null; // web_account's answer, for this visit
let f = null;
let visit = 0; // goes up with each page shown, so a slow answer for the last one is dropped
let map = null;
let blobs = [];
let cache = new Map();

const show = (...nodes) => view.replaceChildren(...nodes.flat(2).filter(Boolean));
const pro = () => account?.plan !== "free";

// --- Reading ---------------------------------------------------------------------------------------------------

const once = (name, read) => {
  if (!cache.has(name)) cache.set(name, read().catch((e) => { cache.delete(name); throw e; }));
  return cache.get(name);
};
const things = (kind, columns) => once(kind, () => session.rows(`sync_items?select=${columns}&kind=eq.${kind}&deleted=is.false&order=uid.asc`));
const hikes = async () => (await things("recording", "uid,summary")).map((r) => ({ uid: r.uid, ...r.summary })).sort((a, b) => (b.started ?? 0) - (a.started ?? 0));
const routes = async () => (await things("route", "uid,summary")).map((r) => ({ uid: r.uid, ...r.summary })).sort((a, b) => (b.updated ?? 0) - (a.updated ?? 0));
const whole = async (kind, uid) => (await session.rows(`sync_items?select=payload&kind=eq.${kind}&uid=eq.${encodeURIComponent(uid)}&deleted=is.false&order=uid.asc`))[0]?.payload ?? null;

// --- Maps ------------------------------------------------------------------------------------------------------

const features = (list, type, coordinates) => ({
  type: "geojson",
  data: { type: "FeatureCollection", features: list.map((x) => ({ type: "Feature", geometry: { type, coordinates: coordinates(x) }, properties: x.properties ?? {} })) },
});
const linesOf = (list) => features(list, "LineString", (l) => l.line);
const pointsOf = (list) => features(list, "Point", (p) => [p.lon, p.lat]);

/** Puts a map in [box]; [draw] adds to it once it's ready. Its failure never takes the page with it. */
async function startMap(box, lines, points, mine, draw) {
  const all = [...lines.flat(), ...points.map((p) => [p.lon, p.lat])];
  if (all.length === 0) {
    box.remove();
    return;
  }
  try {
    const [maplibre, { outdoorsStyle }, m] = await Promise.all([
      import("/static/maplibre-gl/maplibre-gl.mjs"),
      import("/static/map-style.js"),
      fetch("/api/map").then((r) => (r.ok ? r.json() : Promise.reject(new Error("no map")))),
    ]);
    if (mine !== visit) return;
    const created = new maplibre.Map({
      container: box, style: outdoorsStyle(m), center: all[0], zoom: 11, minZoom: 2,
      attributionControl: { compact: true }, cooperativeGestures: matchMedia("(pointer: coarse)").matches,
    });
    map = created;
    created.addControl(new maplibre.NavigationControl({ showCompass: false }), "top-right");
    created.addControl(new maplibre.ScaleControl({ unit: f.imperial ? "imperial" : "metric" }));
    created.fitBounds(all.reduce((b, p) => b.extend(p), new maplibre.LngLatBounds(all[0], all[0])), { padding: 40, maxZoom: 15, duration: 0 });
    created.on("load", () => draw(created));
  } catch {
    if (mine === visit) box.replaceChildren(note("The map couldn't load. Everything else is here."));
  }
}

const ROUND = { "line-cap": "round", "line-join": "round" };
function drawLine(m, id, lines) {
  m.addSource(id, linesOf(lines.map((line) => ({ line }))));
  m.addLayer({ id: `${id}-halo`, type: "line", source: id, layout: ROUND, paint: { "line-color": "#FFFFFF", "line-width": 7, "line-opacity": 0.8 } });
  m.addLayer({ id, type: "line", source: id, layout: ROUND, paint: { "line-color": TRACK, "line-width": 4 } });
}
function drawPoints(m, id, points, color) {
  m.addSource(id, pointsOf(points));
  m.addLayer({ id, type: "circle", source: id, paint: { "circle-radius": 6.5, "circle-color": color, "circle-stroke-color": "#FFFFFF", "circle-stroke-width": 2 } });
}

// --- Photos ----------------------------------------------------------------------------------------------------

/** A private picture as an address the page can show, dropped when the page changes; null if it changed already. */
async function blobUrl(address, mine) {
  const url = URL.createObjectURL(await (await session.request(address)).blob());
  if (mine === visit) {
    blobs.push(url);
    return url;
  }
  URL.revokeObjectURL(url);
  return null;
}

/** A backed-up photo, fetched with the member's sign-in when it comes into view. */
function photo(p, mine) {
  const label = `Photo, ${f.time(Date.parse(p.taken_at))}`;
  const img = el("img", { alt: label });
  const link = el("a", { class: "photo", target: "_blank", rel: "noopener", "aria-label": label }, img);
  const seen = new IntersectionObserver(async (entries) => {
    if (!entries.some((e) => e.isIntersecting)) return;
    seen.disconnect();
    try {
      const url = await blobUrl(`/api/photos/${p.uid}`, mine);
      if (!url) return;
      link.href = url;
      // Most browsers can't draw a HEIC photo, but it can still be saved.
      img.addEventListener("error", () => {
        link.download = `photo-${p.uid.slice(0, 8)}.${p.content_type === "image/heic" ? "heic" : "jpg"}`;
        link.setAttribute("aria-label", `Download ${label.toLowerCase()}`);
        link.replaceChildren(el("span", {}, "Download photo"));
      });
      img.src = url;
    } catch (e) {
      if (mine !== visit) return;
      if (e instanceof SignedOut) signedOut(AGAIN);
      else link.replaceChildren(el("span", {}, "Couldn't load"));
    }
  }, { rootMargin: "300px" });
  seen.observe(link);
  return link;
}

// --- Pages -----------------------------------------------------------------------------------------------------

function totals(t) {
  const stat = (value, label) => el("div", { class: "stat" }, el("b", {}, value), el("span", {}, label));
  return el("div", { class: "stats" },
    stat(f.whole(t.hikes), t.hikes === 1 ? "hike" : "hikes"), stat(f.distance(t.distance), "distance"),
    stat(f.height(t.climb), "climbed"), stat(t.moving > 0 ? f.duration(t.moving / 1000) : "0 min", "moving"));
}

function rows(list, empty) {
  if (list.length === 0) return note(empty);
  return el("ul", { class: "rows" }, list.map(({ href, title, detail }) => el("li", {},
    el(href ? "a" : "div", { href, class: "row-link" }, el("strong", {}, title), detail ? el("span", {}, detail) : null))));
}

const readProfile = async () => (await session.rows("profiles?select=display_name,bio,avatar_path,updated_at&order=user_id.asc"))[0] ?? {};

/** The profile picture in place of the letter in [box], if there is one. */
async function showPicture(box, profile, mine) {
  if (!profile.avatar_path) return;
  try {
    const path = profile.avatar_path.split("/").map(encodeURIComponent).join("/");
    const url = await blobUrl(`${session.url}/storage/v1/object/authenticated/avatars/${path}?v=${Date.parse(profile.updated_at) || 0}`, mine);
    if (url) box.replaceChildren(el("img", { src: url, alt: "" }));
  } catch { /* the letter stays */ }
}

async function profile(mine) {
  const [now, me] = await Promise.all([readProfile(), session.rpc("community_me", {})]);
  if (mine !== visit) return;
  const changed = () => cache.delete("profile");
  show(...profilePage({ session, profile: now, me, showPicture: (box, p) => showPicture(box, p, mine), changed, failed: (e) => {
    if (!(e instanceof SignedOut)) return wording(e);
    if (mine === visit) signedOut(AGAIN);
    return "";
  } }));
}

async function overview(mine) {
  const profile = await once("profile", readProfile);
  if (mine !== visit) return;
  const picture = el("div", { class: "avatar", "aria-hidden": "true" }, (profile.display_name || session.email || "?").trim().slice(0, 1).toUpperCase());
  const ended = account.plan === "free" && account.pro_until ? Date.parse(account.pro_until) : null;
  const keptUntil = ended !== null && Date.now() < ended + YEAR_MS ? ended + YEAR_MS : null;
  show(
    el("div", { class: "who" }, picture, el("div", {},
      el("h1", {}, profile.display_name || "Your account"),
      el("p", {}, el("span", { class: "plan-tag" }, { free: "Free", pro: "Pro", lifetime: "Pro · Lifetime" }[account.plan]), " ", session.email),
      profile.bio ? el("p", { class: "bio" }, profile.bio) : null)),
    account.synced ? null : el("div", { class: "box" }, el("h2", {}, "Nothing synced yet"),
      note("This page shows what your phone keeps with your account. In the app, open Settings → Backup and sync and turn on “Keep my things on my account”.")),
    el("h2", {}, String(account.year)), totals(account.totals.year),
    el("h2", {}, "All time"), totals(account.totals.all),
    note("Added up from the hikes synced to your account."),
    el("h2", {}, "Done"),
    rows(account.done.map((d) => ({
      title: trailName(d),
      detail: dots(d.info?.length > 0 && f.distance(d.info.length), d.at > 0 && `marked Done ${f.day(Number(d.at))}`),
    })), "Trails you mark Done in the app are listed here."),
    pro() ? null : el("div", { class: "box pro-box" }, el("h2", {}, "More with Pro"),
      note("Pro adds your hikes with their maps, timelines and photos, your routes and collections, and every hike on one map."),
      keptUntil ? note(`Your Pro ended on ${f.day(ended)}. Backed-up photos, and hikes and routes past the Free limit, stay on your account until ${f.day(keptUntil)} and come back if you get Pro again. Nothing on your phone is touched.`) : null),
  );
  await showPicture(picture, profile, mine);
}

const summaryOf = (h) => dots(f.distance(h.distance ?? 0), h.ascent > 0 && `${f.height(h.ascent)} climb`);

async function hikeList(mine) {
  const list = await hikes();
  if (mine !== visit) return;
  const years = new Map();
  for (const h of list) {
    const year = new Date(h.started ?? 0).getFullYear();
    years.set(year, [...(years.get(year) ?? []), h]);
  }
  show(el("h1", {}, "Hikes"), list.length === 0 ? note("Finished hikes appear here once your phone has synced.") : [...years].map(([year, some]) => [
    el("h2", {}, String(year)),
    rows(some.map((h) => ({ href: `#/hike/${encodeURIComponent(h.uid)}`, title: h.name, detail: dots(f.day(h.started), summaryOf(h)) }))),
  ]));
}

async function hikePage(mine, uid) {
  const [hike, photos] = await Promise.all([
    whole("recording", uid),
    session.rows(`photo_backups?select=uid,content_type,taken_at,lat,lon&stored=is.true&hike_uid=eq.${encodeURIComponent(uid)}&order=taken_at.asc,uid.asc`),
  ]);
  const track = hike?.track ? await decodeTrack(hike.track) : [];
  if (mine !== visit) return;
  if (!hike) {
    missing("This hike isn't on your account", "It may have been deleted on your phone.");
    return;
  }
  const { lines, gaps } = trackLines(track);
  const moments = timeline(hike, track, photos, f);
  const box = el("div", { class: "map", role: "region", "aria-label": "Map of the hike" });
  const fact = (name, value) => (value ? el("div", {}, el("dt", {}, name), el("dd", {}, value)) : null);
  const goTo = (p) => {
    box.scrollIntoView({ block: "center" });
    map?.easeTo({ center: [p.lon, p.lat], zoom: Math.max(map.getZoom(), 14) });
  };
  show(
    el("p", { class: "back" }, el("a", { href: "#/hikes" }, "← Hikes")),
    el("h1", {}, hike.name),
    note(`${f.day(hike.started)}, ${f.time(hike.started)}`),
    box,
    el("dl", { class: "facts" },
      fact("Distance", f.distance(hike.distance ?? 0)),
      fact("Moving time", hike.moving > 0 && f.duration(hike.moving / 1000)),
      fact("Total time", hike.ended > hike.started && f.duration((hike.ended - hike.started) / 1000)),
      fact("Climb", hike.ascent > 0 && f.height(hike.ascent)),
      fact("Descent", hike.descent > 0 && f.height(hike.descent)),
      fact("Steps", hike.steps > 0 && f.whole(hike.steps)),
      fact("Calories", hike.calories > 0 && f.whole(hike.calories)),
      fact("Average heart rate", hike.avgHeartRate > 0 && `${f.whole(hike.avgHeartRate)} bpm`),
      fact("Highest heart rate", hike.maxHeartRate > 0 && `${f.whole(hike.maxHeartRate)} bpm`)),
    photos.length > 0 ? [el("h2", {}, "Photos"), el("div", { class: "photos" }, photos.map((p) => photo(p, mine)))] : null,
    moments.length > 0 ? [el("h2", {}, "Timeline"), el("ol", { class: "timeline" }, moments.map((m) => el("li", { class: `is-${m.kind}` },
      el("span", { class: "when" }, f.time(m.time)),
      m.at ? el("button", { type: "button", onclick: () => goTo(m.at) }, m.text) : el("span", {}, m.text))))] : null,
  );
  startMap(box, lines, track, mine, (m) => {
    drawLine(m, "track", lines);
    m.addSource("gaps", linesOf(gaps.map((line) => ({ line }))));
    m.addLayer({ id: "gaps", type: "line", source: "gaps", paint: { "line-color": TRACK, "line-width": 3, "line-dasharray": [1.5, 1.5] } });
    drawPoints(m, "finish", track.slice(-1), "#9B2C1F");
    drawPoints(m, "start", track.slice(0, 1), GREEN);
    drawPoints(m, "photos", photos.filter((p) => inWorld(p.lat, p.lon)), "#00897B");
  });
}

async function routeList(mine) {
  const list = await routes();
  if (mine !== visit) return;
  show(el("h1", {}, "Routes"), rows(list.map((r) => ({ href: `#/route/${encodeURIComponent(r.uid)}`, title: r.name, detail: summaryOf(r) })),
    "Routes you plan in the app or web planner appear here once synced."));
}

async function routePage(mine, uid) {
  const route = await whole("route", uid);
  if (mine !== visit) return;
  if (!route) {
    missing("This route isn't on your account", "It may have been deleted on your phone.");
    return;
  }
  const lines = decodeLines(route.geometry);
  const points = (route.waypoints ?? []).filter((w) => inWorld(w.lat, w.lon));
  const named = points.filter((w) => w.name);
  const stages = route.stages ?? [];
  const box = el("div", { class: "map", role: "region", "aria-label": "Map of the route" });
  show(
    el("p", { class: "back" }, el("a", { href: "#/routes" }, "← Routes")),
    el("h1", {}, route.name),
    note(dots(summaryOf(route), route.descent > 0 && `${f.height(route.descent)} descent`)),
    box,
    stages.length > 0 ? [el("h2", {}, "Stages"), rows(stages.map((s) => ({ title: s.name })))] : null,
    named.length > 0 ? [el("h2", {}, "Waypoints"), rows(named.map((w) => ({ title: w.name })))] : null,
    el("p", { class: "note" }, el("a", { href: `/plan?route=${encodeURIComponent(uid)}` }, "Open in the web planner"), " · Open it in the app to follow it offline."),
  );
  startMap(box, lines, points, mine, (m) => {
    drawLine(m, "route", lines);
    drawPoints(m, "points", points.map(({ lat, lon }) => ({ lat, lon })), GREEN);
  });
}

async function lists(mine) {
  const [trails, places, collections, h, r] = await Promise.all([
    things("trail", "uid,payload"), things("place", "uid,payload"), things("collection", "uid,payload"), hikes(), routes(),
  ]);
  if (mine !== visit) return;
  const names = new Map([
    ...trails.map((t) => [`trail/${t.uid}`, trailName(t.payload)]), ...places.map((p) => [`place/${p.uid}`, p.payload.name]),
    ...h.map((x) => [`recording/${x.uid}`, x.name]), ...r.map((x) => [`route/${x.uid}`, x.name]),
  ]);
  const page = { recording: "hike", route: "route" };
  const word = { trail: "Trail", place: "Place", recording: "Hike", route: "Route" };
  const byName = (a, b) => a.payload.name.localeCompare(b.payload.name);
  const saved = (list) => trails.filter((t) => t.payload.lists?.[list]).sort((a, b) => b.payload.lists[list] - a.payload.lists[list])
    .map((t) => ({ title: trailName(t.payload), detail: t.payload.info?.length > 0 ? f.distance(t.payload.info.length) : null }));
  show(
    el("h1", {}, "Lists"),
    el("h2", {}, "Wishlist"), rows(saved("WISHLIST"), "Trails you save to your Wishlist appear here."),
    el("h2", {}, "Done"), rows(saved("DONE"), "Trails you mark Done appear here."),
    el("h2", {}, "Collections"),
    collections.length === 0 ? note("Collections you make in the app appear here.") : [...collections].sort(byName).map((c) => {
      const items = collectionItems(c.payload, names);
      return el("details", { class: "box" }, el("summary", {}, el("strong", {}, c.payload.name), ` · ${items.length}`),
        rows(items.map((i) => ({ href: page[i.kind] ? `#/${page[i.kind]}/${encodeURIComponent(i.uid)}` : null, title: i.name, detail: word[i.kind] })), "Nothing in it yet."));
    }),
    el("h2", {}, "Places"), rows([...places].sort(byName).map((p) => ({ title: p.payload.name })), "Places you save in the app appear here."),
  );
}

async function yourMap(mine) {
  const list = await hikes();
  if (mine !== visit) return;
  const drawn = list.flatMap((h) => (h.line ?? []).flatMap(decodeLines).map((line) => ({ line, properties: { uid: h.uid, name: h.name } })));
  const waiting = list.filter((h) => !h.line).length;
  const box = el("div", { class: "map tall", role: "region", "aria-label": "Every hike on one map" });
  const picked = el("p", { class: "note", role: "status" }, "Select a line to see which hike it is.");
  show(
    el("h1", {}, "Your map"),
    list.length === 0 ? note("Every hike you've synced, on one map. Hikes appear once your phone has synced.") : null,
    drawn.length > 0 ? [box, picked] : null,
    waiting > 0 ? note(`${f.whole(waiting)} ${waiting === 1 ? "hike isn't" : "hikes aren't"} on the map yet. Hikes with a track are added when your phone next syncs with the latest app.`) : null,
  );
  if (drawn.length === 0) return;
  startMap(box, drawn.map((d) => d.line), [], mine, (m) => {
    m.addSource("hikes", linesOf(drawn));
    // See-through lines, so ground walked more often is darker.
    m.addLayer({ id: "hikes", type: "line", source: "hikes", layout: ROUND, paint: { "line-color": TRACK, "line-width": 4, "line-opacity": 0.6 } });
    m.addLayer({ id: "hikes-hit", type: "line", source: "hikes", paint: { "line-width": 16, "line-opacity": 0 } });
    m.on("mouseenter", "hikes-hit", () => { m.getCanvas().style.cursor = "pointer"; });
    m.on("mouseleave", "hikes-hit", () => { m.getCanvas().style.cursor = ""; });
    m.on("click", "hikes-hit", (e) => {
      const here = [...new Map(e.features.map((x) => [x.properties.uid, x.properties.name]))];
      picked.replaceChildren(...here.slice(0, 8).flatMap(([uid, name], i) => [i > 0 ? " · " : "", el("a", { href: `#/hike/${encodeURIComponent(uid)}` }, name)]));
    });
  });
}

function missing(title, text) {
  show(el("h1", {}, title), note(text), el("p", {}, el("a", { href: "#/" }, "Back to your account")));
}

const PAGES = { "": overview, profile, hikes: hikeList, hike: hikePage, routes: routeList, route: routePage, lists, map: yourMap };
const PART_OF = { hike: "hikes", route: "routes" };

function clear() {
  visit++;
  map?.remove();
  map = null;
  blobs.forEach((u) => URL.revokeObjectURL(u));
  blobs = [];
  view.replaceChildren();
  return visit;
}

async function open() {
  if (!session.signedIn) {
    signedOut();
    return;
  }
  const mine = clear();
  $("signin").hidden = true;
  $("me").hidden = false;
  $("signout-wrap").hidden = false;
  show(note("Loading…"));
  try {
    account ??= await session.rpc("web_account", { tz: Intl.DateTimeFormat().resolvedOptions().timeZone || "UTC" });
    if (mine !== visit) return;
    const [, name = "", uid = ""] = location.hash.match(/^#\/?([^/]*)\/?(.*)$/) ?? [];
    $("tabs").hidden = false;
    for (const a of document.querySelectorAll("#tabs [data-pro]")) a.hidden = !pro();
    for (const a of document.querySelectorAll("#tabs a")) {
      if (a.getAttribute("href") === `#/${PART_OF[name] ?? name}`) a.setAttribute("aria-current", "page");
      else a.removeAttribute("aria-current");
    }
    if (!Object.hasOwn(PAGES, name)) missing("There's nothing here", "That page doesn't exist.");
    else await (pro() || name === "profile" ? PAGES[name] : overview)(mine, /%(?![0-9a-f]{2})/i.test(uid) ? uid : decodeURIComponent(uid));
    if (mine === visit) window.scrollTo(0, 0);
  } catch (e) {
    if (mine !== visit) return;
    if (e instanceof SignedOut) {
      signedOut(AGAIN);
      return;
    }
    show(el("h1", {}, "Couldn't load this"), note(wording(e)), el("p", {}, el("button", { type: "button", class: "btn", onclick: open }, "Try again")));
  }
}

// --- Signing in ------------------------------------------------------------------------------------------------

function signedOut(message = "") {
  clear();
  account = null;
  cache = new Map();
  $("tabs").hidden = true;
  $("me").hidden = true;
  $("signout-wrap").hidden = true;
  $("signin").hidden = false;
  $("status").textContent = message;
}

let email = "";

/** Runs [block] with the form locked; what it answers is the status line. */
async function working(text, block) {
  const controls = [...document.querySelectorAll("#signin button, #signin input")];
  controls.forEach((c) => { c.disabled = true; });
  $("status").textContent = text;
  let after = "";
  try {
    after = (await block()) ?? "";
  } catch (e) {
    after = wording(e);
  }
  controls.forEach((c) => { c.disabled = false; });
  $("status").textContent = after;
  if (!$("verify").hidden) $("code").focus();
}

function firstStep() {
  $("code").value = "";
  $("verify").hidden = true;
  $("ask").hidden = false;
  $("status").textContent = "";
}

$("ask").addEventListener("submit", (e) => {
  e.preventDefault();
  email = $("email").value.trim();
  working("Sending a code…", async () => {
    await session.sendCode(email);
    $("sent-to").textContent = email;
    $("ask").hidden = true;
    $("verify").hidden = false;
  });
});
$("verify").addEventListener("submit", (e) => {
  e.preventDefault();
  working("Checking the code…", async () => {
    if (!(await session.useCode(email, $("code").value.trim(), $("keep").checked))) return "That code didn't work. Check it, or go back and ask for a new one.";
    firstStep();
    enter();
    return "";
  });
});
$("back").addEventListener("click", firstStep);
$("google").addEventListener("click", () => working("Opening Google…", async () => {
  location.assign(await session.googleUrl(`${location.origin}/account`, $("keep").checked));
  return "Opening Google…";
}));
$("signout").addEventListener("click", () => {
  session.signOut();
  history.replaceState(null, "", "/account");
  signedOut("You're signed out here. Your phone stays signed in.");
});

const units = $("units");
let saved = null;
try { saved = localStorage.getItem(UNITS); } catch { /* storage is off */ }
units.value = saved ?? (/-(US|GB|LR|MM)$/i.test(navigator.language) ? "mi" : "km");
f = formats(units.value === "mi");
units.addEventListener("change", () => {
  f = formats(units.value === "mi");
  try { localStorage.setItem(UNITS, units.value); } catch { /* storage is off */ }
  open();
});

/** Signed in: back to the community page that asked for it, or the account. */
function enter() {
  const next = session.next;
  session.next = null;
  if (next) location.replace(next);
  else open();
}

// Back from Google: the code is used once and taken out of the address.
const query = new URLSearchParams(location.search);
let message = "";
if (!query.has("code") && !query.has("error")) session.next = query.get("next");
if (query.has("code") || query.has("error")) {
  history.replaceState(null, "", "/account");
  message = "Signing in with Google didn't finish. Try again.";
  try {
    if (query.has("code")) await session.finishGoogle(query.get("code"));
  } catch (e) {
    message = wording(e);
  }
}
window.addEventListener("hashchange", open);
if (session.signedIn) enter();
else signedOut(message || (session.next === "/admin/guardian" ? "Sign in to review Guardian alerts." : session.next?.startsWith("/plan") ? "Sign in to save routes to your account and sync them to your phone." : session.next?.startsWith("/historical/") ? "Sign in to read this historical journey with your Pro account." : session.next ? "Sign in to post, vote or reply." : ""));
