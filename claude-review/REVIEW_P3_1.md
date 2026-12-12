# مراجعة P3.1 (الأخيرة) — `batch/p3-1` @ `b2d195e`

**الحكم: مقبول.** التطبيق جاهز لاختبار الـ M51 بعد ما محمود ينشر الـ rules.

## الفحوصات (على جهازي)
- 463 test، صفر فشل.
- `assembleDebug` اشتغل.
- `lintDebug`: صفر errors.
- `main` لسه عند `48e710e`.
- `firestore.rules` ما اتغيرش من BZ2.
- **harness الـ rules من نسخة نضيفة** (`git archive` → `npm ci` → `npm test`): ‏36/36. الـ `pretest` بيعمل نسخة من الـ rules والـ indexes. ✓
- `firestore.indexes.json` فيه الـ index الأساسي (status, kind, geohash5, expiresAt) + اتنين لـ "طلباتي" (creatorUid/accepterUid + createdAt desc).
- صور P3 عربي بعرض 411. "حرق المشي" ظاهر. زرار "ربط" HC مستخبي لما الـ provider محتاج تحديث. ‏`MIN_AGE = 13`.

## تصليح صغير مني: لوجو البداية
لوجو الاتنين اتقص من أيقونة الـ launcher، والحافة اللي تحت طلعت مقطوعة على خط مستقيم: الأركان اللي فوق مدورة واللي تحت لأ، وفي الوضع الفاتح كان باين كأنه ناقص.
**`claude/splash-logo` @ ‏`a36f939`**: نفس الرسمة، مقصوصة بعيد عن حروف "Mashy"، والأربع أركان مدورين. ملف PNG واحد بس، وتيستات R6 عدّت. الصورة في `claude-review/p3/splash_fixed.png`.

## الـ APK
`Mashy-final-a36f939-debug.apk` = ‏`b2d195e` + لوجو البداية.
- package ‏`com.mashy.walkers`، ‏versionCode 1، ‏minSdk 26، ‏targetSdk 34.
- متوقّع بـ `app/keystore/debug.keystore` الثابت (CN=Mashy Debug، SHA-256 ‏`40ef2d9e…1c67`). ده نفس المفتاح اللي اتوقّع بيه Build 36، يعني بيتثبّت **فوق** النسخة الحالية من غير ما يمسح البيانات.
- SHA-256 بتاع الملف: `7d6a748b3928610b…`.

## خطوات محمود بالترتيب (قبل ما يثبّت الـ APK)
1. **Backup:** من النسخة الحالية على الموبايل: الإعدادات ← النسخة الاحتياطية ← تصدير. يحفظ الملف برّه الموبايل (Drive أو الكمبيوتر).
2. **نشر الـ rules:** Firebase Console ← Firestore Database ← Rules. يلصق محتوى `firestore.rules` من `batch/p3-1` (هو هو اللي على main) ← Publish. وبعدين يتأكد إن أول سطر تعليق فيه "BZ2".
3. **الـ indexes:** Firestore ← Indexes ← Composite. لازم التلاتة يبقوا موجودين وحالتهم **Enabled**:
   - `walkRequests`: status ↑, kind ↑, geohash5 ↑, expiresAt ↑
   - `walkRequests`: creatorUid ↑, createdAt ↓
   - `walkRequests`: accepterUid ↑, createdAt ↓

   أي واحد ناقص يتعمل يدوي بنفس الحقول، ويستنى لحد ما يبقى Enabled (ممكن ياخد دقايق).
4. **TTL:** Firestore ← TTL ← Create policy: collection group ‏`walkRequests`، الحقل `deleteAt` ← Save. ويستنى لحد ما الحالة تبقى **Serving/Active**. (الـ TTL بيمسح الطلب، والرسايل و`private/match` بيتمسحوا مع الطلب بنفس الـ deleteAt.)
5. **تثبيت الـ APK** على الـ M51 فوق النسخة الحالية، وبعدين القايمة اللي تحت.
6. **بعد ما الاختبار يعدّي:** محمود يقرر التوزيع. وبعدها يفعّل branch protection على main ويحدّثه بـ PR من `batch/p3-1` (+ `a36f939`).

**ممنوع:** يوزّع الـ APK على حد قبل الخطوات 2–4. (Build 36 القديم مش هيقدر يعمل طلبات جديدة على الـ rules الجديدة، وده متوقع ومعروف من وقت BZ.)

## قايمة اختبار M51 النهائية
القايمة الكاملة في `REVIEW_P3.md` § "قايمة اختبار M51"، ومعاها البندين دول:
- [ ] شاشة البداية فيها لوجو الاتنين بأركان مدورة، ومن غير مربع أسود، في الفاتح والغامق.
- [ ] شاشة النهاردة: "حرق المشي" (رقم الخطوات) مختلف عن كارت "السعرات" (داخل/خارج)، ومفيش تكرار في الاسم.
