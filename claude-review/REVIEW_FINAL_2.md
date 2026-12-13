# Claude review — batch/final-2 @ 2202604

**Verdict: not ready for Mahmoud's M51 test yet; small fixes needed (FIX-M51 below, about one short batch). Not ready for Google Play.**

Reviewed on 2026-12-13. Environment: API 33 emulator (M51 size, 1080×2400/420dpi) with the local Firebase Auth/Firestore emulators running the branch's **unpublished** `firestore.rules`. The QA build uses `-PqaEmulator=true` (emulator endpoints only; the app code is unchanged).

## What passed

| Check | Result |
|---|---|
| Unit tests | 513/513 pass |
| Lint | 0 errors (158 warnings) |
| Rules tests | 57/57 pass: 36 from the repo + 21 new ones in `rules_extra_final2.test.mjs` |
| Account deletion (fresh sign-in) | Real server state checked after deletion (table below) |
| Local wipe after deletion | Lands on onboarding; profile, walks and contacts are gone |
| Report | Doc written with exact fields and `createdAt` = server time; read/update/delete denied |
| F4 | Block → the ACCEPTED request becomes CANCELLED on the server |
| F1 | Onboarding weight 62 kg appears in weight history |
| F14 | Auto-route switch defaults to OFF |
| SOS SMS | `ACTION_SENDTO smsto:+20…` + `sms_body`; Messages opens; return shows «اتفتحت الرسائل لـ…، انت اللي بتدوس إرسال» |
| SOS, no Messages app | Shows the «مفيش تطبيق رسائل» error plus a WhatsApp alternative |
| SEND_SMS | Removed from the manifest |
| IME Enter | Submits login |

Server state after deletion:

| Path | After deletion |
|---|---|
| `profiles/{uid}` | GONE |
| `profiles/{uid}/private/fcm` | GONE |
| `profiles/{uid}/blocked/*` | GONE |
| Firebase Auth user | GONE |
| `walkRequests` ACCEPTED (creator) | CANCELLED, kept (name kept) |
| `walkRequests` COMPLETED | Kept, name inside |
| `messages` sent by the user | Kept indefinitely (no deleteAt yet) |
| `private/match` | Kept |
| `reports` filed by the user | Kept, with `reporterUid` |

## FIX-M51 — must fix before Mahmoud installs on the M51

1. **Account deletion dead-ends.**
   - **Problem.** `deleteAccount` returns `REAUTH_REQUIRED` whenever the last sign-in is older than 5 minutes. That covers every real user, including Mahmoud. The dialog only shows «سجّل دخولك تاني» with no button. `reauthenticateWithEmail/Google/PhoneCode` exist but nothing calls them, and the strings `fx_acct_delete_reauth_title` / `fx_acct_delete_password_hint` are unused.
   - **Reproduced.** Even right after a sign-in on the emulator, the slow device passed 5 minutes before the tap.
   - **Fix.** On `REAUTH_REQUIRED`, show inline re-auth: a password field for email accounts, the Google picker for Google accounts, and the SMS code for phone accounts. On success, retry `deleteAccount` automatically. Also show `fx_acct_delete_success` (currently unused) before navigating to onboarding. Play reviewers will test this path.
2. **Birth year is formatted as a number with a separator.**
   - **Problem.** Me shows «١٬٩٩٠ · أنثى» (EN «1,990 · Female»).
   - **Fix.** Use plain digits for the year: Arabic-Indic digits without a separator, e.g. `toArabicDigits(year.toString())`. Add a unit test.
3. **Placeholder meeting places shown as real.**
   - **Problem.** «أماكن لقاء مقترحة: Dokki Loop (٣٫٢ كم) · Haram Park Circuit (٢٫٨ كم)» come from `Seed.ROUTES` (`Repository.kt:105`). These are invented route names and distances shown to real users, which breaks the no-placeholder-data rule. The bug predates this batch; I missed it in earlier reviews.
   - **Fix.** Remove the seeding and the «أماكن لقاء مقترحة» block, or show only routes the user saved themselves. SeedCleanup should delete the already-seeded rows.
4. **SOS is reachable only after dismissing a dialog.**
   - **Problem.** The «لسه بتمشي؟» modal appears when steps stop, which is exactly the emergency case, and it covers the SOS button.
   - **Fix.** Either add an SOS action inside the dialog, or make it a non-modal banner that leaves SOS usable.
5. **The SOS hold counts loop iterations, not time.**
   - **Problem.** `heldMs += 16` per `delay(16)` iteration. On a slow or janky device, a 2 s hold becomes much longer; on the emulator it took more than 15 s.
   - **Fix.** Measure with `SystemClock.uptimeMillis()` from the press start.
6. **The SOS error appears below the fold.**
   - **Problem.** On the M51 size, «مفيش تطبيق رسائل…» and the WhatsApp alternative render under the visible area of the sheet.
   - **Fix.** Scroll to the status or error with `bringIntoView` when it is set.
7. **The deletion scope is wrong about reports.**
   - **Problem.** `AccountDeletionPolicy.scopeFor` and the KDoc say "reports: NONE_EXISTS", but this batch adds a `reports` collection.
   - **Fix.** List reports filed by the user as retained (rules deny client delete) in the scope list, the delete dialog text and PRIVACY_POLICY.

## Should fix (not blocking M51)

- **Login reports a timeout although sign-in succeeded.**
  - **Problem.** It showed «الطلب أخد وقت طويل», but the FirebaseAuth log shows the user signed in and Account shows «اتسجل دخولك». On a slow network the user sees an error while actually signed in.
  - **Fix.** After a timeout, re-check `auth.currentUser` before showing the error and navigate if signed in.
- **The weight trend says «No weight entries yet» while history has one entry.** Fix the empty-state text to something like «محتاج وزنين على الأقل للرسم».
- **The auto-route subtitle is tiny** (FitText shrinks it to about 9sp). Shorten the text instead of shrinking it.
- **Auto-route will probably not get background GPS on Android 14.**
  - **Problem.** TrackingService is started from boot (health type). Location updates without `ACCESS_BACKGROUND_LOCATION`, while the app is in the background, will likely be denied or empty.
  - **Next step.** Verify on the M51. For Play, keep auto-route out of the Play build or gated, because it is background location: a declaration plus a video.
- **Deletion leaves some local state.**
  - Prefs survive: `mashy_prefs` sos_channel, `mashy_auto_route`, the monthly goal, reminders.
  - Health Connect permissions are not revoked (`HealthConnectClient.permissionController.revokeAllPermissions()`).
  - The device FCM token is not deleted (`FirebaseMessaging.deleteToken()`).
- **Rules: reports** (gaps proven by the extra tests).
  - **Gaps.** Anyone signed in can report any uid with any made-up `requestId`. There is no length limit on `reportedUid` and no dedupe.
  - **Proposal.**
    - Use doc id = `reporterUid + '_' + requestId`. Because `update: if false`, this gives one report per request per reporter.
    - Require the reporter to be a participant: `get(/databases/$(database)/documents/walkRequests/$(request.resource.data.requestId)).data` creatorUid/accepterUid contains `request.auth.uid`.
    - Require `reportedUid` to be the other participant.
    - Require `reportedUid.size() <= 128`.
- **Rules: messages deleteAt.**
  - **Problem.** Any timestamp is accepted, including 100 years ahead (proven by a test).
  - **Fix.** Require `deleteAt == get(parent).data.deleteAt` or `<= request.time + duration.value(30,'d')`.
  - **Note.** The client still does not send deleteAt (by design, until Mahmoud publishes), so messages are retained forever for now.
- **After a report, offer «تحظره كمان؟»**, and say in the copy that reports are reviewed manually (there is no admin tool on Spark).
- **The 1:1 chat header shows a «أعضاء المجموعة» icon.** Hide it for request chats.
- **`allowBackup="true"`.** Health and SOS data go into Android/Google backup. Either exclude the DB via `dataExtractionRules`, or keep the disclosure in the privacy policy (it is already mentioned).

## Remaining Play blockers (unchanged by this batch)

1. **targetSdk** is still 34 (needs 36; edge-to-edge and predictive back). PLAY-4.
2. **Signing and build.**
   - `app/keystore/debug.keystore` is still committed and is the signing key.
   - There is no release buildType with R8.
   - PLAY-5 (Mahmoud decision #9).
3. **Boot-started always-on FGS** (health) is unchanged. It is the main FGS review risk; opt-in is still needed (decision #2).
4. **PRIVACY_POLICY.md gaps.**
   - It still has `[TODO date]` and `[TODO email]`.
   - It is missing: the age limit; reports (stored, retained); auto-route background GPS; map tiles (Esri/OSM get IP + tile coordinates); retention periods (messages and requests have no stated period).
   - It is not hosted yet, and there is no in-app link to its URL (the dialog is text only).
5. **No web account-deletion URL** (decision #4).
6. **Firebase console work (Mahmoud).**
   - Publish the rules.
   - TTL on `walkRequests.deleteAt`.
   - Collection-group TTL on `messages.deleteAt`.
   - TTL or cleanup for `private/match` and `reports`.

## Not re-verified on the emulator

These rely on Milo's unit tests and code reading:

- F3 (chat header with keyboard; `adjustResize` + RootShellLayoutTest)
- F5 totals including GPS
- widget
- food features
- CSV export
- health reminders

A real SMS send needs the M51 (the emulator has no SIM).

## M51 checklist after FIX-M51

1. Delete Mahmoud's test account (not his main one): long session → re-auth → success.
2. SOS SMS: Messages opens pre-filled → send manually to a real trusted number.
3. SOS during «لسه بتمشي؟».
4. Turn auto-route on → walk 5+ minutes with the app in the background → is a route saved?
5. Battery after 24h with auto-route off.
