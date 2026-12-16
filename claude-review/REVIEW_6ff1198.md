# Claude review: 6ff1198 (play/final), no code edits, nothing published

**Verdict: PASS. Safe to ship as an app-only change.** Nothing needs publishing to mashy1.

## Commit

- **Full hash:** 6ff1198273759fa1d0606b74bdd7071166ef3259, contained in origin/play/final.
- **Relationship:** the direct child of b860d63.
- **Unchanged since b860d63:** firestore.rules, firestore.indexes.json, firebase.json, public/** and push-worker/. App-only: `Dates.kt`, `Notifications.kt`, `TrackingService.kt` and one test.

## What it actually does

This is **not a new notification.** It refreshes the **existing ongoing step-counter (foreground-service) notification** at midnight, so yesterday's steps don't linger on it.

1. **`Dates.millisUntilNextMidnight(now)`:** the time until the next **Africa/Cairo** midnight (`atStartOfDay(CAIRO)`, at least 1 ms).
2. **`TrackingService.onCreate`** starts `dayRolloverJob`: a loop that runs `delay(untilMidnight + 1 s)`, then `refreshNotification(force = true)` and a widget update. It then recomputes for the next midnight.
   - The job is cancelled in both service-stop paths.
3. **`refreshNotification`:**
   - If a live walk is running, it shows the walk's steps and km.
   - Otherwise it shows `repository.today().steps` (today's row).
   - It now also stores `cached_steps_date`.
4. **`currentStepsHint()`** (used before the first real refresh after a restart) returns 0 when not walking **and** the cached date isn't today. Mid-walk it keeps the cached value.
5. **The notification shows the time of its last update** (`setWhen(now)` + `setShowWhen(true)`). `setOnlyAlertOnce` is unchanged, so refreshes are silent.

## Edge cases

| Case | Behaviour |
|---|---|
| Timezone | Cairo midnight, consistent with the app's day keys (`Dates.today()`). Users in another timezone see the rollover at Cairo midnight, the same as every other day boundary in the app. |
| Egypt DST (transitions at 00:00) | `atStartOfDay(CAIRO)` resolves the gap or overlap correctly, so it is safe. |
| App closed | The service keeps running (FGS), so the refresh still happens. |
| Service killed or device reboot | The job dies with the service. It is rescheduled in `onCreate` when the service restarts (sticky restart, or BootReceiver if counting is opted in). |
| Counting not opted in | There is no service and no notification, so nothing to refresh. |
| Offline | Purely local, with no network. |
| Notification permission off or muted | Same ongoing notification ID, re-posted silently; no new alerts. With POST_NOTIFICATIONS denied, nothing is shown, as before. |
| Duplicates | None. The same notification is updated in place, and only one job runs per service instance (cancel before launch). |
| Crossing midnight during a walk | Keeps showing the live walk's steps, which is correct. |
| Privacy | No new data and nobody else notified. Local only. |

## Non-blocking notes

- **Late refresh in deep sleep.** `delay()` uses monotonic time, which does **not** advance while the CPU is suspended (Doze), and the service holds no wake lock. The midnight refresh can therefore run later than midnight: after the device wakes, plus the remaining delay. In practice, the first new-day step event usually corrects the count sooner. If exact timing matters, use `AlarmManager` (inexact, or `setAndAllowWhileIdle`), or a dynamically registered `ACTION_TIME_TICK` check.
- **Clock or timezone changes** aren't observed. The scheduled delay was computed earlier, so a manual clock change shifts this one refresh; the next loop iteration self-corrects. Registering `ACTION_TIME_CHANGED` / `ACTION_TIMEZONE_CHANGED` to reschedule would fix it.
- **One-time «0 steps» right after this update.** Existing installs have no `cached_steps_date`, so on the first service restart after updating (not walking) the hint shows 0 until the first refresh reads today's row, typically within seconds. This is cosmetic, and only that first time.
- **The «last updated» time** now shows on the ongoing notification. It is cosmetic; some users may find a changing timestamp noisy.

## Tests run

| Suite | Result |
|---|---|
| Unit tests | 529/529 pass (+1: `millis until next Cairo midnight`, covering 23:57 → 3 min and 01:55 → 22 h 05 min) |
| Lint | 0 errors |
| Rules | Not run: rules are unchanged |
| Push | Not run: the push Worker is unchanged |

There is no on-device run, and there is no test for DST dates or deep-sleep behaviour.

## Blockers

None.
