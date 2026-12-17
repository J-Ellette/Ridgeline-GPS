# ridgelinegps.com

The Ridgeline GPS product site (Session W1): Ridgeline GPS: Outdoors, Pro, the apps coming soon (Offroad, MTB, Guardian, iPhone), and the privacy policy. Since Session W4 it also has **your account on the web** at `/account`. Static files in `public/`, served by a small Cloudflare Worker that also redirects `www.` to the apex.

- `public/index.html`, `public/site.css`: the home page. Colours and lettering come from the app icons in `Icon/`.
- `public/privacy.html`: **built, don't edit.** Made from `docs/privacy-policy.md` by `npm run build`; edit the Markdown and rebuild.
- `public/terms.html`: built the same way from `docs/terms-of-service.md`, but only while it has no "DRAFT, not in effect" notice. Published Dec 14, 2026, after a law student's review the owner accepted. Until then the build leaves it out (and deletes an old copy), so a draft can't go live.
- `public/_headers`: security headers (no inline scripts or styles allowed) and image caching.
- `public/img/`: web sizes of the icons and the social preview image, made from `Icon/`.
- `public/account.html`, `account.css`, `account-js/`: your account (W4). `session.js` signs in with Supabase (an email code, or Google), `data.js` reads what the app synced, `app.js` draws the pages. Only the signed-in member's own rows: row-level security on the server decides. Its timeline follows the app's `HikeTimeline`, so change both together.
  `profile.js` is the one page that changes something (W5A): name, bio and picture (the app's own), the public profile and reply emails.
- `public/community.html`, `community.css`, `community-js/`: the community board, public profiles (W5A) and messages between members (W5B, `messages.js`), at `/community`, `/community/<number>`, `/community/new`, `/community/reports` (ours), `/community/stop` (from an email), `/u/<id>`, `/messages`, `/messages/new?to=<id>` and `/messages/<conversation>`: one page, which `src/worker.js` serves for all of them. Signing in happens on `/account?next=…`. The rules are in the database (`supabase/migrations/20261210000300_community.sql` and `20261211000100_messages.sql`).
- `public/static/`: **built, not in the repo.** MapLibre and the fonts from the app, and the map style from `tools/share-worker`, copied by `npm run build`.
- `src/worker.js`: the `www.` redirect, the account page's own security headers, and `/tiles/`, `/api/map`, `/api/photos/`, `/api/board/photos/` and `/api/members/` handed to the share Worker through the `SHARE` binding. Everything else is a file.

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

### Owner activation

1. From `website`, create a dedicated D1 database with `npx wrangler d1 create ridgeline-guardian`. Enable the commented GUARDIAN_DB binding in `wrangler.toml` with the returned database ID.
2. Apply `npx wrangler d1 execute ridgeline-guardian --remote --file=guardian.sql`. The schema can be applied again without dropping existing rows.
3. Set `npx wrangler secret put GUARDIAN_ADMINS` for the site Worker. Enter comma-separated Supabase Auth user UUIDs for approved reviewers. Never supply a service key. Keep the allowlist out of source control.
4. Follow the owner deployment instructions above. Without the binding the scheduled handler is idle. Without the allowlist all users are denied. Check access with a signed-out browser, a regular account and an authorized account.
5. After two five-minute runs verify Feed checks advances and overlapping reports occur once. Compare source IDs with NWS. Review a report, flag it with a note and resolve it. Confirm the original JSON is unchanged and all decisions remain visible.

The archive uses the NWS alerts endpoint, with a 70-minute initial window and a ten-minute overlap. A delayed run looks back at most 24 hours. Twelve pages per run is the ceiling. An incomplete run leaves the last successful time unchanged and can leave some already archived rows. Check failures, rejected counts, D1 capacity, query usage and archive growth during the pilot. No retention purge is configured. The page refreshes the first results page once a minute when visible outside a detail dialog. There is no push sender here. The page cannot establish delivery to a device.

Run `node --test test/` with a Node version supporting node:sqlite. The Guardian tests use in-memory SQLite, synthetic NWS messages and simulated authentication. They never write to the deployed site.


### X8D push checks

Reapply `guardian.sql` before updating the Worker so the dashboard can query `push_checks`. No credentials are needed to preview. After each successful poll with zero rejected records, the job considers up to 100 unchecked reports issued in the last hour, prioritizing Guardian events. The panel shows 24 hours of grouped checks and per-report decisions. Preview rows are historical. An eligible decision might later be superseded.

For this pilot, the earlier of issue plus 15 minutes, expiry or event end is the deadline. Zone and county topics use the NWS UGC code. Each phone must still confirm the report locally. No subscription data is collected by the website.

Optional staging validation requires a private service binding named `GUARDIAN_FCM_AUTH` returning JSON with a short-lived `access_token` to POST /token, plus the `GUARDIAN_FCM_PROJECT` project ID. This repository does not provision that service. Keep credentials off the public site. Only configure a staging project. Up to ten unexpired, unreplaced report and zone pairs per run can be checked once. HTTP failures are recorded without storing provider responses or tokens. A crashed request may remain marked checking. Validation uses [FCM validate_only](https://firebase.google.com/docs/reference/fcm/rest/v1/projects.messages/send). There is no live send mode, subscriber registration, retry queue or device receipt tracking yet.
