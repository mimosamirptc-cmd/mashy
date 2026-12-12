# Mashy — agreed ideas, decisions, and system changes

## Purpose

This is the decision log Claude should use so it does not start from zero or reopen choices Mahmoud already made.

Read it with:

1. `CLAUDE_REVIEW_BRIEF.md`
2. `CLAUDE_DESIGN_AND_ROADMAP_BRIEF.md`
3. `CLAUDE_CONTEXT_AND_EVIDENCE_CHECKLIST.md`

Status labels used below:

- **Decided:** preserve unless Mahmoud explicitly changes it.
- **Built, verify:** implemented, but not automatically proven on Mahmoud's phone.
- **Approved next/later:** agreed direction, not yet built.
- **Pending Mahmoud:** do not implement or assume.
- **Deferred/rejected:** do not bring back as a near-term recommendation without new evidence and Mahmoud's approval.

## Product idea

**Decided**

- Mashy — Keep Fit Walkers is a bilingual Arabic RTL + English walking app for long-term daily use.
- It combines:
  1. Real step counting, live GPS walks, history, reports, and health tracking.
  2. Challenges, streaks, XP/levels, badges, friends, and community.
  3. Walking Buddy matching: planned requests and instant “Walk Now”; acceptance opens chat so people can agree and walk together.
  4. Safety through SOS to trusted contacts chosen by the user.
- Future umbrella/developer brand: **Sphinx**. Mashy's package remains `com.mashy.walkers`; later apps may use `com.sphinx.…`.
- Publishing is Mahmoud's decision and action. Never publish for him.
- No fake walkers, fake acceptance, invented contacts, placeholder health data, canned replies, or decorative numbers presented as real.
- No silent failures. Loading, empty, offline, permission, success, and error states must be honest and visible.
- Mahmoud's current verdict: the app still has many mistakes and the current interface is unacceptable. He wants Claude to independently test/review and propose a genuinely new design; Milo implements; Claude re-reviews before another APK.

## Brand and interface direction

**Decided**

- Final logo direction: two emerald walkers, green route/location pin, bold white “Mashy”, “KEEP FIT WALKERS” beneath, deep-black rounded-square badge. Installed as launcher icon.
- Notification small icon: white “M” on transparency.
- Desired feel: premium, calm, modern, eye-comfortable, trustworthy, easy every day.
- **Approved 2026-12-12:** bundle **IBM Plex Sans Arabic + IBM Plex Sans** as the app type family.
- Reference mix Mahmoud chose:
  - Samsung Health as the base health-dashboard feeling.
  - Google Fit simplicity and understandable goals/weekly visualisation.
  - Strava feed shape, walk activity presentation, and route map.
  - Uber/inDrive-style Walk Now map search: full-screen map, clear searching state, bottom card/sheet.
  - Apple Health clean cards/time organisation where useful.
- Redesign means a new information architecture, hierarchy, components, and screen layouts — not only recolouring.
- Frequently used data/actions must be visible inline, not hidden behind unnecessary buttons.
- If a label is too wide, shrink it to fit one line instead of wrapping/breaking it apart. User-written body text and important error messages may wrap.
- Arabic RTL and English are both core layouts. Check truncation, direction, numerals, plurals, and mixed text.
- Dark and light modes both matter. Maps and charts must remain readable.
- Profile order broadly: header → height/weight/BMI → Health Connect → history → settings → step source → account → trusted contacts → notifications → block list → backup → version → badges last.
- BMI appears directly under height/weight. Weight logging appears beside the weight row.
- Buddy tabs have a short explanatory note at the top.
- XP/level explanation is visible in Profile; tapping the level header opens Levels.
- Streak metal rank appears beside the streak; level-group title appears with the level.
- **Approved 2026-12-12:** new main navigation is **Today / Health / Walk centre button / Buddy / Me**. Settings becomes its own screen while preserving Mahmoud's chosen settings order. Challenges/badges move under Me. Community is removed from main navigation until Phase 4 provides a real cloud feed with real people.

## Step counting and live walks

**Decided / built, verify**

- Built-in counting is the default and always on; it is not a user-toggleable step source.
- Native tracking uses the hardware step counter through a foreground service, persisted sensor baseline, reboot handling, auto-pause after about 60 seconds without steps, and resume when steps return.
- The counter must track real life and stop when Mahmoud stops.
- Persistent “counting your steps” notification is ON by default. Settings toggle is the off-switch; it is not swipe-dismissible. Turning it off hides that notification without stopping counting or disabling all notifications.
- Live walks record GPS route/distance where permission and signal allow. Walk detail/feed can show a static route map when at least two route points exist.
- Elevation is recorded going forward from GPS altitude; older walks must honestly show not recorded.
- Manual step entry exists as a fallback in Profile.
- Cairo date/midnight handling matters for day totals and walks crossing midnight.

## Health Connect and Samsung Health

**Decided / built, verify**

- Samsung Health and Health Connect are presented as one merged option: **“Samsung Health (Health Connect)”**.
- “Open Samsung Health” helper belongs inside that section only.
- Health Connect is offered prominently after sign-in/onboarding; Home's connect action deep-links to the Health Connect section in Profile.
- Built-in steps and Health Connect steps are the same steps, never added together.
- Health Connect step import is delta-only and skipped during a live walk to prevent double-counting.
- Returning from Samsung Health/Health Connect without granting permission is **silent**: no “denied” status anywhere; only the connect/retry path remains.
- Direct Google Fit integration was removed. Google closed new Fit sign-ups and the APIs end in 2026. Fit steps can still arrive through Health Connect if the phone shares them there.
- Sleep uses Health Connect sleep sessions first, read live and not stored as fake/manual records. Manual bedtime/wake is the fallback. Manual entry wins for a night; Health Connect fills gaps. Missing nights are gaps, not zero bars.

## Health features and phases

Mahmoud chose 15 health/social features and authorised phased building.

### Phase 1 — built, verify

- Active minutes
- Weight & BMI
- Water intake
- Pace & elevation
- Monthly/yearly report
- Home-screen widget

### Phase 2 — built in Build 36, verify on M51

- Sleep tracking: last night, 7-night chart, 8-hour default goal editable 4–12 hours, manual logging, history/delete.
- Automatic workout detection:
  - Continuous stepping with a 60-second gap rule.
  - At 10 minutes, emit exactly one suggestion.
  - Cadence at least 140 steps/minute suggests RUN; otherwise WALK.
  - Suggestion only, never auto-logged.
  - Save creates a finished solo walk without re-banking steps already counted.
  - Discard deletes only the suggestion.
  - No detection from live-walk deltas.
  - Deleting a saved detected walk must not remove real sensor-counted day steps.
- D11 silent permission fix rides in Build 36.

### Phase 3 — approved next

- Light food diary
- Calories in vs calories out

Keep it light and integrated; do not turn Mashy into a cluttered calorie app.
- **Approved 2026-12-12:** age and gender are mandatory profile fields for BMR/calories-out calculation. Existing users must be prompted to complete them when Phase 3 ships.

### Phase 4 — approved later, cloud/social

- Clubs and groups
- Global challenges
- Friend achievements
- Route segments and leaderboards
- Kudos on walks

These need Firestore data design, security rules, indexes, privacy/abuse handling, and possibly Firebase console work. Sequence them; do not build all at once.

## Goals, streaks, XP, levels, and badges

**Decided / built, verify**

- Daily goal presets: 5,000 / 8,000 / 10,000 / 15,000 / 20,000. Preset and slider change together.
- Seeded challenge presets must never show “Joined” for something Mahmoud did not join. Presets became Profile goals.
- Weekly goal chart direction: Samsung Health/Google Fit-like bars per day showing whether the goal was hit. Reference screenshots were discussed and are included in the handoff evidence where available.
- Monthly goal of 20 days is currently an example value. **Approved 2026-12-12:** make it editable from 10 to 31 days, default 20.
- XP formula:

```text
XP = floor(100 × lifetime km) + 50 × finished walks + 25 × best-streak days
```

- Best streak is used so XP never drops when a current streak breaks.
- Level XP thresholds equal 100 × km thresholds. No re-laddering; gaps already grow and should be visible on the Levels screen.
- 11 named levels to 10,000 km, then endless “Eternal walker +N”.
- Level groups by displayed level number:
  - 1–10 هاوي / Amateur
  - 11–20 ممارس / Practitioner
  - 21–30 محترف / Pro
  - 31–40 خبير / Expert
  - 41+ أسطورة / Legend
- Metal names belong to streaks only:
  - 3–6 days برونزي / Bronze
  - 7–13 فضي / Silver
  - 14–29 ذهبي / Gold
  - 30–59 بلاتيني / Platinum
  - 60+ ماسي / Diamond
  - Under 3 days: no rank yet
- Live streak rank follows the current streak and can drop. Earned streak badges remain earned forever.
- Human titles belong to level groups only; metal ranks belong to streaks only.
- **Approved 2026-12-12:** replace the 11-level ladder with a denser 50-level ladder, first progress around 1–2 km, keeping the XP formula, human groups, and metal streak ranks. Review names/thresholds with Claude; fix “Golden legend” placement/name so it does not contradict the Amateur group.

## Walking Buddy, chat, and community

**Decided / built, verify**

- Profile asks for city only.
- Area is auto-derived from location when creating a Buddy request.
- Location shown to others is area/district plus approximate distance only, for safety.
- Buddy cards should show achievements, badges, and total walked distance/steps where data is real and available.
- No filters in v1, including gender.
- Requests split into Planned and Instant “Walk Now”.
- Walk Now ranges: 1/3/5 km. First accepter opens chat.
- Walk Now requires a real fresh location fix before creating a request. No phantom request when location is off/unavailable.
- Indoor location gate accepts network location as well as GPS, with the same freshness requirement and honest no-fix wording. SOS and live-walk route recording remain GPS-focused.
- Search screen states must remain real: loading, searching, accepted with real name/Open chat, timeout/Try again, cancelled/expired/completed/gone/load error, map-location failure, cancel confirmation.
- No fake nearby walkers or simulated acceptance.
- **Approved 2026-12-12:** implement real Walk Now range filtering now. Store only coarse geohash + district/area, never exact coordinates; show approximate distance; add request expiry; Firestore rules changes for these fields are approved in principle.
- Avatars: photo upload plus six illustrated options.
- Community feed direction is Strava-like. User-written post/chat text may wrap.
- Blocking/cancelling/deleting a person, request, or contact must remain Mahmoud's explicit action. Never move him into a chat/screen without his choice.

## Maps

**Decided / built, verify**

- Walk Now search uses a full-bleed map with a floating bottom card. This is a deliberate exception to normal map framing.
- Dark tiles: Esri World Dark Gray Canvas.
- Light tiles: OpenStreetMap.
- Tile style follows system dark/light theme.
- Attribution must be complete and readable; shrink attribution text to fit rather than truncating the credit.
- Do not return to CARTO basemaps. CARTO raster tiles began requiring an API key and produced “API KEY REQUIRED” watermark tiles in Build 32.
- Route maps appear after walks when enough route points exist.

## Login, Firebase, and backend

**Decided / built, verify**

- Backend path: Firebase Auth + Firestore + Messaging.
- Firebase project: **Mashy**, project ID `mashy1`, project number `195485820015`, Spark plan $0.
- Mahmoud explicitly said not to upgrade to Blaze.
- Firestore: Standard edition, default database, `eur3` Europe.
- Auth providers enabled in console: Google, Email/Password, Phone.
- Login UI: clean centred chooser, Google + Email only. Phone UI removed for now; phone code kept for later.
- Firebase SMS phone auth requires Blaze, so phone sign-in cannot work on Spark.
- First run: fresh install opens sign-up first with Google + Email and “Already have an account? Sign in” underneath, in Arabic and English. Returning users go straight to Home.
- “Continue without an account” was removed.
- Profile/Buddy/chat Sign in opens the sign-in form directly.
- Google sign-in worked live once. OAuth consent screen still shows the project number instead of “Mashy”; fixing that name in Google Cloud Console is pending Mahmoud's laptop session.
- Debug SHA-1 was added. Current `google-services.json` is the fresh file with Android/web OAuth clients; do not revert it.
- Firestore rules were published. Three composite indexes exist for `walkRequests` by status/creator/accepter plus `createdAt` descending.
- Steps, walks, history, and reports remain local in Room by design.
- Firebase provides Auth, Firestore profiles/walk requests/messages, and receive-only FCM.
- No push-notification sending yet.
- Cloud profile is thin: name, city, goal, avatar. Richer Buddy-card stats are a known gap.
- Backup restore intentionally unlinks the Firebase profile; user signs in again.

## Database and data integrity

**Decided / built, verify**

- Current Room database: v13.
- Migrations must be additive and preserve existing data. No destructive fallback.
- Build 36 migration v12 → v13 adds sleep entries, detected workouts, sleep goal, and detected-walk marker.
- Existing walks, steps, weights, water, settings, and profile data must survive upgrades.
- Duplicate manual sleep entries for one night must replace, not accumulate.
- Detected-workout save/discard/delete must not double-count or remove real steps.
- Backup/export/import must validate data, avoid duplicates, and never silently destroy existing data.
- Never use Mahmoud's personal backup/database as test evidence without his explicit choice. Prefer test data/accounts.

## SOS and safety

**Decided**

- Real SOS sends a real SMS to trusted contacts saved by Mahmoud.
- Message includes name, time, and Google Maps link when location fix is fresh; otherwise it honestly says location unavailable. Fix indoor location with short GPS then network attempt, label network location approximate, and do not delay SMS excessively.
- Sent/Failed/Unknown reporting must be honest.
- SOS drill sends nothing, only lists who would be alerted. Mahmoud said keep the drill.
- Never invent a trusted contact. If none are saved, guide Mahmoud to add a real one.
- **Approved 2026-12-12:** build two-channel SOS. User chooses SMS auto-send or WhatsApp pre-filled chat. WhatsApp cannot auto-send; Mahmoud taps Send. Location link is a snapshot, not live location.

## Notifications

**Decided / known gap**

- Persistent step-counting notification ON by default, Settings toggle only off-switch.
- Reminder and in-app notification states must not show fake counts or duplicate alerts.
- FCM receiving exists; server-side push sending does not.
- **Approved 2026-12-12:** stay on Spark for now. UI must honestly state Buddy requests/messages appear while the app is open. Revisit Blaze + Cloud Functions before a wider Buddy launch.
- Walk Now/Buddy/chat notifications need real two-account/device verification.

## Known system gaps to evaluate

These are known deferrals, not surprises. Claude should classify each as fix now, redesign/next, later, or safely deferrable:

- No push-notification sending; stay on Spark for now and state the limitation honestly.
- Thin cloud profile/Buddy discovery cards.
- Walk Now range filtering/expiry are approved to implement now with coarse geohash + district only.
- No presence check/worker for Walk Now; fallback planned request created up front.
- Blocking hides from discovery only; shared cloud requests are not automatically cancelled.
- Duplicate guards are mainly UI-side, not fully server-enforced.
- Backup restore unlinks Firebase profile.
- Firestore profile upsert failure does not fail sign-in; it retries later.
- Walk Now request carries profile city as area; no reverse-geocoding.
- Granting location permission does not auto-send a Walk Now request; user taps Send again.
- Some Arabic plural/digit rendering needs M51 verification.
- Error/success banners and user-written text may wrap; they are exceptions to the one-line label rule.

## Deferred or rejected

- **Ads:** none in this period. AdMob later only when there are users.
- **Blind Walk:** deferred; do not build in near-term roadmap.
- **Direct Google Fit:** removed/rejected; use Health Connect.
- **CARTO tiles:** rejected after API-key watermark defect.
- **Phone login UI:** removed for now; do not re-enable without solving Firebase plan/SMS cost and Mahmoud's approval.
- **Blaze upgrade:** stay on Spark for now; revisit before wider Buddy launch.
- **Publishing:** Mahmoud's action only.
- **Fake/demo data:** rejected everywhere.

## Quality and collaboration rules

**Decided**

- Claude is independent tester/reviewer/design critic.
- Milo implements approved fixes/redesign batches.
- Claude re-reviews the diff and repeats the checklist before a new APK is delivered.
- Claude and Milo must not edit the same branch at the same time.
- First Claude pass: review/propose only, no code changes, no commit, no push.
- Mahmoud approves findings, design direction, and pending decisions.
- Separate confirmed bugs, likely bugs, hypotheses needing M51, and UX suggestions.
- CI proves compilation/unit tests only. Only Mahmoud's M51 proves real sensor, GPS, Samsung Health/Health Connect, SMS, reboot, battery, and two-phone behaviour.
- Do not hand Mahmoud an APK as “perfect” based only on code reading or CI.
- Frequently used things must be visible inline.
- When Mahmoud corrects scope, fix the root cause, not only the narrow example.
- If a claim or recommendation turns out wrong, correct it plainly and re-rank options.

## Pending Mahmoud decisions

Do not assume these:

1. Whether Phase 3 food/calories comes before or after the full redesign.
2. Any further change to Buddy privacy, location precision, filters, or matching rules beyond coarse geohash + district.
3. Any paid Firebase/service change, ads, logo change, or publishing step.
4. OAuth consent-screen name fix during laptop session.
5. Final 50-level names/thresholds after Claude review.

## What Claude should output

1. QA report: `CLAUDE_REVIEW_BUILD36.md`
2. Design/roadmap report: `CLAUDE_DESIGN_AND_ROADMAP.md`
3. Explicit list of missing evidence or decisions.
4. Prioritised implementation batches for Milo.
5. Regression checklist for Mahmoud's M51.
