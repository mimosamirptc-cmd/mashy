# Claude re-review 1182502: manual-pause distance (emulator rerun)

No code was changed. Nothing was published, deployed or merged, and **`main` was not touched**. Evidence is in `claude-review/shots_1182502/`.

## Verdict: PASS for the manual-pause distance blocker. Fixed in 1182502, and this commit adds no blocker regression.

**What I saw on the emulator:**
- About **109 m walked while manually paused added 0 m**. Distance stayed 155.7 m while paused, and stayed 155.7 m right after Resume.
- The saved route has a **segment break** at each manual resume.
- Distance and calories on the summary match the live screen; paused time is excluded.
- Auto-pause, auto-resume and its banner still work.
- `EmulatorSmokeTest` passes.

**One new Major (pre-existing since 0345fe5, not from this diff) in the same resume path.** On a GPS-only walk, **tapping Resume after a manual pause longer than about a minute auto-pauses the walk again within ~4 s** («Still walking? … no movement was counted»). «Yes, keep walking» does the same within ~10 s when standing. The first **~15–30 m walked after resuming is not recorded** until auto-resume kicks in (155.7 m → 155.7 m after 3 fixes, then +31 m for ~62 m walked).
- **Cause:** a manual resume (`TrackingService.resumeSession`) resets `lastStepAt` but **not `lastGpsMovementAt`**. The GPS-only auto-pause check therefore still sees «no movement since before the pause».
- **Fix:** set `lastGpsMovementAt = now` (and `lastSeenGpsKm`) on every manual or «Yes» resume.
- I rate this **Major and recommend fixing it before release.** It does not reopen the blocker that was asked about.

---

## Part 1: code review

### Commit
- **Full hash:** `11825029f7129baa2f5ec778ab6295d1ab7570e4`
- **Branch:** on `origin/play/final` only.
- **HEAD:** it **is** the current HEAD, with no later commits.
- **Parent:** `d89ea53e28d501801a4fcaf82bc968f78a4d30de`, a single commit.
- **Size:** 25 files, +1036/−208.
- **Server-side files:** none changed.

### The fix (data/RouteSegments.kt, Repository.kt)

- **Route format:** `routeJson` may now contain empty entries `[]` as **segment breaks**.
  - `setLivePaused(false)` appends a break **only when the pause was manual** (`!s.pausedByAuto`), in the same write that banks the paused time.
  - `RouteSegments.appendBreak` skips when the route is empty or already ends with a break.
- **Distance:** `addGpsPoint` now ignores points while `s.paused` (a second guard besides the service). It uses `RouteSegments.appendPoint`, which **adds distance only from a previous point in the same segment**. The first point after a break adds 0 km. ✅ This fixes the d89ea53 blocker at its root.
- **Auto pause (deliberate):** no break, so movement across an auto-pause gap is still credited when it auto-resumes. That's the documented choice.
- **Pause flag:** `setLivePaused` no longer lets a stale auto-pause call relabel a **manual** pause as auto (`flagRepair = s.pausedByAuto && !auto`). Pressing Pause during an auto-pause still turns it into a manual pause. ✅
- **Drawing and measuring use segments everywhere:**
  - RouteMap and the live map draw a FeatureCollection of one line per segment (no line across the gap);
  - History card and detail, Community post map, LiveLocationPanel and Features `walkRouteSegments` use segments;
  - `HealthMath.elevationGainM` resets its altitude baseline at a break;
  - `decodePoints`/`decodePointsWithAlt` skip `[]`.

  Old routes with no `[]` decode as one segment, unchanged. Backup carries `routeJson` verbatim, so breaks survive export and import.
- **Tests:** `RouteSegmentsTest` (238 lines) and HealthMathTest additions.

**Knock-on effects (code and device):**
- **Total distance and saved summary:** the per-segment sum equals the stored `gpsKm` (412.7 m both ways).
- **Pace:** time ÷ distance, so not inflated any more.
- **Calories:** `kcalForWalk` uses the same `gpsKm`, so live = summary (23 = 23).
- **Active time:** `totalPausedMs` banked as before.
- **Route drawing:** a separate line per segment in code. The map tiles can't load here, so I **couldn't see** the drawn line.

### Other changes in the diff

| Change | Verdict |
|---|---|
| No step sensor: the activity prompt counts as resolved; the Today «Step counting off / Allow» card is hidden | ✅ Seen: Today shows only «No step sensor» (shot 01). Fixes the contradictory cards. |
| Distance label «Distance» (not «Estimated») when there's no sensor; new «no steps + GPS off/denied/error» wording; separate timer-only text for no sensor | ✅ Code; strings in en and ar |
| Today live card: «Open walk» when running, «Resume walk» only when paused; «%2$s **km**» | ✅ Code (fixes the d89ea53 minor) |
| Walk Now card push note gated on notification permission (`WalkNowContent` + `WalkNowSearchScreen`) | ✅ Code (fixes the d89ea53 minor) |
| Booked accept error stays until the conflict clears, and refreshes | ✅ Code (fixes the transient booked error) |
| EmulatorTestSupport: `clearTestState()` (discards the live walk, stops the service, clears walks/steps/food/water), `waitToday()`, content-description clicks for Pause/Resume | ✅ The right fixes for the d89ea53 test problems |

**Items fixed earlier, re-checked at diff level:**
- Not touched: TrackingService, StepPolicies, AcceptGuard, Charts, `LocalizedActivityContext`/SOS hand-off.
- MainActivity only gained the no-sensor prompt rule. The localized context and permission plumbing are unchanged.
- M1, M2, M4, chart direction, the stuck accepted walk, the launch crash, SOS and the M3 banner are **not reopened**.
- On the device: first launch, Today, Walk, the notification prompt plumbing and the live walk all worked with no crash. `EmulatorSmokeTest` (language both ways) passes.

### Tests

| Command | Result |
|---|---|
| `./gradlew --no-daemon --max-workers=1 -Pkotlin.compiler.execution.strategy=in-process testDebugUnitTest` | **567/567 pass** (+15: RouteSegmentsTest, HealthMathTest) |
| `… lintDebug assembleDebug assembleDebugAndroidTest` | BUILD SUCCESSFUL. Lint **0 errors**, 383 warnings. Instrumented tests compile. |
| `am instrument … EmulatorSmokeTest` | **OK (1 test)** |
| `am instrument … EmulatorUxTest,EmulatorOnboardingTest`, run 1 | Stopped at test 2: **process crashed** with `ArrayIndexOutOfBoundsException` in Compose `SlotTable` while **destroying** MainActivity at the end of `walkPreStartThenStartPauseEndSummary` (`Unable to destroy activity … CompositionImpl.dispose`). |
| Same test alone | **OK** |
| `darkThemeAndLargeFontScale` + walk test together (the run-1 order) | **OK (2)** |
| Manual font-scale 1.3 ↔ 1.0 and Back while the app runs | No crash |
| Full suite, run 2 | **6/11 pass, no crash.** Failures are 2× `RootViewWithoutFocusException` / «Activity has been destroyed» on `Espresso.pressBack` (`back()` at EmulatorUxTest:51/90/306) and 2× 25 s timeouts (Health «Last 7 nights», «Add food») |

**What the failures mean:**
- **The run-2 failures are test and emulator timing.** Espresso's 10 s window-focus wait and the 25 s waits fail on a software-CPU emulator. None of the failing steps showed an app error, and the same screens work by hand.
- **The run-1 Compose crash is an app-process crash but intermittent.** It happened once and not in 3 reruns, and it was during activity teardown. I can't tell whether it's an app bug (for example state changed during dispose) or emulator timing. Treat it as **an item to watch**; it isn't proven an app defect. Run the suite on CI (KVM) to settle it.

### Publishing

Rules, indexes, firebase.json, `public/**` and push-worker are unchanged. **Nothing to publish or deploy.** The push Worker deploy (549ca45 code) is still outstanding.

---

## Part 2: emulator rerun

**Setup:**
- APK `mashy-1182502-debug.apk` from **1182502**, debug build type, com.mashy.walkers **1.0.0 / versionCode 1**, SHA-256 `146e6b74…a714`.
- Test APK `2562546c…a714`.
- Emulator: API 33 Google APIs x86_64, 1080×2400, software CPU.

**Install path:** upgrade over the d89ea53 install (it launched with no crash), then `pm clear` for a clean state.
- Profile seeded as onboarded via the local DB.
- Location and notifications granted; **Physical activity not granted**; no step sensor. So this is a GPS-only walk.
- GPS injected at ~1.55 m/s, about 7.8 m per fix every 5 s.

### Manual pause (the d89ea53 scenario)

Columns are `paused \| pausedByAuto \| gps m \| walk age s \| banked paused s`.

| Time | Step | DB state |
|---|---|---|
| 12:48:56 | Moved 20 fixes (~155 m) | `0\|0\|155.7\|140\|0` |
| 12:49:30 | Before pause | `0\|0\|155.7\|174\|0` (shot 03 not kept; blank capture) |
| 12:50:05 | **Tapped Pause (manual)** | `1\|0\|155.7\|209\|0` |
| 12:51:17 | **Moved 14 fixes (~109 m) while paused** | `1\|0\|155.7\|281\|0`: stays paused, **distance does not grow** (shot 04) |
| 12:52:00 | **Tapped Resume** | `1\|1\|155.7\|324\|114`: resumed (114 s banked), then **immediately auto-paused** (the Major above) |
| 12:52:07 / 12:52:13 | 1st / 2nd fix after resume | `…155.7…`: **no jump** from the paused movement |
| 12:52:45 | +6 more fixes | `0\|0\|186.8\|369\|129`: auto-resumed, +31 m. Route `breaks at [11]` |
| 12:57:12 → 12:58:28 | Second manual pause; moved ~109 m while paused | `1\|0\|334.9\|636\|188` → `1\|0\|334.9\|712\|188`: no growth (shot 06) |
| 12:58:49 | Resume tap +4 s | `1\|1\|334.9\|733\|285`: **auto-paused again** with «Still walking? … no movement…» (shots 07–08, strip) |
| 12:59:34 / 12:59:40 | 1st / 2nd fix | still 334.9: **no paused distance credited** |
| 13:00:12 | +6 fixes | `0\|0\|366.0\|816\|339` (+31 m for ~62 m walked) |
| 13:04 | Standing, then «Yes, keep walking» | `0\|0` at +2 s → `1\|1` at +10 s: **re-auto-paused** (shot 10) |
| End | Live: 0.41 km, 23 kcal, 10:02 | Summary: **0.41 km, 10:20, 23 kcal** (shot 12) |
| End | Saved walk | `durationSec 620` vs wall 1254 s (paused time excluded). `gpsKm 412.7` = segment-aware re-sum 412.7. `routeJson` 28 entries, **breaks at [11, 22]** (the two manual resumes). The auto-resume added no break, as designed. |

- **Paused movement not credited:** ✅ twice, 109 m each time.
- **No auto-resume during a manual pause:** ✅
- **No jump on resume:** ✅
- **Summary = live, paused time excluded:** ✅
- **Route drawn across the gap:** the code draws separate segments and the saved route has `[]` at the gap, but **I couldn't see the drawn line** because map tiles don't load here.
- **Distance from the resume point:** ❌ **not normal.** The first ~15–30 m after Resume is dropped by the immediate auto-pause (Major above).

### Auto-pause cycle (no regression)

- **Pauses when still:** after the moving phase, standing ~60 s auto-paused with the correct banner («…no movement was counted…», «Auto-paused» chip).
- **Resumes on movement:** moving auto-resumed after ~3–4 fixes (~23–31 m), with **no route break**, by design.
- **Auto-pause movement is credited:** in one sequence, ~109 m walked during an auto-pause was credited on auto-resume (186.8 → 296.0), as designed.
- **No double counting:** the stored `gpsKm` equals the segment-aware sum of the saved route.

### Findings

| Sev | New / old | Finding | Repro | Expected / actual | Where |
|---|---|---|---|---|---|
| **Major** | Found now; pre-existing since 0345fe5 | Manual Resume and «Yes, keep walking» on a GPS-only walk re-auto-pause within ~4–10 s; the first ~15–30 m after resuming is lost | Activity denied, GPS walk → Pause ≥ 60 s → Resume → walk | Expected: stays live and counts from the resume point. Actual: «Still walking?» + Auto-paused; distance frozen until auto-resume | `TrackingService.resumeSession` (~line 1214) doesn't reset `lastGpsMovementAt` / `lastSeenGpsKm`; auto-pause check ~2056–2070 |
| Watch | New (observed once) | Intermittent Compose `SlotTable` AIOOBE crash while destroying MainActivity in an instrumented run | Full `EmulatorUxTest` run 1 | Not reproduced in 3 reruns or by hand | Compose dispose; CI run needed |
| Minor | Old | A brand-new user sees «A new level ladder is here — your level was recalculated» on Today | Fresh install → onboard → Today | Should only show to upgraded users (shot 01) | Today |
| Minor (test) | — | `EmulatorUxTest` 6/11 on this emulator: Espresso back focus waits and 25 s timeouts | Run the suite on a software-CPU emulator | Needs CI/KVM, or more tolerant waits | `EmulatorTestSupport.back`, waits |

**Non-blockers from d89ea53:**
- **Now fixed in code:** the Walk Now push note gate, the contradictory no-sensor cards (also seen on the device), «Resume walk» → «Open walk», «0.00 km», the transient booked error, and the `EmulatorUxTest` Pause click and isolation.
- **Still open (unchanged code):** m5 (under-13 message), m6 («last backup» claim), m9–m11 (landscape, buddy timer below the fold, stale relative time).

### Could not verify, and why

- **The drawn route line** across the pause gap: map tiles don't load in the sandbox.
- **Step-sensor behaviour:** M1, and a step-based walk's pause/resume.
- **Real-phone GPS drift.**
- **Real SMS/WhatsApp delivery:** not exercised this run; SOS code is unchanged.
- **Push between two phones, and Google Sign-In** from a Play-signed build.
- **A real midnight rollover.**
- **A CI (KVM) instrumented run:** the workflow isn't on `main`.

---

## Must fix

**Blocker:** none. The manual-pause distance blocker is fixed.

**Fix before release (Major):** on a manual resume and on «Yes, keep walking», reset the GPS-movement idle clock (`lastGpsMovementAt`, `lastSeenGpsKm`) so a GPS-only walk doesn't immediately auto-pause again and lose the first metres.

**Non-blocking:**
- Investigate the intermittent Compose dispose crash on CI.
- The level-ladder notice for new users.
- `EmulatorUxTest` timing tolerance.
- m5, m6, m9–m11.

**Separate note:** `emulator-smoke.yml` is still only on `claude/emulator-smoke`, so it can't be dispatched. Per Mahmoud, `main` was not touched. The instrumented tests were run locally instead.
