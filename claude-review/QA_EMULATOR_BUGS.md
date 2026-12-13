# QA on emulator (API 33, 1080x2400, AR) — claude/qa-emulator APK (= a3f7a93 + Firebase local emulators)
B01 [High] Arabic thousands separator is U+066B (decimal) instead of U+066C. "٨٫٠٠٠ خطوة" reads 8.000. UiHelpers.formatNum (2x), Levels.formatInt.
B02 [Med] Soft keyboard covers the primary button on every form (create account, onboarding 1) — no imePadding / scroll-to-focused; IME "Done" does not submit.
B03 [Low] Create-account title not aligned with subtitle (title box centered), large empty gap above the form.
B04 [Low] Onboarding step 2 validation message far from the fields; fields not marked.
B05 [Low copy] "امشِ أكتر" (MSA tanween) on onboarding step 1.
B06 [Med] Health Connect offer (after onboarding): title "Samsung Health (Health Conn…" ellipsized; body MSA ("تتم مزامنة…", "إذا لم تكن… فافتح… ثم أعد المزامنة"); offered with "ربط" on a device with no Health Connect / Samsung Health installed.
B07 [Med] HC offer without HC installed: big red MSA error "…ثبّته من متجر Play ثم اضغط «اتصال» مرة أخرى" — the button is called "ربط", not «اتصال»; the "ربط" button stays visible next to "تثبيت Health Connect" (three competing buttons). Should be: not-installed state = explain + "تثبيت" + "بعدين" only.
B08 [Low] Today: "حرق المشي ٠" has no unit; no-step-sensor card is MSA ("لا يوجد مستشعر… لذا لا يمكن…").
✅ Blank-screen fix verified on device: Today renders full, bottom bar at the bottom (a3f7a93).
PERF (emulator TCG, same code, tap→first frame of new tab):
  debuggable:     Health 5.3s, Buddy 16.7s, Me 11.5–15.6s, Today 9.9s
  non-debuggable: Health 1.4s, Buddy 5.0s,  Me 2.3s,       Today 4.8s   (≈2.3–5x faster)
  → Mahmoud runs a DEBUG (debuggable) APK: ART runs debuggable apps without AOT/profile optimisations; Compose is the worst case.
  Also main-thread I/O (StrictMode): FirestoreRepository.drainBlockOutbox commit() loop on main (Buddy resume), ProfileHost reads prefs in composition, TrackingService.start/ContextualPromptPrefs reads at onCreate. NavHost default crossfade 700ms (navigation-compose 2.7.7).
B09 [Low] Calorie unit wording inconsistent: "سعر حراري" (Steps screen), "سعرة" (Health hub/Food), "حرق المشي ٠" (no unit). Pick "سعرة".
B10 [Low copy] Steps screen badges text "حقق هدفك النهاردة" (MSA imperative) → "حقّق".
B11 [Med] Add-food sheet opens half-expanded; after picking a food, the unit/quantity/"ضيف" section is off-screen — user must know to drag the sheet up. Open fully (skipPartiallyExpanded) or scroll to the selection.
B12 [Low] Sleep empty state says "أو اربط Health Connect" on a phone where HC is unavailable (the card below says so); the "آخر ٧ ليالي" section shows the HC card instead of an (empty) chart.
B13 [Med] Log-sleep sheet opened at 03:08: defaults 23:00→07:00 for "ليلة السبت ١٢" → wake time is in the future, so "حفظ" is disabled with NO message saying why. Needs an inline reason ("وقت الصحيان لسه ما جاش") or a default wake ≤ now.
B14 [Med] Tapping the centre "مشي" opens an old, un-redesigned interstitial "مشي مباشر / بدء مشي فردي الآن؟ / لا يوجد مشي جارٍ بعد. ابدأ مشياً فردياً جديداً أو ارجع." — full MSA, extra tap before the walk starts. Should start (after the location explainer) straight into Live walk.
B15 [High] Starting a walk never asks for location: no explainer, no system prompt — the walk starts with "لا يمكن لمشي استخدام GPS دون إذن الموقع…" (MSA, and "لمشي" should be "لماشي"). Spec (R6 §18): explainer + prompt on the first walk.
B16 [High] Live walk at 1080x2400/420dpi (= M51, 914dp): with the no-sensor + no-GPS cards, the pause/end controls are below the fold; the map area is an empty "بانتظار إشارة GPS…". R3b.1 required pause+end visible without scrolling.
B17 [Med] ~1 min into a walk with no steps, the dialog "ما زلت تمشي؟ توقف المشي لأنّه لم تُسجَّل خطوات منذ فترة…" (MSA, "لا، أنهِ المشي / نعم، أكمل المشي") pops up ON TOP of the location explainer sheet — two modals stacked. Copy must be Egyptian; it must not appear while another sheet/permission flow is open.
B18 [Med] Walk summary after "إنهاء وحفظ" is the old screen: "مشي مباشر / تم حفظ المشي. / خطوة: ٠ / مسافة تقديرية: … / السعرات الحرارية المحروقة: ٠ سعر حراري" — MSA, label:value text block, no design. Also a 0-step / 0-km walk is saved without any "المشية قصيرة" note.
B19 [Med] Live walk: after granting location (emulator GPS fixes injected), the map area stayed "بانتظار إشارة GPS…" for 3+ minutes and distance stayed "مسافة تقديرية". (Emulator caveat; must be checked on M51.)
B20 [High] Buddy › الآن: the switch "جدّول مشية كمان لو محدش قبل" is ON by default, and tapping "اطلب رفيق دلوقتي" creates the PLANNED request for tomorrow 18:00 IMMEDIATELY (Firestore: NOW + PLANNED docs 2.6 s apart), not "if nobody accepts". The user gets a public scheduled request they never asked for. Default OFF, and only create the planned one after the NOW request expires (or say clearly that both are posted).
✅ walkRequests written under the BZ2 rules with geohash5/6 + district only — no lat/lng (Firestore emulator).
✅ BZ2 end-to-end (Firestore emulator + real rules): user2 accepted via a REST transaction (request update + private/match in one commit) → user1 screen switched to "حد قبل / اتقبل طلبك / Sara QA · Maadi · حوالي ١٫٥ كم منك" within one listener tick. Chat opens with the pinned card.
B21 [Low copy] Chat empty state "لا توجد رسائل بعد. قل مرحباً!" (MSA).
B22 [High] XP farming: a 0-step, 0.00 km walk (B18) counts as a walk and gives +50 XP ("٠٫٠٠ كم إجمالاً · ١ مشية", XP 50). Start→End repeatedly = free levels. Walks below a minimum (e.g. < 200 steps or < 0.2 km) must not count toward XP / walk badges (and ideally aren't saved, or are saved as "قصيرة").

## What was fixed by Claude on `claude/bottombar-fix` (465 tests, lint 0)
- a3f7a93 blank screen (bottom bar fillMaxHeight) — verified on the emulator.
- 0188c91 B01 Arabic thousands separator ٬ (+ test).
- fb7d0bb B20 (fallback default OFF + honest label), B22 (empty walks don't count), B15 (location explainer on first walk), B17 (no stacked dialog + Egyptian copy), perf (120 ms nav fades, drainBlockOutbox on IO), MSA copy: live walk, HC offer/not-installed, chat empty, contacts error, onboarding welcome.
- 8925fad optional `-PnonDebuggable=true` build (same key). APK: Mashy-fb7d0bb-fast.apk (SHA-256 cert 40ef2d9e…1c67).

## Not verified on the emulator after the fixes
The emulator (software CPU, no KVM) ANR'd during the re-test; fixes are covered by compile + unit tests only. Untested areas overall: SOS drill/send, backup/import, weight log, reports, levels/badges screens, English UI, font 1.3, chat sending/block, scheduled tab accept, Google sign-in, Health Connect, real GPS route.

## Left for Milo
B02 IME padding on forms, B03, B04, B06/B07 HC offer layout (3 competing buttons), B09, B11 add-food sheet full-expand, B12, B13 sleep save reason, B14 remove the start interstitial, B16 live-walk fold with cards, B18 redesign walk summary, B19 (check on M51), MSA sweep: msa_strings_ar.tsv (115 strings).
