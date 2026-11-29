package com.mashy.walkers.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Card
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
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import com.mashy.walkers.AppContainer
import com.mashy.walkers.R
import com.mashy.walkers.data.Constants
import com.mashy.walkers.data.WalkEntity
import com.mashy.walkers.ui.ErrorText
import com.mashy.walkers.ui.formatKcal
import com.mashy.walkers.ui.formatKm
import com.mashy.walkers.ui.formatNum
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private const val PAGE_SIZE = 20

/**
 * Full walk history (paginated, Load more). Each walk shows its date, steps,
 * duration and distance (GPS km when present, otherwise the estimate), plus
 * a route mini-map: the GPS polyline drawn on a Canvas, normalised to the
 * canvas. Fewer than 2 points shows "No GPS track for this walk".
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
    var loaded by remember { mutableStateOf(false) }
    var loadError by remember { mutableStateOf(false) }

    fun load(reset: Boolean) {
        scope.launch {
            loading = true
            try {
                val at = if (reset) 0 else offset
                val page = repository.walksPage(PAGE_SIZE, at)
                walks = if (reset) page else walks + page
                offset = at + page.size
                hasMore = page.size == PAGE_SIZE
                loaded = true
                loadError = false
            } catch (e: Exception) {
                loadError = true
            } finally {
                loading = false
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
        if (!loaded) {
            item { Text(stringResource(R.string.common_loading)) }
        } else if (walks.isEmpty()) {
            item { Text(stringResource(R.string.his_no_walks)) }
        }
        if (loadError) {
            item { ErrorText(stringResource(R.string.dt2_his_load_error)) }
        }
        items(walks, key = { it.id }) { walk ->
            WalkHistoryCard(
                walk = walk,
                arabic = arabic,
                weightKg = profile?.weightKg ?: Constants.DEFAULT_WEIGHT_KG
            )
            Spacer(Modifier.height(12.dp))
        }
        if (hasMore && loaded) {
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
        }
    }
}

@Composable
private fun WalkHistoryCard(walk: WalkEntity, arabic: Boolean, weightKg: Int) {
    val repository = AppContainer.repository
    val points = remember(walk.routeJson) { repository.decodePoints(walk.routeJson) }
    val dateText = remember(walk.startedAt) {
        SimpleDateFormat("d MMM yyyy, HH:mm", Locale(if (arabic) "ar" else "en")).format(Date(walk.startedAt))
    }
    val km = walk.gpsKm ?: Constants.kmForSteps(walk.steps)
    val kcal = Constants.kcalForSteps(walk.steps, weightKg)
    // A walk under a minute used to read "0 min" — show at least 1 min.
    val mins = if (walk.durationSec > 0) (walk.durationSec / 60).coerceAtLeast(1) else 0

    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Text(dateText, style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(4.dp))
            Text(
                text = stringResource(
                    R.string.his_steps_fmt,
                    formatNum(walk.steps.toLong(), arabic)
                ) + " · " + stringResource(
                    R.string.his_duration_fmt,
                    mins
                ) + " · " + stringResource(
                    R.string.his_distance_fmt,
                    formatKm(km, arabic)
                ) + " · " + stringResource(
                    R.string.his_kcal_fmt,
                    formatKcal(kcal, arabic)
                ),
                style = MaterialTheme.typography.bodyMedium
            )
            Spacer(Modifier.height(12.dp))
            if (points.size < 2) {
                Text(
                    stringResource(R.string.his_no_gps),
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
        }
    }
}

/** Draws the GPS polyline normalised to the canvas, with start/end dots. */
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
        val latRange = (maxLat - minLat).takeIf { it > 0 } ?: 1.0
        val lngRange = (maxLng - minLng).takeIf { it > 0 } ?: 1.0
        val pad = 16f
        fun toOffset(point: Pair<Double, Double>): Offset {
            val x = pad + ((point.second - minLng) / lngRange).toFloat() *
                (size.width - pad * 2)
            // Latitude grows upwards; canvas y grows downwards.
            val y = pad + (1f - ((point.first - minLat) / latRange).toFloat()) *
                (size.height - pad * 2)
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
