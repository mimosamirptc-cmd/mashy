package com.mashy.walkers.data

import java.time.Instant
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Pure CSV builders for the History export (fx_share). No Android
 * types: the screen writes these strings to cache files and shares
 * them with the same FileProvider share-sheet pattern as the JSON
 * backup export in ProfileScreen.
 *
 * Format rules (unit-tested in CsvExportTest):
 * - RFC 4180 escaping: a field containing a comma, quote or line
 *   break is wrapped in double quotes and inner quotes are doubled.
 * - Spreadsheet formula guard: a text field starting with =, +, -
 *   or @ is prefixed with a single quote so Excel/Sheets never
 *   evaluate exported data (e.g. a buddy id) as a formula.
 * - CRLF line endings, a header row always (even when empty), and
 *   chronological order regardless of input order.
 * - Numbers are Locale.US so the decimal point never becomes a
 *   comma that would split a column.
 * - Distance/kcal use the F5 rules: effectiveWalkKm / kcalForWalk,
 *   so a GPS walk whose steps were missed still exports its real
 *   distance. The raw gps_km column stays beside it, blank when
 *   the walk had no GPS.
 */
object CsvExport {

    const val WALKS_FILE_NAME = "mashy-walks.csv"
    const val DAILY_STEPS_FILE_NAME = "mashy-daily-steps.csv"

    val WALKS_HEADER = listOf(
        "walk_id", "date", "started_at", "ended_at", "duration_sec",
        "steps", "distance_km", "gps_km", "kcal", "kind", "status",
        "detected", "buddy_id"
    )

    val DAILY_STEPS_HEADER = listOf(
        "date", "steps", "goal", "goal_met", "live_walk_steps",
        "health_steps", "manual_steps", "background_steps"
    )

    private val isoLocal: DateTimeFormatter =
        DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss", Locale.US)

    /** One CSV field, escaped. Public for tests / reuse. */
    fun escape(field: String): String {
        val guarded = if (field.firstOrNull() in setOf('=', '+', '-', '@')) {
            "'$field"
        } else {
            field
        }
        return if (guarded.any { it == ',' || it == '"' || it == '\n' || it == '\r' }) {
            "\"" + guarded.replace("\"", "\"\"") + "\""
        } else {
            guarded
        }
    }

    private fun row(fields: List<String>): String =
        fields.joinToString(",") { escape(it) }

    private fun decimal(value: Double, places: Int): String =
        String.format(Locale.US, "%.${places}f", value)

    private fun iso(epochMs: Long): String = Instant.ofEpochMilli(epochMs)
        .atZone(Dates.CAIRO)
        .format(isoLocal)

    fun walksCsv(walks: List<WalkEntity>, weightKg: Int): String {
        val lines = mutableListOf(row(WALKS_HEADER))
        for (walk in walks.sortedWith(compareBy({ it.startedAt }, { it.id }))) {
            lines += row(
                listOf(
                    walk.id.toString(),
                    walk.date,
                    iso(walk.startedAt),
                    walk.endedAt?.let { iso(it) } ?: "",
                    walk.durationSec.toString(),
                    walk.steps.toString(),
                    decimal(Constants.effectiveWalkKm(walk.steps, walk.gpsKm), 3),
                    walk.gpsKm?.let { decimal(it, 3) } ?: "",
                    decimal(Constants.kcalForWalk(walk.steps, walk.gpsKm, weightKg), 1),
                    walk.kind,
                    walk.status,
                    walk.isDetected.toString(),
                    walk.buddyId ?: ""
                )
            )
        }
        return lines.joinToString("\r\n") + "\r\n"
    }

    fun dailyStepsCsv(days: List<DailyStepEntity>): String {
        val lines = mutableListOf(row(DAILY_STEPS_HEADER))
        for (day in days.sortedBy { it.date }) {
            lines += row(
                listOf(
                    day.date,
                    day.steps.toString(),
                    day.goal.toString(),
                    (day.goal > 0 && day.steps >= day.goal).toString(),
                    day.liveWalkSteps.toString(),
                    day.healthSteps.toString(),
                    day.manualSteps.toString(),
                    day.backgroundSteps.toString()
                )
            )
        }
        return lines.joinToString("\r\n") + "\r\n"
    }
}
