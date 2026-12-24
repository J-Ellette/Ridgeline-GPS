# ridgelinegps.com

The Ridgeline GPS product site (Session W1): Ridgeline GPS: Outdoors, Pro, the apps coming soon (Offroad, MTB, Guardian, iPhone), and the privacy policy. Since Session W4 it also has **your account on the web** at `/account`. Static files in `public/`, served by a small Cloudflare Worker that also redirects `www.` to the apex.

- `public/index.html`, `public/site.css`: the home page. Colours and lettering come from the app icons in `Icon/`.
- `public/map.html`, `public/explore.js`, `public/explore.css`, `public/map-data.js`: the public `/map` workspace and the homepage's live preview. Both use the same Outdoors archive and Trails style as the account; the public map does not use Supabase or require sign-in. The map supports shareable coordinates, starting points, optional browser location and layer toggles. Trail discovery searches the published Android trail files by state or near the map center, then shows trail stats and geometry.
- `public/plan.html`, `public/planner.js`, `public/planner.css`, `public/planner-data.js`, `public/planner-sync.js`, `public/planner-elevation.js`, `public/planner-time.js`: the public `/plan` manual route planner (Session X5). It uses the Outdoors map and hillshade, adds/drags/removes waypoints, supports undo/redo, and imports/exports GPX routes, tracks or waypoints (up to 1,000 points). Drafts stay in the current browser's local storage. Signed-in members can save and reopen manual routes through the existing `sync_items` account table; Android's optional sync brings them to the phone. Simple straight phone routes can be edited; complex routed or staged phone routes open as manual copies, preserving their geometry when it fits, without overwriting the original. The browser connects waypoints directly and samples elevation from the same Mapterhorn terrain tiles as Android; gain/loss use Android's 3 m threshold and are included when saved. Moving time uses the same hiking paces and 100 m grade window as Android; missing terrain uses a clearly labeled flat-ground estimate. Trail snapping remains a future BRouter feature (see the build sheet); the Android planner already supports it.
- `src/trails.js`: public `/api/trails` reads the same R2 `trails/manifest.json` and gzipped state files as Android; the website's `MAPS` binding is the existing `ridgeline-maps` bucket. State indexes are bounded to two in memory and refreshed after 15 minutes; individual trail details are bounded to 30. No additional service or schema is needed.
- `public/trail.html`, `public/trail.js`, `src/trail-page.js`: public `/trails/<STATE>/<id>-<slug>` trail profiles. The Worker renders title, description, facts and canonical links before sending HTML, and the browser draws the published trail geometry. The map search supports difficulty, route type, maximum distance and maximum gain; unknown data is not treated as matching a filter.
- `public/guides.html`, `public/guide.html`, `public/guides.js`, `public/guides.css`, `src/guides.js`: `/guides` lists the 54 published long-distance routes and historical journeys; `/guides/long-trails/<id>-<slug>` provides route maps, sections, resupply towns and GPX; `/historical` and `/historical/<id>` provide the public-domain journeys. The Worker reads the Android trail manifest's `long_distance` file and `journeys/v2/manifest.json` from `MAPS`. Only the nine Android v1 journey IDs with explicit `pro: false` are Free; all other or unmarked journeys require Supabase `is_pro` for full maps, stops and walk-today downloads. Pro previews have no download link. No new service or schema is needed.
- `public/map-layers.js`, `src/terrain.js`: public map hillshade and hiker places. Hillshade uses Mapterhorn Terrarium tiles (USGS 3DEP in the US) through the same-origin `/api/terrain/` proxy; the source is only requested when enabled. Hiker places come from the existing Outdoors PMTiles `poi` layer and can be filtered by water, camps, access, views and services. The trail profile also shows hillshade.
- `public/guardian.html`, `public/guardian.js`, `public/guardian.css`, `public/hazards-data.js`, `src/hazards.js`: the public `/guardian` hazard dashboard, separate from `/admin/guardian`. It reads NWS active alerts and NIFC WFIGS wildfire incident locations through same-origin `/api/hazards`, with independent source failures and a three-minute cache. The planner can hand off its local draft via `/guardian?route=local`; the browser samples at most eight coarse areas and labels incomplete checks. No route is uploaded or stored; no notifications are sent. NWS alerts without a polygon are area advisories, and wildfire points are not perimeters.
- `public/privacy.html`: **built, don't edit.** Made from `docs/privacy-policy.md` by `npm run build`; edit the Markdown and rebuild.
- `public/terms.html`: built the same way from `docs/terms-of-service.md`, but only while it has no "DRAFT, not in effect" notice. Published Dec 14, 2026, after a law student's review the owner accepted. Until then the build leaves it out (and deletes an old copy), so a draft can't go live.
- `public/_headers`: security headers (no inline scripts or styles allowed) and image caching.
- `public/img/`: web sizes of the icons and the social preview image, made from `Icon/`.
- `public/account.html`, `account.css`, `account-js/`: your account (W4). `session.js` signs in with Supabase (an email code, or Google), `data.js` reads what the app synced, `app.js` draws the pages. Only the signed-in member's own rows: row-level security on the server decides. Its timeline follows the app's `HikeTimeline`, so change both together.
  `profile.js` is the one page that changes something (W5A): name, bio and picture (the app's own), the public profile and reply emails.
- `public/community.html`, `community.css`, `community-js/`: the community board, public profiles (W5A) and messages between members (W5B, `messages.js`), at `/community`, `/community/<number>`, `/community/new`, `/community/reports` (ours), `/community/stop` (from an email), `/u/<id>`, `/messages`, `/messages/new?to=<id>` and `/messages/<conversation>`: one page, which `src/worker.js` serves for all of them. Signing in happens on `/account?next=…`. The rules are in the database (`supabase/migrations/20261210000300_community.sql` and `20261211000100_messages.sql`).
- `public/static/`: **built, not in the repo.** MapLibre and the fonts from the app, and the map style from `tools/share-worker`, copied by `npm run build`.
- `src/worker.js`: the `www.` redirect, the account page's own security headers, and `/tiles/`, `/api/map`, `/api/photos/`, `/api/board/photos/` and `/api/members/` handed to the share Worker through the `SHARE` binding. Everything else is a file.
- The homepage and public map have their own security policy for MapLibre and its worker. Only `/map` allows browser geolocation, requested by the visitor's button. The homepage preview is not interactive.

## Check it

```sh
npm run build   # privacy.html from docs/privacy-policy.md, and public/static for the account page's map
npm test        # the Worker, the policy conversion, signing in, reading synced data, the community board and messages
```

To look at it locally, serve `public/` (for example `python -m http.server --directory public`) and open http://localhost:8000. `npx wrangler dev` runs it as it runs on Cloudflare, headers and redirect included.

## Deploy (owner)

Deploying publishes to the public domain, so it's done by the owner:

```sh
cd website
npm run build
npx wrangler deploy
```

The account page needs the share Worker deployed first (its map tiles and photos) and the sign-in settings in `supabase/README.md` ("Session W4 update").

`wrangler.toml` attaches ridgelinegps.com and www.ridgelinegps.com to the Worker as custom domains (the zone is on the same Cloudflare account as share. and maps.). If the apex already has a DNS record or another route, Cloudflare asks to replace it.

## Domains

ridgelinegps.com and www.ridgelinegps.com are both Worker custom domains. If www doesn't answer, open the Worker in the Cloudflare dashboard (Workers & Pages → ridgeline-site → Settings → Domains & Routes) and add `www.ridgelinegps.com` as a custom domain; Cloudflare makes its DNS record and certificate.

## Before it goes live

- The Pro list follows `docs/pro-free-features.md`; prices aren't shown until launch.
- The terms of service are published (`docs/terms-of-service.md`, effective Dec 14, 2026) and linked from the footers; the points still to settle are in `docs/terms-review-notes.md`.
- "Coming soon to Google Play" becomes the Play badge and link once the listing is public.


## Guardian administration · X8B and X8C

Open `/admin/guardian` or use Guardian alerts in the staff community links. The HTML contains no report data. Every archive and review request verifies the current Supabase user and checks their UUID against the Worker allowlist. Community moderation alone does not grant access. Review notes are append-only and show the reviewer UUID. Keep personal information out of notes.

### Review tools and migration

Apply `guardian.sql` to the intended D1 database before deploying the updated report detail endpoint. Its additive trigger counts attempts to insert an existing source ID, including overlaps between polls. The counter starts at migration and never overwrites the original message. A repeat does not indicate a second notification.

Use **Practice reviews** to exercise the three synthetic scenarios. Practice decisions live in tab memory and never enter the review API. The area comparison overlays the archived source polygon and one current NWS zone at a time. A matching code denotes a coarse push preview. Zone boundaries can change over time and an unavailable geometry cannot establish coverage. The Android section reconstructs English text in the browser time zone. Actual receipt and display remain unknown.

### Production monitoring

Cloudflare runs the ridgeline-site Worker every minute on UTC clock boundaries (the hosted minimum). The production GUARDIAN_DB binding points to ridgeline-guardian. No local process, open browser, manual import or first-run command is needed. The first successful scheduled run starts the archive. Normal deployments reuse this database. Apply future additive schema changes from the website directory with `npx wrangler d1 execute ridgeline-guardian --remote --file=guardian.sql` before publishing code that requires them. The admin panel reports agency-to-archive latency and the latest attempt separately from handset delivery.

**Guardian administration is enabled for the verified owner account.** The production Worker stores the allowlist in GUARDIAN_ADMINS. The page shell is public. Report and review data require server authorization. Monitoring continues while access is disabled. The Android app still checks local sources independently.

An optional read-only operator check from the website directory shows the last three automatic attempts without exposing any report text.

```sh
npx wrangler d1 execute ridgeline-guardian --remote --command="SELECT datetime(at/1000,'unixepoch') AS utc,success,scanned,added,rejected,problem FROM polls ORDER BY at DESC LIMIT 3"
```

A successful run can add zero records when all messages overlap a prior run. Investigate repeated failures, rejected records or a gap of more than 15 minutes. The next automatic attempt uses the last successful checkpoint.

### Administrator changes

After the owner approves specific reviewers, set `npx wrangler secret put GUARDIAN_ADMINS` for the site Worker. Enter the complete comma-separated list of approved Supabase Auth user UUIDs, including any existing administrators who should retain access. Never supply a service key. Keep the allowlist out of source control. Check access with a signed-out browser, a regular account and an authorized account. Compare source IDs with NWS. Flag and resolve a report and verify both decisions survive subsequent polls without modifying the original JSON.

The archive uses the NWS alerts endpoint, with a 70-minute initial window and a ten-minute overlap. A delayed run looks back at most 24 hours. Twelve pages per run is the ceiling. An incomplete run leaves the last successful time unchanged and can leave some already archived rows. Check failures, rejected counts, D1 capacity, query usage and archive growth during the pilot. No retention purge is configured. The page refreshes the first results page once a minute when visible outside a detail dialog. There is no push sender here. The page cannot establish delivery to a device.

Run `node --test test/` with a Node version supporting node:sqlite. The Guardian tests use in-memory SQLite, synthetic NWS messages and simulated authentication. They never write to the deployed site.


### X8D push checks

Reapply `guardian.sql` before updating the Worker so the dashboard can query `push_checks`. No credentials are needed to preview. After each successful poll with zero rejected records, the job considers up to 100 unchecked reports issued in the last hour, prioritizing Guardian events. The panel shows 24 hours of grouped checks and per-report decisions. Preview rows are historical. An eligible decision might later be superseded.

For this pilot, the earlier of issue plus 15 minutes, expiry or event end is the deadline. Zone and county topics use the NWS UGC code. Each phone must still confirm the report locally. No subscription data is collected by the website.

Optional staging validation uses the private `GUARDIAN_FCM_AUTH` binding to `ridgeline-guardian-fcm-auth`; it returns JSON with a short-lived `access_token` to POST /token. Set `GUARDIAN_FCM_PROJECT` to a dedicated staging project ID; an empty value disables it. The [private token Worker](../tools/guardian-fcm-auth/README.md) holds the service-account JSON as a Cloudflare secret, never on the public site. Only configure a staging project. Up to ten unexpired, unreplaced report and zone pairs per run can be checked once. HTTP failures are recorded without storing provider responses or tokens. A crashed request may remain marked checking. Validation uses [FCM validate_only](https://firebase.google.com/docs/reference/fcm/rest/v1/projects.messages/send). There is no live send mode, subscriber registration, retry queue or device receipt tracking yet.


### Local scheduled Worker check

Use the isolated config from the website folder. These commands use local D1, read public NWS data and omit Firebase and administrator bindings. Do not use the local config for deployment.

```sh
npx wrangler d1 execute guardian-local --local --config wrangler.guardian-local.toml --persist-to .wrangler/x8b/state --file=guardian.sql
npx wrangler dev --local --ip 127.0.0.1 --port 8796 --config wrangler.guardian-local.toml --persist-to .wrangler/x8b/state --test-scheduled
```

In a second terminal run the scheduled request twice. An overlapping fetch can legitimately add newer source IDs. The archive must retain only one row per ID.

```sh
curl "http://127.0.0.1:8796/cdn-cgi/handler/scheduled?cron=*/5+*+*+*+*"
npx wrangler d1 execute guardian-local --local --config wrangler.guardian-local.toml --persist-to .wrangler/x8b/state --command="SELECT * FROM polls ORDER BY at DESC LIMIT 2; SELECT count(*),count(DISTINCT id) FROM reports"
```

Check that /admin/guardian loads and /api/guardian returns HTTP 401 without a session. Stop the local server after testing.
