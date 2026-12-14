# Claude re-review: play/final @ faca42b (independent, no code edits)

**Verdict: OK to run Mahmoud's two-phone test, with known gaps.** Nothing found breaks the core walk flows, but the new direct chat is incomplete: there is no inbox, push or report (D1–D2). Four issues must be fixed **before Play** (P1–P4).

The on-device emulator run of the new UI is **incomplete**: the sandbox emulator's system_server kept crashing under load during install, three times. The verdict therefore rests on the evidence below, and the M51 two-phone test should confirm the new UI.

## Evidence

| Check | Result |
|---|---|
| Unit tests | 543/543 pass |
| Lint | 0 errors |
| Rules tests | **75/75 pass, completed.** The repo suites, the mutual-claim tests and 11 new tests in `rules_direct_faca42b.test.mjs`, replaying the exact client writes for friends and directChats. |
| Code review | Every changed file (diff 90dcb4c..faca42b). |

These rules behaviours were confirmed:

- **Friends**
  - The owner can add, list and remove friends.
  - Other users cannot read or write someone's friend list.
  - Self-friending and extra fields are denied.
- **directChats**
  - Doc id = sorted uids. Unsorted or wrong ids are denied.
  - Both participants can create and update the parent doc. A third party cannot create a chat for two other people.
  - Participants can read and send. An outsider can neither read nor post.
  - Spoofed senders are denied.
  - A block in either direction denies new messages.
  - deleteAt over 30 days, or missing, is denied.
  - Edit and delete are denied.
  - The `array-contains` inbox query is permitted.
- **Gap (by design of these rules):** any signed-in user can open a chat with, and message, any uid, with no prior contact.

The walker list is the 50 most recently updated profiles (`observeProfiles`), so in practice anyone can DM any recent user.

## Must fix before Play (not test blockers)

- **P1. Account deletion leaves `profiles/{uid}/friends/*` behind.** The cloud wipe deletes `blocked` and `private`, but not `friends`. The new `directChats/{a_b}` parent docs (participant uids) also remain, and neither AccountDeletion's scope nor PRIVACY_POLICY mentions friends or direct chats. **Fix:**
  - Delete `friends`.
  - Disclose what is retained in directChats.
  - Update the policy and the Data safety form.
- **P2. Direct chat has no Report** (`reportEnabled = … && directOtherUid == null`), while strangers can DM. Play's UGC policy needs in-app reporting for user-to-user messaging, and the app's audience is 13+. **Fix:**
  - Add a report path for direct chats; the report rule currently requires a walkRequest.
  - Consider limiting DMs to friends or past walk partners.
- **P3. Auto-route is now ON by default**, but the policy still says «اختياري، مقفول افتراضيًا» and «does not use background GPS…». The policy and the app now contradict each other. Background location also needs a Play declaration. **Fix:** either revert the default to OFF for the Play build (recommended), or update the policy, the Data safety form and the background-location declaration. This is Mahmoud's product decision.
- **P4. "Duplicate settings removed" took away the only in-app links to the web privacy policy and the deletion page.** `PRIVACY_POLICY_URL` and `DELETE_ACCOUNT_URL` are now unused; only the text dialog «Privacy» remains. Play expects the privacy policy to be reachable in-app. **Fix:** keep one privacy-policy link (for example inside the Privacy dialog). The in-app delete flow covers deletion.

## Direct chat functional gaps (affect the test experience)

- **D1. The recipient cannot discover messages.** There is no inbox listing `directChats` and no push for direct messages (`PushNotifier` is skipped for direct). B sees A's message only if B opens Chat on A from the walker list. During the test, both testers must open the chat with each other manually.
- **D2.** The direct chat has no walk actions, which is fine. Block from the walker card is enforced by the rules for direct messages.

## The other items in the commit

- **Buddy and live map zoom:**
  - Zoom is now 16 when centred, 12 otherwise.
  - The centre falls back to the last-known location, or to the saved last map centre.
  - A fresh fix is retried every 5 s until the first route point arrives.

  The code looks right. Visual confirmation is needed on the M51, since the sandbox has no tiles. Minor point: `lastKnownMapCenter` does LocationManager calls during composition (main thread); move it to the effect.
- **Trusted contact hint at top only:** the duplicate chip under the map is removed (part of M2).
- **D12 labels:** walk-card buttons use FitText with `minScale` 0.5. Check on the M51 at font scale 1.3 that «Start walking together» and «Open chat» stay readable.
- **No regression risk seen** in the walk-request, match, partner-sync or SOS code paths: those files are untouched, apart from the map-centre and SOS-chip changes.

## Preconditions for the two-phone test

1. Rules: already published (faca42b), as you said.
2. Install the same faca42b build on both phones, each signed into a different account.
3. For direct chat, both testers open Buddy → the other walker's card → Chat. There is no notification or inbox.

## What to check on the two phones

1. Run the walk-flow checklist from REVIEW_90dcb4c: mutual Walk Now both orders, chat, walk together, end, discard, SOS.
2. On a walker card, tap Add friend. It should toggle to «Friend» and survive an app restart.
3. A opens Chat with B and sends a message. B opens Chat with A, sees it and replies.
4. B blocks A. A's next direct message must fail, and A must disappear from B's list.
5. Live and buddy maps: tiles appear at street level on your current location immediately.
6. Settings: auto-route shows ON for a fresh install. Decide whether that is what you want (see P3).
7. Delete a **test** account. Afterwards, in the console, check `profiles/{uid}/friends` (expected to remain, P1).
