# Ridgeline GPS: Guardian

**Repository reference · December 18, 2026** — Android, standalone product plans, alert sources and website operations. This describes the code and recorded decisions in this repository. The proposed build sequence below is a recommendation. External feed availability and redistribution rights still need verification when adding a source.

**Guardian Lite works today in Outdoors.** Open **Profile → Settings → Guardian → Alert inbox**. Enable Guardian, choose a radius and alert types, then use **Check now**. The phone can notify without a Ridgeline account or a hike in progress. The first successful baseline lists existing conditions quietly.

**The standalone Guardian app and Guardian Pro are planned.** The Android project contains a reusable library and the Outdoors integration. There is no standalone application target, published package ID, Pro purchase flow or saved-place monitoring service yet.

**Automatic monitoring is live. Production push is disabled; staging push is live.** The website collects nationwide National Weather Service (NWS) messages every minute. The Android app independently checks nearby sources about once an hour when connected. The server archive does not make those phone checks happen every minute. Release Firebase is gated by a separate production registration and remains off until opt-in.

> Guardian is supplementary. The app tells people to follow local authorities and emergency alerts. Keep official phone alerts enabled. Coverage varies, refreshes can be delayed and a short-lived alert can fall entirely between checks. A missing report, unavailable feed or empty map cannot establish an all-clear.

## Contents

- [Lite and Pro](#lite-and-pro)
- [Building the standalone app](#building-the-standalone-app)
- [Current Android sources and rules](#current-android-sources-and-rules)
- [What happens during a check](#what-happens-during-a-check)
- [Website monitoring and administration](#website-monitoring-and-administration)
- [Proposed sources and coverage](#proposed-sources-and-coverage)
- [Privacy and release requirements](#privacy-and-release-requirements)
- [Roadmap and verification](#roadmap-and-verification)
- [Repository guide](#repository-guide)

## Lite and Pro

The owner’s D03 decision keeps official warnings for the current watch area free. Guardian Pro adds remote locations, reach and context. [The tier table](../docs/pro-free-features.md#guardian-owner-dec-15-2026) records decisions and proposals together. Some older pending rows were subsequently implemented in X7 and X8.

| Product | What the user gets | Status |
| --- | --- | --- |
| Guardian Lite in Outdoors | Opt-in watch around the current or last known location, local inbox and safety context | Implemented on Android |
| Lite in Offroad and MTB | Same free local watch | Planned for those apps |
| Ridgeline GPS: Guardian | Free standalone app for people who want alerts without the hiking app | Announced as coming soon on the [website](../website/public/index.html) |
| Guardian Pro | Optional paid features sold only through the standalone Guardian app | Separate from the Outdoors, Offroad and MTB Pro membership. Price, billing IDs and purchase implementation remain open |
| Guardian administration | Private staff review of incoming public reports | Separate authorization. A consumer subscription conveys no administrator privileges |

### Feature split

| Capability | Lite | Guardian Pro proposals |
| --- | --- | --- |
| Places | Where the device is, 10 or 25 miles, default 25 | Home, cabin, family and other saved places, even when away. Custom radius up to roughly 100 miles by kind, e.g. fire 50 miles and flood 10 |
| Timing | Connected hourly phone checks, manual refresh, FIRMS data up to every three hours | Optional 15-minute checks, faster detection and opt-in server matching for saved places |
| Warnings | Supported weather, civil, evacuation, tsunami, fire, flood, air and earthquake alerts | Additional heat, winter storm, high wind, smoke forecast and avalanche danger products |
| Fire | Discovery points, perimeter growth, satellite detections and local restrictions | Direction, change in distance, wind relative to the user, containment, response details, history and possible early detections |
| Earthquakes and disasters | Locally relevant earthquakes, tsunami context and recent quake map. County disaster context proposed | Shaking at saved places, aftershock forecasts, quake history and saved-place disaster notifications |
| Follow-up | Bounded on-device history, read status, original instructions and source links where available | Extended history, family sharing, per-kind sounds, quiet hours with serious-warning exceptions, widget and watch complication |

**Decisions still needed.** Lite already retains 100 historical versions and shows distance when known. Preserve these features when defining paid history and fire context. The tier table proposes paid faster delivery and extra official warning kinds, while D03 protects local official warnings. Resolve eligibility and timing explicitly before adding purchase checks. The 30–60 second server research target, one-minute archive cadence, proposed 15-minute Pro checks and hourly Lite checks describe different processes. None guarantees time to handset delivery.

## Building the standalone app

### Existing foundation

The [Gradle project](../settings.gradle.kts) includes [`:core:guardian`](../core/guardian/build.gradle.kts) as an Android library used by [Outdoors](../app/build.gradle.kts). The existing host uses Kotlin, Compose, Hilt and WorkManager. Outdoors uses `com.jamesellette.trailmaster`, min SDK 26 and target SDK 37. Those are the host’s settings. Guardian’s own package is undecided. The planned artwork is [Ridgeline Guardian Emergency Badge](Ridgeline%20Guardian%20Emergency%20Badge.png).

| Responsibility | Reusable implementation |
| --- | --- |
| Typed reports, geographic tests, newness and escalation rules | [Guardian.kt](../core/model/src/main/java/com/jamesellette/trailmaster/core/model/Guardian.kt) |
| Government feed clients, parsing, cache and zone sampling | [GuardianSources.kt](../core/data/src/main/java/com/jamesellette/trailmaster/core/data/guardian/GuardianSources.kt) and [HazardsRepository.kt](../core/data/src/main/java/com/jamesellette/trailmaster/core/data/hazards/HazardsRepository.kt) |
| Settings, positions, serialized checks, persistent state and refresh hints | [GuardianWatch.kt](../core/guardian/src/main/java/com/jamesellette/trailmaster/core/guardian/GuardianWatch.kt) |
| Versions, related messages, ordering and read state | [GuardianInbox.kt](../core/guardian/src/main/java/com/jamesellette/trailmaster/core/guardian/GuardianInbox.kt) |
| Worker, notification channel, grouping, navigation extras and standalone detection | [GuardianNotifications.kt](../core/guardian/src/main/java/com/jamesellette/trailmaster/core/guardian/GuardianNotifications.kt) |
| Compose screen and report details | [GuardianSettings.kt](../feature/guardian/src/main/java/com/jamesellette/trailmaster/feature/guardian/GuardianSettings.kt) and [GuardianInboxPanel.kt](../feature/guardian/src/main/java/com/jamesellette/trailmaster/feature/guardian/GuardianInboxPanel.kt) |
| Host startup and notification entry | [TrailMasterApplication.kt](../app/src/main/java/com/jamesellette/trailmaster/TrailMasterApplication.kt), [MainActivity.kt](../app/src/main/java/com/jamesellette/trailmaster/MainActivity.kt) and [TrailMasterApp.kt](../app/src/main/java/com/jamesellette/trailmaster/navigation/TrailMasterApp.kt) |

### Suggested implementation order

The build sheet commits to shared alert logic and a standalone product. The [standalone build sheet](build-sheet.md) proposes the first three sessions. The following sequence separates the work that already exists from new design choices.

1. **Create a second Android application target.** Choose a distinct application ID, signing setup, store listing and app links. Start with an inbox, alert details, watched area, source health and settings. Reuse the badge. Keep recording, route planning and trail downloads outside the standalone app.
2. **Reuse the extracted UI.** The [Guardian feature](../feature/guardian/build.gradle.kts) owns the Compose controls, inbox, details and strings. The host supplies the scroll container and can provide fire-restriction content. The clock and headings come from core UI. Units still come from the shared preferences repository. Audit the library’s existing `:core:data` dependencies before assuming the new APK will be small.
3. **Wire the shared engine.** Use the same Hilt worker factory, application startup, notification channel, permissions and position provider as Outdoors. Provide host navigation for a single source ID and the group summary. Verify app restart, local storage, notification permission refusal and a cold-start tap in both hosts.
4. **Make one app responsible for local notifications.** D03 says embedded Lite should turn off when standalone Guardian is installed. Today `GuardianApp.PACKAGE` is null, `UPGRADE_LINK` stays hidden and the upgrade button has no destination. Set up package visibility and a real store/deep link once the package exists. Scope the installed-app check to embedded hosts so Guardian cannot disable itself. Decide how installation, refused permissions, uninstall and restoration of the user’s prior preference work. Explicitly test two embedded apps installed together. An app-local worker name cannot coordinate different Android packages.
5. **Plan the handoff before enabling it.** Current switch-off clears the inbox and notification memory. Separate app sandboxes do not automatically share settings or history. Define what is transferred with consent, what stays local and how to avoid a coverage gap or duplicate notification during migration.
6. **Add standalone Pro entitlements and saved places.** Keep local Lite usable without signing in. Define purchase restoration, cancellation and downgrade behavior. Model each watched place, per-kind radius and notification policy separately. Reuse source IDs and lifecycle rules across places. Decide how one incident matching several places should be presented.
7. **Validate delivery and privacy before release.** Test opt-in, revocation, expiry, offline recovery, overlapping zones and multiple installations. Measure false positives, latency, battery and data use. Keep the local watch available when cloud services fail.

## Current Android sources and rules

The live phone clients are in [GuardianSources.kt](../core/data/src/main/java/com/jamesellette/trailmaster/core/data/guardian/GuardianSources.kt). The URL defaults there and in [HazardsRepository.kt](../core/data/src/main/java/com/jamesellette/trailmaster/core/data/hazards/HazardsRepository.kt) are authoritative for exact requests. The following are the sources used by the repository, independent of the website’s nationwide NWS archive.

### Warnings, evacuations and fire

| Source | Input and behavior |
| --- | --- |
| [NWS API](https://api.weather.gov/) | Resolve forecast and fire weather zones with `/points`. Request `/alerts/active` by sampled zone and event. Require Actual Alert or Update messages, check timing and geographic coverage, and preserve the issuer and original civil and tsunami instructions. A polygon takes priority over the zone list. Holes are excluded. Civil alerts without geometry need a matching zone, issuer and expiry. |
| [Cal OES statewide evacuations](https://services.arcgis.com/BLN4oKB0N1YSgvY8/arcgis/rest/services/CA_EVACUATIONS_CalOESHosted_view/FeatureServer/0) | Supplemental California evacuation orders, warnings and shelter-in-place zones. Identity combines county and zone. Missing, future or more than 24-hour-old local edits are unconfirmed. An order may still be in force beyond that cutoff. Check the issuing county. |
| [NIFC WFIGS incident locations](https://services3.arcgis.com/T4QMspbfLg3qTGWY/arcgis/rest/services/WFIGS_Incident_Locations_Current/FeatureServer/0) | Active wildfire candidates without an out time can appear before a perimeter. Use incident or discovery acreage when supplied. The normalized IRWIN ID connects a point with a later perimeter. |
| [NIFC WFIGS current perimeters](https://services3.arcgis.com/T4QMspbfLg3qTGWY/arcgis/rest/services/WFIGS_Interagency_Perimeters_Current/FeatureServer/0) | Notify on a new wildfire or when growth since the last notification meets **both** 25% and 100 additional acres. Prescribed burns are excluded from wildfire notifications. A larger mapped area alone does not establish travel direction. |
| [NASA FIRMS](https://firms.modaps.eosdis.nasa.gov/data/active_fire/) | US 24-hour CSV files for contiguous states and Hawaii, plus Alaska. NOAA-20, NOAA-21 and Suomi NPP VIIRS, plus MODIS. Shared with the map, refreshed at most every three hours. Reject detections older than 24 hours, outside the area, labelled low or scored below 30. Missing confidence passes the current filter. Suppress detections within 2 km of mapped fires, including prescribed burns. Group new detections. A satellite detection is not a confirmed new wildfire. |

**The Android NWS watch list contains 11 event names.** The server can archive other NWS products too.

- Weather and fire — `Red Flag Warning`, `Flash Flood Warning`, `Fire Weather Watch`.
- Civil — `Evacuation Immediate`, `Shelter In Place Warning`, `Fire Warning`, `Civil Emergency Message`, `Civil Danger Warning`, `Local Area Emergency`.
- Coastal — `Tsunami Warning`, `Tsunami Advisory`.

**Cancellation handling.** Active reports may disappear because they expired, a feed failed, the user moved or an agency withdrew them. For a missing, still-live NWS report first seen within the last day, the phone can query `/alerts` for up to 100 cancellation records in the past 24 hours for the sampled zones. Only a matching Actual Cancel referencing a known ID establishes cancellation. This bounded lookup can miss a cancellation. Updates and cancellations are linked by source references. A new version can be unread without causing a second notification for the same event. Escalation from a watch to a different warning can notify.

### Air, water and earthquakes

| Source | Behavior |
| --- | --- |
| [EPA AirNow latest combined contours](https://services.arcgis.com/cJ9YHowT8TU7DUyn/ArcGIS/rest/services/AirNowLatestContoursCombined/FeatureServer/0) | Check the category at the watch point. Notify at Unhealthy or worse, on worsening, or after 12 hours at an unhealthy level. Missing monitor coverage leaves air quality unknown. |
| [NOAA National Water Prediction Service](https://api.water.noaa.gov/nwps/v1) | Match gauges in the area using the latest observed Minor, Moderate or Major flood category. Notify again if the category rises. Action stage is excluded. This path differs from the app’s USGS stream-flow context and the NWS Flash Flood Warning feed. |
| [USGS past-hour earthquakes](https://earthquake.usgs.gov/earthquakes/feed/v1.0/summary/all_hour.geojson) | Filter for earthquakes, ignore deleted records, reject stale data and use USGS IDs. Notify once with magnitude, distance, direction, depth when available and an event link. A delayed hourly check can miss an event outside the one-hour window. |
| [USGS past-week M2.5+](https://earthquake.usgs.gov/earthquakes/feed/v1.0/summary/2.5_week.geojson) | Outdoors map context with magnitude-scaled markers and cached data. A map marker does not automatically qualify for a notification. |

The current earthquake policy uses the following alternatives. The 250-mile cap also applies to PAGER. These are notification thresholds, not predictions of shaking at the user’s location.

| Condition | Maximum distance |
| --- | --- |
| M4 or greater | Selected 10- or 25-mile radius |
| M5 or greater | 100 miles |
| M6 or greater | 250 miles |
| USGS PAGER yellow, orange or red | 250 miles |

A USGS tsunami flag prompts the user to check [tsunami.gov](https://www.tsunami.gov/). It is separate from an NWS warning or advisory. The D01 coastal tide card also shows active tsunami messages above tide predictions. Missing alerts do not establish safe conditions.

### Context and related safety features

- **Fire restrictions (X6).** The [builder](../tools/mapbuild/firerules.py) and [scheduled job](../.github/workflows/firerules.yml) consolidate agency layers into versioned R2 files. The 18 layers in X6 cover USFS Southwestern Region, NPS, Nevada, Idaho, Montana, Utah, BLM Rocky Mountain Area, BLM Wyoming, BIA Rocky Mountain Area, Fish and Wildlife Service Rocky Mountain Area, BLM New Mexico, BLM Arizona (two layers including year-round orders), BIA Southwest, New Mexico Forestry, Arizona Forestry and Fire Management, Wyoming counties and Washington DNR burn restrictions. The X6 source table in the build sheet lists each endpoint. Coverage is uneven. The job runs every four hours. The [Android repository](../core/data/src/main/java/com/jamesellette/trailmaster/core/data/hazards/FireRulesRepository.kt) checks for updates at most every two hours after success and verifies files before replacement. Guardian shows context at the last known place. An unmatched area does not imply permission to burn.
- **Preparedness (X7).** [NIFC SIT/209](https://services3.arcgis.com/T4QMspbfLg3qTGWY/arcgis/rest/services/API_SIT209_gacc_plevel/FeatureServer/0) and [GACC boundaries](https://services.arcgis.com/XG15cJAlne2vxtgt/arcgis/rest/services/National_GACC_Boundaries_Preparedness_Levels_view/FeatureServer/0) supply national and regional readiness context, levels 1–5. Neither preparedness nor the restrictions display generates a Guardian notification.
- **SOS text (X8).** [SosText.kt](../core/ui/src/main/java/com/jamesellette/trailmaster/core/ui/SosText.kt) uses device-only contacts from Profile. First aid and Trip plan and check-in open a draft with position, fix time, accuracy and a map link when available. The user reviews and sends it in the messaging app. No automatic send, SMS permission or sharing with nearby users. Cellular messaging availability still matters. This is separate from official alerts, Live Locator, group hiking and emergency services.
- **Other Outdoors notices.** Wishlist and active-route hazard notices (23F), trip check-ins (22B) and group location sharing (X4) have their own triggers. They are not Guardian Pro subscriptions or inputs to the nationwide archive.

## What happens during a check

1. **Enablement.** Guardian is off by default. The user chooses 10 or 25 miles and can toggle warnings, fires, hotspots, air, floods and earthquakes independently. The connected WorkManager job and notification channel are named `guardian`. The job requests a 60-minute interval. Android may delay it. The screen offers a manual check and daily check/data counters.
2. **Position.** Prefer a fix under 15 minutes old. Otherwise try network positioning for 15 seconds and GPS for 30 seconds, then fall back to a last known place for routine checks. Show the fix time. With no place, report that limitation. The ordinary area center is rounded to 0.01° before requests. NWS zone sampling uses 17 points, 0.05° cells and a 90-day cache. Sampling is an approximation.
3. **Match and classify.** Feed failures are isolated. The screen separates unsuccessful or partial checks from a successful check with no matches. A missed source must not be read as a lifted order. The first baseline avoids a burst of existing reports. Subsequent checks follow the source-specific rules above.
4. **Remember notifications.** Keep source IDs and levels independently of read state. Out-of-sight retention is 30 days for fires, seven days for warnings and quakes, two days for hotspots and air, and one day for flood gauges. A missed primary feed preserves its notification memory. Turning off Guardian clears the inbox and deduplication memory.
5. **Present the inbox.** Current, History and Unread combine with source and type filters. Severity comes first, then newest or nearest. Unknown distances remain visible. Current versions and up to 100 historical snapshots stay on the device. The detail view shows available agency text, area, dates, links and related versions. Opening a report marks only that version read. The inbox distinguishes previous, expired and explicitly cancelled reports.
6. **Open from Android.** Individual notifications carry the source key. The group summary opens Guardian without picking one. The warning screen and notification include the official-alert disclaimer. Foreground, background and cold-start routing still need physical-device checks.

## Website monitoring and administration

The [site Worker](../website/src/worker.js), [Cloudflare configuration](../website/wrangler.toml), [D1 schema](../website/guardian.sql) and [operator instructions](../website/README.md) describe X8B–D. There are three separate paths.

| Path | Trigger | Result |
| --- | --- | --- |
| Android Lite | Connected hourly job or Check now | On-device matching and local Android notifications |
| X8B archive | Cloudflare cron `*/5 * * * *` | Nationwide NWS intake, reference links, poll history and push eligibility checks |
| X8C review | Authorized staff opening [Guardian administration](https://ridgelinegps.com/admin/guardian) | Search, inspect, flag and resolve. No approval step before intake or notification |

### Archive lifecycle

- [guardian.js](../website/src/guardian.js) queries NWS `/alerts` for Actual alerts, updates and cancellations across the country. The initial request looks back 70 minutes. Later checks overlap the last successful checkpoint by ten minutes, with at most 24 hours of catch-up. The job follows up to 12 pages of 500 records. Older ongoing warnings can be absent.
- Each source ID retains its original JSON, agency, affected area, message kind, severity, issue, first receipt and expiry. References link superseded reports. A failed run may leave already inserted rows but does not advance the successful checkpoint. Repeated IDs leave the source record unchanged.
- D1 database `ridgeline-guardian` is bound as `GUARDIAN_DB` to `ridgeline-site`. Tables cover reports, supersession links, polls, reviews, push checks and duplicate counters. The X8C trigger counts repeat insert attempts from migration onward. Repeated ingestion is distinct from a second notification. No automatic archive retention purge is configured.
- The build sheet records two successful production checks five minutes apart on December 17, with 44 initial reports and no duplicate on overlap. The X8C schema and release from `3ed5fa8` were deployed December 18. The build sheet’s earlier rollout checkbox predates that deployment. Signed-in checks remain outstanding. Monitoring requires no local terminal, browser or signed-in reviewer.

### Quality control

The [panel](../website/public/guardian-admin.html) and [client](../website/public/guardian-admin.js) use existing Supabase account sign-in. Each API request checks the authenticated user against the Worker’s `GUARDIAN_ADMINS` allowlist. The owner account was enabled separately. The HTML shell can load while archive access is denied. Keep identifiers, credentials, device tokens and hiker locations out of this document and the review log.

- Filter by event, area, agency, source ID, lifecycle and review state. Inspect original text and JSON, linked versions, feed health, expiry, duplicate receipts and per-zone push checks. “Current” means the archive has no recorded replacement or cancellation and the expiry has not passed.
- Append Reviewed, Flagged or Resolved decisions with a timestamp and reviewer identity. Flags require a note. These actions leave official content unchanged. Resolving a review cannot cancel an agency order.
- The [area comparison](../website/public/guardian-boundary.js) shows the archived polygon in orange and a selected **current** NWS zone in blue. An authorized request can resolve only a listed NWS zone. The boundary may have changed since issue. A matching coarse zone cannot establish the location of a device.
- The [review tools](../website/public/guardian-review.js) reconstruct English Android text in the browser’s time zone. The controlled handset exercise matched the preview exactly in `en-US` and `America/Chicago`; real agency displayed text, provider acceptance and device receipt still require separate evidence. Practice examples cover a repeated alert, a cancelled order, an offline phone and the handset exercise. Practice notes live only in tab memory and disappear on reload.

### X8D delivery design

[guardian-push.js](../website/src/guardian-push.js) evaluates candidates after a successful poll with zero rejected messages. It considers up to 100 unchecked reports from the most recent hour, prioritizing supported event names. It checks status, issuer, timing, supersession and NWS county/zone codes. The pilot deadline is the earliest of 15 minutes after issue, event end or expiry. New eligible records get a per-ID, per-zone preview. Review decisions never gate this process.

The optional staging path requires `GUARDIAN_FCM_PROJECT` and a private `GUARDIAN_FCM_AUTH` service for short-lived credentials. The archive Worker sends **validation-only** requests for up to ten eligible pairs per run. The separate private [dispatch Worker](../tools/guardian-dispatch/README.md) runs every minute in dry-run mode, records eligible report/zone decisions and never contacts Firebase. Explicit live mode is implemented but off. The Firebase Cloud Messaging (FCM) payload is a data hint with type `guardian_nws_refresh`, source ID, deadline and stable per-report/per-zone key on `guardian_nws_<UGC>`. Provider acceptance is distinct from handset receipt, which remains unknown for topic dispatch.

Android’s `GuardianWatch.checkPush` checks type, deadline, settings, source ID and a recent position. It requires a local active NWS match and shares the normal check lock and notification memory. The [debug pilot](x8-operations.md) adds an opt-in receiver, coarse topic subscriptions, local expiry and queued background checks. Registration, retries and delivery still need device verification. Keep hourly polling as a fallback. Test credentials and synthetic messages must stay isolated from real recipients.

## Proposed sources and coverage

These are candidates from the build sheet and tier document. A proposal does not establish access, redistribution rights, timeliness or completeness.

### Official warnings and regional expansion

| Candidate | Intended use and constraints |
| --- | --- |
| FEMA IPAWS All-Hazards Information Feed, X7C | Seek **distributor** access only. Contact [FEMA IPAWS](mailto:ipaws@fema.dhs.gov) about the MOA and [application guidance](https://content.govdelivery.com/attachments/USDHSFEMA/2020/09/24/file_attachments/1554592/IPAWS%20All%20Hazards%20Information%20Feed.pdf). Preserve issuer, original instructions, geometry, expiry, updates and cancellations. Deduplicate against NWS and regional feeds. Access remains pending. Guardian has no alert-issuing role. |
| NWS CAP/Atom and OpenFEMA IPAWS archive | Earlier research options. The implemented paths use NWS GeoJSON. [NWS coverage limitations](https://www.weather.gov/documentation/services-web-alerts) matter for non-weather emergencies. The public archive can lag. Do not treat it as a live evacuation feed. |
| State, county and sheriff sources, X8E | Start with gaps in California, then Oregon, Washington, Colorado, Arizona, New Mexico, Montana, Idaho, Utah and Nevada. Check the publisher, permitted use, attribution, cadence, status meanings, active versus static boundaries, expiry, cancellation and outage behavior per agency. |
| CAL FIRE, official forestry and park feeds | CAL FIRE incident details and evacuation links may supplement Cal OES. Consider agency RSS, CAP/Atom, ArcGIS REST and GeoJSON for restrictions, prescribed burns, trail closures and locally issued orders. CAL FIRE season totals must describe its tracked major incidents. |
| County evacuation zone exports | Public county GIS copies of Zonehaven/Genasys boundaries are research leads. A static zone describes geography only. Confirm rights and connect it to a current official status. Direct Genasys Protect use requires agreement. |
| Canada, later expansion | ECCC warnings, CWFIS and provincial perimeters, FIRMS, AQHI-specific thresholds, gauges and provincial flood warnings, BC evacuation orders. Check Alert Ready/NAAD redistribution rights before integration. |

### Trip planning and Pro source backlog

| Source or technique | Proposed use |
| --- | --- |
| OpenFEMA Disaster Declarations Summaries, X8F | Daily compact county file on R2 with offline trail, route and campground context, credit and no endorsement implication. A declaration differs from an active evacuation message. Saved-place notifications are a separate Pro proposal. |
| NOAA Weather Radio, X8F | Verify a machine-readable NWS transmitter list. Package call signs, frequencies, locations, county coverage and SAME county codes for offline use, refreshed annually. Show distance and a transmitter covering the county on trail and weather screens. No radio broadcast or decoding required. |
| NOAA NGFS / GOES and faster FIRMS | Opt-in possible-fire detection and more frequent satellite checks. Evaluate false positives, stale detections, battery, quota and duplicate handling before making speed claims. |
| NWS forecasts, station observations, RAWS and ASOS | Fire-location wind, gusts, humidity and Red Flag timing. Investigate NWS station observations and NOAA Aviation Weather Center or MADIS availability. Verify actual station coverage and terms. |
| NIFC / IRWIN, InciWeb, MTBS | Containment, cause, crews, official updates, source-linked verbatim closure information, historical perimeters and burn history near saved places. Prefer verified incident data to dispatch scraping. |
| AirNow, OpenAQ, smoke and avalanche products | Nearby monitor readings, server-side OpenAQ fallback with its key kept off the device, smoke outlooks and avalanche-center danger. Confirm geographic applicability and terms. |
| USGS FDSN and earthquake products | Historical events near routes, expected shaking at saved places, aftershock outlooks and quake history. |
| Supabase PostGIS or Tile38 | Proposed opt-in server matching for saved places. Evaluate PostGIS first, Tile38 only if needed. The existing D1 archive does not maintain saved-place subscriptions. |
| Federal wildfire hazard, flood zones and past perimeters | Later property risk score from 0 to 100. Publish methodology, limitations and provenance before release. |
| Agency directory and county pages | Curated official feeds and map links with owners. AI-assisted extraction is a deferred idea limited to exact quotes from allowlisted pages, explicit expiry and human verification of lifted orders. |

### Exclusions and design references

The [build sheet](../Ridgeline%20GPS%20%E2%80%94%20Android%20Build%20Sheet.md) records these research decisions. Recheck terms before reconsidering a candidate.

- Watch Duty is a product reference. The project has no supported public integration. D03 excluded firefighting aircraft tracking because of limited hiking value and ADS-B Exchange licensing concerns. WildCAD dispatch logs require terms and reliability review. Synoptic/MesoWest access needs commercial-use review. Agency Facebook pages are link-only. Avoid scraping Google News or social pages.
- Dataminr, GDELT and NewsCatcher were excluded for licensing, cost or lack of official status. Copernicus EMS and HDX were outside the initial US focus. DHS NTAS lacks the local targeting sought here. EPA FRS lists facilities. Unofficial Life360 clients, tracking demos, ulogger-android, ca-alert, Linux desktop emergency-alerts and alert-tone encoders were excluded.
- The eight X8 panel reviews cover [wildfire-evac-app](https://github.com/kenzyi2024/wildfire-evac-app), [GOV.UK admin](https://github.com/alphagov/emergency-alerts-admin), [same-encoder](https://github.com/aaron-em/same-encoder), [OpenAlerts](https://github.com/sumeetkr/OpenAlerts), [EAS_Listener](https://github.com/wagwan-piffting-blud/EAS_Listener), [IBM CAP](https://github.com/IBM-Labs/cap), [EAS Station](https://github.com/KR8MER/eas-station) and [alertMe_v2](https://github.com/vskvj3/alertMe_v2). The project uses native Compose and website tools. EAS Station informed monitoring and alertMe_v2 informed nearby sorting. No candidate was adopted as the panel.
- FOSS Warn supplied UI ideas. SheGuard and SOS-alerter informed draft messaging. Weather radio projects such as dsame informed station lookup. redalert-android is a reference for possible critical alarms. Review licensing, platform rules, permissions and user control before any reuse or Do Not Disturb behavior.

## Privacy and release requirements

- Local Lite checks use public feeds directly. Requests can include an approximate area, bounding box or zone codes. The phone retains settings, a last position, status, notification memory and local history. The nationwide Worker archives agency reports independently of a hiker’s location. Avoid promising that no location data ever leaves the phone.
- The [Guardian manifest](../core/guardian/src/main/AndroidManifest.xml) declares background location and notification permissions. Explain background use before requesting it when the user enables Guardian. Respect denial and show location age and missed checks. A stale last-known place is not confirmation of the user’s current location.
- [Permissions](../docs/permissions.md) tracks the Play background-location declaration and demonstration video. [Play data safety](../docs/play-data-safety.md) records the proposed approximate-location disclosures. Reconcile the source list and the [privacy policy](../docs/privacy-policy.md) for X7, X8 and each host before public release.
- Proposed remote monitoring changes the privacy model. Explain what coarse subscriptions and saved places reveal, offer explicit opt-in and removal, and decide retention, deletion, account recovery and access controls before activation. Keep individual positions, push tokens, SOS contacts and medical details out of staff quality control.
- D03’s quiet-season emulator estimate was around 3.5 MB/day. X7 recorded six checks using 530 kB and estimated 3.4–4.0 MB on a quiet day. These are historical observations. Re-measure on physical phones with current feeds, active incidents, background restrictions and poor reception.

## Roadmap and verification

| Session | Status at this snapshot | Remaining evidence or next decision |
| --- | --- | --- |
| D03 | Embedded Lite implemented | Full-day physical battery/data test, Play requirements and eventual host handoff |
| X6 | Restriction context integrated | Check source-specific coverage, usage terms and stale-data messaging |
| X7 | Discovery points, NWS civil events, Cal OES and preparedness implemented | Continue coverage and outage testing |
| X7C | Deferred | FEMA distributor agreement and approved feed integration |
| X8A | Permanent Alert inbox implemented | Verify foreground, background and cold-start routing, large text, filters and read state |
| X8B | Five-minute NWS monitoring deployed | Monitor latency, rejected reports, storage growth, retention and outage recovery. Evaluate faster polling where supported |
| X8C | Owner access, ordinary-account denial, review persistence and controlled handset comparison verified | Real agency device delivery remains separate |
| X8D | Separate dry-run dispatch deployed; retries, expiry, cancellation and review independence tested | Keep live sending off; real agency delivery and battery checks remain separate |
| X8E | Oregon OEM adapter tested with simulated incidents | Confirm reuse terms, real incidents and other agencies |
| X8F | Offline radio and declaration snapshot implemented | Verify scheduled publication, refresh and field coverage |
| X8G | Local rules, database and Android client in testing | Connect standalone consent, billing, geographic matching and delivery. Expiry pauses watches and renewal resumes retained places |
| X8H | Shared exercise and automated checks | Verify two devices, outages, Doze, opt-out and account isolation |
| Standalone Guardian | Product direction agreed | Package, app target, host arbitration, billing and release plan still to be specified |

**High-value test cases.** Start with a quiet baseline. Introduce an in-area warning and an outside report, replay the first, update it, escalate it and explicitly cancel it. Drop the state feed and recover. Confirm a single initial notification across polling and refresh hints. Check point-to-perimeter continuity, fire growth thresholds, polygon holes, stale zones, unhealthy air, flood escalation and expired hotspots. Test an M5 at 50 miles, a quiet M3, a remote PAGER event and a tsunami flag. Confirm every simulation is isolated from real recipients.

**Run existing checks from the repository root** with the Android SDK and the website’s Node environment available. These commands do not deploy the website or create a standalone APK.

```powershell
.\gradlew.bat :core:model:test :core:data:testDebugUnitTest :core:guardian:testDebugUnitTest :core:ui:testDebugUnitTest :feature:map:testDebugUnitTest :app:assembleDebug
Push-Location website
node --test test/
Pop-Location
```

See [testing notes](../docs/testing.md), [model tests](../core/model/src/test/java/com/jamesellette/trailmaster/core/model/GuardianTest.kt), [source tests](../core/data/src/test/java/com/jamesellette/trailmaster/core/data/GuardianSourcesTest.kt), [watch tests](../core/guardian/src/test/java/com/jamesellette/trailmaster/core/guardian/GuardianWatchTest.kt), [Worker tests](../website/test/guardian.test.js) and [review tests](../website/test/guardian-review.test.js). The debug APK built by the command above is Outdoors with embedded Guardian Lite.

## Repository guide

| Question | Where to look |
| --- | --- |
| What did the owner request and why? | [Android build sheet](../Ridgeline%20GPS%20%E2%80%94%20Android%20Build%20Sheet.md), especially D03, X6, X7, X8, Canada and deferred X7C |
| What belongs in each product? | [Free and Pro decisions](../docs/pro-free-features.md) and [public product description](../website/public/index.html) |
| What actually triggers a phone alert? | [Guardian rules](../core/model/src/main/java/com/jamesellette/trailmaster/core/model/Guardian.kt), [watch coordinator](../core/guardian/src/main/java/com/jamesellette/trailmaster/core/guardian/GuardianWatch.kt) and [notification strings](../core/guardian/src/main/res/values/strings.xml) |
| What runs on Cloudflare? | [Website guide](../website/README.md), [Worker entry point](../website/src/worker.js), [archive API](../website/src/guardian.js), [push checks](../website/src/guardian-push.js) and [schema](../website/guardian.sql) |
| What must be checked before release? | [Testing](../docs/testing.md), [permissions](../docs/permissions.md), [data safety](../docs/play-data-safety.md) and [privacy policy](../docs/privacy-policy.md) |

When updating this document, distinguish code present in the repository, verified production behavior and owner proposals. Keep pending source agreements and device tests visible even when the corresponding UI is complete.
