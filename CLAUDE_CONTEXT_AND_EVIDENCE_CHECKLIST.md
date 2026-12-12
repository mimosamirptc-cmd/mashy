# Mashy — Claude context, evidence, and test-state checklist

## Purpose

Read this with:

1. `CLAUDE_REVIEW_BRIEF.md` — independent QA and bug review
2. `CLAUDE_DESIGN_AND_ROADMAP_BRIEF.md` — complete redesign and feature roadmap

Those two files contain the main product decisions, design direction, feature status, and roadmap. This third file closes context gaps that are not visible from the code alone: Firebase console state, current test state, evidence Mahmoud should provide, and questions Claude should not guess.

## Important limitation

The briefs are a detailed summary of the decisions that matter. They are **not** a transcript of every conversation, and they do not replace:

- The actual repository/code
- Screenshots or screen recordings from Mahmoud's Samsung M51
- The exact bugs Mahmoud personally saw while testing
- Reference screenshots for the desired design
- Real-device testing

If evidence is missing, say so in the report and list exactly what is needed. Do not fill gaps with assumptions.

## Current product/test state

- Current build: **36**
- Commit: `c36e4dc062f7fa1f3618b5efd3812f2becd1a5bb`
- CI run: `47965928247`, 12/12 steps green
- APK size: 29,183,442 bytes
- APK MD5: `79ec9f29970adb351d80fcec2a1a0383`
- Database: Room v13
- Mahmoud's phone: Samsung M51
- Mahmoud has tested Mashy for about a week and reports that he keeps finding mistakes when opening/using it.
- Mahmoud considers the current interface unacceptable and wants a genuinely new design.
- CI proves compilation and unit tests only. It does not prove Samsung Health, Health Connect, GPS, step sensor, SMS, reboot, battery, or two-phone behaviour.

Still needing real-device confirmation includes:

- Sleep screen with real Health Connect sleep or an honest empty state
- Manual sleep logging/replacement
- 10+ minute walk producing exactly one detected-workout suggestion
- No detected-workout suggestion during a live walk
- No “denied” text after returning from Samsung Health without granting permission
- Existing walks/steps/weights/water surviving DB v12 → v13
- Real Email sign-in
- Notification toggle OFF while step counting continues, then ON restoring the notification
- Restart/reboot behaviour
- Two-phone Walk Now create/accept/chat/cancel/block with two different accounts
- Real Health Connect/Samsung Health linking and delta-only step import
- SOS after Mahmoud adds a real trusted contact
- Arabic RTL, digits, plurals, dark/light mode on the M51
- Phase 1 features on-device: weight/BMI/height, water, widget, elevation on a new GPS walk, monthly/yearly report

## Firebase / backend state not fully visible in code

- Firebase project name: **Mashy**
- Project ID: `mashy1`
- Project number: `195485820015`
- Plan: **Spark ($0)**. Mahmoud explicitly does not want to upgrade to Blaze now.
- Android package: `com.mashy.walkers`
- Firestore: Standard edition, default database, `eur3` Europe
- Auth providers enabled in console: Google, Email/Password, Phone
- Phone sign-in UI was removed. Firebase SMS phone auth requires Blaze, so phone sign-in cannot work on the current Spark plan.
- Firestore rules were published by Mahmoud. A local copy exists as `firestore.rules` in the repo.
- Three composite indexes were created and enabled:
  - `walkRequests`: `status` + `createdAt` descending
  - `walkRequests`: `creatorUid` + `createdAt` descending
  - `walkRequests`: `accepterUid` + `createdAt` descending
- Debug SHA-1 fingerprint was added in Firebase console.
- Current `app/google-services.json` is the fresh file with Android and web OAuth clients. Do not revert or replace it without Mahmoud's approval.
- Google sign-in worked live once; Google emailed Mahmoud that account data was shared with the project.
- OAuth consent screen still shows the project number instead of **“Mashy”**. Fixing the app name in Google Cloud Console is pending Mahmoud's laptop session.
- FCM is receive-only. There is no server-side push-notification sending yet.
- Steps, walks, history, and reports are local in Room by design. Firebase is used for Auth, Firestore profiles/walk requests/messages, and receive-only messaging.

Do not ask Mahmoud for passwords, tokens, private keys, personal backups, or his personal database. If console verification is needed, list the exact screen/value to check and let Mahmoud perform or approve the access.

## Evidence Mahmoud should add

Create these folders inside the cloned `mashy` project or send the files to Claude with the briefs:

```text
claude-evidence/
  current-screens/
  bugs/
  references/
  videos/
  logs/
```

### Current screens

Screenshots from Build 36 on the M51, ideally Arabic dark mode first, then English/light mode for key screens:

- Home
- Live walk
- Walk Now search
- Walking Buddy tabs
- Chat
- Community/feed
- Challenges
- History and walk detail
- Reports
- Sleep
- Weight/BMI
- Water
- Profile/settings
- Levels/badges
- SOS/trusted contacts
- Sign-up/sign-in

### Bugs Mahmoud personally saw

For each bug, provide screenshot/video plus:

- What he tapped
- What he expected
- What happened
- Whether it happens every time
- Account state: signed in/out, permissions granted/denied, online/offline
- Build number

This is essential. The briefs describe areas to hunt, but they do not contain every exact defect Mahmoud encountered during his week of testing.

### Design references

Send the reference images Mahmoud already chose/discussed:

- Samsung Health
- Google Fit
- Strava feed
- Apple Health
- Uber/inDrive-style map search if available
- Weekly goal chart reference

The briefs describe what to take from each reference, but Claude should see the images rather than imagine them.

### Logs

Only if a crash or specific failure occurs:

- Android logcat around the crash
- Exact time and steps before the crash
- Whether the app was foreground/background
- Battery/permission state if relevant

Remove personal messages, phone numbers, exact location, tokens, and unrelated private data before sharing logs.

## Test accounts and safety

- Buddy/chat testing needs two different accounts/phones.
- Mahmoud should sign in himself. Do not request or record his passwords.
- Use test profiles/data where possible.
- SOS drill first. Real SOS only after Mahmoud adds a real trusted contact and explicitly chooses to test it.
- Never invent a trusted contact, walker, acceptance, route, sleep session, or health record to make a flow appear complete.
- Location evidence should show area/approximate distance only unless Mahmoud deliberately provides a test location.

## Decisions Claude should not guess

Ask Mahmoud, or present options with a recommendation, for:

- SOS SMS/WhatsApp two-channel build approval
- Monthly 20-day goal: editable or fixed example
- Final navigation structure if the redesign changes major tabs
- Whether Phase 3 food/calories should come before or after the full redesign
- Any change to Buddy privacy, location precision, filters, or matching rules
- Any Firebase plan change, paid service, ads, or publishing step
- Logo changes

## Complete handoff checklist

Claude has enough context to start when it has:

- [ ] The cloned `mashy` repository at Build 36 commit `c36e4dc0`
- [ ] `CLAUDE_REVIEW_BRIEF.md`
- [ ] `CLAUDE_DESIGN_AND_ROADMAP_BRIEF.md`
- [ ] `CLAUDE_CONTEXT_AND_EVIDENCE_CHECKLIST.md`
- [ ] Current-screen screenshots from Mahmoud's M51
- [ ] Bug screenshots/videos and reproduction notes
- [ ] Design reference images
- [ ] Build 36 APK if Claude cannot build/run the project locally

Without the screenshots/evidence, Claude can still review code and propose a redesign, but it must label visual and real-device conclusions as unverified.
