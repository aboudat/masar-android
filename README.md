# Masar 🧭

Android GPS track recorder for off-roading in the sand dunes around Riyadh, and for hiking.
It records your path on a map, cleans up GPS noise, and gets you back to camp.

## Features

- Records your path at 1 fix per second, straight from the phone's GPS chip
- Keeps recording with the screen off. A notification shows the track, with Pause and Finish buttons
- Cleans the path: smooths GPS jitter, throws out bad jumps, and holds the line still while you are parked
- Counts climb and descent, using the barometer when the phone has one
- Five activity profiles, each tuned for how you move: Off-road / Dunes (default), Walk / Hike, Run, Bike, Road drive
- Saved spots: tap the pin to save where you are, or long-press the map to save any spot
- Navigate back: live distance and compass direction to a saved spot or to the start of the track
- Three map styles: Topographic (OpenTopoMap), Street (OpenStreetMap), Satellite (Esri)
- Map tiles you have viewed are cached, so areas you have seen still load with weak signal
- Raw GPS view: shows every fix on the map (grey = used, orange/red = rejected)
- Crash-safe: if the app closes or the phone restarts mid-track, you can continue or save the recording
- GPX export of any track, cleaned or raw, to share or open in other apps

## Screens and buttons

### Map (main screen)

| Button | What it does |
|--------|--------------|
| 🔴 Record | Start a track (becomes ▶ to resume after a pause) |
| ⏸ Pause | Pause recording |
| ⏹ Finish | Finish and save the track |
| Profile chip (top) | Pick the activity profile before you start |
| 📍 Save waypoint | Save your current position |
| My location | Centre the map on you |
| Map layers | Switch between topographic, street and satellite |
| Raw GPS points | Show or hide every raw GPS fix |
| Saved tracks | Open your list of tracks |
| Settings | Accuracy limit, screen on, battery, how cleaning works |

### Track view

Shows the saved track with distance, average and max speed, climb, descent and highest point.
**Export GPX** shares the track in one of two forms:

| Option | Use it for |
|--------|------------|
| Cleaned track (recommended) | Sharing your route, opening it in other map apps |
| Raw GPS fixes (every point, with accuracy) | Sending test data to tune the cleaning |

## Settings

| Setting | Default | Effect |
|---------|---------|--------|
| Ignore fixes worse than | ±25 m | GPS fixes less accurate than this are left out |
| Keep screen on | Off | Keeps the screen on while Masar is open |
| Battery: allow background recording | | Opens Android settings so long tracks are not cut short |

## Install

1. Get the APK: download it from the [Releases](../../releases) page, or build it yourself (below).
2. Open it on the phone and allow installing from that source.
3. When asked, choose **Precise** location and **While using the app**, and allow notifications.
4. In the phone's settings, set Masar's battery use to **Unrestricted**.

## Build

Needs JDK 17 or newer (21 is used) and the Android SDK (compileSdk 35).

```bash
echo "sdk.dir=<path to Android SDK>" > local.properties
JAVA_HOME=<path to JDK> ./gradlew testReleaseUnitTest assembleRelease
```

The APK comes out as `app/build/outputs/apk/release/masar-tracker-v<version>.apk`.

## Status

- **v1.0**: built, and the path cleaning is tested against simulated GPS (hikes, dune switchbacks, climbs, camp stops, signal gaps, a 10-hour run).
- **Next**: a first real test drive in the city, then a test in the dunes, and tuning against that real GPS data.
- **Ideas**: offline maps from MBTiles files, sea-level altitude on older Android versions.

## Credits

Maps © OpenStreetMap contributors, OpenTopoMap (CC-BY-SA). Imagery © Esri, Maxar, Earthstar Geographics.
