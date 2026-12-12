# Claude review artefacts (docs only — no app code changed)

- `../CLAUDE_REVIEW_BUILD36.md` — QA report for Build 36 (c36e4dc)
- `../CLAUDE_DESIGN_AND_ROADMAP.md` — design audit, design system, screen specs, roadmap
- `../CLAUDE_PLAN_UPDATE_2026-12-12.md` — updated batch order, 50-level ladder, Firestore geohash/expiry design, checklists (supersedes the two above where they differ)
- `qa/QaReviewTest.kt` — regression tests. Copy to `app/src/test/java/com/mashy/walkers/qa/` when a batch starts.
  On c36e4dc the `BUG_*` tests FAIL by design (they prove findings) and the `OK_*` tests pass.
  Each fix batch must turn its `BUG_*` tests green.
- `qa/icon/ic_notification_stride.xml` — notification icon (Mahmoud's choice #2), traced unchanged from the original artwork; goes to `res/drawable/ic_notification.xml` in batch R1.
- `../claude-evidence/references/` — design reference images.
