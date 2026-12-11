# Google Play: Data safety and declarations

Answers for the Play Console forms, kept next to the [privacy policy](privacy-policy.md). Update both together.
Last updated: Dec 10, 2026 (Session W5A: opt-in public profiles and the community board on the website, opened by "Send feedback" in the app; Session W4: the account's synced data shown to its owner at ridgelinegps.com/account; synced hikes also carry the places passed and the forecast; Session W3: Pro photo backup of hike photos, originals with their location, readable only by the account; Session W2: trip report links, and Pro trip report pages with photos; Session 23G: hike photos stay on the phone, locations stripped when shared; Session 23F: water reports, park alerts, share links and hazard notices; Session 23E: opt-in sync of routes, hikes, places and lists, and the deletion web page; Session 23: hazard reports; 22C: trail name suggestions; 22B: profile, picture and opt-in body stats sync).

## Data safety

**Does the app collect or share user data?** Yes: crash reports go to Sentry (collected, not shared). Hikes leave the phone only when the user connects Strava (Session 19B): sent from the phone straight to Strava at the user's request; or when they turn on "Keep my things on my account" (Session 23E), which keeps routes, finished hikes, places, saved trails and collections with their account. Backup files (Session 23E) go from the phone to a folder the user picks with Android's file picker (their own storage or cloud app) and never reach us, so they aren't collection.

| Data type | Collected | Shared | Purpose | Notes |
| --- | --- | --- | --- | --- |
| App info and performance: crash logs, diagnostics | Yes | No | App functionality (analytics: crash and performance) | Sentry; no IP address stored |
| Device or other IDs | Yes | No | Analytics | Sentry's random installation ID |
| Location (precise) | Yes (optional) | No | App functionality | A hike's GPS track sent to Strava when connected, or stored for a Pro trip report page the hiker shares (Session W2); a trip plan's trailhead and route; live track positions while recording with live tracking on (Session 22). Deleted 7 days after the plan's return time. A hazard report's location (Session 23), shown publicly without the account; deleted a month after it expires. A water report's source and location (Session 23F), public without the account; deleted 60 days after the water was seen. Park alerts (Session 23F) send the trail's start, not the user's position, and nothing is stored. With sync on (Session 23E): finished hikes' GPS tracks, route and place coordinates, readable only by the account; deleted with the thing, by "Delete my synced things", or with the account |
| Health and fitness: fitness info | Yes (optional) | No | App functionality | Heart rate and cadence in a hike sent to Strava; with sync on (Session 23E), a synced hike's heart rate, cadence, steps and calories. Health Connect data stays on the device |
| Health and fitness: health info | Yes (optional) | No | App functionality | Body stats (birth year, sex, height, weight, max heart rate) only when the user turns on "Back up my body stats to my account" (Session 22B); deleted when they turn it off or delete the account |
| Personal info: email address | Yes (optional) | No | Account management, app functionality | The account's sign-in email (Session 22) |
| Personal info: name | Yes (optional) | No | App functionality | The profile's display name (Session 22B); the hiker's name as typed in a trip plan, and the contact's name |
| Personal info: other info | Yes (optional) | No | App functionality | The trusted contact's email address and the hiker's instructions in a trip plan, used only to email the alert; the profile's bio (Session 22B); a trail name suggestion's name, source, link and note (Session 22C); a hazard report's type and note, shown publicly without the account, and the account's votes and flags on reports (Session 23); a water report's status and note, shown publicly without the account (Session 23F); with sync on (Session 23E), names and notes of the user's routes, places and collections, and which trails they saved |
| Photos and videos: photos | Yes (optional) | No | App functionality | The profile picture the user picks (Session 22B): a 512-pixel square made on the phone, without EXIF; private storage, readable only by the account. An optional photo of a trail sign with a name suggestion (Session 22C): at most 1600 pixels, without EXIF; private storage, read by the account and the owner's review. An optional hazard photo (Session 23): at most 1600 pixels, without EXIF; public, shown with the report, without the account. Photos the hiker picks for a Pro trip report page (Session W2): at most 1600 pixels, without EXIF (stripped again by the server), stored in R2 with the account and shown to anyone with the page's link until the hiker deletes it. With Pro photo backup on (Session W3): the original files of the hike's photos, EXIF and location included, stored in R2 with the account, readable only by it; deleted with the photo, the hike, "Delete my backed-up photos", the account, or a year after Pro ends |
| Financial info, messages, contacts, files | No | No | — | The contact is typed in, not read from the phone's contacts. The picture is chosen with Android's photo picker, which needs no permission |

"Collected" in Play's sense means sent off the device. Location and fitness data are processed on the device, except a hike the user sends to Strava. That transfer is started by the user (they connect Strava and are told every finished hike goes there), which Play exempts from "shared"; it's declared as optional collection. Recheck against Play's definitions when filling in the form.

- **Bluetooth (Session 19B):** BLUETOOTH_SCAN with neverForLocation, BLUETOOTH_CONNECT; used only for heart-rate straps. No location is derived from scans.
- **Physical activity (Session 19B):** ACTIVITY_RECOGNITION, asked from the Physical panel, for the step counter while recording.
- **The sign-in service (auth.ridgelinegps.com):** passes Strava's one-time code and tokens through; stores and logs nothing. Tokens are credentials, not a Play data type, but they're encrypted in transit (HTTPS).

- **Encrypted in transit:** yes (HTTPS to Sentry, Strava, the sign-in service, Supabase and the share page).
- **Shared?** Not in Play's sense. The trip plan page is shown to the people the user sends the link to, at the user's own request; Supabase, Resend and Cloudflare are service providers acting for us.
- **Users can request deletion:** yes. Delete account is in the app (Profile → Account and profile, and Trip plan and check-in). It deletes the account, profile, picture, synced body stats, trail name suggestions and sign photos, hazard reports, votes and photos, trip plans and positions, synced routes, hikes, places, saved trails and collections, and water reports on the server at once. The web page for Play's deletion URL is https://share.ridgelinegps.com/delete-account (Session 23E): sign in with an email code, then delete; same function as the app. "Delete my synced things" (Settings → Backup and sync) deletes only the synced copies; give it as the partial-deletion option. Data on the device goes when the app is uninstalled. Sentry reports expire after the plan's retention period.
- **Trip report pages (Session W2, Pro):** a page the hiker chooses to share stores the hike's track, numbers, timeline and up to 10 picked photos with the account, shown at the page's link. Counted under Location (precise) and Photos, collected, optional, for app functionality; deleted by the hiker or with the account. Someone reporting a problem with a page leaves only a hash of their address.
- **Photo backup (Session W3, Pro):** opt-in, needs sync on; Wi-Fi only unless mobile data is allowed. The original photo files (with their EXIF, which can include location) and each photo's place on the track are stored with the account, 10 GB at most, readable only by the account. Counted under Photos (and Location, precise, since the files and placement carry it), collected, optional, for app functionality, not shared. A deleted photo leaves a 400-day marker of a random ID so the other phones delete it.
- **Your account on the web (Session W4):** ridgelinegps.com/account shows the signed-in owner what the app already synced, read-only and to nobody else. No new collection by the app, except that a synced hike now also carries the named places it passed, the forecast at its start and a simplified line, and a saved trail its name, length and region (Location, precise, and App activity, as sync already counts). Free syncs the first 100 hikes and 100 routes; those past the limit are deleted from the server a year after Pro ends.
- **Community board and public profiles (Session W5A):** on ridgelinegps.com, not in the app: "Send feedback" opens the browser with the app version in the address, shown in the form before it's posted. Posts, replies, votes and up to 4 photos (locations removed) are kept with the account; posts show the display name, publicly. A public profile is opt-in on the website: name, picture, bio and chosen totals. Declare under Personal info (name, other info), Photos, and App activity: other user-generated content; collected, optional, for app functionality; deleted by the member or with the account.
- **Content rating questionnaire (Session W5A):** answer yes to users interacting or sharing content, since the app links to the board. It has reporting, blocking, removal, bans and posting limits, as Play's user-generated content policy asks. Answer again when messages are added (W5B).
- **Hike photos, Your map and trail completion (Session 23G):** photos added to a hike are copied into the app's private storage and uploaded only when the hiker shares them on a trip report page or turns on photo backup (W3); sharing or exporting one strips its location unless the hiker keeps it. The heatmap and trail completion are computed on the phone. Not collection.
- **Share links (Session 23F):** a trail or route link carries its name, numbers and simplified line after the "#", which never reaches the server; the share Worker stores and logs nothing. Not collection. Free trip report links (Session W2) work the same way: the report, without photos, is in the link after the "#".
- **Account creation:** email code or Google sign-in, offered at first launch but optional (Session 22B); needed only for the profile, trip plans and sync.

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
