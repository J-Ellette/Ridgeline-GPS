/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */

// Copies the app's bundled MapLibre (BSD-3-Clause) and Noto Sans glyphs (OFL) into public/static, so the
// page uses exactly what the app ships and loads nothing from other sites. Run before `wrangler deploy`.

import { cpSync, existsSync, mkdirSync, rmSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";

const here = dirname(fileURLToPath(import.meta.url));
const appAssets = join(here, "..", "..", "..", "feature", "map", "src", "main", "assets");
const out = join(here, "..", "public", "static");

for (const folder of ["maplibre-gl", "glyphs"]) {
  const from = join(appAssets, folder);
  if (!existsSync(from)) throw new Error(`Missing ${from}`);
  rmSync(join(out, folder), { recursive: true, force: true });
  mkdirSync(out, { recursive: true });
  cpSync(from, join(out, folder), { recursive: true });
  console.log(`Copied ${folder}`);
}
