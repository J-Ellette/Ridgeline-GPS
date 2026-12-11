# Ridgeline GPS

Ridgeline GPS is an offline-first hiking app for Android, built with Kotlin and
Jetpack Compose. The initial project setup targets Android phones; Wear OS
support is developed in its own module.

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
- `:wear` — Wear OS companion foundation
- `tools/historic/` — builds the Historical Hikes journeys file (`python tools/historic/build.py`); every passage is checked against its public-domain book. Publish it to phones with `python tools/mapbuild/publish.py journeys --product journeys`
