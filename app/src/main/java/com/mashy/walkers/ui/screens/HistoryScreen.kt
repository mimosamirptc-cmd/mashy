package com.mashy.walkers.ui.screens

import android.content.Intent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.DirectionsWalk
import androidx.compose.material.icons.outlined.LocalFireDepartment
import androidx.compose.material.icons.outlined.Place
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.IconButton as MaterialIconButton
import androidx.core.content.FileProvider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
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
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import com.mashy.walkers.AppContainer
import com.mashy.walkers.R
import com.mashy.walkers.data.Constants
import com.mashy.walkers.data.CsvExport
import com.mashy.walkers.data.WalkStatus
import com.mashy.walkers.data.Dates
import com.mashy.walkers.data.DetectedWorkoutEntity
import com.mashy.walkers.data.HealthMath
import com.mashy.walkers.data.WalkEntity
import com.mashy.walkers.data.WalkKind
import com.mashy.walkers.ui.RouteMap
import com.mashy.walkers.ui.design.ConfirmSheet
import com.mashy.walkers.ui.design.DesignCard
import com.mashy.walkers.ui.design.FitText
import com.mashy.walkers.ui.design.InlineBanner
import com.mashy.walkers.ui.design.BannerTone
import com.mashy.walkers.ui.design.LabelChip
import com.mashy.walkers.ui.design.MetricTile
import com.mashy.walkers.ui.design.PrimaryButton
import com.mashy.walkers.ui.design.SecondaryButton
import com.mashy.walkers.ui.design.StateKind
import com.mashy.walkers.ui.design.StateView
import com.mashy.walkers.ui.design.TextButton
import com.mashy.walkers.ui.formatDisplayDate
import com.mashy.walkers.ui.formatKcal
import com.mashy.walkers.ui.formatKm
import com.mashy.walkers.ui.formatNum
import com.mashy.walkers.ui.formatPace
import com.mashy.walkers.ui.formatPlainInt
import com.mashy.walkers.ui.navigation.Routes
import com.mashy.walkers.ui.theme.LocalMashyColors
import com.mashy.walkers.ui.theme.MashyRadius
import com.mashy.walkers.ui.theme.MashySpacing
import com.mashy.walkers.ui.toArabicDigits
import kotlinx.serialization.json.Json
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.time.LocalDate
import java.time.Month
import java.time.format.TextStyle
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

    // fx_share CSV export: same pattern as the JSON backup export
    // (ProfileScreen.exportBackup) — real files in cacheDir/backup
    // (the only FileProvider path) shared via the Android share
    // sheet, here ACTION_SEND_MULTIPLE with both CSVs. All walks are
    // paged in full (never just the loaded page) and daily steps use
    // the backup export's full date range.
    val context = LocalContext.current
    var exportBusy by remember { mutableStateOf(false) }
    var exportError by remember { mutableStateOf(false) }
    var exportEmpty by remember { mutableStateOf(false) }
    fun exportCsv() {
        if (exportBusy) return
        exportBusy = true
        exportError = false
        exportEmpty = false
        val weightKg = profile?.weightKg ?: Constants.DEFAULT_WEIGHT_KG
        scope.launch {
            try {
                val uris = withContext(Dispatchers.IO) {
                    val allWalks = mutableListOf<WalkEntity>()
                    var at = 0
                    while (true) {
                        val page = repository.walksPage(500, at)
                        allWalks += page
                        if (page.size < 500) break
                        at += page.size
                    }
                    val days = repository.daysInRange("2000-01-01", "2100-01-01")
                    if (allWalks.isEmpty() && days.isEmpty()) {
                        null
                    } else {
                        val dir = File(context.cacheDir, "backup")
                            .apply { mkdirs() }
                        val walksFile = File(dir, CsvExport.WALKS_FILE_NAME)
                            .apply {
                                writeText(CsvExport.walksCsv(allWalks, weightKg))
                            }
                        val daysFile = File(
                            dir, CsvExport.DAILY_STEPS_FILE_NAME
                        ).apply { writeText(CsvExport.dailyStepsCsv(days)) }
                        arrayListOf(walksFile, daysFile).map { file ->
                            FileProvider.getUriForFile(
                                context,
                                "${context.packageName}.fileprovider",
                                file
                            )
                        }
                    }
                }
                if (uris == null) {
                    exportEmpty = true
                } else {
                    val intent = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                        type = "text/csv"
                        putParcelableArrayListExtra(
                            Intent.EXTRA_STREAM, ArrayList(uris)
                        )
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    context.startActivity(
                        Intent.createChooser(
                            intent,
                            context.getString(R.string.fx_share_export_title)
                        )
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                exportError = true
            } finally {
                exportBusy = false
            }
        }
    }

    LaunchedEffect(Unit) { load(reset = true); loadPending() }
    HistoryContent(
        state = HistoryState(
            arabic = arabic,
            loaded = loaded,
            loadError = loadError,
            loading = loading,
            walks = walks,
            pending = pending,
            hasMore = hasMore,
            weightKg = profile?.weightKg ?: Constants.DEFAULT_WEIGHT_KG,
            deletingIds = deletingWalkIds.value,
            deleteErrorIds = deleteErrorWalkIds.value,
            savingIds = savingSuggestionIds.value,
            savedIds = savedSuggestionIds.value,
            saveErrorIds = saveErrorSuggestionIds.value,
            discardingIds = discardingSuggestionIds.value,
            discardErrorIds = discardErrorSuggestionIds.value,
            exportBusy = exportBusy,
            exportError = exportError,
            exportEmpty = exportEmpty
        ),
        callbacks = HistoryCallbacks(
            onBack = { navController.popBackStack() },
            onOpenWalk = { navController.navigate(Routes.walkDetail(it)) },
            onDeleteWalk = { walk -> deleteWalk = walk },
            onRetryDelete = { deleteWalkNow(it) },
            onLoadMore = { load(reset = false) },
            onRetryLoad = { load(reset = !loaded) },
            onSaveSuggestion = { saveSuggestionNow(it) },
            onDiscardSuggestion = { discardSuggestion = it },
            onRetryDiscard = { discardSuggestionNow(it) },
            onExportCsv = { exportCsv() }
        )
    )

    deleteWalk?.let { walk ->
        ConfirmSheet(
            title = stringResource(R.string.prof_delete_walk_title),
            body = stringResource(R.string.prof_delete_walk_msg),
            confirmLabel = stringResource(R.string.common_delete),
            cancelLabel = stringResource(R.string.common_cancel),
            destructive = true,
            onConfirm = {
                deleteWalkNow(walk)
                deleteWalk = null
            },
            onDismiss = { deleteWalk = null }
        )
    }
    discardSuggestion?.let { suggestion ->
        ConfirmSheet(
            title = stringResource(R.string.wdt_discard_title),
            body = stringResource(R.string.wdt_discard_msg),
            confirmLabel = stringResource(R.string.wdt_discard),
            cancelLabel = stringResource(R.string.common_cancel),
            destructive = true,
            onConfirm = {
                discardSuggestionNow(suggestion)
                discardSuggestion = null
            },
            onDismiss = { discardSuggestion = null }
        )
    }
}

/**
 * R4a History (design 5.9): month-grouped list with sticky
 * headers, mini route thumbnail (or honest "ما اتسجلش
 * مسار"), date, distance, duration, live/detected tag.
 * Pending detected suggestions in their own card at the top.
 * Pagination / delete / retry behaviour unchanged.
 */
data class HistoryState(
    val arabic: Boolean = false,
    val loaded: Boolean = false,
    val loadError: Boolean = false,
    val loading: Boolean = false,
    val walks: List<WalkEntity> = emptyList(),
    val pending: List<DetectedWorkoutEntity> = emptyList(),
    val hasMore: Boolean = false,
    val weightKg: Int = Constants.DEFAULT_WEIGHT_KG,
    val deletingIds: Set<Long> = emptySet(),
    val deleteErrorIds: Set<Long> = emptySet(),
    val savingIds: Set<Long> = emptySet(),
    val savedIds: Set<Long> = emptySet(),
    val saveErrorIds: Set<Long> = emptySet(),
    val discardingIds: Set<Long> = emptySet(),
    val discardErrorIds: Set<Long> = emptySet(),
    val exportBusy: Boolean = false,
    val exportError: Boolean = false,
    val exportEmpty: Boolean = false,
    val isSample: Boolean = false
)

data class HistoryCallbacks(
    val onBack: () -> Unit = {},
    val onOpenWalk: (Long) -> Unit = {},
    val onDeleteWalk: (WalkEntity) -> Unit = {},
    val onRetryDelete: (WalkEntity) -> Unit = {},
    val onLoadMore: () -> Unit = {},
    val onRetryLoad: () -> Unit = {},
    val onSaveSuggestion: (DetectedWorkoutEntity) -> Unit = {},
    val onDiscardSuggestion: (DetectedWorkoutEntity) -> Unit = {},
    val onRetryDiscard: (DetectedWorkoutEntity) -> Unit = {},
    val onExportCsv: () -> Unit = {}
)

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun HistoryContent(
    state: HistoryState,
    callbacks: HistoryCallbacks = HistoryCallbacks()
) {
    val colors = LocalMashyColors.current
    val arabic = state.arabic
    val locale = if (arabic) Locale("ar", "EG") else Locale.US
    // Group by yyyy-MM, newest first (walks arrive newest first).
    val groups = remember(state.walks) {
        state.walks.groupBy { it.date.take(7) }.entries.toList()
    }
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.background)
            .padding(horizontal = MashySpacing.screenMargin),
        verticalArrangement = Arrangement.spacedBy(MashySpacing.cardGap)
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = MashySpacing.s),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = callbacks.onBack) {
                    Icon(
                        Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = stringResource(R.string.back),
                        tint = colors.onSurface
                    )
                }
                FitText(
                    text = stringResource(R.string.his_title),
                    style = MaterialTheme.typography.headlineMedium,
                    color = colors.onSurface,
                    modifier = Modifier.weight(1f)
                )
                if (state.isSample) {
                    LabelChip(stringResource(R.string.design_catalog_example))
                }
            }
        }
        item {
            DesignCard {
                FitText(
                    text = stringResource(R.string.fx_share_export_note),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurfaceVariant
                )
                Spacer(Modifier.height(MashySpacing.s))
                SecondaryButton(
                    text = stringResource(R.string.fx_share_export_csv),
                    onClick = callbacks.onExportCsv,
                    enabled = !state.exportBusy,
                    loading = state.exportBusy
                )
                if (state.exportError) {
                    Spacer(Modifier.height(MashySpacing.s))
                    InlineBanner(
                        text = stringResource(R.string.fx_share_export_error),
                        tone = BannerTone.ERROR
                    )
                }
                if (state.exportEmpty) {
                    Spacer(Modifier.height(MashySpacing.s))
                    InlineBanner(
                        text = stringResource(R.string.fx_share_export_empty),
                        tone = BannerTone.ERROR
                    )
                }
            }
        }
        if (state.pending.isNotEmpty()) {
            item {
                FitText(
                    text = stringResource(R.string.his_pending_title),
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.onSurfaceVariant
                )
            }
            items(state.pending, key = { "wdt-${it.id}" }) { suggestion ->
                DetectedWorkoutCard(
                    suggestion = suggestion,
                    arabic = arabic,
                    weightKg = state.weightKg,
                    isSaving = suggestion.id in state.savingIds,
                    saveError = suggestion.id in state.saveErrorIds,
                    isSaved = suggestion.id in state.savedIds,
                    isDiscarding = suggestion.id in state.discardingIds,
                    discardError = suggestion.id in state.discardErrorIds,
                    onSave = { callbacks.onSaveSuggestion(suggestion) },
                    onDiscard = { callbacks.onDiscardSuggestion(suggestion) },
                    onRetryDiscard = { callbacks.onRetryDiscard(suggestion) }
                )
            }
        }
        when {
            !state.loaded && state.loadError -> item {
                StateView(
                    kind = StateKind.ERROR,
                    title = stringResource(R.string.dt2_his_load_error),
                    actionLabel = stringResource(R.string.common_retry),
                    onAction = if (state.loading) null else callbacks.onRetryLoad
                )
            }
            !state.loaded -> item {
                StateView(
                    kind = StateKind.LOADING,
                    title = stringResource(R.string.common_loading)
                )
            }
            state.walks.isEmpty() -> item {
                StateView(
                    kind = StateKind.EMPTY,
                    title = stringResource(R.string.his_empty_title),
                    body = stringResource(R.string.his_empty_body)
                )
            }
        }
        if (state.loaded && state.loadError) {
            item {
                InlineBanner(
                    text = stringResource(R.string.dt2_his_load_error),
                    tone = BannerTone.ERROR
                )
                Spacer(Modifier.height(MashySpacing.s))
                SecondaryButton(
                    text = stringResource(R.string.common_retry),
                    onClick = callbacks.onRetryLoad,
                    enabled = !state.loading,
                    loading = state.loading
                )
            }
        }
        groups.forEachIndexed { groupIndex, (monthKey, monthWalks) ->
            stickyHeader(key = "month-$monthKey-$groupIndex") {
                val parts = monthKey.split("-")
                val monthNum = parts.getOrNull(1)?.toIntOrNull()
                val label = if (parts.size == 2 && monthNum != null &&
                    monthNum in 1..12
                ) {
                    Month.of(monthNum)
                        .getDisplayName(TextStyle.FULL, locale) + " " +
                        formatPlainInt(parts[0].toIntOrNull() ?: 0, arabic)
                } else {
                    monthKey
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(colors.background)
                        .padding(vertical = MashySpacing.s)
                ) {
                    FitText(
                        text = label,
                        style = MaterialTheme.typography.titleMedium,
                        color = colors.onSurfaceVariant
                    )
                }
            }
            items(monthWalks, key = { it.id }) { walk ->
                WalkHistoryCard(
                    walk = walk,
                    arabic = arabic,
                    weightKg = state.weightKg,
                    isDeleting = walk.id in state.deletingIds,
                    deleteError = walk.id in state.deleteErrorIds,
                    onOpen = { callbacks.onOpenWalk(walk.id) },
                    onDelete = { callbacks.onDeleteWalk(walk) },
                    onRetryDelete = { callbacks.onRetryDelete(walk) }
                )
            }
        }
        if (state.hasMore && state.loaded && !state.loadError) {
            item {
                SecondaryButton(
                    text = stringResource(R.string.common_load_more),
                    onClick = callbacks.onLoadMore,
                    enabled = !state.loading,
                    loading = state.loading
                )
                Spacer(Modifier.height(MashySpacing.l))
            }
        } else if (state.loaded && state.walks.isNotEmpty() && !state.loadError) {
            item {
                FitText(
                    text = stringResource(R.string.common_end_of_list),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant
                )
                Spacer(Modifier.height(MashySpacing.l))
            }
        }
    }
}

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
    val colors = LocalMashyColors.current
    val isRun = suggestion.kind == "RUN"
    val durationSec = ((suggestion.endedAtMs - suggestion.startedAtMs) / 1000)
        .toInt().coerceAtLeast(0)
    val mins = if (durationSec > 0) ((durationSec + 30) / 60).coerceAtLeast(1) else 0
    val km = Constants.kmForSteps(suggestion.steps)
    val kcal = Constants.kcalForSteps(suggestion.steps, weightKg)
    val timePart = remember(suggestion.startedAtMs, arabic) {
        val raw = Dates.timeOfDay(suggestion.startedAtMs)
        if (arabic) toArabicDigits(raw) else raw
    }
    val dateText = formatDisplayDate(Dates.dateOf(suggestion.startedAtMs), arabic) +
        (if (arabic) "، " else ", ") + timePart
    val busy = isSaving || isDiscarding

    DesignCard(
        modifier = Modifier.alpha(if (busy) 0.6f else 1f),
        containerColor = colors.surfaceContainer
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            FitText(
                text = stringResource(R.string.wdt_title),
                style = MaterialTheme.typography.titleLarge,
                color = colors.onSurface,
                modifier = Modifier.weight(1f)
            )
            LabelChip(stringResource(R.string.his_source_detected))
        }
        Spacer(Modifier.height(MashySpacing.xs))
        FitText(
            text = stringResource(if (isRun) R.string.wdt_run else R.string.wdt_walk) +
                " · " + dateText,
            style = MaterialTheme.typography.bodyMedium,
            color = colors.onSurfaceVariant
        )
        Spacer(Modifier.height(MashySpacing.xs))
        FitText(
            text = pluralStringResource(
                R.plurals.his_steps_fmt, suggestion.steps,
                formatNum(suggestion.steps.toLong(), arabic)
            ) + " · " + pluralStringResource(
                R.plurals.his_duration_min_fmt, mins,
                formatNum(mins.toLong(), arabic)
            ) + " · " + stringResource(
                R.string.his_distance_fmt, formatKm(km, arabic)
            ) + " · " + pluralStringResource(
                R.plurals.his_kcal_fmt, kcal.roundToInt(),
                formatKcal(kcal, arabic)
            ),
            style = MaterialTheme.typography.bodyMedium,
            color = colors.onSurface
        )
        Spacer(Modifier.height(MashySpacing.xs))
        FitText(
            text = stringResource(R.string.live_estimated_distance),
            style = MaterialTheme.typography.bodySmall,
            color = colors.onSurfaceVariant
        )
        Spacer(Modifier.height(MashySpacing.xs))
        Text(
            text = stringResource(R.string.wdt_detected_note),
            style = MaterialTheme.typography.bodySmall,
            color = colors.onSurfaceVariant
        )
        Spacer(Modifier.height(MashySpacing.m))
        Row(horizontalArrangement = Arrangement.spacedBy(MashySpacing.s)) {
            Box(Modifier.weight(1f)) {
                PrimaryButton(
                    text = stringResource(R.string.common_save),
                    onClick = onSave,
                    enabled = !busy && !isSaved,
                    loading = isSaving
                )
            }
            Box(Modifier.weight(1f)) {
                SecondaryButton(
                    text = stringResource(R.string.wdt_discard),
                    onClick = onDiscard,
                    enabled = !busy && !isSaved,
                    loading = isDiscarding
                )
            }
        }
        if (isSaved) {
            Spacer(Modifier.height(MashySpacing.s))
            FitText(
                text = stringResource(R.string.wdt_saved),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.primary
            )
        }
        if (saveError) {
            Spacer(Modifier.height(MashySpacing.s))
            InlineBanner(
                text = stringResource(R.string.wdt_save_error),
                tone = BannerTone.ERROR
            )
            TextButton(
                text = stringResource(R.string.common_retry),
                onClick = onSave,
                enabled = !busy && !isSaved
            )
        }
        if (discardError) {
            Spacer(Modifier.height(MashySpacing.s))
            InlineBanner(
                text = stringResource(R.string.wdt_discard_error),
                tone = BannerTone.ERROR
            )
            TextButton(
                text = stringResource(R.string.common_retry),
                onClick = onRetryDiscard,
                enabled = !busy && !isSaved
            )
        }
    }
}

/**
 * Pure route decode for the history card thumbnail, identical
 * semantics to MashyRepository.decodePoints. Kept local so the
 * card (and its R4a screenshot sample state) never touches
 * AppContainer.repository, a lateinit that is uninitialised
 * outside the real app process.
 */
private fun decodeRoutePoints(json: String?): List<Pair<Double, Double>> {
    if (json.isNullOrBlank() || json == "[]") return emptyList()
    return try {
        Json.decodeFromString<List<List<Double>>>(json).mapNotNull {
            if (it.size >= 2) it[0] to it[1] else null
        }
    } catch (_: Exception) {
        emptyList()
    }
}

@Composable
private fun WalkHistoryCard(
    walk: WalkEntity,
    arabic: Boolean,
    weightKg: Int,
    isDeleting: Boolean = false,
    deleteError: Boolean = false,
    onOpen: () -> Unit = {},
    onDelete: () -> Unit,
    onRetryDelete: () -> Unit = {}
) {
    val colors = LocalMashyColors.current
    val context = LocalContext.current
    var shareError by remember { mutableStateOf(false) }
    val points = remember(walk.routeJson) { decodeRoutePoints(walk.routeJson) }
    val timePart = remember(walk.startedAt, arabic) {
        val raw = SimpleDateFormat("HH:mm", Locale(if (arabic) "ar" else "en")).apply {
            timeZone = TimeZone.getTimeZone(Dates.CAIRO)
        }.format(Date(walk.startedAt))
        if (arabic) toArabicDigits(raw) else raw
    }
    val dateText = formatDisplayDate(walk.date, arabic) +
        (if (arabic) "، " else ", ") + timePart
    val isGps = walk.gpsKm != null
    val km = Constants.effectiveWalkKm(walk.steps, walk.gpsKm)
    val kcal = Constants.kcalForWalk(walk.steps, walk.gpsKm, weightKg)
    val mins = if (walk.durationSec > 0) ((walk.durationSec + 30) / 60).coerceAtLeast(1) else 0
    val coincident = points.size >= 2 && points.distinct().size == 1
    val shareText = dateText + "\n" +
        pluralStringResource(R.plurals.his_steps_fmt, walk.steps, formatNum(walk.steps.toLong(), arabic)) +
        " · " + pluralStringResource(R.plurals.his_duration_min_fmt, mins, formatNum(mins.toLong(), arabic)) +
        " · " + stringResource(R.string.his_distance_fmt, formatKm(km, arabic)) +
        " · " + pluralStringResource(R.plurals.his_kcal_fmt, kcal.roundToInt(), formatKcal(kcal, arabic))

    DesignCard(
        modifier = Modifier.alpha(if (isDeleting) 0.6f else 1f),
        onClick = onOpen
    ) {
        Row(verticalAlignment = Alignment.Top) {
            // Mini route thumbnail, or honest no-route box.
            Box(
                modifier = Modifier
                    .size(width = 84.dp, height = 84.dp)
                    .clip(RoundedCornerShape(MashyRadius.button))
                    .background(colors.surfaceContainer),
                contentAlignment = Alignment.Center
            ) {
                if (points.size >= 2 && !coincident) {
                    RouteMiniMap(points = points, modifier = Modifier.fillMaxSize())
                } else {
                    Text(
                        text = stringResource(R.string.his_no_route),
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                        modifier = Modifier.padding(MashySpacing.s)
                    )
                }
            }
            Spacer(Modifier.width(MashySpacing.m))
            Column(Modifier.weight(1f)) {
                FitText(
                    text = dateText,
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.onSurface
                )
                Spacer(Modifier.height(MashySpacing.xs))
                FitText(
                    text = stringResource(R.string.his_distance_fmt, formatKm(km, arabic)) +
                        " · " + pluralStringResource(
                            R.plurals.his_duration_min_fmt, mins,
                            formatNum(mins.toLong(), arabic)
                        ),
                    style = MaterialTheme.typography.bodyLarge,
                    color = colors.onSurface
                )
                FitText(
                    text = pluralStringResource(
                        R.plurals.his_steps_fmt, walk.steps,
                        formatNum(walk.steps.toLong(), arabic)
                    ) + " · " + pluralStringResource(
                        R.plurals.his_kcal_fmt, kcal.roundToInt(),
                        formatKcal(kcal, arabic)
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurfaceVariant
                )
                Spacer(Modifier.height(MashySpacing.xs))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(MashySpacing.s),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    LabelChip(
                        stringResource(
                            if (walk.isDetected) R.string.his_source_detected
                            else R.string.his_source_live
                        )
                    )
                    FitText(
                        text = stringResource(
                            if (isGps) R.string.live_gps_distance
                            else R.string.live_estimated_distance
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
        if (coincident) {
            Spacer(Modifier.height(MashySpacing.s))
            Text(
                stringResource(R.string.his_no_gps_single),
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant
            )
        }
        Spacer(Modifier.height(MashySpacing.m))
        Row(horizontalArrangement = Arrangement.spacedBy(MashySpacing.s)) {
            Box(Modifier.weight(1f)) {
                SecondaryButton(
                    text = stringResource(R.string.his_share),
                    onClick = {
                        shareError = false
                        try {
                            val intent = Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(Intent.EXTRA_TEXT, shareText)
                            }
                            context.startActivity(
                                Intent.createChooser(
                                    intent,
                                    context.getString(R.string.his_share_title)
                                )
                            )
                        } catch (_: Exception) {
                            shareError = true
                        }
                    }
                )
            }
            Box(Modifier.weight(1f)) {
                SecondaryButton(
                    text = stringResource(R.string.common_delete),
                    onClick = onDelete,
                    enabled = !isDeleting,
                    loading = isDeleting
                )
            }
        }
        if (shareError) {
            Spacer(Modifier.height(MashySpacing.s))
            InlineBanner(
                text = stringResource(R.string.his_share_error),
                tone = BannerTone.ERROR
            )
        }
        if (deleteError) {
            Spacer(Modifier.height(MashySpacing.s))
            InlineBanner(
                text = stringResource(R.string.dt2_prof_walk_delete_error),
                tone = BannerTone.ERROR
            )
            TextButton(
                text = stringResource(R.string.common_retry),
                onClick = onRetryDelete,
                enabled = !isDeleting
            )
        }
    }
}

/** GPS polyline normalised to the canvas, aspect-corrected. */
@Composable
private fun RouteMiniMap(
    points: List<Pair<Double, Double>>,
    modifier: Modifier = Modifier
) {
    val lineColor = LocalMashyColors.current.primary
    Canvas(modifier = modifier) {
        val lats = points.map { it.first }
        val lngs = points.map { it.second }
        val minLat = lats.minOrNull() ?: return@Canvas
        val maxLat = lats.maxOrNull() ?: return@Canvas
        val minLng = lngs.minOrNull() ?: return@Canvas
        val maxLng = lngs.maxOrNull() ?: return@Canvas
        val meanLat = (minLat + maxLat) / 2.0
        val meanLng = (minLng + maxLng) / 2.0
        val kmPerDegLat = 111.32
        val kmPerDegLng = 111.32 * cos(Math.toRadians(meanLat))
        val spanKmLat = (maxLat - minLat) * kmPerDegLat
        val spanKmLng = (maxLng - minLng) * kmPerDegLng
        val pad = 10f
        val availW = (size.width - pad * 2).coerceAtLeast(1f)
        val availH = (size.height - pad * 2).coerceAtLeast(1f)
        val scale = when {
            spanKmLat > 0 && spanKmLng > 0 ->
                minOf(availW / spanKmLng.toFloat(), availH / spanKmLat.toFloat())
            spanKmLat > 0 -> availH / spanKmLat.toFloat()
            spanKmLng > 0 -> availW / spanKmLng.toFloat()
            else -> return@Canvas
        }
        fun toOffset(point: Pair<Double, Double>): Offset {
            val x = size.width / 2f +
                ((point.second - meanLng) * kmPerDegLng).toFloat() * scale
            val y = size.height / 2f -
                ((point.first - meanLat) * kmPerDegLat).toFloat() * scale
            return Offset(x, y)
        }
        val mapped = points.map(::toOffset)
        for (i in 0 until mapped.size - 1) {
            drawLine(
                color = lineColor, start = mapped[i], end = mapped[i + 1],
                strokeWidth = 4f
            )
        }
        drawCircle(color = Color.Green, radius = 6f, center = mapped.first())
        drawCircle(color = Color.Red, radius = 6f, center = mapped.last())
    }
}

/**
 * R4a walk detail: large map (existing RouteMap, Esri dark
 * tiles, attribution intact) + stats panel + share + delete
 * with ConfirmSheet.
 */
@Composable
fun WalkDetailScreen(navController: NavController, walkId: Long) {
    val repository = AppContainer.repository
    val features = AppContainer.features
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val profile by repository.profileFlow().collectAsState(initial = null)
    val arabic = profile?.language == "ar"
    var walk by remember { mutableStateOf<WalkEntity?>(null) }
    var points by remember { mutableStateOf<List<Pair<Double, Double>>>(emptyList()) }
    var loaded by remember { mutableStateOf(false) }
    var loadError by remember { mutableStateOf(false) }
    var reloadToken by remember { mutableIntStateOf(0) }
    var buddyName by remember { mutableStateOf<String?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    var deleteError by remember { mutableStateOf(false) }
    var shareError by remember { mutableStateOf(false) }
    // fx_share post-walk rating from history detail (for a buddy walk
    // whose finish summary was dismissed unrated). Local only, via
    // the existing Features.rateWalker / walker_ratings store — no
    // cloud write. ratingChecked gates the stars until hasRatedWalk
    // answers, so an already-rated walk never flashes rateable.
    var ratingChecked by remember { mutableStateOf(false) }
    var ratingAlready by remember { mutableStateOf(false) }
    var ratingBusy by remember { mutableStateOf(false) }
    var ratingSaved by remember { mutableStateOf(false) }
    var ratingError by remember { mutableStateOf(false) }

    LaunchedEffect(walkId, reloadToken) {
        try {
            val w = features.getWalk(walkId)
            walk = w
            if (w != null) {
                points = features.walkRoutePoints(walkId)
                if (w.kind == WalkKind.BUDDY.name && w.buddyId != null) {
                    buddyName = features.getWalker(w.buddyId)?.name
                    ratingAlready = features.hasRatedWalk(w.id, w.buddyId)
                }
                ratingChecked = true
            }
            loaded = true
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            loadError = true
        }
    }

    WalkDetailContent(
        state = WalkDetailState(
            arabic = arabic,
            loaded = loaded,
            loadError = loadError,
            walk = walk,
            points = points,
            weightKg = profile?.weightKg ?: Constants.DEFAULT_WEIGHT_KG,
            buddyName = buddyName,
            deleting = deleting,
            deleteError = deleteError,
            shareError = shareError,
            ratingChecked = ratingChecked,
            ratingAlready = ratingAlready,
            ratingBusy = ratingBusy,
            ratingSaved = ratingSaved,
            ratingError = ratingError
        ),
        callbacks = WalkDetailCallbacks(
            onBack = { navController.popBackStack() },
            onRetry = { loadError = false; loaded = false; reloadToken++ },
            onShare = { text ->
                shareError = false
                try {
                    val intent = Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_TEXT, text)
                    }
                    context.startActivity(
                        Intent.createChooser(
                            intent,
                            context.getString(R.string.his_share_title)
                        )
                    )
                } catch (_: Exception) {
                    shareError = true
                }
            },
            onDelete = { confirmDelete = true },
            onRate = { stars ->
                val w = walk
                val buddyId = w?.buddyId
                if (!ratingBusy && !ratingSaved && !ratingAlready &&
                    w != null && buddyId != null && stars in 1..5
                ) {
                    ratingBusy = true
                    ratingError = false
                    scope.launch {
                        try {
                            if (features.rateWalker(buddyId, w.id, stars)) {
                                ratingSaved = true
                            } else {
                                ratingError = true
                            }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            ratingError = true
                        } finally {
                            ratingBusy = false
                        }
                    }
                }
            }
        )
    )

    if (confirmDelete) {
        ConfirmSheet(
            title = stringResource(R.string.prof_delete_walk_title),
            body = stringResource(R.string.prof_delete_walk_msg),
            confirmLabel = stringResource(R.string.common_delete),
            cancelLabel = stringResource(R.string.common_cancel),
            destructive = true,
            onConfirm = {
                confirmDelete = false
                if (!deleting) {
                    deleting = true
                    deleteError = false
                    scope.launch {
                        try {
                            if (repository.deleteWalk(walkId)) {
                                navController.popBackStack()
                            } else {
                                deleteError = true
                            }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            deleteError = true
                        } finally {
                            deleting = false
                        }
                    }
                }
            },
            onDismiss = { confirmDelete = false }
        )
    }
}

data class WalkDetailState(
    val arabic: Boolean = false,
    val loaded: Boolean = false,
    val loadError: Boolean = false,
    val walk: WalkEntity? = null,
    val points: List<Pair<Double, Double>> = emptyList(),
    val weightKg: Int = Constants.DEFAULT_WEIGHT_KG,
    val buddyName: String? = null,
    val deleting: Boolean = false,
    val deleteError: Boolean = false,
    val shareError: Boolean = false,
    val ratingChecked: Boolean = false,
    val ratingAlready: Boolean = false,
    val ratingBusy: Boolean = false,
    val ratingSaved: Boolean = false,
    val ratingError: Boolean = false,
    val isSample: Boolean = false
)

data class WalkDetailCallbacks(
    val onBack: () -> Unit = {},
    val onRetry: () -> Unit = {},
    val onShare: (String) -> Unit = {},
    val onDelete: () -> Unit = {},
    val onRate: (Int) -> Unit = {}
)

@Composable
fun WalkDetailContent(
    state: WalkDetailState,
    callbacks: WalkDetailCallbacks = WalkDetailCallbacks(),
    mapContent: @Composable (List<Pair<Double, Double>>) -> Unit = { points ->
        RouteMap(
            points = points,
            modifier = Modifier.fillMaxWidth().height(320.dp)
                .clip(RoundedCornerShape(MashyRadius.card))
        )
    }
) {
    val colors = LocalMashyColors.current
    val arabic = state.arabic
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.background)
            .verticalScroll(rememberScrollState())
            .padding(MashySpacing.screenMargin),
        verticalArrangement = Arrangement.spacedBy(MashySpacing.cardGap)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = callbacks.onBack) {
                Icon(
                    Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = stringResource(R.string.back),
                    tint = colors.onSurface
                )
            }
            FitText(
                text = stringResource(R.string.his_detail_title),
                style = MaterialTheme.typography.headlineMedium,
                color = colors.onSurface,
                modifier = Modifier.weight(1f)
            )
            if (state.isSample) {
                LabelChip(stringResource(R.string.design_catalog_example))
            }
        }
        when {
            state.loadError -> StateView(
                kind = StateKind.ERROR,
                title = stringResource(R.string.dt2_his_load_error),
                actionLabel = stringResource(R.string.common_retry),
                onAction = callbacks.onRetry
            )
            state.walk == null && !state.loaded -> StateView(
                kind = StateKind.LOADING,
                title = stringResource(R.string.common_loading)
            )
            state.walk == null -> StateView(
                kind = StateKind.EMPTY,
                title = stringResource(R.string.his_detail_not_found)
            )
            else -> WalkDetailBody(state, callbacks, mapContent)
        }
        Spacer(Modifier.height(MashySpacing.l))
    }
}

@Composable
private fun WalkDetailBody(
    state: WalkDetailState,
    callbacks: WalkDetailCallbacks,
    mapContent: @Composable (List<Pair<Double, Double>>) -> Unit
) {
    val colors = LocalMashyColors.current
    val arabic = state.arabic
    val walk = state.walk ?: return
    val points = state.points
    val timePart = remember(walk.startedAt, arabic) {
        val raw = SimpleDateFormat("HH:mm", Locale(if (arabic) "ar" else "en")).apply {
            timeZone = TimeZone.getTimeZone(Dates.CAIRO)
        }.format(Date(walk.startedAt))
        if (arabic) toArabicDigits(raw) else raw
    }
    val dateText = formatDisplayDate(walk.date, arabic) +
        (if (arabic) "، " else ", ") + timePart
    val isGps = walk.gpsKm != null
    val km = Constants.effectiveWalkKm(walk.steps, walk.gpsKm)
    val kcal = Constants.kcalForWalk(walk.steps, walk.gpsKm, state.weightKg)
    val mins = if (walk.durationSec > 0) ((walk.durationSec + 30) / 60).coerceAtLeast(1) else 0
    val coincident = points.size >= 2 && points.distinct().size == 1
    val kindText = if (walk.kind == WalkKind.BUDDY.name) {
        stringResource(
            R.string.home_walk_buddy_fmt,
            state.buddyName ?: stringResource(R.string.chat_walker_fallback)
        )
    } else {
        stringResource(R.string.home_walk_solo)
    }
    val shareText = dateText + "\n" + kindText + "\n" +
        pluralStringResource(R.plurals.his_steps_fmt, walk.steps, formatNum(walk.steps.toLong(), arabic)) +
        " · " + pluralStringResource(R.plurals.his_duration_min_fmt, mins, formatNum(mins.toLong(), arabic)) +
        " · " + stringResource(R.string.his_distance_fmt, formatKm(km, arabic)) +
        " · " + pluralStringResource(R.plurals.his_kcal_fmt, kcal.roundToInt(), formatKcal(kcal, arabic))

    FitText(
        text = dateText,
        style = MaterialTheme.typography.titleLarge,
        color = colors.onSurface
    )
    Row(
        horizontalArrangement = Arrangement.spacedBy(MashySpacing.s),
        verticalAlignment = Alignment.CenterVertically
    ) {
        LabelChip(
            stringResource(
                if (walk.isDetected) R.string.his_source_detected
                else R.string.his_source_live
            )
        )
        FitText(
            text = kindText,
            style = MaterialTheme.typography.bodyMedium,
            color = colors.onSurfaceVariant,
            modifier = Modifier.weight(1f)
        )
    }

    // Large map first; honest no-route state otherwise.
    if (points.size < 2) {
        DesignCard {
            Text(
                stringResource(R.string.his_no_gps),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.onSurfaceVariant
            )
        }
    } else if (coincident) {
        DesignCard {
            Text(
                stringResource(R.string.his_no_gps_single),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.onSurfaceVariant
            )
        }
    } else {
        mapContent(points)
        Row(horizontalArrangement = Arrangement.spacedBy(MashySpacing.m)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("● ", color = Color.Green, style = MaterialTheme.typography.bodySmall)
                FitText(
                    stringResource(R.string.his_map_start),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("● ", color = Color.Red, style = MaterialTheme.typography.bodySmall)
                FitText(
                    stringResource(R.string.his_map_end),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant
                )
            }
        }
    }

    FitText(
        text = stringResource(R.string.his_detail_stats),
        style = MaterialTheme.typography.titleMedium,
        color = colors.onSurfaceVariant
    )
    Row(horizontalArrangement = Arrangement.spacedBy(MashySpacing.cardGap)) {
        MetricTile(
            icon = Icons.Outlined.Place,
            value = formatKm(km, arabic) + " " + stringResource(R.string.common_km),
            label = stringResource(R.string.his_stat_distance),
            color = colors.metricDistance,
            modifier = Modifier.weight(1f)
        )
        MetricTile(
            icon = Icons.Outlined.Timer,
            value = pluralStringResource(
                R.plurals.his_duration_min_fmt, mins,
                formatNum(mins.toLong(), arabic)
            ),
            label = stringResource(R.string.his_stat_time),
            color = colors.metricActive,
            modifier = Modifier.weight(1f)
        )
    }
    Row(horizontalArrangement = Arrangement.spacedBy(MashySpacing.cardGap)) {
        val pace = if (isGps && walk.durationSec > 0) {
            HealthMath.paceMinPerKm(walk.gpsKm, walk.durationSec)
        } else {
            null
        }
        MetricTile(
            icon = Icons.Outlined.Timer,
            value = pace?.let {
                formatPace(it, arabic) + " /" + stringResource(R.string.common_km)
            } ?: stringResource(R.string.health_none_yet),
            label = stringResource(R.string.his_stat_pace),
            color = colors.metricActive,
            modifier = Modifier.weight(1f)
        )
        val gain = if (isGps) HealthMath.elevationGainM(walk.routeJson) else null
        MetricTile(
            icon = Icons.Outlined.Place,
            value = gain?.let {
                formatNum(it.roundToInt(), arabic) + " " +
                    if (arabic) "م" else "m"
            } ?: stringResource(R.string.health_none_yet),
            label = stringResource(R.string.his_stat_elevation),
            color = colors.metricDistance,
            modifier = Modifier.weight(1f)
        )
    }
    Row(horizontalArrangement = Arrangement.spacedBy(MashySpacing.cardGap)) {
        MetricTile(
            icon = Icons.Outlined.LocalFireDepartment,
            value = pluralStringResource(
                R.plurals.his_kcal_fmt, kcal.roundToInt(),
                formatKcal(kcal, arabic)
            ),
            label = stringResource(R.string.his_stat_calories),
            color = colors.metricCalories,
            modifier = Modifier.weight(1f)
        )
        MetricTile(
            icon = Icons.AutoMirrored.Filled.DirectionsWalk,
            value = formatNum(walk.steps, arabic),
            label = stringResource(R.string.his_stat_steps),
            color = colors.metricSteps,
            modifier = Modifier.weight(1f)
        )
    }
    FitText(
        text = stringResource(
            if (isGps) R.string.live_gps_distance
            else R.string.live_estimated_distance
        ) + " · " + stringResource(R.string.his_kcal_note),
        style = MaterialTheme.typography.bodySmall,
        color = colors.onSurfaceVariant
    )
    // fx_share: rate a finished buddy walk from its detail. Stars
    // only select; the explicit Confirm button saves (a rating is
    // one-per-walk and cannot be changed, so no tap-to-save).
    if (walk.kind == WalkKind.BUDDY.name && walk.buddyId != null &&
        walk.status == WalkStatus.FINISHED.name && state.ratingChecked
    ) {
        DesignCard {
            FitText(
                text = if (state.buddyName != null) {
                    stringResource(
                        R.string.fx_share_rate_title, state.buddyName
                    )
                } else {
                    stringResource(R.string.fx_share_rate_title_generic)
                },
                style = MaterialTheme.typography.titleMedium,
                color = colors.onSurface
            )
            Spacer(Modifier.height(MashySpacing.xs))
            when {
                state.ratingSaved -> FitText(
                    text = stringResource(R.string.fx_share_rate_saved),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.primary
                )
                state.ratingAlready -> FitText(
                    text = stringResource(R.string.fx_share_rate_already),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurfaceVariant
                )
                else -> {
                    var selectedStars by remember(walk.id) {
                        mutableIntStateOf(0)
                    }
                    Text(
                        text = stringResource(R.string.fx_share_rate_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant
                    )
                    Row(
                        horizontalArrangement = Arrangement
                            .spacedBy(MashySpacing.xs)
                    ) {
                        for (star in 1..5) {
                            MaterialIconButton(
                                onClick = { selectedStars = star },
                                enabled = !state.ratingBusy
                            ) {
                                Icon(
                                    Icons.Filled.Star,
                                    contentDescription = stringResource(
                                        R.string.fx_share_rate_star_desc,
                                        star
                                    ),
                                    modifier = Modifier.size(
                                        if (star <= selectedStars) 32.dp
                                        else 24.dp
                                    ),
                                    tint = if (star <= selectedStars) {
                                        colors.primary
                                    } else {
                                        colors.onSurfaceVariant
                                    }
                                )
                            }
                        }
                    }
                    PrimaryButton(
                        text = stringResource(
                            R.string.fx_share_rate_confirm
                        ),
                        onClick = { callbacks.onRate(selectedStars) },
                        enabled = selectedStars in 1..5 &&
                            !state.ratingBusy,
                        loading = state.ratingBusy
                    )
                    if (state.ratingError) {
                        Spacer(Modifier.height(MashySpacing.s))
                        InlineBanner(
                            text = stringResource(
                                R.string.fx_share_rate_error
                            ),
                            tone = BannerTone.ERROR
                        )
                    }
                }
            }
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(MashySpacing.s)) {
        Box(Modifier.weight(1f)) {
            SecondaryButton(
                text = stringResource(R.string.his_share),
                onClick = { callbacks.onShare(shareText) }
            )
        }
        Box(Modifier.weight(1f)) {
            SecondaryButton(
                text = stringResource(R.string.common_delete),
                onClick = callbacks.onDelete,
                enabled = !state.deleting,
                loading = state.deleting
            )
        }
    }
    if (state.shareError) {
        InlineBanner(
            text = stringResource(R.string.his_share_error),
            tone = BannerTone.ERROR
        )
    }
    if (state.deleteError) {
        InlineBanner(
            text = stringResource(R.string.his_delete_error),
            tone = BannerTone.ERROR
        )
    }
}

/** Screenshot sample states, clearly labelled مثال/Example. */
internal fun historySampleState(arabic: Boolean): HistoryState {
    fun walk(
        id: Long, date: String, steps: Int, durationSec: Int,
        gpsKm: Double?, route: String?, detected: Boolean = false
    ) = WalkEntity(
        id = id,
        startedAt = LocalDate.parse(date)
            .atTime(18, 30).atZone(Dates.CAIRO).toInstant().toEpochMilli(),
        endedAt = null,
        durationSec = durationSec,
        steps = steps,
        gpsKm = gpsKm,
        routeJson = route,
        date = date,
        status = "FINISHED",
        isDetected = detected
    )
    val route = "[[30.0131,31.2089],[30.0150,31.2120],[30.0175,31.2145],[30.0200,31.2130]]"
    return HistoryState(
        arabic = arabic,
        loaded = true,
        walks = listOf(
            walk(3, "2026-12-11", 8420, 3600, 6.2, route),
            walk(2, "2026-12-09", 6100, 2700, null, null, detected = true),
            walk(1, "2026-11-28", 10400, 4500, 7.8, route)
        ),
        pending = listOf(
            DetectedWorkoutEntity(
                id = 1,
                startedAtMs = LocalDate.of(2026, 12, 12)
                    .atTime(7, 0).atZone(Dates.CAIRO).toInstant().toEpochMilli(),
                endedAtMs = LocalDate.of(2026, 12, 12)
                    .atTime(7, 35).atZone(Dates.CAIRO).toInstant().toEpochMilli(),
                steps = 3200,
                kind = "WALK"
            )
        ),
        hasMore = false,
        isSample = true
    )
}

internal fun historyEmptySampleState(arabic: Boolean) = HistoryState(
    arabic = arabic, loaded = true, walks = emptyList(), isSample = true
)

internal fun walkDetailSampleState(arabic: Boolean): WalkDetailState {
    val route = "[[30.0131,31.2089,20],[30.0150,31.2120,24],[30.0175,31.2145,31],[30.0200,31.2130,28]]"
    return WalkDetailState(
        arabic = arabic,
        loaded = true,
        walk = WalkEntity(
            id = 3,
            startedAt = LocalDate.of(2026, 12, 11)
                .atTime(18, 30).atZone(Dates.CAIRO).toInstant().toEpochMilli(),
            endedAt = null,
            durationSec = 3600,
            steps = 8420,
            gpsKm = 6.2,
            routeJson = route,
            date = "2026-12-11",
            status = "FINISHED"
        ),
        points = listOf(
            30.0131 to 31.2089, 30.0150 to 31.2120,
            30.0175 to 31.2145, 30.0200 to 31.2130
        ),
        isSample = true
    )
}
