# Claude review: play/final @ 589b110 (independent, no code edits)

**Verdict: fixes required before Mahmoud's two-phone test.** One blocking bug: R1 below (mutual Walk Now). Everything else in the brief passed or is minor.

## How this was tested

- **Builds and tests:** 541/541 unit tests pass; lint has 0 errors. Rules tests are 61/61, including 6 new tests in `rules_mutual_589b110.test.mjs`, which replay the exact client writes of `claimMutualMatch`, the partner cancel, and the denied cases.
- **Phone A:** debug QA build on an API 33 emulator at M51 size.
- **Phone B:** a second real test account. Every one of its writes went through the Firestore REST API with its own ID token, so the unpublished play/final rules were enforced. Local Auth and Firestore emulators were used throughout.
- **Not verifiable here:** map tiles. The sandbox emulator has no internet, so the map shows its honest «Map unavailable» state.

## Results against the brief

| Fix | Result |
|---|---|
| Mutual Walk Now transaction | Server **PASS**, UI **FAIL** (R1). The later requester claims the earlier request: earlier = ACCEPTED, own = CANCELLED, private/match written, rules allow it, blocked pair denied. But phone A then shows «Request finished — This request was cancelled». Reproduced 2/2. |
| Accept crash (keys, casts, MapLibre lifecycle) | **PASS.** Accept from the Buddy list works and the list shows the accepted card. A malformed OPEN doc (string ints, string expiresAt, numeric name) caused no crash and stayed hidden. No crash logged anywhere in the session. LazyColumn keys are now prefixed per section. |
| SOS with no contacts | **PASS, minor layout issue (M2).** The red SOS button is shown with an «Add a trusted contact» hint. Tapping it opens the SOS card with name/phone/Add contact. |
| Live map shows immediately, not black | **PASS for non-black.** The surface colour is shown with a spinner, then a message. Real OpenFreeMap tiles must be confirmed on the M51. |
| Summary only after the walk ends | **PASS.** Nothing is shown during the walk; Walk summary appears after «End and save». |
| Partner end sync | **PASS.** B marks COMPLETED → A's live walk auto-finishes with «Your walking partner ended the walk…» and the summary. A «End and save» → server COMPLETED. A «Discard» → server CANCELLED. |
| Calories out hidden until profile complete | **PASS on the Food card.** It shows «Add your height and weight…» and no Out/Difference numbers. See M3 for other screens. |

Other checks:

- Normal path (A waits, B accepts) has no regression: the screen switches to «Someone accepted».
- MapLibre `.so` files are 16 KB aligned. The debug APK is 68 MB (all ABIs); the AAB will split by ABI.

## Required fixes (priority order)

### R1 (BLOCKER): mutual match leaves the claimer on «This request was cancelled»

**Cause, from the code in `WalkNowSearchScreen.kt`:**

1. `claimMutualMatch` commits: own request → CANCELLED, other request → ACCEPTED.
2. The `observeMyRequests` listener fires before the claim coroutine resumes. `effectiveRequestId` is still the own id, so `request` becomes the own **CANCELLED** request.
3. The claim effect is keyed on `request?.status`, so that change **cancels the claim coroutine** before `effectiveRequestId = candidate.id` runs.
4. The fallback in the listener (`?: list.firstOrNull { it.id in mutualAttemptedIds && ACCEPTED }`) never runs, because the own request is still found first.

**Result:** phone A is stuck on «Request finished / cancelled». Phone B sees «accepted» and waits. The walk only becomes visible to A in the Buddy tab.

**Fix (any one of these):**

- In the listener, prefer the request in `mutualAttemptedIds` that is ACCEPTED with `accepterUid == me` over the own request when the own request is CANCELLED.
- Set the switch target before or inside the transaction result, using `withContext(NonCancellable)` after commit.
- Stop keying the claim effect on `request?.status`.

Add a unit or Robolectric test for "own CANCELLED + attempted ACCEPTED ⇒ show accepted".

### Minor (not blocking the two-phone test)

- **M1. Stale actions after a walk ends.** After a walk is CANCELLED or COMPLETED, the chat header still offers «Start walking together» and «Cancel walk». Tapping them does nothing (no walk is created). Hide both for terminal statuses.
- **M2. SOS contact form on the live screen.**
  - The card renders under the stats. With the keyboard open, «Close» sits under the bottom action bar.
  - Taps on Phone land on the keyboard, so typed digits went into Name.
  - Fix: add `imePadding` or `bringIntoView`, or open it as a bottom sheet.
  - The «Add a trusted contact» hint is also shown twice (under SOS and as a chip under the map).
- **M3. Calories consistency.** Today «Walking burn», the live «Calories burned» and the summary still show a step-based kcal while Food hides «Out» until height/weight are set. Either label those as a rough estimate, or hide them the same way.
- **M4. Partner-end sync only while the live screen is composed.** The listener lives in `LiveWalkScreen`. If A has navigated to another tab during a buddy walk, A's walk keeps running until A returns. Consider moving it to the service or ViewModel later.
- **M5. Double-booking is still possible (pre-existing).** A manual Accept does not cancel the accepter's own OPEN Walk Now request, so a third user can still accept or claim it. The «already have an accepted Walk Now» guard covers creating, not being claimed.
- **M6. Before Play only.** PRIVACY_POLICY and the public pages still name Esri/OSM and do not mention OpenFreeMap (tiles.openfreemap.org now receives IP and viewed area). Update them and the Data safety notes.

## For Mahmoud's two-phone test (after R1)

1. Both phones on the play/final rules (published) and the same build.
2. Phone 1 requests Walk Now; within about 1 min Phone 2 requests Walk Now. Both should land on the accepted screen and chat.
3. Start walking together on both; end on one, and the other should auto-finish with the partner message.
4. Repeat with Discard on one phone.
5. Check the live map shows tiles immediately outdoors (OpenFreeMap), and SOS with zero contacts.
