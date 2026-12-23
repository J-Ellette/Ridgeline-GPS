# Exclusive maps: build plan

Six maps and layers that Ridgeline GPS builds and hosts itself, for its own apps. Planned Dec 13, 2026.

"Exclusive" means built, styled and kept fresh by us, from sources we may use commercially, and drawn
only in Ridgeline apps. It doesn't mean nobody else can have the data: every source below is public
domain, so others may build from it too. What's ours is the joining, the styling, the freshness and how
each one feeds the apps (Good Today, route checks, offline downloads).

| Map | For | Source | Licence | Builds on |
| --- | --- | --- | --- | --- |
| [Legal to Drive](#1-offroad-legal-to-drive) | Offroad | USFS MVUM, BLM GTLF | Public domain | Outdoors map |
| [Ride](#2-mtb-ride) | MTB | OpenStreetMap, 3DEP | ODbL, public domain | Outdoors map, trail files |
| [Snow today](#3-snow-today) | Outdoors, Offroad, MTB | NOAA NOHRSC SNODAS | Public domain | today's online snow-depth overlay, Good Today |
| [Fire history](#4-fire-history) | Outdoors, Offroad, MTB | MTBS, NIFC | Public domain | today's current-fire layers |
| [Night sky](#5-night-sky) | Outdoors | NASA Black Marble | Public domain | none |
| [Cell signal](#6-cell-signal) | Outdoors, Offroad, MTB | FCC National Broadband Map (BDC) | Public domain; credit asked | Live Locator, offline readiness |

## Shared ground rules

- **Pipeline:** each map gets a script in `tools/mapbuild/`, run by the monthly rebuild (or its own
  schedule where the data changes faster: snow daily). Output goes to R2 with a versioned name and a
  manifest, as the trail files do; phones never read a file that changes under them.
- **Formats:** vector data as PMTiles (Planetiler, as the Outdoors map) or per-state files like the trail
  files where the app needs to query it; rasters (snow, night sky) as raster PMTiles.
- **Offline:** every map that matters away from signal is downloadable with an area, through the
  existing offline downloads, and its size shows in the estimate first.
- **Credits:** each layer names its source on the map and in About, as today.
- **Pro or Free:** decided per map in `docs/Free-Pro-Settings.md`, not here.
- **Accuracy notes:** wherever a map could be taken as permission or a safety promise (legal to drive,
  signal, snow-free), the app says what it is: a published dataset with a date, not a guarantee, and to
  check signs on the ground and with the land manager. Same wording family as Good Today's note.
- **Each map is checked** in Colorado first (small, varied, all sources present), then the US.
- **Every session** adds its checks to `docs/testing.md` and any account, key or terms item to
  `docs/permissions.md`.

---

## 1. Offroad: Legal to Drive

**What it shows:** every Forest Service road and trail open to vehicles, coloured by what may use it
(passenger car, high-clearance, ATV and side-by-side, motorcycle), with its open season ("May 15 – Nov 30")
and whether it's open **today**. Also where dispersed camping along a road is allowed, and BLM routes
with their designation where the BLM has finished travel planning. Drawn over the Outdoors map.

**Why:** a driver's first question is "am I allowed here?". The MVUM is the legal answer on National
Forest land (driving off it can be fined), and few free apps show it well. It makes the Offroad app
trustworthy from day one.

**Sources:**

- **USFS Motor Vehicle Use Map (MVUM):** the "MVUM Roads" and "MVUM Trails" datasets from the Forest
  Service's EDW (data.fs.usda.gov), public domain. One field per vehicle class, holding its open dates,
  plus seasonal flags and the road's maintenance level. Updated by each forest roughly yearly.
- **BLM Ground Transportation Linear Features (GTLF):** BLM routes with their OHV designation (open,
  limited, closed) where travel management is done; public domain.
- **OpenStreetMap:** roads and tracks outside these agencies' land (state forests, county roads), drawn
  as today; OSM's own access tags are shown but never presented as the legal answer.

**Pipeline (`tools/mapbuild/mvum.py`):**

- Download both MVUM layers and the GTLF national file; keep the vehicle classes, dates, seasonal flags,
  maintenance level, road number and name.
- Turn each class's dates into machine-readable ranges ("05/15-11/30" → day-of-year ranges), so the app
  can work out "open today" offline. Keep the original text for display.
- Write a vector PMTiles overlay (`legal-to-drive`) for the map, and per-state files for queries (route
  checks, the road's page).
- Monthly, with the other maps.

**In the app (Offroad):**

- A "Legal to drive" overlay with a vehicle picker (my rig: car, high-clearance 4×4, ATV/UTV, motorcycle):
  roads open to it today drawn solid, open later in the year dashed, closed to it hidden or grey.
- Tap a road: its number and name, each vehicle class with its dates, maintenance level, and the forest
  and MVUM date. "Last checked" shows the dataset's date.
- Route planning and following warn when a route uses a road closed to the chosen vehicle, or closed on
  the trip's date.
- Dispersed camping corridors shaded where the MVUM marks them.
- The "Public access easements" overlay (Session D05, Forest Service and BLM MAPLand) next to the MVUM: a
  published easement across private land to a forest road, labelled "Published easement: check local rules".
- The "Forest roads and trails" overlay (Session X1, `fsroads/` on R2) already draws every National Forest System
  road with its number, maintenance level and surface: the MVUM's open-to-whom can sit on the same lines.

**Size:** small: the national MVUM is a few hundred MB raw, tens of MB as tiles.

**Risks:** forests update at different times, and a closure order can override the MVUM between
editions: the app says the MVUM is the published map and to check the forest's current orders.
BLM coverage is patchy where travel planning isn't done: shown as "designation not published".

**Done when:** on a known Colorado forest road (say, a seasonal high-clearance road in the White River
NF), the app shows the same classes and dates as the forest's printed MVUM, "open today" is right on
both sides of its season, and a planned route on it warns for a passenger car.

---

## 2. MTB: Ride

**What it shows:** a mountain-bike map: singletrack coloured by difficulty, direction arrows on one-way
and directional trails, bike-legal or not, and "flow": where a trail runs downhill, steeply or gently,
from elevation.

**Sources:**

- **OpenStreetMap:** `mtb:scale` (0–6, technical difficulty), `mtb:scale:imba` (0–4, the IMBA colours:
  white, green, blue, black, double black), `mtb:scale:uphill`, `oneway` and `oneway:bicycle`,
  `bicycle` (yes, designated, no), `surface`, `smoothness`, `width`. MTB routes as relations
  (`route=mtb`).
- **3DEP elevation** (the same Terrain Tiles as the trail files): grade along each trail, both ways.

**Pipeline:**

- Extend the trail extraction (`trails.py`) with a bike profile: the same ways, plus bike-only trails
  (`foot=no`, `bicycle=designated`), and the MTB tags above.
- Compute each trail's grade profile both ways and classify sections: climb, rolling, descent, steep
  descent. Direction-of-travel comes from `oneway:bicycle`, or the descent direction where a trail is
  tagged as a downhill (`mtb:scale:uphill` far harder than its downhill scale).
- A `ride` style of the Outdoors map: difficulty colours, arrows, bike-illegal trails greyed.
- Per-state MTB trail files, like the hiking ones, with difficulty, direction and grade.

**In the app (MTB):** the Ride map as a base map; trail pages with difficulty, direction and a grade
profile; route planning that keeps to bike-legal trails and the chosen direction.

**Test bed: Turkey Mountain, Tulsa.** Its singletrack (Bedlam, Ten Four, Restoration and others) is
mapped in detail with bike tags, and includes bike-only trails (Dispatch, `foot=no`). It's also where
the access fix of Dec 13 was found.

**Size:** no new downloads: it comes from the OSM extract and elevation already fetched.

**Risks:** `mtb:scale` is unevenly tagged: where it's missing, show "difficulty not rated" rather than
guess. IMBA colours are the convention, not a rating from IMBA itself.

**Done when:** at Turkey Mountain, every trail shows the difficulty and direction OSM gives it, bike-only
trails are in, closed-to-bikes trails are grey, and a planned ride follows the direction arrows.

---

## 3. Snow today

**What it shows:** how much snow lies along a trail or road today, and whether it's snow-free, from
NOAA's daily snow analysis. For Outdoors, Offroad and MTB.

**Today:** a Snow depth overlay reads NOHRSC's SNODAS map service, online only. Good Today judges snow
at the trail's highest point. SNOTEL stations give point readings near a route.

**What's new:**

- A daily SNODAS grid of our own (1 km, lower 48), small enough to keep on the phone, so snow works
  offline from the last refresh.
- Snow along a whole trail or route: "snow on 3.2 of 8.5 mi, deepest 14 in near the pass", not just the
  high point.
- Good Today, route checks and trail pages read it.

**Source:** NOHRSC SNODAS, daily, public domain (archive at NSIDC).

**Pipeline (`tools/mapbuild/snow.py`, daily, not monthly; built Dec 13 in Session M1):**

- Each day (`.github/workflows/snow-daily.yml`, 13:30 and 19:30 UTC on GitHub's own runner): download the
  day's SNODAS archive from NSIDC, keep the snow depth grid, and write it in whole inches, one byte a cell,
  in 1° blocks compressed one by one (790 KB for Dec 13, 2026). Publish as `snow/v1/us-<yyyymmdd>.bin` with
  `snow/v1/manifest.json`; a week kept on R2.
- No raster tiles: the phone draws the overlay itself from the grid (as it draws slope shading and the
  UTM grid), so the overlay works offline everywhere at once and costs nothing extra to host.

**In the app:** the phone fetches the day's file (at most every 3 hours, when a trail page or the overlay
asks); the conditions card on trail and route pages shows "Snow on 3.2 mi of the 8.5 mi, deepest 14 in at
4.1 mi along" with the analysis's age (SNOTEL stations stay in the conditions details, and are the snow
line outside the lower 48); Good Today uses snow along the route; the overlay draws from the phone's grid
up to 3 days old, else NOAA's own map service online.

**Size:** under 1 MB a day in December (more in deep winter, to be measured); the phone keeps one.

**Done when:** on a Colorado trail in spring, the snow-covered miles match SNOTEL and the SNODAS map at
three points, Good Today's reason reads "snow on 3.2 mi", and it works in flight mode.

---

## 4. Fire history

**What it shows:** where wildfires have burned, by year and severity, for 1984 to the present. Burned
areas mean deadfall, washouts, closures and little shade. For Outdoors, Offroad and MTB.

**Today:** current fires only (NIFC perimeters, FIRMS hotspots), and nothing about past burns.

**Sources:**

- **MTBS (Monitoring Trends in Burn Severity),** USGS and USFS, public domain: burned area perimeters
  since 1984 (larger fires: 1,000 acres in the West, 500 in the East), with severity mosaics. Runs a year
  or two behind.
- **NIFC's historic perimeters** (WFIGS) for the last two years, to cover MTBS's gap.

**Pipeline (`tools/mapbuild/burns.py`, built Dec 13):** MTBS's wildfires (prescribed burns and its "Other" left out), plus NIFC's
wildfires of 500 acres or more of this year and the two before that MTBS doesn't have yet (matched by IRWIN ID,
name and year, or place); name, year, acres and source; Planetiler vector tiles to zoom 12 as
`burns/us-<YYYY-MM>.pmtiles`. Monthly, on GitHub's own runner (`.github/workflows/burns-monthly.yml`), apart
from the big rebuild. Severity as a later raster layer if worth the size.

**In the app:** a "Fire history" overlay coloured by years since the fire (2, 5, 10 and 20 years); tap for the
fire's name, year and size. The phone reads the same tiles at zoom 12 to measure how far a trail or route runs
through each burn ("Crosses the 2020 Cameron Peak burn (4.6 mi)", with what that can mean), keeping the tiles it
reads for offline. Good Today notes burns of the last 5 years (deadfall, flash floods after rain).

**Size:** 71 MB for the US (18,378 burns, Dec 13); a trail page reads one to a few tiles of a few KB.

**Done when:** in Colorado, the Cameron Peak, East Troublesome and Hayman burns show with the right
years, and a trail through Cameron Peak says how many miles cross it.

---

## 5. Night sky

**What it shows:** how dark the night sky is, from satellite measurements of artificial light: dark
sky places for stargazing and camping. For Outdoors.

**Source:** NASA's Black Marble (VIIRS night lights), public domain, about 500 m. The well-known World
Atlas of sky brightness is non-commercial (CC BY-NC), so it isn't used.

**Pipeline (`tools/mapbuild/nightsky.py`, built Dec 13):** the yearly VNP46A4 composite (snow-free, all angles)
for the lower 48, averaged to 1 arc-minute, each place's light spread over the sky around it (distance^-2.5 out
to 150 km), classed into darkness bands (city, suburban, rural, dark, very dark). One small grid file
(`nightsky/v1/us-<year>.bin`, the snow grid's format) rather than PMTiles: the phone draws the overlay and
reads a place's band from it, offline. Checked every quarter on GitHub's own runner
(`.github/workflows/nightsky-yearly.yml`); the download needs a free NASA Earthdata token (a GitHub secret).

**In the app:** a "Night sky" overlay; campsite and shelter pages and the trail weather card show "Night sky:
very dark", saying it's a satellite estimate, and tonight's moon: how much is lit, its phase and when it rises
or sets. The app had no moon times, so they were added (computed on the phone, offline).

**Risks:** satellite light isn't the same as sky brightness overhead (light carries sideways into the
sky). The bands are an estimate, and the wording says so.

**Done when:** the Colorado overlay shows Great Sand Dunes and the West Elks as darkest and the Front
Range cities as brightest, and a campsite page shows its band.

---

## 6. Cell signal

**What it shows:** where each carrier says it has mobile coverage (4G LTE and 5G), as a shaded overlay
with a carrier picker. For all the apps.

**Why:** "will I have signal?" decides whether Live Locator works, whether to bring a satellite messenger,
and where to send a check-in. It pairs with the Live Locator and offline readiness.

**Source:** the FCC's National Broadband Map, mobile coverage data: each provider's coverage by
technology (4G LTE, 5G-NR) and setting (outdoor stationary, in-vehicle), filed twice a year. US
government work, free to redistribute (owner checked the FCC's terms Dec 14, 2026); credit it as "Map layer based on FCC BDC" (`docs/permissions.md`).

**Pipeline (`tools/mapbuild/coverage.py`):**

- Download each major carrier's outdoor coverage files (AT&T, T-Mobile, Verizon; others where present),
  simplify the shapes, and write one vector PMTiles overlay with a carrier and technology field.
- Twice a year, when the FCC publishes a new filing.

**In the app:** a "Cell coverage" overlay with a carrier picker; the offline readiness check and Live
Locator setup say "this route has no claimed coverage for X miles". Labelled as carriers' own claims.

**Size:** large raw (hexagons for the whole US), modest once simplified: to be measured.

**Risks:** carrier claims overstate coverage in mountains and canyons. The wording says "the carrier
claims coverage here", never "you'll have signal". A later improvement could add the app's own
anonymous "signal seen here" reports, with consent; not part of this plan.

**Done when:** in Colorado, the overlay matches the FCC's own map for each carrier at a few checked
places, and a route through a coverage gap is flagged with its length.

Moved to later by the owner on Dec 13; brought back into the current app, before release, on Dec 14 (Session M6), once the FCC's terms were checked.
Colorado published Dec 23, 2026 (FCC filing 2026-06-30): 25,596,317 bytes for AT&T, T-Mobile and Verizon.
The initial archive is Colorado only; the overlay and route gap still need the visual checks in `docs/testing.md`.

---

## Order and sessions

Sessions M1–M6. **M1–M3 and M6 are in the current app** (owner, Dec 13; cell signal, M6, added back Dec 14) and are in the
build sheet before Session 25. Legal to Drive and Ride wait for the Offroad and MTB apps.

| Session | Map | Needs first | Effort |
| --- | --- | --- | --- |
| M1 | Snow today | nothing (extends 21B and Good Today) | small |
| M2 | Fire history | nothing | small |
| M3 | Night sky | nothing | small |
| M4 | Legal to Drive | the Offroad app's start | medium |
| M5 | Ride | the MTB app's start | medium |
| M6 | Cell signal | nothing (pairs with Live Locator and offline readiness) | medium |

## For the owner to decide

- **Pro or Free** for each map (`docs/Free-Pro-Settings.md`).
- **Order:** the table above is a proposal.

## Later

### Our own aerial imagery

Left out of this plan (owner, Dec 13): the maps here have to work in the Free tier, and hosting our own
aerial imagery doesn't fit that. The Aerial base map stays on USGS's `USGSImageryOnly` service (USDA NAIP
up close, to zoom 16, downloadable with an area). Notes for when it's taken up: NAIP is public domain,
each state flown every 2–3 years, free bulk copies on Microsoft's Planetary Computer; the lower 48 would
be roughly 1 TB of tiles at zoom 16 (about $15–20 a month on R2) or 4–5 TB at zoom 17 (about $60–75), to
be measured on Colorado first.
