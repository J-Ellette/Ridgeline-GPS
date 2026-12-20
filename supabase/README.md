# Ridgeline GPS backend (Session 22: Live Locator)

A Supabase project holds sign-in, trip plans, live positions and the overdue-alert timer. Emails to trusted
contacts go out through Resend from `alerts@ridgelinegps.com`. The shared page a contact opens is a
Cloudflare Worker at `share.ridgelinegps.com` (see `tools/share-worker`).

What's here:

| Path | What it does |
| --- | --- |
| `migrations/20261206000000_live_locator.sql` | Tables, row-level security, the hiker's functions (check in, extend, cancel, live on/off) and `shared_plan` for the shared page |
| `migrations/20261206000100_alert_timers.sql` | pg_cron: queue overdue alerts and call `send-alerts` every 5 minutes; delete plans 7 days after their return time |
| `functions/send-alerts` | Sends queued emails through Resend |
| `migrations/20261206000200_profiles.sql` | Session 22B: profiles (name, bio, picture), opt-in body stats, the private `avatars` bucket and its per-user folder rules |
| `migrations/20261206000300_trail_names.sql` | Session 22C: hikers' trail name suggestions (own rows only, 20 a day), the private `name-photos` bucket for sign photos |
| `migrations/20261206000400_hazards.sql` | Session 23: hazard reports (public through `hazards_in_area`, never showing who), votes, flags (3 hide a report), 15 a day, the public `hazard-photos` bucket, `storage_trash` for photos of deleted reports, a daily purge |
| `migrations/20261208000100_sync_items.sql` | Session 23E: routes, recordings, places, saved trails and collections kept with the account (own rows only; deletions kept as tombstones; the database stamps `updated_at`) |
| `migrations/20261208000200_water_reports.sql` | Session 23F: water reports (flowing, low, dry) at springs and taps, public through `water_reports_in_area` without who sent them, 30 a day, 3 flags hide one, deleted 60 days after the water was seen |
| `migrations/20261210000100_photo_backups.sql` | Session W3: Pro photo backup (own rows only; `reserve_photo_backup` checks Pro, that the hike is synced and the 10 GB cap), tombstones so a deletion reaches the other phones, photos following their hike's deletion, the queue of files the share Worker removes, and a daily purge a year after Pro ends |
| `migrations/20261209000100_trip_reports.sql` | Session W2: Pro trip report pages (own rows only; `create_trip_report` checks Pro and limits 20 a day, 500 in all), problem flags (3 hide a page, each emailed to support), and the queue of deleted pages whose files the share Worker removes |
| `migrations/20261210000200_web_account.sql` | Session W4: what the website's account page reads (`web_account`, and a short `summary` of each hike and route), the Free sync limit (the first 100 hikes and 100 routes saved; `sync_allowance` tells the app), and a daily purge of what's past it a year after Pro ends |
| `migrations/20261210000300_community.sql` | Session W5A: public profiles (opt-in, chosen totals) and the community board: posts, replies, votes, photos, reports (3 hide one), blocks, the owner's tools, daily limits and the board's emails. All through functions, which never return an account's id or email |
| `migrations/20261211000100_messages.sql` | Session W5B: messages between members: 18 and over (the birth date isn't stored), off until turned on, requests, reading, deleting, reports with a copy of the latest messages, and emails sharing the board's daily room |
| `migrations/20261220000100_security_fixes.sql` | Dec 20 security fixes: a profile picture path must be exactly `<owner id>/avatar.jpg`; trip plans must return in the future, 10 a day and 3 waiting at once per account |
| `tests/` | The W3, W4, W5A and W5B rules run against a real Postgres in memory: `npm install` once, then `npm test` |
| `functions/delete-account` | Deletes the signed-in user's pictures, then the user and everything of theirs; also called by the web page at `share.ridgelinegps.com/delete-account` |
| `functions/member-picture` | Session W5A: a public profile's picture, read from the private `avatars` bucket; asked by the share Worker |
| `functions/_shared/alert_email.mjs` | The email text; tested with `node --test supabase/functions/_shared` |

**Secrets never go in this repo or to Claude.** The service-role key, database password, Google client
secret and Resend API key are set by the owner, in the Supabase dashboard or with `supabase secrets set`.
Only the project URL, the anon (publishable) key and the Google web client ID go into the app; all three are
public by design.

## Owner setup, once

1. **Project.** Done Dec 6: `qnvpwiercwyguxycrchz` (URL and publishable key in `gradle.properties`). Keep the
   database password in your password manager.
2. **Resend.** On the free plan, add the domain `ridgelinegps.com` and the DNS records it gives you (in
   Cloudflare); wait for "Verified". Create an API key with sending access only.
3. **Auth emails through Resend** (first: on the free plan, Supabase lets you edit the email templates only
   once custom SMTP is set; no Pro needed). Authentication → Emails → SMTP Settings: host `smtp.resend.com`,
   port 465, user `resend`, password = the Resend API key, sender `sign-in@ridgelinegps.com`, name
   `Ridgeline GPS`. This also lifts the built-in mailer's limit of a few emails an hour.
4. **Email sign-in.** Authentication → Sign In / Providers → Email: on, "Confirm email" on. Authentication →
   Emails: in both the "Confirm signup" and "Magic Link" templates, show the 6-digit code `{{ .Token }}`, e.g.
   "Your Ridgeline GPS sign-in code is {{ .Token }}. It works for 10 minutes." (the app asks for the code
   instead of opening a link). Set the OTP length to 6 and expiry to 600 seconds.
5. **Google sign-in.** In Google Cloud Console (APIs & Services → Credentials), create OAuth clients:
   - Web application (its client ID is what the app sends; no redirect URIs needed for the app)
   - Android, package `com.jamesellette.trailmaster.debug`, debug SHA-1
     `85:87:14:73:42:1D:49:B9:DD:4B:9E:C5:B2:BC:B8:77:30:2F:EA:1E` (add the release package and Play signing
     SHA-1 before release)

   In Supabase, Authentication → Sign In / Providers → Google: on; Client IDs = the web client ID (and the
   Android one, comma-separated); Client Secret = the web client's secret; "Skip nonce check" off.
6. **Link the CLI and push the schema** (from the repo root):

   ```sh
   npx supabase login
   npx supabase link --project-ref qnvpwiercwyguxycrchz
   npx supabase db push --remote   # this CLI aims at a local (Docker) database without --remote
   ```

7. **The timer's address.** In the SQL editor, once:

   ```sql
   select vault.create_secret('https://qnvpwiercwyguxycrchz.supabase.co', 'ridgeline_project_url');
   ```

8. **Functions and their secret.**

   ```sh
   npx supabase secrets set RESEND_API_KEY=<key>
   npx supabase functions deploy send-alerts --no-verify-jwt --use-api
   npx supabase functions deploy delete-account --no-verify-jwt --use-api
   ```

9. **Pro for testers.** Live tracking needs Pro on the server too. Until Play Billing (Session 27), grant it by
   hand in the SQL editor:

   ```sql
   insert into public.entitlements (user_id, pro_until)
   select id, now() + interval '1 year' from auth.users where email = '<tester email>'
   on conflict (user_id) do update set pro_until = excluded.pro_until, updated_at = now();
   ```

## Session 22B update (profile)

From the repo root, once (owner's approval):

```sh
npx supabase db push --remote
npx supabase functions deploy delete-account --no-verify-jwt --use-api
```

The first adds the profile tables and the `avatars` bucket; the second redeploys account deletion so it removes the
picture first (Supabase won't delete a user who still owns storage objects). Lifetime Pro for a tester is
`pro_until = 'infinity'` in step 9's SQL.

## Session 22C update (trail name suggestions)

From the repo root, once (owner's approval):

```sh
npx supabase db push --remote
npx supabase functions deploy delete-account --no-verify-jwt --use-api
```

The first adds `trail_name_suggestions` and the `name-photos` bucket; the second redeploys account deletion so
it also removes sign photos.

### Reviewing trail name suggestions (owner)

**1. Get the service key.** Supabase dashboard (supabase.com/dashboard) → the Ridgeline GPS project →
Project Settings (gear, bottom left) → API Keys. Copy the secret key (`sb_secret_…`, under "Secret keys":
Reveal), or on the Legacy API keys tab the `service_role` key. If the new secret key gives an error, use the
legacy one.

This key reads and changes everything and skips row-level security: never paste it into a chat, a file in
the repo or the app. If it leaks, make a new one on the same page; the old one stops working.

**2. Set it for this PowerShell window only** (it's gone when the window closes), from the repo root:

```powershell
$env:SUPABASE_SERVICE_ROLE_KEY = "paste-the-key-here"
```

**3. Pull the waiting suggestions into a sheet:**

```powershell
python tools/mapbuild/names/suggestions.py pull name-suggestions.csv
```

Each row: the suggested name, the trail's current name, where the hiker saw it, their link and note, a
link to the sign photo (works for 7 days), `same_from` (how many different hikers sent the same name for
that trail), the OpenStreetMap editor link and the trail ID. No emails or account IDs.

**4. Decide.** Open `name-suggestions.csv` and type `accept` or `decline` in the `decision` column. Leave it
blank to decide later (it stays waiting and comes back next pull). Fix a name's spelling in `name` before
accepting. Accept at most one name per trail. Check against the sign photo, the link, or the park's own
map or website; never Google Maps or AllTrails. Two or more hikers sending the same name is a good sign.

**5. Apply:**

```powershell
python tools/mapbuild/names/suggestions.py apply name-suggestions.csv
```

Accepted names go into `tools/mapbuild/official_names.csv` (source `hiker`, approved by hand); every decided
row is marked on the server, and the hiker's trail page shows "accepted" or "we couldn't confirm it".

Accepted names reach phones with the next trail build and publish.

## Session 23 update (hazard reports)

From the repo root, once (owner's approval):

```sh
npx supabase db push --remote
npx supabase functions deploy delete-account --no-verify-jwt --use-api
npx supabase functions deploy send-alerts --no-verify-jwt --use-api
```

The first adds the hazard tables, functions, the `hazard-photos` bucket and the daily purge; the second makes
account deletion remove hazard photos; the third makes the 5-minute job also remove photos of deleted reports.

**Looking at flagged reports** (SQL editor in the dashboard). Three flags hide a report at once; to see what
was flagged and why:

```sql
select h.id, h.type, h.note, h.photo_path, h.flags, h.hidden, h.reported_at,
       array_agg(f.reason) as reasons
from public.hazards h join public.hazard_flags f on f.hazard_id = h.id
group by h.id order by h.flags desc, h.reported_at desc;
```

A photo is at `https://<project>.supabase.co/storage/v1/object/public/hazard-photos/<photo_path>`. To put a
wrongly hidden report back: `update public.hazards set hidden = false where id = '<id>';`. To remove one for
good: `delete from public.hazards where id = '<id>';` (its photo is removed within 5 minutes).

## Session 23E update (sync and the deletion web page)

From the repo root, once (owner's approval):

```sh
npx supabase db push --remote
npx supabase functions deploy delete-account --no-verify-jwt --use-api
cd tools/share-worker && npx wrangler deploy
```

The first adds `sync_items`, which the app's "Sync with my account" switch (Settings → Backup and sync) reads
and writes; until it's pushed, syncing shows an error and nothing else is affected. The second lets the
deletion web page call `delete-account` from a browser (CORS) and mentions the synced things it removes. The
third serves the page at `https://share.ridgelinegps.com/delete-account`; that's the URL to give in the Play
Console's data deletion question.

The page signs in with an email code and never creates an account, so **Auth → Providers → Email** must stay
on (it is: the app uses it). The email template must show the code (`{{ .Token }}`), as it does for the app.

To see how much someone has synced (SQL editor): `select kind, count(*), sum(octet_length(payload::text))
from public.sync_items where user_id = '<id>' group by kind;`

## Session 23F update (water reports, park alerts, share links)

From the repo root, once (owner's approval):

```sh
npx supabase db push --remote
npx supabase functions deploy delete-account --no-verify-jwt --use-api
cd tools/share-worker
npx wrangler secret put NPS_API_KEY   # paste the free key from developer.nps.gov when asked
npx wrangler deploy
```

The first adds `water_reports`; until it's pushed, water sections say there are no reports and sending one
waits on the phone. The second only updates the function's comment. The Worker gets the shared trail and
route pages (`/t/<id>`, `/r`), `/.well-known/assetlinks.json` for App Links, and `/api/nps/alerts`. Without
`NPS_API_KEY` park alerts answer "not set up" and trail pages simply leave them out.

**App Links:** `wrangler.toml`'s `APP_LINKS` lists the debug build's key. Before release add the release
package with the **Play app signing** SHA-256 (Play Console → Test and release → App integrity), as
`com.jamesellette.trailmaster=<SHA-256>`, and deploy again. Android checks the file when the app is installed;
reinstall to recheck.

**Flagged water reports** (SQL editor): `select * from public.water_reports where flags > 0 order by flags desc;`
To put one back: `update public.water_reports set hidden = false where id = '<id>';`

## Session W2 update (trip report pages)

Pro hikers can share a trip report as a page with photos at `share.ridgelinegps.com/h/<id>`. The share Worker
stores the report and photos in a new R2 bucket; `trip_reports` in the database says whose each is and whether
it's hidden. Free links (`/h#…`) store nothing and need none of this.

1. **The bucket.** Cloudflare dashboard → R2 → Create bucket `ridgeline-reports` (private: no public access, no
   custom domain). The Worker reads and writes it through its binding.
2. **The Worker's key.** Make a long random value on your own computer (for example
   `node -e "console.log(require('crypto').randomBytes(32).toString('base64url'))"`) and put the same value in
   two places. Don't paste it anywhere else:
   - the SQL editor: `select vault.create_secret('<value>', 'ridgeline_reports_worker_key');`
   - the Worker: in `tools/share-worker`, `npx wrangler secret put REPORTS_KEY`
3. **Schema and functions:**

   ```sh
   npx supabase db push --remote          # adds migrations/20261209000100_trip_reports.sql
   npx supabase functions deploy send-alerts --no-verify-jwt --use-api   # now also emails support about flagged pages
   ```

   Problem reports go to support@ridgelinegps.com; `npx supabase secrets set SUPPORT_EMAIL=<address>` sends them
   elsewhere.
4. **The Worker:** in `tools/share-worker`, `npm run assets` and `npx wrangler deploy`. It adds `/h`, the upload
   and flag endpoints, the `REPORTS` binding and an hourly cron that deletes the files of deleted reports.

Pages need Pro on the server (`entitlements.pro_until`, step 9 above), as live tracking does.

**Looking after pages** (SQL editor):
- Flagged: `select r.id, r.title, r.flags, r.hidden, r.created_at from public.trip_reports r where r.flags > 0 order by r.flags desc;`
  Each page is at `https://share.ridgelinegps.com/h/<id>`; a hidden one answers "not here" until it's shown again.
- Show one again: `update public.trip_reports set hidden = false where id = '<id>';`
- Take one down: `delete from public.trip_reports where id = '<id>';` (its files go within the hour).
- Files still to delete: `select * from public.trip_report_purges;` (empty within an hour or so).

## Session W3 update (photo backup)

Pro members can keep their hike photos with their account (Settings → Backup and sync → Photo backup). The
share Worker stores the original files in another private R2 bucket; `photo_backups` lists them. The Worker key
from W2 is used again, so there's no new secret.

1. **The bucket.** Cloudflare dashboard → R2 → Create bucket `ridgeline-photos` (private: no public access, no
   custom domain), or in `tools/share-worker`: `npx wrangler r2 bucket create ridgeline-photos`.
2. **Schema:** `npx supabase db push --remote` (adds `migrations/20261210000100_photo_backups.sql`, including a
   daily pg_cron job, `ridgeline-purge-lapsed-photos`).
3. **The Worker:** in `tools/share-worker`, `npx wrangler deploy`. It adds `PUT`/`GET /api/photos/<id>`, the
   `PHOTOS` binding, and the hourly cron now deletes deleted photos' files too.

Photo backup needs Pro on the server (`entitlements.pro_until`), and sync on in the app.

**Looking after it** (SQL editor):
- Who uses how much: `select user_id, count(*), pg_size_pretty(sum(bytes)) from public.photo_backups group by user_id order by sum(bytes) desc;`
- Files still to delete: `select count(*) from public.photo_backup_purges;` (empty within an hour or so).
- The cap is `public.photo_backup_cap()` (10 GB); change it there.

## Session W4 update (your account on the web)

ridgelinegps.com/account signs in with the app's accounts and shows what the phone has synced. Do these in order:
the app and the page both call functions the migration adds.

1. **Schema:** `npx supabase db push --remote` (adds `migrations/20261210000200_web_account.sql`, including a daily
   pg_cron job, `ridgeline-purge-lapsed-sync`).
2. **Where Google may send people back:** Supabase dashboard → Authentication → URL Configuration → Redirect URLs →
   add `https://ridgelinegps.com/account`.
3. **Google:** Google Cloud console → APIs & Services → Credentials → the *Web application* client → Authorized
   redirect URIs → add `https://qnvpwiercwyguxycrchz.supabase.co/auth/v1/callback`. Its client ID and secret must be
   in Supabase (Authentication → Sign In / Providers → Google); the website needs the secret, which the app doesn't,
   and uses the first Client ID in the list, so the web one goes first.
4. **The share Worker:** in `tools/share-worker`, `npx wrangler deploy`. This also fixes maps on the share pages that
   drew nothing once a tile had been cached.
5. **The website:** in `website`, `npm run build` and `npx wrangler deploy`.
6. **The app:** install the new build, then Settings → Backup and sync → Sync now. Hikes are sent once more with what
   the web page needs (places passed, the forecast, a simple line for Your map).

The Free limit is `public.sync_free_limit()` (100 of each); change it there.

## Session W5A update (public profiles and the community board)

ridgelinegps.com/community, and public profiles at ridgelinegps.com/u/<id>. No new keys or buckets: photos go in the
`ridgeline-reports` bucket under `board/`, with the Worker key from W2. In this order, from the repo root:

1. **Schema:** `npx supabase db push --remote` (adds `migrations/20261210000300_community.sql`, including a daily
   pg_cron job, `ridgeline-purge-community`).
2. **You as staff** (SQL editor), so what you post shows as "Ridgeline GPS" and you see the tools. Put the address of
   the account you sign in with in place of you@example.com; it can't have a public profile while it's staff:

   ```sql
   insert into public.community_members (user_id, staff)
   select id, true from auth.users where email = 'you@example.com'
   on conflict (user_id) do update set staff = true;
   ```

3. **Functions:**

   ```sh
   npx supabase functions deploy member-picture --no-verify-jwt --use-api
   npx supabase functions deploy send-alerts --no-verify-jwt --use-api
   npx supabase functions deploy delete-account --no-verify-jwt --use-api
   ```

4. **The share Worker:** in `tools/share-worker`, `npx wrangler deploy`.
5. **The website:** in `website`, `npm run build` and `npx wrangler deploy`.
6. **The app:** install the new build: Settings → Help → Send feedback.

**Looking after the board:** signed in as staff, each post and reply has "Manage" (hide, lock, merge, status, ban), and
ridgelinegps.com/community/reports lists what's been reported and who is banned. "Show it again" settles the reports so
far: the same people can't hide it again.

**Emails** go out with the overdue alerts, after them: new posts and reports to support@ridgelinegps.com (or
`SUPPORT_EMAIL`), at most one email an hour, and replies to members who asked. All of Resend's emails share one daily
allowance (100 on its free plan), including sign-in codes and overdue alerts, so members' reply emails stop at 40 a day;
change that in `public.community_daily_emails()`.

## Session W5B update (messages between members)

ridgelinegps.com/messages. No new keys, buckets or jobs. In this order, from the repo root:

1. **Schema:** `npx supabase db push --remote` (adds `migrations/20261211000100_messages.sql`).
2. **Functions:**

   ```sh
   npx supabase functions deploy send-alerts --no-verify-jwt --use-api
   npx supabase functions deploy delete-account --no-verify-jwt --use-api
   ```

3. **The share Worker** (the deletion page's wording): in `tools/share-worker`, `npx wrangler deploy`.
4. **The website** (with the new privacy policy): in `website`, `npm run build` and `npx wrangler deploy`.
5. **Try it with two accounts that aren't staff:** turn messages on in both, with an email for one; write from a post's
   "Message" button; accept; then report and block. Leave a message unread for 10 minutes to see the email.
6. **The app:** install the new build: Settings → Account → Messages.

**What staff can do:** nobody can open members' conversations on the site. A report about a conversation shows at
ridgelinegps.com/community/reports with "Read reported messages": a copy of the latest 30, deleted 90 days after you
dismiss it or ban the member. A ban stops messages too. The staff account can write to members first, as
"Ridgeline GPS"; they can answer but can't start a conversation with it, so support stays at support@ridgelinegps.com.

**Limits a day:** 10 requests to new people, 300 messages. **Emails** go to members who asked, for messages unseen after
5 minutes, at most one an hour and three a day each, and share the 40 a day with replies.

## Checking it works

- Cron runs: `select * from cron.job_run_details order by start_time desc limit 10;`
- Calls to `send-alerts`: `select * from net._http_response order by created desc limit 10;`
- Emails waiting or failed: `select id, kind, attempts, last_error, sent_at from public.outbox order by id desc limit 20;`

## Changing the schema

Add a new file under `migrations/` (never edit one that's been pushed), then `npx supabase db push --remote`.
Deploying functions or pushing migrations to the live project needs the owner's approval.
