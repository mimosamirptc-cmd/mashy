# Claude quick review: 94f6330 (play/final), no code edits, nothing published

**Verdict: PASS. Safe to ship as an app-only change.** Nothing needs publishing to mashy1.

## Commit

- **Full hash:** 94f6330f12620810ac98d61db58162f6ce04c3ef, contained in origin/play/final.
- **Relationship:** the direct child of 8f9c3ea (1 commit after it).
- **Unchanged since 8f9c3ea:** firestore.rules, firestore.indexes.json, firebase.json, public/** and push-worker/. App-only.
- **Diff:** `BuddyScreen.kt` (+85/−22), plus 2 new strings in EN and AR.

## Duplicate friends

- **Root cause:** a UI problem, not a data problem. A friend was rendered twice: once in «My friends» and again in the general walker list.
  - Server-side duplicates were already impossible: the friend doc id is the friend's uid (`profiles/{me}/friends/{friendUid}`), and `setFriend` is an idempotent `set`/`delete` on that id.
- **The fix:** the general list now shows `walkers.filterNot { it.uid in friendIds }` with keys prefixed `other-`, so a friend appears only under «My friends». No cleanup is needed, because no duplicate documents can exist.
- **Races and retries:** both Add paths are now guarded by `friendBusyId` (one in-flight call), so a double tap does nothing extra. Retrying an Add re-sets the same doc. A repeat Add after a remove sends another `friend_added` push; the worker already dedupes per pair per day.
- **"Both directions":** friendship is one-directional and private by design. My list is only `profiles/{me}/friends`. The other person's list is separate and not affected.

## Confirm remove

- **Removing:** every Remove (from «My friends», the walker card or the profile path) now opens a confirm dialog: «Remove this friend? / تشيله من أصحابك؟» with the friend's name.
- **Cancel or dismiss:** only clears the target; nothing is written. Dismiss is disabled while a call is in flight.
- **Confirm:** runs `setFriend(myUid, target, false)`.
  - On success: the friend is removed locally and the dialog closes.
  - On failure: «That did not work. Try again.» appears and the dialog stays open, so nothing is lost.
- **Stale dialogs:** if the target is no longer a friend (for example the listener updated) or is no longer listed, the dialog auto-closes.
- **Removing someone else's friendship:** not possible. The client only writes `profiles/{myUid}/friends/...`, and the published rules (unchanged) allow friends reads and writes by the owner only. That was covered by the friends rules tests in the faca42b review.

## Tests run

| Suite | Result |
|---|---|
| Unit tests | 534/534 pass |
| Lint | 0 errors |
| Rules | Not re-run: firestore.rules is unchanged since 8f9c3ea and is already published |
| Push | Not re-run: push-worker is unchanged |

There is no on-device run for this UI change.

## Non-blocking notes

- **Friends outside the recent-50 list are hidden.** «My friends» is built from the 50 most recent profiles, so a friend whose profile isn't in that list doesn't appear anywhere. This is pre-existing. Load friends by id instead.
- **Misleading empty state.** When every listed walker is a friend, the general list shows the «no walkers» text, which reads slightly oddly.
- **Rotation during a remove.** If the phone rotates mid-remove, the dialog re-opens briefly until the friends listener confirms the removal. This is cosmetic.

## Blockers

None.
