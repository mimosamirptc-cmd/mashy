# Mashy — Decisions update for Claude (2026-12-12)

Mahmoud has reviewed the QA and design/roadmap reports and made the following decisions. Please check both reports against this update and `CLAUDE_AGREED_DECISIONS_AND_SYSTEM_CHANGES.md`, then return an updated implementation plan. Do not edit code, commit, or push in this pass.

## Approved decisions

1. **Navigation:** Today / Health / Walk centre button / Buddy / Me. Settings is its own screen, preserving Mahmoud's chosen settings order. Challenges/badges move under Me. Community leaves main navigation until Phase 4 provides a real cloud feed.
2. **Push / Firebase plan:** Stay on Spark for now. UI must honestly state Buddy requests/messages appear while the app is open. Revisit Blaze + Cloud Functions before a wider Buddy launch.
3. **Walk Now range:** Implement real filtering now, not temporary hiding/labelling. Store only coarse geohash + district/area, never exact coordinates. Show approximate distance. Add request expiry. Firestore rules changes for these fields are approved in principle.
4. **Levels:** Replace the 11-level ladder with a denser 50-level ladder, first progress around 1–2 km. Keep XP formula, human groups, and metal streak ranks. Please propose/review level names and XP thresholds, and fix “Golden legend” placement/name.
5. **Font:** Bundle IBM Plex Sans Arabic + IBM Plex Sans.
6. **Phase 3 calories:** Age and gender are mandatory profile fields for BMR/calories-out. Existing users must be prompted to complete them when Phase 3 ships.
7. **Monthly goal:** Editable from 10 to 31 days, default 20.
8. **SOS:** Build two-channel SOS: SMS auto-send + WhatsApp pre-filled chat where the user taps Send. Keep the drill. Fix indoor location with a short GPS then network attempt; label network location approximate; do not delay SMS excessively.

## What Claude should return

1. Any conflicts between the two reports and the agreed-decisions log / this update.
2. Updated batch order for B0, B1, B2, real Buddy filtering/expiry, and redesign R1–R6.
3. Proposed 50-level names/thresholds with XP math and expected time to each group for a typical walker.
4. Firestore schema/rules implications for coarse geohash, district, approximate distance, and expiry — privacy-first, no exact coordinates.
5. Regression checklist Milo must pass before Claude re-review, and M51 checklist for Mahmoud.
6. Explicit missing evidence still needed from Mahmoud.
