# DroidScope Android Audit Report â€” Ridgeline-GPS (reviewed)

- **Original DroidScope grade:** B (84/100)
- **Source:** GitHub Repository (https://github.com/J-Ellette/Ridgeline-GPS)
- **Files Analyzed:** 969 files Â· 284,888 lines
- **Generated:** 12/19/2026, 7:36:05 PM

## Executive summary

**Neither Android runtime graph showed an unresolved conflict for the four dependencies flagged by DroidScope.** Gradle selected the same versions for debug and release. Keep the current catalog versions. The suggested downgrades would move the app away from its current dependency set without addressing a demonstrated failure.

The ten entries cover seven distinct issues. Room, Firebase BoM and App Check each appeared twice. The five high-severity entries all concern dependency resolution. The follow-up introduced the Firebase BoM for the optional debug messaging pilot. App Check depends on which backend needs protection. Sentry already provides crash reporting in configured builds.

The original grade and scanner counts below are retained for comparison. This review did not rerun DroidScope, calculate a new score, build a signed release or test production telemetry.

## Review of all ten findings

Numbers follow the original report order. Severity comes from DroidScope.

| Original entries | Severity | Subject | Review and action |
| --- | --- | --- | --- |
| 1, 5 | High | Room runtime | Both variants select `2.8.5`. Keep the shared Room version for runtime, compiler and tests. |
| 2 | High | Coroutines Core | Both select `1.11.0`. The older transitive requests resolve to that version. |
| 3 | High | Lifecycle ViewModel Compose | Both select `2.11.1`. Hiltâ€™s similarly named artifact has its own version. |
| 4 | High | Coroutines Android | Both select `1.11.0`. The cited module already uses `api(libs.kotlinx.coroutines.android)`, identical to the proposed fix. |
| 6, 8 | Medium | Firebase BoM | Replaced the direct version pin with BoM 33.16.0. Messaging remains at 24.1.2. |
| 7, 9 | Medium | Firebase App Check | Evaluate against specific services and endpoints. The FCM dependency alone does not establish an exposed backend. |
| 10 | Low | Crashlytics | Sentry is already integrated. Verify release configuration and crash capture before considering another reporting SDK. |

## Dependency evidence

The [version catalog](gradle/libs.versions.toml) supplies the versions used by [data](core/data/build.gradle.kts), [model](core/model/build.gradle.kts), [database](core/database/build.gradle.kts) and [account](feature/account/build.gradle.kts). These modules already use catalog aliases for the cited dependencies.

| Artifact | Examples of earlier requests in the graphs | Debug selected | Release selected |
| --- | --- | --- | --- |
| `androidx.room:room-runtime` | 2.7.0 | 2.8.5 | 2.8.5 |
| `org.jetbrains.kotlinx:kotlinx-coroutines-core` | 1.8.1, 1.9.0, 1.10.2 | 1.11.0 | 1.11.0 |
| `androidx.lifecycle:lifecycle-viewmodel-compose` | 2.10.0, 2.11.0 | 2.11.1 | 2.11.1 |
| `org.jetbrains.kotlinx:kotlinx-coroutines-android` | 1.7.3, 1.8.1, 1.9.0 | 1.11.0 | 1.11.0 |

For example, `2.7.0 -> 2.8.5` means Gradle selected Room 2.8.5 for a dependency requesting 2.7.0. These results establish version selection for the two app runtime configurations. They do not establish binary compatibility on every device or cover every moduleâ€™s test classpath.

### Reproduce the checks

Run from the repository root in PowerShell with dependencies cached. Remove `--offline` if the cache is incomplete.

```powershell
.\gradlew.bat --offline :app:dependencies --configuration debugRuntimeClasspath
.\gradlew.bat --offline :app:dependencies --configuration releaseRuntimeClasspath
.\gradlew.bat --offline :app:dependencyInsight --dependency androidx.room:room-runtime --configuration releaseRuntimeClasspath
```

The first two commands were run during review. The third is an optional diagnostic for tracing a particular request. DroidScope also reported one outdated artifact without naming it. Verify its identity and compatibility before scheduling an upgrade.

## Firebase, crash reporting and Supabase

### Firebase Messaging

[Guardian](core/guardian/build.gradle.kts) now uses the [Firebase Android BoM](https://firebase.google.com/docs/android/learn-more#bom) through the version catalog. Both the platform and versionless Messaging dependency are conditional debug dependencies. The pilot is selected by `app/src/debug/google-services.json` or the `guardianFcmCompileTest` property. The flag alone does not configure a working Firebase project.

BoM 33.16.0 preserves Messaging 24.1.2. Its Installations constraint is 18.0.0, up from the previous graph’s 17.2.0. The release graph excludes Messaging.

### App Check

[Firebaseâ€™s supported services](https://firebase.google.com/docs/app-check) do not list FCM as a directly enforced App Check service. The original report did not demonstrate Android use of Firestore, Firebase Storage or callable Functions. The absence of local rules files alone cannot establish deployed access policies.

For an endpoint on Cloudflare or Supabase, identify the abuse scenario and design server-side token verification before enabling enforcement. Keep authentication, authorization and quotas in place. Test debug, sideloaded and Play-distributed builds before making any attestation requirement mandatory.

### Crash reporting

[CrashReporting.kt](app/src/main/java/com/jamesellette/trailmaster/CrashReporting.kt) initializes Sentry when `SENTRY_DSN` is configured. The implementation excludes screenshots, view hierarchies, session replay and default personal information. [Release build configuration](app/build.gradle.kts) enables minification and conditions mapping uploads on a Sentry token. Verify that a controlled test crash produces a readable stack trace without coordinates or other sensitive hike data. Retain Sentry unless a documented gap justifies a second SDK.

### Supabase

The scanner reported migrations, row-level security and `auth.uid()` usage, and no detected service-role key in the client. These are limited static observations. Verify authorization with cross-account tests. A project using PostgREST directly does not need a new Kotlin SDK or Ktor engine solely to clear a scanner suggestion.

## Remediation and remaining release checks

- [x] **Database upgrades.** [MigrationTest](core/database/src/test/java/com/jamesellette/trailmaster/core/database/MigrationTest.kt) now exercises 24 to 25, 25 to 26 and 22 to 26. All 23 migration tests passed. The new tests verify trail geometry, wiki and transit defaults, preservation of existing wiki data, saved hike distance and offline download state.
- [x] **Runtime dependencies.** [The Gradle check](gradle/check-runtime.gradle) compares the four resolved modules with their catalog versions and checks Messaging scope. Both runtime graphs passed locally with the pilot enabled. Run `./gradlew --no-configuration-cache -I gradle/check-runtime.gradle :app:checkRuntimeVersions` to repeat.
- [x] **Pull-request configuration.** [Android CI](.github/workflows/android.yml) separates pull-request checks from signing. It checks ordinary and pilot dependencies, runs lint and tests, and compiles the pilot without requiring Firebase registration. [Dependabot](.github/dependabot.yml) checks Gradle updates weekly. Both YAML files parsed locally. Confirm execution on the first pull request.
- [x] **Manifest inspection.** Reviewed the merged phone release manifest. Entry points include imports, health rationale and permission usage, sign-in redirect, watch integration, recording boot receiver and quick settings tile. The permission usage alias and tile require platform permissions. No export flags changed.
- [ ] **Intent behavior.** Test valid and malformed imports, sign-in returns, watch actions and recording shortcuts on a device. Confirm unexpected inputs cannot trigger recording without user intent.
- [ ] **Release behavior.** R8 minification, resource shrinking and mapping configuration are present. Exercise a minified build through startup, serialization, sync and sign-in. Verify Sentry mapping and privacy with a controlled test crash.
- [ ] **Firebase pilot.** Verify token registration, refresh and receipt on a handset after the Installations update. Decide on App Check only for endpoints with an identified need and server verification.
- [ ] **Follow-up audit.** Rerun DroidScope and compare distinct findings against the resolved graphs.

## Follow-up documentation review

All 13 supplemental `missing-docstring` findings were confirmed and addressed with JSDoc. The scanner marked two high and eleven low. Those labels describe documentation findings. The review identified no runtime defect from the missing comments. These findings are separate from the original ten and do not change the recorded score.

| Source | Documented functions | Scanner severity |
| --- | --- | --- |
| [3D terrain](feature/map/src/main/assets/terrain3d/terrain3d.js) | `send`, `distance`, `bearing`, `prepareRoute`, `hideDot`, `cameraAt`, `frame`, `startFrames`, `apply` | Low |
| [Account deletion](supabase/functions/delete-account/index.ts) | `reply` | High |
| [Member picture](supabase/functions/member-picture/index.ts) | `none` | Low |
| [Alert email](supabase/functions/send-alerts/index.ts) | `rpc`, `send` | Low for `rpc`, high for `send` |

The source edits only add comments. Confirm scanner recognition on the next DroidScope run.

## Original scanner metrics

The following figures are transcribed from DroidScope. Its Gradle summary counted 74 artifacts, one unnamed outdated artifact and four alleged conflicts. The original cloud composite was B (85/100), with Firebase at 73/100 and Supabase at 96/100.

| Category | Original score |
| --- | ---: |
| Architecture & DI | 90/100 |
| Kotlin & Concurrency | 88/100 |
| Jetpack Compose & UI | 92/100 |
| Gradle & Build Config | 74/100 |
| Security & Permissions | 85/100 |
| Testing & Maintainability | 82/100 |
| Cloud, Firebase & Supabase | 86/100 |

## Codebase File Breakdown
| Language / Type | Extension | Files | Lines |
| --- | --- | ---: | ---: |
| Kotlin | `.kt` | 476 | 121,939 |
| Config JSON | `.json` | 145 | 114,000 |
| Android XML & Manifest | `.xml` | 127 | 8,811 |
| Java | `.java` | 103 | 16,660 |
| Python Scripts | `.py` | 60 | 16,642 |
| Gradle Kotlin DSL | `.kts` | 25 | 1,158 |
| SQL Migrations & Schema | `.sql` | 21 | 5,233 |
| Version Catalog (TOML) | `.toml` | 7 | 396 |
| Gradle Properties | `.properties` | 4 | 38 |
| ProGuard / R8 Rules | `.pro` | 1 | 11 |
