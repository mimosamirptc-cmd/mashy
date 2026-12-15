# Claude review: 2820e6e (play/final), independent, no code edits, nothing published or deployed

**Verdict:**

- **PASS: safe to publish the 2820e6e Firestore rules, indexes and Hosting to mashy1** (indexes first).
- **PASS: the app is safe to ship.**
- **Push Worker at 2820e6e: do not deploy yet.** It bypasses the user's chat-notification opt-out (P1). This is the only blocker, and it applies only to the Worker deploy, not to rules, indexes, Hosting or the app.

## Commit

- **Full hash:** 2820e6e4fe7211d31adcbbe5713304a66a2c9fa8, contained in origin/play/final.
- **Relationship:** linear, 3 commits after 94f6330 (94f6330 → a58939d «opt-in daily/weekly/monthly step ranking» → 82e5eca «Ranking plus Walk crash rating push badge fixes» → 2820e6e «worker send signature order»), and 4 after 8f9c3ea, which is an ancestor.

## Changed since 8f9c3ea (last published) and since 94f6330

| | vs 8f9c3ea | vs 94f6330 |
|---|---|---|
| firestore.rules | changed | changed |
| firestore.indexes.json | changed | changed |
| firebase.json | same | same |
| public/** | changed (privacy, delete-account) | changed |
| push-worker/ | changed | changed |

## Review

### Ranking (new leaderboard) and its crash

- **Rules** for `leaderboard/{uid}`:
  - Only the owner can write or delete. Signed-in users can `get`, and can `list` with a limit ≤ 50.
  - The field set is exact (hasOnly + hasAll). Types and bounds: daily ≤ 200k, weekly ≤ 1M, monthly ≤ 3M; level 1–1000; avatar −1..100; name 1–120; city ≤ 80.
  - Keys follow regex formats; `updatedAt` is a timestamp, at most 5 min in the future.
- **Indexes:** 3 new composite indexes (below), which the app query needs: `where key ==`, `orderBy steps desc`, `limit 50`.
- **Crash safety (code):**
  - Entries are parsed with safe getters and coerced (missing or malformed fields become defaults, never negative).
  - A query error (for example a missing index) shows the `lb_error` card instead of crashing.
  - An empty result shows its own empty card.
  - Ties keep Firestore order and are stable.
  - Totals are summed as Long and capped at the rule bounds, so they can't overflow or exceed what the rules accept.
- **Walk crash (`RouteMap`):**
  - `addSource("route-ends")` on an already-styled map threw «source already exists». It now uses `upsertSource`.
  - A `mapDestroyed` guard stops the `getMapAsync`/`setStyle` callbacks after the view is destroyed.
  - Both are correct fixes for MapLibre lifecycle crashes.
- **Consent:** opt-in, OFF by default, stored per account. Joining writes the row; leaving deletes it; account deletion deletes `leaderboard/{uid}` and is listed in the deletion scope. Sync runs only with opt-in, and at most every 500 steps.
- **Disclosure:** PRIVACY_POLICY, `/privacy` and `/delete-account` describe the ranking: opt-in; name, city, level and day/week/month steps visible to signed-in users; removed on leave or account deletion.

### Rating

- The only change is client-side: `existingWalkerRatingStars` pre-loads your own existing rating, so the UI shows «saved» instead of letting you submit again (the submit is also idempotent).
- The ratings rules are byte-identical to 8f9c3ea. The block, delete, report and name-binding protections are re-tested below (21/21).

### Push badge

- **In-app Buddy badge:** from `observeDirectChats(uid)`, counting chats that are `unread` and not from a blocked uid. It resets to 0 when signed out, and is keyed to the current uid, so it never carries over to another account. Missing or failed data gives 0. It is cleared when the chat's own `readAtN` advances. It shows «9+» above 9.
- **The same count** appears on the Buddy «Chats» sub-tab.
- **Notification taps:** tapping a system-displayed FCM chat notification now routes to the direct or request chat from the intent extras. Rules still govern access, so a forged intent only opens a screen the user could open anyway.

## P1 (blocks the Worker deploy only): chat-notification opt-out bypassed

- **What changed:** for `message_sent` and `direct_message_sent`, the Worker now adds an FCM `notification` block (generic «رسالة جديدة · New message», tag per chat).
- **Why it matters:** when the app is in the background or killed, Android displays that notification itself, and `onMessageReceived` is **not** called. The app's per-category opt-out (`NotificationPrefs.CHAT` / `notif_chat`) is therefore never consulted. A user who turned chat notifications off still gets them.
- **Fix:** before adding `notification`, have the Worker skip recipients who opted out. For example, the client mirrors the chat opt-out into `profiles/{uid}/private/…`, and the Worker reads it as it reads the token. Alternatively, keep data-only messages for those users.
- **Until fixed:** keep the currently deployed Worker. It is data-only, so the opt-out is honoured.
- The message text is not exposed: the body is generic.

## Non-blocking notes

- **Leaderboard name is free text.** The rules accept any name (for example «Mashy Support»), unlike ratings, which are bound to the profile name. Bind `name` to `profiles/{uid}.name`.
- **Steps are self-reported** and only bounded (up to 200k per day), so the ranking is gameable. This is inherent without server-side step verification. Consider a «self-reported» note in the UI.
- **The opt-in flag lives only on the device** (`AppPrefs`). After a reinstall or on a new phone the switch shows OFF, but the old public row still exists until it is deleted, and it stays readable by `get`. It drops out of the period queries once its keys age out. Fix: on sign-in, if the local flag is OFF, delete or check the remote row (or store the consent in the cloud).
- **The leaderboard is not block-aware:** a blocked user can still see your ranking row. This is acceptable for an opt-in public board; mention it in the policy if wanted.
- The in-app badge counts direct chats only, not walk-request chats.

## Tests (all against 2820e6e)

| Suite | Result |
|---|---|
| Unit tests | 536/536 pass (includes the new LeaderboardPolicyTest) |
| Lint | 0 errors |
| push-worker | 33/33 pass (4 files) |

Rules tests were run **serially**: one file per emulator run, `--test-concurrency=1`, 420 s timeout each. Nothing hung. The rules file was `git archive`-exported and `cmp`-verified.

| File | Result |
|---|---|
| rules.test.mjs | 36/36 |
| rules_extra_final2.test.mjs | 19/19 |
| rules_live_inbox.test.mjs | 21/21 (includes Milo's new leaderboard cases) |
| mutual (Claude) | 6/6 |
| rules_blockfix_ce85e18 (Claude) | 15/15 |
| rules_live_6ffa4bb (Claude) | 18/20 (the 2 failures are the expected inverse GAP tests; stale location reads stay closed) |
| rules_ratings_8f9c3ea (Claude) | 21/21 (no regression to ratings protections) |
| **rules_leaderboard_2820e6e (Claude, new)** | **11/11**. Verified: owner write, update and delete; others denied; signed-out denied; missing or extra fields; every bound; key formats; future `updatedAt`; the app query allowed, while no-limit and limit-51 are denied. The 2 NOTE tests confirm that the name is free text and steps are self-reported. |

## Files to publish from 2820e6e

All exported with `git archive` and `cmp`-verified.

| File | Bytes | sha256 |
|---|---|---|
| firestore.rules | 39766 | 5248177566668d3b396ef4ca578eb8cb52148c822ee8ed7b01b661d559f2b625 |
| firestore.indexes.json | 2156 | ca50d7b7c0f77f57f535c32eb01ba1a70c352f390d3bda2b99a0a294191a2f15 |
| firebase.json | 677 | e67fc432506bec2f22b859d6bf6e6f39ccb9f2afe47688765f679a678e99cf8a |
| public/index.html | 1445 | 34078a60656c68a5461cf72b475de5e1ef868e90031d0dc5ccddf72631617445 (unchanged) |
| public/privacy/index.html | 30514 | d26fee616b0a197b85559c0aba5fe41e05e159e7d2f7057d3759c202df4c93ad |
| public/delete-account/index.html | 9233 | 306e84e92592bc7a8e9daa49fe8113db51b619bf001255637bce9d95a6dc2b08 |

**New indexes** (all collection `leaderboard`, scope COLLECTION):

1. `dayKey` ASC + `dailySteps` DESC
2. `weekKey` ASC + `weeklySteps` DESC
3. `monthKey` ASC + `monthlySteps` DESC

**Hosting content:** `/privacy` and `/delete-account` add the ranking disclosure (AR and EN). `[TODO-CONTACT-EMAIL]` is unchanged: 2× in privacy, 4× in delete-account, 1× in index. No new blocking content.

## Publish order (Mahmoud, Cloud Shell)

```
git fetch && git checkout 2820e6e
sha256sum firestore.rules firestore.indexes.json firebase.json public/index.html public/privacy/index.html public/delete-account/index.html   # compare with the table
firebase deploy --only firestore:indexes --project mashy1
#   If the CLI asks to delete console-only indexes, answer N, as before.
#   Wait until Console → Firestore → Indexes → Composite shows all 3 leaderboard indexes = Enabled.
firebase deploy --only firestore:rules --project mashy1
firebase deploy --only hosting --project mashy1
```

**Do not** run `wrangler deploy` for the push Worker from this commit (P1).

## Live checks

1. **Rules:** run `curl -s -H "Authorization: Bearer $(gcloud auth print-access-token)" https://firebaserules.googleapis.com/v1/projects/mashy1/releases/cloud.firestore` to get the `rulesetName`. Then fetch `https://firebaserules.googleapis.com/v1/<rulesetName>`, extract `source.files[0].content` and run `sha256sum`; it should give `5248177566668d3b…2b625`. Alternatively, check that the console text contains `match /leaderboard/{uid}`, and that the release timestamp is the new one.
2. **Indexes:** the 3 leaderboard composite indexes are Enabled. The walkRequests composites (including the console-only one) and the `ratings.raterUid` collection-group exemption are still Enabled.
3. **Hosting:**
   - `/privacy` should hash to `d26fee61…c93ad` and `/delete-account` to `306e84e9…c2b08`; `/` is unchanged (`34078a60…7445`). All should return 200.
   - `/privacy` shows the «Ranking (opt-in only)» section.
4. **App smoke test:**
   - Open Ranking while not joined: the list loads, with no crash.
   - Join: your row appears with your steps; switch Day, Week and Month.
   - Leave: the row disappears (check in the console).
   - Finish a buddy walk and rate; reopen and confirm it shows as saved.
   - The Buddy badge counts unread DMs and clears on opening.
