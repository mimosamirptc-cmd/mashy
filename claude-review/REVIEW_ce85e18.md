# Claude re-review: ce85e18 (play/final), independent, no code edits

**Verdict: PASS.** The BLOCK fix (old exact locations readable) is confirmed, and no blocking privacy, consent, block or report issue was found.

One housekeeping item must be fixed in the repo: one of Milo's own rules tests is stale and now fails (see "Required follow-up"). It doesn't change what the rules do. The rules are stricter than that test expects.

**Not published by Claude.** See "Publishing" below.

## Commit

- **Commit:** ce85e18ac3981a2322d2854fc10c429d2bd43ea3, contained in origin/play/final.
- **Since 6ffa4bb:**
  - 61c6a3a: important notifications.
  - 43a119c: live-location read rules.
  - ce85e18: single-doc partner listener, null-safe rules, friend dedupe.
- **firestore.rules sha256 (first 16 hex chars):** 950b3572a510e260

## Tests

| Suite | Result |
|---|---|
| Unit tests | 551/551 pass |
| Lint | 0 errors |
| push-worker | 33/33 pass |

Rules tests were run **serially**: one file per emulator run, with `--test-concurrency=1` and a 300 s timeout each. Nothing hung. All runs were against the unpublished ce85e18 rules, locally.

| File | Result |
|---|---|
| rules.test.mjs (repo) | 36/36 pass |
| rules_extra_final2.test.mjs (repo) | 19/19 pass |
| rules_live_inbox.test.mjs (repo) | **10/11**: «constrained list query succeeds while ACCEPTED + unexpired» fails (stale test, explained below) |
| mutual (Claude) | 6/6 pass |
| **rules_blockfix_ce85e18 (Claude, new)** | **15/15 pass** |
| rules_live_6ffa4bb (Claude, previous) | 18/20: the **only** two failures are the two GAP tests that asserted the stale reads were *allowed*, so the gaps are closed as intended |

## BLOCK fix: confirmed

What `rules_blockfix_ce85e18` proves:

**Denied:**
- The partner reading an **expired** location. The owner can't read it either.
- Reading a fresh doc when the request is COMPLETED, CANCELLED, OPEN or EXPIRED.
- A doc with no `expiresAt`.
- Reads while either side has blocked the other, even with a fresh doc.
- Reads when the request doc is missing.
- An outsider reading, whether the doc exists or not, so outsiders can't probe whether someone is sharing.
- A participant probing a non-participant uid.
- A list query (a list can't bypass the per-doc expiry rule).

**Allowed:**
- A fresh location on an ACCEPTED request.
- The partner-not-sharing-yet case (doc missing): the get returns empty for a participant only, so the new single-doc listener doesn't die.

**Unchanged:** the write path (own doc, fresh).

On the client, the app now listens only to `liveLocations/{partnerUid}` (single doc), so no code path uses a list query. On a listener error it clears the partner marker.

## Required follow-up (repo hygiene, not a rules-safety problem)

- **Stale test.** `rules_live_inbox.test.mjs:262` expects a list query (`where expiresAt > now`) to succeed. The new rule also requires `locationUid` to be creator or accepter, which can't be proven for a collection query, so all list queries are denied. That is safer, and the app no longer lists. Change the test to `assertFails`, or delete it. Right now the repo's own rules suite is red, and Milo's note that "serial rules tests" pass is inaccurate for the final commit.

## Minor (non-blocking)

- **Partner reappearing after a stale doc.** If my listener attaches while the partner's doc is stale (expired), the read is denied and the listener stops. If the partner then re-shares, I won't see them until my sharing toggles or the screen re-opens. The fix is to restart the listener on error after a short delay.
- **friend_added push** tells the friended user, by first name, that someone added them. It is rate-limited to 20/day, deduped per pair per day, and skipped if blocked. It is a product choice, but the privacy policy should mention that adding a friend notifies them.
- **request_ended push:** the worker verifies the caller is a participant and the status is COMPLETED or CANCELLED. OK.
- **The proximity prompt** now also raises a local notification when the app is in the background. Nothing is uploaded. OK.

## Publishing

**Not published by Claude.** Two reasons:

1. Mahmoud's standing brief for this project says publishing Firestore rules is his action and requires his explicit approval.
2. This review environment holds no Firebase credentials, and Claude must not ask for tokens.

Steps for Mahmoud:

1. Open Firebase console → project **mashy1** → Firestore → Rules.
2. Replace the contents with `firestore.rules` from **ce85e18** (`git show ce85e18:firestore.rules`) and click Publish. Alternatively, from the repo at ce85e18: `firebase deploy --only firestore:rules --project mashy1`.
3. **Verify:** the Rules tab shows a new release timestamp, and the text matches the file. Locally:
   - run `git show ce85e18:firestore.rules | sha256sum` and compare with the hash above;
   - or check that the console text contains the line `get(/databases/$(database)/documents/walkRequests/$(requestId)).data.status == 'ACCEPTED'` inside `match /liveLocations/{locationUid}`.
4. Deploy the push Worker at ce85e18 (new events `direct_message_sent`, `friend_added`, `request_ended`).
5. Install the ce85e18 build on **both** test phones.
