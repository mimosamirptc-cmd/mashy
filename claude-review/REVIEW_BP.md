# مراجعة Claude لدفعة BP

- **الـ branch:** `batch/bp` @ `4e9893e`
- **مبنية فوق:** `30604b1` + خطوة الـ lint في الـ CI
- **التاريخ:** 2026-12-12

## الحكم: ❌ مرفوضة لسبب واحد بسيط (compile error). كل الباقي سليم

| الفحص | النتيجة |
|---|---|
| `compileDebugKotlin` | **❌ فشل:** `BuddyScreen.kt:266:77`: "Smart cast to 'ProfileEntity' is impossible, because 'profile' is a delegated property." **الـ CI هيفشل في نفس المكان** |
| بعد إصلاح سطر واحد محليًا (`profile.let { p -> p != null && !PushPolicy.canCreateWithName(p.name) }`) | `testDebugUnitTest` **118 test: ‏117 نجحوا + BUG_15 skip** · `assembleDebug` ✅ · `lintDebug` **صفر errors** |
| `push-worker`: `vitest run` | **29/29 ✅** |
| `push-worker`: `tsc --noEmit` | **❌ فيه 2 error:** `src/durableObject.ts:23` (`env: unknown` بيتبعت لـ `super(ctx, env)` اللي مستني `Env`). و`test/handler.test.ts:50` (`JsonWebKey \| ArrayBuffer` بيتبعت لـ `Uint8Array.from`). الـ deploy هيشتغل، لأن esbuild مش بيعمل type-check، بس `npm run typecheck` بيفشل |
| `wrangler deploy --dry-run` | ✅ الـ bundle 31KB، والـ binding بتاع `RATE_LIMITER` (Durable Object) موجود |
| اختبارات الـ rules (BZ) | ⏳ لسه ما اتشغّلتش (`storage.googleapis.com` لسه متقفل) |

## مراجعة الأمان (من قراية الكود)
- **التحقق من الـ token ✅:** ‏`alg == RS256` بس، وفيه kid lookup، والـ JWKs بتتعمل لها cache حسب `Cache-Control` (من دقيقة لـ 6 ساعات)، وفيه in-flight dedupe، وحد أقصى لطول الـ token، وbase64url صارم. و`aud` و`iss` = `mashy1`.
- **الـ scopes ✅:** `datastore` + `firebase.messaging` بس. ومفيش أي secret في الريبو، والـ `wrangler.toml` نضيف.
- **الـ Rate limit والـ dedupe ✅:** في Durable Object من نوع SQLite (مش KV).

## المطلوب (BP.1)
1. يصلّح `BuddyScreen.kt:266`.
2. يصلّح الـ 2 errors بتوع tsc (`constructor(ctx: DurableObjectState, env: Env)` وtype صح في الـ test).
3. ✅ **عملتها أنا:** الـ branch `ci/worker-tests` (فوق `4e9893e`) فيه job جديد `push-worker` في الـ CI (`npm ci` ← typecheck ← tests)، ومعاه `push-worker/package-lock.json`. Milo يبني BP.1 فوقه. الـ job ده **هيفشل لحد ما الـ tsc errors تتصلح**، وده مقصود.

---

## إعادة المراجعة: BP.1 @ `9357f69` (2026-12-12)

**الحكم: ✅ مقبولة.** ومعاها commit تصحيح مني: `ci/worker-lockfix` @ `3166d2b`.

| الفحص | النتيجة |
|---|---|
| Android: `testDebugUnitTest` | 118: ‏117 نجحوا + BUG_15 skip |
| `assembleDebug` / `lintDebug` | ✅ / صفر errors |
| الإصلاحات التلاتة | مطابقة للمطلوب بالظبط (سطر في كل ملف) |
| `push-worker`: `npm ci` | ❌ **بسبب غلطة مني:** الـ `package-lock.json` اللي رفعته على `ci/worker-tests` مش متزامن، بسبب peer اختياري هو `@types/node` (`npm ci` بيرفض: 18.19 مش 26.x). ومن غيره الـ CI job هيفشل |
| **التصحيح (`3166d2b`)** | ثبّتّ `@types/node ^22` في devDependencies، وولّدت الـ lock من جديد بـ npm 10 (نفس النسخة اللي في Node 20 على الـ CI). جرّبت `npm ci` ← `tsc --noEmit` (exit 0) ← `vitest` **29/29**. واتأكدت إن `npm ci` بينجح بـ npm 10 |

**المطلوب من Milo:** يعمل fast-forward لـ `batch/bp` على `origin/ci/worker-lockfix`، أو يبني S1 فوقه على طول.
