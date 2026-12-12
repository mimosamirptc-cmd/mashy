# مراجعة Claude لدفعة B0

- **الـ branch:** `batch/b0` @ `334d0c5`
- **المقارنة مع:** `c36e4dc`
- **التاريخ:** 2026-12-12

## الحكم: **مش مقبولة لسه.** فيه ملاحظتين P1 لازم يتصلحوا قبل ما الـ APK يوصل لمحمود

الأساس كويس وسليم:
- ‏`ForegroundServicePolicy` منطق صافي ومتغطي بـ tests، ونقطة البداية بقت محمية في كل مكان (`startGuarded`).
- الـ FGS types بقت بتتطابق مع الـ permissions الممنوحة فعلًا.
- طلب الـ 5 permissions مرة واحدة اتشال، وفيه banner صادق.

## اللي اتشغّل عندي
| الفحص | النتيجة |
|---|---|
| `testDebugUnitTest` | **56/56 نجحوا** (40 قديم + 16 جديد في `ForegroundServicePolicyTest`) |
| `assembleDebug` | نجح (APK = 29.15MB) |
| `lintDebug` | فشل، لكن **مفيش ولا error جديد من B0**. فيه 54 error كانوا موجودين قبل كده: 52 `MissingQuantity` للجمع العربي (QA #19 / B2)، و`MissingPermission` في `BuddyScreen.kt:2988` (السطر ده ما اتغيرش)، و`PermissionImpliesUnsupportedChromeOsHardware` في الـ manifest. الـ CI ما بيشغّلش lint |
| تطابق الـ strings بين AR وEN | 760 = 760، والـ format args متطابقة |
| emulator API 34/33 | **ما اتعملش عندي** (مفيش KVM). محتاج دليل من Milo |

## ملاحظات لازم تتصلح (P1)

### B0-1: لو الـ `location` اترفض، الـ service كلها بتقف بدل ما تكمل بـ `health` بس
- **المكان:** `TrackingService.promoteForeground` ← `catch (SecurityException)` بترجّع `false` ← `onStartCommand` بيعمل `stopSelf` وبيرجّع `START_NOT_STICKY`.
- **السبب:** على Android 14، لو الأبلكيشن في الخلفية وطلب FGS من نوع `location`، النظام بيرمي `SecurityException` حتى لو الـ permission "while-in-use" ممنوحة. ده موجود في وثائق Android: "Restrictions on starting foreground services that need while-in-use permissions".
- **السيناريوهات اللي بتحصل فيها:**
  1. الـ process يموت في نص live walk، والسيستم يرجّع الـ service بـ START_STICKY (`intent == null && cachedWalkingHint()` = liveWalk).
  2. Reboot وفيه live session لسه موجودة (`BootReceiver` بيبعت `liveWalk = true`).
  3. `registerStepListener` أو `ensureLiveWalkPromotionForGps` بيشتغلوا في الخلفية.
- **النتيجة:** **عدّ الخطوات نفسه بيقف** لحد ما المستخدم يفتح الأبلكيشن، والـ service ما بترجعش لوحدها.
- **الحل:** لو `startForeground` رمت exception والـ types فيها `TYPE_LOCATION`، نعيد المحاولة مرة واحدة بـ `types and TYPE_LOCATION.inv()` (يعني `health` بس على API 34، أو الطريقة القديمة تحت 34)، ونخلي `gpsState = GPS_PAUSED_BACKGROUND`، ولما الأبلكيشن يرجع للـ foreground نعيد طلب الـ location.
- **الـ test المطلوب:**
  - unit test: `retryTypesAfterLocationRefusal(types)` في `ForegroundServicePolicy`.
  - emulator API 34: ابدأ live walk ← `adb shell am kill com.mashy.walkers` والأبلكيشن في الخلفية ← الـ service ترجع وعدّ الخطوات يكمل. وكمان reboot في نص walk.

### B0-2: بعد الـ onboarding، الـ permission بتاع النشاط بيتأجل طول الـ session، ومفيش banner
- **المكان:** `MainActivity`، المتغير `b0DeferredForHcThisSession`. بيتحدد **مرة واحدة** بقيمة `hcOfferPending` (true لأي مستخدم جديد)، وما بيرجعش يتحدّث لما عرض Health Connect يتقفل. وكمان بيتحفظ في `savedInstanceState`، فبيفضل موجود بعد الـ recreation أو حتى بعد ما الـ process يموت ويرجع.
- **النتيجة:** المستخدم الجديد يخلّص الـ onboarding، فيظهر عرض HC، ويقفله أو يربط HC. وبعد كده **مفيش كارت permission ولا banner "العدّ متوقف"**، و**عدّ الخطوات ما بيبدأش** لحد cold start حقيقي، وده ممكن ياخد أيام على Samsung. ده مخالف لقاعدة "Built-in counting always on" وقاعدة "no silent failures".
- **الحل:** الـ deferral يتحسب **live** (يعني `hcOfferPending` في اللحظة دي، من غير latch). أو الأحسن: **كارت النشاط يظهر الأول بعد الـ onboarding**، وعرض HC يجي بعده، لأن العدّ هو أساس الأبلكيشن.
- **الـ test المطلوب:** install جديد ← onboarding ← اقفل عرض HC ← لازم كارت النشاط يظهر في نفس الـ session من غير ما تقفل الأبلكيشن.

## ملاحظات مستحسنة (Medium / فرضية)
- **B0-3:** لما الـ promotion يفشل في `onStartCommand`، الـ service بتعمل `stopSelf` من غير ما تنادي `startForeground` بعد `startForegroundService`. على بعض الإصدارات ده ممكن يعمل crash بالرسالة "Context.startForegroundService() did not then call startForeground()". احتمال حدوثه قليل لأن فيه pre-check، لكن الحل في B0-1 (المحاولة التانية بـ `health` بس) بيقلله أكتر. **فرضية**، محتاجة تتجرب على emulator: اسحب ACTIVITY_RECOGNITION من الإعدادات وانت في نص `onStartCommand`.
- **B0-4:** الـ `walkingHint` المحفوظ ممكن يفضل `true` لو الـ process مات في نص حفظ المشية، فبعد كده كل start من الخلفية هيطلب `location`. B0-1 بيغطي النتيجة، لكن الأحسن نمسح الـ hint لو مفيش live session في الـ DB وقت الـ start.

## المطلوب من Milo قبل ما أعيد المراجعة
1. يصلّح B0-1 وB0-2، وكل واحد معاه test.
2. **دليل emulator** (screenshots أو logcat):
   - API 34: install جديد بـ 3 حالات (كله مرفوض / النشاط بس / reboot).
   - API 34: kill الـ process في نص live walk.
   - API 34: reboot في نص live walk.
   - API 33: نفس الحالات.
3. يشغّل `testDebugUnitTest` و`assembleDebug` من غير أي فشل جديد.

---

## إعادة المراجعة: B0.1 @ `2cb9510` (2026-12-12)

**الحكم: ✅ مقبولة.** في حدود الكود والتستات، ومعاها ملاحظة إن التحقق على الجهاز لسه ناقص.

| الفحص | النتيجة |
|---|---|
| `testDebugUnitTest` | **64/64** نجحوا (8 جداد) |
| `assembleDebug` | نجح |
| تطابق الـ strings بين AR وEN | متطابقة، والـ strings الجديدة للـ GPS paused متضافة في اللغتين |

- **B0-1 ✅:** ‏`retryTypesAfterLocationRefusal` بيشيل الـ `location` بس. لو مفيش نوع تاني يتطلب، بيرجّع null فالخدمة بتقف (وده صح لمشية GPS بس من غير إذن النشاط). على API 29–33 بيرجع للطريقة القديمة. المحاولة التانية بتمسك `RuntimeException`، فكده `ForegroundServiceStartNotAllowedException` متغطية. بعد المحاولة التانية: `GPS_PAUSED_BACKGROUND` + `stopGpsTracker`، و`MainActivity.onResume` بيعيد طلب الـ location عن طريق `refreshNotification`، وبعدها `startTracking` بيشغّل الـ GPS. والـ walking hint القديم بيتمسح بعد ما يتأكد من الـ DB (B0-4).
- **B0-2 ✅:** الـ latch اتشال. عرض HC بيظهر بس بعد ما يتحسم إذن النشاط (`canShowHealthConnectOffer`). الـ notifications card مش بتتعرض فوق عرض HC. والـ banner "العدّ متوقف" مش مربوط بعرض HC.

**اللي لسه مش متأكد منه (مفيش emulator عندي ولا عند Milo):** المسارات الخاصة بـ Android 14 (المحاولة التانية في الخلفية، والـ reboot في نص walk). الـ M51 عليه Android 13، فمش هيختبرهم. **قبل ما الأبلكيشن يتجرب على نطاق أوسع**، محتاجين تجربة على جهاز أو emulator بـ Android 14، ممكن على لاب محمود بـ Android Studio وcomputer use. ده مش مانع إن الـ APK يتبعت لمحمود يجرّبه على الـ M51.
