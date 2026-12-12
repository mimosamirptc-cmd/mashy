# Hotfix: شاشة فاضية على M51 — `claude/bottombar-fix` @ `a3f7a93`

**السبب الجذري:** في `MashyBottomBar`، الـ Column بتاع زرار Walk اللي في النص كان عليه `.fillMaxHeight()`، واتضاف في R2.1/R4a (`24142cc`).
- الـ Scaffold بيدي الـ bottomBar قيود مفتوحة لحد ارتفاع الشاشة كلها.
- الـ Row بتاع `NavigationBar` عليه `defaultMinSize(80dp)` بس، مش ارتفاع ثابت.
- علشان كده الـ bar اتمد لحد ارتفاع الشاشة كله (914dp)، و`innerPadding.bottom` بقى 914dp، فمساحة المحتوى بقت **0dp**.
- النتيجة: كل الشاشات اللي فيها الـ bar (النهاردة، صحتي، الرفقاء، أنا) بتطلع فاضية، والتابات بتظهر في نص الشاشة.

**إصلاح `c60a35b` (fillMaxSize للـ Scaffold والـ NavHost) مش كفاية:** الـ test بيفشل عليه (bar = 914dp، content = 0dp).

**الإصلاح:** `.heightIn(min = 80.dp)` بدل `.fillMaxHeight()`، و`fillMaxHeight` مبقاش مستخدم في أي حتة في `main/java`.
**الـ test الجديد:** `BottomBarLayoutTest` بيحط الـ bar جوه Scaffold بملء الشاشة (411×914) ويقيس: الـ bar أقل من 140dp، والمحتوى أكبر من 600dp. النتيجة بعد الإصلاح: 80dp / 834dp. ✓
- الحزمة كلها: 464 test، و`assembleDebug` اشتغل، والـ lint فيه 0 errors.

**ليه الـ CI والصور ما مسكوهاش:** صورة الـ bottom nav كانت بتتصور جوه Box ثابت مقاسه 411×200، وكل الشاشات التانية اتصورت كـ Content لوحدها من غير الـ Scaffold الحقيقي. **ومراجعتي أنا كمان ما مسكتهاش.** الـ APK اللي أنا بعته (`a36f939`) فيه نفس العطل.

**المطلوب من دلوقتي:** كل دفعة UI لازم يكون فيها test لـ layout الهيكل الحقيقي (Scaffold + bar)، مش صور content لوحدها بس.

**الـ APK:** `Mashy-fix-a3f7a93-debug.apk` = ‏`c60a35b` (فيه رابط الـ push worker) + الإصلاح. اتوقّع بنفس المفتاح، فبيتثبّت فوق النسخة الحالية.
