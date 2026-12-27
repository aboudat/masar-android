# Masar — GPS track recorder (Android)

Native Java Android app (com.masar.tracker, v1.0) that records a GPS path on a map, like Gaia GPS.
The main use is **off-roading in the sand dunes around Riyadh**, with hiking second. The default profile is DUNES.

## Build
- Needs JDK 17+ (21 used) and the Android SDK (compileSdk 35, build-tools 35).
- Create `local.properties` with `sdk.dir=<path to Android SDK>` (it is gitignored).
- Bash: `JAVA_HOME=<jdk> ./gradlew testReleaseUnitTest assembleRelease`
- Output: `app/build/outputs/apk/release/masar-tracker-vX.Y.apk` (named by app/build.gradle; naming rule is `<app>-v<version>.apk`). Attach it to a GitHub release (APKs aren't committed).
- Signing: `masar-release.jks` is committed on purpose (alias masar, password masar1234). Builds from any PC then install as updates over each other. The repo is public (the owner's choice, 2026-12-27), so treat this key as exposed: replace it before other people install the app or before a store release (a new key means uninstalling once).

## Layout (app/src/main/java/com/masar/tracker)
- `TrackProcessor`: the path-cleaning engine.
  - Constant-velocity Kalman filter on a local metric plane, with noise set from each fix's accuracy (a 68% radius).
  - Uses Doppler speed and bearing; a Doppler speed near zero counts as stopped.
  - Rejects outliers with a Mahalanobis gate (d²>16), then restarts the filter after repeated rejections.
  - Smooths with an RTS backward smoother.
  - Stop detector: anchors the path while parked.
  - Climb: GPS hysteresis (3 m on dunes), or the barometer if present (counted only while moving).
- `Profile`: motion model per activity (DUNES, WALK, RUN, BIKE, DRIVE).
- `Recorder`: singleton. GPS_PROVIDER at 1 Hz (deliberately not Fused), GnssStatus, barometer, crash-safe `active.csv`. Reprocesses the whole track off the main thread.
- `TrackService`: foreground location service with a notification, Pause/Finish actions, and START_STICKY recovery.
- `TrackStore`: tracks stored as CSV plus properties; GPX export (cleaned or raw) via FileProvider.
- `Waypoints`: saved spots, plus live distance and bearing back to them ("navigate back to camp").
- `MainActivity`, `TrackViewActivity`, `TracksActivity`, `MapUi` (OpenTopo / OSM / Esri satellite), `Overlays`.
- Tests: `app/src/test/.../TrackProcessorTest`, `RobustnessTest`. Simulated noisy GPS: hike, dune switchbacks, dune climbs, camp stops, gaps, a 10 h run, GPX validity.

## Decisions
- No bulk offline download of Esri satellite: their terms forbid it, and Gaia removed the same feature in Dec 2024. Viewed tiles are cached (800 MB). MBTiles import is the clean future path to offline maps.
- targetSdk 34 avoids Android 15's forced edge-to-edge.
- No emulator was available on the build PC, so the algorithm is verified with JVM unit tests.

## Status / next
- v1.0 has not been tested on a device yet.
- Next: the user field-tests in the dunes and shares the **"Raw GPS fixes" GPX** from a track. Tune gating, the stop detector and climb against that real data.
- Ideas: MBTiles offline maps; AltitudeConverter for MSL altitude on API < 34.
