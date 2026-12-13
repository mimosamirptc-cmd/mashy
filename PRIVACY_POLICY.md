# سياسة خصوصية ماشي / Mashy Privacy Policy

> **قبل النشر / Before publishing:** املأ تاريخ آخر تحديث وبريد التواصل
> وحط رابط الصفحة دي في Google Play وفي التطبيق.
> Fill in the last-updated date and the contact email, and put this
> page's URL in Google Play and in the app.
>
> آخر تحديث / Last updated: **[TODO: التاريخ / date]**
> التواصل / Contact: **[TODO: بريد إلكتروني / email]**

---

## بالعربي (مصري)

«ماشي» تطبيق مشي ورفيق مشي. السياسة دي بتشرح إيه البيانات اللي
التطبيق بيجمعها، وإيه اللي بيفضل على موبايلك، وإيه اللي بيترفع،
وإزاي تحذف حسابك وبياناتك. ماشي ما بيبيعش بياناتك، ومافيهوش
إعلانات، ومافيهوش أدوات تحليلات أو تتبّع إعلاني.

### اللي بيفضل على موبايلك بس

البيانات دي بتتخزن على جهازك ومش بتترفع على أي سيرفر:

- خطواتك اليومية ومشيك، بما فيه مسارات الـGPS اللي سجّلتها في
  المشي المباشر.
- بيانات صحتك: الوزن والطول وسنة الميلاد والنوع (لحساب السعرات)،
  وسجلات النوم اليدوية والماية والأكل.
- صورة البروفايل اللي اخترتها من جهازك (اللي بيترفع رقم الصورة
  المرسومة بس، مش الصورة نفسها).
- جهات اتصالك الموثوقة (الاسم ورقم الموبايل) لخاصية الـSOS.
- إعداداتك وأهدافك وتحدياتك وإشعاراتك جوه التطبيق.

لو عملت نسخة احتياطية وصدّرتها بنفسك، الملف ده بيبقى تحت
سيطرتك إنت (المكان اللي شاركته أو حفظته فيه)، وماشي ما يقدرش
يمسحه. وكمان أندرويد ممكن يعمل نسخ احتياطي لبيانات التطبيق على
حساب Google بتاعك حسب إعدادات جهازك.

### الصحة وHealth Connect

لو وصّلت Health Connect وسمحت، ماشي بيقرأ خطواتك وجلسات نومك
منه (ومن أي تطبيق بيكتب فيه زي Samsung Health). الخطوات بتتضاف
لإجمالي يومك على الجهاز، وجلسات النوم بتتعرض من غير ما تتخزن
كجلسات Health Connect عندنا. ماشي ما بيكتبش أي حاجة في Health
Connect، وما بيشاركش بيانات صحتك مع أي حد. تقدر تلغي الإذن في
أي وقت من إعدادات Health Connect.

### المكان (اللوكيشن)

- **المشي المباشر:** مكانك الدقيق بيتسجل في مسار المشية على
  جهازك بس.
- **طلبات الرفيق:** الطلب بيشارك اسمك ومدينتك وحيّك وخلية منطقة
  تقريبية (حوالي 1.1 × 0.6 كم). مكانك الدقيق عمره ما بيتخزن في
  Firestore ولا بيبان لأي مستخدم. لما حد يقبل طلبك، اللي بيتخزن
  حيّه ومسافة تقريبية مقرّبة، مش مكانه.
- **اسم الحي:** عشان نعرف اسم الحي، الجهاز بيبعت المكان لخدمة
  تحديد العناوين بتاعة أندرويد (Geocoder)، واللي بيتحفظ وبيتشارك
  هو اسم الحي بس.
- **تنبيهات المشي القريب (اختياري، مقفول افتراضيًا):** لو شغّلتها،
  موبايلك بيشترك في موضوع إشعارات على مستوى خلية تقريبية أكبر
  (حوالي 5 كم) عند Firebase Cloud Messaging، فـGoogle بتعرف
  الخلية التقريبية دي. الخلية مش بتتخزن في بروفايلك. تقدر
  تقفلها في أي وقت.
- **الـSOS:** لو شغّلت الـSOS بنفسك، بيتبعت اسمك ووقت الرسالة
  ورابط مكانك الحالي (لو متاح) لجهات اتصالك الموثوقة، برسالة SMS
  أو في واتساب بعد ما تدوس إنت إرسال. ماشي ما بيبعتش الـSOS من
  نفسه أبدًا، والرسالة اللي اتبعتت خلاص ما ينفعش تسترجع.

### الحساب والبيانات اللي بتترفع

تقدر تستخدم ماشي من غير حساب. لو سجّلت دخولك (Google أو بريد
إلكتروني، أو موبايل لو متاح)، تسجيل الدخول بيتم عن طريق
Firebase Authentication من Google، والبيانات دي بتتخزن في
Firebase Firestore:

- **البروفايل العام:** اسمك ومدينتك وهدفك اليومي واختيار صورتك
  المرسومة وإجماليات مقرّبة (إجمالي المسافة والمستوى وأحسن
  سلسلة وعدد الشارات). ده باين لأي مستخدم مسجّل دخوله عشان
  خاصية الرفيق تشتغل. وزنك وطولك وسنة ميلادك ونوعك وسجلات
  نومك ومايتك وأكلك وجهات اتصالك عمرها ما بتترفع.
- **طلبات المشي:** زي ما اتشرح فوق (الاسم والمدينة والحي
  والخلية التقريبية والمواعيد والحالة).
- **رسايل الشات:** بتتخزن في Firestore وباينة بس للاتنين اللي
  في الشات ده. الشات مش مشفّر من الطرف للطرف، والطرف التاني
  يقدر يحتفظ بالرسايل أو يصوّرها.
- **قائمة الحظر:** مين حظرته، ودي خاصة بيك إنت بس ومش باينة
  لحد تاني.
- **توكن الإشعارات:** معرّف جهازك عند Firebase Cloud Messaging،
  محفوظ في مكان خاص بيك إنت بس عشان توصلك الإشعارات.

### الإشعارات وCloudflare

إشعارات طلبات المشي والقبول والرسايل بتتبعت عن طريق خدمة
Cloudflare Worker بتشغّلها ماشي: التطبيق بيبعت للخدمة إثبات
تسجيل دخولك ومعرّفات الطلب أو الرسالة بس (مش اسمك ولا نص
الرسالة)، والخدمة بتقرأ البيانات اللازمة من Firestore وتبعت
الإشعار عن طريق Firebase Cloud Messaging، وبتحتفظ بسجلات
محدودة لمنع الإساءة والتكرار. إشعار الرسالة بيحمل الاسم الأول
للمرسِل بس، ونص الرسالة عمره ما بيطلع في الإشعار.

### الأذونات

ماشي بيطلب الأذونات دي بس لما تحتاجها الميزة: النشاط البدني
(عدّ الخطوات)، المكان (المشي المباشر والرفيق والـSOS)،
الإشعارات، وقراية الخطوات والنوم من Health Connect.
ماشي ما بيبعتش SMS بنفسه: اختيار SMS في الـSOS بيفتح تطبيق
الرسائل والرسالة جاهزة، وانت اللي تدوس إرسال. تقدر تلغي أي إذن من إعدادات أندرويد، والميزة
المرتبطة بيه هتقف.

### الاحتفاظ بالبيانات وحذف الحساب

بيانات الجهاز بتفضل لحد ما تمسحها أو تحذف التطبيق. بيانات
الحساب بتفضل لحد ما تحذف حسابك.

من جوه التطبيق تقدر تحذف حسابك نهائيًا (ممكن نطلب منك تسجّل
دخولك تاني للتأكيد). الحذف بيشيل: حساب تسجيل الدخول،
وبروفايلك العام، وقائمة حظرك، وتوكن إشعاراتك، وكل بيانات
ماشي اللي على الموبايل ده، وبيقفل أي طلب مشي لسه مفتوح أو
مقبول. اللي بيتبقى: طلبات المشي ورسايل الشات اللي شاركتها
قبل كده مع حد تاني بتفضل باينة عنده لأنها جزء من تاريخه،
وملفات النسخ الاحتياطية اللي صدّرتها بنفسك، وبياناتك على أي
موبايل تاني. رسايل الـSOS اللي اتبعتت قبل كده ما بتتمسحش من
عند اللي وصلته.

### التغييرات

لو السياسة دي اتغيّرت، هنحدّث الصفحة دي ونغيّر تاريخ آخر
تحديث. لأي سؤال عن خصوصيتك أو لطلب حذف بياناتك، كلّمنا على
البريد اللي فوق.

---

## In English

Mashy is a walking and walking-buddy app. This policy explains
what data the app collects, what stays on your phone, what is
uploaded, and how to delete your account and data. Mashy does
not sell your data, shows no ads, and contains no analytics or
advertising trackers.

### What stays on your phone only

This data is stored on your device and is not uploaded to any
server:

- Your daily steps and walks, including GPS routes recorded
  during a live walk.
- Your health data: weight, height, birth year and sex (for the
  calorie estimate), and manual sleep, water and food logs.
- A profile photo you picked from your device (only the
  illustrated-avatar choice is uploaded, never the photo).
- Your trusted contacts (name and phone number) for SOS.
- Your settings, goals, challenges and in-app notifications.

If you export a backup yourself, that file is under your
control (wherever you shared or saved it) and Mashy cannot
delete it. Android may also back up app data to your Google
account depending on your device settings.

### Health and Health Connect

If you connect Health Connect and grant permission, Mashy reads
your steps and sleep sessions from it (including from apps that
write to it, such as Samsung Health). Steps are added to your
daily total on the device; sleep sessions are displayed without
being stored as Health Connect sessions by Mashy. Mashy writes
nothing to Health Connect and shares your health data with
nobody. You can revoke the permission at any time in Health
Connect settings.

### Location

- **Live walk:** your precise location is recorded in the walk
  route on your device only.
- **Buddy requests:** a request shares your name, city, district
  and a coarse area cell (about 1.1 × 0.6 km). Your exact
  location is never stored in Firestore and never shown to any
  user. When someone accepts your request, only their district
  and a rounded approximate distance are stored, not their
  location.
- **District name:** to resolve the district, the device sends
  the fix to Android's platform geocoding service (Geocoder);
  only the district name is stored and shared.
- **Nearby walk alerts (optional, off by default):** if you turn
  them on, your phone subscribes to a notification topic for a
  larger coarse cell (about 5 km) with Firebase Cloud Messaging,
  so Google knows that coarse cell. The cell is not stored in
  your profile. You can turn this off at any time.
- **SOS:** if you trigger SOS yourself, your name, the time and
  a link to your current location (when available) are sent to
  your trusted contacts, by SMS or in WhatsApp after you tap
  Send there. Mashy never sends SOS on its own, and a message
  already sent cannot be recalled.

### Account and uploaded data

You can use Mashy without an account. If you sign in (Google or
email, or phone where offered), sign-in is handled by Google's
Firebase Authentication, and the following is stored in Firebase
Firestore:

- **Public profile:** your name, city, daily goal,
  illustrated-avatar choice and rounded totals (total distance,
  level, best streak, badge count). This is visible to any
  signed-in user so Buddy can work. Your weight, height, birth
  year, sex, sleep, water and food logs and trusted contacts
  are never uploaded.
- **Walk requests:** as described above (name, city, district,
  coarse cell, times, status).
- **Chat messages:** stored in Firestore and visible only to the
  two walkers in that chat. Chat is not end-to-end encrypted,
  and the other walker can keep or screenshot messages.
- **Block list:** who you blocked; private to you and visible to
  nobody else.
- **Notification token:** your device's Firebase Cloud
  Messaging identifier, stored in a place only you can read, so
  notifications can reach you.

### Notifications and Cloudflare

Walk-request, acceptance and message notifications are sent
through a Cloudflare Worker operated for Mashy: the app sends
the Worker only proof of your sign-in and the request/message
identifiers (not your name or message text), the Worker reads
what it needs from Firestore and sends the notification through
Firebase Cloud Messaging, and it keeps limited records to
prevent abuse and duplicates. A message notification carries
only the sender's first name; message text never appears in a
notification.

### Permissions

Mashy asks for permissions only when a feature needs them:
physical activity (step counting), location (live walk, Buddy,
SOS), notifications, and reading steps and sleep from
Health Connect. Mashy never sends SMS itself: choosing SMS
for SOS opens your Messages app with the message pre-filled,
and you tap Send. You can revoke any permission in
Android settings; the related feature will stop working.

### Retention and account deletion

On-device data stays until you delete it or uninstall the app.
Account data stays until you delete your account.

You can permanently delete your account in the app (we may ask
you to sign in again to confirm). Deletion removes: your
sign-in account, your public profile, your block list, your
notification token, and all Mashy data on this phone, and it
closes any walk request that is still open or accepted. What
remains: walk requests and chat messages you already shared
with another walker stay visible to that walker because they
are part of their history; backup files you exported yourself;
and your data on any other phone. SOS messages already sent
are not deleted from the recipient's phone.

### Changes

If this policy changes, we will update this page and its
last-updated date. For any privacy question or to request
deletion of your data, contact us at the email above.
