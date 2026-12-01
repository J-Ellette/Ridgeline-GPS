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
