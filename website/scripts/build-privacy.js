// Builds public/privacy.html from docs/privacy-policy.md, and public/terms.html from docs/terms-of-service.md once it's
// no longer a draft, so each has one source (Session W1).
// The policy uses headings, paragraphs, lists (two levels), bold, italics and links; that's all this handles.
import { readFileSync, rmSync, writeFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";

const here = dirname(fileURLToPath(import.meta.url));

export function escapeHtml(s) {
  return s.replace(/&/g, "&amp;").replace(/</g, "&lt;").replace(/>/g, "&gt;").replace(/"/g, "&quot;");
}

/** Bold, italics and links within a line. */
export function inline(text) {
  let s = escapeHtml(text);
  s = s.replace(/\[([^\]]+)\]\(([^)\s]+)\)/g, (_, label, href) => {
    const safe = /^(https?:|mailto:|\/|#)/.test(href) ? href : "#";
    return `<a href="${safe}">${label}</a>`;
  });
  s = s.replace(/\*\*([^*]+)\*\*/g, "<strong>$1</strong>");
  s = s.replace(/(^|[\s(])_([^_]+)_(?=[\s).,;:]|$)/g, "$1<em>$2</em>");
  s = s.replace(/(^|[\s(])\*([^*]+)\*(?=[\s).,;:]|$)/g, "$1<em>$2</em>");
  return s;
}

/** The policy's Markdown as HTML: the first heading is the page title, returned separately. */
export function toHtml(markdown) {
  const out = [];
  let title = null;
  let para = [];
  const lists = []; // open list depths
  const flushPara = () => {
    // A line that starts with a bold label ("**Contact:** …") starts a new line, as the policy's header expects.
    if (para.length) out.push(`<p>${para.map(inline).reduce((a, l, i) => (i === 0 ? l : a + (l.startsWith("<strong>") ? "<br>" : " ") + l), "")}</p>`);
    para = [];
  };
  const closeLists = (depth = 0) => {
    while (lists.length > depth) {
      out.push("</li></ul>");
      lists.pop();
    }
  };
  for (const raw of markdown.replace(/\r\n/g, "\n").split("\n")) {
    const line = raw.replace(/\s+$/, "");
    const heading = /^(#{1,3})\s+(.*)$/.exec(line);
    const item = /^(\s*)[-*]\s+(.*)$/.exec(line);
    if (heading) {
      flushPara();
      closeLists();
      const level = heading[1].length;
      if (level === 1 && title === null) title = heading[2];
      else out.push(`<h${level}>${inline(heading[2])}</h${level}>`);
    } else if (item) {
      flushPara();
      const depth = Math.floor(item[1].length / 2) + 1;
      if (depth > lists.length) {
        while (lists.length < depth) {
          out.push("<ul><li>");
          lists.push(depth);
        }
      } else {
        closeLists(depth);
        out.push("</li><li>");
      }
      out.push(inline(item[2]));
    } else if (line === "") {
      flushPara();
      closeLists();
    } else if (lists.length) {
      out.push(" " + inline(line.trim()));
    } else {
      para.push(line.trim());
    }
  }
  flushPara();
  closeLists();
  return { title: title ?? "Privacy Policy", body: out.join("\n").replace(/<ul><li>\n/g, "<ul><li>") };
}

export function page({ title, body }) {
  return `<!DOCTYPE html>
<html lang="en">
<head>
  <meta charset="utf-8">
  <meta name="viewport" content="width=device-width, initial-scale=1">
  <title>${escapeHtml(title)} · Ridgeline GPS</title>
  <meta name="description" content="${escapeHtml(title)} for the Ridgeline GPS apps and ridgelinegps.com.">
  <link rel="icon" type="image/png" href="/img/favicon-64.png">
  <link rel="stylesheet" href="/site.css">
</head>
<body>
  <header class="top">
    <div class="wrap top-row">
      <a class="brand" href="/" aria-label="Ridgeline GPS home">
        <svg class="brand-mark" viewBox="0 0 48 28" aria-hidden="true"><path d="M2 26 L17 6 L23 14 L30 4 L46 26 L36 26 L30 17 L25 24 L17 13 L10 26 Z"/><circle cx="38" cy="7" r="5"/></svg>
        <span>Ridgeline <b>GPS</b></span>
      </a>
    </div>
  </header>
  <main id="main" class="section">
    <article class="wrap doc">
      <h1 class="doc-title">${inline(title)}</h1>
${body}
    </article>
  </main>
  <footer class="foot">
    <div class="wrap foot-row">
      <p>© 2026 Ridgeline GPS</p>
      <p><a href="/">Home</a> · <a href="https://share.ridgelinegps.com/delete-account">Delete your account</a></p>
    </div>
  </footer>
</body>
</html>
`;
}

/** The terms are published only once their draft notice is gone (after a lawyer's review). */
export const DRAFT_MARK = "DRAFT, not in effect";

if (process.argv[1] && fileURLToPath(import.meta.url) === process.argv[1]) {
  const docs = join(here, "..", "..", "docs");
  const pub = join(here, "..", "public");
  writeFileSync(join(pub, "privacy.html"), page(toHtml(readFileSync(join(docs, "privacy-policy.md"), "utf8"))));
  console.log("public/privacy.html written");
  const terms = readFileSync(join(docs, "terms-of-service.md"), "utf8");
  if (terms.includes(DRAFT_MARK)) {
    rmSync(join(pub, "terms.html"), { force: true });
    console.log("terms-of-service.md is still a draft: terms.html not published");
  } else {
    writeFileSync(join(pub, "terms.html"), page(toHtml(terms)));
    console.log("public/terms.html written");
  }
}
