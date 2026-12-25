# Third-party attribution (TS01)

`register.json` is the source of truth. It records shipped and reference-only components, their source, revision, local paths, affected builds, licenses, required notices, changes, review dates and where users see credit. The register distinguishes Trail Sense code (MIT) from its survival guide (CC BY-SA 4.0); neither was imported by TS01. TS02 adapts selected general guide summaries, while upstream medical/procedural text, translations and illustrations remain excluded pending review.

## Refresh and verify

```sh
./gradlew attributionDependencies
python tools/attribution.py inventory
python tools/attribution.py generate
python tools/attribution.py check
python -m unittest discover -s tools -p 'test_attribution.py'
```

On Windows use `.\gradlew.bat` and `python`. The Gradle task resolves `:app` and `:wear` release runtime graphs, including transitive components and per-build versions. `inventory` adds new coordinates from that snapshot; review their POM licenses, upstream sources and any embedded NOTICE before accepting them. It preserves manually recorded notices and records existing unresolved entries as warnings. New unregistered coordinates or versions fail the check. A missing required notice or license file always fails and names the component.

`generate` writes the offline index to `feature/profile/src/main/assets/third-party-notices.json` and copies required notices to `feature/profile/src/main/assets/third-party-notices/`. Commit both the register and generated assets. The Profile screen reads them without network access; source links are optional online follow-ups. Point-of-use credits remain on the map, route editor, tide card and content pages.

`fetch-licenses` and `fetch-notices` refresh canonical, redistributable license texts and pinned upstream notices. They are maintenance commands, not build-time network requirements. The Android SDK terms are summarized locally with a link to the full terms; do not replace that summary with an unverified copy.

TS02's guide pack is maintained separately: `python tools/survival_guide.py check` validates its pinned revision, review records, images, accessible text and offline license. `generate` recreates the Ridgeline-owned illustrations and copy; `inventory` refreshes the public upstream chapter/asset inventory. The pack is CC BY-SA 4.0; upstream medical/procedural text and illustrations remain excluded.

TS03 is an independent implementation. Reference revision `0bf44bc619c0e3d59174cc9773431051702902fe`: `tools/diagnostics/ui/DiagnosticsFragment.kt`, `tools/sensors/ui/SensorDetailsFragment.kt`, `tools/level/ui/LevelFragment.kt` and `settings/ui/CalibrateCompassFragment.kt`. No upstream code was copied; Ridgeline reuses its own compass orientation and recorder listener ownership.

TS04 is an independent extension of Ridgeline's existing `PressureTrend`. Reference revision `9f554053b499070b82c8684a6ffcfd89d53b6f86`: `tools/weather/domain/forecasting/PressureTendencyCalculator.kt`, `tools/weather/domain/forecasting/ForecastPressures.kt` and `tools/weather/domain/sealevel/PressureCalibration.kt`. No upstream code was copied; Ridgeline retains its 1/3 hPa thresholds and 90-minute minimum and does not claim atmospheric-tide correction.

## Review rules

- Pin the upstream revision and relevant files before copying. Record modifications and dates; retain MIT/BSD copyright and permission notices and Apache NOTICE files.
- Keep data terms separate from software terms. OSM-derived databases remain ODbL; do not use OSM tile servers for offline bulk downloads.
- Do not import a new component with an unresolved license, translation or illustration. Existing unresolved components remain visible in the register and as warnings; they are not approval for a new import.
- The register currently flags Mapterhorn per-source terms, Recreation.gov offline redistribution, avalanche.org terms, Hawaii source terms and the CameraX core dual-license notice for follow-up. The app's existing Material-style icon paths are tracked under Google's Apache 2.0 repository license; the earlier CC0 icon wording was not a verified source.
