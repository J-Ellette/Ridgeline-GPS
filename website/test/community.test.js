import { test } from "node:test";
import assert from "node:assert/strict";
import worker from "../src/worker.js";
import { ACCOUNT_CSP } from "../src/policy.js";
import { address, choices, merge, pieces, place, when } from "../public/community-js/text.js";
import { Offline, Refused, safeNext, Session, SignedOut } from "../public/account-js/session.js";
import { wording } from "../public/account-js/words.js";

const ID = "0123456789ab";
const UID = "0b1f0c52-7d0f-4f0f-9c55-0a7c3a3b9d11";
const site = (path, init) => worker.fetch(new Request(`https://ridgelinegps.com${path}`, init), {
  ASSETS: { fetch: async (r) => new Response(`file ${new URL(r.url).pathname}`) },
  SHARE: { fetch: async (r) => new Response(`share ${r.method} ${new URL(r.url).pathname}`) },
});

test("every address of the board is its one page, and only posts may be listed by search engines", async () => {
  for (const [path, listed] of [["/community", true], ["/community?kind=bug", true], ["/community/12", true], ["/community/new", false], ["/community/stop?t=x", false], [`/u/${ID}`, false],
    ["/messages", false], [`/messages/${UID}`, false], [`/messages/new?to=${ID}`, false]]) {
    const r = await site(path);
    assert.equal(await r.text(), "file /community", path);
    assert.equal(r.headers.get("content-security-policy"), ACCOUNT_CSP);
    assert.equal(r.headers.get("referrer-policy"), "no-referrer");
    assert.equal(r.headers.get("x-robots-tag"), listed ? null : "noindex", path);
  }
  for (const path of ["/community/zzz", "/community/1/2", "/u/ABC", "/community-js/app.js", "/messages/zzz", "/messagesx"]) {
    const r = await site(path);
    assert.equal(await r.text(), `file ${path}`);
    assert.equal(r.headers.get("content-security-policy"), null);
  }
});

test("the board's pictures come from the share Worker, and only its photos can be sent", async () => {
  assert.equal(await (await site(`/api/members/${ID}/picture`)).text(), `share GET /api/members/${ID}/picture`);
  assert.equal(await (await site(`/api/board/photos/${UID}`)).text(), `share GET /api/board/photos/${UID}`);
  assert.equal(await (await site(`/api/board/photos/${UID}`, { method: "PUT", body: "x" })).text(), `share PUT /api/board/photos/${UID}`);
  assert.equal((await site(`/api/photos/${UID}`, { method: "PUT", body: "x" })).status, 404);
  assert.equal((await site(`/api/members/${ID}/picture`, { method: "PUT", body: "x" })).status, 404);
  assert.equal((await site(`/api/board/photos/${UID}`, { method: "DELETE" })).status, 404);
});

test("signing in goes back only to the community's own pages", () => {
  for (const ok of ["/community", "/community/new?kind=bug&version=Outdoors%201.0", `/u/${ID}`, "/messages", `/messages/${UID}`, `/messages/new?to=${ID}`]) assert.equal(safeNext(ok), ok);
  for (const bad of ["https://evil.example", "//evil.example", "/community//evil.example", "/community/..//evil", "/communityx", "/community\\evil", "/account", "javascript:alert(1)", "/community?x#y", "", null, undefined]) {
    assert.equal(safeNext(bad), null, String(bad));
  }
});

test("addresses in what members write become links, without the sentence around them", () => {
  const links = (text) => pieces(text).filter((p) => p.href).map((p) => p.href);
  assert.deepEqual(pieces("See https://a.example/x."), [{ text: "See " }, { text: "https://a.example/x", href: "https://a.example/x" }, { text: "." }]);
  assert.deepEqual(links("(https://a.example/x). https://b.example/y_(z)!"), ["https://a.example/x", "https://b.example/y_(z)"]);
  assert.deepEqual(links("javascript:alert(1) www.a.example http://"), []);
  for (const text of ["", "a https:// b", "(https://a.example/x). end", "no links\nhere"]) assert.equal(pieces(text).map((p) => p.text).join(""), text);
});

test("the list's choices go in its address and back; anything else is ignored", () => {
  const want = { kind: "bug", status: "planned", sort: "votes", search: "50% & more", mine: true };
  assert.deepEqual(choices(new URL(address(want), "https://x").search), want);
  assert.equal(address(choices("?kind=constructor&status=x&sort=y")), "/community");
});

test("addresses name their page", () => {
  assert.deepEqual(place("/community/12"), ["post", 12]);
  assert.deepEqual(place(`/u/${ID}/`), ["member", ID]);
  assert.deepEqual(place("/community/"), ["list", null]);
  assert.deepEqual(place("/community/reports"), ["reports", null]);
  assert.deepEqual(place("/u/nobody"), ["missing", null]);
  assert.deepEqual(place("/messages/"), ["inbox", null]);
  assert.deepEqual(place("/messages/new"), ["write", null]);
  assert.deepEqual(place(`/messages/${UID}`), ["conversation", UID]);
  assert.deepEqual(place("/messages/1"), ["missing", null]);
});

test("what's new in a conversation goes in, and what was deleted comes out", () => {
  const m = (...ids) => ids.map((id) => ({ id }));
  assert.deepEqual(merge(m(1, 2, 3, 4), { messages: m(3, 5), more: true }), m(1, 2, 3, 5));
  assert.deepEqual(merge(m(1, 2), { messages: m(2, 3), more: false }), m(2, 3));
  assert.deepEqual(merge(m(1), { messages: [], more: false }), []);
});

test("times read naturally", () => {
  const now = Date.UTC(2026, 11, 10, 12);
  const ago = (minutes) => when(new Date(now - minutes * 60000).toISOString(), now, "en-US");
  assert.deepEqual([0, 5, 60, 119, 180].map(ago), ["just now", "5 min ago", "1 hour ago", "1 hour ago", "3 hours ago"]);
  assert.match(ago(3 * 1440), /Dec 7, 2026/);
});

const store = () => {
  const m = new Map();
  return { getItem: (k) => m.get(k) ?? null, setItem: (k, v) => m.set(k, v), removeItem: (k) => m.delete(k) };
};
const token = `h.${Buffer.from(JSON.stringify({ sub: UID, name: "é?>" })).toString("base64url")}.s`;
function member(answer, signedIn = true) {
  const tab = store();
  if (signedIn) tab.setItem("ridgeline-session", JSON.stringify({ access: token, refresh: "r", expires: 9e9 }));
  const calls = [];
  const session = new Session({ url: "https://sb.example", key: "pub", tab, computer: store(), now: () => 1000,
    fetch: async (url, init) => { calls.push([init.method, url, init.headers, init.body]); return answer(url, init); } });
  return { session, calls };
}

test("the server's reason reaches the member in words", async () => {
  const { session } = member(() => new Response(JSON.stringify({ code: "PT429", message: "limit" }), { status: 429 }));
  const e = await session.rpc("community_create", {}).catch((x) => x);
  assert.equal(e.word, "limit");
  assert.match(wording(e), /all for today/);
  assert.match(wording(new Refused(429)), /Too many tries/);
  assert.match(wording(new Refused(400, "constructor")), /our side/);
  assert.match(wording(new Offline()), /connection/);
});

test("the board reads as anyone when signed out, or when the sign-in has ended", async () => {
  const out = member(() => new Response("{}"), false);
  await out.session.open("community_list", {});
  assert.equal(out.calls[0][2].Authorization, undefined);
  const ended = member((url, init) => (init.headers.Authorization || url.includes("/auth/") ? new Response("{}", { status: 401 }) : new Response('{"posts":[]}')));
  assert.deepEqual(await ended.session.open("community_list", {}), { posts: [] });
  assert.equal(ended.session.signedIn, false);
  await assert.rejects(ended.session.rpc("community_me", {}), SignedOut);
});

test("a function that answers nothing is fine", async () => {
  const { session } = member(() => new Response(null, { status: 204 }));
  assert.equal(await session.rpc("community_block", {}), null);
});

test("the picture is saved where the app keeps it", async () => {
  const { session, calls } = member(() => new Response(null, { status: 200 }));
  await session.savePicture("jpeg");
  assert.deepEqual(calls.map((c) => c.slice(0, 2)), [["POST", `https://sb.example/storage/v1/object/avatars/${UID}/avatar.jpg`], ["POST", "https://sb.example/rest/v1/profiles"]]);
  assert.equal(calls[0][2]["x-upsert"], "true");
  assert.equal(JSON.parse(calls[1][3]).avatar_path, `${UID}/avatar.jpg`);
  calls.length = 0;
  await session.savePicture(null);
  assert.deepEqual(calls.map((c) => c[0]), ["POST", "DELETE"]);
  assert.equal(JSON.parse(calls[0][3]).avatar_path, null);
});
