package com.mashy.walkers.ui.screens

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DirectionsWalk
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.LocalFireDepartment
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.mashy.walkers.AppContainer
import com.mashy.walkers.R
import com.mashy.walkers.data.Constants
import com.mashy.walkers.data.Dates
import com.mashy.walkers.ui.ErrorText
import com.mashy.walkers.ui.MashyCard
import com.mashy.walkers.ui.MashyCardGap
import com.mashy.walkers.ui.MashyCardPadding
import com.mashy.walkers.ui.MashyCardShape
import com.mashy.walkers.ui.MashyScreenSidePadding
import com.mashy.walkers.ui.MashySectionGap
import com.mashy.walkers.ui.SectionTitle
import com.mashy.walkers.ui.StepRing
import com.mashy.walkers.ui.SuccessText
import com.mashy.walkers.ui.formatDisplayDate
import com.mashy.walkers.ui.formatDisplayTime
import com.mashy.walkers.ui.formatDuration
import com.mashy.walkers.ui.formatKm
import com.mashy.walkers.ui.formatKcal
import com.mashy.walkers.ui.formatNum
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

@Composable
fun HomeScreen(
    onStartWalk: () -> Unit,
    onOpenBuddy: () -> Unit,
    onOpenSteps: () -> Unit,
    onOpenWater: () -> Unit,
    onOpenSleep: () -> Unit,
    // Defect 3 (Home side): the Quick setup card's "Connect Health
    // Connect" button deep-links to Profile's Health Connect section
    // through this callback, wired by the Navigation agent to
    // Profile with section=health_connect. Default keeps the existing
    // Nav.kt call site compiling.
    onOpenHealthConnectSection: () -> Unit = {},
    // B0.1 (review B0-2): true once MainActivity's activity-
    // recognition prompt is settled (granted, or resolved by
    // Allow/Later/denial) after onboarding. The one-time Health
    // Connect offer below waits for this, so the activity card
    // always comes first. Default false: an unwired call site
    // delays the offer rather than stacking it over the card.
    activityPromptSettled: Boolean = false
) {
    val repository = AppContainer.repository
    val features = AppContainer.features
    val scope = rememberCoroutineScope()
    val context = LocalContext.current

    // R15 H-5: re-collection key for the profile / today Flows —
    // bumped by the first-load Retry so a stalled Flow is collected
    // afresh instead of the spinner depending on a Flow that never
    // emits again. Only the Retry bumps it: bumping on every refresh
    // would reset both rows to null on each resume. Declared before
    // the collections below — a local must be declared before use.
    var flowEpoch by remember { mutableStateOf(0) }
    val profile by remember(flowEpoch) { repository.profileFlow() }.collectAsState(initial = null)
    // L-3: the observed date is state, not a value captured once at
    // composition — repository.todayFlow() observes Dates.today() as
    // called, so re-creating the flow when the date changes (resume
    // across midnight, or the ticker below) switches the row observed.
    var todayDate by remember { mutableStateOf(Dates.today()) }
    val today by remember(todayDate, flowEpoch) { repository.todayFlow() }.collectAsState(initial = null)
    val contacts by features.contactsFlow().collectAsState(initial = emptyList())
    val challenges by features.challengesFlow().collectAsState(initial = emptyList())
    // Water intake (Phase 1 health feature): the Flow keeps the card's
    // total live after adds/deletes on the Water screen — refresh()
    // is NOT involved, so no new state is added to it.
    val waterTodayMl by remember(todayDate) {
        repository.waterTodayFlow(todayDate)
    }.collectAsState(initial = 0)

    val arabic = profile?.language == "ar"
    val locale = if (arabic) Locale("ar", "EG") else Locale.US

    var streak by remember { mutableStateOf<com.mashy.walkers.data.Streak.Result?>(null) }
    var weekTotalSteps by remember { mutableStateOf(0) }
    // A-AREA (Samsung Health restyle): per-day points for the 7-day bar
    // chart, the latest finished walk for the exercise card, and
    // today's recorded walk time for the active-time metric — all from
    // sources this screen already observes (weekReport, walks).
    var weekDays by remember { mutableStateOf<List<com.mashy.walkers.data.MashyFeatures.DayPoint>>(emptyList()) }
    var latestWalk by remember { mutableStateOf<com.mashy.walkers.data.WalkEntity?>(null) }
    var activeTimeSecToday by remember { mutableStateOf(0L) }
    var walksThisWeek by remember { mutableStateOf(0) }
    var liveSession by remember { mutableStateOf<com.mashy.walkers.data.LiveWalkSessionEntity?>(null) }
    var buddyName by remember { mutableStateOf<String?>(null) }
    // Sleep (Phase 2 health feature): the last manual sleep entry in
    // the last 7 nights, for the Sleep card below.
    var lastSleep by remember { mutableStateOf<com.mashy.walkers.data.SleepEntryEntity?>(null) }
    var loadError by remember { mutableStateOf("") }
    // L-2: first-load stall flag — set when the profile / today row
    // still has not arrived after 10 s (see the timeout effect below).
    var firstLoadTimedOut by remember { mutableStateOf(false) }
    // D4: bumped synchronously on every refresh() attempt — the stall
    // guard below keys on it, so each attempt gets a fresh 10 s window
    // instead of the original one-shot LaunchedEffect(Unit).
    var loadAttempt by remember { mutableStateOf(0) }
    // D5: busy guard shared by both Retry buttons — set synchronously
    // in onClick so a double-tap can never launch two concurrent
    // refreshes; cleared when the refresh settles (invokeOnCompletion
    // in refresh()), with the 10 s stall guard as backstop if the
    // refresh hangs.
    var retryBusy by remember { mutableStateOf(false) }
    // R15 H-4: in-function re-entrancy guard for refresh() itself —
    // retryBusy only covers the two Retry buttons, but refresh() is
    // also called from ON_RESUME, the midnight ticker and the
    // contact/health callbacks, which can overlap. A second call while
    // one is in flight returns false without bumping loadAttempt or
    // re-arming the stall guard. Cleared ONLY when the refresh settles
    // (invokeOnCompletion) — the 10 s stall guard no longer releases
    // it (L-2, R16): clearing it while a slow-but-healthy refresh was
    // still in flight let a second refresh overlap, and the last
    // writer won on loadError.
    var refreshBusy by remember { mutableStateOf(false) }
    // A1-3: handle of the in-flight refresh Job — the second-stage
    // stall guard cancels a hung refresh through it (see the
    // LaunchedEffect(loadAttempt) below). The handle doubles as the
    // generation token: invokeOnCompletion releases the flags only
    // while it still points at that Job, so a stale completion can
    // never clear a newer attempt's guard.
    var refreshJob by remember { mutableStateOf<Job?>(null) }
    var nowMs by remember { mutableStateOf(System.currentTimeMillis()) }

    // M10: "Later" dismissal is persisted in SharedPreferences (the app's
    // existing persistence — TrackingService uses the same mechanism).
    val homePrefs = remember {
        context.getSharedPreferences("mashy_home", Context.MODE_PRIVATE)
    }
    // Quick-setup strip: expanded by default, collapsible, dismissible with Later.
    // R4-5: rememberSaveable (like setupDismissed's persisted flag) — a
    // rotation used to lose a manual expand and let the auto-collapse
    // fire again on a strip the user had already opened by hand.
    var setupExpanded by rememberSaveable { mutableStateOf(true) }
    var setupDismissed by remember {
        mutableStateOf(homePrefs.getBoolean("quick_setup_dismissed", false))
    }
    // L1: one-time new level ladder banner, once per install,
    // dismissible; the flag persists in the same "mashy_home" prefs.
    var ladderBannerDismissed by remember {
        mutableStateOf(homePrefs.getBoolean("l1_ladder_banner_dismissed", false))
    }
    var setupAutoCollapsed by rememberSaveable { mutableStateOf(false) }
    // N11: true once the user taps the expand chevron themselves —
    // the 3 s auto-collapse must not undo a manual expand.
    var setupManuallyExpanded by rememberSaveable { mutableStateOf(false) }

    // Defect 2: one-time Health Connect offer — shown once, right after
    // onboarding finishes (this screen is where onboarding lands) or on
    // the first Home visit after a sign-in with the profile already
    // done — but only after MainActivity's activity-recognition card
    // is settled (B0.1 / review B0-2: counting first, offer second).
    // Never blocking, never a forced choice: "Later" (or Back)
    // dismisses it, and the flag below means it is never shown again;
    // Home's Quick setup card stays the secondary path. Never shown
    // when already connected. SharedPreferences in the same "mashy_home"
    // prefs as quick_setup_dismissed — no DB version bump. The
    // visibility latch (hcOfferVisible) keeps the dialog up while its
    // own connect flow runs, even once healthConnected flips true on a
    // successful link, so the user sees the sync result + Done instead
    // of the dialog vanishing mid-flow.
    // B-L3 (round 2): the render gate below also checks
    // healthConnected, so a process-death restore after a successful
    // link never re-shows the offer. The latch alone cannot do that:
    // hcOfferVisible is rememberSaveable and restores true. The
    // in-flow case is kept by hcOfferLinkedThisSession — plain
    // remember, deliberately NOT saveable, so process death resets it
    // while a live link in this session keeps the dialog up for its
    // Done state. (A rotation after a successful link loses the flag
    // and the dialog closes; the link itself is safe — Home's Quick
    // setup card shows Connected.)
    var hcOfferDismissed by remember {
        mutableStateOf(homePrefs.getBoolean("hc_offer_shown", false))
    }
    var hcOfferVisible by rememberSaveable { mutableStateOf(false) }
    // B-L3: set by the dialog's onLinked the moment its link state
    // turns true — plain remember, not saveable, by design (see above).
    var hcOfferLinkedThisSession by remember { mutableStateOf(false) }
    // B0.1 (review B0-2): activityPromptSettled is a key, so the
    // offer appears in the same session the moment the activity
    // card is settled (Allow/Later/denial/Settings grant) — and
    // never before it. Counting comes first; this offer second.
    LaunchedEffect(
        profile?.onboardingDone,
        profile?.healthConnected,
        hcOfferDismissed,
        activityPromptSettled
    ) {
        if (profile?.onboardingDone == true && profile?.healthConnected != true &&
            !hcOfferDismissed && activityPromptSettled
        ) {
            hcOfferVisible = true
        }
    }

    // Dismissing the offer (Later, Back, or Done after a successful
    // link) persists the shown flag: it is never nagged again.
    fun dismissHcOffer() {
        hcOfferVisible = false
        hcOfferDismissed = true
        homePrefs.edit().putBoolean("hc_offer_shown", true).apply()
    }

    // R15 H-4: returns false when a refresh is already in flight —
    // the caller (a Retry button) must not set retryBusy then, or the
    // button would stick disabled with no launch to clear it.
    fun refresh(): Boolean {
        // R15 H-4: synchronous in-function guard — refresh() is called
        // from ON_RESUME, the midnight ticker, the contact/health
        // callbacks and both Retry buttons, and those triggers can
        // overlap. Without this, each overlapping call bumped
        // loadAttempt (re-arming the stall guard) and the last writer
        // won: a succeeding call could clear a loadError set by a
        // concurrently failing call. Checked before loadAttempt++ so a
        // dropped call re-arms nothing.
        if (refreshBusy) return false
        refreshBusy = true
        // D4: re-arm the stall guard — bump the key synchronously,
        // before the launch, so the 10 s window restarts on every
        // attempt (including a Retry after a successful refresh
        // cleared firstLoadTimedOut).
        loadAttempt++
        val job = scope.launch {
            try {
                // L-3 (R16): ensure today's row exists — todayFlow()
                // emits null (and loaded stays false) when no
                // DailyStepEntity exists for today. today() is NOT the
                // only row creator (A1-4): recordBackgroundSteps,
                // healthSync, addManualSteps, finishLiveWalk (via
                // addSteps) and backup restore (importBackupJson
                // upserts the backed-up day rows) all get-or-insert a
                // day row, and a post-midnight sensor step or a
                // walk finishing after midnight creates the new day's
                // row that way. But those creators are all
                // asynchronous / event-driven — none is guaranteed to
                // have run before Home first renders — so refresh()
                // still calls today() as the synchronous guarantee.
                // Without this, a successful refresh() never cleared
                // firstLoadTimedOut and Retry looped spinner → error
                // forever. today() is a cheap get-or-insert; the Flow
                // re-emits and loaded turns true.
                repository.today()
                streak = repository.computeStreak()
                val weekStart = Dates.weekStart(Dates.todayLocalDate())
                val report = features.weekReport(weekStart)
                weekTotalSteps = report.totalSteps
                // A-AREA: last 7 days ending today spans two
                // Saturday-start weeks when today is early in the week,
                // so the previous week's report is fetched with the same
                // existing call — no new data source. Future days of the
                // current week are dropped (they have no steps yet); the
                // chart shows the 7 real days ending today.
                val prevReport = features.weekReport(weekStart.minusWeeks(1))
                val todayStr = Dates.today()
                weekDays = (prevReport.days + report.days)
                    .filter { it.date <= todayStr }
                    .takeLast(7)
                // A-AREA: walksPage is newest-first, so today's walks are
                // always inside the 500-row page — a user cannot finish
                // 500 walks in one day. Only FINISHED rows count: a
                // RUNNING row exists while a live walk is in progress and
                // has no final duration yet.
                val recentWalks = repository.walksPage(500, 0)
                latestWalk = recentWalks.firstOrNull {
                    it.status == com.mashy.walkers.data.WalkStatus.FINISHED.name
                }
                activeTimeSecToday = recentWalks
                    .filter {
                        it.status == com.mashy.walkers.data.WalkStatus.FINISHED.name &&
                            it.date == todayStr
                    }
                    .sumOf { it.durationSec.toLong() }
                // R8-15: count from the DB, not from a 500-row page —
                // walksPage(500, 0) undercounted once the user had more
                // than 500 walks in total. Week start in millis, same
                // Saturday-start week as weekReport above.
                val weekStartMillis = weekStart.atStartOfDay(Dates.CAIRO)
                    .toInstant().toEpochMilli()
                walksThisWeek = repository.countWalksSince(weekStartMillis)
                liveSession = repository.getLiveSession()
                val buddyId = liveSession?.buddyId
                buddyName = if (buddyId != null) {
                    // R51/D6: a blank walker name is null here, so the
                    // "With …" line below falls back to "Walking buddy"
                    // instead of rendering "With " with a blank hole.
                    features.getWalker(buddyId)?.name?.takeIf { it.isNotBlank() }
                } else {
                    null
                }
                // Sleep (Phase 2 health feature): manual entries only,
                // so Home never probes or requests the Health Connect
                // sleep permission — the Sleep screen owns the Health
                // Connect merge, and the card opens it.
                val sleepFrom = Dates.format(Dates.todayLocalDate().minusDays(6))
                lastSleep = repository.sleepEntriesInRange(sleepFrom, Dates.today())
                    .maxByOrNull { it.bedtimeMs }
                loadError = ""
                // R15 H-5: only clear the first-load timeout once the
                // profile / today Flows have actually emitted — a
                // successful refresh() reads the DB directly and says
                // nothing about those Flows. Clearing it while they
                // still have not emitted showed the spinner again and
                // the error reappeared after 10 s, looping forever.
                // While the Flows are stalled the error + Retry stays
                // visible; once they emit, the loaded branch renders
                // and the flag is irrelevant.
                if (profile != null && today != null) firstLoadTimedOut = false
            } catch (e: CancellationException) {
                // R7-3: never swallow cancellation — a cancelled refresh
                // must propagate, not clear the data and show loadError.
                // D-NEW-3: the stall guard below is the one place that
                // reports a cancelled (hung) refresh — it sets loadError
                // after cancelling, so the loaded branch still shows
                // the failure + Retry. A plain scope cancellation (e.g.
                // leaving the screen) sets nothing.
                throw e
            } catch (e: Exception) {
                // Never show the raw exception text to the user.
                // L8: a load error also clears stale data instead of
                // leaving last week's streak / session on screen.
                streak = null
                weekTotalSteps = 0
                weekDays = emptyList()
                latestWalk = null
                activeTimeSecToday = 0L
                walksThisWeek = 0
                liveSession = null
                buddyName = null
                lastSleep = null
                loadError = "failed"
            }
            // D5: re-enable Retry once this attempt settles — success,
            // failure, or cancellation. If the refresh hangs, the stall
            // guard below is the backstop: at 30 s it cancels the hung
            // Job, and cancellation still settles through here.
            // R15 H-4: also release the in-function guard here.
        }
        // A1-3: keep the Job handle and release the guards only for
        // the current attempt (generation check) — a hung Job cancelled
        // by the stall guard completes late, and its invokeOnCompletion
        // must not clear a newer refresh's flags.
        refreshJob = job
        job.invokeOnCompletion {
            if (refreshJob == job) {
                retryBusy = false
                refreshBusy = false
            }
        }
        return true
    }

    // L-2: first-load stall guard — if the profile / today row still
    // has not arrived after 10 s, the spinner below gives way to the
    // error + Retry instead of spinning forever. A later successful
    // load clears the flag via refresh(); while loaded it is ignored.
    // D4: keyed on loadAttempt, bumped synchronously by every refresh()
    // call — the guard re-arms on each attempt, so a Retry after a
    // successful refresh cleared the flag gets a fresh 10 s window
    // instead of stranding the user on a spinner with no timeout.
    LaunchedEffect(loadAttempt) {
        delay(10_000L)
        if (profile == null || today == null) firstLoadTimedOut = true
        // D5: backstop — a hung refresh must never leave Retry disabled
        // forever; the same 10 s window re-enables the button.
        // L-2 (R16): the window deliberately does NOT release
        // refreshBusy — a slow-but-healthy refresh still in flight
        // after 10 s must not overlap with a second refresh (the last
        // writer would win on loadError). refreshBusy is released only
        // by invokeOnCompletion when the refresh settles. D-NEW-2: a
        // Retry in that window used to be silently dropped by
        // refresh()'s guard (it returns false) while the button
        // looked enabled — the button is now disabled while
        // refreshBusy is true, so the tap cannot happen at all
        // instead of doing nothing. refresh()'s guard stays as a
        // same-frame belt-and-braces for a tap racing an
        // ON_RESUME/ticker refresh.
        retryBusy = false
        // A1-3: second-stage backstop — 20 s later (30 s after the
        // attempt started) a refresh still in flight is hung, not
        // slow: a healthy refresh is a few DB reads and settles in
        // well under a second. Cancel the hung Job — cancellation
        // propagates as CancellationException, so its
        // invokeOnCompletion still releases both flags and a Retry
        // then works. Never merely clear refreshBusy here: a hung Job
        // left running could still write loadError / data after a
        // newer refresh (last writer wins). A new attempt bumps
        // loadAttempt and restarts this effect, so the 30 s window
        // always belongs to the current attempt.
        delay(20_000L)
        val job = refreshJob
        if (refreshBusy && job?.isActive == true) {
            job.cancel()
            // D-NEW-3: the cancel above means this refresh hung and
            // will never report — refresh() rethrows the resulting
            // CancellationException, so loadError is never set there.
            // Without this, the loaded branch (which only renders
            // Retry `if (loadError.isNotBlank())`) showed stale data
            // with no indication the refresh failed and no in-screen
            // retry. join() first: a job that raced to a successful
            // finish has isCancelled == false and already cleared
            // loadError, so only a job that really died by
            // cancellation is reported as failed. Stale data is kept
            // (R7-3: a cancelled refresh must not clear it); the
            // error + Retry below it is the recovery path. A Retry
            // then works: the cancel settled the job, so
            // invokeOnCompletion already released refreshBusy.
            // D-NEW-3 (R20): join() throws CancellationException for
            // the cancelled job, so without this catch the
            // isCancelled check below never ran and loadError was
            // never set — the loaded branch showed stale data with
            // no error and no Retry. Swallow only the cancellation
            // (a job that raced to a successful finish returns
            // normally); the isCancelled check still runs either
            // way, so a successful finish is not misreported.
            try {
                job.join()
            } catch (_: CancellationException) {
            }
            if (job.isCancelled) loadError = "failed"
        }
    }

    // Refresh on return: a walk finished on the Live screen must clear
    // the resume banner ("Walk in progress" for a finished walk) and a
    // walk started elsewhere must appear — Home never shows stale data.
    // A1-3: ON_RESUME also fires on first launch, so there is no
    // separate LaunchedEffect(Unit) { refresh() } — the two used to
    // fire together on initial resume and refresh twice.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        // L-3: re-derive today on resume — a screen left open across
        // midnight must switch to the new day's row, not yesterday's.
        val resumedDate = Dates.today()
        if (resumedDate != todayDate) todayDate = resumedDate
        refresh()
    }

    // L-3: midnight rollover while Home stays in the foreground (no
    // resume fires): re-check the date once a minute.
    LaunchedEffect(Unit) {
        while (true) {
            delay(60_000L)
            val nowDate = Dates.today()
            if (nowDate != todayDate) {
                todayDate = nowDate
                refresh()
            }
        }
    }

    // M15: the resume banner shows a live elapsed time — tick while a
    // walk is running, and stop when there is none.
    // R4-1: the tick also reloads the live session every 5 s — the old
    // tick only moved nowMs, so a service auto-pause after 60 s idle or
    // a notification Pause/Resume while Home sat in the foreground left
    // the banner showing stale paused/steps/km until the next resume.
    // One small DB read every 5 s; a failed reload keeps the last known
    // session and must never kill the tick.
    LaunchedEffect(liveSession != null) {
        var ticks = 0
        while (liveSession != null) {
            delay(1_000L)
            nowMs = System.currentTimeMillis()
            if (++ticks % 5 == 0) {
                try {
                    liveSession = repository.getLiveSession()
                    val buddyId = liveSession?.buddyId
                    buddyName = if (buddyId != null) {
                        // R51/D6: blank walker name → null → "Walking buddy"
                        // fallback (same as the refresh() assignment above).
                        features.getWalker(buddyId)?.name?.takeIf { it.isNotBlank() }
                    } else {
                        null
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                }
            }
        }
    }

    // M10: auto-collapse the quick-setup strip once setup is complete
    // (a trusted contact added AND Health Connect connected). The collapse
    // waits ~3 s so the add-contact success feedback is actually seen
    // first — collapsing in the same frame swallowed it.
    LaunchedEffect(contacts.size, profile?.healthConnected) {
        if (!setupAutoCollapsed && contacts.isNotEmpty() &&
            profile?.healthConnected == true
        ) {
            delay(3_000L)
            // N11: only auto-collapse if the user has not manually
            // expanded the strip during the wait.
            if (!setupManuallyExpanded) setupExpanded = false
            setupAutoCollapsed = true
        }
    }

    val steps = today?.steps ?: 0
    val goal = today?.goal ?: profile?.goal ?: Constants.DEFAULT_GOAL
    val km = Constants.kmForSteps(steps)
    val kcal = Constants.kcalForSteps(steps, profile?.weightKg ?: Constants.DEFAULT_WEIGHT_KG)
    val progress = if (goal > 0) steps.toFloat() / goal else 0f

    // A-AREA: elapsed seconds of the in-progress walk, net of pauses —
    // the N3a open-pause subtraction the resume banner used, lifted
    // here so the active-time metric counts a running walk too, not
    // only finished ones. The banner below reuses this value, so the
    // two can never disagree.
    val liveElapsedSec = liveSession?.let { session ->
        val openPausedMs = if (session.paused && session.pausedSinceMs > 0L) {
            (nowMs - session.pausedSinceMs).coerceIn(
                0L, (nowMs - session.startedAt).coerceAtLeast(0L)
            )
        } else 0L
        ((nowMs - session.startedAt - session.totalPausedMs - openPausedMs) / 1000).coerceAtLeast(0)
    } ?: 0L
    // A-AREA: whole recorded walk minutes today, for the metric card —
    // finished walks plus the walk in progress, if any.
    val activeMinToday = ((activeTimeSecToday + liveElapsedSec) / 60).toInt()

    // M12: the greeting hour comes from the same Cairo clock as
    // Dates.todayLocalDate(), not the device timezone.
    val hour = LocalDateTime.now(Dates.CAIRO).hour
    val greetingRes = when (hour) {
        in 5..11 -> R.string.greeting_morning
        in 12..17 -> R.string.greeting_afternoon
        else -> R.string.greeting_evening
    }
    // L-3: the date line follows the observed date state, not a
    // composition-time Dates.todayLocalDate() that goes stale.
    val dateText = Dates.parse(todayDate)
        .format(DateTimeFormatter.ofPattern("EEEE, d MMMM yyyy", locale))

    val weeklyChallenge = challenges.firstOrNull { it.type == "WEEKLY" }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = MashyScreenSidePadding, vertical = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        // M11: until the profile and today's row load, show a spinner —
        // never "0 steps" and an empty greeting meanwhile.
        val loaded = profile != null && today != null
        if (!loaded) {
            // L-2: a first-load failure used to be unreachable — the
            // error + Retry lived only inside the loaded branch below,
            // so a failed first load spun forever. Show it here instead.
            if (loadError.isNotBlank() || firstLoadTimedOut) {
                Spacer(modifier = Modifier.height(48.dp))
                ErrorText(stringResource(R.string.common_error))
                Spacer(modifier = Modifier.height(12.dp))
                TextButton(
                    // D-NEW-2: also disabled while a refresh is in
                    // flight — retryBusy clears at 10 s but refreshBusy
                    // stays until the refresh settles (30 s cancel),
                    // and a tap in that window used to hit refresh()'s
                    // guard and silently do nothing while the error +
                    // Retry UI implied retrying works. Visibly disabled
                    // is the honest feedback; refresh()'s guard below
                    // stays as a same-frame belt-and-braces.
                    enabled = !retryBusy && !refreshBusy,
                    onClick = {
                        // D5: synchronous busy guard — a double-tap
                        // before recomposition must not launch two
                        // concurrent refreshes (same pattern as the
                        // contact/health busy guards below).
                        if (retryBusy) return@TextButton
                        // R15 H-4: refresh() itself guards re-entrancy
                        // (an ON_RESUME / ticker refresh may already be
                        // in flight); only claim retryBusy when it
                        // actually starts, or the button sticks disabled
                        // with no launch to clear it.
                        if (!refresh()) return@TextButton
                        retryBusy = true
                        // R15 H-5: re-establish the profile / today
                        // Flows' collection — a stalled Flow is why
                        // Retry used to loop (spinner, then the error
                        // again after 10 s). The timeout flag is NOT
                        // cleared here any more: refresh() clears it
                        // only once the Flows have actually emitted.
                        flowEpoch++
                    }
                ) {
                    Text(
                        stringResource(R.string.retry),
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            } else {
                Spacer(modifier = Modifier.height(48.dp))
                CircularProgressIndicator()
                Spacer(modifier = Modifier.height(16.dp))
                Text(
                    stringResource(R.string.loading),
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
            }
        } else {
        // Greeting + date + city
        // R51/D6: a blank profile name (fresh install / restored
        // blank-name backup) renders the bare greeting — never
        // "Good morning, " with a dangling comma and a blank hole.
        // Defect 8: the greeting is the screen's hero line (Google Fit's
        // big centred hero) — headlineMedium, one line (D12).
        Text(
            text = profile?.name?.takeIf { it.isNotBlank() }?.let { "${stringResource(greetingRes)}, $it" }
                ?: stringResource(greetingRes),
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth()
        )
        Text(
            text = dateText,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth()
        )
        // R51/D6: a blank city renders no line at all — an empty Text
        // would leave a blank gap under the date.
        if (!profile?.city.isNullOrBlank()) {
            Text(
                text = profile?.city ?: "",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth()
            )
        }

        Spacer(modifier = Modifier.height(MashySectionGap))

        if (!ladderBannerDismissed) {
            MashyCard(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = stringResource(R.string.lvl_new_ladder_banner),
                    style = MaterialTheme.typography.bodyMedium
                )
                TextButton(
                    onClick = {
                        ladderBannerDismissed = true
                        homePrefs.edit()
                            .putBoolean("l1_ladder_banner_dismissed", true)
                            .apply()
                    },
                    modifier = Modifier.align(Alignment.End)
                ) {
                    Text(
                        stringResource(R.string.lvl_new_ladder_dismiss),
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            Spacer(modifier = Modifier.height(MashyCardGap))
        }

        // A-AREA: Samsung Health-style hero card — the step ring stays
        // the hero, larger, with the last-7-days bar chart under it in
        // the same card. Same ring, same data, only the presentation
        // changes. Defect 8: the shared MashyCard (24dp corners, soft
        // elevation, 20dp padding) replaces the default M3 card.
        MashyCard(modifier = Modifier.fillMaxWidth()) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                StepRing(
                    progress = progress,
                    centreTop = formatNum(steps, arabic),
                    // A1-5: plural — the goal count selects one/other (EN) or
                    // one/two/few/many/other (AR); the formatted number is the
                    // display arg, the raw goal is the quantity.
                    centreBottom = pluralStringResource(R.plurals.home_steps_of_goal, goal, formatNum(goal, arabic)),
                    size = 240.dp
                )
                Spacer(modifier = Modifier.height(MashySectionGap))
                WeekBarChart(
                    days = weekDays,
                    goal = goal,
                    arabic = arabic,
                    locale = locale
                )
            }
        }

        Spacer(modifier = Modifier.height(MashyCardGap))

        // A-AREA: metric cards row (Samsung Health's Active time /
        // kcal / km row, plus Steps). Steps, calories and distance come
        // from today's row — the same values the old km + kcal row
        // showed, now as cards; active time is today's recorded walk
        // time. The old row's flame icon is dropped in the restyle.
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            MetricCard(
                value = formatNum(steps, arabic),
                label = stringResource(R.string.home_steps),
                modifier = Modifier.weight(1f)
            )
            MetricCard(
                value = pluralStringResource(
                    R.plurals.home_active_min,
                    activeMinToday,
                    formatNum(activeMinToday, arabic)
                ),
                label = stringResource(R.string.home_active_time),
                modifier = Modifier.weight(1f)
            )
            MetricCard(
                value = formatKcal(kcal, arabic),
                label = stringResource(R.string.home_calories),
                modifier = Modifier.weight(1f)
            )
            MetricCard(
                value = formatKm(km, arabic) + " " + stringResource(R.string.common_km),
                label = stringResource(R.string.home_distance),
                modifier = Modifier.weight(1f)
            )
        }

        Spacer(modifier = Modifier.height(MashyCardGap))

        // Steps detail entry (user tap only): the Samsung Health-style
        // Steps screen. The ring above stays as-is; this button is the
        // only new element on Home.
        TextButton(onClick = onOpenSteps, modifier = Modifier.fillMaxWidth()) {
            Text(
                text = stringResource(R.string.steps_open_details),
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
        }

        Spacer(modifier = Modifier.height(MashyCardGap))

        // A-AREA: exercise card (Samsung Health's Exercise card) — the
        // latest finished walk, or an honest empty state; Start opens
        // the same walk flow as the Start walk button below.
        ExerciseCard(
            latestWalk = latestWalk,
            arabic = arabic,
            onStartWalk = onStartWalk
        )

        Spacer(modifier = Modifier.height(MashyCardGap))

        // Water intake card (Phase 1 health feature): today's total vs
        // the daily goal, from the live Flow — 0 ml shows as 0, never
        // a fake value. Tapping opens the Water screen.
        MashyCard(
            onClick = onOpenWater,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                text = stringResource(
                    R.string.wtr_today_fmt,
                    formatNum(waterTodayMl, arabic),
                    formatNum(profile?.waterGoalMl ?: 2000, arabic)
                ),
                // Defect 8: the total is the card's hero number (Google
                // Fit's big-value style), not a body title.
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(modifier = Modifier.height(12.dp))
            LinearProgressIndicator(
                progress = {
                    val goal = profile?.waterGoalMl ?: 2000
                    if (goal > 0) (waterTodayMl.toFloat() / goal).coerceIn(0f, 1f) else 0f
                },
                modifier = Modifier.fillMaxWidth()
            )
        }

        Spacer(modifier = Modifier.height(MashyCardGap))

        // Sleep card (Phase 2 health feature): last night's sleep from
        // manual entries — no entry shows an honest "no sleep
        // recorded", never a fake value. Tapping opens the Sleep
        // screen, where Health Connect sessions are merged in.
        MashyCard(
            onClick = onOpenSleep,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                text = stringResource(R.string.slp_card_title),
                style = MaterialTheme.typography.labelLarge,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(modifier = Modifier.height(4.dp))
            val sleep = lastSleep
            if (sleep == null) {
                Text(
                    text = stringResource(R.string.slp_no_sleep_short),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
            } else {
                val sleepMin = ((sleep.wakeMs - sleep.bedtimeMs) / 60_000L)
                    .toInt().coerceAtLeast(0)
                Text(
                    text = formatHomeSleepDuration(sleepMin, arabic),
                    // Defect 8: the duration is the card's hero number
                    // (Google Fit's big-value style), not a body title.
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = formatDisplayDate(sleep.nightDate, arabic),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        Spacer(modifier = Modifier.height(MashyCardGap))

        // Streak chip + explanation line — hidden until the streak loads,
        // so it never flashes a "0-day streak". Defect 8: it now lives
        // in a card like Google Fit's "Your daily goals" card, instead
        // of bare text floating between cards.
        streak?.let { current ->
            MashyCard(modifier = Modifier.fillMaxWidth()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        Icons.Filled.LocalFireDepartment,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.tertiary
                    )
                    Text(
                        // R15 H-1: plurals — the streak count selects the
                        // day form; the formatted number is the display
                        // arg, the raw streak is the quantity.
                        text = pluralStringResource(
                            R.plurals.home_day_streak,
                            current.currentStreak,
                            formatNum(current.currentStreak, arabic)
                        ),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = stringResource(R.string.home_streak_explained),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (current.freezesLeft > 0) {
                    Text(
                        // R15 H-2: plurals — the freezes-left count
                        // (0–3) selects the freeze form.
                        text = pluralStringResource(
                            R.plurals.home_freezes_left,
                            current.freezesLeft,
                            formatNum(current.freezesLeft, arabic)
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                // L6: say what a freeze actually does, not just how many are left.
                // Hidden with 0 freezes left — explaining a freeze the user
                // does not have is noise.
                if (current.freezesLeft > 0) {
                    Text(
                        text = stringResource(R.string.home_freezes_explained),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            Spacer(modifier = Modifier.height(MashyCardGap))
        }

        Spacer(modifier = Modifier.height(MashySectionGap))

        // Resume banner (only when a live session exists). Elapsed time
        // excludes paused time (session.totalPausedMs, persisted by the
        // Repository half) — never wall-clock — and the distance is
        // labelled GPS vs estimated, honestly.
        liveSession?.let { session ->
            // A-AREA: the elapsed time comes from liveElapsedSec above
            // (net of pauses, N3a) — the banner and the active-time
            // metric share it.
            // Defect 8: same 24dp corners / 20dp padding as every other
            // card — the banner keeps its primaryContainer colour.
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = MashyCardShape,
                elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
            ) {
                Column(modifier = Modifier.padding(MashyCardPadding)) {
                    Text(
                        text = stringResource(
                            if (session.paused) R.string.home_walk_paused
                            else R.string.home_walk_active
                        ),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        // A1-5: plural — session.steps is the quantity
                        // selecting the steps form; the other args are
                        // display-only.
                        text = pluralStringResource(
                            R.plurals.home_walk_detail_fmt,
                            session.steps,
                            formatDuration(liveElapsedSec, arabic),
                            formatKm(
                                if (session.gpsKm > 0) session.gpsKm
                                else Constants.kmForSteps(session.steps),
                                arabic
                            ),
                            formatNum(session.steps, arabic)
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = if (session.gpsKm > 0) stringResource(R.string.live_gps_distance)
                        else stringResource(R.string.live_estimated_distance),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = if (session.kind == com.mashy.walkers.data.WalkKind.BUDDY.name) {
                            // N4: never show a raw walker id — fall back
                            // to the generic localised "Walking buddy".
                            stringResource(
                                R.string.home_walk_buddy_fmt,
                                buddyName ?: stringResource(R.string.chat_walker_fallback)
                            )
                        } else {
                            stringResource(R.string.home_walk_solo)
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    // Defect 8: Samsung Health's big Start entry point —
                    // a full-height primary button, not a default one.
                    Button(
                        onClick = onStartWalk,
                        modifier = Modifier.fillMaxWidth().height(56.dp)
                    ) {
                        Text(
                            stringResource(R.string.home_resume_walk),
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.height(12.dp))
        }

        // Start walk — hidden while a walk is running (the Resume banner
        // above is the way back in, so the two buttons never compete).
        if (liveSession == null) {
            Button(
                onClick = onStartWalk,
                modifier = Modifier.fillMaxWidth().height(56.dp)
            ) {
                Icon(Icons.Filled.DirectionsWalk, contentDescription = null)
                Text(
                    stringResource(R.string.home_start_walk),
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        TextButton(onClick = onOpenBuddy, modifier = Modifier.fillMaxWidth()) {
            Text(
                stringResource(R.string.home_find_buddy),
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
        }

        Spacer(modifier = Modifier.height(16.dp))

        // Quick setup strip — BELOW the ring, collapsible, with Later dismiss.
        if (!setupDismissed && profile != null) {
            MashyCard(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        SectionTitle(
                            text = stringResource(R.string.home_quick_setup),
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(onClick = {
                            // N11: expanding by hand opts out of the
                            // pending auto-collapse (see the effect above).
                            if (!setupExpanded) setupManuallyExpanded = true
                            setupExpanded = !setupExpanded
                        }) {
                            Icon(
                                if (setupExpanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                                contentDescription = null
                            )
                        }
                    }
                    if (setupExpanded) {
                        QuickSetupContent(
                            arabic = arabic,
                            contactsCount = contacts.size,
                            healthConnected = profile?.healthConnected == true,
                            healthLastSync = profile?.healthLastSync ?: 0L,
                            onAddContact = { name, phone ->
                                val result = features.addContact(name, phone)
                                if (result.isSuccess) refresh()
                                result
                            },
                            // D17: Home no longer links Health Connect
                            // itself (its old flow switched the step
                            // source via setStepSource, now deleted).
                            // Defect 3: the Connect button below
                            // deep-links to Profile's Health Connect
                            // section through onOpenHealthConnectSection
                            // (wired by the Navigation agent) — linking
                            // lives in one place only, and no source is
                            // ever switched.
                            onOpenHealthConnectSection = onOpenHealthConnectSection,
                            onLater = {
                                setupDismissed = true
                                homePrefs.edit()
                                    .putBoolean("quick_setup_dismissed", true)
                                    .apply()
                            }
                        )
                    }
            }
            Spacer(modifier = Modifier.height(MashySectionGap))
        } else if (setupDismissed && profile != null) {
            // "Later" used to be permanent with no way back — this small
            // re-entry re-opens the quick setup strip.
            TextButton(
                onClick = {
                    setupDismissed = false
                    homePrefs.edit()
                        .putBoolean("quick_setup_dismissed", false)
                        .apply()
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    stringResource(R.string.home_quick_setup),
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(modifier = Modifier.height(MashySectionGap))
        }

        // Weekly challenge progress
        weeklyChallenge?.let { ch ->
            MashyCard(modifier = Modifier.fillMaxWidth()) {
                SectionTitle(text = stringResource(R.string.home_weekly_challenge))
                Spacer(modifier = Modifier.height(12.dp))
                    LinearProgressIndicator(
                        progress = { if (ch.targetSteps > 0) (weekTotalSteps.toFloat() / ch.targetSteps).coerceIn(0f, 1f) else 0f },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        // R15 H-3: plurals — the walked-steps count
                        // governs (the goal is the second arg); the
                        // formatted numbers are display args, the raw
                        // week total is the quantity.
                        text = pluralStringResource(
                            R.plurals.home_weekly_progress,
                            weekTotalSteps,
                            formatNum(weekTotalSteps, arabic),
                            formatNum(ch.targetSteps, arabic)
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                    // L6: a completed challenge says so instead of
                    // sitting at 100% with no acknowledgement.
                    if (ch.targetSteps > 0 && weekTotalSteps >= ch.targetSteps) {
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = stringResource(R.string.home_challenge_done),
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
            }
            Spacer(modifier = Modifier.height(MashySectionGap))
        }

        // Walks this week
        MashyCard(modifier = Modifier.fillMaxWidth()) {
            SectionTitle(text = stringResource(R.string.home_walks_this_week))
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = if (walksThisWeek > 0) formatNum(walksThisWeek, arabic)
                else stringResource(R.string.home_no_walks_week),
                // Defect 8: the count is the card's hero number (Google
                // Fit's big-value style).
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold,
            )
        }

        if (loadError.isNotBlank()) {
            Spacer(modifier = Modifier.height(12.dp))
            ErrorText(stringResource(R.string.common_error))
            TextButton(
                // D-NEW-2: also disabled while a refresh is in flight
                // — see the first-load Retry above. D-NEW-3: this is
                // the Retry a stall-cancelled refresh now reveals via
                // loadError, and it must be usable when shown: after
                // the 30 s cancel refreshBusy is already released, so
                // it is enabled here.
                enabled = !retryBusy && !refreshBusy,
                onClick = {
                    // D5: synchronous busy guard — see the first-load
                    // Retry above; both buttons share retryBusy.
                    // R15 H-4: only claim retryBusy when refresh()
                    // actually starts (see the first-load Retry).
                    if (retryBusy) return@TextButton
                    if (!refresh()) return@TextButton
                    retryBusy = true
                }
            ) {
                Text(
                    stringResource(R.string.retry),
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        // Defect 2: the one-time Health Connect offer (see the gating
        // effect above). A Dialog renders in its own window, so it can
        // live at the end of this scrollable Column. B-L3: gated on
        // healthConnected as well as the latch — after a process-death
        // restore with a link already stored, the dialog must not
        // re-appear; the hcOfferLinkedThisSession arm keeps it up only
        // for a link completed in this live session, so the user still
        // sees the result + Done.
        if (hcOfferVisible && (profile?.healthConnected != true || hcOfferLinkedThisSession)) {
            HealthConnectOfferDialog(
                arabic = arabic,
                onDismiss = { dismissHcOffer() },
                onLinked = { hcOfferLinkedThisSession = true }
            )
        }

        Spacer(modifier = Modifier.height(16.dp))
        }
    }
}

@Composable
private fun QuickSetupContent(
    arabic: Boolean,
    contactsCount: Int,
    healthConnected: Boolean,
    healthLastSync: Long,
    onAddContact: suspend (String, String) -> Result<Long>,
    // D17: Home does not link Health Connect itself — tapping Connect
    // deep-links to Profile's Health Connect section through this
    // callback (defect 3; wired by the Navigation agent). Linking
    // lives in one place only, and no source is ever switched.
    onOpenHealthConnectSection: () -> Unit,
    onLater: () -> Unit
) {
    val scope = rememberCoroutineScope()
    var contactName by remember { mutableStateOf("") }
    var contactPhone by remember { mutableStateOf("") }
    var contactError by remember { mutableStateOf("") }
    var contactSuccess by remember { mutableStateOf("") }
    // R9-8: busy guard for the add-contact button (see below).
    var contactBusy by remember { mutableStateOf(false) }

    // Trusted-contact add form
    Text(
        text = stringResource(R.string.setup_trusted_contact),
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.Bold,
        maxLines = 1,
        softWrap = false,
        overflow = TextOverflow.Ellipsis
    )
    Text(
        text = stringResource(R.string.setup_trusted_contact_desc),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
    if (contactsCount > 0) {
        Text(
            text = stringResource(
                R.string.setup_contacts_added_fmt,
                formatNum(contactsCount, arabic)
            ),
            style = MaterialTheme.typography.bodySmall,
        )
    }
    Spacer(modifier = Modifier.height(8.dp))
    OutlinedTextField(
        value = contactName,
        onValueChange = { contactName = it },
        label = {
            Text(
                stringResource(R.string.setup_contact_name),
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
        },
        modifier = Modifier.fillMaxWidth(),
        singleLine = true
    )
    OutlinedTextField(
        value = contactPhone,
        onValueChange = { contactPhone = it },
        label = {
            Text(
                stringResource(R.string.setup_contact_phone),
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
        },
        modifier = Modifier.fillMaxWidth(),
        singleLine = true
    )
    Spacer(modifier = Modifier.height(8.dp))
    OutlinedButton(
        // R9-8: busy guard — disabled while an add is in flight, with a
        // synchronous guard in onClick so a double-tap can never launch
        // two concurrent adds (duplicate contacts).
        enabled = !contactBusy,
        onClick = {
            if (contactBusy) return@OutlinedButton
            contactBusy = true
            scope.launch {
                try {
                    contactError = ""
                    contactSuccess = ""
                    // R7-6: contactDao.insert can throw on a DB error even
                    // though addContact returns Result for validation
                    // failures — without this catch the coroutine died
                    // silently with no error shown.
                    val result = try {
                        onAddContact(contactName, contactPhone)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        contactError = "invalid"
                        return@launch
                    }
                    if (result.isSuccess) {
                        contactName = ""
                        contactPhone = ""
                        contactSuccess = "added"
                    } else {
                        contactError = "invalid"
                    }
                } finally {
                    contactBusy = false
                }
            }
        },
        modifier = Modifier.fillMaxWidth()
    ) {
        Text(
            stringResource(R.string.setup_add_contact),
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis
        )
    }
    if (contactError == "invalid") {
        ErrorText(stringResource(R.string.setup_contact_error))
    }
    if (contactSuccess == "added") {
        SuccessText(stringResource(R.string.setup_contact_added))
    }

    Spacer(modifier = Modifier.height(16.dp))

    // Health Connect connect card
    Text(
        text = stringResource(R.string.setup_health),
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.Bold,
        maxLines = 1,
        softWrap = false,
        overflow = TextOverflow.Ellipsis
    )
    Text(
        text = stringResource(R.string.setup_health_desc),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
    Text(
        text = if (healthConnected) stringResource(R.string.setup_health_connected)
        else stringResource(R.string.setup_health_not_connected),
        style = MaterialTheme.typography.bodyMedium,
    )
    if (healthConnected && healthLastSync == 0L) {
        Text(
            text = stringResource(R.string.setup_health_never_synced),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    } else if (healthConnected && healthLastSync > 0L) {
        // L3: show when the last sync actually happened.
        Text(
            text = stringResource(
                R.string.setup_health_last_sync_fmt,
                formatDisplayDate(Dates.dateOf(healthLastSync), arabic) + " " +
                    formatDisplayTime(Dates.timeOfDay(healthLastSync), arabic)
            ),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis
        )
    }
    Spacer(modifier = Modifier.height(8.dp))
    if (!healthConnected) {
        // D17: linking lives in Profile only — this button deep-links
        // to Profile's Health Connect section (defect 3); it never
        // switches a source and never links from here.
        OutlinedButton(
            onClick = onOpenHealthConnectSection,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                stringResource(R.string.setup_health_connect),
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
        }
    }

    Spacer(modifier = Modifier.height(12.dp))
    TextButton(onClick = onLater, modifier = Modifier.fillMaxWidth()) {
        Text(
            stringResource(R.string.later),
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/**
 * A-AREA: small 7-day bar chart under the step ring (Samsung Health
 * style). Bars scale to the largest of the current daily goal and the
 * week's biggest day, so the goal line always sits inside the chart.
 * A day that met the current daily goal is solid green, a day with
 * steps below goal is translucent green, a zero-step day is a minimal
 * track-coloured bar — never a fake value. Today has a bold label.
 * RTL-aware: the Row follows layout direction, so the week reads
 * right-to-left in Arabic. Renders nothing when the list is empty
 * (a failed load clears it — see refresh()).
 */
@Composable
private fun WeekBarChart(
    days: List<com.mashy.walkers.data.MashyFeatures.DayPoint>,
    goal: Int,
    arabic: Boolean,
    locale: Locale
) {
    if (days.isEmpty()) return
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = stringResource(R.string.home_week_chart),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(modifier = Modifier.height(12.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.Bottom
        ) {
            val maxSteps = maxOf(goal, days.maxOfOrNull { it.steps } ?: 0, 1)
            val todayStr = Dates.today()
            days.forEach { day ->
                val fraction = day.steps.toFloat() / maxSteps
                val isToday = day.date == todayStr
                // Goal-met is judged against the CURRENT daily goal
                // (the `goal` param, same definition as StepsScreen),
                // not the goal stored on each past day's row.
                val metGoal = goal > 0 && day.steps >= goal
                Column(
                    modifier = Modifier.weight(1f),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            // Defect 8: taller bars with true pill ends,
                            // like Samsung Health's weekly chart in the
                            // user's screenshots. D-L1 (round 2): the old
                            // fixed 8.dp radius was not a pill. A bar slot
                            // is (screen − 40dp screen padding − 40dp card
                            // padding − 24dp gaps) / 7 ≈ 37–44dp wide on
                            // phones, so a fixed ~22dp radius would
                            // overshoot half-width on narrow screens;
                            // 50% corners are 50% of the shape's smaller
                            // dimension, not of its width as such — so at
                            // any size the radius is half the bar's
                            // smaller side, a true pill (stadium).
                            .height((fraction * 72).dp.coerceAtLeast(6.dp))
                            .background(
                                color = if (metGoal) MaterialTheme.colorScheme.primary
                                else if (day.steps > 0) MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
                                else MaterialTheme.colorScheme.surfaceVariant,
                                shape = RoundedCornerShape(50)
                            )
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = Dates.parse(day.date).dayOfWeek
                            .getDisplayName(TextStyle.NARROW, locale),
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = if (isToday) FontWeight.Bold else FontWeight.Normal,
                        color = if (isToday) MaterialTheme.colorScheme.onSurface
                        else MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center
                    )
                }
            }
        }
    }
}

/**
 * A-AREA: one card of the metric-cards row — a value over a label,
 * both shrunk to one line with an ellipsis as a last resort (standing
 * text rule: a label that does not fit must shrink, never wrap).
 * Defect 8: Google Fit's metric-row scale — a larger bold value over
 * the small grey label, the shared 24dp corners and 2dp elevation.
 * D-L2 (round 2): this deliberately does NOT use MashyCard — four
 * cards share one row, so each slot is only
 * (screen − 40dp screen padding − 24dp gaps) / 4 ≈ 74–87dp wide, and
 * MashyCard's 20dp padding would leave ~34–47dp for a grouped value
 * like "12,345" at titleMedium bold, truncating the home step count.
 * The compact 16dp / 8dp padding stays for that reason; the shape IS
 * the shared MashyCardShape (24dp) and the elevation is the shared
 * 2dp, so the card matches the system everywhere the row allows.
 */
@Composable
private fun MetricCard(
    value: String,
    label: String,
    modifier: Modifier = Modifier
) {
    Card(
        modifier = modifier,
        shape = MashyCardShape,
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
    ) {
        Column(
            modifier = Modifier.padding(vertical = 16.dp, horizontal = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = value,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = label,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/**
 * A-AREA: Samsung Health-style Exercise card — the latest finished
 * walk (date, duration, steps, GPS distance when the walk recorded
 * one) with a Start entry point into the same walk flow as the Start
 * walk button. No walks yet shows an honest empty state, never a
 * placeholder walk. Distance is shown only when the walk has a real
 * GPS distance — a no-GPS walk shows duration + steps, not an
 * estimate presented as measured.
 */
@Composable
private fun ExerciseCard(
    latestWalk: com.mashy.walkers.data.WalkEntity?,
    arabic: Boolean,
    onStartWalk: () -> Unit
) {
    // Defect 8: the shared MashyCard + SectionTitle, like every other
    // section on Home.
    MashyCard(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                SectionTitle(
                    text = stringResource(R.string.home_exercise),
                    modifier = Modifier.weight(1f)
                )
                Button(onClick = onStartWalk) {
                    Text(
                        text = stringResource(R.string.home_start_walk),
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            Spacer(modifier = Modifier.height(12.dp))
            if (latestWalk == null) {
                Text(
                    text = stringResource(R.string.home_no_walks_yet),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                Text(
                    text = formatDisplayDate(latestWalk.date, arabic),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
                val stepsWord = stringResource(R.string.steps_steps)
                val gpsKm = latestWalk.gpsKm?.takeIf { it > 0 }
                Text(
                    text = buildString {
                        append(formatDuration(latestWalk.durationSec.toLong(), arabic))
                        append(" · ")
                        append(formatNum(latestWalk.steps, arabic))
                        append(" ")
                        append(stepsWord)
                        if (gpsKm != null) {
                            append(" · ")
                            append(formatKm(gpsKm, arabic))
                            append(" ")
                            append(stringResource(R.string.common_km))
                        }
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
            }
    }
}

/** Sleep duration as "7h 20m" ("7h" when the minutes are 0), locale
 * digits in AR. Same shape as the Sleep screen's formatter, kept
 * separate because that one is private to SleepScreen. */
private fun formatHomeSleepDuration(totalMin: Int, arabic: Boolean): String {
    val h = totalMin / 60
    val m = totalMin % 60
    val hText = formatNum(h, arabic)
    return if (m == 0) {
        if (arabic) "$hText س" else "$hText h"
    } else {
        val mText = formatNum(m, arabic)
        if (arabic) "$hText س $mText د" else "$hText h $mText m"
    }
}
