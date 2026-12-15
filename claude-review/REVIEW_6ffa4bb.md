# Claude re-review: play/final @ 6ffa4bb (independent, no code edits)

**Verdict: ready for Mahmoud's two-phone test once the rules are published and the push Worker is deployed** (steps below). Nothing blocks the test. Before real testers or Play, fix L1 (stale exact location readable) and P4.

## Evidence

| Check | Result |
|---|---|
| Unit tests | 551/551 pass |
| Lint | 0 errors |
| push-worker tests | 31/31 pass |
| Rules tests, local only (the new rules are **not** published) | **89/89 pass**: the repo suites (incl. Milo's `rules_live_inbox`), the mutual-claim tests, and my 20 new tests in `rules_live_6ffa4bb.test.mjs`, which replay the exact client direct-send batch and live-location writes. |
| Code review | Every changed file, including LiveLocationPanel, LiveLocationPolicy, the inbox, the push worker and AccountDeletion. |
| Emulator | Incomplete. The APK installed this time, but the session was stopped at the user's request before the UI flows ran. Inbox UI, push, the meetup map and the proximity prompt are therefore **not** verified on a device. |

## Rules: must publish **before** the test

These are two-way incompatibilities between live (faca42b) and 6ffa4bb:

- **6ffa4bb client on the live rules:**
  - Direct send fails, because the parent doc now carries `lastMessage*` / `readAt*` / `deleteAt`.
  - Live-location writes are denied, because there is no `liveLocations` rule.
  - Direct reports are denied.
- **faca42b client on the new rules:** direct send fails. Test: the old-shape parent write is denied.
- Walk-request, match and chat paths are unchanged in both directions.

**Order:** publish 6ffa4bb `firestore.rules` → deploy the push Worker (`direct_message_sent`) → install 6ffa4bb on **both** phones. Don't leave a faca42b build in use.

If the Worker is not deployed, the inbox still works but there is no push; the old Worker answers 400 for the unknown event.

## Fixes verified (code and rules)

### Direct inbox and push

- Sending is a batch that merge-sets the parent with a last-message preview, server-time `lastMessageAt`, the sender's `readAtN`, and `deleteAt` ≤ 30 d.
- The rules require:
  - the preview equals the message text (`getAfter`);
  - the sender is a participant;
  - neither side has blocked the other.
- Each participant can update only their own `readAtN`; the preview cannot be edited.
- The inbox query `array-contains me` is allowed for participants; an outsider is denied.
- **Push worker:**
  - It verifies the chat doc's participants, that the message exists and that the sender is the caller.
  - If the recipient has blocked the sender, it skips with no push.
  - The payload carries the first name and uid only, never the message text.
  - The notification tag is per sender.
- **The P2 gap is closed:** direct reports (`contextType:'direct'`, id `reporter_direct_pair`) are allowed for participants only and denied for outsiders.
- **Unchanged (by design):** any signed-in user can still open a DM with any uid. That is now reportable and blockable.

### Consented live meetup map

- Sharing starts only from an explicit user action (`startSharing`), and consent is stored per request.
- The partner's location is observed **only while you are sharing yourself**, so it is reciprocal on the client.
- Sharing stops automatically on these events, deleting the user's own doc (`stopLiveLocation`):
  - a terminal status, a block, or the sharing window closing;
  - leaving the screen (except across a rotation or the Meetup → Live Walk handoff).
- Updates go out every 15 s with accuracy ≤ 100 m. The document's lifetime is at most 40 min (35 in the client).
- **Rules:**
  - You can write only your own doc.
  - Writes need an ACCEPTED request (NOW, or PLANNED from −30 min to +duration+120 min).
  - A block in either direction denies both reading and writing.
  - Outsiders are denied.
  - The field set is fixed and `deleteAt == expiresAt`.
  - Only the owner can delete.

### Proximity prompt

- It appears only when **both** sides are sharing with fresh fixes (≤ 30 s), each accuracy is ≤ 50 m (combined ≤ 75), the distance is ≤ 100 m, and this holds in 2 samples at least 4 s apart.
- Cooldown is 5 min and snooze 2 min. It re-arms only after moving more than 150 m apart.
- It is local only; nothing new is uploaded. 8 unit tests cover it.

### Account deletion and privacy

- **P1 is fixed:** account deletion now deletes `friends/*` and the user's own liveLocations docs. Direct chats (preview and messages) are disclosed as retained until their 29-day deleteAt.
- **P3:** the privacy policy now says auto-route is on by default. The Play background-location declaration is still needed.

## Issues

- **L1 (fix before real testers or Play; strongly recommended in this rules publish).** The liveLocations read rule does not check expiry or status. Two tests confirm the partner can still read the **last exact coordinates** after expiry, and after the walk is COMPLETED or CANCELLED. The client deletes on stop, but if the app is killed or offline the doc stays. PLAY_RELEASE_NOTES says TTL is not enabled (Blaze was declined), so it may stay **indefinitely**.
  - **Fix (rules only):** add `&& resource.data.expiresAt > request.time` and `&& get(request).data.status == 'ACCEPTED'` to `allow read`.
  - **Optional:** `allow delete` for the partner once the doc has expired, so stale docs can be cleaned up.
- **P4 (still open, Play only).** There is still no in-app link to the web privacy policy (`PRIVACY_POLICY_URL` is unused).
- **TTL decision.** Without TTL, direct-chat previews and messages, walk messages and stale live locations are never deleted server-side. This conflicts with the "29 days" wording in the policy. Mahmoud needs to decide on TTL/Blaze, or the policy needs rewording, before Play.
- **The stranger-DM model is unchanged.** It is reportable and blockable now; consider restricting it before Play given the 13+ audience.

## Two-phone test checklist (after publishing and deploying)

1. **DM and push.** A sends B a direct message with B's app in the background. B gets a push showing only the name, and the inbox shows an unread badge and the preview. Opening it clears the unread state; B replies and A gets a push.
2. **Block.** B blocks A. A's next DM fails, and no push arrives.
3. **Report.** Report from a direct chat. A second report on the same chat is disabled.
4. **Live meetup.** On an accepted Walk Now, open the meetup map.
   - Neither phone sees the other until **both** tap share.
   - Then both markers appear and update about every 15 s.
   - Stop sharing on one phone. That marker must disappear on the other phone within about 1 min.
5. **Proximity prompt.** Walk towards each other outdoors. The prompt should appear once within about 100 m, and not again for 5 min unless you separate by more than 150 m.
6. **Meetup to walk handoff.** Start walking together from the meetup screen. Sharing should continue into the live walk and stop when the walk ends.
7. Repeat the walk-flow checklist from REVIEW_90dcb4c and REVIEW_faca42b.
