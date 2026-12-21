# Ridgeline GPS

Ridgeline GPS is an offline-first hiking app for Android, built with Kotlin and
Jetpack Compose. The initial project setup targets Android phones; Wear OS
support is developed in its own module.

See the [Android app family guide](docs/app-family.md) for the shared modules and proposed Guardian, MTB and Offroad applications.

## Requirements

- JDK 17
- Android SDK 37

## Build

On Windows:

```powershell
.\gradlew.bat assembleDebug
```

The debug APK is written to `app\build\outputs\apk\debug\app-debug.apk`.

## Modules

- `:app` — Android application
- `:core:*` — shared model, data, database, location, and UI foundations
- `:feature:*` — map, trails, planner, recording, offline, safety, first aid, Historical Hikes, and profile
- `:core:watch` — the messages the phone and watch apps exchange
- `:wear` — the Wear OS app: the phone's display and remote, and heart rate. The debug APK is written to `wear\build\outputs\apk\debug\wear-debug.apk`; it works only with a phone app signed with the same key (debug with debug)
- `tools/watch/bridge.py` — carries messages between a phone emulator and a watch emulator, debug builds only
- `tools/historic/` — builds the Historical Hikes journeys file (`python tools/historic/build.py`); every passage is checked against its public-domain book. Publish it to phones with `python tools/mapbuild/publish.py journeys --product journeys`

## Security

Report security problems privately: see [SECURITY.md](SECURITY.md).

## License

Proprietary: all rights reserved (see [LICENSE](LICENSE)). SPDX-License-Identifier: LicenseRef-Proprietary
