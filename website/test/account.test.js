import { test } from "node:test";
import assert from "node:assert/strict";
import { gzipSync } from "node:zlib";
import { readFile } from "node:fs/promises";
import worker from "../src/worker.js";
import { ACCOUNT_CSP, MAP_CSP } from "../src/policy.js";
import { collectionItems, decodeLines, decodeTrack, formats, timeline, trackLines, trailName } from "../public/account-js/data.js";
import { Offline, Refused, Session, SignedOut } from "../public/account-js/session.js";

const site = (path, env = {}, init = {}) => worker.fetch(new Request(`https://ridgelinegps.com${path}`, init), {
  ASSETS: { fetch: async () => new Response("file", { headers: { "Content-Security-Policy": "default-src 'self'", "X-Content-Type-Options": "nosniff" } }) },
  SHARE: { fetch: async (r) => new Response(`share ${new URL(r.url).pathname} ${r.headers.get("authorization")}`) },
  ...env,
});

test("the account page alone may reach the account server, and isn't cached or named in a Referer", async () => {
  const page = await site("/account?code=x");
  assert.equal(page.headers.get("content-security-policy"), ACCOUNT_CSP);
  assert.equal(page.headers.get("referrer-policy"), "no-referrer");
  assert.equal(page.headers.get("x-content-type-options"), "nosniff");
  assert.equal((await site("/")).headers.get("content-security-policy"), MAP_CSP);
});

test("account navigation includes Guardian and sign-out sits in the footer between terms and deletion", async () => {
  const html = await readFile(new URL("../public/account.html", import.meta.url), "utf8");
  assert.match(html, /<a href="\/guardian">Guardian<\/a>/);
  assert.doesNotMatch(html.split("</header>")[0], /id="signout"/);
  assert.match(html, /href="\/terms.html">Terms of service<\/a> · <span id="signout-wrap" hidden><button id="signout"[^>]*>Sign out<\/button> · <\/span><a href="https:\/\/share\.ridgelinegps\.com\/delete-account">Delete your account<\/a>/);
  const app = await readFile(new URL("../public/account-js/app.js", import.meta.url), "utf8");
  assert.match(app, /\$\("signout-wrap"\)\.hidden = false/);
  assert.match(app, /\$\("signout-wrap"\)\.hidden = true/);
});

test("public navigation consistently names the account link Account", async () => {
  for (const name of ["index", "map", "trail", "guardian", "guides", "guide", "community"]) {
    const html = await readFile(new URL(`../public/${name}.html`, import.meta.url), "utf8");
    assert.match(html, /href="\/account">Account<\/a>/, name);
    assert.doesNotMatch(html, /href="\/account">Sign in<\/a>/, name);
  }
  const planner = await readFile(new URL("../public/plan.html", import.meta.url), "utf8");
  assert.match(planner, /id="planner-account" href="\/account\?next=\/plan">Account<\/a>/);
});

test("only map tiles and photos go to the share Worker, and only to read", async () => {
  const uid = "0b1f0c52-7d0f-4f0f-9c55-0a7c3a3b9d11";
  assert.equal(await (await site(`/api/photos/${uid}`, {}, { headers: { Authorization: "Bearer t" } })).text(), `share /api/photos/${uid} Bearer t`);
  assert.match(await (await site("/tiles/outdoors/7/20/44.mvt")).text(), /^share/);
  assert.match(await (await site("/api/map")).text(), /^share/);
  assert.equal((await site(`/api/photos/${uid}`, {}, { method: "PUT", body: "x" })).status, 404);
  assert.equal(await (await site("/api/reports/x")).text(), "file");
});

// Written by the app's PolylineCodec rules.
const encode = (values) => values.map((n) => {
  let v = n < 0 ? -n * 2 - 1 : n * 2;
  let s = "";
  for (; v >= 32; v = Math.floor(v / 32)) s += String.fromCharCode((32 + (v % 32)) + 63);
  return s + String.fromCharCode(v + 63);
}).join("");

test("lines decode: parts, heights, the far side of the world, and nonsense", () => {
  const plain = encode([38500000, -120200000, 2200000, -750000]);
  const high = `!${encode([-41000000, 179999999, 12345, 10, -5, -20])}`;
  assert.deepEqual(decodeLines(`${plain} ${high}`), [[[-120.2, 38.5], [-120.95, 40.7]], [[179.999999, -41], [179.999994, -40.99999]]]);
  assert.deepEqual(decodeLines(""), []);
  assert.deepEqual(decodeLines("\u0001\u0002"), []);
  assert.deepEqual(decodeLines(null), []);
});

const pack = (o) => gzipSync(JSON.stringify(o)).toString("base64");
const T0 = Date.UTC(2026, 5, 1, 15, 0);

test("a track unpacks, and a pause far from where it resumed is a gap", async () => {
  const track = await decodeTrack(pack({ start: T0, t: [0, 60000, 600000, 660000], lat: [40, 40.001, 40.01, 40.011], lon: [-105, -105, -105, -105], ele: [2000, 2100, 2050, null], seg: [0, 0, 1, 1] }));
  assert.equal(track.length, 4);
  assert.deepEqual(track[3], { time: T0 + 660000, lat: 40.011, lon: -105, ele: null, segment: 1 });
  const { lines, gaps } = trackLines(track);
  assert.equal(lines.length, 2);
  assert.deepEqual(gaps, [[[-105, 40.001], [-105, 40.01]]]);

  const f = formats(true, "en-US");
  const photos = [{ taken_at: new Date(T0 + 30000).toISOString(), lat: 40, lon: -105 }, { taken_at: new Date(T0 - 999999).toISOString(), lat: null, lon: null }];
  const hike = { ascent: 100, markers: [{ time: T0 + 630000, lat: 40.01, lon: -105, label: "Nice rock" }], story: { weather: { time: T0, celsius: 10, summary: "Sunny" }, places: [{ time: T0 + 61000, lat: 40.001, lon: -105, name: "Cold Spring", category: "SPRING", summit: false }] } };
  assert.deepEqual(timeline(hike, track, photos, f).map((m) => m.text), [
    "Started", "Photo (not on the track)", "Forecast at the start: 50°F, Sunny", "Photo", "High point, 6,890 ft", "Track gap: 0.6 mi (9 min)", "Water: Cold Spring", "Nice rock", "Back",
  ]);
  hike.story.places[0] = { ...hike.story.places[0], name: "Bear Peak", category: "PEAK", summit: true };
  const words = timeline(hike, track, [], f).map((m) => m.text);
  assert.ok(words.includes("Summit: Bear Peak"));
  assert.ok(!words.some((w) => w.startsWith("High point")));
  assert.deepEqual(timeline({ markers: [] }, [], [], f), []);
});

test("numbers read as in the app", () => {
  const mi = formats(true, "en-US");
  const km = formats(false, "en-US");
  assert.equal(mi.distance(100), "328 ft");
  assert.equal(mi.distance(0), "0.0 mi");
  assert.equal(mi.distance(16093.44), "10.0 mi");
  assert.equal(km.distance(1234), "1.2 km");
  assert.equal(mi.duration(30), "< 1 min");
  assert.equal(mi.duration(3900), "1 h 05 min");
});

test("collections name what they hold and leave out what's gone", () => {
  const items = [{ kind: "TRAIL", uid: "t" }, { kind: "ROUTE", uid: "gone" }];
  assert.deepEqual(collectionItems({ items }, new Map([["trail/t", "Royal Arch"]])), [{ kind: "trail", uid: "t", name: "Royal Arch" }]);
  assert.equal(trailName({}), "Unnamed trail");
});

// --- Signing in

const store = () => {
  const m = new Map();
  return { getItem: (k) => m.get(k) ?? null, setItem: (k, v) => m.set(k, v), removeItem: (k) => m.delete(k) };
};
const reply = (n, extra = {}) => ({ access_token: `a${n}`, refresh_token: `r${n}`, expires_in: 3600, user: { id: "u", email: "me@x.example" }, ...extra });

function signIn(answer) {
  const calls = [];
  const s = new Session({
    url: "https://db.example", key: "pk", tab: store(), computer: store(), now: () => 1000,
    fetch: async (url, init = {}) => {
      calls.push({ path: url.replace("https://db.example", ""), headers: init.headers, body: init.body && JSON.parse(init.body) });
      const [status, body] = await answer(calls.at(-1), calls.length);
      return new Response(JSON.stringify(body ?? {}), { status });
    },
  });
  return { s, calls };
}

test("a code signs in, for this tab or this computer, without saying who has an account", async () => {
  const { s, calls } = signIn((c) => (c.path === "/auth/v1/otp" ? [400, { code: "otp_disabled" }] : c.body.token === "123456" ? [200, reply(1)] : [403]));
  await s.sendCode("no@x.example"); // an unknown address: no error
  assert.equal(calls[0].body.create_user, false);
  assert.equal(await s.useCode("me@x.example", "000000", false), false);
  assert.equal(s.signedIn, false);
  assert.equal(await s.useCode("me@x.example", "123456", false), true);
  assert.equal(s.email, "me@x.example");
  assert.ok(s.tab.getItem("ridgeline-session") && !s.computer.getItem("ridgeline-session"));
  await s.useCode("me@x.example", "123456", true);
  assert.ok(!s.tab.getItem("ridgeline-session") && s.computer.getItem("ridgeline-session"));
  await s.signOut();
  assert.equal(calls.at(-1).path, "/auth/v1/logout?scope=local");
  assert.equal(s.signedIn, false);
  await assert.rejects(s.token(), SignedOut);
});

test("Google: the code works once, and only in the tab that asked", async () => {
  const { s, calls } = signIn(() => [200, reply(1)]);
  assert.equal(await s.finishGoogle("stolen"), false);
  assert.equal(calls.length, 0);
  const url = new URL(await s.googleUrl("https://ridgelinegps.com/account", true));
  assert.equal(url.searchParams.get("provider"), "google");
  assert.match(url.searchParams.get("code_challenge"), /^[\w-]{43}$/);
  assert.equal(await s.finishGoogle("c"), true);
  const hash = await crypto.subtle.digest("SHA-256", new TextEncoder().encode(calls[0].body.code_verifier));
  assert.equal(Buffer.from(hash).toString("base64url"), url.searchParams.get("code_challenge"));
  assert.ok(s.computer.getItem("ridgeline-session"));
  assert.equal(await s.finishGoogle("c"), false);
});

test("an expiring session renews once for many requests, and a dead one signs out", async () => {
  let refresh = [200, reply(2)];
  const { s, calls } = signIn((c) => (c.path.includes("verify") ? [200, reply(1, { expires_in: 30 })] : c.path.includes("refresh_token") ? refresh : [200, []]));
  await s.useCode("me@x.example", "123456", true);
  await Promise.all([s.rows("a?x=1"), s.rows("b?x=1"), s.rpc("c", {})]);
  assert.equal(calls.filter((c) => c.path.includes("refresh_token")).length, 1);
  assert.ok(calls.filter((c) => c.path.startsWith("/rest")).every((c) => c.headers.Authorization === "Bearer a2" && c.headers.apikey === "pk"));

  refresh = [400, {}];
  const dead = signIn((c) => (c.path.includes("verify") ? [200, reply(1, { expires_in: 30 })] : [400]));
  await dead.s.useCode("me@x.example", "123456", true);
  await assert.rejects(dead.s.rows("a?x=1"), SignedOut);
  assert.equal(dead.s.signedIn, false);
});

test("a server fault or no connection keeps the session, and the key stays off other addresses", async () => {
  let down = null;
  const { s, calls } = signIn((c) => {
    if (c.path.includes("verify")) return [200, reply(1)];
    if (down === "net") throw new TypeError("offline");
    return [down ?? 200, []];
  });
  await s.useCode("me@x.example", "123456", false);
  down = 503;
  await assert.rejects(s.rows("a?x=1"), Refused);
  down = "net";
  await assert.rejects(s.rows("a?x=1"), Offline);
  assert.equal(s.signedIn, true);
  down = null;
  await s.request("/api/photos/x");
  assert.equal(calls.at(-1).headers.apikey, undefined);
});

test("long lists are read a page at a time", async () => {
  const { s } = signIn((c) => (c.path.includes("verify") ? [200, reply(1)] : [200, c.path.includes("offset=0") ? [1, 2] : c.path.includes("offset=2") ? [3] : []]));
  await s.useCode("me@x.example", "123456", false);
  assert.deepEqual(await s.rows("a?x=1", 2), [1, 2, 3]);
});
