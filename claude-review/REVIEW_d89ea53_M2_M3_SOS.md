# Claude re-review d89ea53: M2, M3 and the SOS hand-off (emulator rerun)

No code was changed. Nothing was published, deployed or merged, and **`main` was not touched**. Evidence is in `claude-review/shots_d89ea53/`.

## Verdict: FAIL, with one blocker left in the M3 area

| Area | Result |
|---|---|
| **3b7c6f9 launch crash** | **Fixed.** No crash on first launch, Walk, Me/Settings, or any permission, picker or external prompt tried. |
| **M2: first-run language** | **Fixed (PASS).** The screen switches immediately both ways (text and direction), the choice persists across force-stop, and Enter doesn't flip it. `EmulatorSmokeTest` **passes** on the emulator. |
| **SOS hand-off** | **Fixed (PASS).** It opens Google Messages with the right recipient and a pre-filled body that includes the live Google Maps link. No «failed», no crash. I stopped before Send. |
| **M3: GPS-only auto-pause/resume** | **The reported blocker is fixed:** no pause while moving, pause after ~60 s still, the right reason in the banner, auto-resume after about 15–30 m of movement (two cycles), and a manual pause never auto-resumes. The drift risk is limited (120 s window). **However, distance walked during a manual pause is added to the walk on resume** (≈109 m credited after a manual pause). That inflates distance across a pause/resume cycle, so M3 doesn't fully pass the pause/resume distance check. **This is the one blocker.** |

---

## Part 1: code review

### Commit
- **Full hash:** `d89ea53e28d501801a4fcaf82bc968f78a4d30de`
- **Branch:** on `origin/play/final` only.
- **HEAD:** it **is** the current HEAD, with no later commits.
- **History:** it is **two** commits after 3b7c6f9:
  - `db7b736475b85e9c9247a895a10ba62df3202523` (parent 3b7c6f9): «localized context unwraps to Activity on all screens (SOS/settings/share), GPS drift auto-resume time window».
  - `d89ea53` (parent db7b736): «Robolectric SDK config for ActivityContextTest».
- **Tested:** d89ea53, which includes db7b736.
- **Size:** 16 files, +260/−37.
- **Server-side files:** none changed (no rules, indexes, firebase.json, public, push-worker or .github).

### M2: the 3b7c6f9 crash root cause and the language switch

- **New `LocalizedActivityContext(activity, config)`:** a `ContextWrapper` whose **base is the Activity**, overriding only `getResources`/`getAssets` with the localized ones (and `createConfigurationContext`). MainActivity now provides this as `LocalContext` instead of the raw `createConfigurationContext()` result.
- **Fixed at the root:** Compose finds the ActivityResultRegistryOwner and OnBackPressedDispatcherOwner by walking `ContextWrapper.baseContext` to the Activity, and `startActivity` now goes to the Activity. So the fix covers every screen, not one.
- **Extra safety:** the new `findActivity()` / `startActivityFromUi()` helpers. All 20 `context.startActivity(...)` sites now call `startActivityFromUi`, which uses the Activity, or adds `NEW_TASK` if none is found. `grep` finds no direct `.startActivity(` left outside the helper. That covers Nav, Buddy (×4), Profile (×6), WalkNowSearch, History (×2), LiveWalk (×5 including SOS), Settings links and HealthConnectManager. The ad-hoc unwraps in LoginScreen and ProfileScreen now use `findActivity()`.
- **Unchanged from earlier commits:** the language switch itself (Compose-level `LocalConfiguration`/`LocalLayoutDirection`, choice saved `NonCancellable`, cached `profile_language`, non-focusable chips).
- **Tests:** `ActivityContextTest` (Robolectric, 3 tests) covers the unwrap and the NEW_TASK fallback.

### SOS end to end (code)

1. **Who it goes to:** only trusted contacts the user saved (never invented). With none saved, the SOS sheet shows «Add a trusted contact».
2. **Channel:** SMS or WhatsApp, as the user chose. Unset means it asks.
3. **Message:** built once per SOS. It has the name, the time, and a **Google Maps link** when the GPS fix is fresh (up to 5 s GPS, then 3 s network labelled approximate). A missing or stale fix is shown honestly as unavailable.
4. **Hand-off:**
   - SMS: `ACTION_SENDTO smsto:<number>` with `sms_body`.
   - WhatsApp: `ACTION_VIEW wa.me/...`, pinned to the WhatsApp package.

   One contact at a time; the user taps Send. Mashy never sends anything itself and never claims «sent».
5. **Failures:** a missing app gives «No Messages app…» / «not installed», with a WhatsApp/SMS alternative. Any other exception gives «failed». A queue older than 30 min expires.

Now launched through `startActivityFromUi`, so it reaches the Activity. «Open app settings», location settings, Share, Settings links and the Health Connect install all use the same helper.

### M3 (code)

- The 3b7c6f9 logic is unchanged: resume only from `paused && pausedByAuto` with at least 15 m, rechecked under `pauseMutex`; a manual pause resets the counter; the banner and notification say «no movement».
- **Drift risk now limited:** `AutoResumePolicy.accumulate` counts movement only inside a **120 s window**. A segment after more than **60 s** of GPS silence is treated as a new starting point (not counted). Stationary drift hours apart can no longer add up. Drift of 15 m within 2 minutes could still resume the walk, which is unlikely given the OS 5 m minimum; it needs a real-phone check. **Not blocking.** 5 new unit tests.
- **Found on the emulator, then traced in code (pre-existing, not from this diff):** `Repository.addGpsPoint` always adds the distance from the **last recorded route point** to the new point. The GPS tracker keeps updating while paused, but paused points aren't recorded. So the first point after **any** resume adds one straight-line segment covering everything moved during the pause.
  - For an **auto**-pause that is the walker's real movement, which is defensible.
  - For a **manual** pause it credits distance the user chose to exclude. Example: pause, ride 2 km over 30 min, resume, and the walk gains +2 km, because 2 km over 30 min is only 1.1 m/s and passes the 4 m/s filter.
  - The route line is also drawn straight across the pause.
  - **Fix:** start a new route segment on resume (no distance from the pre-pause point), at least for manual pauses.

### Items fixed earlier: diff-level recheck

These are not reopened:
- M1 (StepBaselinePolicy untouched);
- M4 (Home card; walk-start prompt seen working, below);
- chart direction (Charts untouched);
- stuck accepted Walk Now (AcceptGuardPolicy untouched);
- test compile (OK);
- live calories (seen: live 22 kcal = summary 22 kcal);
- Health Connect wording (strings unchanged since the 3b7c6f9 fix);
- toggle label wrap (unchanged).

### Tests

| Command | Result |
|---|---|
| `./gradlew --no-daemon --max-workers=1 -Pkotlin.compiler.execution.strategy=in-process testDebugUnitTest` | **552/552 pass** (+3 ActivityContextTest; +StepPolicies cases) |
| `… lintDebug assembleDebug assembleDebugAndroidTest` | BUILD SUCCESSFUL. Lint **0 errors**, 383 warnings. Instrumented tests compile. |
| `adb shell am instrument -w -e class com.mashy.walkers.EmulatorSmokeTest …` | **OK (1 test)**: first-run English → Arabic → English, email validation, sign-in switch |
| `… -e class com.mashy.walkers.EmulatorUxTest,com.mashy.walkers.EmulatorOnboardingTest` | Run 1 (device with a walk from today): 1/11 pass. Run 2 (after `pm clear`): 1/11 pass. **Analysis below: these are test defects, not app defects.** |

**Why the UX tests fail (evidence in the run logs):**
- In run 2, `walkPreStartThenStartPauseEndSummary` reached the live walk (screenshot `inst_71-walk-live`). It then failed waiting for «Resume» (line 379), because `clickText("Pause")` clicks the **non-clickable «Pause» label** under the button (the button itself has only a content description). By hand, Pause works (shot 27).
- That test leaves its walk **running**. Every later test waits for «Start walk» on Today, but Today shows «Walk in progress / Resume walk» instead, so each one times out at its first `waitText("Start walk")`.
- Run 1 failed the same way, because Today has no «Start walk» button once a walk exists today.

**Test fixes:**
- Click the Pause/Resume **button**, by content description or tag.
- Clear app data or end the live walk between tests (for example Android Test Orchestrator with `clearPackageData`).
- Don't depend on the «Start walk» button on Today.

These would fail on GitHub CI too.

### Publishing

Rules, indexes, firebase.json, `public/**` and push-worker are unchanged. **Nothing to publish or deploy.** The push Worker deploy (549ca45 code) is still outstanding.

---

## Part 2: emulator rerun

**Setup:**
- APK `mashy-d89ea53-debug.apk` from **d89ea53**, debug build type, com.mashy.walkers **1.0.0 / versionCode 1**, SHA-256 `92f066db…0938`. Test APK `28e80018…` (test sources unchanged since 0345fe5).
- Emulator: API 33 Google APIs x86_64, 1080×2400, software CPU.

**Installs:**
- **Upgrade over 3b7c6f9** with its data (first-run profile): installs and **opens the first-run screen, no crash** (shot 01, 0 FATAL in the crash log).
- First-run tests ran on that same not-yet-onboarded state.
- **Fresh/cleared data** (`pm clear`) was used for the instrumented runs.
- system_server restarted once during an install (an emulator issue; the retried install succeeded).

### No crashes (the 3b7c6f9 blocker)

| Screen or prompt | Result |
|---|---|
| First-run / sign-up screen | OK (shots 01–11) |
| Me tab | OK (12) |
| Settings | OK (13) |
| Phone contacts picker | Opens the Contacts picker, returns OK (14) |
| Walk pre-start | OK |
| Location explainer → system prompt | OK |
| Walk-start notification explainer → system prompt | OK (16) |
| Live walk | OK |
| SOS | OK (below) |
| Share from summary | Opens the system share sheet (30) |
| Settings › Permissions › Step counting › «Open settings» | Opens Android App info (31–32) |
| Pre-start «Turn on location» with location off | Opens Android Location settings (33) |

The crash buffer shows **0 Mashy FATAL** for the whole session.

### M2 on the emulator (shots 01–11; strips m2a/m2b/m2c)

| Step | Result |
|---|---|
| English → tap «العربية» | Within about 4 s the **same screen** is Arabic and RTL (title «اعمل حسابك», chips mirrored, internet card translated). DB `language=ar`, cached pref `ar`. **No activity relaunch** (0 «Schedule relaunch»). |
| Arabic → tap «English» | The same screen becomes English and LTR immediately. DB `en`. |
| English → Arabic again, then English again | Both immediate (shots 05–07, 09). |
| Force-stop and relaunch | Opens in the last choice (Arabic shot 08; English 10). |
| Email form: hardware **Enter** (twice) | Language stays `en`. Enter runs the form's validation («Enter your password.», shot 11). No flip. |
| `EmulatorSmokeTest` | **PASS.** It includes Arabic and back to English on the first-run screen. |

No lag beyond the emulator, no flicker, no wrong-direction layout and no untranslated strings on this screen.

### SOS on the emulator (shots 17–22)

1. I added a trusted contact «EmuTest» **+15555215554**. That is the emulator's own test number, not a real person. I chose the SMS channel.
2. Started a walk, then long-pressed SOS for 2 s. The sheet lists «EmuTest (+15555215554)», «Location: Fresh fix, just now (±5 m)», and «Channel: SMS».
3. First «Open Messages SOS»: an honest «No Messages app was found on this phone. Use WhatsApp instead?» (shot 19). Google Messages is **disabled** in this emulator image (`pm list packages -d`), so this is correct behaviour, not «failed». I then enabled Messages (`pm enable`).
4. «Open Messages SOS» now opens **Google Messages › ConversationActivity**: recipient **(555) 521-5554**, body pre-filled «…now (10:47). Location (snapshot at send time, ±5 m): https://maps.google.com/?q=29.96,31.265». That matches the injected GPS position (shot 21). Mashy shows «Messages opened for EmuTest — you must tap Send yourself there. Nothing was sent automatically.»
5. **I stopped there and did not tap Send.** Back returned to Mashy with the walk still running (shot 22).

On the very first launch after enabling, Messages bounced once while making itself the default SMS app (logcat `RoleController… role: android.app.role.SMS`); the second attempt opened normally. This is emulator setup.

**Unverified for SOS:**
- actual SMS delivery;
- the WhatsApp channel (WhatsApp isn't installed);
- an SOS with several contacts;
- real-phone timing.

### M3 on the emulator (Physical activity not granted, no step sensor, GPS injected at ~1.55 m/s)

| Phase | Timing and DB evidence (`paused \| pausedByAuto \| gpsMetres \| walkAge s`) |
|---|---|
| (a) Moving 93 s | `0\|0\|140\|759`: **no auto-pause** while moving. |
| (b) Standing still | Auto-paused **58 s** after the last movement: `1\|1\|140\|822`. Banner: «Your walk paused because no movement was counted for a while. Are you still walking?» plus an «Auto-paused» chip (shot 23). **The reason is correct.** |
| (c) Moving again (cycle 1) | +7 s / ~7 m: paused. +12 s / ~15 m: paused. +18 s / ~23 m: paused. **+24 s / ~31 m: resumed by itself** `0\|0\|140\|879` (shot 24). |
| Cycle 2 | Still → paused after 37 s more (≈60 s since the last movement) `1\|1\|210\|981` (shot 25). Moving → **resumed after 3 fixes / ~23 m, 18 s** `0\|0\|210\|1012` (shot 26). |
| Manual pause | Tapped Pause → `1\|0\|210\|1064`. Moved ~109 m over 70 s → still `1\|0\|210\|1135`: **manual pause did not auto-resume** (shot 27). |
| (d) Distance and time | **Time:** paused time is excluded (summary 17:43 ≈ walk age minus ~165 s paused). **Distance:** while paused it doesn't grow (210 m held through both the auto and manual pauses). **But on resume the paused movement is added:** after the manual resume plus 30 s (~47 m) it read **389 m** (from 210). That includes the ≈109 m walked during the manual pause and ~23 m from the auto-pause gap. Nothing is counted twice, but **manual-pause distance is credited** (shots 28–29: live 0.39 km, 22 kcal; summary 0.39 km, 17:43, **22 kcal = live**, so the earlier calorie mismatch is fixed). |

### Findings

| Sev | New / old | Finding | Repro | Expected / actual |
|---|---|---|---|---|
| **Blocker (M3 area)** | Pre-existing, now visible | Distance walked during a **manual** pause is added on resume | GPS walk → Pause → walk ~100 m → Resume → walk | Expected: pause distance excluded. Actual: +~109 m credited (DB 210 → 389). Root cause: `addGpsPoint` adds the segment from the last recorded point. |
| Minor | New | `EmulatorUxTest` broken: it clicks the «Pause» label instead of the button and leaves a live walk, so 10/11 tests cascade-fail | Run the suite on a clean device | Expected: tests pass. Actual: 1/11 pass; the app is fine by hand. |
| Minor | Old | `WalkNowContent.kt:305` push note still ungated | — | — |
| Minor | Old | Today shows «Step counting off» / «Count your steps» next to «No step sensor on this phone». Pre-start shows «GPS is off, so distance is estimated from your steps» together with the timer-only warning on a phone without a sensor | Location off, no sensor | Contradictory messages (shot 15 / 33 area). |
| Minor | New | The Today card «Walk in progress» offers «**Resume** walk» for a walk that isn't paused, and shows «0.00» with no unit | Leave the live walk with Back | Should be «Open walk» and «0.00 km» (shot 22). |
| Cosmetic | Old | The booked error is still transient (not rechecked) | — | — |

Still open from earlier lists, code unchanged: m5 (under-13 message), m6 («last backup» claim), m9–m11 (landscape, buddy timer fold, stale relative time).

### Could not verify, and why

- Step-sensor behaviour and M1 (no sensor on the emulator).
- Real SMS delivery and WhatsApp (not installed).
- Real-phone GPS drift versus the 120 s window.
- Push between two phones, map tiles (no internet) and Google Sign-In from a Play-signed build.
- A real midnight rollover.

---

## Must fix before PASS

**Blocker:**
1. **Manual pause must not credit distance:** on resume, don't join the route to the pre-pause point (start a new segment). Decide explicitly whether auto-pause movement is credited.

**Not blocking:**
- Fix `EmulatorUxTest`: click the Pause/Resume button by content description or tag, isolate tests (clear data or end the walk), and don't rely on Today's «Start walk».
- Gate the `WalkNowContent` push note.
- Contradictory sensor/GPS messages.
- «Resume walk» label and «0.00» without a unit.
- Remaining minors m5, m6, m9–m11.

**Separate note (not part of this verdict):** `emulator-smoke.yml` is still only on `claude/emulator-smoke`, so it can't be dispatched. Per Mahmoud, `main` was not touched. The instrumented tests were run locally instead (above).
