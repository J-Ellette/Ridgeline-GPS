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
