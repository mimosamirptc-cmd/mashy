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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableStateSetOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import com.mashy.walkers.AppContainer
import com.mashy.walkers.R
import com.mashy.walkers.data.Constants
import com.mashy.walkers.data.WalkEntity
import com.mashy.walkers.ui.ConfirmSheet
import com.mashy.walkers.ui.ErrorText
import com.mashy.walkers.ui.formatDisplayDate
import com.mashy.walkers.ui.formatKcal
import com.mashy.walkers.ui.formatKm
import com.mashy.walkers.ui.formatNum
import com.mashy.walkers.ui.toArabicDigits
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.cos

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
    var deleteError by remember { mutableStateOf(false) }
    // Which walk's delete owns the current deleteError (null when no
    // error is shown): a delete's success must clear the error only
    // when it owns it. Without this, delete A succeeding cleared
    // delete B's timeout error although B never ran.
    var deleteErrorWalkId by remember { mutableStateOf<Long?>(null) }
    fun setDeleteError(walkId: Long) {
        deleteError = true
        deleteErrorWalkId = walkId
    }
    fun clearDeleteErrorIfOwnedBy(walkId: Long) {
        if (deleteErrorWalkId == walkId) {
            deleteError = false
            deleteErrorWalkId = null
        }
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
    val deletingWalkIds = remember { mutableStateSetOf<Long>() }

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

    LaunchedEffect(Unit) { load(reset = true) }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp)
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
                    modifier = Modifier.padding(bottom = 4.dp)
                )
            }
        }
        // Separate states (M11): loading, error+retry, and empty are
        // distinct — a load failure never shows "Loading" and the error
        // at the same time, and it always offers a Retry.
        if (!loaded && loadError) {
            item { ErrorText(stringResource(R.string.dt2_his_load_error)) }
            item {
                Spacer(Modifier.height(8.dp))
                Button(enabled = !loading, onClick = { load(reset = true) }) {
                    Text(stringResource(R.string.common_retry))
                }
            }
        } else if (!loaded) {
            item { Text(stringResource(R.string.common_loading)) }
        } else if (walks.isEmpty()) {
            item { Text(stringResource(R.string.his_no_walks)) }
        }
        if (loaded && loadError) {
            // A "load more" failure: keep the loaded walks, show the
            // error with a retry for the next page.
            item { ErrorText(stringResource(R.string.dt2_his_load_error)) }
            item {
                Spacer(Modifier.height(8.dp))
                OutlinedButton(enabled = !loading, onClick = { load(reset = false) }) {
                    Text(stringResource(R.string.common_retry))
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
                isDeleting = walk.id in deletingWalkIds,
                deleteError = deleteError && deleteErrorWalkId == walk.id,
                onDelete = { deleteWalk = walk }
            )
            Spacer(Modifier.height(12.dp))
        }
        if (hasMore && loaded && !loadError) {
            item {
                OutlinedButton(
                    enabled = !loading,
                    onClick = { load(reset = false) },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(stringResource(R.string.common_load_more))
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
                    color = MaterialTheme.colorScheme.onSurfaceVariant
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
                // L-19: mark this row deleting synchronously, before the
                // launch — the row dims and its Delete disables at once.
                deletingWalkIds += walk.id
                scope.launch {
                    try {
                    // Serialised against other deletes FIRST: a delete
                    // holds `loading` too (see below), so waiting on
                    // `loading` here would mistake a slow first delete
                    // for a hung load. Wait on the delete flag instead.
                    // Bounded (~5 s), like the load wait: a delete that
                    // never finishes must not hang this one silently.
                    // On timeout this delete simply did not run — show
                    // the error so the user can retry. It touches
                    // neither loadGen nor `loading`, so a first delete
                    // that then succeeds is not reported as a failure.
                    var waitedDeleteMs = 0
                    while (deleteInFlight && waitedDeleteMs < 5000) {
                        delay(50)
                        waitedDeleteMs += 50
                    }
                    if (deleteInFlight) {
                        setDeleteError(walk.id)
                        return@launch
                    }
                    // Serialised against loads: wait for any in-flight
                    // load to finish, then hold `loading` for the delete
                    // itself so load()'s busy guard blocks a new load
                    // starting mid-delete. Without this, a load's offset
                    // write could overwrite the delete's offset update
                    // and the next page would skip one row.
                    // Bounded wait (~5 s): a load that never finishes
                    // must not hang the delete silently with the confirm
                    // sheet already dismissed — show the delete error
                    // instead so the user can retry.
                    var waitedMs = 0
                    while (loading && waitedMs < 5000) {
                        delay(50)
                        waitedMs += 50
                    }
                    if (loading) {
                        setDeleteError(walk.id)
                        // The list itself is loaded — only the delete
                        // failed — so mark it loaded: otherwise the
                        // screen keeps reading "Loading" with nothing
                        // in flight until the user hits Retry.
                        loaded = true
                        // Bump the generation before resetting the load
                        // guard: the hung load is still in flight, and
                        // without the bump its writes (and its finally
                        // clearing `loading`) would land on top of the
                        // next load or delete. A load that genuinely
                        // never finishes would otherwise also leave
                        // loading true forever and Load-more / Retry
                        // disabled.
                        loadGen++
                        loading = false
                    } else {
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
                                // Scoped clear: only this delete's own
                                // error is cleared — a timeout error owned
                                // by another delete that never ran survives.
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
                    }
                    } finally {
                        // L-19: clear only this walk's entry on every
                        // path, including the timeout early-returns
                        // above — another walk's delete is untouched.
                        deletingWalkIds -= walk.id
                    }
                }
                deleteWalk = null
            },
            onDismiss = { deleteWalk = null }
        )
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
    onDelete: () -> Unit
) {
    val repository = AppContainer.repository
    val context = LocalContext.current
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
    // WalkEntity stores no weight, so kcal is always computed at the
    // CURRENT weight (L4): label it as such instead of silently
    // rewriting history when the weight changes.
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
        stringResource(R.string.his_steps_fmt, formatNum(walk.steps.toLong(), arabic)) +
        " · " + stringResource(R.string.his_duration_min_fmt, formatNum(mins.toLong(), arabic)) +
        " · " + stringResource(R.string.his_distance_fmt, formatKm(km, arabic)) +
        " · " + stringResource(R.string.his_kcal_fmt, formatKcal(kcal, arabic))

    // L-19: a deleting row is dimmed so the in-flight delete is visible.
    Card(modifier = Modifier.fillMaxWidth().alpha(if (isDeleting) 0.6f else 1f)) {
        Column(Modifier.padding(16.dp)) {
            Text(dateText, style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(4.dp))
            Text(
                text = stringResource(
                    R.string.his_steps_fmt,
                    formatNum(walk.steps.toLong(), arabic)
                ) + " · " + stringResource(
                    R.string.his_duration_min_fmt,
                    formatNum(mins.toLong(), arabic)
                ) + " · " + stringResource(
                    R.string.his_distance_fmt,
                    formatKm(km, arabic)
                ) + " · " + stringResource(
                    R.string.his_kcal_fmt,
                    formatKcal(kcal, arabic)
                ),
                style = MaterialTheme.typography.bodyMedium
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = stringResource(
                    if (isGps) R.string.live_gps_distance else R.string.live_estimated_distance
                ) + " · " + stringResource(R.string.his_kcal_note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(12.dp))
            if (points.size < 2) {
                Text(
                    stringResource(R.string.his_no_gps),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else if (coincident) {
                // One dot would sit exactly over the other (M12): say so
                // instead of drawing a red dot over the green start dot.
                Text(
                    stringResource(R.string.his_no_gps_single),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                RouteMiniMap(points = points)
                Spacer(modifier = Modifier.height(4.dp))
                // Legend for the green start / red end dots.
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("● ", color = Color.Green, style = MaterialTheme.typography.bodySmall)
                        Text(stringResource(R.string.his_map_start), style = MaterialTheme.typography.bodySmall)
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("● ", color = Color.Red, style = MaterialTheme.typography.bodySmall)
                        Text(stringResource(R.string.his_map_end), style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = {
                        val intent = Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(Intent.EXTRA_TEXT, shareText)
                        }
                        context.startActivity(
                            Intent.createChooser(intent, context.getString(R.string.his_share_title))
                        )
                    }
                ) {
                    Text(stringResource(R.string.his_share))
                }
                OutlinedButton(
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
                    Text(stringResource(R.string.common_delete))
                }
            }
            // L-19: the delete error is attached to this row, not a
            // global banner — it says which walk failed to delete.
            if (deleteError) {
                Spacer(modifier = Modifier.height(8.dp))
                ErrorText(stringResource(R.string.dt2_prof_walk_delete_error))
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
