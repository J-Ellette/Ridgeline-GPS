# Ridgeline GPS: Outdoors — retest checklist

Every check made on each session's APK, from Session 1 to now, as a list to work through on a phone. It comes from the build sheet's "Done when", "Checked on the emulator" and "Checked on the owner's phone" notes. Each session adds its checks here when it's built.

## How to use it

- Install the latest debug APK (and, for the watch sections, the watch APK), then go top to bottom. Tick a box when it passes; when one fails, note what happened under it and carry on.
- **✈** means do it in flight mode (Wi-Fi and mobile data off). **⌚** needs the Galaxy Watch9. **👥** needs a second phone or a second account. **⭐** needs a Pro account (the owner's account has Pro). **🌐** is on the website.
- Most checks name the place they were first tested (Boulder, CO). They work anywhere: download Colorado in the Offline tab first, or use an equivalent trail near you.
- Before starting: sign in, and in the Offline tab download Colorado's trails and a map area around Boulder (Topo, Outdoors, Historic and Elevation, zoom 10–16).

---

## Phase 1: Foundation

### Session 1: Project setup

- [ ] The app installs and opens.

### Session 2: Architecture skeleton

- [ ] Every bottom tab opens: Explore, Plan, Record, Offline, Profile.

### Session 3: Design system

- [ ] Settings → Customize → Units: switching between imperial and metric changes distances and heights everywhere (Explore cards, trail pages, the Record tab).
- [ ] Theme: system, light and dark each apply at once and survive a restart; no white flash at launch in dark mode.
- [ ] High contrast ("sunlight mode") makes text and the map easier to read outdoors.
- [ ] The Record button is big and in reach of the thumb; Stop sits to the side.

### Session 4: CI, signing and release

- [ ] The release APK from the latest CI run installs over nothing (uninstall the debug app first, or use a second phone) and opens.
- [ ] The launcher icon looks right in the phone's icon shape.

## Phase 2: Maps and offline

### Session 5: Base map

- [ ] The map opens on the USGS topo, pans and zooms smoothly.
- [ ] Location: asked for when first needed, then the blue dot shows your position and heading.
- [ ] The compass button turns the map back to north; the scale bar changes with the zoom; Center on me works.
- [ ] Map credits (USGS, OpenStreetMap contributors) show.

### Session 6: Layers and layer switcher

- [ ] Map layers: every layer loads (Topo, Aerial, Public lands, Hillshade, Trails and the rest), with its preview in the picker.
- [ ] Switching layers keeps the map where it was.
- [ ] Public lands: zooming in past about zoom 8 hands over to the detailed federal layer with no missing tiles.
- [ ] The layer choice survives restarting the app.

### Session 7: 3D terrain and flyover

- [ ] 3D view: Mount Sanitas and Dakota Ridge (Boulder) show in 3D with tilt.
- [ ] The slope-angle layer shows in 2D and 3D.
- [ ] Flyover: a trail plays from start to end; 0.25× plays slowly (about 10% in 10 s on the Flagstaff Trail); Pause and the speeds work.
- [ ] Switching layers during 3D keeps the route on the map.
- [ ] A dot moves along the trail during the flyover (Session 14B).
- [ ] Pinching during a flyover zooms in without stopping it (Session 12B).

### Session 8: Offline downloads

- [ ] Download an area by drawing a rectangle: the size estimate shows before starting; choose layers and zooms.
- [ ] The download shows progress, and pause and resume work; "Wi-Fi only" waits for Wi-Fi.
- [ ] The Offline tab lists it with its size and date; Delete removes it; Update refreshes it.
- [ ] ✈ The downloaded area shows fully at every downloaded zoom.

### Session 9A: Ridgeline Outdoors map

- [ ] The Outdoors map loads (after clearing the app's cache it comes from maps.ridgelinegps.com) in 2D and 3D.
- [ ] ✈ A downloaded area of the Outdoors map with elevation shows fully, in 2D and 3D.

### Session 9B: Cartography, contours and map versions

- [ ] Contours and their labels are in feet with imperial ("6000", "5807 ft") and in metres with metric ("1800", "1770 m").
- [ ] The dark style shows in dark mode; the sunlight style with high contrast.
- [ ] Hillshade shows on the Outdoors map, including ✈ in a downloaded area.
- [ ] Outside Colorado (e.g. Yellowstone, or near you) the Outdoors map has data.
- [ ] When a newer Outdoors map is published, the Offline tab says "A newer Outdoors map is available" for downloaded areas.

### Session 9C: Historic topo maps

- [ ] Map layers → Historic: over Boulder the 1902 sheet shows left of the divider and today's topo right of it, with the sheet's name and year; the divider drags.
- [ ] ✈ A downloaded area with Historic shows the same after a restart.
- [ ] A few places in the east (e.g. the Smokies, the Adirondacks) show historic sheets.

## Phase 3: Trails, POIs and files

### Session 10A: Trail files

- [ ] Offline tab → Trails lists the states with their sizes; downloading Colorado reaches "Ready offline" and draws trails around Boulder.
- [ ] Deleting a state removes its trails from the map; downloading again works.
- [ ] Spot-check a few trails' lengths against a park or forest map.

### Session 10B: Wildlife and route relations

- [ ] Hiking routes (e.g. the Colorado Trail) are highlighted on the Outdoors map and named while zoomed out.
- [ ] Outdoors map tiles show around Tulsa with no blank squares.

### Session 11: Explore and search

- [ ] The trail list above the map ("32 trails here") matches the map view; tapping a line selects its trail.
- [ ] Filters: loops under 6 mi with under 1,500 ft of gain, then searching "canyon" near Boulder lists Canyon Loop (3.2 mi, 479 ft) and nothing that breaks the filters.
- [ ] Search finds trails, places (Estes Park) and long-distance routes; recent searches are kept.
- [ ] ✈ Search still works for downloaded states.

### Session 12A: Trail pages

- [ ] Royal Arch: search → card → page with map, stats and elevation profile; scrubbing the profile moves the marker on the map.
- [ ] Save to Wishlist and Done; still saved after reinstalling (with backup or sync on).
- [ ] Wildlife: August shows species and July none (Royal Arch); month and group filters work.
- [ ] Fly over plays the trail in 3D.
- [ ] Download makes a corridor that shows as ready offline, and the page then says "Downloaded".
- [ ] ✈ The profile still loads from the download.
- [ ] Directions opens Google Maps (or the browser) to the trailhead.

### Session 12B: Long-distance routes

- [ ] Offline tab: download "Long-distance routes".
- [ ] Search "pacific" → the PCT: 2,619.5 mi, 29 stages; a stage frames on the map with its profile.
- [ ] Reverse → Southbound: Washington Section L first, climbs swapped.
- [ ] Split a stage into two, then join them back.
- [ ] The CDT's Colorado stage flies over in 3D.

### Session 13: Hiker POIs

- [ ] The place chips (Water, Camping, Shelters, Crossings…) filter the symbols; clusters split as you zoom.
- [ ] Bluebell Shelter's sheet shows its elevation (6,089 ft).
- [ ] A crossing shows the nearest USGS gauge with its reading and age (e.g. near Lumpy Ridge: the Big Thompson below Moraine Park).
- [ ] ✈ In a downloaded trail corridor, water and shelters still show on the map and under "Along this trail".

### Session 14A: Import and export

- [ ] Import a GPX from the file picker (even one the picker calls "BIN"): it previews, then saves as a route with the right length and climb.
- [ ] A KML from CalTopo (or Google Earth) gives a route and its places.
- [ ] Importing the same file again warns that it's already there.
- [ ] Export a route as GPX, KML/KMZ and GeoJSON; sharing the GPX back into the app gives the same name and length, flagged as a duplicate.
- [ ] "Open with" Ridgeline GPS from a file manager imports the file.
- [ ] Settings → Help → "Switching from another app" guide opens.
- [ ] ✈ Searching "bluebell shelter" finds the POI and opens its sheet.

### Session 14B: Connected apps, MBTiles and trail clean-up

- [ ] Map layers → Your maps → Add a map file (MBTiles): it shows as an overlay, ✈ works offline, has its credit; removing it deletes it.
- [ ] Settings → Account → Connected apps: every app is off until switched on.
- [ ] Precipice Trail (Maine) and Angels Landing (Utah) each appear once in search.
- [ ] No "Download a state's trails…" banner under the place chips on Explore.

## Phase 4: Route planner

### Session 15: Waypoints and snap-to-trail

- [ ] ✈ In a downloaded area with routing data: tap to add points; legs follow the paths.
- [ ] Drag a point: both legs re-route. Long-press deletes it; Undo and Redo work.
- [ ] Straight-line mode draws a purple leg off trail.
- [ ] Saving opens the route's page; Edit reopens it as drawn.
- [ ] Where routing data is missing, the app says so plainly (and, with signal, downloads it: "Downloading routing data for this area…").
- [ ] Browsing to a new state fetches its trails ("Getting Kansas trails…"), and it then appears in the Offline tab.

### Session 15B: Draw a route with a finger

- [ ] The pencil turns on draw mode; a line drawn along a road and trail becomes a routed route (orange).
- [ ] A line drawn across open ground stays as drawn (purple).
- [ ] Undo removes a whole sketch; Redo brings it back.

### Session 16A: Elevation profile and stats

- [ ] A route's stats (distance, climb, descent, high and low points, time) match the editor's, and Royal Arch is within about 5% of published figures.
- [ ] Steepness colours on the map and the chart; scrubbing moves the marker.
- [ ] Rename, Duplicate ("… (copy)") and Reverse (climb and descent swap) work.
- [ ] Changing the pace changes the time estimate.

### Session 16B: Difficult-section warnings

- [ ] A route over Bear Peak to South Boulder Peak lists "Very steep" and "Demanding path, may need hands (SAC T3)" with their distances, and marks them on the map.
- [ ] After saving, the route page lists the same sections.
- [ ] A route along the Boulder Creek Path lists "None found on the map data."

### Session 17A: Multi-day stages and GPX

- [ ] "2 days" on Royal Arch ends Day 1 at Bluebell Shelter; each day's stats add up to the whole.
- [ ] Tapping a day shows it alone on the map and in the stats.
- [ ] End a day at a chosen spot; the days are kept through an edit.
- [ ] Export GPX/KML with a track per day and night stops as waypoints; it re-imports as the same route and days.
- [ ] Share a single day.

### Session 17B: Generate a Hike

- [ ] From the Plan tab, a long-press on the map, a POI's sheet and a trail page: Generate a hike makes a loop that closes at its start.
- [ ] The slider (1–25 mi) rebuilds the loop when let go, within about 10% of the length chosen; Try another gives a different loop.
- [ ] From a street near a trail, a long enough loop goes to the trail and along it.
- [ ] Hiking and walking modes; POIs along the loop listed by distance.
- [ ] Save, share and download it from the route page it opens; it opens in the editor.
- [ ] ✈ Works in a downloaded area with routing data.

### Session 17C: Long-distance extras

- [ ] The PCT's page lists its resupply towns with services (e.g. Cascade Locks: lodging, post office, grocery, bus stop with distances).
- [ ] The CDT's page lists its 11 alternates; picking one zooms the map to it.
- [ ] Trail miles stay hidden (see `docs/permissions.md`).

### Session 17D: Everyday places

- [ ] Explore shows an "Around town" chip and no "Towns" chip.
- [ ] A generated loop through a town lists bus stops, cafés and restaurants along it.
- [ ] A mountain trail page shows no lodging or post offices.

## Phase 5: Tracking, health and safety

### Session 18A: GPS recorder

- [ ] First launch: the welcome screen; location and notifications are asked for only when needed, each with its reason.
- [ ] The battery-optimisation prompt comes once, before the first recording.
- [ ] Record: distance, time, pace, heading, grade and climb look right on a walk.
- [ ] The recording notification shows with Pause, Resume and Stop, and points keep coming with the screen off.
- [ ] Battery saver mode records a fix every 10 seconds.
- [ ] Force-stop the app mid-recording, then open it: it offers to resume; resuming carries on with a break in the track. Same after restarting the phone.
- [ ] Poor GPS shows on the map and the dashboard.
- [ ] **On a real hike:** 3 hours with the screen off records a clean track and uses under about 15% battery.

### Session 18B: Field tools

- [ ] Drop a marker while recording (Water dry, Car parked, Check on return, or your own text): it shows on the live map, the hike's page and in the GPX.
- [ ] Settings: four coordinate formats with examples; the Record tab uses the chosen one; tap to copy.
- [ ] Compass: Boulder's declination about 7.6° E; true and magnetic north selectable; **on the phone**, it points the right way.
- [ ] Home-screen widget: start, pause and stop; starting after a Stop opens the Record tab.
- [ ] Quick-settings tile: pauses and resumes.

### Session 19A: Health Connect and activity files

- [ ] Connected apps → Health Connect: explanation, then Health Connect's permissions, then connected.
- [ ] A finished hike shows in Health Connect as hiking, with its route, distance, elevation and calories.
- [ ] A hike shows in Samsung Health.
- [ ] Export a hike as FIT and TCX; the FIT opens in another app.

### Session 19B: Heart-rate straps, Physical panel and Strava

- [ ] Pair a Bluetooth chest strap from Connected apps; live heart rate and zones while recording; average and max on the hike's page.
- [ ] The Physical panel: heart rate, zones, calories, steps and cadence, moving vs resting time.
- [ ] Strava: connect (Strava's own login page), a finished hike uploads once and shows "View on Strava"; Sync now adds nothing; disconnecting works; "Send to Strava" again doesn't make a second copy.

### Session 20A: Follow a route and off-route alerts

- [ ] ✈ Start hike on a trail or route page starts recording and following; Done, Left, To finish, ETA and Next show.
- [ ] Start hike away from the start offers directions to it.
- [ ] ✈ Walk about 100 m off the line: the alert comes after the set time (sound and vibration), with an arrow and dashed line back; walking back says "Back on route".
- [ ] Back to start guides you along your own track.
- [ ] Go to a point: to a marker, a POI, or typed coordinates (e.g. N40 0.21 W105 16.74).
- [ ] Share your last known position.
- [ ] Following survives the app being killed and resumed.
- [ ] **In a pocket:** the alerts are heard and felt with the screen off; the arrow points the right way.

### Session 20B: Readiness check, cues and grids

- [ ] A trail page with nothing downloaded shows the gaps (maps, elevation, routing) and the line in amber; one tap downloads them, then "Everything here works with no signal."
- [ ] ✈ Following a trail, the profile ahead counts down the climb.
- [ ] ✈ The next junction's cue ("Fork in 92 ft, bear right") shows and is spoken before you reach it.
- [ ] Difficult sections ahead are announced before you reach them.
- [ ] The screen turns off on straight stretches and wakes before a cue (when switched on).
- [ ] UTM/MGRS grid lines on the map; typing "13TDE7691529457" in search goes to Boulder.

### Session 21A: Weather, alerts and freshness

- [ ] A trail page shows the NWS forecast, any active alerts, sunrise and sunset (in the trail's time zone) and UV.
- [ ] ✈ Refresh says "No signal: showing what was saved", with the forecast's age; old alerts say "Alerts unavailable: last checked … ago", never "no alerts".
- [ ] The Record tab's Environment panel shows the weather where you are, the sun and UV, and the pressure trend.
- [ ] **On a real afternoon:** the barometer trend builds and warns of falling pressure.

### Session 21B: Fire, snow, water and radar

- [ ] Map layers: radar (the loop plays, with times), satellite (with its date), snow cover, snow depth, wildfires and avalanche zones, each with its credit.
- [ ] Tapping an avalanche zone shows its danger, times, advice and a link to the forecast.
- [ ] A trail page's Fire, snow and water card: nearest wildfire, avalanche danger, SNOTEL stations with snow and water, gauges on the route, each with its age.
- [ ] ✈ The card keeps what was fetched, with its age.
- [ ] An unnamed path on public land can be tapped ("Unnamed trail · …") and has a trail page with Start hike.

### Session 21C: Winter map

- [ ] The Winter style: Winter Park's runs by colour, lifts with names, slope shading; Snow Mountain Ranch's Nordic and snowshoe trails.
- [ ] ✈ A downloaded area shows the Winter map; also in 3D and dark mode.

### Session 21D: Air quality and fire hotspots

- [ ] Map layers: fire hotspots and air quality, each with its time.
- [ ] A trail near a fire lists the detections and the area's air quality; ✈ both show their age.

### Session 22: Live Locator

- [ ] Make a trip plan with a return time and instructions; share it by text or email; the contact's link opens the plan in a browser.
- [ ] ⭐ With live sharing on, the contact's page shows your position updating during a walk, with "Last position" and how long ago.
- [ ] The page through signal loss (positions arrive late but with the right times), reconnection, and a cancelled or expired link (its own message).
- [ ] "I'm back" ends the plan; "Extend" moves the time; a missed return time emails the contact.
- [ ] Stopping the recording stops the live track.

### Session 22B: Profile and first-launch sign-in

- [ ] A new install offers sign-in (Google or an email code) after the welcome screen, with "Continue without an account".
- [ ] Set a name and profile picture; 👥 sign in on another phone and they're there.

### Session 22C: Trail name suggestions

- [ ] "Name this trail" on an unnamed trail, and "Suggest a name change" on a named one, send a suggestion.
- [ ] (Owner) the suggestion shows up in the review sheet.

### Session 23: Hazard reports

- [ ] Report a hazard with a photo; 👥 it appears on another phone, signed out too.
- [ ] ✈ A report made offline shows hollow, then goes up with signal.
- [ ] "Still there" and "Cleared" change the counts; 3 flags hide a report; deleting your own removes it everywhere.
- [ ] A trail page lists the hazards on its trail.

### Session 23B: First aid

- [ ] The red cross on Explore and on the Record tab opens First aid.
- [ ] "Call 911" opens the dialer with the number filled in.
- [ ] ✈ Your coordinates (with accuracy, elevation and age), Copy and Share.
- [ ] ✈ The nearest hospitals, urgent care, ranger stations and rescue bases for a downloaded state, with Directions and Call.
- [ ] ✈ All 13 guides open.

### Session 23C: Historical Hikes and Treks

- [ ] All 9 journeys under their categories.
- [ ] Muir's Thousand-Mile Walk from Louisville to Cedar Key: segments drawn solid, dashed or dotted by confidence, with the legend and sources; its sections can be picked.
- [ ] Passages show at their places; tapping one opens it with its chapter and link.
- [ ] ✈ "Walk it today" can be followed, and story stops are announced as you reach them.

### Session 23C1: Start hike fixes

- [ ] Stop and save, then Start hike on the saved hike's page: the Record screen opens, recording.
- [ ] Start hike during a hike reads "Hike in progress, open it" and opens it.
- [ ] ✈ With weak or no signal, the readiness card answers within a few seconds.

### Session 23C2: Map-first hiking screen

- [ ] While recording, the sheet drags between Full, Peek and Map only; at Map only the map fills nearly the screen.
- [ ] Following a route, the next cue shows at every height.
- [ ] Choose the Peek stats; they come back after a restart.
- [ ] TalkBack can move the sheet between heights.

### Session 23C3: Explore side panels and zoom slider

- [ ] The tools panel, the places panel, the trail list button and the zoom slider each slide away to a tab and come back with a tap or a drag; they stay hidden after a restart.
- [ ] Pulling a tab never triggers Back.
- [ ] The zoom slider zooms smoothly with one thumb; + and − step a level.
- [ ] TalkBack can show and hide each panel.

### Session 23C4: Profile, Settings and theme

- [ ] The Profile shows you, this year's and all-time totals, and shortcuts; the gear opens Settings in groups, and every setting is there.
- [ ] Dark mode covers every screen.
- [ ] Tapping your location dot shows your coordinates in four formats and elevation, with Copy and Share.
- [ ] Press and hold the map: Plan a hike from here, Report a hazard, Coordinates of this spot, Route here, Save a place.
- [ ] No Test Service in Connected apps.

### Session 23D: Your hikes and saved things

- [ ] A hike exports as GPX, FIT, TCX, KML and CSV, and "Save as a route" makes a route.
- [ ] One search on the Plan tab finds routes, hikes, places and saved trails.
- [ ] The Trails tab lists Wishlist and Done with sorting and a map.
- [ ] Make a collection; it shows on one map and downloads for offline; export it as a zip.

### Session 23E: Backup and sync

- [ ] Back up to a folder (e.g. Google Drive); restore it on a fresh install; restoring twice makes no duplicates.
- [ ] Automatic backups run on their schedule.
- [ ] 👥 With "Keep my things on my account" on, a route saved on one phone appears on the other.
- [ ] Deleting the account from the app, and from the web deletion page, removes the data.

### Session 23F: Water reports, permits, links and park alerts

- [ ] Report a spring as flowing, low or dry; 👥 others see it with its date.
- [ ] A "Water dry" marker becomes a water report after the hike.
- [ ] The conditions summary on a trail page lists recent hazards, water and the snow line.
- [ ] A trail on federal land links to Recreation.gov for permits.
- [ ] A shared trail or route link opens it in the app, or a web page for people without it.
- [ ] A trail in a national park shows its park alerts.
- [ ] 👥 A hazard reported on a Wishlist trail brings a notice on another phone.

### Session 23G: Your hiking story

- [ ] Take a photo while recording: it shows on the track where it was taken, and in the timeline.
- [ ] The hike's timeline after finishing.
- [ ] ✈ Profile → Your map: the heatmap of every hike, turning into lines as you zoom, with lifetime totals and the Done list.
- [ ] ✈ "Haven't been" lists nearby trails you've never walked.
- [ ] Walking part of a long-distance route raises its completion.
- [ ] Following a historic walk speaks each story stop; walking a section of Muir's walk adds to "Your progress".

### Session 23H: Smarter planning and getting back

- [ ] "Follow my track back" retraces today's hike, with any gap shown dashed.
- [ ] Compare 2–4 routes or trails in one table, with the best in each row marked.
- [ ] Good today: "Looks good today" or "Check first" with the reasons; a trail with fresh snow says "Check first".

## Phase 6: Wear OS

### Session 24: Wear OS companion ⌚

- [ ] Install the phone and watch APKs (the watch one over wireless debugging).
- [ ] With the phone locked, Start hike on the watch: the phone shows "Hike started from your watch" (or a notification to tap) and records with GPS.
- [ ] Allow heart rate on the watch; the phone's Record tab shows the watch's heart rate on the Physical panel; the saved hike has heart rate.
- [ ] Watch pages: controls, numbers, Follow (while following), map, compass; the dimmed screen with the wrist down.
- [ ] Pause, resume, drop a marker and finish from the watch.
- [ ] Back to start from the watch.
- [ ] Off route: the watch buzzes with the phone screen off, and also with the watch app closed (a notification).
- [ ] A turn cue at a real junction buzzes with the turn shown.
- [ ] A hike started on the phone offers to open on the watch.
- [ ] With Location off on the phone, Start on the watch says "Turn on Location on your phone", and the phone's notice opens the setting.

### Session 24C: Watch map, tile and complication ⌚

- [ ] The map page: the followed route in amber over your track in green, places with names, your position and the way you face; "N" at the top.
- [ ] Zoom with the bezel and with − and +; tap to turn the map the way you face.
- [ ] With the phone in airplane mode (Bluetooth on), the route still shows on the watch's map.
- [ ] Add the Ridgeline tile: during a hike it shows the distance left (or walked), time and heart rate, and Open opens the app.
- [ ] With no hike, the tile's Start hike opens the app and starts a hike (also with the phone asleep).
- [ ] Put the "Hike distance" complication on a watch face: it shows what's left of the route (or walked), updates during the hike, and shows the hiker icon after finishing; a tap opens the app.

### Session 24B: Horizons ⭐ ✈

- [ ] Without Pro, Horizons shows what it does and asks for nothing.
- [ ] Explore's tools (or the compass page's top bar) → Horizons: it asks for the camera, then shows the camera's view with a compass strip along the bottom.
- [ ] At a viewpoint you know, with the state's trails downloaded: the peaks you can see are named in the right places (within a few degrees), and peaks hidden behind a nearer ridge aren't named.
- [ ] The white skyline sits on the real one; if it doesn't, drag, turn or pinch it into place. "Reset aiming" puts it back. The correction is still there next time.
- [ ] Tap a name: every name switches between height and distance.
- [ ] Turn the phone to landscape: the names and the strip still line up.
- [ ] Take a photo: line the names up on it, then Save (it's in Pictures/Ridgeline GPS, with the names, the strip and the OpenStreetMap credit) and Share.
- [ ] ✈ In flight mode, in an area downloaded with elevation (any map download that includes it), the names still show and hidden peaks are still left out; the download now includes elevation about 37 mi round the area for this.
- [ ] ✈ Somewhere with no elevation on the phone: a note says nothing could be checked, and at most six names show, marked "?".
- [ ] With no trails downloaded for the state, it says to download them.

## Website and server (W1–W6) 🌐

### W1: Product site and the rename

- [ ] ridgelinegps.com shows the site; `www.` goes to it; the privacy page is current (Horizons under "What stays on your device", effective Dec 12, 2026).
- [ ] The app is named "Ridgeline GPS: Outdoors" with the new icon.

### W2: Trip report pages

- [ ] On a hike's page, Share trip report → Picture, Link (opens for someone without the app) and ⭐ Page with photos.
- [ ] A Page can be deleted, and hides after 3 problem reports.

### W3: Photo backup ⭐

- [ ] Settings → Backup and sync → Photo backup: photos back up on Wi-Fi; "N of M backed up" and space used; delete backed-up photos.

### W4: Your account on the web

- [ ] Sign in at ridgelinegps.com/account (email code or Google): Free shows name, picture, totals and the Done list; ⭐ Pro shows hikes with maps, timelines and photos, routes, lists and Your map.

### W5A: Public profiles and the board

- [ ] /community: post with photos, vote, reply; the owner's tools under Manage.
- [ ] Turn on a public profile with chosen totals; it shows at /u/….
- [ ] The app's Settings → Help → Send feedback opens the board with the app version.

### W5B: Messages between members 👥

- [ ] Turn messages on (18+); a first message arrives as a request to accept, ignore or block.
- [ ] Conversations update; delete a message and a conversation; report and block.

### W6: Historical journeys on R2

- [ ] Historical Hikes and Treks shows the journeys at once, offline too; a newer published file arrives without an app update.

## Version 2: new data and Guardian (D01–D07A)

### Session D04: Resupply towns and nearest services

- [ ] On a long-distance route (the Colorado Trail), the resupply towns list a grocery, an outfitter and a post office where the town has them.
- [ ] The Around town chip shows groceries, outfitters (tent icon) and gas stations (F); a shop's sheet credits Overture and names its sources when it came from Overture.
- [ ] First aid's nearest help lists an urgent care that only Overture knows, in flight mode.
- [ ] The map's Attribution sheet has the Overture Maps entry, with the Foursquare notice and a working link.

### Session D05: Public access easements

- [ ] Map layers has "Public access easements" with its preview; turning it on adds "USFS, BLM" to the credit line.
- [ ] In flight mode, in a downloaded area with easements (Powderhorn Park Trail, Gunnison County, CO), the easements draw as dashed purple outlines with a light fill, labelled "Public access" from zoom 13.
- [ ] Tapping a Forest Service easement shows "Public access easement", "Held by Forest Service, <region>", the red check line and the credit. No landowner's name appears anywhere.
- [ ] Tapping a BLM easement shows its road or trail name (Powderhorn Trail), "Held by BLM, Gunnison Field Office" and, where BLM publishes one, its restriction in plain words.
- [ ] A route planned across an easement routes the same with the layer on or off.
- [ ] The Offline screen lists "Public access easements" in an area download's layers.

### Session D06: Wikipedia summaries

- [ ] In flight mode, Longs Peak's place sheet shows a few sentences from Wikipedia, "From Wikipedia's article "Longs Peak", shortened. Text CC BY-SA 4.0." and "Read more on Wikipedia".
- [ ] With a signal, "Read more on Wikipedia" opens the article in the browser.
- [ ] The Colorado Trail's route page and Barr Trail's trail page show their summaries; Barr Trail's OSM description isn't shown twice.
- [ ] A place whose OSM link points at some other place's article (a campsite linking a town) shows no summary.
- [ ] Shops, hospitals and other services never show one.
- [ ] Updating from the previous version keeps saved trails, recordings and routes (database 24 to 25).
- [ ] The map's Attribution sheet has the Wikipedia entry, and its licence link works.

### Session D07: Reach by bus or train

- [ ] Install the D07 debug APK. Download Colorado and Washington trails after installing. If a state is already current, remove and re-download its trail catalog to run the new importer.
- [ ] In Explore, center the map on Denver, turn on Car-free and check the filter count. Open Cherry Creek Trail near 39.740777, -104.998821. About lists Bus 49, 88 m away in the Dec 16 snapshot.
- [ ] In Seattle check Northeast Walla Walla Lane near 47.647868, -122.300498. Look for light rail 1 Line and 2 Line, 297 m away. Check both examples in flight mode and switch between miles and metric.
- [ ] Combine Car-free with a length limit, clear filters and confirm other trails return. A trail without a match has no transit line. Around town still shows its own OSM stops.
- [ ] Upgrade from database 25 with saved trails and recordings. Confirm they survive and an older catalog still opens before refresh.

### Session D07A: Car-free hikes nationwide

- [ ] Install the D07A APK and download or re-download the trail catalogs for the states being checked. Switch to flight mode and enable Car-free in Explore. Check the About section for each trail below. Examples use the Dec 16 debug snapshot.
- [ ] California, Phil Arnold Trail near 37.771276, -122.456837 shows Bus 33 at 272 m. Illinois, Lakefront Trail near 41.881254, -87.616578 shows Bus 60 at 356 m.
- [ ] Alaska, Westchester Lagoon Nature Trail near 61.204626, -149.900016 shows Bus 35 at 196 m. Hawaii, Makiki Arboretum Trail near 21.314204, -157.829044 shows Bus 123 at 352 m.
- [ ] Check the Denver and Seattle examples from D07. Clear Car-free to see unmatched trails again. Confirm the About section omits transit for an unmatched start.
- [ ] Check [the city examples](d07a-cities.csv) against the monthly transit-cities.csv. Count two selected rows per state and one for D.C. Check a fallback city and a first-ranked city in Explore using the sample coordinates. Verify route and distance in flight mode.
- [ ] After the first monthly run, check the transit-coverage artifact for all 51 catalogs, review failed feeds and confirm a refreshed state file supersedes the debug preview.

### Session R1: Recreation.gov campgrounds and permits

- [ ] In flight mode on a fresh R1 install, turn on Recreation.gov in Explore’s places row. Zoom to Longs Peak Campground (40.27530, -105.55835). Check the agency, fee text, credit and Check availability action. Turn off the chip and confirm other map points remain.
- [ ] Zoom to level 14 or closer at Wawona (37.550125, -119.683914). Site 065 on loop C shows six people and two vehicles in the Dec 15 export. With a connection, its link opens site 065, not the general Yosemite listing.
- [ ] In California, open Baxter Pass Trail near 36.844746, -118.297658. The nearby permit action opens Inyo National Forest Wilderness Permits (233262). Check the Baxter Pass zone on the entrance sheet. Nearby is not confirmation that the permit applies.
- [ ] Check a federal trail without a mapped entrance within 1 km. The name search still works. Confirm that the usual NPS closure alerts remain separate and no live availability is displayed.
- [ ] After publication, check a changed catalog online, restart offline, and confirm the updated points survive. Failed or corrupt downloads must leave the prior catalog available.

### Session X1: Forest Service roads and trails

- [ ] Map layers has "Forest roads and trails" with its preview; turning it on adds "USFS" to the credit line.
- [ ] In Pike National Forest near Devils Head (CO), Rampart Range Road is a solid brown line numbered 300 from zoom 12, Jackson Creek Road a dashed one numbered 502 (high-clearance only), and Forest Service trails slate dashes with their numbers.
- [ ] Tapping the road to Devils Head campground shows "Forest Road 300.O", "Devils Head Th/cg", "Maintained for: Passenger cars", "Surface: Dirt", the MVUM note and the credit.
- [ ] Tapping a Forest Service trail away from the app's own trail lines shows "Forest Trail <number>", its name and the ranger district note. The Devils Head spur is 679.A on the map and on its trail page.
- [ ] Spot check in a second forest (outside Colorado): a forest road number on the map matches the sign or the forest's map.
- [ ] Download an area with the layer on, then flight mode: the roads, trails and numbers still draw. The Offline screen lists "Forest roads and trails" in the area's layers.
- [ ] Outside national forests the layer adds nothing (no lines on BLM, park or private land).

### Session X2: GeoPDF map import

Sample files: a US Topo from The National Map (for example Devils Head, CO), an FSTopo quad from the Forest Service's Raster Gateway, and a forest series map (for example Pike and San Isabel, 133 MB).

- [ ] Open the US Topo PDF from a file manager with "Open with" Ridgeline GPS: the preview shows the page with an orange outline exactly on the map's neatline (the margins and legend outside it), the quad's name, "1:24,000 · about 6.7 × 8.6 mi" (or similar) and its place on a small map.
- [ ] The size line says the zooms and size (about 9–15 and 4–6 MB for a quad). "Add to my maps" draws it in well under a minute and goes to the Map tab, moved to the map, with the map's name in the credit line.
- [ ] Zoomed in, the PDF's trails, roads and campgrounds sit on the app's own within about 20 m; at low zoom it looks like the paper map, not darker.
- [ ] Same with the FSTopo PDF (from Share, or Map layers → Your maps → "Add a map file (MBTiles or GeoPDF)").
- [ ] Flight mode on, in the map's area: the map still draws and the blue dot shows your position on it.
- [ ] A big forest map (100 MB or more): "This is a big map. Opening it can take a few minutes." shows while it opens; the outline leaves out the legend column; while drawing, a progress bar with a percentage and Cancel shows, and the screen stays on.
- [ ] Cancel part-way: back to the preview, nothing added to Your maps. Add again and let it finish: it's listed with its zooms and size, and the credit has no stray box characters.
- [ ] A plain PDF (no map coordinates): "This PDF has no map coordinates…" with the hint to look for the GeoPDF version. A password-protected PDF: the "locked" message.
- [ ] Removing the map from Your maps deletes it (its size is freed under the app's storage).

### Session X4: Group hiking and location sharing

Before testing on phones: the owner pushes the migration (`supabase db push`, `20261216000100_group_hikes`) and deploys the share Worker (the /g/ invite page). Three phones, or two emulators and a phone, each signed in to a different account; the leader's account has Pro.

On the emulator alone (debug build, no account needed):

- [ ] Profile → Group hike (and Settings → the same row): the intro, the privacy line, and "Try a pretend group on <line> (debug)"; "Use another saved line (debug)" steps through saved routes and Wishlist trails.
- [ ] The pretend group shows the route, Robin and Kai on the map and in the list, the invite code PRET-END2, Regroup here and End. Not recording: the amber "shared only while you record" note.
- [ ] Record along a route of 2 km or more (emulator GPS, `adb emu geo fix`): within a couple of minutes "Robin (pretend) has fallen behind" comes as a notification; the list says how far behind each one is; Kai's position goes red with "last seen N min ago" between his fixes, and his pin says "(N min ago)".
- [ ] Tap the notification while the app is open on the Record tab: the Group hike screen opens.
- [ ] The same for the other notices while the app is open on another tab (fixed Dec 17; before, the app only came to the front): a Guardian notice opens Settings → Guardian, a hazard notice its trail page, and the recording, off-route and turn notifications the Record tab. The Record tile and widget start a recording with the app open, without the screen restarting.
- [ ] Regroup here: an orange pin at your position and "Regroup at the pin, set at <time>"; Clear removes it.
- [ ] End the group hike → confirm: "Ended" and "Positions are no longer shared, and they've been deleted"; Done goes back to join or start. After the app restarts, a pretend group is gone.
- [ ] `https://share.ridgelinegps.com/g/abcd-efgh` opened on the phone goes to the Group hike screen with ABCD-EFGH in the code box.

With real accounts:

- [ ] Leader (Pro): pick a saved route or Wishlist trail, a name and a length; "Start the group hike" asks first, saying what's shared and with whom. Without Pro, the start card says starting is part of Pro, and joining still works.
- [ ] Share the invite: the message has the hike's name, the code and the link. On a phone with the app, the link opens the Group hike screen with the code filled in; in a desktop browser, the /g/ page shows the code and how to join, and no positions.
- [ ] Two others join with the code (one by typing it, one by the link), each with their own name, after the same "what's shared" question. A wrong code: "No open group hike has that code". The 21st person: "already has 20 people". Joining a second group: "You're already in a group hike".
- [ ] All three record and walk: each sees the others move on the map about once a minute, with "ahead" and "behind" along the route, and "off the route" for someone 300 m away from it.
- [ ] The one at the back drops 800 m behind the next person: the others get "<name> has fallen behind"; they get "You've fallen behind the group" themselves. It's told once, and again only after they've caught up to within 500 m and dropped back.
- [ ] Leader: Regroup here; the others get "Regroup point" and see the orange pin. Leader removes someone: they see "The leader took you out of this group hike" and stop seeing the others.
- [ ] One phone in flight mode for 10 minutes: the others see its last position with "last seen 10 min ago" in red, never as live; when signal returns its newest position comes through.
- [ ] A member leaves: they disappear for the others; their position is gone from the server.
- [ ] The leader ends the hike: everyone gets "The group hike has ended" and sharing stops (recording on, nothing more is sent); in the database, `group_positions` has no rows for the group. A group left to run out ends at its time the same way, within 15 minutes.
- [ ] Delete account on a member's phone: they're gone from the group at once. On the leader's phone: the group is gone for everyone.

### Session X6: Fire restrictions and campfire bans

Run `python -m unittest tools/mapbuild/test_firerules.py` and the Gradle tests `FireRulesTest` and `FireRulesFileTest`. The small fixture belongs to the tests only. For an unpublished build, use `python tools/mapbuild/firerules.py` and copy the resulting `tools/mapbuild/work/firerules/firerules.json.gz` into the debug app's private `files/firerules/` directory. The app normally downloads it on the first online check.

**Emulator, Dec 17, 2026** — local agency file. Orders change. For a later run choose an active polygon in the new file and compare with the linked agency order.

- [x] Import a GPX crossing Kiowa National Grassland near Mills Canyon, NM. Open the saved route. The Cibola Stage 1 order, its dates, source date and order link appear.
- [x] Open a GPX in Hocking Hills, Ohio. The fallback directs the hiker to the land manager. Repeat both routes in airplane mode.
- [x] Explore → Map layers → Fire restrictions. Tap a shaded area in Wyoming. The Casper Field Office sheet shows both orders, source dates and links. On the final APK the Mills Canyon overlay tap also matched the saved route and the updated check time.
- [ ] After publication, use a fresh install with a signal. Check the first download, then reopen both routes offline. Verify the check time advances after an unchanged publication and a changed order appears after a refresh.
- [ ] On a phone, compare a campsite, nearby trail, Guardian's last location and the overlay inside the same area. Check Good Today on a short day hike and an overnight trip. Only the overnight trip should get a campfire note. A closure should affect both.

### Session X7: Guardian Lite official feeds

Run `./gradlew :core:guardian:testDebugUnitTest :core:data:testDebugUnitTest :core:model:test`. The GuardianWatchTest server supplies synthetic alerts, points, boundaries and readiness levels. No live alerts are required.

- Start Guardian with a baseline check. An active wildfire point and an Evacuation Immediate in a matching zone should each post once with their source. Check the original text, instructions and expiry on the Guardian screen.
- Repeat the check with a perimeter matching the point's IRWIN identifier in a different case and brace format. It should produce one fire row and no repeat. Move the point outside the radius or change WF to RX. Neither should notify.
- Check that an outside zone, an expired message and the excluded interior of a polygon are silent. A polygon takes precedence over a zone.
- Make Cal OES return HTTP 503. Check for a missed source, while WFIGS and NWS still work. A stale local order alongside a recent one should mark the feed incomplete and still report the recent one.
- Check that NICC and the local coordination center can differ. Changes to these levels and X6 restrictions should never produce notifications.
- On a phone with Guardian enabled, check the daily traffic counter after 24 hours, including periods without coverage. Keep the operating system's emergency alerts enabled.

#### Feed ownership and limitations

- [NIFC WFIGS current incident locations](https://www.arcgis.com/home/item.html?id=4181a117dc9e43db8598533e29972015) supplies the discovery time, IRWIN identifier, size and containment. The live schema provides ActiveFireCandidate and IncidentSize. Query only WF candidates without an out time. Discovery time is distinct from the first check that saw the fire.
- [NWS active alerts](https://www.weather.gov/documentation/services-web-alerts) includes some non-weather emergencies. This covers Evacuation Immediate, Shelter In Place Warning, Civil Emergency Message, Civil Danger Warning, Fire Warning and Local Area Emergency. It cannot guarantee delivery of all IPAWS messages. Guardian polls hourly, so short warnings can begin and end between checks. Keep Wireless Emergency Alerts on.
- [Cal OES California Active Evacuation Zones](https://www.arcgis.com/home/item.html?id=c0dd2a8779764c26910b83a7e974ee66) lists no special use restrictions on this public item. The related [aggregation item](https://www.arcgis.com/home/item.html?id=3ba86748155e4582954d6a0c217ecd3c) describes emergency operations use. The service aggregates county sources and can briefly be incomplete during refresh. Verify with the issuing county. Old orders appeared in live data even after a recent statewide reload. The app treats a missing, future or more than 24-hour-old local EDIT_DATE as unconfirmed and shows Cal OES as missed. That cutoff is a conservative app choice. An order can remain in force longer. There is no inferred lifting time.
- [NIFC SIT/209](https://www.arcgis.com/home/item.html?id=b5a8c68267ea4c4e972ee0ea7a36390b) supplies both levels on the 1–5 scale. [FEMA GACC boundaries](https://www.arcgis.com/home/item.html?id=c4803511f8824711a7d5ae185592d108) identifies the region from a rounded position. The national value comes only from the NICC row. The check time indicates retrieval, not when the agency changed the level.
- A quiet 25-mile Sacramento sample on Dec 17, 2026 returned 99 bytes for WFIGS, 99 for Cal OES, 169 for the expanded NWS query, 552 for SIT/209 and 273 for the regional lookup. At 24 checks that is about 29 KB of response bodies for those five calls, including the existing NWS call. TLS, headers, retries, alerts, moving into new zones and the other D03 feeds add traffic. The on-device counter includes the app's traffic during each check.

#### Emulator measurements, Dec 17, 2026

The 25-mile watch in the Southwest displayed both national and regional levels. Two early checks reported an NWS zone timeout, then all 17 zone lookups completed and the missed warning cleared. The first check used 405,070 bytes. The fifth check, with zones and the satellite file already cached, moved the counter from 483,229 to 495,214 bytes (11,985 bytes). The sixth check after installing the final APK used 34,679 bytes and completed without a missed feed. The screen showed 530 kB across six checks. Guardian was restored to off. X7 now requests at most three zone lookups concurrently and labels partial coverage when a lookup fails. A mock 503 on a subset of zones verified that another zone's warning posts once and the partial label clears after recovery.

For a quiet day in one area, 24 repeat checks at 12–35 kB plus eight FIRMS transfers at the D03 estimate of 390 kB would use roughly 3.4–4.0 MB. This is an extrapolation. A full day on a physical phone remains to be measured. The hourly interval and three-hour satellite cache are unchanged.

### Session X8 first pass — earthquakes, tsunamis and SOS drafts

- [x] GuardianWatchTest uses simulated USGS events. An M5 at 50 miles posts once. An M3 at five miles, a distant M5, an old event and a remote red PAGER event stay quiet. Rechecking, turning off earthquakes and receiving the same ID again must not post duplicates.
- [x] GuardianSourcesTest returns repeated tsunami messages for three coastal samples, checks warning priority, rejects expired alerts and distinguishes a failed response. Live NWS point and zone queries returned valid collections during development. No real tsunami warning was used.
- [x] GuardianSourcesTest keeps the seven-day snapshot through a failed refresh. A recent M3.1 appears in the map data even when too small for a Guardian alert. Discard M2.4 and events older than seven days. MapStyleTest checks marker and outline sizing by magnitude.
- [x] In Explore → Map layers, enable Recent earthquakes. The USGS M3.6 marker northwest of Whites City, NM opened its report. Restart the app in airplane mode and tap again. Place, magnitude, depth and event link matched the online result. Recheck cold-start performance on hardware following emulator startup stalls.
- [x] With airplane mode on in a temporary emulator, open First aid → Draft SOS text. Verify a last-known label and map link in Messages. In Profile save the fictional number 202-555-0143 and open Trip plan and check-in → Draft SOS text. Verify the recipient, body and map link. No message sent.
- [x] SosTextTest covers fresh, old and missing positions, accuracy, the coordinate link, duplicate numbers and attempts to inject message options. The draft always requires manual review in the messaging app.
- [ ] On a phone, test both entry points with a consenting test contact. Turn off mobile data, retain cellular service, inspect the address, fix time, accuracy, coordinates and map link. Cancel before sending. Check a missing messaging app and the behavior of multiple recipients with the installed messaging app.
- [ ] Compare the proposed notification thresholds to USGS felt reports before release. They govern notification volume and do not predict shaking. Try a delayed background check crossing the one-hour feed window.
- [ ] Test a simulated live warning on a D01 route, followed by cancellation and loss of signal. Tide predictions must remain available offline.

### Session X8D — Guardian push preview

- [x] Synthetic website tests cover duplicate NWS zones, overlapping checks, expiry, updates, cancellation before validation, missing configuration and simulated Firebase errors. Ensure every mock provider request sets validate_only.
- [x] GuardianWatchTest checks that off, expired, malformed and unconfirmed hints post nothing. For a locally confirmed NWS warning, check that push followed by hourly polling and the reverse order both notify once.
- [ ] After binding the pilot database, compare Push checks with original NWS messages, including updates, outage recovery and multiple zones. Check the dashboard shows no device receipt counts.
- [ ] After connecting Firebase on a dedicated test device, check topic changes when moving between zones, opting out, reconnecting after expiry and Android background limits. Keep the production sender disabled during testing.

### Session X8 — Guardian Lite inbox

- [ ] With Guardian off, verify Alert inbox stays visible. Turn it on, check before the first successful poll, then check a successful empty feed and a failed one. Only the successful empty check should say nothing is active.

- [x] GuardianWatchTest covers read state across repeated checks, unread updates, a disappearance followed by a referenced cancellation, clearing history on switch-off and severity-first ordering with missing distances.

- [ ] Use simulated warnings only. Tap one notification with the app open, in the background and after process death. Verify the selected report opens each time. Tap a grouped summary and verify it opens Alert inbox with no detail selected.
- [ ] Combine source, type and unread filters in Current and History. Open one version, reopen Guardian and check that only that version remains read. Check text wrapping at large font sizes, source links, area labels, miles and kilometres.
- [ ] Interrupt the NWS feed after a successful check. Verify the last complete time stays visible, earlier warnings remain accessible and no cancellation appears. Restore the feed and verify an update can still notify.


## Not yet tested on a real device

Checks the emulator couldn't do, carried from the sessions above. They're in the lists above too; this is the short list.

- [ ] 60 fps panning on a mid-range phone (Session 5)
- [ ] A 3-hour recording with the screen off and its battery use; Samsung's background limits (18A)
- [ ] The compass and the follow arrow point the right way (18B, 20A)
- [ ] Off-route alerts heard and felt in a pocket (20A)
- [ ] Samsung Health shows a hike (19A)
- [ ] A real Bluetooth chest strap (19B)
- [ ] Strava with real accounts (19B)
- [ ] The barometer trend over an afternoon (21A)
- [ ] The Winter map offline, in 3D and dark mode (21C)
- [ ] The Live Locator page during a real walk, through signal loss (22)
- [ ] A GPX opened on a Garmin unit or another phone app; FIT and TCX files from a real watch (14A, 17A)
- [ ] The watch: a turn cue at a real junction; the map with the phone in airplane mode; the tile and complication on the Galaxy Watch9 (24, 24C)
- [ ] Horizons at a real viewpoint: names on the right peaks, hidden ones left out, offline too (24B)
- [ ] A group hike with three phones on a real trail, through signal loss: the fallen-behind notice and sharing stopping at the end (X4)

### X8C through X8H

Follow the [pilot runbook](../guardian/x8-operations.md) for setup and release checks.

- [x] Owner confirmed archive access. Compare Android and website exercise wording using the shared fixture.
- [ ] Save a legitimate review and reload after a poll. Confirm a signed-in ordinary account cannot read or write reviews.
- [ ] On two test devices check zone changes, stale hints, opt-out and Doze. Compare polling with push using isolated synthetic alerts.
- [ ] Verify the Oregon source with a real incident and check links and escalation. Compare county radio details offline with a station listing. Refresh the declaration file and check cached behavior after a failed download.
- [ ] Verify standalone Pro consent withdrawal, account separation and server deletion once persistence is connected.
