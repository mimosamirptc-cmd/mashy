# Claude review: b860d63 (play/final), no code edits, nothing published

**Verdict: PASS. Safe to ship as an app-only change.** Nothing needs publishing to mashy1.

## Commit

- **Full hash:** b860d63d3d551040c30b74aee5852a95b28a212c, contained in origin/play/final.
- **Relationship:** the direct child of 1564d55.
- **Unchanged since 1564d55:** firestore.rules, firestore.indexes.json, firebase.json, public/** and push-worker/. App-only: `LiveWalkScreen.kt` plus strings.

## What changed

1. **The B14 auto-start is removed.** Centre Walk now lands on a **pre-start** screen and **creates no session** until the user taps «Start walk» (`startSoloWalk`).
2. **The pre-start screen offers:**
   - **Permission granted and location on:** a 320 dp live map (no route) centred on the last-known or fresh fix, with «Location is on. Your route will be recorded on the map.»
   - **Location services off:** «GPS off» with a button that opens system Location settings.
   - **Permission missing:** the existing location explainer sheet, then the system prompt.
   - **Always:** Start walk (steps-only if GPS is unavailable) and Back.
3. **Granting the location permission pre-start does not start the walk or `TrackingService`.** The launcher only starts tracking if a session already exists.
4. **Permission and location state** are re-read on load and on resume (for example on returning from Settings).
5. **The fix-acquisition loop** now also runs pre-start, but only when the permission is granted and location is on. It only centres the map locally; nothing is uploaded.
6. **The no-session poll** (adopting a Buddy or notification-started session) now runs on every pre-start view. It still only *adopts* a session from Room and never creates one.
7. **Copy:** «Ready to walk?», «Your walk has not started yet…», and the centre-button accessibility label «Open walk».

## Edge cases checked (code)

- **Cancel:** Back on pre-start (`onWalkFinished`) leaves nothing behind. There is no session, no service and no cloud write.
- **Duplicate start:** guarded as before. `starting` is a synchronous guard plus `enabled=!starting`, and `startSoloWalk` re-checks `getLiveSession()` and adopts an existing session instead of creating a second.
- **A walk ended externally** (notification Stop) while the screen is open falls to pre-start. It is not resurrected, because the poll only adopts an existing session.
- **Load failure:** the earlier `loadError` branch still takes precedence, with its retry and Back.
- **Buddy walks are unaffected.** Chat «Start walking together», Meetup and Buddy all call `startLiveWalk(BUDDY…)` and start `TrackingService` **before** navigating, so they land on the live walk, not pre-start.
- **Offline:** a solo start is local (Room plus service), so it works offline. Only the map tiles need network, and the map has its own fallback.
- **Missing permission or location:** Start still works (steps only). The post-start location explainer (B15) still applies.
- **Entitlement:** the screen only reads the device's own location and the local session. There are no cloud reads or writes, and no data exposure.

## Tests run

| Suite | Result |
|---|---|
| Unit tests | 528/528 pass |
| Lint | 0 errors |
| Rules | Not run: rules are unchanged |
| Push | Not run: the push Worker is unchanged |

There is no on-device run, and there are no UI tests covering this screen.

## Non-blocking notes

- **Quick Settings toggle not detected:** if location is toggled from Quick Settings without leaving the app (no `onResume`), the pre-start state stays stale until the next resume. Suggest a `LocationManager.PROVIDERS_CHANGED_ACTION` receiver, or a short re-check.
- **Possible pre-start flash** after Finish or Discard, before navigating away, in the moment `finishDone` is true and `finishedWalk` is null. This is cosmetic.
- **Extra tap:** shortcuts that said «Start walk» (Today CTA, widget or notification routes to `LIVE_WALK`) now open pre-start and need a second tap. That is intended by this change. Check that the labels don't promise an immediate start.

## Blockers

None.
