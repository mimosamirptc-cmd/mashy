# Mashy — Claude independent review brief

## Your role

You are the independent QA reviewer and product critic for **Mashy — Keep Fit Walkers**.
Milo is the implementer. Mahmoud is the product owner and final decision-maker.

For the first pass: **review and test only. Do not change code.**
Your job is to find what is broken, confusing, unsafe, inconsistent, or likely to fail in real use — especially issues the implementer may have missed. Be adversarial and evidence-based. Do not assume a feature works because the code or comments say it does.

Write the final report in simple Arabic for Mahmoud, while keeping file names, class names, and technical terms in English where useful.

## Current build under review

- Repository: `https://github.com/mimosamirptc-cmd/mashy`
- Branch to review: `main`
- Commit: `c36e4dc062f7fa1f3618b5efd3812f2becd1a5bb`
- Build: 36
- CI: GitHub Actions run `47965928247`, 12/12 steps green
- APK: `mashy-debug.apk`, 29,183,442 bytes
- APK MD5: `79ec9f29970adb351d80fcec2a1a0383`
- Package: `com.mashy.walkers`
- Database: Room v13
- Owner's test phone: Samsung M51

CI proves compilation and unit tests only. It does **not** prove real-device behaviour.

`README.md` and `VERIFICATION.md` are useful background, but parts are outdated. Verify everything against the current code and this brief.

## Product intent

Mashy is a bilingual Arabic RTL + English walking app intended for long-term daily use. Core areas:

1. Real step counting, distance, calories, live GPS walks, history and reports.
2. Challenges, streaks, levels/XP, badges and friends/community.
3. Walking Buddy: planned walk requests and instant “Walk Now”; acceptance opens chat so walkers can agree and walk together.
4. Health features: active minutes, weight/BMI, water, pace/elevation, monthly/yearly reports, home widget, sleep tracking, automatic workout detection.
5. Safety: SOS to trusted contacts chosen by the user.

## Non-negotiable product rules

- No fake walkers, fake acceptance, invented contacts, placeholder data, canned replies, or invented health data presented as real.
- No silent failures. Loading, success, empty, permission, offline, and error states must be honest and visible, with retry where appropriate.
- Frequently used actions/data should be visible inline, not hidden behind unnecessary buttons.
- If a label is too wide, shrink it to fit one line instead of wrapping/breaking it apart. User-written body text and important error messages may wrap.
- Arabic RTL and English must both work. Check truncation, direction, numbers, plurals, and mixed Arabic/English text.
- Profile asks for city only. Buddy location must show area/district and approximate distance only, not exact location.
- No Buddy filters in v1, including gender.
- Walk Now ranges are 1/3/5 km. A real fresh location is required before sending; no phantom request when location is unavailable.
- Built-in step counting is always on. Health Connect/Samsung Health steps must never be added on top of the same built-in steps. Import is delta-only and must not double-count live walks.
- Returning from Samsung Health/Health Connect without granting permission must be silent: no “denied” status anywhere.
- Automatic workout detection is suggestion-only. It must never auto-log a workout. It must not duplicate a live walk.
- Sleep: Health Connect sessions first, manual bedtime/wake fallback. Manual entry wins for that night; Health Connect fills gaps. Missing nights are gaps, not zero-sleep bars.
- XP = floor(100 × lifetime km) + 50 × finished walks + 25 × best-streak days. XP must never drop when a current streak breaks.
- Level groups: 1–10 Amateur/هاوي, 11–20 Practitioner/ممارس, 21–30 Pro/محترف, 31–40 Expert/خبير, 41+ Legend/أسطورة.
- Streak metal ranks follow the current streak: Bronze 3–6 days, Silver 7–13, Gold 14–29, Platinum 30–59, Diamond 60+. Earned badges remain earned.
- SOS drill sends nothing and must be kept. Real SOS sends a real SMS only to trusted contacts saved by the user. Never invent a contact. WhatsApp cannot auto-send; a WhatsApp option may only open a pre-filled chat for the user to send.
- Login UI is Google + Email only for now. Phone UI was removed; do not recommend re-enabling it without checking Firebase plan constraints.
- No ads in this period.
- Never publish the app. Publishing is Mahmoud's decision and action.
- Do not print, copy, or expose passwords, tokens, private keys, personal backups, or personal health/location data. Use test accounts/data only.
- Do not modify signing configuration, Firebase configuration, Firestore rules, or GitHub workflow files without Mahmoud's explicit approval.

## Areas needing especially hard review

Mahmoud has tested for about a week and keeps finding mistakes when opening/using the app. Treat basic navigation and first-open behaviour as high risk, not as already proven.

Review at least:

- Cold start, first run, sign-up/sign-in, returning user, sign-out, account switching, expired/offline auth.
- Every bottom-tab and back-navigation path; dead buttons, wrong destinations, lost state, duplicated screens, crashes.
- Permissions: activity recognition, location, notifications, SMS, Health Connect; grant, deny, revoke, return without granting, “don't ask again”.
- Step service: start/stop, background, screen off, app killed, reboot, auto-pause/resume, midnight/Cairo date change, sensor baseline, duplicate/missing steps.
- Live walk: start, pause/resume if present, finish, discard, GPS loss, indoor use, route map, distance/calories/pace/elevation, midnight split, process death.
- Health Connect: steps delta, sleep sessions/stages, duplicate sessions, manual sleep replacement, time zones, missing data, revoked permission.
- Automatic workout detection: 10-minute threshold, gaps, cadence, live-walk exclusion, save/discard, deleting a saved detected walk without removing real day steps.
- Buddy: Walk Now and planned requests, location gate, timeout, cancel, accept, duplicate requests, chat, block/report if present, offline/Firebase errors, two-account behaviour.
- Community/challenges/streaks/XP/badges: incorrect “joined” states, double awards, streak freeze consumption, level thresholds, progress calculations.
- Profile/settings: height/weight/BMI, goals, water, sleep goal, notification toggle, trusted contacts, backup/export/import and data loss.
- Database migrations, especially v12 → v13; existing walks, steps, weights, water and settings must survive.
- Arabic RTL, English, dark/light mode, small screens, large font/accessibility, truncated labels, overlapping UI.
- Battery, foreground-service notification, background restrictions on Samsung devices.
- Firebase/Firestore security and privacy: who can read/write profiles, requests, chats and location-related data.
- Error handling: no network, slow network, Firebase unavailable, malformed/old backup, empty database, very large history.

## Testing method

1. Inspect the whole current codebase and recent commit history. Map the main user flows before judging individual files.
2. Run the existing unit tests and a debug build locally if the environment allows. Run Android lint/static checks if available.
3. Use an emulator if available for navigation, permissions, rotation, process death, offline mode, Arabic RTL, dark mode, and seeded/test data.
4. Clearly separate:
   - **Confirmed by running tests/emulator**
   - **Confirmed by code inspection**
   - **Hypothesis needing Mahmoud's M51**
   - **UX/product suggestion, not a bug**
5. Do not claim Samsung Health, real GPS, step-sensor, SMS, reboot, battery, or two-phone behaviour is proven unless it was actually tested on real devices.
6. For every suspected bug, try to disprove it by tracing the full flow and checking guards, state restoration, and existing tests.

## Required report format

Start with a short verdict: is Build 36 safe/reliable enough for wider testing, and what are the top blockers?

Then list findings by severity:

- **P0 — blocker:** crash, data loss, wrong step/health totals, privacy/security, SOS failure, cannot sign in/use core flow.
- **P1 — major:** core feature unreliable, duplicate records, wrong state, dead-end flow, serious Arabic/RTL breakage.
- **P2 — minor/UX:** confusion, polish, wording, layout, performance, maintainability.

For each finding include:

1. Title and severity
2. Screen/flow
3. Exact reproduction steps
4. Expected vs actual
5. Evidence: file + line/function, test output, screenshot, or log
6. User impact
7. Suggested fix direction
8. Regression test that would prove the fix
9. Confidence: confirmed / likely / hypothesis

End with:

- A prioritised fix order for Milo.
- A regression checklist Mahmoud can run on his M51.
- Anything you could not test and exactly what device/account/data is needed.
- Product/UX improvement suggestions separately from bugs.

## Collaboration protocol

1. Claude reviews first and produces the report. No code changes in the first pass.
2. Mahmoud approves which findings/suggestions to act on.
3. Milo implements approved fixes on a separate branch/commit and reports what changed.
4. Claude re-reviews the diff and reruns the same checklist; Claude must say whether each original finding is fixed, partly fixed, or still present.
5. Only then is a new APK delivered for Mahmoud's M51 test.
6. Claude and Milo must not edit the same branch at the same time. GitHub commits/branches and this report are the shared record.
7. If Claude later implements a fix instead, it must use its own branch/pull request so Milo can review the diff before it reaches `main`.

## First prompt to paste into Claude Code

Review Mashy Build 36 as an independent QA tester and product critic. Read `CLAUDE_REVIEW_BRIEF.md` first, then inspect the entire current codebase and recent history. Do not change code in this first pass. Run unit tests/build/lint and emulator checks if available. Hunt specifically for crashes, dead buttons, navigation/state bugs, wrong step or health totals, duplicate records, permission dead ends, Arabic RTL/truncation problems, Firebase/privacy issues, and misleading empty/error states. Separate confirmed bugs from hypotheses and UX suggestions. Produce the Arabic report in the exact severity/evidence format required by the brief, ending with a prioritised fix order for Milo and an M51 regression checklist for Mahmoud.
