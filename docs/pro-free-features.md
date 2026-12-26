# Ridgeline GPS: Outdoors — features, Free or Pro

Every feature of the app, built and planned, with what's Free and what's Pro. Proposals Dec 8, 2026; the owner's decisions Dec 8, 9, 12 and 18, 2026. The owner's own tier list, written as members will read it, is [`Free-Pro-Settings.md`](Free-Pro-Settings.md); this page has the detail and the reasons. The website's Pro section (`website/public/index.html`) and Play Billing (Session 27) follow both.

## Rules

- **Offline is never behind a paywall** (product principle). Every map you can see, you can download and use in flight mode, on Free.
- **Trip plans and overdue alerts are Free** (Dec 5). Safety stays free.
- **The live track is Pro** (Dec 5), checked on the server.
- **One membership covers every Ridgeline GPS app** (Outdoors, Offroad, MTB), tied to the account. **Guardian Pro is the exception** (owner, Dec 15): it's sold only with the Guardian app, not as part of any other app's Pro.
- Licensing treats the whole app as commercial, Free tier included, so Free costs us nothing extra in licences.
- **Paid-server and paid-per-use features are Pro** (owner, Dec 18): website BRouter snapping and AI route generation are examples. Website use requires sign-in to a Pro account; Free sees **“Upgrade to Pro to use this feature”** and paid background work never runs for Free. Enforce entitlement and quotas on the server. This does not gate ordinary hosting, offline maps/on-phone routing, or existing Free safety features. Guardian-only paid features use Guardian Pro.

## How the proposals were made

1. **Costs us money every time it's used** (our servers, storage, paid APIs) → Pro. That's what Pro pays for.
2. **Safety, or the community depends on everyone taking part** (hazards, water reports, first aid) → Free.
3. **The core hiking app** (maps, trails, planning, navigating, recording) → Free. A free app that's good is what gets people to Pro.
4. **A premium extra** → Pro, but only a few, so Free never feels crippled.

Status: ✅ built · 🔶 built, not checked on a phone · ⏳ planned. A built feature decided as Pro needs a Pro check in the app (Session 27, with Play Billing).

## Maps

| Feature | Session | Status | Decision | Why |
| --- | --- | --- | --- | --- |
| USGS topo base map, location, compass, scale bar | 5 | ✅ | Free | Core |
| Aerial imagery, hillshade, public lands, trails overlay, layer picker | 6 | ✅ | Free | Core; public-domain data |
| Ridgeline Outdoors map (our own US vector map), light, dark and sunlight styles | 9A–9B | ✅ | Free | Core |
| Contours and hillshade in the user's units | 9B | ✅ | Free | Made on the phone |
| Offline downloads: area, trail corridor, route corridor, with pause and update | 8 | ✅ | Free | Product principle |
| Historic USGS topo maps with the compare divider | 9C | ✅ | Free | Public domain; a showpiece that sells the app |
| 3D terrain view and slope-angle overlay | 7 | ✅ | Free | Core for judging terrain |
| Route and trail flyover in 3D | 7, 12A | ✅ | Free | A "wow" extra that shows off the app |
| Winter map (ski runs, Nordic, snowshoe, avalanche terrain) | 21C | ✅ | Free | Safety around avalanche terrain |
| Your own MBTiles maps as layers | 14B | ✅ | Free | Power users; no cost to us |
| Grid lines (UTM, USNG) | 20B | ✅ | Free | Search and rescue use |
| Cell coverage: carrier claims, carrier picker, offline downloads and route gaps | M6 | 🔶 | Free | Public-domain FCC data; safety should not depend on a subscription |
| Wikipedia summaries on places, trails and long-distance routes, offline | D06 | 🔶 | Free | Free, openly licensed text that makes a page feel complete; it costs us nothing |
| Public access easements overlay (Forest Service and BLM MAPLand) | D05 | 🔶 | Free | Public domain; "can I get to that trailhead?" is a basic question |
| Licensed maps (e.g. Purple Lizard) | later | ⏳ | **Pro** | We pay per user |

## Trails and places

| Feature | Session | Status | Decision | Why |
| --- | --- | --- | --- | --- |
| Trail search and filters (length, time, climb, difficulty, dogs, permits…) | 11 | ✅ | Free | Core |
| Trail pages: stats, elevation profile, facts, Along this trail | 12A, 13 | ✅ | Free | Core |
| Wildlife seen near a trail, by month | 10B | ✅ | Free | Small extra, no cost |
| Wishlist and Done lists, Trails tab | 12A, 23D | ✅ | Free | Core |
| Long-distance routes (AT, PCT, CDT, JMT, Long Trail): stages, resupply towns, alternates | 12B, 17C | ✅ | Free | Draws thru-hikers in; free competitors have them |
| Hiker places: water, camps, shelters, trailheads, peaks, towns, crossings with gauges | 13, 17D | ✅ | Free | Core and safety |
| Water intelligence: mapped gaps, ascent, stage summaries and separate gauge/report evidence | E01 | 🔶 | **Pro** | Additional planning; basic water information and community reports stay Free |
| Expedition mode: multi-day checks before leaving, the trail panel, restart recovery and the trip journal | E02 | 🔶 | **Pro** | Additional planning. Days, GPX, following, the readiness check and trip plans stay Free, and an expedition's journal stays open after Pro lapses |
| Personal trail passport: unique trail distance with uncertainty, visits and repeats, states, parks, summits, scenic trails and journeys, annual summary and exploration map export | E03 | 🔶 | **Pro** | Additional history. Your map, lifetime totals, trail completion and the Done list (23G) stay Free, and a passport stays open to read and export after Pro lapses |
| "Haven't been": nearby trails you haven't hiked | 23G | 🔶 | Free | Owner, Dec 12: completion is already tracked on the phone; using that history to find the next trail is a reason to keep recording in the app |
| Suggest a trail name | 22C | ✅ | Free | Community improves our data |
| Permit links (Recreation.gov) | 23F | ✅ | Free | A link |
| State park links: agency, booking, fees | SP1 | ✅ | Free | Links, shipped in the app; no server |
| National park visitor centers and campgrounds: hours, closures, sites, water | SP2 | ✅ | Free | Public-domain NPS data on the phone; a small monthly file |
| Resupply shops and post offices: opening hours, collected dates, showers and laundry | SP3 | 🔶 | Free | CC0 All the Places data in the offline trail files |

## Planning

| Feature | Session | Status | Decision | Why |
| --- | --- | --- | --- | --- |
| Route planner: waypoints, snap to trail, undo, reverse | 15 | ✅ | Free | Core |
| Routing offline on the phone | 15 | ✅ | Free | Product principle |
| Draw a route with a finger | 15B | ✅ | Free | Owner, Dec 12: another way to use the core route editor, especially on a touch screen |
| Elevation profile, pace, moving time | 16A | ✅ | Free | Core |
| AI route generation from natural-language search, Android and website | X9 | ⏳ | **Pro: 5 successful route generations per account per UTC day; Free: 0** | Owner, Dec 18. Firebase AI Logic / Gemini; the website requires Pro sign-in and the quota is shared across Android and web |
| Difficult-section warnings (scrambles, fords, steep) | 16B | ✅ | Free | Safety |
| Multi-day stages that end at camps, per-day GPX | 17A | ✅ | Free | Backpackers expect it |
| Generate a Hike (loops of a chosen length) | 17B | ✅ | **Free: 3 a month; Pro unlimited** | Owner, Dec 12. A visit counts once, when its first loop is made; Try another and new lengths in that visit are free. Counted on the phone |
| Collections, with download and zip export | 23D | ✅ | Free | Organising your own things |
| Compare routes side by side | 23H | ✅ | **Free: 2; Pro: 3 or 4** | Owner, Dec 12. Free shows the first 2 of a bigger choice, with a Pro note |
| "Good today" on a trail page: the trail's own verdict and its reasons | 23H | ✅ | Free | Owner, Dec 12: someone opening a trail sees the main reasons to check conditions in one place |
| GNIS place names: springs, waterfalls, passes and summits OSM lacks, and alternate names in search | D02 | ✅ | Free | Part of the free trail files and offline search |
| Tides: the tide card on trail and route pages, tide-limited sections in Good Today and the warnings | D01 | ✅ | Free | Safety: whether a stretch of coast can be passed that day |
| "Good today" list: saved and nearby trails ranked for today | 23H | ✅ | **Free: the 3 best today; Pro: the whole list and Refresh** | Owner, Dec 12. Finding which trail looks best today is a planning benefit worth charging for; the top 3 show what it does |

## Navigating

| Feature | Session | Status | Decision | Why |
| --- | --- | --- | --- | --- |
| Start hike, follow a route or trail, off-route alerts, Back to start | 20A | ✅ | Free | Safety |
| Readiness check ("Ready for no signal?") | 20B | ✅ | Free | Safety |
| Spoken junction cues and named waypoints | 20B, 23G | ✅🔶 | Free | Safety, screen-off navigation |
| Battery-saving screen, map-first hiking screen | 20B, 23C2 | ✅ | Free | Core |
| Go to a point, typed coordinates in any format | 20A | ✅ | Free | Safety |
| Retrace today's track back | 23H | ⏳ | Free | Safety (getting back) |
| Horizons: name the peaks you can see in the camera | 24B | ✅ | **Pro** | A pure extra |

## Recording and your hikes

| Feature | Session | Status | Decision | Why |
| --- | --- | --- | --- | --- |
| GPS recorder, auto-pause, barometer climb, widget and tile | 18A–18B | ✅ | Free | Core |
| Field markers, coordinates, compass | 18B | ✅ | Free | Core |
| Photos on the track, timeline, trip report image | 23G | 🔶 | Free | On the phone, no cost to us |
| Your map (heatmap, totals), trail completion, long-route progress | 23G | 🔶 | Free | On the phone; builds the habit that leads to Pro |
| Import and export (GPX, KML, GeoJSON, FIT, TCX, CSV) | 14A, 19A | ✅ | Free | Never lock people's data in |
| Health Connect, heart-rate straps, Physical panel | 19A–19B | ✅ | Free | No cost to us |
| Strava | 19B | ✅ (not live) | Free | Expected; no cost per use |
| Wear OS watch app, with the Outdoors map from the phone, a tile and a watch face complication | 24, 24C, 24F | ✅ | Free | Costs us nothing to run; navigating from the wrist is a safety feature |

## Conditions and safety

| Feature | Session | Status | Decision | Why |
| --- | --- | --- | --- | --- |
| Weather, NWS alerts, sunrise and sunset, UV | 21A | ✅ | Free | Safety; free government data |
| Wildfires, avalanche danger, snow, river flow | 21B | ✅ | Free | Safety |
| Snow and radar map layers | 21B | ✅ | Free | Free government data |
| Air quality and fire hotspots | 21D | ✅ | Free | Safety |
| Conditions summary card, NPS park alerts | 23F | ✅ | Free | Safety |
| Hazard reports and water reports (see and send) | 23, 23F | ✅ | Free | Only works if everyone takes part |
| Hazard notices for Wishlist trails and ahead | 23F | ✅ | Free | Safety |
| First aid: 911, nearest help, offline guides | 23B | ✅ | Free | Safety (guides need a medical review) |
| Wilderness survival guide: offline general preparedness, bookmarks and First Aid links | TS02 | 🔶 | Free | Safety; medical and procedural upstream material is held for qualified review |
| Sensor diagnostics: capability, freshness, accuracy, level reference and compass checks | TS03 | 🔶 | Free | On-device diagnostics; no subscription or paid service |
| Barometric weather outlook: local pressure graph, freshness and cautious trend | TS04 | 🔶 | Free | Extends the existing Free recording weather panel; not an official forecast |
| Trip plans with overdue alerts by email | 22 | ✅ | Free | Safety |
| Live track for your contact | 22 | ✅ | **Pro** | Our server and data every minute |

## Guardian (owner, Dec 15, 2026)

**Guardian Lite** is free in Outdoors, Offroad and MTB, and in the free Ridgeline GPS: Guardian app (Session D03 builds it). **Guardian Pro** is sold only with the Guardian app. When the Guardian app is on the phone, Lite in the other apps is turned off, so the same alert never comes twice; next to Lite's on/off setting, an "Upgrade to Guardian Pro" link shows once the Guardian app exists.

The rule, as for tides: **an official warning for danger where you are now is safety, so it's free**. Pro adds reach (other places, a bigger area), speed and context, never the warning itself.

| Feature | Session | Status | Decision | Why |
| --- | --- | --- | --- | --- |
| Alerts for where you are now, one area around you (10 or 25 miles) | D03 | ✅ | Free (Lite) | Safety |
| NWS Red Flag and Flash Flood Warnings, Fire Weather Watches, new or growing fire perimeters, FIRMS hotspots, unhealthy air, river gauges above flood stage | D03 | ✅ | Free (Lite) | Safety. Fire Weather Watches (the early warning before Red Flag days) and growing perimeters (a fire moving toward you) stay free on purpose |
| A check about once an hour; one notification per report, saying it isn't an official evacuation warning | D03 | ✅ | Free (Lite) | Safety |
| Current WFIGS wildfire points, NWS civil alerts and Cal OES evacuation zones within the watch area | X7 | ✅ | Free (Lite) | Includes issuer and expiry when supplied. Coverage varies by agency. |
| The Guardian screen: local restrictions, national and regional preparedness, and what is active near you | D03, X6, X7 | ✅ | Free (Lite) | Safety |
| Saved places (home, cabin, a parent's house), watched whether you're there or not | Guardian app | ⏳ | Guardian Pro | The main reason to buy the stand-alone app |
| A larger or custom area, up to about 100 miles, set per alert type (fire 50 mi, flood 10 mi) | Guardian app | ⏳ | Guardian Pro | Reach beyond where you are |
| NGFS "possible fire" (GOES satellites, within minutes) and checks every 15 minutes | Guardian app | ⏳ | Guardian Pro | Faster, but more battery and more false alarms: for people who opt in |
| Fire context: how far, which direction, getting closer or not, wind toward or away from you | Guardian app | ⏳ | Guardian Pro | Turns an alert into a decision |
| More alert kinds: heat, winter storm and high wind warnings, smoke forecast, avalanche center danger | Guardian app | ⏳ | Guardian Pro | Beyond fire, flood and air. Earthquakes that matter moved to Lite (X8, Dec 16) |
| Quiet hours that still let the most serious warnings through; a sound per alert type | Guardian app | ⏳ | Guardian Pro | Comfort |
| Alert history, and sharing an alert with family | Guardian app | ⏳ | Guardian Pro | Follow-up |
| Home screen widget and watch complication | Guardian app | ⏳ | Guardian Pro | Convenience |
| New fires as points when reported, before a perimeter is mapped (NIFC WFIGS incidents) | X7 | ⏳ | Free (Lite) | Safety: most small fires never get a perimeter |
| Evacuation and shelter-in-place orders from IPAWS (the system behind Wireless Emergency Alerts), word for word with the issuing agency | X7 | ⏳ | Free (Lite) | Safety. Needs FEMA's free feed agreement (`docs/permissions.md`) |
| State and county evacuation feeds where official and open (CAL FIRE first); a feed that's down shown as missed, never "no evacuations" | X7 | ⏳ | Free (Lite) | Safety |
| The fire restriction where you are (X6) and the national Preparedness Level on the Guardian screen | X7 | ⏳ | Free (Lite) | Context, no notification |
| Fire weather at the fire: NWS forecast wind, gusts and humidity there, and Red Flag timing (part of fire context) | Guardian app | ⏳ | Guardian Pro | Proposal (Dec 15) |
| Fire details: containment, cause, crews and InciWeb's own updates (closures, evacuations quoted word for word, with the link) | Guardian app | ⏳ | Guardian Pro | Proposal (Dec 15) |
| Fire history near saved places (NIFC perimeter history, MTBS from M2) | Guardian app | ⏳ | Guardian Pro | Proposal (Dec 15) |
| Air quality from nearby monitors (AirNow readings, OpenAQ as a fallback through our server, which keeps its key) | Guardian app | ⏳ | Guardian Pro | Proposal (Dec 15). Lite keeps AirNow's "Unhealthy or worse" alert |
| Faster fire detection: FIRMS every 15 minutes (with NGFS above), and WildCAD dispatch logs if their terms allow | Guardian app | ⏳ | Guardian Pro | Proposal (Dec 15); WildCAD's terms to check |
| A curated directory of official agency feeds (RSS) and county evacuation map layers, each with its owner, and links to the agencies' own pages | Guardian app | ⏳ | Guardian Pro | Proposal (Dec 15); our upkeep. Facebook pages as links only |
| Earthquakes that matter where you are (USGS: PAGER yellow or worse, or a magnitude that scales with distance), one notification each; a tsunami flag says to check tsunami.gov | X8 | ⏳ | Free (Lite) | Safety (owner, Dec 16) |
| NWS Tsunami Warnings and Advisories, also shown above the tide times on coastal sections (D01) | X8 | ⏳ | Free (Lite) | Safety (owner, Dec 16) |
| "Recent earthquakes" map layer (past week, M2.5+) in Outdoors, Offroad and MTB | X8 | ⏳ | Free (proposal) | Public-domain context, like the other live layers |
| Federal disaster declarations (OpenFEMA) on trail, route and campground pages | X8 | ⏳ | Free (proposal) | Trip-planning context: closures and damaged roads are likely |
| SOS text to your emergency contacts with your position (an ordinary SMS, no data needed) | X8 | ⏳ | Free (Lite) | Safety (owner, Dec 16). In First aid and Live Locator |
| Nearest NOAA Weather Radio transmitter and frequency, offline | X8 | ⏳ | Free (proposal) | Safety for people carrying a weather radio |
| Earthquake context: shaking expected at saved places, aftershock forecasts, quake history | Guardian app | ⏳ | Guardian Pro | Proposal (Dec 16) |
| Disaster declarations for saved places, as notifications | Guardian app | ⏳ | Guardian Pro | Proposal (Dec 16) |
| Push within minutes: our server matches each new alert against saved places (Supabase PostGIS, or Tile38 if needed), opt-in because saved places go to the server | Guardian app | ⏳ | Guardian Pro | Proposal (Dec 16). Lite keeps checking on the phone, its privacy promise |
| Loud alarms that get through Do Not Disturb for the most serious warnings (evacuation, tsunami, extreme fire), following redalert-android's approach (Apache 2.0) | Guardian app | ⏳ | Guardian Pro | Proposal (Dec 16) |
| A property risk score (0 to 100) for saved places, built only from federal hazard models (wildfire hazard, flood zones, past perimeters), with how it's worked out published | Guardian app | ⏳ | Guardian Pro, later | Proposal (Dec 16), from the owner's candidates list; the method must be public before it ships |
| CAL FIRE's year-to-date season totals, labelled as CAL FIRE's tracked major incidents (never "all wildfires") | Guardian app | ⏳ | Guardian Pro | Proposal (Dec 16), from the owner's candidates list |
| County web pages read by AI: only a word-for-word quote from an allowlisted official page, with an expiry, and orders being lifted checked by a person | Guardian app | ⏳ | Guardian Pro, later | Proposal (Dec 15); the most care of any feed |

**Not used for Guardian (Dec 15):** Google News (its terms don't allow it), Genasys Protect zones (needs Genasys's agreement; ask before planning).

**Not used (owner, Dec 16):** Dataminr (enterprise, its terms won't allow it), GDELT and NewsCatcher (news, not official), Copernicus EMS and HDX (outside the US), DHS NTAS (national, not tied to a place), EPA FRS (not alerts), life360-python (against Life360's terms), and the location-sharing and alert demo apps (no licence, or GPL; Live Locator and X4 cover them). The reasons are in the build sheet under Session X8.

**Design model:** FOSS Warn's warning screens (ideas only; it's GPL).

## Moved into v1 (owner, Dec 15): proposals to decide

| Feature | Session | Status | Decision | Why |
| --- | --- | --- | --- | --- |
| Forest roads and trails overlay (FSTopo's numbered roads and trails, from the Forest Service's own data), online and offline | X1 | 🔶 | Free (proposal) | Public domain, like the easements overlay; the numbers on the signs |
| GeoPDF map import (US Topo, FSTopo, forest and park map PDFs drawn into a map layer on the phone) | X2 | 🔶 | Free (proposal) | Imports are free (GPX, MBTiles); nothing runs on our servers |
| Bluetooth environmental sensors (moved to later, Dec 16) | X3 | ⏸ | To decide (proposal: Free, like heart-rate straps) | The owner's call; not in v1 now |
| Group hiking: everyone's position on the map | X4 | 🔶 | Joining free, starting a group hike Pro (owner, Dec 16) | Our server and data every minute, like the Pro live track; anyone invited can join without paying |
| Web planner at ridgelinegps.com | X5 | ⏸ | **Manual planning, elevation and moving time Free; BRouter snapping Pro** (owner, Dec 18) | The dedicated routing server is a running cost; Android offline snapping stays Free. Website snapping requires Pro sign-in and has its own 5 snaps per UTC day, separate from AI |
| Fire restrictions and campfire bans | X6 | ⏳ | Free (proposal) | Safety and the law |

## Account, backup and the web

| Feature | Session | Status | Decision | Why |
| --- | --- | --- | --- | --- |
| Account, profile, picture | 22B | ✅ | Free | Needed for trip plans and reports |
| Backup to a file or your own cloud drive | 23E | ✅ | Free | Goes to the user's own storage, no cost to us |
| Sync of routes, hikes, places and lists with the account | 23E | ✅ | **Free: up to 100 hikes and 100 routes; Pro unlimited** | Our server. Places, saved trails and collections are small and unlimited on both |
| Photo backup and sync | W3 | ✅ | **Pro** | Real storage cost |
| Your account at ridgelinegps.com/account | W4 | ✅ | **Free: name, picture, lifetime totals and the Done list; Pro: everything** (hikes with maps, timelines and photos, routes, lists, Your map) | Our servers; reads synced data |
| Trip report pages with photos, shared by link | W2 | ✅ | **Pro** | Storage and hosting |
| Trip report link without photos (nothing stored) | W2 | ✅ | Free | Costs nothing, spreads the word |
| Share links for trails and routes | 23F | ✅ | Free | Free marketing |
| Public profile (opt-in, chosen stats) and the community board (ideas, bugs, questions) | W5A | ✅ | Free | Feedback from everyone |
| Messages between members (18 and over, off until turned on) | W5B | ✅ | Free for now | Meeting up and sharing ideas |

## Collections of journeys

| Feature | Session | Status | Decision | Why |
| --- | --- | --- | --- | --- |
| Historical Hikes and Treks: the 9 v1 journeys | 23C | ✅ | Free | Showpiece; brings people in |
| Historical Hikes: the full collection (Version 2, H01–H15) | H01–H15 | ✅ H01–H15 built (75 journeys; H14's memorials on hold) | **Pro** | Pro journeys show their summary on Free; older apps get only the free ones |

## Planned Pro ideas (owner's list, Dec 12)

Not built and not yet defined; each gets its own decision when it's planned. They aren't advertised until they exist.

- More advanced generated loops, and more advanced route comparison
- Extra planning detail or recommendations; advanced offline trip or itinerary planning
- Long-term history and completion analysis (lifetime totals and trail completion stay Free)
- More private web storage
- Licensed topo maps and future premium route collections (the app is US only, owner, Dec 15)

## Pro, in one list

Live track · unlimited sync (Free syncs up to 100 hikes and 100 routes) · photo backup and sync (10 GB) · the full web account · trip report pages with photos · unlimited Generate a Hike (Free: 3 a month) · Compare 3 or 4 (Free: 2) · the whole Good today list and Refresh (Free: the 3 best) · Horizons · the full Historical Hikes collection · licensed maps.

All of these are checked in the app (Generate a Hike, Compare, the Good today list and Horizons) or on the server (the live track, sync, photos and the web account). Play Billing (Session 27) only has to set Pro on the account. "Haven't been", finger drawing and the trail page's Good today are Free (owner, Dec 12). The sync cap is enforced on the server and shown in the app.

## Pro and Pro Plus (owner, Dec 9, 2026)

There's no Pro Plus at this time (owner, Dec 12): only Outdoors exists, so only Pro is sold.


- **Pro** unlocks Pro in one app (Outdoors, Offroad or MTB), on Android, iPhone and the web.
- **Pro Plus** is one membership for all three apps. It arrives with the second app (Offroad or MTB); until then only Outdoors exists, so only Pro is sold.
- Either is bought in any of the apps and recorded on the account by the server, so the other apps and the website see it when signed in. Pro Plus needs an account; Pro bought without signing in stays on that phone's store account until they sign in.
- **Moving from Pro to Pro Plus:** inside the same app the store can switch plans and credit the unused time. If someone has Pro in one app and buys Pro Plus in another, the stores can't credit across apps, so the app should tell them to cancel the old Pro first (the server sees both).
- **Web-only features** (web profile, trip report pages, photo backup) count as Pro in any app: they're shared by the account.

## Outdoors prices (owner, Dec 18, 2026)

| Plan | Price | Notes |
| --- | --- | --- |
| Yearly | $29.99 | The main plan, with a 7-day free trial. Below AllTrails Plus ($35.99) and Gaia GPS Premium ($59.90). |
| Monthly | $5.99 | Twelve payments total $71.88. Annual saves $41.89, about 58%. |
| Lifetime | Not sold | Owner, Dec 12: unlisted, a private grant for selected testers (set on the account by hand, `entitlements.pro_until = 'infinity'`). |

The website doesn't show prices until launch (owner, Dec 12). These cover Ridgeline GPS: Outdoors. These are the Pro prices for one app. Pro Plus is priced when the second app launches (proposal to weigh then: about 1.75 times Pro, so $9.99 a month and $69.99 a year). Prices are compared against other hiking apps' late-2026 US prices; check the market again before release (Session 27).

## Settled Dec 10, 2026 (owner)

- **The basic web profile** shows name, picture, lifetime totals and the Done list, with no hikes or photos. Only the member sees their page, signed in. (Opt-in public profiles came with W5A: name, picture, bio and the totals they pick, never hikes.)
- **The Free sync limit** keeps the first 100 hikes and 100 routes saved. The rest stay on the server for a year after Pro ends without syncing, and come back with Pro; the phone keeps everything.
- **Photo backup** is 10 GB a member, lifetime members the same.

## Still to settle

- **Where Pro is bought:** proposed in the app only at launch (Play Billing, later Apple's), with the website linking to the Play listing. The server records Pro on the account, so it unlocks the web profile and the other Ridgeline GPS apps. Selling on the website (Stripe) can be added later as another way to set the same account flag.
