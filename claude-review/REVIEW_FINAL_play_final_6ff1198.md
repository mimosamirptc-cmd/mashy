# Claude final comprehensive test: play/final @ 6ff1198 (no code edits, nothing published or deployed)

## Final verdict

**PASS for the code at 6ff1198.** There are **no code blockers.** All supported test suites pass, and the debug and release builds and the AAB build cleanly.

- **Publishing:** nothing new needs publishing to mashy1. The rules, indexes and Hosting at HEAD are identical to what is already live, as verified at publication.
- **Ship:** the app is safe to ship as a release build.
- **Play submission** is still gated by **non-code operator items** (see "Before Play submission").

## Commit tested

- **origin/play/final HEAD:** 6ff1198273759fa1d0606b74bdd7071166ef3259.
- **No commits since 6ff1198.** HEAD *is* 6ff1198, and every result below is against it.

## Test runs

| # | Command | Result |
|---|---|---|
| 1 | `./gradlew testDebugUnitTest` | **529/529 pass**, 0 skipped. This is what CI runs. |
| 2 | `./gradlew testReleaseUnitTest` | 335/529 pass, 194 fail. **Test configuration, not app defects:** 191 Compose/Robolectric tests fail with «Unable to resolve activity … ComponentActivity», because `ui-test-manifest` is a `debugImplementation` and is only merged into the debug variant. 2 Room migration tests fail with «Cannot find the schema file», because the schema assets are added only to the `debug` and `androidTest` sourceSets. 1 test (`FinalQaTest.autoRouteDefaultOnExplicitOffRespected`) asserts auto-route defaults ON, but release deliberately sets `AUTO_ROUTE_AVAILABLE=false` (hidden and forced off for Play). Every one of these passes in debug. Not a release blocker. Optional: make that one test variant-aware. |
| 3 | `./gradlew lintDebug` | **0 errors** (376 warnings, 54 info) |
| 4 | `./gradlew assembleDebug` | OK (68.7 MB, all ABIs) |
| 5 | `./gradlew assembleDebugAndroidTest` | OK (compiles). **Not executed** (see "Could not verify"). |
| 6 | `./gradlew bundleRelease assembleRelease` | **OK with R8.** AAB 28.2 MB, APK 51.3 MB. Both are **unsigned**: no `MASHY_RELEASE_*` upload-key env vars here, which is expected (Mahmoud signs). |
| 7 | Release manifest (`aapt2`) | Package `com.mashy.walkers`, versionCode 1 / 1.0.0, compile and target SDK 36, not debuggable. **No SEND_SMS, no ACCESS_BACKGROUND_LOCATION.** FGS types health and location. `dataExtractionRules` and `fullBackupContent` present. Exported components are the launcher activity, the two Health Connect rationale and usage activities, the BootReceiver (which checks `ACTION_BOOT_COMPLETED`) and standard library components. |
| 8 | 16 KB pages | arm64 `.so` (maplibre, graphics.path, datastore) have LOAD alignment 0x4000, and `zipalign -c -P 16` passes. |
| 9 | Firestore rules, **serial** | One file per `firebase emulators:exec`, `--test-concurrency=1`, 420 s timeout each. Nothing hung. Live rules sha256 prefix `9b14529e6935306a`. Results in the next table. |
| 10 | `cd push-worker && npm test` | **34/34 pass** (4 files) |
| 11 | `cd push-worker && npm run typecheck` | **OK** (exit 0) |

Rules test results (run 9):

| File | Result |
|---|---|
| rules.test.mjs | 37/37 |
| rules_extra_final2.test.mjs | 19/19 |
| rules_live_inbox.test.mjs | 21/21 |
| mutual (Claude) | 6/6 |
| blockfix (Claude) | 15/15 |
| ratings (Claude) | 21/21 |
| leaderboard (Claude) | 11/11 |
| live_6ffa4bb (Claude) | 18/20: the 2 failures are inverse GAP tests asserting stale location reads; those reads correctly stay denied |
| mute (Claude) | 5/6: the 1 failure is my probe of a prefs-only write with no token doc; it is denied by design and harmless |

The 3 «failures» are expected. **No real rules failures.**

The repo has no other test suites. `firestore-tests` holds 3 files; the push-worker has 4.

## Publishing status (6ff1198 vs live)

| Item | Status |
|---|---|
| firestore.rules | Identical to 549ca45, which is **live** (sha256 `9b14529e…28883`, verified at publish). No publish needed. |
| firestore.indexes.json | Identical to 2820e6e, which is **live** (all indexes READY). No publish needed. |
| firebase.json, public/** | Identical to 549ca45 Hosting, which is **live** (hashes verified). No publish needed. |
| push-worker | Identical to 549ca45. **Not verified as deployed.** The last record says the 549ca45 Worker was «unblocked for a separate deploy». It is **safe to deploy** (rules are live) and should be deployed **before** the 6ff1198 app goes out. |

## Release-blocker review (whole state)

- **Auth and rules:**
  - Owner-only profiles, private and friends data.
  - Block-aware chat, DMs, live location and ratings.
  - Live location reads are fresh-only and on ACCEPTED requests only, with no list queries.
  - Ratings are deletable and reportable; reports can't be read by clients.
  - The leaderboard is opt-in and owner-write.
  - Mute fields are boolean-only.
  - Tests cover all of these (above).
- **Secrets:** no private keys or secrets in the repo; the Worker test key is generated at runtime. `app/keystore/debug.keystore` is committed, but it is debug-only, and release signs with an external upload key.
- **Logging:** no token, email, phone or location values are logged; only uids and exceptions.
- **No debug leftovers in main:** no cleartext config, emulator hooks or StrictMode. The design catalog isn't navigable.
- **Push:**
  - Both chat events skip muted recipients.
  - Bodies are generic.
  - Senders and participants are verified, and blocks are honoured.
  - Other events are data-only and filtered on the device.
- **Walk and location:**
  - Pre-start creates no session until Start, and permission grants don't start tracking.
  - Buddy entries create the session first, and duplicate starts are guarded.
  - The midnight refresh re-posts the same ongoing notification silently, at Cairo midnight, and is rescheduled on service restart.
  - In release, auto-route is hidden and forced off.
- **Offline:** solo walks and history are local. Cloud features fail with messages and no crash, as covered in earlier reviews and tests.
- **Hosting:** live pages match HEAD and contain the ratings, ranking and notification-preference disclosures.

## Blockers

**Code blockers: none.**

### Before Play submission (operator / Mahmoud, not code)

1. **Contact email:** replace `[TODO-CONTACT-EMAIL]` in `public/*` and PRIVACY_POLICY (a small commit), then redeploy Hosting. Don't enter the delete URL in Play until then.
2. **Deploy the push Worker** from 549ca45 / HEAD, if not already done, before releasing the app.
3. **Signing:**
   - Upload key and Play App Signing.
   - Add the app-signing and upload SHA-1/SHA-256 to Firebase.
   - Test Google Sign-In from a Play install.
4. **Play Console forms:** Data safety, Health apps + Health Connect, the FGS declaration with video (health = user-enabled counting; location = user-started live walk only, because auto-route is off in release), target audience 13+ with the UGC/safety answers, and content rating.
5. **TTL decision:** enable TTL, or keep the honest «not enabled yet» wording and answer Data safety to match.
6. **Closed test:** at least 12 testers for 14 continuous days.

## Non-blocking notes

- **Policy over-discloses auto-route.** PRIVACY_POLICY and `/privacy` describe auto-route as «on by default» with background GPS, but the Play release has it hidden and off. Over-disclosure isn't a violation, but adding «not available in the Play version» would align it with Data safety and the FGS declaration.
- **Release-variant unit tests** fail for configuration reasons, as explained above. Make `FinalQaTest`'s auto-route test variant-aware if release tests are ever run.
- **Android backup includes the Room database** (walks, health data, contacts); only `mashy_prefs` is excluded. This is disclosed in the policy. Consider excluding health data if wanted.
- **The midnight refresh can be late in deep sleep,** and clock or timezone changes aren't observed. **«GPS was off»** wording can be inaccurate. **Pre-start** doesn't detect a Quick Settings location toggle until resume. **Buddy-tab ratings reads** are still eager (up to about 2,500 per load). **Stranger DMs** are possible within the recent-50 list. **Leaderboard** names are free text and steps self-reported. **The leaderboard opt-in** is device-local. All of these were noted before and are non-blocking.
- **versionCode 1** is fine for the first upload; bump it for every later upload.

## Could not verify (manual or on-device still needed)

- **Instrumented tests** (`app/src/androidTest`, 2 files) were compiled but **not run**. The sandbox emulator repeatedly crashed (system_server watchdog) in earlier sessions, so on-device execution was not attempted.
- **Full on-device two-phone flows on this exact build:** Walk Now, chat, push delivery, mute, meetup map, proximity, ratings, ranking, pre-start, and the midnight notification refresh across a real midnight.
- **Map tiles** (OpenFreeMap), a **real SOS SMS**, **Health Connect** on a real phone, and **Google Sign-In** from a Play-signed build.
- **Which push Worker version is live.**
