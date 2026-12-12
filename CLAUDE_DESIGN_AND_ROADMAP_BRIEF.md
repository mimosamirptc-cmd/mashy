# Mashy — Claude design redesign and roadmap brief

## Purpose

Read this together with `CLAUDE_REVIEW_BRIEF.md`.

The review brief covers independent QA: bugs, crashes, wrong totals, dead buttons, permissions, data integrity, privacy, and regression testing.

This second brief covers what the first file does **not** fully specify:

1. A complete interface redesign proposal.
2. The product/design decisions Mahmoud has already made.
3. Features already built, approved next, pending Mahmoud's decision, deferred, or explicitly not to build yet.
4. A practical implementation roadmap for Milo.

For this pass, **do not change code**. Produce a separate Arabic design-and-roadmap report that Mahmoud can approve before implementation.

## Owner's verdict on the current interface

Mahmoud considers the old/current interface unacceptable and wants a genuinely new design, not a cosmetic recolour or a few spacing tweaks. He has repeatedly found mistakes while testing, so the redesign must also make flows clearer and harder to misunderstand. Do not hide reliability problems behind prettier screens.

Propose a phased plan that separates:

1. Reliability/blocker fixes.
2. Design system and information architecture.
3. Screen-by-screen redesign.
4. New features.

Explain what should happen first and why. If a redesign batch can safely proceed in parallel with bug fixes, say exactly where the boundary is.

## Brand and design direction

- App: **Mashy — Keep Fit Walkers**
- Future umbrella/developer brand: **Sphinx**
- Package remains `com.mashy.walkers`
- Final logo direction: two emerald walkers, green route/location pin, bold white “Mashy”, “KEEP FIT WALKERS” beneath, deep-black rounded-square badge. Do not redesign the logo in this pass unless you present it as a clearly optional separate proposal.
- Desired feel: premium, calm, modern, eye-comfortable, trustworthy, and easy to use every day.
- Arabic-first experience with full English support. Arabic RTL is a core layout, not a translated afterthought.
- The app should feel like a serious health/walking product with a social layer, not a cluttered dashboard or a generic fitness template.
- Frequently used data/actions must be visible inline. Do not bury daily actions behind unnecessary buttons or menus.
- If a label is too wide, shrink it to fit one line instead of wrapping/breaking it apart. User-written body text and important error messages may wrap.
- No fake walkers, fake acceptance, invented contacts, placeholder health data, canned replies, or decorative numbers presented as real.
- Loading, empty, offline, permission, success, and error states must be designed explicitly for every major screen.

## Reference direction Mahmoud chose

Use these as references for principles, not as layouts to copy:

- **Samsung Health:** main base for the health dashboard feeling — clear daily summary, rings/charts/cards, calm hierarchy.
- **Google Fit:** simplicity, understandable goals, weekly goal visualisation.
- **Strava:** social feed shape, walk activity presentation, route map after a walk, kudos/clubs/challenges direction.
- **Uber / inDrive:** Walk Now map-search experience — full-screen map, clear searching state, bottom card/sheet with status and actions.
- **Apple Health:** clean health cards and time-range organisation where useful.

Current implementation already attempted some of this: Samsung Health-style Home, Strava-style feed, route maps, and a full-bleed dark Walk Now map with a floating bottom card. Mahmoud is still dissatisfied, so audit the result critically instead of assuming those choices succeeded.

## Existing decisions to preserve or explicitly challenge

Preserve these unless your report gives a strong reason and Mahmoud approves a change:

- Bilingual Arabic RTL + English.
- Profile asks for city only.
- Buddy location shows area/district and approximate distance only, never exact location.
- No Buddy filters in v1, including gender.
- Walk Now ranges: 1/3/5 km; real fresh location required before sending.
- Walk Now search: full-bleed map with status/actions in a bottom card; dark map must remain readable with complete attribution.
- Built-in step counting always on; Health Connect/Samsung Health is delta-only and must never double-count.
- Returning from Samsung Health/Health Connect without permission is silent — no “denied” status.
- BMI appears directly under height/weight in Profile; weight logging is beside the weight row.
- Profile order broadly: header → height/weight/BMI → Health Connect → history → settings → step source → account → trusted contacts → notifications → block list → backup → version → badges last.
- XP/levels explanation is visible in Profile; tapping the level header opens Levels.
- Streak metal rank appears beside the streak; level-group title appears with the level.
- Buddy tabs have a short explanatory note at the top.
- First run opens sign-up first with Google + Email and “Already have an account? Sign in” underneath. Returning users go straight to Home.
- Login UI is Google + Email only for now. Phone UI was removed.
- Persistent step-counting notification is ON by default, with a Settings toggle as the off-switch; it is not swipe-dismissible.
- SOS drill sends nothing and must be kept. Real SOS uses only trusted contacts saved by Mahmoud.
- No ads in this period.
- Publishing is Mahmoud's decision/action. Never publish for him.

## Design audit required

Audit the current interface screen by screen and flow by flow. Cover at least:

- Information architecture and bottom navigation: what belongs where, duplicate entry points, dead ends, back behaviour.
- Visual hierarchy: what the eye sees first, primary vs secondary actions, number prominence.
- Typography for Arabic and English, mixed-direction text, numerals, plurals, truncation.
- Colour, contrast, dark/light mode, map readability, chart readability.
- Spacing, alignment, card density, corner radius, elevation, dividers, icon consistency.
- Buttons, inputs, pickers, chips, tabs, dialogs, bottom sheets, snackbars/banners.
- Charts: daily/weekly/monthly steps, sleep, weight, water, reports, goal completion.
- Empty/loading/error/offline/permission states.
- Forms and validation: sign-up/sign-in, profile, goals, manual sleep, weight/water, Buddy requests, trusted contacts.
- Accessibility: touch targets, large font, screen-reader labels, colour-only meaning, reduced motion where relevant.
- Small Android screens, especially Mahmoud's Samsung M51, plus larger-font settings.
- Performance perception: cold start, tab switching, map loading, long history/feed lists.

Screens/flows to specify individually:

1. First run, sign-up, sign-in, onboarding/profile setup
2. Home/dashboard
3. Live walk
4. Walk Now search and result states
5. Walking Buddy: instant and planned requests
6. Buddy chat and walk agreement flow
7. Community/feed, posts, comments
8. Challenges, streaks, XP, levels, badges
9. History and walk detail/route map
10. Reports: weekly/monthly/yearly
11. Sleep
12. Weight/BMI
13. Water and active minutes
14. Profile and settings
15. Health Connect/Samsung Health connection
16. SOS and trusted contacts
17. Backup/export/import
18. Notifications and permission prompts

For each screen, provide:

- Current problems with evidence from code/screenshots/emulator where possible
- Proposed layout and hierarchy
- Primary action and secondary actions
- Data shown inline vs detail screen
- Empty/loading/error/offline/permission states
- Arabic RTL and English notes
- Dark/light notes
- Implementation complexity and regression risk

## Design system deliverable

Propose an implementable Compose/Material 3 design system, including:

- Colour tokens for light and dark themes
- Typography scale for Arabic and English
- Spacing, radius, elevation, and layout grid
- Button, input, card, chip, tab, list-row, dialog, and bottom-sheet styles
- Chart styles and goal/progress treatments
- Map overlay and attribution treatment
- Icon style and usage rules
- Motion/transition principles
- Accessibility and contrast rules

Keep the system practical for one implementer. Avoid a huge component library that delays fixing the product.

## Feature status and roadmap

### Built, but still needs hard verification

- Phase 1 health features: active minutes, weight/BMI, water, pace/elevation, monthly/yearly report, home widget.
- Phase 2 health features: sleep tracking and automatic workout detection.
- XP, gamified levels, level groups, streak metal ranks.
- Walking Buddy, Walk Now, chat, challenges/streaks/badges, community/feed.
- Health Connect step/sleep integration.
- Backup/export/import.
- SOS SMS and drill.

Do not treat “built” as “proven”. Cross-reference the QA report.

### Approved next

Phase 3:

- Light food diary
- Calories in vs calories out

Design these so they fit the new interface and do not turn Mashy into a cluttered calorie app. State the minimum useful version, data model implications, and what should be postponed.

### Approved later, needs cloud/social work

Phase 4:

- Clubs and groups
- Global challenges
- Friend achievements
- Route segments and leaderboards
- Kudos on walks

These need Firestore design, security rules, indexes, abuse/privacy consideration, and possibly Firebase console work. Sequence them by user value and backend risk. Do not recommend building all at once.

### Pending Mahmoud's decision

- SOS two-channel build: user chooses SMS auto-send or WhatsApp pre-filled chat. Design confirmed in principle, build not yet approved. WhatsApp cannot auto-send.
- Monthly goal of 20 days: editable goal or fixed example?
- Weekly goal chart: Mahmoud planned to send a reference screenshot. You may propose the chart design, but label any assumption.
- OAuth consent-screen app name still needs changing to “Mashy” in Google Cloud Console when Mahmoud opens the laptop.

### Known gaps/deferred items to evaluate

- No push-notification sending yet; app receives only.
- Cloud Buddy profile is thin: name, city, goal, avatar; limited achievements/stats on discovery cards.
- No range filtering on incoming cloud Walk Now requests; all open requests shown, capped.
- No presence check/worker for Walk Now; fallback planned request is created up front.
- Cloud walk requests do not auto-expire.
- Blocking hides a person from discovery but does not automatically cancel shared cloud requests.
- Duplicate guards are mainly UI-side, not fully server-enforced.
- Backup restore intentionally unlinks the Firebase profile; user signs in again.
- Phone sign-in code exists but UI is removed; Firebase SMS auth needs a paid plan Mahmoud does not want to upgrade to now.
- Ads/AdMob later, only when there are users.
- Blind Walk was deferred. Do not include it in the near-term roadmap.

For each gap, say whether it is a reliability/safety issue, a product improvement, or safely deferrable.

## Roadmap format required

Produce a phased roadmap with small implementation batches Milo can complete and Claude can re-review. For each batch include:

- Goal and user value
- Screens/features included
- Dependencies and backend/console needs
- Risks and data-migration concerns
- Acceptance criteria
- Screenshots/device checks Mahmoud should perform
- What must not be changed in that batch

Separate clearly:

- **Fix now:** blockers and trust-breaking issues
- **Redesign next:** design system and highest-impact screens
- **Build after stabilisation:** Phase 3 and Phase 4 features
- **Needs Mahmoud's decision**
- **Do not build yet**

## Report output

Save the report as `CLAUDE_DESIGN_AND_ROADMAP.md` in the repository root. Write it in simple Arabic for Mahmoud, keeping technical names in English where useful.

Start with:

1. Your verdict on the current interface.
2. The new design direction in one page.
3. The proposed navigation/information architecture.
4. The design system summary.
5. Screen-by-screen redesign specification.
6. Feature roadmap and implementation batches.
7. Decisions Mahmoud must make before implementation.
8. Acceptance checklist for the redesigned app.

Do not commit or push anything in this pass.

## Prompt to paste into Claude Code

Read `CLAUDE_REVIEW_BRIEF.md` and `CLAUDE_DESIGN_AND_ROADMAP_BRIEF.md`, then inspect the entire Mashy project. Mahmoud considers the current interface unacceptable and wants a genuinely new design, not a cosmetic recolour. Do not change code in this pass. Audit the current UI screen by screen, propose a practical Compose/Material 3 design system and information architecture, specify the redesigned layout/states for every major screen in Arabic RTL and English, and produce a phased roadmap covering reliability fixes, redesign batches, Phase 3 food/calories, Phase 4 social/cloud features, pending decisions, and items not to build yet. Save the Arabic report as `CLAUDE_DESIGN_AND_ROADMAP.md` in the repository root. Do not commit or push anything.
