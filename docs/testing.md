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
- [ ] Trail miles stay hidden on the Long Trail (see `docs/permissions.md`).
- [ ] After the routes file is rebuilt with the PCTA's miles (Dec 12): the PCT's page has "Go to mile" with "PCT mile markers © Pacific Crest Trail Association, CC BY 4.0" under it; stages show trail miles; "Go to mile 1000" puts the marker in the Sierra north of Tuolumne Meadows; Explore search finds "mile 702".
- [ ] Monthly rebuild (Actions → Monthly map rebuild, trails only): the log shows within a minute and every minute after; it shows "Saving the build caches" with files saved; the run after it restores them ("Restored N file(s)", "Restored N elevation bundle(s)") and finishes in about 2 hours; a run cut off at the time limit prints the last 200 lines of the log. `python -m unittest tools/mapbuild/test_publish.py` covers the cache (save, nothing re-sent, restore, one bundle re-sent).
- [ ] Monthly rebuild, OSM extract: after `python tools/mapbuild/publish.py cache --push --only osm` from a computer with `work/us-latest.osm.pbf`, the next run's log shows "Restored 1 file(s) to work", then "Updating us-latest.osm.pbf with Geofabrik's daily changes" and pyosmium's "Downloaded until …" within a few minutes, with no "Downloading https://download.geofabrik.de/…us-latest.osm.pbf" line; the run after that restores the updated copy and applies only that month's changes. `python -m unittest tools/mapbuild/test_publish.py` covers `--only osm` and the updated copy replacing the old one.
- [ ] Monthly rebuild, wildlife: the first run of a month logs "GBIF <date>: iNaturalist records in …" and "Wrote inat-us-<date>.parquet" (about 37 minutes), then at "Saving the build caches" one file saved from work/wildlife and the previous month's `build-cache/inat/` copy deleted; a second run in the same month logs "Using inat-us-<date>.parquet" instead and goes straight to the states. `python -m unittest tools/mapbuild/test_publish.py` covers keeping only the newest snapshot.
- [ ] After the next rebuilds, Turkey Mountain (Tulsa): Bedlam, Ten Four, Restoration and the other trails round Treehouse Hub are in "trails here" (trails rebuild) and drawn on the Outdoors map (full rebuild); a path tagged only `access=no` still isn't.
- [ ] The same rebuild, AT: "Go to mile" with "AT mile points: National Park Service (reference only)" under it; "Go to mile 1000" puts the marker in northern Virginia, about 25 mi south of Harpers Ferry; resupply towns show their trail miles.
- [ ] The same rebuild, CDT: "Go to mile" with "CDT mile points: USDA Forest Service, from the official CDNST centerline" under it; "Go to mile 1000" puts the marker in Colorado; the 11 alternates show the miles where they leave and rejoin.
- [ ] The same rebuild, JMT: "Go to mile 127.5" puts the marker on Muir Pass, and "Go to mile 187" on Forester Pass, with "JMT miles: USDA Forest Service, Inyo National Forest (approximate)" under "Go to mile".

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
- [ ] Signed in as a Free member (owner's tier decisions, Dec 12): a trail page shows its Good today verdict and reasons; the Good today list (Plan tab) shows "Best today" with the 3 best trails, then a Pro note with how many more there are, and no Refresh button. Drawing a route with a finger and Your map's "Haven't been" work with no Pro.
- [ ] Free member, Compare: select 3 or 4 routes on the Plan tab and tap Compare: the first 2 are compared, with a note that 3 or 4 is Pro. With 2 selected, no note. A Pro member sees all 4.
- [ ] Free member, Generate a Hike: the first loop of a visit shows "Free: 2 of 3 loops left this month"; Try another and new lengths don't lower it. After the third visit, a fourth shows "You've used this month's free loops" and no loop. A Pro member sees no count. (To reset on a debug phone: clear the app's data, or wait for the 1st of the month.)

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

### Session 24F: The Outdoors map on the watch ⌚ ✈

- [x] During a hike, the watch's map page shows the Outdoors map (dark) under the route and track, with "© OpenStreetMap" under the distance to the edge.
- [ ] The map lines up: a trail or road on the watch is where it is on the phone's map (long-press it on the phone for its coordinates).
- [ ] Zoom with the bezel or − and +: a new picture comes for each zoom; walk 150 m or more and it comes again around you.
- [ ] Turn the map the way you face: the picture turns with the lines.
- [ ] Settings → Maps and storage → "Map on your watch" off: the watch's map goes back to lines on black, and the phone isn't asked for pictures. On again: it comes back.
- [ ] Phone in airplane mode inside a downloaded map area: the map still comes to the watch.
- [ ] Phone in airplane mode outside any downloaded area: the watch says "Download this area on your phone for the map".
- [ ] Phone Explore map: the scale bar matches distances on the map (long-press two spots and compare). It read about 2.6 times too long before Session 24F.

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

- [ ] ridgelinegps.com shows the site; www. goes to it; the privacy page is current (Horizons under "What stays on your device", effective Dec 12, 2026).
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

### M1: Snow today

- [ ] The "Daily snow depth" workflow runs (Actions, or `gh workflow run snow-daily.yml`): its log ends "Published snow/v1/us-<day>.bin", and `<map host>/snow/v1/manifest.json` names today's or yesterday's date.
- [ ] Snow depth overlay on, online: it draws as before (pale to deep blue, violet deepest), now from the phone's own grid. Turn on airplane mode, pan to another state: it still draws.
- [ ] A Colorado trail in snow (say, around Berthoud Pass or Trail Ridge Road): the conditions card reads "Snow on X mi of the Y mi, deepest N in at Z mi along" with "NOAA snow analysis (SNODAS)" and its age; Good Today's reason reads "Snow on X mi (up to N in)" and says Check first.
- [ ] A snow-free trail (say, Turkey Mountain, Tulsa): "No snow along it in the latest snow analysis"; Good Today "Snow-free along it".
- [ ] Spring check (Done when): on a Colorado trail with patchy snow, the covered miles agree with SNOTEL stations and NOHRSC's own map (nohrsc.noaa.gov/interactive) at three points; it works in flight mode.
- [ ] A trail outside the lower 48 (Alaska, Canada): no SNODAS line; the SNOTEL stations line shows as before.

### M2: Fire history

- [ ] The "Monthly fire history" workflow runs (Actions, or `gh workflow run burns-monthly.yml`): its log shows the MTBS and NIFC counts and ends "Published.", and `<map host>/burns/manifest.json` names `burns/us-<YYYY-MM>.pmtiles`.
- [ ] Layers → Overlays → Fire history: burns draw across the West, darkest red for the last 2 years, then orange, yellow, and faded brown past 20 years. In Colorado: Cameron Peak and East Troublesome (2020) and Hayman (2002, southwest of Denver) show, with those years.
- [ ] Tap a burn: "Cameron Peak fire", "Burned in 2020 · 208,743 acres · MTBS", how many years ago and what a burn can mean. Where burns overlap, the newer one opens.
- [ ] A trail through Cameron Peak (say, Big South or Blue Lake Trail): the conditions card reads "Crosses the 2020 Cameron Peak burn (X mi)." with "Fire history (MTBS, NIFC)", and the miles look right against the overlay (Done when).
- [ ] A trail in no burn (say, Turkey Mountain, Tulsa): no fire history line.
- [ ] A trail through a burn of the last 5 years: Good Today has the note "Through the 20xx … burn for X mi: deadfall, washouts, flash floods after rain" (a note, not Check first on its own).
- [ ] Open that trail with signal, then in airplane mode: the burn line still shows (the tiles read are kept). A downloaded area with Fire history ticked shows the overlay offline.

### M3: Night sky

- [ ] The "Yearly night sky" workflow runs (Actions, or `gh workflow run nightsky-yearly.yml`): its log lists the 28 Black Marble tiles (a few are "all sea"), each band's share and a line per check place, and ends "Published nightsky/v1/us-<year>.bin"; `<map host>/nightsky/v1/manifest.json` names `nightsky/v1/us-<year>.bin`. A missing or expired `EARTHDATA_TOKEN` secret fails early with a message saying so.
- [ ] From that log: Great Sand Dunes and the West Elks come out very dark, Denver, Colorado Springs and Manhattan city, Boulder, Fort Collins and Littleton suburban, Cherry Springs (PA) very dark; Bear Lake, Joshua Tree, Shenandoah and Iowa farmland dark; Estes Park, Gunnison and Bucyrus (OH) rural. (So it read on Dec 13 with the thresholds set from the 2025 runs.) If not, the band thresholds in `nightsky.py` are moved and the workflow run again.
- [ ] Layers → Overlays → Night sky: Colorado shows Great Sand Dunes and the West Elks darkest (deep blue) and the Front Range cities brightest (yellow), with orange suburbs and a glow spreading out from the cities (Done when). Outside the lower 48: nothing drawn.
- [ ] A backcountry campsite or shelter (tap it on the map): "Night sky: very dark" (or its band), the estimate line with the year, and "Moon N% lit (phase) · rises/sets …". A trail's weather card shows the same lines under the sunrise and sunset.
- [ ] The moon line against a moon table for the place (timeanddate.com): the percentage lit within a few percent, rise and set within about 10 minutes; a night with the moon down all night or up all night says so.
- [ ] In airplane mode after the band has been fetched once: the band, the moon and the overlay still show. Before it has ever been fetched: the moon line shows on its own, no band.

### L1: More long-distance routes

- [ ] After the next monthly rebuild (or `python tools/mapbuild/longdistance.py` and `publish.py trails --product trails`), its log has a line for each of the 54 routes ("arizona: 1 sections, 780 mi …", "north-country: 8 sections, 4,772 mi …") and "Wrote long-distance.ndjson.gz (about 3.8 MB, 54 routes)".
- [ ] Offline tab → the long-distance routes file updates (about 3.8 MB) and installs in reasonable time on the phone; the trail list shows the new routes with the long-distance ones first.
- [ ] Search "Colorado Trail" (or "ct"): its route page opens with 10 sections (the two long stretches and Segments 9 to 15, from Waterton Canyon to Durango), the profile, about 7 resupply towns, and miles hidden as approximate (Done when).
- [ ] Search "North Country" (or "nct"): 8 sections by state from Vermont to North Dakota, about 4,770 mi; the flyover runs and a stage downloads (Done when).
- [ ] The Boundary Trail (Mount St. Helens) runs from the Hummocks to Council Bluff, about 57 mi (Done when).
- [ ] A part-mapped route: the Sky Islands Traverse shows its 70 km gap as a gap, not a straight line; the Grand Enchantment Trail has its segments as sections and 15 alternates.
- [ ] Loops: the Tahoe Rim, Wonderland and Big SEKI loops start and end at the same place and go all the way round.
- [ ] The Western Rim Trail (Hells Canyon) runs from Dug Bar about 54 mi south along the rim, on paths and tracks.
- [ ] Spot checks against each trail's own map: the Laurel Highlands (about 65 mi from Ohiopyle to Seward, no shelter spurs), the Bay Circuit (Plum Island to Duxbury Bay, with its gaps), the Buckeye (26 sections around Ohio; the jumps between its branches show as gaps).

## Version 2: the full Historical Hikes collection (H01–H15) 📜

### Pro journeys (built with H01)

- [ ] Free account: Historical Hikes and Treks lists the Pro journeys with "· Pro" after the title. Opening one shows its facts, book, summary and the "Pro" card, but no map, stops or walk-it-today route.
- [ ] Pro account (set on the server): the same journeys open in full, like the free ones.
- [ ] An app from before Version 2 (say, the W6 APK) still shows only the 9 free journeys, never a Pro one, after the journeys are published (`journeys/v1/` stays free-only).
- [ ] Updating from a W6 app: the journeys show at once and offline, with the Pro ones; nothing from the old saved file comes back.
- [ ] After `publish.py journeys --product journeys`, both `journeys/v2/manifest.json` and `journeys/v1/manifest.json` are on the map host, and the app picks up a newer v2 file without an update.

### H01: John Muir

- [ ] Under John Muir: the two free journeys plus 11 Pro ones: Alone to Mount Ritter, A Geologist's Winter Walk (Tenaya Canyon), Half Dome in the First Snow, The Range of Light, Snowbound on Shasta, A Perilous Night on Shasta's Summit, Through the Big Tree Belt with Brownie, Into the San Gabriel Chaparral, An Ascent of Mount Rainier, Mount Hoffman, Mount Dana.
- [ ] Mount Ritter: 12 stops from Yosemite Valley up the Lyell Fork, alone over the crest to Ritter's summit and back, home by Indian Canyon; its three sections can be picked. Most of the line is dotted (approximate).
- [ ] The Big Tree Belt runs from the Mariposa Grove to Deer Creek with its three sections; its walk-it-today route goes from the General Sherman Tree to Tharp's Log and Crescent Meadow.
- [ ] Rainier: Camp Muir is placed where the party spent the night, and the walk-it-today route from Paradise ends there.
- [ ] The San Gabriel journey shows its three unplaced camps in the list, without points on the map.
- [ ] ✈ "Walk it today" for Half Dome makes a route from Happy Isles to the summit along the trail.

### H02: Appalachian Mountains and Eastern United States

- [ ] Under Appalachian, 10 new Pro journeys: Chesuncook, The Allegash and East Branch, Cape Cod, A Week on the Concord and Merrimack, Walden, Up the Crawford Path in a Snowstorm, Burroughs Lays Siege to Slide Mountain, Burroughs in the Adirondacks, Torrey's Five Days on Mount Mansfield, Torrey's Spring on the Chattanooga Ridges. On a Free account each shows "· Pro" and only its summary.
- [ ] The Allegash: the line follows Moosehead Lake, the West Branch, the lakes to the Telos Cut and down the East Branch to Mattawamkeag, with no jump to the East Branch's headwaters; its three sections can be picked.
- [ ] Chesuncook and the Allegash both pass the Northeast Carry; the Allegash's walk-it-today route climbs Mount Kineo.
- [ ] Cape Cod runs up the outer beach from Nauset to Highland Light and Provincetown, not across the bay.
- [ ] A Week: "Up the Merrimack" ends at the Pinnacle; the "mountains" stop is in the list without a point.
- [ ] Burroughs in the Adirondacks shows three unplaced stops in the list (the Stillwater, the trout camp, Bloody-Moose Pond); picking "Into the woods by the Boreas" draws the line from Hewitt's to the Lower Works.
- [ ] Slide Mountain: "Up the north side of Slide" ends at the summit; the thrush and the snow are listed without points.
- [ ] Walden opens as a place story around the pond, with its three sections.
- [ ] ✈ "Walk it today" for Mount Mansfield makes a route along the Long Trail from the top of the toll road to the Chin.

### H03: Rocky Mountains and Continental Divide

- [ ] Under Rockies, 5 new Pro journeys: Isabella Bird's Ride through the Colorado Rockies, Enos Mills Crosses the Divide on Snowshoes, The Overland Astorians, Osborne Russell's Yellowstone Hunt (1839), Camping with President Roosevelt in Yellowstone. The Astorians also show under Pacific Northwest.
- [ ] Bird's ride: 22 stops in a loop from Estes Park south to Colorado Springs, west into South Park and up to the Divide, back by Denver, Green Lake and Boulder; its five sections can be picked.
- [ ] Mills's crossing shows five stops on the map and five in the list without points; its walk-it-today route climbs Flattop Mountain from Bear Lake.
- [ ] The Astorians' line runs from the Arikara village on the Missouri to Astoria, down the Snake past the Caldron Linn, without crossing back over itself in Hells Canyon by much.
- [ ] Russell: the stop list shows the Hour Spring and three other unplaced stops; "Wounded, back to Fort Hall" draws the line from the lake round to Heart Lake, over the Tetons and down the Snake.
- [ ] Russell's passages read cleanly though they come from an OCR scan (no stray page headers or broken words).
- [ ] ✈ "Walk it today" for Roosevelt in Yellowstone makes a route from Roosevelt Lodge toward Tower Fall.

### H04: California and Sierra Nevada

- [ ] Under California, 4 new Pro journeys: Clarence King's First "Mount Whitney", Clarence King Climbs the True Mount Whitney, The Mariposa Trail to Yosemite (1869), The Silverado Squatters on Mount Saint Helena.
- [ ] King's 1871 journey ends on Mount Langley, and its summary says so; the 1873 journey ends on Mount Whitney with its walk-it-today route from Guitar Lake.
- [ ] The Mariposa trail runs from Mariposa by Wawona (Clark's) out to the Mariposa Grove and back, then north to Old Inspiration Point and down into the Valley; its three sections can be picked.
- [ ] Silverado opens as a place story; the bunkhouse and the sea fogs are listed without points.
- [ ] Whitney's guide passages read cleanly though they come from an OCR scan.

### H05: Pacific Northwest

- [ ] Under Pacific Northwest, 2 new Pro journeys: The Canoe and the Saddle: over Naches Pass to The Dalles, and The First Ascent of Mount Rainier.
- [ ] Winthrop's line runs by water from Port Townsend through the Tacoma Narrows to Nisqually, then overland over Naches Pass, by Wenas and the Ahtanum mission to The Dalles; its four sections can be picked.
- [ ] Winthrop's unplaced stops (the beach supper, the Klickitat camp, Montgomery's, the road-makers, Sowee's prairie, McClellan's camp, the storm night) are listed without points, in order.
- [ ] The Rainier journey runs from the Tatoosh to the camp above Sluiskin Falls, then past Camp Muir and Gibraltar to Point Success and the crater; its walk-it-today route ends at the Stevens-Van Trump monument.
- [ ] Winthrop's passages read cleanly though they come from an OCR scan.

### H06: Southwest and the Grand Canyon

- [ ] Under Southwest, 3 new Pro journeys: Powell's First Voyage down the Green and Colorado, Grand View and the Old Hance Trail, and A Tramp Across the Continent.
- [ ] Powell's line follows the Green from Wyoming to the confluence and the Colorado through Glen, Marble and Grand canyons to the Virgin; its four sections can be picked, and the unplaced names (Ashley's inscription, Cataract, Music Temple, Glen Canyon, Marble Canyon, the Great Unknown) are listed in order.
- [ ] The Hance journey goes from the Grand View Hotel down to Horseshoe Mesa, across to the river at Red Canyon and back up to the rim.
- [ ] Lummis's walk runs from Cincinnati to Los Angeles in five sections, each pickable; the long map zooms out to the whole country and back in to a section.
- [ ] Lummis's passages read cleanly though they come from an OCR scan.

### H07: Alaska and Arctic Wilderness

- [ ] Under Alaska and Arctic Wilderness (and John Muir, for the two Muir journeys), 3 new Pro journeys: Muir Finds Glacier Bay, Alone on the Muir Glacier, and The First Ascent of Denali.
- [ ] On the Glacier Bay journeys, dashed blue lines across the inlets show the old ice fronts (1879 and 1794; 1890 on the sled trip), over today's map, and they're easy to tell apart from the journey's own line.
- [ ] The journey page has a "Then and now" card before the sections, naming each line and saying where it comes from; journeys without then lines don't show it.
- [ ] An older app (format 2 without then lines) still opens the journeys file and shows the journeys without the blue lines.
- [ ] Stuck's journey runs from Nenana to the Kantishna, up Cache Creek and the Muldrow Glacier to the summit, and back by the rivers to Tanana; its four sections can be picked, and the unplaced stops (round the first bend, Ascension Day, the Grand Basin, the Te Deum, down the mountain) are listed in order.
- [ ] The Muir Glacier sled trip draws only the start, the Nunataks and the return, and lists its unplaced camps in order.

### H08: Historic Overland and Pioneer Trails

- [ ] Under Historic Overland and Pioneer Trails, 5 new Pro journeys: Parkman's Summer on the Oregon Trail, Ezra Meeker Crosses to Oregon, Ezra Meeker Marks the Old Trail, Gregg's Last Return on the Santa Fe Trail, and Nuttall's Year in the Arkansa Territory (also under Great Plains, Midwest and Great Lakes).
- [ ] The lines along the Oregon and Santa Fe trails follow the trails' curves up the Platte, the Sweetwater, the Snake and the Arkansas, not straight lines between stops.
- [ ] Parkman's loop goes out up the Platte and back down the Arkansas; its four sections can be picked.
- [ ] Meeker's two journeys each name the other, and the 1906 one runs from The Dalles all the way to Washington, D.C., in four sections.
- [ ] Gregg's line takes the Cimarron Route, past Middle Spring, not the Mountain Route by Bent's Fort.
- [ ] Nuttall's journey shows the Red River trip and the Grand River trip as side trips from the river, and lists the August and September land journey as unplaced stops.
- [ ] First aid no longer shows the "Draft: not medically reviewed" banner in a debug build (the EMT sign-off, Dec 14).

### H09: Early American Exploration Expeditions

- [ ] Under Early American Exploration Expeditions, 9 new Pro journeys: six for Lewis and Clark (Up the Missouri, To the Pacific, Homeward over the Mountains, Lewis's Return by the Marias, Clark's Return by the Yellowstone, Down to St. Louis) and three for Long's 1820 expedition (Up the Platte to the Mountains, Pikes Peak and the Arkansas, Down the Canadian).
- [ ] Lewis and Clark: a stop for every camp; the big journeys open quickly and scroll smoothly (To the Pacific has 208 stops), and each section can be picked.
- [ ] The Lewis and Clark lines follow the rivers' curves, not straight lines between camps, and Lewis's and Clark's 1806 journeys meet again on the Missouri on August 12.
- [ ] On split days in 1805 (the Great Falls, the Three Forks, Lemhi Pass), the other captain's camp is in the list without a dot on the map.
- [ ] The v1 Lolo Trail journey is still there and unchanged.
- [ ] Long: the Pikes Peak journey has a stop on the summit dated July 14, 1820, and the Canadian journey lists its unplaced stops without dots.
- [ ] Each journey's page credits Bergantino's campsites and the NPS route line (Lewis and Clark) or says the camps are approximate (Long).

### H10: Great Plains, Midwest and Great Lakes

- [ ] Under Great Plains, Midwest and Great Lakes, 2 new Pro journeys: Twain Goes Back to the River (also under the South) and Muir's Wisconsin Boyhood (also under John Muir).
- [ ] Twain's line follows the Mississippi's bends from St. Louis down to New Orleans, back up, and on to St. Paul, in four sections; its stops are dated by month.
- [ ] Muir's journey lists Scotland and Buffalo as unplaced stops, starts its line at Milwaukee, and its walk today is John Muir Memorial County Park.
- [ ] The Twain journey's page credits Natural Earth for the river line.

### H11: Southern United States and Florida

- [ ] Under the South, 4 new Pro journeys: Bartram in Florida, 1774; Bartram in the Cherokee Mountains, 1776; Bartram to the Creeks, Mobile and the Mississippi; and Olmsted Across Texas, 1854.
- [ ] The Bartram lines are all marked approximate, with reasons, and dated by year or month.
- [ ] Each journey has a walk today: Paynes Prairie, the Bartram Trail, Pensacola's old town and Nacogdoches.
- [ ] The Olmsted journey's notes explain that he was a critic of slavery and that the text is the 1861 Cotton Kingdom.

### H12: Hawaii

- [ ] Under Hawaii, 5 new Pro journeys: Bird Rides to Kīlauea, 1873; Bird's Ride to Waipiʻo, 1873; Bird Climbs Mauna Loa, 1873; Twain from Kona to Kīlauea, 1866; and Twain on Haleakalā, 1866.
- [ ] Hawaiian names show their ʻokina and kahakō (Kīlauea, Halemaʻumaʻu, Waipiʻo, Mokuʻāweoweo, ʻĀinapō, Pā Kaʻoao) on the list, the journey pages and the map.
- [ ] Bird's Mauna Loa line follows the ʻĀinapō Trail up to the rim of Mokuʻāweoweo, and the page credits OpenStreetMap for it.
- [ ] Waipiʻo's walk today is the lookout only, and its note says the valley road is closed to visitors and the floor is private land.
- [ ] Each walk today that touches a sacred place (Halemaʻumaʻu, the puʻuhonua, Haleakalā's summit, Mauna Loa) says so, and none goes onto the Kīlauea caldera floor.
- [ ] Each journey's notes say how the author wrote about Hawaiians, and unplaced stops (the Scotchman's gulch, Kaʻū, the ride round the island, the midnight fire-fountain, the sunrise) are listed without dots.

### H13: Camping, Tramping and General Wilderness Travel

- [ ] A new category, "Camping, Tramping and General Wilderness Travel", lists six journeys: White's Pack Trip from the Coast to the High Sierra and Nessmuk's Cruise in the Susan Nipper, 1881 (both new and Pro), and the four journeys with "How they did it" passages: Bird on Longs Peak (free), Thoreau's Allagash, Burroughs in the Adirondacks and King's true Whitney.
- [ ] White's journey runs from the Cold Spring trailhead above Santa Barbara over Madulce to the Cuyama, with "The Inferno" listed without a dot, then from Glacier Point south to Monache Meadows; its two sections (The Coast Ranges, The High Sierra) each show their part of the line. The notes say the Tenderfoot is a composite and the book gives no year.
- [ ] Nessmuk's journey runs from Old Forge up the Fulton Chain to Raquette Lake and on to Long Lake, and back; the line out is dashed and the way back dotted. Its walk today, the Bald Mountain fire tower trail, saves as a route.
- [ ] On Bird's Longs Peak page (free account), a "How they did it" card after the stops shows the Beards' passage on a woman's outfit, with "Lina Beard and Adelia Belle Beard, On the Trail: An Outdoor Book for Girls (1915), ch. IV" and the line saying it's history, not advice.
- [ ] Journeys without passages (most of them) show no "How they did it" card.
- [ ] An app from before H13 still reads the new journeys file (it skips the passages).

### H14, part 1: Historic routes

- [ ] "Historic Routes" lists the journeys that follow a route on the list (Oregon and Santa Fe Trails, Lewis and Clark, Muir, Lummis, Bartram, Powell, Washburn, Long, and the Rainier, Whitney, Katahdin, Denali and Grand Canyon ascents), and each still shows under its own category too.
- [ ] New Pro journey, Twain by Overland Stage, 1861: 16 stops from St. Joseph to Carson City dated by days out, with "HERE HE COMES!" and the Great American Desert listed without dots; three sections (Across the plains, Over the Rockies to Salt Lake, The Great Basin), the line dashed along the Pony Express trail.
- [ ] Its walk today, Mormon Flat to Big Mountain Pass, saves as a route.

### H14, part 2: Historic routes

- [ ] Six new Pro journeys, each listed under Historic Routes and its other categories:
  - Bryant to California, 1846: 13 stops from Independence to Sutter's Fort, dashed along the California Trail line, the Hastings Cutoff and the Truckee route; the last stretch to Sutter's is dotted (approximate).
  - Stuck to the Iditarod, 1911: 11 stops, with Denali and Dishkaket listed without dots; the stretch from Nikolai to Iditarod City is dashed along the Iditarod Trail line, the rest dotted.
  - Boone into Kentucke, 1769–1775: 10 stops, all dotted; "Taken prisoner" listed without a dot; two sections.
  - Gregg up the Canadian, 1839: 8 stops from Van Buren to Santa Fé, all dotted.
  - Pike to the Rio Grande, 1806–1807: 8 stops; dashed down El Camino Real from Santa Fe to Paso del Norte (the last stop is just across the border).
  - Frémont over the Sierra in winter, 1844: 5 stops from Pyramid Lake to Sutter's Fort, all dotted.
- [ ] Each one's walk today saves as a route: Around Independence Rock, McGrath to Takotna, Pilot Knob, the Plaza to the hill above Santa Fe, High Dune, and Carson Pass to Frog Lake.
- [ ] On Free, each shows its summary and the Pro card; the book titles fit on two lines or fewer.

### H15: Periodicals and government reports

- [ ] "Periodicals and Government Publications" lists three new Pro journeys, each also under its region:
  - The Browns in the High Sierra, 1896 (Sierra Club Bulletin): 9 stops from Sanger to the Kings River canyon, all dotted; Crag Ericsson, Mount Stanford and Mount Clarence King on their summits.
  - Mt. Hood to Mt. Jefferson on Foot, 1915 (Mazama): 7 stops from Government Camp to Pamelia Lake, dated August 7–12.
  - The First Winter Night at Madison Spring Hut, 1889 (Appalachia): 7 stops, the line solid (high confidence) up Durand Ridge, to Adams and Madison and back.
- [ ] The source line on each names the periodical, the volume and the article's author.
- [ ] Walks today save as routes: Onion Valley to Kearsarge Pass, to Pamelia Lake, and the Air Line to Madison Spring Hut.

## Version 2: data sessions (D01–) 🌊

### D01: Tides for coastal hikes

Needs the tide file on our map host (the owner runs `python tools/mapbuild/tides.py --publish`), or, on a debug build, `work/tides/tides-*.json.gz` copied into the app's `files/tides/tides.json.gz`.

- [ ] The Lost Coast Trail's page has a Tides card listing its three tide zones in order: Punta Gorda (below 6 ft), Sea Lion Gulch to Randall Creek (below 2.5 ft) and Miller Flat to Gitchell Creek (below 3 ft), each with "Tides at Shelter Cove, CA", its distance and "Pacific Standard Time".
- [ ] Each zone shows "Passable below 2.5 ft: 6:10 AM–9:40 AM" style daylight windows, or "No daylight window below 2.5 ft this day" in red. The two long zones say about 3–4 h at 1 mph, the BLM's planning pace, and a window shorter than that isn't offered as a way through.
- [ ] The windows match NOAA's Shelter Cove predictions for the same day (tidesandcurrents.noaa.gov, station 9418024, feet, MLLW, LST/LDT): the times the tide crosses each height to within about 10 minutes.
- [ ] The Olympic coast: Rialto Beach to Shi Shi (Olymic Coast North in OpenStreetMap) shows the seven North Coast restrictions on La Push (5, 4 at Cape Johnson, 5.5, 6, 5, 4 south of the Ozette River, and 4 from Point of the Arches to Seafield Creek); Hoh River to Third Beach shows the cove south of Third Beach (4.5 ft), Scott Creek to Strawberry Point (4 ft) and Diamond Rock (2 ft). Their windows match NOAA's La Push (9442396).
- [ ] ‹ and › step through the days, today to two weeks ahead; a past trip's date isn't offered.
- [ ] A trail that starts within 5 km of a tide station but has no tide zone (a beach walk) shows only "Tides at …" and the day's highs and lows. A trail inland shows no Tides card.
- [ ] Before the tide file is on the phone, a trail with tide zones says the predictions download once with signal; with signal, the card fills in on the next visit.
- [ ] Flight mode, after the file has come once: the card, the windows and the highs and lows all still show, for any day.
- [ ] Good today on the Lost Coast lists each zone: a note with its windows, or, with no daylight window long enough, a reason against the day ("Check first").
- [ ] A planned route along the Lost Coast lists the zones among its difficult sections ("Tide-limited: passable below 2.5 ft (Sea Lion Gulch to Randall Creek). Today in daylight: …"), and following it announces "A stretch passable only at low tide" ahead of each zone.
- [ ] Splitting that route into days: each day lists its own tide zones under its stats.
- [ ] Downloading an offline area fetches the tide file too.
- [ ] Metric units: heights show metres with feet in brackets (the land managers give feet).
- [ ] The tide build left out the stations NOAA can't be matched at (work/tides/check.json lists every station; Anchorage is one).
- [ ] Actions → Yearly tides → Run workflow (or its January run) ends green with "Published tides/v1/tides-<date>.json.gz", and its tides-check artifact lists each station. If NOAA blocked it part-way it fails with "Not published: … NOAA may have blocked the run" and the live file is unchanged.

### D02: More place names from GNIS

Needs a Colorado trail file built with `--gnis` (`python tools/mapbuild/trails.py CO --gnis`), published, or on a debug build served from this computer (`RIDGELINE_MAP_BASE_URL=http://localhost:8765` and `adb reverse tcp:8765 tcp:8765`).

- [ ] `python tools/mapbuild/gnis.py CO` prints the pilot's table (in OSM, named, for review, added) and writes `work/gnis/review-CO.csv`.
- [ ] In flight mode, search finds **Curie Spring** (a spring OSM lacks, west of Boulder): its sheet says "Source: USGS GNIS (public domain), not on OpenStreetMap", has the water notes, and Water reports still offers "Report water here".
- [ ] In flight mode, search finds **Woodland Mountain** (a summit OSM lacks), and Horizons labels it like any other peak.
- [ ] Searching **Browns Hills** finds Basaltic Hills, whose sheet says "Also called Browns Hills, Basalte Hill". No alternate name is a former slur (BGN's replaced names, e.g. Petite Tetons' old name, never shows).
- [ ] **Missouri Falls** shows the waterfall symbol and **Chapin Pass** the pass symbol; both turn on with the Views chip.
- [ ] An OSM place keeps "From OpenStreetMap contributors"; an unnamed OSM spring or waterfall that took a GNIS name says "name from USGS GNIS".
- [ ] An older trail file (no alt_names, no waterfalls or passes) still installs and searches as before.
- [ ] Upgrading from the last release keeps saved places, recordings and trails (database 23 to 24 adds a column).
- [ ] After the next monthly rebuild (`trails.py --all --gnis`), another state's GNIS-only spring is found offline the same way, and the build log has a "GNIS:" line for each state (a state whose gazetteer couldn't be fetched says so and still builds).

### D03: Guardian (alerts where you are)

Guardian Lite, in Settings → Guardian. It's off by default. On a phone, check with location "Allow all the time"; the emulator can be moved with `adb emu geo fix <lon> <lat>`. Live tests need a place with something active: the NWS's active alerts (weather.gov) and NIFC's current perimeters show where.

- [ ] Settings lists **Guardian** after Navigation and alerts. Its page starts with what Guardian does and, in bold, "Guardian isn't an official evacuation warning. Follow local authorities and emergency alerts". The switch is off.
- [ ] Turning it on asks for notifications (Android 13+), then location if it isn't allowed, then explains "Location all the time" before Android's own screen. Choosing "Allow all the time" there removes the red note; refusing leaves "Location is allowed only while the app is open, so Guardian watches the last place the app knew" with an "Allow all the time" button. Refused for good, the button opens the app's settings page.
- [ ] Right after turning it on, "Near you now" fills in: "Checked at …, for where you were at …" and what's active, or "Nothing active near you". Nothing is notified for what was already there.
- [ ] The area is 10 or 25 miles (25 at first); metric units show 16 and 40 km. Each of the five kinds can be switched off, and is then not checked.
- [ ] **A warning:** with Guardian on somewhere quiet, move into an area with an active Red Flag Warning, Fire Weather Watch or Flash Flood Warning and tap Check now (or wait for the hourly check): one notification, "Red Flag Warning near you", with the NWS headline and the "not an official evacuation warning" line. Checking again doesn't repeat it, nor does the NWS's update of the same alert; a Fire Weather Watch upgraded to a Red Flag Warning is told.
- [ ] **A fire:** move to within the area of an active wildfire (not a prescribed burn): one notification, "New fire within 25 miles: <name>", with its acres and containment. It's told again only as "<name> is growing", once it's a quarter larger and 100 acres more.
- [ ] **Nothing from outside:** with the 10-mile area, a fire 15 miles away isn't notified or listed; at 25 miles it is.
- [ ] New satellite hotspots in the area that aren't at a mapped fire or burn give one notification with how many; low-confidence and older-than-a-day detections don't.
- [ ] Unhealthy air (AirNow, red or worse) where you are gives "Air quality is Unhealthy where you are"; the same again only if it gets worse or after 12 hours.
- [ ] A river gauge in the area at minor flooding or worse (NOAA's water.noaa.gov map) gives "<gauge> is above flood stage"; again only if it rises a category.
- [ ] Tapping a Guardian notification opens Settings → Guardian.
- [ ] With two Guardian alerts and another of the app's notifications showing (such as a recording), Guardian's alerts are grouped on their own under "2 Guardian alerts near you", and tapping the group or either alert opens Settings → Guardian, not the Record tab.
- [ ] In flight mode, Check now lists the feeds it couldn't reach ("Couldn't reach this time: …") and keeps what it last knew; nothing is notified twice when signal is back.
- [ ] Turning Guardian off stops the hourly check (`adb shell dumpsys jobscheduler | grep -i guardian` shows nothing) and clears the list; on again starts afresh.
- [ ] **The cost of a day, on a phone** (owner): Guardian on, location all the time, a normal day with the app closed. Then `adb shell dumpsys batterystats --charged com.jamesellette.trailmaster` (or Settings → Battery → app usage) for battery, and the page's "Today: N checks, X of data" line for data. Expect about 24 checks and well under 1 MB on a quiet day; the national FIRMS hotspot file (every 3 hours) is most of it, more in fire season. Record both in the build sheet's D03 notes.
- [ ] Unit tests: `GuardianTest` (rules), `GuardianSourcesTest` (feeds), `GuardianWatchTest` (a test warning and a test fire each notify once, nothing from outside).

## Tab switching

- [ ] Tapping between Plan, Record, Offline and Profile switches at once, with no fade.
- [ ] Opening a page from a tab (a trail, a journey, settings) still fades in, quickly.
- [ ] Pan and zoom the Explore map, go to another tab and come back: the map is where you left it, with the same layers, and doesn't reload its style.
- [ ] After coming back to Explore, tapping a trail still opens its card, and long-press and drag still work.
- [ ] The map isn't blank or frozen after the app has been in the background and brought back on another tab.
- [ ] Coming back to Explore shows the whole map in the first frame: no black or empty map first, and nothing of the tab you left showing over it (Dec 15: about 0.25 s to the map and 0.45 s to the buttons on the emulator, against 1.2–1.4 s before).
- [ ] On Plan, Record, Offline and Profile no map shows behind the screen: a plain background, as before.
- [ ] With another tab showing for a minute, the app uses next to no CPU (the map is stopped: no compass arrow animating behind the cover); on a real phone, battery use with the app open on Plan is no higher than before.
- [ ] Back from a page opened from Explore (a trail), the map is still where it was; pages opened from other tabs still fade in over their tab.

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
- [ ] The Outdoors map on the Galaxy Watch9 (it shows and looks right, owner Dec 12): offline from a downloaded area, and what it costs the watch's battery with it on and off (24F)
- [ ] Returning to the Explore tab feels instant on a real phone (about 0.25 s to the map on the emulator)
