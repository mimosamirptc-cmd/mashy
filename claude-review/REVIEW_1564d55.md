# Claude quick review: 1564d55 (play/final), no code edits, nothing published

**Verdict: PASS. Safe to ship as an app-only change.** Nothing needs publishing to mashy1.

## Commit

- **Full hash:** 1564d5518da623eec46e0406ec29ec1941b54504, contained in origin/play/final.
- **Relationship:** the direct child of 549ca45 (last published).
- **Unchanged since 549ca45:** firestore.rules, firestore.indexes.json, firebase.json, public/** and push-worker/. App-only.

## What the diff does

- **Removes the CSV export** from History: `CsvExport.kt`, its UI card and strings, and `CsvExportTest` (8 tests). No other code references remain.
  - The JSON backup export/import (Settings → Backup, via `ACTION_CREATE_DOCUMENT`) still exists, so users can still get their data out.
  - The `FileProvider` stays in the manifest. It is still used elsewhere and is harmless.
  - The privacy policy and web pages never mentioned CSV, so there is nothing to update there.
- **Walk-card thumbnail:**
  - A route with 2 or more distinct points draws as a mini map: a faint 4×4 grid, a thicker rounded line, and white start and end dots.
  - With no route, it shows a «location off» icon with «GPS was off / الـGPS كان مقفول».
  - When all points are in the same place, it shows a pin and no text.
  - The detail screen's «No GPS track» text becomes the same «GPS was off».

## Entitlement and privacy

- History reads only the phone's local Room database (`walksPage`, `deleteWalk`, detected-workout suggestions). There are no Firestore reads.
- Each phone therefore shows only its own walks. That is unchanged, and account switching wipes local data as before.
- No new data leaves the device. Removing an export path, if anything, reduces exposure.

## Tests run

| Suite | Result |
|---|---|
| Unit tests | 528/528 pass (= 536 − 8 removed CsvExportTest) |
| Lint | 0 errors |
| Rules | Not run: rules are unchanged |
| Push | Not run: the push Worker is unchanged |

There is no on-device run for this UI change.

## Non-blocking notes

- **The «GPS was off» wording can be inaccurate.** A walk can lack a route even with GPS on: no fix indoors, location permission denied, auto-route turned off, a very short walk, or an older walk from before route recording. «No route recorded» was more accurate. Suggest «No route recorded» or «No GPS route».
- **Thumbnail grid loop:** the step is `size.width / 4`. With a zero-width canvas and non-zero height, the vertical loop would never end. The thumbnail is a fixed 84×84 dp box, so this can't happen today, but guard `step > 0` if the composable is reused.
- **CSV export removed:** if any user relied on it, there is now only JSON backup. This is a product decision, not a defect.

## Blockers

None.
