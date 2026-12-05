# Ridgeline GPS sign-in service

A Cloudflare Worker at `https://auth.ridgelinegps.com` (Session 19B). Strava's sign-in ends with a step that
needs the app's **client secret**. Anyone can pull a secret out of an app, so the app never has it: this
Worker holds it and does only that step.

| Endpoint | What it does |
| --- | --- |
| `GET /strava/callback` | Strava sends the browser here after the user says yes or no. It hands the one-time code and the app's state value straight back to the app (`ridgelinegps://strava-auth?...`). |
| `POST /strava/token` (`code`) | Swaps the one-time code for tokens. |
| `POST /strava/refresh` (`refresh_token`) | Gets a fresh access token (they last six hours). |
| `POST /strava/revoke` (`token`) | Ends the app's access when the user disconnects. |

It stores nothing and logs no tokens or codes. It returns only the tokens, expiry and scope, not the
athlete's profile. Bad input is turned away before Strava is called.

## Tests

```sh
node --test tools/auth-worker/test
```

Strava is faked, so nothing leaves the machine. You need Node 18 or later.

## Setting it up (owner only; deploying needs approval)

1. **Create the Strava API app.** Sign in to your own Strava account and go to
   <https://www.strava.com/settings/api>. Creating an app needs a Strava subscription.
   - **Application name:** "Ridgeline GPS". It must not contain "Strava".
   - **Category:** "Other" or "Training".
   - **Website:** `https://ridgelinegps.com`.
   - **Authorization Callback Domain:** `auth.ridgelinegps.com`.
   - Upload an icon. Note the **Client ID**; the **Client Secret** goes only into step 3.
2. **Put the client ID in the Worker and the app.** The client ID is public.
   - In this folder's `wrangler.toml`, set `STRAVA_CLIENT_ID = "<id>"`.
   - In `%USERPROFILE%\.gradle\gradle.properties`, add `RIDGELINE_STRAVA_CLIENT_ID=<id>`. Strava is offered
     only in builds that have it.
3. **Set the secret yourself.** Run this from this folder:
   ```sh
   npx wrangler secret put STRAVA_CLIENT_SECRET
   ```
   Paste it at the prompt. It never goes in the repository or a chat.
4. **Deploy.** Run `npx wrangler deploy` from this folder. That creates the `auth.ridgelinegps.com` custom
   domain on the same Cloudflare account as `maps.ridgelinegps.com`.
5. **Check it.** `https://auth.ridgelinegps.com/` should say "Ridgeline GPS sign-in service."

A new Strava app lets one athlete (you) connect. Upgrade it to 10 athletes in the API settings. Beyond
10, apply through Strava's Developer Program form before release; see `docs/play-data-safety.md`.

## Testing the app against a local fake

A debug build can point at a fake of Strava and this service on your computer. Debug builds allow plain
HTTP to `localhost` only.

```sh
./gradlew :app:assembleDebug -PRIDGELINE_STRAVA_CLIENT_ID=12345 \
  -PRIDGELINE_AUTH_BASE_URL=http://localhost:8787/auth \
  -PRIDGELINE_STRAVA_API_BASE=http://localhost:8787/api
adb reverse tcp:8787 tcp:8787
```
