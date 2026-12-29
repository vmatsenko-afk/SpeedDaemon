# SpeedDaemon for Android

The driving view shows your GPS speed in MPH above a smaller U.S. speed-limit sign. The gear opens Settings. No destination, account, subscription, or advertising is involved.

## Install on the phone

1. Copy the separately supplied signed APK to the phone. Open it in My Files and review the Android installation prompt. If Android requests permission for a particular installer, review the source first. Only grant it for a file you trust. You can revoke that permission after installation.
2. Start SpeedDaemon while parked. Select **Precise** location and **While using the app**. With Location enabled, give GPS a clear view of the sky. No background permission is needed.
3. Let the phone acquire a fresh fix. A dash in the speed readout means there is no usable speed measurement. A dash on the sign means the app cannot confidently determine a mapped limit. Neither case triggers a speed alert.
4. Utah is included. Open **Settings → Offline maps** to refresh a map or add states. Make adjustments while parked.

[Samsung installation help](https://www.samsung.com/us/support/troubleshoot/TSG10001913/) · [Android location permissions](https://developer.android.com/develop/sensors-and-location/location/permissions/runtime)

## Dashboard settings

| Setting | Initial behavior |
| --- | --- |
| Caution | At 3 MPH over the limit the sign turns yellow. Choose 1–5 with the arrows. |
| Warn | At 10 MPH over the limit the sign turns red. Choose a value greater than Caution, up to 20. |
| Audible warning | Off. If enabled, one short media-volume beep on entering red, with a 12-second cooldown. |
| Switch view mode | Off locks the phone in portrait. Turn it on to rotate the display with the phone. |
| Keep screen on | On in the driving view. No system timeout settings are changed. |
| Smooth GPS speed | On. Applies a short low-pass filter to minor speed fluctuations. |
| Log trips automatically | On. Change it in **Settings → Trip log**. |

The checkboxes let you disable either alert independently. The arrows change the tolerance in whole MPH. Raising Caution to the Warn level automatically raises Warn by one. The alert compares the rounded speed you see against the mapped limit. Red takes priority. At a 45 MPH limit the defaults show white through 47, yellow at 48–54 and red at 55 or more. All settings save as you change them.

## U.S. maps

Under **Settings → Offline maps**, choose a state or tap **Download all remaining** to add the rest of the 50 states and Washington, D.C. Each area uses a current OpenStreetMap extract from Geofabrik. The APK contains a Utah snapshot dated December 28, 2026. This screen manages speed-limit data. The dashboard stays free of navigation maps.

- Use unmetered Wi-Fi, keep the app visible and connect power for long downloads. The national option can transfer about 12 GB and take hours. Allow about 6 GB of free space for conversion. The final map files take less space. Figures vary with the source data.
- The app reads one state at a time and discards its temporary index after processing. Leaving the app or tapping Stop cancels the current download. A completed area stays installed. Choose **Download all remaining** again to skip completed areas. A partially processed state starts over.
- Use **Refresh** for a new snapshot. Refreshing retains the previous working map until the new one has been processed. Removing a Utah update restores the included snapshot.
- Driving works offline with installed data. Trip recording and GPS speed continue to work outside installed areas. A speed limit is available only where the map has a suitable road and a usable limit.

SpeedDaemon updates the sign as your position changes. It cannot see real-world signs or receive live changes to temporary, school, construction, weather or variable restrictions. The map may contain errors or omit a restriction entirely. GPS can also select the wrong road near ramps, frontage roads and overpasses. Use posted signs and the vehicle’s own instruments.

## Trip log and privacy

**Settings → Trip log** contains the current trip, previous trips and the logging checkbox. Recording starts after at least three seconds of consecutive readings at 5 MPH or more. It ends after three minutes without movement, when you tap **Finish trip**, disable logging or leave the app. Rotating the screen keeps the trip going. Driving again can start another record.

The log stores start time, duration, estimated distance and peak speed in the app’s SQLite database. Average MPH is calculated from distance and elapsed time, including stops. Speed is integrated between consecutive reliable fixes. Long GPS gaps add no distance. The trip is checkpointed periodically. A forced shutdown may lose the last few seconds.

Tap a trash icon and **Delete** to remove one trip. **Clear all** asks for confirmation before deleting all summaries, including the active one. To prevent new trips, uncheck **Log trips automatically**. Disabling logging keeps previous entries until you remove them.

GPS fixes, road matching and trip summaries stay on the phone. Coordinates never enter the trip database. Android app backup is disabled. Map downloads send a state-file request to Geofabrik over HTTPS. The server can see the selected state and your network address. No GPS coordinates, speeds or log entries are included in the request.

## Open the project on Windows

Extract the ZIP directly into `C:\Projects\SpeedDaemon`. The folder should contain `settings.gradle`, `gradlew.bat` and the `app` folder. Open that directory in Android Studio. The project uses Kotlin, Jetpack Compose, Gradle 8.11.1, Android Gradle Plugin 8.10.1, Android SDK 36 and Build Tools 35.0.0. Use JDK 21 for the full tests. Android 8.0 (API 26) is the minimum. The first build downloads dependencies.

From PowerShell in the project folder, run the following commands with Android Studio’s SDK and JDK configured.

```powershell
.\gradlew.bat testDebugUnitTest assembleDebug
.\gradlew.bat assembleRelease
```

The debug APK is in `app\build\outputs\apk\debug`. For your own distribution, use **Build → Generate Signed Bundle / APK** in Android Studio and retain your private keystore outside source control. The release task produces an unsigned APK. The separate personal APK was signed after the build. Its signing key is excluded from this archive.

Android checks the signing certificate for updates. Before relying on locally built upgrades, install a build signed with your own key. A different signature on the same package requires uninstalling the existing copy, which removes its local data. To keep the supplied copy installed separately, use a different application ID for development. See [Android signing guidance](https://developer.android.com/studio/publish/app-signing).

## Tests and offline data tools

The project includes JVM tests for the speed filter, warnings, road matching, trip lifecycle and state catalog. Robolectric tests use Android 16 resources and the native graphics renderer to exercise the dashboard and settings. The optional conversion test reads a real extract when `TEST_PBF` points to one. Set `TEST_REGION` to its display name for a non-Utah input.

The phone handles ordinary state updates itself. The optional desktop utility uses Python 3.10+ and osmium to build a map pack without a phone download. From the project root on Windows, run these commands to create a Nevada file.

```powershell
py -m pip install osmium
py .\tools\roads.py --state Nevada --out Nevada.swr
```

Copy the result to the phone and choose **Settings → Offline maps → Import a .swr road file**. The utility also accepts a local `.osm.pbf` snapshot with `--pbf` and `--name`. See [Map data and format](MAPS.md) for attribution, limitations and implementation details.

## Verification of the supplied build

The release build completed and the Android release lint checks found no blocking issues. Android Build Tools verified APK signature schemes v2 and v3 and 16 KB alignment. The APK is a personal build signed outside the project. Its SHA-256 digest is `16c716405bdff903016e57f59297e80392bec560721216cc4520d860ea73da37`.

The 20 automated tests passed with a Utah source extract supplied. These included simulated GPS input through the activity, clearing stale data, warning thresholds, enabled and disabled states, road matching, orientation controls, rendering, map controls, and deleting individual and all trips in SQLite. The screenshots in this project show test data and changed settings. The yellow sign appears at +4 MPH in the pictured test. A new installation defaults to +3 MPH.

The converter was also run with the California and District of Columbia extracts, and the state catalog was checked against Geofabrik’s public download index. Selected map values were checked at 85 simulated points near Sandy. Matching a stored map value cannot establish whether the road sign is correct today.

The full Android emulator stalled during startup. The Android framework tests ran under Robolectric. The release APK has not been installed on a physical Galaxy, the 51-area download has not been completed end to end, and real driving conditions have not been tested. Check location acquisition, automatic rotation, screen timeout and unloaded areas while parked. A passenger can compare the sign to posted limits on a familiar road.
