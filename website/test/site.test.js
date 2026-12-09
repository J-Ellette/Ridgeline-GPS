import { test } from "node:test";
import assert from "node:assert/strict";
import worker from "../src/worker.js";
import { inline, toHtml } from "../scripts/build-privacy.js";

const assets = { fetch: async (req) => new Response(`asset ${new URL(req.url).pathname}`) };

test("www redirects to the apex, keeping the path and query", async () => {
  const res = await worker.fetch(new Request("https://www.ridgelinegps.com/privacy.html?x=1"), { ASSETS: assets });
  assert.equal(res.status, 301);
  assert.equal(res.headers.get("location"), "https://ridgelinegps.com/privacy.html?x=1");
});

test("the apex is served from the files", async () => {
  const res = await worker.fetch(new Request("https://ridgelinegps.com/"), { ASSETS: assets });
  assert.equal(await res.text(), "asset /");
});

test("inline formatting escapes HTML and keeps only safe links", () => {
  assert.equal(inline("**Bold** and _soon_ <b>"), "<strong>Bold</strong> and <em>soon</em> &lt;b&gt;");
  assert.equal(inline("[ok](https://a.example/x)"), '<a href="https://a.example/x">ok</a>');
  assert.equal(inline("[bad](javascript:alert(1))"), '<a href="#">bad</a>)');
});

test("the policy's headings, paragraphs and nested lists convert", () => {
  const { title, body } = toHtml("# Policy\n\nIntro\nline two.\n\n## Part\n\n- one\n  - inner\n- two\n\nAfter.");
  assert.equal(title, "Policy");
  assert.match(body, /<p>Intro line two\.<\/p>/);
  assert.match(body, /<h2>Part<\/h2>/);
  assert.match(body, /<ul><li>one\n<ul><li>inner\n<\/li><\/ul>\n<\/li><li>\ntwo\n<\/li><\/ul>/);
  assert.match(body, /<p>After\.<\/p>/);
});

test("lines that start with a bold label stay on their own lines", () => {
  const { body } = toHtml("# T\n\n**Effective date:** soon\n**Contact:** later");
  assert.match(body, /<p><strong>Effective date:<\/strong> soon<br><strong>Contact:<\/strong> later<\/p>/);
});