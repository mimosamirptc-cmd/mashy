package com.mashy.walkers.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.mashy.walkers.R
import com.mashy.walkers.ui.theme.MashyGreen
import kotlinx.serialization.json.Json
import java.text.NumberFormat
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.ResolverStyle
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.roundToInt

private val ARABIC_INDIC = charArrayOf('٠', '١', '٢', '٣', '٤', '٥', '٦', '٧', '٨', '٩')

// Defect 8 (whole-app polish) — one shared design language, taken from
// the references the user sent, so every screen feels like the same app
// instead of per-screen guesses:
// - Samsung Health: big soft cards (~24-28dp corners, generous padding),
//   bold section titles, big hero numbers, muted secondary labels,
//   generous vertical rhythm between sections.
// - Google Fit: airy whitespace, a hero number with a coloured bold
//   metric row (value over small grey label), list rows with an icon +
//   title + subtitle and a right-aligned value, section headers.
// - Apple Health: bold section titles, coloured chart cards.
// No behaviour, data, navigation or string changes live here — only the
// shared shapes, spacing and typography the screens below use.

/** Corner radius of every content card (Samsung Health's soft cards). */
val MashyCardShape = RoundedCornerShape(24.dp)

/** Horizontal margin of a screen's content column. */
val MashyScreenSidePadding = 20.dp

/** Gap between major sections on a screen (Samsung Health's rhythm). */
val MashySectionGap = 20.dp

/** Gap between two cards inside one section. */
val MashyCardGap = 16.dp

/** Inner padding of a content card. */
val MashyCardPadding = 20.dp

/**
 * The app's standard content card: 24dp corners, soft 2dp elevation,
 * 20dp inner padding. Same look on every screen. Pass [onClick] only
 * for cards that are already tappable — it changes nothing else.
 */
@Composable
fun MashyCard(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    if (onClick != null) {
        Card(
            onClick = onClick,
            modifier = modifier,
            shape = MashyCardShape,
            elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
        ) {
            Column(modifier = Modifier.fillMaxWidth().padding(MashyCardPadding), content = content)
        }
    } else {
        Card(
            modifier = modifier,
            shape = MashyCardShape,
            elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
        ) {
            Column(modifier = Modifier.fillMaxWidth().padding(MashyCardPadding), content = content)
        }
    }
}

/**
 * A section/card title in the shared scale: titleLarge bold, one line
 * with an ellipsis (D12) — the bold headers of Google Fit / Apple
 * Health, replacing the mixed titleMedium / titleSmall headers.
 */
@Composable
fun SectionTitle(
    text: String,
    modifier: Modifier = Modifier
) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleLarge,
        fontWeight = FontWeight.Bold,
        maxLines = 1,
        softWrap = false,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier
    )
}

/** Convert Latin digits in [text] to Arabic-Indic digits. */
fun toArabicDigits(text: String): String =
    text.map { if (it in '0'..'9') ARABIC_INDIC[it - '0'] else it }.joinToString("")

/**
 * Format an integer with grouping, using Arabic-Indic digits when [arabic]
 * is true (profile language "ar"), Latin digits otherwise.
 */
fun formatNum(n: Int, arabic: Boolean): String {
    val grouped = NumberFormat.getIntegerInstance(Locale.US).format(n)
    // Arabic grouping separator is ٬ (U+066C); ٫ (U+066B) is the DECIMAL separator used by the decimal fix
    // in formatKm) — a Latin comma must never leak into Arabic numbers.
    return if (arabic) toArabicDigits(grouped.replace(',', '٬')) else grouped
}

/** Format a long the same way as [formatNum]. */
fun formatNum(n: Long, arabic: Boolean): String {
    val grouped = NumberFormat.getIntegerInstance(Locale.US).format(n)
    return if (arabic) toArabicDigits(grouped.replace(',', '٬')) else grouped
}

/**
 * Plain digits with NO grouping, for numbers that are not counts: years,
 * days of month. Grouping would turn 2026 into "2,026" (D2, round 50 —
 * the fallback date showed "1 December 2,026"). Counts (steps, kcal,
 * goals) still go through [formatNum]; years and days go through here.
 */
fun formatPlainInt(n: Int, arabic: Boolean): String =
    if (arabic) toArabicDigits(n.toString()) else n.toString()

/** Join names with a locale-correct separator (Arabic uses ، not a Latin comma). */
fun joinNames(names: List<String>, arabic: Boolean): String =
    names.joinToString(if (arabic) "، " else ", ")

/**
 * Format kilometres: two decimals under 1 km (0.42 km, not 0.4 km), one
 * decimal otherwise. In Arabic mode the decimal separator is ٫, not ".".
 * R7-7: the sub-1 km value is clamped to 0.99 — "%.2f" rounded 0.999 up
 * to "1.00", which read as a 1 km value while still labelled sub-1 km.
 */
fun formatKm(km: Double, arabic: Boolean): String {
    val text = if (km < 1.0) "%.2f".format(Locale.US, km.coerceIn(0.0, 0.99)) else "%.1f".format(Locale.US, km)
    return if (arabic) toArabicDigits(text.replace('.', '٫')) else text
}

/** Format kilocalories as a whole number, rounded (not truncated). */
fun formatKcal(kcal: Double, arabic: Boolean): String =
    formatNum(kcal.roundToInt(), arabic)

/**
 * Format a pace in minutes per km as "M:SS" (e.g. 6:30 for 6.5 min/km).
 * Seconds are rounded to the nearest whole second. Arabic-Indic digits
 * when [arabic] is true (profile language "ar").
 */
fun formatPace(minPerKm: Double, arabic: Boolean): String {
    val totalSec = (minPerKm * 60).roundToInt()
    val m = totalSec / 60
    val s = totalSec % 60
    val text = "%d:%02d".format(Locale.US, m, s)
    return if (arabic) toArabicDigits(text) else text
}

/** Format a duration in seconds as HH:MM:SS (or MM:SS under one hour). */
fun formatDuration(totalSec: Long, arabic: Boolean): String {
    val h = totalSec / 3600
    val m = (totalSec % 3600) / 60
    val s = totalSec % 60
    val text = if (h > 0) "%02d:%02d:%02d".format(Locale.US, h, m, s) else "%02d:%02d".format(Locale.US, m, s)
    return if (arabic) toArabicDigits(text) else text
}

/**
 * Strictly parse an ISO yyyy-MM-dd date, or null when the text is not
 * a real calendar date. Unlike Dates.parse (SMART: "2026-02-30"
 * silently resolves to 2026-02-28), this rejects an impossible
 * day-of-month — exact yyyy-MM-dd shape plus ISO_LOCAL_DATE with an
 * explicit STRICT resolver, the same approach as
 * Repository.isValidBackupDate (round 22 L-4), shared here because
 * that validator is private to Repository. Never throws.
 */
fun parseStrictIsoDate(date: String): LocalDate? {
    if (!Regex("^\\d{4}-\\d{2}-\\d{2}$").matches(date)) return null
    return try {
        LocalDate.parse(
            date,
            DateTimeFormatter.ISO_LOCAL_DATE.withResolverStyle(ResolverStyle.STRICT)
        )
    } catch (_: Exception) {
        null
    }
}

/** Display an ISO date ("2026-11-30") in the profile locale, e.g. "30 Nov 2026". */
fun formatDisplayDate(isoDate: String, arabic: Boolean): String {
    // LOW-3 (round 24): strict parse — an unparseable stored date such
    // as "2026-02-30" must fall back to the raw string, never display
    // as a different (resolved) date such as 28 Feb 2026.
    val d = parseStrictIsoDate(isoDate) ?: return isoDate
    return try {
        val month = d.month.getDisplayName(TextStyle.FULL, Locale(if (arabic) "ar" else "en"))
        // D2 (round 50): day and year are NOT counts — formatNum's
        // grouping turned 2026 into "2,026".
        "${formatPlainInt(d.dayOfMonth, arabic)} $month ${formatPlainInt(d.year, arabic)}"
    } catch (_: Exception) {
        isoDate
    }
}

/** Display an "HH:mm" time in the profile locale (Arabic-Indic digits in AR). */
fun formatDisplayTime(hhmm: String, arabic: Boolean): String {
    val parts = hhmm.split(":")
    val h = parts.getOrNull(0)?.toIntOrNull() ?: return hhmm
    val m = parts.getOrNull(1)?.toIntOrNull() ?: return hhmm
    val text = "%02d:%02d".format(Locale.US, h, m)
    return if (arabic) toArabicDigits(text) else text
}

/** Decode a JSON array of strings (walker badges / achievements). Never throws. */
fun decodeStringList(json: String?): List<String> {
    if (json.isNullOrBlank()) return emptyList()
    return try {
        Json.decodeFromString<List<String>>(json)
    } catch (_: Exception) {
        emptyList()
    }
}

/**
 * Circular step progress ring. [progress] is 0..1 (clamped). The centre shows
 * [centreTop] (steps) above [centreBottom] (goal label).
 */
@Composable
fun StepRing(
    progress: Float,
    centreTop: String,
    centreBottom: String,
    modifier: Modifier = Modifier,
    size: Dp = 220.dp,
    trackColor: Color = MaterialTheme.colorScheme.surfaceVariant,
    progressColor: Color = MashyGreen
) {
    Box(modifier = modifier.size(size), contentAlignment = Alignment.Center) {
        Canvas(modifier = Modifier.size(size)) {
            val stroke = 18.dp.toPx()
            val inset = stroke / 2f
            drawArc(
                color = trackColor,
                startAngle = -90f,
                sweepAngle = 360f,
                useCenter = false,
                topLeft = Offset(inset, inset),
                size = Size(size.toPx() - stroke, size.toPx() - stroke),
                style = Stroke(width = stroke, cap = StrokeCap.Round)
            )
            drawArc(
                color = progressColor,
                startAngle = -90f,
                // No minimum sweep: at 0 steps the ring shows no sliver.
                sweepAngle = 360f * progress.coerceIn(0f, 1f),
                useCenter = false,
                topLeft = Offset(inset, inset),
                size = Size(size.toPx() - stroke, size.toPx() - stroke),
                style = Stroke(width = stroke, cap = StrokeCap.Round)
            )
        }
        // Centre text shrinks instead of clipping: large goals (20,000)
        // render a long grouped number, so the top line drops a size and
        // both lines stay on one line with an ellipsis as a last resort.
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.padding(horizontal = 20.dp)
        ) {
            Text(
                text = centreTop,
                style = if (centreTop.length > 7) MaterialTheme.typography.titleLarge
                else MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
                maxLines = 1,
                softWrap = false,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
            )
            Text(
                text = centreBottom,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                maxLines = 1,
                softWrap = false,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
            )
        }
    }
}

/** Small red error line.
 * D12 note (round 3, L-8 decision): the D12 triple is deliberately NOT
 * applied here (or to [SuccessText] below) — these are message banners,
 * not labels, and truncating an error/success message to one line could
 * hide information the user needs to act on. Do not re-flag this site. */
@Composable
fun ErrorText(text: String, modifier: Modifier = Modifier) {
    if (text.isNotBlank()) {
        Text(
            text = text,
            color = MaterialTheme.colorScheme.error,
            style = MaterialTheme.typography.bodyMedium,
            modifier = modifier.fillMaxWidth()
        )
    }
}

/** Small green success line. */
@Composable
fun SuccessText(text: String, modifier: Modifier = Modifier) {
    if (text.isNotBlank()) {
        Text(
            text = text,
            color = MashyGreen,
            style = MaterialTheme.typography.bodyMedium,
            modifier = modifier.fillMaxWidth()
        )
    }
}

/**
 * In-app bottom sheet asking the user to confirm a destructive action.
 * Always has Back (dismiss, no action) and Confirm. Nothing is ever
 * blocked / cancelled / deleted without the user tapping Confirm here.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConfirmSheet(
    title: String,
    message: String,
    confirmLabel: String = stringResource(R.string.confirm),
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    // One-shot: the Confirm button disables itself synchronously on the
    // first tap, so a rapid double-tap can never run onConfirm twice
    // (two concurrent imports neutering Undo, a double delete showing a
    // false error). The guard lives here so EVERY ConfirmSheet in the
    // app is safe regardless of its caller.
    var confirmed by remember { mutableStateOf(false) }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 32.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text(text = message, style = MaterialTheme.typography.bodyMedium)
            Spacer(modifier = Modifier.height(20.dp))
            Button(
                onClick = {
                    if (!confirmed) {
                        confirmed = true
                        onConfirm()
                    }
                },
                enabled = !confirmed,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = confirmLabel,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(modifier = Modifier.height(8.dp))
            OutlinedButton(onClick = onDismiss, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.common_cancel))
            }
        }
    }
}
