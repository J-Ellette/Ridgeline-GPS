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
| `functions/delete-account` | Deletes the signed-in user's pictures, then the user and everything of theirs |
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

## Checking it works

- Cron runs: `select * from cron.job_run_details order by start_time desc limit 10;`
- Calls to `send-alerts`: `select * from net._http_response order by created desc limit 10;`
- Emails waiting or failed: `select id, kind, attempts, last_error, sent_at from public.outbox order by id desc limit 20;`

## Changing the schema

Add a new file under `migrations/` (never edit one that's been pushed), then `npx supabase db push --remote`.
Deploying functions or pushing migrations to the live project needs the owner's approval.
