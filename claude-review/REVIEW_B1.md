# مراجعة Claude لدفعة B1

- **الـ branch:** `batch/b1` @ `72e0ec2`
- **مبنية فوق:** `2cb9510`
- **التاريخ:** 2026-12-12

## الحكم: الكود مقبول، بس فيه حاجتين لازم يتصلحوا (B1.1) قبل ما الـ APK يتبعت

## اللي اتشغّل عندي
| الفحص | النتيجة |
|---|---|
| `testDebugUnitTest` | **89 test، كلهم نجحوا، وواحد اتعمله skip (BUG_15 لدفعة L1)** |
| `QaReviewTest` | BUG_04 ✅ · BUG_04b ✅ · BUG_06 ✅ · BUG_07 ✅ · BUG_08 ✅ · BUG_15 ⏭ (متأجل لـ L1) · كل الـ OK_* نجحت |
| `assembleDebug` | نجح |
| `lintDebug` | **مفيش ولا error جديد.** فيه 54 كانوا موجودين قبل كده: 52 `MissingQuantity` (هتتصلح في B2) + 1 `MissingPermission` + 1 تحذير ChromeOS |
| **migration test من v13 لـ v14** | **✅ نجح** على JVM بـ Robolectric 4.13 (SDK 34، SQLite حقيقي)، باستخدام **ملفات schema اتولّدت بجد**. ده نفس `Migration13To14Test` بتاع Milo بالظبط، بس اتغير فيه الـ runner بس. مفيش emulator عندي |

## الـ 7 نقط المطلوبة
1. **العدّ المزدوج ✅:** ‏`DayStepMath.sync` بيحسب `health = max(0, hc − (live + bg + manual))` من الأول في كل sync. و`addDelta` بيخصم الخطوات الجديدة من الـ health الأول (LIVE وBACKGROUND وMANUAL). كل الأماكن اللي بتكتب في الـ Repository بتعدّي عليه (manual، background، finish، healthSync). الإجمالي = `max(builtIn + manual, hc)`.
2. **الـ streak ✅:** الحساب بيمشي لحد امبارح بس، والنهارده بيتحسب لو الهدف اتحقق فعلًا. ولو اليوم الأول في شهر جديد والهدف لسه ما اتحققش، الـ freeze الشهري بيتحسب صح (`grantDue`).
3. **إذن النوم ✅:** `READ_SLEEP` اتضاف، ومعاه activity-alias بـ `VIEW_PERMISSION_USAGE` + `HEALTH_PERMISSIONS` محمي بـ `START_VIEW_PERMISSION_USAGE`، وأخطاء القراية بقت بتظهر على الشاشة.
4. **ليلة النوم ✅:** `Dates.nightDateOf = dateOf(bedtime − 12h)`. الـ migration بتعيد حساب كل صف بالكود، ومش بتمسح أي حاجة. **اتأكدت منها بالـ migration test:** كل الأعداد زي ما هي، والليالي اتوزعت صح (11 فيها 2 و12 فيها 1)، و`lastLinkedUid` اتملا من `firebaseUid`.
5. **الـ workout المكتشف ✅:** suggestion واحدة لما المشية تخلص، لو المدة 10 دقايق أو أكتر والمتوسط 60 خطوة في الدقيقة أو أكتر. `onIdle` بترجّع `DetectedBout?`. ولو المشية خلصت والخدمة واقفة، الـ suggestion بتتحفظ أول ما الخدمة ترجع (restore + onIdle + `saveDetectedBout`).
6. **XP الـ walks المكتشفة ✅:** مش بتاخد الـ +50، ومش بتتحسب في badges عدد المشيات. ده متغطي بالـ tests.
7. **تبديل الحساب ⚠ (فيه مشكلة، تحت):** الـ `AccountSwitchPolicy` و`canUpsert` صح، والـ profile مش بيترفع لو مفيش اختيار.

## لازم يتصلح (B1.1)

### B1-1 (P1، خصوصية): زرار "Not now" بيخلي الأبلكيشن شغال بحساب B واسم A
- **السبب:** `linkProfile` في حالة `NEEDS_CHOICE` بيفضي `firebaseUid` المحلي، لكن **Firebase لسه مسجّل دخول بحساب B**. و`BuddyScreen` و`ChatScreen` بيعتمدوا على `authRepository.currentUser.uid` (BuddyScreen:189، ChatScreen:152)، فـ Buddy وchat بيشتغلوا عادي، والطلبات والرسايل بتتكتب في Firestore بـ uid بتاع B و**اسم A** (`creatorName` و`senderName` جايين من الـ profile المحلي).
- **ليه ده مهم:** ده بالظبط "الرفع الصامت" اللي B1 كانت المفروض تمنعه، بس من باب Buddy مش من باب الـ profile.
- **الحل (أبسط واحد):** "Not now" يعمل `auth.signOut()` ويفضّي الـ pending، فالأبلكيشن يكمل محلي من غير حساب، والمستخدم يقرر بعدين. **وكحماية زيادة:** Buddy وChat يشتغلوا بس لو `profile.firebaseUid == auth.currentUser.uid` (نفس شرط `AccountSwitchPolicy.canUpsert`).
- **الـ test المطلوب:** unit test إن Buddy/chat مقفولين لما `profile.firebaseUid` فاضي وFirebase مسجّل دخول. وتجربة يدوية: A ← sign out ← B ← "Not now" ← Buddy يظهر شاشة تسجيل الدخول.

### B1-2 (Medium): ملفات الـ schema مكتوبة بالإيد ومش مطابقة للحقيقة
- `13.json` و`14.json` اللي في الـ commit فيهم `identityHash` مش حقيقي، و**92 و93 `defaultValue` متألفين**. Room ما بيولّدش defaults للـ entities دي.
- قارنت الجداول والأعمدة والـ affinity والـ notNull والـ PK والـ indices، وطلعوا **مطابقين** للملفات الحقيقية. الفرق في الـ hash والـ defaults بس. ولّدت الملفات الحقيقية كده:
  - `13.json` من `2cb9510`، بعد ما فتحت `exportSchema` وزوّدت `room.schemaLocation` بس.
  - `14.json` من أول build لـ `72e0ec2`.
  - الفرق الحقيقي بين 13 و14 هو `profile.lastLinkedUid` بس.
- **الحل:** استبدل الملفين بـ `claude-review/b1/13.json` و`14.json` زي ما هما.

### B1-3 (مستحسن): الـ migration test يشتغل في الـ CI من غير emulator
- `claude-review/b1/Migration13To14RobolectricTest.kt` + `robolectric_harness.patch`:
  - Robolectric 4.13 + room-testing في `testImplementation`.
  - `unitTests.isIncludeAndroidResources`.
  - الـ schemas في assets الـ debug (حوالي 100KB في الـ debug APK بس).
  - `@Config(application = Application::class)` علشان Firebase ما يشتغلش في الـ test.
- كده الـ CI بيشغّل الـ migration test مع كل commit. ده تعديل في `build.gradle.kts` بس، **مش في الـ workflow**.

## ملاحظات Low (مش مانعة)
- الـ export لو اتلغى، بيفتح شاشة المسح بعد ما المستخدم يأكد إنه حفظ الـ backup. ده مقبول لأن فيه تأكيد صريح منه. **الأحسن:** زرار المسح ما يتفعّلش غير لما الـ export ينجح فعلًا.

---

## إعادة مراجعة B1.1 @ `8626546` (2026-12-12)

**الحكم: ✅ B1 مقبولة.**

| الفحص | النتيجة |
|---|---|
| `testDebugUnitTest` | **91 test: ‏90 نجحوا + BUG_15 skip** (L1) |
| الـ migration test (Robolectric) جوه الـ unit tests | ✅ نجح |
| `assembleDebug` | نجح |
| `13.json` / `14.json` | **متطابقين byte by byte** مع الملفات المولّدة |

- **B1-1 ✅:** `resolvePendingNotNow` بيعمل sign out ويمسح الـ pending. وBuddy وChat وWalk Now والـ live walk وFCM token كلهم بقوا محكومين بـ `canUseCloud(profile.firebaseUid, currentUid)`. وBuddy بيظهر loading لحد ما الـ profile يتحمّل، بدل ما يفتح أي حاجة من غير ما يتأكد.
- **B1-2 ✅، B1-3 ✅.**

**ممكن تبدأ B2** بالبرومبت اللي اتبعت قبل كده.
