// The account page's map (Session W4): the app's bundled MapLibre and fonts, and the share pages' map style, copied
// into public/static so every Ridgeline map is the same and nothing loads from other sites. Run by `npm run build`.
import { cpSync, mkdirSync, rmSync } from "node:fs";
import { basename, dirname, join } from "node:path";
import { fileURLToPath } from "node:url";

const root = join(dirname(fileURLToPath(import.meta.url)), "..", "..");
const out = join(root, "website", "public", "static");
const app = join(root, "feature", "map", "src", "main", "assets");

rmSync(out, { recursive: true, force: true });
mkdirSync(out, { recursive: true });
for (const from of [join(app, "maplibre-gl"), join(app, "glyphs"), join(root, "tools", "share-worker", "public", "static", "map-style.js")]) {
  cpSync(from, join(out, basename(from)), { recursive: true });
}
console.log("public/static written (map, fonts, style)");
