# Ridgeline GPS — Android Build Sheet

Nov 27, 2026 · @James

## Overview

[Trail Sense adaptation plan (TS01–TS12)](#trail-sense-adaptation-plan) · Proposed Android sessions, tracked separately from the release totals. Start with the attribution register.

[Organic Maps improvement plan (OM01–OM10)](#organic-maps-improvement-plan) · Proposed offline map, search and navigation sessions, tracked separately from the release totals.

[Hiking Pace Calculator (HP01–HP06)](#hiking-pace-calculator) · Proposed Android sessions for daily mileage, rest days and route stages, tracked separately from release totals.

[Trail Companion (TC01–TC07)](#trail-companion) · Proposed Android sessions for a dedicated on-trail screen, tracked separately from release totals.

[3D terrain, slope and flyover improvements (3D01–3D08)](#3d-terrain-slope-and-flyover-improvements) · Proposed Android sessions extending Session 7, tracked separately from release totals.

[Shared Android architecture](docs/app-family.md) · [Guardian build sheet](guardian/build-sheet.md) · [MTB build sheet](mtb/build-sheet.md) · [Offroad build sheet](offroad/build-sheet.md)

We will build Ridgeline GPS (formerly the working name "Trail Master"), an offline-first Android hiking app. v1 takes 61 sessions across 6 phases (Sessions 1–27, counting lettered parts such as 9A–9C and 23B–23H as sessions of their own, with X1–X7 moved into v1 on Dec 15 and X8 added on Dec 16). After v1, Phase 7 adds 3 more (plus Session 31, Canada, only if the app expands there), Version 2 adds 15 for the full Historical Hikes collection (H01–H15), then 7 for new data and Guardian (D01–D07), for 86 in all. It covers trail discovery, route planning, offline topo maps, GPS tracking and safety tools, all made for travel on foot. Ridgeline GPS launches in the United States only, on free data sources, and stays US only (owner, Dec 15): every source works across the whole app, without splitting sources by country. Canada is a possible later expansion. After v1, Phase 7 shares the code with iPhone (Kotlin Multiplatform).

**v1 scope (Android phone + Wear OS):**

- Trail discovery: search, filters and trail pages for day hikes and long-distance routes (Appalachian Trail, PCT, CDT, John Muir Trail, Long Trail)
- Custom route planner: waypoints, snap-to-trail, elevation profile, multi-day stages
- Hiker POIs: water, backcountry campsites, shelters and lean-tos, ranger stations, trailhead parking, viewpoints, resupply towns and lodging
- Offline maps: download a trail's corridor or a custom rectangle, free of charge
- GPS tracking: live stats, GPX import/export, off-route alerts, Live Locator, hazard reports, wildfire and closure alerts
- Integrations: Health Connect (which reaches Samsung Health, Fitbit, Garmin Connect, COROS, Suunto, Polar, Zepp, WHOOP and MyFitnessPal), Strava, Bluetooth heart rate monitors, Galaxy Watch and Pixel Watch, NWS weather and alerts, air quality, file import/export (GPX, KML/KMZ, GeoJSON, FIT, TCX, CSV, MBTiles) and optional cloud backup. All are opt-in, and none is needed offline
- Map layers: USGS Topo, USDA NAIP aerial imagery, public lands, historic USGS topos, hillshade, 3D terrain and our own trail and POI overlay, all free; paid and licensed maps (e.g. Purple Lizard) come later

**Product principle:** offline is never behind a paywall. Every session's acceptance criteria include "works in flight mode" wherever it applies.

**Paid-server feature rule (owner, Dec 18, 2026):** a feature that needs a paid per-use service or dedicated paid server is **Pro**, including website BRouter trail snapping (X5) and AI route generation (X9). On the website it requires sign-in to a Pro account; signed-out visitors are prompted to sign in, and Free accounts see **“Upgrade to Pro to use this feature”** when they try it. Background work that would incur that cost does not run for Free users. Enforce entitlement and quota on the server as well as in the UI. This does not charge for offline maps, on-phone routing, ordinary public data hosting or existing Free safety features; it also does not retroactively gate existing Free features. Guardian-only paid features use Guardian Pro, not Outdoors Pro.

### Pre-release pricing and server limits · Dec 18

- [x] **Outdoors pricing decision.** Lead with $29.99/year and a 7-day annual trial. Monthly is $5.99. Twelve monthly payments cost $71.88, so annual saves $41.89 or about 58%. Keep public prices off the website until launch.
- [ ] **Session 27.** Configure Play base plans and verify localized billing, trial eligibility, restore and the annual comparison before store release.
- [x] **Separate quotas.** Five AI route generations shared across Android and web and five separate web BRouter snaps per Outdoors Pro account per UTC day. Both reset at 00:00 UTC. Free gets zero paid requests. Guardian Pro remains a standalone purchase and grants neither allowance. Existing local routing and manual web planning stay free.
- [x] **Quota storage tested locally.** The [migration](supabase/migrations/20261218000200_outdoors_quota.sql) checks Outdoors entitlement on each claim and serializes updates per owner and feature. Only the trusted service can claim. A result of zero allows the fifth request, minus one denies the sixth and minus two identifies a duplicate reservation. Confirmed failures release a pending slot. Successful requests retain their slot and repeat finalization cannot release it. Signed-in clients can read their own balances. The web planner labels the future limits.
- [ ] **X5/X9 launch checks.** The quota migration was deployed and the AI pilot was tested, then paused. Derive the owner from verified sign-in, validate inputs before claiming, pass stable request UUIDs and finalize each reservation once, and deny paid work if authorization or quota checks fail. Display remaining counts and UTC reset before submission and after each use. Paid web snapping remains off.
- [x] **Import and sync.** Schedule sync after saving an import when enabled. The server confirms overflow separately for 100 hikes and 100 routes. Show the account link and unlimited sync with 10 GB of photo backup once per overflow period. The phone retains every item. Offline imports wait for sync confirmation.
- [x] **Group hike.** Removed the pretend group and debug line picker from both signed-in and signed-out screens. Keep synthetic groups in tests. Removed the Mount Sanitas sample button from 3D flyover and retained the GPX fixture for instrumentation. The opt-in Firebase pilot remains available in configured debug builds for X8H verification.

## Progress

**Phone testing:** after each session, James installed and tested that session's debug APK (`dist\session-…-debug.apk`) on a real phone. "Emulator-verified" in a row means it was checked on the emulator too, before the phone test.

| Session | Status | Notes |
| --- | --- | --- |
| 1. Project setup | ✅ Done (Nov 28, 2026) | Package `com.jamesellette.trailmaster` (debug builds add `.debug`); min SDK 26, target SDK 37, compile SDK 37.2. Gradle 9.9.3, AGP 9.5.3, Kotlin 2.4.21. Debug APK builds and launches on an API 37 emulator; APK: `app\build\outputs\apk\debug\app-debug.apk`. |
| 2. Architecture skeleton | ✅ Done (Nov 28, 2026) | Domain models, Room v1 (10 tables, FTS trail search), repositories with Hilt, five-tab navigation. APK: `dist\session-02-debug.apk`. |
| 3. Design system | ✅ Done (Nov 28, 2026) | TrailMasterTheme (light, dark, high contrast), core components, units and theme settings on Profile. APK: `dist\session-03-debug.apk`. |
| 4. CI, signing and release pipeline | ✅ Done (Nov 28, 2026) | GitHub Actions builds a signed release APK and AAB on every push to `main`; the CI APK installs and opens on the emulator. Sentry crash reporting, privacy policy draft, new app icon. APKs: `dist\session-04-debug.apk`, `dist\session-04-release-ci.apk`. |
| 5. Base map | ✅ Done (Nov 28, 2026), emulator-verified | USGS topo map with location puck, recenter, compass, scale bar, attribution. Confirm 60 fps panning on a real phone. APK: `dist\session-05-debug.apk`. |
| 6. Layers and layer switcher | ✅ Done (Nov 28, 2026), emulator-verified | Topo and aerial base maps; hillshade, public lands (PAD-US) and trails overlays; layer picker with previews; on-map credits. APK: `dist\session-06-debug.apk`. |
| 7. 3D terrain and route flyover | ✅ Done (Nov 29, 2026), emulator-verified | 3D view with real terrain (MapLibre GL JS in a WebView), slope-angle overlay in 2D and 3D, flyover of the sample route or any GPX file. APK: `dist\session-07-debug.apk`. |
| 8. Offline downloads | ✅ Done (Nov 29, 2026), emulator-verified | Download a map area or a route corridor with chosen layers, elevation and zooms; size estimate; background download with pause/resume/update/delete. Works in flight mode in 2D and 3D. APK: `dist\session-08-debug.apk`. |
| 9A. Ridgeline Outdoors map, part 1 | ✅ Done (Nov 29, 2026), emulator-verified | Our own OSM vector map (Colorado for now) built with Planetiler, hosted on Cloudflare R2, read by the app from a PMTiles archive; works in 2D, 3D and offline. APK: `dist\session-09a-debug.apk`. |
| 9B. Ridgeline Outdoors map, part 2 | ✅ Done (Nov 29, 2026), emulator-verified | Full US map (7.8 GB) on R2; contours and hillshade from elevation on the phone, in the user's units; light, dark and sunlight styles; layer entitlements (Free/Pro); "map update available" for downloads. APK: `dist\session-09b-debug.apk`. |
| 9C. Historic topo maps | ✅ Done (Nov 30, 2026), emulator-verified for Colorado | Pipeline from the USGS Historical Topographic Map Collection; the lower 48 and DC (21,505 sheets, 60 GB) on R2; Historic overlay with a swipe-compare divider and a sheet label, online and offline. Alaska, Hawaii and territories not built. APK: `dist\session-09c-debug.apk`. |
| 10A. Trail data pipeline | ✅ Done (Dec 1, 2026), emulator-verified for Colorado | Trail files for the 50 states and DC (146,691 trails, 47.8 MB) built from OSM with DuckDB, with length, climb, difficulty, verification against USGS National Digital Trails and land manager from PAD-US; on R2 with a manifest. The app downloads a state, checks it and installs it safely (Offline tab). APK: `dist\session-10a-debug.apk`. |
| 10B. Wildlife and monthly rebuild | ✅ Done (Dec 1, 2026), emulator-verified for Colorado | Species seen near each trail (iNaturalist research-grade, CC0 and CC BY only, via GBIF) in every state's trail file: 41,993 trails list species. Hiking routes drawn on the Outdoors map (`outdoors/us-2026-12.pmtiles`). Monthly rebuild on a rented Hetzner machine via GitHub Actions, pruning old versions on R2. Room v5. APK: `dist\session-10b-debug.apk`. |
| 11. Explore and search | ✅ Done (Dec 2, 2026), emulator-verified for Colorado | Search bar and filters on Explore (length, hiking time, gain, loop or line, difficulty, land manager, dogs, permits); trails in view as lines and cards; tap a trail to highlight it; offline trail search, places via the phone's geocoder, recent searches (Room v6). APK: `dist\session-11-debug.apk`. |
| 12A. Trail pages | ✅ Done (Dec 2, 2026), emulator-verified for Colorado | Trail page from Explore: map, hike stats, elevation profile measured on the phone (works offline where downloaded), facts and OSM link, wildlife by month and group; Wishlist and Done lists (Room v7); download a trail's corridor, directions, and a 3D flyover of its stored line. Long-distance routes and permits move to 12B. APK: `dist\session-12a-debug.apk`. |
| 12B. Long-distance routes | ✅ Done (Dec 2, 2026), emulator-verified | AT, PCT, CDT, John Muir Trail and Long Trail in one 1.2 MB file (Offline tab), joined from OSM sections and checked against USGS (83–97% match); route pages with stages to split, join, reverse, fly over and download; pinch-to-zoom during flyovers. Permits deferred. Room v8. APK: `dist\session-12b-debug.apk`. |
| 13. Hiker POIs | ✅ Done (Dec 2, 2026), emulator-verified for Colorado | 357,640 POIs from OSM in the state trail files (format 2): water, springs, campsites, shelters, lookouts, ranger stations, trailheads, viewpoints, peaks, towns, lodging, toilets and stream crossings; chip row, drawn symbols, clusters and a detail sheet with water and food storage notes; crossings show the nearest USGS gauge (cached offline); "Along this trail" on trail pages; map downloads bring their states' trails and POIs. Room v9. APK: `dist\session-13-debug.apk`. |
| 14A. Import and export | ✅ Done (Dec 2, 2026), emulator-verified | `:core:interop` reads and writes GPX, KML, KMZ and GeoJSON, reads FIT and TCX, writes CSV stats, with a tested format matrix; import by Open with, Share or the Plan tab, with a map preview, duplicate warnings and all-or-nothing saving; the Plan tab lists routes, recordings and places; export from routes, recordings, trail pages and long-distance stages; switching guide; offline POI search. Integration framework, MBTiles and trail clean-up move to 14B. Room v10. APK: `dist\session-14a-debug.apk`. |
| 14B. Integration framework, MBTiles and trail clean-up | ✅ Done (Dec 3, 2026), emulator-verified | MBTiles raster maps as layers (picker or Open with; offline; Your maps list); `:core:integration` with providers, consent records, Keystore-encrypted sign-ins, a WorkManager sync queue and duplicate detection, plus a debug test service; Profile → Connected apps; trail copies and split pieces merged in the pipeline with aliases for old IDs (all 51 states rebuilt and published, 12,382 merged); flyover position dot; POI banner moved off the Explore map. Room v11. Wanderer deferred. APK: `dist\session-14b-debug.apk`. |
| 15. Waypoints and snap-to-trail | ✅ Done (Dec 3, 2026), emulator-verified | BRouter vendored (MIT) and routing on the phone; trails, roads-and-tracks and straight-line legs; route editor with tap, drag, long-press, undo/redo, reverse and Edit for saved routes; routing data mirrored for the US (92 tiles, 1.79 GB) and downloaded with offline maps or on demand; Offline tab routing section. Room v12. Finger drawing moved to 15B. APK: `dist\session-15-debug.apk`. |
| 15B. Draw a route with a finger | ✅ Done (Dec 3, 2026), emulator-verified | A pencil button in the route editor turns on draw mode. A finger's line is cut into waypoints about 250 m apart; each stretch is routed and kept only where it follows the drawing (within 60 m), otherwise it stays as drawn. One undo removes a whole sketch. Also: states' trails download automatically where you browse. APK: `dist\session-15b-debug.apk`. |
| 16A. Elevation profile and stats | ✅ Done (Dec 3, 2026), emulator-verified | Profile from the elevation tiles for every route (editor and route page) with scrubbing linked to the map; distance, climb, descent, high, low and moving time with Relaxed, Average or Brisk pace; steepness colouring on the maps and chart; rename, duplicate and reverse. Royal Arch: 3.65 mi and 1,521 ft out and back, within 5% of OnX but 9% above the common 1,400 ft. Warnings moved to 16B. APK: `dist\session-16a-debug.apk`. |
| 16B. Difficult-section warnings | ✅ Done (Dec 3, 2026), emulator-verified | Scrambles (SAC T3+), via ferratas, faint paths and fords from BRouter's way tags (saved per leg, Room v13), very steep stretches from the profile and stream crossings from the POIs, listed with distances and marked on the map in the editor and on route pages. Bear Peak to South Boulder Peak lists the T3 section at 0.6 mi; the Boulder Creek Path lists none. APK: `dist\session-16b-debug.apk`. |
| 17A. Multi-day stages and GPX | ✅ Done (Dec 3, 2026), emulator-verified | Days on route pages: even splits by moving time that snap to nearby campsites and shelters, or end a day at a listed stop; each day's stats, profile, night stop and water; days kept through edits. GPX/KML export with a track per day and night stops as waypoints, valid against the GPX 1.1 schema; re-imports as the same route, days and night stops. Share a single day. Alternates, mile markers and resupply moved to 17C. APK: `dist\session-17a-debug.apk`. |
| 17B. Generate a Hike | ✅ Done (Dec 3, 2026), emulator-verified | Loops of a chosen length (slider, 1–25 mi) from my location, a long-press, a POI or a trail page, from our own loop builder on the Session 15 router: a trail in reach is walked to and followed, otherwise a neighbourhood loop, within 10%. Try another, hiking or walking, profile, stats and POIs along; saves as a route. Works offline in downloaded areas. Running and stroller profiles and town POIs deferred. APK: `dist\session-17b-debug.apk`. |
| 17C. Long-distance extras | ✅ Done (Dec 3, 2026), emulator-verified (miles hidden); PCT, AT, CDT and JMT miles calibrated Dec 12 (the PCTA's centerline, the NPS's mile points, the Forest Service's CDT centerline and JMT itinerary miles), live once the routes file is rebuilt | Resupply towns on long-distance routes with their post office, grocery, lodging and bus stop (AT 118, PCT 25, CDT 12), and the CDT's 11 alternates on the map, from an extended US POI store. Trail miles built but hidden until calibrated to landmark miles (OSM's PCT runs ~31 mi short in southern California). Routes file republished. Room v14. Everyday places for ordinary trails moved to 17D. APK: `dist\session-17c-debug.apk`. |
| 17D. Everyday places on ordinary trails | ✅ Done (Dec 4, 2026), emulator-verified | Bus stops, convenience stores, restaurants and cafés and parks near trails in the state files, on the new "Around town" chip, trail pages and generated loops; lodging and towns now only on long-distance routes. 51 state files republished (63.8 MB, +8%). APK: `dist\session-17d-debug.apk`. |
| 18A. GPS recorder | ✅ Done (Dec 4, 2026), emulator-verified (battery test needs a phone) | Record tab: a foreground location service that saves every point as it arrives, with Pause, Resume and Stop in the notification; GPS noise filter, auto-pause, barometer blended with GPS for climb; live distance, moving time, pace, climb and a Navigation panel; High accuracy or Battery saver; weak or lost GPS shown on the map; first-run welcome and staged permissions with a battery-optimisation prompt; survives an app kill and a reboot (offers to resume, shows the gap). Field markers, coordinate formats, compass, widget and tile move to 18B. APK: `dist\session-18a-debug.apk`. |
| 18B. Field tools | ✅ Done (Dec 4, 2026), emulator-verified (compass direction needs a phone) | Field markers while recording (Water dry, Car parked, Check on return or a note), saved at once, shown on the live map and the recording's page, exported as GPX waypoints (Room v15); coordinates in decimal, DMS, UTM or MGRS everywhere they show, tap to copy (checked against PROJ and GeoTrans); a compass with true or magnetic north from the World Magnetic Model; a home-screen widget and a quick-settings tile to start, pause and stop. APK: `dist\session-18b-debug.apk`. |
| 19A. Health Connect and activity files | ✅ Done (Dec 4, 2026), emulator-verified (watch data needs a phone) | Hikes go to Health Connect as hiking workouts with distance, climb, estimated calories and (opt-in) the route; a watch's heart rate and steps come back onto the hike; other apps' walks, hikes and runs import as recordings; permissions asked only when switched on, with a rationale screen; a which-apps-share-what table; FIT and TCX export of recordings (checked with fitdecode and Garmin's schema); body weight for calories; privacy policy and Play data safety notes. Room v16. Bluetooth heart-rate straps, the Physical panel and Strava move to 19B. APK: `dist\session-19a-debug.apk`. |
| 19B. Heart-rate straps, the Physical panel and Strava | ✅ Done (Dec 4, 2026), emulator-verified with a pretend strap and a local Strava fake; a real strap, the deployed sign-in service and real Strava need the owner's setup and phone | Bluetooth heart-rate straps (standard Heart Rate Service) paired in Connected apps, live on the Record tab and saved on each point; a Physical panel (heart rate, zone, average and max, calories, steps, cadence, resting time, effort); max heart rate on Profile; the phone's step counter; Strava: sign in through our sign-in service (Cloudflare Worker, not yet deployed), each finished hike uploaded once as FIT through the sync queue, "Send to Strava" and "View on Strava" on the hike page, everything from Strava deleted on disconnect. Room v17. APK: `dist\session-19b-debug.apk`. |
| 20A. Follow a route and off-route alerts | ✅ Done (Dec 4, 2026), emulator-verified in flight mode; the arrow's direction and the alerts in a pocket need a phone | Start hike on trail, route and recording pages (join the line where you are, walk it from the other end, or directions to the start); follow mode on the Record tab with what's left, time to finish, ETA and the next waypoint; off-route and back-on-route alerts (distance and time set on Profile, sound and vibration, screen off) with an arrow and a dashed line back to the line; back to start; go to a point (markers, places, nearby POIs, typed coordinates); share my position. APK: `dist\session-20a-debug.apk`. |
| 20B. Readiness check, cues and grids | ✅ Done (Dec 5, 2026), emulator-verified in flight mode; the screen waking and the voice in a pocket need a phone | "Ready for no signal?" on trail and route pages and before Start hike: maps, elevation, routing data and POIs along the line, gaps in amber on the map, one tap to download them, forecast and closures "not in the app yet"; junction cues from the downloaded trail network, only where the line is matched to it, with trivial junctions left out; difficult sections repeated ahead; the elevation profile ahead with your position; spoken cues offline; a battery-saving screen; UTM / USNG grid lines drawn on the phone, and coordinates typed in any format. APK: `dist\session-20b-debug.apk`. |
| 21A. Weather, alerts and freshness | ✅ Done (Dec 5, 2026), emulator-verified with live NWS data and in flight mode; the barometer trend needs a phone | A weather card on trail and route pages: NWS hourly forecast (temperature, feels-like, wind, rain or snow, humidity), active alerts along the line (tap for the NWS text), sunrise, sunset and daylight left worked out on the phone, the UV index (EPA, else a clear-sky estimate, labelled), and "watch for" wildlife reported near the trail in season; times shown in the place's own time zone. Saved with when each part was fetched, at map downloads and Start hike too; "Forecast and alerts" in the readiness check with its age; an Environment panel on the Record tab with the barometer's 3-hour trend and a falling-fast warning. "Alerts unavailable" after 3 hours unchecked, never "no alerts". APK: `dist\session-21a-debug.apk`. |
| 21B. Fire, snow, water and radar | ✅ Done (Dec 5, 2026), emulator-verified with live data and in flight mode; US trail files with unnamed trails published Dec 5 | Wildfire perimeters (NIFC), avalanche danger by zone (avalanche.org, shown only while each forecast is current, with its center, times, advice and link), SNOTEL snow, and gauges against their normal flow (USGS percentiles, "running high") along the line in a Fire, snow and water card on trail and route pages, each with its age; map overlays for satellite and snow cover (NASA GIBS, VIIRS NOAA-21), snow depth (NOAA NOHRSC), an animated radar loop (NOAA MRMS), wildfires and avalanche zones, each labelled with its time. Unnamed trails on public land, hiking trails beside it and unnamed tracks in parks are now trail records ("Unnamed trail near Keystone State Park", "Unnamed trail · Keystone Ancient Forest"), some named from USGS trail data, and paths drawn only on the Outdoors map can be tapped. Fire restrictions have no national source (not built). APK: `dist\session-21b-debug.apk`. |
| 21C. Winter map | 🔶 Built (Dec 5, 2026), emulator-verified on the Colorado map; US map 2026-12b and trail files 2026-12-05c published Dec 5; offline, 3D and dark mode are not yet checked on a device | A Winter base map from the Outdoors tiles: ski areas, downhill runs in US sign colours with lit runs glowing, lifts, groomed and ungroomed Nordic trails, skitour, snowshoe, sled and fat-bike routes, and lift stations, all named. Choosing it turns on slope shading and avalanche danger. Routes warn of avalanche terrain (30° or steeper for 50 m) from November to May. A Winter group of places: warming huts, yurts and sno-parks. A downloaded Outdoors area shows the Winter map too. There is no open US grooming report, so none is shown. APK: `dist\session-21c-debug.apk`. |
| 21D. Air quality and fire hotspots | ✅ Done (Dec 5, 2026), emulator-verified with live data and in flight mode; no API keys needed | Satellite fire hotspots (NASA FIRMS, VIIRS and MODIS, about the last day) and air quality (EPA's AirNow: the latest hour's contours and today's and tomorrow's forecasts) along the line in the conditions card, each with its time and age: detections within 25 mi with the nearest and the latest, the worst AQI category on the line in its official colour with EPA's advice, and the forecast for each reporting area crossed. Map layers for hotspots (red within 6 hours) and air quality, each tappable. One failing source no longer stops the others. APK: `dist\session-21d-debug.apk`. |
| 22. Live Locator | 🔶 Built (Dec 6, 2026); backend live, email-code and Google sign-in verified on a phone; share page live at share.ridgelinegps.com (Dec 6); the test walk is still to do | Accounts (email code; Google once its client ID is set), trip plans with a return time and an emailed overdue alert (free), and a live track while recording (Pro, checked on the server). The contact's page at share.ridgelinegps.com shows the status, route, trailhead, instructions and last position, refreshing every minute, with a GPX download. Supabase (Postgres with row-level security, pg_cron every 5 minutes, Edge Functions) and Resend; plans are deleted 7 days after their return time. Account deletion in the app. |
| 22B. Profile and first-launch sign-in | 🔶 Built (Dec 6, 2026); backend updated, and picture, name, bio and Pro work on a phone (Dec 6); the rest of the phone checks are still to do | Sign-in offered after the welcome, with "Continue without an account". Account and profile screen: picture, display name, bio, plan level (Free, Pro until a date, Lifetime), opt-in body stats backup, sign out, delete. Birth year, sex and height join weight and max heart rate on the Profile tab (on the phone). Also: "Plan a hike from here" on an unlisted path follows that path; downloaded trail files update daily on Wi-Fi. APK: `dist\session-22b-debug.apk`. |
| 22C. Trail name suggestions | ✅ Done (Dec 6, 2026), backend live; checked on the owner's phone (Dec 8) | "Suggest a name" on unnamed trails and "Suggest a name change" on named ones: the name, where it was seen, an optional link, note and sign photo; signed in only, 20 a day. Owner reviews with `names/suggestions.py`; accepted names go into `official_names.csv` and ship with the next trail build. APK: `dist\session-22c-debug.apk`. |
| 23. Hazard reports | 🔶 Built (Dec 6, 2026); backend live (hazards migration, delete-account and send-alerts redeployed Dec 6); needs a check on two phones | Press and hold the Explore map → "Report a hazard here": washout, closed, trees down, snow or ice, bear activity, fire or something else, how long it lasts (1 day to 1 month), a note and a photo. Amber "!" markers for everyone (no account needed to see them); tap for details, "Still there" / "It's cleared", report a problem, or take your own down. Reported hazards on trail pages. Works offline: a report waits on the phone and goes up with signal. 15 a day; 3 flags or 2 more clears than confirms hide a report. NPS closure alerts moved to 23F. APK: `dist\session-23-debug.apk`. |
| 23B. First aid | ✅ Built (Dec 6, 2026), checked on the owner's phone (Dec 8); guide text approved by the owner (Dec 9), still to be signed off by a qualified medical professional before release; trails rebuilt and published Dec 7 (2026-12-07) with hospitals, urgent care and rescue bases in all 51 regions | One tap from the map or the Record tab: a "Call 911" button (the right number by country, 112 elsewhere), your coordinates with copy and share, the nearest hospitals, urgent care, ranger stations and rescue bases with directions and call, and 13 offline guides. Works without signal. APK: `dist\session-23b-debug.apk`. |
| 23C. Historical Hikes and Treks | ✅ Done (Dec 7, 2026), checked on the owner's phone; the owner approved the 9 journeys (Dec 9) | An open-book button on the Explore map opens the collection: 9 real journeys from public-domain books under the eight categories they cover, searchable by title, author or place and filtered by how they travelled. Each journey's page has a map of the historic line (solid, dashed or dotted by how sure it is) with numbered story stops, the writer's dated passages with their chapters, a legend and the reason for each stretch, whose land it was, the source and its public-domain status, and "Walk it today": a route on today's trails, made on the phone and saved to your routes with the story stops as named waypoints, ready for Start hike. Every passage is checked word for word against the book by `tools/historic/build.py`. The journeys ship inside the app, so they work offline from the first launch. APK: `dist\session-23c-debug.apk`. |
| 23C1. Start hike and readiness fixes | ✅ Done (Dec 7, 2026), checked on the owner's phone | Start hike always opens the Record screen (after Stop and save it used to land back on the saved hike, recording out of sight). While a hike records, the button reads "Hike in progress, open it". The readiness check reads the saved trail list without the network and gives up after 6 seconds with a note. A recording with fewer than 2 GPS points shows a note instead of a greyed-out Start hike and an endless spinner. APK: `dist\session-23c1-debug.apk`. |
| 23C2. Map-first hiking screen | ✅ Done (Dec 7, 2026), checked on the owner's phone | While recording or following, the map sits above a stats sheet dragged, flicked or tapped between Map only (time, distance and a one-line cue), Peek (status, the next cue, 4 chosen stats, Pause and Stop) and Full (everything, plus choosing Peek's stats). The height and the stats are kept between hikes; TalkBack can move the sheet. APK: `dist\session-23c2-debug.apk`. |
| 23C3. Explore side panels and the zoom slider | ✅ Done (Dec 7, 2026), checked on the owner's phone | The Explore tools (First aid, Historical Hikes, Layers, Flyover) are a see-through panel on the left; it, the place chips and the trail list button each slide almost off the screen to a grip, tapped or dragged back, kept out of the Back gesture and remembered. Center on me stays bottom right. A one-thumb zoom slider on the right edge (push up to zoom in, down to zoom out, springs back; + and -) slides away to the right the same way. APK: `dist\session-23c3-debug.apk`. |
| 23C4. Profile, Settings and a fuller theme | ✅ Done (Dec 7, 2026), checked on the owner's phone | Profile is now just you: account, this year's and all-time totals, and shortcuts; a gear opens Settings in eight groups (Customize, Your body, Navigation and alerts, Maps and storage, Account, Privacy, Help, About). Tapping your dot, or "Coordinates of this spot" when you press and hold, shows the spot in all four coordinate formats with Copy, the GPS elevation and Share. Test Service is gone from Connected apps. The Map data page credits each source once. Route here and Save a place moved to 23D; one card style app-wide moved to Session 25. APK: `dist\session-23c4-debug.apk`. |
| 23D. Your hikes and saved things | ✅ Done (Dec 8, 2026), checked on the owner's phone | One search on the Plan tab across routes, hikes, places, saved trails and collections. New Trails tab (All, Wishlist, Done, sorting, a map of them) and Collections tab: add from any route, hike or trail page or pick several with press and hold; each collection has a map, totals, Download for offline and a zip of GPX files. Save as a route on a hike's page. Route here and Save a place in the map's press-and-hold menu. Database version 19. APK: `dist\session-23d-debug.apk`. |
| 23E. Backup and sync | ✅ Done (Dec 8, 2026), checked on the owner's phones | Settings → Backup and sync: a backup file (routes, hikes, places, saved trails, collections) saved anywhere Android's file picker reaches, including Google Drive, now or daily or weekly to a chosen folder (off by default, keeps the 5 newest); restore with a preview that only adds. Opt-in sync of the same things with the account. Account deletion web page at share.ridgelinegps.com/delete-account. Database version 20. APK: `dist\session-23e-debug.apk`. |
| 23F. Water reports, permits, links and park alerts | ✅ Done (Dec 8, 2026), checked on the owner's phone | Water reports (flowing, low, dry) on springs and taps, in the place sheet, "Along this trail" and long-distance stages, and from a hike's Water dry markers; a conditions summary card on trail and route pages; "Check permits on Recreation.gov"; share links that open in the app or a web page; NPS park alerts through the share Worker; hazard notices for Wishlist trails and ahead on a followed line. |
| 23G. Your hiking story | ✅ Done (Dec 8, 2026), checked on the owner's phone | Photos on a hike (camera on the Record tab, or picked and placed by time), export with photos, a hike timeline and a trip report image; Your map (heatmap, totals, trails done by state, Done list) and "Haven't been"; trail completion (90% within 30 m) on trail pages and long-distance routes; spoken waypoints and story stops; a journey's climb, progress and live map with old topo maps. Database version 22. APK: `dist\session-23g-debug.apk`. |
| W1. Product site and the rename | ✅ Done (Dec 9, 2026), checked on the owner's phone; the site is live at ridgelinegps.com | The app is now Ridgeline GPS: Outdoors, with the Outdoors badge as its launcher icon, Play icon and a new feature graphic. ridgelinegps.com: the product site (Outdoors, Pro, Offroad, MTB and iPhone coming soon) and the privacy policy page, in `website/`, ready for `npx wrangler deploy`. APK: `dist\session-w1-debug.apk`. |
| 23H. Smarter planning and getting back | 🟡 Built (Dec 9, 2026), checked on the emulator; phone check to do | "Follow my track back" retraces today's recording with gaps dashed and a "Track gap" note; Compare 2 to 4 routes or trails (one elevation chart, a table with the best marked, conditions); Good today for saved and nearby trails, and on each trail page. The app's Pro check now reads the account. APK: `dist\session-23h-debug.apk`. |
| W2. Trip report pages | ✅ Done (Dec 9, 2026), backend live; checked on the owner's phone (Dec 10): Picture, Link and Page with photos | "Share trip report": a picture, a free link with everything after "#", or a Pro page with up to 10 photos at share.ridgelinegps.com/h/`<id>`, kept until deleted, 3 problem reports hide it. New `trip_reports` migration, Worker upload, page and hourly cleanup. APK: `dist\session-w2-debug.apk`. |
| W3. Photo backup | ✅ Done (Dec 10, 2026), backend live; APK tested on the owner's phone (Dec 10); photos coming back on a second phone or after a reinstall not confirmed yet | Settings → Backup and sync → Photo backup (Pro, needs sync on): the original photos of finished hikes kept with the account in a private R2 bucket, 10 GB a member, Wi-Fi only unless mobile data is allowed, brought to the member's other phones; a deletion reaches the other phones; photos go with their hike, the account, or a year after Pro ends. Database version 23. APK: `dist\session-w3-debug.apk`. |
| W4. Your account on the web | ✅ Done (Dec 10, 2026), live; tested on the owner's phone, and Google sign-in on the website (Dec 10) | ridgelinegps.com/account: sign in with the app's account (email code or Google) and see what the phone has synced, read-only and to nobody else. Free: name, picture, totals and the Done list; Pro: hikes with maps, timelines and photos, routes, lists and Your map. Free sync keeps the first 100 hikes and 100 routes; what's past that stays a year after Pro ends. Also fixes blank maps on the share pages. APK: `dist\session-w4-debug.apk`. |
| W5A. Public profiles and the board | ✅ Done (Dec 10, 2026), deployed and checked by the owner | ridgelinegps.com/community: Ideas, Bugs and Questions with votes, photos, replies, status and the owner's tools; opt-in public profiles at `/u/<id>` with chosen totals; reports hide a post after 3; daily limits. Built on Supabase, one account with the app. App: Settings → Help → Send feedback. APK: `dist\session-w5a-debug.apk`. |
| W5B. Messages between members | ✅ Done (Dec 10, 2026), deployed and approved by the owner | ridgelinegps.com/messages: off until turned on, 18 and over, a first message is a request to accept, ignore or block; report sends us the latest 30 messages; an opt-in email that only says how many conversations have something new. App: Settings → Account → Messages. |
| W6. Historical journeys on R2 | ✅ Done (Dec 11, 2026), published and checked by the owner | The journeys file moved to maps.ridgelinegps.com with a manifest (revision 1, 9 journeys), so new journeys arrive without an app update; the app's own copy stays for first launch and an app update can't bring back older journeys. `publish.py journeys` checks every passage against its book before upload. |
| 24. Wear OS companion (first part) | ✅ Done (Dec 11, 2026), tested on the owner's Galaxy Watch9 | The watch shows and controls the hike the phone records: Start (opens a one-time screen on the phone so GPS is allowed), pause, resume, finish, markers and back to start; pages for the numbers, what's followed and a compass; heart rate from the watch on the track's points; off-route and turn buzzes; "Turn on Location on your phone" when it's off. The watch map, tile and complication are Session 24C. APKs: `dist\session-24-phone-debug.apk`, `dist\session-24-watch-debug.apk`. |
| 24C. Watch map, tile and complication | 🟡 Built (Dec 11, 2026), checked on the emulators; watch check to do | A map page on the watch (the route around you, your track and the places on it, zoom with the bezel), a tile with the hike's numbers and Start, and a watch face complication with what's left of the route. APKs: `dist\session-24c-phone-debug.apk`, `dist\session-24c-watch-debug.apk`. |
| 24B. Horizons | ✅ Done (Dec 12, 2026), checked on the emulator and by the owner | Pro. The camera's view with the names of the peaks you can see (hidden ones left out by line of sight over the elevation), a skyline to drag, turn and pinch into place, a compass strip, heights or distances, portrait and landscape; take, line up, save and share a photo. Works offline: area downloads with elevation now include elevation 60 km round them. APK: `dist\session-24b-debug.apk`. |
| 24F. The Outdoors map on the watch | ✅ Built (Dec 12, 2026), checked on the emulators and on the owner's Galaxy Watch9 (Dec 12: "looks great"); offline and battery checks to do | The watch's map shows the Outdoors map (dark) under the route and track, drawn on the phone from its downloads or online and sent straight to the watch while the map page is on screen. "Map on your watch" in Settings → Maps and storage, on by default, turns it off to save battery. Also fixed: the phone's scale bar read about 2.6 times too long. Replaces Session 24E. APKs: `dist\session-24f-phone-debug.apk`, `dist\session-24f-watch-debug.apk`. |
| M1–M3. Snow today, fire history and night sky | ✅ Built (Dec 13, 2026), checked on the emulator; night sky published Dec 13; the snow and burns workflows' first runs and the phone checks are the owner's | Our own SNODAS snow grid along trails and routes, MTBS and NIFC burns crossed by a trail, and a night-sky band with tonight's moon. |
| L1. More long-distance routes (US) | ✅ Built (Dec 13, 2026); published by the next monthly rebuild | 49 more routes (54 in all, 3.8 MB), including the Colorado Trail, the North Country Trail and the Western Rim Trail built from waypoints. |
| H01–H15. The full Historical Hikes collection | ✅ Done (Dec 13–15, 2026); each publish checked by the owner | 84 journeys (75 Pro) across the 13 categories, the historic routes and the periodicals, each with a walk-it-today route; deferred works listed with reasons; memorials on hold (owner). |
| D01. Tides for coastal hikes | ✅ Done (Dec 15, 2026); the owner publishes the tide file | NOAA tide predictions worked out on the phone, offline, with tide-limited sections on coastal routes. |
| D02. More place names from GNIS | ✅ Done (Dec 15, 2026); the next monthly rebuild publishes it | 31,620 new named places from USGS GNIS across the US (of GNIS's 114,083), before the near-trail rule. |
| D03. Guardian (alerts where you are) | 🟡 Built (Dec 15, 2026), checked on the emulator with live data; the battery and data measurement on a phone and the Play declaration are the owner's | Guardian Lite: an hourly check of the area around you (10 or 25 mi) for NWS warnings, new or growing fires, hotspots, unhealthy air and flooding rivers, one notification each. APK: `dist\session-d03-debug.apk`. |
| D04. Resupply towns and nearest services | ✅ Done (Dec 16, 2026); the next monthly rebuild publishes it | Groceries, outfitters, gas stations, post offices and urgent care OSM lacks, from Overture Maps Places: in Colorado 1,290 places added before the near-trail rule, including 73 urgent care. APK: `dist\session-d04-debug.apk`. |
| D05. Public access to trailheads | ✅ Done (Dec 16, 2026); the owner publishes the first overlay | Forest Service and BLM MAPLand easements as an offline overlay: 24,875 Forest Service and 4,926 BLM easements, named by road or trail only (never landowners), with BLM's restrictions in plain words; kept out of routing. APK: `dist\session-d05-debug.apk`. |
| D06. Wikipedia summaries | ✅ Done (Dec 16, 2026); the next monthly rebuild publishes it | The opening of a place's, trail's or long-distance route's English Wikipedia article, offline, with its credit and link (CC BY-SA 4.0). In Colorado 339 places and 5 trails; no lakes yet. APK: `dist\session-d06-debug.apk`. |
| X1. Forest Service roads and trails (FSTopo) | 🟡 Built (Dec 16, 2026), checked on the emulator in Pike National Forest; the owner publishes the first overlay and checks a second forest and an area download | National Forest System roads and trails with their numbers, from the Forest Service's public-domain EDW data (not the HERE-based Forest Service Basemap): 170,794 roads and 74,535 trails, 182.6 MB, offline with area downloads. |
| X2. GeoPDF map import | 🟡 Built (Dec 16, 2026), checked on the emulator with a US Topo, an FSTopo quad and the Pike and San Isabel forest map; a check on a real phone is on the owner's list | US Topo, FSTopo and forest or park map PDFs (ISO 32000 or OGC GeoPDF) drawn on the phone into a map layer with the margins cropped, shown in Your maps and offline. APK: `dist\session-x2-debug.apk`. |
| X4. Group hiking and location sharing | 🟡 Built (Dec 16, 2026), checked on the emulator with a pretend group; migration pushed (Dec 17); the owner deploys the share Worker and tries it with three phones | A group on the same hike sees each other on the map and in a list, with "fallen behind" and regroup notices; joining free, starting Pro; positions only to the group, deleted when the hike ends. APK: `dist\session-x4-debug.apk`. |
| X9. AI route generation | 🟡 Paused on Android and the website (Dec 18, 2026) | Implementation retained for a future pilot. The public endpoint is disabled; no paid requests can start. The private parser and quota database remain configured. |
| SP1. State park links | ✅ Done (Dec 20, 2026), emulator-verified for Oklahoma; all 50 states checked | Trail pages in state parks show the state's agency, site, booking and fees links, offline. 43 states checked by script and 7 by the owner in a browser. Campgrounds left out: the app can't tell which are in state parks. |
| SP2. National park visitor centers and campgrounds | ✅ Done (Dec 20, 2026), emulator-verified at Padre Island in flight mode; the first monthly run publishes to R2 | 714 visitor centers and 662 campgrounds from the NPS API, offline: hours, holiday closures, first-come sites, water and the rest. 519 campgrounds matched to Recreation.gov and shown once. APK: `dist\session-SP2-debug.apk`. |
| SP3. Opening hours and missing shops in resupply towns | ⏳ To do (added Dec 20, 2026), after SP2 | Post office and shop hours, and shops D04 misses, from All the Places (CC0), in the existing monthly build. |

**How to use this sheet:** work through one session at a time, in order, directly on `main`—no feature branches, merges or pull requests. At the end of each session, run `.\gradlew.bat assembleDebug` and provide `app\build\outputs\apk\debug\app-debug.apk` so I can install and try it before moving to the next session. Update a session's status when its "Done when" checks pass.

**Checklist for every session:**

1. Start from an up-to-date `main` (no feature branches)
2. Read this session's goal and "Done when" before writing code
3. Build, run unit tests, install on a real phone
4. Test the offline case in flight mode wherever it applies
5. Tick the tasks here, note anything deferred, commit to `main` and let CI build the signed APK
6. Add the session's checks to `docs/testing.md` (the owner's retest list), and anything that needs permission, a licence or an approval to `docs/permissions.md`

**Getting builds onto your phone:** CI (Session 4) produces the signed APK. You can also build locally with Android Studio. If your project folder is connected to this chat through the desktop app, Claude can run the Gradle build on your computer.

## Tech stack and architecture

The app is native Kotlin with an offline core. Maps, routing, trails and recordings all live on the device, and the backend is only for sync, sharing and community data.

| Layer | Choice | Why |
| --- | --- | --- |
| Language / UI | Kotlin, Jetpack Compose, Material 3 | Current Android standard; shares UI code with Wear OS Compose |
| Architecture | MVVM + unidirectional state, Kotlin coroutines/Flow, Hilt DI | Testable, matches Google's guidance |
| Maps | MapLibre Native Android (vector + raster, offline regions, 3D terrain) | Open source, no per-load fees, supports any tile source |
| Tiles | No tile hosting in v1: USGS National Map tile services (topo, imagery, hillshade, elevation) as the base, with trail lines and POIs drawn as GeoJSON from our own trail API | Free public-domain sources; vector tile hosting decided later |
| On-device DB | Room (SQLite) + FTS for search; GeoPackage/MBTiles for tile packs | Offline search and storage |
| Routing / snapping | BRouter (offline, hiking profiles) on-device; GraphHopper or Valhalla server as an online fallback | Snap-to-trail must work with no signal |
| Elevation | USGS 3DEP, sampled on-device | Profiles and gain/loss offline |
| Location | FusedLocationProvider + a foreground service (type `location`) | Reliable recording with the screen off |
| Background jobs | WorkManager | Tile downloads, sync, retries |
| Backend | Supabase (Postgres + PostGIS, auth, storage, realtime) or Firebase | Accounts, sync, Live Locator, hazard reports |
| Wear OS | Compose for Wear OS + Data Layer API + Health Services | Companion map, stats and heart rate on the wrist |
| Health and fitness | Health Connect, Bluetooth LE Heart Rate Service, Strava API | Hikes reach the user's health apps; live heart rate |
| Integrations | `:core:integration` (provider framework, consent, Keystore-encrypted credentials, WorkManager sync queue) and `:core:interop` (file formats) | Add services without touching the core |
| Weather | NWS API, AirNow, EPA UV, NIFC, USGS water data; cached for offline | Free US public sources |
| Build / CI | Gradle Kotlin DSL, version catalogs, GitHub Actions, signed release AAB + APK | Repeatable signed builds |

**Module layout:** `:app`, `:core:model`, `:core:data`, `:core:database`, `:core:location`, `:core:ui`, `:core:integration`, `:core:interop`, `:core:watch`, `:feature:map`, `:feature:trails`, `:feature:planner`, `:feature:record`, `:feature:offline`, `:feature:safety`, `:feature:profile`, `:wear`.

Check each library's current stable version in Session 1 and pin it in the version catalog.

## Data and licensing reality check

v1 is US-only and runs entirely on free sources. US federal maps, elevation, imagery and trail data are public domain, so v1 needs no tile hosting and no paid licences. Don't use the openstreetmap.org tile servers in the app: their usage policy forbids bulk downloads for offline use.

| Source | What it gives | Access | Plan |
| --- | --- | --- | --- |
| USGS US Topo + Historical Topographic Map Collection | Current and historic US topo quads | Public domain | v1 base topo and historic overlay |
| USGS 3DEP | US elevation (10 m, 1 m lidar in places) | Public domain | v1 profiles, hillshade, 3D |
| USDA NAIP | US aerial imagery | Public domain | v1 satellite-style layer |
| PAD-US (USGS) | Public land boundaries and managing agency | Public domain | v1 public lands layer |
| USFS, NPS and BLM trail datasets | Official trail lines and trailheads | Public domain | v1: cross-check OSM to mark trails verified |
| OpenStreetMap data | Paths, hiking routes, POIs | Open (ODbL: attribution + share-alike on the database) | v1: imported into our trail API, not loaded from OSM tile servers |
| Recreation.gov RIDB API | Campgrounds, permits, facilities | Free with an API key | v1 permit and campsite info |
| iNaturalist observations, via GBIF | Wildlife and plant sightings, with dates | Free; each observation and photo has its own licence (CC0, CC BY or CC BY-NC) | v1: species near each trail, fetched in the Session 10B pipeline. Names, counts and seasons are facts; photos only if CC0 or CC BY, with credit |
| NPS alerts API, NIFC fire perimeters | Closures and active wildfires | Public | v1 safety overlay and alerts |
| NRCan Toporama, CanVec, Parks Canada data | Canada topo, vector, trails | Open Government Licence – Canada | Later: Canada release |
| INEGI (Mexico) | Topo and elevation | Free use with attribution (verify current terms) | Later: Mexico release |
| Ridgeline Outdoors (our own vector map) | Outdoor base map built from OSM, with our trail and POI schema | ODbL data: credit "© OpenStreetMap contributors"; our tiles are a produced work | v1: Sessions 9A–9B, hosted on Cloudflare R2 |
| Purple Lizard Maps, commercial satellite, tile providers | Specialty maps, imagery, hosted vector tiles | Paid | Later: paid sources, through Session 9B's entitlements |

**The "130,000 verified trails" target** is a content goal, not a launch number. v1 imports OSM hiking routes for the US, then matches them against USFS, NPS and BLM data. Matches start as agency-verified; the rest go through a community review workflow.

**Decisions:**

- **Launch region:** US in v1; Canada and Mexico later.
- **Budget:** free sources first; paid sources (satellite outside the US, licensed maps) are a later addition. Updated Nov 29: paying for hosting, licences and services is fine wherever it gives the Pro version real commercial value.
- **Business model (Nov 29):** a free basic app plus a paid Pro version; which features are Pro is decided later. Licensing treats the whole app as commercial, free tier included: no material with a non-commercial (NC) licence anywhere, and every source's attribution terms are followed.
- **Hosting (Nov 29):** Cloudflare R2 for our map files and, later, trail files (no egress fees; a US map costs well under $1 a month).
- **Tiles:** no self-hosting and no tile provider to start. v1 uses USGS tile services plus our own trail API; revisit before the Canada release or if USGS services prove too slow.

## Integrations

- The aim is to make Ridgeline GPS the hub for a hike, an offline-first navigation and expedition platform rather than another tracker. Integration work starts in Phase 3.

**Rules for every integration:**

- **Offline-first.** Navigation, recording and maps never depend on an integration. An integration that is down or offline queues its work and retries.
- **Opt-in.** Each integration is off by default, switched on separately in Profile → Connected apps, and asks only for the permissions it needs.
- **Credentials are encrypted** (Android Keystore). Health data leaves the device only where the user sends it, and never goes into crash reports.
- **Files first.** A file format works with every app that supports it, without an API or partnership, and stays free.
- **One framework.** Every service is an `IntegrationProvider` in `:core:integration`, so adding one doesn't change the core app.

Not every service has an open API. Some need partner approval, commercial agreements or fees, so v1 uses file exchange or Health Connect for those. Check each service's current terms in the session that adds it.

| Area | v1 (session) | How | After v1 |
| --- | --- | --- | --- |
| Files | GPX, KML/KMZ, GeoJSON, FIT, TCX, CSV, MBTiles (14, 17, 19) | `:core:interop` readers and writers; GeoPDF import (X2) | |
| Other hiking apps | AllTrails, Gaia GPS, Komoot, Wikiloc, onX, CalTopo, OsmAnd, Outdooractive; Google Earth (14) | File import and export (none of these needs an API) | Komoot partner API |
| Google Maps | Directions to the trailhead (12, 20) | Navigation intent | |
| Health | Health Connect, and through it Samsung Health, Fitbit, Garmin Connect, COROS, Suunto, Polar Flow, Zepp, WHOOP and MyFitnessPal (19) | Health Connect API: the default for every app that syncs with it | Apple Health (with iOS) |
| Fitness platforms | Strava (19), which doesn't use Health Connect for this | OAuth API; app review before public release | Direct partner APIs only for what Health Connect can't do (e.g. pushing routes to Garmin or COROS devices) |
| Sensors and watches | Bluetooth heart rate (19); Galaxy Watch and Pixel Watch (24) | BLE Heart Rate Service; Wear OS Health Services; Bluetooth environmental sensors (X3, later) | Garmin Connect IQ, Apple Watch |
| Weather and environment | NWS forecasts and alerts, AirNow, EPA UV, NIFC wildfires, USGS stream gauges, sunrise/sunset, barometer (13, 18, 21) | Free public APIs, cached for offline | Avalanche.org, OpenWeather/Windy outside the US |
| Safety | Live Locator (22), hazards (23), Guardian (D03, X7, X8), group hiking (X4), SOS text (X8) | Our backend; public alert feeds (NWS, USGS, FEMA) | Garmin inReach, what3words |
| Backup | Any document-provider app: Google Drive, Dropbox, OneDrive, Nextcloud (23) | Android's file picker (Storage Access Framework) | Self-hosted WebDAV sync, Proton Drive |
| Field journal | | | iNaturalist, eBird, Seek, Merlin, PeakFinder, Geocaching |

## Completed sessions

Everything from here to "Still to do before release" is built: Phases 1 to 5, Phase 6 so far, the website (W1–W6), the Historical Hikes collection (H01–H15) and D01–D03. What's still to check on a phone is in the Progress table and in each session's notes.

## Phase 1: Foundation (Sessions 1–4)

By the end of Phase 1 you have a signed APK that installs, opens to a placeholder map screen, and builds cleanly in CI.

### Session 1: Project setup

**Goal:** a multi-module Android project that builds.

- [x] Pick the package ID (e.g. `com.yourname.trailmaster`), min SDK 26, target the latest SDK
- [x] Create the Gradle Kotlin DSL project with a version catalog and the module layout above
- [x] Add Compose, Hilt, Room, coroutines, MapLibre, WorkManager dependencies
- [x] Set up the git repo, `.gitignore`, README, licence

**Implemented:** `com.jamesellette.trailmaster`, all 14 modules, Gradle Kotlin DSL, Gradle 9.9.3 wrapper, and pinned dependencies in `gradle/libs.versions.toml`. Android modules use AGP built-in Kotlin; debug builds use the `.debug` application ID suffix. The repository has a `.gitignore`, README, `.gitattributes`, and proprietary `LICENSE`. Verified: `.\gradlew.bat assembleDebug` passes, and the debug APK installs and launches on an API 37 emulator. A real-phone install remains optional follow-up.

**Delivers:** an empty app that runs on a device or emulator.
**Done when:** `.\gradlew.bat assembleDebug` passes and the app launches on a device or emulator.

### Session 2: Architecture skeleton

**Goal:** the bones every feature plugs into.

- [x] Domain models: `Trail`, `Route`, `Stage`, `Waypoint`, `Poi`, `Recording`, `TrackPoint`, `OfflineRegion`, `Hazard`
- [x] Room database, DAOs and migrations strategy
- [x] Repository interfaces + Hilt modules
- [x] Navigation graph with bottom bar: Explore, Plan, Record, Offline, Profile

**Implemented:**

- `:core:model`: all nine models plus `GeoPoint`, `BoundingBox` and the enums (difficulty, land manager, verification status, POI category and others). Includes `PolylineCodec`, which stores lines as compact encoded polylines at about 0.1 m precision.
- `:core:database`: Room database at version 1 with 10 tables. That includes a trail full-text search table that Room keeps in sync automatically, so search already works offline (needed in Session 11). Track points are saved one row per GPS fix, and there is a lookup for unfinished recordings, both ready for Session 18's crash recovery. Deleting a route or recording also deletes its waypoints, stages or track points. The schema is exported to `core/database/schemas/`.
- Migrations strategy: bump the version on every schema change, use Room's automatic migrations where possible and hand-written ones in `Migrations.ALL` otherwise. Never wipe the database to upgrade, because it holds user recordings that exist nowhere else.
- `:core:data`: six repository interfaces with on-device Room implementations, wired up by a Hilt module that also supplies an injectable `Clock`. Search text is cleaned up before it reaches the full-text index.
- Navigation: type-safe routes and a Material 3 bottom bar in `:app`. Each tab is an empty screen with a ViewModel that reads live data from its repository.
- Tests: 14 DAO tests (Robolectric), polyline and search-query unit tests, and an instrumented `NavigationTest` that opens every tab.

**Deferred:** an elevation profile column for route lines (Session 16, as a schema migration).

**Delivers:** navigable empty screens backed by a real database.
**Done when:** unit tests for DAOs pass; every tab opens.

### Session 3: Design system

**Goal:** an outdoor-ready look that reads in sunlight and with gloves.

- [x] Colour tokens (light, dark, high-contrast), type scale, spacing
- [x] Big touch targets (min 48 dp), one-handed reach for record controls
- [x] Core components: stat tile, trail card, elevation chip, difficulty badge, bottom sheet
- [x] Units setting wired through a formatter: imperial by default, with a metric option

**Implemented:**

- **Theme (`:core:ui/theme`):** `TrailMasterTheme` with four fixed colour schemes: light, dark, light high-contrast and dark high-contrast. The palette is forest green, trail amber and water blue. Wallpaper-based colour is deliberately off, so map overlays look the same on every phone. Extra colour tokens cover difficulty, recording and elevation gain/loss. The `ContrastTest` unit test checks every text/background pair: at least 4.5:1 in the standard themes and 7:1 in high contrast.
- **Type and spacing:** Material 3 type scale with heavier titles and labels, plus stat styles with even-width digits so live numbers don't jitter. A 4 dp spacing grid, and touch targets of 48 dp minimum, 64 dp large and 88 dp for the main record button.
- **Units:** `UnitFormatter` in `:core:model` handles distance (switching to ft/m for short distances), elevation, pace, speed and durations. Imperial is the default. The choice is saved with DataStore (`UserPreferencesRepository`) and applied everywhere through the theme.
- **Settings:** the Profile tab now has Units (imperial/metric), Theme (system/light/dark) and High contrast ("sunlight mode"). Changes apply immediately and survive restarts. The window background follows day/night, so there's no white flash at launch.
- **Components (`:core:ui/component`):**
  - `StatTile`: medium and large sizes.
  - `TrailCard`: name, verified tick, land manager, distance, trail shape, gain and difficulty.
  - `ElevationChip`: elevation gain and loss.
  - `DifficultyBadge`: colour plus 1–4 pips, so it doesn't rely on colour alone.
  - `TrailMasterBottomSheet` and `BottomSheetBody`.
  - `RecordControls`: an 88 dp main button in the thumb zone and a 64 dp stop button off to the side.
  - Each component has a screen-reader description, and all text is in `strings.xml`, ready for translation.
- **Previews:** `DesignSystemGallery` previews in light, dark, both high-contrast themes, metric and 1.5× font size. `GalleryScreenshotTest` renders each gallery section on a device in each theme and saves PNGs.
- **Tests:** formatter, preferences, contrast, and an instrumented check that switching units changes what's shown.

**Deferred:** `RecordControls` isn't on the Record tab yet; it gets wired up with the recorder in Session 18. The empty tab screens from Session 2 still have some hard-coded English text, to move into string resources before Session 24.

**Delivers:** `:core:ui` with previews.
**Done when:** components render in light and dark in Compose previews.

### Session 4: CI, signing and release pipeline

**Goal:** every push produces a signed build.

- [x] Generate an upload keystore (keep the password; store CI secrets in GitHub Secrets)
- [x] Signing config read from environment variables, never committed
- [x] GitHub Actions on pushes to `main`: lint, unit tests, `assembleRelease` (APK) and `bundleRelease` (AAB)
- [x] Crash reporting (e.g. Firebase Crashlytics or Sentry) and a basic privacy policy page

**Implemented:**

- **Signing.** Upload keystore at `%USERPROFILE%\.android-keys\ridgeline-upload.jks` (PKCS12, alias `upload`, RSA 4096). [app/build.gradle.kts](app/build.gradle.kts) reads `RIDGELINE_KEYSTORE_FILE`, `RIDGELINE_KEYSTORE_PASSWORD`, `RIDGELINE_KEY_ALIAS` and `RIDGELINE_KEY_PASSWORD` from environment variables, falling back to `~/.gradle/gradle.properties` for local builds. Without them the release build is unsigned.
- **Release builds** use R8 (`isMinifyEnabled`, `isShrinkResources`), with line numbers kept for crash reports.
- **CI.** [.github/workflows/android.yml](.github/workflows/android.yml) runs on pushes to `main`: JDK 21, `lint test`, then `assembleRelease bundleRelease`. It verifies the APK signature and uploads the APK, AAB and reports as artifacts. The keystore comes from a base64 secret and is deleted afterwards.
- **CI secrets:** `RIDGELINE_KEYSTORE_BASE64`, `RIDGELINE_KEYSTORE_PASSWORD`, `RIDGELINE_KEY_ALIAS`, `RIDGELINE_KEY_PASSWORD`, `SENTRY_DSN`, and `SENTRY_AUTH_TOKEN` (org token, `org:ci`, for R8 mapping upload).
- **Crash reporting: Sentry** (org `ridgeline-gps`, project `ridgeline-gps-android`). Set up in [CrashReporting.kt](app/src/main/java/com/jamesellette/trailmaster/CrashReporting.kt) and started from `TrailMasterApplication` before Hilt. The DSN comes from `SENTRY_DSN`, so builds without it don't report.
  - Environment `debug` or `production`. Traces: 100% in debug, 10% in release. Logs and native tombstones are on.
  - Privacy: no screenshots, view hierarchy, Session Replay or default PII, and IP addresses are not stored. A test crash was confirmed in Sentry (RIDGELINE-GPS-ANDROID-1).
- **Privacy policy:** [docs/privacy-policy.md](docs/privacy-policy.md).
- **App icon.** Source art is [Icon/](Icon/).
  - Adaptive launcher icon: `mipmap-anydpi/ic_launcher.xml`. The art, without its drawn frame, sits in the 72 dp masked area over a sky-to-map gradient. It was checked with circle, squircle and square masks.
  - Play Store assets in [store/](store/): `play-icon-512.png` (hi-res icon) and `feature-graphic-1024x500.png` (a first draft).
- **Gradle runs on JDK 21** through [gradle/gradle-daemon-jvm.properties](gradle/gradle-daemon-jvm.properties). Robolectric now uses SDK 36.

**Build notes:** a local `lint test assembleRelease bundleRelease` passes. The signed release APK installs on the emulator and opens, and Profile settings save under R8. The emulator's older `com.jamesellette.trailmaster` install was signed with a different key and had to be uninstalled first.

**Delivers:** a signed release APK downloadable from CI.
**Done when:** the APK from CI installs cleanly on a phone and opens.

**Plan:** keep signing keys and passwords outside the repository; CI will receive credentials through GitHub Secrets. Configure CI for pushes to `main` only, and decide on crash reporting before writing the privacy policy. Keep the final application ID decision for Session 27, before the first Play upload.

**Deferred:**

- Hosting the privacy policy at a public URL (needed for Play in Session 27).
- Filling in the policy's contact email and effective date.
- Optional: per-ABI APK splits. The universal release APK is 52 MB because of MapLibre's native libraries; Play's AAB download is much smaller.

## Phase 2: Maps and offline (Sessions 5–9)

By the end of Phase 2 the map is the heart of the app and works with no signal. This is the most important phase: offline maps are the product promise.

### Session 5: Base map

**Goal:** a fast, smooth topo map with your location on it.

- [x] MapLibre map view in Compose, with USGS US Topo as the base layer and our trail overlay on top
- [x] Location permission flow (precise, while-in-use first) and a location puck with heading
- [x] Compass, scale bar, recenter button, attribution screen (USGS, OSM contributors)

**Delivers:** the Explore tab shows a live topo map.
**Done when:** the map pans at 60 fps on a mid-range phone and tracks your position.

**Implemented:**

- [TrailMap.kt](feature/map/src/main/java/com/jamesellette/trailmaster/feature/map/TrailMap.kt): MapLibre `MapView` in Compose, tied to the screen lifecycle. `TrailMapController` handles the camera, the location puck and trail data.
- [MapStyle.kt](feature/map/src/main/java/com/jamesellette/trailmaster/feature/map/MapStyle.kt):
  - Base map: USGS The National Map `USGSTopo` raster tiles. Tiles exist for zoom 0–16 (zoom 17 returns 404), and MapLibre enlarges them up to zoom 19.
  - Trail overlay: a GeoJSON source fed from Room (`trailsInArea` for the visible area), drawn with a white casing and coloured by difficulty. It's empty until trail data arrives in Session 10.
- **Location:**
  - asks for precise location, while in use only, the first time Explore opens
  - if the user chooses Approximate, a banner offers to switch to precise
  - the puck shows a heading arrow, from MapLibre's default location engine
  - on a fresh start the map centres on the first fix
  - the recenter button follows the user, zooming to trail scale; if location was denied, it asks again or opens system settings
- **Controls:**
  - compass at top right, shown when the map is rotated
  - scale bar in the user's units: 1, 2 or 5 × 10ⁿ, ft or mi (feet below ¼ mi), m or km
  - attribution sheet crediting USGS, OpenStreetMap contributors (ODbL, with a link) and MapLibre; MapLibre's own logo and "i" button are hidden
- The camera position survives tab switches and process death (`SavedStateHandle`).
- **Tests:**
  - unit: `ScaleBarTest` (6) and `MapStyleTest` (4)
  - instrumented: `ExploreMapTest` (2) checks the controls, the scale bar and every attribution
  - `NavigationTest` and `UnitsSettingTest` now pre-grant location so the dialog doesn't cover the screen

**Build notes:**

- **Emulator check:** opens centred on the user (mock location in Boulder, CO) at trail scale, with USGS trails and contours.
- **Emulator frame times while panning:** median 17 ms, 90th percentile 19 ms. That's an emulator, so confirm 60 fps on a real mid-range phone.
- **Simulating location:** `adb emu geo fix` didn't reach apps on this emulator, so use test providers: `adb shell cmd location providers set-test-provider-location fused --location LAT,LON`.

**Deferred:**

- Session 5 uses MapLibre's default location engine. Recording (Session 18A) uses the platform GPS provider rather than Play Services' fused provider.
- Drawing the map behind the status bar.
- Seeing real trail lines on the map needs Session 10's trail data.

### Session 6: Layers and layer switcher

**Goal:** switch between map types like a pro.

- [x] Layer registry: each layer has an ID, tile URL template, min/max zoom, attribution, licence flag, offline-allowed flag
- [x] Layers at launch: USGS US Topo, NAIP aerial, public lands from PAD-US (colour by agency), 3DEP hillshade, trail and POI overlay from our API (trails overlay in place; POIs and the API come later, see Deferred)
- [x] Scale-aware layers: auto-switch between two layers at a zoom threshold (e.g. a national overview at low zoom, US Topo quads up close)
- [x] Layer picker bottom sheet with previews

**Delivers:** a layer switcher.
**Done when:** every layer loads, shows its attribution, and swaps without a reload.

**Implemented:**

- [MapLayer.kt](core/model/src/main/java/com/jamesellette/trailmaster/core/model/MapLayer.kt): the layer registry (`MapLayers`). Each layer has an ID, base or overlay, tile bands (URL template, source min/max zoom, the zoom range it's drawn at), a short credit, a licence (`PUBLIC_DOMAIN` or `ODBL`), an offline-allowed flag (for Session 8) and an opacity. It lives in `core:model` so the offline module can use it.
- **Layers** (all US government open data, all fast pre-drawn tiles):

  | Layer | Kind | Source | Zooms |
  | --- | --- | --- | --- |
  | Topo | base | USGS The National Map `USGSTopo` | 0–16 |
  | Aerial | base | USGS The National Map `USGSImageryOnly` (USDA NAIP up close) | 0–16 |
  | Hillshade | overlay, 35% | USGS `USGSShadedReliefOnly` (3DEP) | 0–16 |
  | Public lands | overlay, 45%, scale-aware | PAD-US 3.0 `Fee_Manager` (all owners, by agency) to zoom 7, then `FederalManagementAgencies` (federal, by agency) from zoom 8 | 0–16 |
  | Trails | overlay | on-device database (OpenStreetMap, ODbL) | all |

- **Switching without a reload:** [MapStyle.kt](feature/map/src/main/java/com/jamesellette/trailmaster/feature/map/MapStyle.kt) builds every layer into the style, hidden. The switcher only changes visibility (`TrailMapController.applyLayers`), so the camera and loaded tiles stay; hidden layers fetch nothing.
- **Picker** ([LayerPicker.kt](feature/map/src/main/java/com/jamesellette/trailmaster/feature/map/LayerPicker.kt)): a layers button above the recenter button opens a sheet with "Map type" (one of) and "Overlays" (any of). Each has a preview thumbnail, and each layer that's on gets a one-line description. Previews are bundled WebP images made from real tiles of the Boulder foothills, so they work offline.
- **Credits:** a line at bottom left lists the credits for the layers that are on (e.g. "USGS · USGS PAD-US · © OpenStreetMap contributors"); tapping it opens the full "Map data" sheet, which credits every layer plus MapLibre. It replaces Session 5's ⓘ button.
- The choice is saved in preferences (`UserPreferences.mapLayers`) and survives restarts. Layers removed in a later version fall back to the defaults (Topo + Trails). Updates are one atomic DataStore edit, so quick taps aren't lost.
- **Tests:**
  - unit: `MapLayersTest` (4), new `MapStyleTest` cases (3) and new `UserPreferencesRepositoryTest` cases (3)
  - instrumented: `ExploreMapTest` now also switches base and overlays and checks the credit line follows (6 instrumented tests in all)

**Build notes:**

- **Sources tried and dropped:**
  - **3DEP 1 m lidar hillshade, drawn live** (`3DEPElevation/ImageServer`): beautiful (individual trails show), but each tile takes 5–16 s and the server times out under a map's parallel load. It belongs with the DEM work in Session 7.
  - **PAD-US 4.1, drawn live** (`edits.nationalmap.gov`): sharp and current, but it's USGS's editing server: about 4 s a tile zoomed out, and then it stopped answering altogether (60 s timeouts). Not fit for an app.
- **PAD-US 3.0 gap:** the hosted tiles that are pre-drawn up close cover federal land only, so state and local land (state parks, city open space such as Boulder's) shows when zoomed out but not past zoom 7.
- **Hosting:** the PAD-US tiles are hosted by USGS on ArcGIS Online (`services.arcgis.com/v01gqwM5QqNysAAi`); the rest are on `basemap.nationalmap.gov`.
- **Emulator checks:**
  - every layer loads, and switching keeps the camera where it was
  - public lands hands over from the overview to federal detail at zoom 8 with no failed tiles
  - the choice survives a reinstall
- **Emulator zoom tip:** adb taps are too slow to make a double-tap, but `adb shell input keyevent 23` (D-pad centre) zooms MapLibre in by one level.

**Deferred:**

- **PAD-US from our own tiles:** current PAD-US 4.x, every owner, at every zoom, served from our API (Session 10 or with the API), ideally as vector tiles so taps can show the managing agency.
- **POI overlay:** waits for POI data from the API.
- **3DEP lidar hillshade:** Session 7, alongside the terrain DEM.

### Session 7: 3D terrain and route flyover

**Goal:** see the ground ahead.

- [x] Terrain-RGB DEM source + 3D terrain toggle with tilt
- [x] Hillshade and slope-angle overlay (useful for steep or avalanche terrain)
- [x] Flyover preview: camera animates along a route line

**Delivers:** 3D mode and a flyover of any line.
**Done when:** flyover plays a sample GPX route end to end.

**Implemented:**

- **Why a WebView:** MapLibre Native for Android (13.8) has no 3D terrain yet; it's in progress upstream and only unofficial forks have it. Decision (Nov 29): the main map stays native, and the 3D view is a separate screen running the official MapLibre GL JS 6.20.0, bundled in the app (`feature/map/src/main/assets/maplibre-gl/`, BSD-3 licence included, no CDN). When MapLibre Native ships terrain, 3D can move back into the native map.
- **Elevation:** Mapterhorn open terrain tiles (Terrarium encoding, lossless WebP, 512 px, used to zoom 15; USGS 3DEP in the US, other open national datasets elsewhere; credit mapterhorn.com/attribution). Before the upgrade this was the AWS Terrain Tiles set; see `docs/data-upgrade-restore-notes.md`. Registry constants `MapLayers.TERRAIN_DEM_TILES`, `DEM_MAX_ZOOM`, `DEM_TILE_SIZE`.
- **3D screen** ([Terrain3DScreen.kt](feature/map/src/main/java/com/jamesellette/trailmaster/feature/map/terrain/Terrain3DScreen.kt), [Terrain3DMap.kt](feature/map/src/main/java/com/jamesellette/trailmaster/feature/map/terrain/Terrain3DMap.kt), [terrain3d.js](feature/map/src/main/assets/terrain3d/terrain3d.js)):
  - a terrain button on Explore opens it at the map's current position, tilted 60°, with 1.3× exaggeration and a sky; the tab bar hides
  - same layers as the 2D map (shared preference) with its own layer button; switching diffs the style, no reload
  - **security:** the page loads only from the app's assets (`WebViewAssetLoader`), has a strict Content-Security-Policy, can't navigate away, and has no file or content access; every tile request goes through the app's HTTP client, which adds the CORS header WebGL needs
- **Slope angle** (new overlay, from zoom 10): [SlopeShader.kt](feature/map/src/main/java/com/jamesellette/trailmaster/feature/map/terrain/SlopeShader.kt) computes slope from the elevation tiles on the phone (Horn's method, per-row pixel size) and colours avalanche bands: 27°, 30°, 35°, 45°, 60°+. [MapHttp.kt](feature/map/src/main/java/com/jamesellette/trailmaster/feature/map/terrain/MapHttp.kt) answers the reserved host `slope.ridgeline.invalid` without touching the network, for both the native map (MapLibre uses our OkHttp client) and the WebView. The same client adds a 150 MB disk cache for map tiles.
- **Hillshade:** Session 6's USGS hillshade overlay works in 3D too; the terrain itself is lit by GL JS.
- **Flyover:**
  - pick "Sample: Mount Sanitas" or open any GPX file (track or route points); the route drapes over the terrain with its length and climb
  - play swoops to the start, then the camera follows the line at 62° pitch, facing 250 m ahead with smoothed turns
  - pace is about 9 s per km (20 s–2 min), with 1×, 2× and 4× speeds; pause, replay, and a progress bar; dragging the map pauses it
- **Sample route:** [mount-sanitas.gpx](feature/map/src/main/assets/routes/mount-sanitas.gpx), the Mount Sanitas Trail in Boulder (OpenStreetMap way 73591190, ODbL), trailhead to summit ridge: 1.9 km, climbing 394 m, with elevations from the terrain tiles.
- **GPX reader** in `core:model` ([Gpx.kt](core/model/src/main/java/com/jamesellette/trailmaster/core/model/Gpx.kt)): tracks or routes, GPX 1.0 and 1.1, rejects DOCTYPE and external entities (XXE). Session 14's import engine builds on it.
- The 2D map now allows two-finger tilt.
- **Tests:**
  - unit: `GpxParserTest` (5), `SlopeShaderTest` (5)
  - instrumented: `FlyoverTest` opens 3D, loads the sample and plays it to "Finished" at 4× (about 16 s on the emulator); `ExploreMapTest` checks the new credit

**Build notes:**

- **WebView sizing gotcha:** `AndroidView` gives a WebView wrap-content height, which collapses the page's `height: 100%` to zero (blank map, no errors). Fixed with match-parent layout params and a fixed-position map div.
- **`.mjs` files:** served as `text/javascript` explicitly, or module scripts won't run.
- **Debug builds:** page console messages go to logcat (tag `Terrain3D`), and the page can be inspected with `chrome://inspect`.
- **Emulator checks:**
  - 3D terrain of Mount Sanitas and Dakota Ridge renders on the emulator's GPU
  - the flyover plays end to end
  - slope shows in 2D and 3D
  - switching layers keeps the route (a bug found and fixed in testing)

**Deferred:**

- **Offline 3D (Session 8):** the WebView doesn't read MapLibre Native's offline database, so offline regions must also store elevation tiles where the 3D view's proxy can serve them.
- **Trails overlay in 3D:** waits for Session 10's trail data.
- **3DEP 1 m lidar hillshade:** still not usable live (slow server). Better done by shading our own elevation tiles, like slope, once offline storage exists.
- **Flyover entry points:** a "Fly over" button on trail pages (Session 12, from the trail's stored geometry) and on planned routes.

**Later change (Dec 3, after Session 16B):**

- **Flyover speed:** long trails and long-distance stages flew far too fast. Flyovers were capped at 2 minutes however long the line, so a long stage could race past at many times the normal pace and look like a glitch.
  - **Pace:** the cap is gone. Every flyover now moves at the same pace, about 110 m of trail a second at 1×, with 20 seconds as the shortest.
  - **Speed menu:** the speed chip opens a menu of 0.25×, 0.5×, 0.75×, 1×, 2×, 3× and 4×, in place of cycling 1×, 2× and 4×.
  - **Checked on the emulator:** 0.25× on the Flagstaff Trail played 10% in 10 seconds, as expected.

### Session 8: Offline downloads

**Goal:** download maps and use them with no signal, for free.

- [x] Download modes: a trail corridor (route buffered by ~1 km) and a custom rectangle drawn on the map
- [x] Choose layers and zoom range; show the estimated size before download
- [x] WorkManager download with progress, pause/resume, retry, Wi-Fi-only option
- [x] Offline tab: list, size, last updated, delete, update
- [x] Respect each layer's offline-allowed flag and tile usage policy

**Delivers:** offline regions that survive app restarts.
**Done when:** in flight mode, a downloaded area renders fully at every downloaded zoom.

**Implemented:**

- **Design decision: our own tile store, not MapLibre's offline manager.** MapLibre's offline database only feeds the native map; the 3D view (a WebView) and slope shading (computed from elevation tiles) can't read it. Instead, [TileNetwork](core/data/src/main/java/com/jamesellette/trailmaster/core/data/offline/TileNetwork.kt) gives every renderer one HTTP client that answers downloaded tiles from the store first, so the 2D map, 3D and slope all work offline from the same download.
  - MapLibre stops asking for tiles when the phone is offline, so the app tells it it's always connected; downloaded tiles load from the store, and the rest fail fast. When a network returns, a quick off/on makes MapLibre retry at once.
- **Storage:**
  - tiles live in a separate `offline-tiles.db`, keyed by exact URL, so a tile shared by two regions is stored once and deleted only when no region needs it; "no tile here" answers (404) are stored too, so offline maps know
  - region rows stay in the main database, which moves to version 2 via a Room auto-migration (corridor line, elevation, Wi-Fi only, progress counts, last error), with a migration test
- **Planning** ([OfflinePlan.kt](core/model/src/main/java/com/jamesellette/trailmaster/core/model/OfflinePlan.kt)):
  - tile cover for rectangles and corridors (the route densified every 250 m, each piece padded by the buffer)
  - each layer band is downloaded only at the zooms where it's shown (e.g. public lands' national overview only below zoom 8); slope means elevation
  - the size estimate uses measured average tile sizes: topo 24 KB, aerial 27 KB, hillshade 9 KB, public lands 4–15 KB, elevation 95 KB
  - regions over 40,000 tiles are refused
- **Downloading** ([OfflineDownloadWorker.kt](core/data/src/main/java/com/jamesellette/trailmaster/core/data/offline/OfflineDownloadWorker.kt)):
  - a WorkManager foreground job (data-sync type) with a progress notification
  - progress is kept per tile, so pause, resume, retry, process death and reboots carry on where they stopped
  - tiles another region already holds aren't fetched again; "Update" fetches everything again
  - Wi-Fi-only uses an unmetered-network constraint
  - failures retry with back-off up to 5 attempts, then show "Download stopped" with the reason
  - **politeness:** 4 requests at a time, an app User-Agent, the tile cap, and only layers with `offlineAllowed` (all current layers are US government open data or open datasets)
- **UI:**
  - **Offline tab:** list with status (waiting, waiting for Wi-Fi, downloading %, paused, ready offline with date, stopped), progress bar, size and contents, and Show on map, Pause/Resume, Try again, Update and Delete (with confirmation)
  - **New download:** "Area on the map" shows a frame on Explore; you fit the area by moving and zooming, then Continue. "Along a route (GPX file)" and the 3D view's "Download for offline" make a 1 km corridor
  - **Download screen:** name, layers (starting from what the map shows), elevation, zoom range, Wi-Fi only, and a live size estimate
- **Tests:**
  - unit: `OfflinePlannerTest` (7), tile-store and corridor DAO tests, `MigrationTest` (1→2)
  - instrumented: `OfflineDownloadTest` downloads the sample corridor through the app, waits for "Ready offline", turns on airplane mode, and checks that every planned tile (topo z10–16, elevation z10–15) is served from the device

**Build notes:**

- **Manual flight-mode check:** I cleared MapLibre's cache and the HTTP cache so only the offline store remained, then turned on airplane mode.
  - The downloaded Boulder area rendered fully and sharply in 2D.
  - The 3D view showed the same area in full relief from stored elevation.
  - Outside the area, only lower-zoom tiles show, as expected.
- **Size check:** a 0.8 × 1.2 mi area with topo, hillshade, public lands and elevation at zoom 10–16 is about 3 MB and took about 15 s on the emulator.
- **Robolectric on Windows:** Room's migration helper needs its file-and-driver constructor there.
- **New permissions:** foreground service (data sync) and notifications. Downloads send no personal data, so the privacy policy needs no change.

**Deferred:**

- **"Download this trail":** the button on trail pages comes with Session 12.
- **Downloaded areas on the map:** outlining them waits for the readiness check (Session 20B).
- **Resizable frame:** the area frame is fixed; you move and zoom the map to fit. A frame with drag handles can come later if it's wanted.
- **Storage overview** (total space used, delete all) and automatic monthly update reminders.

### Session 9A: Ridgeline Outdoors map, part 1: pipeline, hosting and renderer

**Goal:** our own outdoor map, built from OpenStreetMap, hosted for pennies and readable offline. It's what makes the app look like no other.

Decided Nov 29: build our own vector map instead of licensing one first. Purple Lizard, National Geographic Trails Illustrated or a tile company may still come later, through 9B's entitlement slot.

- [x] Map build pipeline (a repeatable script, not hand steps): OSM extract from Geofabrik → Planetiler with our own YAML schema → one PMTiles file per region
  - **schema "Ridgeline Outdoors":** water, land cover and land use, protected areas and parks, roads by class, buildings (zoom 14+), places
  - **trails** with difficulty (`sac_scale`), surface, trail visibility, access, and membership in named hiking routes
  - **hiker POIs:** peaks and saddles with elevation, springs and drinking water, campsites, shelters, trailheads, parking, toilets, viewpoints
  - start with a Colorado extract for development; the full US comes once the style settles
- [x] Hosting on Cloudflare R2 (no egress fees): versioned file names (e.g. `outdoors/us-2026-11.pmtiles`) plus a small manifest the app reads to find the current file. The public r2.dev URL is for development; attach our own domain before release.
- [x] App: a PMTiles reader (header, directories, gzip) that fetches byte ranges from R2 through the shared `TileNetwork`, serving tiles to every renderer as ordinary `{z}/{x}/{y}` URLs on a reserved host (like slope)
  - so the native map, the 3D WebView and offline downloads (Session 8) all work unchanged
  - MapLibre Native's own PMTiles support isn't used: its byte-range requests can't be stored per tile offline, and GL JS has no PMTiles support
- [x] Fonts and icons in the app's assets: OFL fonts as glyph files, CC0 icons; no third-party font or sprite servers
- [x] A first "Ridgeline Outdoors" base layer in the layer registry, offline-downloadable, with the credit "© OpenStreetMap contributors"

**Delivers:** our own vector base map for Colorado, from our own CDN, working online, offline and in 3D.
**Done when:** the Colorado map renders from R2 on the emulator and in flight mode after a download, in 2D and 3D.

**Implemented:**

- **Pipeline** ([tools/mapbuild](tools/mapbuild/README.md)):
  - [ridgeline-outdoors.yml](tools/mapbuild/ridgeline-outdoors.yml) is our Planetiler schema with 12 layers: water, waterway, landcover, landuse, protected areas and their labels, buildings, roads, trails (difficulty, visibility, surface, informal), POIs, water names and places
  - [build.py](tools/mapbuild/build.py) downloads Planetiler and the Geofabrik extract (checksums verified) and builds the PMTiles file
  - [publish.py](tools/mapbuild/publish.py) uploads a versioned archive, then the manifest
  - Colorado: 390 MB of OSM in, 248 MB out, about 2.5 minutes on this laptop
- **Hosting:** Cloudflare R2 bucket `ridgeline-maps` with public r2.dev access for development
  - `outdoors/colorado-2026-11.pmtiles` is immutable and cached for a year; `outdoors/manifest.json` is cached for 5 minutes
  - the map host is read at build time from `R2_PUBLIC_URL` (local) or the `RIDGELINE_MAP_BASE_URL` repository variable (CI)
- **App:**
  - [Pmtiles.kt](core/data/src/main/java/com/jamesellette/trailmaster/core/data/vectormap/Pmtiles.kt) reads PMTiles v3: header, varint directories, leaf directories (cached), gzip and Hilbert tile IDs, checked against the official library
  - [VectorMaps.kt](core/data/src/main/java/com/jamesellette/trailmaster/core/data/vectormap/VectorMaps.kt) reads the manifest, fetches byte ranges from R2, and answers `https://outdoors.ridgeline.invalid/{z}/{x}/{y}.mvt` inside `TileNetwork`, so the native map, the 3D WebView and offline downloads all use it unchanged
  - debug builds can read a local `files/dev-outdoors.pmtiles` instead
  - [OutdoorsStyle.kt](feature/map/src/main/java/com/jamesellette/trailmaster/feature/map/OutdoorsStyle.kt) is the first cartography: trails dashed and coloured by SAC difficulty, faint trails dotted, peaks with elevation in the user's units, springs, campsites, shelters, trailheads and viewpoints as shapes, protected areas with dashed green edges, and labels above every overlay
  - Noto Sans glyphs (Latin and symbol ranges, 2.2 MB, OFL) are bundled and served by MapHttp, so labels work offline
  - "Outdoors" is the first map type in the picker; Topo stays the default until 9B polishes the style
- **Tests:** unit `PmtilesReaderTest` (4), plus the existing style consistency tests covering the new layers

**Build notes:**

- **Emulator checks:**
  - after clearing app data so only R2 could supply it, the map loaded from R2 in 2D and 3D
  - a downloaded area (Outdoors + elevation, zoom 10–16: 31 tiles, 2.6 MB) rendered fully in airplane mode in 2D and in 3D, with every other cache cleared
- **MapLibre Native can't vary `line-dasharray` per feature:** a layer that tries is dropped silently, so trails and streams are split into one layer per dash pattern.
- **Windows and Planetiler:** `--nodemap-type=array` writes a real ~90 GB file (no sparse files). It was caught, the file deleted, and the trap is noted in the README.
- **MapLibre's own PMTiles support isn't used:** its byte-range requests can't be stored per tile offline, and GL JS lacks PMTiles.
- **Vector tiles stop at zoom 14** and stay sharp beyond, so offline downloads of the Outdoors map are small.

**Deferred to 9B:**

- hiking route relations (needs a Java Planetiler profile)
- icons (shapes for now)
- dark and sunlight styles
- contours and hillshade from elevation
- the US build
- a custom domain for the map host

### Session 9B: Ridgeline Outdoors map, part 2: cartography, contours, historic topos and entitlements

**Goal:** make the map beautiful and useful for hikers, add historic topos, and prepare the slot for paid layers.

- [x] Cartography: the full Ridgeline Outdoors style, light and dark, readable in sunlight (Session 3's high-contrast mode)
  - trails coloured and dashed by difficulty and visibility; hiking routes highlighted; peaks with elevations; clear water and land cover
  - labels and icons tuned per zoom
- [x] Contours generated on the phone from the elevation tiles, like slope: vector contour lines and labels in the user's units (e.g. 40 ft or 20 m, with index lines every fifth), working anywhere elevation exists, including offline
- [x] Hillshade drawn from the elevation tiles by the map itself (sharper than the USGS raster, and works offline)
- [x] Full US build and upload; a monthly rebuild with a new version in the manifest; the app offers an update for downloaded regions
- [x] Layer entitlements: which layers a user and region may see and download (ready for a Pro tier and licensed layers); keys for any licensed provider come from our backend, never the app

**Delivers:** a distinctive, hiker-first map covering the US, historic topos, and an entitlement system.
**Done when:** the US map shows contours in feet and metres to match the units setting, and a test entitlement can hide and show a layer.

**Implemented:**

- **Contours** ([Contours.kt](feature/map/src/main/java/com/jamesellette/trailmaster/feature/map/terrain/Contours.kt)):
  - traced on the phone by marching squares over a 257×257 elevation grid (the tile plus one row and column from its east and south neighbours, so lines join across tiles), simplified, and encoded as Mapbox Vector Tiles
  - served from `contours.ridgeline.invalid/{ft|m}/{z}/{x}/{y}.mvt`
  - intervals: zoom 11 every 200 ft or 100 m; zoom 12 every 100 ft or 50 m; zoom 13+ every 40 ft or 20 m, with index lines every 5th and labels on them
  - work offline from downloaded elevation
- **Hillshade** from the same elevation, drawn by MapLibre's hillshade layer in both renderers; downloading the Outdoors map now includes elevation automatically.
- **Three palettes** ([OutdoorsStyle.kt](feature/map/src/main/java/com/jamesellette/trailmaster/feature/map/OutdoorsStyle.kt)):
  - Light
  - Dark, following the app theme
  - Sunlight, the high-contrast setting: white land, black text, stronger trail colours at 1.5× width, firmer contours
  - the theme exposes `TrailTheme.appearance` for this
- **Entitlements:**
  - `AccessTier` (FREE, PRO) and `MapLayer.requiredTier` (everything is free today)
  - `LayerSelection.allowedFor(tier)` keeps the saved choice but shows only what the account unlocks
  - `EntitlementRepository` is Free for everyone until Play Billing in Session 27
  - the picker shows "(Pro)" and disables locked layers, and downloads offer only unlocked layers
- **Map versions:** the manifest is re-checked every 6 hours, so a new archive is picked up without a restart.
  - Downloads record the map version they hold (Room v3, migration tested), and the Offline tab shows "A newer Outdoors map is available".
- **US map:** `outdoors/us-2026-11.pmtiles`, 7.8 GB, built from Geofabrik's 12.3 GB US extract in 48.5 minutes on this laptop (6 GB heap), and published as the current map.
- **Tests:**
  - unit: `ContoursTest` (6), palette and style tests (2), the entitlement test, the Outdoors-implies-elevation planner test, and `MigrationTest` 2→3
  - all instrumented tests still pass

**Build notes:**

- **Emulator checks:**
  - contours and relief in feet ("6000", "5807 ft") and in metres ("1800", "1770 m", scale 1 km)
  - the dark style in night mode
  - the sunlight style with high contrast
- **The US build's 16 errors** were peaks tagged with text elevations like "1234 m"; those 16 peaks were dropped. The schema now checks the format first; the next monthly build includes them.
- **Map host:** `https://maps.ridgelinegps.com`, a custom domain on the R2 bucket (Nov 29); `ridgelinegps.com` is registered at Cloudflare.
  - It's set in the repository's `gradle.properties` (`RIDGELINE_MAP_BASE_URL`) and the CI repository variable.
  - It was checked on a fresh install at Yellowstone, outside the old Colorado build.
  - The r2.dev address can be switched off; only debug APKs built before this change used it.
- **R2 storage:** Colorado (0.25 GB) plus US (7.8 GB) is just under the 10 GB free tier. Delete old versions after each monthly publish, or expect about $0.015/GB-month beyond it.

**Deferred:**

- **Icons:** POIs use shapes from the bundled fonts (▲ ● ■ ◆ ◎); proper icons are a polish item for Session 25.
- **Hiking route relations:** these need a Java Planetiler profile, which fits Session 10B (with the trail pipeline).
- **Automated monthly rebuild:** a cloud machine or larger CI runner runs `build.py us` + `publish.py us`; today it's run by hand.

### Session 9C: Historic topo maps

**Goal:** see the land as it was: historic USGS topos as an overlay, compared with today's map by swiping.

USGS publishes the Historical Topographic Map Collection (178,000+ scanned sheets, 1884–2006, public domain) as individual GeoTIFFs through topoView and The National Map, with no tile service. So, like the Outdoors map, we build our own.

- [x] Pipeline in tools/mapbuild: choose an edition per quad (e.g. the oldest 1:24,000 and 1:62,500), download GeoTIFFs from The National Map, reproject to Web Mercator, crop collars, and write a raster PMTiles per region to R2
- [x] Start with Colorado to size it (storage and processing), then the US (the lower 48 and DC; Alaska, Hawaii and the territories are deferred)
- [x] A historic overlay in the layer registry (offline-downloadable), with each sheet's name and year shown (a label for the sheet at the divider, rather than on tap)
- [x] Swipe-compare slider between the historic overlay and the current map
- [x] **Split (Dec 11): MVUM moved to the Offroad app** (see "Future plans: not in v1"); **FSTopo is back in v1 as Session X1 (owner, Dec 15).** Candidate layers from the Forest Service Digital Maps (public domain): **FSTopo** (USFS topo with forest road and trail numbers as signed) and **MVUM** (Motor Vehicle Use Maps: where vehicles and dispersed camping are legal). Check for a tile service or build them like the historic overlay; MVUM may fit better as vector data with Session 10

**Delivers:** historic topos for the US with a compare slider.
**Done when:** swiping over Boulder compares the 1904 topo with today's map, online and offline.

**Implemented:**

- **Pipeline** ([historic.py](tools/mapbuild/historic.py), documented in [the README](tools/mapbuild/README.md)):
  - selection from the USGS index (`topomaps_all.csv`, 409,000 rows): for each map cell, the oldest edition from before 1960 at 1:24,000–1:125,000
  - states are added to one resumable store (`work/historic/store-us.sqlite`) that keeps each sheet's tiles as WebP; sheets render in parallel, and adding states only redoes the tiles they touch
  - each sheet is cropped to its neatline in its own datum (usually NAD27), reprojected to Web Mercator at zoom 15 and composited; zooms 14 to 8 are built by downsampling; tiles are WebP with transparency
  - layering: older sheets are drawn over newer ones, but 1:125,000 sheets count as 15 years newer, so a detailed sheet of the same era wins and coarse ones only fill gaps
  - the archive's metadata lists every sheet (name, year, scale, bounds)
  - `publish.py --product historic --version <v>` uploads `historic/<region>-<v>.pmtiles` and `historic/manifest.json`
- **Colorado (first build):** 611 sheets (a 6.2 GB download) out of 13,008, covering almost the whole state; 1.39 GB, about 2.5 hours on this laptop.
- **Lower 48 and DC (Nov 30):** 21,505 sheets (about 230 GB downloaded, deleted as used; 78 indexed sheets have no GeoTIFF at USGS), built in three batches (West, plains and central, East) in about 12 hours on this laptop; `historic/us-2026-11-30b.pmtiles`, 60 GB. Tiles read back from R2 at Boulder, Yosemite, Seattle, Moab, Bozeman, Austin, the Smokies, Mt Washington, the Adirondacks, the Everglades and Chicago.
- **App:**
  - `MapLayers.HISTORIC`, an overlay served from `historic.ridgeline.invalid/{z}/{x}/{y}.webp` (zoom 8–15, public domain), downloadable for offline use, with a picker preview and credits
  - the archive reader is shared with the Outdoors map (`VectorMapArchives` per product, with a `dev-historic.pmtiles` file for debug builds)
  - **swipe compare** ([HistoricCompare.kt](feature/map/src/main/java/com/jamesellette/trailmaster/feature/map/HistoricCompare.kt)): turning Historic on shows it left of a draggable divider and today's map to the right. A second map (TextureView, so it can be clipped) copies the main map's camera and passes it every touch.
  - a label names the sheet under the divider ("Boulder · 1902 · 1:62,500"), from `HistoricSheet.shownAt`
  - the sheet list is saved on the phone whenever the archive opens (including during a download), so the label works with no signal; with neither, it retries every 30 seconds
- **Tests:** `HistoricSheetTest` (2) and the instrumented `historicOverlayOpensTheSwipeCompare`; 97 unit tests and the app's 9 instrumented tests pass.

**Build notes:**

- **Emulator checks (Nov 30):**
  - on a fresh install, Boulder loads from `maps.ridgelinegps.com`: the 1902 1:62,500 sheet left of the divider, today's topo right of it, and the divider drags
  - a downloaded Boulder area (Topo, Historic, Elevation; 2.2 MB) shows the same with Wi-Fi and mobile data off, after a restart, including the label
  - the sheet over Boulder is from 1902, not 1904 as guessed above
- **Fixed during testing:** starting the app with no signal left the label at "No historic map here" for good, because the sheet list came only from R2 and was tried once.
- **Disk:** the first pipeline stored uncompressed tiles (75 GB for Colorado), so it was rewritten to keep WebP per sheet. The lower-48 store is 135 GB (`tools/mapbuild/work/historic/store-us.sqlite`); keep it to add states cheaply, or delete it once published. Writing the archive needs about twice its size free.
- **R2 storage:** US Outdoors (7.8 GB), Colorado Outdoors (0.25 GB) and US Historic (60 GB) is about 68 GB, about $0.90 a month beyond the 10 GB free tier. The superseded `historic/co-2026-11.pmtiles` and `historic/us-2026-11-30.pmtiles` (the western states) can be deleted.
- **Emulator testing:**
  - the app asks for balanced-accuracy location, which ignores the emulator's GPS fix (`adb emu geo fix`); set a test location on the network and fused providers instead (`cmd location providers set-test-provider-location`)
  - turning on airplane mode crashed the emulator once (and lost its unflushed data); `svc wifi disable` and `svc data disable` test the same thing
  - modules without instrumented tests (core:data, feature:map and others) fail `connectedDebugAndroidTest` with "Unable to instantiate instrumentation", because their empty test packages have no test runner. Only app and core:ui have instrumented tests. Run `:app:connectedDebugAndroidTest`, or fix this with Session 26's CI tests.

**Deferred:**

- **Alaska, Hawaii and the territories:** not built. Add them with `historic.py AK HI PR` (Alaska's sheets are mostly 1:63,360, and its far west crosses the antimeridian, so test first).
- **In-app check of the US build:** the full archive was checked by reading tiles from R2; look at a few eastern places in the app with the next emulator session.
- **Tiles that failed offline:** historic tiles requested with no signal (outside a download) didn't reappear within two minutes of reconnecting, until the app restarted. Look at how MapLibre retries a 503 from our interceptor (Session 25 polish).
- **Sheet on tap:** the label shows the sheet at the divider; tapping the map to name any sheet is a small addition if wanted.
- **FSTopo** is Session X1 (Dec 15); **MVUM** is the Offroad app's.

## Phase 3: Trails, POIs and file import (Sessions 10–14B)

By the end of Phase 3 a beginner can find a sensible hike nearby, read about it, and download it before leaving the house. Someone switching from another hiking app can bring their trails with them.

### Session 10A: Trail data pipeline and regional trail files

**Goal:** turn OSM into a clean trail database, delivered as per-state files the app installs safely.

Session 10 was split in two (Dec 1, 2026): 10A is the trail pipeline and its delivery to the app; 10B adds wildlife, the automated monthly rebuild and the Planetiler route profile.

- [x] Import job: OSM hiking/foot route relations (`route=hiking`, `route=foot`) and named footpaths for the US; checked against USGS National Digital Trails rather than merging each agency's data
- [x] Compute per trail: length, ascent/descent (from DEM), loop vs point-to-point, start point, bounding box, simplified geometry
- [x] Difficulty estimate (distance + gain, a Naismith-style time estimate)
- [x] Verification status field: unverified → community-checked → verified (an agency-data match starts as verified); store the land manager for each trail
- [x] Delivery without a running server (decided Nov 29): pre-built regional trail files (trail records with geometry in the app's polyline encoding) on R2 behind the CDN. The app downloads a state, stores its trails in Room, and searches and filters them locally; the same files serve offline use. The processing uses DuckDB (decided Dec 1) instead of PostGIS: it reads the OSM file directly, so there's no database server to run.
  - A live database server only becomes worth it with accounts and community features (Sessions 22–23).
- [x] Versioned files, so the app knows when a state is out of date (each state has its own version in the manifest)
- [x] **Sources:** the USGS **National Digital Trails** (USFS, NPS, BLM, FWS and other agency trails merged, public domain) as the agency reference for "verified"
- [x] **ODbL share-alike:** the files are derived from OpenStreetMap, published under the ODbL at public URLs, and credited in the app
- [x] **Stable trail IDs:** defined, with trails that cross state lines kept once on the phone; deleted and split trails are covered under Deferred
- [x] **Safe updates:** a new file is checked in full before it replaces the old one; an interrupted or bad update leaves the previous data in place
- [x] **Provenance (with Sessions 11–13):** each trail records its sources and last update; **agency mapped** (verified) is kept apart from **confirmed open**, and dogs and permits are an explicit **unknown** unless a source says so

**Delivers:** trail data covering the US, as downloadable state files.
**Done when:** downloading a known area's file returns its marked trails with correct lengths (spot-check 10 against USGS or agency maps).
**Also done when:** an interrupted update leaves the previous regional file usable, and a successful update keeps every saved trail reference working.

**Implemented:**

- **Pipeline** ([trails.py](tools/mapbuild/trails.py), documented in [the README](tools/mapbuild/README.md)):
  - DuckDB spatial reads the US OSM file (`ST_ReadOSM`) and pulls out hiking route relations, named footpaths and trailheads. Connected ways with the same name are joined into one trail, and ways already in a same-name route relation are left to it. The extraction (about 16 minutes for the US) is cached in `work/trails/osm-<name>.sqlite`.
  - **IDs:** `r<relation ID>` for route relations, `w<lowest way ID>` for joined footpaths; a trail across a state line has the same ID in both files
  - **measures:** length; ascent and descent from AWS Terrain Tiles (USGS 3DEP) at zoom 13, sampled every 25 m with a 3 m threshold; loop if the ends are within 60 m; start at a trailhead or car park within 300 m of an end, else the lower end; geometry simplified to 3 m; a trail is a main line plus any branches
  - **difficulty:** Naismith time for the hike most people do (a loop once round, anything else out and back), with steep trails moved up a level or two
  - **verified:** at least 70% of the trail within 25 m of a USGS National Digital Trails segment
  - **land manager:** from USGS PAD-US 4.1 (its map service, cached per state), whoever manages most of the land along the trail
  - **files:** `trails/<version>/<STATE>.ndjson.gz` (a header line, then one trail per line) and `trails/manifest.json`, which lists each state's file with its version, size, SHA-256, count and bounds; `publish.py trails --product trails` uploads them to R2
- **US build (Dec 1):** 50 states and DC, 146,691 trails (a trail across a state line is in each state's file) in 47.8 MB, 36% verified; files from 0.1 MB (Delaware, DC) to 4.8 MB (California, 13,876 trails). The OSM extraction took about 16 minutes and the states about 75 minutes on this laptop, plus a one-time download of the elevation tiles, USGS trails and PAD-US parcels. Verified shares vary with each state's agency data (Colorado 72%, Kansas 1%).
- **App:**
  - Room v4: a hand-written migration 3→4 rebuilds the trails table (permit becomes nullable, so unknown stays unknown) and its full-text index, and adds `trail_regions` and `trail_region_members`
  - `TrailFileReader` checks a file before anything is installed: size and SHA-256 against the manifest, the header (format, version, region), every trail (ID, name, numbers, geometry) and the count. Values from a newer pipeline fall back to the safest meaning, and a newer file format asks for an app update.
  - `TrailRegionWorker` (WorkManager, with a notification) downloads to a temporary file, checks it, and installs it in one transaction (`TrailRegionDao.install`); a network failure retries up to five times, and a bad file fails with a message
  - **trail references:** updating or removing a state deletes a trail only if no other installed state has it and no offline download refers to it, so saved trails and routes keep working
  - the Offline tab has a Trails section: pick a state (with its trail count and size), see it downloading, ready, failed (with retry) or with an update available, and delete it; the ODbL credit to OpenStreetMap is shown there
  - the map's trails overlay draws each trail's branches as well as its main line
- **Tests:** `TrailFileReaderTest` (6); new `DaoTest` cases for branches and unknowns, for updates that drop trails, and for removing a state while another state or a download still uses its trails; `MigrationTest` for 3→4 (trails and their search kept); `PolylineCodecTest` checks that the app decodes the pipeline's encoding. All unit tests pass.

**Build notes:**

- **Spot checks (the trail as mapped in OSM, against published figures):**
  - Mount Sanitas 1.20 mi / 1,291 ft (1.2 mi / about 1,340 ft); Quandary Peak 3.14 mi / 3,340 ft (about 3.4 mi / 3,450 ft); Mount Bierstadt 3.69 mi / 2,602 ft; Hanging Lake 1.62 mi / 1,135 ft
  - Colorado Trail segments 11, 13 and 14: 21.0, 23.0 and 20.2 mi (published 21.5, 22.4 and 20.4)
  - Alum Cave (Smokies) 4.97 mi / 2,682 ft; Tuckerman Ravine 3.68 mi / 4,156 ft; Grinnell Glacier 3.37 mi; the Precipice (Acadia) 0.67 mi / 1,020 ft; Delicate Arch 1.58 mi / 598 ft
  - difficulty reads sensibly: Sanitas and Hanging Lake moderate, Bierstadt hard, Quandary, Maroon Peak and the Mist Trail strenuous, Emerald Lake and Delicate Arch easy
  - land managers: Boulder's trails local park, Rocky Mountain National Park national park, the 14ers national forest, Mailbox Peak (Washington DNR land) other
- **Emulator checks (Dec 1):** the 3→4 migration on the installed app; the Trails section lists Colorado (8,769 trails, 3.0 MB); downloading it reaches "Ready offline" and draws the trails around Boulder; deleting it removes them; downloading again works.
- **Not tested end to end:** a bad file on the live host, because that would have meant replacing the live manifest. The unit tests cover the checks, and an interrupted download only ever touches a temporary file.
- **Ascent depends on direction:** the file gives ascent and descent from the start. Bright Angel starts at the rim, so it shows 617 ft of ascent and about 4,400 ft of descent. The trail page (Session 12) should show the climb for the whole hike (both, for an out and back).
- **Duplicates and pieces:** a trail mapped twice under slightly different names (e.g. "Precipice Trail" and "The Precipice Trail") appears twice. A trail whose OSM ways have gaps or name changes comes as several pieces (Angels Landing is two). Cleaning these up needs fuzzy name matching (Session 11, with search).
- **PAD-US:** the ScienceBase download can't be scripted, so the pipeline uses the PAD-US map service. Alaska's parcels (some close to a million points) time it out, so the pipeline then asks for them a few at a time, simplified further.
- **Ignored files:** `__pycache__/` and `.kotlin/` (compiler session files) are now in `.gitignore`.

**Deferred:**

- **Trails only in the agency data** (in National Digital Trails but not in OSM) aren't added: OSM is the base, and the agency data only verifies.
- **Removed or split trails:** a trail that disappears from a new file is deleted only if nothing uses it. A split trail gets new IDs for its new pieces (the piece with the lowest way ID keeps the old one). Saved routes store their own geometry, so they don't break; mapping old IDs to new ones can come with Session 12 if needed.
- **Community-checked** status needs accounts (Sessions 22–23).
- **Territories** (Puerto Rico and others) aren't built.

### Session 10B: Wildlife, monthly rebuild and route relations

**Goal:** add wildlife and plants to the trail files, and rebuild everything automatically each month.

- [x] Wildlife and plants near each trail, for Session 12's trail pages:
  - source: iNaturalist research-grade observations through GBIF's monthly snapshot on AWS (bulk, no account and no API limits), not the live iNaturalist API from phones; that API asks for about 60 requests a minute at most and would block a whole user base
  - per trail: species seen within the corridor, how often, and in which months; stored in the regional trail files, so it works offline
  - species names, counts and months are always usable; keep a photo only if it's CC0 or CC BY, with the observer's credit (see the business model decision above)
  - sensitive species already arrive with obscured locations; never try to sharpen them
  - check iNaturalist's and GBIF's current terms for commercial apps before building this
- [x] **Automated monthly rebuild** of the Ridgeline Outdoors map (from 9B) and the trail files: one scheduled job (a cloud machine or a large CI runner) runs `build.py`, `publish.py` and `trails.py`, then deletes superseded versions on R2
- [x] **Hiking route relations** (deferred from 9A): highlighted on the Outdoors map, using the same relations as `trails.py` (through a GeoPackage, so no Java profile was needed)

**Delivers:** trail files with wildlife data, kept current every month.
**Done when:** a trail's file lists the species seen near it by month, and a scheduled run publishes new map and trail files without anyone at the keyboard.

**Decisions (Dec 1):**

- **Licences:** only CC0 and CC BY 4.0 observations, because the app is sold (Pro). That's 11.6 million of iNaturalist's 71.4 million US research-grade records; the other 59.8 million are CC BY-NC. Widening it later is one line (`LICENCES` in wildlife.py) and a rebuild.
- **Rebuild host:** a Hetzner Cloud machine created by a GitHub workflow for each run and deleted afterwards (well under $1 a month).

**Implemented:**

- **Wildlife** ([wildlife.py](tools/mapbuild/wildlife.py), used by `trails.py`):
  - the snapshot has about 10,000 Parquet files; a first pass over the small dataset column finds the ~1,200 with iNaturalist records, then only those are read, into `work/wildlife/inat-us-<snapshot>.parquet` (about 9.4 million US observations of 55,000 species, in under 4 minutes)
  - records with a location uncertainty over 250 m are left out, which drops obscured (sensitive) species instead of sharpening them; an extract under a million observations stops the build
  - per trail: species seen within 100 m at least twice, the 40 most seen, with observation counts and a 12-bit month mask
  - species are identified by scientific name, because GBIF is midway through moving its taxon keys from numbers to text (its snapshot has both, and its API only knows the numbers)
  - English names from GBIF's species API: ITIS's name (the US authority) if it has one, else the one most sources agree on, which outvotes the Spanish and German names mislabelled as English; cached in `work/wildlife/common-names.json`
  - file format: the header lists the file's species (`[scientific, English or null, group]`) and the credit; each trail lists `[index, observations, month bits]`. Older apps ignore both fields.
- **US trail files with wildlife:** from GBIF's December snapshot, version `2026-12-01b` on R2 (51 files, 51.7 MB, up from 47.8 MB): 41,993 of 146,691 trails list species (Colorado 2,003 of 8,769), with 18,773 English names looked up; about 73 minutes of build time. The checksums of the live files match the manifest. The previous version, `2026-12-01`, stays on R2 until the next prune.
- **Hiking routes on the map:** `trails.write_routes` writes the route relations to `work/trails/routes-<region>.gpkg`, and the schema reads it as a second source into a `route` layer (name, ref, network, and the `trail_id` the trail files use). National routes appear from zoom 5, regional from 7, local from 9. The app draws a translucent band under the trails, coloured by network (national orange, regional magenta, local amber, in all three palettes; blue read as water), with route names from zoom 8 to 12. The US map has 15,255 routes: `outdoors/us-2026-12.pmtiles`, 7.8 GB, built in 58 minutes on this laptop.
- **Monthly rebuild:**
  - [monthly.sh](tools/mapbuild/monthly.sh) installs the tools on a fresh Ubuntu machine, restores the build caches, fetches the live trail manifest (so a state that fails keeps last month's file), builds the map and the trail files, publishes both, and saves the caches
  - `publish.py --prune` deletes superseded versions on R2, keeping the current one and the one before it (a phone may be part-way through reading it), and only for the region being published
  - `publish.py cache --pull/--push` keeps the slow lookups (PAD-US parcels, English names) under `build-cache/` on R2; they're public data
  - [monthly-maps.yml](.github/workflows/monthly-maps.yml) runs at 06:00 UTC on the 3rd of each month (GBIF's snapshot is out on the 1st), or by hand with "trails only". It creates a `cpx51` machine in Ashburn, copies the tools and the R2 keys over SSH (never on a command line), runs the build detached and follows its log, and always deletes the machine and its key, and any an earlier run left behind.
  - repository secrets: `HCLOUD_TOKEN` (added by James), and `R2_ACCOUNT_ID`, `R2_ACCESS_KEY_ID`, `R2_SECRET_ACCESS_KEY` (set from `gradle.properties` without printing them)
- **App:**
  - Room v5 (auto-migration): `species` (scientific name, English name, group) and `trail_species` (trail, species, observations, months)
  - `TrailFileReader` reads and checks the species (a known index, a positive count, a valid month mask, no species twice on a trail); a file without wildlife still reads
  - installing a state replaces its trails' species; species of deleted trails, and species no trail lists, are removed in the same transaction
  - `TrailRepository.observeSpecies(trailId)` gives `TrailSpecies` (species, observations, months, `seenIn(month)`) for Session 12's trail page
  - the Offline tab's credit now names "iNaturalist contributors via GBIF.org"
- **Tests:** `TrailFileReaderTest` (species read and rejected), `DaoTest.trailRegion_speciesFollowTheirTrails`, `MigrationTest` 4→5, `MapStyleTest.hikingRoutesDrawUnderTrailsAndAreNamedWhileZoomedOut`. All unit tests pass.

**Build notes:**

- **GBIF changed its vocabulary in the December snapshot:** occurrence status `PRESENT` became `DETECTED`, so the first US run matched nothing and wrote files with no wildlife (not published). The filter now leaves out only absences, and the size guard stops a repeat.
- **Some English names are still off:** GBIF's sources split close calls, so ponderosa pine comes out as "western yellow pine" (7 sources against 6, ITIS listing both).
- **Emulator (Colorado):** the 10B app upgraded the 10A database to version 5 and kept its 8,769 trails. The Offline tab showed "Update available" for Colorado; after updating, the database holds 1,855 species and 17,587 trail–species rows on 2,003 trails (Emerald Lake Trail: Steller's jay, Rocky Mountain cutthroat trout, Clark's nutcracker, pond-lily, golden-mantled ground squirrel). At Kenosha Pass the Outdoors map draws the Colorado Trail's route band; the regional colour was changed from blue to magenta there, because blue read as a stream.
- **Blank squares on the Outdoors map (found on James's phone in Tulsa):** while the live map was Colorado-only, tiles elsewhere were answered "nothing here" and MapLibre was told to keep that for a week; the tile URLs don't name the map version, so after the US map went live some zoom-13 tiles stayed blank (background and contours only). Now only real tiles are cached, and the app empties MapLibre's tile cache whenever the Outdoors map version changes (downloaded areas are untouched), which also shows a monthly rebuild straight away. The published tiles there were checked and are complete.
- **First runs on Hetzner:**
  - **Dec 4 (scheduled, full):** printed nothing for 5 h 40 min and was stopped at the time limit. The SSH command that starts the build kept its input open, so it waited for the whole build before the log loop began.
  - **Dec 13 (by hand, trails only):** "success" in 7 minutes, but nothing was built: only the Outdoors map step downloaded the US extract, so trails only had no input. It re-published the Dec 7 files unchanged.
  - **Fixed Dec 13:** trails only now downloads the extract (`build.py us --extract-only`); a run that builds no state files stops before publishing and fails; the build's input comes from `/dev/null`, so its log shows as it goes.
  - **Dec 13, second try (trails only):** stopped at the 5 h 40 min limit, again with no log and nothing published (live trail files still Dec 7). The launch was still waiting: `cd … && nohup … &` puts the pair in a background shell that keeps SSH's output open until the build ends, so the redirects didn't help (shown locally: 4 s vs at once). Fixed: the `cd` goes inside the detached command; every SSH in the loop has `-n` and a time limit; and if a run is cut off, the cleanup step prints the last 200 lines of the build log before deleting the machine. Why the build itself took over 5½ hours: the third run's log showed "Restored 0 file(s)": a fresh machine downloads every state's USGS transportation package (37 GB, mostly roads), about 100,000 elevation tiles (11 GB) and the PAD-US parcels again; the Dec 1 build had them all on the laptop. The cache only ever saved the old PAD-US format.
  - **Build cache (Dec 13):** the USGS packages are trimmed to their trail layers (Colorado 894 MB → 52 MB, `trails.usgs_trails`, refreshed yearly); the cache keeps those, PAD-US v2 and the elevation tiles (in tars of 64 columns, only changed ones re-sent) on R2, and saves every 30 minutes during the trail build, so a cut-off run still keeps its downloads. Tested with a stand-in for R2 (`test_publish.py`) and Colorado and Delaware trimmed and read by both builders. **Owner, optional:** fill the cache from the laptop (`tools/mapbuild/README.md`, "Build cache"), about 12 GB to upload; otherwise the first full run fills it.
  - **Trails closed to all but walkers (Dec 13, owner's screenshots of Turkey Mountain, Tulsa, beside another OSM app):** the singletrack round Treehouse, Outpost and Hideaway Hubs (Bedlam, Ten Four, Restoration, Hill of Beans and more, mapped July 2025) is `access=no` + `foot=yes` + `bicycle=yes`, and both the map and the trail files dropped every `access=no` way without reading the `foot` exception. Now open on foot unless `foot=no/private`, or `access=no/private` without `foot=yes/designated/permissive`: `trails.open_on_foot` (with `OPEN_ON_FOOT_SQL`, extraction version 4) and the Outdoors map's trail layer. Tested: `test_trails.py`, and Planetiler's schema validator with four examples (the old style fails the two open-to-walkers ones). The trail files pick it up at the next trails rebuild; the map lines at the next full rebuild (Jan 3, or by hand without "trails only").
  - **Third run (Dec 13, trails only):** the log showed live, then sat at "Downloading the US OpenStreetMap extract" for over 45 minutes with nothing more: `build.py`'s download had no time limit (a stalled connection waits for ever) and its output was buffered. Now the download shows progress every minute, gives up on a connection silent for 60 s and carries on from where it stopped (up to 8 times), and `monthly.sh` runs `build.py` unbuffered. Tested against a local server that stalls after 2 MB: resumed with a range request, file identical.
  - **First successful cloud run (Dec 13, trails only, run 49118897902, 4 h 19 min):** the cache came back full from the owner's laptop (PAD-US and USGS trails for 51 states, 103,565 elevation tiles) and saved 82,024 more tiles; the US extract took 3 hours to download from Geofabrik (about 1.2 MB/s to Ashburn), the 51 states about 70 minutes, none failed. Landmark miles placed: AT 4,387 of 4,387, PCT 2,653 of 2,653, CDT 2,916 of 3,026, JMT 11 of 11. Published as 2026-12-13 (51 states and the long-distance routes, checked on maps.ridgelinegps.com), with routing data. Turkey Mountain's trails (Bedlam, Ten Four, Restoration, Hill of Beans and others) are in Oklahoma's file. **Next:** the download is now most of the run; a build machine in Germany (repository variable `HCLOUD_LOCATION` = `fsn1` or `nbg1`) should cut it a lot. The map lines at Turkey Mountain wait for a full rebuild.

**Deferred:**

- **Photos:** the snapshot has no photo links. CC0/CC BY photos with their credit need iNaturalist's or GBIF's media data; add them with Session 12's trail page, or show names only.
- **Names from iNaturalist:** the names hikers see in iNaturalist would fix the odd ones, but its API allows about 60 requests a minute, so a first fill of 55,000 species takes most of a day; worth doing once, cached.
- **GBIF citation:** GBIF asks users of its data to cite a DOI. For snapshot use, that means registering a "derived dataset" on GBIF.org (a free account), which can be done before release.
- **Tapping a route on the map** to open its trail (the `trail_id` is already in the tiles) comes with Session 12.

### Session 11: Explore and search

**Goal:** find the right hike quickly.

- [x] Trails near me / in map view, shown as lines and cards
- [x] Text search (trail names, places, long-distance routes)
- [x] Filters: length, duration, elevation gain, loop/linear, difficulty, land manager (National Park, National Forest, BLM, state park), dogs allowed, permit required
- [x] Cache recent results in Room so search works offline for downloaded areas

**Delivers:** the Explore tab with search and filters.
**Done when:** filtering "loops under 6 mi, under 1,500 ft gain" returns the right trails.

**Status:** ✅ Done (Dec 2, 2026), emulator-verified for Colorado. APK: `dist\session-11-debug.apk`.

**Implemented:**

- **One trail query** ([TrailQuery.kt](core/database/src/main/java/com/jamesellette/trailmaster/core/database/TrailQuery.kt)): an area and/or words (the offline full-text index), the filters, and an order. For the map, trails mostly inside the view come first, then long ones passing through, longest first (300 at most); for search, nearest start first.
- **Filters** (`TrailFilter` in `:core:model`): length, hiking time, elevation gain, loop or line, difficulty, land manager (National Park, National Forest, BLM, state park, wildlife refuge, local park), "allows dogs" and "no permit needed". Unknown data never hides a trail: "allows dogs" hides only trails where dogs are known not to be allowed. Presets are round numbers in the user's units (3/6/10/15 mi or 5/10/15/25 km; 500/1,000/1,500/3,000 ft or 150/300/500/1,000 m; 1/2/4/8 h). The filters apply to the map lines, the list and search, and update as they're set.
- **Hiking time** (`HikeTime`): Naismith's rule as guidebooks use it, 3 mph plus an hour per 2,000 ft of climb, moving time without breaks. Trail cards now show it.
- **Explore tab:** a search bar and filter button over the map (with a count of filters on); "N trails here" opens the trails in view as cards; tapping a trail line, a card or a search result highlights the trail (a yellow halo, shown even with the Trails overlay off), fits it on screen clear of the bar, buttons and card, and shows its card with how far away it starts.
- **Search:** trail names and descriptions from the trail files on the phone, so it works offline wherever a state is downloaded, nearest first and filtered. Places (towns, parks, peaks) come from Android's own geocoder when there's a signal; picking one moves the map there. Recent searches are kept in Room (`recent_searches`, the last 20) and shown before typing, with Clear.
- **Room v6** (auto-migration): `recent_searches`.
- **Tests:** `DaoTest` covers the done-when query (loops under 6 mi and 1,500 ft), every filter against `TrailFilter.matches`, unknown dog and permit data, the in-view order, nearest-first search with filters, and recent searches; `MigrationTest` 5→6.

**Build notes:**

- **Done when, on real data:** Colorado has 252 loops under 6 mi with under 1,500 ft of gain; with those filters, searching "canyon" near Boulder lists Canyon Loop (3.2 mi, 479 ft, ~1 h 18 min), Canyon View Loop and Cabin Canyon Trail, and nothing that breaks the filters.
- **What the data can filter on today:** shape is only "loop" or "line" (OSM trails don't say out-and-back), dogs are known for about 1 in 8 Colorado trails, and no trail file has permit data yet, so the permit switch stays hidden until one does.
- **Trails on the map are named trails from the trail files.** The dashed paths on the Outdoors map include unnamed paths that aren't in the files, so the Trails overlay shows fewer lines than the base map in places (e.g. 5 trails at Kenosha Pass).
- **Emulator:** the database upgraded to version 6 with Colorado's 8,769 trails; the filters, the list ("32 trails here" above Boulder), tapping a line (1st/2nd Flatiron), trail search, place search (Estes Park) and recent searches all checked.

### Session 12A: Trail pages

**Goal:** everything you need to decide on a trail.

Session 12 was split in two (Dec 2, 2026): 12A is the trail page, built from data already on the phone; 12B adds long-distance routes from the National Trails System, and permit, fee and season information from Recreation.gov.

- [x] Trail page: map, stats, elevation profile, description; photos and comments wait for accounts (see Deferred)
- [x] "Download this trail" button that creates an offline corridor (Session 8)
- [x] Save to lists (Wishlist, Done)
- [x] "Directions to trailhead" button that opens Google Maps (or the browser) with directions
- [x] "Fly over" button on every trail page: plays the trail in Session 7's 3D view straight from its stored geometry, with no GPX file involved
- [x] "Wildlife and plants seen near this trail" section (data from Session 10B): the most-seen species, filterable by month ("wildflowers in July", "elk in October") and group, names only (the trail files have no photos), each linking to iNaturalist, with a "Seen something? Add it on iNaturalist" link

**Delivers:** full trail detail screens.
**Done when:** tapping a trail on Explore opens its page, and save, download, directions and flyover all work from it; the profile works offline in a downloaded area.

**Status:** ✅ Done (Dec 2, 2026), emulator-verified for Colorado. APK: `dist\session-12a-debug.apk`.

**Implemented:**

- **Trail page** (`:feature:trails`, [TrailScreen.kt](feature/trails/src/main/java/com/jamesellette/trailmaster/feature/trails/TrailScreen.kt)), opened by tapping the trail's card on Explore:
  - a still map of the trail on the user's layers, with its start marked
  - name, difficulty and land manager
  - buttons: Wishlist, Done it, Download (then its progress or "Downloaded"), Directions, Fly over
  - the hike most people do: once round a loop, otherwise out and back, with length, climb, hiking time and high point; for a line, the one-way length, climb and drop as well (this answers 10A's note on Bright Angel)
  - facts: description (when OSM has one), land, whether it matches agency trail data, dogs, permit (unknown says "check local rules"), last update, a link to the trail on OpenStreetMap, and the ODbL credit
- **Elevation profile:** sampled on the phone every 25 m from the map's elevation tiles (Terrain Tiles, zoom 13 for trails up to 100 km), using the trail pipeline's 3 m rule for climb. It comes through the map's HTTP client, so it works offline wherever the trail or area was downloaded with elevation. Dragging along the profile shows the distance and height and puts a marker on the map.
- **Lists:** Room v7 (auto-migration) adds `saved_trails`. A saved trail stays on the phone even if its state is deleted or a new file drops it, as trails with downloads already did.
- **Download:** the trail's line goes to the download screen as a corridor that carries the trail's ID, so the page knows it's downloaded and the trail is kept.
- **Flyover:** the 3D view takes a trail ID and flies the stored line; "Download for offline" there also carries the trail ID.
- **Wildlife:** month chips (any month, or January to December) and group chips (birds, mammals, plants, insects and spiders, reptiles and amphibians, fungi, other; only groups present show), the first 10 with "Show all", a strip of the months each was seen in, and a tap opens the species on iNaturalist.
- **Tests:** `ElevationProfileTest` (climb rule, reversing, sampling, tile maths, out-and-back climb, OSM links); `DaoTest` for lists and for saved trails surviving their state's removal; `MigrationTest` 6→7; `MapStyleTest` checks that no style layer id repeats. All unit tests pass.

**Build notes:**

- **Profile against the trail file:** Royal Arch climbs 869 ft from the start on the phone and 856 ft in the file (the two read the elevation tiles slightly differently); the page's stats use the file, and the profile its own numbers.
- **Emulator checks (Dec 2):** Royal Arch from search → card → page; Wishlist kept after reinstalling; profile scrub moves the marker; August shows 3 species and July none; Fly over plays the trail in 3D; Download made a "Royal Arch" corridor (3.7 MB, ready offline) and the page then shows "Downloaded"; in flight mode the profile still loads from the download.
- **A repeated layer id broke the 3D view** while building this: the phone's map only warns about it, but the 3D view's MapLibre GL JS rejects the whole style. `MapStyleTest` now guards against it.
- **Directions** use a Google Maps directions link: it opens the Google Maps app where it's installed and a browser otherwise. Not tried on the emulator, which has no Google Maps.

**Deferred:**

- **Photos and comments** need accounts (Sessions 22–23) and moderation; they're not on the page yet.
- **Species photos:** the 10B trail files carry names, counts and months only. Photos (CC0 or CC BY, with credit) would need the pipeline to pick and credit them first.
- **Branches in downloads:** a trail's download corridor follows its main line; branches farther than 1 km from it aren't covered.
- **Lists screen:** saved trails are stored and shown on each page; a screen listing Wishlist and Done comes with the Plan or Profile tab work.

### Session 12B: Long-distance routes

**Goal:** long-distance routes in sections and stages, walked either way.

- [x] Long-distance routes (AT, PCT, CDT, Long Trail, John Muir Trail): sections and stages with merge, split and reverse
- [x] **Sources:** decided Dec 2: OpenStreetMap's route relations give the geometry and the sections hikers use (PCT California Section A to Washington Section L, the AT and CDT by state), checked against the USGS National Digital Trails segments designated as each National Scenic Trail (public domain; the agencies' own lines). The NPS National Trails System data has the official lines but not in order or in sections, and USGS already carries them.
- [x] Reversing a route flips its elevation profile and climb
- [x] Pinch to zoom during a flyover (requested Dec 2): zooming in for a closer look at the ground keeps the flyover going at the new distance, instead of stopping it and zooming back out when it restarts
- Permits, fees and seasons: **deferred** (decided Dec 2). Recreation.gov's RIDB lists permits by facility or area, each as a single point, not by trail, so matching them to trails would label the wrong trails. Trails keep "unknown: check local rules" until a better source (e.g. agency wilderness permit areas as polygons) is found.

**Delivers:** long-distance route pages with stages.
**Done when:** a long-distance route shows its stages and reversing it flips the profile.

**Status:** ✅ Done (Dec 2, 2026), emulator-verified. APK: `dist\session-12b-debug.apk`.

**Implemented:**

- **Pipeline** ([longdistance.py](tools/mapbuild/longdistance.py), in [the README](tools/mapbuild/README.md) and the monthly job): picks each route's relations from the trail extract, joins them south to north from the terminus, and for each section stores its trail ID, length, climb and descent in the route's direction (25 m samples, as `trails.py`), its line and a profile every 100 m. One national file, `trails/<version>/long-distance.ndjson.gz` (1.2 MB), listed as `long_distance` in the trail manifest; `publish.py` uploads it with the trail files and keeps it when pruning.
- **Routes built (Dec 2):**

  | Route | Sections | Length | Climb | On the USGS National Scenic Trail |
  | --- | --- | --- | --- | --- |
  | Appalachian Trail | 12 (by state) | 2,115 mi | 494,899 ft | 97% |
  | Pacific Crest Trail | 29 | 2,619 mi | 502,458 ft | 89% |
  | Continental Divide Trail | 4 (by state) | 3,001 mi | 470,740 ft | 83% |
  | John Muir Trail | 1 | 209 mi | 48,982 ft | |
  | Long Trail | 1 | 249 mi | 69,767 ft | |

  No gaps over 500 m between sections.
- **App:**
  - the Offline tab lists "Long-distance routes" first among the trail files; it downloads, is checked and installs like a state (Room v8: `long_distance_routes`, `long_distance_sections`, `stage_plans`)
  - **route page:** the route on a map, length, climb and agency match, Northbound/Southbound with Reverse, the whole walk's profile, and its stages. Tapping a stage frames it on the map with its profile; it can be split in two, joined with the next, flown over in 3D, downloaded as a corridor, or opened as its section's trail page (when that state is on the phone)
  - **stages** start as the sections; the plan (cuts and direction) is the user's and survives updating or deleting the routes file. Whole-section stages use the file's climb figures; split stages measure theirs from the profile
  - opened from Explore search ("Long-distance routes" results) and from a section's trail page ("Part of the Continental Divide Trail")
  - **flyover pinch-to-zoom:** pinching sets how close the flyover flies (zoom 12.5 to 17.5) and it keeps going; a one-finger drag still pauses; replaying or resuming keeps the chosen distance
- **Tests:** `LongDistanceTest` (stages from sections, reversing flips the profile and swaps climbs, split and join, splitting while reversed, lines and profiles); `LongDistanceFileReaderTest`; `DaoTest` (install replaces routes and keeps plans); `MigrationTest` 7→8. All 139 unit tests pass.

**Build notes:**

- **Emulator checks (Dec 2):** downloaded the routes; searched "pacific" → the PCT: 2,619.5 mi, 29 stages; stage 7 (California Section G) framed on the map with its profile; Reverse → Southbound, Washington Section L first, climbs swapped, the High Sierra now late in the profile; split stage 1 into two 32.6 mi stages and joined them back; CDT from "CDT - Colorado Section"'s trail page, its Colorado stage flown in 3D; pinching during the Royal Arch flyover zoomed in without stopping it (driven through the WebView's DevTools, as the emulator can't pinch from adb).
- **Lengths are OSM's:** the AT comes to 2,115 mi (official 2,198) and its first section starts 8 km from Springer Mountain; the CDT starts 30 km from Crazy Cook. OSM's section names don't always match the official mileages (the PCT's sections fall at different miles than the PCTA's). Better ends and names can come from OSM edits or a later pass.
- **Long stages fly fast:** the flyover lasts at most 2 minutes, so a 728-mile stage races by; split it to fly it slower.
- **Not yet:** other long routes (the other National Scenic Trails, the National Historic Trails) and routes outside the US; adding one is a rule in `ROUTES`.

### Session 13: Hiker POIs

**Goal:** show the things that matter on foot.

- [x] POI import from OSM: drinking water, springs, backcountry campsites, shelters and lean-tos, fire lookouts, ranger stations, trailhead parking, viewpoints, peaks, resupply towns, lodging, toilets
- [x] Category icons, clustering, and a POI filter chip row
- [x] POI detail sheet (opening info, seasonal notes, "water may be unreliable" warnings, bear canister and food storage rules)
- [x] Stream and river crossings: the latest reading from the nearest USGS stream gauge when online, cached with its time for offline
- [x] POIs included in offline downloads

**Delivers:** a POI layer that works offline.
**Done when:** in flight mode, water sources and shelters show along a downloaded route.

**Status:** ✅ Done (Dec 2, 2026), emulator-verified for Colorado. APK: `dist\session-13-debug.apk`.

**Implemented:**

- **Pipeline** ([pois.py](tools/mapbuild/pois.py), run by `trails.py`; in [the README](tools/mapbuild/README.md)): POIs read from the OSM file once (points, and areas as their centre), then each state keeps those that matter on foot (water within 500 m of a trail, campsites and shelters within 1 km, toilets 300 m, crossings 30 m, towns within 8 km of a long-distance trail, car parks only near a trail's end; peaks and lookouts anywhere), with elevation and the tags the app explains. They go into each state's trail file after its trails: **trail-file format 2**. US build (Dec 2): 357,640 POIs; the 51 files total 60.9 MB (was 51.7). Published.
- **App:**
  - Room v9: POIs keep their state and details and are replaced or removed with it; `gauge_readings` caches crossings' readings
  - **map:** a chip row under the search bar (Water, Camping and Shelters on by default; Crossings, Trailheads, Peaks and views, Rangers, visitor centers and toilets, Towns and lodging), kept between launches; symbols drawn in code (a white glyph on a coloured circle), clustered into counted circles up to zoom 13, from zoom 10; tapping a cluster zooms in, tapping a POI opens its sheet
  - **sheet:** kind, elevation, description, and notes: water may be unreliable (springs, seasonal or intermittent taps), treat water, not drinking water, bear box, food storage rules, seasonal, opening hours, fee, reservation, backcountry, capacity
  - **crossings:** the nearest USGS gauge with a reading in the last two days (within about 15 km), its flow and gauge height, when it was measured and fetched, and a link to USGS; cached for offline, with a caution that the gauge may be on another stretch. From the new USGS Water Data API (`api.waterdata.usgs.gov`, no key): the old WaterServices API is retired by early 2027.
  - **trail pages:** "Along this trail" lists water, campsites, shelters and crossings within 300 m, by distance from the start
  - **offline:** POIs come with each state's trail file. Starting a map download now also downloads the trails and POIs of the states it covers that aren't on the phone.
- **Tests:** `PoiNoteTest` (notes, groups, stale readings, along-the-line maths), `StreamGaugesTest` (parsing the USGS answer, site names), `TrailFileReaderTest` (POI lines, unknown kinds skipped), `DaoTest` (POIs replaced and removed with their state), `MigrationTest` 8→9. All unit tests pass.

**Build notes:**

- **Colorado:** 18,368 POIs (3,727 trailhead parking, 3,461 peaks, 2,810 crossings, 1,975 shelters, 1,866 toilets, 1,699 lodging, 1,455 campsites, 551 viewpoints, 528 drinking water, 138 towns, 114 springs, 37 ranger stations, 7 lookouts), about 0.4 MB more in its file.
- **Emulator checks (Dec 2):** updated Colorado from the Offline tab; the chips, symbols and clusters around Boulder and Estes Park; Bluebell Shelter's sheet (6,089 ft); a crossing near Lumpy Ridge showed the Big Thompson gauge below Moraine Park, 4.7 mi away, 5.4 ft³/s and 3.95 ft, measured 12 minutes before; in flight mode, Royal Arch (downloaded in 12A) still shows Bluebell Shelter on the map and under "Along this trail", with its elevation profile.
- **Data:** OSM has no water mapped along Royal Arch, so the done-when's water half was seen elsewhere (taps and springs around Boulder) rather than on that route. Many `amenity=shelter` without a type are picnic shelters in town parks; only those typed as bus, picnic, field and similar shelters are left out. Lodging within 2 km of urban trails is plentiful.
- **Older app builds** (12B and before) can't read format 2: they keep the trails they have but can't update states until updated. Bear canister rules are only shown where OSM tags them; regional rules (e.g. the Sierra's canister areas) aren't in the data.

### Session 14A: Import and export

**Goal:** bring your trails from any app, and take them anywhere.

Session 14 was split in two (Dec 2, 2026): 14A is files in and out; 14B is the integration framework, MBTiles maps and the trail clean-up.

- [x] `:core:interop` import/export engine, one reader and writer per format, each with round-trip tests:
  - GPX (tracks, routes, waypoints), KML and KMZ, GeoJSON: import and export
  - FIT and TCX: import (export comes with health features in Session 19)
  - CSV: export of hike statistics
- [x] Import flow: Android "Open with", the share sheet and a file picker. Preview on the map, then save as a route, a recording or waypoints. Flag likely duplicates (same start time and geometry).
- [x] "Switching from another app" guide: how to export GPX or KML from AllTrails, Gaia GPS, Komoot, Wikiloc, onX Backcountry, CalTopo, OsmAnd and Outdooractive (plus Strava, Garmin Connect and Google Earth). These need no API or partnership.
- [x] Export any trail or route as GPX, KML/KMZ (opens in Google Earth) or GeoJSON from its page
- [x] **Format matrix:** which fields survive import and export in each format (timestamps, segments, waypoints, heart rate); test those fields instead of "re-imports unchanged"
- [x] A failed import leaves no partial route, recording or waypoints behind
- [x] **Search POIs and places offline** (added Dec 2): Explore search also finds Session 13's POIs (named peaks, campsites, shelters, springs, trailheads) and towns from the trail files, so "Longs Peak" or "Twin Lakes" works with no signal; the phone's geocoder stays for addresses when online

**Delivers:** file import and export for every common format.
**Done when:** GPX, KML, KMZ and GeoJSON files exported from other apps import correctly, and each re-imports unchanged after export from Ridgeline GPS.

**Status:** ✅ Done (Dec 2, 2026), emulator-verified. APK: `dist\session-14a-debug.apk`.

**Implemented:**

- **`:core:interop`** (plain Kotlin, unit-tested on the JVM): a `GeoFile` of tracks (segments of points with time, elevation, heart rate, cadence), planned lines and waypoints, and a reader and writer per format:
  - **GPX** 1.0 and 1.1 in; GPX 1.1 out with Garmin's TrackPointExtension (heart rate, cadence), which AllTrails, Strava, Gaia GPS and Garmin read
  - **KML/KMZ:** Placemarks with Points, LineStrings, MultiGeometry and `gx:Track`/`gx:MultiTrack` (so timed tracks keep their times), folders, and KMZ zips (`doc.kml` or the first `.kml`, with a size guard)
  - **GeoJSON:** Points, LineStrings, MultiLineStrings; times in `coordTimes` (togeojson, Gaia and CalTopo's convention); a `type` property keeps tracks apart from routes
  - **TCX** (activities and courses) and **FIT** in: FIT is decoded from Garmin's published protocol (no SDK), reading records (time, position, altitude, heart rate, cadence), compressed timestamps and developer fields, with a new segment at each timer stop
  - **CSV:** hike statistics in metric and imperial
  - files are recognised by their content first, then their name (shared files often arrive as "BIN" or without a name); XML parsing refuses DTDs (no XXE)
  - **format matrix** (`FormatMatrix`): GPX keeps everything; KML/KMZ keep names, tracks, segments, times, elevation, routes, waypoints and descriptions (not heart rate, cadence or symbols); GeoJSON as KML plus symbols; TCX and FIT (import only) keep tracks, times, elevation, heart rate and cadence. The round-trip test checks exactly these.
- **App:**
  - Room v10 (auto-migration): `places` for imported waypoints, and track points gain segment, heart rate and cadence, so imported hikes lose nothing
  - **import:** "Open with" and "Share" for GPS files (VIEW and SEND intent filters), and Import a file on the Plan tab; the preview shows the lines and waypoints on a map, what's inside, likely duplicates (a recording starting within a minute with a similar length, or a route of the same name and length), and for timed tracks whether to keep them as your hikes (recordings with times and heart rate) or as routes to follow; everything is saved in one transaction
  - **the Plan tab** is now a library of routes, recordings and places, with a page for each route or recording (map, distance, climb, moving time, export, download for offline, delete), CSV export of hike statistics and export of all places
  - **export** (GPX, KML, KMZ, GeoJSON) from routes, recordings, trail pages and long-distance stages, through Android's share sheet (a FileProvider for the app's `exports` cache)
  - **"Switching from another app?"** guide in the Plan tab
  - **offline POI search:** Explore's search lists matching POIs and towns from the trail files ("Peaks, camps, water and towns"), nearest first, with kind, elevation and distance; picking one opens its sheet on the map
- **Tests:** `GeoFilesTest` (round trips against the matrix, and files as Strava, AllTrails/Gaia, CalTopo, Google Earth, togeojson and Garmin TCX write them, a FIT file built byte by byte, bad and XXE files, CSV); `DaoTest` (imports saved together, and a failing import leaves nothing); `MigrationTest` 9→10; `LibraryTest` (moving time, duplicates, trail files). 167 unit tests pass.

**Build notes:**

- **Emulator checks (Dec 2):** the picker shows the GPX as a "BIN file" and it still imports (content detection); Mount Sanitas imported as a route of 1.2 mi and 1,292 ft (the trail file says 1,291 ft); a CalTopo-style KML gave a route and two places; importing the GPX again warned it was already there; exporting the route as GPX opened the share sheet, and sharing that file back into Ridgeline GPS gave the same name and length, flagged as a duplicate; in flight mode, searching "bluebell shelter" found it (0.6 mi away) and opened its sheet.
- **Heart rate and cadence** from imported FIT, TCX and GPX files are stored now, and shown with Session 19's health features.
- **Imported lines are kept exactly as drawn** (straight-line mode); Session 15 can snap them to trails.
- **Not tested on the emulator:** real FIT and TCX files from a watch (the unit tests build them field by field), and "Open with" from a file manager.

### Session 14B: Integration framework, MBTiles and trail clean-up

**Goal:** the base that every connected service plugs into, your own maps, and tidier trail data.

- [x] MBTiles import as a custom offline map layer, added to the Session 6 layer registry
- [x] `:core:integration` framework:
  - an `IntegrationProvider` interface (ID, capabilities, connect, disconnect, sync) and an Integration Manager
  - a consent record per provider, encrypted credential storage (Android Keystore)
  - a WorkManager sync queue that retries when connectivity returns
  - duplicate-activity detection
- [x] Profile → **Connected apps** screen: every provider is off by default and switched on separately
- [x] Every provider (Strava, Wanderer and the rest) has a "check this provider's terms" box ticked before it ships, as Session 21B does for avalanche.org
- [x] **Duplicate and split trails** (added Dec 2), from 10A's notes: in the pipeline, merge a trail mapped twice under near-identical names ("Precipice Trail" and "The Precipice Trail") and join pieces of one trail split by gaps or name changes (Angels Landing's two halves), keeping the old IDs pointing to the merged trail

**Delivers:** a tested integration framework ready for its first providers, MBTiles maps, and cleaner trail data.
**Done when:** an MBTiles file shows as a layer offline; a test provider connects, syncs through the queue after a network outage, and disconnects cleanly; Precipice Trail and Angels Landing each appear once.

- [x] **Less on the Explore map** (requested Dec 3): the "Download a state's trails in the Offline tab…" banner under the POI chips is gone; the Offline tab's Trails intro now says that each state also brings the water, campsites, shelters and other places the chips show
- [x] **Flyover position dot** (requested Dec 3): during a 3D flyover, a dot like the "you are here" dot (blue with a white ring) shows where on the trail the flyover is; it waits at the start before Play and stays put when paused

**Status:** ✅ Done (Dec 3, 2026), emulator-verified. APK: `dist\session-14b-debug.apk`.

**Implemented:**

- **MBTiles maps** (`core/data/usermaps`):
  - **adding a map:** from Map layers → Your maps → "Add a map file (MBTiles)", or by opening or sharing an `.mbtiles` file into the app (the import screen recognises a SQLite file and adds it as a map). The file is copied into the app and checked:
    - the tile format is read from the tiles themselves (PNG, JPEG or WebP); vector MBTiles are refused with a clear message, since a file carries no style to draw them with
    - zooms are clamped to the tiles actually in the file; bounds, name, credit (HTML stripped) and base map or overlay come from the metadata
    - a preview tile near the middle of the map is saved for the layer switcher
  - **the layer registry** now has the user's maps alongside ours (`MapLayers.userMaps`, a StateFlow). Base maps sit after ours; overlays sit over ours but under the trail lines. Map styles rebuild when one is added or removed. Tiles are answered on the phone from `mbtiles.ridgeline.invalid`, so 2D, 3D and offline all work the same.
  - **Your maps list:** each map has an Overlay switch (moving a showing map between base and overlay keeps it on), Remove (deletes the file; the default base map takes over if it was showing) and size and zooms. A new map is turned on and the camera moves to it. The credit line and the attribution sheet show the file's credit.
- **`:core:integration`:**
  - **providers:** `IntegrationProvider` covers ID, name, description, consent text and version, capabilities, connect, disconnect and sync. `Credentials` never prints its values.
  - **terms check:** a `TermsCheck` (terms URL, date checked, summary) is the "terms checked" box; `Providers.shippable` keeps any provider without one out of release builds (tested).
  - **`IntegrationManager`:**
    - `connect` records the consent (with the consent text's version), stores the sign-in encrypted and queues the first sync
    - `disconnect` tells the provider (best effort), deletes the sign-in, withdraws the consent, cancels and clears the queue, and forgets which activities were synced; hikes already brought in stay
    - `runQueued` syncs: no connection → retried; revoked sign-in → stops and asks the user to reconnect; a refreshed sign-in is saved
  - **duplicate activities:**
    - an activity synced before is skipped by its provider ID
    - one that matches a hike already on the phone (same start within a minute, similar length: the 14A rule) is noted, not added
  - **sign-ins:** `CredentialStore` keeps each provider's sign-in as AES-256-GCM, with a key in the Android Keystore, in the no-backup folder (sign-ins don't travel in backups).
  - **sync queue:** a unique WorkManager job per provider, which needs a network connection and backs off exponentially (`IntegrationSyncWorker`).
  - **Room v11** (auto-migration): `integration_consents`, `sync_jobs`, `synced_activities`.
  - **test service:** a debug-only provider. Each sync reaches our map host, so it fails with no signal like a real service, and brings in today's sample hike.
- **Profile → Connected apps:**
  - every provider is listed off; switching one on shows what it shares and needs Connect
  - status shows "Waiting for a connection to sync" when offline, then the last sync time, and has a Sync now button
  - switching off asks first, and says the hikes stay
- **Trail clean-up** (`tools/mapbuild/dedupe.py`, run by `trails.py` for every state):
  - **copies:** a trail lying 90% on another with a related name (the same words in order, ignoring "the", "trail" and the like) goes into it. Between same-name copies, a route relation wins, then the longer trail; otherwise the narrower name goes.
  - **pieces:** same-name pieces within 100 m of each other that don't overlap are joined into one trail. Generic names ("Connector", "Loop", "Spur" and similar) are never joined.
  - **aliases:** dropped IDs are written as the kept trail's `"aliases"`, an optional field (format stays 2).
  - **in the app:** aliases go into a `trail_aliases` table (Room v11). Installing a state moves saved trails and offline trail maps from an alias to its trail. Opening an old trail ID shows the merged trail, and aliases go with their trail.
- **Flyover dot:** a MapLibre GL JS marker styled like the location dot, which follows the terrain.
- **Fix:** 14A's import and FIT reader used `InputStream.readNBytes` (Android 13+ only), which would crash on Android 8–12. They now use `readAtMost` from core:interop.
- **Tests:**
  - `MbtilesTest` (formats, vector refusal, metadata, TMS rows)
  - `MapLayersTest` (user maps in drawing order, saved choices)
  - `DaoTest` (aliases move saved trails; disconnect clears the queue)
  - `MigrationTest` 10→11
  - `IntegrationManagerTest` (off by default; connect; a sync that fails offline stays queued then succeeds; no duplicates; disconnect; revoked sign-in; the WorkManager queue waits for the network and runs when it returns; release builds offer only checked providers; sign-ins stored sealed)
  - `tools/mapbuild/test_dedupe.py` (copies, related names, joined pieces, separate trails, generic names)
  - 186 unit tests pass, plus 6 Python tests

**Build notes:**

- **Emulator checks (Dec 3):**
  - **MBTiles:** a test grid MBTiles (74 tiles, zoom 10–15 over Boulder) added from the picker came in as an overlay, turned on and showed in flight mode, each tile labelled with its zoom/column/row, with its credit on the map. Removing it deleted the file and took it off the map.
  - **Connected apps:**
    - **in flight mode:** connecting the test service showed "Waiting for a connection to sync"
    - **back online:** turning flight mode off ran the queued sync by itself, and "Test hike 2026-12-03" (1.3 mi, 40 min) appeared under Recordings
    - **Sync now:** didn't add it twice
    - **disconnecting:** removed the encrypted sign-in file
  - **Flyover:** the dot moved along Mount Sanitas during the flyover.
- **Trail clean-up across the US** (rebuild of Dec 3, version 2026-12-03):
  - **Maine:** 3,441 trails → 3,326; the Precipice Trail is kept as its route relation, with "The Precipice Trail" (w128538064) as an alias.
  - **Utah:** 4,550 → 4,178; Angels Landing appears once, inside "Angels Landing Trail--West Rim Trail", with the short "Angels Landing Trail" path as its alias.
  - **elsewhere:** Colorado 815 merged, California 1,050, Arizona 487.
  - **across the US:** 134,309 trails after 12,382 copies and pieces were merged.
  - **published:** all 51 states went to R2 as version 2026-12-03 (approved Dec 3). On the emulator, Colorado offered the update; Maine downloaded with 3,326 trails, and searching "precipice" lists the Precipice Trail once.
- **Not tested on the emulator:**
  - opening an `.mbtiles` through "Open with" (same code as the picker)
  - a 512-pixel or JPEG MBTiles from a real tool (the unit tests cover formats)
- **Deferred:** the Wanderer provider (optional) waits for the first real providers (Strava with Session 19's health features, or when a Wanderer server is available to test against). The framework is ready for it: a provider class, a `TermsCheck`, and binding it into the set.
- **During testing:** the emulator showed "isn't responding" while the US trail rebuild was using the computer's CPU. The trace showed the app's main thread answering Android's own assist request, not stuck in app code.

## Phase 4: Route planner (Sessions 15–17D, with 15B, 16A/B and 17A–D)

By the end of Phase 4 an experienced hiker can plan a multi-day trek from scratch, offline if needed, and move it to any GPS device as GPX.

### Session 15: Waypoints and snap-to-trail

**Goal:** draw a route that follows real paths.

- [x] Tap to add, drag to move, long-press to delete waypoints; undo/redo
- [x] Routing modes: snap to trails (hiking profile), snap to roads/tracks, straight line (off-trail)
- [x] Embed BRouter with hiking profiles; download its routing data with offline regions
- [x] ~~Online fallback to a server router when on-device data is missing~~ **Changed Dec 3 (your decision):** no server. When a route needs routing data that isn't on the phone and there's a signal, the app downloads that area's routing tile from our R2 mirror and routes on the phone; with no signal it says so and draws a straight line. Our own BRouter server may come later.
- [x] **Routing data pipeline:** build (or mirror) BRouter's routing segments (.rd5) monthly into R2 with the other map files, instead of depending on BRouter's own server; offline downloads include the routing data for their area
- [x] When a route leaves downloaded routing coverage, say so plainly and offer to download the missing area; never fail silently
- [x] **Draw a route with a finger** (idea, Dec 2): **Moved to Session 15B**, done there Dec 3

**Delivers:** a working route editor in the Plan tab.
**Done when:** in flight mode, a route snaps to paths inside a downloaded area.

**Status:** ✅ Done (Dec 3, 2026), emulator-verified. APK: `dist\session-15-debug.apk`.

**Implemented:**

- **BRouter on the phone:** `third_party/brouter`, BRouter's routing engine (core, mapaccess, codec, expressions and util), vendored unchanged from v1.7.10 (MIT licence, commit `4d2639a`) as the `:brouter` Java library, with a README on how to update it. It runs in-process with no BRouter app and no server.
- **Routing modes:**
  - **Trails:** BRouter's `hiking-mountain` profile with `path_preference` 20, `hiking_routes_preference` 0.5 and SAC up to T5.
  - **Roads & tracks:** the same profile as it ships (SAC up to T3).
  - **Straight line:** needs no router.
  - Each leg keeps its own mode, so one route can mix them.
- **Routing data** (`tools/mapbuild/routing.py`):
  - **source:** mirrors the 5×5° tiles from brouter.de that touch the 50 states and DC (92 tiles, 1.79 GB), with the `lookups.dat` and profile they were built for.
  - **checks:** each file's size and SHA-256 are in `routing/manifest.json`.
  - **updates:** tiles that haven't changed aren't fetched again.
  - **publishing:** `publish.py routing --product routing` uploads new tiles, then the manifest.
- **On the phone** (`core/data/routing`):
  - **`RoutingData`:**
    - keeps tiles in the app's files, each checked against the manifest
    - if the data is rebuilt with a new `lookups.dat`, replaces old tiles, which the new file can't read
    - works with the cached manifest offline
  - **`RoutePlanner`:**
    - routes one leg at a time on a single thread
    - first works out which tiles a leg needs (a 0.05° margin, so a route near a tile edge has both tiles)
    - answers `Routed` (with elevations), `NeedsData(tiles)` or `NoPath`
  - **offline map downloads** queue their area's tiles (`RoutingDataWorker`, one WorkManager job per tile)
  - **Offline tab:** a Routing data section shows how many areas and how much space, with Delete
- **Route editor** (Plan → New route, or Edit on a route's page):
  - **the map:** tap to add a waypoint, drag a waypoint to move it (it follows the finger, and the legs re-route on release), long-press one to delete it (with a haptic tick)
  - **controls:** undo and redo, reverse, and the mode chips
  - **legs:** routed legs are orange; straight-line legs are purple; legs waiting for data or with no path are grey
  - **summary card:** distance and climb, plus a plain message when data is missing:
    - with a signal, the data downloads by itself, with a size and a progress bar
    - with no signal, the card says the leg is drawn straight and how to fix it
    - when no path joins two points, it says so and suggests moving the point or using Straight line
  - **credit line:** OpenStreetMap and BRouter, with BRouter also in the attribution sheet
- **Saving:**
  - **Room v12:** each waypoint keeps the leg that reaches it (mode, how it was drawn, and its line with elevations), so editing a route offline keeps legs already routed
  - **older and imported routes** are cut at their waypoints and kept as drawn
  - **`PolylineCodec.encodeWithElevation`** stores elevations to 0.1 m
- **Map:** `TrailMap` gained a long-press hook and a drag hook (`MapDragHandler`) that takes touches starting on a waypoint and lets the rest pan. `MapStyle` has editor layers (legs by source, numbered waypoints S…F).
- **Tests:**
  - `RoutePlanningTest` (tile names and edges, append, move, delete, stale results, reverse, undo/redo and its limit, saving and loading legs, older routes, elevation encoding)
  - `MapStyleTest` (editor layers, unique layer ids with the editor on)
  - `MigrationTest` 11→12
  - 201 unit tests pass
  - also checked off the device: BRouter routed Mount Sanitas trailhead to summit on the mirrored tile in 0.1 s

**Build notes:**

- **Emulator checks (Dec 3), in flight mode with Boulder's two tiles on the phone:**
  - **adding:** S at Chautauqua, then points up the trails; the legs followed the paths (2.5 mi)
  - **dragging** waypoint 1 re-routed both legs (1.5 mi)
  - **long-press** deleted it (1.7 mi); undo brought it back (2.5 mi); redo removed it again
  - **straight line:** a leg to Green Mountain's summit drew purple
  - **saving** opened the route's page (3.0 mi); Edit reopened it with every leg as drawn
  - **missing data:** before the second tile was there, the route near 40° N said plainly that routing data was missing and drew straight; it routed once the tile arrived
- **Climb on straight legs:** straight-line legs have no elevations yet, so their climb isn't counted. Session 16 samples elevation along every leg.
- **Blank screen, seen once:** after a drag, the app stopped drawing until restarted. Three repeats of the same steps didn't reproduce it, and no not-responding report or crash was logged; to watch on a real phone.
- **Routing data published** to R2 on Dec 3 (`routing/2026-12-03/`, 92 tiles, and `routing/manifest.json`). On-demand download checked on the emulator: with no routing data on the phone and a signal, the first leg showed "Downloading routing data for this area (58 MB)…". It fetched W110_N40 and W110_N35 in about 10 seconds with their sha256 checked, then routed the leg by itself.
- **Automatic trail downloads** (added Dec 3, after the session): Explore used to say "No trails here" in any state not downloaded, even though the base map draws its trails.
  - **What it does now:** when the map comes to rest at zoom 8 or closer with a signal, the trails of the state under the centre download by themselves (`TrailAutoDownload`). The area button says "Getting Kansas trails…" meanwhile.
  - **Which state:** state boxes are rectangles, so near a border up to two states are fetched, smallest box first.
  - **Deleting:** a state the user deletes isn't fetched again automatically until they download it themselves.
  - **Switch:** "Download trails automatically" in the Offline tab, on by default.
  - **Cost:** states are 0.1 to 6.4 MB (California).
  - **Checked on the emulator:** searching for Wichita showed "Getting Kansas trails…", then "4 trails here" a few seconds later. Kansas (585 trails, 280 kB) then appeared in the Offline tab.

### Session 15B: Draw a route with a finger

**Goal:** sketch a route on the map and have it follow the paths.

Split from Session 15 (Dec 3, 2026). **Status: ✅ Done (Dec 3, 2026), emulator-verified.**

- [x] **Draw a route with a finger** (idea, Dec 2): a draw mode where the finger sketches the line on the map; the sketch is simplified to waypoints a few hundred metres apart, and each stretch snaps to paths where they're close and stays freehand where they aren't; a Pro candidate
- [x] Undo removes the whole sketch; the result is an ordinary editable route (Session 15)

**Implementation notes:**

- **Turning it on:** a pencil button beside Save. While it's on, one finger draws instead of panning; turn it off to move the map. A tap while drawing still adds a waypoint.
- **The live line:** drawn in blue under the finger (`SKETCH` in the editor's leg layer).
- **From sketch to waypoints** (`Sketches` in `RoutePlanning.kt`, pure and unit-tested):
  - a waypoint every 250 m along the drawn line, plus the end; a last stretch under 125 m joins the one before
  - a sketch starting within 40 m of the route's end carries on from it
- **Snapping:** each stretch is routed in the current mode (Trails or Roads & tracks). The routed line is kept only if it stays within 60 m of the drawing all along and is no more than twice as long, plus 100 m.
- **Otherwise:** the stretch stays as drawn, simplified to within 10 m, as a purple straight-line-mode leg that keeps its shape. If BRouter finds no path, it does the same. In Straight line mode the whole sketch stays as drawn.
- **Undo and editing:** the whole sketch is one edit, so a single Undo removes it and Redo brings it back. The result is an ordinary route: waypoints can be dragged or deleted, and it saves and re-opens like any other.
- **Not decided:** whether drawing is Pro only. It's free for now, like the rest of the editor; the decision goes with the Pro split.

**Build notes:**

- **Checked on the emulator:**
  - a line drawn along Baseline Road and the trail up to Chautauqua became an orange routed route (0.7 mi)
  - a line drawn straight up the open slope below Flagstaff Mountain stayed purple, as drawn, carrying on from the first sketch
  - Undo removed each sketch whole, and Redo restored it
- **First try at the button:** a "Draw" chip after the mode chips was cut off at the screen edge, so it became the pencil button in the top row.
- **Climb on drawn stretches:** not counted, since they have no elevations, same as straight-line legs. Session 16 covers it.

**Delivers:** fast route sketching.
**Done when:** a line drawn along a trail with a finger becomes a route that follows the trail, and a stretch drawn across open ground stays as drawn.

### Session 16A: Elevation profile and stats

**Goal:** know where the climbing is.

Split from Session 16 (Dec 3, 2026); the difficult-section warnings are Session 16B. **Status: ✅ Done (Dec 3, 2026), emulator-verified; the stats match OnX for Royal Arch within 5%, but are about 9% above the most-quoted climb figure (see the build notes).**

- [x] Interactive elevation profile linked to the map (scrub the chart, the marker moves)
- [x] Distance, ascent, descent, max/min height, estimated moving time (adjustable pace)
- [x] Steepness colouring along the line
- [x] Save, rename, duplicate and reverse routes

**Delivers:** route stats you can trust.
**Done when:** stats for a known route match its published figures within ~5%.

**Implementation notes:**

- **One source of elevation:** the editor and the route page both measure the line from the elevation tiles (the same ones as the 3D view and the trail pages), so routed, straight and hand-drawn legs all count. The routed legs' own BRouter heights are only a fallback.
  - The editor measures 0.7 s after the line stops changing, keeping the last profile on show meanwhile.
  - Saving stores the climb and descent of a profile measured for exactly that line.
- **Shared section:** `RouteStatsSection` in `:feature:map`, used by the editor and the route page.
  - Distance, moving time, climb, descent, highest and lowest.
  - Pace chips (Relaxed, Average, Brisk), stored as the `hikingPace` preference.
  - A Steepness chip with a legend.
  - The profile chart.
- **Chart moved:** the profile chart moved from `:feature:trails` to `:feature:map` (`ElevationProfileChart.kt`, with `ProfileState`), so trail pages, long-distance routes and routes share it. It can now colour its line by steepness and take a height.
- **Moving time** (`RouteStats.movingTime`): Tobler's hiking function scaled to the pace's flat speed (3.2, 4.0 or 4.8 km/h), over grades measured across 100 m. With no elevation it's flat-ground time. No stops are included.
- **Steepness** (`RouteStats.steepness`):
  - **Bands:** under 10%, 10–20%, 20–30% and over 30%, up or down, by grade over 100 m.
  - **Map:** the runs are drawn in their colours on the route page's map (with a white halo, not the yellow selection one) and in the editor, in place of the leg colours.
  - **Chart:** the profile line takes the same colours.
- **Cursor:** scrubbing the profile marks the point on the map, the orange marker on the route page and the yellow circle in the editor.
- **Route page** (a menu beside Edit):
  - **Rename.**
  - **Duplicate:** saves "Name (copy)", with its waypoints, legs and stages, and opens it.
  - **Reverse:** each leg is kept as drawn, climb and descent swap, and stages are renumbered from the new start.
  - **Save** was already there (Session 15).
- **Editor panel:** shows "1.8 mi · climbs 1,365 ft · 1 h 15 min". "Elevation and stats" opens the full section with a shorter chart and hides the tips.

**Build notes:**

- **Done-when check:** Royal Arch from the Chautauqua trailhead (Boulder), planned in the editor:
  - **One way:** 1.82 mi, climb 1,365 ft, descent 156 ft.
  - **Out and back:** 3.65 mi and 1,521 ft of gain.
  - **Against published figures:**

    | Source | Distance | Gain |
    | --- | --- | --- |
    | OnX (3.47 mi, 1,488 ft) | +5.1% | +2.2% |
    | The Outbound (3.5 mi, about 1,400 ft) | +4.2% | +8.6% |
    | hikingandfishing.com (3.2 mi, 1,417 ft) | +14% | +7.3% |

  - Published figures for this hike themselves differ by up to 20%. Ours start from Baseline Road, a little before the usual trailhead. The climb rule is the trail pipeline's (25 m samples, 3 m threshold), kept so routes and trail pages agree. If climbs read high on other routes too, smoothing the elevation before counting is the fix to try, for both the pipeline and the phone.
- **Also checked on the emulator:**
  - the stats on the route page match the editor's
  - Rename, Duplicate (opens "Royal Arch (copy)") and Reverse (climb 150 ft, descent 1,351 ft) all work
  - steepness colours show on both maps and the chart, and scrubbing moves the marker
- **First tries:**
  - The steepness line first had the yellow selection halo, which read as the 10–20% band.
  - The Steepness chip sat after the pace chips and was cut off.
  - Both are fixed.
- **Panel size:** the editor's open stats panel still covers about half the map. Revisit it with the Session 25 layout work.

### Session 16B: Difficult-section warnings

**Goal:** know before you go if part of a route may be beyond you.

Split from Session 16 (Dec 3, 2026). **Status: ✅ Done (Dec 3, 2026), emulator-verified.**

- [x] **Difficult-section warnings** (idea, Dec 2): flag passages that may be beyond a hiker before they set off: scrambles and alpine paths (OSM `sac_scale` T3 and up), via ferratas, faint paths (`trail_visibility`), very steep grades and stream crossings; marked on the line and listed with distances. Repeating them ahead of time during navigation is Session 20B's.
- [x] **Where the tags come from:** BRouter records each way's tags on the routed track (`MessageData.wayKeyValues`, in detail mode). Its lookup table has `sac_scale`, `highway=via_ferrata`, `ford` and `trail_visibility`, so all four come from the routed legs. They're saved per leg (Room v13).
- [x] **Very steep grades** come from the Session 16A profile (over 30% for 50 m or more). **Stream crossings** come from the crossing POIs (Session 13) within 25 m of the line.

**Delivers:** warnings you see while planning.
**Done when:** a route over a known scramble (e.g. the Third Flatiron's descent paths or a T3+ summit route) lists it with its distance from the start, and a route along easy paths lists nothing.

**Implementation notes:**

- **Reading the tags:** BRouter keeps a way's tags in a package-private class, so `third_party/brouter/src/main/java/btools/router/WayTags.java`, our one addition to the BRouter copy and noted in its README, reads them per track node.
- **Flagged runs:** `WayFlags.runs` turns the tags into runs on each leg (`LegFlag`: hazard, first and last leg point, SAC grade). It flags:
  - `sac_scale` demanding_mountain_hiking (T3) and up
  - `highway=via_ferrata`
  - `trail_visibility` bad, horrible or no
  - any `ford` but no
- **Storage:** the runs are saved per leg in `waypoints.leg_flags`, as text like `SCRAMBLE:12:40:4`. This is Room v13, `AutoMigration(12, 13)`. Reversing a route flips them.
- **Combining everything** (`RouteWarnings.find`): leg flags, steep runs from the profile and crossing POIs, each with its start and length along the whole route.
  - A crossing within 50 m of a flagged ford isn't listed twice.
  - Pieces of the same hazard within 30 m are joined, including across a waypoint.
- **Where they show:**
  - "Difficult sections" at the end of the stats section (editor and route page), with "N from the start · M long" or "At the start". Tapping one moves the marker there.
  - A red mark on the map at each section's start.
  - A one-line count in the editor's closed panel.
  - A note that the data is OpenStreetMap's and the elevation model's, so check conditions.
- **Older routes:** routes saved before 16B have no leg flags, so they show only the steep stretches and crossings until their legs are routed again.

**Build notes:**

- **Checked on the emulator:**
  - **Hard route:** below Nebel Horn, over Bear Peak to South Boulder Peak (0.9 mi). It lists "Very steep, up to 49%" from the start (0.3 mi), "Demanding path, may need hands (SAC T3)" at 0.6 mi (0.3 mi long, the South Boulder Peak Trail) and "Very steep, up to 40%" at 0.8 mi.
  - **After saving**, the route page lists the same sections and marks them on its map, so the flags survive the database.
  - **Easy route:** 0.9 mi of the Boulder Creek Path lists "None found on the map data."
- **Panel size:** the editor's open stats panel got taller with the list, so it's now capped at 340 dp and scrolls.
- **Name clash:** `Hazard` was already the name of the user hazard reports (Session 23), so this one is `RouteHazard`.

### Session 17A: Multi-day stages and GPX

**Goal:** break a trek into days and share it with any device.

Split from Session 17 (Dec 3, 2026); alternates, mile markers and resupply are Session 17C. **Status: ✅ Done (Dec 3, 2026), emulator-verified.**

- [x] Split a route into stages at waypoints, campsites or shelters; per-stage stats and profile
- [x] Attach overnight stops (campsite, shelter, lodging POI) and water refills per stage
- [x] Stage-aware GPX and KML export with the Session 14 engine (one track per stage, overnight stops as waypoints), always free
- [x] Android share sheet for routes and stages

**Delivers:** multi-day planning with GPX in and out.
**Done when:** a GPX exported from the app opens correctly in another app or GPS unit, and re-imports unchanged.

**Implementation notes:**

- **Days section** on a route's page (`RouteDaysSection`):
  - "2 days" to "5 days" split the route by moving time at the user's pace, each cut moved to a campsite, shelter or lodging within 1.5 km.
  - "Show N stops near the route" lists those within 300 m, in order along the route; tapping one ends a day there.
  - Each day shows distance, climb, time, its night stop and the water within 150 m, with distances into the day. "No water sources known" is in red.
  - "Join with next day" removes a day end, and "One day" removes them all.
  - Tapping a day shows it alone: orange on the map over the grey route, with its own stats and profile.
- **Splitting:** a day can end anywhere. `RouteDraft.splitAt` adds a waypoint on the line, splitting that leg into two that keep their shape and Session 16B flags (unit-tested). Waypoints within 30 m are reused.
- **Model:** `DayPlanning` (stages from day-end waypoints, even splits, locating POIs along the route) and `ElevationProfile.slice`.
  - Days keep their name and night stop where they still end at the same place.
  - The route editor keeps a route's days through edits the same way: before, saving from the editor dropped them.
- **Export** (`routeFile`): a route with days is written as one track per day ("Day 1", "Day 2"…), each night's stop as a waypoint (`desc` "Night N"; `sym` Shelter, Lodging or Campground), and `ridgeline-days` in the GPX metadata keywords. KML puts it in the Document's ExtendedData. Other apps see ordinary tracks and waypoints.
- **Import:** a GPX with that keyword and untimed tracks comes back as one route.
  - **Days:** a waypoint at each day end, each day's line as its leg, and a stage per track.
  - **Night stops:** each "Night N" waypoint is matched by name within 50 m to the downloaded campsite, shelter or lodging, and set as that day's stop again. The waypoints are also kept as places.
- **Sharing:** Export already opens the Android share sheet (Session 14A). Each day also has "Share this day", for just that day's track and night stop.
- **Route page line:** the page now takes its line from the route itself, not the export file, which has a track per day.

**Build notes:**

- **Checked on the emulator, with Royal Arch:**
  - "2 days" ended Day 1 at Bluebell Shelter. Day 1 was 0.9 mi, 475 ft, 30 min, with one water source; Day 2 was 0.9 mi, 887 ft, 44 min. Together they match the whole route.
  - Tapping Day 1 showed it alone on the map and in the stats.
- **The exported GPX:**
  - It has no errors against the official GPX 1.1 schema (topografix.com).
  - gpxpy (a widely used GPX library, standing in for another app) reads the two day tracks (0.89 and 0.93 mi) and the shelter waypoint.
- **Re-importing it** through "Open with" gave one route with the same geometry (identical encoded line), the same distance, three waypoints, the same two days and Bluebell Shelter as Day 1's stop.
- **Not tested here:** opening it on a Garmin unit or in a third-party phone app, which is for the field-testing session (26).
- **Seen once:** an "Open with" sent to the app while it was starting from cold opened Explore, not the import screen. It worked with the app already running. Check it on a phone.
- **Import screen:** it describes the file as "2 tracks", not "a route with 2 days". Worth rewording later.

### Session 17B: Generate a Hike

**Goal:** a ready-made loop of the length you want, from where you are, in two taps. (Requested Dec 2; like Mapy.com's "Nearby trips".) **Status: ✅ Done (Dec 3, 2026), emulator-verified; running and stroller profiles and everyday town POIs are deferred (see below).**

- [x] "Generate a Hike" from the Plan tab, a long-press on the Explore map, a POI's sheet ("Loop from here") and a trail page ("Loop"): start from my location, or the point pressed. A search result works through its map position (search, then long-press).
- [x] A length slider (1 to 25 mi, or 2 to 40 km), showing length and estimated time at each end and the current loop's stats. The loop is rebuilt when the slider is let go, not while it moves, since each loop is several routed legs.
- [x] Loops built by the Session 15 router, preferring trails, paths and quiet roads, and roads where there's nothing else; several different loops for the same length ("Try another")
- [x] **Reach a trail when one is in walking distance** (added Dec 3): whenever a trail is within reach for the chosen length, the loop always tries to walk there, follow the trail, and come back. The trail section counts toward the length, and the screen says which trail it uses ("Walks to the Flagstaff Trail and follows it for 3.4 mi"). Only when no trail loop fits the length does it make a neighbourhood walk.
- [x] Activity modes sharing the same tool: hiking (trails) and walking (roads and tracks). **Deferred:** running and strollers (no steps, smooth surfaces) need their own BRouter profiles; add them with the Session 25 profile work or on request.
- [x] The loop's elevation profile and stats (Session 16) and the Session 13 hiker POIs along it, in a list by distance along the loop. **Deferred:** everyday POIs for town walks (parks, playgrounds, cafés, shops, bus stops) aren't in our POI files; that's a trail-pipeline addition (Session 13's `pois.py`).
- [x] Adjust it: saved as a route, it opens in the editor (Session 15), where the line can be dragged and re-routed
- [x] Save it as a route (Plan tab), share it, download its corridor for offline (Session 8), all from the route page it opens on; works offline where the routing data is downloaded. Starting to follow it is Session 20.

**Delivers:** one-tap loop hikes of a chosen length.
**Done when:** from a point in a city and a point near trails, the slider gives loops within ~10% of the chosen length that follow trails where they exist (from a street a short walk from a trail, a long enough loop goes to the trail and along it), with POIs along them, including in flight mode inside a downloaded area.

**Implementation notes:**

- **Always a loop** (reworked Dec 3 after the first try): every hike starts and ends at the same point and comes home a different way.
  - **First version:** it ran out to a trail's end and back along the same path, so a longer slider setting only added more back-and-forth along the same trail. The distance changed but the line on the map didn't.
  - **Now:** the loop follows the trail one way only, never turning back along it, and returns through a via point pushed out to one side.
  - **Closing:** the line is joined to the exact start, so it visibly closes there.
- **Our own loop builder** (`LoopGenerator` in `:core:data`), not BRouter's round-trip mode. That mode only puts points on a circle, with no length control and no way to aim for a trail. Ours routes each leg with the same `RoutePlanner` as the editor.
- **Trail loops:**
  - Downloaded trails whose nearest point is within 30% of the loop's length are candidates, nearest first.
  - The loop goes start, the nearest point of the trail, along the trail one way (a point every 500 m, stopping at its end), a via point to one side of the way home, then the start.
  - It lengthens with more trail first, then a wider way home, and shortens the other way round, up to 6 tries.
  - Each trail is tried each way along it and with the way home on each side; "Try another" steps through these.
- **Loops on the paths around:** four points on a circle through the start, its centre on a different bearing per attempt (the golden angle). The circle is resized by narrowing in between the last size that came out too short and the last too long (up to 8 tries), because the routed length jumps as the circle crosses onto other paths.
- **Retracing:** each loop is scored by `LoopPlanning.retraced`, the share of its length that runs back over itself (an out-and-back scores about 1, a clean ring 0). A loop retracing more than 25% is passed over; the screen notes it if over 5%.
- **Dead ends:** `LoopPlanning.trimSpurs` removes the dead-end spurs where a waypoint landed at the end of a path, so the route went in and straight back out. Both legs are cut back to where they part.
- **Choosing:** the first loop within 10% of the length that retraces no more than 25% is shown. Trails are tried first, then up to three circles; if none qualifies, the best by length error plus retracing.
- **Pure geometry** in `LoopPlanning` (`:core:model`, unit-tested): destination, bearing, circle, trails within reach, one-way walks along a trail, the way-home via point, retracing, spur trimming and closing at the start. `DayPlanning.locate` now projects onto the segment properly, which also makes 17A's stop and water distances exact.
- **The screen** says "Building a loop of about 8 mi…" while it works, greying the last loop's summary, so it's clear the map will change.
- **Routing data:** missing data downloads by itself with a signal, as in the editor. Without one, the screen says to download the area in the Offline tab.
- **Saving:** names the route "Flagstaff Trail loop (4.0 mi)" or "Loop (4.0 mi)" and opens its page.

**Build notes:**

- **Checked on the emulator after the rework**, each loop closing at its start:

  | Start | Asked | Got | The loop |
  | --- | --- | --- | --- |
  | Chautauqua | 2 mi | 2.1 mi | A ring on the paths around |
  | Chautauqua | 4 mi | 3.8 mi | Out along the Flagstaff Trail for 1.5 mi, home another way |
  | Chautauqua | 6 mi | 6.1 mi | The Flagstaff Trail, a wider way home |
  | Chautauqua | 8 mi | 7.5 mi | Over Green Mountain, with no retracing |
  | Chautauqua | 12 mi | 11.6 mi | Round Green Mountain and Table Mountain |
  | Chautauqua | 16 mi | 17.0 mi | Up past Mount Sanitas and through town |
  | Downtown Wichita | 4 mi | 3.9 mi | The Wichita Bike Path, home by streets |
  | Downtown Wichita | 8 mi | 7.6 mi | The Wichita Bike Path, home by streets |

  Each length gave a visibly different loop.
- **Before the rework:**
  - **Flight mode:** in Wichita, "Try another" made a loop from the downloaded routing data.
  - **POIs:** the Boulder loop listed its trailheads and Stone Shelter by distance along it.
  - **Saving** opened "Flagstaff Trail loop (4.0 mi)" as a route.
  - The rework changed only how loops are shaped, not those paths.
- **Tuning along the way:**
  - A trail loop was first accepted up to 25% off (4.7 mi for 4 mi); it now needs 10%.
  - A 12 mi loop first came out 13.6 mi until the circle's resizing narrowed in properly.

### Session 17C: Long-distance extras

**Goal:** plan long trails with the numbers and stops hikers use.

Split from Session 17 (Dec 3, 2026). **Status: ✅ Done (Dec 3, 2026), emulator-verified for resupply towns and alternates. Trail miles are built but hidden until they can be calibrated (see below). PCT, AT and CDT calibrated Dec 12 (see "PCT miles from the PCTA", "AT miles from the NPS" and "CDT miles from the Forest Service" below); the Long Trail stays hidden. JMT from the Forest Service's itinerary miles (see "JMT miles" below).**

- [x] Alternate route segments (bad-weather or variant lines): the CDT's 11, from OSM. OSM doesn't tag the PCT's or AT's alternates (e.g. Eagle Creek), so those have none yet.
- [x] **Moved to after v1 (Dec 11), waiting on data:** built and hidden; turns on with no app update once landmark miles are in `longdistance.py`. **Mile markers on long-distance routes** (added Dec 2): the route's own trail miles (PCT, AT, CDT) on the map, on stages and in search ("mile 702"), so hikers can use the same numbers as guidebooks and water reports. **Built, hidden:** see the notes.
- [x] **Resupply and town info** (added Dec 2): the nearest post office, groceries, lodging and transport, with distance off trail. Listed by town, not by road crossing (see the notes).

**Delivers:** guidebook-style long-distance planning.
**Done when:** the PCT shows a mile marker that matches a published waypoint's mile within 0.5 mi, and a road crossing lists the nearest town's post office and groceries.

**Implementation notes:**

- **New fields in the long-distance routes file** (`longdistance.py`): `miles`, `alternates` and `towns` on each route.
  - Older apps ignore them, so the format stays 1.
  - The app stores them as one JSON column, `long_distance_routes.extras` (Room v14, `AutoMigration(13, 14)`), read by `LongDistanceExtras` in `:core:database`.
- **Trail miles:**
  - **Stored as anchors:** pairs of (metres along our line, official mile).
  - **Calibration:** with no openly licensed landmark miles found, the anchors are just the two ends, stretching our line evenly to the published length. PCT 2,653, AT 2,197.4, CDT 3,028, JMT 211 and LT 272 mi (Wikipedia).
  - **Why they're hidden:** our OSM PCT line measures about 31 mi short of official mileage between Warner Springs and Cajon Pass. Even stretching leaves miles up to ~30 mi off guidebook numbers there.
  - **The decision (Dec 3):** you chose to hide them rather than show "≈" miles that far off. The app shows trail miles, "Go to mile" and "mile 702" search only when a route's miles are calibrated (`approximate: false`). Until then stages show distance walked.
  - **Ready for later:** the code is all built. Adding landmark miles to `LANDMARK_MILES` in `longdistance.py` and republishing the routes file turns them on with no app change.
- **Where the landmark miles could come from:**
  - **PCTA:** PCT mile-marker data, rebuilt each January. **CC BY 4.0** (owner, Dec 12: commercial use allowed with credit to the PCTA), so the PCT can be calibrated now; see `docs/permissions.md`.
  - **ATC:** the AT Data Book and the NPS/ATC centerline, marked © 2023.
  - **CDTC:** map sets with mile markers.
  - **Your own:** landmark miles from your guidebook (facts) also work.
- **PCT miles from the PCTA (Dec 12):** the owner downloaded the PCTA's full centerline (`Full_PCT.gpx`, 500 MB, CC BY 4.0, kept outside the repo).
  - `tools/mapbuild/pct_miles.py` joins its 94 tracks south to north (CA A–R, OR B–G, WA H–L, no gaps). The line measures 2,653.0 mi, the official length, so distance along it is the PCTA's mile.
  - It writes a landmark every mile to `tools/mapbuild/landmarks/pct-miles.json` (80 KB, in the repo, so the monthly build has it).
  - `longdistance.py` places each landmark on our OSM line (within 300 m, measured every 50 m) and drops any out of order. The anchors carry the credit, which the route page shows under "Go to mile".
  - **Checked** against the published Dec 7 routes file: all 2,653 landmarks placed; at the half-mile points between them the median error is 0.00 mi, 95% within 0.02 mi, the worst 0.50 mi (where our OSM sections meet), rechecked after the `walk_line` fix below. Meets the done-when's 0.5 mi.
  - These are the PCTA's own miles. Guidebook apps (FarOut, Halfmile) count a little differently, so a few places may differ from them by a few miles.
  - **To go live (owner):** rebuild the routes file, by the monthly workflow by hand (trails only) or on the 3rd. The app needs the update that shows the credit. Run `pct_miles.py` again each January when the PCTA publishes a new centerline.
- **AT miles from the NPS (Dec 12):** the owner found the NPS's "APPA Mile Points From Springer Mountain" (IRMA 2307722): a point every half mile, mile 0 at Springer to 2,193 at Katahdin, published by the NPS with no licence terms.
  - `tools/mapbuild/at_miles.py` downloads them from the NPS's map service (no files needed) and writes `tools/mapbuild/landmarks/at-miles.json` (129 KB). The layer's second set of x.5 points marked "TEST" (up to 27 km off the trail) is left out.
  - **Checked** against the Dec 7 routes file, calibrating with the whole miles and testing the half miles: all placed; median error 0.02 mi, 95% within 0.03 mi, worst 0.21 mi (rechecked after the `walk_line` fix).
  - The NPS's GIS miles end at 2,193, not the ATC's 2,197.4; guidebook miles (the ATC Data Book, AWOL) may differ from the app's by a few miles in places. The credit "AT mile points: National Park Service (reference only)" shows under "Go to mile".
- **CDT miles from the Forest Service (Dec 12):** the CDTC's own data (its store KMZ and map layers) has no licence, so it isn't used. The owner found the Forest Service Region 2's "Continental Divide National Scenic Trail (official)": the surveyed route as one line, Crazy Cook to Canada, 3,025.1 mi (the CDTC says 3,028).
  - `tools/mapbuild/cdt_miles.py` downloads it from the Forest Service's map service and writes a landmark every mile to `tools/mapbuild/landmarks/cdt-miles.json` (92 KB).
  - **Checked** against the Dec 7 routes file, calibrating with whole miles and testing half miles: 2,916 of 3,026 placed; median error 0.00 mi, 95% within 0.03 mi, worst 0.41 mi (rechecked after the `walk_line` fix).
  - **Where our line differs:** 110 landmarks are more than 300 m from our OSM line, in five stretches where OSM maps another way (miles 222–236, 427–459, 643–661, 1901–1930, 2646–2654). The miles are right at each end and spread evenly between.
  - The layer was last described as current in February 2020, so recent reroutes may be missing, and the CDTC's own map miles may differ a little. Credit: "CDT mile points: USDA Forest Service, from the official CDNST centerline".
- **JMT miles (Dec 12):** the owner found the Inyo National Forest's wilderness permit list, "John Muir Trail Itinerary locations" (2017), with JMT miles southbound from Happy Isles. Its single-mile landmarks are used: the Happy Isles trailhead (0), Donohue (37), Island (41), Silver (80), Selden (100.5), Muir (127.5), Mather (149.5), Pinchot (159), Glen (175.5) and Forester (187) passes, and Mt Whitney's summit (211), placed from OSM's positions, in `tools/mapbuild/landmarks/jmt-miles.json`. All 11 are within 14 m of our line; our line agrees with them to about a mile at each pass, except the last stretch (Forester to Whitney 24.0 mi, ours 20.8). Its miles are "approximate for trip planning", to the half mile.
  - **Bug found and fixed:** `walk_line` summed straight hops between its points, which cut every bend: our JMT came out 191 mi to the summit instead of 207. Points now carry their true distance along the line. This also moves the resupply towns and alternates (placed at 1 km steps, so worse) to where the app measures them, from the next rebuild. The PCT, AT and CDT checks were run again with the fix (see their notes).
- **Resupply towns:** OSM towns and villages within 8 km (~5 mi) of the route that have a post office, grocery or convenience store within 3 km of the town centre.
  - **Each town shows:** its distance along the walk, its straight-line distance off trail, and the nearest post office, grocery, convenience store, lodging, bus stop and restaurant.
  - **Clusters:** towns closer than 5 km along the trail are thinned to the one with the most services, then the nearest the trail.
  - **Counts:** AT 118, PCT 25 (Campo, Warner Springs, Idyllwild, Big Bear, Wrightwood, Sierra City, Seiad Valley, Cascade Locks …), CDT 12, LT 21, JMT 1.
  - **By town, not road crossing:** finding every road crossing a 2,000-mile trail would mean extracting the US road network, and hikers plan by town anyway.
- **POI store:** extended with post offices, groceries, convenience stores, restaurants and cafés, bus stops and parks. A one-off 50-minute US re-extract gave 2.9 million candidates, including 30,181 post offices and 41,670 groceries.
  - **App:** six new `PoiCategory` values, with letter icons for now.
  - **State files:** the new kinds are kept out of them until 17D (`NOT_IN_STATE_FILES` in `pois.py`). The "Around town" chip is hidden on Explore until then.
- **Alternates:** OSM relations tagged `CDT-ALT` or named "… CDT Alternate" / "… Route" (not old routes). Each has its line and where its ends meet the route.
  - **On the route page:** a list with length and where each leaves and rejoins.
  - **On the map:** purple lines; the picked one is orange and the map zooms to it.
- **Route page:** towns and alternates follow the picked stage. Towns show as blue dots on the map, and tapping one marks it.

**Build notes:**

- **Published (with approval):** `trails/2026-12-03b/long-distance.ndjson.gz` (1.2 MB) and the manifest. The state files were unchanged and skipped.
- **Checked on the emulator:** "Update" in the Offline tab installed the new file.
  - **PCT page:** listed its towns with services, e.g. Cascade Locks: lodging 0.3 mi, post office 0.4 mi, grocery 0.3 mi, bus stop 0.3 mi.
  - **CDT page:** listed its 11 alternates. Picking "Sheridan - Two Ocean - Togwotee CDT Alternate" (20.7 mi) zoomed the map to it.
- **Blank screen, reproduced:** after very fast repeated scrolling up and down the CDT page, the app stopped drawing until restarted (as seen once in Session 15). The view tree was intact, the main thread and RenderThread idle (no deadlock, no crash), and the map uses MapLibre's Vulkan TextureView renderer. Noted for Session 25.

### Session 17D: Everyday places on ordinary trails

**Goal:** the places a town walk needs, kept apart from long-distance resupply.

Requested Dec 3, 2026. **Status: ✅ Done (Dec 4, 2026), emulator-verified.**

- [x] Bus stops, convenience stores, restaurants and cafés, and parks near ordinary trails and in generated loops (Session 17B), from the POI store 17C extended. Within 400 m of a trail for bus stops and convenience stores, 300 m for restaurants and cafés, and 200 m for parks.
- [x] The "Around town" chip on Explore, these places in a trail page's "Along this trail" and in a loop's "Along the loop" list
- [x] Lodging, post offices and groceries (and resupply towns) only on long-distance routes: `LODGING` and `RESUPPLY_TOWN` taken out of the state files (`NOT_IN_STATE_FILES` in `pois.py`); the "Towns" chip is gone from Explore
- [x] Republish the 51 state files (with approval); check the size growth

**Delivers:** town walks and short trails that show where to catch a bus, buy a drink or find a park.
**Done when:** a generated loop in a city lists bus stops, shops or cafés along it, a mountain trail page shows none of the long-distance lodging or post offices, and the PCT still lists its resupply towns.

**Build notes:**

- **Size:** the 51 state files went from 59.1 MB to 63.8 MB (+8%). California grew most, by 0.7 MB.
  - **Colorado** (3.58 → 3.83 MB) has 3,775 bus stops, 3,413 restaurants and cafés, 1,002 parks and 577 convenience stores near its trails.
- **Published (with approval):** `trails/2026-12-04/` for all 51 states, and the manifest. The long-distance routes file is still 17C's.
- **Checked on the emulator:** Colorado updated, and Explore shows "Around town" but not "Towns".
  - **Mountain area:** the chip shows a restaurant by Flagstaff Road and little else.
  - **A 17 mi generated loop through north Boulder** lists bus stops (Iris Ave & Folsom Ave …), cafés and restaurants (Red Rock Coffeehouse, Five Spice, Mojo Taqueria …) in order along it.
  - **The other two checks hold by construction:** lodging and towns are no longer in any state file, and the PCT's towns are in the routes file, which this publish didn't change.
- **Icons:** letters for now (B, S, R, P), like WC; proper icons are on Session 25's list.

## Phase 5: Tracking, health and safety (Sessions 18–23C4)

By the end of Phase 5 you can record a full day on the hill with the phone in your pack, with your heart rate and the weather alongside your track, and the people at home can see where you are.

### Session 18A: GPS recorder

**Goal:** a recorder that never loses a track. **Status: ✅ Done (Dec 4, 2026), emulator-verified; the 3-hour battery check needs a real phone.**

- [x] **First-run onboarding** (first item of this session): a welcome screen, then staged prompts for location and notifications, each explained when it's needed
- [x] Foreground service (type `location`) with a persistent notification and Pause, Resume and Stop
- [x] Write track points to Room as they arrive, so a crash or reboot loses nothing; resume on restart
- [x] Filter GPS noise (accuracy threshold, speed sanity check, auto-pause)
- [x] Live stats: distance, moving time, elapsed time, pace, climb and descent
- [x] Barometric altitude from the phone's pressure sensor where available, blended with GPS for steadier climb figures
- [x] Live dashboard: **Navigation** panel with position, altitude, heading, grade and GPS accuracy. **Physical** and **Environment** are filled in by Sessions 19 and 21.
- [x] Battery modes: High accuracy (a fix every second) or Battery saver (every 10 seconds)
- [x] **Battery optimisation:** prompt once for the exemption, with a clear reason, before the first recording
- [x] **Recording recovery:** process death and reboot tested separately; saved points survive, the app offers to resume or finish, and the gap shows in the track
- [x] When the GPS fix becomes unreliable (poor accuracy, no fix), show it on the map and in the dashboard instead of drawing a confident position
- [x] Moved to Session 20 (they need a route to follow): distance remaining, time to finish and ETA. *Done in Session 20A.*

**Delivers:** the Record tab.
**Done when:** a 3-hour walk with the screen off records a clean track and uses a reasonable amount of battery (aim under ~15%). *Needs a real phone; also test on Samsung, Xiaomi and OnePlus, which can kill background services.*
**Also done when:** killing the app and rebooting the phone mid-recording each lose no saved points, offer to resume, and show the gap. *Passed on the emulator.*

**Build notes:**

- **Location:** the platform `LocationManager` GPS provider, not Play Services' fused provider, so the app keeps working without Google services.
  - The barometer comes from `SensorManager.getAltitude`.
- **No background-location permission:** recording is a foreground service the user starts, so "while in use" location is enough.
  - This avoids Google Play's background-location review.
  - The service restarts itself after an app kill (`START_STICKY`) and carries on the same recording.
  - After a reboot the app can't start location on its own, so it posts "Recording interrupted: tap to resume it or finish it".
- **Filter** (`TrackFilter` in `core:model`, unit-tested):
  - drops fixes worse than 30 m (50 m in Battery saver) and jumps faster than 15 m/s
  - treats moves under half the accuracy (3 to 10 m) as standing still
  - a gap over 2 minutes starts a new segment
- **Altitude** (`AltitudeBlender`): GPS altitude is used only with a vertical accuracy of 25 m or better.
  - With a barometer, the barometer's altitude is used, with a slow offset that follows GPS.
  - A jump of over 30 m resets the reference instead of counting as climb.
  - This fixed a first test that showed 5,478 ft of climb from a GPS altitude of 0.
- **Auto-pause:** moving time stops after a minute under 0.3 m/s.
- **Saving:** each kept point is written at once; the totals are saved every 15 points and on pause and stop. The interrupted-recording card recounts them from the points.
- **Emulator testing:** `geo fix` is ignored on the API 37 image, so fixes go through a test provider, with the barometer driven by `adb emu sensor set pressure`:
  - `adb shell cmd location providers add-test-provider gps`
  - `adb shell cmd location providers set-test-provider-location gps --location lat,lon --accuracy 5`
- **Checked on the emulator:**
  - a 40 s walk gives the expected distance, heading, grade and pace, and the climb is within 10% of what was fed
  - points keep coming with the screen off
  - after reinstalling, force-stopping and rebooting, the app offers to resume, resuming continues in a new segment, and Stop opens the recording's page with the break in the track
- **Test helper:** the instrumented tests skip the welcome screen (`skipWelcome()`).

### Session 18B: Field tools

**Goal:** the small tools used on the trail while recording. **Status: ✅ Done (Dec 4, 2026), emulator-verified; check the compass's direction on a real phone.**

- [x] Quick field markers: while recording, drop a private, timestamped pin in one tap with a preset label (Water dry, Car parked, Check on return) or free text.
  - Saved to Room immediately (Room v15, `field_markers`), so it works offline and survives a crash.
  - Shown on the live map and the recording's page, with their labels, and exported as GPX waypoints with their time and a symbol.
  - Private by default: turning one into a public hazard report (Session 23) is a separate, deliberate step, never automatic.
- [x] **Coordinate formats:** a Profile setting for decimal degrees, degrees-minutes-seconds, UTM and MGRS, used where coordinates are shown (Record tab, compass, markers, POI sheet, places); tap to copy
- [x] **Compass tool** with magnetic declination from NOAA's World Magnetic Model (built into Android, works offline), true or magnetic north selectable; the Record tab's heading follows the same setting
- [x] **Home-screen widget and quick-settings tile** (added Dec 2): start, pause and stop recording, with live distance and time

**Delivers:** markers, coordinates and a compass on the Record tab, and recording from the home screen.
**Done when:** a marker dropped mid-recording shows on the track and exports as a GPX waypoint, coordinates copy in all four formats, the compass agrees with a known declination, and the tile starts and stops a recording.

**Build notes:**

- **Markers** are dropped from a sheet on the Record tab:
  - the three presets save with one tap
  - a typed note saves with Drop or the keyboard's Done
  - the sheet opens fully, so the note field stays above the keyboard
- **On the recording's page** the markers are purple pins with their labels, and are listed with their coordinates.
  - The page and the export both come from the recording's file, so what you see is what's exported.
- **GPX symbols:** Drinking Water, Parking Area, "Flag, Red" and "Pin, Blue", which Garmin, Gaia GPS and CalTopo draw.
- **Coordinates:** our own UTM (Krüger series) and MGRS, with Norway's and Svalbard's zone exceptions.
  - Ten test points, including the equator, Svalbard and Bergen, match pyproj and NGA's GeoTrans (the `mgrs` package) to the metre.
  - Outside UTM's 80° S to 84° N, UTM and MGRS fall back to degrees, minutes and seconds.
- **Compass:**
  - Android's `GeomagneticField` is NOAA's World Magnetic Model, so there's no data file to ship.
  - The heading comes from the rotation-vector sensor, remapped when the screen turns, and smoothed the short way round through north.
  - It warns when the sensor needs calibrating, and shows magnetic north until there's a position.
  - On the emulator, Boulder's declination shows as 7.6° E (as expected for 2026), and 0° magnetic reads as 7–8° true.
  - **Still to check on a real phone:** the emulator mixes its own virtual pose into the rotation sensor, so whether the compass points the right way needs a phone.
- **Widget and tile:**
  - **Starting** always goes through the Record tab, so permissions are asked for in the open and "while in use" location applies. Android 14 and later restrict starting location services from the background.
  - **Pause, Resume and Stop** go straight to the running service.
  - **The tile** taps to start, then to pause or resume. Stop is left off it, so a stray swipe can't end a hike.
  - **Updates:** the notification, the widget and the tile now redraw only when what they show changes. Before, the notification was redrawn on every fix. They're also in the user's units: the notification always said miles before.
- **Checked on the emulator:**
  - Profile shows the four formats with examples.
  - The Record tab's position is shown in UTM, and the heading reads "27°M NE" for a 34° true course.
  - Two markers on the live map, the recording's page and the GPX.
  - The tile paused and resumed.
  - The widget paused, stopped and started a recording; starting again after a widget Stop opens the Record tab, not the last hike's page.
- **Tests:** coordinate, compass, marker DAO and 14→15 migration tests. `UnitsSettingTest` and `NavigationTest` still pass.

### Session 19A: Health Connect and activity files

**Goal:** your hike counts wherever your health data lives. **Status: ✅ Done (Dec 4, 2026), emulator-verified; a watch's heart rate and other apps' workouts need a real phone to check.**

- [x] Android Health Connect:
  - write each finished hike as a hiking exercise session with distance, elevation gained, calories and its GPS route (the route is a separate opt-in)
  - read the heart rate and steps a watch recorded during the hike
  - Health Connect is the default route to every fitness app that syncs with it. Their watches' heart rate and workouts reach us this way, and our hikes reach them, with no separate integration or partner approval.
  - A compatibility table (which app shares what), shown in Connected apps
  - Import a workout another app wrote to Health Connect (with its route, if the user allows) as a recording, with duplicate protection
- [x] Health Connect permissions: asked for only when the user switches the integration on, after an explanation. Sharing the exercise route is a separate opt-in.
- [x] FIT and TCX export of recordings
- [x] Privacy: health data leaves the device only when the user sends it to Health Connect, and never in crash reports. Privacy policy updated; Play data safety answers written (`docs/play-data-safety.md`).

**Delivers:** hikes in Health Connect, and from there Samsung Health, Fitbit and other apps; FIT and TCX files for Garmin Connect, Strava and training sites.
**Done when:** a recorded hike appears in Health Connect with its route, and shows in Samsung Health. *Health Connect: passed on the emulator. Samsung Health: needs the S26 Ultra.*

**Build notes:**

- **How it fits the Session 14B framework:** Health Connect is a provider (`health-connect`) in Connected apps, so imports use the existing consent records, sync queue and duplicate checks.
  - Its syncs don't wait for a network (`needsNetwork = false`).
  - Writing hikes hangs off a new `RecordingFinishedListener` hook in the recorder, which starts a WorkManager job (`HealthExportWorker`).
- **No duplicates:** each hike is written with stable client record IDs (`ridgeline-hike-<id>-session/-distance/-elevation/-calories`), so sending it again replaces it.
  - Imports skip our own records, and anything that starts within a minute of a hike already on the phone.
- **No background reads.** Play's policy asks for a separate prominent disclosure and closer review for background reads.
  - A watch's heart rate and steps are read when the hike's page is opened, which also gives a watch time to sync.
  - Imports run when switched on or on Sync now.
  - Heart rate is matched to each track point within a minute; the page shows average and maximum heart rate, steps and calories.
- **Routes:**
  - Writing routes needs `WRITE_EXERCISE_ROUTE`, asked for when "Share routes" is switched on.
  - On Android 15 and later we also ask for `READ_EXERCISE_ROUTES` (all routes), but the emulator's Health Connect didn't offer it.
  - Without it, another app's route needs approval workout by workout, so those workouts are skipped on import for now.
- **Calories:** the ACSM walking equation (uphill grade counts; downhill counts as flat), over moving stretches only, from a body weight set on Profile.
  - Weight is stored on the phone only. With no weight, there are no calories.
  - A 5 km/h, 70 kg flat hour is about 248 kcal, which the tests check.
- **Disclosures:**
  - the consent dialog in Connected apps
  - Health Connect's own permission screen, linking to our rationale screen (`HealthPermissionsActivity`, with the Android 14+ alias)
  - "not a medical device" in the rationale, Connected apps and the privacy policy
  - a button to see or delete the data in Health Connect
  - switching Health Connect off hands back every permission
- **Compatibility table:**
  - **✓ only where the app's maker published it:**
    - Samsung's developer FAQ (two-way; exercise, heart rate and steps)
    - Google's Fitbit help (routes as well)
  - **Garmin** (writes only) comes from news and support reports.
  - **COROS, Suunto, Polar, Zepp, WHOOP and MyFitnessPal** are "not confirmed" until their makers publish lists.
  - The table shows "checked Dec 4, 2026"; recheck it before release.
- **FIT:** our own writer, following the published FIT protocol.
  - It writes `file_id`, a timer start and stop around each segment, a `record` per point (position, altitude, distance, heart rate, cadence), then a lap, a session (sport hiking, with the app's 3 m climb rule) and the activity.
  - `fitdecode` reads every message and checks the CRC.
- **TCX:** an activity with a lap per segment, which validates against Garmin's TrainingCenterDatabase v2 schema.
  - Both formats are offered only for recordings: routes have no times.
  - The format table now lists only what a TCX round trip keeps.
- **Fixed along the way:** "Finish it" on an interrupted hike set its end time to the moment of tapping; it now uses the last saved point.
- **Checked on the emulator:**
  - Connected apps, then consent, then Health Connect's permission screen, then connected.
  - A hike shows in Health Connect as "Hiking · Morning hike, Dec 4" with its route, 0.065 mi (the app says 346 ft), elevation and calories.
  - The FIT export decodes, at 105 m.
- **Before release:** fill in Play Console's health apps declaration (see `docs/play-data-safety.md`), and publish the privacy policy at a public URL.

### Session 19B: Heart-rate straps, the Physical panel and Strava

**Goal:** live heart rate on the trail, and hikes on Strava. **Status: ✅ Done (Dec 4, 2026), emulator-verified. A real strap, the deployed sign-in service and real Strava need the owner's setup (below) and phone.**

- [x] Bluetooth LE heart rate monitors (the standard Heart Rate Service): pair from Connected apps, show live heart rate and zones while recording
- [x] Dashboard **Physical** panel: heart rate and zones, max heart rate, calories, steps and cadence (when a source provides them), moving vs resting time, an exertion estimate
- [x] Strava: connect with OAuth and upload finished hikes (FIT) through the sync queue. Strava's app review is needed before release to the public.
  - *Decided Dec 4, 2026:* a small sign-in (token exchange) service on our Cloudflare account, next to the map files, holds the secret (`tools/auth-worker`). Deploying it needs approval, and the Strava API app is created under the owner's own Strava account.

**Delivers:** live heart rate; hikes on Strava.
**Done when:**

- a Bluetooth chest strap shows live heart rate. *Pairing, live readings, zones and saving: passed on the emulator with a pretend strap (debug builds only). A real strap: needs the S26 Ultra.*
- a hike uploads to Strava once, and a second sync creates no duplicate. *Passed against a local fake of Strava. Real Strava: after the owner's setup.*

**Build notes:**

- **Straps (`HeartRateStrap`, core/data):**
  - Scans for the Heart Rate Service (0x180D) and connects with auto-connect, so Android reconnects when the strap comes back in range.
  - Turns on Heart Rate Measurement (0x2A37) notifications and reads the battery level.
  - Readings without skin contact are shown as a hint and not recorded.
  - It's connected while something holds it: the recording, or the Connected apps card showing a live reading.
  - **Permissions:** "Nearby devices" (BLUETOOTH_SCAN with neverForLocation, and BLUETOOTH_CONNECT) on Android 12+. Older versions use location, which recording asks for anyway.
  - **Parsing:** `HeartRateMeasurement` handles 8- and 16-bit rates, contact, energy and RR intervals, tested against Polar-style packets.
- **The pretend strap (debug builds only):** the emulator has no Bluetooth peripherals, and two emulators didn't fit in memory. `DebugStrapReceiver` (app/src/debug) makes a "Debug strap" appear when scanning and sends readings from adb. The commands are in its comment.
- **Recording:**
  - The recorder puts the latest reading (if under 5 s old) on each kept point, and the phone's step cadence as FIT strides per minute.
  - `PhysicalAccumulator` keeps the hike's average and max heart rate, calories (the ACSM equation, as in 19A, added point by point), steps and a one-minute cadence and METs.
  - Paused time doesn't count, steps taken during a pause aren't counted, and a phone restart's counter reset is handled.
  - The totals are saved with the hike, so its page, FIT/TCX export, Health Connect and Strava all get them.
- **Physical panel (Record tab):**
  - live heart rate, zone (with a five-block bar), average and max, calories, steps, cadence, resting time, and effort
  - **Effort:** from heart rate as a share of max in the ACSM bands; without a strap, from METs over the last minute
  - One plain hint says what would fill the blanks: pair a strap, set max heart rate, set body weight, or wet the strap's pads.
  - A "Count steps" button asks for Physical activity mid-hike; the service picks it up at once.
- **Profile:** max heart rate (100–230, or blank), with "220 minus your age" as a rough guide. Zones are 50/60/70/80/90 % of max.
- **Strava sign-in:**
  - Strava's mobile OAuth page opens in the browser, or the Strava app if installed.
  - It comes back through the sign-in service's `/strava/callback` to `ridgelinegps://strava-auth`, handled by `SignInRedirectActivity` and `SignInBroker`. A random state value ties the answer to the request.
  - Coming back without an answer cancels the sign-in after 2 s.
  - The app asks for `read,activity:write`, and refuses to connect if the user unticks uploads.
  - The code-for-tokens swap, refreshes (six-hour tokens, refreshed ten minutes early or on a 401) and revocation go through the service, which holds the secret.
- **Sign-in service (`tools/auth-worker`):** a Cloudflare Worker, with 8 tests (`node --test`).
  - It stores and logs nothing, and returns only tokens, expiry and scope.
  - Bad input is turned away before Strava is called.
  - **Not deployed:** the README lists the owner's steps (Strava API app, client ID, `wrangler secret put`, deploy).
- **Uploads, through the 14B sync queue:**
  - **Queueing:** a new `exports` table (Room v17) holds one row per hike and provider. `SendOnFinish` queues each finished hike for connected providers that take hikes.
  - **Sending:** the queue sends a FIT file named `ridgeline-hike-<id>`, as `sport_type` Hike, then polls the upload once every 1.5 s.
  - **Results:**
    - still processing: checked again on the next run, never re-sent
    - "duplicate of activity N": counts as sent, to N
    - a file Strava can't read: marked failed and not retried, with "Try Strava again" on the hike page
  - **Network:** no connection, 429 or 5xx retries later; a refused sign-in stops and says sign in again.
  - Hikes recorded before connecting go only from their page ("Send to Strava").
  - **The hike page:** "View on Strava" (bold, underlined, Strava orange, as the brand guidelines ask) once the hike is there; "Sending to Strava…" while it goes.
- **Strava's terms (checked Dec 4, 2026):**
  - API Agreement and Policy effective June 1, 2026; brand guidelines of Sept 29, 2025.
  - Strava is in the free version: Policy 5.8 forbids charging for it.
  - Data from Strava is only the tokens and activity IDs, shown only to their owner.
  - Disconnecting revokes access and deletes it all at once (7.4 allows 30 days).
  - No AI, analytics or sharing.
  - The provider is offered only in builds with a Strava client ID (`RIDGELINE_STRAVA_CLIENT_ID`).
- **Checked on the emulator:**
  - **Strap:** pairing the pretend strap; live bpm, the no-contact message, zone 5 at 169/185, average 135 and max 169 on the hike page, 12 of 14 points with heart rate.
  - **Strava, against a local fake of Strava and the service:**
    - the consent dialog and the real Strava login page opening from the app's link
    - the sign-in answer coming back and connecting
    - a finished hike uploading once (polled until ready) and showing "View on Strava"
    - Sync now uploading nothing
    - disconnecting revoking access and forgetting the activity IDs
    - after reconnecting, "Send to Strava" on the same hike getting Strava's duplicate answer and the same activity, so no second copy
  - **Tests:** all unit tests pass.
- **Owner's setup before Strava works for real:**
  - create the Strava API app (callback domain `auth.ridgelinegps.com`)
  - put the client ID in `wrangler.toml` and `gradle.properties`
  - set the secret with `wrangler secret put`
  - approve deploying the Worker
  - then check on the S26 Ultra with a real strap
- **Before release:**
  - Strava's own "Connect with Strava" button artwork and the "Compatible with Strava" mark
  - Strava's Developer Program review (to pass 10 athletes)
  - the Play data safety answers (`docs/play-data-safety.md`)
  - If debug and release builds are on one phone, both handle `ridgelinegps://` links, and Android asks which.

### Session 20A: Follow a route and off-route alerts

**Goal:** stay on line without staring at the screen. **Status: ✅ Done (Dec 4, 2026), emulator-verified in flight mode. Check the arrow's direction and the alerts with the phone in a pocket on the S26 Ultra.**

Session 20 was split in two (Dec 4): 20A is following and the alerts; 20B is the readiness check, junction cues, the profile ahead, the battery-saving screen, spoken cues and grids.

- [x] Follow mode: progress along a planned route, distance remaining, next waypoint, ETA
- [x] Distance remaining, time to finish and ETA on the Record tab's Navigation panel (moved from Session 18A)
- [x] **Start hike button** (added Dec 3): on trail pages (Session 12A) and saved route pages, one tap starts recording (Session 18) and follow mode on that trail or route.
  - If you're away from the trail's start, offer to start from the nearest point on it, or to get directions to the trailhead.
  - *The offline readiness check before starting is Session 20B's.*
- [x] Off-route alert when you are more than X m from the line for Y seconds (user-settable), with vibration and sound
- [x] "Back on route" alert and a bearing arrow back to the line
- [x] Return to start: guidance back along your own recorded track
- [x] Trailhead approach: driving/walking directions to the start via an external maps intent
- [x] **Last known position:** a one-tap copy/share of your current or last known coordinates (in the chosen format) with its time, for emergencies, since SOS-style features are deferred
- [x] **Go to a point** (added Dec 2): a bearing and distance arrow to a waypoint, a POI or typed coordinates, for off-trail travel. *Typed coordinates in decimal degrees and degrees-minutes(-seconds); UTM and MGRS entry came with 20B's grids.*

**Delivers:** guided hiking.
**Done when:** walking 100 m off a test route triggers an alert within the set time, in flight mode. *Passed on the emulator: with 50 m and 30 s, the alert came about 30 s after the walk passed 50 m off the line, in flight mode, and "Back on route" came on returning.*

**Build notes:**

- **Following (`core:model` Following.kt, unit-tested):**
  - `LineTracker` finds where you are along the line. It searches near the last match first, going forward, so the way out and the way back of an out-and-back (or a loop that touches itself) aren't confused. It jumps elsewhere on the line only when that's clearly nearer: a shortcut, or starting part-way.
  - A near-tie counts only when it's the same spot on the ground reached at a different distance along. A first version also counted other points about as far away, which far off a line sent the arrow to the last matched point instead of straight back (seen on the emulator; now a test).
  - `OffRouteMonitor`: off after more than the set distance for the set time. Back on after 5 s within 60% of the distance, so walking the edge of the corridor doesn't set it off again and again. Fixes vaguer than the distance are skipped.
  - `TimeTable`: time on the move to the end, from the line's elevation profile (Tobler, as the route pages use) or flat without one. After 800 m it's scaled to the hiker's own moving pace (0.5× to 2×).
  - The next waypoint is the next named place within 150 m of the line: a route's named waypoints, a recording's markers, or a trail's water, camps, shelters, trailheads, peaks and viewpoints. The finish comes last.
- **`RouteFollower` (core:data):**
  - The target (a route, trail, recording, the way back, or a point) is kept in the preferences, so it survives the app being killed. Resuming an interrupted recording carries on following (checked on the emulator).
  - The recording service hands it every position, and every 5 s while standing still, so the off-route time runs out even with no new fixes.
  - Following ends when the recording does.
  - The elevation profile for the time estimate is measured on the phone once the line loads (the same tiles as the route pages; offline where downloaded).
- **Alerts (`NavigationAlerts`):**
  - A heads-up notification on its own "Off-route alerts" channel: "Off route: 244 ft from Follow test. The line is 304° NW."
  - Sound and vibration are played by the app, so they follow the Profile settings rather than the channel's. Off route is three long buzzes; back on route is two short ones. Sound respects Do Not Disturb.
  - "Back on route" clears itself after 20 s. The recording notification adds "0.3 mi left" or "250 ft off route".
- **Record tab:**
  - In the Navigation panel: Follow a route (saved routes, and trails on the Wishlist or Done list), Back to start, Go to a point.
  - While following, a card with progress, Left, Done, To finish, ETA and the next waypoint. Off route, the card turns red with an arrow that turns with the phone (the compass, in the chosen north), and the map shows a dashed red line back to the nearest point. The followed line is drawn in blue under the track.
  - **Go to a point:** this hike's markers, the followed line's waypoints, saved places, water, camps, shelters and trailheads within about 3 km, or typed coordinates (`CoordinateParser`, unit-tested).
  - **Share my position:** the current or last known position (the recording's, else the phone's newest last known location, else where the last recording ended), with its time and accuracy, in the chosen format and in decimal, and a map link. It's plain text, so it can go by SMS without data.
  - Before recording starts, "Ready to follow …" shows, with "Don't follow it".
- **Start hike (trail pages, route pages and recording pages, so an imported GPX track can be followed):**
  - Within 300 m of the start, it starts at once.
  - Beside the line but not at its start: "Start from here", and on a line that isn't a loop and nearer its far end, "Walk it from this end".
  - Farther away: "Directions to the start" (Google Maps' directions link, or any maps app through `geo:`) or "Start anyway".
  - Then the Record tab starts recording, permissions and all, as the widget's Start does. While already recording, it just changes what's followed.
- **Profile:** Off-route alerts: on or off, 25, 50, 100 or 200 m (80, 160, 330 or 660 ft), 10 s, 30 s, 1 min or 2 min, sound, vibrate. The default is 50 m for 30 s.
- **Also (Dec 4, from the owner's report):** the Health Connect "Which apps share what" table squeezed app names into a column two letters wide on a phone. Each app's name now has its own line, with its marks under the column headings; side by side only where there's room.
- **Checked on the emulator (flight mode on):**
  - Start hike on a test route at its start; from 1.4 mi away (directions opened Google Maps at the start); part-way along, walking it from the far end.
  - Following: Done, Left, To finish, ETA and Next.
  - Walking 100 m off: the alert about 30 s after passing 50 m, with the arrow, the dashed line and the bearing; walking back: "Back on route".
  - After a reinstall killed the recording: resumed and still following.
  - Go to a point from typed degrees and minutes (N40 0.21 W105 16.74); back to start (226 ft left after 70 m); the share sheet; the Profile settings; Start hike on Bluebell Hiking Trail's page, with a trail POI as the next stop; stopping the recording ended following.
  - **Tests:** all unit tests pass (303).
- **Emulator note:** after long sessions the emulator sometimes leaves Android's launch splash over the app, so screenshots come out blank while the app is running underneath. A restart clears it, and it's not the app. The emulator restarts from its saved snapshot, so the debug app and test data need installing again afterwards.
- **Still to check on the S26 Ultra:** that the arrow points the right way (the emulator's compass is simulated), and that the alerts are heard and felt with the phone in a pocket and the screen off.

### Session 20B: Readiness check, cues and grids

**Goal:** know before you go that everything works offline, and be told about turns without looking.

- [x] Offline readiness check before starting a route (and Start hike), and again whenever a planned route is edited (Session 15):
  - shows whether the route corridor has downloaded maps (Session 8), elevation for 3D and slope (Session 7), routing data (Session 15's trail network) and POIs (Session 13)
  - highlights uncovered sections on the map, including gaps an edit has introduced, with a one-tap "download the missing parts"
  - shows when cached forecasts and alerts (Session 21A) and closures and hazards (Session 23) were last fetched
  - an item that doesn't exist yet (e.g. weather before Session 21A) shows as "not applicable", never as green
  - a missing download is a warning, never a blocker
- [x] Junction cues: show the next meaningful fork on the route, the distance to it and the expected turn, using the downloaded trail network (Sessions 10 and 15).
  - Only for routes fully matched to the network; where matching is uncertain, fade the cue out rather than guess (a wrong cue is worse than none).
  - Filter trivial junctions (short spurs, viewpoints, social trails) so cues stay meaningful.
  - The wrist vibration comes in Session 24.
- [x] Difficult sections ahead (Session 16B's warnings) repeated while navigating, before you reach them
- [x] **Elevation profile while navigating** (idea, Dec 2): the profile of what's ahead, with your position on it, shown by default on foot
- [x] **Battery-saving screen** (idea, Dec 2): during navigation the screen turns off on straight stretches and wakes before a junction cue, a difficult section or an off-route alert
- [x] **Spoken cues** (added Dec 2): optional voice for junctions, off-route and back-on-route ("fork in 200 feet, keep left"), for when the phone is in a pocket; works offline with the phone's own text-to-speech
- [x] **Grid overlays and coordinate entry** (added Dec 2): UTM/USNG (MGRS) grid lines on the map and coordinates in those formats, as search-and-rescue teams use; enter coordinates in any format to jump to them (20A reads decimal and degrees-minutes-seconds)

**Delivers:** confidence before setting off, and turns announced.
**Done when:** a route with a gap in its downloads shows the gap before starting and downloads it in one tap; on a test route the next junction's cue appears and is spoken before reaching it, in flight mode.

**Build notes (Dec 5, 2026):**

- **Readiness (`OfflineReadiness`, core:data; `Readiness` and `LineCoverage`, core:model):**
  - The line is checked every 100 m. Maps and elevation count where a completed download covers the point (its rectangle, or a corridor within its buffer). Routing counts where its .rd5 tile is installed, POIs where a state's trail data is.
  - Each item is On the phone, a share of the way, or Not downloaded. Forecast and alerts, and closures and hazards, say "Not in the app yet" (Sessions 21 and 23) and are never green.
  - It's checked again whenever the line changes (an edited route) or a download, routing tile or trail region changes.
  - Gaps less than 500 m apart are joined. They're drawn in amber over the line on the page's map.
  - "Download the missing parts" starts one corridor download per gap: the map layers shown (else Topo), with elevation, zoom 10 to 16, with the routing tiles. Progress is on the Offline tab.
  - Start hike checks first. If something's missing, a dialog lists it, with "Download the missing parts", "Start anyway" and Cancel. It's a warning, never a block.
- **Junction cues (`TurnCueFinder`; `JunctionFilter`, `CuePlan` and `CueMatching`, core:model):**
  - The followed line (a route, trail or recording) is routed on the phone a stretch at a time: 500 m stretches overlapping by 120 m, held to the line by points every 120 m. Trails first, then the profile as it is.
  - BRouter's turn instructions come out of the vendored engine (`TurnHints.java`).
  - A stretch counts only if the routed line stays within 25 m of the drawn one both ways and isn't much longer. A cue is trusted only 45 m in from a stretch's ends, and shown only if the whole way to it is matched.
  - Elsewhere there's no cue: "No turn cues here: they start again in 0.2 mi". Without routing data: "the routing data for here isn't downloaded".
  - **Trivial junctions are left out:** informal paths, dead ends, private or closed ways, sidewalks, driveways and paths with no visible trail. Also left out: going straight on where every other way bends off by more than 30°.
  - Matching runs 8 km ahead, and again 3 km before that runs out.
- **Announcements (`Announcer`):**
  - Each junction 150 m ahead ("Fork in 500 ft, keep left.") and at 25 m ("Keep left.").
  - Each difficult section 250 m ahead ("Ford ahead in 0.2 mi.").
  - Nothing while off route.
  - They go to a quiet "Turn cues" notification with a double buzz (as the off-route settings allow), and the recording notification adds "· Keep left in 200 ft".
- **Difficult sections ahead:**
  - On a route: Session 16B's warnings from the route itself.
  - On a trail or recording: what the routed stretches' tags show.
  - Also, for both, mapped stream crossings near the line.
  - The Record tab shows the next one ("⚠ Ford ahead in 0.2 mi", "In: Scramble, grade T3").
- **Elevation profile ahead:** on the follow card by default: the next 5 km (and 300 m behind), with a dot where you are and the climb ahead ("Next 0.9 mi: 395 ft of climbing").
- **Spoken cues (`SpokenCues`):** optional (Profile → Speak the cues, off by default).
  - Junctions, sections, off route ("Off route. The line is 250 feet to the northwest.") and back on route, in the phone's text-to-speech with an offline voice preferred.
  - Navigation-guidance audio that ducks music. Quiet in Do Not Disturb.
- **Battery-saving screen (`ScreenWaker`):** on by default.
  - While following, the screen keeps to its normal timeout and is woken (a wake lock with ACQUIRE_CAUSES_WAKEUP, and TURN_SCREEN_ON) for each announcement and the off-route alert, then held on while one is near.
  - With it off, the screen stays on while following.
- **Grids (`UtmGrid` and `GridTiles`):**
  - "UTM / USNG grid" in the layer picker, drawn on the phone (like slope), so it's never downloaded and works anywhere offline.
  - Lines at 100 km, then 10 km from zoom 9 and 1 km from zoom 12, with every tenth line heavier. Labels are in kilometres; at 100 km, the MGRS square names ("13T DE").
  - Zone edges are red.
  - Drawn over the trail lines.
- **Coordinate entry:** `CoordinateParser` now reads MGRS / USNG ("13T DE 76915 29457", with or without spaces, any precision) and UTM ("13T 476915 4429457"), as well as degrees. Explore's search shows a "Coordinates" result that goes to the point, and Go to a point takes the same.
- **Profile:** Turn cues at junctions, Speak the cues, Battery-saving screen.
- **Checked on the emulator (flight mode on):**
  - **22nd Street Path's page:** maps, elevation and routing "Not downloaded" and the whole line amber. One tap downloaded them, then everything showed "On the phone" and "Everything here works with no signal."
  - **Enchanted Mesa Trail:** the same, then Start hike, walked with test GPS positions every 10 m.
    - The profile ahead counted down the climb.
    - "Fork in 92 ft, bear right." showed before the junction and was spoken (offline Google voice, navigation audio focus).
  - **MGRS search:** "13TDE7691529457" in Explore's search went to Boulder (40.01500, -105.27050), just south-west of the grid's 477 km E / 4430 km N crossing.
  - **Grid labels:** a label at a tile corner overlapped its neighbour ("442977"); fixed by sliding it along its line.
  - **Settings:** the Profile switches.
  - **Tests:** all unit tests pass (327).
- **Follow-up:** on Enchanted Mesa Trail, about 300 m in the middle (0.47 to 0.66 mi) didn't match the network even with the points along the line, so it got no cues and said so. That's the safe outcome, but worth a look with the .rd5 data on a computer: the trail may be mapped differently in the routing tiles' OSM extract.
- **Still to check on the S26 Ultra:** the screen waking from off before a cue (TURN_SCREEN_ON on a real lock screen), the voice heard with the phone in a pocket, and the double buzz.

### Session 21A: Weather, alerts and freshness

**Goal:** know what the sky is doing on your route, and how old that knowledge is. (Session 21 was split on Dec 5: the map layers moved to 21B, the Winter map became 21C, and AirNow and FIRMS, which need API keys, became 21D.)

- [x] National Weather Service (`api.weather.gov`, free, no key):
  - hourly forecast for a trail or your position: temperature, feels-like, humidity, wind speed and direction, precipitation
  - active alerts for the route's area: severe storms, flash floods, heat, winter weather
- [x] UV index from the EPA's UV index data
- [x] Sunrise, sunset and daylight remaining, calculated on the device
- [x] Pressure trend from the phone's barometer, with a falling-pressure warning
- [x] "Watch for" notes from the Session 10B wildlife data: species that matter for safety and were reported near the route in this season (rattlesnakes, bears, poison ivy or oak), worded as "reported nearby", never as a guarantee either way
- [x] Download the forecast and alerts with offline regions and before a hike; when offline, always show when they were fetched
- [x] Dashboard **Environment** panel, and a weather row on trail pages
- [x] **Freshness by feed:** define how long each feed (forecast, alerts, UV and, as they arrive, the 21B and 21D feeds) stays valid offline and when it expires; distinguish **no active alerts** from **alerts unavailable** and always show when data was fetched
- [x] **Backend decision:** Supabase (decided Dec 5; see the notes). Costs to be recorded when Session 22 sets it up.
- [x] **Pro/Free decision** (before Session 22): settle which features are Pro, so the backend, billing and entitlements are built for the real split. Partly decided Dec 5: trip plans and overdue alerts are free; the live track (Session 22) is Pro. **Decided in full Dec 8–9:** `docs/pro-free-features.md`.

**Delivers:** weather and alerts for your hike, honest about their age.
**Done when:** a trail page shows its NWS forecast and any active alerts, and the saved forecast still shows (with its time) in flight mode.
**Also done when:** with no signal, every safety feed shows its age, expired data is marked as such, and "alerts unavailable" never looks like "no alerts".

**Build notes (Dec 5, 2026):**

- **Sources (`WeatherRepository` and `WeatherParsing`, core:data):**
  - NWS `points/{lat},{lon}` gives the hourly forecast's address, the nearest place ("Boulder, CO") and the time zone. The hourly forecast is fetched in SI units and saved for 72 hours.
  - Alerts come from `alerts/active?point=` at up to 5 places spread along the line, merged. An alert's end is the hazard's `ends`, not the message's `expires`. The NWS's 70-column line wrapping is undone; paragraphs stay.
  - **UV:** the EPA has no hourly UV by ZIP code any more. The Census geocoder gives the point's ZIP code area, then the EPA's daily UV forecast for it. It's used only on the date it's for; otherwise, or where there's no ZIP code area (most wild land), the card shows a clear-sky midday estimate worked out on the phone (sun angle and elevation), labelled "estimated on the phone".
  - Only the coordinates are sent, with the app's generic User-Agent.
- **Saved on the phone:** one small file per place (`files/weather`), each part with the time it was fetched. A part that fails keeps what was saved before, with its older time. The nearest saved report within 5 km is shown. Files over 10 days old are removed.
- **When it's fetched:** opening a trail or route page (if what's saved is over 30 minutes old), the refresh button, "Download the missing parts", each map download as it completes (the corridor, or the area's centre), Start hike (along the line, in the background), and every 30 minutes on the Record tab.
- **Freshness (`Feed`, `Freshness` and `AlertsStatus`, core:model):**

  | Feed | Fresh | Then | Expired after |
  | --- | --- | --- | --- |
  | Forecast | 3 hours | "it may have changed", in amber | 24 hours: "out of date", in red, still shown |
  | Alerts | 1 hour | the check's age, in amber | 3 hours: "Alerts unavailable: last checked 5 h ago", never "no alerts" |
  | UV | the day it's for | | the next day: the estimate instead |

  Sessions 21B and 21D add their feeds to `Feed`.
- **Weather card (feature:map, on trail and route pages):** where it's for and how old it is; "No signal: showing what was saved"; the alerts (serious ones red, others amber, tap for the NWS text and the area covered); now (temperature, sky, feels-like when it differs, wind, rain or snow, humidity); the next 24 hours; sunrise, sunset, daylight left and dark by (civil dusk), amber under 2 hours; UV; on trail pages, "Watch for". Times are in the place's time zone, with "Times are local there (MST)" when that isn't the phone's.
- **Sun times (`SunTimes`):** NOAA's solar equations on the phone, so they need no signal. Polar days and nights say so.
- **Watch for (`WatchFor`):** rattlesnakes, copperheads and cottonmouths, coral snakes, black and grizzly bears, mountain lions, moose, bison, poison ivy, oak and sumac, bark scorpions, widow spiders and ticks, from the trail's iNaturalist species (within 100 m) seen in this month or the months either side. Species with no month recorded count all year. Worded "reported nearby … not a promise they're there, or that nothing else is".
- **Readiness:** "Forecast and alerts" is now a real item. On the phone when the forecast is under 3 hours old and the alerts were checked recently enough; a share of the way when the forecast is under a day old; else missing. The row shows "Fetched 2 h ago" instead of "On the phone".
- **Environment panel (Record tab):** the weather where you are (refetched each 5 km square and every 30 minutes), alerts, sun, the barometer and UV.
  - **Barometer (`PressureTrend`):** the phone's pressure is reduced to sea level with the GPS altitude (smoothed), not the barometric altitude, which would cancel itself out. One sample a minute; the 3-hour change is a least-squares fit, given after at least 90 minutes and 20 samples. Steady within 1 hPa, falling or rising past it, and "falling fast" at 3 hPa or more in 3 hours, with the warning "weather may be turning. Check the sky and think about shelter." Climbing doesn't trigger it (a test climbs 600 m in 3 hours on a steady day).
  - Shown in inHg (imperial) or hPa (metric). "No barometer on this phone" where there isn't one.
- **Checked on the emulator (phone set to Central time):**
  - **Enchanted Mesa Trail's page:** "Near Boulder, CO", fetched just now, a live Winter Weather Advisory until Sun 11:00 AM (its text without the line breaks), 36°F mostly cloudy, the hours, "Sunrise 7:07 AM · Sunset 4:36 PM" with "Times are local there (MST)" (published: 7:06 and 4:36). The EPA's UV was for Dec 4 (just after midnight there), so the card showed the estimate, labelled. The readiness row said "Fetched just now".
  - **Flight mode:** refresh said "No signal: showing what was saved." With the saved times set back 5 hours: "Forecast fetched 5 h ago: it may have changed" and "Alerts unavailable: last checked 5 h ago. Connect to check."; readiness showed "Fetched 5 h ago" in amber.
  - **Record tab:** the Environment panel with the weather where the test position was, the alert, the sun and UV. It first showed the report for the 5 km square's centre, not where it had just fetched; fixed.
  - **Tests:** all unit tests pass (342).
- **Still to check on the S26 Ultra:** the barometer's trend and warning over a real afternoon (the emulator gives no GPS altitude with test positions, so the panel says the trend is building).
- **Pro/Free decision:** still open; proposed to the owner with this session's handover.

### Session 21B: Fire, snow, water and radar

**Goal:** the hazards on the ground and in the air along the route, as map layers and route alerts.

- [x] Active wildfire perimeters (NIFC) near the route, shared with Session 23's overlay
- [x] **Moved to after v1 (Dec 11), back in v1 as Session X6 (owner, Dec 15), from regional sources:** no national source; the card says to check with the land manager. **Fire restrictions and campfire bans** (added Dec 2; not done: no national source, see the notes): current restrictions for the land the route crosses (national forests, BLM, parks, where published), shown with the fire layers and on trail pages
- [x] NASA GIBS daily imagery as overview map layers (public domain; 250 m–1 km, so regional, not trail scale), each labelled with its date: VIIRS true colour (smoke plumes, fresh snow) and VIIRS snow cover (MODIS Terra has stopped; see the notes)
- [x] Snow and avalanche:
  - NOAA NOHRSC snow depth (SNODAS, daily, US) as a map layer, for spring and shoulder-season trips
  - NRCS SNOTEL stations (snow depth, snow water equivalent, temperature) near the route, from the free AWDB API
  - Avalanche danger by forecast zone from avalanche.org's public map layer, linking to the local avalanche centre's forecast (check its terms of use first); pairs with Session 7's slope-angle layer
- [x] Water: USGS real-time streamflow and gauge height for gauges near river crossings on the route, with a "running high" flag against the gauge's normal range. Session 13 already reads the latest values from the USGS Water Data API (`api.waterdata.usgs.gov`; the old Water Services API is retired by early 2027)
- [x] Precipitation radar from NOAA (MRMS via nowCOAST, free) as an animated map layer
- [x] Each feed gets its freshness rule from Session 21A, and its age shown offline
- [x] **Unnamed trails you can select** (added Dec 5, from Two Rivers Trail at Keystone State Park, OK: on the Outdoors map but not tappable, because it's unnamed in OSM and the pipeline keeps only named paths and hiking routes):
  - the trail pipeline also keeps unnamed paths of about 1 km or more that are tagged for hiking (`hiking`, `sac_scale`, `trail_visibility`) or unpaved, and lie mostly on public land (PAD-US); not sidewalks, crossings, private or closed ways
  - each becomes a trail record named "Unnamed trail · (land)" (e.g. "Unnamed trail · Keystone State Park"), unverified, with length, climb, difficulty, a trail page, weather, readiness and Start hike, like any other trail
  - joined into one trail where unnamed ways connect, with a stable ID (`u<lowest way ID>`) so a later name (Session 23) can attach to it
  - until a state's file is rebuilt, a tap on a path drawn only on the Outdoors map opens a small sheet ("Path (OpenStreetMap), not in the trail list yet") with "Plan a route along it" and "Go to this point", so it can be hiked meanwhile
  - a full trail rebuild (the US OSM file is downloaded again) and a check that the Keystone path appears and is selectable
  - also (added Dec 5): hiking-tagged unnamed trails just off public land, unnamed tracks in city, county, regional and state parks, and official names from USGS trail data where they cover the trail

**Delivers:** fire, snow, water and radar on the map and along the route; unnamed trails you can select and hike.
**Done when:** with a fire, a snowpack or a high river near a test route, the route page and the map show it with its age, and offline the saved values show as such.

**Build notes (Dec 5, 2026):**

- **Sources (all free, no key; only areas are sent, with the app's generic User-Agent):**

  | Feed | Source | Fresh | Expired after |
  | --- | --- | --- | --- |
  | Wildfire perimeters | NIFC WFIGS current interagency perimeters (ArcGIS FeatureServer, GeoJSON, simplified to about 200 m; about 40 fires and 180 KB in December) | 6 h | 48 h |
  | Avalanche danger | avalanche.org public map layer (93 zones, 330 KB) | 12 h | 36 h, and each rating only between its own start and end |
  | SNOTEL | NRCS AWDB REST API: the station list (monthly) and the last week of daily snow depth, snow water and temperature for the 3 nearest stations within 25 km | 30 h | 96 h |
  | Streamflow | USGS Water Data API latest values along the line, plus the Statistics API's day-of-year percentiles (kept a year per gauge) | 6 h | 48 h |
  | Radar | NOAA MRMS base reflectivity (nowCOAST ImageServer, by time) | 15 min | 1 h |
  | Satellite and snow cover | NASA GIBS, VIIRS on NOAA-21 | 4 days | 8 days |
  | Snow depth | NOAA NOHRSC snow analysis (SNODAS) MapServer | | |

- **Saved on the phone (`HazardsRepository`, core:data, `files/hazards`):** the national fire and avalanche files, and per line start (0.01° squares) the SNOTEL stations and gauges with their fetch times. Fetched when a trail or route page opens (if over 30 minutes old), when the fire or avalanche layer is turned on, after each map download, and at Start hike (in the background). A part that fails keeps what was saved, with its older time.
- **Conditions card (trail and route pages, under the weather):**
  - fires within 40 km with their distance from the line (0 when the line crosses one), acres and containment; within 8 km in red
  - the avalanche forecast for each zone the line passes through
  - SNOTEL stations: snow depth, snow water, temperature and the reading's date
  - gauges within 1 km of the line, with "running high" (over the 90th percentile for the day in at least 10 years of record) and "very high" (over the 95th)
  - each part with its age (amber when aging, red when expired); "not checked yet" rather than "none" when never fetched
  - a line that fire restrictions aren't published nationally, with whom to check
- **Map layers (overlays, not offline, Free for now):** Satellite, Snow cover, Snow depth, Radar, Avalanche danger and Wildfires, with previews and credits. Each shows its time over the map: the radar frame playing, the satellite day, the snow analysis time, and when fires and avalanche zones were fetched.
  - The phone answers `live.ridgeline.invalid` (`LiveLayers`, `LiveTileInterceptor`): it turns a tile into the real NASA or NOAA request and sets the cache time (radar 5 minutes, the rest 3 hours). NOAA sends 12 hours, which would freeze the radar.
  - **Radar:** 6 frames, 10 minutes apart, the newest at least 10 minutes old (MRMS runs about 9 minutes behind). All frames load as separate sources and play by opacity, holding on the newest.
  - **Satellite (removed by the owner, Dec 20, 2026; Snow cover keeps the same source and day rule, Aerial stays):** MODIS Terra and VIIRS on Suomi NPP have stopped (blank tiles or 404s since November), so it's VIIRS on NOAA-21. GIBS's "default" is today, still blank where the satellite hasn't passed, so the layer shows yesterday (UTC) once it's 6 hours old, and says which day.
  - **Wildfires and avalanche zones** are drawn from the saved GeoJSON. Tap a fire for its size, containment, when it was mapped and a link to InciWeb; tap a zone for its forecast.
- **Avalanche display rules (avalanche.org's public API guidelines, sent by the owner Dec 5):**
  - a rating is shown only between the forecast's start and end; outside them, off season, or with no times, the zone shows "No current forecast" (no fill, black outline), never the old rating
  - with every rating: the zone, the avalanche center, issued and expires times, the travel advice, and a link to the center's full forecast
  - colours from the North American Public Avalanche Danger Scale; "No rating" is a grey fill with a blue outline, and "Extreme" has a thick red outline
  - **Still to do before release:** ask the National Avalanche Center whether a commercial app may show the layer, and keep their reply.
- **Stream crossing POIs:** the gauge reading now says how it compares with normal for the day, and over how many years.
- **Fire restrictions:** Session X6 added regional agency orders, offline lookup and a land manager fallback where coverage is missing.
- **Unnamed trails (tools/mapbuild/trails.py, extract v2):**
  - unnamed `path` and `bridleway`, and `footway` only with hiking tags (`hiking`, `sac_scale`, `trail_visibility`) or an unpaved surface; not sidewalks, crossings, links, `informal=yes`, private or `foot=no`
  - joined by shared nodes into one trail per connected group, ID `u<lowest way ID>`; kept at 1 km or more with at least half on public land (PAD-US, not private, unknown or NGO)
  - named "Unnamed trail · (PAD-US unit)" where the unit name is a place (park, forest, wilderness, refuge…), else "Unnamed trail"; marked unverified
  - the extract cache records its version, so older caches are rebuilt
  - Colorado test: 1,366 of 2,178 unnamed groups kept, 9,320 trails. The largest groups (bike parks) reach 57 km. Splitting them at named junctions is a follow-up.
- **Paths only on the Outdoors map:** a tap on a path the basemap draws but the trail list lacks opens "Path (OpenStreetMap), not in the trail list yet" with "Plan a hike from here" (Generate a Hike from that point).
- **A bug found on the emulator:** the card's fetch ran in the page's composition, so scrolling the card off screen cancelled it halfway (SNOTEL saved, gauges not), and the cancellation was caught as "a source failed". The fetch now runs in the repository's own scope, one per line start, and cancellation is never swallowed; failures are logged under `Hazards`.
- **Checked on the emulator (phone set to Central time):**
  - **Layer picker:** the six new overlays with previews; credits "NOAA MRMS · avalanche.org", "NASA GIBS (VIIRS) · NOAA NOHRSC".
  - **Radar:** the loop plays ("Radar 9:10 AM" … "9:20 AM" at 9:32).
  - **Avalanche:** the Front Range zone in yellow at Berthoud Pass; a tap opened "CAIC zone · Colorado Avalanche Information Center · Danger: 2 Moderate · Issued Sat Dec 5, 12:30 AM CST · Expires Sun Dec 6, 12:30 AM CST", the travel advice, "Read the full forecast", "updated 2 min ago".
  - **Second Creek Trail (Berthoud Pass):** "No active wildfire within 24.9 mi", the same avalanche block, SNOTEL Berthoud Summit (11,300 ft, 1.4 mi): 12 in snow, 2.4 in water, 20°F, and two more stations; "Streams on the route: None near the route"; each fetched just now.
  - **Boulder Creek Path:** no gauge within 1 km is reporting (the Boulder gauges are seasonal and stopped Oct 1; only North 75th Street reports), so "None near the route". The flow levels are unit-tested, not seen on screen.
  - **Flight mode:** the card kept everything with its age ("updated 13 min ago", "Fetched 3 min ago").
  - **Satellite and snow depth:** "Satellite picture: Dec 4, 2026" and "Snow depth: Sat Dec 5, 12:00 AM CST" (06:00 UTC analysis).
  - **Outdoors-only path near Chautauqua:** a tap opened "Path, not in the trail list yet"; "Plan a hike from here" opened Generate a hike there. A tap within a finger of a listed trail selects the trail instead.
  - **Seen once, not reproduced:** Explore came up blank after switching flight mode off from a trail page; switching tabs brought it back.
  - **Tests:** all unit tests pass.
- **Unnamed trails, second pass (extract v3, Dec 5):**
  - **Two Rivers Trail** (Keystone State Park, OK) lies just outside PAD-US's park parcels, so the public-land rule dropped it. An unnamed trail tagged for hiking, less than half on private or NGO land, is now kept as "Unnamed trail near <public unit within 500 m>". It appears as `u310900144`, "Unnamed trail near Keystone State Park", 4.8 km.
  - **Unnamed tracks in parks:** unnamed `highway=track` open on foot, in a city, county, regional or state park (PAD-US managers SPR, CITY, CNTY, REG, UNKL), cut to the park and kept at 1 km or more inside it, ID `k<lowest way ID>`. Not in parks without a usable name, county, state or local forests (logging roads), off-road vehicle areas or proposed parks: a first build without those rules kept 3,627, many desert jeep tracks and Wisconsin forest roads; with them, 1,666. Keystone Ancient Forest appears as `k30494273`, 3.1 km. Most of the forest's trails aren't in OSM; they can be mapped from GPS recordings (never from the city's or other copyrighted maps).
  - **Official names:** an unnamed trail at least 60% within 25 m of a USGS National Digital Trails line, with one name along 80% of that, takes the name (title-cased when in capitals; not one-word names or roads, fences and lines), with `name_source: "usgs-ndt"`. 1,339 trails across the US; none near Keystone (Oklahoma's NTD is sparse).
  - **Full US build (Dec 5):** 156,302 trails in 73.3 MB, up from 154,231 in 72.5 MB; Oklahoma 613, up from 581. Published with `publish.py trails --product trails`. The extraction uses up to about 6.5 GB, so run it with the emulator closed.
  - **Not used:** Komoot and AllTrails (copyrighted), Overture's paths (they are OSM), RIDB (points only). USACE land is barely in PAD-US for Oklahoma. Check the USFS MAPLand trail data when it's due (April 2027).

### Session 21C: Winter map

**Goal:** a map for snowshoeing, cross-country and backcountry skiing. (Idea, Dec 2.)

- [x] A Winter style of the Ridgeline Outdoors map (a base map choice, also in 3D), built from OSM winter data in the monthly build: downhill runs by difficulty with night lighting, lifts (`aerialway`), cross-country trails by type and grooming (classic, skating, backcountry), snowshoe and skitour routes, sled runs, snow parks, and winter parking and trailheads
- [x] Avalanche danger (Session 21B) and the slope-angle layer (Session 7) shown together on it, with avalanche terrain warnings
- [x] Grooming reports where an open source exists for an area (most US areas have none, so none is shown rather than a guess): no open US source was found, so the map shows OSM's grooming type only
- [x] Winter POI filters: warming huts, yurts, sno-parks

**Delivers:** a winter base map.
**Done when:** a known ski area and a groomed Nordic centre in Colorado show their runs, lifts and trails correctly, online and offline.

**Build notes (Dec 5, 2026):**

- **Map data (`ridgeline-outdoors.yml`), new layers in the Outdoors tiles:**
  - `winter_area`: ski areas (`landuse=winter_sports`) from zoom 10, or 7 for areas of 5 km² or more, with `winter_area_label` for their names
  - `piste`: lines with `piste:type`, from zoom 12 (11 for downhill and Nordic), with type (downhill, nordic, skitour, snowshoe, sled, fatbike, snow_park, other), difficulty, grooming, lit (`piste:lit` or `lit`), name and ref; downhill areas (`area=yes`) as polygons. Ice rinks, connections, ski jumps and abandoned runs are left out.
  - `aerialway`: cable cars and gondolas, chair lifts, and surface lifts (drags, T-bars, platters, rope tows, magic carpets) from zoom 11
  - `winter_poi`: lift stations, sno-parks, warming huts, yurts and ski rentals (zoom 14, or 12 if named); private ones, roads and restaurants are left out
  - The US archive is 7.8 GB with the new layers (Colorado: 251 MB, up about 1.5 MB).
- **The Winter map is the Outdoors tiles with another style.** `MapLayers.WINTER` shares the Outdoors bands, so a downloaded Outdoors area shows Winter too; downloads and the readiness check count Winter as Outdoors (`downloadedAs`, `usesOutdoorsTiles`), and the offline screen calls it "Outdoors and Winter". Choosing Winter turns on Slope and Avalanche danger; turned off there, they stay off.
- **Style (`WinterStyle.kt`, light and dark):** snowy land and blue hillshade; downhill runs in US sign colours (green, blue, black, double black dashed orange for extreme and freeride), a soft glow under lit runs; groomed Nordic trails solid teal, ungroomed dashed; skitour, snowshoe (purple, dotted), sled (orange, dashed) and fat-bike lines; lifts as dark lines with ticks; names for ski areas, runs and lifts, and symbols for stations, sno-parks, huts and yurts. Hiking trails turn olive on the Winter map so they don't read as easy runs.
- **Avalanche terrain warning:** route profiles now carry the slope beside each point (zoom 13 terrain, the steepest of the 3×3 pixels around it). From November to May, a stretch of 30° or steeper lasting at least 50 m becomes "Avalanche terrain: slopes up to N°. Check the avalanche forecast." in the route warnings, and "Avalanche terrain" in navigation alerts.
- **Grooming reports:** no open US source. Nordic Pulse is a commercial partner API and Washington State Parks publishes PDFs only, so nothing is shown.
- **Winter places (`pois.py`):** found by name (warming hut, house, shelter or cabin; yurt; sno-park) or as a named yurt building, anywhere in the state rather than only near trails, in a new Winter POI group. Ski runs named after huts, shops and restaurants, and private places are left out, and a place mapped twice within 200 m is kept once. POI store version 3. US trail files 2026-12-05c: 156,302 trails, 161 warming huts, 512 yurts and 101 sno-parks (the first pass had 171, 542 and 113 before the run, shop and twin rules). Published Dec 5 with the US map as `outdoors/us-2026-12b.pmtiles` (7.8 GB).
- **Verified on the emulator (Colorado dev archive):** Winter Park's runs by colour, lifts with names and ticks, a sled run, slope shading under them; Snow Mountain Ranch's groomed Nordic trails named in teal, snowshoe trails dotted, and Yurt Village labelled. In the US archive, Winter Park and Mt Hood Meadows tiles carry their runs, lifts and stations, and Meadows' night-lit runs are flagged.
- **Not yet verified:** offline on a device after the map is published (the tiles share Outdoors' URL, tested in `OfflinePlannerTest`), 3D, dark mode, and the avalanche terrain warning on a real route (unit-tested in `RouteWarningsTest`).

### Session 21D: Air quality and fire hotspots

**Goal:** smoke and fresh fires along the route. (Moved from Session 21 on Dec 5: both need free API keys in the owner's name, to be obtained when this session starts.)

- [x] AirNow (free API key, `AIRNOW_API_KEY`): air quality and wildfire smoke along the route. Built from EPA's public AirNow layers instead, which need no key.
- [x] NASA FIRMS active fire hotspots (MODIS and VIIRS, 375 m, within hours; free MAP_KEY, `FIRMS_MAP_KEY`) as a map layer and in route alerts, next to Session 21B's NIFC perimeters. Built from FIRMS's public 24-hour files instead, which need no key.
- [x] Freshness rules from Session 21A; without a key a feed shows as not set up, never as all clear. No keys are needed. A feed never fetched says "not checked yet", never all clear.
- [x] Keys for licensed providers come from our backend (Supabase) rather than the app where their terms ask for it. Not needed: neither source needs a key, so there is nothing to keep in the app or on a backend.

**Delivers:** air quality and new fires for your hike.
**Done when:** a route near a current fire shows its hotspots and the area's air quality, each with its time, and both show their age offline.

**Build notes (Dec 5, 2026):**

- **No keys after all.** Both sources publish free files that need no key, so the owner's AirNow key isn't used. That means no key to hide in the app, no per-key rate limit shared by every user (AirNow's is about 500 requests an hour), and no backend.

  | Feed | Source | Size | Fresh | Expired after |
  | --- | --- | --- | --- | --- |
  | Fire hotspots | NASA FIRMS's public 24-hour text files, `firms.modaps.eosdis.nasa.gov/data/active_fire/…`: VIIRS on NOAA-20, NOAA-21 and Suomi NPP, and MODIS (Aqua and Terra), for the contiguous US and Hawaii, and Alaska. The files reach back about 28 hours. | about 300 KB, merged into one file of our own columns | 3 h | 24 h |
  | Air quality now | EPA's AirNow latest-hour contours, ozone and PM2.5 combined (`AirNowLatestContoursCombined`, ArcGIS Online, "Use constraints: None"), US-wide, simplified to about 1 km | about 120 KB | 2 h | 6 h |
  | Air quality forecast | EPA's AirNow forecast layer (today and tomorrow by reporting area), only the areas the line passes through | a few KB | 12 h | 30 h |

- **The forecast's date.** The layer says "today" with no date. "Today" is the area's own date when the layer was last updated, using the place's time zone from the weather card (21A). This was checked against AirNow's `reportingarea.dat` for Denver-Boulder on Dec 5: Moderate (PM2.5) on the 5th and Good on the 6th, as shown. A layer not updated for 30 hours is left out.
- **Conditions card**, under the fires:
  - satellite detections within 40 km, with the nearest distance and when the latest was seen; within 8 km, in red
  - air quality now: the worst AQI category the line passes through, as an official-colour chip with its time, and EPA's advice in red from "unhealthy for sensitive groups" upward
  - the forecast for each reporting area the line crosses, with action days. Where no forecast is issued it says so (Mendocino County has none).
  - each part with its age, and "AirNow data are preliminary and not fully verified."
- **Map layers:**
  - Fire hotspots: dots, red within 6 hours and orange before, growing with zoom. Tap one for when and by which satellite it was seen, its confidence and power, and what a hotspot may be.
  - Air quality: the contours filled in the official AQI colours. Tap for the category, its time and the advice.
  - Both carry their time in the map labels, and both are in the layer picker with credits and previews.
- **Fix to 21B's fetching.** A timeout or an HTTP error from one source (NRCS's station list timed out, then answered 504, during testing) counted as "no signal" and skipped the other sources. Now only a failed connection does. A part that fails is tried again the next time the page opens, not half an hour later.
- **Verified on the emulator (Dec 5):**
  - The hotspot cluster near Hall Ridge Road (Mendocino NF): "59 satellite fire detections within 24.9 mi: the nearest 6.3 mi away, the latest seen 6 h ago". 3,806 detections US-wide, from NOAA-20, NOAA-21 and Aqua (Suomi NPP had none that day).
  - The Good and Moderate areas over northern California, and the hotspot and air sheets.
  - A Boulder trail's forecast lines.
  - In flight mode, the card showed everything saved with its age.
- **Not done:** NOAA's HMS smoke plumes (public KML, about 45 KB a day) would show smoke aloft. AirNow's contours already show smoke at ground level, so the plumes are left for later.
- **Tests:** `AirAndHotspotsTest` (worst air along a line, hotspots near it, categories, forecast dates) and `HazardParsingTest` (real FIRMS VIIRS and MODIS rows, contours, forecast and layer edit times from Dec 6).

**Official trail names (noted Dec 5, from the owner's research):** names from federal documents, for trails our data has as unnamed. Two Rivers Scenic Nature Trail at Keystone Lake, OK (USACE recreation page, 2016 master plan and 2024 environmental assessment; "Two Rivers Trail" in 2020 and 2024 notices) is our `u310900144`. To be applied from a reviewed file (`tools/mapbuild/official_names.csv`: OSM way ids, name, agency, document and date) once the line is checked against the official length (USACE: "over a mile"; ours is 4.8 km). The owner may also add the name to OSM. More federal trail line datasets to check: Bureau of Reclamation trails and FWS refuge trails.

### Session 22: Live Locator

**Goal:** share your position with people at home.

- [x] Backend: a share session with a private link and an expiry
- [x] App posts positions at an interval when there is signal; queues them when there isn't
- [x] Simple web viewer page showing the live track and last-seen time
- [x] Clear on/off control and an auto-stop when the hike ends
- [x] Shareable trip plan with a return deadline, sent before departure:
  - planned route, trailhead, expected return time and instructions for the trusted contact (e.g. who to call and when)
  - the contact can open the plan even if the hike produces no location updates; if live sharing is on, the same page also shows the track
  - shared through the phone's share sheet (text, email) with a plain-text summary in the message, so it goes out while there's signal and the essentials reach the contact even if our server is down
  - the planned route is also available as GPX from the plan page
- [x] Update the privacy policy and Play data safety answers: trip plans and contact instructions are stored on our server, kept only until the plan expires.
- [x] **Overdue alert** (added Dec 2), no longer a follow-on: return check-in. The contact is alerted if the hiker hasn't checked in by the deadline. It needs a reliable server-side timer, easy "I'm back" and "extend" options to avoid false alarms, and clear wording that it isn't a rescue service.
- [x] **Accounts move here** (from Session 23): sign-in on the Supabase backend chosen in Session 21A, because live sharing and trip plans need a user and authentication
- [x] On the shared page, show when the last fix was recorded, even when it uploads later *(built: "Last position" shows the phone's time of the fix and how long ago, the page retries when it can't load, and a cancelled or expired link gets its own message)*. **Moved to Session 26 (Dec 11):** test the viewer through signal loss, reconnection, and link expiry or revocation

**Decisions (Dec 5, owner):**

- Trip plans with overdue alerts are free. The live track is Pro, checked on the server as well as in the app.
- Backend: a free hosted Supabase project in the owner's name for development. There's no Docker on the build machine, so the local Supabase stack isn't used.
- Sign-in: an email code and Google sign-in, both from the start.
- Overdue alerts go by email first. SMS can come later: it needs US carrier registration, which takes weeks.

**Built (Dec 6):**

- **Backend** (`supabase/`, set up by the owner per `supabase/README.md`): project `qnvpwiercwyguxycrchz`.
  - Tables `trip_plans`, `positions`, `entitlements` and `outbox`. Every table starts with no grants, and row-level security lets each user see only their own rows.
  - The hiker changes a plan only through functions: `check_in`, `extend_plan`, `cancel_plan` and `set_live`.
  - The live track needs Pro on the server: `is_pro()` reads `entitlements`, granted by hand for testers until Play Billing (Session 27).
  - `shared_plan(token, since)` is all the page can read. It never returns the contact's email, and returns nothing once a plan is cancelled or 7 days past its return time.
  - pg_cron queues overdue emails every 5 minutes and calls the `send-alerts` Edge Function. That function sends through Resend from `alerts@ridgelinegps.com`, with an idempotency key so a retry never sends twice.
  - A daily job deletes old plans.
  - `delete-account` deletes the user and everything of theirs.
  - The email text is in `functions/_shared/alert_email.mjs` (7 tests with `node --test`).
- **Contact's page** (`tools/share-worker`, a Worker at `share.ridgelinegps.com`; deploying needs the owner's approval):
  - Shows the status (out, past the return time, alert sent, back), the times in the plan's time zone, the trailhead with coordinates, the instructions, and the last position with its age.
  - Draws the route and live track on the Outdoors map, read a byte range at a time from R2 by our own PMTiles reader (checked against the live 7.8 GB US archive). It uses the app's MapLibre and fonts, so nothing loads from other sites.
  - Refreshes every minute. Offers a GPX download. Shows an "ended" page for a cancelled or expired link.
  - No request logs, no Referer, noindex, a strict content security policy. 15 tests.
- **App:**
  - Profile → Trip plan and check-in: sign in with an emailed 6-digit code (Google too once `RIDGELINE_GOOGLE_WEB_CLIENT_ID` is set).
  - The plan form: a saved route or none (the trailhead is then the current position), back by with quick +2/4/6/8 h or a date and time, the contact's name and email, the alert delay (right away to 4 h), instructions, and live track (Pro).
  - Saving opens the share sheet with a plain-text summary and the link, so the essentials reach the contact even if our server is down.
  - The open plan shows "I'm back", extend by 30 min, 1 h or 2 h, share again, open the page, live on or off, and cancel.
  - Sign out and delete account are on the same screen.
  - The session is encrypted with the Keystore and kept out of backups, and renewed before it runs out.
- **Live track:**
  - While a recording runs and the plan is live, one kept point a minute is queued in the no-backup folder (at most 1,500) and sent by WorkManager when there's a connection, in batches of 200.
  - Positions the server refuses (plan closed, no Pro) are dropped.
  - Stopping the recording, checking in, turning live off, or the return time passing by 12 hours stops it.
- **Tests:** locator client 9 (MockWebServer: sign-in, renewal, creating, check-in, refresh, the queue, uploads), trip plan model 7.
- **Privacy:** `docs/privacy-policy.md` and `docs/play-data-safety.md` cover the account, trip plans, the live track, retention, the processors and deletion.

**Set up (Dec 6, owner):**

- Resend: domain verified; Supabase sends sign-in emails through it.
- Email-code templates.
- Google OAuth: the web client is the one the app and Supabase use; the Android debug client is only matched by package and SHA-1. Putting the Android client's ID in the app gives `[28444] Developer console is not set up correctly`.
- Schema pushed (`db push --remote`: this CLI targets a local Docker database without it). Checked from outside: signed-out callers can reach only `shared_plan`.
- The Vault URL, `RESEND_API_KEY`, and both functions deployed (`--use-api`, no Docker). Pro granted to the owner's account.
- Email-code and Google sign-in work on the owner's phone.
- Share Worker deployed to `share.ridgelinegps.com` (`npx wrangler deploy` in `tools/share-worker`; Wrangler needs Node 22.12 or later). Checked from outside: the page and its strict headers (CSP, no-referrer, noindex, no-store), `/api/map` on the current US map, script and glyphs, and tiles (data at z14, an empty 204 below zoom 4). Unknown or malformed links give 404.
- Debug builds show Google's error in a dialog, because toasts are cut to two lines on Android 12 and later.

**Still to do:**

- **The walk:** "Done when" below, on a real phone. Also test the page through signal loss, reconnection, and link expiry or cancellation.
- **Known limits:**
  - The trailhead is the route's start or the current position; it can't yet be picked on the map.
  - The plan's time zone is the phone's.
  - The live track runs only while recording.

**Next (decided Dec 6, owner):** sign-in is offered at first launch, after the welcome screen (Google or email code), but it's **optional**: "Continue without an account" stays, so the app works offline from the first open, and features that need an account ask when used. The profile comes with it:

- On the account: display name, picture, bio, and the plan level (Free, Pro, Lifetime).
- Open question: whether body stats (birth year, sex, height, weight) stay on the phone with optional sync (recommended: they're health data) or go to the server.

To plan as its own short session after 22, or with Session 23's accounts and sync.

**Delivers:** a shareable live link.
**Done when:** a contact's browser shows your position updating during a test walk.

### Session 22B: Profile and first-launch sign-in

**Goal:** an account with a profile, offered at first launch but never required (decided Dec 6, owner).

**Built (Dec 6):**

- **First launch:** after the welcome, "Sign in to Ridgeline GPS" (Google or an email code) with "Continue without an account". Signed in, a short "Your profile" step (name and picture, both optional). Existing installs don't see it; they sign in from the Profile tab.
- **New module `feature/account`:** the sign-in panel (moved from the trip plan screen and shared by first launch, the Profile tab and the trip plan), Google sign-in, the Account and profile screen, the Profile tab's header, the picture maker.
- **Account and profile screen** (Profile tab header → it):
  - picture from Android's photo picker (no permission), turned upright, cut square, 512 px JPEG without EXIF
  - display name (filled from Google's name on first sign-in) and bio; only the owner sees them
  - plan: Free, Pro until a date, or Lifetime (`entitlements.pro_until = 'infinity'`)
  - "Back up my body stats to my account" (off by default): the newer of the phone's and the account's copy wins; turning it off deletes the server row first; a new phone with no stats takes the account's and turns syncing on
  - sign out (forgets the profile on the phone; body stats stay) and delete account
- **Body stats on the Profile tab, under "About you":** birth year (shows the age; the max heart rate dialog offers 220 minus age), sex (female, male, another, rather not say), height (ft/in or cm), with weight and max heart rate.
- **Trip plan:** the hiker's name is filled from the profile when the form has none.
- **Backend (`supabase/migrations/20261206000200_profiles.sql`):** `profiles` and `body_stats` (own rows only, column grants), a private `avatars` bucket (JPEG, 1 MB, each user's own folder). `delete-account` removes the user's pictures before the user.
- **Fix: "Plan a hike from here" on an unlisted path** (found Dec 6 by the owner near Keystone: the loop went out to the road). The map now hands over the tapped path's line (its pieces in view, joined across tile edges) and the loop generator tries it first, as a trail, even when it's short.
- **Fix: trail files update themselves.** A daily WorkManager job (Wi-Fi, battery not low) queues a download for every state on the phone with a newer file. Before, a new file (like 21B's unnamed trails, Two Rivers among them) arrived only if the user tapped Update.
- **Tests:** path joining (overlapping tile pieces, reversed pieces, unconnected ones), which states the update fetches, age from birth year; locator 9 and loop planning still pass.
- **Privacy:** `docs/privacy-policy.md` and `docs/play-data-safety.md` cover the profile, picture, plan level and opt-in body stats.

**Still to do:**

- **Backend update (owner):** `npx supabase db push --remote`, then `npx supabase functions deploy delete-account --no-verify-jwt --use-api`.
- **On a phone:** fresh install shows welcome → sign-in → profile; skipping works offline; picture, name and bio save and survive sign-out/sign-in; Pro/Lifetime shows; body stats sync to a second install; delete account removes the picture; "Plan a hike from here" on an unlisted path follows it; trail files update overnight on Wi-Fi.

**Delivers:** an optional account with a profile, from the first launch.
**Done when:** a new install can sign in or skip, set a profile picture and name, and see them again after signing in on another phone.

### Session 22C: Trail name suggestions

**Goal:** hikers help name the unnamed trails and fix wrong names (asked Dec 6, owner). Builds on 21B's unnamed trails, 22B's accounts and the reviewed-names file (`tools/mapbuild/official_names.csv`).

**Built (Dec 6):**

- **Trail page, under the name:** "Suggest a name" (a button) on an unnamed trail, "Suggest a name change" (a text button) on a named one; below it, the hiker's latest suggestion for the trail and whether it's waiting, accepted or couldn't be confirmed. An unnamed trail is one whose name starts "Unnamed trail" (the build's label), so no database change on the phone.
- **The form** (a bottom sheet): "What's this trail called?" or "What should this trail be called?"; the name; where it was seen (a sign, the park's map, a website, what locals call it, somewhere else); an optional link, note and photo of the sign (photo picker, no permission; whole photo at most 1600 px, upright, no EXIF); the Google Maps / AllTrails warning. Signed out, the sign-in panel shows instead. After sending: thanks, and "Add it to OpenStreetMap" (the editor at the way or relation).
- **Checks** (`core/model/TrailNames.kt`, the server checks the same): a name of 1 to 80 characters that isn't the current one, a source, a web link if any, a note of 300 at most.
- **Backend (`supabase/migrations/20261206000300_trail_names.sql`):** `trail_name_suggestions` (own rows only; insert and read, delete while pending; 20 a day per account, HTTP 429 after), and a private `name-photos` bucket (JPEG, 2 MB). `delete-account` removes sign photos too; suggestions cascade with the account.
- **Review (`tools/mapbuild/names/suggestions.py`, owner, with the service-role key in their own terminal):** `pull` writes pending suggestions to a sheet (name, current name, source, link, note, a 7-day photo link, how many hikers sent the same name independently, the OSM editor link; no account IDs or emails); fill "decision" with accept or decline; `apply` adds accepted names to `official_names.csv` (source `hiker`, approved by hand) and marks every decided row on the server.
- **Trail build:** reviewed names still name unnamed trails; an approved hiker row (source `hiker`) can now also replace a name OSM has. `make_official_names.py` keeps hand-approved rows that aren't in the owner's sheet, so rerunning it doesn't drop hikers' names.
- **Tests:** suggestion rules, unnamed detection and editor links (5); the review script's counting and merge (3); hiker renames in the build (trail tests 11).
- **Privacy:** `docs/privacy-policy.md` and `docs/play-data-safety.md` cover suggestions and sign photos.

**Still to do:**

- **Backend update (owner):** `npx supabase db push --remote`, then `npx supabase functions deploy delete-account --no-verify-jwt --use-api`.
- **On a phone:** both buttons show on the right trails; signed out shows sign-in; a suggestion with a photo sends and shows "waiting for review"; the 21st in a day is refused; `suggestions.py pull` lists it with its photo; `apply` marks it and the trail page says accepted; after a trail build and publish the new name shows.

**How to review suggestions (owner, any time):** full steps in `supabase/README.md`, "Reviewing trail name suggestions".

1. Service key: Supabase dashboard → project → Project Settings → API Keys → the secret key (or Legacy API keys → `service_role`). Never paste it into a chat, file or the app.
2. In PowerShell at the repo root: `$env:SUPABASE_SERVICE_ROLE_KEY = "the key"` (this window only).
3. `python tools/mapbuild/names/suggestions.py pull name-suggestions.csv`
4. In the sheet, `decision` = `accept` or `decline` (blank = later); fix spelling in `name` if needed.
5. `python tools/mapbuild/names/suggestions.py apply name-suggestions.csv`
6. The names show on phones after the next trail build and publish.

**Delivers:** names for unnamed trails from the people who hike them.
**Done when:** a name sent from a phone shows up in the review sheet, and once approved it appears on the trail after the next trail update.

### Session 23: Hazard reports

**Goal:** hikers warn each other about what's on the trail now. Session 23 was split on Dec 6 (owner): hazards here; your hikes and saved things in 23D; backup and sync in 23E; water reports, permits, links and NPS alerts in 23F.

**Built (Dec 6):**

- **Report** (signed in): press and hold the Explore map → "This spot" sheet → "Report a hazard here" (or "Plan a hike from here", which the long-press used to do directly). The form: washout, closed, trees down, snow or ice, bear activity, fire, something else (needs a note); how long it lasts (1, 2, 3 days, 1 week, 2 weeks, 1 month, each kind with its own default); a note (300 characters); a photo (whole photo at most 1600 px, upright, no EXIF). Signed out, the sign-in panel shows.
- **Offline:** a report is kept on the phone at once (the hazards table from Session 2, now version 18 with clears, mine and my vote) and sent then, or by a WorkManager job when there's signal; it shows hollow on the map until sent. One that expires before it's sent is dropped. Sending twice (a lost reply) is ignored by the server.
- **See** (anyone, no account): amber "!" markers on the Explore map for active reports in view, fetched when the map stops (with a margin, at most every 3 minutes per area) and kept for offline. Tap: what, when, how long it's up, the note and photo, how many said still there / cleared, and the reminder that hikers, not Ridgeline GPS, reported it.
- **Respond** (signed in): "Still there" / "It's cleared" (one vote each, changeable; not on your own), "Report a problem with this" (wrong, offensive, spam, shows a person or private details), and "Take it down" on your own.
- **Trail pages:** "Reported hazards" (within 150 m of the trail or a branch, in order along it, with distance and age), above the long-distance routes; tap one for its sheet.
- **Moderation:** 15 reports a day per account (HTTP 429 after); 3 flags hide a report; 2 more clears than confirms (the reporter counting as one) hide it; reports end within 30 days and are deleted a month later (daily pg_cron), photos with them via `storage_trash`, emptied by `send-alerts`. Flagged reports: SQL in `supabase/README.md`.
- **Backend (`supabase/migrations/20261206000400_hazards.sql`):** `hazards` (own rows only, IDs made on the phone), `hazard_votes`, `hazard_flags`, `hazards_in_area()` (public; never returns who reported), `vote_hazard()`, `flag_hazard()`, the public `hazard-photos` bucket (2 MB JPEG, own folder to write), `storage_trash`, `purge_old_hazards()`. `delete-account` removes hazard photos; sign-out forgets your reports on the phone.
- **Already there:** official wildfire perimeters (NIFC) came with 21B.
- **Tests:** report rules, defaults, showing and hazards along a line (6); sending a report made offline with its photo, reading an area signed out, voting, taking down and forgetting (3); database 18 (all DAO and migration tests pass).
- **Privacy:** `docs/privacy-policy.md` and `docs/play-data-safety.md` say reports, notes and photos are public without the account, and how long they're kept.

**Still to do:**

- **Backend update (owner):** `npx supabase db push --remote`, then redeploy `delete-account` and `send-alerts` (commands in `supabase/README.md`, "Session 23 update").
- **On two phones:** a hazard posted on one appears on the other (signed out too); a report made in flight mode shows hollow, then goes up with signal; still there / cleared change the counts; 3 flags hide it; taking one down removes it from both; the trail page lists one on its trail; the photo shows; account deletion removes it.
- Optional: "Report a hazard" on the Record screen at your position, and on the 3D map.

**Delivers:** hazards hikers see on the map and trail pages, from the people out there.
**Done when:** a hazard posted on one phone appears on another.

### Session 23B: First aid

**Goal:** help in an emergency, with or without a signal. (Idea, Dec 2.)

**Status:** 🔶 Built (Dec 6, 2026). Before release, the guide text needs review by a qualified medical professional. The new places need a trail rebuild and publish. APK: `dist\session-23b-debug.apk`.

- [x] A First aid screen one tap from the Explore map (red cross button above Layers) and the Record tab (idle and while recording)
- [x] A big "Call 911" button that opens the phone's dialer with the number filled in. The number comes from the network's country, then the SIM's, then the phone's region: 911 across North America, 999, 000, 111, 119 and others where they're well established, and 112 everywhere else (`EmergencyNumbers` in `core/model/FirstAid.kt`)
- [x] Your position, large, in the chosen coordinate format plus decimal degrees, with accuracy, elevation and the fix's age. Copy and Share buttons; Share sends "I need help. My position: …" with an OpenStreetMap link. GPS works without signal.
- [x] The nearest help: the 3 nearest hospitals, urgent care, ranger stations and search-and-rescue bases within about 110 km, from the trail files on the phone. Each has a straight-line distance, Directions (the maps app) and Call (when OpenStreetMap has a phone number).
  - The pipeline adds the HOSPITAL, URGENT_CARE and RESCUE_BASE kinds (`emergency_category` in `tools/mapbuild/pois.py`, store version 4) and keeps the `phone`, `contact:phone` and `emergency:phone` tags. They show on the map under a new "Emergency" group.
  - **They appear only after the next trail rebuild and publish.** Until then, only ranger stations are listed.
- [x] 13 offline guides: Check first, CPR, Bleeding, Choking, Allergic reaction, Hypothermia, Heat illness, Fractures and sprains, Burns, Altitude sickness, Snake bite, Low blood sugar and Seizures. Each has "Call for help if", "What to do" and "Don't" (`feature/firstaid/src/main/res/values/guides.xml`).
  - The text was written for the app from widely taught lay first aid. It wasn't copied from any course or manual.
  - Debug builds showed a "Draft: not medically reviewed" banner until the sign-off; it was removed Dec 14, 2026.
  - Every screen carries the notice that this is not a substitute for training or professional care.
- [x] **Moved to Session 27 (Dec 11), a release blocker.** **Before release:** have a qualified medical professional (an EMT, a wilderness first responder instructor or a physician) review and sign off every guide in `guides.xml`. Record who reviewed it and when here. *(Dec 9, 2026: the owner read the guides and approved the text. **Dec 14, 2026: reviewed and approved by an EMT** as standard, widely published lay first aid; the draft banner was removed.)*
- [x] **Owner:** rebuild and publish the trail files, so hospitals, urgent care and rescue bases reach phones. *(Done Dec 7: all 51 regions, 2026-12-07.)*
- [x] Check on a phone in flight mode: the coordinates, every guide, and the nearest ranger station for a downloaded area. Hospitals follow after the rebuild. *(Checked on the owner's phone, Dec 8.)*

**Delivers:** an offline first aid companion.
**Done when:** in flight mode, the screen shows coordinates and every guide, and the nearest hospital and ranger station for a downloaded area.

### Session 23C: Historical Hikes and Treks (the feature and 9 journeys)

**Goal:** walk where people in public-domain books actually walked, on the map where it happened. "Historical Hikes and Treks", a Ridgeline GPS exclusive. (Idea, Dec 5; research list in `Historic_trails.md`.)

**Status:** ✅ Done (Dec 7, 2026). The owner approved the 9 journeys and checked them on their phone (Dec 9). APK: `dist\session-23c-debug.apk`.

**Scope (owner, Dec 7):** v1 builds the whole feature and launches with the 9 journeys below. The rest of `Historic_trails.md` moves to Version 2 (Sessions H01–H15, after Phase 7), so the other v1 sessions come first.

**The 9 journeys for v1:** each has a strong public-domain source, a route that can be placed with confidence, and a "walk it today" route a hiker can follow. Together they cover eight of the list's categories.

**Only journeys someone can walk today (owner, Dec 7).** A journey is mapped only if it gets a "walk it today" route, so every page has the Make this route button. Washington Irving's *A Tour on the Prairies* was dropped from v1 for this reason: most of the 1832 route is private land or under Keystone Lake. `tools/historic/build.py` refuses a journey without a route.

| # | Journey | Source | Category (in the app) | Walk it today |
| --- | --- | --- | --- | --- |
| 1 | Muir's Thousand-Mile Walk, Louisville to Cedar Key (1867) | *A Thousand-Mile Walk to the Gulf* (1916) | John Muir; Southern United States and Florida | Sections on back roads, and the Cumberland Mountains crossing |
| 2 | Muir's first summer in the Sierra (1869) | *My First Summer in the Sierra* (1911) | John Muir; California and Sierra Nevada | Yosemite trails to Tuolumne Meadows |
| 3 | Thoreau's ascent of Ktaadn (1846) | *The Maine Woods* (1864) | Appalachian Mountains and Eastern United States | Baxter State Park trails on Katahdin (permits and parking reservations noted) |
| 4 | Thoreau's walk to Wachusett (1842) | *A Walk to Wachusett*, in *Excursions* (1863) | Appalachian Mountains and Eastern United States | Wachusett Mountain State Reservation and the Midstate Trail |
| 5 | Isabella Bird's Longs Peak ascent (1873) | *A Lady's Life in the Rocky Mountains* (1879) | Rocky Mountains and Continental Divide | The Keyhole Route, shown as its own line where it differs from Bird's |
| 6 | The Washburn expedition in Yellowstone (1870) | Langford's *The Discovery of Yellowstone Park* (1905) | Rocky Mountains and Continental Divide | Mount Washburn (named for the expedition, which climbed it) and park trails along the route |
| 7 | Clarence King's Mount Tyndall (1864) | *Mountaineering in the Sierra Nevada* (1872) | California and Sierra Nevada | The Shepherd Pass Trail; the summit is marked as off-trail scrambling |
| 8 | Lewis and Clark's Lolo Trail crossing (Sept. 1805) | Thwaites's *Original Journals* (1904–05) | Early American Exploration Expeditions; Pacific Northwest | The Lolo Trail and the Lolo Motorway (Forest Road 500), with daily camps |
| 9 | Down the Bright Angel Trail around 1910 | George Wharton James's *The Grand Canyon of Arizona: How to See It* (1910). *In and Around the Grand Canyon* (1900) isn't on Project Gutenberg, so it waits for Version 2. | Southwest, Grand Canyon and Desert Treks | The Bright Angel Trail to Havasupai Gardens and Plateau Point |

For each journey, the session's work is:

- [x] **Research:** confirm the edition, its public-domain status and a digitized copy. All 9 are Project Gutenberg texts, listed in `tools/historic/sources.json`. The pipeline can also check passages against Internet Archive scans (fuzzy matching for OCR), avoiding Google scans, since Google asks that they not be used commercially.
- [x] **Extract:** list the dated stops and short passages, each with its chapter: 65 stops in all. Gutenberg texts have no page numbers, so a passage carries its chapter and the link to the book. Passages are 70 words or fewer, and were chosen to avoid demeaning period language.
- [x] **Place:** put each known point on the map, with a note of how it was placed. Coordinates were checked against OpenStreetMap's place search. A stop nobody can place is listed on the page but not drawn.
- [x] **Reconstruct:** draw the line between the points and give each segment a confidence tier and its reason.
- [x] **Walk it today:** add a "walk it today" route. Every journey must have one.
- [x] **Review:** the owner reviews each journey: the passages, places, tiers and the "walk it today" notes (the files in `tools/historic/journeys/`). *(Approved by the owner, Dec 9, 2026: all 9 are good to go.)*
- [x] **Publish:** the journeys ship inside the app (`core/data/src/main/assets/historic/journeys.json`, about 50 KB), so they work offline from the first launch with nothing to download. Version 2 can move them to R2 with the trail files once the collection grows. *(Done in Session W6: newer journeys also arrive from R2.)*

**How to rebuild the journeys file:** edit a journey in `tools/historic/journeys/` and run `python tools/historic/build.py`. It downloads each book once into `tools/historic/cache/` (gitignored), refuses any passage that isn't in the book word for word (OCR scans must match at least 88%), any book published in 1931 or later, and any passage over 70 words, then writes the app's file. Its tests: `python -m unittest tools/historic/test_build.py`.

Any journey that doesn't hold up goes to Version 2 with the reason, and the next-best candidate from that category takes its place.

**Categories in the app (owner, Dec 6):**

- The collection is organised under the same categories, names and order as `Historic_trails.md`:
  1. John Muir
  2. Appalachian Mountains and Eastern United States
  3. Rocky Mountains and Continental Divide
  4. California and Sierra Nevada
  5. Pacific Northwest
  6. Southwest, Grand Canyon and Desert Treks
  7. Alaska and Arctic Wilderness
  8. Historic Overland and Pioneer Trails
  9. Early American Exploration Expeditions
  10. Great Plains, Midwest and Great Lakes
  11. Southern United States and Florida
  12. Hawaii
  13. Camping, Tramping and General Wilderness Travel
- Version 2 adds "Historic Routes" and "Periodicals and Government Publications" after them.
- A journey shows under every category its book is listed in, not just one. For example, Muir's Thousand-Mile Walk is under both John Muir and Southern United States and Florida.
- A category lists only journeys that are on the map. A category with none yet doesn't show, so v1 shows the eight categories the 9 journeys cover.
- Each journey keeps its category list in the data, so changing `Historic_trails.md` and rebuilding updates the app. Version 2 adds journeys without changing the app.

**Content rules (v1 and Version 2):**

- **Walkable today.** Only journeys with a "walk it today" route on today's public trails and roads are mapped.
- **Real journeys only.** They come from public-domain books, diaries and reports: no fiction, and nothing projected or moved to where the hiker is.
- **Public domain, checked and recorded.** Each source's public-domain status is checked and recorded with its edition and digitized copy (Project Gutenberg, Internet Archive, HathiTrust). In the US that means published before 1931. Later editions, introductions and notes can have their own copyright, so the text comes from the original edition.
- **Everything is sourced.** Every place and every passage carries its source: book, chapter, page and link. Passages are short quotations.
- **Written in their time.** Period writers often describe Native peoples, enslaved people and others in ways that are wrong or demeaning. Passages are chosen to avoid that language. A journey's page says when its source reflects its time. Ethnographic works by outsiders aren't used as journeys. This applies in v1 to Lewis and Clark's crossing of Nez Perce country: the page notes whose land it was, and that the Nez Perce fed and guided the expedition.
- **Removals and atrocities** (the Trail of Tears, the Long Walk, the Nez Perce flight, and others the sources touch on) are presented as memorials. They get no progress, badges or "completed", and they're written with the nations' own sources. Tragedies such as the Donner Party are handled with the same care.
- **Disputed or doubtful accounts** (Pattie, Beckwourth, Carver, Hennepin) are marked as such on the page and get lower confidence. Claims shown to be false aren't mapped.
- **Period methods aren't advice.** Cutting boughs for beds, building fires anywhere, hunting for the pot and ascents without today's gear are shown as history. A note points to Leave No Trace and to today's rules.

**Build the feature:**

- [x] **Route reconstruction (a data pipeline, like Session 10A's, in `tools/historic/`):**
  - The data format holds the fields in `Historic_trails.md` section 17, plus each journey's categories.
  - The known points come from the text (towns, summits, rivers, fords, camps, dates). Each is placed on the map with a note of how.
  - **Between known points, the most logical path.** First choice is a route documented elsewhere: a period map, or for the big overland trails the National Park Service's National Historic Trails maps (licence to be checked). Otherwise it follows the way people went then (old roads, river valleys, passes), not today's trails.
  - **Confidence.** Each segment gets one of the tiers from `Historic_trails.md`: verified, high confidence, reconstructed or approximate. Unlocated stops are listed but not drawn. The map shows the tiers as solid, dashed and dotted lines, with a legend and the reasoning for each.
  - The output is a historic file. In v1 it ships inside the app (see Publish above).
  - The National Park Service trail maps weren't needed for the 9 v1 journeys. Their licence is still to be checked before Version 2's overland trails.
- [x] **On the map:**
  - An open-book button on the Explore map (between First aid and Layers) opens the "Historical Hikes and Treks" collection, browsed by the categories above. Search finds a journey by title, author, book or place, and chips filter by travel method (only the methods the journeys use show).
  - Each journey has a page with its map, the story, the dates, the distance, how it was travelled, the confidence, its categories, the context and the source with its edition and public-domain status, plus a link to the book. The source is on the page itself, not a separate screen.
  - Not done: the climb (the historic line has no elevation yet), and Session 9C's historic topo maps underneath (the page's still map can't show the compare divider). Both move to Session 23G.
- [x] **Story stops:** dated passages at the places they describe ("Sept. 2, 1867: …"). They show as Next on the follow card and are announced as you reach them (Sessions 20A and 20B). They're in the download, so they work offline.
  - Built: on a "walk it today" route, each story stop is a named waypoint, so the follow card shows it as Next, offline. Not done: spoken announcements on reaching a stop (follow mode doesn't speak waypoints yet), which moves to Session 23G, and stops that aren't on today's route, which moves to Version 2.
- [x] **Walk it today:** the historic line is for looking at, because much of it now crosses private land, highways and reservoirs.
  - A separate "walk it today" route follows today's public trails and roads as closely as it can (Session 15's snapping).
  - Only that route can be followed with Start hike. It gets the readiness check, cues and warnings.
  - Where the two lines part ways, the page says why ("the 1832 crossing is now under Keystone Lake").
- [x] **Long journeys:** split into sections that can be picked on the page to show on the map (Muir's walk has four, from Kentucky to Florida; the Washburn expedition three; Lewis and Clark two).
  - Not done: progress across hikes ("212 of 1,000 miles of Muir's walk"). It moves to Session 23G with trail completion.

**How it was built:**

- `core/model/Historic.kt`: the journey, stop, segment, section and "walk it today" types, the categories in `Historic_trails.md` order and the confidence tiers.
- `core/data/historic/HistoricRepository.kt`: reads the file and makes the "walk it today" route. It routes each leg on the phone with Session 15's router, fetching the area's routing data first if there's a signal. A leg with no path is drawn straight, as in the route editor. The route is saved to the user's routes with each story stop as a named waypoint, which the follow card shows as Next. The app then opens the route's page, which has Start hike, the readiness check, cues and warnings.
- `feature/map`: a historic source with solid, dashed and dotted layers in `MapStyle`, and a `HistoricMap` still map.
- `feature/historic`: the collection and journey screens.

**Delivers:** real historic journeys, honestly reconstructed, that you can read on the map and walk where it's still possible.
**Done when:** all 9 journeys are listed under their categories. Muir's Thousand-Mile Walk shows from Louisville to Cedar Key with each segment's confidence and sources, its passages appear at their places, and a "walk it today" section can be followed in flight mode.

### Session 23C1: Start hike and readiness fixes

**Goal:** fix the bug the owner found on Dec 7, where Start hike seems to do nothing after Stop and save.

- [x] **Start hike always opens the Record screen.** After Stop and save, the saved hike's page opens on the Record tab. Start hike there switches to the Record tab, and the tab brings back the page that was on top, so the screen doesn't change while recording and following start in the background. Start hike should clear the tab back to the Record screen.
- [x] **No second hike by accident.** While a hike is recording, Start hike on any trail or route page reads "Hike in progress, open it" and opens the Record screen, instead of starting again.
- [x] **The readiness check never hangs.** "Checking what's on the phone…" can spin for a long time with weak signal. Until the trail list has been read, the check downloads it first and waits, even though a saved copy is on the phone. Each background forecast refresh after a hike restarts the check, so the download starts over. The fix:
  - Use the saved trail list straight away and refresh it in the background.
  - Give up after a few seconds with "Couldn't check everything" rather than spinning.
  - The same fix applies to Start hike's own check before it starts.

**How it was built (Dec 7):** `TrailMasterApp`'s Start hike pops the Record tab back to the Record screen after switching to it. `StartHike.hiking` follows the recorder, and the button shows "Hike in progress, open it" while a hike records. `TrailFiles.local()` reads the saved trail list with no network; `OfflineReadiness` uses it, fetches a missing list in the background (once at a time) and checks again when it arrives. Start hike waits at most 6 seconds for its check and then goes on; the readiness card says "Couldn't check everything just now" after 6 seconds. The owner's phone test found the main cause: a short recording with fewer than 2 GPS points has no line, so the check never ran and Start hike was greyed out. A page with no line now shows a note instead of Start hike and the readiness card. APK: `dist\session-23c1-debug.apk`. Checked on the owner's phone (Dec 7).

**Done when:** Stop and save, then Start hike on the saved hike's page, opens the Record screen recording; a second Start hike during a hike opens that hike; in flight mode with weak or no signal, the readiness card shows its answer within a few seconds.

### Session 23C2: Map-first hiking screen

**Goal:** more map while hiking. Today the stats cover more than half the screen during a recording or while following a route (owner, Dec 7).

- [x] **A stats sheet you drag up and down,** used on the Record screen and in follow mode. It snaps to three heights:
  - **Full:** everything shown now: all the stats, the elevation chart and the controls.
  - **Peek (the default):** a strip about a quarter of the screen high, with 3 or 4 chosen stats (such as time, distance, climb and pace) and Pause and Stop.
  - **Map only:** a thin bar with time and distance, and a handle to pull it back up.
- [x] It remembers the last height. Stop is never more than two taps away. In follow mode the next cue (turn, Next waypoint, off-route warning) stays on screen at every height.
- [x] **Choose your stats:** pick which stats Peek shows, from the ones the Record screen already has. The setting goes under Settings > Customize (Session 23C4).
- [x] TalkBack can move the sheet between heights with actions, not only by dragging.

**How it was built (Dec 7):** `core/model/HikeSheet.kt` has the three heights, the Peek stats (saved in order, at most 4, never none) and where a drag settles: a flick goes to the next height that way, a slow release to the nearest. Both are saved in the preferences. `HikeSheetLayout` puts the map above a sheet that follows the finger and springs to a height; the handle steps up a height on a tap, and TalkBack gets "Show Map only", "Show Peek" and "Show Full". At Full the content scrolls, so it's dragged by the handle. Map only shows time and distance (and "Paused") with a one-line cue, and a tap on it opens Peek. Peek shows the status, the cue with its arrow when off route, the chosen stats and Pause and Stop. Full has everything as before, plus "Choose the stats for Peek". APK: `dist\session-23c2-debug.apk`. Checked on the owner's phone (Dec 7).

**Done when:** during a recording the sheet drags between Full, Peek and Map only, and the map fills nearly the whole screen at Map only; following a route, the next cue shows at every height; the chosen Peek stats come back after a restart.

### Session 23C3: Explore side panels and the zoom slider

**Goal:** a less crowded Explore map, with room on the right for the one-thumb zoom slider (owner, Dec 7).

- [x] **Tools panel:** First aid, Historical Hikes, Layers and Flyover move from the right-hand column into a see-through vertical panel on the left, above "1 trail here".
  - Swipe the panel left and it slides almost off the screen, leaving a small tab with an arrow. Tap or drag the tab to bring it back.
  - Center on me stays as its own small button, always visible near the bottom, because it's used constantly.
- [x] **Places panel:** the quick filters for water, camping, shelters and the rest go on a second panel that hides the same way.
- [x] **"1 trail here"** slides away to a tab too.
- [x] Each panel's position is remembered.
- [x] TalkBack gets "Show tools" and "Hide tools" actions (and the same for the other panels).
- [x] **Android's Back gesture:** a swipe from the left edge is Back. The tabs sit a little in from the edge and are excluded from the Back gesture, so pulling a panel out doesn't leave the screen.
- [x] **One-thumb zoom slider** (requested Dec 2, moved from Session 25): a tab on the right edge of the map; slide it up or down to zoom in and out without pinching.
- [x] **The zoom slider slides away too** (owner, Dec 7): to the right edge, leaving a grip on its left, the same way as the left panels.

**How it was built (Dec 7):** `ExplorePanels.kt` has `SlideAwayPanel`: a panel on the left that slides to the left edge leaving a grip with an arrow. A tap on the grip, a drag of the grip or a flick of the panel slides it; it fades as it goes, and the grip is excluded from the Back gesture. The tools (First aid, Historical Hikes, Layers and Flyover) are a see-through column above the trail list button; the place chips under the search bar slide by their grip only, since they scroll sideways. Center on me stays bottom right. Which panels are hidden is saved in the preferences. `ZoomSlider` is on the right edge, halfway down: the thumb zooms in when pushed up and out when pushed down, faster the further it goes (up to 3 levels a second), and springs back when let go; + and - zoom a level a tap. `TrailMapController.zoomBy` zooms about the middle of the map, or about the hiker while following them. `SlideAwayPanel` also works from the right edge, for the slider. The grips and the slider have TalkBack labels and actions. APK: `dist\session-23c3-debug.apk`. Checked on the owner's phone (Dec 7).

**Done when:** each panel hides to a tab and comes back with a drag or a tap, and stays hidden after a restart; pulling a tab never triggers Back; the zoom slider zooms the map smoothly with one thumb; TalkBack can show and hide every panel.

### Session 23C4: Profile, Settings and a fuller theme

**Goal:** separate the Profile from Settings and give the app a fuller look of its own. HiiKER's screens are inspiration only (owner, Dec 7): use our own layout, icons, wording and colours.

- [x] **The Profile page is the hiker's own** (kept the name "Profile", Dec 7):
  - The hiker's photo, name and home area.
  - Stats for this year and all time: distance, climb, hikes and hours.
  - Shortcuts to your hikes and routes, Historical Hikes and trip plans. Saved trails and collections (Session 23D) and Your map (Session 23G) join them when they're built.
- [x] **Settings, behind a gear icon on the Profile,** in groups:
  - **Customize:** units, light, dark or system theme, high contrast, the stats on the hiking screen (Session 23C2), coordinates and north. The map style is the one last picked on the map, and voice cues are under Navigation and alerts.
  - **Your body:** age, sex, height, weight and max heart rate.
  - **Maps and storage:** downloads (the Offline tab, with the space used) and bringing back the Explore map's hidden panels. Wi-Fi only is chosen per download.
  - **Navigation and alerts.**
  - **Account:** sign-in, connected apps (remove the debug Test Service here) and delete account.
  - **Privacy.**
  - **Help:** coming from another app, and first aid. Feedback waits for a support address (Session 27).
  - **About:** the version, where the map credits are, and the copyright. The privacy policy is linked here once it's published (Session 27).
- [x] **The theme** (done, with one part moved):
  - [x] Dark mode: already there (system, light or dark), now under Customize.
  - [x] One style for cards and section headers across the app: the Profile and Settings use it (icon, title, a line about it). **Moved to Session 25:** the other screens.
  - [x] An icon on each settings row.
  - [x] Ridgeline's own earthy palette: kept.
- [x] **Your location sheet:** tap your location dot to see your coordinates in several formats (latitude and longitude, degrees-minutes-seconds, UTM and MGRS) and your elevation, with Copy and Share.
- [x] **Quick actions:** press and hold the map for a menu with Plan a hike from here, Report a hazard (Session 23) and Coordinates of this spot. Route here and Save a place move to Session 23D: the route editor can't take a destination yet and there's no store for places.
- [x] **Test Service removed** from Connected apps (owner, Dec 6).

**How it was built (Dec 7):** `ProfileScreen` is the account header, two `TotalsCard`s (this year in the hiker's time zone, and all time, from `core/model/HikeTotals.kt`) and shortcut rows. `SettingsScreen` lists `SettingsGroup`s; each opens its own page (`SettingsRoute(group)`), reusing the old Profile sections. `LinkRow` is the new list row. The Peek stats are chosen in Customize too, through the same preference as the hiking screen. `LocationSheet` shows the four formats with Copy, the GPS elevation for your own position, and Share (the coordinates in your format and a map link); it opens from a tap on your dot or the long-press menu. `TestServiceProvider` and its strings are gone; the debug-only filter is still tested with a fake. The Map data page now credits each source once (Winter shares the Outdoors credit, Snow cover shares NASA GIBS with True colour). APK: `dist\session-23c4-debug.apk`. Checked on the owner's phone (Dec 7).

**Done when:** the Profile shows the hiker's stats and saved things, and every setting is under Settings and nowhere else; dark mode covers every screen; tapping your location dot shows your coordinates in all four formats and copies them; Test Service is gone.

## Phase 6: Wear OS, polish and release: done so far

### Session 23D: Your hikes and saved things

**Goal:** everything you've done and saved, easy to find (split from Session 23, Dec 6).

- [x] Recordings history: list, stats, map, export (GPX, FIT, TCX, KML, CSV), turn a recording into a route. *(The list, stats, map and exports were already there from Sessions 14 and 19A. New: "Save as a route" on a recording's page keeps its track, exactly as walked, as a route that opens in the editor.)*
- [x] **Search all your things** (idea, Dec 2): one search across saved routes, saved trails and lists, imported GPX files, places and recordings. *(One box on the Plan tab searches route, hike, place and saved-trail names, place notes, trail descriptions and collection names, offline. Every word must start a word ("elb" finds Elbert), accents and case don't matter, and names that start with the search come first. Imported files are found as the routes, hikes and places they became.)*
- [x] **Saved trails screen** (added Dec 2): Wishlist and Done (saved since 12A) listed on the Profile tab, with sorting and a map of them. *(A Trails tab on the Plan tab, next to Routes, Recordings and Places, with All, Wishlist and Done, sorting, and a map of them. The Profile tab links to it ("Saved trails"), so the lists live in one place with everything else.)*
- [x] **Collections** (owner, Dec 6): put routes, trails, recordings and places in named collections ("Colorado 2027", "AT thru-hike prep", "Oklahoma trails", "Weekend trips"). One item can be in several collections. Each collection has a list, a map of everything in it, its totals, and download-for-offline. Collections are searchable and exportable (a zip of GPX files). Power users collect hundreds of routes, so lists need sorting, filters and select-many. *(A Collections tab on the Plan tab, and a Profile shortcut. "Add to a collection" on route, hike and trail pages; press and hold rows on the Plan tab to pick several. A collection's page has the map, totals (things, distance, climb, and how many of each kind), Download for offline (one line's corridor, or the box around everything), Export (a zip with one GPX file each), sort, filter by kind, and press-and-hold to remove several. Rename and delete are in its menu; deleting a collection keeps what was in it. A trail in a collection is kept on the phone like a saved one, and follows the trail it's merged into.)*

- [x] **Route here and Save a place** (moved from Session 23C4): two more actions in the map's press-and-hold menu. Route here opens the route editor from your position to the spot; Save a place keeps the spot, with a name, among your saved things. *(Route here starts at your position when the map has one, else at the spot. Save a place takes a name and an optional note; the location sheet (tap your dot) has "Save this place" too. Places open their location sheet from the Plan tab.)*

**How it was built (Dec 8):** `core/model/Library.kt` holds `ItemKind`, `ItemRef`, `ItemCollection`, `LibraryEntry`, `LibrarySort`, `LibrarySearch` and `LibraryTotals` (tested in `LibraryTest`). The database goes to version 19 (an auto-migration adds `collections` and `collection_items`, tested in `MigrationTest`); `CollectionDao` also reads saved trails with their lists. Trail-file updates keep trails that are in a collection and move them to their merged trail, like saved ones (`DaoTest`). `CollectionsRepository` makes one list of everything kept, a collection's entries, its map lines and its files; `Exports.writeZip` writes the zip. Deleting a route, hike or place takes it out of every collection. `LibraryActions.kt` in feature/map has the collection picker and the Save a place dialog, used by the Plan tab, the route and hike pages, trail pages and Explore. `RouteEditorRoute` takes a start and an end for Route here. APK: `dist\session-23d-debug.apk`. Checked on the owner's phone (Dec 8).

**Done when:** a recording exports as GPX and becomes a route; a saved trail is found by one search; a collection of routes shows on one map and downloads for offline.

### Session 23E: Backup and sync

**Goal:** a backup you control, and your things on every phone you sign in to (split from Session 23, Dec 6).

- [x] Accounts and sync for routes, recordings and lists *(Settings → Backup and sync → "Keep my things on my account", off until turned on, needs sign-in. Routes, finished hikes, places, Wishlist and Done trails and collections go to the account and come down on every phone signed in to it: shortly after each change, when the app opens, and every 6 hours, with a connection. A change made on this phone since the last sync wins over the account's copy; a deletion reaches the other phones. Sync now, and "Delete my synced things from my account", which deletes the account's copies and turns sync off. Signing in to a different account starts afresh.)*
- [x] Optional backup to a folder the user picks with Android's file picker, with scheduled automatic backups. Google Drive, Dropbox, OneDrive, Nextcloud or any app that offers an Android document provider works this way, with no separate integration. Off by default; the app never needs it. *(Choose a folder, then Back up now, or Daily or Weekly (off by default; the 5 newest automatic backups are kept). "Save a backup file" saves one anywhere, without a folder. A failed automatic backup says why on the same page.)*
- [x] **Backup contents:** list what a backup includes, and define what happens when it's restored twice or into an account that already has data *(One zip: every route with its days and waypoints, every finished hike with its track, markers, heart rate, steps and calories, places, Wishlist and Done trails, and collections. Not settings, offline maps, trail files, added maps, body stats or sign-ins. Restore shows what's in the file first, then adds only what's missing and never deletes or changes what's there; saved trails and collections already here get what the backup adds to them. Restoring the same file twice adds nothing. The same rules hold when sync brings an account's things to a phone that already has its own: they're merged, not replaced.)*
- [x] **Account and data deletion** (Google Play requirement): delete the account and its data from inside the app (done in Session 22) and from a web page, with what's kept (if anything) and for how long stated in the privacy policy *(The page is `share.ridgelinegps.com/delete-account`: an email code, then Delete. The privacy policy now covers backups (they never reach us; automatic ones keep 5 files) and sync (kept until deleted; deletion markers hold no contents). The Supabase plan's own database-backup retention is marked for the owner to fill in.)*

**How it was built (Dec 8):** one model of "a kept thing" serves both backup and sync. `KeptItems` (core/data/backup) turns each route, hike, place, saved trail and collection into JSON with a lasting ID (the new `sync_ids` table, database version 20; tested in `MigrationTest`) and applies one back with the rules above. A hike's track is packed column by column and gzipped. `KeptItemsTest` checks a whole restore, restoring twice, a local change beating the account's copy, a deletion not coming back, and the track packing. `Backups` writes the zip (`items.jsonl` and `manifest.json`) through the Storage Access Framework, with `BackupWorker` for the schedule. `CloudSync` (core/integration/sync) pulls changes since the last one it saw, then pushes what changed here, to the `sync_items` table (`supabase/migrations/20261208000100_sync_items.sql`: own rows only, the database stamps the time). The deletion page is a route in the share Worker (`src/deletion.js`, tested), and `delete-account` now answers browsers (CORS). APK: `dist\session-23e-debug.apk`. **Owner, before checking:** `npx supabase db push --remote`, `npx supabase functions deploy delete-account --no-verify-jwt --use-api`, and deploy the share Worker (see `supabase/README.md`). Checked on the owner's phones (Dec 8).

**Done when:** a backup to Google Drive restores on a fresh install; a route saved on one phone appears on another.

### Session 23F: Water reports, permits, links and park alerts

**Goal:** smaller community and official extras (split from Session 23, Dec 6).

- [x] **Community water reports** (added Dec 2): "flowing", "low" or "dry", with the date, on water sources and springs, shown in the POI sheet, "Along this trail" and on long-distance stages; reports age out (can reuse Session 23's votes and moderation) *(A water source's place sheet shows the latest report and the others from the last 30 days, with "Report water here" (flowing, low or dry, when it was seen, an optional note). "Along this trail" shows a badge on water with a report, and a long-distance stage lists its water reports. Reports older than 30 days drop out of the app and are deleted from the server after 60. Three flags hide one, as with hazards; a report can be taken down by the hiker who sent it. Reports made without signal wait on the phone and go up later.)*
  - [x] **From a field marker** (owner, Dec 6): after a hike, a recording's Water dry markers (Session 18B) near a mapped water source offer "Share as a water report?". The report keeps the marker's original time, not the time it was shared, and goes up only when the hiker says yes. Markers stay private otherwise. Old markers past the report's age-out aren't offered. *(On the hike's page, for Water dry markers within 150 m of a mapped spring or tap; each is offered once, and "No" is remembered.)*
- [x] **Trail conditions summary** (owner, Dec 6): one card on trail and route pages that sums up what the app already knows. For example: "Reported in the last 7 days: 2 trees down, a crossing running high. Patchy snow above 8,500 ft. No closures reported in the app." It draws on hazards (Session 23), water reports, snow (21B), fires and smoke (21B, 21D), weather alerts (21A) and NPS alerts. Each line names its source and date and links to the details. The card says "none reported", never "none", because missing reports don't mean the trail is clear. *(On trail pages and route pages: closures, other hazards from the last 7 days, water reports along the line, the snow line or "no snow seen" with the satellite date, fires nearby, weather alerts and, in national parks, the NPS's warnings. Each line names its source and date; a tap opens the hazard, the conditions, the weather or the park's page.)*
- [x] **Permit links** (added Dec 2) (12B deferred permit data): a "Check permits on Recreation.gov" link on trails on federal land, until a proper permit source is found *(In a trail page's About, for trails managed by the NPS, Forest Service, BLM or Fish and Wildlife Service: a Recreation.gov search for the trail's name.)*
- [x] **Shareable trail and route links** (added Dec 2): a link that opens the trail or route in the app (Android App Links), or a simple web page with the map and stats for people without it *(Share on a trail page, "Share link" on a route page. The name, distance, climb and a simplified line ride after the link's "#", so the server never sees them. In the app a trail link opens the trail, or a preview with "Save as a route" when the trail isn't on the phone; a route link shows the preview. Without the app the link opens a page on share.ridgelinegps.com with the map and stats.)*
- [x] **NPS closure alerts** (moved from Session 23, Dec 6): park alerts (closures, danger, caution) on trail pages in national parks. The NPS API needs a free key (developer.nps.gov) and limits each key to 1,000 requests an hour, so fetch through our server (a cached Supabase Edge Function or Cloudflare Worker), not from each phone with one shared key. *(The share Worker finds the park for a point from the NPS's park list and boundaries, then asks for its alerts, keeping each answer an hour; the phone keeps them an hour too. The phone sends only the point, rounded to about 100 m.)*
- [x] **Hazard notices** (owner, Dec 6; builds on Session 23): a notification when a hazard is reported on a trail on your Wishlist ("Washout reported on Two Rivers Trail"), and while following a route or trail, when one is reported along it ahead of you. Checked in the background now and then with signal (WorkManager) and while following; one notice per hazard; on/off in settings. Today hazards only appear when someone looks at that spot or opens the trail. *(Checked every 4 hours with signal for Wishlist trails, and every 10 minutes while following a line; never for the hiker's own reports. Tapping a Wishlist notice opens the trail. On by default; Settings → Navigation and alerts → Hazard notices, which asks for notification permission.)*
- [x] **Name this trail**: done in Session 22C (Dec 6), with "Suggest a name change" for named trails
**How it was built (Dec 8):** `core/model/WaterReports.kt` has the statuses, what counts as current (30 days), the latest report per source and which markers to offer; `TrailExtras.kt` has park alerts, `Permits`, `ShareLinks` (the link format, tested both ways) and `ConditionsSummary`, which turns what's known into the card's lines (`TrailExtrasTest`). The database goes to version 21 (an auto-migration adds `water_reports` and `water_marker_offers`, tested in `MigrationTest`). `WaterReportRepository` reads an area through `water_reports_in_area` and sends reports through `WaterUploadWorker` (`supabase/migrations/20261208000200_water_reports.sql`: public without who sent them, 30 a day, 3 flags hide one, a daily purge). `HazardNotices` and `HazardNoticeWorker` post the notices (tested with a fake server in `WaterAndNoticesTest`). `ParkAlertsRepository` asks the share Worker's `/api/nps/alerts` (`src/nps.js`), which also serves `/t/<id>` and `/r` (`src/line.js`, `public/static/line.js`) and `/.well-known/assetlinks.json` (tested in `extras.test.js`). APK: `dist\session-23f-debug.apk`. **Owner, before checking:** `npx supabase db push --remote`, `npx supabase functions deploy delete-account --no-verify-jwt --use-api`, then in `tools/share-worker` `npx wrangler secret put NPS_API_KEY` (a free key from developer.nps.gov) and `npx wrangler deploy` (see `supabase/README.md`). Before release, add the Play app signing SHA-256 to `APP_LINKS` in `wrangler.toml`. Checked on the owner's phone (Dec 8).

**Done when:** a water report shows on a spring for others, and a Water dry marker becomes one after the hike; the conditions summary lists a hazard and the snow line on a trail page; a shared trail link opens the trail in the app; a hazard reported on a Wishlist trail brings a notice on another phone.

### Session 23G: Your hiking story

**Goal:** relive your hikes and see where you've been, all on the phone and private (owner ideas, Dec 6).

- [x] **Photo journal:** take a photo while recording (from the Record tab, or any photo taken during the hike with location in it), and it appears on the track at the spot where it was taken. Photos stay in the app's private storage or the gallery, and nothing is uploaded. Later, export the GPX with geotagged photos (a zip). When shared, a photo's location is removed unless the hiker chooses to keep it. *(A camera button on the Record tab while recording, and "Add photos" on a hike's page through Android's photo picker. A picked photo goes where its own location says, else where the track was at the time it was taken (the picker usually removes locations but keeps the time), else on the hike without a spot. Photos show as teal pins on the hike's map and in a strip; tap one to share or delete it. "Export with photos" makes a zip of the GPX (each photo a waypoint with a link to its file) and the photos, with a "Keep photo locations" tick, off by default. Photos live in the app's own storage, go when their hike is deleted, and aren't in backups or sync.)*
- [x] **Hike timeline:** after a hike, a story built automatically from what the app already has: "Started 7:12 AM · Reached the first creek 8:01 · Summit 10:22 (photo) · Snow patch · Back 2:14". It draws on the track, markers, photos, passes over named places (peaks, water, junctions, from Session 13's POIs), the weather recorded at the time and the elevation profile. Tap a moment to see it on the map. It can be shared as a trip report: an image or a simple page with the map, stats, photos and timeline. *(On a hike's page: start, the forecast the phone had for the start (kept when the hike finishes; nothing is fetched later), named peaks, water, viewpoints, shelters and the like passed within 40 m (100 m for a peak), the summit or high point, markers, photos, gaps in the track with their length, and the finish. Tap a moment to show it on the map. "Share trip report" makes an image with the track's shape (no map tiles, so it works offline), the stats, up to three photos and the timeline. Not done: junctions (they have no names in the data), and the web page version, which needs a server and moves to Version 2.)*
- [x] **Your map (personal heatmap):** every recording drawn on the map as a heatmap, along with trails completed and roads walked, plus lifetime totals. It's built on the phone from the user's own recordings, works offline, and never leaves the phone unless the user backs it up (23E). *(Profile → Your map: every finished hike as a heatmap that turns into lines as you zoom in, with lifetime hikes, distance, climb and time, trails done by state, and the Done list with the hike that finished each. Tap a trail on the map to open it. Built from what's on the phone, so it works in flight mode. Not done: "roads walked", since roads aren't matched yet.)*
- [x] **Where haven't I been?** The opposite view: nearby trails you've never hiked, highlighted on the map and listed by distance from you. Use it to find something new close to home. *(The "Haven't been" tab of Your map: trails within 40 km you've walked less than 10% of, on the map and listed nearest first, from the trails on the phone.)*
- [x] **Trail completion:** a trail counts as done when your recordings cover most of it (matched to the trail's line, such as 90% within 30 m). Progress shows on long-distance routes ("23% of the Colorado Trail", "15 of 29 PCT sections") and by area ("87 Boulder-area trails"). Done trails join the Done list (12A) with the hike that did it. Hikes from imported files (Session 14) count too. *(Points every 25 m along each trail and its branches; a hike within 30 m of 90% of them, over one or more hikes, makes the trail done. Each finished hike is counted once, when it finishes, and older and imported hikes when the app next starts. A trail page shows "You've hiked 62% of this trail", or done with a link to the hike. Long-distance route pages show "You've walked 23% of the Colorado Trail" and "15 of 29 sections done". By area is by state (trail region), on Your map. Deleting a counted hike, or a trail update, starts the count over.)*

- [x] **Historical Hikes follow-ups (moved from Session 23C, owner, Dec 7):**
  - **Spoken story stops:** when following a "walk it today" route, reaching a story stop speaks its date and name, and the passage if the hiker turns that on ("September 2, 1867. Cumberland Mountains."). Follow mode shows named waypoints as Next but doesn't speak them yet, so this adds waypoint announcements to Session 20B's spoken cues for every route, not just historic ones. *(Reaching a named waypoint within 30 m says "Reached (name)", or the stop's date and name on a historic walk, once each. Settings → Navigation and alerts: "Announce waypoints" (on) and "Read story passages" (off).)*
  - **Climb on journey pages:** the historic line's climb and descent and an elevation profile, from the same elevation data trail pages use (Session 16). If the elevation data can't cover a long journey well, show the climb for the "walk it today" route instead. *(A Climb section with the profile; touching it marks the spot on the map. A journey too long to sample every 100 m shows the shape with a note instead of a climb total. Needs signal or the area's elevation downloaded, with Try again.)*
  - **Old topo maps underneath:** Session 9C's historic USGS topo maps under the journey's line, so you see the land as it was mapped then, with the map's year. The journey map needs to become a live map (pan, zoom and the compare divider) for this. *("Open the map" on a journey's page: a full-screen map to pan and zoom, with an "Old topo maps" chip that brings in the compare divider and the sheet's name and year.)*
  - **Progress across hikes:** a journey's progress adds up from the hiker's recordings, using the same matching as trail completion above ("212 of 1,000 miles of Muir's walk", "2 of 4 sections"). It shows on the journey's page and in the collection. *(On the journey's page, "Your progress": distance walked of the whole and sections done. A hike counts from 50 m of a verified line up to 1 km of an approximate one. Not done: progress in the collection list, which would mean working it out for every journey at once.)*

**Delivers:** a private record of your hiking life.
**How it was built (Dec 8):** `core/model/HikeStory.kt` has photo placing, the timeline, `CoverageIndex` (track points filled in every 10 m, in a grid), `Coverage` (trail samples, packed as bits), `LineProgresses` (long lines, with the historic radius by confidence) and `NotYetHiked`, tested in `HikeStoryTest`; `Following.kt` and `TurnCues.kt` add the waypoint announcement. The database goes to version 22 (an auto-migration adds `hike_photos`, `hike_weather`, `trail_progress` and `progress_counted`, tested in `MigrationTest`), read through `StoryDao`. `core/data/story/HikePhotos.kt` keeps photos under `files/photos/<hike>/` and strips GPS tags from shared copies; `TrailProgress.kt` has `TrailProgressRepository` (counted by `TrailProgressWorker` after each hike and at start) and `HikeStoryRecorder`, which keeps the start forecast. Screens: `HikeStory.kt` (planner), `YourMap.kt` and `HistoricJourneyMap` (map), the progress lines in `TrailScreen` and `LongDistanceScreen`, and the climb, progress and live map in `HistoricScreens.kt`. Nothing new leaves the phone; the privacy policy and data safety notes say so. APK: `dist\session-23g-debug.apk`.

**Done when:** a hike with photos shows them on the track and as a timeline; the heatmap and "haven't been" views work in flight mode; walking part of a long-distance route raises its completion; following a historic walk speaks each story stop, and walking a section of Muir's walk adds to its progress.

### Session 23H: Smarter planning and getting back

**Goal:** choose between routes and pick a good day, and get back the way you came (owner ideas, Dec 6). Compare routes and the Good today list are Pro; retracing your track is Free (owner, Dec 9). The trail page's own Good today is Free, and Free members compare 2 routes and see the 3 best trails today (owner, Dec 12).

- [x] **Retrace today's recording:** next to Back to start (Session 20A), "Follow my track back" follows the breadcrumb in reverse with the same off-route alerts and cues. This helps after an unplanned hike or a detour. Gaps in the recording (paused, or no GPS) show as dashed lines with "Track gap: 0.3 mi" so the hiker knows where the breadcrumb ends. *(Back to start's button is now "Follow my track back". The track is reversed, and a pause or lost GPS of 30 m or more becomes a gap: drawn dashed on the map, with "Track gap ahead: 0.3 mi" within 400 m and "In a track gap" inside it, where off-route alerts stay quiet.)*
- [x] **Compare routes:** pick 2 to 4 routes or trails and see them side by side, with distance, climb and descent, steepest grade, time estimate, scrambles and difficulty, water sources and camps along the way, current hazards and conditions (23F's summary), and how much is downloaded. Show elevation profiles on one chart, with the best value in each row marked. Backpackers do this constantly. *(On the Plan tab, select 2 to 4 routes or trails and tap Compare: one chart with every elevation profile, a table of distance, climb, descent, steepest grade, time (an out-and-back trail counts both ways), scrambles, difficulty, water and camps within 300 m, conditions to check and how much is downloaded, with ★ on the best value in each row, and each route's conditions summary. Tap a name to open it.)*
- [x] **Good today:** for saved and nearby trails, a short "Looks good today" or "Check first" with its reasons ("snow-free, no closures reported, dry and 62°F, air quality good"). It's built from snow, fires, smoke, weather, alerts and hazards, plus the hiker's chosen difficulty, and works offline from the last refresh with its age shown. This is a summary of the data with reasons, never a safety guarantee. The wording and a short note say so, in line with the release disclaimer (Session 27). *(Plan → Trails → "Good today?": your Wishlist and Done trails and up to 10 nearby, each with Looks good today, Check first or Not enough data and its top reasons, from the last refresh offline and then refreshed. Each trail page has the same card under Conditions. Snow counts only when it reaches the trail's highest point, and a "hardest I'll do" choice flags harder trails. Thresholds: rain 60% (30% a note), 32°C heat, feels like −12°C, wind 50 km/h. The note says it's a summary of the data, not a safety check.)*

**Delivers:** route comparison, daily trail suggestions and retracing your own track.
**How it was built (Dec 9):** `core/model` has `Retrace.kt` (reversing, gaps and notes), `GoodToday.kt` (the verdict and reasons) and `RouteComparison.kt` (best in each row), tested in `PlanningAndReturnTest`. `RouteFollower` loads the reversed track with its gaps; `FollowPanel` and `RecordingMap` show them (a dashed follow layer in `MapStyle`). `GoodTodayUi.kt` (map) has `TodayChecks`, which reuses 23F's conditions summary, the hazards and weather caches and the elevation profile; `GoodTodayScreen.kt` (trails) and `CompareScreen.kt` (planner) are the screens. **Pro check:** `AccountEntitlements` (integration) replaces the old always-Free check, reading Pro from the account (`pro_until` on the server, cached on the phone), so the owner's Pro account unlocks everything. Retracing a recording with a real gap (a pause) checked on the emulator Dec 9: "Track gap in 344 ft: 143 ft with no recorded track". APK: `dist\session-23h-debug.apk`.
**Done when:** three routes compare in one table; a trail with fresh snow shows "Check first" with the reason; a recording with a gap retraces back to the start with the gap shown.

### Session 24: Wear OS companion

**Goal:** navigate from the wrist when the phone is in your pack.

**Owner (Dec 10):** version 1 of the watch app works only alongside the phone: the phone does the GPS and the recording, and the watch is its display and remote. No recording on the watch alone. The owner tests on a Galaxy Watch9. Next after W6. Proposed split: first the core (start, pause and stop, live stats, the watch's heart rate, off-route and junction buzzes, drop marker, return to start), then the offline map on the watch, the tile and the watch face complication.

- [x] `:wear` module: start/pause/stop recording, live stats, off-route vibration *(The watch face tile comes with the second part.)*
- [x] Watch screens: distance, elevation, heart rate, coordinates, compass bearing, distance to the next waypoint, trail-deviation alerts, return to start
- [x] Heart rate from the watch through Wear OS Health Services (Samsung Galaxy Watch, Google Pixel Watch) while recording
- [x] **Moved to Session 24C (Dec 11):** small offline map on the watch for the active route
- [x] **Moved to Session 24C (Dec 11):** watch face complication and tile
- [x] Junction cue vibration (Session 20B) with the turn direction on screen, and a "drop marker" button for quick field markers (Session 18)

**Delivers:** a Wear OS app paired with the phone app.
**How the first part was built (Dec 11):** the offline map on the watch, the tile and the complication are Session 24C. **Shared:** `:core:watch` has the messages (JSON, each side reading the other's older or newer ones) and `WatchPacer`, which sends numbers every 2 seconds while the watch shows them, every 30 when dimmed, and only starts, stops and alerts when nobody's looking. **Phone:** `core/integration/watch`: `WatchLink`, `WatchMessageService` and `WatchStartActivity`. Android gives GPS only to a recording begun with one of the app's screens on show, so Start on the watch opens a short "Hike started" screen on the phone, over the lock screen, using a one-time token so no web page or other app can start a recording; if that screen can't open, a notification does the same. Pause, resume and finish go to the recording already running (`Recorder.remotely`). The watch's heart rate goes on the track's points; a Bluetooth strap wins while it's sending. **Watch:** `:wear`, Wear OS 3 and up, with four pages (controls; distance, time, climb and heart rate; what's followed, with an arrow that turns with the watch; compass, elevation and coordinates), a dimmed screen, and `HikeService` for heart rate with the screen off. Heart rate uses Health Services' hiking exercise, or a plain measurement if another app's workout is running, so it doesn't end that one. Messages go only to a watch or phone connected directly, so heart rate and position aren't relayed through Google's servers. Wear OS drops an app's own buzz marked as a notification's, so they're sent as alarms; on Do Not Disturb only off route buzzes. **Play:** the watch app has the phone app's ID and signature, and version codes 1,000,000 higher. Upload its AAB to the same listing under the Wear OS form factor. CI builds both. **Tested:** `WatchMessagesTest`, `WatchStatesTest`, and a phone and a watch emulator joined by `tools/watch/bridge.py`: started from the watch with the phone asleep, heart rate on 92 of 95 points, marker, pause, back to start, finish, and the off-route buzz with the phone asleep and, separately, with the watch app closed. The bridge stands in for Google's own message delivery, so that and the real sensor need the owner's phone and Galaxy Watch9. **On the owner's Galaxy Watch9 (Dec 11):** started from the watch, heart rate good, distance and GPS working outside; the updated privacy policy is on the website. Still to try: a turn cue at a real junction. APKs: `dist\session-24-phone-debug.apk` and `dist\session-24-watch-debug.apk`.
**Done when:** you can start a hike from a Galaxy Watch, see its heart rate on the phone, and get an off-route buzz on the watch with the phone screen off.

### Session 24C: Watch map, tile and complication

**Goal:** the route on the wrist, and the numbers without opening the app. (Split from Session 24, Dec 11.)

- [x] Small offline map on the watch for the active route (pushed from the phone over the Data Layer)
- [x] A tile: the hike's numbers and a Start button
- [x] Watch face complication: distance remaining or time to next waypoint

**Done when:** on the Galaxy Watch9, the active route shows on the watch's map with the phone in airplane mode, and the complication updates during a hike.

**How it was built (Dec 11):**

- **The map** (a page after Follow): the followed line in amber over the track walked in green, the places on the way with up to four names, your position with a point the way the watch faces, and "N" at the top. North up; tap to turn it the way you face. Zoom from 100 m to 10 km to the edge with the bezel or the − and + buttons. There are no map tiles on the watch: a picture of the map would need the phone to draw tiles in the background, and the lines are what you navigate by.
  - **From the phone:** each state now carries the position and a map key. When the key changes, the watch asks for the map (`/ridgeline/map`), as a message straight to the phone like the rest, not a synced Data Layer item, which Google could relay through its servers. `WatchMaps` (in `:core:watch`) sends a line of up to 50 km whole and a longer one (the PCT) as a 40 km stretch round the hiker that moves on in 10 km steps; the track as its last 30 km, fetched again every 500 m walked; both simplified to fit under 90 KB. In between, the watch adds the positions it hears.
  - The watch keeps the map in memory while the hike runs, so it stays on screen if the phone drops out, and drops it when the hike ends.
- **The tile:** during a hike, Recording or Paused, the distance left on the route (or walked), the moving time and heart rate, and Open; otherwise "Start a hike from your wrist" and Start hike, which opens the app and starts the hike as Session 24's Start does.
- **The complication** (short text, long text and a ring): what's left of the route, or what's been walked; long text adds the next place, how far and, at the pace walked, how long; the ring is how far along the route. With no hike, the hiker icon, and a tap opens the app.
- **Keeping them current:** they're asked to update when the phone sends something new (at most every 30 seconds, at once when the hike starts, pauses or ends) and fall back to every 5 minutes. With a tile or complication in use and the app closed, the watch asks the phone for its slow feed (every 30 seconds); otherwise the phone sends only starts and stops, as before.
- **Tested:** `WatchMapsTest` (7: windows, cuts, the PCT in one message, places near the hiker) and `WatchStatesTest`; on the emulators: the map with the track, then Back to start drawn over it; zoom; the tile during a hike, Open, and Start hike from the tile with the phone asleep (started recording with GPS); the complication on the watch face during a route, a hike with no route and after finishing. Found and fixed: Start from the tile did nothing when the app was already open in the background; the complication's ring went blank with no hike. Privacy policy and data safety notes updated.
- **For the owner, on the Galaxy Watch9:** follow a route, look at the map with the phone in airplane mode (Bluetooth on), add the tile and the complication, and check the complication changes during the hike. APKs: `dist\session-24c-phone-debug.apk` and `dist\session-24c-watch-debug.apk`.

### Session 24B: Horizons

**Goal:** name the peaks you can see. (Idea, Dec 2; a Pro candidate.)

- [x] A camera view with peak names and elevations drawn where the peaks are: peaks from Session 13's POIs, and which ones are visible worked out from elevation (Terrain Tiles, as in Sessions 7 and 12) by line of sight, so hidden peaks aren't labelled
- [x] Aiming from GPS, the compass and the gyroscope (Android's rotation sensors); a horizon line the user drags, rotates and zooms to calibrate, kept for next time, with a reset
- [x] A compass strip along the bottom (N, NE, ...); works in portrait and landscape
- [x] Tap a label to switch every label between elevation and distance
- [x] Take a photo with the labels, adjust it, then save it to the gallery or share it
- [x] Works offline where the peaks and elevation are downloaded (unlike most such apps, which need a connection)
- [x] Checks the phone has a camera, compass, gyroscope and GPS, and explains what's missing; asks for camera and location permission when first opened

**How it was built (Dec 12):**

- **Where:** Explore's tools (a mountains-in-a-frame button under Historical Hikes and Treks) and the compass page's top bar open Horizons, full screen. **Pro** (owner, Dec 12): Free members see what it does and nothing is asked for.
- **The view:** the back camera (CameraX 1.7) filling the screen; peak names in up to five rows near the top with a line down to each peak (dashed for "?"), the skyline worked out from elevation as a white line, and a compass strip along the bottom (N, NE, … and every 15°). Tap a name to switch every name between height and distance (kept for next time).
- **The geometry (`Horizons`, core:model):** peaks are the PEAK POIs within 60 km (Session 13, OSM `ele` or the elevation there, the higher); line of sight is checked along each peak's bearing every 20 m near by, spreading to 1/150th of the distance, with the earth's curve and refraction (k = 0.13), eyes 1.7 m above the ground, a 12 m margin for the tiles' smoothing and the last 250 m before the summit skipped. A peak is visible, hidden (left out) or unchecked (part of the way has no elevation on the phone). The skyline is the highest angle every half degree. Where something lands on screen comes from the camera's pose (heading, pitch, roll) and focal length.
- **Elevation (`HorizonTerrain`):** the Terrain Tiles the slope shading reads, through the map's client so downloaded tiles answer offline: zoom 12 within 5 km and zoom 10 (about 120 m) out to 60 km, about 30 tiles, read between pixels. Worked out again after 250 m.
- **Offline:** an area download that includes elevation now also takes zoom 10 elevation 60 km round it (`HORIZON_ELEVATION_SOURCE_ID`, about 25 tiles and 2–3 MB for a hike-sized area; left out for corridors that would need more than 150 tiles), so peaks on the skyline can be checked with no signal. Where some elevation is missing, those peaks are "?" and a note says so; with none at all, at most six "?" names show.
- **Aiming:** Android's rotation-vector sensor (gyroscope, accelerometer and compass together), smoothed, with the World Magnetic Model's declination for true north; the screen's top follows portrait or landscape. The focal length comes from the camera's lens and sensor size (66° across the long side if the phone doesn't say). Drag the skyline to correct the heading and tilt, turn it for roll and pinch for zoom; the correction is kept on this phone (not synced: sensor error belongs to the phone), with "Reset aiming".
- **Photos:** the shutter takes the picture cropped to what's on screen (CameraX viewport), at most 2,400 pixels; the names can be lined up on it again before Save (Pictures/Ridgeline GPS, through MediaStore; Android 9 and older ask for storage) or Share, both with the names, the strip and "Peaks © OpenStreetMap contributors".
- **Checks:** phones without a camera or a compass get an explanation instead; no gyroscope or no GPS get a note. The camera and location are asked for on first open, with a way to the app's settings if refused. Camera is a new permission (not required to install); privacy policy (effective Dec 12) and data safety notes updated.
- **Tested:** `HorizonsTest` (14: a ridge hides a peak, a low one doesn't, missing elevation is unchecked, the curve, the skyline, projection with pitch and roll, the pose from the sensor's vectors, corrections, label rows), `HorizonTerrainTest` (3) and `OfflinePlannerTest` (the ring, no tile twice). On the emulator at Trail Ridge Road with Colorado downloaded: 59 peaks found; facing north, Hagues Peak, Mummy Mountain and Mount Tileston named on the skyline (Hagues at its bearing of about 23° in portrait and landscape); names switched to distances; dragging moved the view and "Reset aiming" appeared; a photo saved to Pictures with the names, and Share opened Android's share sheet. In flight mode at Mount Blue Sky (no elevation on the phone): the note and six "?" names. Found and fixed: landscape mirrored the view (the screen's top was the wrong edge), names near the edge overlapped, names stacked below their peaks on a short screen, the skyline and strip ran off the photo, the strip ignored roll, and hundreds of "?" names offline.
- **For the owner:** at a viewpoint you know, check the names line up within a few degrees and hidden peaks aren't named, online and with the area downloaded in flight mode. **Dec 12:** the owner tried it and it works, naming hills nearby they didn't know about. APK: `dist\session-24b-debug.apk`.

**Delivers:** an augmented-reality peak finder.
**Done when:** on a known viewpoint (or a recorded test from one), the labelled peaks line up with the real ones within a few degrees, and hidden peaks aren't labelled.

### Session 24F: The Outdoors map on the watch

Session 24E, thin trail and road lines sent to the watch, was replaced by this session on Dec 12 and taken off the sheet on Dec 15; its plan is in git history, as the fallback if the map pictures cost the watch too much battery.

**Goal:** the watch's map is good enough to find the way on, with the Outdoors map under the route. (From the owner's hike, Dec 12: "without the background it wasn't of much use for navigation.")

- [x] The phone draws the Outdoors map around the hiker and sends it to the watch as a picture: contours, hillshade, trails, roads, water and names, the dark look (it suits the watch's black screen and costs its OLED screen less)
- [x] From the phone's downloaded areas with no signal, or online; with neither, the watch says "Download this area on your phone for the map"
- [x] Asked for only while the map page is on screen, again when the zoom changes or the hiker nears the picture's edge, and not otherwise
- [x] Lined up with the route, the track, the places and the position the watch already draws; turns with the map; "© OpenStreetMap" under it
- [x] "Map on your watch" in Settings → Maps and storage, on by default; off, the watch doesn't ask and the phone draws nothing
- [x] Same privacy as Session 24C: a message straight to the phone and back, only during a hike; the watch keeps only the last picture, and drops it when the hike ends

**How it was built (Dec 12):**

- **Watch (`:wear`):** the map page asks `PhoneLink.wantPicture` for the screen it's showing. A picture reaches 1.4 times the screen's radius each way (`WatchPictures` in `:core:watch`), so the hiker can walk 40% of the radius, or the map turn, before another is needed; a new zoom asks at once and the old picture stays, scaled, until the new one comes. A failed try for the same place waits 45 seconds. The route line gets a black outline over the map, so it stands out from the trails.
- **Message:** `/ridgeline/map-picture`, a `WatchPictureAsk` (where, how far to the edge, the watch's pixels and density) answered by a `WatchPicture`: a short JSON header with the picture's edges, then a WebP image, under 88 KB. The phone's setting goes to the watch in `WatchState.mapPicture` (an older phone reads as on).
- **Phone:** `WatchLink.picture` checks the setting and that a hike is recording, then `OutdoorsWatchPainter` (`:feature:map`, bound to `WatchMapPainter` in `:core:integration`) checks the Outdoors tile under the hiker can be had and draws the map with MapLibre's snapshotter, through the same tile client as the map screens. The picture is square on the Web Mercator map, so the watch's flat projection places its corners; MapLibre's own corners for the picture matched the ones asked for. Quality steps down (80, 65, 50, 35), then the size, until it fits one message.
- **Fixed on the way:** the Explore map's scale bar took MapLibre's metres per pixel, which are per density-independent pixel, as per screen pixel, so on a 2.625-density phone "0.5 mi" spanned about 0.19 mi. It now divides by the density. And `tools/watch/bridge.py` now carries messages of any length: long ones go through a file in the app's own storage (Windows caps a command line at 32,767 characters), and a reply in parts no longer crashes it.
- **Tested:** `WatchPicturesTest` (6), the full lint and unit tests, and the phone and watch emulators through the bridge at Trail Ridge Road: the map came with US 34 and the Ute Trail trailhead where the phone's map has them (checked by long-pressing the road on the phone: 269 m south, 250 m on the watch), zoom in and out, the setting off and on, and airplane mode outside a downloaded area showing the note. Not tried on the emulator: offline inside a downloaded map area (this emulator has only trails downloaded), and the battery cost.

**Delivers:** a watch map you can navigate by.
**Done when:** on the Galaxy Watch9, on a hike with the phone in airplane mode inside a downloaded area, the Outdoors map shows under the route, moves on as the hiker walks, and goes away when the setting is off.

### Sessions M1–M3: Maps of our own for Outdoors

**Goal:** three maps Ridgeline builds and hosts itself, from public-domain sources, all fitting the Free tier. Planned and prioritised for the current app by the owner, Dec 13; the full plan, with sources, pipelines, sizes and risks, is [docs/exclusive-maps.md](docs/exclusive-maps.md). Legal to Drive (M4) and Ride (M5) wait for the Offroad and MTB apps; our own aerial imagery is left for later (owner, Dec 13). Cell signal (M6) moved to future plans after v1 (owner, Dec 16). Each is checked in Colorado first, then the US.

#### Session M1: Snow today

- [x] A daily SNODAS snow depth grid of our own (NOAA NOHRSC, public domain, 1 km, lower 48): `tools/mapbuild/snow.py`, run by `.github/workflows/snow-daily.yml` at 13:30 and 19:30 UTC on GitHub's own runner, published to R2 as `snow/v1/us-<yyyymmdd>.bin` with `snow/v1/manifest.json` (790 KB for Dec 13; a week kept)
- [x] The phone keeps the latest grid (`SnowFiles`, `SnowRepository`), so snow works offline from the last refresh; the Snow depth overlay is drawn on the phone from it (up to 3 days old), with NOAA's online map service as the fallback
- [x] Snow along a whole trail or route, not just its high point (`SnowAlong`, a look every 100 m): "Snow on 3.2 mi of the 8.5 mi, deepest 14 in at 4.1 mi along", with the analysis's age, on the conditions card of trail and route pages and in Compare routes. SNOTEL stations stay in the details, and are the snow line outside the lower 48
- [x] Good Today uses snow along the route: "Snow on 3.2 mi (up to 14 in)" is against the day from a quarter mile (400 m) up, a note below that; "Snow-free along it" counts for it; avalanche danger counts where there's snow along it

**How it went (Dec 13):**

- **File:** whole inches, one byte a cell (255 no data), in 1° blocks compressed one by one, so the phone reads only the blocks it needs. The whole lower 48 was 790 KB for Dec 13, against NOAA's 13 MB archive. Spot checks: Berthoud Pass 16 in, Paradise (Rainier) 49 in, Denver and Tulsa none, the Gulf no data.
- **Changed from the plan:** no raster tiles on R2. The phone draws the overlay itself, as it draws slope shading and the UTM grid, so it works offline everywhere at once. "Near the pass" became "at 4.1 mi along": the grid doesn't know place names.
- **Tested:** `test_snow.py` (4); `SnowGridTest` (9: reading, blocks, a line in and out of the grid, tiles, the colours, the summary and Good Today); `SnowFilesTest` (4: fetch and offline, newer days only and every 3 hours, a bad file, no signal); the full unit tests.
- **Not yet:** the first published day (the owner runs the workflow once), and the Done-when check on a phone in spring.

**Done when:** on a Colorado trail in spring, the snow-covered miles agree with SNOTEL and the SNODAS map at three points, Good Today's reason reads "snow on 3.2 mi", and it works in flight mode.

#### Session M2: Fire history

- [x] Burned areas since 1984 from MTBS (USGS and USFS, public domain), with NIFC's all-years perimeters (WFIGS) for the wildfires of the last three years that MTBS hasn't reached: `tools/mapbuild/burns.py`, run monthly by `.github/workflows/burns-monthly.yml` on GitHub's own runner, a vector overlay on R2 (`burns/us-<YYYY-MM>.pmtiles`, 71 MB)
- [x] A "Fire history" overlay coloured by years since the fire (up to 2, 5, 10, 20 years, then faded); tap for the fire's name, year, size and source
- [x] Trail and route pages: "Crosses the 2020 Cameron Peak burn (4.6 mi)." and what a burn can mean (deadfall, washouts, little shade, closures, flash floods and debris flows after rain), on the conditions card; Good Today notes burns of the last 5 years

**How it went (Dec 13):**

- **Data:** 17,247 MTBS wildfires (1984 to August 2026; its prescribed burns and "Other" left out) and 1,131 NIFC fires of 500 acres or more from 2024–2026 that MTBS doesn't have yet (matched by IRWIN ID, by name and year, or by place: 33 were fires MTBS mapped inside a complex). Cameron Peak and East Troublesome (2020) and Hayman (2002) are there with those years. About 3 minutes to build on a laptop after the 420 MB MTBS download.
- **Changed from the plan:** burns aren't added to the trail files. The phone reads the overlay's own zoom-12 tiles along the line (a look every 50 m), so it works for planned routes too, needs no database change or rebuild of the trail files, and arrives with the overlay. Tiles read are kept in the app's cache, so a trail looked at once with signal knows its burns offline; downloaded areas can include the overlay. NIFC dates the newest fires; the workflow runs apart from the big monthly rebuild.
- **Checked against real data:** 99 Colorado trails cross Cameron Peak. The Big South Trail runs 4.57 of its 6.92 mi through it measured on the full MTBS boundary; the app's reading of the two real tiles agrees within 5% (a unit test with those tiles).
- **Tested:** `test_burns.py` (5: names, IRWIN IDs, polygons only, what NIFC adds, the schema); `BurnsTest` (5: metres and where a burn starts, unknown, none, recent, the card and Good Today); `BurnTilesTest` (4: decoding, the lookup, a damaged tile, the Big South Trail); the full unit tests and lint.
- **Not yet:** the first published overlay (the owner runs the workflow once: `gh workflow run burns-monthly.yml`), and the Done-when check on a phone.

**Done when:** in Colorado, the Cameron Peak, East Troublesome and Hayman burns show with the right years, and a trail through Cameron Peak says how many miles cross it.

#### Session M3: Night sky

- [x] A yearly composite of NASA's Black Marble night lights (VIIRS, public domain, about 500 m) classed into darkness bands (city, suburban, rural, dark, very dark): `tools/mapbuild/nightsky.py`, run by `.github/workflows/nightsky-yearly.yml`, a grid file on R2 (`nightsky/v1/us-<year>.bin`). Not the World Atlas of sky brightness, which is non-commercial
- [x] A "Night sky" overlay; campsite and shelter pages and the trail weather card show the band, with tonight's moon: how much is lit, its phase, and when it rises or sets
- [x] Wording: an estimate from satellite light, not a measurement of the sky overhead

**How it went (Dec 13):**

- **Data:** VNP46A4 from NASA's LAADS archive, newest year 2025: 28 tiles of 10° for the lower 48 (plus a 2° margin, so light from just over the border counts). The listing needs no login; the downloads need a free Earthdata token, which the owner keeps as the `EARTHDATA_TOKEN` GitHub secret, so the build runs only on GitHub. NASA's GIBS has night lights only for 2012 and 2016, so it wasn't used.
- **Method:** light averaged to 1 arc-minute cells, then spread over the sky around each place (weights falling as distance^-2.5 out to 150 km), so a city's glow reaches the mountains beside it, as the risk above says. Five bands from fixed thresholds that are a first guess until the first run's log is read (check places: Great Sand Dunes, West Elk, Denver, Boulder, Colorado Springs, Grand Canyon North Rim, Big Bend, Cherry Springs, Turkey Mountain, Manhattan).
- **Changed from the plan:** no raster PMTiles. The bands are one small grid file in the snow grid's format (the reader and downloader are now shared: `BlockGrid`, `GridFiles`), and the phone draws the overlay itself, so it works offline everywhere once fetched. There were no moon times in the app to reuse: `MoonTonight` computes the moon's illumination, phase, and rise and set between dusk and dawn on the phone. Lower 48 only, like the snow grid; Alaska and Hawaii later.
- **Tested:** `test_nightsky.py` (6: tiles, reading the HDF5, averaging, spreading keeps the light, bands, a city against a dark park and the file); `NightSkyTest` (5: bands and tiles, files refused by the other reader, the December 2026 full, new and first-quarter moons at Boulder); `SnowFilesTest` (5, with the night sky fetch); the full unit tests and lint.
- **Published and calibrated (Dec 13):** the owner's Earthdata account had to approve LAADS before its token worked (a 401 until then). The first run put Boulder and Tulsa in "city"; with 19 check places and the spread of values logged, the band edges became 0.15, 1.5, 10 and 40: the darkest parks very dark, Bear Lake, Joshua Tree, Shenandoah and Iowa farmland dark, small towns rural, Boulder, Fort Collins and Littleton suburban, Colorado Springs, Denver and Manhattan city. The file is 0.2 MB; the build takes about 3 minutes.
- **Not yet:** the Done-when check on a phone.

**Done when:** the Colorado overlay shows Great Sand Dunes and the West Elks as darkest and the Front Range cities as brightest, and a campsite page shows its band.

### Session L1: More long-distance routes (US)

**Goal:** the long-distance treatment (route page, sections and stages, profile, flyover, downloads, resupply towns, alternates) for the US long trails the owner listed on Dec 13, beyond the AT, PCT, CDT, JMT and Long Trail. Planned Dec 13. Routes come from the routes file, so they arrive with the rebuild, without an app update. The OSM checks below are from the Dec 5 US extract.

- [x] **Group A, in OSM within about 10% of the published length:** a `ROUTES` entry in `longdistance.py` for each (how to pick its relations, section names, starting terminus, states, and the USGS check for National Scenic Trails): Arizona, Backbone, Baker, Bartram, Batona, Bay Circuit, Benton MacKaye, Bigfoot, Border Route, Boundary Trail (Mount St. Helens: the Hummocks to Council Bluff, OSM relation 5628775, 56.9 mi), Buckeye, Cohos, Colorado Trail, Finger Lakes, Florida, Foothills, Knobstone, Lone Star, Long Path, Loyalsock, Maah Daah Hey, Massachusetts Midstate, Pennsylvania's Mid State Trail (OSM spells it "Mid-State Trail", relation 1022044, 321 mi), Monadnock-Sunapee Greenway, Mountains-to-Sea, New England, North Country, Northville-Placid, Oregon Coast, Ouachita, Ozark Highlands, Ozark Trail, Pacific Northwest, Palmetto, Pinhoti, South Dakota Centennial, Superior Hiking, Susquehannock, Tahoe Rim, Theodore Solomons, Uinta Highline, Wonderland. Care needed where routes overlap: the Pinhoti and the Grand Enchantment Trail's portion of it, the Tuscarora and the Great Eastern Trail, the Bay Area Ridge Trail's spurs, and the many other "Highline Trail"s
- [x] **Group B, part mapped:** shipped with their gaps shown as gaps where most is mapped (Grand Enchantment: its main line picked from 57 relations, mostly alternates; Sky Islands Traverse 526 of 600 mi; Sheltowee Trace 275 of 343; Tuscarora). Where little is mapped (Allegheny 35 of 300 mi, California Coastal 147 of about 1,200, Chattooga 25 of 50, Condor 104 of 400, Hayduke 324 of 812, Idaho Centennial 182 of 900, Oregon Desert 16 of 750), left out until OSM catches up, or built from waypoints as below
- [x] **Routes built from waypoints:** for a trail OSM has only in pieces, its ends and a few points along it, joined along mapped trails by the app's own routing data (BRouter). First the **Western Rim National Recreation Trail** (Hells Canyon, #1774): from Dug Bar landing to about 45.2303, -116.7738 (owner, Dec 13); OSM has it only as three named pieces, about 26 mi
- [x] **Not in OSM as routes:** the Ice Age Trail (look again under other names and tags; its line is also in the NPS's public-domain data); routes that live only in their creators' own GPS files (Big Bend 100, Blue Mountains Trail, Lowest to Highest, Metolius-Windigo, Mogollon Rim, PCT-ODT Connector, Sierra High Route) need each creator's permission first (`docs/permissions.md`)
- [x] **OpenLongTrails (checked Dec 13):** its `OpenLongTrailsData` repository on GitHub names the OSM route relation for 25 US trails (for example the Colorado Trail 3445384, North Country 8808051, Pennsylvania's Mid State Trail 1022044): pick each route by its relation's ID rather than by name. Its files are 2022 copies of OSM (ODbL), older than our own extract, so no new lines; its CC BY 4.0 Grit data has only the PCT, from the PCTA, which we already use. Two trails there that weren't on the owner's list, both in our extract: the Laurel Highlands Hiking Trail (PA, 75 mi) and the Big SEKI Loop (CA, 156 mi); add if the owner wants them
- [x] Trail miles stay hidden for the new routes (approximate) until a free official mile source is found for each, as for the PCT, AT, CDT and JMT
- [x] One long-distance download in Offline. The Dec 20 pack is 3.8 MB for 54 routes. The phone check below includes download and installation.

**How it went (Dec 13):**

- **Built:** 49 more routes in `MORE_ROUTES`: all 42 of group A, the Laurel Highlands Hiking Trail and the Big SEKI Loop (owner, Dec 13), group B's Grand Enchantment, Sky Islands Traverse, Sheltowee Trace and Tuscarora, and the Western Rim Trail. The routes file is now 54 routes and 3.8 MB (from 1.2 MB). Built locally from the Dec 5 extract in 2.5 minutes after the elevation tiles; the next monthly rebuild publishes it, with no app update.
- **How:** OSM's relations for these trails are messier than the PCT's (the Laurel Highlands is 40 pieces with shelter spurs, the Bay Circuit 132, the Colorado Trail two long relations overlapping seven segment relations), so each route is now the shortest way along its relations between its two ends (`main_line`): spurs and doubles drop out, gaps over 200 m stay gaps, a jump across a gap costs 100 times its length so a winding trail isn't cut short, and sections change where the relation does (Colorado Trail segments, North Country states, Sheltowee sections, Grand Enchantment segments). Loops go round; the Buckeye, a loop with a branch, keeps all 26 sections (its jumps between branches show as gaps); the Bay Circuit's ends are given. Most come within 10% of their published lengths (Colorado 478 of 486 mi, North Country 4,772, Superior Hiking 296); shorter where OSM's relation holds one branch of several (New England 203, Florida 1,080 of its 1,500 with both corridors) or isn't finished (Palmetto 353 with 10 gaps, Bay Circuit 191 with 6, Sky Islands 414 with a 70 km gap).
- **Western Rim Trail:** joined by BRouter (our own routing tiles, run locally) from Dug Bar through OSM's three named pieces to the end the owner gave: 53.6 mi, 26 on the named pieces, the rest on paths (28 mi in all) and tracks (22), each join 1.2 to 1.3 times the straight line. Kept as `tools/mapbuild/routes/western-rim.json` by `waypoint_routes.py`, so the monthly build needs no BRouter.
- **Checked:** USGS National Scenic Trail segments cover 93% of the New England Trail, 88% of the Florida, 81% of the Arizona and 58% of the North Country and Pacific Northwest trails. The file passes every check the app's reader makes. Tests: `test_longdistance.py` (15, 6 new: a spur dropped, a gap kept, segment names, a horseshoe not cut short, a loop, the route list).
- **Found on the way:** USGS has 2,792 segments of the Ice Age National Scenic Trail, so it could be built from agency data rather than OSM (a later session).
**Completed Dec 20, 2026. Verified on a Samsung SM-S948U running the installed debug app.**

- **Publication and timing.** The Dec 16 pack was already live. Its initial US-LD download and install took 1.041 seconds from WorkManager start to success. After the correction below, Offline showed Update available and then Ready offline in 0.994 seconds of worker time. These are two observations on this phone, including network and database work.
- **Search and route pages.** Opened Colorado Trail (478.4 mi, 10 stages) and North Country Trail (4,772.1 mi, 8 stages) through Explore. Both displayed elevation profiles and resupply towns. The pack includes 7 Colorado towns and 298 North Country towns. Verified all 54 expected route IDs including Western Rim and the group A list.
- **Boundary Trail.** Opened the 56.8 mi Mount St. Helens route from search. The published line goes from the Hummocks junction (46.286991, -122.271689) east to Babyshoe Ridge near Council Lake (46.264450, -121.620649). Council Bluff is a nearby summit reached by a side trail. See the [Council Bluff route description](https://www.oregonhikers.org/field_guide/Council_Bluff_Hike). The installed app said Southbound because it compared only latitude. The source now compares longitude displacement at the route latitude as well. All three Android direction tests passed. Built `dist/session-l1-debug.apk` for review. The phone received the route data update only.
- **Elevation repair.** A corrupt Michigan terrain tile caused North Country to display -107,507 to 72,096 ft. Masked impossible pixels before sampling and excluded the damaged strip only for the known tile digest. Interpolated eight affected profile samples between their valid neighbors and recomputed Michigan climb and descent from the local trail extract. The phone now shows 95 to 3,340 ft and 359,118 ft of total ascent. Interpolated values are estimates.
- **Release checks.** Published only the new routes object and the long_distance manifest entry. Verified the public SHA-256, all 54 IDs, unchanged geometry and towns, and identical records for the other 53 routes. All 29 map-builder tests passed. No state trail files changed.
- **Outside L1.** Group B's little-mapped trails (Allegheny, California Coastal, Chattooga, Condor, Hayduke, Idaho Centennial, Oregon Desert) and the trails OSM doesn't have stay out, as planned.

**Done when:** the routes file has the group A routes and the Western Rim Trail; on the phone, the Colorado Trail and the North Country Trail open from search with their sections, profile and towns, and the Boundary Trail runs from the Hummocks to Council Bluff.

### Sessions W1–W6: ridgelinegps.com and the server (owner, Dec 8)

**Order (owner, Dec 9):** after 23H, work stays on W2–W6 and When Pro ends until the website is complete, then goes back to finish the app (Sessions 24 onward).

**Goal:** one website for the Ridgeline GPS family, where people can learn about the apps, sign in to see what their phone sees, share trip reports and tell us what's broken or missing. ridgelinegps.com is the base name for everything. The Pro and Free split for all of it is worked out in `docs/pro-free-features.md`.

- [x] **W1. Product site and the rename:** the app becomes **Ridgeline GPS: Outdoors** (app name, Play listing, store icon and launcher icon from `Icon/Ridgeline-GPS-Outdoors.png`; the package name stays). The product site at ridgelinegps.com: Outdoors, Pro, and Offroad, MTB and iPhone versions coming soon, styled from the three icons (charcoal, burnt orange to amber, topo lines). It also hosts the privacy policy and terms that Session 27 needs. *(Built Dec 8. **App:** the app name is "Ridgeline GPS: Outdoors" (the launcher shortens it to fit), with the welcome screen, the version line in Settings and the trip report footer to match; "Ridgeline GPS" stays as the brand where it means the family (account, disclaimers, map credits, the backup format's tag so old backups restore). The launcher icon is the whole Outdoors badge at 72% on charcoal (#0B0B0D), which keeps its lettering inside round and rounded-square masks; `store/play-icon-512.png` and a new `store/feature-graphic-1024x500.png` match. **Site:** `website/`: the home page (Outdoors, eight free feature cards, Free and Pro as decided in `docs/pro-free-features.md`, the family with Offroad, MTB and iPhone coming soon, privacy, the forum to come) and `privacy.html`, built from `docs/privacy-policy.md` by `npm run build`; a Worker redirects www to the apex and `_headers` sets a strict content security policy. Tested with `npm test` (5 tests) and checked in a browser at desktop and phone widths. **Owner:** check the new name and icon on the phone, then deploy with `npm run build` and `npx wrangler deploy` in `website/` (see `website/README.md`). Privacy policy effective Dec 8, 2026, contact <support@ridgelinegps.com>. Terms of service drafted in `docs/terms-of-service.md` for a lawyer's review, with the points to settle listed at its end; the site publishes `terms.html` only once the draft notice is removed. Not done: the Play badge, which waits for the public listing. **Live Dec 9:** the owner deployed the site (ridgelinegps.com, with www redirecting to it) and set up <support@ridgelinegps.com> on Google Workspace, as an alias of the owner's account, so replies go out from support@; Resend still sends the app's alerts and sign-in codes from its own subdomain. Checked on the owner's phone (Dec 9).)*
- [x] **W2. Trip report pages:** "Share trip report" makes a link. Free: the report rides in the link after the "#", as share links do (Session 23F), so nothing is stored. Pro: the report and up to 10 photos (locations removed unless kept) are stored in R2 and shown at ridgelinegps.com/r/(id), with an expiry, "delete this report", removal with the account, a size cap and report-a-problem. *(Built Dec 9. Owner decisions: pages live at **share.ridgelinegps.com/h** (the share Worker already has the map, tiles and app links), stay up **until deleted** (a lapsed Pro follows "When Pro ends"), and a page **hides after 3 problem reports**, each emailed to support. **App:** on a hike's page, "Share trip report" offers Picture (as before), Link (free: the hike's name, date, numbers, simplified track and timeline, deflated after "#", up to 8,000 characters) and Page with photos (Pro, signed in: pick up to 10 photos, each re-encoded at 1,600 pixels without EXIF; "Keep the photos' locations" off by default). "Shared pages" under the photos lists the hike's pages with Share and Delete. **Server:** `supabase/migrations/20261209000100_trip_reports.sql` (`trip_reports` with own-row read and delete; `create_trip_report` checks Pro, 20 a day and 500 in all; `trip_report_visible`; flags from a hash of the reporter's address; a purge queue filled when a row goes, including by account deletion; flag emails for send-alerts). The share Worker's `src/reports.js` takes the upload (32 MB at most, 3 MB a photo, EXIF stripped again, report.json written last), serves pages and photos only while visible, takes problem reports and deletes deleted pages' files hourly (cron); `public/static/report.js` draws the page (map, gaps dashed, photos, timeline, report a problem) and `report-data.js` checks a report the same way in the Worker and the browser. Privacy policy (effective Dec 9) and data safety notes updated. Tested: `TripReportTest` (model), `TripReportRepositoryTest`, the Worker's `reports.test.js` and `flag_email.test.mjs`; a link made by the app's code opened in the emulator's browser against a local Worker. **Owner:** the bucket, the Worker key in the vault and as a Worker secret, `db push`, deploy send-alerts and the Worker, as in `supabase/README.md` ("Session W2 update"); then share a page from the phone. **Done Dec 10:** the owner set up the server and checked Picture, Link and Page with photos on the phone. APK: `dist\session-w2-debug.apk`.)*
- [x] **W3. Photo backup and sync (Pro):** hike photos join 23E's sync, stored in R2 or Supabase Storage under the account, readable only by its owner; a storage cap per member; deleted with the hike and with the account. Privacy policy and data safety updated. *(Built Dec 10. Owner decisions: the **original file** is kept (location included, owner-only), **10 GB** a member, **lifetime members the same**, uploads on **Wi-Fi only by default**. **App:** Settings → Backup and sync → Photo backup, under sync (it needs sync on, since photos belong to synced hikes): "Back up my hike photos", "Use mobile data too", "N of M photos backed up", space used of 10 GB, Back up now, and "Delete my backed-up photos from my account"; a Free account sees what Pro adds. `PhotoBackup` (core:integration) runs after each sync, after photos change and daily (WorkManager, unmetered unless allowed): deletions made here go up, tombstones from other phones delete photos here, the account's photos come down to hikes this phone has, and this phone's go up for synced hikes. A photo missing from the account for another reason (Pro ended over a year ago, an unfinished upload) is sent again, never deleted from the phone. Database version 23: `hike_photos.backup_uid` and `backed_up`, and `photo_backup_deletions`. **Server:** `supabase/migrations/20261210000100_photo_backups.sql` (`photo_backups`, read-only to the owner; `reserve_photo_backup` checks Pro, the synced hike and the cap; `photo_backup_stored`, `photo_backup_file`, `photo_backup_usage`; `delete_photo_backups` leaves tombstones, kept 400 days; a hike's tombstone in `sync_items` deletes its photos; a purge queue for the Worker; a daily job deleting photos a year after Pro ends). The share Worker's `src/photos.js` takes `PUT /api/photos/<id>` (40 MB at most, JPEG, PNG, WebP or HEIC by their bytes) and serves `GET` to the owner only; the hourly cron deletes deleted photos' files. Privacy policy (effective Dec 10) and data safety notes updated. Tested: `PhotoBackupTest` (two phones on one account against a fake server: up once and only for synced hikes, down to the other phone with its place, deletions both ways, sent again rather than deleted when missing, full, no Pro) and the Worker's `photos.test.js`. **Owner:** the `ridgeline-photos` bucket, `db push`, deploy the Worker, as in `supabase/README.md` ("Session W3 update"); then turn photo backup on with Pro and check a second phone or a reinstall gets the photos back. APK: `dist\session-w3-debug.apk`.)*
- [x] **W4. Your account on the web:** sign in at ridgelinegps.com with the same account (email code or Google). Profile, totals, hikes with their maps, timelines and photos, routes, saved trails and collections, and Your map, all read from synced data (so only for people who turn sync on). Built on Supabase auth and row-level security; nothing the phone hasn't synced. *(Built Dec 10. Owner decisions: the Free page shows **name, picture, lifetime totals and the Done list**, with no hikes or photos; **only the member sees it, signed in**, with no public pages. **Website:** `/account` in `website/` (`public/account.html`, `account-js/`): sign in with an email code or Google (PKCE), kept for the tab or, if ticked, on the computer; Overview, Hikes by year, a hike (map with gaps dashed, numbers, photos, the app's timeline), Your map, Routes, Lists; miles or kilometers. Read-only. The site's Worker passes map tiles and photos through from the share Worker, so the page talks only to us and Supabase. **App:** a synced hike now also carries the places it passed, its forecast and a simple line, and a saved trail its name, length and region; each phone sends its hikes and trails once more for this. Signing out of one phone no longer signs out the others or the website. **Server:** `supabase/migrations/20261210000200_web_account.sql` (`web_account`, `sync_items.summary`). **Also fixed:** map tiles on the share pages couldn't be read once Cloudflare had cached them, so trip plan, trail and trip report maps could come up blank. Privacy policy and data safety notes updated. Tested: the migrations against a real Postgres (`supabase/tests`), `CloudSyncTest`, `KeptItemsTest`, the site's and the share Worker's tests, and the page in Chrome against a mock account, with live map tiles. **Owner:** the six steps in `supabase/README.md` ("Session W4 update"). **Done Dec 10:** deployed (the live page, tiles, photo check and database function answered as they should) and tested on the owner's phone, with Google sign-in on the website. APK: `dist\session-w4-debug.apk`.)*
- [x] **W5. Community forum:** bug reports and feature requests, with categories, votes, status (planned, in progress, done), replies from us, moderation and rate limits; signed in to post, open to read. Choose between building it on Supabase and a hosted forum. *(Decided Dec 10; done the same day, as W5A and W5B. Owner decisions: **built on Supabase**, not Discourse (one account, nothing to keep in step, deleted with the account). **Public profiles**, which replace W4's "no public pages" for members who choose one. Split in two:)*
  - [x] **W5A. Public profiles and the board.** *(Built Dec 10; deployed and checked by the owner the same day. **Website:** `/community` (list, search, votes, photos, replies), public profiles at `/u/<id>`, and Profile in `/account`, for Free too: name, bio, picture, public profile with chosen totals, reply emails, blocked members. The owner's tools are under "Manage" on each post and at `/community/reports`. Posts show the member's display name whether or not the profile is public; staff show as "Ridgeline GPS", and nobody else's name can include "Ridgeline". A member is known by a random code, never the account's id, which public hazard photos carry in their address. Limits a day: 5 posts, 30 replies, 100 votes, 40 photos, 20 reports. The board's emails are held to part of Resend's daily allowance so they can't crowd out overdue alerts. Posts can't be edited, only deleted. **Server:** `supabase/migrations/20261210000300_community.sql`, the `member-picture` function, board emails in `send-alerts`, and `src/board.js` in the share Worker. **App:** Settings → Help → Send feedback. Privacy policy, draft terms and data safety notes updated. Tested: the rules on a real Postgres (`supabase/tests/community.test.mjs`), both Workers' and the website's tests, and the pages in Chrome against the real migrations and Workers running locally. **Owner:** the six steps in `supabase/README.md` ("Session W5A update"). APK: `dist\session-w5a-debug.apk`.)*
    - **Public profile (opt-in):** a member chooses to have one and which stats it shows. The profile picture can be changed on the website as well as in the app, and is the same in both. Never shows the email address.
    - **Board** at ridgelinegps.com/community: Ideas, Bugs and Questions. Anyone can read; members sign in to post, vote and reply.
    - **Status:** Planned, In progress, Done or Not planned, with the owner's replies marked as Ridgeline.
    - **Photos on posts and replies:** up to 4, locations removed.
    - **Safety:** daily posting limits; a report button that hides a post after 3 reports (as hazard reports do); owner tools to hide, lock, merge and ban. Blocking and reporting a member are built here, ready for W5B.
    - **Email:** the owner hears about new posts and reports at <support@ridgelinegps.com>; members can choose to hear about replies.
    - **App:** "Send feedback" opens the board with the app version filled in, shown to the member before they post.
  - [x] **W5B. Messages between members,** for meeting up and sharing ideas. Free for now (owner, Dec 10). *(Built Dec 10; deployed and approved by the owner the same day. **Website:** `/messages` (requests, conversations, settings), with "Message" under posts and replies and on public profiles for members who could write to each other, and a count of unread conversations in the header. An open conversation checks for new messages every 15 seconds. A message deleted goes for both people; a deleted conversation only for the one who deletes it. Links in a request can't be tapped until it's accepted. Ignoring isn't told to the sender, and a block reads the same as messages being off. A report sends us a copy of the latest 30 messages, the only part of a conversation staff can read. Added to the plan: an opt-in email that says how many conversations have something new, not who or what, within the board's 40 a day. Limits a day: 10 requests, 300 messages. **For groups later:** members of a conversation are rows of their own, each with where they've read to, and only the two-person rules are marked "direct". **Server:** `supabase/migrations/20261211000100_messages.sql` and message emails in `send-alerts`. **App:** Settings → Account → Messages opens the website. Privacy policy, draft terms and data safety notes updated; deleting an account deletes its messages. Tested: the rules on a real Postgres (`supabase/tests/messages.test.mjs`), the website's tests, and the pages in Chrome with two members and staff against the real migrations running locally. **Owner:** the six steps in `supabase/README.md` ("Session W5B update"). APK: `dist\session-w5b-debug.apk`.)*
    - **18 and over:** members confirm a birth date before turning messages on; only the fact that they confirmed is kept, not the date. Under-18s can still use the board.
    - **Off until turned on.** A first message from someone new is a request: one message, text only, to accept, ignore or block.
    - Block and report from any conversation.
  - **Left out of version 1:** formatting beyond links, and photos in messages.
  - **Later, not scheduled (owner, Dec 10): groups.** Members create a group on the website; it has a built-in calendar for scheduling group hikes, and the group's admin can message everyone in it at once. W5B's conversations should be designed so a group can be added without rebuilding them.
  - **Also to update:** the privacy policy (it says there are no public profiles and only the member sees their profile), the terms (messages, meeting people, age 18 for messages), Play data safety and content rating (members can interact), and the delete-account function.
- [x] **W6. Historical journeys on R2:** the journeys file (now inside the app, Session 23C) moves to R2 with a manifest, like the trail files, so new journeys and fixes arrive without an app update; the copy in the app stays as the offline fallback for first launch. Brought forward from Version 2. *(Built Dec 10; published and checked by the owner Dec 11. **App:** opening Historical Hikes and Treks shows the journeys on the phone at once, then looks for a newer file on maps.ridgelinegps.com (at most once an hour) and adds what's new while you watch. A download is used only if its size, checksum and every journey in it are right; otherwise the phone keeps what it had. The newer of the app's copy and the downloaded one is used, so an app update can't bring back old journeys (`JourneyFiles`, `HistoricFileReader`). **Publishing:** `python tools/historic/build.py` raises the file's revision when something changed; `python tools/mapbuild/publish.py journeys --product journeys` checks every passage against its book again, then uploads `journeys/v1/journeys-<revision>.json.gz` and `journeys/v1/manifest.json`. It refuses a revision that isn't newer than the live one. (`historic/` on the host is the old topo maps.) The folder is the file's format: when the Pro collection (H01–H15) comes, give it a new format and folder, so older apps don't show Pro journeys free. Tested: `JourneyFilesTest`, the tools' tests, and a new journey arriving on the emulator from a test host, then still there offline. **Also fixed:** calls that only exist on Android 13 or 14 and up, behind share links, trip reports, park permit links, the weather card and "Good today?", which would fail on older phones (the app supports Android 8 and up); and the lint errors that had failed CI since W2. Lint can't see into `:core:model`, so new Java calls there need checking by hand. **Owner:** the steps in `tools/mapbuild/README.md` ("Historical journeys"). APK: `dist\session-w6-debug.apk`.)*
- [x] **When Pro ends (owner, Dec 9; terms section 4):** if a membership ends for any reason (cancelled, lapsed, or Pro discontinued), the account returns to Free. What Pro held on the server (synced items above the free limit, backed-up photos, Pro settings) is kept for 1 year and restored if Pro is bought again within that year, then deleted. Nothing on the phone is touched. Proposed, to confirm when it's built: meanwhile the items above the free limit stay on the server but stop syncing. Built with W3 and W4 (a `pro_lapsed_at` date on the account, a daily purge after 365 days), and added to the privacy policy then. *(Dec 10, with W3: backed-up photos are kept for 365 days after `entitlements.pro_until`, then deleted by the daily `purge_lapsed_photo_backups`; while Pro has ended they don't sync, and the phones keep theirs. Still to do with W4: synced items above the free limit, and Pro settings.)* *(Done Dec 10, with W4. Owner decision: Free keeps **the first 100 hikes and 100 routes saved** in sync. Past that, the server doesn't take new ones and the app says how many are waiting; after Pro ends the ones already there stay for 365 days without syncing, come back with Pro, then are deleted by the daily `purge_lapsed_sync_items`, with nothing deleted from any phone. There are no Pro settings on the server to keep.)*
- iPhone routing stays in Session 28B: a Kotlin port of BRouter keeps routing offline, as v1 promises. Routing on our server when online is the fallback if the port fails.

**Delivers:** the public website, the web account and the server pieces behind Pro.
**Done when:** ridgelinegps.com shows the product site; a Pro member signs in on the web and sees a hike with its photos as on the phone; a trip report link opens for someone without the app; a forum post can be made and answered.

## Version 2: the full Historical Hikes collection (Sessions H01–H15)

**Moved from v1 (owner, Dec 7):** v1's Session 23C builds the Historical Hikes feature and launches with 9 journeys. Like those, a journey is added only if it gets a "walk it today" route. These sessions add the rest of `Historic_trails.md` after v1 ships, so the other v1 sessions come first. When they run relative to Phase 7 is decided after v1. The feature, categories and content rules are all in Session 23C; these sessions only add journeys.

**How the sessions run:**

- **One session per category of `Historic_trails.md`, in its order (H01–H13), then two for its other lists.** H14 covers the historic routes and H15 the periodicals and government reports.
- **Each session maps as many of that category's listed works as it can.** Each work is in one of three groups:
  - **Map:** real journeys, built in that session. Works marked "part done in v1" have one journey already in the app, and the session adds the rest.
  - **Built elsewhere:** works listed under more than one category are built once, in the category that fits their route best. The app still lists them under every category they belong to.
  - **Left out:** fiction, journeys outside the US (the app is US only), works that aren't journeys, unverified leads, and claims shown to be false. The session records the reason for each.
- **Any work the session can't finish goes on a "deferred" list with the reason,** such as no public-domain edition found or a route that can't be placed.
- **Each journey goes through the same steps as in 23C:** research, extract, place, reconstruct, walk it today, review and publish.

### Session H01: John Muir

**Goal:** Muir's journeys outside Alaska.

- [x] **Map:**
  - *A Thousand-Mile Walk to the Gulf* (1867, Louisville to Cedar Key, Florida, and on to Cuba; the US part is mapped) (part done in v1, Session 23C)
  - *My First Summer in the Sierra* (1869, the sheep drive from the San Joaquin foothills to Tuolumne Meadows) (part done in v1, Session 23C)
  - *The Mountains of California* (his Sierra excursions, such as the Mount Ritter ascent of 1872)
  - *The Yosemite* (his Yosemite trips, such as Tenaya Canyon)
  - *Steep Trails* (Mount Shasta ascents, Utah, Nevada and the Grand Canyon)
  - *Our National Parks* (only the essays that describe a dated trip)
  - *Studies in the Sierra*, from the original 1874–1875 Overland Monthly articles, not the 1950 compilation (only where an article describes a trip)
- [x] **Built elsewhere, listed under John Muir too:** *Travels in Alaska*, *Stickeen* and *The Cruise of the Corwin* are built in H07, where the other Alaska journeys and the glacier-change notes are. *The Story of My Boyhood and Youth* is built in H10, with Wisconsin.

**Done when:** every Muir journey outside Alaska is on the map or deferred with a reason.

*(Built Dec 13. **The Pro collection** (built first, for all of H01–H15): a journey with `"pro": true` is Pro. The app's journeys file is now format 2, with every journey marked free or Pro, published to `journeys/v2/`; `journeys/v1/` gets a format 1 file with only the free journeys (`tools/historic/v1/journeys.json`), so apps from before Version 2 never show a Pro journey free. On a Free account a Pro journey is listed with "· Pro" and opens to its facts, book, summary and the Pro card, without the map, stops or walk-it-today route; a Pro account opens it in full. A file saved by an older app isn't used. `publish.py journeys` uploads both files, checking both manifests before either. Tested: `JourneyFilesTest`, `HistoricFileReaderTest`, `test_build.py`, `test_publish.py`.*

***Mapped, 11 Pro journeys,** every passage checked against its Gutenberg text, stops placed from named places (OpenStreetMap's Nominatim), tiers with reasons, and a walk-it-today route for each:*

- *Alone to Mount Ritter (Oct. 1872, The Mountains of California ch. IV): 12 stops, Yosemite Valley up the Lyell Fork, alone over the crest to the summit and back, home by Indian Canyon. Walk today: the John Muir Trail from Happy Isles to Thousand Island Lake.*
- *A Geologist's Winter Walk (winter 1872–73, Steep Trails ch. II): Turlock to Yosemite, up Tenaya Canyon (the fall, the moonlit gorge, frozen Tenaya Lake), home over Mount Watkins, then Clouds Rest at sunset. Walk today: Tenaya Lake over Clouds Rest to Happy Isles (Tenaya Canyon itself has no trail and the park asks people to keep out).*
- *Half Dome in the First Snow (Nov. 10, 1875, The Yosemite ch. 10). Walk today: the Half Dome Trail and cables.*
- *The Range of Light (April 1868, The Yosemite ch. 1): San Francisco to Pacheco Pass. Walk today: Pacheco State Park to Spikes Peak.*
- *Snowbound on Shasta (Nov. 1874) and A Perilous Night on Shasta's Summit (April 28 – May 1, 1875), both Steep Trails ch. IV. Walks today: Bunny Flat to Horse Camp, and on to Helen Lake.*
- *Through the Big Tree Belt with Brownie (autumn 1875, Our National Parks ch. IX): 13 stops from the Mariposa Grove to Deer Creek. Walk today: General Sherman Tree to Tharp's Log.*
- *Into the San Gabriel Chaparral (summer 1877, Steep Trails ch. XI): its three basin camps are listed but not placed. Walk today: Eaton Canyon to the fall.*
- *An Ascent of Mount Rainier (Aug. 1888, Steep Trails ch. XX). Walk today: Paradise to Camp Muir.*
- *Mount Hoffman (July 26, 1869) and Mount Dana (Sept. 1, 1869), My First Summer: the two climbs the free journey leaves out. Walks today: May Lake to Mount Hoffmann; Tioga Pass to Mount Dana.*

***The v1 journeys stay as they are, free:** A Thousand-Mile Walk already runs the whole US route (Cuba is outside the US), and First Summer the whole sheep drive; their side trips are the two Pro climbs above.*

***Left out:** "A Wind-Storm in the Forests", "The River Floods", "Snow-Banners" and the other descriptive chapters of The Mountains of California (one place, or no trip); The Yosemite's chapters on the valley, its trees and history, and "How Best to Spend One's Yosemite Time" (advice, not a trip); Steep Trails' Utah chapters (town visits and a swim), its Oregon and Washington descriptions, and "The Grand Cañon of the Colorado" (a rim visit that describes the trails without a dated route); Our National Parks' other essays (descriptions; its Alaska passage is for H07).*

***Deferred:** Studies in the Sierra (the Overland Monthly articles of 1874–75 are glacier studies; finding a dated trip in them needs the original issues' scans, checked as OCR); "Shasta Rambles and Modoc Memories" and the excursions from Sisson's after the 1874 storm (to Black Butte, the Whitney Glacier, the Modoc lava beds: several trips run together without dates or order); the Nevada chapters of Steep Trails (1878, sketches from a survey trip with no route); the 1875 trip "about the head of the middle fork of the San Joaquin" from Owens River (Our National Parks gives one anecdote, no route); Hetch Hetchy in autumn 1871 (The Yosemite ch. 16 describes the valley, not the way there).*

***Owner:** review the 11 journeys in the app on a Pro account, then build and publish (`tools/mapbuild/README.md`, "Historical journeys").)*

### Session H02: Appalachian Mountains and Eastern United States

- [x] **Map:**
  - **Thoreau:**
    - *A Walk to Wachusett* (1842, Concord to Mount Wachusett) (part done in v1, Session 23C)
    - *The Maine Woods* (Ktaadn 1846, Chesuncook 1853, the Allegash and East Branch 1857) (part done in v1, Session 23C)
    - *Cape Cod* (his walks of 1849, 1850 and 1855)
    - *A Week on the Concord and Merrimack Rivers* (1839, by boat, with the walk up to the White Mountains)
    - *Excursions* (the pieces that are dated trips)
    - *Walden* (the pond and his walks from it, as a place story)
  - **Torrey:** *The Foot-Path Way*, *A World of Green Hills* (the southern Blue Ridge) and *Spring Notes from Tennessee* (Chattanooga, Lookout Mountain)
  - **White Mountains:** Starr King's *The White Hills*, Drake's *The Heart of the White Mountains*, and the trails as they were then, from Sweetser's handbook and the early AMC guides
  - **Adirondacks:** Headley's *The Adirondack*, Murray's *Adventures in the Wilderness*, Stoddard's *The Adirondacks: Illustrated*, and Longstreth's *The Adirondacks*
  - **Catskills:** Longstreth's *The Catskills*
  - **Burroughs:** the Catskills trips in *Locusts and Wild Honey*, *A Year in the Fields* and *In the Catskills* (Slide Mountain and the Neversink), and the dated trips in *Wake-Robin* and *Winter Sunshine*
  - **Kephart:** *Our Southern Highlanders* (the Hazel Creek and Smokies country, as a place story)
- [x] **Built elsewhere, listed here too:**
  - *Camping and Tramping with Roosevelt* is built in H03 (its trips are Yellowstone and Yosemite in 1903).
  - *A Florida Sketch-Book* is built in H11.
  - *Camping and Woodcraft* is built in H13.
- [x] **Left out:**
  - *Walking* (an essay, with no route; quotations only)
  - *Fresh Fields* (England)
  - *Winter Sunshine*'s English chapters
  - *The Land of the Sky* (a novel framed around real travel)
  - *The Southern Highlander and His Homeland* (a social study, not a journey)
  - the "Mountains of New England" and Blue Ridge search leads, until a source is found

**Done when:** Thoreau's Chesuncook and Allegash trips and his Cape Cod walks, a White Mountains route as the 1870s handbooks gave it, and a Catskills or Adirondacks trip are on the map with their stops.

*(Built Dec 14. **Mapped, 10 Pro journeys**, every passage checked against its Gutenberg text, stops placed from named places (OpenStreetMap's Nominatim) and river lines from OpenStreetMap, tiers with reasons, and a walk-it-today route for each:*

- *Chesuncook (Sept. 1853, The Maine Woods): 14 stops, Bangor by Moosehead Lake and the Northeast Carry down the West Branch to Ansell Smith's on Chesuncook Lake and back, about 244 miles. Walk today: the Northeast Carry.*
- *The Allegash and East Branch (July 20 – Aug. 3, 1857, The Maine Woods): 22 stops, with Joe Polis over the Mud Pond carry to Chamberlain Lake, through the Telos Cut and down the East Branch to Mattawamkeag and home, about 300 miles. Walk today: Mount Kineo by the Indian Trail.*
- *Cape Cod (Oct. 1849): 14 stops, Cohasset and Sandwich, then on foot up the Great Beach from Orleans to Highland Light and Provincetown. Walk today: Nauset Light to Marconi Beach.*
- *A Week on the Concord and Merrimack (Aug. 31 – Sept. 13, 1839): 16 stops, down the Concord, through the Middlesex Canal and up the Merrimack past Manchester; the walk on to the White Mountains is listed but not placed (the book doesn't give the route). Walk today: the Great Meadows dike on the Concord.*
- *Walden (1845–47), as a place story: the house, the railroad, the bean field, Brister's Hill, the village, Baker Farm, Fair Haven and Flint's Pond. Walk today: round the pond to the house site.*
- *Up the Crawford Path in a Snowstorm (Drake, The Heart of the White Mountains, an autumn between 1875 and 1881): 12 stops from Bartlett through the Notch to the Crawford House and over the bridle path to the Summit House, with the path as Drake's Tourist's Appendix gives it. Walk today: the Crawford Path to Mount Washington.*
- *Burroughs Lays Siege to Slide Mountain (Riverby, "The Heart of the Southern Catskills", a July and the next June in the mid-1880s): the failed try from the Wittenberg side, then up from Woodland Valley to the summit. Walk today: the Burroughs Range Trail.*
- *Burroughs in the Adirondacks (Aug. 1863, Wake-Robin, "Adirondac"): from Hewitt's to the Lower Works and the deserted village of Adirondac on Lake Sanford; the Stillwater, the trout camp and Bloody-Moose Pond are listed but not placed. Walk today: the McIntyre furnace to Henderson Lake.*
- *Torrey's Five Days on Mount Mansfield (The Foot-path Way, a July before 1892): the Summit House, the Nose, the crest to the Chin, the road among the thrushes, and down to Smugglers' Notch. Walk today: the Long Trail from the top of the toll road to the Chin.*
- *Torrey's Spring on the Chattanooga Ridges (Spring Notes from Tennessee, 1896): Missionary Ridge, Lookout's western bluffs and the Point, and a week on Walden's Ridge. Walk today: the Bluff Trail, Sunset Rock to Point Park.*

***Also changed:** build.py now refuses a section that doesn't start and end at placed stops in order (the app draws nothing for one); tested in `test_build.py`.*

***Left out** (beyond the list above): Excursions' pieces other than A Walk to Wachusett (already free) aren't dated trips with a route; Cape Cod's 1850 and 1855 visits are folded into the book's single walk and aren't told separately.*

***Deferred:** Starr King's The White Hills, Sweetser's handbook, the early AMC guides, Headley, Murray, Stoddard and Longstreth's Adirondacks and Catskills (not on Project Gutenberg; each needs an archive.org scan checked as OCR); Torrey's A World of Green Hills (the Highlands, North Carolina and Virginia trips) and "June in Franconia"; Kephart's Our Southern Highlanders (Hazel Creek, as a place story); Drake's other trips (Tuckerman's, Lafayette, Carter Notch, Moosilauke, Chocorua); Burroughs's "Birch Browsings" (Thomas's Lake can't be identified with certainty) and "A Bed of Boughs"; the Neversink. Uncertain years: Slide (set 1885) and Torrey's Tennessee spring (set 1895) aren't dated in the text.*

***Owner:** review the 10 journeys in the app on a Pro account, then build and publish (`tools/mapbuild/README.md`, "Historical journeys").)*

### Session H03: Rocky Mountains and Continental Divide

- [x] **Map:**
  - **Isabella Bird:** *A Lady's Life in the Rocky Mountains* (1873: Estes Park, the Longs Peak ascent and her Colorado ride) (part done in v1, Session 23C)
  - **Enos Mills:** the dated trips in *The Rocky Mountain Wonderland*, *Wild Life on the Rockies* (his snow-survey crossings of the Divide), *The Spell of the Rockies*, *The Story of Estes Park* and *The Adventures of a Nature Guide*
  - **Yellowstone:**
    - Langford's *The Discovery of Yellowstone Park* (the Washburn expedition of 1870) (part done in v1, Session 23C)
    - Raynolds's *The Exploration of the Yellowstone River* (1859–60)
    - Dunraven's *The Great Divide* (1874)
    - Chittenden's *The Yellowstone National Park* (for the period roads and the context)
    - Burroughs's *Camping and Tramping with Roosevelt* (1903)
  - **Fur trade and Astorians:**
    - Irving's *The Adventures of Captain Bonneville* (1832–35) and *Astoria* (the overland Astorians, 1811–12)
    - Osborne Russell's *Journal of a Trapper* (1834–43, the 1914 edition)
    - Ferris's *Life in the Rocky Mountains*, from the original 1842–44 Western Literary Messenger serial (the later book edition isn't used)
    - Beckwourth's *Life and Adventures* (marked as a doubtful account)
- [x] **Built elsewhere, listed here too:** *The Mountain That Was God* is built in H05 (it's about Mount Rainier).
- [x] **Left out:**
  - *Your National Parks* (a park overview; quotations only)
  - *The Grizzly* (natural history)
  - the Colorado Mountain Club publications, which go to H15
  - the Robert H. Bates lead (not public domain)

**Done when:** the rest of Bird's Colorado ride, an Enos Mills Divide crossing, Bonneville's or the Astorians' route and Osborne Russell's journal are on the map.

*(Built Dec 14. **Mapped, 5 Pro journeys**, every passage checked against its text (Russell's against the 1914 scan, as OCR), stops placed from named places (OpenStreetMap's Nominatim), tiers with reasons, and a walk-it-today route for each:*

- *Isabella Bird's Ride through the Colorado Rockies (Oct. 20 – Nov. 20, 1873, Letters IX–XIII): 22 stops, about 500 miles alone on Birdie, from Estes Park to Denver, south through the snow to Colorado Springs, up the Ute Pass, by Tarryall Creek into South Park and up to the Divide (probably Boreas Pass, her "Breckenridge Pass"), down the Platte canyon to Denver, by train and stage to Green Lake, and home by Boulder and the St. Vrain. Walk today: Boreas Pass Road from Como to the Divide.*
- *Enos Mills Crosses the Divide on Snowshoes (Wild Life on the Rockies, "Colorado Snow Observer", one February in the early 1900s): Estes Park to Grand Lake and back, the cornice fall, the bear's den, the stream, the snow-slide; five stops placed, five listed only (he'd left the trail). Walk today: Flattop Mountain from Bear Lake.*
- *The Overland Astorians (Irving's Astoria, July 18, 1811 – Feb. 15, 1812): 21 stops from the Arikara village past the Black Hills and over the Bighorns, up the Wind River to the "Pilot Knobs", over Teton Pass to Henry's fort, down the Snake to the Caldron Linn, through the winter on foot to the Blue Mountains, and down the Columbia to Astoria. Listed under Rockies and Pacific Northwest. Walk today: Caldron Linn.*
- *Osborne Russell's Yellowstone Hunt, 1839 (Journal of a Trapper, ch. XXV–XXVI): 22 stops from Fort Hall by Jackson's Lake to Shoshone Geyser Basin, the Firehole and Grand Prismatic Spring, Yellowstone Lake, the Lamar and the Gardner; the Blackfoot attack at the lake, and the walk back, wounded, over the Tetons to Fort Hall. Walk today: DeLacy Creek to the Shoshone Geyser Basin.*
- *Camping with President Roosevelt in Yellowstone (Burroughs, April 1903): Gardiner, three horseback camps in the elk country to Tower Falls, then by sleigh to Norris, the Fountain Hotel and the Grand Canyon. Walk today: Lost Lake from Roosevelt Lodge, and the Tower Fall overlook.*

***Also:** Astoria is a source (Irving, 1836) and Russell's journal is the first OCR source in the collection (the 1914 Boise edition, from the Internet Archive's scan).*

***Deferred:** Bonneville (Irving, 1832–35: three years of wandering, many routes; a later session or H15); Stuart's return party of 1812–13 in Astoria (South Pass), a natural second Astorian journey; the rest of Russell's nine years (his first Yellowstone visits of 1835–38, the Secluded Valley, the Wyeth expedition of 1834); Mills's other books (The Spell of the Rockies, The Rocky Mountain Wonderland: their trips are mostly undated or single places) and The Story of Estes Park and The Adventures of a Nature Guide (not on Gutenberg); Raynolds, Dunraven's The Great Divide, Ferris's Western Literary Messenger serial and Beckwourth (not on Gutenberg; each needs a scan checked as OCR); the rest of the Washburn expedition beyond the free journey; Chittenden is used for context only. Uncertain: Mills's year, and where his crossing left the trail.*

***Owner:** review the 5 journeys in the app on a Pro account, then build and publish (`tools/mapbuild/README.md`, "Historical journeys").)*

### Session H04: California and Sierra Nevada

- [x] **Map:**
  - Clarence King's *Mountaineering in the Sierra Nevada* (Mount Tyndall in 1864, and his Whitney attempts) (part done in v1, Session 23C)
  - Whitney's *The Yosemite Book* and *The Yosemite Guide-Book* (the survey's routes and the trails of 1868–69)
  - Hutchings's *In the Heart of the Sierras*
  - Kneeland's *The Wonders of the Yosemite Valley*
  - Galen Clark's *The Yosemite Valley* and *The Big Trees of California* (the Mariposa Grove, as a place story)
  - Palmer's *The Mountain Trail and Its Message* (a 1911 Sierra Club outing, if its dates and places can be placed)
  - Jeffers's *The Call of the Mountains* (its California trips)
  - George Wharton James's *The Lake of the Sky* (Tahoe trips)
  - Stevenson's *The Silverado Squatters* (1880, Mount St. Helena)
  - Mary Austin's *The Land of Little Rain* (Owens Valley and the desert edge, as a place story) and *The Flock* (the sheep routes)
- [x] **Built elsewhere, listed here too:** *The California and Oregon Trail* is Parkman's *The Oregon Trail* under another title, built in H08.
- [x] **Left out:**
  - *Indians of the Yosemite Valley and Vicinity* (an ethnography by an outsider, not a journey)
  - *California Romantic and Beautiful* (description; quotations only)
  - *In and Out of the Old Missions of California* (mission visits; considered for H14's El Camino Real only if it adds dated travel)
  - the Sierra Club Bulletin, which goes to H15

**Done when:** King's Whitney attempts and a Yosemite trail as Whitney's guide gave it are on the map, and Stevenson's Mount St. Helena shows as a place story.

*(Built Dec 14. **Mapped, 4 Pro journeys**, every passage checked against its text (Whitney's guide against the 1869 scan, as OCR, with the figures checked against the 1870 scan too), stops placed from named places (OpenStreetMap's Nominatim), tiers with reasons, and a walk-it-today route for each:*

- *Clarence King's First "Mount Whitney" (1871, ch. XIII): by stage from Carson down the east side to Lone Pine, and up with Paul Pinson to a summit in the clouds that was really Mount Langley. Walk today: Cottonwood Lakes and New Army Pass to Mount Langley.*
- *Clarence King Climbs the True Mount Whitney (September 1873, ch. XIII): from the Tule River country by the Hockett Trail and the Kern Plateau, snowbound under the 1871 peak, then up the west side with Knowles. Walk today: Guitar Lake to the summit.*
- *The Mariposa Trail to Yosemite, as the 1869 Guide-Book Gave It (Whitney, ch. III): Mariposa, White and Hatch's, Clark's ranch and the Big Trees, Empire Camp, Westfall's, Inspiration Point and the descent into the Valley. A route description, not one dated trip. Walk today: Tunnel View to Old Inspiration Point.*
- *The Silverado Squatters on Mount Saint Helena (Stevenson, May–July 1880), as a place story: the Vallejo ferry, Calistoga, the Petrified Forest, Schram's vineyard, the Toll House, the Silverado mine and its bunkhouse, the sea fogs. Walk today: the Stevenson Memorial Trail to the Silverado monument and the summit.*

***Deferred:** Whitney's The Yosemite Book (1868; its routes are the guide's) and the guide's Mono trail excursion to Soda Springs and Mount Dana (a good second journey); King's 1864 attempts on Whitney from the Kern side (ch. V–VI), and the rest of the book's chapters ("Merced Ramblings", "Shasta Flanks"); Hutchings's In the Heart of the Sierras, Kneeland, Galen Clark's books, Palmer and Jeffers (not on Gutenberg; each needs a scan checked as OCR); George Wharton James's The Lake of the Sky (on Gutenberg, a Tahoe guide; its trips need dates); Mary Austin's The Land of Little Rain (on Gutenberg, a place story to build) and The Flock (not on Gutenberg). Uncertain: which canyon King climbed in 1871, and his exact line in 1873.*

***Owner:** review the 4 journeys in the app on a Pro account, then build and publish (`tools/mapbuild/README.md`, "Historical journeys").)*

### Session H05: Pacific Northwest

- [x] **Map:**
  - Winthrop's *The Canoe and the Saddle* (1853, Puget Sound over Naches Pass to The Dalles)
  - Williams's *The Mountain That Was God* (the historic Rainier ascents, such as Stevens and Van Trump in 1870) and *The Guardians of the Columbia* (Hood, Adams and St. Helens)
  - Lyman's *The Columbia River* (only where it describes dated travel)
  - *The Journal of John Work* (Hudson's Bay Company brigades of the 1820s and 1830s, from a pre-1931 edition, once one is confirmed)
- [x] **Built elsewhere, listed here too:**
  - *The Oregon Trail* is built in H08.
  - *The Journals of Lewis and Clark* are built in H09, including their Columbia River section.
- [x] **Left out:**
  - *The Bridge of the Gods* (fiction)
  - *Myths and Legends of the Pacific Northwest* (the nations' stories, not journeys, and not ours to map)
  - Mazama and The Mountaineer, which go to H15

**Done when:** Winthrop's crossing of Naches Pass and the 1870 Rainier ascent are on the map.

*(Built Dec 14. **Mapped, 2 Pro journeys**, every passage checked against its text (Winthrop against the Internet Archive's scan of the 1863 fifth edition, as OCR), stops placed from named places (OpenStreetMap's Nominatim), tiers with reasons, and a walk-it-today route for each:*

- *The Canoe and the Saddle: over Naches Pass to The Dalles (Winthrop, the last ten days of August 1853, ch. II–XIII): by Klallam canoe from Port Townsend down the Sound to Fort Nisqually, with Loolowcan through the forest past the road-makers and over Naches Pass, down the Naches to Wenas, alone to the Ahtanum mission, then with Ferdinand through a night of storm to cross the Columbia at sunset on August 31. Only the last two days are dated in the book; the others are counted back from them. Walk today: Government Meadow to Naches Pass.*
- *The First Ascent of Mount Rainier (Stevens and Van Trump, August 1870, from Williams's "The Climbers"): over the Tatoosh with Sluiskin, the camp above Sluiskin Falls, past Gibraltar to Peak Success on August 17, and the night in the crater's steam cave. Walk today: the Skyline Trail from Paradise to the Stevens-Van Trump monument.*

***Deferred:** Williams's The Guardians of the Columbia (on Gutenberg; its Hood, Adams and St. Helens ascents are retold, so each needs its dates and route checked); Lyman's The Columbia River (on Gutenberg; mostly history, its dated travel still to be found); The Journal of John Work (no pre-1931 edition confirmed yet). Stevens's own account, "The Ascent of Takhoma" (Atlantic Monthly, November 1876), is public domain but not on Gutenberg; a scan checked as OCR would give the approach from Yelm and Bear Prairie. Uncertain: where Winthrop's unplaced camps were (Montgomery's, the road-makers, Sowee's prairie, McClellan's camp) and which Tatoosh summit Stevens and Van Trump crossed.*

***Owner:** review the 2 journeys in the app on a Pro account, then build and publish (`tools/mapbuild/README.md`, "Historical journeys").)*

### Session H06: Southwest, Grand Canyon and Desert Treks

- [x] **Map:**
  - **The Colorado River:**
    - Powell's *The Exploration of the Colorado River and Its Canyons* (1869, by boat)
    - Dellenbaugh's *A Canyon Voyage* (1871–72, the second expedition)
    - Dellenbaugh's *The Romance of the Colorado River* (for the context and the earlier parties)
  - **The Grand Canyon:** George Wharton James's *The Grand Canyon of Arizona: How to See It* and *In and Around the Grand Canyon* (the rim-to-river trails as they were around 1900, such as Bright Angel, Hance and Grandview) (part done in v1, Session 23C)
  - **The desert:** James's *The Wonders of the Colorado Desert*, Manly's *Death Valley in '49* (handled with the care of a tragedy), and Van Dyke's *The Desert* (as a place story; its places are vague, so low confidence)
  - **Zane Grey's own trips:** *Tales of Lonely Trails* (1913, Rainbow Bridge, and others) and *The Last of the Plainsmen* (1907, the North Rim with Buffalo Jones)
  - **Lummis:** *A Tramp Across the Continent* (1884, Ohio to Los Angeles on foot), *The Land of Poco Tiempo* and *Some Strange Corners of Our Country* (New Mexico places)
- [x] **Built elsewhere, listed here too:** *The Land of Little Rain* is built in H04.
- [x] **Left out:**
  - *The Desert Trail* (fiction)
  - the Charles G. D. Roberts lead (not found)
  - *The Enchanted Desert* (not confirmed as a pre-1931 work by Julius Stone; mapped only if it's confirmed)
  - *The Indians of the Painted Desert Region* (ethnography by an outsider)
  - *The Cliff Dwellers of the Mesa Verde* (an excavation that removed the Pueblo peoples' ancestral belongings; not presented as a journey)

**Done when:** Powell's 1869 river route, the Hance trail and James's other Grand Canyon trips, and Lummis's tramp are on the map. Lummis's tramp is split into sections, with "walk it today" where roads allow.

*(Built Dec 14. **Mapped, 3 Pro journeys**, every passage checked against its text (Lummis against the Internet Archive's scan of the 1892 first edition, as OCR), stops placed from named places (OpenStreetMap's Nominatim) and, on the rivers, from points set by hand, tiers with reasons, and a walk-it-today route for each:*

- *Powell's First Voyage down the Green and Colorado (May 24 to August 30, 1869, from Canyons of the Colorado, 1895, ch. V–XI): Green River City, Flaming Gorge, Lodore and Disaster Falls, Echo Park, the Uinta, Desolation, Gunnison's Crossing, the confluence, Cataract, the Dirty Devil, Glen Canyon, the Paria, Vasey's Paradise, the Little Colorado, Bright Angel, Separation Rapid, the Grand Wash and the Virgin. Four sections. The river lines are approximate points down the canyons, not traced from a map. Walk today: the Confluence Overlook Trail.*
- *Grand View and the Old Hance Trail, as James's Guide Gave It (The Grand Canyon of Arizona: How to See It, 1912 revised edition, ch. IX): the Grand View Hotel, the Grand View Trail to Horseshoe Mesa, Hance Canyon and the Temple of Set, Mineral Canyon, camp at the foot of Red Canyon and out by the Red Canyon (New Hance) Trail. A route description, not one dated trip. Walk today: the Grandview Trail to Horseshoe Mesa. James's Bright Angel trip was already mapped in v1.*
- *A Tramp Across the Continent: Cincinnati to Los Angeles on Foot (Lummis, September 12, 1884 to February 1, 1885): 40 stops in five sections (Ohio to Denver, Colorado, New Mexico, Arizona and the Grand Canyon, the Mojave and Cajon Pass). Dates the book doesn't give are written as months or "about". Walk today: the Barr Trail up Pikes Peak; most of his way is now highway and railroad.*

***Deferred:** Dellenbaugh's A Canyon Voyage (on Gutenberg, the 1871–72 voyage, a large second river journey) and The Romance of the Colorado River (context only); James's Bass Trail and Point Sublime trips (ch. XI–XII of How to See It, good next journeys), the Hermit road and trail (ch. X), and In and Around the Grand Canyon (not on Gutenberg; needs a scan checked as OCR); James's The Wonders of the Colorado Desert (not found on Gutenberg); Manly's Death Valley in '49 (on Gutenberg; needs the care of a tragedy); Van Dyke's The Desert; Zane Grey's Tales of Lonely Trails and The Last of the Plainsmen (both on Gutenberg); Lummis's The Land of Poco Tiempo and Some Strange Corners of Our Country. Uncertain: Lummis's exact way through Kansas and over the Sangre de Cristo, and the places of his unplaced stops; Powell's camps between the named places.*

***Owner:** review the 3 journeys in the app on a Pro account, then build and publish (`tools/mapbuild/README.md`, "Historical journeys").)*

### Session H07: Alaska and Arctic Wilderness

- [x] **Map:**
  - **Muir** (also listed under John Muir):
    - *Travels in Alaska* (the 1879, 1880 and 1890 trips, by canoe and on foot, including Glacier Bay)
    - *Stickeen* (the 1880 glacier crossing)
    - *The Cruise of the Corwin* (1881; only the landings in Alaska)
    - Young's *Alaska Days with John Muir*, used as a second source for the same trips
  - **Glacier change:** where the ice has gone back, the page shows where it stood then, against today's shoreline.
  - **Hudson Stuck:**
    - *The Ascent of Denali* (1913, the first ascent, by the Muldrow Glacier)
    - *Ten Thousand Miles with a Dog Sled*
    - *Voyages on the Yukon and Its Tributaries*
    - *A Winter Circuit of Our Arctic Coast*
  - **Mount St. Elias:** De Filippi's *The Ascent of Mount St. Elias* (1897, the Duke of the Abruzzi's party)
  - **The Gold Rush:** Adney's *The Klondike Stampede* and Heilprin's *Alaska and the Klondike* (1897–98, over the Chilkoot and White Pass; the Alaska side now, and the Canadian side with the Canada pack)
  - **Survey and travel:**
    - Spurr's *Through the Yukon Gold Diggings* (the 1896 survey)
    - Scidmore's *Alaska: Its Southern Coast and the Sitkan Archipelago* (the 1883–84 steamer route)
    - Elliott's *Our Arctic Province* (the Pribilofs and the coast)
    - the Harriman Alaska Expedition reports (1899; the landings)
    - Higginson's *Alaska: The Great Country* (only its dated travel)
- [x] **Left out:**
  - *In the Heart of the Canadian Rockies* (Canada)
  - *To the Top of the Continent* (Cook's Denali summit claim was shown to be false)
  - "The Alaskan" lead (not verified)

**Done when:** Stuck's Denali ascent and Muir's Glacier Bay trips are on the map, with the 1879 ice front shown against today's.

*(Built Dec 14. **Mapped, 3 Pro journeys**, every passage checked against its Project Gutenberg text, stops placed from named places (OpenStreetMap's Nominatim) and, on the ice and the rivers, from points set by hand, tiers with reasons, and a walk-it-today route for each:*

- *Muir Finds Glacier Bay (October 24 to about 30, 1879, from Travels in Alaska, 1915, ch. X): Hoonah, the Geikie and Hugh Miller glaciers, camp by the Pacific Glacier, the dawn on the Fairweather Range, the Carroll Glacier, and back as the fiords froze. Walk today: the Bartlett River Trail at Bartlett Cove.*
- *Alone on the Muir Glacier (July 11 to 21, 1890, ch. XVIII): the sled trip from the camp by the glacier's front to the Nunatak Islands, Hemlock Mountain, Snow Dome, Quarry Mountain, snow-blindness, the hidden crevasse and the buried forest. Most camps can't be placed, so only the start, the Nunataks and the return are drawn. Walk today: the Bartlett River Trail.*
- *The First Ascent of Denali (Stuck, March 17 to June 20, 1913, from The Ascent of Denali, 1914, ch. I–VI): Nenana, Eureka in the Kantishna, the base camp on Cache Creek, the pass onto the Muldrow Glacier, the ridge camp at 13,000 feet, Parker Pass, the Grand Basin, the camp at 18,000 feet, the summit on June 7 (Walter Harper first on top), and back by Diamond City and the rivers to Tanana. Four sections. The high camps are placed roughly on the Muldrow route. Walk today: the McKinley Bar Trail from Wonder Lake.*

*New in the app, **then and now:** a journey can carry lines showing where things stood then, drawn dashed blue over today's map, with a "Then and now" card on its page saying where each line comes from. The Glacier Bay journeys show the ice fronts of 1879, 1794 and 1890 from the U.S. Geological Survey's compilation of Glacier Bay's ice fronts (Avdievitch, Bliss and Coe, 2023, a public-domain data release), converted by `tools/historic/then/glacier_bay_ice_fronts.py`. In the journeys file it's a `thenLines` key within format 2, which older apps skip.*

***Deferred:** Muir's other Alaska trips in Travels in Alaska (the 1879 canoe voyage to the Chilcat and the Stickeen, the 1880 trip to Taylor Bay, Sum Dum and the Taku, and the 1890 camp, ch. XVI–XVII), Stickeen (1880; the dog and the crevasse on the Brady Glacier, best built with the 1880 Taylor Bay chapter), The Cruise of the Corwin's landings, and Young's Alaska Days with John Muir as a second source; Stuck's Ten Thousand Miles with a Dog Sled, Voyages on the Yukon and Its Tributaries and A Winter Circuit of Our Arctic Coast; De Filippi's The Ascent of Mount St. Elias; Adney's The Klondike Stampede and Heilprin's Alaska and the Klondike; Spurr, Scidmore, Elliott, the Harriman reports and Higginson. Uncertain: Muir's 1879 camps in the West Arm (the USGS marks the 1879 West Arm fronts as very uncertain), his 1890 camps on the upper glacier, and Stuck's high camps, placed only roughly.*

***Owner:** review the 3 journeys and the blue ice-front lines in the app on a Pro account, then build and publish (`tools/mapbuild/README.md`, "Historical journeys").)*

### Session H08: Historic Overland and Pioneer Trails

- [x] **Map:**
  - **Oregon and California trails:**
    - Parkman's *The Oregon Trail* (1846; his real route, Westport to Fort Laramie and back by the Santa Fe Trail)
    - Meeker's *Ox-Team Days on the Oregon Trail*, *The Ox Team* and *The Busy Life of Eighty-Five Years* (his 1852 crossing, and his 1906 retracing, shown together)
    - Townsend's *Narrative of a Journey Across the Rocky Mountains* (1834)
    - Farnham's *Travels in the Great Western Prairies* (1839)
    - Bryant's *What I Saw in California* (1846)
    - Knower's *The Adventures of a Forty-Niner*
    - Catherine Sager's account of 1844, from a pre-1931 printing once one is confirmed
  - **The Donner Party:** Eliza Donner Houghton's *The Expedition of the Donner Party* and McGlashan's *History of the Donner Party* (handled as a tragedy, with no "completed" on its final sections)
  - **The Santa Fe Trail:** Gregg's *Commerce of the Prairies* (1831–40), with Inman's *The Old Santa Fe Trail* and Duffus's *The Santa Fe Trail* (1930) for the context and stations
  - **Mormon and Salt Lake trails:** Lambourne's *The Pioneer Trail* (1866), with Inman and Cody's *The Great Salt Lake Trail* for the context
  - **Stage routes:** Root and Connelley's *The Overland Stage to California* (the stations), and Bowles's *Across the Continent* (1865) and *Our New West*
  - **Fort Smith to Santa Fe:** Marcy's *Thirty Years of Army Life on the Border* (the 1849 road, and the Red River in 1852)
  - **Oklahoma and Arkansas:** Irving's *A Tour on the Prairies* (1832) and Nuttall's *A Journal of Travels into the Arkansas Territory* (1819), also listed under Great Plains, Midwest and Great Lakes. Irving's tour was dropped from v1 because it can't be walked today (most of it is private land or under Keystone Lake); it's mapped only if a walkable route is found.
  - **Pattie:** *Personal Narrative* (marked as a doubtful account)
  - **Marcy's guidebook:** *The Prairie Traveler* (the period routes and their stages, and quotations on how it was done)
- [x] **Built elsewhere, listed here too:**
  - *The Adventures of Captain Bonneville* and *Astoria* are built in H03.
  - Frémont's report is built in H09.
- [x] **Left out:**
  - *Across the Plains* (Stevenson's 1879 crossing was by train)
  - *The Vigilantes of Montana* (not a journey)
  - modern compilations of emigrant diaries (their copyright can't be assumed)
- [x] **The National Historic Trails' lines** (from the NPS, if the licence allows) are the backbone where the sources agree with them.

**Done when:** Parkman's route, Meeker's 1852 crossing with his 1906 retracing, Gregg's Santa Fe Trail and Nuttall's Arkansas Territory journey are on the map.

*(Built Dec 14. **Mapped, 5 Pro journeys**, every passage checked against its Project Gutenberg text, stops placed from named places (OpenStreetMap's Nominatim), tiers with reasons, and a walk-it-today route for each. **The National Historic Trails' lines** are the backbone: the National Park Service's own maps of the Oregon, Mormon Pioneer and Santa Fe National Historic Trails (its public ArcGIS feature services, US government data), followed between stops wherever the source says the party was on the trail, and drawn as "reconstructed"; elsewhere the lines are approximate points set by hand:*

- *Parkman's Summer on the Oregon Trail (May to September 1846, from The Oregon Trail): Westport, Fort Leavenworth, the Big Blue, the Platte, the South Fork ford (June 8), Fort Laramie, out to La Bonte's Camp with the Oglala village, back on August 1, south along the Front Range to the Pueblo and Bent's Fort, and home down the Arkansas by the Santa Fe Trail and Council Grove. Four sections. Walk today: Bent's Old Fort.*
- *Ezra Meeker Crosses to Oregon (May to October 1852, from Ox-Team Days on the Oregon Trail, 1922): Eddyville, Kanesville, the Missouri crossing (May 17–18), cholera on the Platte, South Pass, Soda Springs, the Snake crossing, The Dalles and Portland, up the north side of the Platte on the Mormon Pioneer Trail's line. Walk today: the Oregon Trail Pathway at Scotts Bluff.*
- *Ezra Meeker Marks the Old Trail (March 1906 to November 1907, same book): from The Dalles east, town by town and stone by stone, to South Pass (the stone he cut himself, June 1906), Independence Rock on July 4, Fort Laramie, Scott's Bluff, Kearney and Omaha, then by road to Indianapolis and Washington. Four sections. Each journey's page names the other, so the two are read together. Walk today: around Independence Rock, as Meeker walked it.*
- *Gregg's Last Return on the Santa Fe Trail (April 4 to May 11, 1838, from Commerce of the Prairies, part 2, ch. XVI): Santa Fé, Ocaté Creek, the Cimarron valley and the night raid, the Arkansas ford and Independence, by the Cimarron Route. Walk today: the Santa Fe Companion Trail in the Cimarron National Grassland.*
- *Nuttall's Year in the Arkansa Territory (January 1819 to January 1820): Arkansas Post, the Cadron, the garrison at Belle Point, the Red River, the Osage salt works on Grand River, the trading houses at the Verdigris, the lost land journey, and back down the river to Point Chicot. Four sections. Walk today: Belle Point at Fort Smith National Historic Site.*

*New in the tools: `nht.py` in the session scratch work turns the trails' lines into a network and finds the way along it between two stops; the journey files keep only the resulting points, so nothing else is added to the repo.*

***Deferred:** Gregg's first crossing (1831, in part 1 of the Thwaites reprint, which isn't on Project Gutenberg; needs a scan checked as OCR) and his 1839 Fort Smith to Santa Fé journey up the Canadian (ch. XVII–XIX of part 2, a good next journey, with his 1840 return in ch. XXIV); Meeker's The Busy Life of Eighty-Five Years (on Gutenberg; a second source for both trips) and The Ox Team; Townsend, Farnham, Bryant, Knower and Catherine Sager; the Donner Party (Houghton and McGlashan, to be handled as a tragedy); Inman, Duffus, Lambourne, Cody, Root and Connelley, and Bowles; Marcy's Thirty Years of Army Life on the Border and The Prairie Traveler; Irving's A Tour on the Prairies (still no walkable route found); Pattie. Uncertain: Parkman's camps in the mountains with the village and on the Front Range, Meeker's 1852 camps (he gives few dates), Gregg's Cimarron camp, and Nuttall's land journey west of the Verdigris in August and September 1819, which isn't drawn.*

***Owner:** review the 5 journeys in the app on a Pro account, then build and publish (`tools/mapbuild/README.md`, "Historical journeys").)*

### Session H09: Early American Exploration Expeditions

- [x] **Map:**
  - **Lewis and Clark:** the Thwaites *Original Journals* (1904–05), with Biddle's 1814 *History*. The whole route out and back, 1804–06, is split into sections, with the Lolo Trail crossing (1805) first. (part done in v1, Session 23C)
  - **Pike:** the 1806–07 expedition (the Pikes Peak attempt, the Colorado mountains, and the Rio Grande)
  - **Long's expedition:** Edwin James's *Account of an Expedition from Pittsburgh to the Rocky Mountains* (1820, including the first recorded ascent of Pikes Peak)
  - **Frémont:** the 1842 and 1843–44 expeditions, from the 1845 *Report*
  - **On the rivers:**
    - Bradbury's *Travels in the Interior of America* (1809–11, up the Missouri)
    - Maximilian of Wied's *Travels in the Interior of North America* (1832–34, by Missouri River steamboat)
    - Ives's *Report Upon the Colorado River of the West* (1857–58)
  - **The Southwest:** Macomb's *Report* (1859, to the junction of the Green and Grand) and Emory's *Boundary Survey* (1849–55, the US side)
  - **The Southeast:** Bartram's *Travels* (1773–77; also listed under Southern United States and Florida)
  - **The upper Mississippi and Great Lakes:** Carver's *Travels Through the Interior Parts of North America* (1766–67) and Hennepin's *A New Discovery* (1680; the 1698 English edition). Both are marked as doubtful accounts.
  - **Henry and Thompson:** Coues's edition of *The Journals of Alexander Henry and David Thompson* (only the US parts: the Red River, Montana and Idaho; the rest goes with the Canada pack)

**Done when:** Lewis and Clark's whole route out and back is on the map in sections with daily stops, and Long's expedition shows the 1820 Pikes Peak ascent.

*(Built Dec 14. **Mapped, 9 Pro journeys**, every passage checked against its Project Gutenberg text, tiers with reasons, and a walk-it-today route for each:*

- ***Lewis and Clark, out and back, with a stop for every camp** (the captains' own entries in Thwaites's Original Journals; 506 stops, 450 on the line). Each day's camp is placed from Robert N. Bergantino's campsite locations, published by the National Park Service, and the line between camps follows the NPS map of the expedition's route ("reconstructed"); a few stretches the route map doesn't reach are drawn straight between camps ("approximate"). Several days at one camp are merged into one stop. On days the captains were apart in 1805 the line follows the main party, and the other captain's camp is listed, unplaced. Six journeys:*
  - *Up the Missouri (May 14, 1804 to April 6, 1805): Camp Dubois to Fort Mandan, 134 camps in four sections. Walk today: Spirit Mound.*
  - *To the Pacific (April 7, 1805 to March 22, 1806): Fort Mandan, the Great Falls, the Three Forks, over the Divide, the Lolo Trail, down the Columbia and the winter at Fort Clatsop, 208 stops in seven sections. Walk today: Lemhi Pass.*
  - *Homeward over the Mountains (March 23 to July 3, 1806): up the Columbia, Camp Chopunnish and back over the Lolo Trail to Travelers' Rest, in three sections. Walk today: Fort Clatsop.*
  - *Lewis's Return by the Marias and Clark's Return by the Yellowstone (July 3 to August 12, 1806): the two parties apart, each its own journey of three sections, meeting again on the Missouri. Walks today: Giant Springs at Great Falls, and Pompeys Pillar.*
  - *Down to St. Louis (August 12 to September 26, 1806), in two sections. Walk today: the Katy Trail at St. Charles.*
  - *The v1 journey of the Lolo Trail crossing is kept as it was, as the closer look at that stretch.*
- ***Long's expedition of 1820** (Edwin James's Account, Thwaites's reprint, vols. 15 and 16), in three journeys. James's longitudes were well off, as Thwaites notes, so most camps are approximate:*
  - *Up the Platte to the Mountains (June 6 to July 12): Engineer Cantonment, the Pawnee Loup village, up the north side of the Platte (drawn along the Mormon Pioneer Trail's line on the same bank) to the forks, up the South Platte to the first sight of the mountains on June 30, and south past Denver's site and over the divide, 20 stops in four sections. Walk today: Waterton Canyon.*
  - *Pikes Peak and the Arkansas (July 13 to 24): the boiling spring at Manitou, **the summit on July 14, the first recorded ascent**, the Royal Gorge, and down the Arkansas to the parting, in three sections. Walk today: the summit of Pikes Peak.*
  - *Down the Canadian (July 24 to September 13): Long's ten men south to the Purgatoire and down the river they took for the Red, to the Arkansas and Belle Point; only 5 of its 9 stops are placed. Walk today: Belle Point.*

***Deferred:** Bell's party down the Arkansas (July 24 to September 9, 1820, vol. 16 ch. IX–XIV; a good next journey) and the 1819 voyage up the Missouri in the Western Engineer (vols. 14–15); Pike (Coues's 1895 edition is on Gutenberg, vols. 1–3 as 43774–43776; the 1806–07 Arkansaw journey and the Pikes Peak attempt are in vol. 2, the best next journey); Frémont's Report (on Gutenberg as 9294); Maximilian (Thwaites's reprint, on Gutenberg) and Bradbury (not found on Gutenberg yet); Ives, Macomb and Emory; Bartram (with H11); Carver and Hennepin, to be marked doubtful; Henry and Thompson (the US parts). Uncertain: the Long camps between the Platte's forks and the mountains, and Long's whole route between the Purgatoire and the Antelope Hills, which is drawn by hand.*

***Owner:** review the 9 journeys in the app on a Pro account, then build and publish (`tools/mapbuild/README.md`, "Historical journeys"). The Bergantino campsite layer has no licence terms stated; see `docs/permissions.md`.)*

### Session H10: Great Plains, Midwest and Great Lakes

- [x] **Map:**
  - Muir's *The Story of My Boyhood and Youth* (Fountain Lake and Hickory Hill farms in Wisconsin, and his walks from them, as a place story; also listed under John Muir)
  - Twain's *Life on the Mississippi* (the 1882 river trip, by boat)
  - Chambers's *The Mississippi River and Its Wonderful Valley* (his upper Mississippi canoe trip, if its dates and places hold up)
  - Stewart Edward White's *The Forest* (only its US trips, if any are confirmed)
  - Curwood's *The Great Lakes* (only its dated travel, if any)
  - Eastman's *Indian Boyhood* (his own account, in his words, only where he describes travel; his family's flight after the 1862 Dakota War is a memorial, not a hike)
- [x] **Built elsewhere, listed here too:**
  - Irving's *A Tour on the Prairies* and Nuttall's *Journal* are built in H08.
  - *The Adventures of a Nature Guide* is built in H03.
- [x] **Left out:**
  - *The Silent Places* (fiction)
  - *The Land of Footprints* (Africa)
  - *The Long Labrador Trail* (Canada; for the Canada pack)
  - *The Story of the Great Lakes* (a history, not a journey)
  - *The Indian Today* and *Indian Scout Talks* (not journeys)
  - the "Song of the Prairie" lead

**Done when:** Muir's boyhood places and Twain's 1882 river trip are on the map.

*(Built Dec 14. **Mapped, 2 Pro journeys**, every passage checked against its Project Gutenberg text, tiers with reasons, and a walk-it-today route for each:*

- *Twain Goes Back to the River (April and May 1882, from Life on the Mississippi, ch. XXII–LX): from St. Louis down past Chester, Cairo, Hickman, New Madrid, Memphis, Helena, the vanished Napoleon, Vicksburg, Natchez and Baton Rouge to New Orleans; meeting Horace Bixby and back up in his City of Baton Rouge; then up past Hannibal, Keokuk, Muscatine, Dubuque and La Crosse to St. Paul. 21 stops in four sections, dated by month, since Twain gives no days. The line follows Natural Earth's public-domain line of the Mississippi ("reconstructed"), routed between stops like the trail lines in H08. Walk today: Hannibal, from the Boyhood Home up Cardiff Hill.*
- *Muir's Wisconsin Boyhood (1849 to 1863, from The Story of My Boyhood and Youth, ch. II–VIII), as a place story: Scotland and Buffalo unplaced, then Milwaukee, Kingston, Fountain Lake Meadow and the lake, Portage, the Fox River meadows, Hickory Hill (placed from the book's "nine miles south of the Hickory Hill home" to Pardeeville), Pardeeville, the 1860 State Fair in Madison, Prairie du Chien, the University and the last view from above Lake Mendota. 14 stops in three sections. Walk today: John Muir Memorial County Park, on Fountain Lake (Ennis Lake).*

***Deferred:** Chambers, White's The Forest, Curwood's The Great Lakes and Eastman's Indian Boyhood, each only if a dated US journey turns up in it; Muir's walks out from the farms, which the book describes without places. Uncertain: where on the hill Hickory Hill's house stood, and Twain's exact days.*

***Owner:** review the 2 journeys in the app on a Pro account, then build and publish (`tools/mapbuild/README.md`, "Historical journeys").)*

### Session H11: Southern United States and Florida

- [x] **Map:**
  - Bartram's *Travels* (from H09, with its Southern stops filled in here)
  - Torrey's *A Florida Sketch-Book* (also listed under Appalachian Mountains and Eastern United States)
  - **Olmsted's journeys through the South:** *A Journey in the Seaboard Slave States* (1853), *A Journey Through Texas* (1854) and *A Journey in the Back Country* (1854; *The Cotton Kingdom* is their 1861 condensation, used only to cross-check)
    - These are journeys on horseback through a slave society. They're presented with that context, from the passages that describe the land and the route, and never lightly.
  - Barbour's *Florida for Tourists, Invalids, and Settlers* and Davidson's *The Florida of Today* (the routes and places travellers used then)
- [x] **Built elsewhere, listed here too:**
  - Muir's Thousand-Mile Walk is built in H01.
  - *Our Southern Highlanders* is built in H02.
- [x] **Left out:**
  - *The Seminole Indians of Florida* (a government ethnography, not a journey)
  - *The Gulf and Inland Waters* (naval history)
  - the "In the Everglades" and Frank Stoneman leads, until verified

**Done when:** Bartram's Southern travels and Olmsted's Texas journey are on the map.

*(Built Dec 14. **Mapped, 4 Pro journeys**, every passage checked against its Project Gutenberg text, tiers with reasons, and a walk-it-today route for each, except the Cherokee and Creek-and-Gulf lines which share the Bartram Trail and a Pensacola walk as noted:*

- *Bartram in Florida, 1774 (Travels, Part II, ch. I–VIII): Savannah by sea to Frederica, up the St. Johns by the Cow-ford and Picolata to Mount Royal and Six Mile Springs, west to Cuscowilla and the Alachua savanna, on to Talahasochte and the Manatee Spring, and back to the isle Edelano. 11 stops in three sections, dated by year. Every segment is "approximate": the St. Johns and the old trading paths aren't traced. Walk today: La Chua Trail on Paynes Prairie.*
- *Bartram in the Cherokee Mountains, 1776 (Part III, ch. I–III): Charleston (April 22), Silver Bluff, Augusta, Fort Prince George Keowe and Cowe. 5 stops, 2 sections. Walk today: the Bartram Trail near Warwoman Dell, Georgia.*
- *Bartram to the Creeks, Mobile and the Mississippi, 1776 to 1777 (Part III, ch. IV–VII): Augusta, Apalachucla, Taensa on the Mobile River, Pensacola, Manchac and Point Coupee. 6 stops, 2 sections. Walk today: Pensacola's old town, Plaza Ferdinand VII to Seville Square.*
- *Olmsted Across Texas, 1854 (The Cotton Kingdom, vol. 2, ch. I): Nacogdoches, Crockett, Caldwell, Manchaca, the Guadalupe, Houston, the Sabine and the Big Woods of Louisiana. 8 stops in two sections, dated by year, with the slavery context in the journey's notes and no cruel scenes quoted. Walk today: Nacogdoches, from the Old Stone Fort.*

***Deferred:** Olmsted's three original volumes (A Journey Through Texas, the Seaboard Slave States and the Back Country) aren't on Project Gutenberg, so the Texas journey uses The Cotton Kingdom's condensation of the Texas trip (only its eastern half and the way back east); the full Texas route, the Seaboard and the Back Country journeys need the original books from an Internet Archive scan (OCR check). Torrey's A Florida Sketch-Book, Barbour's Florida for Tourists and Davidson's The Florida of Today (the last two weren't found on Gutenberg; Brinton's A Guide-Book of Florida and the South, #53130, is a possible stand-in). Uncertain: Bartram's dates after April 1776 and the exact places of Mount Royal, Talahasochte, Keowe, Apalachucla, Taensa and Manchac; the Olmsted trip's dates.*

***Owner:** review the 4 journeys in the app on a Pro account, especially the Olmsted context text, then build and publish (`tools/mapbuild/README.md`, "Historical journeys").)*

### Session H12: Hawaii

- [x] **Map:**
  - Isabella Bird's *Six Months in the Sandwich Islands* (1873: Kīlauea, the Mauna Loa summit, Waipiʻo and her rides)
  - Twain's Hawaii chapters in *Roughing It* (1866: Kīlauea and the ride around the island)
  - early Kīlauea and Mauna Loa reports and Hawaii National Park guides (1916–1930), once found
- [x] Hawaiian place names are written with their diacritics. The pages respect sacred and restricted places: no "walk it today" where access is closed or unwelcome.
- [x] **Left out:**
  - *The Hawaiian Islands* (Jarves; a history)
  - *Natural History of Hawaii* (not a journey)
  - the "Hawaiian Yesterdays" lead (attribution not verified)

**Done when:** Bird's Mauna Loa ascent and her Kīlauea visit are on the map.

*(Built Dec 15. **Mapped, 5 Pro journeys**, every passage checked against its Project Gutenberg text, tiers with reasons, Hawaiian names with their diacritics in the app (the passages keep the authors' spellings), and a walk-it-today route for each that goes only where visitors are welcome:*

- *Bird Rides to Kīlauea, 1873 (The Hawaiian Archipelago, Letter V): Hilo, the forest, the pāhoehoe, the Half Way House, the crater-house, the caldera floor and the brink of Halemaʻumaʻu, January 30–31. 9 stops in two sections. Walk today: the Crater Rim Trail from the Kīlauea Visitor Center to Kūpinaʻi Pali (Waldron Ledge), seen from the rim; the floor collapsed in 2018 and Halemaʻumaʻu is Pele's home.*
- *Bird's Ride to Waipiʻo, 1873 (Letters X–XI): Onomea, the Hakalau gulch, the pali at Laupāhoehoe, the Hāmākua uplands, Waipiʻo, Halemanu's house and Hiʻilawe Falls, then the flood ride home across the Hakalau and the Scotchman's gulch (not placed). 13 stops in three sections, dated by month. Walk today: the Waipiʻo Valley Lookout only, since the county has closed the valley road to visitors since 2022 and the floor is private land.*
- *Bird Climbs Mauna Loa, 1873 (Letter XXIX): the crater-house, Halemaʻumaʻu, Reid's ranch at ʻĀinapō, the timber line, the ʻaʻā stream, the rim of Mokuʻāweoweo (June 6–7), Kapāpala and the lone ride back across the lava. 9 stops in three sections. The line up the mountain follows the ʻĀinapō Trail from OpenStreetMap (credited), "reconstructed". Walk today: the ʻĀinapō Trail to the cabin at Halewai, with Kapāpala Ranch gate registration and the state's cabin permit noted.*
- *Twain from Kona to Kīlauea, 1866 (Roughing It, ch. LXIX–LXXVI): Kailua, the Kona upland trail, Kealakekua Bay, Hikiau Heiau, Puʻuhonua o Hōnaunau and its lava cascade, Kaʻū (not placed), the Volcano House, the lookout house, the North Lake, and the ride round the island to Kawaihae (not placed). 12 stops in two sections, dated by year. Walk today: Puʻuhonua o Hōnaunau and the 1871 Trail.*
- *Twain on Haleakalā, 1866 (ch. LXXVI): ʻĪao Valley, a camp on the lower slopes and dawn on the summit. 4 stops. Walk today: the Pā Kaʻoao Trail from the Haleakalā Visitor Center.*

*Both authors' attitudes to Hawaiians are named in each journey's notes, and the passages are chosen for the places, not their judgments.*

***Deferred:** the early Kīlauea and Mauna Loa reports and the Hawaii National Park guides (1916–1930) weren't found on Project Gutenberg (Ruhle's Haleakalā guide there is from 1959); they need Internet Archive or HathiTrust scans (OCR check). Bird's other Hawaiʻi trips could follow later: Waimanu (Letter XVI, while the Waipiʻo road and the Waimanu trail stay closed), Puna (XXVII), Kona (XXX), Kauaʻi's Hanalei (XXIII) and Maui (XXIV). Twain's Oʻahu ride to the Nuʻuanu Pali (ch. LXIV–LXV). A new lead: Nordhoff's Northern California, Oregon, and the Sandwich Islands (1874, Gutenberg #13222). Uncertain: the 1873 trail line from Hilo, Bola-Bola's house, Reid's ranch at ʻĀinapō, Twain's Kaʻū landing and his camp on Haleakalā.*

***Owner:** review the 5 journeys in the app on a Pro account, especially the walk-it-today notes for Waipiʻo and Mauna Loa, then build and publish (`tools/mapbuild/README.md`, "Historical journeys").)*

### Session H13: Camping, Tramping and General Wilderness Travel

Most of this category is manuals, not journeys, so it adds more passages than routes.

- [x] **Map:**
  - Stewart Edward White's *The Mountains* (1904, a summer pack trip through the Sierra)
  - Nessmuk's Adirondack canoe cruises, where *Woodcraft* describes them (his Forest and Stream letters go to H15)
- **Deferred:** White's *The Cabin* (a Sierra summer, as a place story): not on Project Gutenberg (below).
- [x] **"How they did it":** short passages from the manuals, linked to the journeys they suit, such as Nessmuk on a light canoe for the Adirondack trips. The manuals are White's *Camp and Trail*, Kephart's *Camping and Woodcraft*, Nessmuk's *Woodcraft*, Beard's handbooks, Seton's woodcraft books, Cave's scout books, Evans's *The Camper's Own Book* and the Beards' *On the Trail*.
  - Each is marked as history, with the Leave No Trace note.
  - In the app, this category lists White's and Nessmuk's journeys and the journeys that carry these passages.
- [x] **Built elsewhere, listed here too:** *The Forest* was deferred in H10 and stays out (below).
- [x] **Left out:**
  - *The Outdoor Girls* (fiction)
  - Hornibrook's *Camp and Trail* (1897, Gutenberg #13946: "A Story of the Maine Woods", a boys' novel, so fiction)
  - *The American Boys' Book of Bugs, Butterflies and Beetles* (not about travel)

**Done when:** White's Sierra pack trip is on the map and three journeys show "How they did it" passages.

*(Built Dec 15. **Mapped, 2 Pro journeys**, every passage checked against its Project Gutenberg text:*

- *White's Pack Trip from the Coast to the High Sierra (The Mountains, 1904): up the Cold Spring Trail out of Santa Barbara, camp at Mono Cañon, Madulce and the Cuyama, eight days across the San Joaquin Valley ("the Inferno", not placed), then Glacier Point, the log bridge on Granite Creek, the Tunemah Trail, Granite Basin, the Giant Forest, Farewell Gap, the golden trout of Volcano Creek, Mount Whitney and the cow camp at Monache Meadows. 14 stops in two sections. The book gives no year (shown as "a summer before 1904") and its chapters mix story and essays, so the Sierra stops are ordered by place, north to south, which the prospector's advice in ch. XIII supports. Its notes say the Tenderfoot is a composite, as White's preface does. Walk today: the Cold Spring Trail from the trailhead to East Camino Cielo, from OpenStreetMap.*
- *Nessmuk's Cruise in the Susan Nipper, 1881 (Woodcraft, ch. IV and IX): from the Forge House up the Fulton Chain to a week on Raquette Lake, Forked Lake, the Raquette River and Long Lake, where he fell sick at Mitchell Sabattis's, then back to the Forge House; 206 miles of a planned 600. The line follows the usual canoe route between the places he names, the same lakes and carries the Northern Forest Canoe Trail uses. Walk today: the Bald Mountain fire tower above the Fulton Chain.*

***How they did it:** a new part of the journeys file (`how`, within format 2: older apps skip it), checked by `build.py` against its own manual, and a card on the journey page after the stops, with the history-not-advice note. A journey with passages is listed under Camping too. Four journeys have one: Nessmuk on a light canoe (Burroughs in the Adirondacks), Nessmuk on carries (Thoreau's Allagash), White on cooking with a pack horse (King's true Whitney) and the Beards on a woman's outfit (Isabella Bird on Longs Peak, free, so a Free account sees the card).*

***Deferred:** White's The Cabin and Kephart's Camping and Woodcraft aren't on Project Gutenberg (Internet Archive scans, OCR check); Seton's woodcraft books, Cave's scout books and Evans's The Camper's Own Book weren't found there either. Kephart's passages suit a Smokies journey, which would come from Our Southern Highlanders (Gutenberg #31709). The Forest (Gutenberg #9376) is a Canadian canoe trip, for the Canada pack. Nessmuk's 1880 cruise in the Nessmuk and his St. Regis cruise are in Woodcraft only as lists of lakes; his Forest and Stream letters go to H15. Uncertain: the year of White's trip, Mono Cañon's camp, the path across the San Joaquin Valley, and where Ed Bennett's hotel stood on Raquette Lake.*

***Owner:** review the 2 new journeys on a Pro account and the "How they did it" card on Bird's Longs Peak page, then build and publish (`tools/mapbuild/README.md`, "Historical journeys").)*

### Session H14: Historic routes

**Goal:** the routes in `Historic_trails.md` section 14 that the category sessions didn't already cover, from the sources found so far. They're listed in the app under "Historic Routes", and under any category their sources belong to.

- [x] *(Parts 1 and 2, Dec 15; the rest deferred with reasons, below)* Map the remaining routes, using the National Historic Trails lines where the licence allows. Examples include the Natchez Trace, the Wilderness Road, the Great Wagon Road, the Old Spanish Trail, the Bozeman Trail, the cattle trails, El Camino Real, the Anza Trail and the historic ascent routes on Rainier, Hood, Whitney, Katahdin and Denali.
- **On hold (owner, Dec 15):** presenting the Trail of Tears and the other removals as memorials (see the content rules): delayed to a future point while the owner considers the sensitive nature of including them; nothing is built for them until then.

**Done when:** every route in section 14 is on the map, deferred with a reason, or handled as a memorial.

*(Part 1, Dec 15. **Routes already mapped:** 37 journeys from earlier sessions are now listed under "Historic Routes" too, covering 15 of the 58 routes: the Oregon Trail (Parkman, both Meeker journeys), the Santa Fe Trail (Gregg), Lewis and Clark (all seven), Muir's Thousand-Mile Walk and his Sierra journeys, Lummis, Bartram, Powell, Washburn, Long, and the Rainier, Whitney, Katahdin, Denali and Grand Canyon routes.*

*- **New, 1 Pro journey:** Twain by Overland Stage, 1861 (Roughing It, ch. II–XXI), for the Pony Express Trail: St. Joseph to Carson City in twenty days, 16 stops in three sections (the pony rider and the forty-mile desert not placed), along the National Park Service's Pony Express National Historic Trail line (its public ArcGIS service, US government data), drawn as "reconstructed". Its notes say Twain writes about Native people with contempt in these chapters. Walk today: Mormon Flat to Big Mountain Pass.*

#### Sources found for part 2

Bryant's What I Saw in California (the California Trail, the Hastings Cutoff and the Truckee route, 1846), Gregg's 1839 Fort Smith to Santa Fé journey (the Santa Fe–Fort Smith routes; deferred in H08, its text already checked), Filson's Boone narrative (1784; the Wilderness Road and Cumberland Gap), Stuck's Ten Thousand Miles with a Dog Sled (the Iditarod), Pike's expeditions in Coues's 1895 edition (Pike's routes and El Camino Real de Tierra Adentro) and Frémont's 1845 report. The NPS also publishes lines for the Old Spanish Trail, both Caminos Reales, the Anza Trail, the Trail of Tears, the Butterfield route, the Iditarod (BLM) and the Chisholm and Great Western cattle trails.

*(Part 2, Dec 15. **New, 6 Pro journeys (81 in all, 72 Pro):** Bryant to California, 1846 (What I Saw in California, 1848, the Internet Archive's scan checked as OCR; the California Trail, the Hastings Cutoff and the Truckee route, along the Park Service's California Trail line); Stuck to the Iditarod, 1911 (Ten Thousand Miles with a Dog Sled, ch. X; the BLM's Iditarod Trail line from Nikolai to Iditarod City); Boone into Kentucke, 1769–1775 (Filson, 1784; the Wilderness Road and Cumberland Gap, all approximate); Gregg up the Canadian, 1839 (Commerce of the Prairies, part 2, ch. XVII–XIX; the Santa Fe–Fort Smith route); Pike to the Rio Grande, 1806–1807 (Coues's edition, 1895; down El Camino Real de Tierra Adentro on the Park Service's line); and Frémont over the Sierra in winter, 1844 (the 1845 report). Each has a walk today. **Mapped now: 26 of the 58 routes.**)*

*- **Memorials, on hold (owner):** the Trail of Tears and the Nez Perce Trail.*
*- **Deferred, with a source to check:** the Mormon Pioneer Trail (William Clayton's journal, published 1921); the Anza Trail (Bolton's translation of Anza's and Font's diaries, 1930); the Bozeman Trail (Margaret Carrington's Absaraka, 1868, not on Gutenberg; needs a scan checked as OCR); the cattle trails, Chisholm, Western, Shawnee and Goodnight–Loving (The Trail Drivers of Texas, 1920–23; Andy Adams's Log of a Cowboy is a novel and stays out); the Gila Trail and the Mormon Battalion Trail (Emory's Notes of a Military Reconnoissance and Cooke's journal, both 1848–49 government reports, for H15); the Applegate Trail (Lindsay Applegate's account, Oregon Historical Quarterly, 1921); the Butterfield route (Ormsby's dispatches in the New York Herald, 1858, only in newspaper scans); the Old Spanish Trail (Heap's Central Route to the Pacific, 1854, covers part); the Valdez Trail and the Hayden Survey routes (government reports, for H15); Mount Hood (the Mazama journal, for H15); the Carson Trail (Frémont crossed at Carson Pass, but the emigrant road of 1848 needs its own source); the Chilkoot and White Pass trails (Klondike accounts such as Adney's The Klondike Stampede, 1900; only the US side, Dyea and Skagway to the passes, would be mapped).*
*- **Deferred, no first-hand public-domain account found yet:** El Camino Real de los Tejas, the Natchez Trace, the Great Wagon Road, the Great Indian Warpath (a network of paths, not one journey), the Bridger, Cherokee and Smoky Hill trails, the Lassen and Nobles trails, the Mojave Road, and the Hole-in-the-Rock Trail (its accounts were first published after 1930).*

### Session H15: Periodicals and government reports

**Goal:** the journeys inside `Historic_trails.md` section 15's journals, such as the Sierra Club Bulletin, Appalachia, Mazama, The Mountaineer, Colorado Mountain Club publications and Forest and Stream, and the government reports. They're listed under "Periodicals and Government Publications" and under the category of their region.

- [x] Each issue is checked one at a time: a pre-1931 issue can still carry a renewed copyright on a single article. *(Checked Dec 15: anything published in the US before 1931 is now public domain whatever its renewal, so for these issues the check is that the article itself was first printed in that issue, before 1931.)*
- [x] Start with the outings and first ascents that fill gaps the books left.

**Done when:** at least one journey each from the Sierra Club Bulletin, Appalachia and Mazama is on the map.

**Built Dec 15:** 3 new Pro journeys (84 in all, 75 Pro), listed under "Periodicals and Government Publications" and their regions, each from the Internet Archive's scan, checked as OCR:

- **Sierra Club Bulletin:** The Browns in the High Sierra, 1896 (Bolton Coit Brown, "Wanderings in the High Sierra between Mt. King and Mt. Williamson", vol. II nos. 1–2, 1897): Lucy and Bolton Brown's summer with two mules, Williamson from the west, the first ascents of Crag Ericsson and Mount Stanford and Bolton's first ascent of Mount Clarence King. Walk today: Onion Valley to Kearsarge Pass.
- **Mazama:** Mt. Hood to Mt. Jefferson on Foot, 1915 (Alfred F. Parker, vol. V no. 1, 1916): six Mazamas along the Cascade crest, the later Skyline Trail and PCT, from Government Camp to Pamelia Lake in five days. Fills part of the Mount Hood gap left in H14. Walk today: to Pamelia Lake.
- **Appalachia:** The First Winter Night at Madison Spring Hut, 1889 (Rosewell B. Lawrence, vol. V): the dedicatory winter visit to the club's first hut, with Mount Adams and Madison. Walk today: the Air Line to Madison Spring Hut.

**Deferred, with sources found:** more from these three (Helen Gompertz's "Up and Down Bubb's Creek", SCB 1897; Chapin's "First Ascent of a Glacier in Colorado" and Fay's "Through San Luis Park to Sierra Blanca", Appalachia vol. V; the Mazama outings of 1916–18 to the Three Sisters, Mount Jefferson and the Wallowas); the government reports carried over from H14 (Emory's Notes of a Military Reconnoissance and Cooke's journal for the Gila and Mormon Battalion trails, the Valdez Trail and Hayden Survey reports). Not yet searched: The Mountaineer, the Colorado Mountain Club's Trail and Timberline, Outing, Forest and Stream, Overland Monthly, National Geographic, the Park Service and Forest Service publications, and the state historical journals. Each can be added later, one journey at a time, with the same checks. Owner: publish the journeys, and look over the new ones on a Pro account.

## Version 2: new data and Guardian (Sessions D01–D07)

**Added Dec 15 (owner):** these come after the Historical Hikes sessions (H13–H15). They're from the owner's list of Dec 15 (`12-15-26-feature-suggestions.md`) and are in order of value: tides first. Each adds a free public data source, or an alert built on sources the app already has. The usual rules apply: check each licence before bundling and record it in `docs/permissions.md`, keep everything working offline where it can, and show where each piece of data came from and how old it is.

### Session D01: Tides for coastal hikes

**Goal:** know when a tide-limited stretch of coast is passable, offline. The Lost Coast, the Olympic coast, Acadia and the Hawaiʻi shorelines all have points you can only round at low tide, and the app has nothing on tides yet.

- [x] **Data:** NOAA CO-OPS (public domain). Bundle the tide constants for its prediction stations (about 1,200 across the US) in one small file on R2, so the phone works out the tide for any day without a connection. Reference code: ryan-lang/tides (Go, MIT), about a few hundred lines to port to Kotlin. pytides is a Python option; check its licence before using it.
- [x] **Check the phone's maths against NOAA:** for a sample of stations and dates, our high and low times and heights must match NOAA's published predictions closely.
- [x] **Start with hand-picked tide-limited sections** on curated routes, each tied to the station that suits it and the tide height it needs (from the land manager's guidance). Never treat the nearest station as right for a particular beach or headland automatically.
- [x] **On trail and route pages:** a tide card with the day's highs and lows, the station's name and distance, and the time zone. For a tide-limited section: "Passable below 3 ft: 6:10–9:40 am".
- [x] **In Good Today and the difficult-section warnings (16B):** a tide-limited section counts against a day when there's no low-tide window in daylight.
- [x] Saved with offline downloads and with a trip's days (17A), so the windows are there without signal.

**Done when:** the Lost Coast and the Olympic coast show their tide-limited sections with the right windows for a chosen day, matching NOAA's tables, in flight mode.

**Built Dec 15:**

- **The file:** `tools/mapbuild/tides.py` fetches every NOAA harmonic station's 37 constituents and datums, and every subordinate station's offsets, into one gzipped JSON file (`tides/v1/` on R2, checked by the phone once a month). It asks NOAA once a second: four at a time got the build blocked for a while. `.github/workflows/tides-yearly.yml` rebuilds and publishes it every Jan 20 (or by hand from Actions); it won't publish a file with under 95% of the live one's stations, which is what a run NOAA blocked part-way would give.
- **The maths:** `core/model` Tides.kt, ported from ryan-lang/tides (MIT; pytides wasn't needed), with `tools/mapbuild/tidepredict.py` the same in Python. Against NOAA's published highs and lows for Dec 15–17, 2026 and Jul 4–6, 2027: Shelter Cove, La Push, Boston, Honolulu and Key West within 4 minutes and 0.06 ft; Pensacola's flat once-a-day turns within 16 minutes (0.02 ft); subordinate stations (Charlestown on Boston, Kamalo Harbor on Honolulu) within 3 minutes. NOAA predicts some shallow-water stations with constituents its API doesn't list (Anchorage was 1.5 ft out), so the build checks every reference station against NOAA's own predictions for three days and leaves out any more than 0.25 ft off, or more than 20 minutes off unless its heights are within 0.1 ft (a flat turn's time hardly matters); `work/tides/check.json` lists them. The Dec 15 file has 1,251 reference and 2,236 subordinate stations in 232 kB; 59 reference stations were left out, 39 of them because NOAA publishes no predictions for them.
- **Sections:** 13, in `core/data/src/main/assets/tides/sections.json`. On the Lost Coast, the BLM's three impassable zones on Shelter Cove (9418024): Punta Gorda below 6 ft, Sea Lion Gulch to Randall Creek below 2.5 ft and Miller Flat to Gitchell Creek below 3 ft, with the BLM's 1 mph planning pace, so a window shorter than the walk isn't offered. On the Olympic coast, the NPS's ten listed restrictions on La Push (9442396), seven on the North Coast Route and three on the South Coast Route; where the park gives a range (4–6 ft) or two heights, the lowest is used. Each is placed on the trail line from the land manager's landmarks or mileages, so its position is approximate; the card quotes the land manager's description.
- **In the app:** the Tides card on trail and route pages (days ahead with ‹ ›; a route with a trip date opens on it), the nearest station's highs and lows for a trail starting by the sea, tide zones in Good Today (against the day with no daylight window long enough) and in the difficult-section warnings and navigation alerts, each day's tide zones on a split route, and the tide file fetched with every offline download. Free (safety).

### Session D02: More place names from GNIS

**Goal:** springs, waterfalls, passes and summits that OpenStreetMap lacks show up in offline search and on the map, with their source.

- [x] **Data:** the USGS Geographic Names Information System (GNIS) domestic names (public domain): official and alternate names.
- [x] **Pilot on one state first** (Colorado). Measure how many useful places it adds after removing those already in OpenStreetMap (same kind, a matching name, within a short distance), and only then run it for every state.
- [x] **Into the trail files' places** (`pois.py`), as their own source, and into the offline place search (Session 11), with alternate names searchable too.
- [x] A spring from GNIS shows "Source: USGS GNIS", and the water reports (23F) still tell hikers whether anyone has found water there recently.
- [x] **For Horizons (24B):** summit names that are missing from OpenStreetMap, alongside the Wikidata heights in `peaks_wikidata.py`. Where GNIS and OSM disagree on a name or position, list the match for review rather than guessing.
- [x] Add it to the monthly rebuild once the pilot is approved.

**Done when:** the Colorado pilot's numbers are written here, and a GNIS-only spring and a GNIS-only summit are found by search in flight mode.

**Built Dec 15 (Colorado pilot):**

- **The source:** `tools/mapbuild/gnis.py` reads each state's GNIS gazetteer (GeoPackage, with the variant names table) for four kinds: Spring, Summit, Falls and Gap (GNIS's class for passes and saddles). It skips places marked "(historical)" (a spring that's gone mustn't be offered as water), drops "(not official)" from names, and leaves out variant names the Board on Geographic Names replaced as slurs.
- **The match against OSM:** same kind (a spring may be mapped as drinking water), a matching name (case, accents, plurals, "Mt."/"Mount" and the kind's own word set aside) within 500 m (springs, falls) or 1 km (summits, passes): already in OSM, nothing added. An unnamed OSM spring within 100 m or waterfall within 150 m takes the GNIS name. Another name close by (50–200 m by kind), or the same name up to 5 km off, goes to `work/gnis/review-<state>.csv` for a person to decide; nothing is guessed. Everything else is added, then the usual near-trail rule applies (springs and waterfalls 1 km, passes 500 m, summits anywhere).
- **Colorado's numbers:** GNIS has 4,686 of these places in the state (3,214 summits, 1,064 springs, 339 gaps, 80 falls, less a few historical). 3,205 are already in OSM by name (2,915 summits, 165 passes, 78 springs, 47 falls); 8 name an unnamed OSM spring or waterfall; 153 are for review (140 summits: 106 the same name 1–5 km apart, 34 another name close by); 1,320 are new. After the near-trail rule, **371 go into Colorado's trail file: 147 springs, 148 summits, 59 passes and 17 waterfalls**. Colorado's springs go from 127 to 274, passes from 126 to 185 (OSM's waterfalls and named passes are new in the file too: 250 and 126). 357 places carry alternate names.
- **In the app:** waterfalls and passes are new place kinds (under the Views chip; an older app skips them), each GNIS place's sheet says "Source: USGS GNIS (public domain), not on OpenStreetMap", alternate names show as "Also called …" and search finds them (database 24 adds the column). GNIS springs get the water notes and water reports like any other; GNIS summits join Horizons, which reads every peak on the phone.
- **Checked in flight mode on the emulator** with the pilot file: Curie Spring and Woodland Mountain (both GNIS only) are found by search; "Browns Hills" finds Basaltic Hills.
- **Every state (approved Dec 15):** all 51 gazetteers (50 states and DC) matched against the US extract with no failures. GNIS has 114,083 of these places; 78,490 are already in OSM by name (64,156 summits, 10,319 springs, 2,722 passes, 1,293 falls), 930 name an unnamed OSM spring or waterfall, 3,043 are for review (2,427 summits, 411 springs, 128 falls, 77 passes; `work/gnis/review-<state>.csv`), and **31,620 are new before the near-trail rule: 23,218 springs, 5,497 passes, 1,888 summits and 1,017 waterfalls** (2,612 with alternate names). The most added: New Mexico (1,917 springs), Utah (1,539), California (1,379); Alaska adds the most summits (414). How many reach each trail file is known only after the full trail build.
- **In the monthly rebuild:** `monthly.sh` now runs `trails.py --all --gnis`, so the next rebuild publishes the GNIS places. A state whose gazetteer can't be fetched goes without GNIS places that month rather than stopping the build. Ship the app update first: an app from before D02 skips waterfalls and passes but would credit GNIS springs and summits to OpenStreetMap.

### Session D03: Guardian (alerts where you are)

**Goal:** a WatchDuty-style alert for the place you're in. A notification when an official warning or a new fire appears near you, without opening the app.

**Stand-alone app (owner, Dec 15):** Guardian will also be a separate app, **Ridgeline GPS: Guardian**, with more features than the version built into Outdoors, for people who want alerts where they are without a whole hiking app. Its icon is `guardian/Ridgeline Guardian Emergency Badge.png`, and it's listed as coming soon on the website next to Offroad and MTB. Build the alert engine here so the stand-alone app can reuse it; the [standalone build sheet](guardian/build-sheet.md) proposes its first sessions. See the [Guardian reference](guardian/guardian.md) for Lite, Pro and source coverage.

**Guardian Lite and Guardian Pro (owner, Dec 15):** what this session builds is **Guardian Lite**: free in Outdoors, Offroad and MTB, and in the free Guardian app. **Guardian Pro** is sold only with the Guardian app (it isn't part of Outdoors, Offroad or MTB Pro). The split (owner, Dec 15) is in `docs/pro-free-features.md` under Guardian: every official warning for where you are now is Lite, because it's safety; Pro adds saved places, a larger area, NGFS and faster checks, fire context, more alert kinds, quiet hours, history and widgets.

- When the Guardian app is on the phone, Guardian Lite in Outdoors, Offroad and MTB should be turned off, so the two don't send the same alert twice. (How the apps find each other is for the Guardian app's sessions.)
- Next to Lite's on/off setting, an **"Upgrade to Guardian Pro"** link, shown only once the Guardian app exists. Until then it stays hidden.

**Already in the app:** NIFC fire perimeters (21B), NASA FIRMS hotspots and AirNow air quality (21D), NWS weather alerts (21A), USGS stream gauges (21B), and hazard notices for Wishlist trails and the route you're following (23F). Guardian adds notifications based on where you are, from those official feeds.

- [x] **Settings → Guardian:**
  - on or off (off by default)
  - the area: how far around you to watch, 10 or 25 miles, 25 by default (larger areas are Guardian Pro)
  - which reports to be told about: NWS warnings (Red Flag Warnings, Flash Flood Warnings, Fire Weather Watches), new or growing fire perimeters, new fire hotspots, unhealthy air quality, and river gauges above flood stage
- [x] **A background check about once an hour** where you are. Decide the interval here, since it trades battery and data for speed, and measure both on a phone. Notify only for what's new since the last check, not again for the same report.
- [x] **Every notification and the Guardian screen say plainly** that Guardian isn't an official evacuation warning, and to follow local authorities and emergency alerts.
- [x] Location permission in the background is asked for only when Guardian is turned on, with the reason (add it to `docs/permissions.md` and the Play data safety form).

**Not included:**

- firefighting aircraft (little use to a hiker, and ADS-B Exchange restricts commercial use)
- evacuation zones (no national feed: each county has its own). X7 uses NWS and Cal OES. X8 expands regional coverage. Direct FEMA IPAWS access is future work in X7C.
- NGFS hotspots (NOAA's Next Generation Fire System, from the GOES satellites: a new fire within minutes, where FIRMS takes hours, but more false alarms, so announced as "possible fire"): Guardian Pro, in the Guardian app's sessions (owner, Dec 15)

**Done when:** with Guardian on, a test NWS warning and a test fire within the chosen distance each send one notification, nothing comes from outside it, and the battery cost of a day is measured on a phone.

**How it was built (Dec 15):**

- **Modules:** the rules in `:core:model` (`Guardian.kt`: what's new, what's told again, what's forgotten), the feeds in `:core:data` (`GuardianSources`), and the check, its memory, the notifications and the hourly job in a new `:core:guardian` module, so the Guardian app can reuse all of it. Settings → Guardian is in `feature/profile` (`GuardianSettings.kt`).
- **Feeds, all keyless and public:** NWS alerts by zone (the zones of 17 points across the area, looked up once per 0.05° cell and kept 90 days, then one alerts call for the three event types; polygon alerts kept only if they reach the area); NIFC WFIGS perimeters (prescribed burns not told, but used to quiet hotspots); FIRMS hotspots from the national file the map already uses, at most every 3 hours; AirNow's air quality contours at your point; NOAA's National Water Prediction Service gauges in the area (minor, moderate and major flooding).
- **What's told:** a warning once (an update to it isn't told again, but a watch that becomes a warning is); a fire when new, or when it has grown by a quarter and 100 acres since last told; hotspots only when new, confident, under a day old and more than 2 km from any mapped fire; air at Unhealthy or worse, again if it gets worse or after 12 hours; a river again if its flood category rises. The first check after turning Guardian on only lists what's already there, so turning it on doesn't send a burst of old news. A feed that fails is shown as missed and keeps its memory, so nothing is told twice when it comes back.
- **Interval (decided here):** every hour with a connection (WorkManager), hotspots every 3 hours. Measured on the emulator (Dec 15, a quiet season): about 23 KB a check (the fire query covers only the area's box), plus the national FIRMS file (about 390 KB) once every 3 hours, shared with the map's hotspots: roughly 3.5 MB a day at most. The Guardian screen shows "Today: N checks, X of data".
- **Where you are:** the last position if it's under 15 minutes old, otherwise a fresh fix (network for 15 s, then GPS for 30 s), otherwise the last known one. The area's centre is rounded to about 1 km before any request, and zone lookups use the cell's centre.
- **Privacy and permissions:** background location is asked only when Guardian is turned on, after a prominent disclosure in Play's wording; a refusal leaves a red note with an Allow button. `docs/permissions.md` and `docs/play-data-safety.md` are updated.
- **Lite only:** the 10 or 25 mile area, no distance or direction in notifications (fire context is Guardian Pro). The "Upgrade to Guardian Pro" link and turning Lite off when the Guardian app is installed are built behind `GuardianApp`, waiting for the Guardian app's package name.
- **Tested:** `GuardianTest` (9), `GuardianSourcesTest` (4, against a fake server), `GuardianWatchTest` (6: off by default; a test warning and a test fire each notify once and nothing comes from outside; the 10-mile area; off and on again starts afresh; the notification says it isn't an official evacuation warning; two alerts grouped under a summary); the full unit tests.
- **On the emulator with live data:** the permission flow and the screen; checks in Kansas (nothing active, correct) and Maui (the live Red Flag Warning for leeward Maui on Dec 15: one notification, with the disclaimer, and not again on the next check); 18 miles east of the Frijoles fire in New Mexico (15,956 acres): "New fire within 25 miles: Frijoles" once at 25 miles, nothing at 10; tapping a notification opens Settings → Guardian, from a cold start too; turning Guardian off cancels the hourly job (WorkManager: enqueued, then cancelled).
- **Fixed on the way:** with a few of the app's notifications showing, Android bundled Guardian's alerts with "Recording interrupted", and tapping the bundle opened the Record tab. Guardian's alerts now have their own group, with a "2 Guardian alerts near you" summary that opens the Guardian page.
- **Not yet (owner):** the battery cost of a day measured on a phone, and Play's background location declaration.

### Session D04: Resupply towns and nearest services (Overture Places)

**Goal:** fill out the resupply towns on long-distance routes and the nearest help in First aid.

- [x] **Data:** Overture Maps Places (CDLA Permissive 2.0 or Apache 2.0, with no share-alike, so it sits next to our ODbL data without mixing licences). Its attribution page lists the sources that need credit.
- [x] **A small script:** Overture publishes GeoParquet files that DuckDB reads directly, as `trails.py` already does. Take groceries, outfitters, gas stations, post offices and urgent care near trails and long-distance routes, and drop those OpenStreetMap already has.
- [x] **Where they show:** resupply towns on long-distance routes (17C), "Around town" (17D) and the nearest help in First aid (23B).

**Done when:** a long-distance route's resupply towns list each town's grocery, outfitter and post office, and First aid's nearest help includes urgent care from Overture, in flight mode. ✅ Checked on the emulator (Dec 16).

**How it was built (Dec 16):**

- **`tools/mapbuild/overture.py`:** reads Overture's newest release (2026-11-18.0) from its public bucket with DuckDB (anonymous, no key) for the lower 48, Alaska and Hawaii, once a month, into `work/overture/places-<release>.sqlite` (about 6 minutes; if the bucket is down, last month's store is used). It keeps open places with confidence 0.7 or more and maps Overture's categories to ours: groceries, convenience stores, outfitters (outdoor stores, and sporting goods only with an outdoors name), gas stations (not EV chargers), USPS post offices (not UPS, FedEx, drop boxes or collection points) and urgent care (not COVID testing, dental or vets; the "emergency or urgent care" heading is mostly doctors, so only places named as urgent care). Business-register names, farms and churches are left out, and a grocery or outfitter known only to BrightQuery (a business register) needs a shop's word in its name: half of those in Colorado were offices.
- **Dropping what OSM has:** a place is OSM's if OSM has the same or a related kind within 100 m (a gas station OSM maps as a convenience store, urgent care inside a mapped hospital), or the same name within 500 m. Overture's own repeats are kept once, the surest first.
- **OSM side (`pois.py`, POI store v6):** outfitters (`shop=outdoor`, `mountaineering`, or `sports` with an outdoors name) and gas stations (`amenity=fuel`) are new kinds, and groceries now go into the state files too, all near trails only (400 m for shops, 1 km for outfitters).
- **Trail files:** `trails.py --overture` adds Overture's places after GNIS, each with `data_source: Overture Maps` and the sources Overture names; the header credits Overture, Foursquare and AllThePlaces. Format stays 2: older apps skip the new kinds, though they'd credit Overture's urgent care to OSM, so the app update should ship first.
- **Resupply towns:** `longdistance.py --overture` adds outfitters and gas stations, and fills in from Overture only a kind OSM has none of within 3 km, since Overture's nearest "grocery" can be a jerky shop (Breckenridge). Each one is marked `"src": "overture"`. `monthly.sh` runs both with `--overture`.
- **App:** the new kinds Outfitter (tent icon) and Gas station ("F") join groceries in Around town; town services list a bed, then post office, grocery and outfitter first; a place's sheet says "Source: Overture Maps Foundation …, from Foursquare" (its sources); the map's Attribution sheet has an Overture entry with Foursquare's notice and a link to Overture's sources; the route credit and First aid's note name Overture.
- **Colorado pilot:** of 6,009 Overture places, 4,503 OSM already had and 216 were repeats. Added before the near-trail rule: 330 groceries, 254 convenience stores, 235 outfitters, 303 gas stations, 95 post offices and 73 urgent care (OSM has 97 urgent care in Colorado). In the trail file, after the near-trail rule: 185 outfitters, 118 groceries, 89 convenience stores, 88 gas stations and all 73 urgent care. On the Colorado Trail, Silverton gains its outfitter and Rico its grocery (Rico General Mercantile).
- **Emulator (flight mode, Colorado file and the Colorado Trail served locally):** Silverton lists post office, grocery and outfitter; First aid in Cortez lists "Southwest Medical Group: Walk-In Care" (Overture only) with its phone; Outdoor World's sheet credits Overture and Foursquare; the Attribution sheet shows the entry. Tests: `test_overture.py` (12), `test_pois.py` shops, `PoiNoteTest`. APK: `dist\session-d04-debug.apk`.
- **Not yet:** the full US rebuild with `--overture` comes with the next monthly run (the owner publishes). Overture's urgent care isn't checked against opening hours; the sheet says to call ahead.

### Session D05: Public access to trailheads (USFS MAPLand easements)

**Goal:** show where a trailhead's approach crosses private land on a published public-access easement.

- [x] **Data:** the Forest Service's MAPLand easement layer (April 2026 release), plus BLM's MAPLand easements. Both are US government data, public domain; the Forest Service says the MAPLand data is there for private-sector app makers. The roads and trails release is due in April 2027 (already noted in Session 21B's "Not used" list).
- [x] **An offline overlay** near trailheads, with each easement's terms where published.
- [x] Labelled "Published easement: check local rules". Kept out of route planning until it's clear how published permissions and local restrictions are written in the data.
- [x] Also for the Offroad app, next to the MVUM layer (`docs/exclusive-maps.md`).

**Done when:** a trailhead with an easement shows it on the map, labelled, offline. ✅ Checked on the emulator (Dec 16).

**How it was built (Dec 16):**

- **`tools/mapbuild/easements.py`:** reads the Forest Service layer (`EDW_MAPLandEasement_01`, 24,875 areas) and BLM's (`BLM_Natl_MAPLand`, 4,829 lines and 97 areas) from their public ArcGIS services, 1,000 records a page, with an honest User-Agent and no key, then builds one national PMTiles overlay with Planetiler (zoom 8–14, 22.9 MB). `--reuse` rebuilds from the saved download.
- **Names:** never landowners. The Forest Service's name field is mostly the grantor ("Smith, John et al"), so only the parts naming a road or trail are kept ("Forest Road 2207" from `_FR2207_`, "Cow Creek Trail"), and parts naming a company, ranch, trust, estate or association are dropped: 6,906 of the 24,875 keep a road or trail name; the rest show as "Public access easement". BLM's names are already roads and trails ("Powderhorn Trail"). Each easement shows its agency and unit ("Forest Service, Rocky Mountain Region"; "BLM, Gunnison Field Office", with BLM's cut-off unit names finished).
- **Terms:** the Forest Service's restriction text is the same boilerplate on every record, so it isn't shown. BLM's 19 easements with a restriction show it in plain words ("Closed from 12/1 to 4/30", "Restrictions apply at times; check with the BLM"), plus the allowed use where BLM gives one (non-motorized, parking area, boat ramp).
- **An overlay, not the state trail files:** the plan was to put easements in the trail files, but older apps reject a trail file with a line they don't know, so they'd lose their trails. Easements are a national overlay like recent burns (M2) instead: "Public access easements" in Map layers, included in area downloads, so it works offline. Dashed purple outlines with a light fill, labelled "Public access" from zoom 13; tap one for its sheet ("Published easement: check local rules. Stay on the road or trail, and check with the agency before you count on it.").
- **Kept out of routing:** the router and route planner don't read the overlay.
- **Monthly:** `.github/workflows/easements-monthly.yml` (the 3rd of each month) runs the tests, builds and publishes with `publish.py us --product easements --prune`. Publishing the first one is the owner's job (run the workflow, or `publish.py` by hand); until then the layer shows nothing outside debug builds.
- **Emulator (flight mode, the archive as the debug dev file):** near Powderhorn Park Trail (BLM land, Gunnison County) the Forest Service corridors and the BLM "Powderhorn Trail" draw dashed and labelled; tapping one shows "Public access easement · Held by Forest Service, Rocky Mountain Region", and the BLM one "Powderhorn Trail · Public access easement · Held by BLM, Gunnison Field Office", each with the check line and credit. The credit line reads "USFS, BLM". Tests: `test_easements.py` (7), `MapStyleTest`. APK: `dist\session-d05-debug.apk`.
- **Not yet:** the NPS, Fish and Wildlife Service, Reclamation and Army Corps MAPLand layers, when each agency publishes them; the April 2027 roads and trails release.

### Session D06: Wikipedia summaries for peaks, parks and lakes

**Goal:** a short summary on peak and trail pages, where Wikipedia has an article.

- [x] `peaks_wikidata.py` already queries Wikidata. Ask it for each item's English Wikipedia article too, then take the article's opening summary. (Done in a new `wikipedia.py` instead, for every kind of place, not just peaks.)
- [x] **Licence:** Wikipedia text is CC BY-SA. Each summary shows a credit line and a link to the article, and the summary text stays CC BY-SA; the rest of the app isn't affected.
- [x] Shown on place sheets (peaks, passes, waterfalls, towns, parks and the like), trail pages and long-distance route pages, saved with the trail files so it works offline. Lakes were skipped (owner, Dec 16): the app has no lake pages yet.

**Done when:** a well-known peak (such as Longs Peak) shows its summary and credit line in flight mode. ✅ Checked on the emulator (Dec 16).

**How it was built (Dec 16):**

- **`tools/mapbuild/wikipedia.py`:** turns OSM's `wikipedia` tag ("en:Longs Peak") or `wikidata` tag (through Wikidata's sitelinks, 50 items a request) into the English article's opening, from Wikipedia's TextExtracts API (20 articles a request), one request at a time with an identifying User-Agent (and `maxlag` to Wikipedia; Wikidata's counts its query service's lag and turns reads away). It keeps the first paragraph, cut at a sentence's end to three sentences and about 600 characters ("U.S." and "Mt." don't end a sentence). Redirects are followed; disambiguation and missing pages give nothing. Answers are cached in `work/trails/wikipedia/cache.json` for 90 days; if Wikipedia can't be reached, the cache is used and the build carries on.
- **Only what's kept is looked up:** `pois.py` asks for the places near trails, `trails.py --wikipedia` for trails, `longdistance.py --wikipedia` for routes, so the monthly build (which starts with an empty cache) makes about 1,500 requests, roughly half an hour.
- **Which places:** peaks, passes, waterfalls, lookouts, viewpoints, towns, parks, shelters, springs, ranger stations, campsites and winter huts; not shops or services. A place keeps a summary only if the article's title shares a real word with its name, or is its name: OSM sometimes links a campsite to a nearby town's article, and 10 trails near Denver all linked "Denver Mountain Parks".
- **Long-distance routes** take the article their OSM relations link most, with a hand-checked title for 12 routes that link none, only a state section, or another page (PCT, CDT, Colorado Trail, Laurel Highlands, ...). Western Rim, Sky Islands and Big SEKI have no article.
- **Trail files:** a place's summary rides in its details (`wikipedia`, `wikipedia_summary`), a trail's and a route's as `"wikipedia": {"title", "summary"}`. Format stays 2: older apps ignore them. The header credits Wikipedia (CC BY-SA 4.0).
- **App:** a summary block (the text; "From Wikipedia's article "…", shortened. Text CC BY-SA 4.0."; "Read more on Wikipedia") on the place sheet, the trail page's About and the route page. An OSM description that only repeats the summary (Barr Trail's does) isn't shown twice. Trails got two columns (database 24 to 25, an auto-migration); places and routes needed none. The Attribution sheet has a Wikipedia entry with a link to the licence.
- **Colorado pilot:** 339 places (270 peaks, 45 passes) and 5 trails kept a summary; about 110,000 characters, and the file is no bigger to download than D04's.
- **Emulator (flight mode, the Colorado file and the Colorado Trail served locally):** Longs Peak's sheet, the Colorado Trail's page and Barr Trail's page show their summaries, credit and link. Tests: `test_wikipedia.py` (16), `WikiSummaryTest`, `TrailFileReaderTest`, `LongDistanceFileReaderTest`. APK: `dist\session-d06-debug.apk`.
- **Not yet:** the full US rebuild comes with the next monthly run (the owner publishes); lakes, with lake pages.

### Session D07: Reach by bus or train

**Goal:** a "car-free hikes" filter: trailheads you can reach by public transit.

- [x] **Data:** the transit schedules (GTFS) that agencies report to the FTA's National Transit Database, using the public-domain feeds linked by the agencies. No Transitland bulk export.
- [x] **A script** matches trailheads to transit stops within a short walk (about 800 m), keeping the routes that serve each stop.
- [x] A "Car-free" filter on Explore, and on a trail page: "Bus 204 stops 0.4 mi from the trailhead". The OSM bus stops in "Around town" (17D) stay as they are.

**Done when:** the filter finds car-free trails near Denver and Seattle, and each shows the route that serves it. ✅ Checked Dec 16 against live agency schedules, both state catalogs and the Android reader and filter tests. Phone walkthrough still to do.

### Built Dec 16, 2026

- **Where the data comes from.** `tools/mapbuild/transit.py` reads the [FTA's GTFS Weblinks table](https://data.transportation.gov/d/2u7n-ub22) and follows the agency links. The FTA publishes the directory. The agencies host the actual ZIPs. The public-domain requirement and source are in `docs/permissions.md`. Use the v3 CSV export (the old rows.csv endpoint is retired) and identify the downloader as RidgelineGPS-mapbuild. RTD refused the default Python client during testing.
- **Coverage for this session.** Denver RTD (NTD 80006), King County (00001) and Sound Transit (00040), including the Community Transit file linked there. Eight distinct downloads on Dec 16. The table can list one URL several times for different modes and contracts. Fetch it once, but keep RTD's separate rail and bus files. More areas can be added to `AGENCIES` by checking their NTD IDs, states and download hosts. A blank area outside this coverage says nothing about whether a bus runs there.
- **Which stops count.** Inside each ZIP, follow routes to trips to stop times to stops. Keep named buses and rail services, including streetcars and light rail. Skip expired calendars, station entrances, ferries and calls where riders can't get off. Include services added by calendar exception. A route ID or trip ID belongs to its own ZIP. Mixing those IDs between operators could put the right bus number in the wrong city.
- **Where we measure from.** Use the same start that the trail page uses, after the trail builder has chosen the end and direction. A bus passing the middle of a long trail doesn't qualify it. Search nearby grid cells, widening the longitude search with latitude, then measure great-circle distance. Apply the 800 m limit before rounding. Keep the nearest qualifying stop and list its routes together, including services sharing the same coordinates. A farther stop's routes don't get the nearer one's distance.
- **What Car-free means.** Explore's filter sheet has a Car-free switch. It counts towards the badge, combines with other filters and clears with them. Both the Room query (before sorting and limiting) and `TrailFilter.matches` require a known service. About on the trail page shows its routes and distance in the hiker's units. The existing Around town stops come from OSM as before. No changes to BRouter.
- **What to check before setting out.** The distance is a straight line. A river, freeway or locked gate could make the walk longer or impossible. The page asks hikers to check the walk and the return schedule. We include upcoming schedules too (RTD's files already had Jan 3, 2027 dates). This is a way to find candidates, with no promise of service today, a particular departure, a return trip or a walkable connection.
- **Offline and updates.** `monthly.sh` adds `--transit` to the state build. One stop index serves the run. An unavailable feed is logged and the other feeds can still be used. A matched trail gets an optional `transit` object with `routes` and `meters`. The header marks a transit build so a later removal of service stays removed. Room 25 → 26 adds two nullable columns by auto-migration. Existing rows start empty until the trail file is imported again. No phone calls to transit providers and no separate schedule download on the phone.
- **Checking before publication.** Install `dist/session-d07-debug.apk`, then download Colorado and Washington trails. For an already current state, remove and re-download that state's trail catalog. The debug APK carries a small lookup in `core/data/src/debug/resources/d07.tsv` for older files, keyed by trail ID and exact start so a moved trailhead won't inherit the old stop. Release builds get the data from rebuilt state files only. No state files published in this session.
- **Reproduce the preview** from the repo root with `python tools/mapbuild/transit.py tools/mapbuild/work/trails/out/2026-12-13 core/data/src/debug/resources/d07.tsv`. The Dec 16 run found **733 Colorado** and **501 Washington** trail records. A second run using the live directory and feeds matched the lookup packaged in the APK byte for byte. These are trail records, so several may share a stop.
- **Examples to try.** In Denver, Cherry Creek Trail (`w31653593`) has Bus 49 at 88 m. In Seattle, Northeast Walla Walla Lane (`w284558567`) has light rail 1 Line and 2 Line at 297 m. Routes can change at the next refresh. Coordinates and the flight-mode checks are in `docs/testing.md`.
- **Checks run.** `test_transit.py` (4), `test_trails.py` (12), `TrailFileReaderTest` (13) and `DaoTest` (35) passed. Includes the radius just inside and outside 800 m, GTFS joins, both cities through the Android reader, superseding the debug lookup, and SQL versus in-memory filtering. Debug assembly, APK signature and ZIP integrity passed. The UI and an in-place upgrade still need a device check.

### Session D07A: Car-free hikes nationwide

**Goal:** extend D07 to all 50 states and Washington, D.C., including trailheads near a state line.

- [x] Discover US bus and rail reporters from the FTA directory, combine shared links and download each schedule once.
- [x] Process feeds in parallel, limit concurrent requests to each host and retry temporary failures. Reuse validated stop data during an outage.
- [x] Check calendar days, added trips and cancellations. Match the nearest qualifying stop within 800 m, regardless of which state reported it.
- [x] Build a report by state and feed with the reporting agencies, usable stop counts, trail matches and unavailable feeds.
- [x] Connect the nationwide importer to the monthly job, update the offline debug lookup and add regression tests and phone checks.

**Done when:** every catalog has been processed and representative trails across the country have a named service and distance. ✅ Dec 16, 2026. The Dec 13 catalogs contained 156,302 trail records. **20,012 (12.8%)** had a qualifying stop, with at least one match in every state and D.C. This counts a trail carried by two states in both catalogs. The debug lookup has 19,942 distinct combinations of trail ID and start.

### How it was built (Dec 16)

- **Discovery.** D07's three-agency list has been retired. `tools/mapbuild/transit_feeds.py` reads the FTA's GTFS Weblinks CSV for the states in `trails.py`. It selects bus, trolleybus and rail modes, including streetcar and Alaska Railroad. Ferry-only and aerial tramway records stay out. One agency can report several feeds, and several agencies may share a single regional file. The importer groups by download address across the entire country and keeps all the reporting NTD IDs.
- **Downloads.** 12 download workers, up to two per source host, one retry for connection failures and server errors. Check the public HTTPS destination at each redirect. RIPTA's HTTPS link sent the downloader to a plaintext address. Requesting that destination over HTTPS worked, bringing Rhode Island from one match to 108. Four more downloads recovered this way. No API keys, logins or commercial bulk exports. Keep original ZIPs under the ignored `work/transit` directory for local reruns.
- **What worked.** 1,126 distinct HTTPS addresses, 1,065 archives read, 964 with eligible calls. Those feeds list 967 unique NTD reporters and yielded 534,978 stop records before combining identical coordinates. 829 feeds contributed to at least one nearest stop. A shared regional file doesn't tell us exactly which reporter operates every trip.
- **Gaps.** 61 downloads failed, including restricted endpoints, broken links and pages returned instead of ZIPs. Another 101 archives yielded no eligible stops. 24 reporters had at least one relevant listing without an HTTPS link, sometimes alongside working links. The Washington Metropolitan Area Transit Authority endpoints required authorization. D.C. still had 31 matches from available services. An empty result cannot tell a hiker that no bus runs there.
- **Service dates.** Four processes read the GTFS tables. The largest table, stop_times, is read a row at a time. Find the last operating day for each service using its weekdays, calendar limits, additions and cancellations. At each stop keep the last day for each named route. Expire each route separately on cache reuse. Upcoming schedules count as in D07. Car-free remains a way to find possibilities. It does not establish service on the day of a hike, a return trip, or a safe walk.
- **Across state lines.** Build one national index even for a single-state rebuild. The nearest stop may be across a border and its operator may report from another state. Measure from the trail's chosen start before rounding the distance. The 800 m limit, Explore switch, trail page, Room schema 26 and Around town stops stay as in D07. No Android permissions or transit-provider calls added.
- **Monthly rebuild.** `monthly.sh` already passes `--transit`. `publish.py` carries a compact `stops-v1.zip` through the existing build cache. It holds validated stops, routes, dates and feed metadata, without the raw agency downloads. A failed feed can reuse its previous rows for up to 45 days. A directory outage can use the whole snapshot. If no usable snapshot exists, trail building can continue without transit. The original service dates still apply.
- **Report.** `work/transit/coverage.json` is collected as the monthly workflow's `transit-coverage` artifact before the machine is deleted. State totals count catalog records. Each feed lists the reporting state, NTD ID and agency name, a hash of the link, status and stop count. Every feed at the closest coordinates receives credit, so don't add feed matches to calculate the national total. The review copy is `dist/session-d07a-coverage.json`.
- **Reproduce** from the repository root with `python tools/mapbuild/transit.py tools/mapbuild/work/trails/out/2026-12-13 core/data/src/debug/resources/d07.tsv`. For a repeat with the downloaded directory and ZIPs, append `--offline`. The debug resource retains its D07 filename so the existing reader can use it. New state files with a transit header always take precedence.
- **Check the APK.** Install `dist/session-d07a-debug.apk` and download a state's trails after installing. If the state is current, remove and re-download that trail catalog to rerun import. In flight mode try Phil Arnold Trail in San Francisco (Bus 33, 272 m), Lakefront Trail in Chicago (Bus 60, 356 m), Westchester Lagoon Nature Trail in Anchorage (Bus 35, 196 m) and Makiki Arboretum Trail in Honolulu (Bus 123, 352 m). These are the Dec 16 snapshot's routes and straight-line distances.
- **Verification.** Local nationwide run, offline replay, simulated directory outage, Python importer and trail tests, Android reader and DAO tests. The release app gets this coverage with rebuilt state files. No production publication or hosted workflow run in this session. Phone walkthrough remains on the retest list.

### D07A city minimum, added Dec 16

- [x] Check two cities in every state and one in D.C. in descending order of population. Keep every other D07A match in Explore. If a city lacks usable results, keep its row in the report and continue down the list.
- [x] **101 of 101 verified** in the D07A APK. There are 3,851 matched trail records within the selected places, already included in the national total above. Both largest cities qualified in 45 states. Washington, D.C. had 25 matches.
- **How a city qualifies.** Use 2025 Census incorporated-place estimates (summary level 162) and 2025 Census place polygons. Hawaii uses the 2020 resident counts for its five largest census-designated places because the annual file only has Urban Honolulu. Count distinct served stop coordinates and catalog trail starts inside each boundary. Require at least one stop and at least one trail start with a named service within 800 m. A route may cross the city line. Agency headquarters, a feed URL or a stop by itself cannot qualify a city.
- **Substitutions.** Mobile, Phoenix, Jacksonville, Overland Park and Louisville had no qualifying starts in this snapshot. The pairs are Huntsville and Birmingham, Tucson and Tempe, Miami and Tampa, Wichita and Kansas City (Kansas), Lexington-Fayette and Bowling Green. In Arizona, ranks 3 through 8 also lacked matches. Tempe qualified with a single Amtrak Thruway bus connection. Birmingham qualified with the Crescent train. These are limited options. Check any ticket restrictions and the return service.
- **Repeat each month.** After the state build, `tools/mapbuild/transit_cities.py` reads the newly generated catalogs and the transit snapshot. The monthly job keeps `transit-cities.csv` with its coverage artifact. A shortfall reports the affected state codes without holding up other states. The ranking and boundaries are pinned to the cited Census vintages. Review both together when updating them.
- **Verification.** [City checklist](docs/d07a-cities.csv) includes population rank, stop and match counts, one example per qualifying city, its coordinates and route, and 11 skipped candidates. The packaged lookup and an independent nearest-stop calculation yielded identical CSVs. Recheck with `python tools/mapbuild/transit_cities.py tools/mapbuild/work/trails/out/2026-12-13 dist/session-d07a-cities.csv --apk dist/session-d07a-debug.apk` after building the national stop snapshot. Two city tests and ten transit tests passed. No APK change was needed for this check.

## Still to do before release (the rest of Phase 6)

By the end of Phase 6 the app is on the Play Store (closed testing first), with a signed APK for sideloading too. In order: R1, X1–X8, then Sessions 25, 26 and 27.

### Session R1: Recreation.gov campgrounds and permits

**Goal:** campgrounds, campsites and permit entry points from Recreation.gov's Recreation Information Database (RIDB) on the map, offline, each with its details and a link to book. Planned Dec 14 (owner). This replaces 23F's permit link, a search on Recreation.gov, with the real place where RIDB has one.

- [x] **Check first:** the Facility, Campsite, Permit Entrance, Zone and Reservation schemas (are fees a number or text; are coordinates on every facility; what `/reservations` holds: past bookings or anything current); the Data Download's format and how often it changes; any terms beyond the "use our data" page (which says the data is free and asks for "Data Source: Recreation.gov")
- [x] **Key checked.** The public full export downloads without authentication. No RIDB key is needed for this job. If an API is added later, keep `RIDB_API_KEY` in GitHub secrets, never in the app or repository.
- [x] **Build:** a monthly job takes the RIDB download and writes a small campgrounds-and-permits file (campgrounds, their campsites' kinds and limits, permit entrances and zones, with coordinates, fee and permit text, the managing agency and the Recreation.gov link), published like the other data files, so it arrives without an app update
- [x] **App:** campgrounds and permit trailheads as map points (with a layer switch), a place sheet with the details, "Check availability" opening the Recreation.gov page, and on trail pages the permit entrance nearest the trailhead in place of 23F's search link; "Data Source: Recreation.gov" shown with them
- [x] **Availability and closures.** Send hikers to Recreation.gov for current availability. Keep park closure notices in the existing NPS alerts (23F).
- **Maybe later.** Historical demand from reservation reports. No reservation records enter this build.

**Done when:** a campground near a trail shows on the map offline with its fee text and opens its Recreation.gov page, and a trail with a permit entrance links to that permit.

**How it was built (Dec 16, 2026):**

- **Source.** Recreation.gov publishes the [RIDB export](https://ridb.recreation.gov/download) daily in CSV and JSON. The CSV ZIP was 252,289,668 bytes, 21 tables dated Dec 15. FacilityUseFeeDescription is free text, often HTML, sometimes payment instructions. Blank means unknown. Of 5,845 campgrounds, 577 had missing or zero latitude. The [schema](https://ridb.recreation.gov/shared/swagger/ridb.yaml) identifies historical reservation records. No live inventory, booking details, personal data or photos are imported.
- **Terms.** The [RIDB Access Agreement](https://ridb.recreation.gov/access-agreement-ridb) applies to downloads too. Show “Data Source: Recreation.gov” and link to the listing. These are planning details only. No route decisions, emergency instructions or claims of government endorsement. See the release review in `docs/permissions.md`.
- **Campgrounds and sites.** `tools/mapbuild/ridb.py` joins Facilities to OrgEntities and Organizations, then Campsites and CampsiteAttributes by ID. The campground includes its agency, fee text, stay limit and a count by kind of site. A site carries its name, loop, type, maximum people and vehicles where reported. Management sites are skipped. Sites without a position still count towards the campground summary.
- **Permits.** Join PermitEntrances to actual Permit facilities, the zones in PermitEntranceZones and important information in PermitEntranceAttributes. The 980 entrance rows include missing parents, campground records, zero or invalid coordinates and exit-only points. Skip those and explicitly retired “(OLD)” permits. Never substitute the center of a park for an unlocated entrance.
- **Starter.** 5,268 campgrounds (1,495 with fee text), 102,967 individual sites and 171 mapped permit entrances, 67 with zone text. All 108,406 points have a parent facility. The gzip file is 5,893,374 bytes. A separate read-only SQLite catalog leaves Room and state downloads alone.
- **Offline.** The app includes `core/data/src/main/assets/ridb-v1.bin`. The .bin extension preserves the compressed data because Android automatically unpacks .gz assets and strips their suffix. Install on first use. Recheck the R2 object with an ETag at most every six hours while in use. Validate the new file before replacing the previous copy. The map and trail pages query locally. No RIDB key, hiker position or trail coordinates go to the catalog host.
- **Monthly.** `.github/workflows/ridb-monthly.yml` runs on the 4th or by hand. It tests the exporter, downloads a fresh ZIP and publishes `ridb/places-v1.db.gz` with the existing R2 settings. No production upload during development. To repeat the build from the saved ZIP, run `python tools/mapbuild/ridb.py --reuse`.
- **Explore.** Turn on Recreation.gov in the place chips. Campgrounds and entrances appear at zoom 10, individual sites at 14. Tap a marker to see the details. Check availability opens the official campground, individual campsite or parent permit page. Booking needs a connection. The layer starts off and is independent of the Camping chip.
- **Trail pages.** Show the nearest mapped permit entrance within 1 km of the trail start and nearby campgrounds within 10 km. Both distances are straight-line. A nearby permit is a suggestion, never a ruling about the route. Keep the federal-land name search where no entrance qualifies. This replaces the old per-trail Worker lookup.
- **Examples.** Longs Peak Trail starts about 370 m from [Longs Peak Campground](https://www.recreation.gov/camping/campgrounds/10317461) with its first-come fee instructions. [Wawona site 065](https://www.recreation.gov/camping/campsites/1) is on loop C, six people and two vehicles. Baxter Pass Trail starts about 5 m from entrance JM29 (Baxter Pass zone), opening [Inyo National Forest Wilderness Permits](https://www.recreation.gov/permits/233262). The website listings were checked separately. Phone checks are in `docs/testing.md`.
- **Verification (Dec 16).** The offline Android catalog test checked campground fees, the site limits, the permit link, the nearest entrance and a distant entrance exclusion. All 12 targeted tests passed (3 exporter, 7 POI model, 2 Android data). Verified the APK signature and ZIP, checked that the packaged catalog matched the starter byte for byte and ran SQLite integrity checks on the extracted data. Review build at `dist/session-r1-debug.apk`. The phone walkthrough and first hosted update are pending.

### Sessions X1–X8: Moved into v1 (owner, Dec 15; X8 added Dec 16; X3 and X5 moved to later, Dec 16)

**Goal:** the app is complete at release. These were on the "Not in v1" list; the owner moved them into v1 on Dec 15 (`candidates-for-v1.md`), so they come before Session 25. On Dec 16 the owner moved X3 (Bluetooth environmental sensors) and X5 (the web planner, saved for a possible website makeover) back to "Future plans: not in v1". Each one's Free or Pro decision goes in `docs/Free-Pro-Settings.md` and `docs/pro-free-features.md` (proposals are there now), its checks in `docs/testing.md` and anything needing permission in `docs/permissions.md`.

#### Session X1: FSTopo

**Goal:** the Forest Service's own topo map, with forest road and trail numbers as they're signed, as a layer on national forest land.

- [x] **Check first:** the Forest Service's FSTopo map service (Enterprise Data Warehouse, public domain): is there a cached tile service the app can read directly, at which zooms, and how fast it is. If there's no tile cache, build it like the historic overlay (9C): a PMTiles raster on R2, national forests only **Checked Dec 16:** there's no cached FSTopo tile service any more; FSTopo is now the Forest Service Basemap, a vector tile service on ArcGIS Online, and part of its road data is licensed HERE data. So the layer is built from the Forest Service's own public-domain EDW roads and trails instead (owner's choice, Dec 16), as PMTiles on R2 like the easements (D05).
- [x] A "Forest roads and trails" layer in the layer picker (the roads and trails FSTopo draws, numbered), on national forest land only since that's all the data has, credited "USFS" / "USDA Forest Service"
- [x] Downloadable with a map area (8), so it works offline (checked in flight mode from the debug archive; an area download is on the owner's list)
- [x] A forest road or trail number on the map matches the trail page and the sign: Pike National Forest checked (300, 300.O, 502, trail 679.A); a second forest is on the owner's list *(Moved to [docs/testing.md](docs/testing.md), Session X1, Dec 20; still to be run.)*

**Done when:** in a Colorado national forest the FSTopo layer shows the forest road numbers, lines up with the base map, and works in flight mode after downloading.

**How it was built (Dec 16):**

- **What FSTopo is now.** No FSTopo tile cache is left on the Forest Service's servers (the `eTopo_24kOnly_CONUS` image service answers with an error). FSTopo is published as the [Forest Service Basemap](https://tiles.arcgis.com/tiles/gGHDlz6USftL5Pau/arcgis/rest/services/FSBasemap_20240617/VectorTileServer), a vector tile service the Forest Service runs on ArcGIS Online (zooms 0–19, updated Nov 2026), plus one per forest. Its metadata says its roads include "a derivative product of the HERE licensed transportation data" (through DHS's HIFLD) and its terms say "not suitable for navigational use", so it isn't copied. The 1:24,000 FSTopo PDFs and GeoTIFFs stay on the Raster Gateway; they're the older "Legacy" series.
- **Source.** The forest roads and trails FSTopo draws come from the Forest Service's own Enterprise Data Warehouse, public domain: `EDW_RoadBasic_01` (173,762 National Forest System roads with route number, name, operational maintenance level and surface) and `EDW_TrailNFSPublish_01` (86,082 trails with trail number and name). The owner chose this over copying the Esri tiles (Dec 16).
- **Build.** `tools/mapbuild/fsroads.py` reads both layers in windows of 1,000 object IDs (simplified to about 5 m on the server, half a second between requests), keeps land trails only, and writes one `fs` layer with kind, ref, name, level and surface in plain words ("High-clearance vehicles", "Gravel"). Planetiler makes `work/fsroads-us.pmtiles`: roads from zoom 9, trails from 10, to 14. Who may drive a road (MVUM) isn't carried: that's the Offroad app's.
- **Numbers.** Regions write them differently ("330", "17N03", "0260-050-05", "C020I", "1500655"), so any short code with a digit is kept as recorded. Trail numbers lose the leading zeros the Forest Service pads some with ("0679.A" is signed 679.A, and the trail page says 679.A). A name that only repeats the number or is another number is dropped.
- **First build (Dec 16).** 170,794 roads (2,968 records have no line), 170,425 numbered; 74,535 land trails, 73,933 numbered; 182.6 MB, 295,524 tiles, the biggest 59 KB. The server answered 16 pages with HTTP 500, all fine on retry; a page that keeps failing is split down to the one bad record, which is skipped and logged.
- **App.** `MapLayers.FS_ROADS` ("Forest roads and trails"), read from `fsroads/manifest.json` on R2 through its own reserved host like the easements. Roads dark brown, solid where kept up for passenger cars and dashed where only for high clearance (two style layers: MapLibre on Android drew no road at all with a dash that varies by feature); trails slate dashes; the number along each line from zoom 12. Tap one for "Forest Road 300.O" or "Forest Trail 611", its name, what a road is maintained for, its surface, a note that maintenance isn't whether it's open (check the MVUM and closures), and the credit. The app's own trails take a tap first, as for the other overlays.
- **Monthly.** `.github/workflows/fsroads-monthly.yml` runs on the 4th (or by hand), tests, builds and publishes `fsroads/us-<YYYY-MM>.pmtiles`. The owner publishes the first one: `python tools/mapbuild/publish.py us --product fsroads --prune`.
- **Checks run.** `test_fsroads.py` (16) and `test_publish.py` passed; `MapStyleTest` (the roads and trails drawn apart and numbered, no feature-varying dash) and the map, model, data and offline modules built. On the emulator in Pike National Forest: Rampart Range Road solid and numbered 300, Jackson Creek Road dashed and numbered 502, the Devils Head campground road's sheet as above, and the overlay drawing in flight mode from the debug archive.

#### Session X2: GeoPDF map import

**Goal:** open the map PDFs that land managers and USGS publish (US Topo, FSTopo, park and BLM maps, the ones people use in Avenza) as a map layer that shows your position.

- [x] Read both kinds of georeferencing: the ISO 32000 geospatial measure (the one US Topo uses) and the older OGC GeoPDF (LGIDict). Files with neither are refused with a plain message
- [x] Draw the page with Android's PDF renderer at a few zooms, warp it to the map's projection, and save it as an MBTiles layer, so it reuses Session 14B's Your maps list, layer switch and offline use
- [x] Open with, Share and the Plan tab's import, with a preview and the map's own name; a large file shows progress and can be cancelled
- [x] Collar and legend cropped away where the file says where the map's frame is

**Done when:** a USGS US Topo GeoPDF and a Forest Service map PDF each import, line up with the base map within about 20 m, and show the position in flight mode.

**How it was built (Dec 16):**

- **Reading the PDF.** Our own small PDF reader in `core/data/usermaps/geopdf` (no library): classic and compressed cross-reference tables, object streams, Flate with PNG predictors, inherited page boxes, and a rebuild by scanning for objects when the table is broken. PDFDocEncoding is decoded properly (the Pike map's Author has an en dash as byte 0x85). Only what's needed for the georeferencing is read; Android's `PdfRenderer` draws the page.
- **Georeferencing.** The ISO 32000 measure: a page's `/VP` viewports with `/Measure /Subtype /GEO`, `/GPTS` (latitude, longitude) and `/LPTS` measured from the BBox's first written corner, as GDAL does (US Topo writes its BBox top-left first, and normalising it flipped the map). OGC's LGIDict: the CTM or registration points, the neatline, and its projection codes. The biggest viewport wins; a smaller one is only used if it's at least a quarter of that size, so a locator inset is never taken for the map. The fit is least squares; a residual over 60 m is refused as bad coordinates.
- **Projections.** Transverse Mercator (Krüger series, so UTM is right to the zone edge), Mercator, Web Mercator, Lambert conformal conic (1 and 2 parallels), Albers, equidistant conic and equidistant cylindrical, from WKT1/WKT2 (Esri's names included) or an EPSG code (4326, 4269, 4267, 3857, NAD83, NAD27 and WGS84 UTM). NAD27 is shifted with an abridged Molodensky (within 10 m in the lower 48). Checked against pyproj in `GeoPdfTest`. A projection it can't read is named in the message.
- **Frame.** The viewport's `/Bounds` polygon is the frame; a 7.5′ quad whose bounds hold exactly one quarter-quarter cell is snapped to that cell, so a US Topo's collar goes. Everything outside the frame is left transparent.
- **Tiles.** Web Mercator tiles: the top zoom is where a tile pixel is about 2.5 PDF points' worth (zoom 15 for a 1:24,000 quad, 13 for a 1:158,000 forest map), six zooms below it, at most 40,000 tiles. The top zoom is drawn from the page in 8×8-tile blocks (each tile warped with a three-point `setPolyToPoly` and clipped to the frame); the lower zooms are made by halving four tiles, which keeps the paper map's look (drawing the whole page small made the contours swamp it). WebP at quality 82, written to an MBTiles file (`type=overlay`, credit from the PDF's Author) and added through 14B's `UserMaps`, so Your maps, the layer switch, offline use and removing all work as for MBTiles.
- **Import screen.** A PDF is recognised by its `%PDF-` header from Open with, Share, the Plan tab's import and Map layers → Your maps → "Add a map file (MBTiles or GeoPDF)". The file is copied to the cache (the renderer needs a file); the preview shows the page with the kept part outlined, its own name (the PDF's Title unless that's just a file name), scale, size, where it is, zooms, size on the phone and projection. While drawing: a progress bar, Cancel (back to the preview, nothing left behind) and the screen kept on. A PDF over 80 MB says opening can take a few minutes. After adding, the map is turned on and the Map tab moves to it. `application/pdf` was added to the VIEW and SEND filters; no new permission.
- **Checks run.** `GeoPdfTest` (14, including the three real samples when `GEOPDF_SAMPLES` is set: residuals 0.01 m, 0.10 m and 0.17 m) and the full unit tests. On the emulator: the Devils Head US Topo (52 MB, 13 s) and its FSTopo quad (5.9 MB, about 17 s) imported with the outline on the neatline, their trails, roads and campgrounds on the app's own within about 10 m, and the position shown on the US Topo in flight mode; the Pike and San Isabel forest map (133 MB, 1:158,350, equidistant conic) took about 3½ minutes to open and 3½ minutes to draw (56 MB), with the legend column cropped; Cancel part-way left nothing behind; a plain PDF got the "no map coordinates" message.

#### Session X4: Group hiking and location sharing

**Goal:** a group on the same hike sees each other on the map, extending Live Locator (22).

- [x] **A group hike:** started from a route or trail, others join with an invite link or code; signed-in members only; it ends when the leader ends it or after a set time, and sharing stops then
- [x] Everyone's position on the map and in a list (how far ahead or behind along the route), sent about once a minute while recording, as Live Locator does; what's shared and with whom said before joining
- [x] "Fallen behind" and "regroup here" notices, and a regroup point the leader can drop
- [x] Without signal, the last known positions with their age; nothing pretends to be live
- [x] Privacy policy, Play data safety and delete-account cover it
- [x] **Groups on the website** (owner, Dec 10: a calendar for group hikes and messages from the group's admin) can use the same group table; whether they come in v1 is the owner's call. **Owner, Dec 16: later, not in v1.** The tables have room for it
- [x] **Pro or Free (owner, Dec 16):** joining is free; starting a group hike is Pro
- [x] **From a trail's page (owner, Dec 20):** "Start a group hike" under Start hike opens the Group hike screen with that trail filled in, without saving it to the Wishlist first. Profile and Settings still open it too, and starting is still Pro

**Done when:** three phones (or two emulators and a phone) on one group hike see each other move, the "fallen behind" notice comes, and sharing stops when the hike ends.

**How it was built (Dec 16):**

- **Server.** `supabase/migrations/20261216000100_group_hikes.sql`: `group_hikes` (leader, an 8-character invite code from an alphabet without I, L, O, 0 or 1, title, route, trail, end time up to 3 days, a regroup point), `group_members` (name, joined, left or removed) and `group_positions` (only each member's newest position). Every grant is revoked; the app goes through security-definer functions: `group_start` (Pro, checked with `is_pro()`), `group_join` (free; 20 people at most), `group_leave` (the leader leaving ends it), `group_end`, `group_remove`, `group_regroup`, `group_position` (keeps a fix only if it's newer, and only from 1 hour before the start to 5 minutes ahead) and `group_state` (null for anyone not in the group; no positions once it's closed). One open group per person. Errors are words (`gone`, `busy`, `full`, `removed`…) that the app turns into plain messages. Positions are deleted when a member leaves or is removed and when the hike ends; a cron job every 15 minutes clears those of groups past their end time and deletes groups a day after they end. Everything cascades from the account, so delete-account covers it. 9 tests in `supabase/tests/group_hikes.test.mjs`.
- **Phone.** `GroupHikeRepository` (core/integration) calls those functions and keeps the group, encrypted, for when there's no signal. `GroupHikeSync` is a `KeptPointListener` like Live Locator's: while recording it keeps at most one position a minute and sends it with a WorkManager job that waits for a connection, then reads the group back. `GroupHikes`, `GroupStandings` and `GroupNoticeTracker` (core/model) work out each person's place along the route (Session 20A's line tracker), who's ahead or behind and by how much, who is off the route (300 m), and what to tell: someone 800 m behind the next person ahead has fallen behind, told once until they're back within 500 m; a new regroup point (not to the leader); the end. Positions older than 5 minutes show as "last seen N min ago", in red after 15; never as live. Notices go on their own "Group hike" channel and open the screen (with `FLAG_ACTIVITY_SINGLE_TOP`, so a running app gets them too).
- **Screen.** Profile → Group hike (and in Settings): sign in; join with a code or an invite link (`share.ridgelinegps.com/g/ABCD-EFGH`, an App Link); start from a saved route or Wishlist trail with a name and a length (4 to 48 hours). Both ask first, saying what's shared and with whom. In a group: the route with everyone's pins and the orange regroup pin, the list with ahead, behind, off the route and age, the invite code with Share, Regroup here and End for the leader, Leave for the others. Debug builds have a pretend group (two made-up hikers, nothing sent) for trying it alone.
- **Share Worker.** `/g/<code>` shows the code and how to join, and nothing else: positions are never on the web. The owner deploys it with the migration.
- **Checks run.** The database tests (47), `GroupHikeTest` (7), `GroupHikeRepositoryTest` (5) and the Worker tests (48); the full unit tests and the app build. On the emulator, with the pretend group on Flat Top Mountain Trail and the emulator's GPS walking it: the map and list, "Robin (pretend) has fallen behind" as a notification, Kai's old position shown in red with its age, the regroup pin, End, the invite link and the notification opening the screen. The migration was pushed on Dec 17. Three real phones and accounts are on the owner's list (`docs/testing.md`), after the Worker is deployed.

#### Session X6: Fire restrictions and campfire bans

**Goal:** "Stage 1 fire restrictions: no campfires outside developed sites" on the trail page and map for the land the route crosses, where an official source publishes it, and an honest "check with the land manager" everywhere else.

- [x] **Sources first (found Dec 15; check each one's terms and how current it is):** the Forest Service Southwestern Region's fire restriction service (Arizona and New Mexico forests, Stage 1, 2 and 3 polygons); NIFC-hosted state layers such as Idaho's "Fire Restrictions by SMA" and BLM Wyoming's; Montana DNRC's Fire Restriction Areas; Washington DNR's IFPL and burn restrictions; Oregon (ODF and county public-use restrictions, such as Deschutes County's). Then look for Colorado, Utah, Nevada, California and the other western states, and the national parks that publish theirs. A list in `tools/mapbuild/` says each source, its owner, its fields and what its stages mean
- [x] **A build job on GitHub, several times a day** (like the snow job): fetch every source, turn each into the same few fields (stage, what's banned in plain words, since when, the issuing unit, a link to the order), and publish one small file on R2. The phone fetches that file only, so it doesn't call a dozen servers, and keeps it for offline
- [x] **Honest gaps:** a source that failed is shown as "couldn't check since …", never as "no restrictions"; a place with no source keeps today's line "Fire restrictions aren't published here; check with the land manager", with the managing unit's name from PAD-US
- [x] **In the app:** a "Fire restrictions" overlay with the fire layers; a line on trail, route and campsite pages; Good Today notes a campfire ban for overnight trips; Guardian's screen shows the restriction where you are
- [x] Wording: "From the Forest Service, Dec 15. Check the order for exemptions"; never "allowed"

**Done when:** a trail in an Arizona or New Mexico national forest shows its current stage with the link to the order, a trail where no source exists says to check with the land manager, and both work in flight mode.

**✅ Done locally (Dec 17, 2026).** Debug APK at `dist/session-x6-debug.apk`. All 18 sources responded in the final build, producing 226 areas in 1,028,912 bytes. The final APK passed both flight-mode cases and the Kiowa overlay tap. The map sheet and saved route showed the same order and check time. Gradle assembled the app and ran the model, data and map suites (503 passed, one skipped, including 16 passing X6 tests). All 20 Python tests passed. Hosting and the clean-install check are pending.

##### Implementation notes (Dec 17, 2026)

- **Coverage.** The job reads 18 agency layers. The Forest Service feed covers its Southwestern Region. NPS contributes parks across the country. BLM, BIA, Fish and Wildlife, state and county layers fill in parts of the West. A state in the list does not mean every jurisdiction in it publishes orders. California parks can appear through NPS. Oregon's login-only layer and Washington's industrial work levels are excluded. No inference from wildfire perimeters, fire danger or smoke.
- **Source review.** The table below records the exact endpoints. Agency edit dates and the time our job last checked are separate. The NPS, Nevada BLM, Utah and Rocky Mountain BLM, BIA and FWS metadata describe reference data with limits on accuracy. Treat boundaries as approximate. Use the issuing agency's order for the actual terms and exemptions. Several records supply no separate usage terms. Washington DNR's map service was readable but its ArcGIS item metadata was inaccessible. Confirm any outstanding redistribution terms before public rollout.
- **Build and storage.** `tools/mapbuild/firerules.py` normalizes dates, stages, issuing units, agency text and links when provided. It simplifies polygons, groups matching orders, stores coordinate differences and gzips the result. `.github/workflows/firerules.yml` tests the builder and runs every four hours or on manual dispatch. It uses the existing R2 secrets. The phone reads `firerules/v1/manifest.json`, verifies the file length, SHA-256, date and version and replaces the previous file atomically. A second order the same day gets a new version. An unchanged build advances only the check time.
- **When a check fails.** An incomplete response keeps that agency's previous areas and last successful check. If every source fails the job stops. An unreadable live file also stops publication. A blank stage is unknown. Only explicit reports can say an agency lists none, and reports of none from state or private land layers are dropped. With no match the page directs the hiker to the land manager, named when the trail knows it. A phone that has never fetched the file explains that it needs a signal once. After 30 hours the page warns that the list may be old.
- **On the phone.** The map draws orders by severity. Tap a shaded area for the issuing unit, dates and link when supplied. Holes stay clear and islands inside holes draw separately. A route checks line segments as well as its start, including crossings between sparse GPX points. Both the overlay and the lookup use the same saved geometry. The phone checks for changes at most every two hours after a successful check. An open overlay redraws after a download and at the local date change.
- **Where it shows.** Trail and route conditions, campsite details, Guardian's last known place and Explore's Fire restrictions layer. Good Today flags closures on any trip. For campfire notes it treats long-distance trails and trails of at least 20 miles as overnight trips. That is an estimate until the planner has an explicit overnight choice.
- **Emulator checks.** With a locally built file in the debug app, the Kiowa route in New Mexico showed the Cibola Stage 1 order and link. Hocking Hills in Ohio directed the hiker to the land manager. Both worked in flight mode. Tapping a shaded area in Wyoming showed the Casper Field Office Stage 1 and year-round orders together. See [the testing checklist](docs/testing.md) for the first hosted download and real-phone checks.
- **Rollout.** The local file is separate from the APK. Run the Fire restrictions workflow after it reaches the default branch and check a clean install before release. The emulator's seeded cache does not exercise the public download.

###### Agency layers checked for X6 (Dec 17, 2026)

| Source | Owner | Covers | Layer |
| --- | --- | --- | --- |
| Forest Service Southwestern Region | USDA Forest Service | National forests and grasslands in Arizona and New Mexico (orders in effect only) | <https://apps.fs.usda.gov/fsgisx02/rest/services/r03/r03_FireRestriction_01/MapServer/0> |
| National Park Service | National Park Service (on NIFC's host) | National park units | <https://services3.arcgis.com/T4QMspbfLg3qTGWY/arcgis/rest/services/NPS_Unit_Fire_Restrictions_(Public_VIew)/FeatureServer/0> |
| Nevada fire restrictions | Nevada interagency (nevadafireinfo.org, on NIFC's host) | Nevada's fire restriction zones, all agencies | <https://services3.arcgis.com/T4QMspbfLg3qTGWY/arcgis/rest/services/Nevada_Fire_Restrictions_Public_View/FeatureServer/0> |
| Idaho fire restrictions | Idaho interagency fire restriction areas (on NIFC's host) | Idaho, by land manager | <https://services3.arcgis.com/T4QMspbfLg3qTGWY/arcgis/rest/services/Idaho_Fire_Restrictions_v2/FeatureServer/1> |
| Montana fire restrictions | Montana DNRC and partners | Montana, by jurisdiction | <https://services2.arcgis.com/DRQySz3VhPgOv7Bo/arcgis/rest/services/Fire_Restrictions_by_Jurisdiction_Update_-_Read_Only_view/FeatureServer/3> |
| Utah fire restrictions | Utah Division of Forestry, Fire and State Lands | Utah orders from all agencies (in effect only) | <https://services.arcgis.com/ZzrwjTRez6FJiOq4/arcgis/rest/services/Fire_Restrictions/FeatureServer/0> |
| BLM Rocky Mountain Area | Bureau of Land Management (on NIFC's host) | BLM land in Colorado, Wyoming, South Dakota and Nebraska | <https://services3.arcgis.com/T4QMspbfLg3qTGWY/arcgis/rest/services/Rocky_Mountain_Area_BLM_Fire_Restriction_Polygons_NEW_VIEW/FeatureServer/0> |
| BLM Wyoming | Bureau of Land Management | BLM land in Wyoming | <https://services3.arcgis.com/T4QMspbfLg3qTGWY/arcgis/rest/services/BLM_WY_Fire_Restrictions_view/FeatureServer/2> |
| BIA Rocky Mountain Area | Bureau of Indian Affairs (on NIFC's host) | Tribal land in the Rocky Mountain Area | <https://services3.arcgis.com/T4QMspbfLg3qTGWY/arcgis/rest/services/Rocky_Mountain_Area_BIA_Fire_Restriction_Polygons_VIEW/FeatureServer/0> |
| Fish and Wildlife Service Rocky Mountain Area | US Fish and Wildlife Service (on NIFC's host) | Wildlife refuges in the Rocky Mountain Area | <https://services3.arcgis.com/T4QMspbfLg3qTGWY/arcgis/rest/services/Rocky_Mountain_Area_FWS_Fire_Restriction_Polygons_NEW_VIEW/FeatureServer/1> |
| BLM New Mexico | Bureau of Land Management (on NIFC's host) | BLM land in New Mexico | <https://services3.arcgis.com/T4QMspbfLg3qTGWY/arcgis/rest/services/NM_BLM_Fire_Restrictions_Public/FeatureServer/0> |
| BLM Arizona | Bureau of Land Management (on NIFC's host) | BLM land in Arizona | <https://services3.arcgis.com/T4QMspbfLg3qTGWY/arcgis/rest/services/2023_BLM_AZ_Fire_Restrictions_view/FeatureServer/0> |
| BLM Arizona year-round order | Bureau of Land Management (on NIFC's host) | BLM land in Arizona | <https://services3.arcgis.com/T4QMspbfLg3qTGWY/arcgis/rest/services/2023_BLM_AZ_Year-Round_Fire_Restrictions_Public_View/FeatureServer/0> |
| BIA Southwest | Bureau of Indian Affairs (on NIFC's host) | Tribal land in Arizona and New Mexico | <https://services3.arcgis.com/T4QMspbfLg3qTGWY/arcgis/rest/services/SW_BIA_Fire_Restrictions_Public/FeatureServer/0> |
| New Mexico Forestry | New Mexico Forestry Division (on NIFC's host) | State and private land in New Mexico, by county | <https://services3.arcgis.com/T4QMspbfLg3qTGWY/arcgis/rest/services/New_Mexico_Division_of_Forestry_Fire_Restrictions___Public/FeatureServer/0> |
| Arizona Forestry and Fire Management | Arizona DFFM (on NIFC's host) | State and private land in Arizona | <https://services3.arcgis.com/T4QMspbfLg3qTGWY/arcgis/rest/services/AZ_DFFM_Fire_Restrictions_Public/FeatureServer/0> |
| Wyoming counties | Wyoming counties (on NIFC's host) | County land and private land in Wyoming | <https://services3.arcgis.com/T4QMspbfLg3qTGWY/arcgis/rest/services/WY_County_Fire_Restrictions_(view)/FeatureServer/1> |
| Washington DNR burn restrictions | Washington Department of Natural Resources | Land DNR protects (state and private forest land) in Washington | <https://gis.dnr.wa.gov/site3/rest/services/Public_Wildfire/WADNR_PUBLIC_WD_WildfireDanger/MapServer/1> |

#### Session X7: Guardian: more official feeds (Lite)

**✅ Implemented and emulator-tested (Dec 17, 2026).** Review build at `dist/session-x7-debug.apk`. The phone still checks hourly. NWS remains the national warning source for now. Direct FEMA IPAWS access is deferred to X7C under Future plans.

- [x] **New wildfires.** NIFC WFIGS discovery points can reach Guardian before a perimeter exists. The live layer uses ActiveFireCandidate, IncidentSize and DiscoveryAcres. Only wildfire candidates without an out time qualify. A point and a later perimeter share the IRWIN identifier, keeping the existing growth rules.
- [x] **Civil alerts.** The existing NWS active alerts client now checks for evacuation, shelter in place, fire warnings, civil emergencies, civil danger and local area emergencies. Guardian preserves agency wording, instructions and expiry when supplied. An alert polygon takes precedence over zones. Missing zone lookups show partial coverage while successful zones continue to work.
- [x] **California.** The Cal OES active evacuation layer supplies orders, warnings and shelter-in-place zones. A failed request or an unconfirmed local edit shows as missed. The app treats edits older than 24 hours as unconfirmed because years-old records appeared in the active layer. An order may remain in force beyond that cutoff. Check the issuing county.
- [x] **Context only.** The Guardian screen keeps X6's local restrictions and shows NIFC SIT/209 national and regional preparedness levels. FEMA boundaries identify the region. Neither reading triggers a notification.
- [x] **Verification.** Mock alerts and points notified once within the area. Expired and outside messages stayed silent. The emulator showed both preparedness levels and the daily counter. Six checks used 530 kB in total. The quiet-day estimate is 3.4–4.0 MB. A physical phone still needs a full-day check. See [testing and source notes](docs/testing.md#session-x7-guardian-lite-official-feeds).

**Limits.** NWS carries only some non-weather alerts. An alert can start and expire between hourly checks. Keep Wireless Emergency Alerts enabled. X8 addresses delivery and regional coverage separately.

Original X7 source research and proposals (Dec 15–17). The implementation notes above record which ideas were verified and used.

- **New fires as points:** NIFC's WFIGS incident locations (public domain), so a new wildfire is told when it's reported, before a perimeter is mapped (most small fires never get one). Prescribed burns left out, as now; the point's acres and "reported at" shown
- **Evacuation and shelter-in-place orders:** the government's own alerts (IPAWS, the system behind Wireless Emergency Alerts): evacuation immediate, shelter in place, fire warnings and civil emergencies, relayed word for word with the issuing agency and expiry.

- OpenFEMA's public archive of IPAWS alerts is keyless but may lag. The NWS no longer sends its full alerts to IPAWS, so NWS stays on the NWS API - instead, replace OpenFEMA IPAWS with the NWS/IPAWS CAP Atom Feed (Critical Latency Upgrade)
• The Issue: In Session X7, it is noted using OpenFEMA’s public archive of IPAWS alerts, recognizing that it lags. In a life-safety scenario (evacuation immediate / shelter-in-place), even a 15-to-30-minute archive delay defeats the purpose.
• The Better Source: Poll the NWS CAP v1.2 Atom Feed (<https://weather.gov>...) directly for non-weather civil emergencies, or subscribe to the public IPAWS-OPEN CAP feed via NWS/FEMA’s public aggregation endpoints.
• Why it works: Even though NWS stopped forwarding weather alerts into IPAWS-OPEN, NWS’s public API (api.weather.gov/alerts/active) still ingests and redistributes non-weather IPAWS/EAS Civil Emergency Messages (CEM), Evacuation Immediate (EVI), Shelter in Place Warnings (SPW), Fire Warnings (FRW), and Local Area Emergencies (LAE) in real time with GeoJSON polygons and exact expiry timestamps—using the exact same keyless NWS client you already built in D03.
- **State feeds where official and open:** CAL FIRE's incidents (California's own fires and evacuation links) first; then any state or county evacuation layer with documented official ownership and terms that allow it, each listed with its owner. A feed that's down is shown as missed, never as "no evacuations"
- **The fire restriction where you are** (X6) and the national Preparedness Level (NICC, 1 to 5) on the Guardian screen, as context, not notifications
- The data used per day measured again (D03's line on the Guardian screen), and the interval kept at an hour unless the new feeds need otherwise

- Google News (its terms don't allow taking its results into an app), Will probably need to use State Forestry & Park RSS/GeoJSON Feeds. For state-level prescribed burns, wildfire bans, and state park trail closures. Most state agencies publish open RSS feeds or ArcGIS layers we can legally poll.

- Local County/State Open Data Portals. Many participating counties (especially in California, Oregon, and Washington) publish static or periodically updated versions of their Genasys/Zonehaven evacuation zone boundaries as downloadable GeoJSON or Shapefiles on their county GIS portals.

- Agency Facebook pages: Avoid Agency Facebook Pages
• Why to drop it: Meta’s automated anti-scraping protections and Terms of Service aggressively block headless/background polling of public Facebook pages without a Meta Graph API token (and Graph API access for reading third-party pages is restricted). Relying on Facebook pages will introduce silent failures and violate platform terms. Stick strictly to ArcGIS REST services, CAP/Atom XML feeds, and official .gov RSS feeds.

- Upgrade CAL FIRE to the California Statewide Evacuation ArcGIS Service.
• The Issue: Scraping or parsing CAL FIRE incident pages for evacuation links only covers CAL FIRE-managed incidents, missing county-sheriff-led evacuations and non-wildfire evacuations (e.g., floods, hazmat).
• The Better Source: Cal OES (California Governor's Office of Emergency Services) Statewide Evacuation Zones & Orders public ArcGIS REST Feature Service.
• Why it works: Cal OES aggregates live evacuation statuses (Normal, Advisory, Warning, Order) across California counties—including counties that use Genasys Protect—into a single statewide, public-domain GIS layer. Because it is a standard Esri Feature Service, you can query it with the exact same bounding-box spatial query logic you already use for NIFC WFIGS perimeters.

- NIFC "WFIGS Current Interagency Fire Locations" Layer Directly (Skip WildCAD)
• The Issue: You noted WildCAD dispatch logs vs. IRWIN/NIFC Open Data. WildCAD web tables are notoriously brittle to parse, vary by dispatch center, and include unverified smoke checks that get canceled minutes later.
• The Better Source: Query the NIFC WFIGS Current_Interagency_Fire_Locations ArcGIS Feature Service (<https://arcgis.com>).
• Why it works: This is the official public-domain downstream feed of IRWIN. Filter on IncidentTypeCategory = 'WF' (Wildfire—automatically excluding 'RX' Prescribed Burns and 'IC' Incident Complexes) and IsValid = 1. It gives you the exact discovery timestamp (FireDiscoveryDateTime), calculated acres (DailyAcres or CalculatedAcres), and fire cause/containment status in lightweight JSON/PBF without needing WildCAD.

- Use NIFC National Interagency Coordination Center (NICC) ArcGIS / JSON Feeds for Preparedness Level & Restrictions
• The Issue: For X7's context cards (National Preparedness Level 1–5 and local fire restrictions), scraping NICC PDFs or HTML pages is fragile.
• The Better Source:
 • Fire Restrictions: NIFC hosts a national USFS / BLM Fire Restrictions ArcGIS Feature Layer (National_Fire_Restrictions) that maps active Stage 1, Stage 2, and area closure polygons nationwide. A simple point-in-polygon bounding box check gives you the exact restriction text and issuing forest/district for the user's current coordinates.
 • Preparedness Level: Poll the NIFC IMSR (Incident Management Situation Report) JSON/RSS summary feed or GACC (Geographic Area Coordination Center) status layer, which exposes both the National PL (1–5) and the regional GACC PL (e.g., Northern Rockies, Southwest) so you can show local readiness alongside national readiness.

**Not used (Dec 15):**

- NWS/RAWS via MesoWest or NOAA MADIS (Commercial Licensing Trap)
• The Issue: You mentioned Synoptic Data API for RAWS (Remote Automated Weather Stations) wind and humidity data. Synoptic’s free developer tier strictly prohibits commercial use—including free apps with in-app purchases or Pro upgrades.
• The Better Source (for Guardian Pro): Pull RAWS and ASOS surface observations directly from the NWS Observations API (api.weather.gov/stations/{stationId}/observations/latest) or NOAA’s Aviation Weather Center (AWC) / MADIS public data feeds.
• Why it works: Both are U.S. federal government sources (public domain, zero commercial restrictions, zero API keys) and include the exact same federal RAWS stations (USFS, BLM, NPS) that Synoptic aggregates.

- Genasys Protect evacuation zones (needs Genasys's agreement; ask before planning)
- WildCAD dispatch logs (check the terms first; a Guardian Pro idea if allowed). Official Data Pipeline: IRWIN & NIFC Open Data (Recommended). WildCAD-E pushes active incident and resource records in real time to the federal Integrated Reporting of Wildfire Information (IRWIN) data exchange. Public Access (NIFC Open Data): External developers without agency credentials can query live and historical IRWIN-synced incident points via ArcGIS Feature Services (supporting GeoJSON, JSON, and PBF queries) on the NIFC Open Data Site.

- AI extraction from county web pages (Guardian Pro idea; only a word-for-word quote from an allowlisted official page, with expiry, and lifting orders checked by a person)

</details>

**Done when:** with Guardian on, a test WFIGS fire point and a test evacuation alert within the area each send one notification saying who issued it, a failed state feed shows as missed, and nothing comes from outside the area.

#### Session X8: Guardian alert delivery, regional feeds, earthquakes, disaster declarations, SOS text and weather radio

**Goal:** Guardian Lite tells you about an earthquake that matters where you are, a trip page says when a federal disaster is declared in its county, you can text your contacts your position with no data, and you know which weather radio channel to tune to. From the owner's review of alert sources (Dec 16). D03's rule holds: an official warning for where you are now is free; reach, speed and context are Guardian Pro (`docs/pro-free-features.md`).

**In progress (Dec 17, 2026).** First Android work covers earthquakes, tsunami messages and the SOS draft. The combined session stays open. Direct FEMA IPAWS is still future work under X7C.

##### X8A through X8H delivery plan · Dec 17

- [x] **X8A · Permanent Alert inbox.** Profile → Settings → Guardian always shows the **Alert inbox** heading. With Guardian off it explains how to start. With Guardian on it distinguishes a first check, missing position, failed sources, no current matches and retained history. The updated `dist/session-x8-debug.apk` passed assembly. The five Android suites reported 525 passes, one skip and no failures. Still check notification taps across app states on a device.
- [x] **X8B · Central monitoring.** The website Worker now has a five-minute NWS schedule and D1 schema. The first fetch looks back 70 minutes. Later checks overlap by ten minutes and catch up at most one day. Archive Actual messages by source ID, follow NWS pagination, link CAP references and record failures. A missing message never means all-clear. This is a rolling archive starting at activation. Older ongoing warnings may be absent. Cloudflare runs the checks automatically, including after deployment. No local process, manual import, open dashboard or signed-in administrator is required.
  - [x] **Local Worker and D1 rehearsal, Dec 17.** Loaded the schema into isolated local D1 and triggered the scheduled handler twice against the live nationwide NWS feed. First pass archived 63 unique reports. The overlapping run saw seven reports and added zero duplicates. Both successful checks rejected zero records. The earlier failed run stayed in poll history. Wrangler exposed two runtime problems that the original Node tests missed. Moved the content security policy constant out of the Worker entry exports and made upstream redirects return to the caller for rejection.
  - [x] **Production activation verified Dec 17, 2026.** Created `ridgeline-guardian`, applied the D1 schema including push checks and bound it as `GUARDIAN_DB` on `ridgeline-site`. Deployed Worker version `89a5ca28-4434-4597-913c-f1cabe4b0a75` with the five-minute trigger. At 22:00:55 UTC the first automatic check archived 44 unique NWS reports. At 22:05:55 UTC the second scanned one overlapping report and added no duplicate. Neither run rejected any records. No manual seed. See `website/README.md` for the optional read-only status query.
- [x] **X8C · Website quality control.** The first panel at `/admin/guardian` uses account sign-in with a separate administrator allowlist enforced on each API request. Search the NWS archive, filter by lifecycle or review decision, inspect source text and JSON, follow linked updates, review poll failures and append attributed notes. Flagging and resolving affect review status only. Leave alert intake automatic. No location, contact, token or medical data from hikers is needed. The deployment steps are in `website/README.md`. The map and practice workspace are deployed. Controlled displayed text is verified; real agency device delivery remains separate.
  - [x] **Dec 18 · Area comparison.** MapLibre uses the existing Outdoors basemap. Orange shows the archived NWS polygon. Blue shows a selected current NWS zone, which can change after issue. Zones with a matching Guardian push preview appear first. A missing boundary stays unknown. A coarse preview match does not establish that a phone was in the affected area. The Worker only fetches NWS zone URLs listed on the selected report.
  - [x] **Dec 18 · Review details and practice.** Added the source ID, last successful check, duplicate count and last repeated receipt, linked revisions, expiry, and separate server, provider and handset evidence. Reconstruct the English Android notification from the agency fields in the browser time zone. No phone text is collected. Practice examples cover a duplicate, a cancelled order and an offline phone. Practice decisions stay in memory and disappear on reload.
  - [x] **Dec 18 · Local verification.** All 53 website tests passed. A phone-width Edge smoke test with synthetic responses loaded the map, opened the linked order, saved a practice note without posting it and kept it out of archive reviews. Replaying an existing ID in local D1 left 63 reports and recorded one duplicate.
  - [x] **Rollout verified Dec 18.** The production Guardian page returned the practice interface. The signed-out API returned 401. D1 recorded 55 repeated source IDs at the verification check, and three consecutive scheduled polls succeeded with zero rejects. Duplicate counts start at migration. Exercise rendering uses the same expected text in the website and Android tests.
  - [x] **Controlled handset preview · Dec 19.** The phone and website both used `en-US` and `America/Chicago`. The actual notification matched the preview exactly, including title, agency, exercise lines, disclaimer and `Expires Dec 19, 2026 19:49 CST`. The opt-in debug test posts locally; no NWS report or Firebase send occurred.
  - [x] **Local access check.** Wrangler served the admin HTML and script with HTTP 200. A signed-out API request received HTTP 401. All 37 website tests passed, including simulated admin and regular account access, review history and upstream redirect rejection.
  - [x] **Production route check.** The Guardian page and script loaded on ridgelinegps.com. The signed-out archive API returned HTTP 401. Invalid credentials also returned HTTP 401 after activation.
  - [x] **Guardian administrator enabled, Dec 17.** Verified the owner’s confirmed Supabase account and configured the production Worker secret for that account alone. Keep account identifiers out of source control. Community staff status grants no Guardian privileges. Scheduled monitoring continues independently of sign-in.
  - [x] **Owner access.** The owner confirmed the live archive opens when signed in on Dec 18.
  - [x] **Review retention · Dec 19.** The owner saved a `Reviewed` note on an expired, minor marine statement outside the Android NWS watch list. Reopened it after a later successful scheduled archive poll and confirmed the note remained. No alert was flagged or sent.
  - [x] **Account isolation · Dec 19.** A temporary ordinary account signed in successfully and received HTTP 403 for both archive GET and review POST. Removed the temporary account after the check. The simulated test covers the same boundary.
- [ ] **X8D · Automatic push and delivery monitoring.** Connect a separate delivery process after observing the archive. Test deduplication with device polling, expiry and cancellation before enabling push. Distinguish provider acceptance from device receipt. No review gate.

  **X8D in progress · push preview.** After a successful NWS archive check with no rejects, the Worker compares supported Guardian events against the archive and records a decision for each report and eligible UGC zone or county. See Guardian administration → Push checks and individual report details. Review status never blocks the job. A report may cover several zones. Each zone appears once per source ID. An earlier preview stays in the audit trail after cancellation.

  **Pilot limits.** The proposed freshness window is 15 minutes from issue, shortened by an earlier end or expiry. No historical catch-up sends. The optional Firebase validation step rechecks references and deadlines and forces validation only. It needs a staging project and private token service. Provider validation cannot establish acceptance for delivery or device receipt. Reapply `website/guardian.sql` before deploying the Worker.

  **Android pilot · Dec 18.** The optional Android debug integration reads a local Firebase registration for `com.jamesellette.trailmaster.debug`. The [setup and test guide](guardian/x8-operations.md) covers registration, privacy and isolated tests. No private keys in the app. The ordinary build omits the messaging SDK. The pilot requires separate opt-in, subscribes by coarse NWS zones with a two-hour local validity window, queues a connected refresh and checks the active local NWS feed under the same lock as hourly polling. Leave live sending off. Registration, subscription removal and synthetic device delivery are verified; battery and real agency delivery checks remain open.

  - [x] **Configured debug build · Dec 18.** The local Firebase registration matches the debug package. Guardian unit tests and assembly passed. Verified the receiver and configured app ID inside `dist/session-x8h-firebase-debug.apk`. The registration stays outside Git. The APK was kept in dist only. Handset registration, topic delivery and opt-out were verified separately in X8H. Live sending remains disabled.
  - [x] **Separate dry-run dispatch · Dec 19.** Deployed private `ridgeline-guardian-dispatch` on a one-minute schedule, separate from archive polling. It reads eligible previews, rechecks supersession, expiry and zones, and records per-report/per-zone state in D1. The default is dry-run: no Firebase token or send. The hosted archive had 61 recent previews, all outside the Android watch list, so the ledger was empty at verification.
  - [x] **Dispatch and handset deduplication checks · Dec 19.** Local tests cover overlapping runs, review-independent dispatch, retries, leases, expiry, cancellation during token lookup and in-flight provider acceptance. Android tests cover queued hints sharing hourly notification memory and a queued cancellation producing no alert. Provider acceptance is shown separately from unknown handset receipt. Live enabling remains off.
  - [x] **Live pilot on · Dec 20.** The owner approved live sending to the staging Firebase project only. Worker version `551782e4` runs every minute in live mode; all six sender tests passed and the first runs finished cleanly with nothing due. In the first days of previews, 12 real warnings matched the phone's watch list (Fire Weather Watch, Red Flag and Flash Flood). No real warning has been pushed yet. Keep X8D open until the pilot results are in, then build the production version: its own Firebase project, the receiver in the release app, an off switch, and the privacy policy and Play data safety changes.
  - [x] **Release wiring · Dec 23.** The release receiver and SDK compile only when a separate production Firebase registration is supplied; ordinary release builds omit them. The switch is opt-in and hourly polling is independent. Separate production dispatch/token configurations default to dry-run and require their own project/secret. Production credentials and live sending still need owner approval; physical delivery checks remain in `docs/testing.md`.

- [ ] **X8E · Regional feeds.** Add each verified provider separately, preserve provenance and measure gaps and duplicates against NWS.

  **Oregon pilot · Dec 18.** Added [Oregon OEM Evacuation Areas Public](https://www.arcgis.com/home/item.html?id=dd2bee51e3004dc4b1004df34fbd9e29) to the phone’s warning checks within the Oregon envelope. The state layer was accessible and empty during verification. Match polygons, keep statewide IDs, show levels 1 through 3 and distinguish missed checks from a successful empty feed. Local edits more than 24 hours old require confirmation. No inferred cancellation. Verify reuse terms, overlaps with NWS and additional jurisdictions before rollout.

  - [x] **X8E · Jefferson County, Washington pilot (Dec 18).** Added the county’s [public incident view](https://www.arcgis.com/home/item.html?id=189ca81404e9401280e5913faca2b07b) to Guardian Lite. The live query succeeded with zero public active features. Levels 1–3 and shelter orders require a matching polygon, active/public flags and recent edits. Keep the issuing agency and county ID. Static zones and lifted orders cannot trigger a warning. The statewide service still failed TLS verification.
  - [x] **Regional comparisons.** Profile → Settings → Guardian → Compare regional checks with NWS appears after a complete paired check. Separate counters for Cal OES, Oregon OEM and Jefferson County show regional only, NWS only, both and neither. Missing feeds are excluded. Counts stay on the phone and reset when Guardian is turned off. Two reports in one watch area can concern different incidents.
  - [x] **Debug verification.** Guardian and data suites recorded 139 passes and one skip. Synthetic county checks cover duplicate rows, escalation, expiry, outside polygons, unknown levels, outages and simultaneous NWS reports. The APK is in `dist/session-x8e-jefferson-debug.apk`. No physical phone or live order was exercised.
  - [x] **X8E · Local provider expansion (Dec 18).** Added 16 local public incident views. Arizona (Coconino County), California (Oxnard), Colorado (Longmont and Costilla County), Florida (Levy County and Homestead), Georgia (Spalding County and Marietta), Iowa (Crawford County), Michigan (Ingham and Oakland counties), New Jersey (Burlington County), New Mexico (Santa Fe), New York (Oswego County) and Ohio (Miami and Warren counties). Together with Jefferson County, Cal OES and Oregon OEM, Guardian now queries 19 regional providers across 13 states where applicable. City and county entries cover only their published incident polygons.
  - [x] **Source review.** Each provider has its own ID, geographic query limits, source link, status mapping and local NWS comparison. Verified all 17 local queries against live public services. Zero qualifying orders returned. Santa Fe’s 37 public polygons and Coconino’s two carried No Evacuation Order. Public test incidents exist elsewhere. Exclude obvious exercises and never infer an order from a static zone. See [provider links, codes and limitations](guardian/x8-operations.md).
  - [x] **Regional debug build.** Guardian and data tests recorded 140 passes and one skip. Synthetic orders exercise each provider's geography, source ID, local codes, shelter orders, practice messages and no-order status. Built and hash-checked `dist/session-x8e-regional-debug.apk`. Physical delivery remains untested.
  - [x] **X8E · Second expansion (Dec 18).** Verified official maps and public incident queries for Teton County (WY), Fayetteville (NC) and Virginia Beach (VA). Guardian now has 20 local providers plus Cal OES and Oregon OEM across parts of 16 states. Virginia Beach returned a stale advisory. The other two queries were empty. Teton Level 1 means Avoid Area and its Voluntary Evacuation code means Information Only. Never announce that code as an order.
  - [x] **Manual local resources.** Added links near the last checked area for Pocatello (ID), Davis County (UT), Missoula County (MT) and Washoe County (NV). These pages do not count toward automatic coverage. Pocatello showed stale Go records, Davis omitted per-zone timestamps and no supported current order feed was verified for Missoula or Washoe. The inbox empty message is limited to feeds checked.
  - [x] **Second expansion debug build.** 141 tests passed and 1 skipped. Tested all 20 local providers with synthetic polygons and the four manual links by location. Hash-checked `dist/session-x8e-regional-2-debug.apk`. Handset checks remain open, especially Missoula County where automated HTTP access returned 403.
  - [x] **X8E · Third expansion (Dec 18).** Added Florida Division of Emergency Management and eight local views covering Franklin County (KS), Oxford (MS), Naperville (IL), Webster (TX), Woodland (CA), Butler County (IA), San Juan County (NM) and Tarpon Springs (FL). The pilot now has 31 supplemental providers across parts of 20 states. Florida state and local views are checked independently. Each incident still needs a matching polygon. See [agency maps and field meanings](guardian/x8-operations.md).
  - [x] **Source checks.** Franklin County Level 2 means mandatory evacuation. Ignore boil-water notices in the evacuation check. Eight live queries returned zero matches. Webster returned two stale records. Tarpon Springs briefly returned HTTP 503 and recovered. Fullerton remains excluded because the public view contained test incidents.
  - [x] **Third expansion debug build.** 142 tests passed and 1 skipped. Verified Florida state polling continues during a simulated municipal outage and stale reports are excluded for all 29 ArcGIS incident views. Hash-checked `dist/session-x8e-regional-3-debug.apk`. Live order and handset delivery checks remain open.
  - [x] **X8E · Fourth expansion (Dec 18).** Added Eau Claire County (WI), Harvey County (KS), Arvada, Broomfield and Yuma County (CO), Emmet and Shelby counties (IA), McKinney and Roanoke (TX), and Albany and Crook counties (WY). The pilot now checks 42 regional sources across parts of 21 states. Local coverage is limited to published incident polygons.
  - [x] **Source checks.** Traced 11 public emergency applications through their maps to the incident services. Checked coded values and geographic queries. Ten responses were empty. Harvey County returned a stale shelter notice. No fresh live order verified. Preserve Arvada and Crook County codes and Eau Claire and Albany county wording. [Provider list and limitations](guardian/x8-operations.md).
  - [x] **Fourth expansion debug build.** 143 tests passed and 1 skipped. Verified the overlapping Arvada and Broomfield provider envelopes and synthetic orders for all 40 incident views. Hash-checked `dist/session-x8e-regional-4-debug.apk`. Handset delivery remains unverified.
  - [x] **X8E · Fifth expansion (Dec 19).** Added Douglas County (CO), King County (WA), Marin County (CA) and Ruidoso (NM). Guardian Lite now checks 46 regional sources in parts of 21 states. Traced each public app to its incident view. All four live queries succeeded with zero matches. Exclude training and lifted records. Review King County terms before paid use. See [provider records](guardian/x8-operations.md).
  - [x] **Possible overlap.** In Guardian settings, Compare regional checks with NWS now counts matching evacuation or shelter actions with timestamps within 15 minutes. This counts paired checks, not unique incidents. No suppression or automatic merging. Incident-level review remains open.
  - [x] **Fifth expansion debug build.** 144 tests passed and 1 skipped. Checked the 15-minute boundary, missing timestamps, multiple polygons, unlike instructions and independent Jefferson and King county checks. Hash-checked `dist/session-x8e-regional-5-debug.apk`. Handset and live incident checks remain open.
  - [x] **X8E · Source status (Dec 19).** Profile → Settings → Guardian → Show warning source status lists the latest NWS and regional attempts, matching warnings, incomplete or unavailable responses and each source’s last complete check. Changing areas removes unrelated sources. Turning Guardian off clears the results.
  - [x] **Regional audit.** Added [read-only checks](tools/guardian/audit.py) for the 46 configured sources. All responded. The 13 rows from Harvey County, Webster, Virginia Beach and Cal OES were older than 24 hours. No fresh orders verified. Ely and Arkansas remain unconfirmed. See [instructions and review limits](guardian/x8-operations.md). Coverage remains partial across 21 states.
  - [x] **Source status debug build.** 144 Android tests passed and 1 skipped. All four Python audit tests passed. Hash-checked `dist/session-x8e-regional-6-debug.apk`. The status panel still needs a handset check.
  - [x] **X8E · Sixth expansion (Dec 20).** Added Missoula County (MT), Blaine and Gem counties (ID), Wasatch County (UT), Colusa County (CA) and Yosemite National Park: 52 regional sources in parts of 24 states, with Montana, Idaho and Utah new. These agencies use their own column names, so each entry now says where its ID, level and times are; they go through the same parser and checks. See [provider records](guardian/x8-operations.md).
  - [x] **Trial orders in Cal OES.** A Los Angeles "Evacuation Order" marked only `NOTES: This is a test` was in the live state layer. The app didn't read that field and would have alerted on it for its first 24 hours. It now reads NOTES, skips trial orders and shows a real note (for example, Flooding) in the alert.
  - [x] **Past incidents against NWS.** NWS relayed Blaine County's GO orders for Heather Ohio Valley and Indian Creek (Jul 18) and South Carey (Aug 26), under the same zone names as the county's layer: expect both alerts there. The NWS Missoula office sent no evacuation message on Jul 27 or 28 while the county was editing its Elder 1 Fire zones: a gap the county layer fills. Lifted zones go back to rest or inactive and leave the query. No lift message is sent, so none is announced.
  - [x] **Sixth expansion debug build.** All 148 data and guardian tests ran with one skipped and no failures, four Python audit tests passed, and all 52 sources answered the live audit. No fresh order was in any of them. Copied to `dist/session-x8e-regional-7-debug.apk`. Handset checks remain open.
  - [ ] **Field and coverage work.** Watch a live order, change of level and lift in the app. Confirm reuse terms with the agencies that state none (Missoula, Blaine and Gem counties). Waiting on others: Washington EOC's server omits its DigiCert intermediate certificate; Nevada's Washoe and Douglas counties publish through Perimeter, with no public feed found; Spokane, Davis and Washington (UT) counties publish no zone times. Merced and Kittitas counties need confirming as operational. Expansion into a state does not complete that state.

- [x] **X8F · Federal disaster declarations and weather radio.** Follow the detailed requirements below. *(Built; the phone checks are in docs/testing.md, Session X8F, Dec 20.)*

  **County context · Dec 18.** The offline directory covers 3,235 Census county areas and 6,545 NWS county-to-station entries before the full-county filter. Weather cards use the start point. Campground and shelter details use the selected point. Show call sign, frequency, approximate miles, SAME code and directory date where suitable. The initial FEMA snapshot covers 94 counties with recent nontribal county declarations without a recorded incident end or closeout. This is dated planning context. The [daily R2 workflow](.github/workflows/guardian-context.yml) needs its first successful default-branch run and a phone refresh test. Rebuild radio assets annually. See [data sources and caveats](guardian/x8-operations.md).

  - [x] **First publication verified.** The [daily job](https://github.com/J-Ellette/Ridgeline-GPS/actions/runs/50341020594) published the [national snapshot](https://maps.ridgelinegps.com/guardian/v1/declarations.json). Dec 18 included 94 counties or equivalents in 11 states and two territories. A declaration is planning context only.
  - [x] **Offline refresh checks.** Validate each declaration before replacing the cache. Keep the last usable snapshot on network failures, malformed rows and older or future files. A newer valid empty snapshot clears old declarations. Restart and fallback tests passed with all 40 map tests, both FEMA builder tests and 83 website tests. Debug assembly passed. Handset checks remain open.
  - [x] **Yearly station refresh · Dec 19.** The [first hosted rebuild](https://github.com/J-Ellette/Ridgeline-GPS/actions/runs/50498651186) passed both jobs. Reviewed the proposed branch and copied the verified radio file into the working tree. County geometry unchanged. Eleven Shelbyville WXK63 links added in Tennessee and two partial Ukiah WNG720 links removed in California. 6,554 total links before the whole-county filter. The next scheduled rebuild is Jan 15 at 10:23 UTC.
  - [x] **Route coverage · Dec 19.** Trail and saved-route weather cards now check sampled counties in route order. The first station stays visible, with an expandable list for later counties. Show SAME codes and approximate miles from the first sample in each county. Keep declarations visible even when radio details are collapsed. Show the snapshot date for empty matches and distinguish missing data.
  - [x] **Offline lookup.** Read county geometry and the radio directory once per lookup. Sample about every 2 km, up to 256 points, without drawing connections between disconnected track segments. Very fragmented tracks use selected endpoints. Brief crossings may be missed. Repeated county visits do not duplicate the same declaration.
  - [x] **Debug build.** 43 map tests passed and 0 skipped. Both FEMA builder tests passed. Verified the bundled radio, county and declaration files inside `dist/session-x8f-debug.apk` against the source assets.
  - [x] **Release checks.** Verify a handset refresh from R2, reopen offline, and compare the displayed station and SAME code with NWS for selected locations. The public R2 snapshot returned Dec 18 with 94 counties during the Dec 19 check. Verify the next scheduled publication. *(Moved to [docs/testing.md](docs/testing.md), Session X8F, Dec 20; still to be run. The scheduled publication part is done: the Dec 20 snapshot is live with 85 counties.)*

- [ ] **X8G · Guardian Pro saved places.** Keep local official warnings free and separate saved-place subscriptions from staff review.

  **Rules only · Dec 18.** GuardianPlaces creates separate watches per place and alert type only with Pro and explicit consent. It keeps independent baselines and combines matching incident IDs. Revocation or downgrade removes inactive watch memory. No user location is uploaded. Standalone UI, billing and geographic matching remain open.

  - [x] **Storage and authorization · Dec 18.** Added a [local Supabase migration](supabase/migrations/20261218000100_guardian_places.sql) and owner-specific save, list and remove tests. The 50 database tests passed. A separate Guardian purchase and explicit consent are required to save. Outdoors Pro and staff status confer no access. Expired places stop matching and can still be removed. Deleting the account clears its places.
  - [x] **Android client · Dec 18.** The repository and saved-place rule tests passed against simulated accounts and feeds. Checked consent before upload, account mismatch rejection, coordinate and radius payloads without labels or elevation, inactive places, failed removal and a successful retry. The free local watch has no dependency on this client.
  - [x] **Subscription lifecycle · owner approved Dec 18.** Expiry pauses monitoring and retains places and alert settings. Renewal automatically resumes retained watches. Owners can delete places at any time, including while expired. Renewal never restores a deleted place. See [Guardian operations](guardian/x8-operations.md).
  - [x] **X8G · Local labels and pending deletions (Dec 19).** The standalone repository stores labels and pending IDs in encrypted no-backup storage scoped to the backend and signed-in owner. Persist a deletion before contacting the server. A failed or interrupted call stays pending. Retry on the next place list or explicit retry. Block a save of the same ID while deletion is pending. Clear each confirmed deletion independently. No change to Outdoors or live delivery.
  - [x] **Repository tests.** All 61 integration and 351 model tests passed. Mock-server checks covered label privacy, owner changes, repository recreation, partial retry, failed deletion and unreadable local storage. No production database or handset was used.
  - [x] **X8G · Saved-place NWS matching rehearsal (Dec 19).** Added a [private matcher](supabase/guardian-matcher.mjs) using the active watch view and the archive’s supersession records. Prefer issued polygons, respect holes and radius, and use supplied official zone boundaries only when no polygon exists. Group matches by owner and report. Recheck consent, entitlement, geography, cancellation and expiry before handoff. No coordinates or labels in match results.
  - [x] **Local checks.** 162 database and website tests passed. Covered two owners sharing a place UUID, multiple watches, edits, deletion, subscription expiry, cancellations, missing zones, date-line geometry and the Android topic requirement. No production changes or live sends.
  - [x] **X8G · Persistent warning previews (Dec 19).** The [private queue](supabase/migrations/20261219000100_guardian_warning_previews.sql) keeps one row per owner and NWS report ID across polls. A new revision can enter separately. Resume pending work from the database, recheck eligibility and remove place IDs on completion. Purge expired records and cascade account deletion. Local rehearsal only. No production migration or live notification.
  - [x] **Local verification.** All 167 website and database tests passed. Covered competing polls and reviewers, recovery from a fresh queue read, retries after archive failure, cancellation, expiry, account isolation and a deletion during review. See [operations](guardian/x8-operations.md) for the sweep and cleanup steps.
  - [x] **NWS boundary lookup for private previews (Dec 19, local).** Queue and review can now resolve typed NWS affectedZones links when an issued polygon is absent. Only public zone identifiers go to NWS. Missing or ambiguous boundaries leave the check incomplete. The matcher checks the archive again after lookup to catch cancellations. Verified ORC001 live and covered cache expiry, failed lookups, retry and cancellation with synthetic tests. All 169 backend and website tests passed. No hosted worker or delivery enabled.
  - [x] **Private preview worker (Dec 19, local).** The worker scans recent archive entries in pages of 50, resolves missing polygons, queues matches, reviews pending entries in pages of 100 and removes expired previews. It returns aggregate counts only. SQLite and PGlite exercised 51 synthetic warnings, a boundary outage, 102 matches and one failed review recovered after restart without duplicate previews. All 170 backend and website tests passed. No hosted schedule, credentials or notification sends.
  - [x] **Staging database checks (Dec 19, local).** Miniflare D1 and PGlite exercised a restricted preview role and matching database identifiers. A wrong role or archive stopped the sweep before cleanup. The paired run removed one expired record, reviewed one synthetic match and suppressed replay. The role could not read the underlying places table or delete a current preview. All 171 tests passed. Staging SQL stays outside production migrations.
  - [x] **Preview recovery and boundary rehearsal (Dec 19).** Stopped a local sweep after enqueue, restarted with two overlapping sweeps and verified one new insert, two completed reviews, cleared place IDs and no duplicates on replay. All 171 tests passed. PGlite serializes statements, so independent hosted sessions remain untested. A separate live NWS ORC001 check matched Baker City and excluded Portland with both a zone reference and the same boundary supplied as a polygon. All watches and warnings were synthetic.
  - [x] **Hosted D1 staging archive (Dec 19).** Created ridgeline-guardian-stage with only reports, supersedes, indexes and one pairing marker. A synthetic SQL check returned one eligible alert, zero after cancellation and zero reports after cleanup. No production data copied, bindings changed or scheduled sends enabled. This checks the archive query only.
  - [x] **Hosted Supabase staging (Dec 19).** The isolated `ridgeline-guardian-stage` project is healthy and paired with the staging D1 marker. The guarded sweep rejected a wrong pairing and a restricted-role read of raw places. The hosted rehearsal recovered one pending warning after interruption, ran two separate PostgreSQL sessions concurrently, added one new preview, completed two reviews, and replayed with zero additional work. It removed its synthetic user, place, previews and archive reports. No production bindings or live delivery changed.
  - [x] **Provider acknowledgement and retry tracking (Dec 19).** Added an opt-in private staging ledger and atomic preview-to-delivery handoff. Recheck archive, consent and matched places before sending; use stable retry keys, a 30-second lease, and at most three attempts. Distinguish provider acceptance, permanent rejection, ambiguous failure and expiry. Hosted synthetic-provider acceptance passed; nothing was sent to Firebase or any device. No production schema or scheduler was changed.
  - [x] **Staging provider adapter and acknowledgement endpoint (Dec 19).** Added an FCM adapter that defaults to validation-only and requires an explicit recipient lookup; no real sends are configured. Added an owner-authenticated, per-delivery-secret receipt RPC in isolated staging, distinct from provider acceptance. The hosted rehearsal can exercise it with a synthetic owner.
  - [ ] **Staging and dispatch.** Validate geometry against real agency examples. Confirm a dedicated staging Firebase project and test recipient, then test real validation and device receipt separately; provider acceptance is not device receipt. Remaining alert kinds require separate matching rules.
  - [ ] **Standalone UI and reconnect.** Display pending deletions from local state even when offline. Explain that monitoring can continue until confirmation. Trigger retries after connectivity returns for the original account. Verify signed-out and expired states on staging.
  - [ ] **Standalone integration.** Connect the consent screen and verified Guardian purchases to the Android client. Test pending deletions offline, and connect geographic matching and delivery. No production migration, saved-place uploads or live alerts in this pass.

- [x] **X8H · End-to-end checks.** Exercise outages, replay, delayed updates, stale data, account access and device delivery. Verify monitoring remains automatic when nobody has the console open. *(Moved to [docs/testing.md](docs/testing.md), X8H, Dec 20; still to be run.)*

  **Verification · Dec 18.** Automated checks exercise the Oregon lifecycle, overlapping areas, expiry, offline directory lookup, FEMA filters and the shared review fixture. Follow [the pilot runbook](guardian/x8-operations.md) and [testing checklist](docs/testing.md) for device, account and outage checks. Keep the session open until those pass.

  - [x] **Automatic archive · Dec 18.** Read-only production checks showed 261 scheduled polls through 19:35 UTC at five-minute intervals. 258 succeeded, two reported incomplete pagination and one timed out. No rejected reports. A failed poll at 19:25 was followed by success at 19:30 and 19:35. The Worker runs independently of the admin page.
  - [x] **Timing sample.** Across 935 reports, agency issuance to recorded poll time had a median of 175 seconds and a 95th percentile of 355 seconds. All 43 delays over ten minutes came from the first archive import. This includes upstream delays and excludes phone delivery.
  - [x] **Replay and opt-out.** A simulated repeated NWS page now fails early. The next poll replays the overlap, stores a cancellation and avoids duplicates. Invalid links, endpoint changes, loops and page limits have separate diagnostics. The Android worker passes its zone through the check and rechecks consent and zone membership before recording alerts. A simulated opt-out during location lookup left the warning available to hourly polling exactly once. 17 Guardian and 84 website tests passed.
  - [x] **First handset delivery · Dec 19.** The isolated staging Firebase project accepted a validation-only request and a separate data-only delivery to a topic registered by the phone. The phone’s private WorkManager database recorded the exact synthetic ID and `SUCCEEDED`. The hint carried no notification text or real NWS report; this confirms handset receipt and refresh work, not a visible alert. Production live sending remains disabled.
  - [x] **Handset opt-out · Dec 19.** On the same staging phone, disabling the Firebase test switch cleared all 14 topic leases and completed all 14 Firebase unsubscriptions. Guardian and warnings stayed enabled.
  - [x] **Handset reconnect · Dec 19.** Re-enabling the Firebase test switch restored all 14 local topics. A second isolated hint reached the same phone and completed refresh work.
  - [x] **Handset Doze · Dec 19.** After seven minutes unplugged and locked, a third normal-priority staging hint was queued by the phone while still unplugged; WorkManager recorded `SUCCEEDED`. No visible alert was sent.
  - [x] **Handset airplane-mode recovery · Dec 19.** With no active network and Wi-Fi disabled, the exact staging hint was absent from phone work. After airplane mode was turned off, the same ID appeared and WorkManager recorded `SUCCEEDED`. No visible alert was sent.
  - [x] **Remaining field checks.** Verify delivery on a second device with the isolated pilot, including travel between zones. Complete real account isolation and review retention checks in X8C. *(Moved to [docs/testing.md](docs/testing.md), X8H, Dec 20; still to be run. Account isolation and review retention were completed in X8C on Dec 19.)*

  - [x] **Local checks · Dec 18.** Across model, data, Guardian, UI and map, 532 tests passed and one GeoPDF test was skipped. Website tests passed (74), as did both FEMA builder tests. The Firebase pilot assembled with placeholder configuration and the final receiver recompiled. The ordinary debug APK at `dist/session-x8h-debug.apk` contains the three verified county assets and excludes the pilot messaging service. No test messages were sent. Device and production rollout checks remain open.

**Website redesign follow-up.** Start with a labelled map and phone preview showing a real route, topo, elevation and offline use. Lead with “Plan your hike. Keep navigating when the signal disappears.” Bring free offline maps and account-free navigation forward. Walk through finding a trail, planning, downloading and navigating while recording. Feature the AT, PCT, CDT or John Muir Trail only where route details are ready. Separate free offline hiking from Pro syncing, sharing and server planning. Use Features · Trails · Pro · About · Sign in. Explain that the account map displays synced data. Review CalTopo, Komoot, FarOut, onX Backcountry, Gaia GPS, AllTrails and the [shared design discussion](https://chatgpt.com/share/6b245065-fdcc-83e9-8b37-bae853d8a53f) before redesign. The shared page could not be retrieved during this pass.

##### Implementation and test notes

- **Guardian Lite.** The [USGS past-hour feed](https://earthquake.usgs.gov/earthquakes/feed/v1.0/geojson.php) supplies earthquake ID, origin time, magnitude, depth, location, PAGER and the tsunami flag. The app ignores deleted reports, non-earthquakes and events outside the hour. Distance and direction are relative to Guardian's rounded position. Revisions with the same ID stay silent. As in D03 the first check establishes a baseline. A delayed hourly check can miss events.
- **Thresholds for review.** The first build uses the proposed M4 in the selected area, M5 within 100 miles and M6 within 250 miles. Yellow, orange and red PAGER events also qualify within 250 miles. The cap avoids worldwide alerts for distant earthquakes. These are provisional notification filters. Compare with felt reports before release. They do not predict local shaking. Users can turn earthquakes off independently.
- **Coastal alerts.** The USGS flag links to tsunami.gov. Only NWS warnings and advisories are presented as official tsunami messages. D01 checks the start, midpoint vertex and end of each matched public section while the tide card is open, with five-minute refreshes. Alerts describe current conditions even when the user browses another day. Sampling can miss a small area between points. Failed checks leave the offline tide calculations available and show a warning.
- **Recent earthquakes.** Turning the layer on fetches the USGS worldwide M2.5+ seven-day summary, separate from Guardian's hourly check. Purple markers scale with magnitude. The map displays the report age. Tap for the place, time, magnitude, depth if supplied and USGS link. A failed refresh keeps the last usable file. Older events age out. The optional per-trail FDSN history is outside this first pass.
- **Map check.** The emulator opened an M3.6 report 34 km northwest of Whites City, New Mexico, at 8.9 km depth. After an app restart in airplane mode, the same marker and report were available. Opening the external event page requires a connection. The emulator showed Android System UI and app not-responding dialogs during a busy cold boot. The map worked after relaunch. Recheck startup on a physical phone.
- **Build.** `dist/session-x8-debug.apk`. Model, data, Guardian, UI and map suites reported 523 passes and one skip. X8 remains open for monitoring, push, regional feeds, federal declarations, weather radio, Guardian presentation and field checks.
- **SOS.** Profile → Trip plan and check-in → SOS text contacts (moved there from the Profile list by the owner, Dec 20) stores optional mobile numbers in the app's private no-backup directory. First aid and Trip plan and check-in both open the messaging app with an editable draft. With no saved number the user selects a recipient there. The draft includes fix time, decimal coordinates, accuracy when available and an OpenStreetMap link. A fix at least one minute old is labeled last known. Without a fix the draft says location unavailable. No SMS or contacts permission is requested. The user presses Send. Group messages can require data.
- **Emulator.** In airplane mode, First aid opened Messages with the draft and link. After saving a fictional test number in Profile, Trip plan opened Messages with that recipient, the draft and the link. Nothing was sent. Physical phone delivery and the full-day traffic test remain open. See [testing notes](docs/testing.md#session-x8-first-pass--earthquakes-tsunamis-and-sos-drafts).

**Combined scope (Dec 17).** X8 absorbs the proposed X7A and X7B work. Keep it one session for planning and split implementation later if needed. Start with the X7 NWS client, WFIGS, Cal OES and the existing hourly fallback. X8 can proceed without FEMA feed access.

##### Emergency delivery and regional coverage

- [x] **Server monitoring (formerly X7A).** X8B's D1 archive now polls every minute (Cloudflare's supported minimum), preserving updates, cancellations and deduplication. The admin panel shows the latest attempt and successful check, and median/95th-percentile agency-to-archive latency; these are not handset measurements. The separate dispatch still runs each minute.
  - [x] **Dec 23 deployment:** website Worker version `fc04c97c-027b-420a-af87-f2f90cd8f2ae`; Cloudflare confirmed `schedule: * * * * *`. Production Firebase sending remains separate and disabled.
- [x] **Android push.** Coarse-zone Firebase hints share NWS IDs with hourly checks, verify the current watch and radius, and reject expired, cancelled or duplicate messages. Radius changes clear stale topics and queue a connected refresh. Release builds can include the receiver only with a separate production registration; ordinary builds omit it and the switch is opt-in. Staging is live; production still needs owner approval and credentials.
- [x] **Official state and county feeds (formerly X7B).** The pilot has 52 sources across parts of 24 states, including California, Oregon, Washington, Colorado, Arizona, New Mexico, Montana, Idaho and Utah; Nevada has manual county links. Washington's statewide public map is also linked manually because its automatic endpoint fails TLS. The registry records owner, status meanings and polygon boundaries; failed and empty checks stay distinct. Counties with no explicit reuse terms remain an owner-confirmation item before release.
- [x] **Lite and Pro review.** Official warnings for the current watch remain free and independent of Firebase or Pro. Pro saved-place matching reuses the same lifecycle rules in staging; standalone UI, billing and live saved-place delivery remain separate. X6 restrictions and preparedness stay informational. No paid speed feature is enabled.
- [x] **Delivery checks.** Test one in-area order, an update, a cancellation, an outside order and a state outage. Verify one initial notification across push and polling. Test Doze, lost connectivity, expired messages, location changes and opt-out. Measure latency, battery and data use on a physical phone. *(Moved to [docs/testing.md](docs/testing.md), X8H, Dec 20; still to be run.)*

##### Existing X8 safety features

- [x] **Earthquakes in Guardian Lite (USGS, public domain, no key):** the hourly check adds USGS's GeoJSON summary feed for the past hour (a few kB). Tell only shaking that matters: a quake USGS rates yellow or worse on its PAGER alert level, or above a magnitude that scales with distance (proposal: M4 within the area, M5 within 100 mi, M6 within 250 mi; set from the USGS "felt" data before building). One notification per quake, with magnitude, distance, direction, depth and the USGS event link; small quakes stay quiet
- [x] **Tsunamis:** a quake with USGS's tsunami flag gets a line saying to check tsunami.gov, never "no tsunami". The NWS's own Tsunami Warning and Advisory join D03's NWS alert types, and coastal tide-limited sections (D01) show an active tsunami warning above the tide times
- [x] **A "Recent earthquakes" map layer** (Outdoors; Offroad and MTB get it when built): the past week's M2.5+ from the same feeds, sized by magnitude, with the event page; the FDSN event API for a trail's past quakes if wanted. Online, cached for offline like the other live layers
- [x] **Federal disaster declarations (OpenFEMA, public domain, no key):** declarations from the Disaster Declarations Summaries dataset, fetched by a daily build job into one small file on R2 (like the snow job). Trail, route and campground pages say "Federal disaster declared in Larimer County: Severe Storms and Flooding, since Dec 3 (FEMA)" and that closures and damaged roads are likely; it's context, not a notification. Credit FEMA, no endorsement implied, per OpenFEMA's terms. Direct FEMA alert access is deferred to X7C. The declarations dataset is separate from the IPAWS archive. *(Built in X8F: shown on trail, saved-route and campground pages; the daily job last published Dec 20.)*
- [x] **SOS text to your emergency contacts:** one button on the First aid and Live Locator screens opens a text, already written, to your chosen contacts: "I need help. I'm at 37.81187, -107.66372 (±16 ft) at 2:41 pm, [map link]. Sent from Ridgeline GPS." It goes as an ordinary SMS, so it works with a single bar and no data. The app fills the message and you press send (Android's SMS app, no SMS permission: Google Play restricts that to default SMS apps). Contacts come from the device-only SOS list added to Profile in X8. Session 22B had only an email field for trip plans. Says plainly that it isn't a call to 911 and that text-to-911 isn't available everywhere. The idea is from SheGuard and SOS-alerter (no code used)
- [x] **Nearest NOAA Weather Radio transmitter, offline:** the NWS's station list (call sign, frequency, location, the counties each one covers) built once a year into the app's data; the Weather card and trail pages say "Weather radio: KXI49, 162.475 MHz, 18 mi" for the transmitter covering that county, and the SAME county code to program a radio. Check for a machine-readable copy of the station list first. The idea comes from the weather radio decoder projects (dsame, EAS_Listener, eas-station), whose code isn't needed *(Built in X8F: station, frequency, approximate miles and SAME code, from a file in the app that is rebuilt yearly.)*
- [x] **The Guardian screen's look,** modelled on FOSS Warn's (severity first, plain words, the issuing agency, when it ends, filters by kind): design ideas only, as FOSS Warn is GPL *(Built as the Alert inbox: severity first, issuing source, end time, filters by source and type.)*

##### Guardian alert panel feasibility (X8, Dec 17, 2026)

- [x] **Review eight candidate projects.** Source and licence inspection only. No third-party code, services or assets installed. None supplies a ready-to-embed Guardian panel.
- [x] **Build a native alert inbox in Guardian Lite.** Start with the existing Kotlin and Compose screens. Group current warnings by severity, with filters for source, kind and status. Show the original agency text, affected area, issue and expiry times, last successful check, update history and a source link. Distinguish a missed check from a cancellation. Acknowledging an alert marks it read on this device only. Keep official local warnings free. *(Moved to [docs/testing.md](docs/testing.md), X8A, Dec 20; still to be run. The inbox is built; only its checks on a phone remain.)*

  **Android progress, Dec 17.** Alert inbox sits above the watch settings. Current and History separate the latest reports from expired, superseded and previously seen reports. Unread works in either view. Source and type filters combine. Severity stays first when switching between newest and nearest. Unknown distances stay visible. An affected polygon containing the watch position gets an explicit label. Distances and position labels describe the sampled watch position, which may be older than the last check.

  **What opening a report does.** Show the available agency text, area, timing, source link and related versions. Mark just that version read on this phone. A new version starts unread. The worker keeps separate notification memory. Guardian retains up to 100 historical snapshots locally and clears the inbox when switched off. Individual notification taps carry the report key. The group summary opens Guardian without choosing a report.

  **Inbox build.** Updated `dist/session-x8-debug.apk`. The same five suites reported 525 passes, one skip and no failures, including the new ordering and warning lifecycle tests. See `docs/testing.md` for the remaining device checks.

  **Cancellation limits.** For a missing, still-live NWS report first seen in the past day, check up to 100 cancellation records from the last 24 hours for the sampled zones. Only an Actual Cancel referencing a known report can label it cancelled. A missing report, changed location or failed feed cannot establish an all-clear. Last complete alert check remains visible after a missed source. This still uses X7 polling and can miss short-lived alerts. Keep this item open until notification routing and the inbox layout have been checked on Android.

- [ ] **Decide whether staff need a separate web console when X8 monitoring goes live.** Give authorized operators a read-only view of feed health, last successful fetch, processing delays, rejected reports, duplicate matches and delivery failures. Keep individual locations, push tokens and service credentials out of the UI. Enforce staff roles on the server and log access. Guardian Pro may use the inbox for opted-in saved places. A paid account grants no staff privileges.
- [x] **Keep test alerts isolated.** Replay synthetic messages in a separate test environment with test recipients. No public warning authoring, approval, transmission or audio relay in Guardian. Future X7C concerns distribution only. *(In place: staging has its own D1, Supabase and Firebase projects and test recipient, and production live sending is off. Still the rule for later work.)*

**Repository decisions.** Revisions are the reviewed default-branch commits. Recheck licence notices and dependencies before importing any code.

| Project and revision | What could help Guardian | Reuse decision |
| --- | --- | --- |
| [wildfire-evac-app](https://github.com/kenzyi2024/wildfire-evac-app) · `1b1f7d04f` | Streamlit wildfire risk estimates. Its forecasts cannot establish whether an evacuation was ordered. | **Skip.** No reuse licence found. Keep predicted risk out of official alert status and notification triggers. |
| [GOV.UK emergency-alerts-admin](https://github.com/alphagov/emergency-alerts-admin) · `46c13a4a5` | Strongest staff-console reference. The [Flask application](https://github.com/alphagov/emergency-alerts-admin/blob/46c13a4a5f883319d3bf03feefc97268607cdbc1/app/__init__.py) relies on separate service clients, login and UK alert-authoring workflows. | **Adapt selected patterns.** [MIT](https://github.com/alphagov/emergency-alerts-admin/blob/46c13a4a5f883319d3bf03feefc97268607cdbc1/LICENSE) permits selective code reuse with its copyright and permission notice. Use role separation and review screens. A full fork would require replacing the UK backend and adding a Python service alongside Workers and Supabase. |
| [same-encoder](https://github.com/aaron-em/same-encoder) · `9f2f9f1ca` | JavaScript library for generating SAME audio. X8 weather radio needs transmitter frequencies and county codes. | **Skip.** [MIT](https://github.com/aaron-em/same-encoder/blob/9f2f9f1caaf15c309f2482a557471c1f1ba77cd7/LICENSE). No alert management UI or incoming alert parser. Use official station data for the radio card. |
| [OpenAlerts](https://github.com/sumeetkr/OpenAlerts) · `fe61b7230` | Research testbed for evaluating notifications. The [server manifest](https://github.com/sumeetkr/OpenAlerts/blob/fe61b7230d622028b4a4c392a7a369a94172a446/package.json) targets Node 8, Express 3 and MySQL. | **Testing ideas only.** No reuse licence found. Write independent scenarios for comprehension, duplicate suppression and geographic targeting using our existing mock feeds. |
| [EAS_Listener](https://github.com/wagwan-piffting-blud/EAS_Listener) · `41b7ed117` | Rust broadcast listener with a monitoring dashboard, event filters and history. Useful reference for distinguishing source health from alert activity. | **Design reference only.** [GPL-3.0](https://github.com/wagwan-piffting-blud/EAS_Listener/blob/41b7ed1172a458e66001974b51f5a9688edd4cfb/LICENSE). Keep its code and dashboard assets out of the proprietary app. Audio monitoring would add another ingestion system. |
| [IBM-Labs/cap](https://github.com/IBM-Labs/cap) · `5f5f07c9b` | Archived Go [CAP parser](https://github.com/IBM-Labs/cap/blob/5f5f07c9b0751262171fe104908ae02ef0212b33/go/cap/cap.go) and Atom support. Useful for comparing message references, expiry, polygons and circles. | **Conditional backend prototype.** [Apache-2.0 code](https://github.com/IBM-Labs/cap/blob/5f5f07c9b0751262171fe104908ae02ef0212b33/LICENSE), CC BY 4.0 documentation. Evaluate only if an accepted source needs CAP XML. Retain required notices, mark modifications and check fixture rights separately. Keep NWS GeoJSON for now. A parser alone supplies neither trusted provenance nor a dashboard. |
| [EAS Station](https://github.com/KR8MER/eas-station) · `42e537e3b` | Strongest monitoring reference. Its [dashboard](https://github.com/KR8MER/eas-station/blob/42e537e3b8e9f801e71a6195578b2b6286f269cc/README.md) combines deduplicated alerts, mapped coverage, system health and an operator audit trail. Broadcast verification checks radio output, not delivery to a phone. | **Design reference only.** [AGPL-3.0](https://github.com/KR8MER/eas-station/blob/42e537e3b8e9f801e71a6195578b2b6286f269cc/LICENSE) or a [commercial agreement](https://github.com/KR8MER/eas-station/blob/42e537e3b8e9f801e71a6195578b2b6286f269cc/LICENSE-COMMERCIAL). Sections 3 and 8 of the commercial terms restrict redistribution and third-party hosting and disclaim approval for life-safety use. The author specifies controlled research and training use. Keep its code, assets and broadcast functions out of Guardian. |
| [alertMe_v2](https://github.com/vskvj3/alertMe_v2) · `47457a7c1` | Android app built in Flutter and Dart for personal distress reports. Its [nearby list](https://github.com/vskvj3/alertMe_v2/blob/47457a7c118a21d04ca0ccefd4f62a10248bc04d/lib/pages/nearby_alerts.dart) compares distance and shows elapsed time. [Firebase handlers](https://github.com/vskvj3/alertMe_v2/blob/47457a7c118a21d04ca0ccefd4f62a10248bc04d/lib/main.dart) cover foreground and background messages. | **Mobile design reference only.** No reuse licence found. Build the inbox in Compose. The project focuses on user reports and has no evident staff console for official feeds. Its [direct SMS approach](https://github.com/vskvj3/alertMe_v2/blob/47457a7c118a21d04ca0ccefd4f62a10248bc04d/lib/utils/alert_sms.dart) differs from X8’s user-reviewed draft. |

- [x] **Guardian Lite mobile inbox from the alertMe_v2 review.** Keep urgent warnings first. Within a severity group, let users sort by newest or nearest. Show the issuing agency, age and whether the watch position lies inside the affected area. Use distance to a point or zone boundary when known. Keep alerts with unknown distance visible. Test that tapping a notification opens the same alert from the foreground, background and cold start. Keep personal SOS drafts separate from official warnings. No automatic sharing of location or medical details with nearby users. *(Moved to [docs/testing.md](docs/testing.md), X8A, Dec 20; still to be run. Built; only its checks on a phone remain.)*

- [x] **Monitoring view inspired by EAS Station.** Local implementation and synthetic checks are recorded under X8C above. Production verification remains open. In the proposed staff console, select an incoming alert to compare its official boundary with the area Guardian matched. Show the source ID, revisions, duplicate decisions, expiry and last successful feed check. Distinguish receipt by the server, push provider acceptance and confirmed device receipt. Show unknown when evidence is missing. Test a duplicate, a cancelled order and an offline device with synthetic data. Keep NWS as the current source and direct IPAWS access in X7C. *(Moved to [docs/testing.md](docs/testing.md), X8C, Dec 20; still to be run. Built; only the production check remains.)*

**Implementation path.** Extend `GuardianWarning`, `GuardianItem` and `GuardianStatus` to retain structured source, time, severity and reference fields. Keep a bounded local history separate from the notification deduplication memory. Use the same identifiers for polling and future push delivery. Build the user panel first. Defer a staff console until there is a server pipeline to monitor.

**Panel acceptance checks.** A simulated warning, update and cancellation form one history thread. A newer warning remains visible after the earlier one is acknowledged. Expiry and a missed refresh are distinct. An ordinary Lite or Pro account cannot access operator data. A test replay cannot reach production recipients.

**For Guardian Pro (the Guardian app), recorded in `docs/pro-free-features.md`:** earthquake context (shaking expected at saved places, aftershock forecasts, history); disaster declarations for saved places as notifications; push within minutes through a geofencing match on our server (Supabase with PostGIS, or Tile38, MIT, if PostGIS can't keep up), which needs saved places on the server and so is opt-in; loud alarms that get through Do Not Disturb for the most serious warnings, following redalert-android's approach (Apache 2.0; any code borrowed carries its notice).

**Not used (owner, Dec 16):**

- Dataminr Pulse (the Azure Sentinel and Cortex XSOAR connectors): an expensive enterprise service whose terms won't allow its alerts in a consumer app
- GDELT and NewsCatcher: news, not official sources, so false alarms; NewsCatcher is paid
- Copernicus Emergency Management Service and the Humanitarian Data Exchange: almost entirely outside the US
- DHS National Terrorism Advisory System: rare national bulletins, not tied to a place
- EPA Facility Registry Service: facility locations, not alerts
- life360-python: an unofficial API, against Life360's terms
- Location-sharing demos (flutter_tracker, quickstep_app, WhereAreYou, realTimeTrackingApplication, Live_location_tracking_using_flutter, live-location-tracker): hobby projects, most with no licence; Live Locator (22) and group hiking (X4) cover this. live-location-tracker works like a phishing link
- ulogger-android (GPL): our recorder (18A) does this
- ca-alert remains excluded. The eight Guardian panel candidates are reviewed above.
- emergency-alerts (Linux desktop) remains outside the Android plan.
- EAS-Encoder: for making alert tones, not receiving them

**Done when:** the delivery checks above pass, a verified regional feed reports an in-area test order and a missed check correctly, and the existing safety checks pass. A test M5 quake 50 mi away sends one Guardian Lite notification and a test M3 doesn't; a flagged quake says to check tsunami.gov; a trail in a county with a current declaration shows it, offline too; the SOS button opens a written text with your position with mobile data off; and a Colorado trail page shows its weather radio transmitter and frequency offline.

### Session SP1: State park links

**Goal:** a trail or campground in a state park names the state's park agency and links to its official site, its campsite booking and its fees. Added Dec 20, 2026 (owner). Trails on federal land already link to Recreation.gov (23F, R1); trails in state parks have no link.

**Status: ✅ Done (Dec 20, 2026), emulator-verified for Oklahoma; all 50 states checked.** APK: `dist\session-SP1-debug.apk`.

- [x] **The list:** 50 rows, one per state: agency name, official site, campsite booking site, fees or passes page, and the date each link was checked. Use the [America's State Parks directory](https://www.americasstateparks.org/state-park-agencies/) only to find them, then open and confirm every link on the state's own site. Leave a link out when the state has none (some parks are first-come or book by phone)
  - [x] **Dec 20:** [state_parks.tsv](core/model/src/main/resources/state_parks.tsv). 43 states confirmed on their own sites (the site links the booking page, or a helper read it). 50 sites, 50 booking links and 34 fees or passes pages; no fees link where the state's site has no statewide page
  - [x] **Owner, by hand in a browser (Dec 20):** Florida, Kansas, Maine, Massachusetts, Nebraska, New Jersey and Ohio, which refuse scripted visits, confirmed and dated. Oklahoma's booking link changed to TravelOK's state park bookings page
  - [x] **Oklahoma fees (owner, Dec 20):** the annual passes page on Oklahoma's booking site. How to pay at the park (text to pay, the parking app, machines) stays off the trail page: it changes, and the link covers it
- [x] **Don't copy from that site.** It's a private guide ("All rights reserved", no reuse terms or download found, Dec 20), not a government source. No park profiles, descriptions, prices or photos. Record this in `docs/permissions.md`
- [x] **No prices in the app:** they change every season, so link to the state's fees page
- [x] **Trail pages:** a "State parks" line in About, only when the trail's land manager is a state park. City, county and regional parks get nothing, as they usually book elsewhere. For a trail that crosses a state line, go by the state its start is in
  - [x] **Dec 20:** under Land in About: the agency's name, then Website, Book a campsite and Fees and passes buttons, each where the state has one. The state is the trail file the trail came from; a trail in two files goes by the one whose area holds its start ([StateParks.kt](core/model/src/main/java/com/jamesellette/trailmaster/core/model/StateParks.kt), [StateParkLookup.kt](core/data/src/main/java/com/jamesellette/trailmaster/core/data/trails/StateParkLookup.kt))
- [x] **Campgrounds:** the same line on a campground's sheet, only when it lies in a state park (check first that the app can tell; if it can't, leave this out rather than guess)
  - [x] **Dec 20: left out.** Campground places carry no land manager; only trails get one from PAD-US. Later, if wanted: tag campgrounds in `tools/mapbuild/pois.py` from the same cached PAD-US parcels, then show the line once a map rebuild ships it
- [x] **Offline:** the list ships in the app, so the agency's name shows with no signal; opening a link needs one
- [x] **Yearly check:** a script opens every link and lists the ones that fail or redirect to another site, for a person to review. States change booking systems
  - [x] **Dec 20:** `python tools/stateparks/check_links.py` lists failures, redirects to another site and unconfirmed rows. Many state sites refuse scripts; those are listed for a person to open. First run: 133 links, 15 to look at, nearly all refusals
- [x] Free, with no server. Record it in `docs/Free-Pro-Settings.md` and `docs/pro-free-features.md`, and its checks in `docs/testing.md`

**Done when:** a trail in an Oklahoma state park shows the state's agency with working links to its site, booking and fees; a trail in a city park and one on national forest land don't; the agency's name shows in flight mode; and all 50 rows have been checked on the states' own sites.

**Checked on the emulator (Dec 20):** Cedar Bluff Trail (Beavers Bend State Park, OK) shows "State parks: Oklahoma State Parks" in flight mode, with Website and Book a campsite; Book a campsite opened Oklahoma State Parks' booking site. Bluff Creek Trail (local park) and Cedar Lake Loop (Ouachita National Forest) show no State parks line. Oklahoma's fees link was added afterwards (the owner's annual passes page); its button is the same code as the other two. Unit tests: the list's 50 rows, parsing, which trails get the line, the state for a trail across a state line, and the database's trail-to-state query.

### Session SP2: National park visitor centers and campgrounds

**Goal:** visitor centers and campgrounds in national parks on the map, offline, with hours, water and first-come sites. Added Dec 20, 2026 (owner). The source is the [NPS API](https://www.nps.gov/subjects/developer/), which already supplies park alerts (23F). On Dec 20 it listed 715 visitor centers and 665 campgrounds.

**Status: ✅ Done (Dec 20, 2026), emulator-verified at Padre Island in flight mode.** APK: `dist\session-SP2-debug.apk`. The owner added the `NPS_API_KEY` GitHub secret (Dec 20); R2 gets its first file on the first monthly run (the 5th, or start `nps-monthly.yml` by hand). Until then phones use the copy in the app.

- [x] **Check first:** the API's terms and credit line for data shipped in an app, how many records lack coordinates, and how often hours change. Record the result in `docs/permissions.md`
  - [x] **Dec 20:** the API's guide points to the NPS disclaimer: NPS material is generally public domain, with credit to the NPS asked for; photos aren't used. 4 of 1,380 records have no coordinates (skipped) and 2 lack the longitude's minus sign (corrected). 681 visitor centers list hours and 560 carry dated holiday closures up to a year ahead, so a monthly refresh is enough
- [x] **Monthly job:** fetch `/visitorcenters` and `/campgrounds` into one small file on R2 with a manifest, like the RIDB job. The key goes in GitHub secrets, never in the app or the repository. If a run fails or comes back much smaller, keep the last good file
  - [x] **Dec 20:** [nps.py](tools/mapbuild/nps.py) and [nps-monthly.yml](.github/workflows/nps-monthly.yml), the day after the RIDB job. Like RIDB it has no manifest: phones revalidate one gzip (`nps/places-v1.db.gz`, 264 KB) by ETag. `/parks` is read too, for park names. Publishing refuses fewer than 400 of either kind, or a drop of more than 10% against the published copy. The same file ships in the app as `nps-v1.bin` so it works on first launch
- [x] **Visitor centers:** name, park, opening hours with holiday closures, phone, and a link to the park's page
- [x] **Campgrounds:** reservable and first-come site counts, fees, season, drinking water, toilets, showers, food lockers and cell signal, and the booking link where there is one. Unknown stays unknown, never "no"
  - [x] **Dec 20:** a blank field shows as "not listed"
- [x] **No doubles:** match against Recreation.gov (R1) and OpenStreetMap by distance and name. Show one marker, with each detail credited to its source
  - [x] **Dec 20:** Recreation.gov at build time, by the booking link's campground number, else the same name within 800 m (filler words, bracketed notes and the park's own name set aside): 519 of 662. Looser rules matched wrong places ("Cottonwood Cove Campground" with the RV park, a horse camp with its namesake, "Rio Grande Village RV" with the campground), so names must match. OpenStreetMap campsites and ranger stations on the map by the same name within 400 m. The sheet credits every source behind the marker, and a trail page doesn't list a matched campground twice
- [x] **No photos:** each may have its own copyright
- [x] **App:** map points in the existing place chips and their sheets, on trail pages when nearby, in flight mode, with the date the details were collected and "check with the park"
  - [x] **Dec 20:** campgrounds under Camping (on by default), visitor centers under Services ("Rangers, visitor centers and toilets"; renamed for SP2) with an "i" symbol. Trail pages list park places within 10 km of the start with today's hours, or first-come sites and water ([ParkPlaces.kt](core/model/src/main/java/com/jamesellette/trailmaster/core/model/ParkPlaces.kt), [ParkPlaceCatalog.kt](core/data/src/main/java/com/jamesellette/trailmaster/core/data/hazards/ParkPlaceCatalog.kt), [ParkPlaceSheet.kt](feature/map/src/main/java/com/jamesellette/trailmaster/feature/map/ParkPlaceSheet.kt)). The Recreation.gov catalog now shares its download-and-check code ([CatalogFile.kt](core/data/src/main/java/com/jamesellette/trailmaster/core/data/hazards/CatalogFile.kt))
- [x] Record it as Free in `docs/Free-Pro-Settings.md` and `docs/pro-free-features.md`, and its checks in `docs/testing.md`

**Later, not in this session:** the API's 17,631 places need sorting first. The NPS's national Points of Interest map layer returned no records on Dec 20; check it again.

**Done when:** in flight mode, a national park's visitor center shows its hours, a first-come campground shows its site count and whether it has water, and a campground that is also on Recreation.gov appears once.

**Checked on the emulator (Dec 20), in flight mode at Padre Island National Seashore:** Malaquite Visitor Center shows "Today · 9:00AM - 5:00PM", the week, the Christmas Day closure and the phone. Bird Island Basin Campground shows 34 first-come sites, "No water", toilets, showers, lockers, cell signal and the $8.00 fee. With the Recreation.gov chip on, Bird Island Basin and Malaquite campgrounds each show one marker, credited "National Park Service · Recreation.gov". The first run froze the app while matching markers on the main thread; that was fixed before these checks. Not checked on the emulator: the trail page list (no Texas trails installed). Unit tests: hours, closures, fees, marker merging, strict name matching, the bundled file's records, and the build script (`test_nps.py`).

### Session SP3: Opening hours and missing shops in resupply towns

**Goal:** tell long-distance hikers when the post office and shops are open, and fill in shops D04 misses. Added Dec 20, 2026 (owner). The source is [All the Places](https://alltheplaces.xyz/): store details collected from companies' own websites, about weekly, public domain (CC0). Some of it already reaches us through Overture (32,251 of our 374,412 Overture places).

**Measured Dec 20**, against our Overture places only, any kind within 200 m: 84% of 31,592 post offices already have one nearby (96% list hours), 45% of 20,534 Dollar Generals, 41% of 4,036 Walmarts and 99% of 1,947 Safeways (all with hours). REI, Kroger and Ace Hardware had no usable data in that run.

- [x] **Check first:** Colorado OSM audit (Dec 23): USPS 335/459 matched, 63 with hours; Dollar General 11/80, 2; Walmart 79/80, 79; Safeway 91/91, 41; Kroger 151/155, 84; REI 11/11, 9; Love's 22/23, 6; Pilot 5/5, 2. Some ATP duplicate records are not counted as OSM matches.
- [x] **Pick the chains:** USPS, Dollar General, Walmart, Safeway, Kroger, Albertsons, Publix, Food Lion, Giant (both regions), Giant Eagle, Trader Joe's, Whole Foods, REI, Love's and Pilot/Flying J.
- [x] **Monthly job:** `alltheplaces.py` reads selected spider GeoJSON files directly from completed runs; `monthly.sh` refreshes them and passes them to state and long-distance builds. Partial current Walmart (94) and Publix (108) used the Dec 5 complete runs (4,025 and 1,453); Dollar General used 20,534 rather than 15,536. The R2 build cache keeps each chain's last good file.
- [x] **Hours:** enrich matching OSM/Overture places by D04 kind/name/distance; OSM hours win. Missing current hours can keep the prior feature's hours and date.
- [x] **Missing shops:** add only near trails in state files, or as distinct extras in resupply towns, under D04's duplicate rules.
- [x] **Showers and laundry** shown on place sheets and town services when listed; explicit no remains distinct from unknown.
- [x] **App:** hours and collected dates on town services and place sheets, with "Call ahead: holiday hours may differ". All the Places credited alongside OSM/Overture.
- [x] Record the licence in `docs/permissions.md`, the tier (Free) in `docs/Free-Pro-Settings.md` and `docs/pro-free-features.md`, and the checks in `docs/testing.md`

**Build verification (Dec 23):** Colorado Trail data rebuilt locally: Breckenridge Post Office shows `Mo-Fr 08:00-17:00; Sa 10:00-13:00` collected Dec 19; Nathrop and Silverton also show collected USPS hours. Colorado state data contains Dollar General `atp:dollar_general:11547` exactly once, 38 m from City Park MUP; it is absent from both OSM and Overture. The app build and focused tests passed. The generated data has not been published; phone flight-mode checks remain.

**Done when:** in flight mode, a Colorado Trail town's post office shows its hours and the date they were collected; a Dollar General that OSM and Overture both lack appears once; and a build with a chain missing keeps that chain's last good data.

### Session 25: Performance, battery and accessibility

**Goal:** reliable on cheap phones in cold weather.

- [ ] Profile startup, map rendering and recording; add Baseline Profiles
- [x] **Blank screen after fast scrolling** (seen in Sessions 15 and 17C on the emulator): the whole app stops drawing until restarted, with its threads idle and no crash. The maps use MapLibre's Vulkan TextureView renderer; try the OpenGL build of MapLibre, and test on real phones first to see whether it's emulator-only. - This was an emulator-only problem.
- [X] **Tab-switch lag** (reported Dec 3 on an S26 Ultra, debug build): a visible hitch moving between tabs. It's drawing on the phone, not something a server would fix. Likely causes, to measure first:
  - debug builds run Compose much slower; compare against a minified release build
  - the navigation library's default 0.7 s crossfade between tabs; make it instant or about 150 ms
  - the Explore map is rebuilt (style and tiles reloaded) on every return; keep it alive between tabs
  - Baseline Profiles (above) for the tab screens
- [x] Battery test of long recordings; tune GPS intervals *(Moved to [docs/testing.md](docs/testing.md), Session 25, Dec 20; still to be run. Tune the GPS intervals only if the result calls for it.)*
- [ ] Storage limits and cleanup for offline packs
- [ ] TalkBack labels, font scaling, colour-blind-safe difficulty and steepness colours
- [ ] **60 fps panning on a real phone** (carried from Session 5's "Done when"), plus large-screen, foldable and landscape layouts
- [ ] **Offline storage tools** (deferred from Session 8): a storage overview and delete all
- [ ] **Offline maps update themselves** (idea, Dec 2): downloaded map areas, trail files and routing data refresh automatically when a new monthly build is out (on Wi-Fi and charging by default, with a setting), instead of a reminder
- [ ] Proper POI icons for the Outdoors map (deferred from 9B), replacing the font shapes
- [ ] **One style for cards and section headers** (moved from Session 23C4): the other screens move to the Profile and Settings look (an icon, a title and a line about it on each row).
- [ ] **Red-light night mode** (added Dec 2): a red-on-black theme and map style that keeps night vision for pre-dawn starts and camp

**Delivers:** a tuned app.
**Done when:** cold start under ~2 s on a mid-range phone; accessibility scanner shows no critical issues.

### Session 26: Field testing and QA

**Goal:** prove it works outdoors, not just at a desk.

- [ ] Instrumented tests for planner, GPX round-trip, recording recovery
- [x] Three real field tests: a short loop, a full day in a no-signal area, an overnight (multi-day) trip *(Moved to [docs/testing.md](docs/testing.md), Session 26, Dec 20; still to be run.)*
- [x] Integration checks on a real hike: Health Connect and Samsung Health, Strava upload, Bluetooth chest strap, watch heart rate. Import GPX files from at least three other apps. *(Moved to [docs/testing.md](docs/testing.md), Session 26, Dec 20; still to be run.)*
- [x] Fix-list from field notes; retest offline flows end to end in flight mode *(Moved to [docs/testing.md](docs/testing.md), Session 26, Dec 20; still to be run.)*
- [x] Flight-mode acceptance check: before each field test, the offline readiness check (Session 20B) must show the route fully covered, and the hike must then need nothing that it reported as missing *(Moved to [docs/testing.md](docs/testing.md), Session 26, Dec 20; still to be run.)*
- [ ] Run the instrumented tests in CI on an emulator (GitHub's Linux runners support it)
- [ ] **Security review** before release: the 3D WebView (page lock-down, bridge), the tile proxy and interceptors, the backend and its access rules
- [x] **Live Locator page in the field** (from Session 22): test the shared page through signal loss, reconnection, and link expiry or revocation *(Moved to [docs/testing.md](docs/testing.md), Session 26, Dec 20; still to be run.)*
- [x] **Upgrade test:** install an older release with saved recordings and offline downloads, upgrade, and check nothing is lost *(Moved to [docs/testing.md](docs/testing.md), Session 26, Dec 20; still to be run.)*

**Delivers:** a tested release candidate.
**Done when:** all three field tests complete with no lost tracks and no blank map tiles in downloaded areas.

## Continuance of V1 plans

**Planned:**

- iOS app and Apple Watch: the Kotlin Multiplatform restructure is Sessions 28A–28C; the full iPhone app, Apple Health and the Apple Watch app follow as their own sessions
- **Moved into v1 (owner, Dec 15):** the web planner, group hiking and location sharing, Bluetooth environmental sensors, GeoPDF import, FSTopo and fire restrictions are Sessions X1–X6, with more Guardian feeds as X7. **Moved back to later (owner, Dec 16):** Bluetooth environmental sensors (Session X3) and the web planner (Session X5, saved for a possible website makeover); both are at the end of this section
- **X9: AI route generation** (planned Dec 18, not assigned to v1): Pro on Android and the website, 5 generations per account per UTC day and 0 for Free. The Firebase/Gemini plan and paid-server entitlement rule are documented below.
- **Posting sightings to iNaturalist** (was Session 24D; moved Dec 13, owner: "a future addition, if at all. I like the way iNaturalist works for us now", where a trail's Wildlife section shows what's been seen and links out). The plan, if taken up: connect an iNaturalist account (OAuth with PKCE), add a sighting from the Record tab, a hike's photos or the Wildlife section, species by iNaturalist's name search (offline: species seen near the trail), per-sighting location privacy (obscured by default for threatened species), offline queue, and the member's own photo licence. Needs iNaturalist app registration first (`docs/permissions.md`). The full checklist is in git history (before Dec 13).
- Canada, a possible later expansion (Session 31), with Avalanche Canada (avalanche.org is in Session 21B). The app is US only (owner, Dec 15)
- Pushing routes to dedicated GPS devices (Garmin Connect IQ, Garmin handhelds by file, etc.)
- Paid sources (Purple Lizard, satellite outside the US, a tile provider or self-hosted vector tiles), and a paid tier for licensed premium layers only. Offline, GPX and safety tools stay free.
- **Integrations that need partner approval** (apply early, because approval can take months):
  - Garmin Connect Developer Program, COROS, Suunto, Polar: only for what Health Connect can't do, such as sending planned routes to the watch or reading data an app doesn't share with Health Connect. Activities and heart rate from these brands come through Health Connect in v1.
  - Komoot (partner API) for two-way route sync. In v1, Komoot works by file import.
  - Geocaching (API by partner approval)
- **Expedition and backcountry:**
  - satellite messenger interoperability (Garmin inReach, subject to access)
  - what3words locations (commercial licence)
  - wildfire apps such as Watch Duty (no public API; NIFC perimeters cover v1, and Guardian, Session D03, adds alerts where you are from the public feeds)
  - self-hosted sync (Nextcloud over WebDAV), Proton Drive
- **Field journal:** eBird observations, and hand-off to Seek, Merlin Bird ID and PeakFinder (posting to iNaturalist is listed above, if ever)
- **Moved here Dec 11:**
  - **Trail mile markers** (PCT, AT, CDT), from Session 17C: built and hidden; needs landmark miles. **PCT, AT, CDT and JMT done Dec 12** (the PCTA's centerline, CC BY 4.0; the NPS's mile points; the Forest Service's official CDT centerline and JMT itinerary miles); the Long Trail still has none
  - **Offroad app:** **MVUM** (Motor Vehicle Use Maps: where vehicles and dispersed camping are legal), from Session 9C

**Languages** (added Dec 2; Canada only if the app expands there): every string is already in resource files, so these are translations plus place names:

- **Spanish:** for Spanish speakers in the US (a large group, so worth offering in the US release too once it's ready)
- **French (Canada):** required for Quebec, where the Charter of the French Language makes French mandatory for apps sold there; also New Brunswick and Acadian areas such as Chéticamp in Nova Scotia
- **English** stays the default
- **Place names:** show OpenStreetMap's own names in the local language where they exist (`name:fr`, `name:es`, `name:mic` for Mi'kmaw, `name:gd` for Scottish Gaelic, `name:iu` for Inuktitut, and others), with the user's language first and the local name alongside, rather than translating names ourselves
- **Indigenous languages** (Mi'kmaw, recognised under Nova Scotia's Mi'kmaw Language Act since October 2022; Inuktitut; Cree; and others): place names on the map from the start; app translations only with the communities' involvement
- **Later, by demand:** Mandarin, Punjabi, Arabic and Tagalog (the largest non-official languages in Canada), and Scottish Gaelic for Cape Breton
- Units, dates and number formats follow the phone's locale; Canada would default to metric

### Session M6: Cell signal

- [x] `tools/mapbuild/coverage.py`: each major carrier's outdoor mobile coverage from the FCC's National Broadband Map (Broadband Data Collection; AT&T, T-Mobile and Verizon; 4G LTE and 5G-NR), simplified into one vector PMTiles overlay with carrier and technology fields, on R2 with a manifest. Colorado is the initial state; raw GeoPackage downloads use the FCC API's `/availability/{file_id}/2`. The FCC requires a username and token (`FCC_API_USERNAME`, `FCC_API_HASH` as GitHub secrets). Published Dec 23, 2026: filing 2026-06-30, 25,596,317 bytes, 260,905 input features, 700,214 tiled features; the manifest and archive byte ranges were verified. The workflow checks quarterly for a new filing and can publish it after review.
- [x] A "Cell coverage" overlay with a carrier picker, downloadable with an area like the other overlays
- [x] The offline readiness check and Live Locator setup say "the carrier claims no coverage along this route for X miles" when a carrier is selected and data is known; missing data is not a gap
- [x] Wording: the carriers' own claims, not measured signal ("the carrier claims coverage here", never "you'll have signal"), above all in mountains and canyons
- [x] Credit: "Map layer based on FCC BDC" on the map and "Source data: FCC Broadband Data Collection" in About. The data is public domain; the FCC asks for the credit (`docs/permissions.md`, checked by the owner Dec 14)
- [x] Free in `docs/Free-Pro-Settings.md`; checks in `docs/testing.md`
- [x] Nationwide build: 50 states plus DC in five-state batches, two batches at a time; raw files and state rasters are deleted as they go. The nationwide archive has its own key for the same FCC filing, so it cannot overwrite Colorado before publication. The workflow defaults to nationwide and publication stays an explicit choice.
- [x] Nationwide publication (Dec 23, 2026): filing 2026-06-30, 7,024,493 input features, 734,979,166-byte archive; manifest and byte ranges verified. Missing: Alaska T-Mobile (unknown), Texas Verizon 5G (Verizon 4G retained). No older-filing fallback was needed.

**Done when:** in Colorado, the overlay matches the FCC's own map for each carrier at a few checked places, and a route through a coverage gap is flagged with its length.

### Session X3: Bluetooth environmental sensors

**Moved here from v1 (owner, Dec 16).**

**Goal:** temperature, humidity and pressure from a small Bluetooth sensor clipped to a pack, live while hiking and saved with the hike.

- [x] The standard Environmental Sensing Service (temperature, humidity, pressure) and RuuviTag's published RAWv2 / Data Format 5 broadcast. Others only where the maker publishes the format (no reverse-engineered or encrypted ones). Sources: [Bluetooth ESS 1.0](https://www.bluetooth.com/specifications/specs/environmental-sensing-service-1-0/) and [Ruuvi data formats](https://docs.ruuvi.com/communication/bluetooth-advertisements/data-format-5-rawv2).
- [x] Paired in Connected apps like a heart-rate strap (19B); shown on the Record tab and in its Environment panel; fresh readings are saved on the hike's points. Read-only ESS characteristics are polled every 15 seconds; notification/indication devices use their own cadence.
- [x] On the hike page: separate temperature, humidity and pressure charts; export in GPX extensions and a per-point CSV. Blank CSV cells mean missing, not zero; old hikes remain unchanged.
- [x] A sensor's pressure helps the altitude where the phone has no barometer; a present phone barometer always wins. Stale external pressure stops contributing after two minutes.
- [x] A pretend sensor for the emulator (debug builds only), like the pretend strap: Connected apps → Use pretend sensor; Send sample reading supplies 18.5 °C, 55%, 1013.25 hPa.

**Done when:** a RuuviTag (or the pretend sensor on the emulator) shows live temperature on the Record tab and its readings are on the saved hike's chart.

### Session X5: Web planner in the browser

**Moved here from v1 (owner, Dec 16). Website implementation live Dec 18, 2026; BRouter trail snapping is still planned below.**

**Goal:** plan a route at ridgelinegps.com on a big screen and find it on the phone.

- [x] ridgelinegps.com/plan: the Outdoors map (the same PMTiles on R2, MapLibre GL JS), trails and POIs, and manual waypoints connected by straight lines. No account is needed for the local draft; sign in to save and reopen account routes.
- [ ] **Website routing:** BRouter with our own routing data on a small server (a cost the owner decides; the sheet's fallback router in the tech stack). The phone keeps routing offline as now. The web planner does not snap to trails yet.
- [ ] **Entitlement (Dec 18):** website BRouter snapping is **Pro** and requires sign-in to a Pro account; Free sees “Upgrade to Pro to use this feature”. The current manual planner, elevation and moving time stay Free; Android's offline snapping stays Free. No background routing calls for Free users.
- [x] Elevation profile from the same elevation tiles; distance, climb and moving time as on the phone
- [x] Saved to the account and on the phone through sync (23E); open and edit the phone's synced routes (complex routed/staged phone routes open as manual copies); GPX import and export
- [x] Works with a mouse and keyboard; not a replacement for the phone's offline planner

**Done when:** a route planned in the browser appears on the phone after sync, with the same distance and climb, and opens offline. This is implemented; cross-device owner verification is still in `docs/testing.md`. The separate paid BRouter feature remains future work.

#### Session X7C: Get direct access to FEMA IPAWS

**Future fix, outside v1.** Stay with NWS for now. The [NWS coverage notes](https://www.weather.gov/documentation/services-web-alerts) explain that its feed omits some non-weather emergency alerts.

- [ ] Apply for the **FEMA IPAWS All-Hazards Information Feed** as an alert **distributor**. We would request access to receive and relay public alerts only. We would not request authority to issue alerts.
- [ ] Contact [ipaws@fema.dhs.gov](mailto:ipaws@fema.dhs.gov) about the required Memorandum of Agreement (MOA). Follow [FEMA’s application guidance](https://content.govdelivery.com/attachments/USDHSFEMA/2020/09/24/file_attachments/1554592/IPAWS%20All%20Hazards%20Information%20Feed.pdf).
- [ ] After approval, integrate the live feed with X8 delivery and check for overlap with NWS and regional alerts. Preserve the issuing authority, original instructions, affected area, expiry, updates and cancellations.

##### Expected additional coverage

- Evacuation orders
- Shelter-in-place warnings
- Civil emergencies
- Hazardous material incidents
- Law enforcement warnings
- Other government-issued emergency alerts

**Done when** the agreement is in place and test messages reach the intended area once, with updates and cancellations handled across all sources.

### Session X9: AI route generation in Android and on the website

**Planned Dec 18, 2026.** The owner chose Firebase AI Logic / Gemini for the AI layer and the existing Ridgeline backend for trail data, safety checks and quotas. This is a **Pro feature for Outdoors on Android and ridgelinegps.com**, not a replacement for ordinary search or the free offline planner. It was implemented and tested, then paused on both surfaces.

**Goal:** a user can type, for example, “Plan me a 3-day hike, with camping, no fire restrictions, and dogs allowed—within 150 miles of my location”, then review real candidate routes and save one to their account.

#### X9A · Shared request and day-hike search · Dec 18

- [x] **Local Worker prototype.** Android and web can use the same [POST handler](website/src/route-generation.js) at `/api/routes/generate`. Its JSON contract takes a request UUID, a prompt, a two-letter state code and an origin in latitude, longitude order. The Worker gets the account ID from Supabase Auth, checks Outdoors Pro, and calls the quota functions before the parser. No account ID supplied in the body can select the owner.
- [x] **Grounded results.** Search one selected state in a single pass through the existing compressed trail file. Return up to three results by distance to the trailhead. IDs, geometry, dog tags and links come from Ridgeline data. A dog requirement excludes missing or negative dog tags. These are trail candidates only. No legal access guarantee or automatic save.
- [x] **Local checks.** All 88 website tests and three quota tests passed. The fixture for the three-day request shows unresolved campsite and fire checks and releases its reservation. The tests use an isolated parser and synthetic trail file. No real prompts, paid requests, production quota changes or new deployment.
- [ ] **Next.** Connect a private Gemini parser with a reviewed prompt and budget. Keep precise location separate and explain that text typed in the prompt reaches the provider. Validate constraints beyond the first supported fields, check real route files, add overnight evidence and dates, and connect both clients. Verify concurrent reservations and ambiguous timeouts in staging before rollout.

#### X9B · Private Gemini adapter and browser planner · Dec 18

- [x] **Private adapter implemented locally.** [Worker](tools/route-parser/worker.mjs) uses the [Gemini generateContent API](https://ai.google.dev/api/generate-content) with structured JSON, a fixed instruction, 1,000 input characters, 1,024 output tokens and an eight-second provider timeout. Only prompt text is forwarded. The response can ask for a radius, duration or simpler request. No prompt, coordinates or account data are written to the budget database.
- [x] **Cost control.** A separate D1 counter limits attempts across all users per UTC day, including provider failures. It requires an explicit attempt limit, server key, model ID and D1 binding. This bounds requests, not dollars. The Outdoors allowance still covers five successful generations per day, independent of web snaps.
- [x] **Browser prototype.** The [planner panel](website/public/planner-ai.js) stays hidden without server configuration. It offers sign-in, checks Pro, reads remaining uses before submission and after search, and uses the map center and a state abbreviation without requesting device location. A selected result opens a local editable draft. Replacing an existing draft asks first. Saving to the account stays a separate action.
- [x] **Real trail data.** Initial Colorado search near Boulder returned two trails the planner could not edit. Search now skips multipart lines and geometry over the existing editor limit before ranking. Rechecked the published Colorado file from 40.01, −105.29. Panorama Trail, Red Rocks Trail and 6th Street Connector Trail opened as 17, 12 and 10 point draft objects. All three public trail pages returned HTTP 200. No paid inference was involved.
- [x] **Automated checks.** 91 website tests passed including simulated Gemini responses, attempt limits and draft conversion. Three quota tests passed separately.
- [x] **Staging.** The private service and quota migration are deployed; the live browser Pro flow passed. Confirm spend controls, privacy disclosures, sign-out and timeout behavior; run the Android flow with test accounts and compare more parsed constraints with real examples. Reviewed overnight agency evidence remains open. *(Moved to [docs/testing.md](docs/testing.md), X9B, Dec 20; still to be run. For when the AI pilot is turned back on. Reviewed overnight evidence stays open under X9C, Live acceptance.)*

#### X9C · Android, itinerary checks and production pilot · Dec 18

- [x] **Private deployment.** Deployed `ridgeline-route-parser` without a public URL. The model is `gemini-3.1-flash-lite`. The dedicated D1 database counts all provider attempts across users, capped at 10 per UTC day during the pilot. This is separate from the five successful AI searches per Outdoors Pro user.
- [x] **Database rollout.** Applied and recorded only `20261218000200` with owner approval. Confirmed authenticated users can read their balance and cannot claim slots. The trusted service can claim. The independent Guardian tables remain undeployed.
- [x] **Website deployment.** Bound ROUTE_PARSER to ridgeline-site. Confirmed the disabled pilot hid AI, then enabled it for live verification: GET reported `{"enabled":true}`, signed-out POST returned 401, and the planner and client script returned 200. In the live browser the signed-out AI panel offered sign-in and hid the form. The pilot is now paused again. The normal five-minute Guardian trigger remains configured.
- [x] **Android interface.** Plan → Find a hike with AI. Its full-width tonal button matches Generate a hike. Sign in, check the allowance, and use a recent phone position when available or explicitly choose the last known position; state and coordinates can also be entered manually. Trail details open in the native trail screen, using downloaded state data offline, and a missing trail offers Open Offline. Previous AI results stay available for the same account without another paid search. Opening in the route editor creates an unsaved draft. The existing offline loop generator remains independent.
- [x] **Overnight prototype.** The [itinerary checks](website/src/itinerary.js) split two to seven days at distinct reviewed camps near route vertices. Verify site ID, government source link, permission, recency, validity through the trip and dog access. Display overnight stops and distances as a preview. Only the trail line transfers to the editor. No campsite booking or permission is implied by a map marker.
- [x] **Fire evidence.** A current X6 file and successful source checks are required for a no-known-restrictions search. Test the full route against boundaries, including crossings between vertices. Missing coverage and an explicit request for verified unrestricted use remain unresolved. A source listing none does not authorize a fire.
- [x] **Synthetic checks.** 95 website tests passed, including a three-day trip with two synthetic approved stops, expired permissions, failed feeds and a narrow fire order. Verified the live archive file formats. No synthetic records were published.
- [x] **Live parser and secrets.** The single synthetic day-hike smoke test passed on retry (dog and 15-mile radius); the private D1 counter recorded both attempts, including the failed first attempt. Confirmed `GEMINI_KEY` is only on `ridgeline-route-parser` and `OUTDOORS_SERVER_KEY` is on `ridgeline-site`. The separate 10-attempt UTC cap remains in place.
- [x] **Live browser Pro flow.** The signed-in owner saw 5 of 5 remaining; one real Colorado day-hike request returned three linked dog-allowed trails and showed 4 of 5 remaining. The first candidate opened as a 22-point unsaved local draft. No account save was performed. The quota was verified in production, and the global attempt counter reached 3 including the earlier isolated failed and successful calls. The planner map now has an opt-in Locate me button that centers the map and fills the state when known; it never sends the device position to Gemini.
- [x] **Paused.** The Android entry point and website panel are hidden; the public endpoint reports disabled and rejects POST before authentication or quota. The private parser, secrets and quota database are retained for a future pilot. Ordinary route planning and map controls stay available.
- [ ] **Live acceptance.** Test the signed-in Pro flow on Android end to end. Publish reviewed camping evidence before advertising overnight availability. Add dated trips, campsite access paths and persistence of daily stages. No production camping permission dataset was supplied.

#### Full X9 acceptance checklist

- [ ] **Access and quota:** **5 route generations per Pro user per UTC day**, shared across Android and the website; **0 for Free**. The website requires sign-in to a Pro account. Android uses the same account to count usage across devices; if Pro is only on the phone's store account, ask the user to sign in to use AI. Signed-out website visitors are prompted to sign in; Free sees **“Upgrade to Pro to use this feature”** and never starts a paid AI call. Show remaining usage and reset time. A valid completed generation that returns a route/itinerary counts once; “Try another” is a new generation. Invalid requests, provider failures and no-match results do not consume quota; retries with the same request ID are idempotent. Ordinary search, edits, saving and GPX are not generations. Guardian Pro alone does not unlock Outdoors AI.
- [ ] **Firebase setup:** the owner reports the Firebase project is set up and `app/src/debug/google-services.json` has been added for the debug Android app; it is Git-ignored. Register the website and production Android app separately as needed, use the same Firebase project for AI, enable App Check for Android and web, and check the model/provider and billing configuration before rollout. Keep service credentials server-side; never commit private keys or the local Firebase registration. Firebase AI Logic is the client SDK; the backend still owns data access, entitlements and quotas. Supabase remains the Ridgeline account and entitlement system.
- [ ] **Shared API and model:** use Gemini through Firebase AI Logic for Android and web, with structured output and function/tool declarations. The existing Cloudflare Worker is the trusted data/entitlement boundary: it searches Ridgeline data, checks usage and returns only sanitized results. The model interprets natural language and explains candidates; it must not invent trail IDs, geometry, permits, access, camping or fire rules. For strict quota and prompt controls, prefer the Worker-mediated Gemini call using the same Google/Firebase project; do not duplicate the quota in clients. App Check is abuse protection, not user authentication. Set timeouts, output limits and a spending cap; log model failures and quota outcomes without prompt/location data by default.
- [ ] **Search and itinerary:** extract days, radius, camping, dog rules and fire rules into a typed request; distinguish “no known restrictions” from “verified no restrictions”. Start with nearby day hikes and overnight candidates, then assemble 3-day stages from real trail geometry and legal campsites where supported. Default radius is to the trailhead; show the measured distance and let the user change it. Ask for clarification when dates or another constraint would materially change the answer. Use the existing trail, campsite, dog-rule, fire-restriction and route/stage data; do not send exact coordinates to Gemini when a coarse search area or backend-only lookup will do.
- [ ] **Truth and safety:** return trail links, source/issuing agency and freshness where available. Dog rules and camping legality may differ between a trail, park section and campsite. Unknowns stay unknown; failed or stale fire-restriction checks never mean “no restrictions.” Do not present a candidate as meeting a hard requirement unless verified; show unresolved checks separately and link to the land manager. The model never asserts a safe route, a legal campsite or a fire exemption. Include a clear safety disclaimer and leave normal trail search available.
- [ ] **Experience and privacy:** show progress, a short ranked list with reasons and gaps, and let the user open a candidate in the existing planner, edit it and save it. Do not silently create a route. Ask for location only when needed; never send account details, exact position or conversation history to Gemini unless a reviewed feature explicitly needs it. State what leaves the device and what is retained; no prompt logging by default. The AI needs a connection; ordinary search, saved routes, downloaded maps and offline navigation stay available without it.
- [ ] **Tests and rollout:** cover Free=0 and Pro=5 across Android and web, concurrent requests, retries, day rollover, sign-out and downgrade; test that Free never reaches Gemini. Use a fixture for the example request, plus missing dog rules, stale/failed fire sources, explicit “no restrictions,” and no matching campsites. Verify result IDs and geometry against Ridgeline data, run a cost/latency pilot, and test flight mode and account deletion. Add checks to `docs/testing.md`; update the privacy/data-safety and permissions notes before launch.

**Done when:** a signed-in Pro user can request an itinerary on Android or web, see real linked candidates and honest gaps, save a route, and use only five successful generations in a shared UTC day; a Free user sees the upgrade message and never invokes the paid model. Offline planning and navigation remain unchanged.

### Future website feature: BRouter trail snapping

- [ ] Come back to **trail snapping in the browser route planner** (`/plan`): snap waypoints to mapped hiking trails instead of connecting them with straight lines. Keep the phone's existing offline routing; this is for planning on the website.
- [ ] **Pro only (owner, Dec 18):** require sign-in to Outdoors Pro. Limit web snapping to five snaps per UTC day per account, separately from AI generations. Free sees “Upgrade to Pro to use this feature”; never send a Free user's routing request to the paid server. Android's offline BRouter snapping stays Free.
- [ ] The owner already has a Cloudflare account attached to the app. Investigate a small BRouter service on Cloudflare Containers (or another small Java-capable host if it fits better), using our own routing data. The Android routing mirror currently has **92 tiles / 1.79 GB** for the US (`tools/mapbuild/README.md`, Routing data). Do not send a visitor's route coordinates to a public third-party router.
- [ ] **Hosting estimate, Dec 18, 2026:** Cloudflare [Containers pricing](https://developers.cloudflare.com/containers/platform/pricing/) requires Workers Paid at **$5/month** plus usage; a rough budget for a small always-on setup is **$10–$25/month total**, depending on CPU, memory and disk usage. This is a planning estimate, not a quote; check actual usage and the account's current plan before provisioning. No service or recurring charge is authorized yet.
- [ ] Before enabling it: confirm BRouter's hiking profile and data compatibility, test a few known trails, expose routing failures explicitly, and keep manual planning available when the service is unavailable.

### Website ideas still open (from the supplied website PDF)

The supplied **Ridgeline GPS Website.pdf** is a design proposal, not a list of requirements or an authorization for new services. The website already has the homepage redesign, `/map`, trail discovery and individual trail profiles, `/plan` (manual routing, GPX, elevation, moving time and account sync), `/account`, `/community`, `/guides`, `/historical` and the public `/guardian` dashboard with route-aware advisories. These are the remaining ideas; prioritize them separately rather than treating them as blockers for the current site:

- **Discovery and trail profiles:** dedicated `/explore`, `/trails` and `/destinations` pages for discovery by activity or region; richer trail pages with photos, narrative, current conditions, permits, amenities, provenance and public reviews/trip reports. The current `/map` already has difficulty, route type, distance and gain filters; the PDF's remaining filters include duration, accessibility, surface, camping, water crossings, dogs and seasonal closures. Publish only verified facts, not unsupported defaults.
- **Product and membership pages:** dedicated Outdoors, Offroad, MTB and Guardian pages; `/pricing`, `/downloads`, `/features`, `/support` and `/about` if needed. The homepage already introduces the apps, Free/Pro and the account; do not publish prices before launch (the existing owner decision).
- **Guardian expansion:** the current dashboard covers NWS active alerts and NIFC wildfire incident points, plus local route checks. The PDF also proposes fire perimeters/containment, radar, river gauges, air quality, earthquakes, official trail/road closures and avalanche information; these are separate source and UI work. The current wildfire points are not perimeters.
- **Community and account expansion:** board, public profiles and messages are live. The PDF also proposes an activity feed, trail reviews, shared routes, challenges and connected-service activity integrations. These are separate from existing share links and account sync; confirm consent and partner access before adding integrations.
- **Advanced map and planner tools:** optional satellite/other base maps, more terrain tools (slope, contours, viewshed or 3D), richer route editing, additional file formats (KML/KMZ/GeoJSON), and offline web capabilities. The current web planner's manual tools and GPX are already live; paid trail snapping is tracked above. The PDF's suggested framework and backend stack are not requirements; retain the existing Cloudflare Worker/Wrangler architecture.

### 6. Trip Assistant (website; after X9 AI route generation)

**Future, not in v1. Moved to the bottom Dec 18, 2026 (owner): come back after we wire up the AI assistant (Session X9).** The proposed `/trip-assistant` is a separate website milestone, not a replacement for the public `/plan` or for X9's basic route generation.

- [ ] Build on X9's model, backend trail data, account entitlement and shared quota; do not duplicate the AI setup or bypass those checks. It is Pro on the website and Android when implemented under the paid-server rule. Free gets **“Upgrade to Pro to use this feature”**; signed-out website visitors must sign in. Do not authorize another paid service or quota separately.
- [ ] Suggest multi-day trips from real trail geometry and available conditions, with a clear distinction between an **advisory** and a **guarantee of safety**: never promise a safe route, verified access or legal camping from missing data. Show source/freshness and gaps, and link to Guardian and land-manager information. Distinguish “no known restrictions” from “verified no restrictions.”
- [ ] Later, consider connected-trail recommendations, forecast comparisons, equipment checklists, camping discovery, offline preparation and historical points; personalized suggestions from authorized activity history are opt-in. Let users inspect and edit candidates in the planner; do not silently create a route.

**Done when:** a signed-in Pro user can review a suggested multi-day itinerary grounded in real trails and available conditions, see what is unverified, and choose whether to open or save it; Free never reaches a paid service, and the UI never implies a safety guarantee.

## Future Outdoors Pro additions · Exploration and Intelligence (E01–E10)

**Owner decision · Dec 18, 2026.** All ten sessions are proposed for Outdoors Pro after v1. They are outside the Session 27 release checklist. The session numbers suggest a development order. None requires AI assistance or a Guardian Pro subscription.

**Shared requirements.** Preserve existing Free features, including historic map comparison, offline routing, basic water information, safety alerts and personal records. Apply the Outdoors Pro entitlement to the additional tools below. Use downloaded data and on-device calculations wherever possible. Show coverage, source dates and missing information. Test each applicable workflow in flight mode and retain access to personal records and exports after a subscription lapses.

### Session E01 · Water Intelligence

**Goal.** Identify the longest stretches of a planned route between mapped water sources and help hikers evaluate the evidence for each stop.

- [x] Use route geometry, water POIs, stream gauges and community observations from Sessions 13, 16A and 21B. Order stops by distance along the walk and show how far each lies off the route.
- [x] Calculate distance and ascent between stops, including the start and finish. Highlight the longest mapped gap for each stage and the whole trip. Handle reversed routes, out-and-backs and repeated visits to a source.
- [x] Separate taps, springs, crossings and gauges. Show report age and recent dry or flowing observations. Show mapped seasonal notes separately; community history is only 30 days, so the UI says there is not enough history to infer a seasonal pattern. A mapped point or gauge reading cannot establish availability or potability.

**Done when** a downloaded route with a known 9.4-mile gap shows the correct endpoints, distance and climb offline. A route with no mapped sources clearly describes the missing information. The Android model test verifies the 9.4-mile gap and climb; physical flight-mode verification remains in [docs/testing.md](docs/testing.md).

### Session E02 · Expedition Mode

**Goal.** Bring preparation, navigation and the trip journal together for multi-day hikes.

- [x] Link a persistent expedition record to the planned route, daily stages, camps, recordings, photos and field markers. Reuse Sessions 17A, 18A–18B, 20A–20B and 23G.
- [x] Before departure, gather offline map and routing coverage, forecast and alert freshness, fire restrictions, water gaps, camps, daylight, emergency contacts, trip plan and expected return. Show missing coverage and unresolved checks.
- [x] During the trip, prioritize position, remaining distance, next waypoint, water, camp, daylight and battery. Preserve navigation and recovery after an app restart, a changed itinerary or a missed day.
- [x] After the trip, organize the daily recordings and observations into one reviewable journal. Let the hiker correct associations without changing original tracks.

**Done when** a three-day trip can be prepared, followed offline across a restart and reviewed as one expedition with each daily recording intact. *The JVM tests cover this. On the phone, the flight-mode walk across a restart is still to check, in [docs/testing.md](docs/testing.md).*

**How it was built (Dec 25, 2026):**

- **Model** (`core/model/Expedition.kt`, tested in `ExpeditionTest`, 15 tests):
  - Each day is a snapshot of the route's day (Session 17A): its distances along the route, the night's camp, the moving time at the hiker's pace, its start point and any delay. The record survives the route being edited or deleted.
  - Dates run from the start date. A delay moves that day and every later one.
  - `itineraryChanged` and `rebase` take the route's new days. The hiker's place along the route then sets the current day again, and delays keep their day numbers.
- **Before departure:**
  - Twelve checks: maps, elevation, routing and POIs from 20B's readiness check; forecast and alerts; fire restrictions (X6's file); water gaps (E01); camps; daylight; emergency contact, trip plan and expected return (Session 22's plan).
  - Each check is Ready, Check, Missing or Unknown. Only Ready is green.
  - Water is always a check to review: a mapped source doesn't prove the water is there or safe.
  - Daylight takes each day's moving time plus 20% for breaks, from the planned start time, against sunset at that day's start on its date.
  - "Mark as reviewed" takes a check off the unresolved count without turning it green.
  - A missing download or check is a warning, never a block. "Download the missing parts" reuses 20B's corridor downloads and also fetches the forecast.
- **On the trail:**
  - Following always tracks the whole route. Today's figures come from how far along the route the hiker is.
  - The panel lists position, left today and in the trip, next waypoint, next mapped water (flagged when it's past tonight's camp), camp with its time at the hiker's own pace, daylight left, and battery. Whatever needs attention moves to the top in red: off route, arriving after sunset, low battery, no water before camp.
  - The day moves on once the hiker is within 150 m of camp, and never moves back by itself. The hiker can set it.
- **Restart recovery:**
  - `ExpeditionRepository` keeps the hiker's place along the route while following, every 50 m or minute.
  - The new `FollowResume` hook passes that place to `RouteFollower`, which starts its `LineTracker` near it (the new `resumeAlong` on `Follower`).
  - After an app kill, a reboot or the next morning, an out-and-back resumes on the way back rather than the way out. A unit test checks this: a fresh tracker matches 4 km, a resumed one 16 km.
- **Missed day:** today later than the current day's date shows "You're 1 day behind", with "Move the remaining days 1 day later" and "Extend trip plan by 1 day" (Session 22's `extend`), so the contact isn't alerted too soon.
- **Journal:**
  - Recordings from a day before the trip to two days after it, or until now while on the trail, are matched to the route in time order. One `LineTracker` carries on from each recording to the next, so an out-and-back's way back goes on its own day. A side trip off the route starts the match again from the last good point.
  - A recording off the route goes by its date. One that fits neither is listed under "Other recordings from these dates".
  - Markers and photos go with their recording.
  - "Move" puts any item on another day, leaves it out, or puts it back automatically.
  - Corrections live in their own table, and recordings, markers and photos are only read, never written.
- **Storage:** Room version 28 adds `expeditions`, `expedition_days` and `expedition_corrections` (auto-migration, tested in `MigrationTest`). There's no foreign key to the route, and deleting an expedition never touches its recordings. Nothing leaves the phone, and expeditions aren't in backup or sync yet.
- **Screens:**
  - The route page has an Expedition card under Days: plan one when the route has at least 2 days, or open the route's expedition.
  - The Expedition screen has three tabs. Prepare: start date, morning start time, days with dates, camps and moving times, the checks, and "Use the route's days" after an edit. On trail: start a day; once active, the panel, "which day you're on" and Finish. Journal: each day with its recordings, markers and photos.
  - The Record tab shows the panel before and during recording, with "Follow day N" when the route isn't being followed.
- **Pro:** planning and the panel are Pro. A planned expedition's journal, recordings and exports stay open after Pro lapses.
- **APK:** `dist\session-E02-debug.apk`.

### Session E03 · Personal Trail Passport

**Goal.** Extend Session 23G’s personal map, state totals and completion tracking into a private geographic history.

- [x] Show first visits, repeats, annual summaries and progress by state, National Scenic Trail, historical journey, summit and national park. Distinguish recorded, imported and manually marked accomplishments.
- [x] Calculate unique trail mileage on the device. Account for drift, overlapping tracks, repeated legs, parallel trails, trail aliases and reroutes. Show uncertainty where matching is ambiguous.
- [x] Recalculate after an edit, deletion or replacement import. Offer an exportable annual summary and personal exploration map without public rankings.

**Done when** hiking the same out-and-back twice adds two visits but counts the covered trail once. Removing either track preserves the coverage supported by the other. *The JVM tests cover this (`PassportTest`), and `MigrationTest` checks that deleting one hike keeps the other's rows. On the phone, the checks are in [docs/testing.md](docs/testing.md).*

**How it was built (Dec 25, 2026):**

- **Model** (`core/model/Passport.kt`, tested in `PassportTest`, 11 tests):
  - Each trail is checked at Session 23G's points (every 25 m) and each hike marks the points it came within 30 m of. A hike counts as a **visit** to a trail when it walks at least 200 m of it, or 75% of a short one.
  - **Unique distance** puts every walked point of every trail on one grid. Ground within about half a point's spacing of ground already counted (at least 12 m) is the same tread, so a repeated leg, an out-and-back's way back, two hikes of one loop and two trails sharing a tread all count once. GPS drift within 30 m still matches the trail.
  - Ground 12–30 m from another trail's walked ground is a **parallel trail**: it counts once, and is shown as uncertain ("could belong to either"), with the share on each trail.
  - **Sources:** each visit is Recorded or Imported. A trail on the Done list without 90% walked by hikes is Marked done. Recordings from before origins were kept count as recorded when their points carry GPS accuracy, and as imported when they don't.
  - **Reroutes:** a trail 23G finished with a hike but no longer 90% covered (its line has changed) says so, and stays done.
  - **Trail aliases** were already moved to their target trail when the region was installed (Session 23B), so a renamed trail is one trail.
  - **Breakdowns:**
    - States come from each trail's region, with trails visited, done, out of the region's total, unique distance and first visit.
    - National parks come from trails managed by the Park Service, named by the nearest NPS place within 30 km (X5's file).
    - Summits are peaks a hike came within 150 m of, with the first time and how many times.
    - National Scenic Trails are matched by name in the long-distance routes file, and historical journeys use 23G's line progress.
    - Each year has hikes, recorded and imported, distance, new trail ground, first visits, repeats, trails done and summits.
  - The annual summary is plain text with no ranking and nothing about anyone else.
- **Storage:**
  - Room version 29 adds `recordings.origin` (`RECORDED` from the recorder, `IMPORTED` from a file; kept in backups) and three tables: `passport_coverage` (what one recording walked of one trail, as bits), `passport_summits` and `passport_counted` (a signature per recording).
  - Every row has a foreign key to its recording with cascade delete, so deleting a hike removes only its own rows, and the other hikes' coverage is still there.
  - The signature is the trail files' versions, the end time, the length and the start. An edit (a trim, or a new end), a replacement import (a new recording, with the old one deleted) or new trail files make a recording be matched again. The auto-migration is tested in `MigrationTest`.
- **Data** (`PassportRepository`): `refresh()` matches each new or changed recording on a background thread, after each hike (in 23G's `TrailProgressWorker`) and when the screen opens. `report()` builds the passport from the stored rows. Everything is worked out on the phone from downloaded files, so it works in flight mode.
- **Screen** (Profile → Trail passport):
  - It shows unique trail distance, with how much of it is uncertain, then hikes recorded and imported, trails visited and done, and summits.
  - Each year has "Share summary". Then come states, national parks, National Scenic Trails, historical journeys and summits.
  - Each trail shows how much was walked, its first visit, its visits, its source, and any parallel-trail or reroute notes. Tapping a trail opens it.
  - "Open your map" opens 23G's Your map. "Export exploration map" shares a GeoJSON file of every hike's line and each trail visited, with how much was walked and how many visits.
  - The screen rebuilds when a hike is added, edited, replaced or deleted.
- **Pro:** the passport is Pro. After a lapse it stays to read and export, and new hikes are added again with Pro. Your map and the Done list (23G) stay free.
- **APK:** `dist\session-E03-debug.apk`.

### Session E04 · Ridgeline Field Notebook

**Goal.** Make personal observations searchable across hikes, places and seasons.

- [ ] Extend field markers and the photo journal with structured entries for trail conditions, wildlife, plants, water, geology, history, campsites, photographs and personal notes.
- [ ] Store date, position, optional accuracy, tags, attachments and links to a trail or recording. Allow standalone observations and offline editing.
- [ ] Show previous observations near a selected location, grouped by season or year. Keep entries private by default and require deliberate sharing. Support export and deletion.

**Done when** a hiker can record observations at the same creek in four seasons, retrieve them together offline and export a chosen entry without publishing anything.

### Session E05 · Terrain Intelligence

**Goal.** Extend the elevation, slope, profile and Horizons tools to arbitrary locations and lines.

- [ ] **Terrain Inspector.** Long-press a point to see elevation, slope angle, aspect, local relief and estimated approach grades. Show the sampling radius and terrain resolution.
- [ ] **Terrain Cross-Section.** Draw a line without saving a route. Show distance, gain, loss, high and low points, maximum grade and a profile linked to the map cursor.
- [ ] **Terrain Visibility.** Extend Horizons line-of-sight calculations into a terrain viewshed. Offer observer height, radius and quality controls, cancellation and a legend separating visible, obscured and unknown terrain. Explain vegetation and building limitations.
- [ ] Benchmark memory, latency and battery use on representative phones. Bound the work and handle missing elevation tiles without fabricating terrain.

**Done when** all three tools work on downloaded terrain in flight mode. Verify profiles against known elevations and visibility against a test ridge with a known obstruction.

### Session E06 · Trail DNA

**Goal.** Help hikers compare trail character and filter for an experience using measured attributes.

- [ ] Precompute climbing density, grade distribution, surface, mapped crossings and water, road and service proximity, junction complexity and nearby historical journeys during the monthly trail rebuild.
- [ ] Evaluate tree cover, open terrain and scenic visibility separately where suitable data exists. Keep mapped trail visibility distinct from junction complexity. Document sources, units and confidence for each metric.
- [ ] Show a visual profile with accessible text, raw measurements and unknown values. Add combined filters and comparisons to Android and the web catalog. Preserve compatibility with older state files.

**Done when** a user can find high-climbing trails with little road exposure, inspect the evidence and repeat the search offline. Missing attributes never become zero scores.

### Session E07 · Trail Discovery Radar

**Goal.** Extend “Haven’t been” with personalized discovery and a “What’s new nearby?” view.

- [ ] Compare successive monthly catalogs by stable IDs, aliases and geometry. Publish compact changes by state for newly mapped trails, extensions, reroutes, trailheads, water points and material access changes.
- [ ] Combine changes with unvisited trails, unexplored peaks, nearby journeys, unusual Trail DNA profiles and connections to completed routes.
- [ ] Let users choose a radius and saved discovery areas. Match history and saved areas locally. Show the two catalog dates and distinguish newly mapped features from newly constructed trails.

**Done when** a monthly update identifies genuine additions near a saved area, avoids counting a renamed or split trail as new and remains browsable offline after download.

### Session E08 · Historical Journey Companion

**Goal.** Enhance the existing offline story stops, spoken passages and journey navigation from Sessions 23C, 23G and H01–H15.

- [ ] Build an optional journey dashboard with upcoming landmarks, historical and walkable lines, period maps, visited stops and replay controls. Reuse the existing proximity and narration logic.
- [ ] Add source citations, dated excerpts, location confidence and cleared historical illustrations where available. Separate documented locations from approximate ones.
- [ ] Download the necessary content with the journey. Provide narration preferences, prevent duplicate triggers after restart and give navigation and safety cues priority.

**Done when** a downloaded journey can be followed offline with optional narration, a period map and source details. A hiker can replay a passage or mute the companion without losing ordinary navigation.

### Session E09 · Ridgeline Time Machine

**Goal.** Connect historic maps, documented journeys and modern walks at the location a user selects.

- [ ] Add “Explore this place through time” to the map. Build a geographic index of historical sheets, dated routes, roads, landmarks, story stops and nearby modern trails.
- [ ] Show the earliest available sheet in Ridgeline’s catalog, its date, scale and coverage. Audit the Session 9C sheet-selection rules and estimate storage before promising additional editions or a continuous timeline.
- [ ] Link period maps to the existing comparison divider, journey pages and E08. Show modern walking options only with supporting access evidence. Historical lines alone do not establish public access.
- [ ] Pilot a documented Oklahoma location. Check attribution, date ranges, confidence and behavior outside historic sheet coverage.

**Done when** a user can select a location, inspect dated sources, compare historic and modern maps and open a documented nearby walk where one exists. Existing Free historic maps and comparison remain available.

### Session E10 · Landscape Evolution

**Goal.** Show how a landscape changed using dated maps, imagery and documented boundaries.

- [ ] Reuse E09’s time controls and geographic index. Start with dated wildfire perimeters and a reservoir comparison at Keystone Lake, Oklahoma, subject to source availability.
- [ ] Compare pre-reservoir maps with modern imagery and shoreline data. Identify roads, settlements or submerged features only when records support their location and date.
- [ ] Extend to documented glacier boundaries, historic trail changes and additional aerial imagery where coverage and redistribution rights permit. Record imagery dates, alignment error and source resolution.
- [ ] Keep observed boundaries separate from interpretation. Do not generate missing historical scenes or infer measured terrain change from a single modern elevation model. Estimate hosting and offline package sizes before expanding coverage.

**Done when** a user can compare two dated views at a pilot location, inspect the source for each feature and see gaps in the record clearly. Downloaded comparisons work in flight mode.

## Trail Sense adaptation plan

**Scope.** Extend Ridgeline’s offline hiking and safety tools using [Trail Sense](https://github.com/kylecorry31/Trail-Sense) as a reference. These sessions are planned separately from E01–E10. Preserve existing Free access. No new subscription decisions are assumed.

**For each session** record the upstream revision and relevant files, compare them with Ridgeline’s implementation and document whether to reuse code, adapt content or implement independently. Update TS01 before shipping imported material. Keep calculations in testable Kotlin and Android sensor access behind interfaces. Link tools from the relevant existing screens. Request permissions only when needed and explain what still works without them.

**Verification** includes unit tests, an airplane-mode walkthrough and accessibility checks with large text and TalkBack. Record device, OS, test inputs, observed error and limitations for hardware tests. Mark untested field behavior explicitly. TS01 comes first. TS03 supports the instrument sessions, TS05 precedes TS06 and TS08 precedes TS09. Run TS12 after the other tools are integrated.

### Session TS01 · Third-party attribution register

**Goal.** Make every shipped third-party component traceable to its source and terms.

- [x] Create `third_party/register.json` and a short maintenance guide. Record name, type, author, copyright, source URL, version or commit, upstream and local paths, affected builds, license identifier and text, required notices, changes and dates, redistribution obligations, review status and where users see credit.
- [x] Inventory existing vendored code, resolved direct and transitive release dependencies, bundled content, artwork and map/data sources. Reconcile existing credits with the Phase 6 attribution task. Track unresolved entries and exclude unverified new imports.
- [x] Track [Trail Sense code](https://github.com/kylecorry31/Trail-Sense) and the [survival guide](https://github.com/kylecorry31/Trail-Sense/blob/main/SURVIVAL_GUIDE_LICENSE.md) separately. Preserve MIT notices for copied code. Check libraries, translations and illustrations individually; none were imported in TS01.
- [x] Generate offline notices in Profile and link credits at the point of use. Check release inputs against the register and report missing records, license files or required notices.

**Done when** a reviewer can trace one dependency, one vendored file and one content item from the installed app to their sources. A test with a missing notice identifies the affected component.

**Verification:** the register inventories 305 components, including 263 resolved release dependencies across phone and watch; generated notices are bundled offline. The checker names missing notices and unregistered or changed dependencies. Existing unresolved terms are warnings, not approval for new imports. Physical flight-mode and TalkBack checks remain in [docs/testing.md](docs/testing.md).

### Session TS02 · Offline wilderness survival guide

**Goal.** Make reviewed field guidance available from Safety and First Aid on a fresh install without a connection. <https://github.com/kylecorry31/Trail-Sense/tree/main>

- [x] Inventory chapters and assets at a pinned revision. Map overlapping medical topics to Ridgeline’s First Aid entries. Prioritize shelter, water, weather, navigation and signaling. Track sources, reviewer and review date per topic. Hold safety-critical material for qualified review before publication.
- [x] Bundle approved articles and illustrations as a separate versioned content pack with stable IDs, local search, contents, bookmarks and cross-links. Preserve bookmarks across updates and handle retired topics.
- [x] Credit Kyle Corry, link the source, identify edits and include [CC BY-SA 4.0](https://creativecommons.org/licenses/by-sa/4.0/) terms offline. Distribute guide adaptations under the same license and clearly distinguish them from proprietary app terms. Provide an accessible copy users can reuse.

**Done when** a first-launch flight-mode test finds a topic by keyword, opens its images and credits, follows a First Aid link and restores a bookmark after a pack update. Every published topic has a review record.

**Verification:** revision `0c64187b7c9b8cffabcccf79c44b84a68d9408b6` is pinned. The pack contains six general-preparedness topics, Ridgeline-created illustrations and per-topic editorial review records; upstream medical/procedural text and all upstream illustrations remain held. The pack and its adaptations are CC BY-SA 4.0, separate from app terms. Physical flight-mode and TalkBack checks remain in [docs/testing.md](docs/testing.md).

### Session TS03 · Sensor diagnostics and calibration

**Goal.** Show which tools the phone supports and whether readings are usable.

[Trail Sense](https://github.com/kylecorry31/Trail-Sense)

- [x] Inventory pressure, accelerometer, gyroscope, magnetometer, rotation vector, step counter and location capabilities. Distinguish absent hardware, denied access, stale readings and low accuracy.
- [x] Reuse compass accuracy warnings and existing orientation handling. Add a level reference check, guided compass checks and resettable tool offsets. Keep camera horizon adjustments separate.
- [ ] Test with recorded sensor streams and a physical phone. Release foreground tool listeners on exit without interrupting the recorder.

**Done when** rotating the device, denying access or removing a simulated sensor produces the expected state in each affected tool. Reset restores the original readings.

**Verification:** reference revision `0bf44bc619c0e3d59174cc9773431051702902fe`; compared `tools/diagnostics/ui/DiagnosticsFragment.kt`, `tools/sensors/ui/SensorDetailsFragment.kt`, `tools/level/ui/LevelFragment.kt` and `settings/ui/CalibrateCompassFragment.kt`. Ridgeline uses an independent implementation and reuses its existing compass display rotation and recorder listeners. Physical phone checks remain in [docs/testing.md](docs/testing.md).

### Session TS04 · Barometric weather outlook

**Goal.** Extend the Record environment panel’s `PressureTrend` with a local, time-stamped outlook.

- [x] Compare Trail Sense’s forecasting approach with our GPS-altitude correction, history window and falling-pressure warning. Preserve existing units and avoid duplicate alerts.
- [x] Show a pressure graph, observation period, trend and cautious interpretation. Suppress predictions when elevation changes, gaps or poor altitude data make the trend unreliable. Keep official alerts and downloaded forecasts clearly labeled.
- [ ] Replay steady, rising and falling pressure, a climb in stable weather and loss of altitude data. Compare a real afternoon on the S26 Ultra with a nearby station and document discrepancies.

**Done when** a simulated climb alone does not trigger a deteriorating-weather message, stale data is visible and a phone without a barometer retains the existing weather panel.

**Verification:** reference revision `9f554053b499070b82c8684a6ffcfd89d53b6f86`; compared `PressureTendencyCalculator.kt`, `ForecastPressures.kt` and `PressureCalibration.kt`. Ridgeline keeps its existing 1/3 hPa thresholds, 90-minute minimum and GPS sea-level correction; Trail Sense uses 1.5/3.5 hPa, shorter history scaling and atmospheric-tide removal. No upstream code was copied. Automated replay tests cover steady, rising, falling, climbing, gaps and altitude loss; the physical S26 Ultra comparison remains in [docs/testing.md](docs/testing.md).

### Session TS05 · Sun and moon planner

[Trail Sense](https://github.com/kylecorry31/Trail-Sense)

**Goal.** Extend `SunTimes` and `MoonTonight` to answer daylight and moonlight questions for a chosen place and date.

- [ ] Audit existing calculations. Add missing twilight intervals, solar noon, moonrise, moonset, illumination and bearings for the current position, map pin or planned camp.
- [ ] Use the selected location’s time zone, display the date for overnight events and distinguish an absent event from missing data. Explain that terrain can obscure the horizon.
- [ ] Check reference tables for Oklahoma, Colorado and Alaska across seasons, daylight-saving transitions and nights crossing midnight. Record reference sources and acceptable time and angle errors in tests.

**Done when** the planner and Record agree for identical inputs, fixtures meet documented tolerances and a day without sunrise or sunset displays correctly offline.

### Session TS06 · Astronomy and celestial navigation

[Trail Sense](https://github.com/kylecorry31/Trail-Sense)

**Goal.** Let hikers compare a visible celestial object’s predicted bearing with a known heading.

- [ ] Reuse TS05 time and location inputs. Start with the Moon and Polaris in a simple offline sky view. Verify coordinates, epoch and redistribution terms for any star data.
- [ ] Show altitude, true azimuth, observation time and visibility relative to the geometric horizon. Label magnetic headings separately. Provide manual alignment if orientation sensors are unreliable.
- [ ] Flag stale position or clock inputs and objects below the horizon. Explain the limits of a bearing check and avoid presenting it as a position fix.

**Done when** reference observations match documented angular tolerances, manual mode works without a compass and a field check records heading error.

### Session TS07 · Signal mirror and emergency signaling

[Trail Sense](https://github.com/kylecorry31/Trail-Sense)

**Goal.** Make signaling instructions easy to reach from Safety without initiating an emergency action.

- [ ] Review Trail Sense’s mirror workflow. Provide illustrated instructions for a physical signal mirror and a practice mode. Explain the limits of phone-screen reflection and avoid any workflow requiring direct viewing of the sun.
- [ ] Add user-started visual SOS with an accessible steady-light option, flashing-light warning, immediate stop and timeout. Check torch availability and provide a screen fallback.
- [ ] Keep signaling independent of emergency calls, messages and Guardian. Show that no distress message has been sent. Restore brightness and release the torch on exit or interruption.

**Done when** timing tests pass, stopping works during every phase and backgrounding, camera contention or a missing flash leaves the device in a predictable state with no outbound communication.

### Session TS08 · Clinometer and slope measurement

[Trail Sense](https://github.com/kylecorry31/Trail-Sense)

**Goal.** Measure a sighted incline and distinguish it from the terrain map’s slope estimate.

- [ ] Use TS03 orientation and level calibration. Support device-edge measurement, optional camera sighting, reading hold, degrees and percent grade.
- [ ] Handle portrait and landscape, positive and negative inclines, near-vertical readings and unstable motion. Label local measurements separately from the existing slope overlay.
- [ ] Check a level surface and known positive and negative angles against a reference inclinometer. Record error before and after calibration.

**Done when** known-angle tests meet the recorded tolerance, vertical grade is handled without overflow and camera denial leaves device-edge mode available.

### Session TS09 · Distance and height estimation

[Trail Sense](https://github.com/kylecorry31/Trail-Sense)

**Goal.** Estimate an inaccessible object’s dimensions from measured angles and a known reference.

- [ ] Reuse TS08 for top and base sightings. Estimate height from horizontal distance and both angles, or horizontal distance from known vertical height and both angles. Allow manual inputs and unit conversion.
- [ ] Illustrate the required sight lines. Explain assumptions about vertical alignment, distinguish ground distance from horizontal distance and show how angle uncertainty affects the result.
- [ ] Reject inconsistent inputs and angles too close together for a usable estimate. Compare results with measured objects on level and sloping ground.

**Done when** metric and imperial fixtures agree, measured field errors are documented and poor geometry produces an explanation instead of a misleading number.

### Session TS10 · Backpack inventory and packing lists

[Trail Sense](https://github.com/kylecorry31/Trail-Sense)

**Goal.** Build reusable gear lists and attach a packing checklist to a trip.

- [ ] Store gear locally with category, quantity, unit weight, worn status, consumable status and notes. Support templates, duplicate trips and per-trip packed state.
- [ ] Show base weight, consumables, worn weight and total carried pack weight with explicit definitions. Flag unknown weights and keep water and food quantities editable.
- [ ] Link to the existing trip plan, keep private inventory out of shared safety details by default and support export and restore.

**Done when** a mixed-unit fixture totals correctly, editing a copied list leaves the original unchanged and packed state survives restart and export/import offline.

### Session TS11 · Pedometer and dead reckoning

[Trail Sense](https://github.com/kylecorry31/Trail-Sense)

**Goal.** Extend Session 19B’s step counting with an optional estimate during GPS gaps.

- [ ] Reuse `RecordingService` and `Recorder`. Handle counter resets, delayed batches, pauses, reboot and denied activity permission. Calibrate step length over a measured walk.
- [ ] Start from a confirmed fix and combine step distance with a usable walking heading. Explain phone orientation requirements. Stop extrapolating on unreliable headings or excessive uncertainty.
- [ ] Draw estimates separately with growing uncertainty and elapsed time since the last fix. Reconcile GPS recovery without double-counting. Keep estimates out of verified track points, emergency coordinates and shared live positions.
- [ ] Replay straight walks, turns, switchbacks and GPS recovery. Walk a measured loop with simulated fix loss and record drift by distance and carrying position.

**Done when** the estimate is always distinguishable, missing sensors leave normal GPS recording intact and exports and safety messages contain no estimated fixes.

### Session TS12 · Battery conservation and integrated field test

[Trail Sense](https://github.com/kylecorry31/Trail-Sense)

**Goal.** Measure and reduce the power cost of the new tools on a day hike.

- [ ] Audit location requests, sensor frequency, screen wake time, camera, torch and background jobs. Share existing readings where practical and stop unused listeners.
- [ ] Offer a reversible conservation mode with visible tradeoffs. Reduce optional refresh and display work first. Preserve active recording, safety checks and alerts. Explain Android battery restrictions separately.
- [ ] Compare baseline, normal and conservation runs on the same phone and route with matched screen time and connectivity. Record battery use per hour, track gaps, sensor availability and alert delivery. Repeat with the screen locked.
- [ ] Walk through packing, daylight planning, recording, guide lookup, instrument use, simulated GPS loss and recovery in flight mode. Verify attribution and restore settings after interruption.

**Done when** repeatable measurements show the savings and tradeoffs, safety and recording regression tests pass and the field report lists remaining device limitations. Leave unverified savings claims out of the UI.

## Organic Maps improvement plan

**Scope.** Study [Organic Maps](https://github.com/organicmaps/organicmaps) for offline behavior and implement improvements in Ridgeline’s existing MapLibre, Planetiler, Room, PMTiles and BRouter stack. Keep US coverage, existing Free access and on-device operation. Start with the data pipeline, then storage and updates so search and navigation can rely on consistent regional data.

**Commercial reuse.** Use independent implementations by default. The [root license](https://github.com/organicmaps/organicmaps/blob/master/LICENSE) points to Apache 2.0. Check the [notices](https://github.com/organicmaps/organicmaps/blob/master/NOTICE), [data terms](https://github.com/organicmaps/organicmaps/blob/master/DATA_LICENSE.txt) and individual file and dependency licenses at the revision reviewed. Exclude noncommercial, unlicensed, unclear or incompatible material. If permission is required and has not been obtained, leave the material out and implement the feature independently.

[Organic Maps](https://github.com/organicmaps/organicmaps)

- [ ] Before importing anything, use TS01 to document the exact source, modification and commercial redistribution rights, applicable attribution, license texts and other obligations. Retain required notices for every accepted component. Record rejected sources and reasons in development notes only.
- [ ] Build from Ridgeline’s own approved inputs. Leave Organic Maps binary maps, terrain, indexes, branding, UI assets and third-party bundles out of these sessions. Keep [OpenStreetMap attribution and database obligations](https://www.openstreetmap.org/copyright) visible in the release checklist, including for newly distributed search databases.

**Shared verification.** Capture the current build as a baseline. Use one urban area, one rural trail corridor and two adjoining downloads with a route crossing their boundary. Record device, data versions, test inputs, targets and before/after measurements. Run offline checks after a cold start in flight mode with network requests monitored. Preserve saved trips and recordings through every migration.

### Session OM01 · OSM processing and regional indexes

**Goal.** Generate consistent map and search data from the existing `tools/mapbuild` workflow.

- [ ] Compare upstream indexing and feature classification with our Planetiler schema. Define a versioned regional format for names, aliases, categories, addresses, access, surfaces, route relations and coordinates. Preserve OSM object type and ID for deduplication.
- [ ] Generate regional search files alongside map builds. Retain features on boundaries and handle renamed, moved and removed objects. Keep other providers’ data separate where their terms require it.
- [ ] Publish a test manifest with coverage geometry, source date, schema version, compatible data versions, sizes and checksums. Measure build time, output size and coverage gaps before expanding nationally.

**Done when** rebuilding a fixed extract reproduces the same logical records. Fixtures cover a boundary trail, duplicate names, a deleted POI and an address without a house number. The build reports unsupported records.

### Session OM02 · Map storage efficiency

**Goal.** Reduce disk use while preserving shared tiles and reliable offline access.

- [ ] Measure actual disk use by map layer, terrain, search index, routing file and temporary download. Audit `OfflineTileDatabase` and its existing shared-tile ownership across native maps, 3D and slope shading.
- [ ] Compare current URL keys with version-aware content reuse for identical payloads. Prototype compression or compact indexing where measurements show a gain. Keep distinct styles, versions and providers isolated.
- [ ] Show additional space needed, temporary update space and reclaimable bytes. Clean abandoned staging files safely and migrate existing downloads without forcing a full download.

**Done when** overlapping regions retain shared resources after either is deleted, removing the last owner releases unused data and reported savings agree with measured disk use. Reject optimizations that compromise integrity or exceed the agreed read-time budget.

### Session OM03 · Regional downloads and updates

**Goal.** Let hikers see what is installed, what changed and whether a region is ready for a trip.

- [ ] Extend `OfflineDownloadWorker`, `RoutingDataWorker` and the Offline tab for map areas and route corridors. Show layer coverage, search and routing readiness, dates, update sizes and missing components.
- [ ] Compare manifests and fetch only changed resources where supported. Resume interrupted work, honor network preferences and offer a full replacement when an incremental update is unavailable.
- [ ] Stage and verify compatible files before switching versions. Keep the last working set usable during updates. Handle low storage, cancellation, corrupt files and process death without exposing partial indexes.

**Done when** an interrupted update resumes after restart, a bad checksum leaves the old region usable and an unchanged region transfers no map payload. Verify search and routing against the active version after switching.

### Session OM04 · Offline POI and place search

**Goal.** Find places in downloaded areas from Explore and the planner without relying on Android’s online geocoder.

- [ ] Extend `ExploreSearch` and `PlaceSearch` with indexed regional lookup. Search names, aliases and categories such as trailheads, peaks, campsites, water sources, toilets and bike repair. Preserve existing local trail and saved-item results.
- [ ] Normalize accents and punctuation, support prefixes and rank by match quality and distance from the selected map area or route. Merge overlapping results by stable ID. Keep distinct places with identical names.
- [ ] Show source, distance and coverage status. Offer map, save and route actions. Distinguish no matches from missing coverage and avoid network requests in offline mode.

**Done when** recorded queries return the expected places in flight mode, including an accented name, a rural category query and a boundary POI. Report cold and warm search latency and index size.

### Session OM05 · Offline address search

**Goal.** Find a mapped US address or the closest supported level of detail.

- [ ] Index house numbers, street names, localities, states and ZIP codes from approved data. Handle directional prefixes, abbreviations, hyphenated numbers and rural roads without collapsing distinct addresses.
- [ ] Reuse OM04 ranking and map actions. Label exact matches, supported interpolations, street-only results and locality matches distinctly. Never fabricate a house location when data is missing.
- [ ] Show address coverage and download cost. Keep offline queries local and make any online lookup an explicit user action.

**Done when** tests resolve duplicate street names in different towns, distinguish north and south addresses, preserve leading ZIP zeros and return a clearly labeled fallback for an unmapped rural number.

### Session OM06 · Hiking and cycling map presentation

**Goal.** Make relevant trails, facilities and restrictions readable at walking and cycling speeds.

- [ ] Compare map readability at fixed zooms and design Ridgeline-owned hiking and cycling presets. Reuse existing map layers and coordinate shared style changes with MTB.
- [ ] Emphasize footpaths, trail markings, contours, water and shelters for hiking. Highlight cycle routes, surface, barriers and bicycle access for cycling. Distinguish unknown access from explicit restrictions.
- [ ] Tune label priority, line patterns, contrast and selected-route visibility in light and dark modes. Keep routing profile selection independent of map style.

**Done when** screenshot tests cover a crowded junction, shared-use trail, restricted segment and rural route at several zooms. Both presets work from the same offline download without changing the active route.

### Session OM07 · Low-memory rendering

**Goal.** Keep the map responsive on memory-constrained Android phones.

- [ ] Profile native and Java memory, WebView usage, frame times and tile decoding on a repeatable dense-map pan, zoom and 2D/3D switch sequence.
- [ ] Bound caches and concurrent tile work, cancel obsolete requests and release inactive renderer resources. Respond to Android memory pressure by reducing optional detail before affecting guidance.
- [ ] Restore camera, route and selected layers after recreation. Keep the recorder independent of renderer lifecycle and preserve offline files when clearing memory caches.

**Done when** repeated runs on a low-memory device or constrained emulator stay within recorded budgets without crashes, unbounded growth, missing guidance or gaps in the recording.

### Session OM08 · Bookmark organization

**Goal.** Extend Session 23D collections so hikers can organize saved places, routes, trails and recordings across trips.

- [ ] Build on `RoomCollectionsRepository` and `CollectionScreen`. Add tags, filters, sorting, bulk membership changes and per-collection map visibility. Keep one underlying item when it belongs to multiple collections.
- [ ] Add duplicate review for imported bookmarks, undo for bulk changes and clear choices between removing membership and deleting a saved item.
- [ ] Preserve existing GPX ZIP export and offline download actions. Provide a versioned backup for organization metadata that GPX cannot preserve.

**Done when** an existing library migrates intact, a shared bookmark survives removal from one collection and a backup round trip preserves tags, visibility and membership without duplicate items.

### Session OM09 · Navigation across downloaded regions

**Goal.** Plan, follow and recalculate a route across adjacent offline areas without losing guidance.

- [ ] Compare the planned corridor with installed map, search and BRouter coverage independently. Identify missing or incompatible files before departure and offer a targeted download with size estimates.
- [ ] Resolve neighboring routing tiles across region boundaries. Keep active files available during updates and deletions. Preserve maneuver progress, route geometry and arrival estimates when crossing a boundary.
- [ ] Test detours beyond the downloaded corridor. When recalculation is unavailable, retain the original route, show the coverage gap and avoid presenting an invented connecting segment as navigable.

**Done when** a flight-mode replay crosses both ways, reroutes near the boundary and resumes after restart. Repeat with a missing middle tile and mismatched versions to verify explicit recovery options.

### Session OM10 · Battery-efficient navigation

**Goal.** Reduce energy use on long offline trips while preserving guidance, safety and track quality.

- [ ] Coordinate with TS12 and the existing recording service. Measure duplicate location subscriptions, camera updates, redraws, route checks and wake time with screen on and locked.
- [ ] Share position updates where appropriate, throttle unnecessary map movement and suspend hidden rendering. Restore responsiveness near turns, during detours and after unlocking. Preserve safety checks and active recording settings.
- [ ] Compare baseline and optimized builds on matched walking and cycling routes, including OM09 boundary crossings. Record battery use per hour, thermal behavior, missed or late prompts, track gaps and deviation from a reference track.

**Done when** repeated physical-device runs demonstrate a measurable improvement within predeclared navigation accuracy and prompt timing limits. Document tradeoffs and retain the previous behavior wherever the optimization fails those checks.

## Hiking Pace Calculator

**Scope.** Adapt [Hiking Pace Calculator](https://github.com/new2code/hiking-pace-calculator) for the Android planner. HP01–HP02 deliver a standalone offline calculator. HP03–HP06 add Ridgeline’s dated schedules, route stages and progress tracking. Daily pace here means distance per hiking day. Keep moving speed and estimated walking time separately labeled.

**Integration.** The calculator must work without a route, account, GPS or network. Reuse the resulting schedule in E02 Expedition Mode when available. Keep E02’s existing entitlement separate and leave pricing for new features undecided. A pace schedule is private planning data. Editing it must never change an active Safety trip plan, expected return, overdue alert or shared location.

### Session HP01 · Daily mileage calculation

**Goal.** Implement the [upstream phase calculation](https://github.com/new2code/hiking-pace-calculator/blob/main/app.js) as a pure Kotlin function in `core/model`.

- [ ] Pin the reviewed revision and record the adaptation in TS01. For reused code retain the [MIT license](https://github.com/new2code/hiking-pace-calculator/blob/main/LICENSE) and copyright notice (2025 Student Sam). Exclude any additional material without verified commercial reuse rights.
- [ ] Accept total distance, total calendar days, zero-mile rest days and optional ordered phases. Each phase specifies a number of hiking days and a daily distance. Subtract rest days once, allocate fixed phases in order and divide the remaining distance evenly among unassigned hiking days.
- [ ] Return the overall hiking-day average, per-phase totals, required remaining pace and cumulative daily distances. Use canonical distance units internally and reconcile display rounding so daily values add up to the displayed total.
- [ ] Reject invalid distances, fractional day counts, trips with no hiking days and phases exceeding available days or distance. If all days are assigned, require an exact distance match within input precision. Explain any shortfall or excess without silently truncating phases.

**Done when** the upstream 100-mile, 14-day example with no rest days assigns 5 days at 5 mi, 5 at 8 mi and 4 at 8.75 mi. With two rest days the last two hiking days require 17.5 mi each. Tests also cover no phases, exact allocation, invalid plans, repeating decimals and metric conversion.

### Session HP02 · Standalone planner calculator

**Goal.** Let a hiker answer “How far must I hike each day?” before drawing a route.

- [ ] Add a Hiking Pace entry in Planner. Start with distance, trip length and rest days. Let users add, edit, reorder or remove optional phases such as conditioning and steady pace.
- [ ] Show hiking days, rest days, daily average and the pace required after fixed phases. Display each hiking day’s target, cumulative distance and distance remaining. Show unplaced rest days separately until HP03.
- [ ] Label phases with text as well as color. Support miles and kilometers, decimal input, large text and TalkBack. Preserve edits through rotation and state restoration. Clear stale results when inputs become invalid.

**Done when** a user reproduces both HP01 examples in flight mode, changes units without changing the trip distance, fixes an impossible phase and removes all phases to return to an even split.

### Session HP03 · Calendar, rest days and saved schedules

**Goal.** Turn hiking-day targets into a dated itinerary without guessing when the hiker will rest.

- [ ] Accept an optional start date and either total days or an inclusive finish date. Use calendar dates across daylight-saving changes, month boundaries and leap years.
- [ ] Let users place the budgeted rest days on specific dates. Rest dates advance the calendar without consuming a phase day or increasing mileage. Show unplaced days and require placement before presenting a final dated schedule.
- [ ] Save named drafts and dated schedules locally in Room. Support reopening, duplicating and deleting a schedule independently of routes, recordings and Safety plans. Preview date conflicts before shortening a trip.

**Done when** a seven-day, 60-mile trip with rest on days 3 and 6 shows 12, 12, 0, 12, 12, 0 and 12 miles. Moving a rest day preserves the finish date and distance. The schedule survives a cold offline restart.

### Session HP04 · Route stages and walking time

**Goal.** Show where each planned day ends on a saved route or imported GPX track.

- [ ] Open the calculator from a route with its measured length and direction. Locate day boundaries by cumulative distance along the route, including repeated segments and switchbacks. Flag disconnected tracks and changes to the linked route before recalculating.
- [ ] Highlight the selected day on the map and elevation profile. Reuse Ridgeline’s Tobler-based estimates for daily moving time, ascent and descent. Label flat estimates when elevation is unavailable and distinguish walking time from elapsed time including breaks.
- [ ] Let users move a boundary to a waypoint and preview the effect on adjacent days. Keep rest days stationary. Label computed endpoints as distance targets with no implied camping permission, water availability or physical access.

**Done when** an out-and-back route places boundaries on the correct leg, daily distances sum to the route length and adjusting one stop leaves the original route intact. Verify offline behavior with and without elevation data.

### Session HP05 · Actual progress and revised targets

**Goal.** Answer “What pace do I need now?” after a short day, detour or extra rest day.

- [ ] Record completed days manually or link existing recordings. Keep distance walked separate from confirmed progress along the route. Ask the hiker to resolve ambiguous loops, detours or overlapping recordings before applying progress.
- [ ] Preserve completed days and the original plan. Preview two scenarios using remaining route distance and future rest days. Hold the finish date and recalculate daily targets, or hold the target pace and project a new finish date.
- [ ] Show conflicts with future fixed phases and locked stops. Require confirmation before saving a revision and support undo. Keep original recordings and Safety deadlines unchanged.

**Done when** a hiker with 42 miles left and three available hiking days sees 14 mi/day to finish on time or four hiking days at a 12-mile target with a final 6-mile day. Tests cover an extra rest day, early completion and no hiking days left.

### Session HP06 · Expedition integration, export and offline verification

**Goal.** Make a schedule usable on the trail and portable outside Ridgeline.

- [ ] Provide a local daily view with planned and completed distance, next stop and remaining target. Define a shared stage format for E02 with stable day IDs, dates, route references and revision history. Keep standalone planning available when E02 is absent.
- [ ] Export a user-selected schedule as CSV with dates, units, phase, rest status, daily and cumulative targets and optional progress. Preview included fields and omit private notes, coordinates and safety contact details by default.
- [ ] Test a long-distance schedule, a short undated trip and a dated route across a restart in flight mode. Check accessibility, unit changes, missing route data, duplicate recording links and export totals. Verify that plan revisions never update an active safety deadline.

**Done when** a hiker can create, save, follow, revise and export a multi-day plan offline. An exported schedule reproduces the displayed totals and a regression test confirms the original route, recordings and Safety trip plan remain unchanged.

## Trail Companion

**Goal.** Give hikers one screen that answers three questions at a glance. Where am I on this trail? What comes next? How much time and climbing remain today?

**Scope.** Adapt [KT Companion](https://github.com/jamealg/KT-companion)’s location toggle, offline map, interactive elevation profile, manual pace timer, GPX sites and coordinate copying to Ridgeline’s native Android screens. Add route progress, upcoming services and daily stages using existing Ridgeline data. Support a downloaded trail or saved route without requiring E02 Expedition Mode, a pace schedule or an active recording. Preserve existing Free access and leave new pricing decisions open.

### Session TC01 · Dedicated Trail Companion screen

- [ ] Review a pinned KT Companion revision and document the adaptation in TS01. Retain the [MIT notice](https://github.com/jamealg/KT-companion/blob/main/LICENSE.txt) for reused code (2022 Jameal Ghaznawi). Use Ridgeline’s own map stack and approved data. Exclude sample tracks, site files, plugins and assets without verified commercial reuse rights.
- [ ] Add **Trail Companion** to trail details, saved routes, imported GPX routes and the active Follow panel. Open the selected trail in preview or attach to the current `FollowTarget`. Previewing another route must leave active guidance untouched.
- [ ] Build a full-screen layout with trail name, direction, location status, progress, next stop and time remaining above a map, elevation profile and expandable **Ahead** list. Keep recording status and a return to active guidance visible.
- [ ] Remember the selected trail, direction and display preferences locally. If the source was deleted or changed, explain what needs reselecting before restoring progress.

**Done when** a hiker can open a saved trail in flight mode without location permission, switch to an active hike and return after rotation or restart without starting a second recording.

### Session TC02 · Trail miles, direction and location controls

- [ ] Reuse `RouteFollower` and `LineTracker` from 20A. Show progress along the selected route, distance remaining and distance walked today as separate values. Use 17C calibrated trail miles only where supported. Label route-relative distances elsewhere.
- [ ] Support forward, reverse and mid-trail starts. Preserve the reference mile system when traveling southbound or in reverse. Allow manual selection of a known waypoint or distance for preview when location is unavailable.
- [ ] Offer manual browsing, a one-time fix and live following. Release Companion’s own location requests when switched off. Explain when recording or Live Locator still uses location. Mark stale fixes and keep manual positions out of recording, navigation alerts and sharing.

**Done when** a replay of an out-and-back route identifies the correct leg. Reversing a preview changes upcoming stops without renumbering calibrated miles. A manual position never appears as a live fix.

### Session TC03 · Upcoming stops and trail services

- [ ] Extend `NavigationAhead` and `DayPlanning` with a distance-ordered list of water, junctions, shelters, camps, road crossings, trailheads, resupply towns and personal waypoints. Reuse 23F water reports and D04 services where available.
- [ ] Calculate distance along the chosen direction to each access point. Show the additional walk to an off-trail service separately when known. Label straight-line offsets and unknown access explicitly. Preserve repeat visits on loops.
- [ ] Add category filters and a pinned next stop. Open its details or highlight it on the map and profile. Show source dates, dry reports and missing coverage. A mapped spring or campsite alone establishes neither current water availability nor camping permission.

**Done when** a fixture with a dry spring, side-trail store and twice-passed junction produces correct distances and ordering in both directions. A missing services download is distinguishable from an empty result.

### Session TC04 · Interactive map, elevation and field notes

- [ ] Synchronize the MapLibre route line with `ElevationProfile.slice`. Drag along the profile to inspect distance, altitude, remaining climb and nearby stops. Double-tap to zoom, offer accessible zoom controls and provide a return-to-position action.
- [ ] Let a hiker select a map point, copy labeled coordinates or save a private waypoint with a note. Keep the inspection cursor visually distinct from GPS and avoid changing the active route.
- [ ] Reuse GPX import for a separate file of trail sites. Preview matches, duplicates and off-route sites before linking them to the trip. Preserve original files and support removing the imported set.

**Done when** selecting a stop highlights the same route occurrence on the map and profile. Coordinate copying and notes work offline even when elevation samples are missing. Importing the same site file twice creates no unintended duplicates.

### Session TC05 · Manual pace timer and arrival estimates

- [ ] Add start, pause, resume and reset controls for a local timer. Accept a manually measured distance or the difference between two confirmed route positions. Show elapsed moving time, speed and minutes per mile or kilometer. Reject zero duration and invalid distance.
- [ ] Estimate arrival at the pinned stop, day end and finish using a labeled manual pace or the existing `TimeTable` terrain estimate. Describe excluded breaks and unavailable elevation. Keep this timer independent of recording and HP01 daily mileage targets.
- [ ] Show sunset and remaining daylight using `SunTimes` where available. Include the date for arrivals after midnight. Restore the timer after process loss and request confirmation if elapsed time is uncertain after reboot.

**Done when** 3 miles in 90 active minutes yields 2 mph and 30 min/mi. At that pace a stop 4 miles ahead takes 2 hours. Pausing excludes rest time and a manual estimate never changes a Safety deadline.

### Session TC06 · Offline preparation and daily stages

- [ ] Offer **Download this view** and **Download trail corridor** through the existing Offline workflow. Show the selected extent, estimated size and readiness of map, elevation, route, stops and routing files. Make gaps beyond a viewport download visible.
- [ ] Use Session 17A stages or a linked HP schedule when available. Show today’s target, completed distance, remaining ascent and next planned stop. Fall back to the whole route or a manually selected day end.
- [ ] Save the selected stage, pinned stop and last confirmed progress locally. Restore them across restarts and day changes. Let the hiker review a missed stage or changed itinerary before moving progress. Pass confirmed stage references to E02 when available.

**Done when** a three-day trip works across a cold offline restart, including a rest day. A partial download clearly identifies missing layers while the route summary and saved notes remain usable.

### Session TC07 · Field testing, accessibility and battery use

- [ ] Replay a short local trail, a reverse long-distance section and an imported GPX loop. Exercise weak GPS, loss of signal, manual browsing, off-route recovery, incomplete downloads and a deleted source route.
- [ ] Test portrait and landscape, large text, TalkBack, sunlight readability and one-handed controls. Keep distance, next stop and location status readable without relying on color or map gestures.
- [ ] Coordinate with TS12 and OM10. Compare battery use and location subscriptions on the same physical phone in manual, live and recording modes. Check locked-screen alerts, repeated screen entry and exit, and recovery after process death.

**Done when** a field report documents route accuracy, stop ordering, arrival estimate error and battery use. Verify that Companion leaves no unused location listeners and that recording, off-route alerts and sharing retain their prior settings.

## 3D terrain, slope and flyover improvements

**Scope.** Adapt the linked filters, 3D trail selection, descriptions and elevation profiles in [Esri’s hiking trails app](https://github.com/Esri/hiking-trails-app). The slope and flyover work below extends Ridgeline’s own Session 7 implementation. Retain native MapLibre for 2D, bundled MapLibre GL JS in the 3D WebView, the existing tile proxy and offline elevation downloads. Preserve existing Free features and playback speeds. No ArcGIS account, hosted elevation service or new subscription is needed.

**Reuse.** Implement the interactions with Ridgeline’s own styles, US trail data and controls. Before copying any sample code, pin the revision, check [Esri’s sample license](https://github.com/Esri/hiking-trails-app/blob/main/license.txt) and record required notices and modifications in TS01. Exclude material without verified commercial reuse rights. Leave the SDK, Swiss park dataset, imagery, service credentials and sample artwork out of the app.

### Session 3D01 · Terrain rendering and camera state

**Goal.** Make switching between Explore and 3D preserve the place and route the hiker was inspecting.

- [ ] Trace camera, route and layer state through `Terrain3DViewModel`, `Terrain3DMap` and `terrain3d.js`. Record baseline load time, frame times and memory on a saved route, a tight ridge and a long GPX track.
- [ ] Preserve center, scale, bearing, selected route and slope visibility across 2D/3D transitions. Remember 3D pitch separately. Add fit-route, north-up and reset-view actions with padding for controls and the profile panel.
- [ ] Distinguish loading, missing elevation and renderer failure. Restore the last usable view after WebView recreation. Offer the native 2D map when 3D cannot initialize.

**Done when** a hiker can inspect a bend, switch views twice and rotate the phone without losing the selection. A failed terrain request leaves working map controls and a clear recovery action.

### Session 3D02 · Explore and filter trails in 3D

**Goal.** Let hikers choose a trail directly from the terrain or a matching results list.

- [ ] Follow the [sample’s scene selection pattern](https://github.com/Esri/hiking-trails-app/blob/main/src/ts/scene/SceneElement.ts). Share trail IDs and filter state with Explore. Limit geometry to the visible area and simplify distant lines while retaining full geometry for the selected trail.
- [ ] Filter available trails by difficulty, route type, estimated walking time and ascent. Handle unknown values explicitly. Keep the visible count, list and map consistent when panning, resetting or returning from details.
- [ ] Highlight the selected line, reduce surrounding clutter and open a sheet with description, distance, ascent, time, profile and flyover action. Offer a chooser for overlapping routes and a list alternative to tapping thin lines.

**Done when** selecting from either list or terrain opens the same trail. Filtering out a selection clears its details, stale results cannot replace a newer selection and clearing filters restores the previous area offline.

### Session 3D03 · Linked elevation profile and segment inspection

**Goal.** Answer “Where is that climb?” from the profile, terrain or trail details.

- [ ] Extend the Session 12A profile cursor into 3D. Share cumulative distance along the route with the renderer and TC04. Keep segment identity on loops, crossings and out-and-back legs. Resolve ambiguous taps with a leg selector.
- [ ] Link profile dragging, route taps and playback to one cursor. Show distance, elevation and local route grade. Select a range to highlight the corresponding climb or descent and calculate length, gain and loss using `ElevationProfile.slice`.
- [ ] Identify GPX, published trail and terrain-derived elevations where values differ. Preserve source statistics, show gaps in missing samples and keep simplified display geometry out of calculations.

**Done when** a cursor on the return leg stays there through a camera change. Selecting the same interval in 2D and 3D yields matching statistics, and missing elevation produces a gap with no invented climb.

### Session 3D04 · Slope accuracy and tile boundaries

**Goal.** Make the terrain angle at a given location consistent across the native map and 3D view.

- [ ] Audit `SlopeShader`, Terrarium decoding, latitude-adjusted ground spacing, resampling and edge handling. Compute angles from source elevations independently of camera pitch and visual terrain exaggeration.
- [ ] Compare edge pixels with a continuous reference grid. Use neighboring samples where available and define a consistent fallback for missing neighbors or invalid elevations. Prevent false steep bands along download edges.
- [ ] Extend `SlopeShaderTest` with flat planes, known inclines in several directions, diagonal ridges, high latitudes, tile corners and missing data. Document angular tolerance, source resolution and band thresholds.

**Done when** a continuous synthetic incline crossing four tiles produces the expected angle within the documented tolerance on both sides of each seam. Missing terrain remains distinguishable from flat terrain.

### Session 3D05 · Slope controls and route readability

**Goal.** Let hikers inspect steep ground while keeping the route, labels and waypoints legible.

- [ ] Share the existing slope bands, legend and opacity control across 2D and 3D. Add selectable angle ranges, restore defaults and persist preferences. Keep route outlines and selected stops visible above shading.
- [ ] On inspection, label terrain slope in degrees and signed route grade in percent separately. Explain the sampling scale and show unavailable values explicitly. Include a switchback example where these measurements differ.
- [ ] Pair color with numeric labels and accessible descriptions. Keep the legend visible when shading is enabled and explain that the overlay alone cannot determine avalanche conditions or safe passage.

**Done when** the same point reports the same terrain angle in both views. A traverse across a steep hillside shows a gentle route grade and steep terrain angle. Screenshots verify readability in light and dark modes.

### Session 3D06 · Terrain-aware flyover camera

**Goal.** Keep the route visible through switchbacks, steep climbs and descents without abrupt camera swings.

- [ ] Extend `prepareRoute`, `pointAt` and `cameraAt` in `terrain3d.js`. Base playback on traveled distance, skip duplicate points and treat disconnected GPX segments as separate legs. Never animate an invented connection.
- [ ] Adjust look-ahead, zoom and pitch to upcoming curvature and relief. Smooth bearing across north, bound turn rates and pull back when a ridge obscures the route. Use a predictable overhead view where terrain samples are insufficient.
- [ ] Provide an overview before playback and a reduced-motion option with static segment previews. Preserve drag-to-pause and the existing 0.25×–4× speed choices. Keep playback speed separate from hiking pace.

**Done when** repeatable camera tests cover a hairpin, a 359° to 1° turn, a summit, a short route and a disconnected track. The camera reaches each leg’s endpoint without spinning, cutting through terrain or jumping across gaps.

### Session 3D07 · Interactive playback and stage previews

**Goal.** Let hikers replay a difficult stretch or preview just the next hiking day.

- [ ] Add seeking to the progress bar and profile. Pause while scrubbing and update the camera, route marker, elapsed preview time and profile together. Resume only on request and allow precise forward and backward steps.
- [ ] Offer full route, selected interval and existing 17A day stages. Accept HP04 stages and TC03 stops when available. Add previous/next stop and replay selection without requiring a pace plan or changing guidance.
- [ ] Preserve the paused distance, selected interval and speed across backgrounding and rotation. Cancel stale animation callbacks on route changes. Keep preview positions out of GPS recording, safety and sharing.

**Done when** a hiker can seek to a climb, preview it twice, switch speeds and resume after recreation at the same route distance. The original route, active recording and navigation state remain unchanged.

### Session 3D08 · Offline coverage, performance and regression tests

**Goal.** Verify the complete 3D experience on downloaded routes and constrained phones.

- [ ] Extend Session 8 coverage checks beyond the route line to include terrain visible around the planned camera path. Show missing layers, additional download size and a targeted download action. Keep partial coverage usable with explicit gaps.
- [ ] Extend `FlyoverTest`, `MapStyleTest` and renderer tests for rapid selection, duplicate layer IDs, repeated 2D/3D switches, missing tiles, rotation and WebView recovery. Verify a cold start in flight mode with no external requests.
- [ ] Coordinate with OM07 and OM10. Bound tile prefetch and memory use, stop frames when hidden and release inactive resources. Compare first usable frame, 95th-percentile frame time, peak memory and battery use against 3D01 on the same devices and routes.
- [ ] Set device-specific budgets before tuning. Run the full workflow on a constrained Android configuration and a physical phone, including TalkBack, large text, reduced motion and active background recording. Record measured results and remaining limitations.

**Done when** a downloaded route can be found, inspected, shaded and replayed after an offline restart. Partial coverage and renderer failure recover cleanly, performance meets the recorded budgets and background tracking continues without gaps.

### Session 27: Store release

**Goal:** ship it.

- [ ] Play Console listing: screenshots, description, content rating, data safety form; availability set to the US; English strings, kept in resource files so Canadian French and Spanish can be added later
- [ ] Background location declaration and demo video (Google requires this for location in the background)
- [ ] Foreground service type declaration for location
- [ ] Health Connect permissions declaration, and a data safety form that covers health and fitness data
- [ ] Strava API app review approved before Strava sync is offered to everyone
- [ ] Map and data attribution screen complete for every source
- [ ] Release AAB to closed testing; keep a signed APK for direct installs
- [ ] **Play Billing:** the Pro subscription, restore purchases and a Pro/Free comparison screen, behind Session 9B's `EntitlementRepository` *(Owner, Dec 18, `docs/pro-free-features.md` and `docs/Free-Pro-Settings.md`. Outdoors Pro costs $5.99 a month or $29.99 a year with a 7-day annual trial, not shown on the website until launch. Lifetime isn't sold (owner, Dec 12): it's an unlisted private grant for selected testers, set on the account by hand. Every built Pro feature already has its check: Generate a Hike (Free 3 a month), Compare (Free 2), the Good today list (Free the 3 best) and Horizons in the app, the live track on the server. "Haven't been", draw a route with a finger and the trail page's Good today are Free (owner, Dec 12). Free sync stops at 100 hikes and 100 routes, enforced by the server and explained in the app; Pro is unlimited. Pro is recorded on the account by the server, so it unlocks the web and the same app on other phones. Two tiers (owner, Dec 9): Pro covers one app, Pro Plus covers every Ridgeline GPS app; Pro Plus is sold from the second app's launch, so v1 sells only Pro. Entitlements on the server are per app (`outdoors`, `offroad`, `mtb`), with Pro Plus granting all.)*
- [ ] **Safety disclaimer, terms and privacy policy:** a first-run disclaimer (not a rescue service, check conditions locally), terms of service, and the privacy policy hosted at a public URL on ridgelinegps.com *(Privacy policy live at ridgelinegps.com/privacy.html since Dec 9. Terms drafted in `docs/terms-of-service.md` with the owner's decisions (Dec 9), reviewed by a law student Dec 14, 2026 (standard terms; the owner accepted that review in place of a lawyer's) and published as `terms.html` the same day, effective December 14, 2026, linked from the site's footers; the review notes moved to `docs/terms-review-notes.md`. The first-run disclaimer is a short summary of the terms' section 1 with a link to them, so the two agree (owner, Dec 9).)*
- [ ] Account and data deletion web page linked from the Play listing (built in Session 23)
- [x] **Production map domain check:** the release build reads maps from `https://maps.ridgelinegps.com` (not r2.dev), with TLS 1.2+ *(Checked Dec 20 on the CI release APK: it contains only maps.ridgelinegps.com, no r2.dev. The host accepts TLS 1.2 and 1.3 and refuses 1.0 and 1.1.)*
- [x] **Medical sign-off of the first aid guides** (from Session 23B, a release blocker; approved by an EMT Dec 14, 2026, and the banner removed): a qualified medical professional (an EMT, a wilderness first responder instructor or a physician) reviews every guide in `guides.xml`; record who and when in Session 23B, then remove the "Draft: not medically reviewed" banner from debug builds
- [ ] **First-run onboarding** (added Dec 2): why location is needed (asked in context), download your state's trails and a map area, a short tour of Explore, Plan and Record, and the safety disclaimer

**Delivers:** the app in closed testing on Google Play.
**Done when:** testers install from the Play Store and the release passes review.

## Future plans: Phase 7, one codebase (Sessions 28A–28C, and 31 if Canada comes)

After v1. Planned Dec 5, 2026, with the app family (Outdoors, Offroad, MTB, later Fishing and Hunting) and the iPhone apps in view. **US only (owner, Dec 15):** the app stays in the United States, so everything built works across the whole app without splitting sources by country. Canada is a possible later expansion (Session 31); Mexico and the rest of the world are not planned. "Global basic" (the old Sessions 29A–29C, worldwide data in every country) and the other country packs were dropped, and so was Pilgrimages (the old Session 30: the US has too few walking pilgrimages for a collection; the Mormon Pioneer Trail stays a deferred Historical Hikes journey in H10, and the plan is in git history, before Dec 15). The order matters:

1. **Multiplatform first (28A–28C):** the code is shared before any copy of it is made for another app or for the iPhone. Copies would each need every fix made twice or more.
2. **Canada (31), only if the owner decides to expand there.**

### Session 28A: Multiplatform, part 1: shared models and logic

**Goal:** the app's pure logic compiles for Android and iOS, with no visible change on Android.

- [ ] Kotlin Multiplatform Gradle setup: `commonMain`, `androidMain` and `iosMain` source sets; iOS targets build on CI (a macOS runner) so nothing breaks unnoticed
- [ ] `:core:model` to `commonMain`. It's already pure Kotlin, apart from 13 files using `java.time` (to `kotlinx-datetime`) and `String.format` / `java.util.Locale` (to shared formatting helpers)
- [ ] Other pure logic to shared code: hike stats and pace, stages, readiness, cues, coordinates and grids (UTM, MGRS), the World Magnetic Model, Hazards, LiveLayers and the GPX/KML/GeoJSON/FIT/TCX readers and writers in `:core:interop`
- [ ] Unit tests move with the code and run on both platforms
- [ ] **Seams for the app family:** hiking-only assumptions (walking pace, Naismith, foot-only filters, "hike" wording) behind an `Activity` profile, so Offroad and MTB can supply their own

**Delivers:** shared logic, the Android app unchanged.
**Done when:** every unit test passes on the JVM and the iOS simulator, and the Android app behaves exactly as before (same APK size within a few percent).

### Session 28B: Multiplatform, part 2: data, storage and network

**Goal:** saved data and downloads work from shared code.

- [ ] Room to Room KMP (same schema and migrations, so nobody's saved hikes are touched); a test upgrades a v1 database
- [ ] OkHttp to Ktor in shared code (OkHttp stays as Ktor's Android engine); the on-phone map hosts (`live.ridgeline.invalid` and the offline tile hosts) keep working on Android, with an iOS plan for them
- [ ] Repositories (trails, POIs, weather, hazards, routes, recordings) to shared code; Hilt stays on Android, wiring the shared classes (or a shared DI such as Koin if Hilt gets in the way)
- [ ] Files and settings through `okio` and a shared settings store
- [ ] **What stays per platform** (listed with a plan for iOS): the GPS recorder and background location, Bluetooth heart-rate straps, Health Connect (Apple Health on iOS), WorkManager (BGTaskScheduler on iOS), the compass sensors, notifications and widgets, Wear OS (Apple Watch is a separate app)
- [ ] **Routing:** BRouter is Java and can't run on iOS as it is. Decide: port its core to Kotlin, find a native router that reads the same data, or route on our server when online (offline routing is a v1 feature, so a port is likely)

**Delivers:** shared data and network layers.
**Done when:** the Android app passes its tests and the Session 26 flight-mode checks, and the shared repositories run in an iOS test.

### Session 28C: Multiplatform, part 3: screens and a first iPhone build

**Goal:** screens shared with Compose Multiplatform, and proof that an iPhone app can be built from it.

- [ ] Screens and the design system (`:core:ui`) to Compose Multiplatform, one feature module at a time; Android-only pieces behind `expect`/`actual`
- [ ] The map behind one shared interface, using MapLibre Native on Android and MapLibre's iOS SDK on iPhone; the 3D view's MapLibre GL JS page reused in WKWebView
- [ ] A bare iPhone app on the simulator: Explore with the map, search and a trail page, read from a downloaded state
- [ ] A written plan and estimate for the full iPhone app (recording in the background, Apple Health, the App Store review), as its own sessions
- [ ] **Needs from the owner:** a Mac (or a rented one), an Apple Developer account ($99 a year) and an iPhone to test on

**Delivers:** one codebase for both platforms.
**Done when:** the Android app is unchanged to its users, and the iPhone simulator shows Explore and a trail page from shared code, offline.

### Session 31: Canada (possible, later)

**Only if the owner decides to expand to Canada.** Until then, sessions build on US sources without splitting them by country.

- [ ] **Where each source applies:** cards and layers know which source covers where you are, and say plainly when none does ("No official weather alerts here"), never an empty "no alerts"; US-only layers (USGS Topo, NAIP, PAD-US, historic topos, NWS, NIFC, SNOTEL, USGS gauges, MRMS radar, NOHRSC) are marked as such
- [ ] **Maps and land:** NRCan topo (CanTopo, CanVec, open), Parks Canada and provincial parks
- [ ] **Trails and places:** the trail pipeline (Session 10A) and POIs for Canada's provinces and territories; place names from the Canadian Geographical Names Database, as GNIS in D02
- [ ] **Conditions:** Environment and Climate Change Canada weather and alerts (MSC open data), CWFIS fires, Avalanche Canada (with its display rules), Water Survey of Canada gauges, AQHI air quality, DFO tides
- [ ] **Guardian (D03) in Canada:** ECCC alerts, CWFIS and provincial fire perimeters, FIRMS (already worldwide), AQHI's own "unhealthy" threshold, gauges with provincial flood warnings, and BC's open evacuation orders; Alert Ready (NAAD) only if its terms allow an app to redistribute it
- [ ] **Language and legal:** French where required (Quebec), metric units, every source's licence checked (most federal data is under the Open Government Licence – Canada), privacy law (PIPEDA, Quebec's Law 25), and the Play listing and prices for Canada

**Delivers:** the app in Canada with its official sources.
**Done when:** a hike in Banff shows the Canadian map, official alerts and conditions, and works in flight mode.
