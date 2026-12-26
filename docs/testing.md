# Ridgeline GPS: Outdoors — retest checklist

Every check made on each session's APK, from Session 1 to now, as a list to work through on a phone. It comes from the build sheet's "Done when", "Checked on the emulator" and "Checked on the owner's phone" notes. Each session adds its checks here when it's built; future/gated checks are listed separately.

## How to use it

- Install the latest debug APK (and, for the watch sections, the watch APK), then go top to bottom. Tick a box when it passes; when one fails, note what happened under it and carry on.
- **✈** means do it in flight mode (Wi-Fi and mobile data off). **⌚** needs the Galaxy Watch9. **👥** needs a second phone or a second account. **⭐** needs a Pro account (the owner's account has Pro). **🌐** is on the website.
- Most checks name the place they were first tested (Boulder, CO). They work anywhere: download Colorado in the Offline tab first, or use an equivalent trail near you.
- Before starting: sign in, and in the Offline tab download Colorado's trails and a map area around Boulder (Topo, Outdoors, Historic and Elevation, zoom 10–16).
- **Owner / rollout** means a publication, account, device or store check still needs you; an emulator check does not replace it. **Future / gated** means don't run it until its feature or prerequisite is available. Existing `[x]` entries are retained; don't mistake them for a real-device pass when the build sheet says emulator-only.
- This list covers the build sheet's owner checks and the website's current planner, not just Android unit tests. The [build sheet](../Ridgeline%20GPS%20%E2%80%94%20Android%20Build%20Sheet.md) remains the source for implementation status and deferred work.
- Quick links: [website planner](#website-planner-checks) · [historical journeys](#historical-journey-checks) · [release checks](#release-checks) · [Guardian device checks](#guardian-device-checks) · [future/gated checks](#future-checks).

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
- [ ] Cold-start "Open with" from a file manager while the app is not running: it opens the import screen, not Explore. Repeat after force-stopping the app.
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
- [ ] Repeat fast drags and scrolling; if the whole app goes blank with idle threads and no crash, record the device, build and steps for Session 25.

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
- [ ] After publishing the calibrated routes file, spot-check the PCT, AT, CDT and JMT against their landmarks and confirm their credits. The Long Trail and the new L1 routes still keep approximate miles hidden; don't expect those to show.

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
- [ ] Repeat the background recording and force-stop tests on Samsung; also on Xiaomi and OnePlus if available, since they can kill services. Keep a separate note for battery and for any lost track.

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
- [ ] **Owner:** before a real Strava test, confirm the API app and deployed sign-in Worker; see the build sheet's Session 19B setup. Test with a real account and a real strap, not just the debug provider.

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
- [ ] On a real phone with a lock screen, check that the screen wakes before a cue, the spoken cue is audible in a pocket and the double buzz is felt.

### Session 21A: Weather, alerts and freshness

- [ ] A trail page shows the NWS forecast, any active alerts, sunrise and sunset (in the trail's time zone) and UV.
- [ ] ✈ Refresh says "No signal: showing what was saved", with the forecast's age; old alerts say "Alerts unavailable: last checked … ago", never "no alerts".
- [ ] The Record tab's Environment panel shows the weather where you are, the sun and UV, and the pressure trend.
- [ ] **On a real afternoon:** the barometer trend builds and warns of falling pressure.

### Session 21B: Fire, snow, water and radar

- [ ] Map layers: radar (the loop plays, with times), snow cover (with its date), snow depth, wildfires and avalanche zones, each with its credit.
- [ ] Satellite layer removed (Dec 20): it's gone from Map layers and the map credits, a map that had it on opens normally without it, and Aerial still works.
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
- [ ] Security fixes (Dec 20): a fourth plan while three are still waiting, or an eleventh in a day, shows "Too many tries"; checking in or cancelling one lets the next through. `npm test` in `supabase/tests` covers these and a plan whose return time has passed.

### Session 22B: Profile and first-launch sign-in

- [ ] A new install offers sign-in (Google or an email code) after the welcome screen, with "Continue without an account".
- [ ] Set a name and profile picture; 👥 sign in on another phone and they're there.
- [ ] Check that skipping sign-in works in flight mode; save name, bio and picture, then sign out and back in. Verify Pro/Lifetime and body-stat sync to a second install; deleting the account removes the picture.
- [ ] On an unlisted path, "Plan a hike from here" follows the tapped path rather than going out to a road; confirm trail files update overnight on Wi-Fi.

### Session 22C: Trail name suggestions

- [ ] "Name this trail" on an unnamed trail, and "Suggest a name change" on a named one, send a suggestion.
- [ ] (Owner) the suggestion shows up in the review sheet.
- [ ] Signed out: either button asks for sign-in. Send a suggestion with a photo and check "waiting for review"; the 21st suggestion that day is refused. In the owner review tool, pull, accept or decline and apply it; after publication check the trail page and resulting name.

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
- [ ] On Free, check the 100-hike and 100-route caps and the waiting count; ⭐ Pro has no cap. A local edit and a cloud edit are not silently lost; a deletion reaches the other phone. A lapsed Pro stops syncing excess items without deleting them from the phone.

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

### Session 24F: The Outdoors map on the watch ⌚

- [ ] On the Galaxy Watch9, follow a route in a downloaded Outdoors area with the phone in airplane mode (Bluetooth on). The map shows contours, hillshade, trails, roads, water and names under the route, and moves as you walk.
- [ ] Check zoom in/out, turning the map and route/track/position alignment; the route has a dark outline and “© OpenStreetMap” appears.
- [ ] Outside a downloaded area, in flight mode, the watch says to download it on the phone. Turn “Map on your watch” off: the watch stops requesting pictures and the phone stops drawing them.
- [ ] Check that the picture is requested only while the watch map is visible and that battery use is acceptable during a real hike; the emulator couldn't check this.

### Sessions M1–M3: Ridgeline's own map data

#### Session M1: Snow today

- [ ] **Owner:** run the snow workflow once if not published. On a Colorado trail in spring, compare snow-covered miles and deepest depth with SNOTEL and SNODAS at three points; Good Today says “Snow on 3.2 mi” or the measured equivalent. Repeat in flight mode after a refresh.

#### Session M2: Fire history

- [ ] **Owner:** publish the burns overlay if not published (`gh workflow run burns-monthly.yml`). On a phone, Cameron Peak, East Troublesome and Hayman show the right years; a trail through Cameron Peak gives its crossed miles. Check tap details and an area download offline.

#### Session M3: Night sky

- [ ] The Colorado overlay shows Great Sand Dunes and the West Elks as darkest and the Front Range cities as brightest; a campsite shows its band and tonight's moon phase/rise/set. Repeat after a restart in flight mode; the data is an estimate, not a sky measurement.

### Session L1: More US long-distance routes

- [ ] **Owner:** publish the routes file by the next monthly rebuild if not published; on a phone, measure installation of the 3.8 MB file (54 routes) in Offline.
- [ ] Search Colorado Trail and North Country Trail: each opens with sections, a profile and towns. The Boundary Trail runs from the Hummocks to Council Bluff.
- [ ] Check the Western Rim Trail and a group-B route with known gaps (for example Sky Islands Traverse); gaps are shown, not joined into a false route. New routes keep approximate miles hidden.

## Website and server (W1–W6) 🌐

### W1: Product site and the rename

- [ ] ridgelinegps.com shows the site; `www.` goes to it; the privacy page is current (Horizons under "What stays on your device", effective Dec 12, 2026).
- [ ] The app is named "Ridgeline GPS: Outdoors" with the new icon.

### W2: Trip report pages

- [ ] On a hike's page, Share trip report → Picture, Link (opens for someone without the app) and ⭐ Page with photos.
- [ ] A Page can be deleted, and hides after 3 problem reports.

### W3: Photo backup ⭐

- [ ] Settings → Backup and sync → Photo backup: photos back up on Wi-Fi; "N of M backed up" and space used; delete backed-up photos.
- [ ] With Pro, reinstall or use a second phone: photos return for synced hikes. Check mobile-data opt-in, the 10 GB cap and that a deletion reaches the other phone; Free sees what Pro adds, not an upload.

### W4: Your account on the web

- [ ] Sign in at ridgelinegps.com/account (email code or Google): Free shows name, picture, totals and the Done list; ⭐ Pro shows hikes with maps, timelines and photos, routes, lists and Your map.
- [ ] Keep the session for this tab or for the computer; signing out here does not sign out a phone. A signed-out visitor cannot read member data. Check a synced hike's map gaps, timeline and photos, plus miles/kilometres.

### W5A: Public profiles and the board

- [ ] /community: post with photos, vote, reply; the owner's tools under Manage.
- [ ] Turn on a public profile with chosen totals; it shows at /u/….
- [ ] Security fixes (Dec 20): the public profile's picture still shows at /u/… after the fix is deployed; removing and re-adding the picture in the app still works.
- [ ] The app's Settings → Help → Send feedback opens the board with the app version.
- [ ] Verify public-profile totals are opt-in, blocked members and moderation work, and a report hides a post after three reports. Staff controls can hide, lock, merge or ban; ordinary members cannot.

### W5B: Messages between members 👥

- [ ] Turn messages on (18+); a first message arrives as a request to accept, ignore or block.
- [ ] Conversations update; delete a message and a conversation; report and block.
- [ ] Check a first-message request, acceptance/ignore/block, reply-email opt-in and that messages stay private to participants.

### W6: Historical journeys on R2

- [ ] Historical Hikes and Treks shows the journeys at once, offline too; a newer published file arrives without an app update.

<a id="website-planner-checks"></a>
### Website redesign and Session X5: public map and browser planner 🌐

- [ ] On desktop and phone widths: the homepage shows the live Outdoors preview; open the map and confirm Trails is enabled, the map loads, and navigation/links fit without a horizontal scroll.
- [ ] Search a named trail by state, try nearby search and each trail filter (difficulty, type, distance and gain). Open a profile, check its facts, trail geometry and source, and use a share link; invalid searches stay explicit.
- [ ] On `/map`, toggle hillshade and hiker-place categories, inspect a place and retry a failed terrain request. The map remains usable without hillshade; layer settings and coordinates survive a shared URL.
- [ ] On `/map`, `/plan`, `/guardian`, trail profiles and guide maps, use the icon-only Locate me target and the share arrow. Locate me asks only when clicked; denial leaves the current view unchanged. Share copies the current map center and zoom, and opening it restores that view. The US reset button is absent.
- [ ] On `/plan`, add, drag and remove waypoints; undo/redo and clear; import/export GPX; confirm a route draft survives reload. Check that the waypoint label and remove button remain distinct on phone width.
- [ ] Verify elevation gain/loss, chart keyboard/pointer inspection and moving time at Relaxed, Average and Brisk; if terrain is unavailable, the flat-ground estimate is labelled and planning still works.
- [ ] 👥 ⭐ Save a manual route, reopen it from My synced routes, edit it and sync it to a second phone with sync on. Check that distance and climb agree and the route opens in flight mode after downloading it. A routed or staged phone route opens as a manual copy, leaving the original unchanged.
- [ ] Free/signed-out users can still use the manual planner and GPX; website BRouter snapping is a separate Pro-only, future-gated check below.
- [ ] 🌐 Open `/guides`: search for Appalachian, PCT and John Muir; open a long-trail guide and check its sections, map, gaps, towns and GPX download. The sitemap should list guide URLs.
- [ ] 🌐 Open `/historical`: search for Muir, open a Free journey and check its source, map, stops and walk-today notes. A Pro journey shows a preview only; ⭐ sign in with Pro to see its full map and stops, then download walk-today waypoints (not a routed track).

### Public Guardian hazard dashboard 🌐

- [ ] Open `/guardian` without an account; check that it is separate from `/admin/guardian`. Choose a place or coordinates and use location permission; NWS and NIFC each show their own status and failures never imply an all-clear.
- [ ] Check weather, flood and fire filters, select an alert or fire, and follow its official source. An alert without a polygon is an area advisory; a wildfire point is not a perimeter.
- [ ] From `/plan`, use “Check hazards for this route”; confirm the local draft is drawn, only coarse sample areas are checked, and a long route is marked incomplete. No route is uploaded or stored and no notification is sent.

<a id="historical-journey-checks"></a>
## Version 2: Historical Hikes (H01–H15) ⭐

The build sheet calls for owner review on a Pro account, then build/publish. On each entry below, open it in the app, inspect placed/unplaced stops and confidence tiers, read the source/notes and try “Walk it today” where access is allowed. Check that Free sees the Pro label and summary but not the full map/stops/route; the original nine v1 journeys stay Free. These checks do not mean every deferred work is scheduled.

#### Session H01: John Muir
- [ ] Review 11 Pro journeys, including Mount Ritter, Tenaya Canyon/Clouds Rest and the Shasta ascents. A restricted Tenaya Canyon route must not be offered as a walk today.

#### Session H02: Appalachians and East
- [ ] Review 10 Pro journeys, including Chesuncook, Allegash, Cape Cod, Crawford Path and Slide Mountain; a section without placed end stops must not draw a false line.

#### Session H03: Rockies / Divide
- [ ] Review five Pro journeys, including Bird's Colorado ride, Mills's snowshoe crossing, the Astorians, Russell's Yellowstone hunt and Roosevelt's Yellowstone camp.

#### Session H04: California / Sierra
- [ ] Review four Pro journeys, including King's two Whitney attempts, the 1869 Mariposa Trail and Stevenson's Mount St. Helena.

#### Session H05: Pacific Northwest
- [ ] Review two Pro journeys: Winthrop across Naches Pass and the 1870 Rainier ascent.

#### Session H06: Southwest / Grand Canyon
- [ ] Review three Pro journeys: Powell's river voyage, the old Hance Trail and Lummis's tramp; check approximate river lines and section dates.

#### Session H07: Alaska
- [ ] Review three Pro journeys and the blue 1879/1794/1890 Glacier Bay ice fronts against today's map; unplaced camps stay unplaced.

#### Session H08: Overland / pioneers
- [ ] Review five Pro journeys, including both Meeker trips, Gregg and Nuttall; each Meeker page links to the other.

#### Session H09: Exploration
- [ ] Review nine Pro journeys, including Lewis and Clark's 506 camps and Long's 1820 Pikes Peak ascent; check merged camps, unplaced stops and approximate lines. The Bergantino campsite layer's licence remains an unresolved permissions check.

#### Session H10: Great Plains / Midwest / Great Lakes
- [ ] Review Twain's 1882 river trip and Muir's Wisconsin boyhood, including approximate/unplaced details.

#### Session H11: South / Florida
- [ ] Review four Pro journeys, including Bartram and Olmsted; check the slavery context and that no cruel scenes are quoted.

#### Session H12: Hawaii
- [ ] Review five Pro journeys, Hawaiian diacritics, and the Waipiʻo and Mauna Loa access notes. The closed valley road and sacred/restricted places must not become walk-today routes.

#### Session H13: Camping / tramping
- [ ] Review White's Sierra pack trip and Nessmuk's canoe cruise; check the history-not-advice “How they did it” card, including Bird's free Longs Peak page.

#### Session H14: Historic routes
- [ ] Review the Pony Express and six part-two Pro journeys; 26 of 58 routes are mapped. Trail of Tears and Nez Perce memorials remain on hold; don't expect them to be published.

#### Session H15: Periodicals / government reports
- [ ] Review the three Pro journeys (Sierra Club Bulletin, Mazama and Appalachia), their source notes and walk-today routes.

- [ ] **Owner:** publish the reviewed journey sets and verify an older app still receives only Free journeys, while a Pro account receives the full file without an app update.

## Version 2: new data and Guardian (D01–D07A)

### Session D01: Tides for coastal hikes ✈

- [ ] **Owner:** publish the tide file if needed. On Lost Coast and Olympic coast trails, compare the selected day's windows with NOAA and the land-manager guidance; a window shorter than the walk is not offered.
- [ ] In flight mode, check the tide card, its station/time zone, split-route days, Good Today and difficult-section warnings. A tsunami warning should appear above tide times; failed checks must leave offline predictions available.

### Session D02: GNIS place names ✈

- [ ] In Colorado, download the rebuilt catalog and find Curie Spring and Woodland Mountain; “Browns Hills” finds Basaltic Hills. Check “Source: USGS GNIS” and that springs retain water reports.
- [ ] Confirm GNIS-only summits reach Horizons, alternate names are searchable, and a pre-D02 app is not offered the incompatible file without an app update. The owner publishes the monthly rebuild if not already published.

### Session D03: Guardian Lite — local warnings

- [ ] With Guardian enabled, use a synthetic NWS warning and fire inside the chosen 10/25-mile area: one notification each; outside events are silent, and rechecks don't duplicate them. Check the disclaimer and that a notification opens Settings → Guardian.
- [ ] Test baseline-on/turn-off, 10 vs 25 miles, a failed source and recovery; permission refusal shows a clear note. Keep operating-system emergency alerts on; Guardian is not an official evacuation warning.
- [ ] **Owner:** measure a full day on a phone, including signal loss and battery/data use; compare the counter with the build sheet's emulator estimate. Complete Play's background-location declaration and the demo video.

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
- [ ] **Owner:** publish the first hosted catalog when ready, then run this checklist on a real phone, including a fresh install and a changed catalog; emulator integrity checks are not a replacement.

### Session X1: Forest Service roads and trails

- [ ] Map layers has "Forest roads and trails" with its preview; turning it on adds "USFS" to the credit line.
- [ ] In Pike National Forest near Devils Head (CO), Rampart Range Road is a solid brown line numbered 300 from zoom 12, Jackson Creek Road a dashed one numbered 502 (high-clearance only), and Forest Service trails slate dashes with their numbers.
- [ ] Tapping the road to Devils Head campground shows "Forest Road 300.O", "Devils Head Th/cg", "Maintained for: Passenger cars", "Surface: Dirt", the MVUM note and the credit.
- [ ] Tapping a Forest Service trail away from the app's own trail lines shows "Forest Trail <number>", its name and the ranger district note. The Devils Head spur is 679.A on the map and on its trail page.
- [ ] Spot check in a second forest (outside Colorado): a forest road number on the map matches the sign or the forest's map.
- [ ] Download an area with the layer on, then flight mode: the roads, trails and numbers still draw. The Offline screen lists "Forest roads and trails" in the area's layers.
- [ ] Outside national forests the layer adds nothing (no lines on BLM, park or private land).
- [ ] **Owner:** publish the first overlay if not already published (`python tools/mapbuild/publish.py us --product fsroads --prune`), then repeat the second-forest and area-download checks outside debug.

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
- [ ] Repeat on a physical phone, not only the emulator; compare the US Topo/FSTopo alignment and the big forest map's opening/drawing progress.

### Session X4: Group hiking and location sharing

Before testing on phones: the build sheet says the migration (`20261216000100_group_hikes`) was pushed Dec 17; the owner still needs to deploy the share Worker (the /g/ invite page) if not already live. Three phones, or two emulators and a phone, each signed in to a different account; the leader's account has Pro.

On the emulator or a phone, including debug builds

- [ ] Open Group hike from Profile and Settings, both signed out and signed in. Verify there are no pretend-group or debug route buttons. Use the repository fixtures for synthetic group checks.
- [ ] `https://share.ridgelinegps.com/g/abcd-efgh` opened on the phone goes to the Group hike screen with ABCD-EFGH in the code box.

- [ ] From a trail's page (Dec 20): tap "Start a group hike" under Start hike, with a trail that isn't on your Wishlist. Signed in with Pro, the start card comes first, "Route or trail" and the hike's name are that trail, saved routes and Wishlist trails can still be picked, and nothing is added to the Wishlist. Without Pro, the card says starting is part of Pro and joining still works; signed out, signing in comes back to the same trail. Already in a group: the group shows. Back returns to the trail.
- [ ] Profile and Settings → Group hike still opens with joining first.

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
- [ ] **Owner:** run the Fire restrictions workflow on the default branch if not already published; check a fresh install's first hosted download, then recheck both routes offline. A source failure must say it couldn't check, never “no restrictions”; verify an unchanged publication advances the check time and a changed order appears after refresh.

### Session X7: Guardian Lite official feeds

Run `./gradlew :core:guardian:testDebugUnitTest :core:data:testDebugUnitTest :core:model:test`. The GuardianWatchTest server supplies synthetic alerts, points, boundaries and readiness levels. No live alerts are required.

- Start Guardian with a baseline check. An active wildfire point and an Evacuation Immediate in a matching zone should each post once with their source. Check the original text, instructions and expiry on the Guardian screen.
- Repeat the check with a perimeter matching the point's IRWIN identifier in a different case and brace format. It should produce one fire row and no repeat. Move the point outside the radius or change WF to RX. Neither should notify.
- Check that an outside zone, an expired message and the excluded interior of a polygon are silent. A polygon takes precedence over a zone.
- Make Cal OES return HTTP 503. Check for a missed source, while WFIGS and NWS still work. A stale local order alongside a recent one should mark the feed incomplete and still report the recent one.
- Check that NICC and the local coordination center can differ. Changes to these levels and X6 restrictions should never produce notifications.
- On a phone with Guardian enabled, check the daily traffic counter after 24 hours, including periods without coverage. Keep the operating system's emergency alerts enabled.
- [ ] **Owner / regional feeds:** verify terms and update cadence for each accepted state or county source (California gaps, Oregon, Washington, Colorado, Arizona, New Mexico, Montana, Idaho, Utah and Nevada). Distinguish an unavailable feed from a successful empty check; a static zone alone cannot establish an active order.
- [ ] **Owner / delivery:** measure publication-to-receipt latency for urgent feeds; target 30–60 seconds only where the publisher and hosting plan support it. Check a verified in-area order, an update, cancellation, an outside order and a source outage. Keep NWS as the current fallback.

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
- [x] With airplane mode on in a temporary emulator, open First aid → Draft SOS text. Verify a last-known label and map link in Messages. In Profile → Trip plan and check-in → SOS text contacts (on the Profile list until Dec 20) save the fictional number 202-555-0143 and open Trip plan and check-in → Draft SOS text. Verify the recipient, body and map link. No message sent.
- [ ] SOS text contacts moved (Dec 20): the Profile list no longer shows it. Open Profile → Trip plan and check-in, signed out and signed in: SOS text contacts sits under Draft SOS text, and a number saved before the move is still there.
- [x] SosTextTest covers fresh, old and missing positions, accuracy, the coordinate link, duplicate numbers and attempts to inject message options. The draft always requires manual review in the messaging app.
- [ ] On a phone, test both entry points with a consenting test contact. Turn off mobile data, retain cellular service, inspect the address, fix time, accuracy, coordinates and map link. Cancel before sending. Check a missing messaging app and the behavior of multiple recipients with the installed messaging app.
- [ ] With a consenting test contact, send one test SOS as an ordinary SMS with mobile data off and cellular service on; confirm it arrives and remains editable before sending. Keep a separate cancelled draft test. Check a missing messaging app and multiple recipients in the installed app.
- [ ] Compare the proposed notification thresholds to USGS felt reports before release. They govern notification volume and do not predict shaking. Try a delayed background check crossing the one-hour feed window.
- [ ] Test a simulated live warning on a D01 route, followed by cancellation and loss of signal. Tide predictions must remain available offline.
- [ ] Repeat cold startup on a physical phone; the emulator showed System UI/app not-responding dialogs during a busy start. The map worked after relaunch, but that is not a device pass.

### Session X8D — Guardian push preview

- [x] Synthetic website tests cover duplicate NWS zones, overlapping checks, expiry, updates, cancellation before validation, missing configuration and simulated Firebase errors. Ensure every mock provider request sets validate_only.
- [x] GuardianWatchTest checks that off, expired, malformed and unconfirmed hints post nothing. For a locally confirmed NWS warning, check that push followed by hourly polling and the reverse order both notify once.
- [ ] After binding the pilot database, compare Push checks with original NWS messages, including updates, outage recovery and multiple zones. Check the dashboard shows no device receipt counts.
- [ ] After connecting Firebase on a dedicated test device, check topic changes when moving between zones, opting out, reconnecting after expiry and Android background limits.
- [ ] **Live pilot (on since Dec 20, staging only).** Install a debug APK from this PC, turn on Guardian, warnings and the Firebase test switch, then run Check now. Over 1–2 weeks, for each real warning note when NWS issued it, when the phone alerted, and whether the push or the hourly check came first. Expect one alert each, including after an update or a cancellation. Compare battery use with the switch off.
- [ ] **Owner:** the debug `google-services.json` has been added. Confirm actual device registration on the dedicated pilot phone, separate opt-in, topic subscription/removal, reconnect after expiry, and sender retry rules. Live sending goes to the staging project only; distinguish Firebase acceptance from actual device receipt.
- [x] Local website tests verify the one-minute cadence, latest attempt, last successful check and agency-to-archive median/95th percentile. They do not measure handset delivery.
- [x] The release receiver compiles only with a production Firebase registration or the explicit compile-test flag. Ordinary release builds remain without Firebase; the switch remains opt-in and hourly polling independent.
- [ ] **Owner / production:** supply a separate production Firebase project, Android registration and Cloudflare service-account secret; confirm privacy and Play data-safety review, then enable production dispatch explicitly. Do not reuse the staging project.

### Session X8 — Guardian Lite inbox

#### X8A: Permanent Alert inbox

- [ ] With Guardian off, verify Alert inbox stays visible. Turn it on, check before the first successful poll, then check a successful empty feed and a failed one. Only the successful empty check should say nothing is active.

- [x] GuardianWatchTest covers read state across repeated checks, unread updates, a disappearance followed by a referenced cancellation, clearing history on switch-off and severity-first ordering with missing distances.

- [ ] Use simulated warnings only. Tap one notification with the app open, in the background and after process death. Verify the selected report opens each time. Tap a grouped summary and verify it opens Alert inbox with no detail selected.
- [ ] Combine source, type and unread filters in Current and History. Open one version, reopen Guardian and check that only that version remains read. Check text wrapping at large font sizes, source links, area labels, miles and kilometres.
- [ ] In the inbox, switch between newest and nearest: the most severe stay first either way. Each alert shows its agency, age and whether the watch position is inside the area, and alerts with unknown distance stay listed.
- [ ] Interrupt the NWS feed after a successful check. Verify the last complete time stays visible, earlier warnings remain accessible and no cancellation appears. Restore the feed and verify an update can still notify.

#### X8B: Central monitoring

- [ ] **Owner:** with no console open and no manual seed, confirm the five-minute NWS job continues. In D1, compare a successful overlapping poll (no duplicate archive rows), a failed poll (checkpoint unchanged) and the recorded last successful time.

### Session X8F: County context and weather radio

- [ ] The daily FEMA job is publishing (checked Dec 20). Refresh a phone, then repeat in flight mode and with a failed download; confirm the last usable data remains.
- [ ] Compare a Colorado trail page, a campsite and a shelter: the weather-radio card uses the selected point, shows call sign, frequency, approximate miles, SAME code and directory date when suitable. Compare it with the NOAA station listing; no unsupported details should be invented.
- [ ] Check a county with a current FEMA declaration and a county without one. The card says when it was declared and to check local closures and road damage; it is dated context, not an alert or a guarantee. Rebuild radio assets annually.

<a id="release-checks"></a>
## Still to do before release (Sessions 25–27)

### Session SP1: State park links

- [x] ✈ A trail in a state park (Cedar Bluff Trail, Beavers Bend, OK) shows "State parks: Oklahoma State Parks" under Land in flight mode, with Website and Book a campsite (emulator, Dec 20).
- [x] A city park trail (Bluff Creek Trail, OK) and a national forest trail (Cedar Lake Loop, Ouachita) show no State parks line (emulator, Dec 20).
- [x] With a signal, Book a campsite opens the state's booking site (emulator, Dec 20).
- [x] Owner, in a browser: the links for Florida, Kansas, Maine, Massachusetts, Nebraska, New Jersey and Ohio confirmed on each state's own site and dated (Dec 20).
- [ ] On a phone, Fees and passes on Cedar Bluff Trail opens Oklahoma's annual passes page (link added Dec 20, after the emulator run).
- [ ] On a real phone, open a state park trail in another state (for example Colorado) and tap each button: Website, Book a campsite, Fees and passes.
- [ ] Once a year: run `python tools/stateparks/check_links.py` and review what it lists.

### Session SP2: National park visitor centers and campgrounds

- [x] ✈ In flight mode, with the Services chip ("Rangers, visitor centers and toilets") on, a national park visitor center shows today's hours, the week and coming holiday closures, with the date collected and "check with the park" (Malaquite Visitor Center, Padre Island; emulator, Dec 20).
- [x] ✈ In flight mode, with the Camping chip on, a first-come campground shows its first-come site count and drinking water (Bird Island Basin: 34 sites, "No water"; emulator, Dec 20).
- [x] ✈ With the Recreation.gov chip on too, a campground on both shows one marker, credited "National Park Service · Recreation.gov" with Check availability (Bird Island Basin and Malaquite; emulator, Dec 20).
- [ ] On a phone, a campground with a booking link (for example Moraine Park, Rocky Mountain) shows Book a site, and Park page opens the park's page.
- [ ] A trail starting near a park visitor center lists "National park places nearby", and a campground matched to Recreation.gov isn't listed twice.
- [ ] Fields the park left blank say "not listed", never "no".
- [ ] After the first monthly run (`nps-monthly.yml`, or start it by hand), the job's log shows the counts and "Published nps/places-v1.db.gz"; a phone with a signal picks it up within six hours of use.

### Session SP3: Opening hours and missing shops

- [ ] In flight mode on the Colorado Trail, a town post office shows hours and their collected date; holiday hours carry "Call ahead: holiday hours may differ."
- [ ] A Dollar General missing from both OSM and Overture appears once near a trail; a matched OSM place keeps its own hours.
- [ ] A Love's place shows showers and laundry only when listed; unknown is not shown as no.
- [ ] Run `python -m unittest discover -s tools/mapbuild -p 'test_alltheplaces.py'` and the long-distance tests. Simulate a missing or partial chain; the last good copy must remain.
- [x] Dec 23 build verification: Colorado Trail data includes USPS hours and collected dates at Breckenridge, Nathrop and Silverton. Colorado state data includes Dollar General `11547` once, 38 m from City Park MUP and absent from OSM and Overture. Android build and focused tests passed.

### Session 25: Performance, battery and accessibility

- [ ] Measure cold start on a mid-range phone (aim under ~2 s), 60 fps panning and a long recording's battery; compare a minified release build with debug, and check tab-switch lag on the S26 Ultra.
- [ ] Record for at least 3 hours with the screen off and note the battery used. If it's too high, the GPS intervals need tuning: add that to the build sheet.
- [ ] Reproduce the blank-screen-after-fast-scroll bug on real phones (seen in Sessions 15/17C); test MapLibre's OpenGL alternative if needed. Record device, build and steps if it still stops drawing.
- [ ] Test large-screen, foldable and landscape layouts, TalkBack labels and font scaling; verify difficulty and steepness colours work for colour-blind users. Run the accessibility scanner and resolve critical findings.
- [ ] Check offline storage overview and delete-all; verify Wi-Fi/charging auto-updates for downloaded areas, trail catalogs and routing data if enabled. Recheck POI icons, the shared card/section style and red-light night mode.

### Session 26: Field testing and QA

- [ ] Run three real field tests: a short loop, a full day in a no-signal area and an overnight trip. Before each, readiness must show complete coverage; during each, the hike must need nothing that readiness said was missing.
- [ ] On a real hike, check Health Connect/Samsung Health, Strava upload, a real chest strap and watch heart rate. Import GPX from at least three other apps; test a GPX round-trip and recording recovery after interruption.
- [ ] Run planner/GPX/recording instrumented tests in CI on an emulator, then retest offline flows end to end. Keep a fix-list from field notes; verify no lost tracks or blank tiles in downloaded areas.
- [ ] Complete the pre-release security review: 3D WebView page/bridge, tile proxy/interceptors, backend and access rules. Check the Live Locator page through signal loss, reconnection and link expiry/revocation.
- [ ] Install an older release with saved recordings and offline downloads, upgrade it and confirm nothing was lost.

### Session 27: Store release and owner checks

- [ ] Check the Play Console listing (screenshots, description, content rating, US availability), English strings and the closed-testing release AAB; retain a signed APK for direct installs.
- [ ] Verify foreground service type, background-location declaration and demo video, and Health Connect/data-safety declarations. Confirm Strava's API app review before offering sync to everyone.
- [ ] Check all map/data attribution and links, and that account/data deletion is linked from the listing.
- [x] The release APK reads maps from `maps.ridgelinegps.com` only, with TLS 1.2 or newer (checked Dec 20 on the CI build).
- [ ] Test Pro purchase, restore and the Pro/Free comparison screen: $5.99/month, $29.99/year, 7-day trial. Check Pro across Android and web; a signed-in Free account sees the paid-feature upgrade message. Existing Free exceptions stay Free.
- [ ] Verify first-run onboarding: location explanation, trail and map download, Explore/Plan/Record tour and safety disclaimer. Confirm privacy and terms links; retain the EMT sign-off already recorded for first aid.
- [ ] Install from Play closed testing and complete the release-review checks; do not treat a local APK or emulator run as the store-release test.

<a id="future-checks"></a>
## Future / gated checks — not current release blockers

These entries are for when the owner starts the feature. Keep them separate from v1 acceptance; no paid service is authorized just because a checkbox exists.

### Session TS01: Third-party attribution

- [x] Python: a missing notice names its component; unregistered dependencies and changed phone/watch versions fail; offline notice assets are checked against their source files.
- [ ] On a phone in flight mode, open Profile → Settings → About → Third-party notices. Search for BRouter, MapLibre and Wikipedia; trace each to its source and open the bundled licence/notice without a connection.
- [ ] With large text and TalkBack, open a dependency, a vendored file and a content item; verify source links, licence text and back navigation. The map and tide card retain point-of-use credits.

### Session TS02: Offline wilderness survival guide

- [x] Kotlin and Python: stable topic IDs, keyword search, First Aid mappings, bookmarks across a pack update, retired replacements, pinned sources, review records and bundled illustrations are checked.
- [ ] On a fresh install in flight mode, open Safety → Trip plan → Wilderness survival guide and First Aid → Wilderness survival guide. Search for water, open an illustration and credits, follow a First Aid link, then bookmark and reopen the topic.
- [ ] With large text and TalkBack, verify image descriptions, search, bookmark, copy article/whole guide and offline licence text. Simulate a pack update with a retired bookmarked topic and confirm the replacement is offered.
- [ ] No upstream medical, purification, shelter-construction, fire, food or signaling procedure is published; those remain held for qualified review.

### Session TS03: Sensor diagnostics and calibration

- [x] JVM: replayed ready, low-accuracy and stale sensor readings; absent, denied and disabled capabilities; level offsets, reset and display rotation; foreground listener ownership and release.
- [ ] On a physical phone, open Record → Sensor diagnostics and Compass → Sensor diagnostics. Rotate the phone, deny location/steps, and confirm absent hardware, denied access, stale readings and low accuracy are distinct.
- [ ] On a known level surface, set a reference, tilt the phone, then reset; confirm raw readings return and Horizons camera aiming is unchanged. Run the guided compass check away from metal and compare with a known landmark.
- [ ] Start a recording, open and leave diagnostics repeatedly, then confirm recording continues and its own pressure/step listeners are unaffected. Record device, OS, observed errors and hardware limitations.

### Session TS04: Barometric weather outlook

- [x] JVM: steady, rising and falling pressure; a 600 m climb in stable weather; gaps; missing, poor and stale GPS altitude; rapid elevation jumps; same-minute altitude loss; and legacy trend thresholds.
- [ ] On a phone with a barometer, record a real afternoon on the S26 Ultra and compare with a nearby station. Record device, OS, station, time window, altitude changes and discrepancies.
- [ ] In flight mode, confirm the graph, observation period and stale/altitude messages; a phone without a barometer still shows the existing weather panel and official alerts.

### Session E01: Water intelligence

- [x] JVM: a downloaded-route fixture with a 9.4-mile gap returns the right endpoints, distance and interpolated climb; start/finish, off-route distance, no mapped sources, stage boundaries, reversal, repeated visits, recent reports and separate gauges are covered.
- [ ] On a Pro phone, download a route with a known 9.4-mile mapped water gap and elevation; switch to flight mode and verify the endpoints, distance and climb on the saved route page. Repeat on a long-distance route and a trail page.
- [ ] In flight mode, open a route with no mapped taps/springs; verify the missing-information wording, and that crossings/gauges do not close a mapped gap. Verify cached community reports and gauge dates; do not infer availability or potability.
- [ ] Check reversed routes and an out-and-back that passes a source twice; verify repeated stops remain in walking order and stage gaps use the walking direction. Free still sees basic water information and the Pro card, never the additional analysis.

### Session E02: Expedition mode

- [x] JVM (`ExpeditionTest`): days from a route with camps and moving times; dates and delays; a missed day shown and moved; a changed itinerary noticed and rebased by place; the day moving on at camp and never back; resuming an out-and-back on the way back (16 km, not 4 km); the twelve checks (a prepared trip, missing coverage, unresolved and reviewed checks, sunset, an early return, no email, fire restrictions); the panel's order and its time to camp; a three-day journal with each recording intact, an out-and-back's way back on its own day, off-route recordings by date, and corrections.
- [x] Robolectric (`MigrationTest`): Room 27→28 keeps recordings and adds the expedition tables; deleting an expedition removes its days and corrections, never a recording.
- [ ] On a Pro phone, split a route into three days with camps, plan an expedition and set a date. On Prepare, check each item against the route page's readiness, weather, fire and water cards. Download the missing parts and see the items turn Ready. Mark a check reviewed and see the count drop without it turning green.
- [ ] In flight mode, start day 1 and walk or replay part of it. Force-stop the app and reboot. The Record tab's panel and following resume on day 1, and the day moves on at camp 1. Repeat on an out-and-back: after a restart on the way back, the distance left is the way back's.
- [ ] Next morning, or with the phone's date set a day ahead, see "You're 1 day behind". Move the days, and extend the trip plan with signal. Edit the route's days and use "Use the route's days" while on day 2.
- [ ] Record each day separately, with a marker and a photo. The journal shows three days, each recording with its own stats unchanged. Move a photo to another day, leave a recording out, and put it back. Open each recording from the journal: its track and stats are the same as before.
- [ ] Panel order: under 20% battery off the charger, and late in the day, the battery and daylight lines turn red and move to the top. With TalkBack and the largest text, the tabs, checks and Move menus read in order.
- [ ] A Free account sees the Pro card on the route page. With Pro lapsed, an existing expedition's Journal still opens.

### Session E03: Personal trail passport

- [x] JVM (`PassportTest`): the same out-and-back hiked twice is two visits and counts the trail once, and removing either hike keeps the trail covered; partial hikes adding up and per-year new ground; GPS drift; two trails on one tread counting once; a parallel trail shown as uncertain; recorded, imported and marked-done sources; a reroute; stale rows ignored; states, parks, summits and long lines; the annual summary text; National Scenic Trail names.
- [x] Robolectric (`MigrationTest`): Room 28→29 keeps recordings with an empty origin and adds the passport tables; deleting one hike removes only its own coverage, summits and signature.
- [ ] On a Pro phone in flight mode, hike (or import twice) the same out-and-back. Profile → Trail passport shows the trail with 2 visits, the trail's length once in unique distance, and "Recorded" or "Imported". Delete one hike: the trail stays covered with 1 visit. Delete the other: it disappears unless it's on the Done list, where it shows "Marked done".
- [ ] Trim a hike (edit its end) and see its trail's share change. Replace an imported GPX by importing a longer copy and deleting the old one, and see the passport follow the new one.
- [ ] Hike a stretch where two trails share a tread, and one beside a road or a parallel trail: shared tread counts once, and the parallel stretch shows "could belong to either". Check a state, a national park, a summit, a National Scenic Trail section and a historical journey appear with first visits.
- [ ] Share a year's summary to a notes app: plain text, no ranking or other people. Export the exploration map and open it in a GeoJSON viewer: hike lines and visited trails with walked share and visits.
- [ ] A Free account sees the Pro card. With Pro lapsed, an existing passport still opens and exports, and a new hike isn't added until Pro returns. With TalkBack and the largest text, section headings and trail rows read in order.

### Session X3: Bluetooth environmental sensors

- [x] JVM: Ruuvi RAWv2 byte order, sentinels and MAC; standard ESS byte order and sentinels; independent field freshness; pressure altitude; GPX round trip; CSV blanks versus zero; pairing persistence; Room 26→27; backup/restore.
- [x] Emulator (Medium Phone API 37): the debug pretend sensor shows live readings in Connected apps and on Record, including after a fresh sample; the UI test passes.
- [ ] Pair a RuuviTag (or the debug pretend sensor); temperature, humidity and pressure appear in Connected apps, Record and the hike chart. Check GPX/CSV export and the no-barometer altitude fallback.
- [ ] On an emulator, use Connected apps → Use pretend sensor, start a hike with mock GPS, then stop and open the hike. Confirm the chart and CSV; repeat with a real RuuviTag when available. No physical BLE device was available for this implementation session.

### Session X5: BRouter website snapping ⭐ 🌐

- [ ] **Owner:** approve hosting and confirm the BRouter hiking profile/data compatibility before provisioning. Use our routing data (92 US tiles, 1.79 GB); do not send visitor coordinates to a third-party router.
- [ ] Signed-out visitors are prompted to sign in; Free gets “Upgrade to Pro to use this feature” and never reaches the routing service. ⭐ Pro can snap waypoints to known trails; check failures, retries and the manual fallback.
- [ ] Save a snapped route and sync it to Android; compare distance and climb and open it offline after downloading. Android's existing offline snapping stays Free.

### Session X7C: Direct FEMA IPAWS access

- [ ] **Owner:** apply as an alert distributor, obtain the MOA and confirm reuse terms. Do not request authority to issue alerts.
- [ ] After approval, compare a controlled test message with NWS and regional feeds: one result for overlapping sources, correct affected area, issuing authority, expiry and cancellation. Updates and cancellations must remain distinct; no production recipient receives a replay.

### Session X9: AI route generation ⭐ 🌐

- [ ] **Owner:** enable Firebase AI Logic / Gemini and App Check for Android and web; confirm provider/billing and spending cap. The debug Firebase registration is already supplied; website and production Android registrations may still need separate setup.
- [ ] Signed-out website visitors are prompted to sign in. Free gets “Upgrade to Pro to use this feature” and never reaches Gemini; a Free account has zero generations. ⭐ Pro gets five completed generations per account per UTC day across Android/web; test concurrent calls, retries with the same ID, “Try another”, rollover, sign-out and downgrade.
- [ ] Invalid requests, model failures and no-match results don't consume quota; ordinary search, edits, saving and GPX don't consume it. Confirm remaining usage and reset time are shown.
- [ ] Use the example: three days, camping, no fire restrictions, dogs allowed and 150 miles. Show real trail links, trailhead distance, stages and legal campsites; verify returned IDs and geometry against Ridgeline data. Ask when dates or another constraint would change the answer.
- [ ] Check missing dog rules, stale/failed fire sources, explicit “no restrictions” and missing campsites. Never treat unknown as allowed; show the issuing source and a land-manager follow-up. No invented routes, permits or exemptions.
- [ ] Test privacy and failure paths: no exact location/account details in model prompts unless explicitly reviewed, no prompt logging by default, timeout and spending cap. In flight mode, ordinary search, saved routes and navigation remain usable. Check account deletion and that results aren't silently saved.

### Session 28A: Multiplatform shared logic

- [ ] JVM and iOS simulator unit tests pass; Android behavior is unchanged and APK size stays within a few percent.

### Session 28B: Multiplatform data and network

- [ ] Upgrade a v1 database without losing saved hikes; shared repositories run on iOS, and Android's offline tile hosts and Session 26 flight-mode checks still pass.

### Session 28C: First iPhone build

- [ ] The iPhone simulator shows Explore, search and a trail page from a downloaded state offline; Android is unchanged. Owner prerequisites: Mac (or rental), Apple Developer account and iPhone.

### Session 31: Canada, if approved

- [ ] Only if Canada is approved: in Banff, check Canadian maps, official alerts and conditions in flight mode; check French/metric presentation and source licences/coverage before rollout.

### Session M6: Cell signal

- [ ] Once published, compare the Colorado carrier overlay with FCC BDC at several places; a route through a coverage gap reports its length. Carrier claims must not become a promise of signal; check download/offline and credits. The feature is Free.
- [x] Dec 23: the Colorado filing (2026-06-30) built and published successfully; the manifest and archive returned HTTP 200 and a range request returned 206 (25,596,317 bytes). Publishing was explicitly enabled; the app still needs the visual/route checks below.
- [x] Dec 23: the nationwide filing (50 states plus DC) built and published; the manifest and 734,979,166-byte archive returned HTTP 200 and range requests returned 206. The manifest records Alaska T-Mobile as unknown and Texas Verizon 5G as missing; Texas Verizon 4G remains available.
- [ ] Choose AT&T, T-Mobile and Verizon in turn; only the selected carrier is shown. With no carrier selected the map shows no coverage and route checks ask for a carrier.
- [ ] A route with missing tiles or outside the published states says data is unavailable, never that a carrier claims no coverage. A route inside a published state with no carrier polygon reports a gap.
- [ ] Download an area with Cell coverage selected; in flight mode the overlay and gap check still work. About and the map credit FCC BDC.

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

<a id="guardian-device-checks"></a>
### X8C through X8H

Follow the [pilot runbook](../guardian/x8-operations.md) for setup and release checks.

#### X8C: Archive and reviews

- [x] Owner confirmed archive access. Compare Android and website exercise wording using the shared fixture.
- [ ] Save a legitimate review and reload after a poll. Confirm a signed-in ordinary account cannot read or write reviews.
- [ ] Compare a controlled notification on a physical handset with the website preview, including locale and time zone; distinguish provider acceptance from actual device receipt.
- [ ] **Owner:** in the live staff console, open an alert and compare its official boundary with the area Guardian matched. Check it shows the source ID, revisions, duplicate decisions, expiry and last successful check, and says unknown where evidence is missing. Use synthetic data in staging for a duplicate, a cancelled order and an offline device.

#### X8E: Oregon and regional feeds

- [ ] Verify the Oregon source with a real incident and check links and escalation.
- [ ] Dec 20 sources: with Guardian's last position in Missoula, Hailey (ID), Emmett (ID), Heber City (UT), Colusa or Yosemite, "Show warning source status" lists that source with a complete check. During a real fire, compare the level and zone with the agency's own map, then check a change of level alerts again and a lifted zone stops showing.
- [ ] Near Blaine County, an order can arrive from both NWS and the county: check both name their source.
- [ ] The manual links for Washington County (UT) and Douglas County (NV) open near those places.
- [ ] For Oregon, check reuse terms and overlap with NWS before rollout; a local edit more than 24 hours old needs confirmation, levels 1–3 stay distinct, and a missing edit is not an inferred cancellation.

#### X8G: Guardian Pro saved places

- [ ] Verify standalone Pro consent withdrawal, account separation and server deletion once persistence is connected.

#### X8H: End-to-end and outage checks

- [ ] On two test devices check zone changes, stale hints, opt-out and Doze. Compare polling with push using isolated synthetic alerts.
- [ ] With isolated test alerts, check one order inside the area, an update, a cancellation, an order outside the area and a state feed outage. One first notification in total across push and the hourly check. Repeat with Doze, lost signal, an expired message, a changed location and alerts turned off.
- [ ] On a physical phone, measure the delay from issue to alert, and Guardian's battery and data use over a full day.
- [ ] With nobody in the staff console, confirm monitoring carries on, and that an ordinary account can't open it.
- [x] Confirm scheduled polls in production independently of the console. Compare issuance and archive poll times, separating first import from ongoing checks. See the X8H build sheet notes.
- [x] Simulate repeated pages and verify a subsequent poll restores missed cancellations without duplicates. Reject a push for a missing or different zone and disable push during a check. The local watch should still announce the warning once.
- [ ] Replay a delayed update and stale data through the isolated delivery environment. Compare device receipt with the archive time.


### Pre-release pricing and usage checks

- [ ] Import 101 finished hikes or 101 routes with Free sync enabled. Check the prompt after the server confirms excess items. Check the account link, 10 GB photo backup copy, dismissal across repeat syncs and local access in airplane mode. 60 hikes and 60 routes should show no prompt.
- [ ] Verify a Pro subscription removes the overflow, and a signed-out or different owner never sees the previous account’s prompt.
- [ ] Before X5/X9 launch verify the planner shows both remaining counts. Exhaust each separately across devices, check both reset at midnight UTC, and ensure Free, signed-out and Guardian-only accounts never start paid work.

### X9A · AI route request and candidate checks

- [x] Run `node --test test/route-generation.test.js` in website and `node --test outdoors_quota.test.mjs` in supabase/tests. Confirm no parser calls on missing auth, invalid point, Free, unavailable entitlement, duplicate or exhausted quota. Check the fifth use, stored geometry, dog exclusions, and unverified camping and fire restrictions.
- [ ] On staging, issue concurrent requests for one account from Android and web. Check end-of-day rollover, sign-out, downgrade, timeouts, retry IDs, failed result release and no charges for a no-match.
- [ ] Compare real trail links, geometry and distances with the source file. Confirm a missing dog rule, unavailable fire feed or unverified campsite never becomes a positive recommendation.
- [ ] Verify both clients disclose prompt handling, show remaining usage before and after generation, require confirmation to save and retain offline manual planning.

### X9B · Browser and private parser

- [x] From website run `node --test test/route-parser.test.js test/route-generation.test.js`. Use stubbed Google responses and in-memory SQLite. Check fail-closed setup, cost cap, unsupported constraints and disconnected geometry.
- [x] Apply only the Outdoors quota migration, then configure the dedicated private parser D1 binding BUDGET with `tools/route-parser/budget.sql`. The production parser is private: DAILY_ATTEMPTS is 10 and GEMINI_MODEL is `gemini-3.1-flash-lite`. Confirmed GEMINI_KEY only on the parser, and OUTDOORS_SERVER_KEY on the site Worker. Never expose secrets in browser code.
- [ ] Confirm missing bindings hide the panel. Verify signed-out, Free, Guardian-only and Outdoors Pro behavior. Inspect outgoing requests for prompt-only inference, check the fifth and sixth uses, try an invalid state, sign out mid-search and test an unavailable provider. Check timeout resolution before rollout.
- [ ] **When the AI pilot is turned back on:** check the spending cap and privacy wording, sign-out and timeouts on staging, run the Android flow with test accounts, and compare what the parser understood with more real requests.
- [ ] Confirm a candidate can be opened, cancelled, undone, edited, exported and saved explicitly. Test keyboard navigation, mobile layouts and offline manual planning.

### X9C · Production readiness

- [x] AI is paused: the Android Plan tab does not show the AI entry point; the website hides the panel and copy, does not call availability on load, and rejects POST before authentication or quota. Manual planning and map controls stay available.
- [x] Confirm the disabled pilot returns false from GET /api/routes/generate, rejects unauthenticated POST and leaves the manual planner usable.
- [x] Run the itinerary tests with simulated fire polygons and approved camps. Never publish the fixture permissions.
- [x] Use a private service binding for one nonpersonal test prompt. The live response parsed a day hike with a dog and a 15-mile radius; D1 recorded two attempts, including the first failed call. Both secrets were verified in their intended Workers before activating ROUTE_PILOT.
- [x] Verify the enabled pilot reports true, signed-out POST remains 401, the planner and client script load, and the live signed-out browser panel offers sign-in without showing the form.
- [x] Verify the live signed-in browser Pro flow: 5 remaining before search, three linked dog-allowed Colorado results, 4 remaining after search, and a 22-point local draft opened without automatically saving it. The global counter reached 3, including the earlier failed isolated call.
- [x] Cloudflare dashboard secret edits create a version; publish that version explicitly. `wrangler deploy --keep-vars` does not activate an unpublished dashboard secret version. The website quota uses the Supabase secret in both `apikey` and `Authorization: Bearer`.
- [ ] On Android test sign-in, Free, exhausted Pro, location denial, explicit coordinates, sign-out during generation, a cancelled search, route editing and manual offline planning. Verify no automatic saves.
- [ ] On Android, tap AI result → Trail details: it opens the native trail page, not a browser. Download the selected state and verify the page, maps and layers work in flight mode; when it is missing, Open Offline leads to the download list. Check that reopening AI after going offline still shows prior results for the same account without another paid call, and a different account does not inherit them.
- [ ] On the website planner, click Locate me, allow browser location, and verify the map centers there and selects the matching state for AI search. Deny permission or simulate an unavailable fix: show an explicit message, keep the existing map center and let the user choose a state manually. Verify no location request occurs until clicking.
- [ ] Review the camping dataset before publishing it. The expected R2 key is itineraries/v1/camps.json. Each ridgeline-camp-permissions-v1 site requires a matching poi ID, name, permitted flag, dog status, government URL, checked timestamp and validThrough timestamp. Review at least daily and reject expired or ambiguous evidence.
