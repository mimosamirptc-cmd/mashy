# Mashy — Play release notes (privacy / declarations)

Prepared 2026-12-13. Nothing here is deployed or published yet.

## versionCode policy

Bump `versionCode` for every Play upload (internal, closed or
production) and never reuse a code Play has seen, even after a
rejected or withdrawn release. `versionName` is user-visible.

## Remaining operator steps (Mahmoud)

1. **[TODO-CONTACT-EMAIL]** Create the contact email, then replace
   every `[TODO-CONTACT-EMAIL]` placeholder in `public/index.html`,
   `public/privacy/index.html`, `public/delete-account/index.html`
   and `PRIVACY_POLICY.md`. Do not publish to Play with the
   placeholder in place.
2. Deploy Firebase Hosting (`public/` → https://mashy1.firebaseapp.com,
   pages at `/privacy` and `/delete-account`; config in
   `firebase.json`, project `mashy1` in `.firebaserc`).
   `firebase.json` also declares Firestore rules/indexes, so
   `firebase deploy --only firestore:rules,firestore:indexes`
   publishes both from this repo.
3. Publish `firestore.rules` **before** shipping the client that
   sends message `deleteAt` — older live rules would reject sends.
4. Enable Firestore TTL policies: `walkRequests.deleteAt`,
   collection-group `messages.deleteAt`, and the match doc
   (`private/match.deleteAt`). Until then deletion dates are
   scheduled, not executed.
5. Confirm map-tile provider entitlement before scaling (below).

## Age

Mashy is **13+** (Mahmoud's decision, 2026-12-13; not 18+).
Onboarding accepts a birth year making the user 13–120
(self-declared, stored on device only, never uploaded) and the
onboarding copy states 13+. Stranger-meetup safety controls are
documented in the privacy policy: block/report, district +
rounded approximate distance only, exact coordinates never shown
or stored in Firestore, manual SOS share to trusted contacts.

Play target-audience declaration should therefore be 13+ (not
designed for children under 13), matching the policy and the app.

## Account deletion (Play requirement)

- In-app: Settings → Delete account (typed confirmation, re-auth
  when required).
- Web: https://mashy1.firebaseapp.com/delete-account — explains
  in-app deletion plus email request (account email + display
  name/city, never password), manual handling **within 7 days**,
  what is deleted and what is retained (shared request/chat
  history until its scheduled deletion date, safety reports,
  exported backups, other phones).
- Privacy policy: https://mashy1.firebaseapp.com/privacy (AR/EN).
- In-app links: Settings → Privacy & safety → Privacy policy
  (website) / Delete account (website); privacy dialog links out
  to the full policy.

## Background location / foreground service declaration

Auto-route is hidden and forced off in release/Play builds
(`BuildConfig.AUTO_ROUTE_AVAILABLE=false`); debug/M51 builds keep
it available for testing. Re-enable only with an approved
background-location/foreground-service declaration.

Mashy does **not** declare `ACCESS_BACKGROUND_LOCATION`. Precise
location in the background happens only through the foreground
service (`health|location` type, visible notification) and only
for the opt-in auto-route feature:

- Off by default. Turning it on first shows a prominent
  disclosure (Settings switch → dialog) explaining background GPS
  use, the 300-step / 3-minute real-walk gate, on-device-only
  route storage, no upload, no separate background-location
  permission, and how to turn it off. Nothing is enabled until
  the user taps Allow; switching off needs no dialog.
- Suggested Play foreground-service (location) declaration text:
  "Mashy records the route of an automatically detected walk
  only if the user opts in after an in-app disclosure. GPS starts
  only once the walk looks real (300+ steps or 3 minutes of
  continuous stepping), runs in a foreground service with a
  visible notification, and the route is stored only on the
  device and never uploaded. The user can turn it off at any
  time in Settings. Mashy does not request background-location
  permission."
- Live walks are user-started in the foreground; Buddy uses a
  coarse area cell + district only; SOS location is shared only
  when the user taps Send in SMS/WhatsApp.

## Map tiles (provider policy)

- Provider is operator configuration, not hardcoded entitlement:
  `MAP_TILE_URL_LIGHT/DARK` + `MAP_ATTRIBUTION_LIGHT/DARK`
  BuildConfig fields in `app/build.gradle.kts`. Defaults are
  keyless OpenStreetMap (light) and Esri World Dark Gray Base
  (dark). **No API key is invented or stored in the repo**; if a
  chosen provider needs one, the operator supplies their own
  template and matching attribution.
- Enforced in `RouteMap.kt`: distinct User-Agent naming the app
  with the privacy-page contact URL, always-visible attribution
  matching the configured provider, disk cache served without
  network for 7 days (OSMF tile-policy minimum; stale copy is the
  offline fallback after that), at most 2 concurrent tile
  downloads, at most 9 tiles per map, no prefetch/bulk/offline
  download, no no-cache headers.
- Before scaling on Play, confirm entitlement under the OSMF tile
  usage policy and Esri's basemap terms, or point the templates
  at a provider/server Mashy is entitled to use.

## Message retention alignment

Chat messages now carry `deleteAt` = the parent walk request's
`deleteAt` (or now + 29 days for a pre-BZ parent without one),
inside the `validMessageDeleteAt` rules bound (parent value or
≤ request.time + 30d). Covered by `WalkRequestTimingTest`
(client arithmetic) and `firestore-tests/` (rules bounds).
