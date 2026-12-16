# Claude review: ed04673 (final audit fixes) and a detailed emulator UX test

No code was edited and nothing was published or deployed. Screenshots are in `claude-review/shots_ed04673/`.

## Overall verdict: FAIL

The audit-fix commit is mostly correct. However, one claimed fix (the stale step baseline) is **incomplete**. The emulator session also found **three major, user-visible defects** in core flows, all of which predate ed04673. Must fix before Play: **M1, M2, M3 and M4** (see "Must fix" at the end).

There are no crashes and no ANRs from Mashy in the whole session (see Part 2, Evidence).

---

## Part 1: commit ed04673

### Commit

| Item | Value |
|---|---|
| Full hash | `ed046738736f434713ec051c4533337a15e33931` |
| Branch | `origin/play/final` (the only branch containing it) |
| HEAD of play/final? | **Yes** |
| Relation to 6ff1198 | A single commit whose parent is `6ff1198273759fa1d0606b74bdd7071166ef3259`. Nothing in between. |
| Size | 9 files, +76/−10. Touched: `Backup.kt`, `Repository.kt`, `StepCountingOptIn.kt`, `TrackingService.kt`, `ProfileScreen.kt`, the en/ar strings, `backup_rules.xml`, `data_extraction_rules.xml` |

### The audit fixes, checked against the code

| # | Claimed fix | Verdict | Evidence |
|---|---|---|---|
| A1 | Import/undo is refused while a live walk exists (`LiveWalkActiveException`) | **Correct** | The check runs inside `pauseMutex`, and `startLiveWalk` takes the same mutex, so there is no race. The Profile UI maps it to the error string, styled as an error. **Verified on the emulator:** with a walk live, Import → REPLACE → Confirm shows «Finish your current walk first, then restore the backup.» The session row and the walk stay intact. With no walk, the same import succeeds and Undo becomes available (shots 10). |
| A2 | Backup rows with a date year outside 2000–2100 are rejected | **Correct** | `isValidBackupDate` callers **skip** such rows (they don't fail the whole restore), so streak simulation can't loop from year 0001. |
| A3 | Backup and device-transfer exclude `mashy_auto_route`, `mashy_app_prefs`, `mashy_tracking` and `mashy_map_center` | **Correct** | These file names match the real `getSharedPreferences` names. The compiled APK contains all 5 excludes in full-backup, cloud-backup and device-transfer (checked with `aapt2 dump xmltree`). Side effect (minor): theme, the bedtime/water reminder toggles and the leaderboard opt-in are no longer restored onto a new phone. The opt-in is intended to reset; theme and reminders reset too. |
| A4 | A step-sensor baseline no longer counts as consent evidence | **Correct** | `existingCountingEvidence` now uses only `mashy_prefs`, which is backup-excluded. Note: an install whose only evidence was a baseline goes back to "undecided" after upgrading. That affects only testers, since versionCode 1 has not shipped. |
| A5 | Any explicit opt-in on/off resets the step baseline | **Correct but narrow** | `setOptedIn` removes `step_last_value`(`_at`). The service re-baselines on its next event, because `!prefs.contains(KEY_LAST_VALUE)`. Cost: one sensor event's steps are lost if this is toggled mid-walk. |
| A6 | A step baseline older than 12 h is reset and credits nothing | **Correct, but the audit item is only partly fixed → M1** | The timestamp uses the wall clock (`System.currentTimeMillis()` at delivery). A missing timestamp is trusted once. The re-baseline happens before the counter-reset check. |

### M1 [Major]: the stale-baseline fix is incomplete, so walks are credited steps made outside the app

The commit's own comment says the goal is that «steps walked while counting was off would [not] be credited wholesale to the next live walk». That only holds after an opt-in toggle or after more than 12 h. Nothing re-baselines when a live walk starts and background counting isn't running. Users with counting undecided or off (`StepCountingOptIn.decision` null or false) are affected; they are the default for anyone who skips or declines the counting prompt.

- **Steps:**
  1. Counting is off or undecided.
  2. Finish a walk at 09:00 (`step_last_value` = N, stamped 09:00).
  3. Walk 4,000 steps without the app.
  4. Start a walk at 13:00.
- **Code path:**
  - `onCreate`: `lastSensorValue` = N.
  - First event: N+4,000+.
  - The baseline is 4 h old, under 12 h, so `delta` is about 4,000.
  - That delta goes to `addLiveSteps` (no cap).
- **Expected:** the walk starts at 0.
- **Actual:** the walk, today's steps, the step-based distance, calories and XP are inflated by about 4,000 steps.
- **Fix:** when `registerStepListener()` succeeds and background counting was not running (not opted in, or the service is starting fresh for a live walk), clear `KEY_LAST_VALUE`/`_AT` so the first event becomes the baseline.
- **Tests:** none of the new behaviour has unit tests (no test references `step_last_value_at`, `LiveWalkActiveException` or the 2000..2100 rule).

This couldn't be shown on the emulator, which has no step-counter sensor. It is a code-path finding.

### Regressions, data, privacy and edge cases in the diff

No regressions found:
- Import with no walk still works.
- Undo is guarded the same way.
- No Room schema change (no migration risk).
- No new permissions or logging.
- Restart, offline and permission-denied paths in the changed code behave as before.

Midnight and timezone: the 12 h window uses wall-clock time, so a manual clock change of more than 12 h re-baselines, which is harmless. A clock moved backwards gives a negative age, so nothing goes stale; the counter-reset branch still handles a reboot.

### Tests (HEAD ed04673)

| Command | Result |
|---|---|
| `./gradlew --no-daemon --max-workers=1 testDebugUnitTest lintDebug assembleDebug` | **BUILD SUCCESSFUL** (6 m 27 s) |
| └ `testDebugUnitTest` | **529/529 pass**, 0 failures, 0 skipped |
| └ `lintDebug` | **0 errors**, 377 warnings (+1 versus 6ff1198: a new `UseKtx` at `StepCountingOptIn.kt:134`) |
| └ `assembleDebug` | OK. SHA-256 `8d8b57f0…75ef` |

Not run, with reasons:
- **Firestore rules tests:** `firestore.rules` is unchanged.
- **push-worker tests:** `push-worker/` is unchanged.
- **Release tests:** not affected by this diff; same result as the 6ff1198 final check.

### Publishing

`firestore.rules`, `firestore.indexes.json`, `firebase.json`, `public/**` and `push-worker/` are **all unchanged** since 6ff1198. **Nothing needs publishing or deploying.** The push Worker deploy from the 549ca45 code is still outstanding, as before.

### Part 1 verdict: FAIL

- Correct: A1–A5.
- Not complete: A6 / the stale-baseline audit item (M1).

---

## Part 2: emulator UX test

### Setup and builds (exact)

| APK | Variant / version | Built from | SHA-256 |
|---|---|---|---|
| `mashy-ed04673-debug.apk` | `debug`, com.mashy.walkers 1.0.0 (vc 1), target 36, **not debuggable** (`isDebuggable=false`) | `ed04673` (HEAD), unmodified | `8d8b57f0820eebe5eb589902b3c22dccc26f5eafaede8e07208a3a6edd2375ef` |
| `mashy-6ff1198-debug.apk` (used for the upgrade) | same variant | `6ff1198`, built 02:45 today during the final check | `44ddf6fd…a3f7` |
| `mashy-ed04673-qaemu-debug.apk` | same variant + `-PqaEmulator=true` | ed04673 + **the local QA-only patch** (`useEmulator` for Auth/Firestore, cleartext to 127.0.0.1 and the online checks forced to true). Never committed. | `f99d6e18…b615` |

- **Why a QA overlay:** the sandbox can't reach Firebase (DNS fails), so the exact APK can't sign in.
- **What runs where:** the exact APK covered install, upgrade, first launch and the offline sign-up path. Signed-in flows ran on the QA overlay against local Auth and Firestore emulators running the **real** `firestore.rules`. A second user, "Mona", was driven over REST with real ID tokens.

**Emulator:** API 33 Google APIs x86_64, 1080×2400 @420 dpi (the size of a Galaxy M51), software CPU only (`ANDROID_I_WANT_MY_TCG=yes`, no KVM).
- The system UI was slow:
  - Pixel Launcher and System UI raised system ANR dialogs, which I hid with `hide_error_dialogs`.
  - The launcher was disabled.
  - Installs took 1.5–6 minutes.
- **The emulator did not crash this time;** system_server logged one half-watchdog during the first install, and it recovered.

| Install test | Result |
|---|---|
| **Upgrade** 6ff1198 → ed04673 (`adb install -r`) | Success. lastUpdateTime 03:47, firstInstall kept. Launches with no crash. |
| **Fresh install** ed04673 (after uninstall) | Success. The first launch shows the create-account screen. |
| QA overlay installed over it (keeping data) | Success |

Locale: the device was set to en-US. The app was tested in **English and Arabic**.

### Coverage walked

- **Sign-up:** language chips; sign-up by email (exact APK offline, and QA overlay).
- **Onboarding 1→3:** validation, back keeping values; ACTIVITY_RECOGNITION **denied**; the Health Connect offer.
- **Today:** permission card, sensor card, ring, stats, 7-day chart, weight, water, calories, streak, challenges; reached ranking from it.
- **Walk pre-start:** location denied, then granted through the explainer and the system prompt.
- **Live walk:**
  - GPS injected with `geo fix`.
  - Auto-pause.
  - Manual pause and resume.
  - Background and foreground; rotation to landscape.
  - End → confirm sheet → Save; summary.
  - A second walk: Back to leave it running, then Discard.
- **Me:** stats, level, streak, height/weight, BMI.
- **Settings:** language switch in Settings, theme chips; Account; **Backup:** export, import with and without a live walk, Undo shown.
- **Buddy:**
  - Saw Mona's NOW request, accepted it (Firestore: ACCEPTED, accepter Sara).
  - Meetup map, chat send (stored) and live receive, start walking together, end.
  - **Rating** of 4★ (stored at `profiles/{mona}/ratings/{sara}_{req}`).
  - The finished chat is read-only; live sharing is disabled after the walk; Mona's walk appears under finished walks.
- **Ranking:** join (row "#1 Sara · You"), then leave (doc deleted).
- **Offline and sign-out:** airplane mode; sign-out (two-tap confirm), after which local data is kept.
- **Logs:** logcat and the ANR/crash dropbox.

### Confirmed defects

**M2 [Major]: the first-run Create-account screen can switch to Arabic but not back to English**
- **Screen:** the root Create-account / Login screen, with onboarding not done.
- **Steps:**
  1. Fresh install on an English phone, so the UI is English.
  2. Tap «العربية»; the UI switches to Arabic.
  3. Tap «English», by touch or by keyboard focus + Enter.
- **Expected:** the UI switches back to English.
- **Actual:** nothing happens. `profile.language` stays `ar` (DB polled every 0.25 s for 10 s; no write). It survives a cold restart. It reproduced 6 times on two builds.
- **Contrast:** from Settings → Account → Sign in (onboarding done), the same chip works, and the Settings language switch works.
- **Second trigger:** pressing a hardware Enter on the password field also activated the focused «العربية» chip. That flipped the language mid-sign-up, recreated the activity and **cancelled the in-flight sign-up** with no message (shots 01–02). The exact APK was offline, so I couldn't confirm whether the account was then created on Firebase.
- **Root cause:** not found from the code (`pickLanguage` looks right). It needs a debuggable build to trace.

**M3 [Major]: a GPS walk auto-pauses every ~60 s when no step source exists (Physical-activity permission denied, or no step sensor), and never auto-resumes**
- **Screen:** Live walk.
- **Steps:**
  1. Deny «Physical activity» in onboarding.
  2. Start a walk with location granted.
  3. Move; GPS distance increases.
- **Actual:** after about 1 min, «Paused automatically / Still walking?» appears. Tap «Yes, keep walking» and it auto-pauses again a minute later. It happened at 0.04 km and again at 0.71 km (shots 05–06).
- **Cause:** `startAutoPauseChecker` uses only `lastStepAt`. It ignores whether the step listener is registered and ignores GPS movement. Auto-resume is triggered only by steps.
- **Impact:** every user who declines the activity permission gets a broken GPS walk.
- **Fix:** disable step-based auto-pause when there is no step listener (or use GPS movement instead).

**M4 [Major]: users who deny Physical activity are never asked for Notifications, so the walk notification and buddy pushes are silently hidden**
- **Evidence:** `POST_NOTIFICATIONS granted=false` and it was never prompted. The FGS runs (`isForeground=true`, id 1001), but the shade shows no Mashy notification.
- **Cause:** the Home prompt requires `todayPermissionState == NONE`. While the «Step counting stopped» card is shown, the notification prompt never appears. The walk start doesn't ask either.

**m1 [Minor→Major for trust]: calories disagree between screens on a GPS walk**
- During the walk: «0 kcal» at 0.71 km (shot 07).
- Summary and Today: «40 kcal» (shot 08).
- This is earlier finding F5, fixed only on the summary.

**m2 [Minor]: Me header shows «0 walks» next to XP that includes the walk**
- What's on screen: «0.71 km total · 0 walks» with 121 XP, which is 71 for km + 50 for the walk.
- When it happens: on reaching Me straight after a walk, or via Back from the live walk (reproduced 3 times). It is correct after Today → Me (shot 09).
- The DB row qualifies for the count (`gpsKm` 0.71).

**m3 [Minor]: the Health Connect offer contradicts the denial just made**
- When it appears: right after «Don't allow» for Physical activity.
- What it says: «…and Mashy will keep counting your steps either way» (shot 03).

**m4 [Minor]: Today shows two contradictory cards on a phone with no step sensor**
- One says «Step counting stopped — Open app settings»; the other says «No step sensor on this phone».
- Granting the permission can't help on that phone (shot 04).
- The pre-start screen also says distance «will be estimated from your steps» when there are no steps.

**m5 [Minor]: onboarding rejects an under-13 birth year (2015) with «Enter a valid birth year»**
- The real reason is the 13+ rule (shot 11).

**m6 [Minor]: «Last backup: 16 Dec 04:52» is updated even though the share was never completed**
- The emulator has no share target: «No apps can perform this action» (shot 14).
- The file only exists in the app cache.

**m7 [Minor]: Buddy list distance «≈ 0 km» versus the chat header «about 1.0 km from you» for the same request**
- Shots 15–16.

**m8 [Minor]: after joining the ranking, the card title still says «Join the ranking»**
- Only the button changes to «Leave» (shot 13).

**m9 [Minor]: landscape live walk hides the timer and stats, and the «Add contact» chip under SOS is clipped**
- Shot 12.

**m10 [Minor]: the buddy live walk on a 914 dp screen pushes the big timer below the fold**
- The live-location card fills the top.

**m11 [Minor]: the chat header's relative time is stale**
- It said «2 minutes ago» for a request created about 5 min earlier.
- It updated only after reopening («8 minutes»).

### Cosmetic

- Create-account shows both «Create your account» and «Create account» headings.
- The soft keyboard hides the submit button on the sign-up form; you have to scroll or press ✓.
- Arabic copy:
  - «13» is in Western digits while the rest uses Arabic-Indic digits.
  - Some MSA mixed with Egyptian: «لم تشترك في أي تحدٍّ بعد», «البريد الإلكتروني» next to «الإيميل».
  - Latin comma in «١٦ ديسمبر ٢٠٢٦, ٠٤:٥٢».
- Greeting: «Good evening» from 00:00 to 04:59.
- Onboarding gender chips show a red outline around the pill (a double border).

### Could not verify on this emulator

- **Map tiles:** «Map unavailable» everywhere, because the sandbox has no internet.
- **Real Firebase backend and Google Sign-In** from a Play-signed build.
- **Push delivery (FCM).**
- **Real GPS quality and the speed filter:** injected fixes were accepted at an unrealistic pace.
- **Step counter:** the emulator has none, so the M1 scenario and counting were code-reviewed only.
- **Health Connect:** not installed.
- **SOS SMS.**
- **A real midnight rollover.**
- **Exact-APK offline banners inside Buddy:** the QA overlay forces online.
- **Two real phones.**
- **Android backup/restore end to end:** only the rules were checked, in the APK.

### Evidence: stability

- `logcat -b crash`: no Mashy entries.
- `dumpsys dropbox`: 0 `data_app_crash`, and no `data_app_anr` for Mashy.
- All 2026-12-16 ANR files under `/data/anr` belong to system or Google processes (launcher, telephony, IME, and so on) during the CPU-starved install.

---

## Must fix (FAIL items)

1. **M1:** re-baseline the step counter when a live walk registers the listener while background counting wasn't running. Add unit tests for the stale-baseline, import-guard and date-year rules.
2. **M3:** don't auto-pause on missing steps when no step listener is active. Use GPS movement, or disable auto-pause.
3. **M2:** fix the first-run language chip (English can't be re-selected). Stop a focused chip from taking the Enter key that submits the form.
4. **M4:** offer the notification permission even when the activity permission was denied, for example at walk start.

Recommended (non-blocking): m1 (show live calories from GPS km), m2, m3, m4, m5, m6.
