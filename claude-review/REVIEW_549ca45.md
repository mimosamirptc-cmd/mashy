# Claude review: 549ca45 (play/final), independent, no code edits, nothing published or deployed

**Verdict:**

- **PASS: safe to publish the 549ca45 Firestore rules and Hosting to mashy1.** Indexes are unchanged, so there is nothing to publish for them.
- **The mute fix is correct.** The push Worker and the app are safe once the rules are live. Order matters (see "Required order").

## Commit

- **Full hash:** 549ca45ba14097703cd57ed5f4e53bc37a124359, contained in origin/play/final.
- **Relationship:** the direct child of 2820e6e4fe7211d31adcbbe5713304a66a2c9fa8 (last published).

## Changed since 2820e6e

| | Changed? |
|---|---|
| firestore.rules | changed |
| firestore.indexes.json | same (no index deploy needed) |
| firebase.json | same |
| public/privacy/index.html | changed |
| public/index.html, public/delete-account/index.html | same |
| push-worker/ | changed |
| app | changed |

## What the mute fix does

- **App:**
  - `NotificationPrefs.serverFields()` maps the 4 local categories to booleans: `notifChat`, `notifFriends`, `notifAchievements` and `notifWalks`.
  - They are written into `profiles/{uid}/private/token` with every FCM-token write (both token paths, including `PushTokenSync` on each app start).
  - A new `syncNotificationPrefs(uid)` merge-writes them whenever a switch changes in Settings.
- **Rules:** the owner-only private token doc's `hasOnly` adds the 4 fields, each optional and **bool only**. `fcmToken` is still required on the post-merge document.
- **Worker:**
  - For `direct_message_sent` **and** `message_sent` (walk chat), it reads the recipient's token doc.
  - If `notifChat === false`, it returns `skipped:"muted"` **before** sending. Those are the only two events that carry the system-displayed `notification` block, so the background and closed-app bypass is closed.
  - `booleanField` returns null for absent or non-boolean values, so a missing, legacy or malformed setting means **send** (the default ON matches the app default). No notification that should be sent is suppressed.
  - Other events (friend_added, request_ended, walk_request) are unchanged, stay data-only, and are still filtered by the app's own `NotificationPrefs` check in `onMessageReceived`.
- **Privacy:** `/privacy` and PRIVACY_POLICY now list notification preferences next to the token: stored privately, used so muted categories aren't sent.

## Edge cases

- **Existing users:** their prefs reach the server on the next app start (`PushTokenSync`) or the next switch change. Until then the field is absent and the push is sent, which is the same as today.
- **Toggling while offline:** the write is queued or fails silently and is retried on the next start or toggle. There is a short window where a muted user may still get a chat push.
- **Prefs-only write when no token doc exists yet:** denied, because `fcmToken` is required (test below). It is harmless: with no token there is no push to suppress, and the next token write carries the prefs.
- **One token doc per account:** with several phones on one account, the last-written prefs and token win. This is pre-existing.

## Required order

1. **Publish the rules first.** Then ship or install the 549ca45 app build, and deploy the Worker.
2. **Why:** the new app adds the `notif*` fields to every token write. Under the currently live 2820e6e rules (`hasOnly(['fcmToken','updatedAt'])`), those writes are **denied**. The token would then stop updating and pushes would break for that user.
3. Old app builds stay compatible with the new rules, because the fields are optional.

## Tests (all against 549ca45)

| Suite | Result |
|---|---|
| Unit tests | 536/536 pass |
| Lint | 0 errors |
| push-worker | 34/34 pass (includes the new test: `notifChat=false` skips both direct and walk-chat pushes with `skipped:"muted"`; existing tests without the field still send) |

Rules tests were run **serially**: one file per emulator run, `--test-concurrency=1`, 420 s timeout each. Nothing hung. The rules file was `git archive`-exported and `cmp`-verified.

| File | Result |
|---|---|
| rules.test.mjs | 37/37 (includes Milo's new private-token prefs test) |
| rules_extra_final2.test.mjs | 19/19 |
| rules_live_inbox.test.mjs | 21/21 |
| mutual (Claude) | 6/6 |
| rules_blockfix_ce85e18 (Claude) | 15/15 |
| rules_live_6ffa4bb (Claude) | 18/20 (the 2 failures are the expected inverse GAP tests) |
| rules_ratings_8f9c3ea (Claude) | 21/21 |
| rules_leaderboard_2820e6e (Claude) | 11/11 |
| **rules_mute_549ca45 (Claude, new)** | **5/6** |

Details of `rules_mute_549ca45`:

- **Pass (5):**
  - The owner writes the token plus the 4 booleans, and can merge-update one of them.
  - The legacy token-only shape is still allowed.
  - A non-boolean value is denied for each of the 4 fields.
  - An unknown field is denied.
  - Another user can't read or write the doc.
- **The one «failure»** is my own probe that a prefs-only write with **no existing token doc** succeeds. The rules deny it because `fcmToken` is required. As explained under "Edge cases", that is expected and harmless, so it is not a defect.

## Files to publish from 549ca45

All exported with `git archive` and `cmp`-verified.

| File | Bytes | sha256 |
|---|---|---|
| firestore.rules | 40463 | 9b14529e6935306a158121e5ffdecb72a6a60a19af6a8073f27d015bc1a28883 |
| firebase.json | 677 | e67fc432506bec2f22b859d6bf6e6f39ccb9f2afe47688765f679a678e99cf8a (unchanged) |
| public/index.html | 1445 | 34078a60656c68a5461cf72b475de5e1ef868e90031d0dc5ccddf72631617445 (unchanged) |
| public/privacy/index.html | 30780 | f9745cd5b7378d321dc32ee2d788c3c241bd29e1bd68dfb0e4f505c3cc8123df |
| public/delete-account/index.html | 9233 | 306e84e92592bc7a8e9daa49fe8113db51b619bf001255637bce9d95a6dc2b08 (unchanged) |
| firestore.indexes.json | 2156 | ca50d7b7c0f77f57f535c32eb01ba1a70c352f390d3bda2b99a0a294191a2f15 (unchanged; **do not need** to deploy) |

`[TODO-CONTACT-EMAIL]` is unchanged: 2× in privacy, 4× in delete-account, 1× in index.

## Publish (Mahmoud, Cloud Shell)

```
git fetch && git checkout 549ca45
sha256sum firestore.rules firebase.json public/index.html public/privacy/index.html public/delete-account/index.html   # compare with the table
firebase deploy --only firestore:rules --project mashy1
firebase deploy --only hosting --project mashy1
# Then, separately (now unblocked): deploy the push Worker from 549ca45 (wrangler deploy in push-worker/), and only then ship or install the 549ca45 app.
```

## Live checks

1. **Rules:** the live ruleset content should hash to `9b14529e6935306a158121e5ffdecb72a6a60a19af6a8073f27d015bc1a28883` (40463 bytes), via the same `gcloud`/`curl` releases → ruleset → `source.files[0].content | sha256sum` as before. Alternatively, check that the console text shows `'notifChat', 'notifFriends'` in the private-doc `hasOnly`.
2. **Hosting:**
   - `/privacy` should be 200 and hash to `f9745cd5…23df`, with the «Notification token and preferences» bullet.
   - `/` should be unchanged (`34078a60…7445`) and `/delete-account` unchanged (`306e84e9…2b08`).
3. **After the Worker and app deploy:**
   - Turn Chat notifications off on phone B and send B a DM and a walk-chat message with B's app closed. **No** notification should appear, and the Worker log shows `skipped:"muted"`.
   - Turn the setting back on and resend: the notification appears.
   - In the console, `profiles/{B}/private/token` shows `notifChat` true or false accordingly.
