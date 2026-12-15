# Claude re-review: 8f9c3ea (play/final), independent, no code edits, nothing published

**Verdict: PASS** for publishing the 8f9c3ea Firestore rules, indexes and Hosting to mashy1, in the order given below (**indexes first**). B1–B3 are fixed; the remaining notes are non-blocking.

## Commit

- **Full hash:** 8f9c3ea0727fda779ec3c8eda419e49a5c5172b1, contained in origin/play/final.
- **Relationship:** 2 commits after 090b9ba, linear (090b9ba → 7e6b922 → 8f9c3ea), with the same message on both.
- **Unchanged since 090b9ba:** `push-worker/`.

## What the diff changes

### Rules

- **Ratings create, B1 block gate:** create now requires no block in either direction (`profiles/{rated}/blocked/{me}` and `profiles/{me}/blocked/{rated}`).
- **Ratings create, name binding:** the rater must have a profile with a non-empty name, and `raterName == profiles/{me}.name`, so it is no longer free text.
- **Ratings read:** `get` stays public to signed-in users; `list` now requires a query `limit` ≤ 50.
- **Ratings delete:** allowed for the profile owner (`uid`) or the rater. `update` is denied.
- **New collection-group `match /{path=**}/ratings`:** `list` with limit ≤ 50. Account deletion uses it to find the ratings a user wrote.
- **New report context `rating`:** `requestId = "<ratedUid>/<ratingId>"`; the doc id is `reporter_rating_<ratedUid>_<ratingId>`; the rating must exist and `reportedUid` must be its author.

### Indexes

`fieldOverrides`: **collection group `ratings`, field `raterUid`, ASCENDING, queryScope COLLECTION_GROUP**. The composite indexes are unchanged.

### App

- **Submit:** the rating writes the server-fetched profile name.
- **Delete and report:** walker-card ratings get Delete (shown to the rater or the profile owner) and Report.
- **Read cap:** ratings reads are capped at `limit(50)`.
- **Account deletion** pages through `profiles/{me}/ratings` (limit 50) and the collection group `ratings` where `raterUid == me` (limit 50). It deletes both. The AccountDeletion scope lists both.

### Policy and web

- **Disclosure:** PRIVACY_POLICY.md and `/privacy` now have a «Ratings and comments» section (AR and EN). It covers public visibility, the rater's profile name and time, one per walk, no rating if blocked, delete by rater or owner, and report.
- **Deletion scope:** `/privacy` and `/delete-account` now include ratings received and written.

## Blockers from 090b9ba

| | Status | Evidence |
|---|---|---|
| **B1** blocked user rates the blocker | **Fixed** | Denied in both block directions, including on a CANCELLED walk. |
| **B2** ratings undeletable | **Fixed** | Rater delete and owner delete succeed; a third party is denied; update is denied for all. Account deletion's two queries (owner list with limit 50; collection group `raterUid == me`, limit 50) are allowed. |
| **B3** not disclosed or reportable | **Fixed** | Policy and `/privacy` disclosure added. Rating report: any signed-in user can report a rating once. Denied: wrong author, missing rating, malformed or wrong id, the author reporting their own rating, a spoofed reporter, signed-out users. Reports stay unreadable. |

## Previous non-blocking items

- **Free-text rater name / impersonation: fixed.** The name is bound to the profile.
- **Buddy-tab read quota: improved, not solved.** It is now ≤ 50 per walker, but still fetched eagerly for every listed walker (up to about 2,500 reads per Buddy load). Still recommended: load lazily on opening the profile.
- **CANCELLED-walk ratings: still allowed.** The policy says «after a finished buddy walk», which is a small wording mismatch. Not a safety issue now that the block gate exists.
- **Looser meetup prompt:** not touched.

## New, non-blocking notes

- **N1. The collection-group list is open to any signed-in user** (limit 50, pageable): for example all ratings by uid X, or all ratings. The same data is already public profile by profile, so this isn't new exposure. It does make bulk enumeration of who-rated-whom (with requestIds) easy. Suggest `allow list: if … && resource.data.raterUid == request.auth.uid` on the collection-group match, which account deletion's query satisfies.
- **N2. Account deletion depends on the new collection-group index.** Until it is built, the `raterUid` collection-group query fails, `deleteOwnProfileData` returns `success=false`, and deletion fails safely and can be retried. Hence: deploy indexes first and wait for «Enabled».

## Tests (all against 8f9c3ea)

| Suite | Result |
|---|---|
| Unit tests | 534/534 pass |
| Lint | 0 errors |
| push-worker | 33/33 pass (unchanged code) |

Rules tests were run **serially**: one file per emulator run, `--test-concurrency=1`, 420 s timeout each. Nothing hung. The rules file was `git archive`-exported and `cmp`-verified.

| File | Result |
|---|---|
| rules.test.mjs | 36/36 |
| rules_extra_final2.test.mjs | 19/19 |
| rules_live_inbox.test.mjs | 19/19 |
| mutual (Claude) | 6/6 |
| rules_blockfix_ce85e18 (Claude) | 15/15 |
| rules_live_6ffa4bb (Claude) | 18/20 (the 2 failures are the GAP tests asserting stale location reads are allowed; they stay closed, as intended) |
| **rules_ratings_8f9c3ea (Claude, new)** | **21/21** |

The 090b9ba ratings file was also re-run as a cross-check: 5/14. Its GAP tests for block, owner delete, rater delete and free-text name now fail, as intended. Its baseline cases fail only because that file seeds no profile name and lists without `limit`, which the new rules require. It is superseded by `rules_ratings_8f9c3ea`.

## Files to publish from 8f9c3ea

All exported with `git archive` and `cmp`-verified.

| File | Changed since 090b9ba | Bytes | sha256 |
|---|---|---|---|
| firestore.rules | yes | 37176 | f158989b91dbd80d0201f7a741f62aae2427aa43ef2b3cd158b83eef339e5019 |
| firestore.indexes.json | yes | 1289 | 4a68cc9aee87d4e6f0a96d76b1e06d1e580ea7aab0a9c5951a095244ba0d82cf |
| firebase.json | no | 677 | e67fc432506bec2f22b859d6bf6e6f39ccb9f2afe47688765f679a678e99cf8a |
| public/index.html | no | 1445 | 34078a60656c68a5461cf72b475de5e1ef868e90031d0dc5ccddf72631617445 |
| public/privacy/index.html | yes | 29831 | 10e4007bb2a2595d6fa978704b68f68b367c8edc8748708ba6cfecbcafa35742 |
| public/delete-account/index.html | yes | 9200 | 0760d1d784b6a5aac1cd719096c9cdf21ba9f53295d3db0d013f40fd1152f235 |

- **Hosting content:** `/privacy` contains the ratings disclosure, in Arabic and English.
- **Placeholder:** the pages still contain `[TODO-CONTACT-EMAIL]`, unchanged: twice in privacy, four times in delete-account, once in index. There is no real email address. This is the same known item as b0ee06c: don't enter the delete URL in Play until it is replaced.
- No new blocking content.

## Publish order (Mahmoud, Cloud Shell)

```
git fetch && git checkout 8f9c3ea
sha256sum firestore.rules firestore.indexes.json firebase.json public/index.html public/privacy/index.html public/delete-account/index.html   # compare with the table
firebase deploy --only firestore:indexes --project mashy1
#   If the CLI asks to delete indexes that exist in the console but not in the file, answer N unless you are sure.
#   Wait until Console → Firestore → Indexes → Single field shows: ratings · raterUid · Collection group · Ascending = Enabled.
firebase deploy --only firestore:rules --project mashy1
firebase deploy --only hosting --project mashy1
```

## Live checks

1. **Rules:** run `curl -s -H "Authorization: Bearer $(gcloud auth print-access-token)" https://firebaserules.googleapis.com/v1/projects/mashy1/releases/cloud.firestore` to get the `rulesetName`. Then:

   ```
   curl -s -H "Authorization: Bearer $(gcloud auth print-access-token)" https://firebaserules.googleapis.com/v1/<rulesetName> | python3 -c "import json,sys;sys.stdout.write(json.load(sys.stdin)['source']['files'][0]['content'])" | sha256sum
   ```

   The hash should be `f158989b…5019`. Alternatively, check that the console Rules text contains `contextType == 'rating'` and `match /{path=**}/ratings/{ratingId}`.
2. **Indexes:** the console shows the `ratings.raterUid` collection-group exemption as Enabled, and the 3 `walkRequests` composite indexes are still Enabled.
3. **Hosting:**
   - `curl -s https://mashy1.web.app/privacy | sha256sum` should give `10e4007b…5742`.
   - `curl -s https://mashy1.web.app/delete-account | sha256sum` should give `0760d1d7…f235`.
   - `/` should be unchanged (`34078a60…7445`).
   - All should return 200, with `/privacy` showing «Ratings and comments».
4. **App smoke test** (8f9c3ea build):
   - After a completed buddy walk, rate the partner and confirm it shows on their card with your profile name.
   - Delete it as the rater; rate again; delete it as the profile owner.
   - Report a comment.
   - Block, then try to rate: refused.
   - Delete a test account and confirm its ratings, both written and received, are gone in the console.
