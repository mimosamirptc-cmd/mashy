package com.mashy.walkers.ui.screens

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Message
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import com.mashy.walkers.AppContainer
import com.mashy.walkers.R
import com.mashy.walkers.data.Constants
import com.mashy.walkers.data.Dates
import com.mashy.walkers.data.RequestKind
import com.mashy.walkers.data.RequestStatus
import com.mashy.walkers.data.WalkEntity
import com.mashy.walkers.data.WalkKind
import com.mashy.walkers.data.MashyFeatures.CancelRequestResult
import com.mashy.walkers.data.WalkRequestEntity
import com.mashy.walkers.data.WalkerEntity
import com.mashy.walkers.service.TrackingService
import com.mashy.walkers.ui.ConfirmSheet
import com.mashy.walkers.ui.ErrorText
import com.mashy.walkers.ui.SuccessText
import com.mashy.walkers.ui.decodeStringList
import com.mashy.walkers.ui.formatDisplayDate
import com.mashy.walkers.ui.formatDisplayTime
import com.mashy.walkers.ui.formatKm
import com.mashy.walkers.ui.formatNum
import com.mashy.walkers.ui.navigation.Routes
import com.mashy.walkers.ui.navigation.navigateToChat
import com.mashy.walkers.ui.toArabicDigits
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.util.Calendar
import java.util.Locale

// T-1 (round 16): past-requests archive page size — the cap used by
// archived.take(...) / size checks and the "N more" note in both tabs.
private const val ARCHIVE_PAGE_SIZE = 50

@Composable
fun BuddyScreen(navController: NavController) {
    val repository = AppContainer.repository
    val features = AppContainer.features
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val profile by repository.profileFlow().collectAsState(initial = null)
    // ND-3 (round 18): the walker list starts as null until Room emits
    // the real list — collectAsState(initial = emptyList()) made the
    // initial placeholder indistinguishable from a genuinely empty
    // table, so an empty table never re-fired the entry effect and
    // blockedLoaded never set (header + tabs + a permanently blank
    // list, no "no walkers" text). A null initial value is a distinct
    // "not loaded yet" state: the first real emission — empty or not —
    // flips it and triggers the refresh/latch below.
    var walkersState by remember { mutableStateOf<List<WalkerEntity>?>(null) }
    LaunchedEffect(Unit) { features.walkersFlow().collect { walkersState = it } }
    val walkers: List<WalkerEntity> = walkersState ?: emptyList()
    val routes by features.routesFlow().collectAsState(initial = emptyList())
    // Live list: a planned acceptance landing ~20 s later appears without
    // leaving the tab (previously the list was loaded once and frozen).
    val requests by features.requestsFlow().collectAsState(initial = emptyList())
    val arabic = profile?.language == "ar"

    var tab by rememberSaveable { mutableStateOf(0) } // 0 = Quick, 1 = Scheduled
    // Saveable list form: on rotation blocked walkers must not flash back
    // into the list, tappable, until refresh() recompletes. The Set is
    // derived for lookups.
    var blockedIdList by rememberSaveable { mutableStateOf(listOf<String>()) }
    // A2-2: first-read latch for the list above. It starts empty and
    // is only populated when refresh() completes (async), so on first
    // entry a blocked walker's card was briefly visible and tappable.
    // Until this latch is set, visibleWalkers below is empty and the
    // "no walkers" text is suppressed (QuickTab) — a blank list area,
    // never a false empty state and never a tappable blocked card. Set
    // on completion of the first read, success or failure: a failure
    // already shows buddy_load_error, and a permanently hidden list on
    // a transient DB failure would be worse than the pre-fix fallback
    // (last-known list). Saveable like the list, so rotation keeps the
    // latch with the list it guards.
    var blockedLoaded by rememberSaveable { mutableStateOf(false) }
    // Plain derived value (recomputed on every recomposition): a local
    // property cannot have a custom getter in Kotlin — `val x get() = ...`
    // inside a function body is a compile error ("Unexpected tokens" at
    // `get`), which broke the CI builds for commits a7261533 and 0b9e3a35.
    val blockedIds: Set<String> = blockedIdList.toSet()
    var loadError by rememberSaveable { mutableStateOf("") }
    var startFailed by rememberSaveable { mutableStateOf(false) }
    // A different walk is already live: starting another one would
    // hijack it, so the tap is blocked with a visible error instead.
    var startWrongWalk by rememberSaveable { mutableStateOf(false) }
    // In-flight start guard: a double tap must not run two starts (and
    // push two Live Walk entries) while the first is still starting.
    // Saveable: a rotation mid-start used to reset the guard to false,
    // so a second tap could run a second start. A restored true is
    // stale — the old coroutine's finally writes to the detached
    // pre-rotation state — so the 8 s grace effect below clears it.
    var startingWalk by rememberSaveable { mutableStateOf(false) }
    // In-flight refresh guard: concurrent refresh() calls (entry effect
    // + manual Refresh + a tab's onRefresh after a send) must not run
    // overlapping sweeps — each sweep pages all requests and re-reads
    // every blocked id, so two at once can double-expire /
    // double-notify. Set synchronously in refresh(), before launching,
    // so a second call in the same frame sees it. Saveable, same
    // rotation story as startingWalk: a rotation mid-refresh used to
    // reset the guard and allow an overlapping sweep.
    var refreshBusy by rememberSaveable { mutableStateOf(false) }
    // Banner nonce: banner effects are keyed on (value, nonce) so setting
    // the same error twice restarts the 8 s auto-clear timer instead of
    // leaving the first timer to clear the second banner early.
    var bannerNonce by remember { mutableStateOf(0L) }
    fun touchBanners() { bannerNonce = System.currentTimeMillis() }

    fun refresh() {
        if (refreshBusy) return
        refreshBusy = true
        scope.launch {
            try {
                // Safety net for H7: any accepted request whose Buddy walk
                // already finished becomes COMPLETED (done/rateable) here,
                // even if the finish screen never called completeBuddyRequest.
                // Context is passed so stale expiries also notify.
                features.completeFinishedBuddyRequests(context)
                blockedIdList = walkers.mapNotNull { w ->
                    if (features.isBlocked(w.id)) w.id else null
                }
                loadError = ""
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                loadError = "failed"
                touchBanners()
            } finally {
                refreshBusy = false
                // A2-2: first blocked-read complete (see the latch
                // declaration) — success or failure.
                blockedLoaded = true
            }
        }
    }

    // One entry trigger, not two: LaunchedEffect(Unit) and
    // LaunchedEffect(walkers) both fired on first composition, so every
    // entry ran refresh() twice — and each refresh runs the sweeper (page
    // scans + per-candidate walk scans) plus one isBlocked query per
    // walker. ND-3 (round 18): this effect is keyed on walkersState,
    // not walkers — the null initial value means "not loaded yet", so
    // the first real emission triggers refresh() even when the table
    // is empty (an empty list is a valid loaded state: refresh()'s
    // finally sets blockedLoaded and QuickTab then shows the proper
    // "no walkers" text). It also re-runs when the list changes later.
    // The old isNotEmpty guard on walkers could not tell the initial
    // emptyList() placeholder from a genuinely empty table.
    LaunchedEffect(walkersState) { if (walkersState != null) refresh() }

    // Blocking from a chat changes no walker row, so the walker-list
    // effect above never re-fires — a walker blocked from ChatScreen's
    // members dialog used to stay visible (and tappable) here until a
    // manual Refresh. Re-read just the blocked ids on every resume:
    // cheap (one isBlocked query per walker), no sweeper re-run. ND-3
    // (round 18): the guard is now "real list not in yet"
    // (walkersState == null), not "list is empty" — an empty real
    // table is a valid loaded state, so the re-read runs and sets the
    // latch (and clears a stale blocked list) even with no walkers.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        scope.launch {
            if (walkersState == null) return@launch
            try {
                blockedIdList = walkers.mapNotNull { w ->
                    if (features.isBlocked(w.id)) w.id else null
                }
                // A2-2: this re-read is also a completed blocked-read —
                // if it lands before refresh()'s, the list is known.
                blockedLoaded = true
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Keep the last-known blocked list; the next refresh
                // retries the read.
            }
        }
    }

    // All result/error banners auto-clear after 8 s.
    LaunchedEffect(loadError, bannerNonce) {
        if (loadError.isNotBlank()) { delay(8000); loadError = "" }
    }
    LaunchedEffect(startFailed, bannerNonce) {
        if (startFailed) { delay(8000); startFailed = false }
    }
    LaunchedEffect(startWrongWalk, bannerNonce) {
        if (startWrongWalk) { delay(8000); startWrongWalk = false }
    }

    // Same rotation story as QuickTab `sending` / ScheduledTab
    // `publishing` / CompletedRequestCard `ratingBusy`: the old
    // coroutine's finally { ... = false } writes to the detached
    // pre-rotation state, so a restored true would leave Start /
    // Refresh dead forever. Clear it after a grace period. In the
    // normal path the callback clears it first and this never fires.
    LaunchedEffect(startingWalk) {
        if (startingWalk) { delay(8000); startingWalk = false }
    }
    LaunchedEffect(refreshBusy) {
        if (refreshBusy) { delay(8000); refreshBusy = false }
    }

    // Single start path shared by both tabs. startLiveWalk never
    // overwrites a live session — it returns the session that is already
    // live, unchanged — so the returned session is checked against the
    // tapped request: a different live walk blocks with a visible error
    // instead of silently opening the other walk, and the same walk
    // reopens its single Live Walk entry (launchSingleTop).
    fun startBuddyWalk(buddyId: String, requestId: Long) {
        // Synchronous guard: the check-and-set used to happen inside the
        // coroutine, so two taps in the same frame both passed the check
        // before either set the flag. startBuddyWalk is called
        // synchronously from the tap handler, so checking and setting the
        // flag here — before launching — makes the second tap see it.
        if (startingWalk) return
        startingWalk = true
        scope.launch {
            try {
                val session = repository.startLiveWalk(WalkKind.BUDDY, buddyId, requestId)
                if (session.buddyId != buddyId || session.requestId != requestId) {
                    startWrongWalk = true
                    touchBanners()
                    return@launch
                }
                TrackingService.start(context)
                startFailed = false
                // Clear a stale wrong-walk banner: the correct walk just
                // started, so popping back must not still show "Another
                // walk is already in progress" until the timer expires.
                startWrongWalk = false
                navController.navigate(Routes.LIVE_WALK) {
                    launchSingleTop = true
                }
            } catch (e: CancellationException) {
                // Cancellation is not a start failure: rethrow so the
                // scope's cancellation propagates instead of showing a
                // "failed to start" banner for a cancelled tap.
                throw e
            } catch (e: Exception) {
                // Never leave the tap silent: starting the walk
                // failed, so the user stays here with an error.
                startFailed = true
                touchBanners()
            } finally {
                startingWalk = false
            }
        }
    }

    // A2-2: until the first blocked-read lands, no walker is shown at
    // all — an unfiltered list would briefly show (and let the user tap)
    // blocked walkers. The empty list also suppresses QuickTab's
    // "no walkers" text until the latch is set (see QuickTab).
    val visibleWalkers = if (blockedLoaded) {
        walkers
            .filter { it.id !in blockedIds }
            .sortedBy { it.distanceKm }
    } else {
        emptyList()
    }

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = stringResource(R.string.buddy_title),
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f)
            )
            IconButton(onClick = { refresh() }) {
                Icon(Icons.Filled.Refresh, contentDescription = stringResource(R.string.buddy_refresh))
            }
        }
        TabRow(selectedTabIndex = tab) {
            Tab(selected = tab == 0, onClick = { tab = 0 }) {
                Text(stringResource(R.string.buddy_tab_quick), modifier = Modifier.padding(12.dp))
            }
            Tab(selected = tab == 1, onClick = { tab = 1 }) {
                Text(stringResource(R.string.buddy_tab_scheduled), modifier = Modifier.padding(12.dp))
            }
        }
        if (tab == 0) {
            QuickTab(
                arabic = arabic,
                walkers = visibleWalkers,
                blockedLoaded = blockedLoaded,
                requests = requests,
                routes = routes,
                onRefresh = { refresh() },
                onOpenChat = { chatId, isGroup, title ->
                    navController.navigateToChat(chatId, isGroup, title)
                },
                onStartBuddyWalk = { buddyId, requestId -> startBuddyWalk(buddyId, requestId) }
            )
        } else {
            ScheduledTab(
                arabic = arabic,
                area = profile?.city ?: Constants.DEFAULT_CITY,
                requests = requests.filter { it.kind == RequestKind.PLANNED.name },
                routes = routes,
                onRefresh = { refresh() },
                onOpenChat = { chatId, isGroup, title ->
                    navController.navigateToChat(chatId, isGroup, title)
                },
                onStartBuddyWalk = { buddyId, requestId -> startBuddyWalk(buddyId, requestId) }
            )
        }
        if (loadError.isNotBlank()) {
            ErrorText(
                stringResource(R.string.buddy_load_error),
                modifier = Modifier.padding(horizontal = 16.dp)
            )
        }
        if (startFailed) {
            ErrorText(
                stringResource(R.string.dt2_buddy_start_error),
                modifier = Modifier.padding(horizontal = 16.dp)
            )
        }
        if (startWrongWalk) {
            ErrorText(
                stringResource(R.string.dt2_buddy_walk_busy),
                modifier = Modifier.padding(horizontal = 16.dp)
            )
        }
    }
}

// ------------------------------------------------------------------ Quick tab

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun QuickTab(
    arabic: Boolean,
    walkers: List<WalkerEntity>,
    blockedLoaded: Boolean,
    requests: List<WalkRequestEntity>,
    routes: List<com.mashy.walkers.data.RouteEntity>,
    onRefresh: () -> Unit,
    onOpenChat: (String, Boolean, String) -> Unit,
    onStartBuddyWalk: (String, Long) -> Unit
) {
    val features = AppContainer.features
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    // Localised fallback name: a raw walker id ("sara") or a blank name
    // must never reach "Accepted by…" / "…accepted your walk!".
    val walkerFallback = stringResource(R.string.chat_walker_fallback)

    var rangeKm by rememberSaveable { mutableStateOf(Constants.DEFAULT_WALK_NOW_RANGE_KM) }
    var fallbackOn by rememberSaveable { mutableStateOf(true) } // default ON
    var fallbackDate by rememberSaveable { mutableStateOf(Dates.addDays(Dates.today(), 1)) }
    var fallbackTime by rememberSaveable { mutableStateOf("18:00") }
    var fallbackDurationMin by rememberSaveable { mutableStateOf(45) }
    var sending by rememberSaveable { mutableStateOf(false) }
    // In-flight send flag, cleared ONLY by this composition's send
    // coroutine (its finally): the 8 s stale-clear below clears
    // `sending` while the coroutine may still be running, so `sending`
    // alone cannot stop a re-tap from inserting a second NOW row.
    // Saveable, so a rotation mid-send keeps the button disabled until
    // the stale-clear below reconciles it — the old coroutine's finally
    // writes to the detached pre-rotation state, so a restored true is
    // cleared by that effect (and by the backstop effect below it) after
    // the grace period. A re-tap in the meantime cannot insert a second
    // row anyway: createWalkNow now has a DB-level duplicate guard.
    var sendInFlight by rememberSaveable { mutableStateOf(false) }
    // Start time of the current send, for the stale-clear
    // reconciliation below: a row created at/after this time proves the
    // send landed even though its callback belonged to a dead
    // composition.
    var sendStartedAt by rememberSaveable { mutableStateOf(0L) }
    // Snapshot of the send's picker values, taken at send start
    // (A2-8): the pickers/chips stay enabled during a send, so the
    // stale-clear below and the "none"/"scheduled" banners must read
    // the send's values, not whatever the pickers say 8 s later.
    // Saveable, so a rotation mid-send keeps the snapshot with the
    // restored `sending` flag. Defaults match the live pickers, so a
    // stale-clear that somehow runs with no snapshot behaves as before.
    var sentRangeKm by rememberSaveable { mutableStateOf(Constants.DEFAULT_WALK_NOW_RANGE_KM) }
    var sentFallbackOn by rememberSaveable { mutableStateOf(true) }
    var sentFallbackDate by rememberSaveable { mutableStateOf(Dates.addDays(Dates.today(), 1)) }
    var sentFallbackTime by rememberSaveable { mutableStateOf("18:00") }
    // L-7 (round 16): the B-3 (round 15) fallback-duration snapshot
    // state was deleted — it was set at send time and never read
    // anywhere (the round-15 claim that stale-clear/banners read it
    // was false). The send's duration still reaches createWalkNow via
    // the local send value below, not via a snapshot state.
    var sendResult by rememberSaveable { mutableStateOf("") }
    // Saveable: an error set before a rotation must survive it — a
    // plain remember used to drop the banner on rotation.
    var sendError by rememberSaveable { mutableStateOf("") }
    // Saveable ids (not the entities): rotation must not silently dismiss
    // an open confirm sheet. Resolved against the live lists below.
    var blockTargetId by rememberSaveable { mutableStateOf<String?>(null) }
    var cancelTargetId by rememberSaveable { mutableStateOf<Long?>(null) }
    val blockTarget = walkers.firstOrNull { it.id == blockTargetId }
    val cancelTarget = requests.firstOrNull { it.id == cancelTargetId }
    var archiveExpanded by rememberSaveable { mutableStateOf(false) }
    var blockNotice by rememberSaveable { mutableStateOf("") }
    var blockError by rememberSaveable { mutableStateOf(false) }
    // Saveable, like sendError above: a cancel error set before a
    // rotation must survive it instead of vanishing with the banner.
    var cancelError by rememberSaveable { mutableStateOf("") }
    // Banner nonce: see BuddyScreen — same value twice must restart the
    // 8 s auto-clear timer.
    var bannerNonce by remember { mutableStateOf(0L) }
    fun touchBanners() { bannerNonce = System.currentTimeMillis() }

    // Result banners clear themselves after a while instead of sticking
    // around (and surviving rotation) forever.
    LaunchedEffect(sendResult, bannerNonce) {
        if (sendResult.isNotEmpty()) { delay(8000); sendResult = "" }
    }
    LaunchedEffect(sendError, bannerNonce) {
        if (sendError.isNotEmpty()) { delay(8000); sendError = "" }
    }
    LaunchedEffect(blockNotice, bannerNonce) {
        if (blockNotice.isNotBlank()) { delay(8000); blockNotice = "" }
    }
    LaunchedEffect(blockError, bannerNonce) {
        if (blockError) { delay(8000); blockError = false }
    }
    LaunchedEffect(cancelError, bannerNonce) {
        if (cancelError.isNotBlank()) { delay(8000); cancelError = "" }
    }
    // Rotation kills this tab's scope, so a send in flight at rotation
    // never completes its callback in this composition — but the live
    // requests Flow still shows the inserted row (or its absence). The
    // restored flags are therefore only ever stale: clear them after a
    // grace period so the button does not stay disabled forever. The
    // callback clears them first in the normal path, and a successful
    // accept also disables the button via acceptedNow.
    // The clear is NOT silent: first re-read the live requests — the
    // re-read must be live (features.requestsFlow().first()): the
    // `requests` parameter is a snapshot captured when this effect
    // launched, so reading it after the delay would always see the
    // pre-send list. A failed re-read counts as not landed — the send
    // is unconfirmed, so the error is the honest state. Classification,
    // in order (the send's own rows are the ones created at/after
    // sendStartedAt):
    // - OPEN/ACCEPTED NOW or PLANNED row since the send started: the
    //   send landed. A new PLANNED row is the fallback, so the result
    //   is "scheduled" (that row never shows in this tab, so the banner
    //   is the only trace); an accepted NOW row needs no banner — its
    //   card is right below.
    // - an OPEN/ACCEPTED NOW row from BEFORE the send started: the send
    //   hit the DB duplicate guard (ALREADY_OPEN) and its catch never
    //   ran — the honest outcome is "already_open", not "failed".
    // - an EXPIRED NOW row since the send started: acceptWalkNow
    //   expires the NOW row immediately when nobody is in range, and
    //   on a fallback DUPLICATE — so an expired row IS a landed send,
    //   not a failure. "none" when nobody was in range; "duplicate"
    //   when the fallback slot was already held (an OPEN/ACCEPTED
    //   PLANNED row already exists at the fallback date/time);
    //   "failed" when the row carries the lookupFailed marker —
    //   the walker lookup threw, so it is a failure, not "none".
    //   The duplicate check reads the send's snapshot
    //   (sentFallback*, A2-8), not the live pickers.
    // - none of the above: the send never resolved — "failed".
    // Clearing sendInFlight here too is safe now that createWalkNow
    // has a DB-level duplicate guard: a re-tap while this
    // composition's own send is still running past 8 s cannot insert
    // a second NOW row, and a late success clears the error below.
    LaunchedEffect(sending) {
        if (sending) {
            delay(8000)
            if (!sending) return@LaunchedEffect
            val live = try {
                if (sendStartedAt > 0L) features.requestsFlow().first() else emptyList()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                emptyList()
            }
            val sinceSend = live.filter { it.createdAt >= sendStartedAt }
            val isOpenOrAccepted: (WalkRequestEntity) -> Boolean = {
                it.status == RequestStatus.OPEN.name || it.status == RequestStatus.ACCEPTED.name
            }
            val landedNow = sinceSend.any {
                it.kind == RequestKind.NOW.name && isOpenOrAccepted(it)
            }
            val landedPlanned = sinceSend.any {
                it.kind == RequestKind.PLANNED.name && isOpenOrAccepted(it)
            }
            when {
                landedNow -> { /* Row speaks for itself; no banner needed. */ }
                landedPlanned -> {
                    sendResult = "scheduled"
                    touchBanners()
                }
                live.any { it.kind == RequestKind.NOW.name && isOpenOrAccepted(it) } -> {
                    // An OPEN/ACCEPTED NOW row older than this send: the
                    // send was refused as ALREADY_OPEN.
                    sendError = "already_open"
                    touchBanners()
                }
                sinceSend.any { it.kind == RequestKind.NOW.name && it.status == RequestStatus.EXPIRED.name } -> {
                    // A2-6: an EXPIRED row whose walker lookup threw
                    // carries lookupFailed in the DB — it is a send
                    // failure, not "nobody in range", even though the
                    // row looks identical to a no-walkers expiry.
                    val lookupFailed = sinceSend.any {
                        it.kind == RequestKind.NOW.name && it.status == RequestStatus.EXPIRED.name && it.lookupFailed
                    }
                    // A2-8: the duplicate check reads the SEND's
                    // fallback snapshot, not the live pickers.
                    val duplicate = !lookupFailed && sentFallbackOn && live.any {
                        it.kind == RequestKind.PLANNED.name && isOpenOrAccepted(it) &&
                            it.date == sentFallbackDate && it.time == sentFallbackTime
                    }
                    if (lookupFailed) {
                        sendError = "failed"
                    } else if (duplicate) {
                        sendError = "duplicate"
                    } else {
                        sendResult = "none"
                    }
                    touchBanners()
                }
                else -> {
                    sendError = "failed"
                    touchBanners()
                }
            }
            sending = false
            sendInFlight = false
        }
    }
    // Backstop for a restored sendInFlight whose `sending` twin was
    // already cleared before rotation (so no effect keyed on `sending`
    // will ever fire for it): clear it after the same grace period so
    // the button does not stay disabled forever. Safe for the same
    // reason as above — the DB duplicate guard, not this flag, is what
    // stops a second NOW row.
    LaunchedEffect(sendInFlight, sending) {
        if (sendInFlight && !sending) { delay(8000); sendInFlight = false }
    }

    val myNowRequests = requests.filter { it.kind == RequestKind.NOW.name }
    // ALL accepted Walk Now rows, not just the first: a second ACCEPTED
    // row is reachable via race/restore (the button is disabled while
    // one is accepted, but nothing enforces that invariant), and
    // firstOrNull left it in no list with no Message/Start/Cancel UI.
    // acceptedNow (the first) still drives the send button, the
    // "already accepted" banner and the name lookup below.
    val acceptedNowList = myNowRequests.filter { it.status == RequestStatus.ACCEPTED.name }
    val acceptedNow = acceptedNowList.firstOrNull()
    val openNow = myNowRequests.filter { it.status == RequestStatus.OPEN.name }
    val completedNow = myNowRequests.filter { it.status == RequestStatus.COMPLETED.name }
    // Past-requests archive: user cancellations plus auto-expired
    // requests (nobody in range, nobody could accept, time passed) —
    // expired rows must not vanish from every list, so they live here
    // with an "Expired" label.
    // NOW-kind rows only: the Scheduled tab archives PLANNED rows, so an
    // EXPIRED planned row used to appear in both tabs' archives.
    val archived = requests.filter {
        it.kind == RequestKind.NOW.name &&
            (it.status == RequestStatus.CANCELLED.name || it.status == RequestStatus.EXPIRED.name)
    }
    var acceptedName by remember { mutableStateOf("") }
    var acceptedNameError by remember { mutableStateOf(false) }
    LaunchedEffect(acceptedNow?.acceptedBy) {
        // (4) Guarded: a Room throw must surface as a visible error,
        // never propagate out of LaunchedEffect and crash the app.
        try {
            acceptedName = if (acceptedNow == null) "" else
                acceptedNow.acceptedBy?.let { features.getWalker(it)?.name?.takeIf { n -> n.isNotBlank() } }
                    ?: walkerFallback
            acceptedNameError = false
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // The lookup failed: keep a grammatical name (the fallback)
            // and show the load error, never a blank name.
            acceptedName = if (acceptedNow == null) "" else walkerFallback
            acceptedNameError = true
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // Walk Now card
        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = stringResource(R.string.buddy_walk_now),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    // Distances come from seed data, not live positions —
                    // labelled approximate, never presented as live GPS.
                    Text(stringResource(R.string.buddy_range_approx))
                    // R50: FlowRow, not Row — at an enlarged font the
                    // three chips' widths exceed the card, and a plain
                    // Row crushed the last chip into a vertical letter
                    // column ("5 / km / (app / rox.)"). A chip that does
                    // not fit now flows to the next line whole, and the
                    // label can never wrap mid-word.
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Constants.WALK_NOW_RANGES.forEach { km ->
                            FilterChip(
                                selected = rangeKm == km,
                                onClick = { rangeKm = km },
                                label = {
                                    Text(
                                        stringResource(R.string.buddy_range_km_approx, formatNum(km, arabic)),
                                        maxLines = 1,
                                        softWrap = false,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = stringResource(R.string.buddy_fallback),
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.weight(1f)
                        )
                        Switch(checked = fallbackOn, onCheckedChange = { fallbackOn = it })
                    }
                    if (fallbackOn) {
                        // R50: stacked full-width buttons, not a Row —
                        // the time button was crushed into a vertical
                        // letter column ("Fa / llb / ac / k ...").
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = {
                                    showDatePicker(context, fallbackDate) { fallbackDate = it }
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    "${stringResource(R.string.buddy_fallback_date)}: ${formatDisplayDate(fallbackDate, arabic)}",
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            OutlinedButton(
                                onClick = {
                                    showTimePicker(context, fallbackTime) { fallbackTime = it }
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    "${stringResource(R.string.buddy_fallback_time)}: ${formatDisplayTime(fallbackTime, arabic)}",
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(stringResource(R.string.buddy_schedule_duration))
                        // R50: FlowRow, not Row — same vertical-crush
                        // shape as the range chips (short labels, but a
                        // large font scale can still squeeze the last one).
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf(30, 45, 60).forEach { mins ->
                                FilterChip(
                                    selected = fallbackDurationMin == mins,
                                    onClick = { fallbackDurationMin = mins },
                                    label = {
                                        Text(
                                            pluralStringResource(R.plurals.buddy_duration_min, mins, formatNum(mins, arabic)),
                                            maxLines = 1,
                                            softWrap = false,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                )
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(12.dp))
                    Button(
                        onClick = {
                            // Synchronous guards, before launching: the
                            // check-and-set used to happen inside the
                            // coroutine, so two taps in the same frame
                            // both passed before either set the flag.
                            // `sending` alone is not enough: the 8 s
                            // stale-clear above clears it while this
                            // coroutine may still be running, so
                            // sendInFlight — cleared only by the
                            // coroutine's finally (or the stale-clear)
                            // — is the real in-flight guard. A live OPEN
                            // NOW row (or an accepted one) is the
                            // duplicate guard after a rotation, when the
                            // old coroutine is dead but its row survived:
                            // block with an honest error instead of
                            // stacking a second "Waiting…" card. The
                            // durable backstop is createWalkNow's
                            // DB-level guard (ALREADY_OPEN) — these UI
                            // guards only decide the message sooner.
                            if (sending || sendInFlight) return@Button
                            if (acceptedNow != null || openNow.isNotEmpty()) {
                                sendError = "already_open"
                                touchBanners()
                                return@Button
                            }
                            sending = true
                            sendInFlight = true
                            sendStartedAt = System.currentTimeMillis()
                            // A2-8: snapshot the send's picker values
                            // now, before the coroutine runs. B-3 (round
                            // 15): capture them into locals FIRST and
                            // snapshot the same locals — the launch below
                            // must send with the tapped values, not
                            // whatever the live pickers say when the
                            // coroutine starts (a picker change landing in
                            // between would send with the new values
                            // while the banners report the old snapshot).
                            val sendRangeKm = rangeKm
                            val sendFallbackOn = fallbackOn
                            val sendFallbackDate = fallbackDate
                            val sendFallbackTime = fallbackTime
                            val sendFallbackDurationMin = fallbackDurationMin
                            sentRangeKm = sendRangeKm
                            sentFallbackOn = sendFallbackOn
                            sentFallbackDate = sendFallbackDate
                            sentFallbackTime = sendFallbackTime
                            sendResult = ""
                            sendError = ""
                            scope.launch {
                                try {
                                    val result = features.createWalkNow(
                                        rangeKm = sendRangeKm,
                                        fallbackEnabled = sendFallbackOn,
                                        fallbackDate = if (sendFallbackOn) sendFallbackDate else null,
                                        fallbackTime = if (sendFallbackOn) sendFallbackTime else null,
                                        context = context,
                                        fallbackDurationMin = sendFallbackDurationMin
                                    )
                                    // The fallback returns the NEW PLANNED request (status
                                    // OPEN), not the cancelled NOW request — so "scheduled"
                                    // must be decided by kind, not by CANCELLED status.
                                    // A cancelled NOW request (nobody in range, no
                                    // fallback) is "none". (The acceptance worker for
                                    // the fallback PLANNED request is enqueued inside
                                    // Features, right after the row is inserted.)
                                    sendResult = when {
                                        result.status == RequestStatus.ACCEPTED.name -> {
                                            val name = features.getWalker(result.acceptedBy ?: "")
                                                ?.name?.takeIf { it.isNotBlank() } ?: walkerFallback
                                            "accepted:$name"
                                        }
                                        result.kind == RequestKind.PLANNED.name -> "scheduled"
                                        else -> "none"
                                    }
                                    // A stale-clear may have shown
                                    // "failed" while this send was still
                                    // running past 8 s: the send did land,
                                    // so the error must not outlive it.
                                    sendError = ""
                                    onRefresh()
                                } catch (e: IllegalArgumentException) {
                                    sendError = when (e.message) {
                                        "PAST_DATE" -> "past"
                                        // Walk Now fallback can throw
                                        // DUPLICATE (same as the
                                        // Scheduled tab): the user
                                        // already holds that slot, so say
                                        // so instead of a generic failure.
                                        "DUPLICATE" -> "duplicate"
                                        // DB-level NOW duplicate guard
                                        // (see createWalkNow): a Walk Now
                                        // request is already out — same
                                        // honest message as the tap
                                        // handler's live-list guard.
                                        "ALREADY_OPEN" -> "already_open"
                                        else -> "failed"
                                    }
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (e: Exception) {
                                    sendError = "failed"
                                } finally {
                                    sending = false
                                    sendInFlight = false
                                    touchBanners()
                                }
                            }
                        },
                        // While an accepted Walk Now exists, sending another
                        // would orphan it — the button stays disabled and
                        // the accepted card below is the way forward.
                        enabled = !sending && !sendInFlight && acceptedNow == null,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            if (sending || sendInFlight) stringResource(R.string.buddy_sending)
                            else stringResource(R.string.buddy_send_request)
                        )
                    }
                    if (acceptedNameError) {
                        Spacer(modifier = Modifier.height(8.dp))
                        ErrorText(stringResource(R.string.buddy_load_error))
                    }
                    if (acceptedNow != null) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = stringResource(R.string.buddy_already_accepted, acceptedName),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    when {
                        sendResult.startsWith("accepted:") -> SuccessText(
                            stringResource(
                                R.string.buddy_sent_accepted,
                                sendResult.removePrefix("accepted:")
                            )
                        )
                        sendResult == "scheduled" -> SuccessText(
                            stringResource(
                                R.string.buddy_sent_scheduled,
                                formatDisplayDate(sentFallbackDate, arabic),
                                formatDisplayTime(sentFallbackTime, arabic)
                            )
                        )
                        sendResult == "none" -> ErrorText(
                            stringResource(R.string.buddy_sent_no_one, formatNum(sentRangeKm, arabic))
                        )
                        sendError == "past" -> ErrorText(stringResource(R.string.buddy_past_date))
                        sendError == "duplicate" -> ErrorText(stringResource(R.string.buddy_duplicate))
                        sendError == "already_open" -> ErrorText(stringResource(R.string.buddy_now_already_open))
                        sendError == "failed" -> ErrorText(stringResource(R.string.buddy_send_error))
                    }
                }
            }
        }

        // Accepted panel — every ACCEPTED Walk Now row gets the same
        // Message / Start / Cancel card (see acceptedNowList above).
        items(acceptedNowList, key = { it.id }) { req ->
            AcceptedRequestCard(
                request = req,
                arabic = arabic,
                routes = routes,
                onMessage = { walkerId, name -> onOpenChat(walkerId, false, name) },
                onStartWalk = { walkerId -> onStartBuddyWalk(walkerId, req.id) },
                onCancel = { cancelTargetId = req.id }
            )
        }

        // Completed (done / rateable) Walk Now requests — never a live
        // Start button after the walk finished.
        if (completedNow.isNotEmpty()) {
            item {
                Text(
                    text = stringResource(R.string.buddy_done_list),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
            }
            items(completedNow, key = { it.id }) { req ->
                CompletedRequestCard(request = req, arabic = arabic)
            }
        }

        // Open (waiting) requests
        items(openNow, key = { it.id }) { req ->
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = stringResource(R.string.buddy_waiting),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                    Text(requestDateLine(req.date, req.time, req.area, arabic))
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedButton(onClick = { cancelTargetId = req.id }) {
                        Text(stringResource(R.string.buddy_cancel_request))
                    }
                }
            }
        }

        // Near-you walker cards
        item {
            Text(
                text = stringResource(R.string.buddy_near_you),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
        }
        // A2-2: while the first blocked-read has not landed, the walker
        // list is deliberately empty (see BuddyScreen) — that is "not
        // loaded yet", not "no walkers nearby", so the empty text stays
        // hidden until the latch is set.
        // ND-2 (round 18): a spinner + "Loading…" in the same spot, so
        // the brief blank window reads as loading, not frozen. It
        // disappears exactly when blockedLoaded sets: spinner while
        // !blockedLoaded, empty text only once blockedLoaded is true.
        if (!blockedLoaded) {
            item {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(20.dp))
                    Text(stringResource(R.string.loading))
                }
            }
        }
        if (walkers.isEmpty() && blockedLoaded) {
            item { Text(stringResource(R.string.buddy_no_walkers)) }
        }
        items(walkers, key = { it.id }) { walker ->
            WalkerCard(
                walker = walker,
                arabic = arabic,
                onMessage = { onOpenChat(walker.id, false, walker.name) },
                onBlock = { blockTargetId = walker.id }
            )
        }

        // Past-requests archive (cancelled + expired, collapsed). Capped
        // at the latest 50 with a note when there are more.
        if (archived.isNotEmpty()) {
            item {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = stringResource(R.string.buddy_archive_title),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.weight(1f)
                            )
                            IconButton(onClick = { archiveExpanded = !archiveExpanded }) {
                                Icon(
                                    if (archiveExpanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                                    contentDescription = null
                                )
                            }
                        }
                        if (archiveExpanded) {
                            archived.take(ARCHIVE_PAGE_SIZE).forEach { req ->
                                // Localised kind label — never the raw enum
                                // ("NOW"/"PLANNED") in the UI.
                                val kindLabel = if (req.kind == RequestKind.PLANNED.name) {
                                    stringResource(R.string.buddy_kind_planned)
                                } else {
                                    stringResource(R.string.buddy_walk_now)
                                }
                                // Expired rows are labelled so they are not
                                // confused with user-cancelled ones.
                                val statusLabel = if (req.status == RequestStatus.EXPIRED.name) {
                                    " · ${stringResource(R.string.ch_expired)}"
                                } else ""
                                Text("${requestDateLine(req.date, req.time, req.area, arabic)} · $kindLabel$statusLabel")
                            }
                            if (archived.size > ARCHIVE_PAGE_SIZE) {
                                Text(pluralStringResource(R.plurals.buddy_archive_more, ARCHIVE_PAGE_SIZE, formatNum(ARCHIVE_PAGE_SIZE, arabic)))
                            }
                        }
                    }
                }
            }
        }

        if (blockNotice.isNotBlank()) {
            item { SuccessText(stringResource(R.string.buddy_blocked, blockNotice)) }
        }
        if (blockError) {
            item { ErrorText(stringResource(R.string.dt2_buddy_block_error)) }
        }
        if (cancelError.isNotBlank()) {
            item {
                ErrorText(
                    when (cancelError) {
                        "not_found" -> stringResource(R.string.buddy_cancel_not_found)
                        "already_terminal" -> stringResource(R.string.buddy_cancel_already_terminal)
                        "already_completed" -> stringResource(R.string.buddy_cancel_already_completed)
                        else -> stringResource(R.string.dt2_buddy_cancel_error)
                    }
                )
            }
        }
    }

    // Block confirm sheet
    blockTarget?.let { walker ->
        // R51/D6: a blank walker name must never reach "Block ?" /
        // "…blocked." — the generic "Walking buddy" label, same
        // fallback as the walker cards (walkerFallback, :416).
        val blockName = walker.name.takeIf { it.isNotBlank() } ?: walkerFallback
        ConfirmSheet(
            title = stringResource(R.string.buddy_block_title, blockName),
            message = stringResource(R.string.buddy_block_message, blockName),
            confirmLabel = stringResource(R.string.buddy_block),
            onConfirm = {
                // Close synchronously, before the coroutine runs: the
                // sheet otherwise stays open with a permanently disabled
                // Confirm if the coroutine hangs or is cancelled.
                // `walker` is captured, so the work below still runs.
                blockTargetId = null
                scope.launch {
                    try {
                        features.blockWalker(walker.id, context)
                        blockNotice = blockName
                        blockError = false
                        touchBanners()
                        onRefresh()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        blockError = true
                        touchBanners()
                    }
                }
            },
            onDismiss = { blockTargetId = null }
        )
    }
    // Cancel confirm sheet — names the walker, date and time.
    cancelTarget?.let { req ->
        CancelConfirmSheet(
            request = req,
            arabic = arabic,
            scope = scope,
            onDismiss = { cancelTargetId = null },
            onDone = { cancelTargetId = null; cancelError = ""; onRefresh() },
            onError = { cancelTargetId = null; cancelError = it; touchBanners() }
        )
    }
}

/** Cancel sheet shared by both tabs: names the walker, date and time.
 * [scope] is the calling tab's scope, NOT this sheet's own: the sheet
 * closes synchronously in onConfirm (which removes this composable and
 * would cancel its own rememberCoroutineScope), so the cancel work must
 * run in a scope that survives the sheet. */
@Composable
private fun CancelConfirmSheet(
    request: WalkRequestEntity,
    arabic: Boolean,
    scope: CoroutineScope,
    onDismiss: () -> Unit,
    onDone: () -> Unit,
    onError: (String) -> Unit
) {
    val features = AppContainer.features
    val context = LocalContext.current
    var walkerName by remember { mutableStateOf("") }
    LaunchedEffect(request.acceptedBy) {
        // Guarded: a Room throw must not crash the app. On failure the
        // generic (unnamed) cancel message below is used — still honest,
        // just without the walker name.
        try {
            walkerName = request.acceptedBy?.let { features.getWalker(it)?.name } ?: ""
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            walkerName = ""
        }
    }
    val message = if (walkerName.isNotBlank()) {
        stringResource(
            R.string.buddy_cancel_message_named,
            walkerName,
            formatDisplayDate(request.date, arabic),
            formatDisplayTime(request.time, arabic)
        )
    } else {
        stringResource(R.string.buddy_cancel_message)
    }
    ConfirmSheet(
        title = stringResource(R.string.buddy_cancel_title),
        message = message,
        confirmLabel = stringResource(R.string.buddy_cancel_request),
        onConfirm = {
            // Close synchronously, before the coroutine runs: onDismiss
            // clears the parent's cancelTarget, so the sheet is gone
            // even if the coroutine hangs or is cancelled — it must not
            // stay open with a permanently disabled Confirm. onDone /
            // onError still run afterwards to report the outcome.
            onDismiss()
            scope.launch {
                try {
                    when (features.cancelRequestDetailed(request.id, context)) {
                        CancelRequestResult.CANCELLED -> onDone()
                        CancelRequestResult.NOT_FOUND -> onError("not_found")
                        CancelRequestResult.ALREADY_TERMINAL -> onError("already_terminal")
                        CancelRequestResult.ALREADY_COMPLETED -> onError("already_completed")
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    onError("failed")
                }
            }
        },
        onDismiss = onDismiss
    )
}

@Composable
private fun AcceptedRequestCard(
    request: WalkRequestEntity,
    arabic: Boolean,
    routes: List<com.mashy.walkers.data.RouteEntity>,
    onMessage: (String, String) -> Unit,
    onStartWalk: (String) -> Unit,
    onCancel: () -> Unit
) {
    val features = AppContainer.features
    var accepter by remember { mutableStateOf<WalkerEntity?>(null) }
    // Localised fallback: a raw walker id ("sara") or a blank name must
    // never reach "Accepted by…" / "Start the walk with…".
    val fallbackName = stringResource(R.string.chat_walker_fallback)
    var loadFailed by remember { mutableStateOf(false) }
    var actionError by remember { mutableStateOf(false) }
    var bannerNonce by remember { mutableStateOf(0L) }
    fun touchBanners() { bannerNonce = System.currentTimeMillis() }
    LaunchedEffect(actionError, bannerNonce) {
        if (actionError) { delay(8000); actionError = false }
    }
    LaunchedEffect(request.acceptedBy) {
        // Guarded: a Room throw must surface as a visible error, never
        // propagate out of LaunchedEffect and crash the app.
        try {
            accepter = request.acceptedBy?.let { features.getWalker(it) }
            loadFailed = false
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            loadFailed = true
        }
    }
    val name = accepter?.name?.takeIf { it.isNotBlank() } ?: fallbackName
    // Suggested meeting points: request.area is the profile CITY ("Giza")
    // while routes are stored by DISTRICT ("Zamalek"/"Dokki"/"Haram"), so
    // match through the district→city map — never a raw area equality
    // that matches nothing. When no route is in the area, nearby routes
    // are shown only under an explicit "suggestions (outside your area)"
    // label, never presented as "your meeting point".
    val meetingPoints = remember(routes, request.area) {
        routes.filter { cityForDistrict(it.area) == cityForDistrict(request.area) }.take(3)
    }
    val suggestedRoutes = remember(routes, request.area, meetingPoints) {
        if (meetingPoints.isEmpty()) {
            routes.filter { cityForDistrict(it.area) != cityForDistrict(request.area) }.take(3)
        } else {
            emptyList()
        }
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = androidx.compose.material3.CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.primaryContainer
        )
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = stringResource(R.string.buddy_accepted_by, name),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
            Text(requestDateLine(request.date, request.time, request.area, arabic))
            if (loadFailed) {
                Spacer(modifier = Modifier.height(8.dp))
                ErrorText(stringResource(R.string.buddy_load_error))
            }
            if (request.kind == RequestKind.PLANNED.name) {
                // The 45-minute default (and any chosen duration) is a real
                // commitment — shown on the card, never hidden.
                Text(
                    text = "${stringResource(R.string.buddy_schedule_duration)}: ${
                        pluralStringResource(R.plurals.buddy_duration_min, request.durationMin, formatNum(request.durationMin, arabic))
                    }",
                    style = MaterialTheme.typography.bodySmall
                )
            }
            if (meetingPoints.isNotEmpty()) {
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = stringResource(R.string.buddy_meeting_points),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold
                )
                meetingPoints.forEach { route ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(6.dp)
                                .background(
                                    MaterialTheme.colorScheme.onSurface,
                                    CircleShape
                                )
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(stringResource(R.string.buddy_meeting_point, route.name, formatKm(route.distanceKm, arabic)))
                    }
                }
            } else if (suggestedRoutes.isNotEmpty()) {
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = stringResource(R.string.buddy_meeting_suggestions),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold
                )
                suggestedRoutes.forEach { route ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(6.dp)
                                .background(
                                    MaterialTheme.colorScheme.onSurface,
                                    CircleShape
                                )
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(stringResource(R.string.buddy_meeting_point, route.name, formatKm(route.distanceKm, arabic)))
                    }
                }
            } else {
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = stringResource(R.string.buddy_no_meeting_points),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(modifier = Modifier.height(12.dp))
            // D50-A2-1: this Row must stay single-line at 2x font scale.
            // Width math (M3 ButtonDefaults.ContentPadding = 24dp/side,
            // labelLarge 14sp, mean advance ≈0.5em Latin / ≈0.55em Arabic,
            // available = 411dp M51 − 2×16 screen padding − 2×16 card
            // padding = 347dp; gap 8dp):
            //   EN 2x: Message 7×14+48 = 146; Cancel request 14×14+48 = 244;
            //     total 146+8+244 = 398dp > 347 — Cancel wrapped to two
            //     lines. (Round 50's "fits at 2x" used M2's 16dp padding.)
            //   AR 2x: مراسلة 6×15.4+48 ≈ 140; إلغاء الطلب 11×15.4+48 ≈ 217;
            //     total ≈ 365dp > 347 — also over.
            //   EN 1.3x (the real Settings maximum): 112+8+175 = 295dp —
            //     fits, so the fix must NOT break 1.3x. An equal weight(1f)
            //     split would give Cancel only (347−8)/2 = 169.5dp and
            //     truncate it at 1.3x (needs 175dp). Instead only Cancel
            //     flexes (weight 1f, fill=false): at 1x/1.3x it keeps its
            //     natural width (150/175dp ≤ 227dp share), at 2x it is
            //     capped at 347−8−146 = 193dp and the text ellipsises to
            //     one line. Both labels are maxLines=1 + Ellipsis so a
            //     wrap can never recur at any scale.
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(onClick = {
                    val id = request.acceptedBy
                    if (id != null) onMessage(id, name) else {
                        actionError = true
                        touchBanners()
                    }
                }) {
                    Text(
                        stringResource(R.string.buddy_message),
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                OutlinedButton(
                    onClick = onCancel,
                    modifier = Modifier.weight(1f, fill = false)
                ) {
                    Text(
                        stringResource(R.string.buddy_cancel_request),
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
            Button(
                onClick = {
                    val id = request.acceptedBy
                    if (id != null) onStartWalk(id) else {
                        actionError = true
                        touchBanners()
                    }
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    stringResource(R.string.buddy_start_with, name),
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (actionError) {
                Spacer(modifier = Modifier.height(8.dp))
                ErrorText(stringResource(R.string.dt2_buddy_action_error))
            }
        }
    }
}

/** Done state for a finished Buddy walk: no Start button, rateable. */
@Composable
private fun CompletedRequestCard(
    request: WalkRequestEntity,
    arabic: Boolean
) {
    val features = AppContainer.features
    val scope = rememberCoroutineScope()
    var walker by remember { mutableStateOf<WalkerEntity?>(null) }
    var walk by remember { mutableStateOf<WalkEntity?>(null) }
    // Localised fallback: a raw walker id or a blank name must never
    // reach "You finished this walk with…" / "Rate …".
    val fallbackName = stringResource(R.string.chat_walker_fallback)
    var selectedStars by remember { mutableStateOf(0) }
    var rated by remember { mutableStateOf(false) }
    var rateError by remember { mutableStateOf(false) }
    var loadFailed by remember { mutableStateOf(false) }
    // In-flight rating guard: rapid taps on two stars must not fire two
    // rateWalker calls (the second returns false — already rated — and
    // used to clear the stars and show an error even though the rating
    // had succeeded). Saveable: a rotation mid-rating used to re-enable
    // tapping while the first rating was still in flight.
    var ratingBusy by rememberSaveable { mutableStateOf(false) }
    var bannerNonce by remember { mutableStateOf(0L) }
    fun touchBanners() { bannerNonce = System.currentTimeMillis() }
    LaunchedEffect(rateError, bannerNonce) {
        if (rateError) { delay(8000); rateError = false }
    }
    // Same rotation story as QuickTab `sending` / ScheduledTab
    // `publishing`: the old coroutine's finally { ratingBusy = false }
    // writes to the detached pre-rotation state, so a restored true
    // would leave the stars disabled forever. Clear it after a grace
    // period so the button does not stay disabled forever.
    LaunchedEffect(ratingBusy) {
        if (ratingBusy) { delay(8000); ratingBusy = false }
    }
    // Rotation-mid-rating reconciliation: LaunchedEffect(request.id)
    // below does not re-run on rotation (this Activity handles config
    // changes itself), so a rating that landed is otherwise never
    // reflected. When the card recomposes with a restored ratingBusy,
    // re-check the DB: if the rating landed, show it and clear the
    // flag at once. Harmless in the normal path — right after a tap
    // the rating has not landed yet, so the check is a no-op — and
    // walker/walk are reloaded here too, since they are plain
    // (non-saveable) state lost on rotation.
    LaunchedEffect(ratingBusy) {
        if (!ratingBusy) return@LaunchedEffect
        try {
            val w = walk ?: features.finishedWalkForRequest(request)
            val wk = walker ?: request.acceptedBy?.let { features.getWalker(it) }
            if (w != null) walk = w
            if (wk != null) walker = wk
            if (w != null && wk != null && features.hasRatedWalk(w.id, wk.id)) {
                rated = true
                ratingBusy = false
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // A failed re-check leaves the flag to the 8 s grace
            // above; the rating state is re-read on the next refresh.
        }
    }
    LaunchedEffect(request.id) {
        // Guarded: a Room throw must surface as a visible error, never
        // propagate out of LaunchedEffect and crash the app.
        try {
            walker = request.acceptedBy?.let { features.getWalker(it) }
            walk = features.finishedWalkForRequest(request)
            rated = if (walk != null && walker != null) {
                features.hasRatedWalk(walk!!.id, walker!!.id)
            } else false
            loadFailed = false
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            loadFailed = true
        }
    }
    val name = walker?.name?.takeIf { it.isNotBlank() } ?: fallbackName
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = stringResource(R.string.buddy_walk_done),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
            Text(stringResource(R.string.buddy_walk_done_with, name))
            Text(
                requestDateLine(request.date, request.time, request.area, arabic),
                style = MaterialTheme.typography.bodySmall
            )
            if (loadFailed) {
                Spacer(modifier = Modifier.height(8.dp))
                ErrorText(stringResource(R.string.buddy_load_error))
            }
            val w = walk
            val wk = walker
            if (w != null && wk != null && !rated) {
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = stringResource(R.string.buddy_rate_title, name),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold
                )
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    (1..5).forEach { star ->
                        IconButton(
                            onClick = {
                                if (ratingBusy) return@IconButton
                                ratingBusy = true
                                selectedStars = star
                                scope.launch {
                                    try {
                                        val ok = features.rateWalker(wk.id, w.id, star)
                                        if (ok) {
                                            rated = true
                                            rateError = false
                                        } else {
                                            // False can mean the first tap
                                            // already rated this walk (a
                                            // lost race): verify before
                                            // reporting failure — an
                                            // already-rated walk is a
                                            // success, not an error, and
                                            // must not clear the stars.
                                            // Cancellation is not "not
                                            // rated": it propagates.
                                            val alreadyRated = try {
                                                features.hasRatedWalk(w.id, wk.id)
                                            } catch (e: CancellationException) {
                                                throw e
                                            } catch (_: Exception) {
                                                false
                                            }
                                            if (alreadyRated) {
                                                rated = true
                                                rateError = false
                                            } else {
                                                selectedStars = 0
                                                rateError = true
                                                touchBanners()
                                            }
                                        }
                                    } catch (e: CancellationException) {
                                        throw e
                                    } catch (_: Exception) {
                                        // Same re-check as the false path:
                                        // an insert that succeeded before
                                        // a later failure (e.g. the
                                        // average update) must not be
                                        // reported as a failure with the
                                        // stars cleared.
                                        val alreadyRated = try {
                                            features.hasRatedWalk(w.id, wk.id)
                                        } catch (ce: CancellationException) {
                                            throw ce
                                        } catch (_: Exception) {
                                            false
                                        }
                                        if (alreadyRated) {
                                            rated = true
                                            rateError = false
                                        } else {
                                            selectedStars = 0
                                            rateError = true
                                            touchBanners()
                                        }
                                    } finally {
                                        ratingBusy = false
                                    }
                                }
                            },
                            enabled = !ratingBusy
                        ) {
                            Icon(
                                Icons.Filled.Star,
                                contentDescription = formatNum(star, arabic),
                                tint = if (star <= selectedStars) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
            if (rated) {
                Spacer(modifier = Modifier.height(8.dp))
                SuccessText(stringResource(R.string.buddy_rated))
            }
            if (rateError) {
                Spacer(modifier = Modifier.height(8.dp))
                ErrorText(stringResource(R.string.buddy_rate_error))
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WalkerCard(
    walker: WalkerEntity,
    arabic: Boolean,
    onMessage: () -> Unit,
    onBlock: () -> Unit
) {
    val features = AppContainer.features
    var lifetimeSteps by remember { mutableStateOf(0L) }
    LaunchedEffect(walker.id) {
        lifetimeSteps = features.lifetimeSteps(walker, System.currentTimeMillis())
    }
    val achievements = decodeStringList(walker.achievementsJson)
    val badges = decodeStringList(walker.badgesJson)

    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp)) {
            // R51/D6: a blank walker name/area (e.g. restored from a
            // hand-edited backup) must never render a blank title or a
            // leading " · " — generic "Walking buddy" title, and the area
            // segment is omitted when blank.
            val displayName = walker.name.takeIf { it.isNotBlank() }
                ?: stringResource(R.string.chat_walker_fallback)
            Text(displayName, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text(
                if (walker.area.isBlank()) {
                    stringResource(R.string.buddy_distance_away_approx, formatKm(walker.distanceKm, arabic))
                } else {
                    "${walker.area} · ${stringResource(R.string.buddy_distance_away_approx, formatKm(walker.distanceKm, arabic))}"
                }
            )
            Text(
                // R15 sweep: plurals — the lifetime step total governs;
                // toInt is safe: a lifetime total cannot reach 2^31.
                pluralStringResource(
                    R.plurals.buddy_total_walked,
                    lifetimeSteps.toInt(),
                    formatNum(lifetimeSteps, arabic),
                    formatKm(lifetimeSteps * Constants.KM_PER_STEP, arabic)
                ),
                style = MaterialTheme.typography.bodySmall
            )
            if (walker.ratingCount > 0) {
                // Profile locale, never the device locale: format with
                // Locale.US first, then convert digits for Arabic.
                // R33: toArabicDigits converts digits only, so the Latin
                // decimal point must become ٫ first — same as formatKm —
                // or Arabic renders "٤.٥" instead of "٤٫٥".
                val ratingText = "%.1f".format(Locale.US, walker.rating)
                    .let { if (arabic) toArabicDigits(it.replace('.', '٫')) else it }
                Text(
                    stringResource(
                        R.string.buddy_rating,
                        ratingText,
                        formatNum(walker.ratingCount, arabic)
                    ),
                    style = MaterialTheme.typography.bodySmall
                )
            }
            // Achievements and badges are display-only tags, not buttons:
            // they used to be tappable chips whose tap did nothing.
            if (achievements.isNotEmpty()) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    achievements.forEach { DisplayTag(it) }
                }
            }
            if (badges.isNotEmpty()) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    badges.forEach { DisplayTag(it) }
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
            // D12: both labels stay one line (maxLines=1 + Ellipsis) —
            // at an enlarged font the second button used to be squeezed
            // and its label wrapped; same class as the D50-A2-1
            // Message/Cancel row above.
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onMessage) {
                    Icon(Icons.Filled.Message, contentDescription = null)
                    Text(
                        stringResource(R.string.buddy_message),
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                OutlinedButton(onClick = onBlock) {
                    Icon(Icons.Filled.Block, contentDescription = null)
                    Text(
                        stringResource(R.string.buddy_block),
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

// ------------------------------------------------------------------ Scheduled tab

/** A plain, non-clickable tag for achievements and badges. Seed tags are
 * stored in English, so known ones are localised; anything unknown is
 * shown as stored rather than dropped. */
@Composable
private fun DisplayTag(text: String) {
    val localized = when (text) {
        "30-day streak", "streak-30" -> stringResource(R.string.tag_30_day_streak)
        "14-day streak", "streak-14" -> stringResource(R.string.tag_14_day_streak)
        "7-day streak", "streak-7" -> stringResource(R.string.tag_7_day_streak)
        "500 km walked", "km-500" -> stringResource(R.string.tag_500_km)
        "250 km walked", "km-250" -> stringResource(R.string.tag_250_km)
        "100 walks", "walks-100" -> stringResource(R.string.tag_100_walks)
        "50 walks", "walks-50" -> stringResource(R.string.tag_50_walks)
        else -> text
    }
    Text(
        text = localized,
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier
            .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(8.dp))
            .padding(horizontal = 8.dp, vertical = 4.dp)
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ScheduledTab(
    arabic: Boolean,
    area: String,
    requests: List<WalkRequestEntity>,
    routes: List<com.mashy.walkers.data.RouteEntity>,
    onRefresh: () -> Unit,
    onOpenChat: (String, Boolean, String) -> Unit,
    onStartBuddyWalk: (String, Long) -> Unit
) {
    val features = AppContainer.features
    val scope = rememberCoroutineScope()
    val context = LocalContext.current

    var date by rememberSaveable { mutableStateOf(Dates.addDays(Dates.today(), 1)) }
    var time by rememberSaveable { mutableStateOf("18:00") }
    var durationMin by rememberSaveable { mutableStateOf(45) }
    var rangeKm by rememberSaveable { mutableStateOf(Constants.DEFAULT_WALK_NOW_RANGE_KM) }
    var publishing by rememberSaveable { mutableStateOf(false) }
    // In-flight publish flag, same treatment as QuickTab's
    // sendInFlight: cleared ONLY by this composition's publish coroutine
    // (its finally), so a re-tap while the stale-clear below has already
    // cleared `publishing` cannot launch a second publish while the
    // first is still running. Saveable, so a rotation mid-publish keeps
    // the button disabled until the stale-clear reconciles it; the
    // durable backstop is createPlanned's DB-level DUPLICATE check.
    var publishInFlight by rememberSaveable { mutableStateOf(false) }
    // Start time of the current publish, for the stale-clear
    // reconciliation below — same story as QuickTab's sendStartedAt.
    var publishStartedAt by rememberSaveable { mutableStateOf(0L) }
    // Snapshot of the publish's date/time, taken at publish start
    // (A2-8): the pickers stay enabled during a publish, so the
    // stale-clear duplicate check below must read the publish's
    // values, not whatever the pickers say 8 s later. Saveable, so
    // a rotation mid-publish keeps the snapshot with the restored
    // `publishing` flag. Defaults match the live pickers.
    var publishedDate by rememberSaveable { mutableStateOf(Dates.addDays(Dates.today(), 1)) }
    var publishedTime by rememberSaveable { mutableStateOf("18:00") }
    var publishResult by rememberSaveable { mutableStateOf("") }
    // Saveable id (not the entity): rotation must not silently dismiss an
    // open confirm sheet. Resolved against the live list below.
    var cancelTargetId by rememberSaveable { mutableStateOf<Long?>(null) }
    val cancelTarget = requests.firstOrNull { it.id == cancelTargetId }
    // Saveable: a cancel error set before a rotation must survive it —
    // a plain remember used to drop the banner on rotation.
    var cancelError by rememberSaveable { mutableStateOf("") }
    // Banner nonce: see BuddyScreen — same value twice must restart the
    // 8 s auto-clear timer.
    var bannerNonce by remember { mutableStateOf(0L) }
    fun touchBanners() { bannerNonce = System.currentTimeMillis() }

    LaunchedEffect(publishResult, bannerNonce) {
        if (publishResult.isNotEmpty()) { delay(8000); publishResult = "" }
    }
    LaunchedEffect(cancelError, bannerNonce) {
        if (cancelError.isNotBlank()) { delay(8000); cancelError = "" }
    }
    // Same rotation story as the Quick tab's `sending`: this tab's scope
    // dies on rotation, so a publish in flight never completes its
    // callback here — the live requests Flow still shows the inserted
    // row. The restored flags are only ever stale: clear them after a
    // grace period so the button does not stay disabled forever. The
    // callback clears them first in the normal path.
    // The clear is NOT silent: first re-read the live requests — a
    // PLANNED row created since this publish started proves it landed,
    // so the flags just clear and the row speaks for itself. No such
    // row means the publish never resolved in this composition, so say
    // what the re-read proves instead of a generic failure: an
    // OPEN/ACCEPTED PLANNED row already held at this date/time means
    // the publish was refused as DUPLICATE and its catch never ran.
    // The duplicate mapping is guarded by isPastSlot: createPlanned
    // checks PAST_DATE before DUPLICATE, so a past slot could never
    // have thrown DUPLICATE — an OPEN row at a past slot is a stale
    // leftover, not proof of a duplicate refusal. The re-read must be
    // live (features.requestsFlow().first()): the `requests` parameter
    // is a snapshot captured when this effect launched. A failed
    // re-read counts as not landed. (A re-tap after the clear is caught
    // by createPlanned's DUPLICATE check, so no second booking can be
    // inserted — and publishInFlight, cleared here too, keeps the
    // button disabled while this composition's own publish is still
    // running past 8 s.)
    LaunchedEffect(publishing) {
        if (publishing) {
            delay(8000)
            if (!publishing) return@LaunchedEffect
            val live = try {
                if (publishStartedAt > 0L) features.requestsFlow().first() else emptyList()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                emptyList()
            }
            val isOpenOrAccepted: (WalkRequestEntity) -> Boolean = {
                it.status == RequestStatus.OPEN.name || it.status == RequestStatus.ACCEPTED.name
            }
            val landed = live.any {
                it.kind == RequestKind.PLANNED.name &&
                    it.createdAt >= publishStartedAt && isOpenOrAccepted(it)
            }
            if (!landed) {
                // A2-8: the duplicate check reads the PUBLISH's
                // snapshot, not the live pickers.
                val duplicate = !isPastSlot(publishedDate, publishedTime) && live.any {
                    it.kind == RequestKind.PLANNED.name && isOpenOrAccepted(it) &&
                        it.date == publishedDate && it.time == publishedTime
                }
                publishResult = if (duplicate) "duplicate" else "failed"
                touchBanners()
            }
            publishing = false
            publishInFlight = false
        }
    }
    // Backstop for a restored publishInFlight whose `publishing` twin
    // was already cleared before rotation (so no effect keyed on
    // `publishing` will ever fire for it): same story as QuickTab's
    // sendInFlight backstop — clear it after the grace period.
    LaunchedEffect(publishInFlight, publishing) {
        if (publishInFlight && !publishing) { delay(8000); publishInFlight = false }
    }

    val openPlanned = requests.filter { it.status == RequestStatus.OPEN.name }
    val acceptedPlanned = requests.filter { it.status == RequestStatus.ACCEPTED.name }
    val completedPlanned = requests.filter { it.status == RequestStatus.COMPLETED.name }
    // Past-requests archive, same as the Quick tab: user cancellations
    // plus auto-expired requests, with an "Expired" label on expired ones.
    val archived = requests.filter {
        it.status == RequestStatus.CANCELLED.name || it.status == RequestStatus.EXPIRED.name
    }
    var archiveExpanded by rememberSaveable { mutableStateOf(false) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = stringResource(R.string.buddy_schedule_title),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    // R51/D6: blank area (empty profile city) — omit the
                    // "Area: " line entirely rather than "Area: " with
                    // nothing after it.
                    if (area.isNotBlank()) {
                        Text("${stringResource(R.string.buddy_schedule_area)}: $area")
                        Spacer(modifier = Modifier.height(8.dp))
                    }
                    // R50: stacked full-width buttons, not a Row —
                    // same vertical-crush fix as the Quick tab fallback
                    // pair.
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = {
                                showDatePicker(context, date) { date = it }
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                "${stringResource(R.string.buddy_schedule_date)}: ${formatDisplayDate(date, arabic)}",
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        OutlinedButton(
                            onClick = {
                                showTimePicker(context, time) { time = it }
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                "${stringResource(R.string.buddy_schedule_time)}: ${formatDisplayTime(time, arabic)}",
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(stringResource(R.string.buddy_schedule_duration))
                    // R50: FlowRow, not Row — same vertical-crush fix
                    // as the Quick tab duration chips.
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(30, 45, 60).forEach { mins ->
                            FilterChip(
                                selected = durationMin == mins,
                                onClick = { durationMin = mins },
                                label = {
                                    Text(
                                        pluralStringResource(R.plurals.buddy_duration_min, mins, formatNum(mins, arabic)),
                                        maxLines = 1,
                                        softWrap = false,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(stringResource(R.string.buddy_range_approx))
                    // R50: FlowRow, not Row — same vertical-crush fix
                    // as the Quick tab range chips.
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Constants.WALK_NOW_RANGES.forEach { km ->
                            FilterChip(
                                selected = rangeKm == km,
                                onClick = { rangeKm = km },
                                label = {
                                    Text(
                                        stringResource(R.string.buddy_range_km_approx, formatNum(km, arabic)),
                                        maxLines = 1,
                                        softWrap = false,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(12.dp))
                    Button(
                        onClick = {
                            // Synchronous check-and-set, before launching:
                            // setting the flag inside the coroutine let
                            // two taps in the same frame both launch.
                            // `publishing` alone is not enough: the 8 s
                            // stale-clear above clears it while this
                            // coroutine may still be running, so
                            // publishInFlight — cleared only by the
                            // coroutine's finally (or the stale-clear)
                            // — is the real in-flight guard, same as
                            // QuickTab's sendInFlight. A re-tap after
                            // both flags clear is caught by
                            // createPlanned's DUPLICATE check.
                            if (publishing || publishInFlight) return@Button
                            publishing = true
                            publishInFlight = true
                            publishStartedAt = System.currentTimeMillis()
                            // A2-8: snapshot the publish's date/time now.
                            // B-3 (round 15): capture all four picker
                            // values into locals FIRST and snapshot the
                            // same locals — the launch below must publish
                            // with the tapped values, not whatever the
                            // live pickers say when the coroutine starts.
                            val publishDate = date
                            val publishTime = time
                            val publishDurationMin = durationMin
                            val publishRangeKm = rangeKm
                            publishedDate = publishDate
                            publishedTime = publishTime
                            publishResult = ""
                            scope.launch {
                                try {
                                    features.createPlanned(publishDate, publishTime, publishDurationMin, publishRangeKm, context)
                                    publishResult = "ok"
                                    onRefresh()
                                } catch (e: IllegalArgumentException) {
                                    publishResult = when (e.message) {
                                        "PAST_DATE" -> "past"
                                        "DUPLICATE" -> "duplicate"
                                        else -> "failed"
                                    }
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (e: Exception) {
                                    publishResult = "failed"
                                } finally {
                                    publishing = false
                                    publishInFlight = false
                                    touchBanners()
                                }
                            }
                        },
                        enabled = !publishing && !publishInFlight,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            if (publishing || publishInFlight) stringResource(R.string.buddy_publishing)
                            else stringResource(R.string.buddy_publish)
                        )
                    }
                    if (publishResult == "ok") SuccessText(stringResource(R.string.buddy_published))
                    if (publishResult == "past") ErrorText(stringResource(R.string.buddy_past_date))
                    if (publishResult == "duplicate") ErrorText(stringResource(R.string.buddy_duplicate))
                    if (publishResult == "failed") ErrorText(stringResource(R.string.buddy_publish_error))
                }
            }
        }

        if (acceptedPlanned.isNotEmpty() || openPlanned.isNotEmpty() || completedPlanned.isNotEmpty()) {
            item {
                Text(
                    text = stringResource(R.string.buddy_scheduled_list),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
            }
        }
        if (cancelError.isNotBlank()) {
            item {
                ErrorText(
                    when (cancelError) {
                        "not_found" -> stringResource(R.string.buddy_cancel_not_found)
                        "already_terminal" -> stringResource(R.string.buddy_cancel_already_terminal)
                        "already_completed" -> stringResource(R.string.buddy_cancel_already_completed)
                        else -> stringResource(R.string.dt2_buddy_cancel_error)
                    }
                )
            }
        }
        // Accepted scheduled walks get the same Message / Start / Cancel
        // panel as accepted Walk Now requests — previously they only had
        // Cancel, so an accepted walk was a dead end.
        items(acceptedPlanned, key = { it.id }) { req ->
            AcceptedRequestCard(
                request = req,
                arabic = arabic,
                routes = routes,
                onMessage = { walkerId, name -> onOpenChat(walkerId, false, name) },
                onStartWalk = { walkerId -> onStartBuddyWalk(walkerId, req.id) },
                onCancel = { cancelTargetId = req.id }
            )
        }
        if (completedPlanned.isNotEmpty()) {
            item {
                Text(
                    text = stringResource(R.string.buddy_done_list),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
            }
            items(completedPlanned, key = { it.id }) { req ->
                CompletedRequestCard(request = req, arabic = arabic)
            }
        }
        items(openPlanned, key = { it.id }) { req ->
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        requestDateLine(req.date, req.time, req.area, arabic),
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        pluralStringResource(R.plurals.buddy_duration_min, req.durationMin, formatNum(req.durationMin, arabic)),
                        style = MaterialTheme.typography.bodySmall
                    )
                    Text(stringResource(R.string.buddy_waiting))
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedButton(onClick = { cancelTargetId = req.id }) {
                        Text(stringResource(R.string.buddy_cancel_request))
                    }
                }
            }
        }

        // Past-requests archive (cancelled + expired, collapsed) — same
        // section as the Quick tab. Capped at the latest 50 with a note
        // when there are more.
        if (archived.isNotEmpty()) {
            item {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = stringResource(R.string.buddy_archive_title),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.weight(1f)
                            )
                            IconButton(onClick = { archiveExpanded = !archiveExpanded }) {
                                Icon(
                                    if (archiveExpanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                                    contentDescription = null
                                )
                            }
                        }
                        if (archiveExpanded) {
                            archived.take(ARCHIVE_PAGE_SIZE).forEach { req ->
                                // Expired rows are labelled so they are not
                                // confused with user-cancelled ones.
                                val statusLabel = if (req.status == RequestStatus.EXPIRED.name) {
                                    " · ${stringResource(R.string.ch_expired)}"
                                } else ""
                                Text("${requestDateLine(req.date, req.time, req.area, arabic)}$statusLabel")
                            }
                            if (archived.size > ARCHIVE_PAGE_SIZE) {
                                Text(pluralStringResource(R.plurals.buddy_archive_more, ARCHIVE_PAGE_SIZE, formatNum(ARCHIVE_PAGE_SIZE, arabic)))
                            }
                        }
                    }
                }
            }
        }
    }

    cancelTarget?.let { req ->
        CancelConfirmSheet(
            request = req,
            arabic = arabic,
            scope = scope,
            onDismiss = { cancelTargetId = null },
            onDone = { cancelTargetId = null; cancelError = ""; onRefresh() },
            onError = { cancelTargetId = null; cancelError = it; touchBanners() }
        )
    }
}

// ------------------------------------------------------------------ pickers

/** Date · time line for a walk request. R51/D6: a blank area (empty
 * profile city) is omitted, never rendered as a trailing " · ". */
private fun requestDateLine(date: String, time: String, area: String, arabic: Boolean): String {
    val base = "${formatDisplayDate(date, arabic)} · ${formatDisplayTime(time, arabic)}"
    return if (area.isBlank()) base else "$base · ${area.trim()}"
}

/** Districts belong to a city; request.area is the profile city, while
 * routes and walkers are stored by district. Dokki, Haram,
 * Mohandessin, Agouza and Imbaba are in Giza, Zamalek, Shubra and
 * Mokattam are in Cairo; Fifth Settlement / Tagamoa, Rehab and Madinaty
 * are New Cairo (mapped to Cairo, like "new cairo" itself), as are the
 * new cities Obour and Shorouk. An unknown area maps to itself, so it
 * only ever matches itself — never a wrong city. Matching is
 * case-insensitive and accepts the Arabic names the onboarding hint
 * suggests (e.g. "الجيزة"), plus common unmapped districts (Faisal →
 * Giza, Maadi → Cairo). This only normalises for comparison — the
 * stored profile city is never rewritten. */
private fun cityForDistrict(area: String): String = when (area.trim().lowercase(Locale.ROOT)) {
    "dokki", "haram", "giza", "faisal", "mohandessin", "mohandeseen", "el mohandessin",
    "mohandessin district", "agouza", "imbaba", "6th october", "6th of october", "6 october",
    "october", "6th october city", "6th of october city", "6 october city", "october city",
    "zayed", "sheikh zayed", "sheikh zayed city", "zayed city", "الدقي", "الهرم", "الجيزة", "فيصل", "مهندسين",
    "المهندسين", "العجوزة", "إمبابة", "امبابة",
    "٦ أكتوبر", "6 أكتوبر", "مدينة 6 أكتوبر", "مدينة ٦ أكتوبر", "أكتوبر", "الشيخ زايد", "مدينة الشيخ زايد" -> "Giza"
    "zamalek", "cairo", "maadi", "nasr city", "heliopolis", "new cairo", "new cairo city",
    "shubra", "el shubra", "mokattam", "muqattam", "el mokattam",
    "fifth settlement", "tagamoa", "el tagamoa", "al tagamoa",
    "obour", "el obour", "shorouk", "el shorouk", "madinaty", "rehab", "el rehab",
    "الزمالك", "القاهرة", "المعادي", "مدينة نصر", "مصر الجديدة",
    "القاهرة الجديدة", "شبرا", "المقطم", "التجمع", "التجمع الخامس",
    "العبور", "مدينة العبور", "الشروق", "مدينة الشروق", "مدينتي", "الرحاب" -> "Cairo"
    else -> area.trim().lowercase(Locale.ROOT)
}

/** Mirrors Features.isPast (private there): a slot is past when its date
 * is before today, or today with a time at/before now. Used by the
 * Scheduled tab's stale-clear so a past slot is never misread as a
 * DUPLICATE — createPlanned checks PAST_DATE before DUPLICATE. */
private fun isPastSlot(date: String, time: String): Boolean {
    return try {
        val d = Dates.parse(date)
        val today = Dates.todayLocalDate()
        when {
            d.isBefore(today) -> true
            d.isAfter(today) -> false
            else -> Dates.minutesOf(time) <= Dates.minutesOf(Dates.timeOfDay(System.currentTimeMillis()))
        }
    } catch (_: Exception) {
        false
    }
}

// ND-1 (round 18): both pickers emit machine-readable ISO values
// (yyyy-MM-dd / HH:mm) that Dates.parse / Dates.minutesOf read as
// ASCII-only, so the digits must be locale-independent: Locale.US in
// both .format calls, like formatNum/formatKm already do. Without it
// an Arabic-default-locale device emits Arabic-Indic digits
// ("٢٠٢٦-١٢-٠١" / "١٨:٠٠"), misread as past / immediately expired.
private fun showDatePicker(context: Context, current: String, onPicked: (String) -> Unit) {
    val parts = current.split("-")
    val y = parts.getOrNull(0)?.toIntOrNull() ?: Calendar.getInstance().get(Calendar.YEAR)
    val m = (parts.getOrNull(1)?.toIntOrNull() ?: 1) - 1
    val d = parts.getOrNull(2)?.toIntOrNull() ?: 1
    DatePickerDialog(context, { _, year, month, day ->
        onPicked("%04d-%02d-%02d".format(Locale.US, year, month + 1, day))
    }, y, m, d).show()
}

private fun showTimePicker(context: Context, current: String, onPicked: (String) -> Unit) {
    val parts = current.split(":")
    val h = parts.getOrNull(0)?.toIntOrNull() ?: 18
    val m = parts.getOrNull(1)?.toIntOrNull() ?: 0
    TimePickerDialog(context, { _, hour, minute ->
        onPicked("%02d:%02d".format(Locale.US, hour, minute))
    }, h, m, true).show()
}
