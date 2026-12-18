# Guardian X8 pilot and data operations

## X8C · Review

The [owner panel](https://ridgelinegps.com/admin/guardian) is live. The owner confirmed access on December 18. A signed-out browser can load the shell and receives HTTP 401 for archive data. Authorization uses the server-side Supabase user ID allowlist independently of Pro.

To finish verification, use an ordinary signed-in account to check denial and an authorized account to save a real quality review and reopen it after the next successful poll. Practice notes disappear on reload by design. Do not flag a real emergency solely to test the UI. The Android and website tests share [an English exercise fixture](../core/guardian/src/test/resources/guardian-exercise.txt). That checks rendering, not handset delivery.

## X8D · Android Firebase pilot

No Firebase configuration is needed for ordinary Outdoors builds, hourly Guardian notifications or the website archive. Use an existing Google account for the [Firebase console](https://console.firebase.google.com/). The pilot is for a dedicated testing project with no production recipients.

1. Create or choose a Firebase project. Analytics is unnecessary for this exercise.
2. Register Android package `com.jamesellette.trailmaster.debug`. Register the distinct release package `com.jamesellette.trailmaster` only when preparing production. See [Firebase Android setup](https://firebase.google.com/docs/android/setup).
3. Download the debug Android client configuration as `app/src/debug/google-services.json`. The file is ignored by Git. Never add an Admin SDK service account, private key or access token to Android resources or chat.
4. Build with `.\gradlew.bat :app:assembleDebug`. The Guardian library reads the Android client fields for the debug variant. A normal checkout without that file omits the messaging SDK. The optional `-PguardianFcmCompileTest=true` build compiles the integration without real credentials. Its opt-in is unavailable.
5. With a configured debug build and a Google Play services device, enable Guardian, warnings and the Firebase test switch. Grant notification and location access. Run Check now with a fresh position. Only coarse NWS forecast, county and fire-weather zone codes are used for topic subscriptions. Google receives device registration data and approximate zone membership. Never include a hiker’s coordinates or contacts in a message.
6. The [Worker](../website/src/guardian-push.js) remains validation-only. The receiver expects a data-only topic hint with type `guardian_nws_refresh`, an NWS source ID and a deadline in Unix milliseconds no more than 15 minutes ahead. It queues unique connected work. A hint by itself cannot display an alert. The phone must independently confirm a matching active warning against its current watch area.
7. Check invalid topics, expired deadlines, opt-out, revoked permissions, Doze, airplane mode and moving between zones. The two-hour local lease rejects stale hints even if network unsubscription is delayed. Check removal again when connectivity returns. Test cross-device delivery only in an isolated project.

The test switch is separate from the free local watch. No production service credentials or live sends are configured by this change. Validate Firebase registration, topic removal, delivery latency and battery use on devices before enabling sends. Never interpret validation-only success as delivery.

## X8E · Oregon source record

- **Publisher** — Oregon Department of Emergency Management, [Evacuation Areas Public](https://www.arcgis.com/home/item.html?id=dd2bee51e3004dc4b1004df34fbd9e29), [operational polygon layer](https://services.arcgis.com/uUvqNMGPm7axC2dD/arcgis/rest/services/Fire_Evacuation_Areas_Public/FeatureServer/0). The item describes inputs by local, tribal and state staff and integrated feeds. Updates depend on source entry. No statewide latency guarantee.
- **Use** — ArcGIS metadata states “Level 1: Published”. This is a data classification. Confirm reuse and redistribution terms before public release. The phone requests public incident fields only and excludes editor contact details. The archive remains NWS-only.
- **Matching** — Query a rounded watch envelope near Oregon. Intersect alert polygons with the watch circle, respect holes and retain the OEM global ID. Display the [three official levels](https://www.oregon.gov/osfm/SiteAssets/Lists/Wildland%20Urban%20Interface_Accordion/EditForm/Oregon%20State%20Evacuation%20Levels%20Flyer.pdf) with county attribution. A missing or invalid level, bad edit time or edit over 24 hours old produces incomplete coverage. This conservative age limit can exclude an ongoing order. Confirm current instructions with the county.
- **Coverage** — An empty response cannot establish safety. Failure, disappearance, expiry and an explicit cancellation are different. No fuzzy merging of similar NWS and OEM texts. Verify overlapping incidents and terminology with live examples before expanding. Washington, Colorado, Arizona, New Mexico, Montana, Idaho, Utah, Nevada and remaining California gaps still need separate source reviews.

## X8F · Offline county information

The [builder](../tools/mapbuild/guardian_context.py) uses the [NWS station lookup](https://www.weather.gov/nwr/station_search), its [county coverage data](https://www.weather.gov/source/nwr/JS/ccl-data.js), [Census 2024 cartographic county boundaries](https://www2.census.gov/geo/tiger/GENZ2024/shp/cb_2024_us_county_500k.zip) and [OpenFEMA Disaster Declarations Summaries v2](https://www.fema.gov/api/open/v2/DisasterDeclarationsSummaries). FEMA is the source of declaration information. No endorsement is implied.

From the root, install pyshp 3.x as listed in the map builder requirements. The [annual radio workflow](../.github/workflows/guardian-radio.yml) runs January 15 at 10:23 UTC or by manual dispatch. It builds both files, runs CountySafetyTest and uploads a workflow artifact. Runs on main with changes also push a review branch. Follow the comparison link in the job summary to review the diff and open a pull request. The repository disables automatic pull request creation. The directory reaches phones with the next app release after merge. For a local rebuild use `python tools/mapbuild/guardian_context.py --radio`. Run `python tools/mapbuild/guardian_context.py` to refresh the bundled declaration snapshot. Check asset diffs before release. No API keys are needed for local generation.

- The phone matches the start of the weather card’s line or the selected campsite to an approximate county. County borders are simplified. A route may cross into other counties. The local lookup shares no position with FEMA or NWS.
- Radio lookup chooses the nearest listed normal-status station with whole-county coverage at snapshot time. Partial coverage listings and remarks are conservatively excluded. No result means no suitable listing was found. Terrain, service interruptions and current broadcast status affect reception. Verify station and SAME code with NWS.
- Declarations are a bounded planning snapshot. The pilot includes county-coded, nontribal declarations issued within 180 days without a recorded incident end or closeout. This excludes some designations. A missing end date does not establish current danger. The display includes declaration and snapshot dates. County context never sends a notification.
- The [daily workflow](../.github/workflows/guardian-context.yml) publishes a national JSON file to `guardian/v1/declarations.json` on R2. Its schedule takes effect on the default branch with the existing R2 secrets. The phone uses the bundled or last good cached copy first. Verify a successful publication and subsequent offline load before closing X8F.

## X8G and X8H

The [saved-place rules](../core/model/src/main/java/com/jamesellette/trailmaster/core/model/GuardianPlaces.kt) build per-kind subscriptions only for entitled, opted-in places. They operate on already matched feed results. The [database migration](../supabase/migrations/20261218000100_guardian_places.sql) and Android GuardianPlaceRepository are staged for the standalone app. Outdoors never calls them. Local tests use synthetic places only.

- The app supplies a random UUID for each place. A save replaces that place’s full set of radii after explicit consent. Coordinates, radii, UUID, owner and consent time are stored. Labels and elevation stay on the device. Do not log RPC bodies.
- Only an independent Guardian entitlement can authorize saves. No purchase handler is connected yet. The matcher must read guardian_private.active_watches and recheck eligibility before dispatch. No staff, website dashboard or public archive access is granted.
- Expiry pauses monitoring and preserves saved places, radii and consent until the owner deletes the place or account. Renewal automatically resumes monitoring for retained places only. Explain this before consent and show paused status during expiry. The owner can list or remove inactive places. An offline deletion needs a visible pending state until the server confirms it.
- Before rollout, connect purchase verification, account-scoped local labels, consent and deletion screens, a geographic matcher and delivery. Exercise offline retry and account changes on a test deployment. Verify the subscription lifecycle on staging before rollout.

Run the tests listed in [the testing guide](../docs/testing.md). Sign off live access, two-installation behavior, outages, changing locations, queued messages after opt-out and real delivery on test devices separately. Do not use production alerts for exercises.

## Regional source backlog

[Washington EOC](https://www.arcgis.com/home/item.html?id=cee84395f08a4d32b2ae128e8f149cd3) describes county update delays and indemnity terms. TLS verification also failed during the endpoint check. Resolve both issues before integration. [Arizona](https://www.arcgis.com/home/item.html?id=282118c1fe054a749fa91dcb2079bed9) and [Davis County, Utah](https://www.arcgis.com/home/item.html?id=991e428ae5f944518c14c2064ba5e0ec) need confirmed live order status. Static zone boundaries alone cannot trigger warnings. Colorado, New Mexico, Montana, Idaho and Nevada still need qualified feeds. Oregon and NWS retain separate identifiers and can overlap.
