# QA of Milo's final APK (4107c2be-mashy-final.apk) — 2026-12-13

APK: com.mashy.walkers 1.0.0 (versionCode 1), **not debuggable** ✓, signed with the stable key (SHA-256 40ef2d9e…1c67, installs over Build 36).
Source: batch/p3-1 @ 829504e (= my fixes + Mahmoud edits). Unit tests on 829504e: **474/474**, lint 0 errors.
Method: emulator API 33, 1080×2400 @420dpi (= M51, 914dp), Arabic; the same commit built against local Firebase Auth + Firestore emulators running the real `firestore.rules` (the shipped APK itself needs internet the emulator doesn't have). Second user driven through REST with real ID tokens.

## Verified working
- Blank screen fixed; Today/Health/Me/Buddy render; bottom bar at the bottom.
- Sign-up by email; keyboard no longer covers the button, Enter submits; onboarding 1–3; numbers "٨٬٠٠٠" (B01).
- HC not installed: clean screen "تثبيت Health Connect / بعدين" (B06/B07).
- Calories card: BMR 1,762.5 × 0.257 day = 453 → shown 454 ✓.
- Walk: no interstitial (B14); location explainer + system prompt on first walk (B15); pause/end pinned at the bottom (B16); GPS distance + pace once resumed; new summary screen (B18).
- Buddy: fallback switch OFF by default, honest label (B20); only a NOW request is written; no lat/lng.
- Accept from user 2 (transaction incl. private/match) → "اتقبل طلبك · Sara · Maadi · حوالي ١٫٥ كم منك".
- Chat: send "✓ اتبعتت" (stored), realtime receive of user 2's reply.
- Block: confirm sheet → "المحادثة دي مقفولة", no composer; Firestore rejects user 2's message (PERMISSION_DENIED at messages.create).
- Trusted contact manual add (+20 normalisation), WhatsApp channel, drill "مش هيتبعت حاجة".
- Font 1.3: Today + Health readable, no overlap.

## Bugs (new in this APK or still open)
F1 [Med] Weight typed in onboarding (85 kg) shows in Me, but Today's weight tile says "مفيش وزن متسجل" and there's no weight history point. Save the onboarding weight as the first weight entry.
F3 [Med] Chat: opening the keyboard pushes the whole screen up — the top bar (back, ⋮) and the pinned walk card disappear while typing.
F4 [Med] After blocking the partner the walk stays "مقبول" and both "ابدأ المشي سوا" and "إنهاء المشية" are disabled — you can't cancel a walk with someone you blocked, and they still see it as accepted. Blocking should cancel the walk (or keep cancel enabled).
F5 [Med] Totals ignore GPS distance: a 0.12 km GPS walk with 0 steps → Me "٠٫٠٠ كم إجمالاً · ١ مشية", calories 0. Use GPS km when steps are missing/lower, for km totals, XP and calories.
F14 [Med — battery/privacy, code review] TrackingService.ensureAutoGps(): GPS starts on ANY step while a bout is open (a bout opens at the first step) whenever fine location is granted, and stays on until the bout ends → GPS runs whenever the person moves around the house/office, all day, with the location indicator on. Start it only after the bout passes e.g. 300 steps / 3 min, and make auto-route an opt-in setting.
F15 [Info] SOS SMS text changed ("محتاج مساعدة دلوقتي") → Mahmoud must re-test a real SMS to his own number.
F2 [Low] Live walk: the "ضيف جهة اتصال" chip under SOS overlaps the map error line; that line is MSA ("الخريطة غير متاحة. تحقّق من الاتصال").
F6 [Low] Contacts form: Enter doesn't move from name to phone; the phone field sits under the keyboard.
F7 [Low] Contact number renders "201001234567+" (bidi). Force LTR.
F8 [Low] SMS explainer pops when adding the first contact even with no channel / WhatsApp chosen (decision: only when SMS is chosen).
F9 [Low] Backup: "التراجع عن آخر استيراد" enabled with no import ever done; description lists only walks/steps/contacts.
F10 [Low] Walk summary title still "مشي مباشر"; two filled primary buttons ("مشاركة المشي", "تم").
F12 [Low] Chat pinned card before the walk starts shows "إنهاء المشية" (should be "إلغاء المشية").
F11 [Low copy] "مشاة آخرون", "تمت إضافة جهة الاتصال.", "دقيقتان الأسبوع ده", "شرب المياه" vs "المية"; block sheet assumes a male partner ("طلباته ولا محادثاته").
F13 [Low] Create-account screen: no logo / app identity, ~60% empty.
F16 [Low] HC screen title (English) is left-aligned in RTL. F17 [Low] "في Walk Now." — the period jumps to the next line (bidi).

## Missing before any Play Store release (Mahmoud's call)
- **In-app account deletion** (Google Play requires it for apps that create accounts) — none found in code/strings.
- **Privacy policy** link (health + location + contacts data) — none found.

## Not testable here
Google sign-in, Health Connect, real SMS, real step sensor, map tiles (no internet), export file picker (no DocumentsUI on this image), two real phones.
