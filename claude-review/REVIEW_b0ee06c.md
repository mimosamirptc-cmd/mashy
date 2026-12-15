# Claude review: b0ee06c (play/final), independent, no code edits

**Code fixes: PASS.** Every code item from the b8fe005 Play list is resolved, with no regressions.
**Play readiness: BLOCK.** The blockers are Mahmoud-only actions and decisions plus the contact email; none are code changes.
**Hosting: NOT deployed.** Both pages contain the `[TODO-CONTACT-EMAIL]` placeholder and explicitly tell the reader not to publish them as final. Separately, this environment has no Firebase credentials.

## Commit and what it actually changes

- **Commit:** b0ee06c0fc4f254046b550d95dbf5820e7da101d, contained in origin/play/final. It is one commit after b8fe005.
- **Unchanged since b8fe005:** `firestore.rules` (sha256 prefix `950b3572a510e260`, same as ce85e18) and `push-worker/`.

What it changes:

1. **In-app privacy link:** a "Privacy policy (web)" button in the Privacy dialog (`ProfileScreen`) opens `PRIVACY_POLICY_URL`.
2. **Friend-added disclosure:** PRIVACY_POLICY.md and `public/privacy` now say that adding a friend notifies them (first name only, if their Friends notifications are on). The push list now includes friend-added and partner-ended. The recipient side honours `NotificationPrefs.FRIENDS` and skips the notification if they have blocked the sender.
3. **Esri/OSM removed:** the dead tile code (RouteMap −860 lines), the 4 BuildConfig tile and attribution fields, and RouteMapTest (−18 tests, hence 533 unit tests). No `arcgisonline` or `tile.openstreetmap` references remain in `app/src`.
4. **Partner listener restart:** the repository now `close(error)`s the flow, and the panel retries with backoff from 2 s to 30 s while sharing, the window is open, there is no block and the request isn't terminal. It clears `publishError` on success.
5. **Finished walk chat is read-only:** for COMPLETED, CANCELLED or EXPIRED requests the input and actions are locked, with a «finished» banner.
6. M2/M3/M4 tweaks: Nav, LiveWalkContent, CaloriesCard and strings.

## Tests (all against b0ee06c)

| Suite | Result |
|---|---|
| Unit tests | 533/533 pass (551 − 18 deleted RouteMapTest) |
| Lint | 0 errors |
| push-worker | 33/33 pass (4 files) |

Rules tests were run **serially**: one file per emulator run, `--test-concurrency=1`, 300 s timeout each. Nothing hung.

| File | Result |
|---|---|
| rules.test.mjs | 36/36 |
| rules_extra_final2.test.mjs | 19/19 |
| rules_live_inbox.test.mjs | 11/11 |
| mutual (Claude) | 6/6 |
| rules_blockfix_ce85e18 (Claude) | 15/15 |
| rules_live_6ffa4bb (Claude) | 18/20. The 2 failures are the GAP tests asserting stale reads are allowed; they stay closed. |

## b8fe005 Play must-fix items

| Item | Status |
|---|---|
| In-app privacy-policy link | **Resolved** |
| Friend-added notification disclosure | **Resolved** (policy, web page and recipient opt-out) |
| Old Esri/OSM code | **Resolved** |
| Partner not reappearing | **Resolved** (listener restart with backoff) |
| Support email and web pages | **Open.** `[TODO-CONTACT-EMAIL]` is still in `public/index.html`, `public/privacy/index.html`, `public/delete-account/index.html` and PRIVACY_POLICY.md. The delete page has **no working way to request deletion** without the app. That fails Play's web-deletion requirement, so this blocks Hosting. Mahmoud must supply the address; Claude did not invent or change one. |
| Automatic deletion / TTL | **Open (decision).** No TTL. The wording honestly says TTL is «not enabled yet». Mahmoud decides TTL/Blaze, or keeps the honest wording and answers Data safety to match. |
| Auto-route / background location | **Open (decision).** Still on by default (`KEY_ENABLED, true`). Either file the Play background-location declaration and video, or default it off in the Play build. |
| Signing / Google Sign-In | **Repo side ready** (release buildType, R8, signing from `MASHY_RELEASE_*` env vars). Still Mahmoud's: upload key, Play App Signing, SHA fingerprints in Firebase, and a Sign-In test from a Play install. |

No regressions in live location (rules unchanged and re-tested), the direct inbox and push (worker unchanged), block and report, account deletion, or walk flows.

## Hosting deployment: not done

- **Content blocker:** all three pages show the `[TODO-CONTACT-EMAIL]` placeholder with the text «do not publish this page as final until the placeholder is replaced», and the delete page lacks a real contact route. Per instructions, the email was not changed.
- **Environment:** `firebase login:list` reports «No authorized accounts», no service-account or token is present, and Claude must not ask for credentials. So the deploy could not run from here even without the content blocker.
- **Hosting config at b0ee06c:** `firebase.json` → `hosting.public: "public"`, `cleanUrls: true`, `trailingSlash: false`, headers nosniff, no-referrer, Cache-Control 1h. Files: `public/index.html`, `public/privacy/index.html`, `public/delete-account/index.html`.
- **Steps for Mahmoud after the email is filled in:**
  1. Replace every `[TODO-CONTACT-EMAIL]` (and the «todo» notice blocks) in the 3 pages and PRIVACY_POLICY.md, as a commit.
  2. From the repo at that commit, run `firebase deploy --only hosting --project mashy1`.
  3. Verify that https://mashy1.web.app/privacy and https://mashy1.web.app/delete-account (also `mashy1.firebaseapp.com`) return 200, show the right titles and the real email, and contain no «TODO».

## Remaining Play blockers

**Code blockers:** none.

**Content (needs Mahmoud's email):** the contact email in the 3 pages and the policy, then deploy Hosting.

**Mahmoud-only actions and decisions:**

1. Publish `firestore.rules` (b0ee06c = ce85e18) to mashy1. Not verified as done.
2. Deploy the push Worker (unchanged since ce85e18). Not verified as done.
3. Install the same b0ee06c build on both test phones.
4. Decide on TTL, or keep the honest wording plus matching Data safety answers.
5. Auto-route: background-location declaration and video, or default it off in the Play build.
6. Upload key, Play App Signing, SHA fingerprints to Firebase, `google-services.json` if changed, and a Google Sign-In test from a Play install.
7. Play Console: privacy and deletion URLs, Data safety, Health apps + Health Connect, FGS declaration and video, target audience 13+ with UGC/safety, content rating.
8. Closed test with at least 12 testers for 14 continuous days.

**Non-blocking:**
- Stranger DMs are possible to anyone in the recent-50 list.
- versionCode is still 1.
