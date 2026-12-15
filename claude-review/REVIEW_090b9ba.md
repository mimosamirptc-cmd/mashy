# Claude review: 090b9ba (play/final), independent, no code edits, nothing published

**Verdict on publishing the 090b9ba Firestore rules to mashy1: FAIL.** The new public `ratings` rule is unsafe as written (B1–B3 below). The other rules change (direct-chat empty read) is safe.

## Commit

- **Full hash:** 090b9ba725fc761daa4b115bb97815ccc1a72857, contained in origin/play/final.
- **Relationship to b0ee06c:** 2 commits after it, linear (b0ee06c → cdcd948 → 090b9ba), with the same commit message on both. 090b9ba only reshuffles BuddyScreen and one worker test line.

## Rules and indexes

| File | Bytes | sha256 | Changed? |
|---|---|---|---|
| firestore.rules @090b9ba | 34710 | 00493d461d5ffc9601590580e09a04ed9800cc4872b5c4370c84cea011372ddc | **Yes** (b0ee06c/ce85e18 = `950b3572a510e260…`) |
| firestore.indexes.json @090b9ba | 1085 | 1bea46cc7211d0cf7c6880f2c6a108909a11c3035fae0e16c9655a7f09cdeb72 | No |

## What the diff changes

### Rules

1. **New `profiles/{uid}/ratings/{raterUid_requestId}`.**
   - Read: any signed-in user.
   - Create: by a participant of a COMPLETED **or CANCELLED** request, about the other participant.
   - Data: stars 1–5, a comment of up to 300 characters, a self-supplied `raterName`, and server `createdAt`.
   - **Update and delete are denied to everyone.**
2. **directChats read for a brand-new chat.**
   - If the parent doesn't exist yet, a reader whose uid is one of the two sorted parts of the chat id can read it (it comes back empty), and can list its messages.
   - Outsiders, and unsorted or malformed ids, are denied.
   - Existing chats are unchanged: participants only.

### App

- **Cloud ratings UI:**
  - The post-walk summary and the Buddy request card submit a rating and comment.
  - Walker cards show the average and comments.
  - `getWalkerRatings` reads up to 100 docs for **each** of up to 50 walkers every time the Buddy tab loads.
- **"My friends" section** in the Buddy tab.
- **`PushTokenSync.refresh` on every app start:** it writes the FCM token to the profile, if the cloud is linked.
- **Meetup:**
  - Proximity thresholds are loosened: prompt distance 150 m, accuracy ≤ 150 m, combined accuracy ≤ 200 m.
  - A manual «found» button appears when the distance is ≤ 200 m.
  - Own-fix smoothing; publishing every 3 s or 5 m; GPS updates every 2 s.
- **RouteMap:** "stable map" camera changes.

### Push worker

High priority for every event except `request_created`.

## Tests

| Suite | Result |
|---|---|
| Unit tests | 534/534 pass |
| Lint | 0 errors |
| push-worker | 33/33 pass (4 files) |

Rules tests were run **serially**: one file per emulator run, `--test-concurrency=1`, 420 s timeout each. Nothing hung. The rules file was exported with `git archive` and `cmp`-verified against 090b9ba.

| File | Result |
|---|---|
| rules.test.mjs | 36/36 |
| rules_extra_final2.test.mjs | 19/19 |
| rules_live_inbox.test.mjs | 13/13 |
| mutual (Claude) | 6/6 |
| rules_blockfix_ce85e18 (Claude) | 15/15 |
| rules_live_6ffa4bb (Claude) | 18/20 (the 2 failures are the GAP tests that assert stale location reads are allowed; they stay closed, as intended) |
| **rules_ratings_090b9ba (Claude, new)** | **14/14**. Every GAP test *succeeds*, which proves each gap exists. |

## Blockers (must fix before publishing)

- **B1. A blocked user can post a permanent public rating and comment about the person who blocked them.**
  - Blocking cancels the walk, and CANCELLED is accepted. The rule has no block check (test: «GAP: blocked user can still post…»).
  - This is a harassment vector.
  - **Fix:** add the same either-direction block check used elsewhere (`blockedBy` / `eitherBlocked`) on create.
- **B2. Ratings can never be deleted, by anyone.** `update, delete: if false`.
  - The rated user can't remove an abusive comment from their own public profile.
  - The rater can't withdraw theirs.
  - Account deletion can't remove the ratings a user wrote (their uid and name on other people's profiles) or the ratings about them (left orphaned under their deleted profile).
  - This contradicts the in-app and web deletion promise and Play's account-deletion requirement.
  - **Fix:**
    - Allow delete by the rater and by the profile owner (`request.auth.uid == uid || resource.data.raterUid == request.auth.uid`).
    - Make AccountDeletion delete `profiles/{me}/ratings/*` and the user's own written ratings. Written ratings need a collection-group query on `raterUid` plus a matching rule and index, or a per-user index doc.
- **B3. Public comments are not disclosed or moderatable.**
  - PRIVACY_POLICY and `/privacy` don't mention ratings or comments, even though they are visible to every signed-in user.
  - There is no Report path for a rating.
  - **Fix:** disclose them in the policy and on the web page; add Report on a comment (or let the profile owner hide or delete it, see B2).

## Non-blocking (should fix)

- **Rating a CANCELLED walk** (someone who accepted then cancelled, never walked) is allowed. Prefer COMPLETED only.
- **`raterName` is free text**, so impersonation is possible («Mashy Support» is accepted). Bind it to `get(profiles/rater).data.name`, or drop it and show the profile name.
- **Quota.** The Buddy tab does up to 50 × 100 rating reads on each load. On Spark (50k reads/day) this can exhaust the free quota quickly. Fetch ratings lazily, on opening a walker's profile, or keep an aggregate.
- **The proximity prompt is looser:** 150 m distance at up to 150 m accuracy. Expect more early or false «you're close» prompts. It is local only, so not a privacy issue.
- `PushTokenSync` writes the FCM token on every app start: one write per launch.

## Safe parts

- **The directChats empty-read change is correct and safe.**
  - Only the two uids encoded in a sorted, two-part chat id can read a not-yet-created chat, and they get an empty result.
  - Outsiders and malformed ids are denied.
  - Once the parent exists, the stored participant list governs as before.
- Live location, the inbox and push, report, friends, account-deletion code, walk and match rules are unchanged from ce85e18, and all their tests pass.

## Attachment

The 090b9ba `firestore.rules` is **not attached for publishing**, because the verdict is FAIL. Size and sha256 are above for reference.

## Next steps

- **Milo:** fix B1–B3. Ideally commit the ratings rules separately, so the directChats fix can ship without them.
- **Claude:** re-review the fixed commit.
- **Mahmoud:** publish the rules only after a PASS.
