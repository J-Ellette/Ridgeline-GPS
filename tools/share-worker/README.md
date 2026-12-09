# Ridgeline GPS shared trip plans (share.ridgelinegps.com)

A Cloudflare Worker (Session 22). A hiker's trusted contact opens `https://share.ridgelinegps.com/p/<token>`
from the app's share message or the overdue email and sees:

- the plan's status (out, past the return time, overdue alert sent, back)
- the return time, trailhead and the hiker's instructions
- the planned route, and the live track with the last position (Pro)
- a GPX download for a rescuer's GPS

The page refreshes every minute.

It also serves `https://share.ridgelinegps.com/delete-account` (Session 23E): account deletion for someone
without the app, as Google Play asks. The page signs in with an email code through Supabase Auth and calls
the `delete-account` function from the browser; the Worker only serves the page (`src/deletion.js`,
`public/static/delete-account.*`).

Session 23F adds shared trails and routes (`/t/<trail id>`, `/r`: everything shown rides in the link's `#` part,
so nothing reaches or stays on the server; `src/line.js`, `public/static/line.js`), the App Links file
`/.well-known/assetlinks.json` (from the `APP_LINKS` variable), and National Park Service alerts for a point
(`/api/nps/alerts?lat=&lon=`, `src/nps.js`), cached so the NPS key's 1,000 requests an hour are plenty. The key
is a Worker secret: `npx wrangler secret put NPS_API_KEY`.

The map is the Outdoors map, read a byte range at a time from the `ridgeline-maps` R2 bucket by
`src/pmtiles.js`. The page uses the app's own MapLibre and Noto Sans fonts, so it loads nothing from other
sites. Plan data comes from Supabase's `shared_plan` function using the project's publishable key. That
function never returns the contact's email address and returns nothing once a plan is cancelled or 7 days
past its return time.

The link token is the only secret, so:

- request logs are off
- every response sends `Referrer-Policy: no-referrer`
- pages are `noindex` and never cached
- tokens are checked against a fixed pattern before anything is read

## Test

```sh
npm test
```

## Deploy (owner's approval needed)

1. `npm run assets` copies MapLibre and the fonts from `feature/map/src/main/assets` into `public/static`.
2. `npx wrangler deploy` creates the `share.ridgelinegps.com` custom domain on the same Cloudflare account
   as `maps.ridgelinegps.com` and binds the `ridgeline-maps` bucket.
3. Check it: `https://share.ridgelinegps.com/` should say "Ridgeline GPS shared trip plans."
   `https://share.ridgelinegps.com/api/map` should name the current Outdoors archive.
