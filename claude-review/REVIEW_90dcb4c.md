# Claude re-review: play/final @ 90dcb4c (independent, no code edits)

**Verdict: ready for Mahmoud's two-phone test.** Nothing blocks it. One precondition: the rules must be published first (see below).

## How this was tested

- **Build:** unit tests 542/542 pass; lint 0 errors.
- **Rules:** `firestore.rules` is unchanged since 589b110, where all 61 rules tests passed, including the mutual-claim and partner-cancel tests.
- **Phone A:** the QA debug build on an API 33 emulator at M51 size, against local Auth and Firestore emulators.
- **Phone B:** a second real test account that writes through the Firestore REST API with its own ID token, so the rules are enforced. For order 2, Phone B sent the exact claim transaction the app sends: private/match, accept the earlier request, cancel its own.
- **Not verifiable here:** map tiles. The emulator has no internet, so the M51 must confirm OpenFreeMap tiles load.

## Blocker R1: fixed

| Scenario | Result |
|---|---|
| Order 1: B requests first, A later (A claims) | **PASS, 2 out of 2.** A shows «Someone accepted / You accepted this request · Bassem» and stays there (watched for 30 s or more). Server: B's request ACCEPTED by A, A's own CANCELLED. Tapping Back does not cancel the matched request (it stays ACCEPTED); the Buddy tab shows the accepted walk. |
| Order 2: A requests first, B later (B claims) | **PASS.** A switches to «Your request was accepted · Bassem». |
| Tie-break | Deterministic: createdAt, then creatorUid, then id. Only the later phone claims. |

**Claim scope**

- The claim now runs in `rememberCoroutineScope`, so a status change in the listener no longer cancels it. It is cancelled only if the screen leaves composition.
- `selectSearchRequest` picks the request to show in this order: effective, then attempted-ACCEPTED-by-me, then own.
- The `onDispose` auto-cancel only touches the own request while it is still OPEN.

## M1, M5, M6: fixed

- **M1.** The chat for a COMPLETED request shows «Finished» and the chat for a CANCELLED request shows «Cancelled»; neither shows «Start walking together» or «Cancel walk» any more.
- **M5.** With an own OPEN Walk Now request present, a manual Accept of another request leaves the own request CANCELLED and the other request ACCEPTED.
- **M6.**
  - PRIVACY_POLICY and `public/privacy` now name OpenFreeMap (OpenStreetMap data).
  - The Esri and OSM tile code is unreachable: `RouteMap` and `SearchAreaMap` always delegate to MapLibre. It is still present along with the `MAP_TILE_URL_*` BuildConfig fields.
  - Nit: delete that dead code before Play, so the code matches the policy.

## Regressions: none found

- **Partner end synchronisation**
  - When B completes the walk, A's walk auto-finishes with «Your walking partner ended the walk…» and the summary.
  - When A taps End and save, the request becomes COMPLETED.
  - When A discards, the request becomes CANCELLED.
- **Accepting from the Buddy list** works, with no crash anywhere in the session.
- **The summary** appears only after the walk ends.
- **SOS with no contacts** opens the add-contact card.
- **The map container** shows its placeholder or message, not a black area.

## M2, M3, M4: not addressed, still minor, no regressions

- **M2.** Unchanged: the SOS add-contact card sits inline under the stats, and «Add a trusted contact» is shown twice. It is usable; this is cosmetic plus a keyboard-overlap issue.
- **M3.** Unchanged: the Calories code is not touched by this commit.
- **M4.** Unchanged: `LiveWalkScreen` is not touched. Sync works while the live screen is open.

## New observation (minor, pre-existing)

Messages can still be sent in a CANCELLED or COMPLETED chat. The rules allow participants to write regardless of status, and «✓ Sent» is shown. Consider disabling the input for terminal statuses, or restricting it in the rules later.

## Preconditions for the two-phone test

1. Publish the play/final `firestore.rules` in the Firebase console **before** installing. The client sends message `deleteAt` and uses the report and claim paths.
2. Create the 3 composite indexes listed in REVIEW_PLAY_FINAL, or tap the console link from the first index error.
3. Install the same build (90dcb4c) on both phones and sign each into a **different** account.
4. Use location permission «While using», have both phones outdoors and within about 1 km, and keep the internet on.
5. If upgrading from an earlier sideload with a different signature, export a backup first.

## What Mahmoud should check on the two phones

1. **Mutual Walk Now, order 1.** Phone 1 taps «Request a buddy now»; within a minute Phone 2 does the same. **Both** should show the accepted screen with the other person's name. No phone should show «This request was cancelled».
2. **Order 2.** Repeat with Phone 2 first.
3. Open the chat, exchange messages, then tap «Start walking together» on both phones. The live map should show tiles immediately (not black or blank) and the position should move while walking.
4. Ending the walk on Phone 1 should auto-finish Phone 2 with the partner message and a summary. Repeat with «Discard» on Phone 2.
5. After the walk, the chat header should show Finished or Cancelled with no walk buttons.
6. On a phone with no trusted contacts, tap SOS. It should open the add-contact card; add a real trusted number, then do one real SOS SMS test (the message is pre-filled and the user taps send).
7. Manual Accept: while Phone 1 is searching, Phone 2 accepts Phone 1's request from the Buddy list. Both phones should show the match and no duplicate walks.
