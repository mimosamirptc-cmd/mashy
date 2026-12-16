# Claude re-review 3b7c6f9 (M2/M3 focus) and emulator rerun

No code was changed. Nothing was published, deployed or merged, and **`main` was not touched**. Evidence is in `claude-review/shots_3b7c6f9/`.

## Verdict: FAIL. M2 and M3 are NOT shown fixed, and 3b7c6f9 adds a launch-blocking crash.

3b7c6f9 makes the **app crash on first launch for every new user**. It also crashes when anyone opens the **Walk** or **Me** tab. The cause is the M2 change itself.

Because of the crash, neither M2 nor M3 can be exercised on the device:
- the first-run screen never renders;
- the live-walk screen never renders.

In code, the M3 auto-resume logic looks correct. The M2 approach is the cause of the crash.

---

## Part 1: code review

### Commit
- **Full hash:** `3b7c6f924dd5ca1c2a46274c614bcddc6edcb411`
- **Branch:** on `origin/play/final` only.
- **HEAD:** it **is** the current HEAD, with no later commits.
- **Parent:** `0345fe5103bbe90d3abee44bac4e9dfd73f5bf92`, a single commit.
- **Size:** 12 files, +250/−68: MainActivity, StepPolicies, TrackingService, BuddyScreen, LiveWalkScreen, LoginScreen, ProfileScreen, en/ar strings, StepPoliciesTest.
- **Server-side files:** none changed.

### M2: immediate language switch. Fixed in intent; causes a crash (BLOCKER)

**The change:**
- MainActivity no longer calls `updateConfiguration()` + `recreate()`.
- Instead it wraps the whole UI in `CompositionLocalProvider(LocalContext provides createConfigurationContext(localizedConfiguration), LocalConfiguration …, LocalLayoutDirection …)`.

That would switch strings and direction in place. But **`createConfigurationContext()` returns a plain `ContextImpl`, not the Activity, and not a `ContextWrapper` around it.** Everything in Compose that finds its owner by walking `LocalContext` up to the Activity now fails:

1. **`rememberLauncherForActivityResult`** throws `IllegalStateException: No ActivityResultRegistryOwner was provided via LocalActivityResultRegistryOwner`. This was **reproduced on the emulator** at:
   - `LoginScreen.kt:238`: first launch and every signed-out start;
   - `LiveWalkScreen.kt:427`: the Walk tab and Today's «Start walk»;
   - `ProfileScreen.kt:406`: the Me tab, and so Settings, Backup and the language switch in Settings.

   Every other screen using it is at risk too. The diff's own edits to LoginScreen and ProfileScreen (walking `ContextWrapper.baseContext` to find the Activity) show that the problem was noticed for `Activity` casts. Those walks return nothing for a `ContextImpl` either.
2. **`context.startActivity(...)` without `FLAG_ACTIVITY_NEW_TASK`** from this context throws on targetSdk 36 («Calling startActivity() from outside of an Activity context…»). This was found in code, not reproduced, because the screens crash first. There are 20 call sites, including:
   - «Open app settings» (unwrapped);
   - location settings (unwrapped);
   - Settings links;
   - the Health Connect install;
   - Share;
   - **the SOS SMS/WhatsApp hand-off** (`LiveWalkScreen.kt:2448`). It's inside `try`, so instead of crashing it would show «failed», meaning **SOS would never open**.
3. **`BackHandler` / `LocalOnBackPressedDispatcherOwner`** finds its owner the same way, so it's at risk too.

**Suggested fix:**
- Keep the Activity in the chain: give `LocalContext` a `ContextWrapper`/`ContextThemeWrapper` whose base is the Activity, with an override configuration, rather than `createConfigurationContext`.
- Or explicitly provide `LocalActivityResultRegistryOwner` and `LocalOnBackPressedDispatcherOwner` from the Activity, and keep using the Activity for `startActivity`.
- Or go back to a working `recreate()` flow, or `AppCompatDelegate.setApplicationLocales`.

Other M2 points:
- The Enter-key fix and the non-focusable chips from 0345fe5 are unchanged.
- The pick is still saved, `NonCancellable`.
- The `profile_language` cache is still written.

### M3: GPS-only auto-resume and banner reason. Correct in code, NOT verifiable on device

- New `AutoResumePolicy`: resume only when `paused && pausedByAuto` and accepted raw GPS movement since the pause is **≥ 15 m**.
- While paused, accepted fixes add up point-to-point distance (not recorded to the route). The count resets per session and on any manual pause.
- Resume rechecks the session under `pauseMutex`, so it's still the same walk and still auto-paused.
- On resume, the idle clocks are reset and `gpsTracker.resetLastLocation()` is called, so the 15 m moved while paused is **not** added to the distance (no double count; at most ~15 m is left out). Paused time stays excluded.
- **A manual pause never auto-resumes:** `pausedByAuto` is required and the counter resets to 0.

  Correct by reading.
- **Banner and notification text** now say «no movement was counted», which is true for both the step and GPS paths.
- **Risk (needs a real phone):** the 15 m is **cumulative with no time window**. GPS jitter while standing at a crossing can add up past 15 m over a few minutes and resume the walk falsely. The OS-level 5 m minimum distance limits this but doesn't remove it.

  Consider requiring the 15 m within, say, 60 s.

**Unit tests:** 1 new `StepPoliciesTest` case for AutoResumePolicy. There is no test for the TrackingService wiring.

### Other changes in the diff (outside M2/M3)

| Change | Verdict |
|---|---|
| Live-walk kcal now `kcalForWalk(steps, gpsKm if reliable)`, so the live screen matches the summary | Correct in code; not seen on device (crash) |
| HC offer and explainer copy no longer claim «keeps counting either way» | ✅ Fixed (strings, en + ar) |
| Buddy toggle label: `FitText` → wrapping `Text` | ✅ (code) |
| Walk start asks for notification permission (explainer → system prompt) before a solo walk when not granted and not yet resolved; Later or deny still starts the walk | Correct in code; not seen (crash) |
| Pre-start warns «timer only» when neither activity+sensor nor location is available | Correct in code; not seen (crash) |
| `LoginScreen` / `ProfileScreen` find the Activity by walking `ContextWrapper.baseContext` | Doesn't help: the new `LocalContext` is not a wrapper, so it returns null |

**Items fixed at 0345fe5, re-checked at diff level:**
- M1 (StepBaselinePolicy, baseline block) and the accepted Walk Now cap: untouched.
- M4: the Home card logic is untouched, and walk start adds another prompt.
- Chart direction: Charts.kt untouched, but every chart lives inside the new provider. It forces LTR itself, so that's fine.
- androidTest compile: compiles.

None of these are reopened in code. On the device, however, the app can't get past launch for new users.

### Tests (HEAD 3b7c6f9)

| Command | Result |
|---|---|
| `./gradlew --no-daemon --max-workers=1 -Pkotlin.compiler.execution.strategy=in-process testDebugUnitTest` | **549/549 pass** |
| `… lintDebug assembleDebug assembleDebugAndroidTest` | BUILD SUCCESSFUL. Lint **0 errors**, 383 warnings. Instrumented tests compile. |
| `adb shell am instrument -w -e class com.mashy.walkers.EmulatorSmokeTest …` | **FAILED: crash**, the same `No ActivityResultRegistryOwner` (`instrument_smoke.txt`). This is a **real defect, not emulator slowness**: the app process dies on the first screen. |

Unit tests and lint can't see this crash. Only a device or instrumented run catches it, and CI doesn't run instrumented tests.

### Publishing

`firestore.rules`, `firestore.indexes.json`, `firebase.json`, `public/**` and `push-worker/` are unchanged. **Nothing to publish or deploy.** This build must **not** be shipped or given to testers.

---

## Part 2: emulator rerun

**Setup:**
- APK `mashy-3b7c6f9-debug.apk`, built from **3b7c6f9**. Debug build type, com.mashy.walkers **1.0.0 / versionCode 1**. SHA-256 `8750dd67…3a54`.
- Emulator: API 33 Google APIs x86_64, 1080×2400, software CPU.
- A QA overlay was also built (`04c50564…ee62`) but wasn't needed, because the exact APK crashes before any backend use.

| Test | Result |
|---|---|
| **Upgrade** over the 0345fe5 build with existing data (profile not onboarded, `ar`) | Installs. **Crashes at launch** (`LoginScreen.kt:238`), twice, 08:52 and 08:53. |
| **Fresh / cleared data** (`pm clear`), the real first run | **Crashes at launch, every time** (08:55 and 09:03; `logcat_fresh_install_crash.txt`). The user is dropped to the home screen (`FallbackHome`). |
| Onboarded profile (seeded) → Today | Renders (shot 01). |
| → **Walk** tab | **Crash** (`LiveWalkScreen.kt:427`, 08:58) |
| → **Me** tab | **Crash** (`ProfileScreen.kt:406`, 08:59) |
| `EmulatorSmokeTest` | **Crash** (above) |

**M2 on the device:** **not testable.** The first-run screen crashes before it draws, so neither direction (Arabic→English or English→Arabic) could be shown, nor saving or relaunching. Settings (the other language switch) is behind the crashing Me tab.

**M3 on the device:** **not testable.** The live-walk screen crashes, so no walk can be started, and none of (a)–(d) or the manual-pause check could be exercised.

### Findings

| Sev | New / old | Finding | Repro | Expected / actual |
|---|---|---|---|---|
| **Blocker** | **New (regression in 3b7c6f9)** | App crashes on first launch and on the Walk and Me tabs | Fresh install → open; or onboarded → tap Walk or Me | Expected: the screen opens. Actual: `IllegalStateException: No ActivityResultRegistryOwner…`, the app closes. |
| **Blocker** (code) | New | SOS hand-off, «Open app settings», location settings, share, links and HC install call `startActivity` on a non-Activity context | Any of those buttons, once the crash above is fixed | Would throw. SOS would show «failed» instead of opening SMS/WhatsApp. |
| Major | Still open | M2 (unverified) | — | — |
| Major | Still open | M3 (unverified; code looks right) | — | — |
| Minor | New (code) | M3 auto-resume 15 m is cumulative with no time window, so jitter could resume falsely | Real phone, stand still with poor GPS | — |

**Still-open non-blocking minors from 0345fe5:**
- Not rechecked on the device (the screens crash): the contradictory Today cards (shot 01 shows the activity card + «No step sensor»), m5 (under-13 message), m6 (backup claim), m9–m11, the transient booked error, and the ungated `WalkNowContent` push copy (code unchanged).
- Addressed in code: live kcal, HC copy, the truncated toggle, and walk-start notification prompt.

### Could not verify, and why
- Everything past the crash: M2 and M3 on the device, live kcal, the walk-start notification prompt, the timer-only warning, Settings, Buddy, chat.
- Step-sensor behaviour (no sensor here).
- Real-device GPS jitter for the 15 m resume rule.
- Push between two phones.

## Must fix before PASS

**Blockers:**
1. Fix the M2 locale approach so `LocalContext` stays Activity-based, or provide `LocalActivityResultRegistryOwner` and `LocalOnBackPressedDispatcherOwner`, and keep `startActivity` on the Activity. Then check every screen with an activity-result launcher, BackHandler or `startActivity`, **SOS first**.
2. Then show M2 and M3 working on the device: switch both ways on the first-run screen; GPS stop → pause → move → resume twice; a manual pause stays paused.
3. `EmulatorSmokeTest` must pass. It would have caught this crash, so a pre-merge instrumented run is strongly advised.

**Not blocking:**
- A time window for the 15 m auto-resume.
- Gate the `WalkNowContent` push copy.
- The remaining minors.

## Separate note: workflow

`emulator-smoke.yml` is still only on `claude/emulator-smoke` (`3ce790e`), not on `main`. That means it can't be dispatched. Per Mahmoud, I did not add it to `main` or merge anything. This is separate from the M2/M3 verdict.
