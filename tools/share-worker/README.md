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

The same pattern serves Recreation.gov campgrounds and permit offices near a trail start (`/api/ridb/facilities?lat=&lon=`,
`src/ridb.js`), cached a day per 0.05° cell. Its key is `npx wrangler secret put RIDB_API_KEY`.

Session W2 adds trip report pages (`src/reports.js`, `public/static/report.js`, `public/static/report-data.js`).
`/h` is a free report, all in the link after "#" (deflated JSON), so nothing is stored. `/h/<id>` is a Pro report:
the app sends `POST /api/reports` (multipart: the report JSON and up to 10 JPEGs) with the hiker's Supabase token;
`create_trip_report` checks Pro as that hiker, the Worker strips any EXIF again and writes `reports/<id>/` in the
`ridgeline-reports` bucket (`REPORTS` binding). Every read asks `trip_report_visible` first, so a deleted or
hidden page stops at once; an hourly cron deletes the files of deleted reports. `POST /api/report/<id>/flag`
reports a problem: the database gets a hash of the address made with the `REPORTS_KEY` secret, never the address.
Setup: `supabase/README.md`, "Session W2 update".

Session W3 adds photo backup (`src/photos.js`, Pro). `PUT /api/photos/<uuid>?hike=&taken=&lat=&lon=&placed=` takes
one original photo file (JPEG, PNG, WebP or HEIC, up to 40 MB) with the member's Supabase token;
`reserve_photo_backup` checks Pro, that the hike is synced and the 10 GB cap as that member, the Worker writes
`<user id>/<uuid>` in the `ridgeline-photos` bucket (`PHOTOS` binding) and `photo_backup_stored` makes it visible.
`GET /api/photos/<uuid>` sends it back only to its owner (`photo_backup_file`). The hourly cron deletes the files of
deleted photos too. Setup: `supabase/README.md`, "Session W3 update".

Session W5A adds the community board's pictures (`src/board.js`), asked for by ridgelinegps.com. A member sends
`PUT /api/board/photos/<uuid>` (a JPEG, 3 MB at most; its metadata is removed) with their own token and then names it in
their post; it's kept as `board/<uuid>.jpg` in the `REPORTS` bucket and served only while its post shows
(`community_photo_visible`). `GET /api/members/<id>/picture` is a public profile's picture, through the `member-picture`
Edge Function, so the account's id never appears. The hourly cron deletes the files of deleted ones. Setup:
`supabase/README.md`, "Session W5A update".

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
