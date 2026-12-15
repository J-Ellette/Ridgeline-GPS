# Open-data upgrade: what changed and how to restore it

Three upgrades: Mapterhorn terrain tiles, the RIDB (Recreation.gov) campground and permit lookup, and Wikidata peak data.
Each section lists what the code said before. Old values are also kept as comments where that was practical.

## 1. Mapterhorn terrain tiles (replaces the AWS Terrain Tiles)

| File | Before | After |
|---|---|---|
| `core/model/.../MapLayer.kt` `TERRAIN_DEM_TILES` | `https://s3.amazonaws.com/elevation-tiles-prod/terrarium/{z}/{x}/{y}.png` | `https://tiles.mapterhorn.com/{z}/{x}/{y}.webp` |
| same, `DEM_TYPICAL_TILE_BYTES` | `95_000L` | `130_000L` |
| same, `TERRAIN_ATTRIBUTION` | `"Terrain Tiles (Mapzen, AWS)"` | `"Terrain © Mapterhorn (mapterhorn.com/attribution)"` |
| same, new | (none) | `DEM_TILE_SIZE = 512` |
| `feature/map/.../MapStyle.kt` (~171) | `"tileSize": 256` | `"tileSize": ${MapLayers.DEM_TILE_SIZE}` |
| `feature/map/.../terrain/MapHttp.kt` `SlopeTiles.elevations` | `if (dem.width != size \|\| dem.height != size) return null`, then `getPixels` of 256 × 256 and `return SlopeShader.decodeTerrarium(rgb)` | accepts 256 or 512 px; 512 px tiles go through the new `halve()` (2 × 2 average) |
| `core/model/.../OfflinePlannerTest.kt` (104, 120) | `https://s3.amazonaws.com/elevation-tiles-prod/terrarium/13/`, `terrarium/10/…png` | `https://tiles.mapterhorn.com/13/`, `mapterhorn.com/10/…webp` |
| `app/src/androidTest/.../OfflineDownloadTest.kt` (110) | `"terrarium/15/" in it` | `"mapterhorn.com/15/" in it` |

Restore: put the three old constants back (they are commented in `MapLayer.kt`), set `tileSize` back to 256 in `MapStyle.kt`,
and revert the two test URLs. `halve()` and the 512-px branch can stay; they are harmless for 256 px tiles.

Notes: Mapterhorn tiles are lossless WebP, 512 px, Terrarium encoding, to zoom 16. The app still stops at zoom 15 and
downsamples to the 256 px grid that slope, contours, Horizons and 3D assume. **Offline maps downloaded before this change hold
the old AWS tiles under old URLs, so re-download them to get the new elevation data.**
Credit: https://mapterhorn.com/attribution (per-source licences in `download.mapterhorn.com/attribution.json`).

## 2. RIDB campgrounds and permit offices

All new; nothing to restore except to delete it:

- `tools/share-worker/src/ridb.js`, `test/ridb.test.js`; route + import in `worker.js` (`GET /api/ridb/facilities?lat=&lon=`); secret note in `wrangler.toml`.
- `core/model/.../TrailExtras.kt`: `RecFacility`, `RecFacilities`.
- `core/data/.../hazards/RecFacilitiesRepository.kt`, test `RecFacilitiesParsingTest.kt`.
- `feature/trails`: `TrailViewModel.facilities`; `TrailScreen.kt` `About(trail, facilities)` (was `About(trail)`); strings `trail_rec_*`.

Before: the trail page had only the "Check permits on Recreation.gov" search button, which is still there as the fallback.
The key lives only in the Worker (`npx wrangler secret put RIDB_API_KEY`, then `npx wrangler deploy`). It is never in the app.
The RIDB field names were written from memory and not checked against live data, and the RIDB terms need a read-through by the owner.

## 3. Wikidata peak elevation and prominence

- New `tools/mapbuild/peaks_wikidata.py` writes `work/trails/wikidata-peaks.json` (CC0 data).
- `tools/mapbuild/pois.py`: `Pois.__init__` loads that file if present; peaks without an OSM `ele` take Wikidata's before the DEM is sampled; a `prominence_m` detail is added when known. Without the file nothing changes.
- Kotlin: `PoiNote.Prominence` in `Pois.kt`, rendered in `ExplorePois.kt`, string `poi_note_prominence`.

Restore: delete the Wikidata block in `pois.py`; the Kotlin note simply never shows.
GNIS (springs, falls) was not implemented.
