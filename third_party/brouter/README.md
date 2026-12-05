# BRouter (vendored)

The routing engine behind Ridgeline GPS's route planner (Session 15): [BRouter](https://github.com/abrensch/brouter)
by Arndt Brenschede and contributors, MIT licence (`LICENSE`, which must ship with the app's open-source notices).

- **Version:** v1.7.10, commit `4d2639af77ea5ed9c30d3e400764eb6f9e8522da`.
- **What's here:** the main Java sources of `brouter-core`, `brouter-mapaccess`, `brouter-codec`,
  `brouter-expressions` and `brouter-util`, unchanged, and from `misc/profiles2` the `hiking-mountain.brf`
  profile and `lookups.dat` (in `src/main/resources/brouter/`).
- **Not here:** the server, the map creator and the Android app.
- **Our additions:** `src/main/java/btools/router/WayTags.java` (Session 16B) reads the way tags BRouter
  records on a found track, for the route planner's difficult-section warnings; `TurnHints.java` (Session 20B)
  reads its turn instructions (voice hints) and the ways at each junction, for the junction cues. Keep them
  when updating.

**To update:** clone the new tag, copy those five modules' `src/main/java` over `src/main/java` here (after
deleting the old files, except `WayTags.java` and `TurnHints.java`), copy the two profile files, and update the version and commit above and in
`build.gradle.kts`. `lookups.dat` must match the routing data (`.rd5`) that `tools/mapbuild/routing.py` mirrors.
