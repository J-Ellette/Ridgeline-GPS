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

## Try a build on the emulator without uploading

Debug builds read `files/dev-outdoors.pmtiles` in the app's data, if present, instead of R2:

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
