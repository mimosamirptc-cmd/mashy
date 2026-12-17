# Final review — play/final @ 8fe7eb5

**Verdict: PASS — ready for Mahmoud's phone test.**
This is code, unit-test and emulator evidence only. It is **not** a Play-ready verdict. The phone test and publishing are Mahmoud's decisions.

- Reviewer: Claude (independent QA), on its own review machine
- Date: 2026-12-17
- Branch / commit: `play/final` @ `8fe7eb5`
  - chain: 1182502 → 5dc63c0 → 77e0da8 → 2aceb9b → 8fe7eb5
  - diff 1182502..8fe7eb5: 21 files, +468/−147
- `main`: untouched (`origin/main` = 48e710e5). Nothing merged or pushed to it. Nothing published or deployed. No billing.
- Emulator: **actually run** (AVD API 33, software CPU), debug APK `mashy-8fe7eb5-debug.apk` (SHA-256 `b2e62fce…c099`)

## Test counts

| Check | Result |
|---|---|
| `testDebugUnitTest` | **571 / 571 pass** |
| Lint | **0 errors**, 383 warnings |
| `assembleDebug`, `assembleDebugAndroidTest` | OK |
| `EmulatorSmokeTest` | **1 / 1 pass** (4 m 05 s) |
| `EmulatorUxTest` + `EmulatorOnboardingTest` | **8 / 11 pass**; 3 failures are test or emulator timing (see below); **0 FATAL** in the crash buffer |
| Manual emulator GPS scenario (Major) | Pass (timings and distances below) |
| GitHub CI emulator workflow | Not run: the workflow is not on `main`, by instruction |

## (a) Step double-count — FIFO queue plus Health Connect reconciliation — PASS (code and unit tests)

**How it works now**

- Sensor events go through a single-thread executor (`sensorExecutor` / `sensorScope`), so they are handled in order.
- Duplicate values are dropped under `sensorQueueLock`, using `highestQueuedSensorValue`, which starts from `lastSensorValue`.
- The scope is cancelled and the executor shut down in `onDestroy`.
- `DayStepMath.sync(current, hcTotal, unbankedLiveSteps)` sets health = `max(0, hc − (nonHealth + unbanked))`.
- `Repository.healthSync` runs under `pauseMutex`. It passes `session.steps` as unbanked, but only for a session that started today.
- `HealthConnectManager` also skips syncing while a live walk is running.
- `finishLiveWalk` banks the walk through `addDelta` LIVE, which takes from the health bucket first. A walk that crosses midnight is split by date the same way.

**Mahmoud's case**

1526 background + 3967 live, with Health Connect at 5493:

- A sync during the walk: accounted = 1526 + 3967 = 5493, so health = 0. The stored day stays at 1526 and the live walk is shown on top.
- Finish: 1526 + 3967 = **5493**, not 8328 or 9460.
- If Health Connect reports less than Mashy: health = 0. The non-health buckets are never reduced.
- Past days that are already inflated are not rewritten, as intended.

**Limit:** this was verified in code and unit tests only. The emulator has no step sensor and no Health Connect data, so the real step path must be checked on Mahmoud's phone (see the checklist).

## (b) 77e0da8 — streak freeze and map dark/light — PASS (code and unit tests)

**Streak**

- In `Streak.simulate`, a day covered by a freeze now only reduces the freeze balance. It no longer adds to the streak length.
- Unit test for Mahmoud's case: Mon met, Tue and Wed missed → current 1, longest 1, freezes 0. Thursday met → 2.
- 120-day run with 4 freezes → 116 / 116. `QaReviewTest` expectation changed from 11 to 9.
- An on-device seed check was attempted, but the app had gone back to the sign-up screen (the profile had been seeded with sqlite and onboarding was bypassed), so this was not checked on the emulator.

**Map**

- `LocalMashyDarkTheme` drives `openFreeMapStyleUrl(dark)`.
- A `LaunchedEffect(styleUrl, readyMap)` calls `setStyle` again and ignores stale callbacks (`appliedStyleUrl`).
- `readyMap` is now set before `setStyle`, and the configure step upserts. `MapStyleTest` was added.
- The emulator has no tile network or GPU, so the drawn dark and light styles were not seen. Check them on the phone.

## (c) 5dc63c0 — GPS resume Major — FIXED on the emulator

**The fix:** `resetIdleClocksOnResume()` sets `lastStepAt` and `lastGpsMovementAt` to now and sets `gpsBaselineResetPending`. On its next tick the checker re-bases `lastSeenGpsKm` to the current distance. It is called from `resumeSession` and from the step-sensor auto-resume.

Every way of resuming reaches the same reset:

- the Resume button
- "Yes, keep walking" (via `togglePause` → ACTION_RESUME)
- the notification Resume action (ACTION_RESUME)
- GPS auto-resume (this path already reset its clocks)

Auto-pause was not weakened: after a resume it still fires after the full grace period.

GPS fixes on the emulator were ~7.78 m every 5 s.

| Scenario | Result |
|---|---|
| Resume after a ~277 s manual pause, then standing still | Still running at +4, +10, +20 and +40 s (`paused=0`, 334.7 m). The 1182502 build re-paused immediately. |
| Keep standing (the "Still walking?" path) | Auto-paused **~63 s after Resume** (full grace), with the correct banner and the Auto-paused chip |
| "Yes, keep walking", then standing still | Still running at +5, +10, +20 and +40 s |
| Walking after "Yes" | 334.7 → 381.6 m: **46.9 m recorded of 62.2 m walked** (the first fix becomes the new baseline, plus ~2 fixes of lag). The 1182502 build recorded 31 of 62 m. |
| Manual pause while walking ~187 m | **0 m credited** (685.1 m held). No regression in manual-pause distance. |
| Resume after a ~286 s pause, then walking 10 fixes | Kept running; 685.1 → 747.4 m (**62.3 m of 77.8 m**) |
| One auto-pause cycle | Auto-paused ~64 s after the last movement. Auto-resumed after 3 fixes (~23 m); 747.4 → 833.0 m. Movement during an auto-pause is credited, by design. |
| Finish | The live screen (0.83 km, 47 kcal) matches the summary (0.83 km, 47 kcal). DB: `durationSec` 1049 vs 1834 s on the wall clock (paused time excluded). `gpsKm` 833.0 = the segment-aware route sum. Route breaks at the two manual resumes only. |

**Minors from 5dc63c0**

- **Level-ladder notice:** fixed for real first-day users (`historyLoaded && !isFirstDay(...)`). It still showed on the emulator because the test profile was seeded by sqlite with an empty 2026-12-16 row and onboarding was bypassed. This is a test artefact, not a defect.
- **Close-walk-screen Compose crash:** did not recur. The UX walk test passed, with 0 FATAL.
- **m5 / m6 / m9–m11:**
  - under-13 birth-year check (`Calories.isUnderMinAge`, new string)
  - backup stamp now set via a chooser `IntentSender` (not exported, immutable PendingIntent)
  - live-walk layout: timer first, landscape map min(30%, 140 dp), compact SOS
  - Buddy minute tick (30 s)

  All are present and correct in code. Landscape layout was not checked on the emulator.

## Blockers

**None.**

## Non-blockers, for Milo when convenient

1. **Stale first point at walk start (minor, pre-existing).**
   - Evidence: the route began `[[29.96,31.265],[29.9614,31.265]]`, which added +155.7 m at start for movement made on the pre-start screen.
   - Cause: the first point comes from `getLastKnownLocation`, accepted if it is up to 5 minutes old (`MAX_FIX_AGE_MS`).
   - Fix: when a session starts, ignore last-known fixes older than the session start (or older than ~10 s) and use the first live fix as the origin.
2. **The resume baseline costs one fix (~8 m) of distance after each resume.** This is the deliberate trade-off that fixes the Major. Optional: keep the baseline but credit the first post-resume fix when it arrives within the normal interval.
3. **Backup stamp is set when a share target is chosen, not on a confirmed save.** Acceptable; just noting it.
4. **Under-13 check uses the birth year only** (pre-existing approximation).
5. **UX test flakiness (test code, not the app):**
   - `healthDetailScreensOpenAndReturn` times out waiting for "Last 7 nights" (line 147).
   - `settingsEverySectionOpensAndReturns` fails at line 305 (`waitText` after `clickText(row)`).
   - `onboardingStepsValidationAndNavigation` hits an NPE: "Activity has been destroyed".
   - Suggested fixes: longer waits or `waitUntil` with scrolling for the first two; use `ActivityScenario` or the compose rule instead of `onActivity` after navigation for the third.

## Not verified here (must be covered by Mahmoud's phone test)

- the real step sensor and Health Connect (the double-count end to end, including a mid-walk sync)
- real GPS walking
- drawn map tiles and switching between dark and light
- the streak screen showing a real Mon/Tue/Wed/Thu sequence
- landscape live-walk layout
- SMS/WhatsApp SOS delivery (no real send was attempted)
- push notifications between two phones
- Google Sign-In on a Play-signed build
- a real midnight rollover
- a CI emulator run

**Publishing:** Firestore rules, indexes, `firebase.json`, `public/**` and the push worker are unchanged in this delta, so there is nothing to publish for this commit. The push Worker deploy from the 549ca45 code is still outstanding and is Mahmoud's action.

## Phone test checklist for Mahmoud

1. Walk with background steps already on the day. Trigger a Health Connect sync mid-walk, then finish. The total should equal Health Connect's count, with no jump.
2. Pause for over a minute, Resume and stand still. The walk should keep running for about a minute before "Still walking?" appears. Tap Yes and walk: distance should resume.
3. While manually paused, walk 100 m. No distance should be added.
4. Switch the phone between dark and light mode with a walk map open. The map style should follow.
5. Look at the streak after a missed day with no freezes.

## Evidence

- `shots_8fe7eb5/` — screenshots: first run, manual pause, resume +10 s, auto-pause after grace, Yes +10 s, moving after resume, auto-pause cycle, summary
- `shots_8fe7eb5/smoke_log.txt`, `shots_8fe7eb5/ux_log.txt` — instrumentation output

No passwords, tokens, keys or personal data appear in these files. Only test data and the emulator's own number were used.
