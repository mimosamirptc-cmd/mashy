package com.mashy.walkers.ui.screens

import com.mashy.walkers.data.Dates
import com.mashy.walkers.ui.formatNum
import com.mashy.walkers.ui.parseStrictIsoDate
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.abs

/**
 * R4b pure mapping helpers for Sleep / Weight / Water / Active
 * minutes — no Android, no Compose, unit-tested in
 * HealthMappingTest. Screens stay stateless Content + thin
 * wrapper, like R4a.
 */

/** One merged sleep night. durationMin null = no data (gap). */
data class SleepNight(
    val nightDate: String,
    val bedtimeMs: Long = 0L,
    val wakeMs: Long = 0L,
    val durationMin: Int? = null,
    val manual: Boolean = false
)

/** Result of deriving a manual sleep log from bed/wake picks. */
data class SleepLogDraft(
    val nightDate: String,
    val bedtimeMs: Long,
    val wakeMs: Long,
    val durationMin: Int,
    val wakeNextDay: Boolean
)

/**
 * Derive the night for the log-sleep sheet (B1 rule): the night
 * date is the Cairo date of (bedtime − 12 h), so a 01:00 bedtime
 * belongs to the previous night and a 23:00 bedtime to that
 * evening's night. Wake is the next morning when it is not later
 * than bedtime on the same day. Null when the date is invalid or
 * the duration is outside 30 min..20 h (Repository bounds).
 */
fun deriveSleepLog(
    bedDateIso: String,
    bedTime: String,
    wakeTime: String,
    nowMs: Long = System.currentTimeMillis()
): SleepLogDraft? {
    val bedDate = parseStrictIsoDate(bedDateIso) ?: return null
    val bedMinutes = Dates.minutesOf(bedTime)
    val wakeMinutes = Dates.minutesOf(wakeTime)
    val wakeNextDay = wakeMinutes <= bedMinutes
    val wakeDate = if (wakeNextDay) bedDate.plusDays(1) else bedDate
    val bedtimeMs = bedDate.atTime(bedMinutes / 60, bedMinutes % 60)
        .atZone(Dates.CAIRO).toInstant().toEpochMilli()
    val wakeMs = wakeDate.atTime(wakeMinutes / 60, wakeMinutes % 60)
        .atZone(Dates.CAIRO).toInstant().toEpochMilli()
    val durationMin = ((wakeMs - bedtimeMs) / 60_000L).toInt()
    if (wakeMs <= bedtimeMs || durationMin !in 30..20 * 60) return null
    // A sleep that has not happened yet is never loggable.
    if (wakeMs > nowMs) return null
    return SleepLogDraft(
        nightDate = Dates.nightDateOf(bedtimeMs),
        bedtimeMs = bedtimeMs,
        wakeMs = wakeMs,
        durationMin = durationMin,
        wakeNextDay = wakeNextDay
    )
}


/**
 * R4b.1: derive a manual sleep log from the NIGHT the user
 * picked (default yesterday), not from the bedtime calendar
 * date. Bedtime at/after noon falls on the night date itself;
 * bedtime before noon (the common after-midnight case, e.g.
 * 01:30) falls on the following calendar day, so
 * Dates.nightDateOf(bedtime) always equals the chosen night.
 */
fun deriveSleepLogForNight(
    nightDateIso: String,
    bedTime: String,
    wakeTime: String,
    nowMs: Long = System.currentTimeMillis()
): SleepLogDraft? {
    val night = parseStrictIsoDate(nightDateIso) ?: return null
    val bedMinutes = Dates.minutesOf(bedTime)
    val bedDate = if (bedMinutes >= 12 * 60) night else night.plusDays(1)
    val draft = deriveSleepLog(
        Dates.format(bedDate), bedTime, wakeTime, nowMs
    ) ?: return null
    // Invariant: the derived night is the chosen night.
    return draft.takeIf { it.nightDate == Dates.format(night) }
}

/** Weight change said in words, never a bidi-flipped sign. */
enum class WeightChangeKind { DOWN, UP, SAME }

fun weightChangeKind(deltaKg: Double): WeightChangeKind = when {
    deltaKg < -0.05 -> WeightChangeKind.DOWN
    deltaKg > 0.05 -> WeightChangeKind.UP
    else -> WeightChangeKind.SAME
}

/**
 * R4b.1 duration with zero parts dropped: "٨ س" / "8h",
 * "٢٥ د" / "25m", "٧ س ٢٠ د" / "7h 20m". Zero is "٠ د"/"0m".
 */
fun formatHoursMinutes(totalMin: Int, arabic: Boolean): String {
    val clamped = totalMin.coerceAtLeast(0)
    val h = clamped / 60
    val m = clamped % 60
    return when {
        h > 0 && m > 0 ->
            if (arabic) "${formatNum(h, true)} س ${formatNum(m, true)} د"
            else "${h}h ${m}m"
        h > 0 -> if (arabic) "${formatNum(h, true)} س" else "${h}h"
        else -> if (arabic) "${formatNum(m, true)} د" else "${m}m"
    }
}

/**
 * Signed 30-day weight change: latest entry minus the entry
 * closest to 30 days before it, accepted only inside a
 * 21..45-day window (same rule as the Health hub) so a stale
 * entry is never presented as a 30-day change. Entries are
 * (ISO date, kg), any order. Null when there is no usable
 * reference entry.
 */
fun weightDelta30(entries: List<Pair<String, Double>>): Double? {
    val parsed = entries.mapNotNull { (date, kg) ->
        parseStrictIsoDate(date)?.let { it to kg }
    }.sortedByDescending { it.first }
    val latest = parsed.firstOrNull() ?: return null
    val reference = parsed.drop(1)
        .map { it to ChronoUnit.DAYS.between(it.first, latest.first) }
        .filter { (_, days) -> days in 21..45 }
        .minByOrNull { (_, days) -> abs(days - 30) }
        ?.first ?: return null
    return latest.second - reference.second
}

/** BMI band scale: the marker fraction on a 14..40 bar. */
fun bmiBandFraction(bmi: Double): Float =
    ((bmi - 14.0) / (40.0 - 14.0)).toFloat().coerceIn(0f, 1f)

/** Band segment widths as fractions of the 14..40 scale:
 * underweight <18.5, normal <25, overweight <30, obese rest. */
fun bmiBandSegments(): List<Float> =
    listOf(18.5, 25.0, 30.0, 40.0).zip(listOf(14.0, 18.5, 25.0, 30.0))
        .map { (end, start) -> ((end - start) / 26.0).toFloat() }

/**
 * Water undo window: an add stays undoable for 5 s. A newer add
 * replaces the undoable entry; expiry or undo clears it. Pure
 * state so the timing rule is unit-tested without coroutines.
 */
data class WaterUndo(
    val entryId: Long? = null,
    val amountMl: Int = 0,
    val expiresAtMs: Long = 0L
) {
    fun isVisible(nowMs: Long): Boolean =
        entryId != null && nowMs < expiresAtMs

    companion object {
        const val WINDOW_MS = 5_000L

        fun afterAdd(entryId: Long, amountMl: Int, nowMs: Long) =
            WaterUndo(entryId, amountMl, nowMs + WINDOW_MS)
    }
}

/** One day of active minutes. minutes null = no data yet. */
data class ActiveDay(
    val date: LocalDate,
    val minutes: Int?
)

/** Week ring progress against a 150-minute weekly reference
 * (Google Fit style). Display only — never a stored goal. */
fun activeWeekProgress(totalMinutes: Int): Float =
    (totalMinutes.toFloat() / 150f).coerceIn(0f, 1f)

/**
 * R4a.3 short week title: "5–11 Dec 2026" / "٥–١١ ديسمبر ٢٠٢٦"
 * (same month), spanning months/years spelled out both ends.
 * Never ellipsised — the caller renders it with FitText.
 */
fun shortWeekLabel(start: LocalDate, end: LocalDate, arabic: Boolean): String {
    val locale = if (arabic) java.util.Locale("ar", "EG") else java.util.Locale.US
    fun month(date: LocalDate, full: Boolean) = date.month.getDisplayName(
        if (full) java.time.format.TextStyle.FULL
        else java.time.format.TextStyle.SHORT, locale
    )
    fun day(date: LocalDate) =
        com.mashy.walkers.ui.formatPlainInt(date.dayOfMonth, arabic)
    fun year(date: LocalDate) =
        com.mashy.walkers.ui.formatPlainInt(date.year, arabic)
    return when {
        start.year == end.year && start.month == end.month ->
            "${day(start)}–${day(end)} ${month(end, arabic)} ${year(end)}"
        start.year == end.year ->
            "${day(start)} ${month(start, arabic)} – " +
                "${day(end)} ${month(end, arabic)} ${year(end)}"
        else ->
            "${day(start)} ${month(start, arabic)} ${year(start)} – " +
                "${day(end)} ${month(end, arabic)} ${year(end)}"
    }
}
