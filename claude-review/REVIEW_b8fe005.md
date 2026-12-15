# Claude final review: b8fe005 (play/final), independent, no code edits, nothing published or deployed

**Two-phone test verdict: PASS.** Preconditions are listed below.
**Play submission: not yet.** The remaining must-fix items are listed below.

## Commit and what it actually changes

- **Commit:** b8fe005382db392348bdbcc0023c99414df7e507, contained in origin/play/final. It is one commit after ce85e18.
- **2 files changed**, +32/−3. **`firestore.rules` is unchanged** since ce85e18 (sha256 prefix `950b3572a510e260`).

1. **`firestore-tests/rules_live_inbox.test.mjs`:** the stale test now asserts that a single-doc read succeeds and that both list queries are **denied**.
2. **`LiveLocationPanel.kt`:**
   - A new `onResume()` refreshes the clock and drops an **expired** partner location (and any visible prompt).
   - Snapshot deliveries discard a partner doc whose `expiresAt` has already passed.
   - This prevents an expired marker from being resurrected from cache after the app returns to the foreground.

No other code, rules, push-worker, policy or settings changes.

## Tests (all against b8fe005)

| Suite | Result |
|---|---|
| Unit tests | 551/551 pass |
| Lint | 0 errors |
| push-worker | 33/33 pass (4 files) |

Rules tests were run **serially**: one file per emulator run, `--test-concurrency=1`, 300 s timeout each. Nothing hung.

| File | Result |
|---|---|
| rules.test.mjs | 36/36 |
| rules_extra_final2.test.mjs | 19/19 |
| rules_live_inbox.test.mjs | **11/11** (was 10/11) |
| mutual (Claude) | 6/6 |
| rules_blockfix_ce85e18 (Claude) | 15/15 |
| rules_live_6ffa4bb (Claude) | 18/20. The 2 failures are the GAP tests that asserted stale reads were allowed, so the gaps remain closed as intended. |

Total: 107 rules tests run, 105 pass, and the 2 expected inverse failures.

## Items left open in the ce85e18 review

| Item | Status |
|---|---|
| Stale `rules_live_inbox` test | **Resolved.** The repo rules suite is green. |
| Partner not reappearing (the listener stops after a denied read of a stale partner doc; a later re-share isn't seen until sharing restarts) | **Not resolved.** The commit fixes a *different* symptom (an expired marker resurrected on resume). There is still no listener restart on error. In that case the user also sees a misleading «publish error» banner, because `onFailure` sets `publishError` while sharing. Minor. Workaround: stop and start sharing. |
| «Added you as a friend» notification disclosure | **Not resolved, and the policy contradicts the app.** The policy says the friends list is «private to you», but adding a friend sends that person a push with your first name. |
| In-app privacy-policy link | **Not resolved.** `PRIVACY_POLICY_URL` is still unused, and only the in-app text dialog exists. |
| No automatic server-side deletion / retention | **Not resolved.** No TTL is enabled. The policy is now honest that the 29-day and expiry deletion dates depend on TTL, which is «not enabled yet». The decision (TTL/Blaze, or rewording and Data safety answers that match reality) is still open. |

## Regression and safety checks (code, rules and tests)

- **Live location:**
  - Reads are allowed only for a participant, with no block, an ACCEPTED request and an unexpired doc.
  - Listing is denied.
  - Outsiders can't tell whether a location exists.
  - Writes are own doc only, with expiry ≤ 40 min.
  - The client is consent-gated and reciprocal, and stops and deletes on end, block or leaving the screen.
- **Direct inbox and push:**
  - The preview must equal the message.
  - Read state can only be set for yourself.
  - Blocked either way: sending is denied, and the worker skips the push.
  - The push carries no message text.
  - Direct reports are allowed for participants only.
- **Account deletion** removes friends and the user's own live locations. Direct chats are disclosed as retained.
- **Walk flows and rules** are unchanged since 90dcb4c. The mutual-claim and partner-cancel tests pass.

## Two-phone test: preconditions (Mahmoud)

Nothing below has been verified as done.

1. **Publish** `firestore.rules` from b8fe005 (identical to ce85e18) in Firebase project mashy1. **Required before the test.** The live rules (faca42b era) reject the new direct-send shape and live-location writes.
2. **Deploy** the push Worker at b8fe005 (events: `direct_message_sent`, `friend_added`, `request_ended`). Without it, the inbox works but direct, friend and partner-ended pushes don't arrive.
3. **Install the same b8fe005 build on both phones**, each signed into a different account. No older build should remain in use.
4. Location set to «While using», both phones outdoors and online.

## Play submission

### Must fix before Play

| # | Item | Who |
|---|---|---|
| 1 | Restore an **in-app link to the web privacy policy** (for example inside the Privacy dialog) | Milo |
| 2 | **Policy and app consistency on friends:** disclose that adding a friend notifies them, or remove that push | Milo (+ Mahmoud decides) |
| 3 | **Retention:** enable TTL (`walkRequests`, `messages` CG, `private` CG, `directChats`, `liveLocations` CG), which may need Blaze, **or** keep the honest wording and answer Data safety accordingly (no automatic deletion) | Mahmoud decides, then console |
| 4 | **Support email:** replace `[TODO-CONTACT-EMAIL]` in `public/*` and PRIVACY_POLICY, then deploy Hosting (`/privacy`, `/delete-account`) | Mahmoud |
| 5 | **Background location:** auto-route is on by default, so either complete the Play background-location declaration and video, or default it off for the Play build | Mahmoud decides |
| 6 | **Signing and build:** upload key on Mahmoud's machine, `bundleRelease`, Play App Signing, add app-signing and upload SHA-1/SHA-256 to Firebase, and test Google Sign-In from a Play install | Mahmoud |
| 7 | **App content forms:** Data safety, Health apps + Health Connect, FGS (health/location) with video, target audience 13+ with UGC/safety, content rating | Mahmoud |
| 8 | **Closed test:** at least 12 testers, opted in for 14 continuous days | Mahmoud |
| 9 | Delete the unreachable Esri/OSM tile code and BuildConfig URLs (so code matches the policy) | Milo |

### Non-blocking (recommended)

- Restart the partner live-location listener after an error, and don't show a publish error in that case.
- Stranger DMs are allowed to anyone in the recent-50 walker list. They are reportable and blockable; consider limiting them to friends or past partners given the 13+ audience.
- M2 (SOS add-contact card layout with the keyboard), M3 (calories wording consistency), M4 (partner-end sync only while the live screen is open).
- Messages are still allowed in finished or cancelled walk chats.
- versionCode is still 1. Bump it for every upload after the first.

## Two-phone checklist (b8fe005)

1. Mutual Walk Now in both orders: both phones show the match, and neither shows «cancelled».
2. Walk chat, Start walking together, end on one phone (the other auto-finishes), then repeat with Discard.
3. Direct message with the recipient in the background: a push with the name only, an unread badge in the inbox, cleared on open; reply both ways.
4. Add friend: the other phone gets the «added you» push.
5. Live meetup: nothing is visible until both share, markers update about every 15 s, and stopping removes the marker on the other phone within about 1 min. Background one phone for more than 40 min while sharing: the stale marker must not come back on resume.
6. Walk toward each other: the proximity prompt appears once within about 100 m.
7. Block from the direct chat or walker card: messages fail, no push, and live location disappears. Report from both chat types.
8. SOS with zero contacts → add a real number → one real SMS sent manually.
9. Delete a test account: the user lands on onboarding. In the console, the profile, friends and live locations are gone; direct chats are retained.
