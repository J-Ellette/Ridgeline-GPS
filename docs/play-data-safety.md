# Google Play: Data safety and declarations

Answers for the Play Console forms, kept next to the [privacy policy](privacy-policy.md). Update both together.
Last updated: Dec 4, 2026 (Session 19A).

## Data safety

**Does the app collect or share user data?** Yes: crash reports go to Sentry (collected, not shared). Nothing else leaves the phone.

| Data type | Collected | Shared | Purpose | Notes |
| --- | --- | --- | --- | --- |
| App info and performance: crash logs, diagnostics | Yes | No | App functionality (analytics: crash and performance) | Sentry; no IP address stored |
| Device or other IDs | Yes | No | Analytics | Sentry's random installation ID |
| Location (approximate, precise) | No | No | — | Used on the device only; never transmitted |
| Health and fitness (health info, fitness info) | No | No | — | Health Connect data stays on the device |
| Personal info, financial info, messages, photos, contacts, files | No | No | — | |

"Collected" in Play's sense means sent off the device. Location and health data are processed only on the device, so they are not declared as collected.

- **Encrypted in transit:** yes (HTTPS to Sentry).
- **Users can request deletion:** there's no account; uninstalling removes everything on the device. Sentry reports expire after the plan's retention period.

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
