# Claude review: play/final @ 5e7cfe7

**Verdict: the code is ready for the M51 test, but one console step must come first (step 1 below).**
**Not ready for Google Play yet:** the remaining work is operator and console work plus decisions, not code.

## What was checked

| Check | Result |
|---|---|
| Unit tests | 536/536 pass |
| Lint | 0 errors |
| `bundleRelease` | OK, AAB 12.0 MB |
| `assembleRelease` with R8 | OK, APK 7.1 MB |
| Manifest | targetSdk 36 / compileSdk 36, no SEND_SMS, `enableOnBackInvokedCallback`, `dataExtractionRules` |
| 16 KB alignment | OK |

The release (R8) build was signed with a throwaway QA key that is not committed. It was installed fresh on the API 33 emulator against the local Firebase emulators with the play/final rules. No R8 crash in any of these flows:

- **Sign-in:** Firebase Auth email.
- **Onboarding:** 3 steps.
- **Step-counting opt-in:**
  - "Later" means no TrackingService and no notification.
  - Allowing it asks for ACTIVITY_RECOGNITION.
  - After that, the FGS runs with its notification.
- **Chat send:** the message is stored with `deleteAt` equal to the parent request's `deleteAt`.
- **Food catalog and logging:** kotlinx.serialization works.
- **Backup export:** it reaches the share sheet. Import was not tested because the emulator has no file target.

The 1:1 chat no longer shows the «group members» icon.

## Must happen before the M51 install

1. **Publish the play/final `firestore.rules` in the console first.** The client now always sends `deleteAt` on messages. The currently live rules (BZ2-era `hasOnly` without `deleteAt`) would reject every chat send.
2. **Choose one build for the M51 and follow its install path:**
   - **Debug build (same debug key):** it upgrades in place and keeps the data.
   - **Release APK/AAB signed with the new upload key:** the signature differs, so the path is export backup → uninstall → install → import.

## Remaining before Play (no code blockers)

- **Contact email:** the `[TODO-CONTACT-EMAIL]` placeholder is still in `public/*` and PRIVACY_POLICY. Hosting is not deployed.
- **Root `firebase.json`** now has only `hosting`. `firebase deploy --only firestore:rules,firestore:indexes` from the repo root will fail. Either add `"firestore":{"rules":"firestore.rules","indexes":"firestore.indexes.json"}` (a config change, so Mahmoud approves it) or paste the rules in the console.
- **Age 13+:** this is Mahmoud's decision. The risk:
  - The app arranges in-person meetings with strangers, and teens 13–17 are in scope. Expect stricter Play review: Target audience, plus the User-generated content and Safety sections.
  - **Recommendation:** at least gate Walking Buddy / chat to 18+, even if the step counter stays 13+.
- **Auto-route background GPS without ACCESS_BACKGROUND_LOCATION:**
  - Android 14+ will not let a boot- or background-started FGS acquire location.
  - Play may treat the feature as background location.
  - **Recommendation:** hide it in the first Play release, or test it on a real Android 14+ device and be ready for the declaration.
- **Copy:** «0 minutes ago» in the EN chat header should read "just now".
- **Grandfathered opt-in:** existing users who had counting evidence are opted in automatically. That is reasonable, but say so in the release notes.
- **versionCode** is still 1. Bump it for every AAB upload after the first.

## Console order (Mahmoud)

### Firebase

1. **Firestore → Rules:** publish `firestore.rules` from play/final.
2. **Firestore → Indexes:** create the 3 composite indexes on `walkRequests`:
   - status + kind + geohash5 + expiresAt
   - creatorUid + createdAt
   - accepterUid + createdAt
3. **Firestore → TTL:**
   - `walkRequests` / `deleteAt` (collection)
   - `messages` / `deleteAt` (collection group)
   - `private` / `deleteAt` (collection group; covers `private/match`)
4. **Create the support email.** Replace `[TODO-CONTACT-EMAIL]`, then deploy Hosting: `firebase deploy --only hosting`. Check `/privacy` and `/delete-account`.

### Play and signing

5. **Generate the upload key on Mahmoud's machine.** Store it outside the repo and set the `MASHY_RELEASE_*` env vars.
6. **Build the AAB:** `bundleRelease`.
7. **Play Console:**
   - Create the app.
   - Enable Play App Signing.
   - Upload the AAB to Internal testing.
8. **Copy SHA-1 and SHA-256** for both the app-signing key and the upload key. Add them in Firebase → Project settings → Android app. Re-download `google-services.json` if its OAuth clients changed (a config commit, approved by Mahmoud). Test Google Sign-In from the Play-installed build.
9. **Fill in the App content forms:**
   - Privacy policy URL
   - Data deletion URL
   - Data safety
   - Health apps declaration (+ Health Connect permissions form)
   - Foreground service declaration with video: health = user-enabled counting with notification; location = user-started live walk
   - Target audience
   - Content rating
   - Ads: none
   - UGC/safety: block/report
10. **Closed testing:** at least 12 testers opted in for 14 continuous days, then apply for production.
