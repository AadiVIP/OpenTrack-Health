# OpenTrack Health

A local-first health and workout tracker for Android. No account, no sign-in, no analytics, no
server. Your workouts, tracks, steps and wellness logs live in a SQLite database on the device and
leave only when you export them or choose to sync them to Health Connect.

Built with Kotlin and Jetpack Compose, Material 3.

```
minSdk 28    targetSdk 35    compileSdk 36    Kotlin 2.0.21    AGP 8.10.1    Gradle 8.11.1
```

---

## Features

### Tracking

- **240-workout catalogue** across 29 categories — gym and strength, running, cycling, walking,
  hiking, water and winter sports, team sports, combat sports, dance, gardening, household — each
  with MET values, a reliability tier, a Health Connect exercise type, and whether it counts steps
  and uses GPS.
- **Live workout screen** with distance, pace, elevation gain, cadence, calories and a route map.
  Runs as a foreground service so it survives screen-off and app death, with a wake lock, a live
  notification and full-screen notification controls.
- **Sensor fusion** between the hardware step counter, GPS distance and an accelerometer fallback,
  with selectable override modes: automatic fusion, prefer GPS, or prefer pedometer only.
- **Auto-pause** when no movement is detected, and auto-end if an automatically-paused session stays
  paused. The standstill delay is configurable from 3 to 300 seconds (presets 5, 10, 15, 30, 60 s
  plus a custom value), applies immediately even mid-workout, and never fires on strength or
  mobility sessions where staying still is the point.
- **Automatic workout detection** via Play Services Activity Recognition, with a pure-AOSP fallback
  that uses the significant-motion sensor to wake a short sampling window. A vehicle veto and
  five-minute cooldown reject scooter and motorbike motion, cycling is opt-in, Suggest mode asks
  before recording, and auto-started sessions abort if vehicle motion appears in their first five
  minutes. Neither engine runs GPS or a foreground service while idle.

### Elevation

GPS altitude and barometric altitude are filtered separately and never blended, because their
failure modes differ: a barometer resolves centimetres and needs no warm-up, while a GPS altitude
fix arrives with a wandering datum and a vertical error two to five times its horizontal one. The
filter rejects fixes by horizontal and vertical accuracy, gates by distance rather than time, and
applies a distance-domain low-pass instead of a time-domain EMA on GPS tracks. Floors climbed are
barometer-only.

### Health Connect

Optional, per-record-type, off by default. Writes steps, distance, active and total calories,
exercise sessions, elevation gain, floors climbed, speed, hydration, weight, height and sleep —
plus exercise routes. Reads back for two-way sync, reads in the background and over history, and
can adopt weigh-ins written by a smart scale as the profile weight. Sync revisions are tracked so
an edit to a never-synced session is not silently lost. On Android 13 Health Connect is a separate
download, so the app distinguishes *available*, *update required* and *not supported* and offers a
different remedy for each.

### Maps

OpenStreetMap tiles via osmdroid. Tiles can be cached for a route ahead of time with a cancellable
coroutine job that respects removal and partial-cache cancellation, works from a pure grid
calculation, and reports progress — rather than osmdroid's `CacheManager` download dialog, which
cannot be cancelled cleanly from Compose.

### Wellness and insights

Daily hydration, weight and sleep logs. Insights charts with daily goals, personal records and a
step streak. Per-workout detail with splits, an elevation profile and the route map.

### Export and backup

- Per-session **GPX 1.1** export.
- Full backup as **JSON**, a **CSV store in a ZIP**, or a copy of the **SQLite database**.
- Restore validates the payload before replacing anything, and warns that local records are
  overwritten while Health Connect records are left alone.

### Elsewhere

- **Glance home-screen widget** showing today's totals.
- **Quick Settings tile** to start a workout in one tap.
- **Periodic Health Connect sync** through WorkManager, only when two-way sync is enabled.

---

## Build

Requirements: JDK 17 and Android SDK 36 (`ANDROID_HOME` or `local.properties`).

```bash
./gradlew assembleDebug        # debug APK
./gradlew testDebugUnitTest    # JVM unit tests
./gradlew assembleRelease      # minified, resource-shrunk, signed
```

Release builds are minified with R8 and resource-shrunk. Signing material is resolved in this order,
first hit wins:

1. environment variables — `OPENTRACK_KEYSTORE`, `OPENTRACK_KEYSTORE_PASSWORD`,
   `OPENTRACK_KEY_ALIAS`, `OPENTRACK_KEY_PASSWORD`
2. `keystore.properties` at the repo root
3. `local.properties`

The keystore itself is gitignored (`*.jks`, `keystore/`). If none is found the release APK builds
unsigned with a warning, so a clean clone can still run `assembleRelease` in CI without leaking a
key. Keeping the same key across builds is what lets an update install over the previous release
instead of forcing an uninstall.

---

## Testing

**357 unit tests across 30 classes**, all pure JVM — no Robolectric, no mock framework. The
consequence is that the testable core is genuinely testable: the sensor fusion engine, GPS state
machine, track filter, elevation filter, auto-pause policy, tile grid, calorie and stride
calculator, GPX writer, backup validation, Health Connect mapping and Room migrations all take
plain data and return plain data.

Room exports its schemas to `app/schemas/`, which are committed so the migration test can verify
column-by-column against the exported schema on a clean checkout.

---

## Architecture

Standard layered Android: Hilt for dependency injection, MVVM with `StateFlow`, Compose for UI.

```
domain/engine/     pure logic, no Android dependencies, heavily unit-tested
domain/detection/  pure auto-detection policy (vehicle veto, cooldown, auto-abort guard)
domain/model/      @Serializable models and enums
data/local/        Room v4 — entities, DAOs, four schema versions and explicit migrations
data/prefs/        Preferences DataStore, one JSON settings blob
data/repository/   workout and catalogue repositories, daily total maths
data/maps/         osmdroid tile IO and HTTP policy
data/export/       BackupManager (JSON/CSV/SQLite), GpxExporter
health/            Health Connect repository, mapper, scheduler, revision arithmetic
detection/         Play Services and AOSP activity detection engines, event bus
steps/             passive pedometer and boot receiver
tracking/          foreground service, controller, app-visibility bridge
tile/              Quick Settings tile service
widget/            Glance app widget and its refresh worker
ui/                Compose Material 3 screens, one ViewModel each
```

A few decisions worth knowing if you are reading the code:

- **`domain/engine` cannot import Android.** Anything needing a `Context` lives outside it. This is
  why the elevation pipeline, the auto-pause rule and the tile grid are all testable.
- **`ElevationSource` is explicit and persisted.** Rows written before it existed read back as
  `GPS`, so old data keeps its original (heavier) smoothing rather than being reinterpreted.
- **Navigation has one definition of "go to a tab."** `TabNavigation.planFor` returns a `TabPlan`,
  and both the bottom bar and every in-screen cross-tab shortcut execute it through the same
  function. Returning to the start destination is a `popBackStack`, never a `navigate` — a
  `navigate` with `restoreState` replays whatever was saved under the start destination's id, which
  is how tapping "Today" used to land on "Insights".
- **Insets are owned once.** The root `Scaffold` in `AppNavHost` applies system-bar insets; nested
  screens pass `EmbeddedInsets.Scaffold` / `EmbeddedInsets.TopAppBar` so they consume nothing.
  Getting this wrong puts a screen a status bar's height below its neighbours.

---

## Permissions

Requested at the point of use, and the app degrades rather than failing when they are denied.

| Permission | Why |
| --- | --- |
| `ACCESS_FINE_LOCATION`, `ACCESS_COARSE_LOCATION` | GPS route and distance. Foreground service type `location`. |
| `ACCESS_BACKGROUND_LOCATION` | Keep recording when the screen is off. Optional. |
| `ACTIVITY_RECOGNITION` | Step counter and automatic workout detection. |
| `POST_NOTIFICATIONS` | Live workout notification and controls. Android 13+. |
| `FOREGROUND_SERVICE` (+ `_LOCATION`, `_HEALTH`) | Record a workout without being killed. |
| `WAKE_LOCK` | Keep the CPU alive while tracking. |
| `RECEIVE_BOOT_COMPLETED` | Restore the pedometer listener after a reboot. |
| `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` | Prompt for the exemption that keeps tracking reliable. |
| `health.*` read/write scopes | Health Connect only, granted individually through its own screen. |
| `INTERNET`, `ACCESS_NETWORK_STATE` | OpenStreetMap tiles only. Cached areas work offline. |

---

## Known limits

- **Health Connect requires Android 9+ and the Health Connect app** (Android 13) or platform support
  (Android 14+).
- **Map tiles © OpenStreetMap contributors**, under the ODbL. Attribution is shown in the app.
- Elevation gain from GPS alone is approximate by nature; a barometer is markedly better when the
  device has one.
- The catalogue's MET values are population averages, so calorie figures are estimates.

---

## Status

`1.0.1` (versionCode 2). See the [releases page](https://github.com/AadiVIP/OpenTrack-Health/releases)
for signed APKs; they use a stable release key, so a newer build installs over an older one in place.

---

## License

Licensed under the [Apache License, Version 2.0](LICENSE).

```
Copyright 2026 Aadi Shekhar

Licensed under the Apache License, Version 2.0 (the "License");
you may not use this file except in compliance with the License.
You may obtain a copy of the License at

    http://www.apache.org/licenses/LICENSE-2.0
```

Third-party attributions: map tiles © OpenStreetMap contributors (ODbL); the workout catalogue's
MET values are public population averages. Library licences are their own.
