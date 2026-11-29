# Mashy – Keep Fit Walkers (native Android)

Native Android app for **Mashy – Keep Fit Walkers**: a bilingual (Arabic RTL +
English) walking app with challenges, streaks, friends, and a Walking Buddy
feature that matches walkers by area and time.

> The web version of Mashy is a separate project. This repo is the native
> Android app: real hardware step counting, Health Connect sync, GPS walks,
> push reminders, and real SOS — the things a web page cannot do.

## Features

- **Real step counting** — `TYPE_STEP_COUNTER` foreground service; counts in
  the background and stops when the user stops walking. Auto-pause after
  ~60 s with no steps, auto-resume when steps return.
- **Health Connect** — automatic delta-only sync of the day total (never
  double-counts live-walk steps).
- **GPS walks** — live distance and route points on the map, midnight split
  (Cairo time), resumable after the app closes.
- **Walking Buddy** — Quick (Walk Now, 1/3/5 km, auto-schedule fallback) and
  Scheduled tabs, no filters in v1, chat after acceptance, ratings after
  Buddy walks only.
- **Challenges, streaks, friends** — weekly + monthly challenges, streak
  freezes that are actually consumed, endless levels and badges, leaderboard,
  groups, teams, routes, posts and comments, group chat.
- **SOS** — real SMS to the user's own trusted contacts (never invented; with
  no contacts the app guides the user to add one).
- **Backup** — full JSON export / import with an automatic backup before any
  restore, and undo for a bad import.
- **Offline-first** — Room database; everything works without a connection.

## Requirements

- JDK 17
- Android SDK, API 34 (`compileSdk = 34`, `minSdk = 26`, `targetSdk = 34`)
- Gradle 8.7 (via the included wrapper — no local install needed)

## Build locally

```bash
./gradlew assembleDebug        # APK: app/build/outputs/apk/debug/app-debug.apk
./gradlew testDebugUnitTest     # unit tests (streaks, levels, constants)
```

Or open the project in Android Studio (Hedgehog or newer) and press Run.

> The sandbox used to develop this project cannot run the Gradle daemon
> (it blocks the daemon's loopback TCP), so local builds here are verified
> with a direct `kotlinc` compile-check instead — see `VERIFICATION.md`.
> The authoritative build is GitHub Actions (below).

## Build on GitHub Actions (the APK)

Every push to `main` (and every pull request) runs
`.github/workflows/android.yml`: it installs JDK 17 + Android SDK 34, runs
the unit tests, builds the debug APK, and uploads it as the
**`mashy-debug-apk`** artifact (kept 30 days).

1. Push this repo to GitHub.
2. Open the repo → **Actions** → latest **Android CI** run.
3. Download **`mashy-debug-apk`** from the run's Artifacts.
4. Copy the APK to the phone and install it (allow "install unknown apps"
   for the file manager / browser once).

No step here publishes anything to Google Play — publishing is the owner's
job, with a signed release build, when the app is ready.

## Install & test on the phone (Samsung M51)

After installing the debug APK, test in this order:

1. **Permissions** — grant Activity Recognition, Location, Notifications,
   and SMS (SOS) when asked.
2. **Live walk** — Start walk, walk ~2 minutes, check the counter stops
   when you stop; Finish and check the walk, steps, distance and calories.
3. **GPS** — walk outside with GPS on; the route must appear on the map in
   the walk summary and in History.
4. **Health Connect** — Profile → Step source → connect Samsung Health (or
   Health Connect) and sync; the day total must add only the delta, never
   double-count live-walk steps.
5. **Buddy** — send a Walk Now request and a scheduled request; check the
   acceptance, chat, and "Start the walk with {name}".
6. **Reminder** — set the reminder time (default 20:00) and check the
   end-of-day notification arrives without opening the app.
7. **SOS** — add a real trusted contact first (Profile → Trusted contacts),
   then test the SOS drill (sends nothing) and a real SOS (sends a real SMS).
8. **Backup** — Profile → export a backup, then import it back; the data
   must come back unchanged.

## Project layout

```
app/src/main/java/com/mashy/walkers/
├── MainActivity.kt            # entry point, permissions, arms background work
├── MashyApp.kt                # Application + AppContainer (Room, Repository, Features)
├── data/                      # Room entities/DAOs, Repository, Features, streaks,
│                              # levels/badges, backup JSON, seed data
├── service/                   # native services layer
│   ├── TrackingService.kt     # step-counter foreground service + auto-pause
│   ├── GpsTracker.kt          # live GPS points
│   ├── HealthConnectManager.kt# Health Connect sync (delta-only)
│   ├── Notifications.kt       # notification channels + foreground notification
│   ├── ReminderWorker.kt      # end-of-day reminder (+ scheduler)
│   ├── PlannedAcceptWorker.kt # planned-request acceptance ~20 s after publish
│   ├── HealthSyncWorker.kt    # periodic Health Connect sync (6 h)
│   ├── SosHelper.kt           # real SOS SMS to trusted contacts
│   └── BootReceiver.kt        # re-arms workers/service after reboot
└── ui/                        # Compose screens (Home, Buddy, Chat, Community,
                               # Challenges, History, Report, Profile, …)
```

## Status

See [`VERIFICATION.md`](VERIFICATION.md) for the current verification
status: what compiles, what tests pass, and what still needs on-device
testing.
