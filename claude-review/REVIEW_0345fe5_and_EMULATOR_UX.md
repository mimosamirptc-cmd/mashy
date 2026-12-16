# Claude re-review 0345fe5 and the emulator UX rerun

No code was changed and nothing was published, deployed or merged. Screenshots are in `claude-review/shots_0345fe5/`.

## Overall verdict: FAIL

This verdict covers the 0345fe5 code, the unit and instrumented tests, the emulator UX on the debug APK, and the workflow.

0345fe5 fixes M1, M4, the chart direction, the accepted Walk Now block and the androidTest compile errors. However:
- **M2 and M3 are only partly fixed. Both are still major and were reproduced on the emulator.**
- The instrumented tests compile but still haven't run successfully anywhere.
- The emulator workflow still cannot be dispatched.

---

## Part 1: 0345fe5

### Commit

- **Full hash:** `0345fe5103bbe90d3abee44bac4e9dfd73f5bf92`
- **Branch:** on `origin/play/final` only.
- **HEAD:** it **is** the current HEAD, with no commits after it.
- **Parent:** `a5019651351f4db9d4c1030fbd69f8fa8c7635bc` (a501965), a single commit.
- **Size:** 15 files, +492/−55.
- **Server-side files:** none changed (rules, indexes, firebase.json, public, push-worker, .github).
- **Tested:** exactly this commit.

### Each open item, checked in code and then on the emulator

| Item | Code change | Verdict | Emulator evidence |
|---|---|---|---|
| **M1:** steps walked between two walks credited to the second walk (counting off or undecided) | New `StepBaselinePolicy.shouldRebaseline`: when not opted in, there is no session, the baseline has no timestamp, or the baseline is older than `session.startedAt` → re-baseline and credit nothing. The session is read before the delta. Opted-in counting is unchanged. 10 unit tests in `StepPoliciesTest`. | **Fixed (code and unit tests)** | Not reproducible here: the emulator has no step counter. A real phone check is needed. |
| **M2:** first-run language can be switched to Arabic but not back to English | `LanguageChip` (not focusable) replaces FilterChip. The equality guard was removed. The write is `NonCancellable`. | **Partly fixed, still major** | ✅ A hardware Enter on the password field now submits and no longer flips the language (sign-up stayed English). ✅ Tapping English now **writes** `language=en` (DB and cached pref both `en`) and the English chip shows as selected. ❌ **The UI stays Arabic, with LTR-mirrored chips, until the app is restarted** (shots 10–12). Repeated with the same result. |
| **M3:** GPS walk auto-pauses every ~60 s with no step source | `AutoPausePolicy`: with no step source, only GPS stillness can auto-pause; with a step source, both step and GPS idleness are required. GPS movement is tracked per session (>3 m per 10 s tick). | **Partly fixed, still major** | ✅ Moving at ~1.5 m/s for over 4 minutes: no auto-pause (0.37 km, shot 05). ✅ Standing still 100 s: auto-paused (shot 06). ❌ **Moving again for 90 s: still paused and distance frozen at 0.37 km; it never auto-resumes** (shot 07), because auto-resume only reacts to steps. A GPS-only walker stopping at a crossing loses the rest of the walk unless they notice. ❌ The banner still says «paused because no steps were counted», which is the wrong reason on a GPS-only walk. |
| **M4:** no notification prompt after denying Physical activity | The Home card is now hidden only while the activity CARD shows, not the banner. | **Fixed, with a note** | ✅ Upgrade with the activity permission denied: the notification card and system prompt appear (shots 01–02). ✅ After granting, the walk notification «Walking with Mashy» shows (shot 15). Note: right after onboarding (deny activity → HC offer → Later) **no card appears in that session** (`resolvedPromptThisSession`); it appears on the next launch (shots 13–14). Walk start never asks. |
| **Chart direction in Arabic** | `WeeklyGoalChart` and `PeriodBarChart` are now forced LTR, like LineChart. | **Fixed** | Arabic Today 7-day chart: today («ر») is on the right, matching English (shots 03–04). |
| **Push wording «alerts you even when closed»** | The Buddy note is gated on `POST_NOTIFICATIONS`, with new `buddy_push_note_no_permission` wording. | **Mostly fixed** | ✅ Permission denied → «Notifications are off for Mashy… only appear while the app is open» (shot 16). ✅ Granted → the positive copy. ❌ `WalkNowContent.kt:305` still shows `buddy_push_note` **unconditionally**. On API < 33 the gate ignores notifications being disabled in app settings (`areNotificationsEnabled`). Minor. |
| **Stale accepted Walk Now blocking every accept** | `ACCEPTED_NOW_GRACE_MS` = 4 h after `max(expiresAt, createdAt + duration)`. Rows with no timestamps never block. 3 new tests. | **Fixed** | ✅ Seeded a 6-hour-old ACCEPTED Walk Now → accepting Nadia's new request succeeded (Firestore ACCEPTED). ✅ With Nadia's fresh accepted walk, accepting Mona's was refused (stays OPEN). Minor: the «booked» error shows for about 3 s, is drawn over the Profile/Decline row, then disappears, while Accept stays enabled (shots 17–18). |
| **androidTest compile** | Helpers retyped to `ComposeTestRule`, a bad import removed, onboarding moved to `EmulatorOnboardingTest` with `createAndroidComposeRule<ComponentActivity>`, `clickLastText("Create account")`. `assembleDebug` now depends on `compileDebugAndroidTestKotlin`, so CI fails on broken tests. | **Compiles** | `assembleDebugAndroidTest` OK (884 KB). **Local run on the software-CPU emulator:** `EmulatorSmokeTest` **failed 2/2.** Run 1 failed at line 41: it waits for «اعمل حسابك» after tapping «العربية», and the language step didn't render within 25 s. Run 2 failed at line 33 («Create your account» not shown). After run 2 the profile language read `ar` even though the test seeds `en`. Software-CPU slowness may contribute, but both failures are on the language-switch step that M2 touches, so this needs a real CI run. |

**Note on the build change:** every `assembleDebug`, including Mahmoud's Cloud Shell builds, now also compiles the androidTest sources. That is slower, and a broken test now blocks producing the debug APK. Release builds are unaffected. This is acceptable, but worth knowing.

### Minor issues from the ed04673 UX report

| # | Status |
|---|---|
| m1: live calories 0 vs summary | **Open:** the live screen shows 0 kcal at 0.37 km, the summary 21 kcal. |
| m2: Me «0 walks» | Not reproduced this time («1.1 km · 2 walks», correct: the 0.04 km walk doesn't count). |
| m3: HC offer «keeps counting either way» right after denial | **Open** (same text). |
| m4: «Step counting is off» + «No step sensor» shown together | **Open** (shot 13). |
| m5: under-13 birth year message | Open (unchanged code). |
| m6: «Last backup» updated without a completed share | Open (unchanged code). |
| m7: «≈ 0 km» vs «about 1.0 km» | List now says «Less than 1 km»; chat header not rechecked. |
| m8: ranking title | Fixed in f24a124. |
| m9–m11: landscape, buddy timer below fold, stale relative time | Open (unchanged code). |

### New in this run

- **Cosmetic:** the Buddy toggle label is truncated: «Also post a scheduled walk now, even if someone accepts t…».
- **Minor:** with both location and activity denied, «Start walk» creates a session, but the service can't start (logcat: `no foreground-service type is claimable`). The walk is timer-only, with no tracking and no notification.

### Regression, privacy and edge-case check

- **Upgrade with existing data:** ed04673 (QA build, 2 walks) → 0345fe5 exact debug: data kept and Today correct.
- **Rules and server:** no server files changed. No new permissions, no logging of personal data.
- **M1 and duplicate starts:** the policy runs inside the existing serialised sensor block.
- **Midnight:** the M1 rule doesn't depend on the date.
- **Arabic/RTL:** charts are LTR by design; the M2 residual is above.

### Tests

| Command | Result |
|---|---|
| `./gradlew --no-daemon --max-workers=1 testDebugUnitTest` | **548/548 pass** (+9: StepPoliciesTest, AcceptGuardPolicyTest) |
| `lintDebug` | **0 errors**, 382 warnings |
| `assembleDebug` (now also runs `compileDebugAndroidTestKotlin`) | OK |
| `assembleDebugAndroidTest` | **OK** |
| `adb shell am instrument -w -e class com.mashy.walkers.EmulatorSmokeTest …` (local emulator) | **0/1 passed, 2 runs.** The other 12 instrumented tests were not run locally (software CPU). |
| Rules / push-worker | Not run: unchanged |

The first combined Gradle run was killed for lack of memory (a 2.5 GB Kotlin daemon); the tasks were re-run separately.

### Workflow

`.github/workflows/emulator-smoke.yml` is **still not on `main`** (`main` has only `android.yml`; `play/final` too). It exists only on `claude/emulator-smoke` (`3ce790e`). **It can't be dispatched** (HTTP 404), and per the instructions I did not add it to `main`. **No run exists.**

### Publishing

`firestore.rules`, `firestore.indexes.json`, `firebase.json`, `public/**` and `push-worker/` are unchanged. **Nothing to publish.** The push Worker (549ca45 code) deploy is still outstanding, and the positive push copy depends on it.

### Part 1 verdict: FAIL

- **Blockers:** M2 (UI doesn't switch back to English until restart), M3 (GPS-only walk never auto-resumes after a stop).
- **Not blocking:** WalkNowContent push copy, the M4 same-session gap, the transient booked error, the minors above.

---

## Part 2: emulator UX rerun

### Builds and setup

| APK | Details | SHA-256 |
|---|---|---|
| `mashy-0345fe5-debug.apk` | debug build type, com.mashy.walkers **1.0.0 / versionCode 1**, not debuggable; built from **0345fe5**, unmodified | `80ea1b79…0fd6e` |
| `mashy-0345fe5-androidTest.apk` | test APK from 0345fe5 | `28e80018…6e5d2` |
| `mashy-0345fe5-qaemu-debug.apk` | 0345fe5 + the local QA-only overlay (Firebase emulators); never committed | `592116dd…5aeef` |

- **Emulator:** API 33 Google APIs x86_64, 1080×2400 @420 dpi, software CPU only (no KVM). Local Auth/Firestore emulators run the real rules; second and third users were driven over REST.
- **System UI:** the Pixel Launcher and System UI raised system ANRs, and a few taps were dropped and re-sent. There were **no crashes or ANRs from Mashy.**
- **Installs:**
  - **Upgrade** over the previous build with data: OK, 7.4 min.
  - **Fresh install:** OK.
  - QA overlay over it: OK.

### Covered

- **Upgrade and data:** upgrade with data, Today in English and Arabic, charts in both languages.
- **First run:** language switching both ways on the first-run screen, email sign-up with a hardware Enter, onboarding with activity **denied**, the HC offer.
- **Notifications:** prompt on the next launch (denied, then granted).
- **Walks:**
  - GPS walk moving, still, then moving again (M3), and the summary.
  - A walk with location and activity both denied.
  - A walk with notifications granted: the notification showed.
- **Buddy:** push note with and without permission; the Walk Now accept cap, both stale and fresh; the booked refusal.
- **Settings:** language switch.
- **Me:** totals and XP consistency.
- **Instrumented smoke test run.**

Not re-walked this time, because their code is unchanged since the ed04673 run (where they passed): chat, rating, ranking, backup import during a live walk, sign-out. M1 could not be reproduced (no step sensor).

### Defects (confirmed this run)

| Sev | Defect | Steps | Expected / actual | Shots |
|---|---|---|---|---|
| **Major** | M2 residual: the UI doesn't switch back to English | Fresh install → «العربية» → «English» | Expected: English UI. Actual: chip and DB say English, the UI stays Arabic with mirrored chips until the app restarts. | 09–12 |
| **Major** | M3 residual: no auto-resume on GPS-only walks | Activity denied, no sensor → walk → move 4 min → stand still 100 s → move 90 s | Expected: resumes when moving. Actual: stays «Auto-paused» and distance frozen, with the wrong reason («no steps were counted»). | 05–07 |
| Minor | M4 same-session gap | Onboarding: deny activity → HC Later → Home | Expected: notification prompt. Actual: none until the next launch, and the walk start never asks. | 13–14 |
| Minor | Live calories 0 vs summary 21 | GPS walk 0.37 km | Expected: the same number on both screens. Actual: 0 live, 21 on the summary. | 05, 08 |
| Minor | HC offer says Mashy «keeps counting your steps either way» right after denial | Onboarding, deny | Expected: not claiming counting after a denial. Actual: same text as before. | — |
| Minor | «Step counting is off / Open app settings» shown next to «No step sensor on this phone» | Today | Contradictory: settings can't add a sensor. | 13 |
| Minor | Booked error flashes for about 3 s over the Profile/Decline row; Accept stays enabled | Accept a second walk while booked | — | 17–18 |
| Minor | WalkNowContent push copy is ungated (code) | — | — | — |
| Cosmetic | Buddy toggle label truncated with «…» | Buddy › Now | — | 17 |

### Could not verify, and why

- **M1, and any step-based walk:** the emulator has no step sensor.
- **Real two-phone push / FCM, map tiles and Google Sign-In:** the sandbox has no internet and no Play-signed build.
- **Health Connect and SOS SMS.**
- **A real midnight rollover.**
- **The full instrumented suite:** software-CPU emulator, plus the workflow can't be dispatched.

---

## Must fix before PASS

**Blockers:**
1. **M2:** switching to English on the first-run screen must change the UI immediately, not after a restart.
2. **M3:** a GPS-only walk must auto-resume when GPS movement resumes, and the pause banner must give the right reason.
3. **Instrumented tests:** make `EmulatorSmokeTest` pass (it currently fails at the language step), then get one green run. That needs `emulator-smoke.yml` on `main` (Mahmoud's decision) or another way to run the tests.

**Not blocking:**
- Gate `WalkNowContent` push copy.
- Ask for notifications in the same session, or at walk start.
- Live calories from GPS distance.
- HC-offer wording after denial.
- The contradictory Today cards.
- A persistent booked error, or disable Accept while booked.
- The truncated toggle label.
- m5, m6, m9–m11.
