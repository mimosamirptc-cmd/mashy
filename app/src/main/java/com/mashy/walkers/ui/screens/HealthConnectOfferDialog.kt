package com.mashy.walkers.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.mashy.walkers.AppContainer
import com.mashy.walkers.R
import com.mashy.walkers.service.HealthConnectManager
import com.mashy.walkers.service.HealthConnectManager.SyncResult
import com.mashy.walkers.ui.design.FitText
import com.mashy.walkers.ui.formatNum
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** The single Health Connect flow's app key — the same value
 * ProfileScreen links as (HEALTH_APP_KEY there). */
private const val HEALTH_APP_KEY = "Health Connect"

/**
 * Defect 2: the one-time, dismissible Health Connect offer, shown on
 * Home right after onboarding finishes (Home is where onboarding
 * lands) or on the first Home visit after a sign-in with the profile
 * already done. A full-screen Dialog (DialogProperties
 * usePlatformDefaultWidth = false + fillMaxSize), not a nav
 * destination: both trigger paths land on Home, so no Nav/MainActivity
 * change is needed, and the sign-in return flow (which must pop back
 * to its caller, e.g. a chat gate) is never interrupted.
 *
 * Never blocking, never a forced choice: "Later" (or Back) dismisses
 * it, and HomeScreen persists the shown flag in SharedPreferences, so
 * a dismissal is never nagged again. The built-in step sensor is the
 * default and always on (D13–D18) — this offer only ADDS Health
 * Connect on top of it, and there is no separate Samsung Health /
 * Health Connect choice: the one merged option, labelled
 * "Samsung Health (Health Connect)" with its sub-line, exactly as in
 * Profile.
 *
 * The Connect button runs the SAME HealthConnectManager flow as
 * Profile's Connect button: providerState branch, permissionProbe
 * branch, the permission sheet, then finishConnect() importing today's
 * total via syncTodayDetailed — with the same status mapping, the same
 * Install / Update / Retry follow-ups, and the same D11
 * leftForExternalApp ON_RESUME re-sync when the user leaves Mashy for
 * the Play Store. The only deliberate difference from Profile: there
 * is no syncNow() and no "Open Samsung Health" button here — the
 * dialog only ever links, never re-syncs an already-linked app, and
 * the Samsung hint text tells the user where to enable step sharing;
 * the full section (with both) stays in Profile as the secondary path.
 * Visibility / once-only gating lives in HomeScreen; this dialog only
 * reports dismissal through [onDismiss] and a completed link through
 * [onLinked].
 */
@Composable
fun HealthConnectOfferDialog(
    arabic: Boolean,
    onDismiss: () -> Unit,
    // B-L3 (round 2): called the moment this dialog's link state turns
    // true (see `connected` below). Home uses it to keep the dialog up
    // for its Done state in this live session; it is NOT persisted, so
    // a process-death restore never re-shows the offer.
    onLinked: () -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    // B-L2: the stored link, observed live — the authority for Done
    // (see `connected` below). Profile derives "Connected" from this
    // same flag.
    val profile by AppContainer.repository.profileFlow().collectAsState(initial = null)

    // B-L3 (round 2): all three are rememberSaveable — a rotation
    // during the permission sheet used to drop them with no status
    // shown. syncBusy is the busy guard, lastAttemptKey is the Retry
    // target, leftForExternalApp is the D11 return-trip flag.
    var syncBusy by rememberSaveable { mutableStateOf(false) }
    var syncStatus by rememberSaveable { mutableStateOf<String?>(null) }
    var lastAttemptKey by rememberSaveable { mutableStateOf<String?>(null) }
    // D11: true while Mashy is left for an external app (the Play
    // Store, the Health Connect permission sheet). ON_RESUME re-probes
    // + re-syncs only when it is still set — the permission-sheet
    // callback clears it first, so a return from the sheet never
    // double-syncs.
    var leftForExternalApp by rememberSaveable { mutableStateOf(false) }
    // B-L3 BACKSTOP (round 3): true only when this dialog instance
    // was first composed with a restored syncBusy=true AND
    // leftForExternalApp=true — i.e. process death (or recreation)
    // while the permission sheet was open. Plain remember, NOT
    // saveable, by design: it describes THIS process instance — a
    // restored busy flag has no coroutine worker left in this process
    // to clear it. A sheet trip started live later in this session
    // (connectApp sets both flags) never sets it, so the live
    // ON_RESUME path below is unchanged. Cleared once the backstop
    // has run, so it guards exactly one restored trip.
    var restoredSheetTrip by remember { mutableStateOf(false) }
    // B07: probe the provider up front (and on every resume, e.g.
    // back from the Play Store) so an unavailable Health Connect
    // is explained before any Connect tap, not discovered by one.
    var providerState by remember {
        mutableStateOf(HealthConnectManager.providerState(context))
    }

    // B-L3: a restored busy flag with no worker left to clear it would
    // stick the dialog on "Syncing…" with every button disabled. A
    // rotation keeps a real completion path (the permission-sheet
    // callback, or the ON_RESUME re-sync guarded by
    // leftForExternalApp); a restored busy flag with no external-app
    // trip pending has none, so it is released on first composition.
    // The last status text is saveable too, so the user still sees
    // what happened and Connect stays the retry.
    LaunchedEffect(Unit) {
        // BACKSTOP (round 3): capture the restored-trip case BEFORE
        // the release below — the release only fires when no trip is
        // pending, so this is the only place the restored
        // syncBusy=true + leftForExternalApp=true combination can be
        // observed. The ON_RESUME backstop below keys on it.
        restoredSheetTrip = syncBusy && leftForExternalApp
        if (syncBusy && !leftForExternalApp) syncBusy = false
    }

    // Runs after the Steps permission is granted: import today's total
    // FIRST and report exactly what happened. The link itself
    // (healthConnected / healthApp / last sync) is written by
    // syncTodayDetailed — there is no step-source switch any more
    // (D17: Built-in is always on; Health Connect adds on top of it).
    // Same mapping as ProfileScreen.finishConnect.
    suspend fun finishConnect() {
        syncBusy = true
        try {
            val result = HealthConnectManager.syncTodayDetailed(context, HEALTH_APP_KEY)
            val outcome = when (result) {
                is SyncResult.Added -> "added:${result.steps}"
                is SyncResult.Corrected -> "corrected:${result.steps}"
                SyncResult.NoNewSteps -> "none"
                SyncResult.Unavailable -> "hc_unsupported"
                SyncResult.NotInstalled -> "hc_not_installed"
                SyncResult.UpdateRequired -> "hc_update_required"
                SyncResult.Unreachable -> "hc_unreachable"
                SyncResult.NoPermission -> "denied"
                SyncResult.Failed -> "failed"
            }
            syncStatus = outcome
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            syncStatus = "failed"
        } finally {
            syncBusy = false
        }
    }

    // Health Connect permission sheet. This is what the old code never
    // did: it called syncToday() directly, which silently returns 0
    // without the permission — so every Connect tap looked dead.
    val healthPermissionLauncher = rememberLauncherForActivityResult(
        HealthConnectManager.permissionContract()
    ) { granted ->
        // D11: the sheet's own callback finishes the link, so it clears
        // the external-app flag — the ON_RESUME re-sync below must not
        // run a second sync over this result.
        leftForExternalApp = false
        if (lastAttemptKey == null) {
            syncBusy = false
            return@rememberLauncherForActivityResult
        }
        if (HealthConnectManager.hasStepsPermission(granted)) {
            scope.launch { finishConnect() }
        } else {
            syncBusy = false
            syncStatus = "denied"
        }
    }

    fun connectApp() {
        // Synchronous busy guard: syncBusy is set synchronously below
        // but never CHECKED — a second tap before recomposition
        // launched a second permission-launcher call. (finishConnect
        // manages syncBusy itself once the launcher hands off.)
        if (syncBusy) return
        lastAttemptKey = HEALTH_APP_KEY
        syncBusy = true
        scope.launch {
            var handedOff = false
            try {
                // D4 (round 51): branch on the resolved providerState,
                // never on the raw SDK status — the raw value cannot
                // separate "not installed" from "installed but too old".
                when (HealthConnectManager.providerState(context)) {
                    HealthConnectManager.ProviderState.AVAILABLE -> { /* proceed */ }
                    HealthConnectManager.ProviderState.UPDATE_REQUIRED -> {
                        syncStatus = "hc_update_required"
                        return@launch
                    }
                    HealthConnectManager.ProviderState.NOT_INSTALLED -> {
                        syncStatus = "hc_not_installed"
                        return@launch
                    }
                    HealthConnectManager.ProviderState.UNSUPPORTED -> {
                        syncStatus = "hc_unsupported"
                        return@launch
                    }
                }
                // D4 (round 51, case (b)): probe, do not boolean-check —
                // an unreachable provider shows "could not reach it"
                // instead of launching a permission sheet that cannot open.
                when (HealthConnectManager.permissionProbe(context)) {
                    HealthConnectManager.PermissionProbe.Granted -> {
                        finishConnect()
                        return@launch
                    }
                    HealthConnectManager.PermissionProbe.NotGranted -> { /* fall through to the sheet */ }
                    HealthConnectManager.PermissionProbe.ProviderBroken -> {
                        syncStatus = "hc_unreachable"
                        return@launch
                    }
                }
                // No permission yet: ask the user through Health Connect.
                // The launcher callback above finishes the link.
                // D11: leaving Mashy for the sheet — the return
                // re-sync below must not double-sync over the callback.
                leftForExternalApp = true
                healthPermissionLauncher.launch(HealthConnectManager.requiredPermissions())
                handedOff = true
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                syncStatus = "failed"
                // The permission sheet never launched: clear the flag so
                // the next unrelated ON_RESUME does not fire a spurious
                // refreshAfterExternalReturn().
                leftForExternalApp = false
            } finally {
                // finishConnect manages syncBusy itself; the launcher callback
                // resolves it after the user answers the permission sheet.
                if (!handedOff) syncBusy = false
            }
        }
    }

    // D11: verifiable re-sync on return. The user leaves Mashy for the
    // Play Store (to install / update Health Connect) and comes back —
    // the link result must be visible on return, not silent. Re-probes
    // providerState + permission, then finishes the link if permission
    // is now granted; every branch reports through syncStatus. Never
    // auto-relaunches the permission sheet: coming back without
    // granting is reported as "denied" and the Connect button is the
    // retry. Unlike Profile, there is no syncNow() here: this dialog
    // only ever links, so a granted permission always finishes the
    // link — a re-sync of an already-linked app is Profile's job.
    fun refreshAfterExternalReturn() {
        if (syncBusy) return
        // B-L3 HARDENING (round 4): claim the busy flag synchronously,
        // before the coroutine is even dispatched — otherwise a Connect
        // tap landing between this call and finishConnect() starting
        // could pass connectApp's guard and start a second flow. The
        // finally below is the release, and it is REQUIRED, not
        // belt-and-braces: the three early-return branches
        // (UPDATE_REQUIRED / NOT_INSTALLED / UNSUPPORTED) never call
        // finishConnect(), so without it the flag would stick true and
        // wedge the dialog on "Syncing…". finishConnect() manages the
        // flag itself on the Granted path; the outer finally
        // re-clearing it afterwards is idempotent. A return@launch
        // still runs the finally, and a cancellation rethrows through
        // it, so every exit releases the flag.
        syncBusy = true
        scope.launch {
            try {
                when (HealthConnectManager.providerState(context)) {
                    HealthConnectManager.ProviderState.AVAILABLE -> { /* proceed */ }
                    HealthConnectManager.ProviderState.UPDATE_REQUIRED -> {
                        syncStatus = "hc_update_required"
                        return@launch
                    }
                    HealthConnectManager.ProviderState.NOT_INSTALLED -> {
                        syncStatus = "hc_not_installed"
                        return@launch
                    }
                    HealthConnectManager.ProviderState.UNSUPPORTED -> {
                        syncStatus = "hc_unsupported"
                        return@launch
                    }
                }
                when (HealthConnectManager.permissionProbe(context)) {
                    HealthConnectManager.PermissionProbe.Granted -> {
                        finishConnect()
                    }
                    HealthConnectManager.PermissionProbe.NotGranted -> {
                        syncStatus = "denied"
                    }
                    HealthConnectManager.PermissionProbe.ProviderBroken -> {
                        syncStatus = "hc_unreachable"
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                syncStatus = "failed"
            } finally {
                syncBusy = false
            }
        }
    }

    // D11: ON_RESUME re-sync, guarded by leftForExternalApp. The
    // 300 ms grace lets the permission-sheet callback — which clears
    // the flag and finishes the link itself — land first, so a return
    // from the sheet never double-syncs and overwrites its own
    // "Added: N" with a second sync's "no new steps".
    //
    // B-L3 BACKSTOP (round 3): process death while the permission
    // sheet is open restores syncBusy=true AND leftForExternalApp=true,
    // and refreshAfterExternalReturn() returns immediately while
    // syncBusy is true — so without this, the re-sync below would
    // clear the flag and do nothing, leaving the dialog stuck on
    // "Syncing…" with every button disabled and Back blocked, if the
    // sheet's pending result is ever lost (the ActivityResultRegistry
    // is supposed to deliver it to the recreated activity, but there
    // is no worker left in this process to clear syncBusy if it does
    // not). When the trip is a restored one (restoredSheetTrip), the
    // re-sync therefore waits a further 2,000 ms grace — 2.3 s after
    // resume in total — and re-checks the flag before releasing
    // anything. The grace is deliberately far longer than the 300 ms
    // callback-ordering grace above: a pending result is dispatched
    // with the resume itself, so one that was going to arrive has
    // arrived well inside 2.3 s; the wait is still short (a user
    // returning from the sheet sees at most ~2.3 s of "Syncing…"
    // before the dialog either completes the link or frees Connect
    // again) and far below the 10 s stall guard used elsewhere.
    //
    // Why the release cannot interrupt a genuinely in-flight sync:
    // a live finishConnect() in this process can only start from the
    // permission-sheet callback (which clears leftForExternalApp
    // FIRST, before launching it), from connectApp's Granted-probe
    // path (which never sets leftForExternalApp), or from
    // refreshAfterExternalReturn() itself (which only runs after the
    // flag is cleared) — so any live sync implies the flag is
    // already false. A restored syncBusy, by contrast, has no worker
    // at all: the coroutine that set it died with the old process,
    // and its only remaining completion path was the launcher
    // callback, which would have cleared the flag. So
    // leftForExternalApp still true after the grace proves both that
    // the callback never fired and that no sync is running, and the
    // re-check after the delay — not the delay alone — is the guard.
    // Releasing then lets refreshAfterExternalReturn() run for real:
    // it re-probes provider + permission and reports honestly (a
    // granted permission still finishes the link; otherwise
    // "denied"), instead of inventing a status for a lost result.
    // The live path (restoredSheetTrip false) is byte-for-byte the
    // round-2 behaviour: 300 ms, clear the flag, re-sync.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        providerState = HealthConnectManager.providerState(context)
        if (leftForExternalApp) {
            scope.launch {
                delay(300)
                if (!leftForExternalApp) return@launch
                if (syncBusy && restoredSheetTrip) {
                    delay(2000)
                    // Re-check: the callback may have landed during
                    // the grace — if it did it cleared the flag and
                    // either launched finishConnect (a genuine sync,
                    // which must not be released) or cleared syncBusy
                    // itself, so there is nothing to release.
                    if (!leftForExternalApp) return@launch
                    leftForExternalApp = false
                    syncBusy = false
                    restoredSheetTrip = false
                    refreshAfterExternalReturn()
                    return@launch
                }
                leftForExternalApp = false
                refreshAfterExternalReturn()
            }
        }
    }

    // A successful link shows Done instead of Connect, so the user sees
    // the sync result before dismissing. B-L2 (round 2): the LINK is
    // the authority, not the status string. syncTodayDetailed returns
    // NoNewSteps BEFORE any import during a live walk
    // (HealthConnectManager: the mid-walk skip), so no link is written
    // — yet "none" used to count as connected, showing Done, persisting
    // the offer as shown, and never re-offering. Profile derives
    // "Connected" from profile.healthConnected (ProfileScreen), and so
    // does this dialog: "added:" proves a link was written by this run
    // (healthSync writes healthConnected = true whenever it runs), and
    // the stored flag covers the already-linked, up-to-date case. A
    // "none" with no stored link (the mid-walk skip) keeps the shared
    // no-new-steps line and Connect as the retry — never Done. The
    // "none" line itself is unchanged and shared with Profile: it
    // claims only "no new steps", never a link.
    val linked = profile?.healthConnected == true
    val connected = syncStatus?.startsWith("added:") == true ||
        syncStatus?.startsWith("corrected:") == true || linked
    // D11 silent fix: "denied" is NOT an error display — it renders
    // no status text and no error colour (see the syncText when
    // below); the Connect / Retry button is the only affordance.
    val isError = syncStatus == "failed" ||
        syncStatus == "hc_not_installed" || syncStatus == "hc_unavailable" ||
        syncStatus == "hc_update_required" || syncStatus == "hc_unsupported" ||
        syncStatus == "hc_unreachable"
    // B07: unavailable = explain + Install/Update + Later only.
    // No Connect and no Retry competing with Install: connecting
    // cannot work until the provider exists / is updated, and
    // returning from the Play Store re-probes automatically.
    // A status from a connect attempt wins over the probe (it is
    // the fresher fact); UNSUPPORTED offers no Install (honest:
    // there is nothing installable), just the explanation + Later.
    val unavailableKind: HealthConnectManager.ProviderState? =
        if (connected) null else when {
            syncStatus == "hc_not_installed" ||
                syncStatus == "hc_unavailable" ->
                HealthConnectManager.ProviderState.NOT_INSTALLED
            syncStatus == "hc_update_required" ->
                HealthConnectManager.ProviderState.UPDATE_REQUIRED
            syncStatus == "hc_unsupported" ->
                HealthConnectManager.ProviderState.UNSUPPORTED
            providerState != HealthConnectManager.ProviderState.AVAILABLE ->
                providerState
            else -> null
        }

    // B-L3: tell Home the moment this dialog's link lands, so Home can
    // keep the dialog up for its Done state in this live session (see
    // HomeScreen's render gate). Fires once per false→true transition
    // in practice: the dialog only renders while unlinked, so
    // connected starts false here.
    LaunchedEffect(connected) {
        if (connected) onLinked()
    }

    // B-L1 (round 2): genuinely full-screen — a Dialog with
    // usePlatformDefaultWidth = false filling the whole window, not a
    // centred AlertDialog. The name in the file/KDoc ("full-screen
    // offer") finally matches what renders: a prominent post-sign-in
    // offer flow, scrollable so small screens / large fonts still
    // reach the buttons.
    Dialog(
        // Never dismissible mid-flow: a Back press while the
        // permission sheet is open (or a sync is running) must not
        // strand the connect attempt with no UI to report into.
        // (A full-screen dialog has no outside tap to dismiss.)
        onDismissRequest = { if (!syncBusy) onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.background
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(24.dp)
            ) {
                // B06: FitText shrinks the long bilingual title to
                // one line (D12) instead of ellipsising it.
                FitText(
                    text = stringResource(R.string.prof_hc_merged_label),
                    style = MaterialTheme.typography.headlineMedium.copy(
                        fontWeight = FontWeight.Bold
                    ),
                    minScale = 0.55f,
                    textAlign = androidx.compose.ui.text.style
                        .TextAlign.Start,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(16.dp))
                if (unavailableKind != null) {
                    // B07: one plain explanation (Egyptian Arabic)
                    // replaces the connect pitch + Samsung hint,
                    // which cannot be acted on yet.
                    Text(
                        text = stringResource(
                            when (unavailableKind) {
                                HealthConnectManager.ProviderState
                                    .UPDATE_REQUIRED ->
                                    R.string.qa_hc_update_explain
                                HealthConnectManager.ProviderState
                                    .UNSUPPORTED ->
                                    R.string.qa_hc_unsupported_explain
                                else -> R.string.qa_hc_not_installed_explain
                            }
                        ),
                        style = MaterialTheme.typography.bodyMedium
                    )
                } else {
                    Text(
                        text = stringResource(R.string.qa_hc_merged_note),
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = stringResource(R.string.hc_offer_body),
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = stringResource(R.string.qa_hc_samsung_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                syncStatus?.let { status ->
                    // Unknown / empty status renders nothing at all:
                    // the retry blocks below only match known statuses.
                    val syncText = when {
                        status.startsWith("added:") -> {
                            // R15 sweep: plurals — the added-steps count
                            // governs.
                            val addedSteps =
                                status.removePrefix("added:").toLongOrNull() ?: 0L
                            pluralStringResource(
                                R.plurals.prof_synced_fmt,
                                addedSteps.toInt(),
                                formatNum(addedSteps, arabic)
                            )
                        }
                        status.startsWith("corrected:") -> {
                            val correctedSteps =
                                status.removePrefix("corrected:")
                                    .toLongOrNull() ?: 0L
                            pluralStringResource(
                                R.plurals.prof_sync_corrected_fmt,
                                correctedSteps.toInt(),
                                formatNum(correctedSteps, arabic)
                            )
                        }
                        status == "none" -> stringResource(R.string.prof_sync_no_new)
                        status == "failed" -> stringResource(R.string.prof_sync_failed)
                        // D11 silent fix: "denied" has no branch here —
                        // it falls through to else -> null, so no status
                        // text (and no Spacer / Text) is emitted at all.
                        // The internal "denied" token is unchanged, and
                        // the Retry button branch below still matches it.
                        // D4 (round 51): same legacy alias as Profile —
                        // "hc_unavailable" is only ever a pre-round-51
                        // saved value now; it renders as not-installed
                        // + Install.
                        // B07: unavailable statuses render nothing
                        // here — the explanation above already says
                        // it once, in Egyptian Arabic.
                        status == "hc_not_installed" ||
                            status == "hc_unavailable" ||
                            status == "hc_update_required" ||
                            status == "hc_unsupported" -> null
                        status == "hc_unreachable" ->
                            stringResource(R.string.prof_hc_unreachable)
                        else -> null
                    }
                    if (syncText != null) {
                        Spacer(modifier = Modifier.height(12.dp))
                        Text(
                            syncText,
                            color = if (isError) MaterialTheme.colorScheme.error
                            else MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
                if (unavailableKind ==
                    HealthConnectManager.ProviderState.NOT_INSTALLED ||
                    unavailableKind ==
                    HealthConnectManager.ProviderState.UPDATE_REQUIRED
                ) {
                    Spacer(modifier = Modifier.height(24.dp))
                    // B07: Install/Update is THE primary action here
                    // (full-width 56dp); no Retry, no Connect below.
                    Button(
                        enabled = !syncBusy,
                        // D11: leaving Mashy for the Play Store — the
                        // return re-sync re-probes and reports the link
                        // result. The flag is set only if the Play Store
                        // (or fallback browser) actually opened.
                        onClick = {
                            leftForExternalApp =
                                HealthConnectManager.openHealthConnectInPlayStore(context)
                        },
                        modifier = Modifier.fillMaxWidth().height(56.dp)
                    ) {
                        FitText(
                            text = stringResource(
                                if (unavailableKind ==
                                    HealthConnectManager.ProviderState
                                        .UPDATE_REQUIRED
                                ) R.string.prof_hc_update
                                else R.string.prof_hc_install
                            ),
                            style = MaterialTheme.typography.labelLarge,
                            minScale = 0.6f
                        )
                    }
                } else if (syncStatus == "denied" || syncStatus == "failed" ||
                    syncStatus == "hc_unreachable"
                ) {
                    Spacer(modifier = Modifier.height(12.dp))
                    OutlinedButton(
                        enabled = lastAttemptKey != null && !syncBusy,
                        onClick = { connectApp() }
                    ) {
                        FitText(
                            text = stringResource(R.string.common_retry),
                            style = MaterialTheme.typography.labelLarge,
                            minScale = 0.6f
                        )
                    }
                }
                if (connected) {
                    Spacer(modifier = Modifier.height(24.dp))
                    Button(
                        onClick = onDismiss,
                        modifier = Modifier.fillMaxWidth().height(56.dp)
                    ) {
                        FitText(
                            text = stringResource(R.string.common_done),
                            style = MaterialTheme.typography.labelLarge,
                            minScale = 0.6f
                        )
                    }
                } else {
                    if (unavailableKind == null) {
                        Spacer(modifier = Modifier.height(24.dp))
                        // Defect 8: full-width 56dp primary, like
                        // Home's — Connect (or "Syncing…" while busy).
                        // B07: hidden entirely when unavailable, so
                        // Install above is the only way forward.
                        Button(
                            enabled = !syncBusy,
                            onClick = { connectApp() },
                            modifier = Modifier.fillMaxWidth().height(56.dp)
                        ) {
                            FitText(
                                text = if (syncBusy) {
                                    stringResource(R.string.prof_syncing)
                                } else {
                                    stringResource(R.string.prof_connect_short)
                                },
                                style = MaterialTheme.typography.labelLarge,
                                minScale = 0.6f
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    TextButton(
                        enabled = !syncBusy,
                        onClick = onDismiss,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        FitText(
                            text = stringResource(R.string.later),
                            style = MaterialTheme.typography.labelLarge,
                            minScale = 0.6f
                        )
                    }
                }
            }
        }
    }
}
