# Ridgeline Outdoors map build

Our own outdoor vector map, built from OpenStreetMap with [Planetiler](https://github.com/onthegomap/planetiler)
and the schema in [ridgeline-outdoors.yml](ridgeline-outdoors.yml). The result is one
[PMTiles](https://github.com/protomaps/PMTiles) file per region, hosted on Cloudflare R2. The app reads
it with byte-range requests and serves its tiles to every renderer as
`https://outdoors.ridgeline.invalid/{z}/{x}/{y}.mvt` (see `core/data/.../vectormap`).

## Build

Needs Java 21 or newer and Python 3.

```
python tools/mapbuild/build.py colorado
```

Everything downloaded or generated goes into `tools/mapbuild/work/` (ignored by git). Planetiler's and
Geofabrik's checksums are verified.

| Region | OSM extract | Result | Time on a laptop | Heap |
| --- | --- | --- | --- | --- |
| Colorado | 390 MB | 248 MB | about 2.5 min | 6 GB |
| US | 12.3 GB | 7.8 GB | 48.5 min (16 GB RAM laptop) | 6 GB, with about 40 GB of free disk |

Don't pass `--nodemap-type=array` on Windows: Windows has no sparse files, so it writes a real
~90 GB file.

Check a schema change before a long build: `java -jar work/planetiler.jar verify ridgeline-outdoors.yml`.

## Publish to R2

```
pip install boto3
python tools/mapbuild/publish.py colorado --dry-run
python tools/mapbuild/publish.py colorado
```

This uploads `outdoors/<region>-<YYYY-MM>.pmtiles`, then replaces `outdoors/manifest.json`, which the
app reads to find the current file. Credentials (`R2_ACCOUNT_ID`, `R2_ACCESS_KEY_ID`,
`R2_SECRET_ACCESS_KEY`) come from the environment or `~/.gradle/gradle.properties` and are never
printed. The app's map host, `https://maps.ridgelinegps.com` (a custom domain on the bucket), is set as
`RIDGELINE_MAP_BASE_URL` in the repository's `gradle.properties` and read at build time.

## Historic topo maps

[historic.py](historic.py) builds the historic overlay from the USGS Historical Topographic Map
Collection (public domain). States are added to one store, and the store is written out as a single
archive:

```
pip install rasterio pillow pmtiles numpy     # rasterio bundles GDAL
python tools/mapbuild/historic.py CO --bbox -105.35,39.98,-105.25,40.05   # a quick test patch (store "test")
python tools/mapbuild/historic.py CO UT AZ        # add states to the "us" store, then write work/historic-us.pmtiles
python tools/mapbuild/historic.py                 # just rebuild and write the archive
python tools/mapbuild/publish.py us --product historic --version 2026-11-30b
```

- **Selection:** for each map cell, the oldest edition from before 1960 at 1:24,000–1:125,000, one
  scan of it. The lower 48 and DC: 21,505 sheets (about 230 GB of GeoTIFFs, deleted as they're used);
  78 indexed sheets have no GeoTIFF at USGS and are recorded as missing. Alaska, Hawaii and the
  territories aren't built yet.
- **Layering:** older maps are drawn over newer ones, but 1:125,000 sheets count as 15 years newer,
  so a detailed sheet of the same era wins and coarse ones only fill gaps.
- **Processing:** each sheet is cropped to its neatline (in its own datum, usually NAD27) and
  reprojected to Web Mercator at zoom 15, in parallel (`--workers`, default cores − 2). Its tiles are
  kept as WebP in the store; overlapping sheets are composited, lower zooms are built by
  downsampling, and only tiles touched by new sheets are redone.
- **Store:** `work/historic/store-<name>.sqlite` holds each sheet's status and tiles plus the finished
  tiles. A run can be stopped at any point and picks up where it stopped. Lower 48: 135 GB.
- **Output:** the lower 48 is a 60 GB archive. Writing it needs about twice that free (the
  pmtiles writer keeps a temporary copy). Lower 48 on this laptop (8 cores): about 12 hours.
- **Names:** the GeoTIFF's name comes from the index's PDF link, because USGS drops full stops
  ("Mt Harris").
- **Metadata:** the archive lists every sheet (name, year, scale, bounds), so the app can show which
  map you're looking at.
- **Publishing:** give each upload a new `--version` (the default is the month), so phones reading
  the old file never see it change under the same name.

## Trail files

[trails.py](trails.py) builds the trail database the app downloads: one gzipped file of trails per
state, with no database server (DuckDB reads the OSM file directly):

```
pip install -r tools/mapbuild/requirements.txt
python tools/mapbuild/trails.py CO --pbf tools/mapbuild/work/colorado-latest.osm.pbf --version test   # one state, quickly
python tools/mapbuild/trails.py --all                    # every state and DC, from work/us-latest.osm.pbf
python tools/mapbuild/publish.py trails --product trails  # new files to R2, then trails/manifest.json
```

- **Trails:** OSM hiking route relations (`route=hiking`/`foot`, ID `r<relation>`), and named
  footpaths (`highway=path/footway/bridleway/cycleway`, not sidewalks, private or `foot=no`): connected
  ways with the same name become one trail (ID `w<lowest way ID>`), and ways in a route relation of
  the same name are left to it. Named paths under 300 m are dropped. Each trail is a main line plus
  any branches.
- **Measures:** length; ascent and descent from AWS Terrain Tiles at zoom 13 (USGS 3DEP in the US,
  sampled every 25 m, ignoring changes under 3 m); loop if the ends are within 60 m; the start is a
  trailhead or car park within 300 m of an end, else the lower end; geometry simplified to 3 m.
- **Difficulty:** Naismith (5 km/h plus an hour per 600 m of climb) for the hike most people do (a
  loop once round, anything else out and back): easy under 1.5 h, moderate under 3, hard under 5.5,
  else strenuous; an average grade of 15% (or 25%) moves it up one level (or two).
- **Verified:** at least 70% of the trail within 25 m of a USGS National Digital Trails segment
  (from the National Transportation Dataset, public domain); the agency's dog rule is used where it has one.
- **Land manager:** whoever manages most of the land along the trail in USGS PAD-US 4.1 (from its
  map service, cached per state in `work/trails/padus/`); unknown if less than 30% is on PAD-US land.
  The USGS trails' own maintainer field isn't used: Colorado's collection labels most trails "State".
- **Unknowns stay unknown:** dogs and permits are null unless a source says so.
- **Files:** `work/trails/out/<version>/<STATE>.ndjson.gz`, a header line then one trail per line,
  geometry in the app's polyline encoding (parts separated by spaces). A trail across a state line is
  in both files with the same ID. `work/trails/out/manifest.json` lists each state's latest file with
  its own version, path, size and SHA-256; the app checks all of them before installing.
- **Licence:** the files are derived from OpenStreetMap, so they're published under the ODbL at
  public URLs (`maps.ridgelinegps.com/trails/...`), and the app credits OpenStreetMap.
- **Colorado:** 8,769 trails in a 3.0 MB file, 72% verified, built in about a minute (plus a
  one-time download of 4,238 elevation tiles).
- **US (Dec 1, 2026):** 50 states and DC, 146,691 trails, 47.8 MB, 36% verified; about 16 minutes
  for the OSM extraction and 75 for the states. Alaska's PAD-US parcels are huge, so they're fetched a few at a
  time with simpler shapes when the service times out; a parcel that still fails is left out and logged.

### Hiker POIs

[pois.py](pois.py), run by `trails.py` (`--no-pois` leaves them out), adds the points of interest that
matter on foot to each state's file, after its trails (format 2: one `{"poi": ...}` line each, counted
in the header's `poi_count`):

- **Kinds:** drinking water and taps, springs, campsites, shelters and huts (not bus or picnic
  shelters), fire lookouts, ranger stations, trailheads (and car parks within 150 m of a trail's end),
  viewpoints, named peaks, towns and villages within 8 km of a long-distance trail (resupply), lodging,
  toilets, and stream crossings (OSM fords on paths).
- **Near trails only:** water within 500 m of a trail, springs, campsites and shelters within 1 km,
  toilets within 300 m, crossings within 30 m, and so on (`NEAR_TRAIL_M`); peaks and fire lookouts
  anywhere in the state.
- **Each POI** keeps its position, elevation (OSM's `ele`, else the elevation tiles) and the few tags
  the app explains: seasonal, opening hours, fee, drinking water, intermittent, backcountry,
  reservation, capacity, bear box, food storage, description.
- **Extraction:** read from the OSM file once into `work/trails/pois-<pbf name>.sqlite` (points, and
  areas as their centre).
- **Colorado:** 18,368 POIs, adding about 0.2 MB to the state's file.

### Resupply hours and shops (SP3)

`alltheplaces.py` reads selected All the Places CC0 spider GeoJSON files, not the whole release. It keeps
each chain's last good copy in `work/alltheplaces/` (also in the R2 build cache), falls back to earlier
completed runs for partial chains, and preserves older hours when a feature's current hours are blank.
`trails.py --alltheplaces` enriches matched OSM/Overture places and adds missing shops near trails;
`longdistance.py --alltheplaces` enriches town services and lists distinct additional shops. OSM hours win.

```sh
python tools/mapbuild/alltheplaces.py --refresh
python tools/mapbuild/alltheplaces.py --audit tools/mapbuild/work/trails/pois-v6-colorado-latest.sqlite --state CO
python -m unittest discover -s tools/mapbuild -p 'test_alltheplaces.py'
```

### Wildlife and plants near each trail

[wildlife.py](wildlife.py) reads GBIF's monthly occurrence snapshot on AWS
(`s3://gbif-open-data-us-east-1`, public, no account) with DuckDB, and `trails.py` adds what it finds to
each trail. `python tools/mapbuild/trails.py --no-wildlife ...` leaves it out.

- **Records:** iNaturalist research-grade observations in the US, licensed **CC0 or CC BY 4.0** only
  (`LICENCES` in wildlife.py; CC BY-NC, most of iNaturalist, is left out while the app is sold, and
  adding it later is a one-line change and a rebuild). Records with a location uncertainty over 250 m
  are dropped, which leaves out obscured (sensitive) species rather than sharpening them.
- **Extract:** a first pass over the snapshot's small dataset column finds the ~1,200 of ~10,000 files
  holding iNaturalist records, then those are read: `work/wildlife/inat-us-<snapshot>.parquet`, about
  9 million observations of 55,000 species, in about 4 minutes.
- **Per trail:** species seen within 100 m of it at least twice, the 40 most seen, each with its
  observation count and the months it was seen. Species are identified by scientific name (GBIF's
  taxon keys are mid-change). English names come from GBIF's species API, preferring ITIS's name, else
  the one most sources agree on, cached in `work/wildlife/common-names.json`.
- **Format:** the file header has `"species": [[scientific name, English name or null, group], ...]`
  and `"wildlife_attribution"`; each trail has `"species": [[index, observations, month bits], ...]`
  (bit 0 is January). Groups are the app's `SpeciesGroup` names (BIRD, MAMMAL, PLANT, ...).
- **Credit:** "iNaturalist contributors via GBIF.org", with the snapshot date, in the file and the app.

### Hiking routes on the Outdoors map

`build.py` writes the hiking route relations from the trail extraction to
`work/trails/routes-<region>.gpkg` (`trails.write_routes`), and the schema reads it as a second source
into a `route` layer (name, ref, network, and `trail_id` matching the trail files). National routes
(`iwn`/`nwn`) appear from zoom 5, regional (`rwn`) from 7, local from 9. The app draws them as a
translucent band under the trails, coloured by network, with route names from zoom 8 to 12. So
`build.py` needs this folder's Python packages (`pip install -r tools/mapbuild/requirements.txt`).

### Long-distance routes

[longdistance.py](longdistance.py) builds one national file of long-distance routes (the AT, PCT, CDT,
John Muir Trail and Long Trail, and since Session L1 49 more) from the trail extract, after `trails.py`:

```
python tools/mapbuild/longdistance.py                       # all routes, version = today
python tools/mapbuild/publish.py trails --product trails    # uploads it with the trail files
```

- **Sections** are the OSM route relations each route is mapped as (the PCT's "PCT - California
  Section A" to "Washington Section L", the AT and CDT state by state), picked by the rules in
  `ROUTES` and joined in order from the southern terminus (Happy Isles for the JMT). Each keeps its
  trail ID, so the app can open its trail page.
- **Each section** has its length, its climb and descent in the route's direction (as `trails.py`
  measures them), its line, and an elevation profile every 100 m, so a whole route's profile works
  offline. Gaps between sections are recorded, not bridged.
- **Session L1 (Dec 13): 49 more US long trails** (`MORE_ROUTES`: the Arizona, Colorado, Florida, North Country,
  Pacific Northwest, Superior Hiking, Tahoe Rim and Wonderland trails, the Mountains-to-Sea, the Sheltowee Trace and
  the rest of the owner's list, plus the Laurel Highlands Hiking Trail and the Big SEKI Loop). Each is picked by its
  OSM relation IDs or names (OpenLongTrails' list gave the IDs for many), and its line is the shortest way along
  them between its two ends (`main_line`): spurs, side trails and doubled segment relations drop out, gaps of more
  than 200 m stay gaps, and a section starts where the relation changes. A jump across a gap costs 100 times its
  length, so it's taken only where no trail goes round. Loops go round from their northern (or other) extreme;
  the Buckeye Trail, a loop with a branch, keeps every section in order; the Bay Circuit's ends are given.
  Grand Enchantment, Sky Islands Traverse, Sheltowee Trace and Tuscarora are only part mapped and ship with
  their gaps. The **Western Rim Trail** (Hells Canyon), which OSM has only as three pieces, is joined from
  waypoints by BRouter along mapped paths and tracks: [waypoint_routes.py](waypoint_routes.py) writes
  `routes/western-rim.json` (53.6 mi, 26 mi on the named pieces), which the build reads; run it again (with a local
  BRouter server and our routing tiles) when OSM maps more of it. Their miles are approximate and hidden in the app.
- **Checked** against USGS National Digital Trails segments designated as the National Scenic Trail.
- **Trail miles:** the PCT's are calibrated to the Pacific Crest Trail Association's miles (CC BY 4.0, credit in the
  file and on the route page): `landmarks/pct-miles.json` has a landmark every mile, made from the PCTA's
  full centerline GPX by [pct_miles.py](pct_miles.py) (`python tools/mapbuild/pct_miles.py <Full_PCT.gpx>`;
  run it again when the PCTA publishes a new one each January). The AT's are the National Park Service's
  half-mile points: `landmarks/at-miles.json`, downloaded by [at_miles.py](at_miles.py)
  (`python tools/mapbuild/at_miles.py`). The CDT's come from the Forest Service's official CDT centerline:
  `landmarks/cdt-miles.json`, downloaded by [cdt_miles.py](cdt_miles.py) (`python tools/mapbuild/cdt_miles.py`).
  The JMT's are the Inyo National Forest's itinerary miles at its passes, typed into `landmarks/jmt-miles.json`
  with OSM's positions. The Long Trail has no landmark miles yet, so
  their miles are marked approximate and the app hides them. Tests: `python -m unittest tools/mapbuild/test_longdistance.py`.
- **File:** `trails/<version>/long-distance.ndjson.gz` (a header, then one route per line), listed as
  `long_distance` in `trails/manifest.json`. About 3.8 MB with the 54 routes (1.2 MB before Session L1).

## Routing data

[routing.py](routing.py) mirrors the routing data the app's route planner (Session 15) uses with
[BRouter](https://github.com/abrensch/brouter) on the phone: BRouter's 5×5° tiles (`.rd5`, rebuilt from
OpenStreetMap every few days on brouter.de) that touch the 50 states and DC, with the `lookups.dat` and
`hiking-mountain.brf` they were built for.

```sh
python tools/mapbuild/routing.py                              # 92 tiles, about 1.8 GB; unchanged tiles aren't fetched again
python tools/mapbuild/routing.py --only W110_N40              # one tile, for testing
python tools/mapbuild/publish.py routing --product routing    # new tiles to R2, then routing/manifest.json
```

- **Files:** `routing/<version>/<tile>.rd5` and `routing/manifest.json` (each file's path, size and
  SHA-256). The version is the newest tile's date.
- **On the phone:** tiles come with offline map downloads, or when a route needs one and there's a signal.
- **Licence:** OpenStreetMap data, ODbL; credit "© OpenStreetMap contributors" and BRouter. The
  `lookups.dat` in `third_party/brouter` must match the mirrored data; the app uses the mirrored one.

## Historical journeys

The Historical Hikes journeys (Session W6) ship inside the app, and newer ones reach phones from R2 without an app
update. After editing a journey in `tools/historic/journeys/`:

```sh
python tools/historic/build.py                                        # checks them and writes both files, with new revisions
python tools/mapbuild/publish.py journeys --product journeys --dry-run   # what would be uploaded
python tools/mapbuild/publish.py journeys --product journeys             # uploads both, each followed by its manifest
```

There are two files, one per format, and each folder on R2 is its format:

- `journeys/v2/` (the app's file, `core/data/src/main/assets/historic/journeys.json`): every journey, each marked free
  or Pro. Pro journeys (Version 2, Sessions H01–H15, `"pro": true` in the journey) show only their summary on a Free
  account.
- `journeys/v1/` (`tools/historic/v1/journeys.json`): the free journeys only, for apps from before Version 2, which
  can't tell Pro journeys apart and would show them free.

Commit both files, so the next app version ships with them. Phones look for a newer revision when someone opens the
collection. To undo a bad one, undo the edit, build and publish again: the revision always goes up. Both manifests
are checked before either file is uploaded, so a refusal changes nothing on R2. Not part of the monthly rebuild.

## Monthly rebuild

[monthly.sh](monthly.sh) rebuilds and publishes everything: the US Outdoors map (`<YYYY-MM>`), then
every state's trail file (`<YYYY-MM-DD>`) with the latest GBIF snapshot, then deletes superseded
versions on R2, keeping the previous one (`publish.py --prune`). States that fail keep last month's
file, because the live manifest is fetched first.

**Build cache.** A fresh machine would otherwise download about 50 GB each run, so these are kept on R2
under `build-cache/` (public data only; `publish.py cache --pull`, then `--push` every 30 minutes while
the trail files build and once after, so a run that's cut off still saves what it fetched):

- PAD-US parcels per state (`work/trails/padus/v2/`, about 210 MB)
- the USGS trail layers (`work/trails/ntd/trails-<year>/<State>.parquet`, about 1 GB): trimmed from the
  USGS state transportation packages (37 GB, mostly roads) by `trails.usgs_trails`; a new year's folder
  fetches the packages again, so they're refreshed once a year
- elevation tiles (`work/trails/dem/13/`, about 100,000 tiles, 11 GB), bundled into one tar per 64 columns
  with an index of tile counts, so only bundles that gained tiles are sent again
- English species names (`work/wildlife/common-names.json`)
- the US iNaturalist observations from GBIF's monthly snapshot (`work/wildlife/inat-us-<date>.parquet`),
  about 37 minutes to extract, so a re-run in the same month skips it. Only the newest snapshot is kept
  on R2; an older one is deleted when the next month's is saved, and never replaces a newer one
- the US OSM extract (`work/us-latest.osm.pbf`, 12.3 GB). Geofabrik's server was too slow to send a whole
  copy within one run (Dec 13 and 15: about 1 MB/s, then stalled), so the job updates the cached copy
  with Geofabrik's daily change files instead (`build.py us --extract-only --update`, about 10 MB a day,
  using pyosmium) and saves it straight back. It downloads a whole copy only when there's none in the
  cache or the update fails (change files are kept about 3 months, and Geofabrik restarts them now and
  then).

To fill the cache from a computer that already has them (needs the R2 keys there, as for publishing):

```sh
python tools/mapbuild/trails.py --all --usgs-only   # trims the USGS packages already downloaded
python tools/mapbuild/publish.py cache --push       # uploads whatever R2 doesn't have yet
python tools/mapbuild/publish.py cache --push --only osm   # or just one: padus, ntd, wildlife, osm, inat, dem, alltheplaces
```

`--push` sends any file whose size differs from R2's copy, so an older local file replaces a newer one:
once the monthly job is keeping the extract up to date, leave `osm` out of a push from home.

[.github/workflows/monthly-maps.yml](../../.github/workflows/monthly-maps.yml) runs it on the 3rd of each
month (or by hand, optionally trails only). It creates a Hetzner Cloud machine (default `cpx51` in
Ashburn: 16 vCPU, 32 GB, 360 GB), copies this folder and the R2 credentials over SSH, follows the log,
and always deletes the machine (and any left by an earlier run) at the end. It needs the repository
secrets `HCLOUD_TOKEN`, `R2_ACCOUNT_ID`, `R2_ACCESS_KEY_ID` and `R2_SECRET_ACCESS_KEY`.

Versions must change every run: published files are cached as immutable, so a trail version is never
reused (a second build on the same day needs a suffix, e.g. `2026-12-01b`).

## Daily snow depth

`snow.py` (Session M1) turns NOAA NOHRSC's SNODAS snow depth for the day (from NSIDC's archive, public
domain) into the phone's own file: whole inches, one byte a cell, in 1° blocks compressed one by one,
under 1 MB for the lower 48 in mid-December. The phone keeps the latest, draws the Snow depth overlay from it
and works out snow along trails and routes, offline too.

```sh
python tools/mapbuild/snow.py                    # the newest day, into work/snow/
python tools/mapbuild/snow.py --publish          # ... then snow/v1/us-<yyyymmdd>.bin and snow/v1/manifest.json on R2
python -m unittest tools/mapbuild/test_snow.py
```

[.github/workflows/snow-daily.yml](../../.github/workflows/snow-daily.yml) runs it on GitHub's own runner at
13:30 and 19:30 UTC (a day already published is skipped) and keeps a week of files on R2. It needs the same
R2 secrets as the monthly rebuild.

## Fire history

`burns.py` (Session M2) builds the Fire history overlay: MTBS's burned area boundaries since 1984 (USGS and
USFS, wildfires of about 1,000 acres in the West and 500 in the East; prescribed burns left out), plus NIFC's
all-years WFIGS perimeters for the wildfires of 500 acres or more of this year and the two before that MTBS
hasn't assessed yet (matched by IRWIN ID, name and year, or place). Both are public domain. Planetiler turns them
into vector tiles to zoom 12, one `burns` layer with `name`, `year`, `acres` and `src`. Dec 13: 18,378 burns
(17,247 MTBS, 1,131 NIFC), 71 MB, about 3 minutes on a laptop after the 420 MB MTBS download.

```sh
python tools/mapbuild/burns.py                                  # work/burns-us.pmtiles (MTBS kept in work/burns/)
python tools/mapbuild/burns.py --refresh                        # ... downloading MTBS again
python tools/mapbuild/publish.py us --product burns --prune     # burns/us-<YYYY-MM>.pmtiles and burns/manifest.json
python -m unittest tools/mapbuild/test_burns.py
```

The app colours burns by years since the fire, and reads the same tiles at zoom 12 to say how far a trail or
route runs through each burn. [.github/workflows/burns-monthly.yml](../../.github/workflows/burns-monthly.yml)
runs it on GitHub's own runner on the 2nd of each month, with the same R2 secrets as the monthly rebuild.

## Night sky

`nightsky.py` (Session M3) builds the Night sky bands: NASA's Black Marble yearly night lights (VNP46A4, the
snow-free, all-angle composite, public domain, 15 arc-seconds) for the 28 tiles over the lower 48. It averages
them to 1 arc-minute cells, spreads each cell's light over the sky around it (weights falling as distance^-2.5
out to 150 km, so a city's glow reaches the mountains beside it), and sorts the result into five bands: very
dark, dark, rural, suburban, city. The file has the snow grid's blocks with its own tag (`RNSKY1`), and goes to
`nightsky/v1/us-<year>.bin` with `nightsky/v1/manifest.json`. The phone draws the overlay and reads a place's
band from it, offline.

The downloads need a free NASA Earthdata login: make a token at urs.earthdata.nasa.gov (Generate Token) and set
it as `EARTHDATA_TOKEN`. It's kept only as a GitHub secret; the listing itself needs no login. Raw tiles are
deleted as they're read unless `NIGHTSKY_KEEP_RAW` is set.

```sh
EARTHDATA_TOKEN=... python tools/mapbuild/nightsky.py               # the newest year: work/nightsky-us-<year>.bin
EARTHDATA_TOKEN=... python tools/mapbuild/nightsky.py --year 2024
python tools/mapbuild/nightsky.py --publish                         # ... and put it on R2 (R2_* as for publish.py)
python -m unittest tools/mapbuild/test_nightsky.py
```

The band thresholds (`THRESHOLDS`) are set from the log's check places (Great Sand Dunes and the West Elks
darkest, Denver and Manhattan city). [.github/workflows/nightsky-yearly.yml](../../.github/workflows/nightsky-yearly.yml)
runs it on GitHub's own runner on the 15th of January, April, July and October (a new year's composite comes
out in the spring), with `EARTHDATA_TOKEN` and the R2 secrets.

## Cell coverage

`coverage.py` (Session M6) builds carrier-claimed outdoor mobile coverage from FCC BDC raw GeoPackages
(not H3 hexagons or measured signal). The initial publication is Colorado; `--states all` builds the
50 states plus DC. AT&T, T-Mobile and Verizon are grouped by brand;
4G LTE and 5G-NR are kept, and 5G at 7/1 is preferred over 35/3 (the wider claim). GDAL rasterizes
raw records at 0.001 degrees (about 110 m at the equator); single-cell seams are joined and islands
smaller than four cells are dropped below the grid's reliable scale. Connected cells are then vectorized
once per carrier with `4g`, `5g` or `4g+5g` fields, so a filing with millions
of records does not need a giant in-memory union. The archive includes
state boundaries to distinguish a published area with no claim from a missing area or carrier. The
workflow defaults to nationwide and checks quarterly for a new FCC filing or expanded scope. It runs
five states per batch, two batches at once (under the FCC's 10 calls/minute limit), then assembles the
compressed batch files into one PMTiles archive. Raw ZIPs and extracted GeoPackages are deleted after
each file; state rasters are deleted after vectorization. Alaska uses a 0.003-degree grid and Hawaii
0.002 degrees to keep their large bounding boxes within runner memory; other states use 0.001.
The assembled archive is kept as an artifact; choose `publish` when running it by hand to publish to R2
after review. Nationwide archives for the same FCC filing use a distinct key, so Colorado stays available
until the nationwide manifest is explicitly published.
If a batch fails, rerun with `reuse_run` set to the earlier run ID and `date` set to that same filing;
successful batches are reused. If a carrier has no matched filing in a state, it stays unknown there
rather than becoming a claim of no coverage (for example Alaska/T-Mobile in the June 2026 listing).
If a listed current file is unavailable in both formats and on both FCC hosts, the previous filing
is tried for that exact provider/state/technology; if found, its date is kept on the vector features
and in the manifest's `fallbacks` list. If neither filing can be downloaded but the carrier has another
technology in that state, the build keeps that technology and records the unavailable one in `missing`.

```sh
python tools/mapbuild/coverage.py --states 08 --list
python tools/mapbuild/coverage.py --states 08
python tools/mapbuild/coverage.py --states all --batch-plan --batch-size 5
python tools/mapbuild/coverage.py --states all
python tools/mapbuild/publish.py us --product coverage --version 2026-06-30 --prune
python -m unittest discover -s tools/mapbuild -p test_coverage.py
```

Set `FCC_API_USERNAME` and `FCC_API_HASH` (the FCC username and public-data API token) as GitHub secrets
or local environment variables; never put them in the repository or app. The FCC API requires an account
and allows 10 calls per minute; the build retries a throttled download. Publishing also uses the standard
R2 secrets. The FCC data is public domain; credit "Map layer based on FCC BDC" and "Source data: FCC
Broadband Data Collection". The feature is Free, and a carrier claim is not a signal guarantee.

## Try a build on the emulator without uploading

Debug builds read `files/dev-outdoors.pmtiles` (and `files/dev-historic.pmtiles`) in the app's data,
if present, instead of R2:

```
adb push tools/mapbuild/work/outdoors-colorado.pmtiles /data/local/tmp/dev-outdoors.pmtiles
adb shell run-as com.jamesellette.trailmaster.debug sh -c "mkdir -p files && cp /data/local/tmp/dev-outdoors.pmtiles files/"
adb shell rm /data/local/tmp/dev-outdoors.pmtiles
```

(In Git Bash, set `MSYS_NO_PATHCONV=1` first so the device paths aren't rewritten.)

## Licences

- Map data: © OpenStreetMap contributors, ODbL. The tiles are a produced work; the app credits OSM.
- Fonts: Noto Sans glyphs (SIL Open Font License), Latin and symbol ranges bundled in
  `feature/map/src/main/assets/glyphs` with `OFL.txt`.
- Trail files: derived from OpenStreetMap, so published under the ODbL at public URLs. USGS National
  Digital Trails, PAD-US and 3DEP elevation are public domain.
- Wildlife: iNaturalist observations via GBIF, CC0 and CC BY 4.0 records only; credited as
  "iNaturalist contributors via GBIF.org" with the snapshot date. Species names, counts and months are
  kept, not photos or observers' notes.


## Recreation.gov campgrounds and permits (R1)

Run `python tools/mapbuild/test_ridb.py` and `python tools/mapbuild/ridb.py` with Python 3.12.
The latter downloads the [daily CSV ZIP](https://ridb.recreation.gov/download) into
`work/ridb/data.zip` and writes `work/ridb/places-v1.db.gz`. Use `--reuse` to work offline
from that ZIP. To refresh the bundled starter, copy the validated output to
`core/data/src/main/assets/ridb-v1.bin` and rerun RecreationCatalogTest. Its sample
fees and limits may change with a new export.

The monthly workflow uses `--publish` with the existing R2 credentials to replace
`ridb/places-v1.db.gz` in one upload after the build checks all three point types.
The object is a gzip file, served without Content-Encoding. Phones revalidate it
with ETag. Keep the v1 schema stable for installed clients. No RIDB credential is
needed and no reservations, photos or visitor records are imported.


## National park visitor centers and campgrounds (SP2)

Run `python test_nps.py` and `python nps.py` from `tools/mapbuild` with Python 3.12. The latter
reads `/visitorcenters`, `/campgrounds` and `/parks` from the NPS API with the `NPS_API_KEY`
environment variable (or `DEMO_KEY`, a few requests an hour, when not publishing), saves the JSON
in `work/nps/` and writes `work/nps/places-v1.db.gz`. Use `--reuse` to rebuild from that JSON.
Campgrounds are matched to the Recreation.gov catalog (the bundled `ridb-v1.bin`, or R2's copy
when publishing) by booking link, else by the same name within 800 m. To refresh the bundled
starter, copy the output to `core/data/src/main/assets/nps-v1.bin` and rerun ParkPlaceCatalogTest.

The monthly workflow (`nps-monthly.yml`, the day after the RIDB job) uses `--publish`: it refuses
fewer than 400 of either kind, or a drop of more than 10% against the published copy, so phones
keep the last good file. Phones revalidate `nps/places-v1.db.gz` with ETag. Keep the v1 schema
stable. No photos are imported.
