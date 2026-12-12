# اختبارات Firestore rules على الـ emulator — `firestore.rules` @ `867ce96` (= BZ2)

**النتيجة: 38/38 عدّوا.** فيهم 36 من `firestore-tests/rules.test.mjs`، و2 إضافيين كتبتهم أنا (`claude-review/rules/claude_extra.test.mjs`).
- Firestore emulator (firebase-tools 13، ‏@firebase/rules-unit-testing 4، ‏firebase 11.10)، يوم 2026-12-12.

## تغطية الـ 36
- create v2 (geohash، من غير lat/lng، deleteAt).
- accept قبل وبعد الانتهاء + لما يكون محظور.
- الانتقال لـ EXPIRED، والإلغاء.
- الرسايل (1000/1001 حرف، انتحال شخصية).
- profile/stats، ومرآة الحظر.
- `private/match` (نفس الـ transaction، الحدود 0/10، مضاعفات 0.5، مفاتيح زيادة، المستخدم الغلط، district 60، deleteAt).
- تضييق القراءة (طرف تالت يقرا OPEN بس) + query من غير فلتر مرفوضة.
- بوابة الحظر في الاتجاهين.

## الإضافيين بتوعي
- queries "طلباتي" بـ `creatorUid`/`accepterUid` مسموحة لأي status، وغريب يعمل query على `creatorUid` حد تاني مرفوض. ✓
- كتابة `private/match` تاني (overwrite) مرفوضة. ✓

## 🔴 عيب في الـ harness (لازم يتصلح)
`npm test` زي ما هو في الريبو بيفشل قبل أي اختبار:
`Error: ../firestore.rules is outside of project directory`. السبب إن `firestore-tests/firebase.json` بيشاور على `../firestore.rules`، وfirebase-tools 13 بيرفض أي مسار برّه المجلد.
أنا شغلتها بإني نسخت `firestore.rules` و`firestore.indexes.json` جوه المجلد وعدّلت المسارات. ده كان عندي بس، ما اترفعش.
**الحل:** `firebase.json` يتنقل لجذر الريبو، أو `pretest` ينسخ الملفين. ولازم يتأكد إن `npm test` بيشتغل من نسخة نضيفة.

## اقتراح CI
مفيش job بيشغّل الـ rules tests. أقترح job ثالث (Java 21 + node 22 + `npm ci` + `npm test`) يشتغل لما `firestore.rules` أو `firestore-tests/**` يتغيروا. ده تعديل في workflow، فمحتاج موافقة محمود (زي ما حصل مع lint).

## الخطوة الجاية لمحمود
الـ rules جاهزة تتنشر. الترتيب:
1. نشر الـ rules.
2. TTL على `walkRequests.deleteAt`.
3. index ‏(status, kind, geohash5, expiresAt) لو لسه ما اتعملش.
4. بعد كده بس توزيع APK فيه BZ2 أو أحدث.
