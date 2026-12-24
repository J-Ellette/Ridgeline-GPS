# Guardian X8 pilot and data operations

## X8C · Review

The [owner panel](https://ridgelinegps.com/admin/guardian) is live. The owner confirmed access on December 18. A signed-out browser can load the shell and receives HTTP 401 for archive data. Authorization uses the server-side Supabase user ID allowlist independently of Pro.

Live verification now covers ordinary-account denial and review retention after a scheduled poll. Practice notes disappear on reload by design. Do not flag a real emergency solely to test the UI. The Android and website tests share [an English exercise fixture](../core/guardian/src/test/resources/guardian-exercise.txt). That checks rendering, not real agency handset delivery.

Dec 19, 2026: The owner saved a `Reviewed` note on an expired, minor marine statement that is outside the Android NWS watch list. The same note was still present after a later successful scheduled archive poll. No alert was flagged or sent. A temporary ordinary account signed in successfully, then received HTTP 403 for both archive GET and review POST. The temporary account was removed afterward.

To compare a controlled handset notification with the website preview, open Guardian administration → Practice reviews → Handset exercise. It uses the shared Android/website fixture and a future expiry rounded to the minute. The debug-only Android instrumentation is opt-in: `.\gradlew.bat :app:connectedDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=com.jamesellette.trailmaster.GuardianExerciseTest -Pandroid.testInstrumentationRunnerArguments.guardianExercise=true -Pandroid.testInstrumentationRunnerArguments.expiryMillis=<epoch-ms>`. Use the same expiry shown by the website. It posts a local synthetic notification, not an NWS report or Firebase send, and leaves it visible for comparison. Ordinary builds have no exercise UI; release builds have no exercise action.

Dec 19, 2026: The phone and website both used `en-US` and `America/Chicago`. The phone’s actual notification and the website preview matched exactly, including title, agency, exercise lines, disclaimer and the same `Expires Dec 19, 2026 19:49 CST`. No live alert was sent.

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

Release builds are gated separately: add a production `app/src/release/google-services.json` for package
`com.jamesellette.trailmaster`, or set the GitHub secret `GUARDIAN_RELEASE_GOOGLE_SERVICES_JSON` to that
client configuration. Without it, release builds contain no messaging SDK or receiver. The switch is off
by default, and the ordinary hourly fallback remains independent. The production Firebase project and
private Cloudflare token Worker must be distinct from staging; the owner must approve live production
sending before enabling it.

Dec 19, 2026: The isolated `ridgeline-guardian-staging` project accepted a validation-only request and a separate data-only delivery request to a topic registered by the staging phone. The phone's private WorkManager database recorded the exact synthetic ID and state `SUCCEEDED`. The hint carried no notification text or real NWS report; this confirms handset receipt and refresh work, not a visible alert. On the same phone, opting out cleared all 14 local topic leases and completed all 14 Firebase unsubscriptions; Guardian and warnings remained enabled. Re-enabling restored all 14 local topics, and a second isolated hint reached the phone and completed refresh work. A third normal-priority hint was queued while the phone was unplugged and locked; WorkManager recorded `SUCCEEDED`. An airplane-mode repeat confirmed no active network and no queued work before recovery; after airplane mode was turned off, the exact hint appeared and completed successfully. The second device and travel checks remain open. Production live sending remains disabled.

## X8D · Separate dispatch process

The private [dispatch Worker](../tools/guardian-dispatch/README.md) runs every minute, separately from the one-minute archive poll. It reads eligible previews from the archive, rechecks supersession, expiry and target zones, and records per-report/per-zone decisions in `push_deliveries`. It never reads review decisions. It was first deployed as `dry-run`, which records candidates but does not request a Firebase token or send a message. The hosted archive check found 61 recent previews, all outside the Android watch list, so the dispatch ledger was empty at verification; no live send occurred.

The archive now polls every minute (Cloudflare's supported minimum); the admin panel reports the latest
attempt, latest successful check, and median/95th-percentile agency-to-archive latency. These are not
handset delivery measurements. The separate production dispatch configuration defaults to dry-run.

**Live pilot · Dec 20, 2026.** The owner turned on live mode for `ridgeline-guardian-staging` only. Real NWS warnings are pushed to topics that only the configured debug build joins; the release app has no receiver. To stop it, set `GUARDIAN_DISPATCH_MODE` to `dry-run` in `tools/guardian-dispatch/wrangler.toml` and deploy again.

Live mode requires the private token binding and staging Firebase project, uses a stable per-report/per-zone key, a 30-second lease and at most three attempts, and retries 429/408/5xx or ambiguous responses. A cancellation during an in-flight provider call preserves any later provider acceptance without resending. Provider acceptance and handset receipt are separate; the topic dispatch does not claim a device receipt. The admin panel reports it as unknown.

## X8E · Source status and repeatable checks · Dec 19, 2026

In Profile → Settings → Guardian, enable warnings and run a check. **Show warning source status** lists NWS and the regional sources attempted for the last watch area. A complete check shows a match count or no matching warnings. Incomplete data can still contain valid matches. An unavailable source has no usable response. The last complete time is the phone’s check time, independent of when the agency updated a report. It stays unknown until a complete response. A source drops off the list when outside the query area. Disabling Guardian clears the status.

### Release check

From the repository root with Python 3.11 or later, run the offline tests and the read-only public feed audit.

```sh
python -B -m unittest discover -s tools/guardian
python -B tools/guardian/audit.py
```

The audit reads the Android provider registry, public query fields and status filters. It queries the provider envelopes without device locations or account credentials. The JSON report lists raw row counts, records older than 24 hours and invalid timestamps. It does not send alerts or write incident data. A failed request, incomplete response, changed field or status mapping, or invalid timestamp produces a nonzero exit. Old records are reported separately. These counts do not measure current orders, coverage or user delivery.

Review [status-codes.json](../tools/guardian/status-codes.json) against the agency definitions if a code changes. Check how Android interprets the code and update the tests before changing the reference file. Oakland has a separate label for Clear. California and Oregon publish no coded domain on the checked status fields, so their code meanings require manual review.

**First run.** All 46 services responded. Harvey County returned one row, Webster two, Virginia Beach one and Cal OES nine. All 13 were over 24 hours old. The other 42 responses were empty. No fresh order was verified. The Ely and Arkansas map reviews did not confirm operational links to their candidate services, so the pilot remains at 46 supplemental providers in parts of 21 states.

## X8E · Sixth regional expansion · Dec 20, 2026

**Current pilot.** 49 local views plus three state sources cover parts of 24 states. Montana, Idaho and Utah are new.

| Public layer | Agency's public map | Resting state | Alerts on |
| --- | --- | --- | --- |
| [Missoula County, MT](https://www.arcgis.com/home/item.html?id=e44e8d1077a94e20be6165cae1b9d9ba) | [Evacuation Zone Viewer](https://www.arcgis.com/home/item.html?id=2dced151479a4a5f8f9b695b0929d72e) | active 0 (2 is preliminary) | Warning, Order |
| [Blaine County, ID](https://www.arcgis.com/home/item.html?id=dd2fd2328deb48bbb8eba25ea4c7d86d) | [Wildfire Information Map](https://www.arcgis.com/home/item.html?id=30ee52e096a64f4398853974549291b7) | Ready | Set, Go |
| [Gem County, ID](https://www.arcgis.com/home/item.html?id=5de6f0e90d3643f794a555b8f40d51d0) | [Public Emergency Dashboard](https://www.arcgis.com/home/item.html?id=016c2e069d2145a799591dfb3f783f9d), linked from [the county](https://gemcounty.org/departments_offices/dashboard_alerts2.php) | None | Ready, Set, Go |
| [Wasatch County, UT](https://www.arcgis.com/home/item.html?id=841788882d804fbba4023f5291d5d446) | [Notices and Evacuations](https://www.arcgis.com/home/item.html?id=c963dc60e74a47deb23ad77c1c1a430d) | No Evacuation Order | Be Ready, Be Set, Go Now, Shelter in Place |
| [Colusa County, CA](https://www.arcgis.com/home/item.html?id=d91ba1bbd62345a9b9f910135e502724) | [Know Your Zone](https://www.arcgis.com/home/item.html?id=0063155cfd564a00a2d8d147f322f0dc), linked from [the county](https://www.countyofcolusaca.gov/1121) | Normal | Advisory, Evacuation Warning, Evacuation Order, Shelter in Place |
| [Yosemite National Park](https://www.arcgis.com/home/item.html?id=1385547fb44047868f428a580034b7f4) | [Public Information Map](https://www.arcgis.com/home/item.html?id=17a559c2f1ff43269c76e49ca55aca60) | no row | Evacuation Warning, Evacuation Order |

**Own columns.** `LocalFeed.Fields` maps each agency's columns. The filters match what each public map shows. Missing issue times use the zone's edit time, as for Oregon and Cal OES. Orders over 24 hours old, or without an edit time, still count as an incomplete check. Anonymous access to all six is query-only.

- **Blaine County** rests every zone at Ready, so a real Ready notice can't be told apart and is not announced. Its change time looks entered by hand and the zone name is the only stable identifier.
- **Missoula County** also draws search areas in this layer, two of them active on Dec 20 and named SAR. They are left out. Any other active zone without a type counts as an incomplete check.

**Past incidents against NWS**, from the [Iowa State NWS text archive](https://mesonet.agron.iastate.edu/wx/afos/):

| Incident | County layer, read Dec 20 | NWS |
| --- | --- | --- |
| Ohio Fire, Blaine County | Heather_Ohio_Valley and IndianCreek changed Jul 24, now Ready | Evacuation Immediate Jul 18 at 20:31 and 22:22 UTC |
| Wildhorse Fire, Blaine County | SouthCarey changed Aug 28 at 01:00 UTC, now Ready | Evacuation Immediate Aug 27 at 00:25 UTC |
| Elder 1 Fire, Missoula County | Four zones created Jul 27, last edited Jul 28, now inactive | No evacuation message from the Missoula office Jul 27 or 28 |

The layers keep only the latest state, so the level at each moment can't be recovered. NWS and county alerts for the same Blaine order will both arrive. Nothing is suppressed.

**Trial orders.** Cal OES carried a Los Angeles order dated Nov 9 marked `This is a test` in NOTES only. The eight others are Tulare County flood orders last edited in September 2023. The app now reads NOTES and leaves out trial orders.

**Reuse.** Missoula, Blaine and Gem state no terms. Wasatch states none on this layer. Colusa shows Esri's Apache 2.0 template text. The park's item carries the NPS no-liability notice. Direct phone checks only; ask the agencies before any server copy or paid use.

**Not added.**

- **Merced County, CA.** Two active rows since Nov 10, including a mandatory order with incident ID 1234 and `www` as its link. No matching row in Cal OES. Confirm with the county that the layer is operational.
- **Kittitas County, WA.** The public view rejects every query. A second view answers but has no public filter and no public map.
- **Spokane County, WA.** Levels but no times. Same for Davis and Washington counties, UT.
- **Boise County, ID.** Zones only, no status. Valley County's layer is from the 2024 fires. Pocatello still shows practice-like Set and Go rows, edited Dec 17.
- **Washington EOC.** The TLS failure is the server's: it sends its own certificate without the DigiCert G5 TLS RSA4096 SHA384 2021 CA1 intermediate. The state has to fix this. Its terms and daily update schedule also need review.
- **Nevada.** No public incident layer found. [Douglas County](https://www.douglascountynv.gov/GOVERNMENT/departments/emergency-management/evacaution_terminolgy_and_proceedures) uses Perimeter, as Washoe does. Both are linked in the app, along with [Washington County, UT](https://www.washco.utah.gov/departments/emergency-management/evacuation-zones).

## X8E · Fifth regional expansion · Dec 19, 2026

**Current pilot.** 43 local views plus three state sources cover parts of 21 states. All four additions below are in states already represented. The app queries incident polygons near the watch area during ordinary Guardian checks, about hourly. None of the four publishers guarantees a refresh interval in the reviewed metadata.

| Public incident view | Reference | Codes |
| --- | --- | --- |
| [Douglas County, CO](https://www.arcgis.com/home/item.html?id=9c83584615a84fc68214f07c419ebacd) | [Public app](https://www.arcgis.com/home/item.html?id=c59ab7119aa64099a1640bac9a45cfad) · [Map](https://www.arcgis.com/home/item.html?id=bf9b69b100494d35b318aa21c3bd1ad5) | DOUGLAS |
| [King County, WA](https://www.arcgis.com/home/item.html?id=74beca10985f4fd78fb07dbd70c6c356) | [Public app](https://www.arcgis.com/home/item.html?id=76723ae3ab7c42869fadc3b38f405420) · [Map](https://www.arcgis.com/home/item.html?id=e0fbefad694e40f498df9855db71cfca) | KING |
| [Marin County, CA](https://www.arcgis.com/home/item.html?id=0914f3ee651846c0a02b346c14b83cc3) | [Public app](https://www.arcgis.com/home/item.html?id=d8496454fa0b4f00b5b3e9294674d3d1) · [Map](https://www.arcgis.com/home/item.html?id=9641b79ae9ca4dc6a369be7cf895c33e) | STANDARD |
| [Ruidoso, NM](https://www.arcgis.com/home/item.html?id=8cf3a1180ff843619d114791aea6bc86) | [Public app](https://www.arcgis.com/home/item.html?id=eed1f3a10ae84484a0650aae4b6a3ae2) · [Map](https://www.arcgis.com/home/item.html?id=8ddfbdac6f4f49b2b38dc77c08122c10) | RUIDOSO |

**Checks.** Traced the public apps to their maps and polygon services. Confirmed status domains, identifiers, issue and edit fields. All four active public GeoJSON queries succeeded with no matching records. Check real incidents and cancellations before declaring field verification complete. Ely, Honolulu and Arkansas remain excluded pending confirmation of an operational map.

**Publisher differences.** Douglas uses literal Evacuation Order, Evacuation Warning and Advisory Notice. Training, Normal and Evacuation Order Lifted never create a warning. King uses Get Ready, Get Set and GO NOW. Its Boil and Emergency Notice codes fall outside this evacuation check. Ruidoso uses READY, SET and GO STATUS. Marin uses STANDARD. Shelter in Place is handled separately in all four.

**Reuse.** Douglas, Ruidoso and Marin public items display Esri Apache 2.0 terms. Check incident-data rights separately before mirroring. [King County terms](https://kingcounty.gov/en/dept/kcit/data-information-services/gis-center/about/terms-conditions-copyrights) restrict sale of county information without a written agreement and note possible third-party rights. Keep this direct public check in free Guardian Lite. Review before any paid or redistributed use.

**Possible overlap.** Under Compare regional checks with NWS, this subset of Both counts complete paired polls with an evacuation order or shelter instruction of the same type in the watch area and timestamps no more than 15 minutes apart. This is a pilot review window. Timestamps can be agency edits for Oregon and California. Missing times, preparation notices and unlike actions do not qualify. Multiple polygons count once per provider per check. Repeated checks can count the same incident again. Existing installations start this new count at zero without backfilling old polls. No alerts are suppressed. Verify incident identity and boundaries separately.

## X8E · Fourth regional expansion · Dec 18, 2026

**Pilot scope.** 39 local views plus Florida Division of Emergency Management, Oregon OEM and Cal OES give 42 supplemental providers in parts of 21 states. Wisconsin joins through Eau Claire County. Only the listed jurisdictions and their published incident polygons are covered.

| Incident view | Public references | Codes |
| --- | --- | --- |
| [Harvey County, KS](https://www.arcgis.com/home/item.html?id=86391319d40d4d60a7473e38784294b0) | [Public app](https://www.arcgis.com/home/item.html?id=da10ed117659491899557f693e51db09) · [Map](https://www.arcgis.com/home/item.html?id=0ae4290306c04db09f8aeb09ca8a7ef1) | STANDARD |
| [Arvada, CO](https://www.arcgis.com/home/item.html?id=9449d838824f4ff19c9f1182ff43c054) | [Public app](https://www.arcgis.com/home/item.html?id=dcaf2edd146742d399c0d4af1ff9619b) · [Map](https://www.arcgis.com/home/item.html?id=96e81cdae6ce4e6b8305bacc28d594c4) | ARVADA |
| [Yuma County, CO](https://www.arcgis.com/home/item.html?id=3d21ec0e7f664b548c540603740060b1) | [Public app](https://www.arcgis.com/home/item.html?id=2de83162384a486c8a2e35c302df8d01) · [Map](https://www.arcgis.com/home/item.html?id=eca91e16e3184072a25b82e7e4d6421a) | STANDARD |
| [Eau Claire County, WI](https://www.arcgis.com/home/item.html?id=84c115bce26f45baad3db3ad7af4a784) | [Public app](https://www.arcgis.com/home/item.html?id=75da1787949142bdbf9ab2e20ef44b87) · [Map](https://www.arcgis.com/home/item.html?id=4689d4149e54470caa8031676fd5a050) | EAU_CLAIRE |
| [Emmet County, IA](https://www.arcgis.com/home/item.html?id=fc498c4e13b34d8bbf91af9bacf99635) | [Public app](https://www.arcgis.com/home/item.html?id=3d51d1a5403c4b86b6cb6a29cf620eb6) · [Map](https://www.arcgis.com/home/item.html?id=dfe318d392e54873883ba40670596cef) | STANDARD |
| [McKinney, TX](https://www.arcgis.com/home/item.html?id=29f2293a9bc44f669007660f39768799) | [Public app](https://www.arcgis.com/home/item.html?id=a43f9ac27cec434e8e99da98c6ef3c62) · [Map](https://www.arcgis.com/home/item.html?id=d277b333f75849788fc670b7507b56cb) | STANDARD |
| [Broomfield, CO](https://www.arcgis.com/home/item.html?id=e7b590dbb63c40da9ae9c0be5125f86b) | [Public app](https://www.arcgis.com/home/item.html?id=a0fb3c37609b4369992b8b3aa45da65f) · [Map](https://www.arcgis.com/home/item.html?id=e54e756124db4d419ff5a942dd85fe21) | STANDARD |
| [Crook County, WY](https://www.arcgis.com/home/item.html?id=e8efde3b1a6f4423bbd5c307d45116fb) | [Public app](https://www.arcgis.com/home/item.html?id=4e86411812364056bcb48fbd4015b397) · [Map](https://www.arcgis.com/home/item.html?id=0388c61ea8b74dfaaa6cbb853b0382e8) | CROOK |
| [Shelby County, IA](https://www.arcgis.com/home/item.html?id=25ce87edd1fe4d2994a375e03ae58af8) | [Public app](https://www.arcgis.com/home/item.html?id=9b2b58fa6b224554b4888f53b9e309cb) · [Map](https://www.arcgis.com/home/item.html?id=29032d6e9f4647a09f22884b68a757d7) | STANDARD |
| [Albany County, WY](https://www.arcgis.com/home/item.html?id=0152001917cb48cdbbe895a41a305cc1) | [Public app](https://www.arcgis.com/home/item.html?id=5493db6aec3e4d6f8a7e340504bf45f8) · [Map](https://www.arcgis.com/home/item.html?id=2150cc2229d740c7a9ef1f10218f4d15) | ALBANY |
| [Roanoke, TX](https://www.arcgis.com/home/item.html?id=3a264906dbda4cb39ebfc05cb3304a15) | [Public app](https://www.arcgis.com/home/item.html?id=0d74267b9c4c43588111c8f5d4aa9755) · [Map](https://www.arcgis.com/home/item.html?id=a5998315b6a141c0896cde5c2bcf90d4) | STANDARD |

**Evidence.** Verified public application → map → incident service references for each entry. Organization profile requests returned 403, so the review used the public app configuration, item ownership, organization map catalogs and geographic context. The public views list Esri Apache 2.0 terms. Confirm incident-data rights before server redistribution. Public access and successful checks do not establish ongoing agency maintenance or an update guarantee.

**Live checks.** Queried each polygon layer with the app’s public and active flags, geographic bounds, requested fields and GeoJSON output. Ten returned no matching records. Harvey County returned a shelter record edited in November. Guardian excludes stale reports after 24 hours and marks matching stale coverage incomplete. No fresh live order verified. The phone polls about hourly. Envelopes select which agencies to ask. The watch circle must still intersect the published incident polygon. Where agencies overlap, preserve both source IDs and review any duplicates against NWS.

**Agency wording.** Arvada publishes Evacuation Warning and Evacuation Order directly. Crook County maps Be Prepared to Ready, Be Alert to Set and Evacuate Now to GO! Eau Claire County calls Level 3 Evacuation Order. Albany County calls Level 2 Pre-Evacuation Warning. Remaining levels use the STANDARD mapping below. All four separately support Shelter in Place. No inferred orders from static zones or cancellations from disappearance.

**Next review.** Confirm incident maps for Ely, MN and Honolulu, HI. Keep separate Know Your Zone views and the second Warren County, OH candidate out of polling pending proof of active incident use and independent coverage.

## X8E · Third regional expansion · Dec 18, 2026

**Current scope.** 28 local views plus Cal OES, Oregon OEM and Florida Division of Emergency Management give 31 supplemental sources in parts of 20 states. Florida's state map is a separate source from Levy County, Homestead and Tarpon Springs. Each has independent checks, incident IDs, failures and comparison counts. A single incident can be reported by multiple agencies. The state map alone cannot establish complete county coverage.

| Provider and public incident view | Reference | Status mapping |
| --- | --- | --- |
| [Franklin County, KS](https://www.arcgis.com/home/item.html?id=b08ba41e614447f385540032c5bfc5d8) | [Agency map](https://www.arcgis.com/home/item.html?id=20d8e279a53e499eae1e08f5c3d06495) | FRANKLIN |
| [Woodland, CA](https://www.arcgis.com/home/item.html?id=748644bcc252415e88fbcf30f5deef27) | [Agency map](https://www.arcgis.com/home/item.html?id=c9e80e4359b24129846ad00cf449a955) | STANDARD |
| [Oxford, MS](https://www.arcgis.com/home/item.html?id=c03bd87dcd5347518edb7cb035a4cf10) | [Agency map](https://www.arcgis.com/home/item.html?id=e844e286d6664b3d92ebc320a71c11f2) | STANDARD |
| [Naperville, IL](https://www.arcgis.com/home/item.html?id=0e5e4b6843de4a9791c1933aa989214b) | [Agency map](https://www.arcgis.com/home/item.html?id=fec498b53c1940588a30c960bff8cd2a) | STANDARD |
| [Florida Division of Emergency Management](https://www.arcgis.com/home/item.html?id=5c225540dff44ec484f7c9fbe23f9bc3) | [Agency map](https://www.arcgis.com/home/item.html?id=aa34a25720dc4f498c3a34c0bdae5020) | STANDARD |
| [Webster, TX](https://www.arcgis.com/home/item.html?id=44cc84a0d7334cc5ae35e7c3a4f6b6d0) | [Agency map](https://www.arcgis.com/home/item.html?id=b72140b715b64ffab368ceb4bce2c3d3) | STANDARD |
| [Butler County, IA](https://www.arcgis.com/home/item.html?id=35eb233ba72740158303fe08e6ad48bc) | [Agency map](https://www.arcgis.com/home/item.html?id=36e4e4c4c2d54c87b9a310cb981b4820) | STANDARD |
| [San Juan County, NM](https://www.arcgis.com/home/item.html?id=6abc18db963a479083f241f6c3156bcb) | [Agency map](https://www.arcgis.com/home/item.html?id=300118f7741d4de5a06ca79bf3cf7643) | STANDARD |
| [Tarpon Springs, FL](https://www.arcgis.com/home/item.html?id=64258a1527f94d148098bc70eb18be91) | [Agency map](https://www.arcgis.com/home/item.html?id=942e19a2e2e7439b81d47afd1fb99b69) | STANDARD |

**Verification.** Checked publisher organizations, links from public web maps to polygon layers, coded values, public and active flags, timestamps and actual GeoJSON queries with the provider envelopes. The nine ArcGIS items list Esri Apache 2.0 terms. Keep direct phone access and review any downstream redistribution separately. No guaranteed agency cadence identified. Guardian checks about hourly. Envelopes select providers, then the incident polygons determine proximity.

**Franklin County, Kansas.** Level 1 is Evacuation Warning and Level 2 is Mandatory Evacuation Order. Voluntary and shelter orders retain their own meanings. Clear does not generate a new order. Boil Advisory and Boil Order are water notices outside this evacuation check. Unknown codes mark the result incomplete.

**Live observations.** Eight views returned no matching records. Webster returned two records marked active with November edits. They exceed the 24-hour freshness limit. Tarpon Springs briefly returned HTTP 503 and recovered on retry. No fresh live order verified. Fullerton returned two Test Incident records and stays excluded. Ely, Minnesota and Honolulu need a confirmed operational map before integration.

## X8E · Second regional expansion · Dec 18, 2026

The pilot now includes 20 local views plus Cal OES and Oregon OEM across 16 states. Only the jurisdictions listed here and in the earlier batches have supplemental coverage. The same phone polling schedule, active/public filters, local polygon matching, freshness checks and redistribution caveats apply.

| Provider and public incident view | Reference | Status mapping |
| --- | --- | --- |
| [Virginia Beach, VA](https://www.arcgis.com/home/item.html?id=63b5f007cf724dc7a3f2350a887fce09) | [Public information map](https://www.arcgis.com/home/item.html?id=5e5a239d69d6435386687bdb24168ee0) | STANDARD |
| [Fayetteville, NC](https://www.arcgis.com/home/item.html?id=d6eed1e9f2aa4c5aa773e9935b70eddf) | [Public information map](https://www.arcgis.com/home/item.html?id=7fbd6084151344f3bcef84dee644c758) | STANDARD |
| [Teton County, WY](https://www.arcgis.com/home/item.html?id=3e80d18ef1a3471c8026a85cb688b9e3) | [Public information map](https://www.arcgis.com/home/item.html?id=10d17eec971547d5bc5a26968481b831) | TETON |

Checked organization ownership, public map references, polygon fields, coded values and filtered GeoJSON queries for each. All three public items list Esri Apache 2.0 terms. No agency update guarantee identified. Fayetteville and Teton returned zero matching records. Virginia Beach returned one Level 1 record with an edit over 24 hours old. Treat a stale eligible polygon as incomplete. No fresh order verified.

Teton County Level 1 is AVOID, Level 2 is Set and Level 3 is GO. Shelter in Place means STAY. The code Voluntary Evacuation means Information Only in this particular view. Clear indicates a lifted GO or AVOID order. Neither generates a warning. Check the agency domain again before changing the mapping.

### Manual resources only

Guardian lists the following links near the last checked area. The links contain no device coordinates. They require internet access and do not contribute alerts, completeness or comparison counts.

- [Pocatello fire zones, ID](https://www.arcgis.com/home/item.html?id=272ba7bd1b1547e4a1e72b49c2b5e49d). The city map uses layer 2 with Ready, Set and Go codes. Old Go rows and no distinct issuance timestamp prevent reliable automatic interpretation.
- [Davis County incident dashboard map, UT](https://www.arcgis.com/home/item.html?id=873b60d0abcd418c91888d109b78b466). Layer 5 exposes evacuationstatus. The public fields omit the per-zone edit date. Only None was observed. A layer-wide edit cannot date a zone.
- [Missoula County evacuation guidance, MT](https://www.missoulacounty.gov/departments/office-of-emergency-management/evacuation-process). Guidance and local notification channels only. The public page was readable through web search. A direct automated request returned HTTP 403. Verify on a handset.
- [Washoe County, NV](https://washoelife.washoecounty.gov/washoe-county/numerous-washoe-county-jurisdictions-launch-new-real-time-emergency-mapping-tool/) directs visitors to [Perimeter](https://perimetermap.com/). No supported public incident API verified.

## X8E · Local evacuation providers · Dec 18, 2026

These **16 additional jurisdictions** join Jefferson County, Washington. Together with Cal OES and Oregon OEM the pilot has 19 regional sources across 13 states. Each city or county covers only the reports it publishes. A provider entry does not establish continuous monitoring by that agency or state-wide coverage.

| Public incident view | Reference | Status mapping |
| --- | --- | --- |
| [Coconino County, AZ](https://www.arcgis.com/home/item.html?id=16b65691eb4c412b868d22dfcdf8531b) | [Agency map](https://www.arcgis.com/home/item.html?id=d14d499c94cb4737b8948ee9f1567362) | COCONINO |
| [Oxnard, CA](https://www.arcgis.com/home/item.html?id=1666a14ce63e41d58f8e57dedfa7f19d) | [Agency map](https://www.arcgis.com/home/item.html?id=149481f432874f438c523fe2d4b22a95) | STANDARD |
| [Longmont, CO](https://www.arcgis.com/home/item.html?id=8b2ba986df8f4096876584a01935bc22) | [Agency map](https://www.arcgis.com/home/item.html?id=ab772c74b2e84f8484639f13d47c0f22) | STANDARD |
| [Costilla County, CO](https://www.arcgis.com/home/item.html?id=7f4a35c2361c4a0f81a3ad293a130b33) | [Agency map](https://www.arcgis.com/home/item.html?id=119c7b77248a4f6a918a068775daf280) | STANDARD |
| [Levy County, FL](https://www.arcgis.com/home/item.html?id=ddc13fd3aa2a45239e2f8759a6fa1e53) | [Agency map](https://www.arcgis.com/home/item.html?id=59dedad9dfd94b91ac3702a051f2185c) | LEVY |
| [Homestead, FL](https://www.arcgis.com/home/item.html?id=46baa775cd7b47559f7d6020dc6fb847) | [Agency map](https://www.arcgis.com/home/item.html?id=86bb119734f8458f94e20a03a75aa2a6) | STANDARD |
| [Spalding County, GA](https://www.arcgis.com/home/item.html?id=d5d4c5a938154040a5e6281adaae690c) | [Agency map](https://www.arcgis.com/home/item.html?id=66fcbfd4452a4bb89098508031bb8242) | STANDARD |
| [Marietta, GA](https://www.arcgis.com/home/item.html?id=f366e57b7dbe4b0bbb4d533356caaf86) | [Agency map](https://www.arcgis.com/home/item.html?id=f5edc54da763449baa7f6be990cb0e56) | STANDARD |
| [Crawford County, IA](https://www.arcgis.com/home/item.html?id=74ddd36b4def49d7ad5bff61dd658b6f) | [Agency map](https://www.arcgis.com/home/item.html?id=eea55b5947f446cab79fc8bbda190ba4) | STANDARD |
| [Ingham County, MI](https://www.arcgis.com/home/item.html?id=3aa3e1b156714cc1b11522fb24f23af6) | [Agency map](https://www.arcgis.com/home/item.html?id=635ec0077d7c468f937fdcb917f2684c) | STANDARD |
| [Oakland County, MI](https://www.arcgis.com/home/item.html?id=e83f6357263443199c1605eb5877fb23) | [Agency map](https://www.arcgis.com/home/item.html?id=e35eacde0b3649948c096998fa2c2c40) | STANDARD |
| [Burlington County, NJ](https://www.arcgis.com/home/item.html?id=ffcc16c26a2740aa8522f9310c357b6a) | [Agency map](https://www.arcgis.com/home/item.html?id=4c080c6256d242568fb519909a209c1b) | STANDARD |
| [Santa Fe, NM](https://www.arcgis.com/home/item.html?id=870c196d6be94a4c816d74b8e252bfa2) | [Agency map](https://www.arcgis.com/home/item.html?id=33701bef3076423a959506486411220c) | SANTA_FE |
| [Oswego County, NY](https://www.arcgis.com/home/item.html?id=fd46fe6974bb4413891d65b54aff58fd) | [Agency map](https://www.arcgis.com/home/item.html?id=4b82affdff2b4e4a8d840379066dd758) | OSWEGO |
| [Miami County, OH](https://www.arcgis.com/home/item.html?id=c16a3fa1e0374be08ef25846f430bf32) | [Agency map](https://www.arcgis.com/home/item.html?id=06b4c3032f3c4cd997dbef9e41a20f0d) | STANDARD |
| [Warren County, OH](https://www.arcgis.com/home/item.html?id=0611d5beaf084399835b9c735e773234) | [Agency map](https://www.arcgis.com/home/item.html?id=80e311d6ddce480980a81d722aa598a7) | STANDARD |

**Evidence and reuse.** Checked the ArcGIS organization, item, public polygon service, coded values and filtered GeoJSON response. Each listed public item displays Esri Apache 2.0 terms. As for Jefferson County, check incident-data rights separately before server redistribution. These are direct phone queries only. The linked agency maps reference each service except Coconino. Its [map layer](https://www.arcgis.com/home/item.html?id=d6039172d3664b2e9d969cbbf3bba5bb) is a separate all-zones view with matching active public GlobalIDs at inspection. No guarantee of future parity. The configured Coconino view returned two Flood Watch polygons marked No Evacuation Order. All 37 active public Santa Fe records also carried No Evacuation Order. The final filtered requests returned zero qualifying features for every provider. Empty responses establish connectivity only.

**Cadence and boundaries.** No guaranteed update interval identified. The hourly Android warning check uses approximate provider envelopes in LocalFeed.kt to choose which agencies to query. An envelope can cross a jurisdiction line. Only the published incident polygon can match the watch area. Public and active flags must both be Yes. Require issuance and an edit within the last 24 hours, respect start and end dates and retain source ID, description, issue time and agency. Unknown codes or stale eligible rows mark coverage incomplete. The practice filter excludes obvious exercises and may miss unmarked drills or misclassify names. Inactive, lifted or absent records never create new warnings. Cross-provider alerts are independent.

**Code meanings.** STANDARD maps Levels 1, 2 and 3 to Advisory Notice, Evacuation Warning and Mandatory Evacuation Order. Voluntary Evacuation stays separate. Oakland’s Clear also covers a lifted shelter order. SANTA_FE uses Ready, Set and Go. LEVY uses Evacuation Order directly. OSWEGO uses Level 3 for Evacuation Order and waterway closures are outside this pilot. COCONINO publishes Ready, Set, Go, advisory and voluntary codes directly. All views distinguish Shelter in Place. See below for Jefferson County.

**Next review.** Saline County, KS exposed a public test record. Keep it excluded. Confirm the operational map for Arkansas ADEM. Teton County is covered by the second expansion above. Prioritize the remaining western states and county gaps. Recheck domains and active/public flags before each expansion. Real incident and cancellation checks remain open.

## X8E · Jefferson County, Washington pilot · Dec 18

- **Provider and provenance.** JeffersonCountyWA publishes [NoticesAndEvacuations_public](https://www.arcgis.com/home/item.html?id=189ca81404e9401280e5913faca2b07b). The [polygon layer](https://services3.arcgis.com/RPU019D0wA2T8GMO/arcgis/rest/services/NoticesAndEvacuations_public_b2ad031dbe524e2b81f263cbc0e1c443/FeatureServer/0) returned a successful empty GeoJSON collection with the public/active filter and selected fields. No active order was verified. The public item lists Copyright 2024 Esri and [Apache 2.0](https://www.apache.org/licenses/LICENSE-2.0). Confirm how these terms apply to county incident data before redistribution. The phone reads the public view directly. No server mirror.
- **Scope and timing.** Jefferson County only. Guardian queries the rounded watch envelope near the county on normal warning checks (about hourly). The county gives no guaranteed publication interval in this metadata. Only intersecting public active polygons qualify. Preserve the county, issuing agency, GlobalID, issue time, end time if present, and source link. Edits older than 24 hours, future edits, missing issue/edit times and unknown codes count as incomplete. A long-running order can be missed.
- **Status.** Level 1 means GET READY, Level 2 GET SET, Level 3 GO NOW. Shelter in Place is separate. Exclude inactive, nonpublic, future, ended, Clear and Notice records. Do not infer a cancellation from a missing polygon. Verify linkage of lifted orders against actual revisions before treating Clear as a cancellation of a specific earlier ID.
- **Coverage comparison.** In Guardian settings open **Compare regional checks with NWS**. Per provider, complete ordinary polls count regional-only, NWS-only, both and neither. NWS comparison uses Evacuation Immediate and Shelter In Place Warning. Exclude failed, incomplete, out-of-scope and push-triggered checks. Counters stay local, span watch-area changes and reset when Guardian is disabled. Counts measure polls, not unique incidents. Investigate possible overlaps using source IDs, times, areas and instructions before claiming duplicate alerts or coverage gaps. Never suppress independent reports on this evidence alone.
- **Still excluded.** The statewide Washington source again failed certificate verification. Do not bypass TLS validation or extrapolate county coverage statewide.

## X8E · Oregon source record

- **Publisher** — Oregon Department of Emergency Management, [Evacuation Areas Public](https://www.arcgis.com/home/item.html?id=dd2bee51e3004dc4b1004df34fbd9e29), [operational polygon layer](https://services.arcgis.com/uUvqNMGPm7axC2dD/arcgis/rest/services/Fire_Evacuation_Areas_Public/FeatureServer/0). The item describes inputs by local, tribal and state staff and integrated feeds. Updates depend on source entry. No statewide latency guarantee.
- **Use** — ArcGIS metadata states “Level 1: Published”. This is a data classification. Confirm reuse and redistribution terms before public release. The phone requests public incident fields only and excludes editor contact details. The archive remains NWS-only.
- **Matching** — Query a rounded watch envelope near Oregon. Intersect alert polygons with the watch circle, respect holes and retain the OEM global ID. Display the [three official levels](https://www.oregon.gov/osfm/SiteAssets/Lists/Wildland%20Urban%20Interface_Accordion/EditForm/Oregon%20State%20Evacuation%20Levels%20Flyer.pdf) with county attribution. A missing or invalid level, bad edit time or edit over 24 hours old produces incomplete coverage. This conservative age limit can exclude an ongoing order. Confirm current instructions with the county.
- **Coverage** — An empty response cannot establish safety. Failure, disappearance, expiry and an explicit cancellation are different. No fuzzy merging of similar NWS and OEM texts. Verify overlapping incidents and terminology with live examples before expanding. Washington, Colorado, Arizona, New Mexico, Montana, Idaho, Utah, Nevada and remaining California gaps still need separate source reviews.

## X8F · Offline county information

The [builder](../tools/mapbuild/guardian_context.py) uses the [NWS station lookup](https://www.weather.gov/nwr/station_search), its [county coverage data](https://www.weather.gov/source/nwr/JS/ccl-data.js), [Census 2024 cartographic county boundaries](https://www2.census.gov/geo/tiger/GENZ2024/shp/cb_2024_us_county_500k.zip) and [OpenFEMA Disaster Declarations Summaries v2](https://www.fema.gov/api/open/v2/DisasterDeclarationsSummaries). FEMA is the source of declaration information. No endorsement is implied.

From the root, install pyshp 3.x as listed in the map builder requirements. The [annual radio workflow](../.github/workflows/guardian-radio.yml) runs January 15 at 10:23 UTC or by manual dispatch. It builds both files, runs CountySafetyTest and uploads a workflow artifact. Runs on main with changes also push a review branch. Follow the comparison link in the job summary to review the diff and open a pull request. The repository disables automatic pull request creation. The directory reaches phones with the next app release after merge. For a local rebuild use `python tools/mapbuild/guardian_context.py --radio`. Run `python tools/mapbuild/guardian_context.py` to refresh the bundled declaration snapshot. Check asset diffs before release. No API keys are needed for local generation.

- [Hosted rebuild on Dec 19](https://github.com/J-Ellette/Ridgeline-GPS/actions/runs/50498651186) passed and proposed a [directory update](https://github.com/J-Ellette/Ridgeline-GPS/compare/main...guardian-radio-50498651186-1). The reviewed radio file has 6,554 links before filtering. It adds 11 Shelbyville WXK63 entries in Tennessee and drops two partial Ukiah WNG720 entries in California. County geometry was unchanged.
- The weather card checks county samples in walking order. A campsite or shelter still uses its selected point. The app samples each continuous part about every 2 km, widening the interval for long routes to stay within 256 points. Above 128 parts it samples selected endpoints only. It never interpolates across a saved segment break. Simplified boundaries and sampling can miss short crossings. The local lookup shares no position with FEMA or NWS.
- Each sampled county appears once. Radio distance uses the first sample in that county. Expand **Show radio stations along the route** to see later counties. FEMA matches remain visible with stations collapsed. An empty snapshot result is dated and distinct from unavailable data.
- Radio lookup chooses the nearest listed normal-status station with whole-county coverage at snapshot time. Partial coverage listings and remarks are conservatively excluded. No result means no suitable listing was found. Terrain, service interruptions and current broadcast status affect reception. Verify station and SAME code with NWS.
- Declarations are a bounded planning snapshot. The pilot includes county-coded, nontribal declarations issued within 180 days without a recorded incident end or closeout. This excludes some designations. A missing end date does not establish current danger. The display includes declaration and snapshot dates. County context never sends a notification.
- The [daily workflow](../.github/workflows/guardian-context.yml) publishes a national JSON file to `guardian/v1/declarations.json` on R2. Its schedule takes effect on the default branch with the existing R2 secrets. The phone uses the bundled or last good cached copy first. Verify a successful publication and subsequent offline load before closing X8F.

## X8G and X8H

The [saved-place rules](../core/model/src/main/java/com/jamesellette/trailmaster/core/model/GuardianPlaces.kt) build per-kind subscriptions only for entitled, opted-in places. They operate on already matched feed results. The [database migration](../supabase/migrations/20261218000100_guardian_places.sql) and Android GuardianPlaceRepository are staged for the standalone app. Outdoors never calls them. Local tests use synthetic places only.

- The app supplies a random UUID for each place. A save replaces that place’s full set of radii after explicit consent. Coordinates, radii, UUID, owner and consent time are stored. Labels and elevation stay on the device. Do not log RPC bodies.
- Only an independent Guardian entitlement can authorize saves. No purchase handler is connected yet. The matcher must read guardian_private.active_watches and recheck eligibility before dispatch. No staff, website dashboard or public archive access is granted.
- Expiry pauses monitoring and preserves saved places, radii and consent until the owner deletes the place or account. Renewal automatically resumes monitoring for retained places only. Explain this before consent and show paused status during expiry. The owner can list or remove inactive places. An offline deletion needs a visible pending state until the server confirms it.
- **Dec 19 · Standalone Android repository.** Construct GuardianPlaceRepository for the signed-in owner with the existing encrypted CredentialStore. Local labels and pending removal IDs share an atomic no-backup file per backend and account. The file holds no coordinates or tokens. A missing label is expected for places created on another phone.
- **Deletion lifecycle.** Read localState() to show pendingRemoval independently of network access. A pending place may still receive alerts until the server confirms removal. The repository writes the request first, then calls the owner-scoped delete RPC. It keeps a failed request across restarts, rejects saves of a pending ID and retries on list() or explicit retryPending(). A partial retry preserves only outstanding requests. Never discard unreadable storage or report a failed request as a completed deletion. Sign-out leaves the queue for the original owner.
- Before rollout, connect purchase verification, consent and deletion screens, reconnect retry, a geographic matcher and delivery. Exercise offline retry and account changes on a test deployment. Verify the subscription lifecycle on staging before rollout.

### X8G · Private NWS matching rehearsal · Dec 19

The [matcher](../supabase/guardian-matcher.mjs) runs locally with synthetic records. No public endpoint, scheduled invocation or live dispatch is connected. Keep the database adapter private. Never pass saved-place rows to the website or staff console.

- `previewPlaces` reads a report with its supersession flag from the archive and selects WARNINGS subscriptions from `guardian_private.active_watches`. It checks consent time, the shared NWS event list, effective time, expiry and the 15-minute pilot deadline. A place added after an alert was issued does not receive that alert.
- A polygon takes precedence over coarse zones. Check the saved circle against the exterior and hole edges, including separate islands. Longitude is unwrapped for date-line crossings. The existing route geometry calculation approximates distance to each segment. Verify boundary accuracy on representative NWS features before rollout.
- For zone-only reports, supply a Map keyed by UGC code with trusted GeoJSON boundary geometries. Missing boundaries produce an incomplete check. A malformed issued polygon cannot fall back to a broader zone. The preview returns an owner ID, matching place IDs, report ID and deadline per owner. Treat those as private.
- `recheckPlace` repeats archive and entitlement reads and re-evaluates the radius before any future handoff. Deleted, moved, expired or superseded candidates drop out. Never reuse an earlier result after a failed check. Production still needs authenticated service connections, refreshed zone boundaries, a delivery ledger and delivery checks. No dispatch occurs here.
- Run `node --test supabase/tests/guardian_matcher.test.mjs website/test/guardian.test.js` with the database test dependencies installed. Tests use the local PGlite migrations and SQLite archive schema.

### X8G · Durable warning preview rehearsal · Dec 19

The [local migration](../supabase/migrations/20261219000100_guardian_warning_previews.sql) adds a private preview queue. No hosted database was changed. The following functions are for private local testing only.

- Call `queueWarning` on eligible archive records. A unique owner and NWS report ID prevents duplicate entries across overlapping polls. A new update ID is evaluated separately. Retry after a failed poll, including one that stopped after only some owners were queued.
- Resume with `pendingWarnings` in pages of up to 100. Pass the last returned key for the next page. Start each sweep from the beginning. These keys are private. Never log them or expose them to staff or clients.
- Create one `createZoneResolver()` from `supabase/guardian-zones.mjs` per worker and pass it as the zones argument to both `queueWarning` and `reviewWarning`. Only typed api.weather.gov links qualify. Bare UGC codes remain unresolved. Each lookup batch runs up to four requests concurrently with five-second timeouts and redirects disabled. The process caches up to 128 successful boundaries for five minutes. Retry incomplete checks before expiry. Call `reviewWarning` for each pending key. It repeats the archive and watch checks. Only one competing reviewer can complete the transition. A failed read leaves work retryable. A cancelled, moved or revoked match cannot complete unless subsequently eligible before expiry.
- Completing the preview clears the pending place IDs. Retain the owner/report key through its deadline to prevent replay. Call `purgeWarningPreviews` after each sweep, including sweeps with no new alerts. No scheduled process is enabled. Account deletion cascades to this table.
- Run `node --test supabase/tests/guardian_matcher.test.mjs` with the local test dependencies. Validate concurrency and restart behavior on staging before rollout. A completed preview is no evidence of delivery. Live dispatch still needs separate retry and acknowledgement tracking.

Run the tests listed in [the testing guide](../docs/testing.md). Sign off live access, two-installation behavior, outages, changing locations, queued messages after opt-out and real delivery on test devices separately. Do not use production alerts for exercises.

## X8G staging rehearsal

Run `npm ci --prefix supabase/tests` and `node --test supabase/tests/guardian_staging.test.mjs` for a disposable Miniflare D1 and PGlite rehearsal. The test seeds synthetic data and checks role and database mismatches before cleanup.

Hosted staging uses the isolated D1 archive `ridgeline-guardian-stage`. Its reports and supersedes tables, indexes and singleton marker already exist. The synthetic cancellation check left zero reports. No production bindings were changed. Do not recreate the marker or use the production archive.

For a new isolated staging PostgreSQL project, apply only the Guardian places and preview migrations followed by `supabase/staging/postgres.sql`. Read the existing staging UUID with `SELECT pair_id FROM preview_stage WHERE singleton=1` on staging D1. Insert that UUID as the single row `(true, pair_id)` in PostgreSQL's `guardian_private.preview_stage`. This identifier detects wiring mistakes and provides no authentication. Use synthetic data only.

Use a dedicated PostgreSQL client permitted to assume `guardian_preview_stage`. Set that role on the pinned session before calling `createStagingSweep({postgres, archive, pairId})` from `supabase/staging/sweep.mjs`. Supply the isolated D1 binding and the expected UUID from staging configuration. Await each call to the returned function. Close the session after use. Review consumes pending previews and cleanup deletes expired entries. No hosted bindings or scheduler have been installed.

The hosted Supabase project `ridgeline-guardian-stage` (`keyhxfiaaismncmfcvku`) is separate from production. Its direct `db.<ref>.supabase.co` hostname did not resolve on this checkout; the shared session pooler `aws-0-us-west-2.pooler.supabase.com:5432` worked. Use `postgres.keyhxfiaaismncmfcvku` as the username and TLS verification with the public [Supabase CA certificate](https://supabase-downloads.s3-ap-southeast-1.amazonaws.com/prod/ssl/prod-ca-2021.crt). The project’s PostgreSQL and D1 pairing markers match.

To rerun the hosted rehearsal, install `npm ci --prefix supabase/tests`, set `PGPASSWORD` from your credential store and `PGSSLROOTCERT` to the downloaded public CA file, then run `node supabase/staging/hosted-rehearsal.mjs --confirm-staging`. It refuses an archive that already contains reports or a nonempty preview queue. It creates one synthetic user and place, runs two separate PostgreSQL sessions against staging D1, and removes its own synthetic data in `finally`. It prints aggregate counts only and sends no notifications. Keep the password out of command history and source control.

The sweep returns counts only. A per-item exception increments `failed`. Missing boundaries increment `incomplete` during scanning. A failed page read or cleanup rejects the sweep. Retry within the 15-minute eligibility window. The next sweep starts from the beginning and rechecks pending rows. Reviewed counts indicate local matches only and give no evidence of device receipt.

Run `node --test supabase/tests/guardian_matcher.test.mjs` for the local rehearsal with synthetic feeds and databases.

For the optional live boundary check, run `node supabase/staging/check-boundary.mjs`. The only remote request is for the NWS ORC001 boundary. A synthetic warning exercises both geometry paths. This does not test an actual issued warning or send notifications.

The local staging test interrupts a sweep after enqueue and restarts two overlapping sweeps. Repeat with two separate PostgreSQL sessions on hosted staging because PGlite serializes database calls. Expect one new insert, two completed reviews including the pending match, no retained place IDs on reviewed rows and no new work on replay.

## X8G provider acknowledgement and retry rehearsal

The [private delivery ledger](../supabase/staging/delivery.sql) is staging-only. Apply it to `ridgeline-guardian-stage` only, then use `--delivery` with the hosted rehearsal above. The flag invokes a synthetic in-process provider, not Firebase, and prints acceptance counts only. No device tokens, credentials or locations are sent to that provider.

The [delivery logic](../supabase/guardian-delivery.mjs) is opt-in: without an explicit provider and archive/subscription recheck, it never sends. Completing a preview and creating its delivery row happen in one PostgreSQL statement. The row keeps the matched place IDs privately until terminal completion; they are cleared on acceptance, failure, cancellation or expiry. Before sending, the worker repeats the archive, cancellation, eligibility and matched-place checks. A superseded report or lost subscription prevents dispatch; a failed recheck releases the lease for retry without consuming a provider attempt.

The ledger stores state, attempts, retry time, short lease, last HTTP status and optional provider message ID. A stable hashed key identifies retries for the same owner/report without sending the owner ID. The limit is three provider attempts; 429, 408 and 5xx retry, permanent 4xx fail, and a network failure or malformed 2xx response is ambiguous and retries with the same key. An expired lease can be recovered by another worker. Provider acceptance is not handset receipt. Accepted, failed and expired rows may be kept for 24 hours after the warning deadline; the sweep then purges them. No live sender, credentials, scheduler or acknowledgement endpoint is installed.

The [FCM adapter](../supabase/guardian-fcm.mjs) accepts an explicit recipient lookup and token callback; it never falls back to a topic. It defaults to `validate_only:true`, sends no notification text, and includes the report ID, deadline and private per-delivery receipt secret. The authenticated staging RPC `public.guardian_delivery_acknowledge(report, receipt_key)` only acknowledges an accepted, unexpired row for the signed-in owner and an exact secret; repeated calls preserve the first time. A client self-report is not independent proof of device delivery. The hosted rehearsal can verify this RPC using a synthetic owner and a fake provider; `--delivery` still sends nothing to Firebase.

The [private token Worker](../tools/guardian-fcm-auth/README.md) is separate from the public site and from the existing Strava auth Worker. It mints short-lived Google tokens from `GUARDIAN_FCM_SERVICE_ACCOUNT` without a public route. The site binding is `GUARDIAN_FCM_AUTH`; `GUARDIAN_FCM_PROJECT` is `ridgeline-guardian-staging`. The private Worker rejects a credential from another project. Live sends remain disabled.

## Regional source backlog

[Washington EOC](https://www.arcgis.com/home/item.html?id=cee84395f08a4d32b2ae128e8f149cd3) describes county update delays and indemnity terms. TLS verification also failed during the endpoint check. Resolve both issues before integration. [Arizona](https://www.arcgis.com/home/item.html?id=282118c1fe054a749fa91dcb2079bed9) and [Davis County, Utah](https://www.arcgis.com/home/item.html?id=991e428ae5f944518c14c2064ba5e0ec) need confirmed live order status. Static zone boundaries alone cannot trigger warnings. Nevada still needs a qualified feed; see the sixth expansion for Montana, Idaho and Utah. Coverage elsewhere is by county or city. Oregon and NWS retain separate identifiers and can overlap.
