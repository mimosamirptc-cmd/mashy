package com.mashy.walkers.ui.screens

import android.content.Intent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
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
import com.mashy.walkers.data.DetectedWorkoutEntity
import com.mashy.walkers.data.HealthMath
import com.mashy.walkers.data.WalkEntity
import com.mashy.walkers.data.WalkKind
import com.mashy.walkers.ui.navigation.Routes
import com.mashy.walkers.ui.ConfirmSheet
import com.mashy.walkers.ui.ErrorText
import com.mashy.walkers.ui.MashyCard
import com.mashy.walkers.ui.MashyCardGap
import com.mashy.walkers.ui.MashyCardPadding
import com.mashy.walkers.ui.MashyCardShape
import com.mashy.walkers.ui.MashyScreenSidePadding
import com.mashy.walkers.ui.RouteMap
import com.mashy.walkers.ui.SectionTitle
import com.mashy.walkers.ui.SuccessText
import com.mashy.walkers.ui.formatDisplayDate
import com.mashy.walkers.ui.formatKcal
import com.mashy.walkers.ui.formatKm
import com.mashy.walkers.ui.formatNum
import com.mashy.walkers.ui.formatPace
import com.mashy.walkers.ui.toArabicDigits
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.cos
import kotlin.math.roundToInt

private const val PAGE_SIZE = 20

/**
 * Full walk history (paginated, Load more). Each walk shows its date, steps,
 * duration and distance (GPS km when present, otherwise the estimate), plus
 * a route mini-map: the GPS polyline drawn on a Canvas, normalised to the
 * canvas. Fewer than 2 points shows "No GPS track for this walk".
 *
 * Each row also has Share (H5: Android share sheet with the walk stats)
 * and Delete (L3: repository.deleteWalk, after a confirm sheet).
 */
@Composable
fun HistoryScreen(navController: NavController) {
    val repository = AppContainer.repository
    val scope = rememberCoroutineScope()
    val profile by repository.profileFlow().collectAsState(initial = null)
    val arabic = profile?.language == "ar"

    var walks by remember { mutableStateOf<List<WalkEntity>>(emptyList()) }
    var offset by remember { mutableIntStateOf(0) }
    var hasMore by remember { mutableStateOf(true) }
    var loading by remember { mutableStateOf(false) }
    // Load generation token: each load captures the generation it
    // started under; only the current generation may write its result
    // or clear `loading`. The delete timeout below bumps it when it
    // declares a hung load stale, so the stale load's writes are
    // discarded instead of resurrecting a deleted walk.
    var loadGen by remember { mutableIntStateOf(0) }
    var loaded by remember { mutableStateOf(false) }
    var loadError by remember { mutableStateOf(false) }
    var deleteWalk by remember { mutableStateOf<WalkEntity?>(null) }
    // Phase 2, workout detection: pending suggestions (DetectedWorkout
    // rows), loaded separately from the walk list below — a failed
    // suggestions load shows nothing, it never blocks history.
    var pending by remember { mutableStateOf<List<DetectedWorkoutEntity>>(emptyList()) }
    // The suggestion whose Discard is awaiting confirm (ConfirmSheet
    // below, the screen's existing confirm pattern).
    var discardSuggestion by remember { mutableStateOf<DetectedWorkoutEntity?>(null) }
    // Per-suggestion save/discard state, same SET shapes as the
    // delete sets above (one owner per id, never a shared boolean):
    // saving / saved / save-error, and discarding / discard-error.
    val savingSuggestionIds = remember { mutableStateOf(setOf<Long>()) }
    val savedSuggestionIds = remember { mutableStateOf(setOf<Long>()) }
    val saveErrorSuggestionIds = remember { mutableStateOf(setOf<Long>()) }
    val discardingSuggestionIds = remember { mutableStateOf(setOf<Long>()) }
    val discardErrorSuggestionIds = remember { mutableStateOf(setOf<Long>()) }
    // A3-D3: walks whose delete failed: a SET of walk ids, not a
    // single boolean + owner id (same shape as deletingWalkIds and
    // CommunityScreen's postDeleteErrorIds) — with one owner, a second
    // failed delete overwrote the first, hiding it, and a later success
    // could clear an error it did not own. Each failed row shows its
    // own error + Retry (A3-D4) until its own delete succeeds.
    val deleteErrorWalkIds = remember { mutableStateOf(setOf<Long>()) }
    fun setDeleteError(walkId: Long) {
        deleteErrorWalkIds.value += walkId
    }
    fun clearDeleteErrorIfOwnedBy(walkId: Long) {
        deleteErrorWalkIds.value -= walkId
    }
    // Deletes have their own in-flight flag, separate from `loading`:
    // a delete holds `loading` too (so no load starts mid-delete), so
    // a second delete waiting on `loading` could not tell a slow
    // first delete from a hung load — after ~5 s it declared the
    // delete hung (deleteError, loadGen bump, loading reset) even
    // though the first delete then succeeded. The second delete now
    // waits on this flag first, and the load wait below only ever
    // sees a genuine load.
    var deleteInFlight by remember { mutableStateOf(false) }
    // L-19 / N1: walks currently being deleted: a SET, not a single
    // id (same shape as ChallengesScreen's deletingChallengeIds and
    // CommunityScreen's deletingPostIds) — with one id, a second
    // delete overwrote the first, and the first delete's finally
    // cleared the flag while the second delete was still running,
    // undimming its row and re-enabling its Delete button mid-delete.
    // Each row is dimmed with a spinner and its Delete disabled while
    // its delete runs; other rows stay usable.
    val deletingWalkIds = remember { mutableStateOf(setOf<Long>()) }

    fun load(reset: Boolean) {
        // Busy guard: a double-tap must not start two loads at the same
        // offset. loading is set synchronously here (not inside the
        // coroutine) so the second tap sees it; the buttons also disable
        // while loading.
        if (loading) return
        loading = true
        val gen = loadGen + 1
        loadGen = gen
        scope.launch {
            try {
                val at = if (reset) 0 else offset
                // Fetch one row past the page (PAGE_SIZE + 1): hasMore is
                // true only when a further row actually exists, so the
                // Load-more button never appears for an exact multiple of
                // PAGE_SIZE and can never be a dead tap.
                val fetched = repository.walksPage(PAGE_SIZE + 1, at)
                val page = fetched.take(PAGE_SIZE)
                // Generation guard: a load declared stale by the delete
                // timeout must not write anything — its rows predate a
                // delete (or a newer load) and would resurrect a deleted
                // walk on screen.
                if (loadGen == gen) {
                    walks = if (reset) page else walks + page
                    // Offset is derived from the list just written, atomically
                    // with it: if a delete landed between the fetch and this
                    // write, the offset still matches the list on screen, so
                    // the next page neither skips nor re-fetches a row.
                    offset = walks.size
                    hasMore = fetched.size > PAGE_SIZE
                    loaded = true
                    loadError = false
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (loadGen == gen) loadError = true
            } finally {
                // Only the current generation may clear the guard: a
                // stale load's finally must not clear `loading` while a
                // newer load (started after the timeout) is running.
                if (loadGen == gen) loading = false
            }
        }
    }

    // The delete attempt, shared by the confirm sheet and the inline
    // Retry on a failed row (A3-D4): Retry re-runs exactly this, so it
    // needs no second Delete tap + confirm — the user already confirmed
    // this walk's delete once.
    fun deleteWalkNow(walk: WalkEntity) {
        // Synchronous guard (M-10 shape, mirroring deleteChallengeNow /
        // deletePostNow): the contains check + synchronous add run
        // BEFORE the launch, so a same-frame second tap returns before
        // launching a second delete for the same walk. Marking the row
        // deleting here (L-19) dims it and disables its Delete at once.
        if (walk.id in deletingWalkIds.value) return
        deletingWalkIds.value += walk.id
        scope.launch {
            try {
                // Serialised against other deletes FIRST: a delete
                // holds `loading` too (see below), so waiting on
                // `loading` here would mistake a slow first delete
                // for a hung load. Wait on the delete flag instead.
                // A3-D7: UNBOUNDED, and it sets no error on timeout —
                // there is no timeout. The old ~5 s bound called
                // setDeleteError for a delete that had never run: if
                // the first delete was merely slow (>5 s) the user
                // saw a failure for a delete never attempted. This
                // wait now just keeps waiting silently until the
                // first delete finishes (its finally always clears
                // the flag; delay is cancellable, so a cancelled
                // scope still ends the wait). "Never ran" is not a
                // failure — only a delete that actually ran and
                // failed (below) shows an error.
                while (deleteInFlight) {
                    delay(50)
                }
                // Serialised against loads: wait for any in-flight
                // load to finish, then hold `loading` for the delete
                // itself so load()'s busy guard blocks a new load
                // starting mid-delete. Without this, a load's offset
                // write could overwrite the delete's offset update
                // and the next page would skip one row.
                // Bounded wait (~5 s): a load that never finishes
                // must not hang the delete silently with the confirm
                // sheet already dismissed. On timeout the hung load
                // is unstuck (loadGen bump, loading reset — its
                // writes are discarded by the generation guard) and
                // the delete then RUNS: the old code showed a delete
                // error here for a delete that had never run, same
                // A3-D7 fault as the delete wait above.
                var waitedMs = 0
                while (loading && waitedMs < 5000) {
                    delay(50)
                    waitedMs += 50
                }
                if (loading) {
                    // The list itself is loaded — only the load hung
                    // — so mark it loaded: otherwise the screen keeps
                    // reading "Loading" with nothing in flight until
                    // the user hits Retry.
                    loaded = true
                    // Bump the generation before resetting the load
                    // guard: the hung load is still in flight, and
                    // without the bump its writes (and its finally
                    // clearing `loading`) would land on top of the
                    // next load or delete. A load that genuinely
                    // never finishes would otherwise also leave
                    // loading true forever and Load-more / Retry
                    // disabled.
                    // Round 45: only unstick a genuine hung load —
                    // if a delete is in flight, the delete is the
                    // one holding `loading`, not a hung load, so do
                    // not reset it here: the delete's finally clears
                    // it, and the second wait below serialises this
                    // delete behind it. Resetting here would leave
                    // `loading` false for the remainder of the
                    // delete, letting a Load-more start mid-delete
                    // at the pre-delete offset.
                    if (!deleteInFlight) {
                        loadGen++
                        loading = false
                    }
                }
                // Second delete wait (round 40): a first delete may
                // have raised `deleteInFlight` while this delete was
                // in its load wait — it holds `loading`, so this
                // delete's load wait timed out against it. Without
                // this re-check the delete below would run
                // concurrently with the first one and recompute
                // `walks`/`offset` from a stale snapshot, resurrecting
                // the first delete's row on screen. Same A3-D7 shape
                // as the first wait: unbounded, no error on timeout —
                // there is no timeout — and cancellable, so a
                // cancelled scope still ends the wait. The load wait
                // above keeps its ~5 s bound for genuine loads; only
                // a delete in progress is waited on without a bound.
                // Accepted residual (round 43): a Load-more / Retry tap
                // landing in the single `delay(50)` tick between this
                // wait ending and the flag sets below can start a load
                // at the pre-delete offset and re-append the just-deleted
                // row on screen; it self-heals on the next refresh.
                // Closing it would need a different sync primitive
                // (e.g. a Mutex/Channel) instead of this polling wait.
                while (deleteInFlight) {
                    delay(50)
                }
                loading = true
                deleteInFlight = true
                try {
                    if (repository.deleteWalk(walk.id)) {
                        walks = walks.filterNot { it.id == walk.id }
                        // Recompute the offset from the list on
                        // screen: the row below the deleted one slides
                        // into its position, and the next Load-more
                        // must fetch it, not skip it.
                        offset = walks.size
                        // Scoped clear: only this delete's own error
                        // is cleared — another walk's delete error
                        // survives (A3-D3 set).
                        clearDeleteErrorIfOwnedBy(walk.id)
                    } else {
                        setDeleteError(walk.id)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    setDeleteError(walk.id)
                } finally {
                    loading = false
                    deleteInFlight = false
                }
            } finally {
                // L-19: clear only this walk's entry on every path —
                // another walk's delete is untouched.
                deletingWalkIds.value -= walk.id
            }
        }
    }

    // Phase 2, workout detection: re-read the pending suggestions.
    // No busy guard and no error banner: the suggestions stay in the
    // DB on a failed load and appear on the next visit, and history's
    // own load error already covers the screen. Every mutation below
    // is followed by its own loadPending, so the last write always
    // reflects the DB after its own mutation (same reasoning as the
    // delete waits above, without the polling: a suggestions query is
    // a single read, never a paged offset).
    fun loadPending() {
        scope.launch {
            try {
                pending = repository.pendingDetectedWorkouts()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
            }
        }
    }

    // Phase 2: save one suggestion as a finished solo walk. Saving
    // shows a spinner (buttons disabled), then the saved state
    // (green "Saved to your history.") for ~1.5 s, then the card is
    // removed and the walk list reloads — the saved walk appearing
    // in history is the proof it saved. A null walk id means the
    // suggestion is already gone (discarded elsewhere): no error,
    // just re-read so the card disappears. Any other failure shows
    // the card's own error, and Save itself is the retry.
    fun saveSuggestionNow(suggestion: DetectedWorkoutEntity) {
        if (suggestion.id in savingSuggestionIds.value) return
        savingSuggestionIds.value += suggestion.id
        scope.launch {
            try {
                saveErrorSuggestionIds.value -= suggestion.id
                val walkId = repository.saveDetectedWorkout(suggestion.id)
                if (walkId != null) {
                    savedSuggestionIds.value += suggestion.id
                    delay(1500)
                    loadPending()
                    load(reset = true)
                    savedSuggestionIds.value -= suggestion.id
                } else {
                    // Suggestion already gone — re-read, no error.
                    loadPending()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                saveErrorSuggestionIds.value += suggestion.id
            } finally {
                savingSuggestionIds.value -= suggestion.id
            }
        }
    }

    // Phase 2: discard one suggestion — deletes the suggestion row
    // ONLY, never history (repository.discardDetectedWorkout). The
    // confirm sheet (below) runs first; a failed discard shows the
    // card's own error, and the inline Retry re-attempts it directly
    // (A3-D4 shape: the user already confirmed once).
    fun discardSuggestionNow(suggestion: DetectedWorkoutEntity) {
        if (suggestion.id in discardingSuggestionIds.value) return
        discardingSuggestionIds.value += suggestion.id
        scope.launch {
            try {
                discardErrorSuggestionIds.value -= suggestion.id
                repository.discardDetectedWorkout(suggestion.id)
                loadPending()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                discardErrorSuggestionIds.value += suggestion.id
            } finally {
                discardingSuggestionIds.value -= suggestion.id
            }
        }
    }

    LaunchedEffect(Unit) { load(reset = true); loadPending() }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = MashyScreenSidePadding)
    ) {
        item {
            // Header with back — Report has one; History previously had no
            // way back except the system gesture.
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = { navController.popBackStack() }) {
                    Icon(
                        Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = stringResource(R.string.back)
                    )
                }
                Text(
                    text = stringResource(R.string.his_title),
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(bottom = 4.dp)
                )
            }
        }
        // Phase 2, workout detection: pending suggestions sit at the
        // TOP of the list content, above history. The item only exists
        // when there are pending suggestions — with none, this block
        // renders nothing at all.
        items(pending, key = { "wdt-${it.id}" }) { suggestion ->
            DetectedWorkoutCard(
                suggestion = suggestion,
                arabic = arabic,
                weightKg = profile?.weightKg ?: Constants.DEFAULT_WEIGHT_KG,
                isSaving = suggestion.id in savingSuggestionIds.value,
                saveError = suggestion.id in saveErrorSuggestionIds.value,
                isSaved = suggestion.id in savedSuggestionIds.value,
                isDiscarding = suggestion.id in discardingSuggestionIds.value,
                discardError = suggestion.id in discardErrorSuggestionIds.value,
                onSave = { saveSuggestionNow(suggestion) },
                onDiscard = { discardSuggestion = suggestion },
                // A3-D4: the user already confirmed this discard once
                // (confirm sheet), so the inline Retry re-attempts it
                // directly, without Delete + confirm again.
                onRetryDiscard = { discardSuggestionNow(suggestion) }
            )
            Spacer(Modifier.height(MashyCardGap))
        }
        // Separate states (M11): loading, error+retry, and empty are
        // distinct — a load failure never shows "Loading" and the error
        // at the same time, and it always offers a Retry.
        if (!loaded && loadError) {
            item { ErrorText(stringResource(R.string.dt2_his_load_error)) }
            item {
                Spacer(Modifier.height(8.dp))
                Button(
                    enabled = !loading,
                    onClick = { load(reset = true) },
                    modifier = Modifier.fillMaxWidth().height(56.dp)
                ) {
                    Text(
                        stringResource(R.string.common_retry),
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        } else if (!loaded) {
            item {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(20.dp))
                    Text(
                        stringResource(R.string.common_loading),
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        } else if (walks.isEmpty()) {
            item {
                Text(
                    stringResource(R.string.his_no_walks),
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        if (loaded && loadError) {
            // A "load more" failure: keep the loaded walks, show the
            // error with a retry for the next page.
            item { ErrorText(stringResource(R.string.dt2_his_load_error)) }
            item {
                Spacer(Modifier.height(8.dp))
                // Round 3, L-6: same 56dp primary-action height as the
                // first-load Retry above (D-L7) — this Retry is the same
                // action class, it must not stay default-height.
                OutlinedButton(
                    enabled = !loading,
                    onClick = { load(reset = false) },
                    modifier = Modifier.fillMaxWidth().height(56.dp)
                ) {
                    Text(
                        stringResource(R.string.common_retry),
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
        // L-19: the delete error is attached to its row (see
        // WalkHistoryCard), not shown as a global banner — the global
        // banner said a delete failed without saying which walk.
        items(walks, key = { it.id }) { walk ->
            WalkHistoryCard(
                walk = walk,
                arabic = arabic,
                weightKg = profile?.weightKg ?: Constants.DEFAULT_WEIGHT_KG,
                isDeleting = walk.id in deletingWalkIds.value,
                deleteError = walk.id in deleteErrorWalkIds.value,
                // Area C: tapping a row (not its Share/Delete buttons)
                // opens the walk-detail screen with the route map.
                onOpen = { navController.navigate(Routes.walkDetail(walk.id)) },
                onDelete = { deleteWalk = walk },
                // A3-D4: re-attempts this walk's delete directly — no
                // Delete + confirm again (the user already confirmed
                // once). Disabled while the row is deleting.
                onRetryDelete = { deleteWalkNow(walk) }
            )
            Spacer(Modifier.height(MashyCardGap))
        }
        if (hasMore && loaded && !loadError) {
            item {
                OutlinedButton(
                    enabled = !loading,
                    onClick = { load(reset = false) },
                    // Round 3, L-6 sweep: Load more is a primary action
                    // (D-L7) — 56dp like both Retries on this screen.
                    modifier = Modifier.fillMaxWidth().height(56.dp)
                ) {
                    Text(
                        stringResource(R.string.common_load_more),
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(Modifier.height(16.dp))
            }
        } else if (loaded && walks.isNotEmpty() && !loadError) {
            // End of list (L7): a short page hides "Load more" already
            // (hasMore is true only when a PAGE_SIZE + 1 probe found an
            // extra row); say so explicitly.
            item {
                Text(
                    stringResource(R.string.common_end_of_list),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(16.dp))
            }
        }
    }

    deleteWalk?.let { walk ->
        ConfirmSheet(
            title = stringResource(R.string.prof_delete_walk_title),
            message = stringResource(R.string.prof_delete_walk_msg),
            confirmLabel = stringResource(R.string.common_delete),
            onConfirm = {
                deleteWalkNow(walk)
                deleteWalk = null
            },
            onDismiss = { deleteWalk = null }
        )
    }

    // Phase 2: Discard goes behind the screen's existing confirm
    // pattern, like Delete above. The message says plainly that only
    // the suggestion goes — saved walks are never touched.
    discardSuggestion?.let { suggestion ->
        ConfirmSheet(
            title = stringResource(R.string.wdt_discard_title),
            message = stringResource(R.string.wdt_discard_msg),
            confirmLabel = stringResource(R.string.wdt_discard),
            onConfirm = {
                discardSuggestionNow(suggestion)
                discardSuggestion = null
            },
            onDismiss = { discardSuggestion = null }
        )
    }
}

/**
 * Phase 2, workout detection: one pending suggestion (a bout of
 * >= 10 continuous minutes the detector emitted). Shows the type
 * (Walk/Run), date + time, steps, duration, distance (estimate from
 * steps — a detected bout has no GPS track, and the note under the
 * stats says so by reusing the estimated-distance label) and
 * calories, with Save and Discard.
 *
 * Save creates a finished solo walk and, after a short saved state,
 * removes the card and reloads history. Discard deletes the
 * suggestion row only, behind the confirm sheet — never history.
 * Saving / saved / error and discarding / error are per-card states
 * (same SET shapes as the walk delete states on this screen).
 * The card never appears when there are no pending suggestions —
 * the caller only emits it for rows in the pending list.
 */
@Composable
private fun DetectedWorkoutCard(
    suggestion: DetectedWorkoutEntity,
    arabic: Boolean,
    weightKg: Int,
    isSaving: Boolean = false,
    saveError: Boolean = false,
    isSaved: Boolean = false,
    isDiscarding: Boolean = false,
    discardError: Boolean = false,
    onSave: () -> Unit = {},
    onDiscard: () -> Unit = {},
    onRetryDiscard: () -> Unit = {}
) {
    // Detected kind is the plain "WALK" / "RUN" string the detector
    // and repository store — not WalkKind (SOLO / BUDDY). Anything
    // that is not "RUN" reads as a walk.
    val isRun = suggestion.kind == "RUN"
    // Duration, rounded to the nearest minute (L2, same formula as
    // WalkHistoryCard): a detected bout is always >= 10 min, so mins
    // is always >= 10 — the coerceAtLeast(1) is belt-and-braces.
    val durationSec = ((suggestion.endedAtMs - suggestion.startedAtMs) / 1000)
        .toInt().coerceAtLeast(0)
    val mins = if (durationSec > 0) ((durationSec + 30) / 60).coerceAtLeast(1) else 0
    // Distance is the step estimate (no GPS track for a detected
    // bout) and kcal is the flat 0.044/step — same math as history.
    val km = Constants.kmForSteps(suggestion.steps)
    val kcal = Constants.kcalForSteps(suggestion.steps, weightKg)
    // Locale date + time, Cairo-pinned like WalkHistoryCard.
    val timePart = remember(suggestion.startedAtMs, arabic) {
        val raw = Dates.timeOfDay(suggestion.startedAtMs)
        if (arabic) toArabicDigits(raw) else raw
    }
    val dateText = formatDisplayDate(Dates.dateOf(suggestion.startedAtMs), arabic) + ", " + timePart
    val busy = isSaving || isDiscarding

    Card(
        modifier = Modifier.fillMaxWidth().alpha(if (busy) 0.6f else 1f),
        shape = MashyCardShape,
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
    ) {
        Column(Modifier.padding(MashyCardPadding)) {
            Text(
                stringResource(R.string.wdt_title),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = stringResource(
                    if (isRun) R.string.wdt_run else R.string.wdt_walk
                ) + " · " + dateText,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(4.dp))
            Text(
                // R15 sweep shape, same as WalkHistoryCard: each
                // count governs its own noun; kcal quantity is the
                // rounded value formatKcal displays.
                text = pluralStringResource(
                    R.plurals.his_steps_fmt,
                    suggestion.steps,
                    formatNum(suggestion.steps.toLong(), arabic)
                ) + " · " + pluralStringResource(
                    R.plurals.his_duration_min_fmt,
                    mins,
                    formatNum(mins.toLong(), arabic)
                ) + " · " + stringResource(
                    R.string.his_distance_fmt,
                    formatKm(km, arabic)
                ) + " · " + pluralStringResource(
                    R.plurals.his_kcal_fmt,
                    kcal.roundToInt(),
                    formatKcal(kcal, arabic)
                ),
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(4.dp))
            Text(
                // Honest label: the distance is an estimate (no GPS
                // track for a detected bout).
                text = stringResource(R.string.live_estimated_distance),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(4.dp))
            // Message, not a label: it wraps instead of truncating —
            // the "nothing is saved automatically" honesty must stay
            // fully visible (same exemption as ErrorText/SuccessText
            // in UiHelpers: truncating a message could hide what the
            // user needs to know).
            Text(
                text = stringResource(R.string.wdt_detected_note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(12.dp))
            // D12: both labels stay one line (maxLines=1 + Ellipsis).
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    enabled = !busy && !isSaved,
                    onClick = onSave
                ) {
                    if (isSaving) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                    }
                    Text(
                        stringResource(R.string.common_save),
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                OutlinedButton(
                    // Weighted (unfilled) so the row never sizes past
                    // the card and clips Discard at the card edge at
                    // an enlarged font scale; Save stays unweighted.
                    modifier = Modifier.weight(1f, fill = false),
                    enabled = !busy && !isSaved,
                    onClick = onDiscard
                ) {
                    if (isDiscarding) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                    }
                    Text(
                        stringResource(R.string.wdt_discard),
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            // Saved state: the green line shows ~1.5 s (the caller
            // removes the card after the delay), then history reloads
            // with the saved walk in it.
            if (isSaved) {
                Spacer(modifier = Modifier.height(8.dp))
                SuccessText(stringResource(R.string.wdt_saved))
            }
            // Each error is attached to this card, with its own
            // Retry: Save itself retries a failed save, and the
            // Retry below re-attempts a failed discard directly (the
            // user already confirmed it once in the sheet).
            if (saveError) {
                Spacer(modifier = Modifier.height(8.dp))
                ErrorText(stringResource(R.string.wdt_save_error))
                TextButton(
                    onClick = onSave,
                    enabled = !busy && !isSaved
                ) {
                    Text(
                        stringResource(R.string.common_retry),
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            if (discardError) {
                Spacer(modifier = Modifier.height(8.dp))
                ErrorText(stringResource(R.string.wdt_discard_error))
                TextButton(
                    onClick = onRetryDiscard,
                    enabled = !busy && !isSaved
                ) {
                    Text(
                        stringResource(R.string.common_retry),
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
private fun WalkHistoryCard(
    walk: WalkEntity,
    arabic: Boolean,
    weightKg: Int,
    // L-19: per-row deleting state and row-owned delete error.
    isDeleting: Boolean = false,
    deleteError: Boolean = false,
    // Area C: tapping the card (not Share/Delete) opens the
    // walk-detail screen. Default no-op so the card stays usable
    // wherever it is constructed without a detail destination.
    onOpen: () -> Unit = {},
    onDelete: () -> Unit,
    // A3-D4: inline retry for a failed delete — re-attempts the delete
    // for this walk without Delete + confirm again.
    onRetryDelete: () -> Unit = {}
) {
    val repository = AppContainer.repository
    val context = LocalContext.current
    // A3-18: a failed share (no app to handle the intent, or the
    // chooser failing) used to crash silently with no message —
    // startActivity was unguarded. The error shows under this row's
    // buttons; tapping Share again retries and clears it first.
    var shareError by remember { mutableStateOf(false) }
    val points = remember(walk.routeJson) { repository.decodePoints(walk.routeJson) }
    // Locale date (M4): formatDisplayDate for the day, locale digits for
    // the time. WalkEntity.date is the yyyy-MM-dd start date (Cairo).
    // Pinned to Africa/Cairo (like Dates.timeOfDay): the time must not
    // shift with the device timezone.
    val timePart = remember(walk.startedAt, arabic) {
        val raw = SimpleDateFormat("HH:mm", Locale(if (arabic) "ar" else "en")).apply {
            timeZone = TimeZone.getTimeZone(com.mashy.walkers.data.Dates.CAIRO)
        }.format(Date(walk.startedAt))
        if (arabic) toArabicDigits(raw) else raw
    }
    val dateText = formatDisplayDate(walk.date, arabic) + ", " + timePart
    // GPS vs estimated, labelled (L4): never present an estimate as GPS.
    val isGps = walk.gpsKm != null
    val km = walk.gpsKm ?: Constants.kmForSteps(walk.steps)
    // kcal is a flat 0.044 kcal per step for everyone (L4):
    // Constants.kcalForSteps ignores weight, so changing weight
    // never rewrites history.
    val kcal = Constants.kcalForSteps(walk.steps, weightKg)
    // Duration, rounded to the nearest minute (L2): 89 s reads "1 min"
    // only by the 1-min floor, 90 s reads "2 min" — no truncation, and
    // digits go through formatNum via his_duration_min_fmt.
    val mins = if (walk.durationSec > 0) ((walk.durationSec + 30) / 60).coerceAtLeast(1) else 0
    // Coincident points (M12): every recorded point in the same place.
    val coincident = points.size >= 2 && points.distinct().size == 1

    // Share text (H5): date + stats, built from the same strings the card
    // shows, so the sheet never shares different numbers than the screen.
    val shareText = dateText + "\n" +
        pluralStringResource(R.plurals.his_steps_fmt, walk.steps, formatNum(walk.steps.toLong(), arabic)) +
        " · " + pluralStringResource(R.plurals.his_duration_min_fmt, mins, formatNum(mins.toLong(), arabic)) +
        " · " + stringResource(R.string.his_distance_fmt, formatKm(km, arabic)) +
        " · " + pluralStringResource(R.plurals.his_kcal_fmt, kcal.roundToInt(), formatKcal(kcal, arabic))

    // L-19: a deleting row is dimmed so the in-flight delete is visible.
    // Area C: the whole card is tappable to open the walk detail; the
    // Share/Delete buttons inside still consume their own taps.
    // Defect 8: 24dp corners + soft elevation, like every other card.
    Card(
        modifier = Modifier.fillMaxWidth().alpha(if (isDeleting) 0.6f else 1f),
        onClick = onOpen,
        shape = MashyCardShape,
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
    ) {
        Column(Modifier.padding(MashyCardPadding)) {
            Text(
                dateText,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(4.dp))
            Text(
                // R15 sweep: plurals — the step count, the minute
                // count and the calorie count each govern their own
                // noun. kcal is a Double, so its quantity is the
                // rounded value — the same rounding formatKcal
                // displays — never the floored whole-number part.
                text = pluralStringResource(
                    R.plurals.his_steps_fmt,
                    walk.steps,
                    formatNum(walk.steps.toLong(), arabic)
                ) + " · " + pluralStringResource(
                    R.plurals.his_duration_min_fmt,
                    mins,
                    formatNum(mins.toLong(), arabic)
                ) + " · " + stringResource(
                    R.string.his_distance_fmt,
                    formatKm(km, arabic)
                ) + " · " + pluralStringResource(
                    R.plurals.his_kcal_fmt,
                    kcal.roundToInt(),
                    formatKcal(kcal, arabic)
                ),
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = stringResource(
                    if (isGps) R.string.live_gps_distance else R.string.live_estimated_distance
                ) + " · " + stringResource(R.string.his_kcal_note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(12.dp))
            if (points.size < 2) {
                Text(
                    stringResource(R.string.his_no_gps),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
            } else if (coincident) {
                // One dot would sit exactly over the other (M12): say so
                // instead of drawing a red dot over the green start dot.
                Text(
                    stringResource(R.string.his_no_gps_single),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
            } else {
                RouteMiniMap(points = points)
                Spacer(modifier = Modifier.height(4.dp))
                // Legend for the green start / red end dots.
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("● ", color = Color.Green, style = MaterialTheme.typography.bodySmall, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                        Text(stringResource(R.string.his_map_start), style = MaterialTheme.typography.bodySmall, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("● ", color = Color.Red, style = MaterialTheme.typography.bodySmall, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                        Text(stringResource(R.string.his_map_end), style = MaterialTheme.typography.bodySmall, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            // D12: both labels stay one line (maxLines=1 + Ellipsis) —
            // at an enlarged font the second button used to be squeezed
            // and its label wrapped.
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = {
                        shareError = false
                        try {
                            val intent = Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(Intent.EXTRA_TEXT, shareText)
                            }
                            context.startActivity(
                                Intent.createChooser(intent, context.getString(R.string.his_share_title))
                            )
                        } catch (_: Exception) {
                            shareError = true
                        }
                    }
                ) {
                    Text(
                        stringResource(R.string.his_share),
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                OutlinedButton(
                    // A3-Low-3: weighted (unfilled) so the row never sizes
                    // past the card and clips Delete at the card edge at
                    // an enlarged font scale; Share stays unweighted.
                    modifier = Modifier.weight(1f, fill = false),
                    // L-19: Delete is disabled while this row deletes —
                    // a second tap used to open a second confirm sheet
                    // for a walk already being deleted.
                    enabled = !isDeleting,
                    onClick = onDelete
                ) {
                    // L-19: spinner while deleting (no new string: the
                    // dimmed row + spinner + disabled button say it).
                    if (isDeleting) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                    }
                    Text(
                        stringResource(R.string.common_delete),
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            // A3-18: share failure is attached to this row, like the
            // delete error below — the user sees which walk failed to
            // share, and Share itself is the retry.
            if (shareError) {
                Spacer(modifier = Modifier.height(8.dp))
                ErrorText(stringResource(R.string.his_share_error))
            }
            // L-19: the delete error is attached to this row, not a
            // global banner — it says which walk failed to delete.
            // A3-D4: with an inline Retry that re-attempts the delete
            // for this walk (no Delete + confirm again). The error
            // text alone used to say "Try again" with no way to do so
            // except re-tapping Delete and re-confirming.
            if (deleteError) {
                Spacer(modifier = Modifier.height(8.dp))
                ErrorText(stringResource(R.string.dt2_prof_walk_delete_error))
                TextButton(
                    onClick = onRetryDelete,
                    enabled = !isDeleting
                ) {
                    Text(
                        stringResource(R.string.common_retry),
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

/**
 * Draws the GPS polyline normalised to the canvas, with start/end dots.
 * Aspect ratio is corrected for latitude (M12): one degree of longitude
 * is cos(latitude) times one degree of latitude in km, so the route is
 * scaled uniformly in km — a north–south walk no longer looks stretched
 * or squashed. A purely north–south or east–west route is centred on the
 * unused axis instead of collapsing to an edge.
 */
@Composable
private fun RouteMiniMap(points: List<Pair<Double, Double>>) {
    val lineColor = MaterialTheme.colorScheme.primary
    val dotColor = Color.Red
    Canvas(
        modifier = Modifier
            .fillMaxWidth()
            .height(140.dp)
    ) {
        val lats = points.map { it.first }
        val lngs = points.map { it.second }
        val minLat = lats.minOrNull() ?: return@Canvas
        val maxLat = lats.maxOrNull() ?: return@Canvas
        val minLng = lngs.minOrNull() ?: return@Canvas
        val maxLng = lngs.maxOrNull() ?: return@Canvas
        val meanLat = (minLat + maxLat) / 2.0
        val meanLng = (minLng + maxLng) / 2.0
        // Spans in km (1° lat ≈ 111.32 km; 1° lng ≈ 111.32 * cos(lat) km).
        val kmPerDegLat = 111.32
        val kmPerDegLng = 111.32 * cos(Math.toRadians(meanLat))
        val spanKmLat = (maxLat - minLat) * kmPerDegLat
        val spanKmLng = (maxLng - minLng) * kmPerDegLng
        val pad = 16f
        val availW = (size.width - pad * 2).coerceAtLeast(1f)
        val availH = (size.height - pad * 2).coerceAtLeast(1f)
        // One uniform px-per-km scale, so the shape is not distorted.
        val scale = when {
            spanKmLat > 0 && spanKmLng > 0 -> minOf(availW / spanKmLng.toFloat(), availH / spanKmLat.toFloat())
            spanKmLat > 0 -> availH / spanKmLat.toFloat()
            spanKmLng > 0 -> availW / spanKmLng.toFloat()
            else -> return@Canvas // Coincident points: caller shows a note.
        }
        fun toOffset(point: Pair<Double, Double>): Offset {
            val x = size.width / 2f +
                ((point.second - meanLng) * kmPerDegLng).toFloat() * scale
            // Latitude grows upwards; canvas y grows downwards.
            val y = size.height / 2f -
                ((point.first - meanLat) * kmPerDegLat).toFloat() * scale
            return Offset(x, y)
        }
        val mapped = points.map(::toOffset)
        for (i in 0 until mapped.size - 1) {
            drawLine(
                color = lineColor,
                start = mapped[i],
                end = mapped[i + 1],
                strokeWidth = 4f
            )
        }
        drawCircle(color = Color.Green, radius = 8f, center = mapped.first())
        drawCircle(color = dotColor, radius = 8f, center = mapped.last())
    }
}

/**
 * Area C — one walk in full: stats + the route map (Strava half of
 * the MIX direction). Reached by tapping a row in [HistoryScreen];
 * Back returns to the list. The list, pagination, delete and retry
 * behaviour are untouched — this screen only reads.
 *
 * Route honesty: the map shows only when the walk has >= 2 recorded
 * GPS points (loaded via Features.walkRoutePoints). Fewer points
 * shows the same honest "no GPS track" line as the list — no map,
 * no fake route. All points in one place shows the single-place
 * line, same as the list.
 */
@Composable
fun WalkDetailScreen(navController: NavController, walkId: Long) {
    val repository = AppContainer.repository
    val features = AppContainer.features
    val profile by repository.profileFlow().collectAsState(initial = null)
    val arabic = profile?.language == "ar"

    var walk by remember { mutableStateOf<WalkEntity?>(null) }
    // Empty list = loaded, no route. A separate `loaded` flag (not
    // points == null) decides the spinner: a deleted walk loads
    // null with no points, and must show "not available", not spin.
    var points by remember { mutableStateOf<List<Pair<Double, Double>>>(emptyList()) }
    var loaded by remember { mutableStateOf(false) }
    var loadError by remember { mutableStateOf(false) }
    var reloadToken by remember { mutableIntStateOf(0) }
    var buddyName by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(walkId, reloadToken) {
        try {
            val w = features.getWalk(walkId)
            walk = w
            if (w != null) {
                points = features.walkRoutePoints(walkId)
                if (w.kind == WalkKind.BUDDY.name && w.buddyId != null) {
                    buddyName = features.getWalker(w.buddyId)?.name
                }
            }
            loaded = true
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            loadError = true
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = MashyScreenSidePadding)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = { navController.popBackStack() }) {
                Icon(
                    Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = stringResource(R.string.back)
                )
            }
            Text(
                text = stringResource(R.string.his_detail_title),
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(bottom = 4.dp)
            )
        }
        when {
            loadError -> {
                ErrorText(stringResource(R.string.dt2_his_load_error))
                Spacer(Modifier.height(8.dp))
                // Round 3, L-6 sweep: Retry is a primary action (D-L7) —
                // 56dp like the list screen's Retries.
                Button(
                    onClick = { loadError = false; loaded = false; reloadToken++ },
                    modifier = Modifier.height(56.dp)
                ) {
                    Text(
                        stringResource(R.string.common_retry),
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            walk == null && !loaded -> {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(20.dp))
                    Text(
                        stringResource(R.string.common_loading),
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            walk == null -> {
                Text(
                    stringResource(R.string.his_detail_not_found),
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
            }
            else -> {
                WalkDetailBody(walk!!, points, arabic, profile?.weightKg ?: Constants.DEFAULT_WEIGHT_KG, buddyName)
            }
        }
        Spacer(Modifier.height(16.dp))
    }
}

@Composable
private fun WalkDetailBody(
    walk: WalkEntity,
    points: List<Pair<Double, Double>>,
    arabic: Boolean,
    weightKg: Int,
    buddyName: String?
) {
    val timePart = remember(walk.startedAt, arabic) {
        val raw = SimpleDateFormat("HH:mm", Locale(if (arabic) "ar" else "en")).apply {
            timeZone = TimeZone.getTimeZone(com.mashy.walkers.data.Dates.CAIRO)
        }.format(Date(walk.startedAt))
        if (arabic) toArabicDigits(raw) else raw
    }
    val dateText = formatDisplayDate(walk.date, arabic) + ", " + timePart
    val isGps = walk.gpsKm != null
    val km = walk.gpsKm ?: Constants.kmForSteps(walk.steps)
    val kcal = Constants.kcalForSteps(walk.steps, weightKg)
    val mins = if (walk.durationSec > 0) ((walk.durationSec + 30) / 60).coerceAtLeast(1) else 0
    val coincident = points.size >= 2 && points.distinct().size == 1
    // Kind, localised — never the raw enum. A Buddy walk whose walker
    // row is gone falls back to the generic "Walking buddy" label,
    // never a raw id.
    val kindText = if (walk.kind == WalkKind.BUDDY.name) {
        stringResource(R.string.home_walk_buddy_fmt, buddyName ?: stringResource(R.string.chat_walker_fallback))
    } else {
        stringResource(R.string.home_walk_solo)
    }

    // Defect 8: the shared MashyCard + SectionTitle, like the list rows.
    MashyCard(modifier = Modifier.fillMaxWidth()) {
            Text(
                dateText,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = kindText,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = pluralStringResource(
                    R.plurals.his_steps_fmt,
                    walk.steps,
                    formatNum(walk.steps.toLong(), arabic)
                ) + " · " + pluralStringResource(
                    R.plurals.his_duration_min_fmt,
                    mins,
                    formatNum(mins.toLong(), arabic)
                ) + " · " + stringResource(
                    R.string.his_distance_fmt,
                    formatKm(km, arabic)
                ) + " · " + pluralStringResource(
                    R.plurals.his_kcal_fmt,
                    kcal.roundToInt(),
                    formatKcal(kcal, arabic)
                ),
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = stringResource(
                    if (isGps) R.string.live_gps_distance else R.string.live_estimated_distance
                ) + " · " + stringResource(R.string.his_kcal_note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
            // Pace + elevation (Phase 1): only when GPS distance exists.
            // Without GPS there is no pace and no altitude, and the
            // "No GPS track" line below already covers it. Elevation
            // is honest: old walks recorded no altitude, so a null gain
            // says "not recorded" instead of inventing 0 m.
            if (isGps) {
                val pace = if (walk.durationSec > 0) {
                    HealthMath.paceMinPerKm(walk.gpsKm, walk.durationSec)
                } else null
                if (pace != null) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = stringResource(
                            R.string.his_pace_fmt,
                            formatPace(pace, arabic)
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(Modifier.height(4.dp))
                val gain = HealthMath.elevationGainM(walk.routeJson)
                Text(
                    text = if (gain != null) {
                        stringResource(
                            R.string.his_elev_gain_fmt,
                            formatNum(gain.roundToInt(), arabic)
                        )
                    } else {
                        stringResource(R.string.his_elev_not_recorded)
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (gain != null) MaterialTheme.colorScheme.onSurface
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
            }
    }
    Spacer(Modifier.height(MashyCardGap))
    SectionTitle(text = stringResource(R.string.his_map_route))
    Spacer(Modifier.height(8.dp))
    if (points.size < 2) {
        Text(
            stringResource(R.string.his_no_gps),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis
        )
    } else if (coincident) {
        Text(
            stringResource(R.string.his_no_gps_single),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis
        )
    } else {
        // Defect 8: the map sits in a 16dp-rounded frame, like every
        // other map frame in the app.
        RouteMap(
            points = points,
            modifier = Modifier.fillMaxWidth().height(240.dp)
                .clip(RoundedCornerShape(16.dp))
        )
        Spacer(modifier = Modifier.height(4.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("● ", color = Color.Green, style = MaterialTheme.typography.bodySmall, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                Text(stringResource(R.string.his_map_start), style = MaterialTheme.typography.bodySmall, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("● ", color = Color.Red, style = MaterialTheme.typography.bodySmall, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                Text(stringResource(R.string.his_map_end), style = MaterialTheme.typography.bodySmall, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}
