# Google Play: Data safety and declarations

Answers for the Play Console forms, kept next to the [privacy policy](privacy-policy.md). Update both together.
Last updated: Dec 4, 2026 (Session 19B: Strava, Bluetooth straps, step counting).

## Data safety

**Does the app collect or share user data?** Yes: crash reports go to Sentry (collected, not shared). Hikes leave the phone only when the user connects Strava (Session 19B): sent from the phone straight to Strava at the user's request.

| Data type | Collected | Shared | Purpose | Notes |
| --- | --- | --- | --- | --- |
| App info and performance: crash logs, diagnostics | Yes | No | App functionality (analytics: crash and performance) | Sentry; no IP address stored |
| Device or other IDs | Yes | No | Analytics | Sentry's random installation ID |
| Location (precise) | Yes (optional) | No | App functionality | Only a hike's GPS track, sent to Strava when the user has connected it |
| Health and fitness: fitness info | Yes (optional) | No | App functionality | Only heart rate and cadence in a hike sent to Strava. Health Connect data stays on the device |
| Personal info, financial info, messages, photos, contacts, files | No | No | — | |

"Collected" in Play's sense means sent off the device. Location and fitness data are processed on the device, except a hike the user sends to Strava. That transfer is started by the user (they connect Strava and are told every finished hike goes there), which Play exempts from "shared"; it's declared as optional collection. Recheck against Play's definitions when filling in the form.

- **Bluetooth (Session 19B):** BLUETOOTH_SCAN with neverForLocation, BLUETOOTH_CONNECT; used only for heart-rate straps. No location is derived from scans.
- **Physical activity (Session 19B):** ACTIVITY_RECOGNITION, asked from the Physical panel, for the step counter while recording.
- **The sign-in service (auth.ridgelinegps.com):** passes Strava's one-time code and tokens through; stores and logs nothing. Tokens are credentials, not a Play data type, but they're encrypted in transit (HTTPS).

- **Encrypted in transit:** yes (HTTPS to Sentry, Strava and the sign-in service).
- **Users can request deletion:** there's no account; uninstalling removes everything on the device. Sentry reports expire after the plan's retention period.

## Strava (before release)

- Strava's API Agreement and Policy (effective June 1, 2026): uploads are free (no charging for Strava features, 5.8); data from Strava is shown only to the user it belongs to (2.3, 6.1); everything from Strava is deleted when the user disconnects (7.4: within 30 days; we do it at once).
- Replace the orange "Connect with Strava" text button with Strava's own button artwork, and add the "Compatible with Strava" mark where Strava is named, from developers.strava.com/guidelines.
- A new Strava API app allows 1 athlete (the owner); upgrade to 10 in the API settings, then apply through Strava's Developer Program form for more. The form wants screenshots of every screen showing Strava data and the Connect button.

## Health apps declaration (Health Connect)

Fill in **App content → Health apps** and the Health Connect permissions declaration:

| Permission | Feature | Justification |
| --- | --- | --- |
| WRITE_EXERCISE | Hikes in Health Connect | Each recorded hike is written as a hiking workout |
| WRITE_DISTANCE, WRITE_ELEVATION_GAINED, WRITE_TOTAL_CALORIES_BURNED | Hikes in Health Connect | The hike's distance, climb and estimated calories |
| WRITE_EXERCISE_ROUTE | Route sharing (separate opt-in) | The hike's GPS track, only if the user switches route sharing on |
| READ_HEART_RATE, READ_STEPS | Heart rate and steps on a hike | Shown with the hike; read while the app is in use |
| READ_EXERCISE, READ_EXERCISE_ROUTES | Bring in workouts | Walks, hikes and runs other apps saved, imported as recordings when the user syncs |

Not requested: READ_HEALTH_DATA_IN_BACKGROUND, READ_HEALTH_DATA_HISTORY.

- **Category:** fitness and wellness (activity tracking).
- **Disclosure before asking:** the Connected apps consent dialog, then Health Connect's own permission screen, with our rationale screen (HealthPermissionsActivity) linked from it.
- **Not a medical device:** stated in the rationale screen and the privacy policy.
