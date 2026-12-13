# Claude review — batch/final-3 @ 617cf0a

**Verdict: ready for Mahmoud's M51 test. It is not ready for Google Play yet.**

## Build and test results

| Check | Result |
|---|---|
| Unit tests | 521/521 pass |
| Lint | 0 errors |
| Firestore rules tests | 70/70 pass (repo 36 + Milo's extra + my 15 attack tests in `rules_attack_final3.test.mjs`) |

## FIX-M51 re-check on the emulator

The emulator is API 33, M51 size, running against local Firebase with the final-3 rules (not published).

1. **Deletion after an old session, with re-auth: PASS.**
   - Signed in, then waited about 12 minutes before deleting.
   - The inline «أكّد إنك صاحب الحساب» re-auth appeared with a password field.
   - A wrong password showed an error and nothing was deleted.
   - The correct password completed the deletion and showed «اتمسح حسابك…».
   - After tapping «تم», the app went to onboarding.
   - Server state after deletion:

     | Item | State |
     |---|---|
     | Profile | gone |
     | Auth user | gone |
     | Accepted request | CANCELLED |
     | Messages | retained (as disclosed) |
     | Report | retained (as disclosed) |
2. **Birth year: PASS.** It now shows «١٩٩٠ · أنثى».
3. **Fake meeting places: PASS.** «Dokki Loop» and «Haram Park Circuit» no longer appear. On upgrade, SeedCleanup removed the rows that were already seeded.
4. **«لسه بتمشي؟» is now an inline banner: PASS.** SOS stays reachable while it is shown.
5. **SOS hold timing: PASS.** It triggers with a 3 s hold on the slow emulator. Before this fix it needed more than 15 s.
6. **SOS error visibility: PASS.** The «مفيش تطبيق رسائل» error and the WhatsApp alternative are visible without scrolling.
7. **Report scope and rules: PASS.**
   - The report doc id is `reporterUid_requestId`.
   - After reporting, the second «إبلاغ» does nothing (dedupe).
   - These are denied by the rules:
     - reporting as a stranger;
     - an invented requestId;
     - reporting a third uid;
     - an OPEN request with no accepter;
     - a random doc id;
     - a duplicate report.
   - A request cancelled after a block can still be reported.
   - Message `deleteAt`:

     | deleteAt value | Rules result |
     |---|---|
     | Parent's deleteAt | allowed |
     | +10d | allowed |
     | +100y | denied |
     | In the past | denied |
     | +31d when the parent has no deleteAt | denied |

## Minor issues (not blocking M51)

- **Stale notifications after mid-walk deletion.** Deleting the account during a live walk leaves the «لسه بتمشي؟» and «ماشي بيعد خطواتك» notifications for the deleted walk. Deletion should stop the live walk and cancel its notifications.
- **Leftover group icon.** The 1:1 request chat still shows the «أعضاء المجموعة» icon.

## Still open for Google Play (unchanged)

- targetSdk is still 34.
- The debug keystore is still in the repo, there is no release buildType, and R8 is off.
- The foreground service still starts always-on at boot.
- The privacy policy still has the contact email as a TODO. The age decision (13 vs 18) is still open, and the policy explicitly does not claim 18+.
- There is no web account-deletion URL yet.
- Mahmoud still needs to do the Firebase console steps: publish the rules, then set up TTL for `walkRequests`, `messages` (collection group), `private/match` and reports. The client starts sending message `deleteAt` only after the rules are published.
- Auto-route uses background GPS when the user opts in. For Play, it needs a background-location declaration, or it must be left out of the Play build.

## M51 checklist

1. Delete a test account (not his main one) after a long session, using re-auth.
2. Send a real SOS SMS to a trusted number.
3. Hold SOS while the banner is shown.
4. Turn auto-route on, walk with the app in the background, and check that a route is saved.
5. Check battery after 24 hours.
