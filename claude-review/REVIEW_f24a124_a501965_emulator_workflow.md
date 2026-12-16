# Claude review: f24a124 UX fixes, a501965 emulator tests and the emulator-smoke workflow

No app or test code was changed and nothing was published or deployed.

## Verdict: FAIL

1. **The a501965 emulator tests do not compile.** `compileDebugAndroidTestKotlin` fails with 192 errors, so not a single instrumented test can run (locally or in CI).
2. **The emulator-smoke workflow could not be dispatched.** GitHub allows a manual dispatch only for workflows that exist on the default branch (`main`), and auto mode blocked pushing the file to `play/final`. It is on `claude/emulator-smoke`, and a dispatch there returns HTTP 404. Even once it can be dispatched, it will fail at the "Build app and test APKs" step until item 1 is fixed.
3. **The f24a124 UX fixes are mostly correct.** Unit tests pass 539/539 and lint shows 0 errors. A few fixes are partial (see below). None of the four majors from the ed04673 report (M1–M4) are addressed.

## 1. Commits

`origin/play/final` HEAD = **`a5019651351f4db9d4c1030fbd69f8fa8c7635bc`** (a501965 **is** the current HEAD). There are four commits since ed04673, all on `play/final` only:

| # | Commit | Parent | Content |
|---|---|---|---|
| 1 | `bae23b6cd99cbb0d53a112b5426f9d7abc1b9cc7` | ed04673 | "Free emulator smoke/UX test workflow and instrumented journey". It actually contains most of the UX-fix code (Buddy/Chat/Leaderboard/LiveLocation/Meetup, AcceptGuard/StartTogether policies, LiveSharingNotifier) plus the first EmulatorSmokeTest. **It adds no workflow file.** |
| 2 | `ae54f57bb07849765daf9d51cd11d3d6512440d0` | bae23b6 | "UX major fixes" (the list of 16 claims) |
| 3 | `f24a124a8d870c394848a62d1425031d539f8870` | ae54f57 | Compile fix (accept order, completed-dismiss placement), BuddyScreen only |
| 4 | `a5019651351f4db9d4c1030fbd69f8fa8c7635bc` | f24a124 | EmulatorSmokeTest rewrite, EmulatorTestSupport, EmulatorUxTest, bottom-bar `testTag`s. Despite the title "restore free emulator workflow", **it adds no workflow file.** |

## 2. f24a124 UX fixes (diff ed04673..f24a124, about 2,200 lines)

| Claim | Verdict | Notes |
|---|---|---|
| Forgot password | ✅ | `sendPasswordResetEmail`. The message is the same whether or not the account exists (USER_NOT_FOUND gives the same text). It has a timeout and is shown in sign-in mode only. Minor: "reset sent" stays visible after the email is edited. |
| Start gating | ✅ | `StartTogetherPolicy`: a PLANNED walk is startable from 30 min before its slot until the end plus 30 min; on the meetup map, a known distance over 500 m blocks the start. Applied in Chat, Buddy and Meetup, with an explanation. JVM-tested. |
| Accept guards | ✅ with a caveat | `AcceptGuardPolicy` uses my requests merged from the creator and accepter queries, so it works in both directions. Accepting a request that cancels my own open request now asks for confirmation. **Caveat:** an ACCEPTED Walk Now walk blocks new accepts with **no time limit** (counts "until it leaves ACCEPTED"). If a partner disappears and nobody cancels or finishes, every future accept is refused as "booked". Suggest a cap, for example the expiry time plus a few hours. |
| Search back confirm | ✅ | Back during an OPEN search asks for cancel confirmation, then leaves. |
| Block consistency | ✅ | Blocking from an incoming request, the walker list or the chat cancels ACCEPTED/OPEN shared walks (participants are allowed to cancel ACCEPTED→CANCELLED by the rules). The block message now says so. |
| Walk-chat unread | ✅ with notes | Read markers are per account and the Buddy badge includes walk chats. Notes: (a) the badge in `Nav` loads the blocked list once per uid, so someone blocked later can still cause a badge until restart; (b) "unread" compares the sender's **device clock** (`message.time`), so a sender whose clock is behind may never show as unread; (c) Nav and Buddy each listen to every accepted chat's whole message list (fine at a few chats). |
| Chat before accept | ✅ | Messaging is locked while the request is OPEN. Cosmetic: `chat_not_accepted_yet` is used for **both** the title and the body, so the same sentence appears twice. |
| Ranking server state | ✅ | The joined state comes from the server row (`observeOwnLeaderboardRow`); the local pref is just a mirror. There are a joined card with Leave, plus loading and error/retry states. This also fixes my earlier note m8 (the title said "Join" after joining). |
| Live-location honesty | ✅ | It says "sharing" only after the first fix is published. The ongoing notification has a **Stop** action (explicit, non-exported receiver, plus a stop bus for the live panel). Consent is held **in memory only**, so after process death the user must tap Share again. Error messages are specific (no fix, weak GPS, network). The "I found X" prompt is hidden mid-walk. |
| Partner-end dialog | ✅ with a note | It no longer jumps to the live walk; a dialog offers Open or Later. Note: Later leaves my own live walk (GPS and the service) running with no reminder. |
| History labels | ✅ | "GPS" now shows only when the GPS km is at least the step estimate (`distanceIsGps`). A walk with GPS but no route shows "no route map" instead of "GPS off". |
| Profile/incoming actions | ✅ | The incoming-request profile sheet has Friend, Block and Report. |
| Friends all-city | ✅ | My friends come from all profiles, not only my city. |
| Completed dismiss | ✅ | Completed cards and declined incoming requests are hidden locally, per account. |
| Push / notification copy | ⚠️ partial | The Buddy note now always says acceptances and messages "alert you even when Mashy is closed", and the old open-app wording was removed. That is only true once the push Worker (549ca45 code) is deployed **and** notifications are allowed. Per ed04673 **M4**, users who deny Physical activity are never asked for notifications, so the claim is false for them. |
| Health Connect / settings copy | ✅ | "Syncs about every 6 hours" matches `HealthSyncWorker` (a 6 h periodic job). The mute switch was inverted **consistently** with its new label ("Walk-request and reminder notifications", on = not muted); the stored meaning is unchanged. Theme chips moved to the language screen. |
| Chart RTL | ⚠️ partial | Only `LineChart` (the weight chart) changed, now always left-to-right. `WeeklyGoalChart` and `PeriodBarChart` (Today 7-day, Steps, Reports) **still mirror in Arabic**. So in Arabic, the weight chart runs old→new left-to-right while the step charts run right-to-left: an inconsistency. |

**Not addressed** from the ed04673 report (still open): M1 (stale step baseline between walks), M2 (the first-run language chip can't return to English), M3 (auto-pause every ~60 s with no step source), M4 (no notification prompt after denying Physical activity).

## 3. The a501965 emulator tests

**Added:** `EmulatorTestSupport` (seeds a signed-out local profile and grants all permissions; helpers waitText, assertText, clickText, clickTab, screenshot), `EmulatorSmokeTest` (1 test) and `EmulatorUxTest` (11 tests). They cover:
- the sign-up chooser, the language toggle (**which would exercise M2**) and local email/password validation
- every tab and back-to-Today
- Today entries, ranking (signed out) and challenges
- Health detail screens; food (manual entry, search, create)
- seeded history and walk detail
- every Settings section, theme and language
- Me progress and badges
- walk pre-start, start, pause/resume, end and summary
- the Arabic tour, dark theme with font 1.3, and onboarding steps 1→2

The assertions are real: they wait for specific texts or tags and fail with `check(...)` if they don't appear, and do more than launch the app. They are signed-out only: no Buddy, chat, meetup, push or real GPS.

**Blocker: they do not compile.**
```
./gradlew --no-daemon --max-workers=1 testDebugUnitTest lintDebug assembleDebug assembleDebugAndroidTest
→ BUILD FAILED  > Task :app:compileDebugAndroidTestKotlin FAILED  (192 errors: EmulatorUxTest 165, EmulatorSmokeTest 27)
e: EmulatorSmokeTest.kt:5:33 Unresolved reference 'onAllNodes'.
e: EmulatorSmokeTest.kt:38:44 Argument type mismatch: actual type is 'ComposeTestRule', but 'ComposeContentTestRule' was expected.
```
- **Cause:** `createEmptyComposeRule()` returns `ComposeTestRule`, but every helper is an extension on `ComposeContentTestRule`. `onAllNodes` is a member function, not a top-level function you can import. `EmulatorUxTest.onboardingStepsValidationAndNavigation` also calls `setContent` on an empty rule, which that rule type doesn't support.
- **Fix (test code, for Milo):** make the helpers extensions on `ComposeTestRule` (or use `createAndroidComposeRule<ComponentActivity>()` where content is set), and remove the `onAllNodes` import (call `composeRule.onAllNodes(...)`). Also add `assembleDebugAndroidTest` to `android.yml`, so a broken androidTest can't pass CI again; today's CI never compiles androidTest.

**Risks once they compile:**
- `clickText("Create account")` clicks the first displayed match. On the email form, the **heading** "Create account" comes before the button, so the click may land on the heading and the validation `waitText` times out.
- `walkPreStartThenStartPauseEndSummary` can be interrupted by the ~60 s "Still walking?" auto-pause (M3), because the CI emulator has no step sensor.
- All permissions are pre-granted, so the denied paths (M3, M4) are never exercised.
- Font scale and theme are restored only in one test's `finally`.

## 4. Tests run (HEAD a501965)

| Command | Result |
|---|---|
| `testDebugUnitTest` | **539/539 pass** (+10 versus ed04673: AcceptGuardPolicyTest, StartTogetherPolicyTest, WalkChatReadStoreTest, FinalQaTest additions) |
| `lintDebug` | **0 errors**, 381 warnings |
| `assembleDebug` | OK (68.8 MB) |
| `assembleDebugAndroidTest` | **FAILED: 192 compile errors** (above) |
| `connectedDebugAndroidTest` | Not possible: the tests don't compile, and the sandbox emulator has no KVM. That is why the GitHub workflow was needed. |
| Rules / push-worker tests | Not run: `firestore.rules` and `push-worker/` are unchanged |

## 5. Emulator workflow

- **Before:** the repo had only `.github/workflows/android.yml` (Android CI: push/PR to `main` plus manual; unit tests, lint, assembleDebug, push-worker). There was **no emulator workflow in any commit**, despite the commit titles. `.github` is a dot-folder, so it's hidden from `ls` and most file managers but visible on GitHub.
- **Created:** `.github/workflows/emulator-smoke.yml`, on branch **`claude/emulator-smoke`**, commit **`3ce790e`** (= a501965 + this one file).
  - `on: workflow_dispatch` only; `permissions: contents: read`; no secrets; `persist-credentials: false`
  - `ubuntu-latest` (free on a public repo), `timeout-minutes: 75`, concurrency cancel
  - Actions pinned by SHA: checkout v4.2.2 `11bd719…`, setup-java v4.7.1 `c5195ef…`, gradle/actions/setup-gradle v4.4.1 `ac638b0…` (Gradle cache), android-emulator-runner v2.34.0 `1dcd009…`, upload-artifact v4.6.2 `ea165f8…`
  - JDK 17 (same as Android CI); KVM enabled through a udev rule
  - Builds the app and test APKs first (fails fast)
  - API 35 `google_apis` x86_64 pixel_6 emulator, 4 GB RAM; `connectedDebugAndroidTest -Pandroid.injected.androidTest.leaveApksInstalledAfterRun=true` (so screenshots survive)
  - Collects logcat and `emulator-screenshots/` even when tests fail, then fails the step
  - Uploads the test reports, screenshots and logcat as artifacts (`if: always()`, so on failure too)
- **Not on `play/final`:** auto mode blocked pushing to `play/final`.
- **Dispatch:** `POST /actions/workflows/emulator-smoke.yml/dispatches ref=claude/emulator-smoke` returned **404 Not Found**. The default branch is **`main`**, and GitHub registers manual-only workflows from the default branch only. **No run exists**, so there is no run ID, duration or result. I did not merge or change branches.
- **To run it (Mahmoud decides):** add just this one file to `main` (it has no push or PR trigger, so it costs nothing until someone clicks Run), then dispatch it against `claude/emulator-smoke` or `play/final`. Until the androidTest compile errors are fixed, the run will fail at "Build app and test APKs". That would be a test-code failure, not the workflow, the app or the emulator.

## 6. Publishing

`firestore.rules`, `firestore.indexes.json`, `firebase.json`, `public/**` and `push-worker/` are **unchanged** from ed04673 to a501965. **Nothing needs publishing.** The push Worker deploy (549ca45 code) is still outstanding, and the new "alerts even when closed" copy now depends on it.

## Must fix

1. **Make the androidTest sources compile** (see §3), and add `assembleDebugAndroidTest` to Android CI.
2. **Get the workflow onto `main`** (Mahmoud's decision), then run it.
3. Still open from ed04673: **M1, M2, M3, M4.**

Recommended:
- Chart direction consistent across all charts in Arabic.
- A time cap on the ACCEPTED Walk Now booking block.
- Gate the "alerts even when closed" copy on notification permission and a deployed Worker.
- Fix the duplicate "not accepted yet" text.
- Refresh the blocked list for the Nav badge.
- A reminder after "Later" on partner-end.
