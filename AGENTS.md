# SpeedDaemon development guide

SpeedDaemon is a foreground Android GPS speedometer for the Samsung Galaxy S26+. Continue the existing Kotlin and Jetpack Compose app in `C:\Projects\SpeedDaemon`. The private GitHub repository is `vmatsenko-afk/SpeedDaemon`.

## Start a session

- Read README.md and MAPS.md. Check Git status, diffs, branch and remotes before editing. Preserve local changes and inspect the relevant source and tests.
- Keep the supplied Downloads folder, Prompt.txt and SpeedDaemon.bundle local. Stage files explicitly. Keep signing material, local.properties, raw extracts and build outputs out of Git.
- Keep the app usable offline without accounts, ads, subscriptions or navigation services. Update the guides and regression tests when behavior changes.

## Behavior to preserve

Source lives in `app/src/main/java/com/speeddaemon/app`. Tests use the same package under `app/src/test/java`.

- **Dashboard.kt and MainActivity.kt** show large digital MPH, a smaller US speed-limit sign and a settings gear. Default to portrait. Switch view mode enables sensor rotation without ending trips. Keep the screen awake by default while driving and during map transfers. Leave system timeout settings alone.
- **Drive.kt and SettingsUi.kt** compare the rounded displayed speed to the limit. Caution defaults to yellow at +3 MPH (1–5). Warn defaults to red at +10 MPH (strictly above Caution, up to 20). Both are independently enabled by default. Red wins. Sound defaults off and beeps once on entering red with a 12-second cooldown. Smoothing defaults on.
- **GPS and Roads.kt** require foreground precise location. Clear stale readings after four seconds. Require accuracy of 25 m or better for the limit. Show a dash for unavailable values and suppress alerts if either value is missing. Withhold ambiguous limits. Speed and trips still work outside installed maps.
- **Storage.kt and Drive.kt** persist options with DataStore and trip summaries in SQLite. Logging defaults on. Start after three consecutive seconds at 5 MPH or more. Finish after three minutes stopped, on manual finish, disabling logging or leaving the app. Exclude long GPS gaps from distance. Confirm individual and bulk deletion, including active trips. Never restore a deleted trip on checkpoint.
- Keep coordinates out of trip storage and network requests. Keep Android backup disabled. Never send speed or trip data to map providers.

## Offline maps

- MapsUi.kt, Downloads.kt and UnitedStates.kt support all 50 states and Washington, D.C. Download Geofabrik extracts over HTTPS on unmetered Wi-Fi, one at a time. Preserve completed states on cancellation, skip them when resuming and keep working maps until replacements validate.
- Preserve the uncompressed Utah.swr asset, fallback after removing an update, manual imports, OpenStreetMap attribution and ODbL terms in MAPS.md.
- Keep OsmReader.kt, RoadWriter.kt, Roads.kt and tools/roads.py compatible with SDR1. Preserve directional limits, unknown values and one-way exclusions. Bare numeric OSM limits are km/h. Never infer a limit from road class.

## Build and verification

Use JDK 21 for the full suite, Java/Kotlin bytecode target 17, SDK 36, Build Tools 35.0.0 and minimum API 26. The wrapper pins Gradle 8.11.1. The project uses AGP 8.10.1 and Kotlin 2.1.21. Check the local environment each session.

```powershell
java -version
.\gradlew.bat --version
.\gradlew.bat testDebugUnitTest assembleDebug
.\gradlew.bat lintRelease assembleRelease
```

Set TEST_PBF to a real Utah .osm.pbf file for all 20 original tests. MapBuildTest skips conversion without it. Set TEST_REGION for another state. Report skips and distinguish Robolectric from device results.

The original 1.0.0 handoff at 47d291d reported 20 passing tests with Utah data. Its separately signed APK matched the README digest during restoration. Release builds are unsigned. Preserve the application ID com.speeddaemon.app and signing continuity. Uninstalling to change signatures loses local data.

Physical Galaxy testing and the full 51-area download remain pending at handoff. While parked, check precise permission, GPS acquisition and loss, rotation, screen timeout, settings persistence, trip deletion and missing map coverage. Have a passenger compare mapped limits with posted signs. Record device and build details with results.
