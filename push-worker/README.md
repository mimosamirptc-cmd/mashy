# ماشي — Push Worker (BP)

Cloudflare Worker بيبعت إشعارات FCM الحقيقية: طلبات «امشِ الآن» القريبة
(topics على مستوى خلية geohash5)، قبول الطلب، والرسايل. بنفضل على
Firebase Spark — مفيش Blaze.

## إزاي بيشتغل

```
الموبايل ── (Firebase ID token + eventType + docId) ──► POST /notify
  1) التحقق من الـ ID token (RS256، aud=mashy1، iss=securetoken)
  2) قراية الحقيقة من Firestore REST بالـ service account
     (الموبايل ما بيتبعتش منه أي اسم أو نص — ids بس)
  3) rate limit + dedupe في Durable Object (SQLite)
  4) إرسال FCM HTTP v1 — data messages بس
```

- `request_created` (Walk Now بس): بيتبعت لـ topics اسمها `wn_<gh5>`
  للخلايا اللي بتغطي `rangeKm` حوالين خلية الطلب. الموبايل المستقبِل
  بيحسب المسافة التقريبية من خليته وبيخفي الإشعار لو برّه الـ range.
- `request_accepted` / `message_sent`: بيتبعت لـ token الطرف التاني من
  `profiles/{uid}/private/token`. الرسالة فيها الاسم الأول بس — نص
  الرسالة عمره ما بيطلع في الإشعار.
- الحدود (في `src/config.ts`): إنشاء Walk Now ‏3/ساعة و10/يوم، قبول
  20/يوم، رسايل 30/دقيقة لكل طلب و500/يوم، وكل event بيتبعت مرة
  واحدة بس (dedupe). وفوق دول حد عام لمحاولات `/notify` لكل حساب
  (120/دقيقة و2000/يوم) بيتحسب قبل أي قراية من Firestore، عشان
  حساب واحد ما يحرقش حصة القراية بطلبات غلط متكررة.

## خطوات محمود للنشر (مرة واحدة)

> محمود هو اللي يعمل الخطوات دي بنفسه. محدش غيره معاه صلاحية deploy،
> والمفتاح عمره ما يتحط في الريبو ولا في الـ APK.

1. **حساب Cloudflare**: اعمل حساب على cloudflare.com وفعّل **2FA**
   (My Profile → Authentication → Two-Factor Authentication).
   واتأكد إن حساب Google اللي عليه مشروع Firebase مفعّل عليه
   التحقق بخطوتين هو كمان.
2. **Service account في Google Cloud** (مشروع `mashy1`):
   - Google Cloud Console → IAM & Admin → Service Accounts → Create.
   - الاسم مثلًا `mashy-push`.
   - اديله دورين **بس**، وممنوع Owner/Editor:
     - `Firebase Cloud Messaging API Admin`
     - `Cloud Datastore Viewer` (قراية بس — الـ Worker ما يقدرش يكتب
       في Firestore أصلًا)
   - من تبويب Keys: Add Key → Create new key → JSON. نزّل الملف
     واحتفظ بيه في مكان آمن برّه الريبو.
3. **تثبيت الأدوات والنشر** (من فولدر `push-worker/`):
   ```bash
   npm install
   npm test
   npx wrangler login
   npx wrangler deploy
   npx wrangler secret put GOOGLE_SA_JSON
   # الصق محتوى ملف الـ JSON كله لما يطلب القيمة (الإدخال مخفي)
   ```
   الترتيب مهم: الـ deploy الأول بيخلق الـ Worker، وبعدين الـ
   secret بيتحط عليه. ما تحطش الـ JSON في أي ملف جوه الريبو،
   ولا تبعته في شات، ولا تحطه في متغيرات بيئة على الجهاز.
4. **الـ URL**: الـ deploy هيطبع URL زي
   `https://mashy-push.<account>.workers.dev`. الـ URL ده يتحط في
   `PUSH_WORKER_URL` في `app/build.gradle.kts` (فاضي = الـ push
   مقفول تمامًا في الأبلكيشن) ويتبني APK جديد.
5. **التجربة على موبايلين** (حسابين مختلفين، الأبلكيشن مقفول مش
   force-stop): طلب Walk Now يوصل للقريب، القبول يوصل لصاحب الطلب،
   والرسالة توصل للطرف التاني من غير نصها.
6. **قياس الـ CPU**: شغّل `npx wrangler tail` وقت التجربة. الخطة
   المجانية 10ms CPU لكل طلب (انتظار الشبكة مش بيتحسب). لو الـ
   isolate البارد بيعدّي الحد باستمرار، القرار لمحمود: Workers Paid
   بـ 5 دولار/شهر أو إعادة نظر في التصميم.
7. **بعد التجربة**: امسح ملف الـ JSON من على الجهاز لو مش محتاجه،
   ولو حصل أي شك في تسريب المفتاح: اعمل مفتاح جديد، حدّث الـ secret،
   وامسح القديم من الـ Console. تدوير المفتاح دوريًا مستحسن.

## ملاحظات أمان وخصوصية

- الـ Worker URL عام، فمفيش طلب بيتقبل من غير ID token صالح، وكل
  البيانات بتتقري من Firestore — مفيش ثقة في أي حاجة جاية من
  الموبايل غير الـ ids.
- الاشتراك في topic `wn_<gh5>` معناه إن Google (FCM) تعرف خلية
  تقريبية (~5 كم) للموبايل. ده بيحصل **بموافقة صريحة بس** (switch
  «نبّهني بطلبات المشي القريبة»، مقفول افتراضيًا)، والخلية مش
  بتتخزن في Firestore ولا في الـ profile.
- اللي حظرت حد ما بيوصلهوش إشعار قبول/رسالة منه (الـ Worker
  بيتحقق من `profiles/{uid}/blocked` قبل الإرسال)، وإشعار Walk
  Now من حد محظور بيتحذف على الموبايل المستقبِل نفسه. وطلبك
  أنت ما بينبّهكش أنت.
- payload الـ Walk Now فيه `geohash6` بتاع الطلب (~1.1×0.6 كم) —
  دي نفس الخلية الموجودة أصلًا في مستند الطلب اللي أي مستخدم
  مسجّل يقدر يقراه، والموبايل محتاجها عشان يفلتر بالمسافة.
  مفيش إحداثيات دقيقة في أي حتة في النظام.
- الـ FCM tokens القديمة (`UNREGISTERED`) بتتسجّل في الـ log بس
  ومش بتتمسح (الـ service account قراية بس) — الموبايل بيحدّث
  الـ token بتاعه لما يتغيّر.
- لو الأبلكيشن اتعمله force-stop، الإشعارات مش هتوصل — دي حدود
  Android/Samsung، والنص في الواجهة بيقولها بصراحة.
