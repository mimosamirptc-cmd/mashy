package com.mashy.walkers.ui.screens

import com.mashy.walkers.data.DailyStepEntity
import com.mashy.walkers.data.Dates
import java.time.LocalDate

/**
 * R4a period math for Steps / Reports. Pure functions over
 * Cairo calendar dates (all stored dates are Africa/Cairo
 * yyyy-MM-dd, see [Dates]); the caller passes the Cairo
 * [today] so boundaries never depend on the device zone.
 *
 * Honesty rules: a day with no row is a GAP (null), never a
 * zero bar; future days in the current period are gaps too
 * and never count in goal-days denominators.
 */
enum class PeriodKind { DAY, WEEK, MONTH, YEAR }

data class PeriodRange(
    val kind: PeriodKind,
    /** First day of the period (inclusive). */
    val start: LocalDate,
    /** Last day of the period (inclusive, may be future). */
    val end: LocalDate
) {
    /** Elapsed days: start..min(end, today). */
    fun elapsedDays(today: LocalDate): List<LocalDate> {
        val last = minOf(end, today)
        if (last.isBefore(start)) return emptyList()
        val days = mutableListOf<LocalDate>()
        var d = maxOf(start, PeriodMath.MIN_DATE)
        while (!d.isAfter(last)) {
            days += d
            d = d.plusDays(1)
        }
        return days
    }

    fun allDays(): List<LocalDate> {
        val days = mutableListOf<LocalDate>()
        var d = start
        while (!d.isAfter(end)) {
            days += d
            d = d.plusDays(1)
        }
        return days
    }
}

object PeriodMath {

    /** Earliest selectable period start (existing 2020 clamp). */
    val MIN_DATE: LocalDate = LocalDate.of(2020, 1, 1)

    /** Range of [kind] containing [anchor]. Week = Saturday start. */
    fun rangeFor(kind: PeriodKind, anchor: LocalDate): PeriodRange =
        when (kind) {
            PeriodKind.DAY -> PeriodRange(kind, anchor, anchor)
            PeriodKind.WEEK -> {
                val start = Dates.weekStart(anchor)
                PeriodRange(kind, start, start.plusDays(6))
            }
            PeriodKind.MONTH -> {
                val start = anchor.withDayOfMonth(1)
                PeriodRange(
                    kind, start,
                    start.plusMonths(1).minusDays(1)
                )
            }
            PeriodKind.YEAR -> PeriodRange(
                kind,
                LocalDate.of(anchor.year, 1, 1),
                LocalDate.of(anchor.year, 12, 31)
            )
        }

    /**
     * Shift [anchor] by [delta] periods, clamped so the period
     * never starts before [MIN_DATE] and never starts after
     * the current period (no future periods). The step itself
     * is clamped, not just the button state (double-tap safe).
     */
    fun shift(
        kind: PeriodKind,
        anchor: LocalDate,
        delta: Long,
        today: LocalDate
    ): LocalDate {
        val stepped = when (kind) {
            PeriodKind.DAY -> anchor.plusDays(delta)
            PeriodKind.WEEK -> anchor.plusWeeks(delta)
            PeriodKind.MONTH -> anchor.plusMonths(delta)
            PeriodKind.YEAR -> anchor.plusYears(delta)
        }
        val currentStart = rangeFor(kind, today).start
        val steppedStart = rangeFor(kind, stepped).start
        return when {
            steppedStart.isBefore(MIN_DATE) ->
                rangeFor(kind, MIN_DATE).start
            steppedStart.isAfter(currentStart) -> currentStart
            else -> steppedStart
        }
    }

    fun canShift(
        kind: PeriodKind,
        anchor: LocalDate,
        delta: Long,
        today: LocalDate
    ): Boolean {
        val start = rangeFor(kind, anchor).start
        val shifted = shift(kind, anchor, delta, today)
        return rangeFor(kind, shifted).start != start
    }

    /**
     * One bar per elapsed day of a DAY/WEEK/MONTH range.
     * Missing row = null gap; a stored 0 is a real 0.
     * Future days are omitted (elapsed only).
     */
    fun dayBars(
        range: PeriodRange,
        rows: List<DailyStepEntity>,
        today: LocalDate
    ): List<DayBar> {
        val byDate = rows.associateBy { it.date }
        return range.elapsedDays(today).map { date ->
            val row = byDate[Dates.format(date)]
            DayBar(
                date = date,
                steps = row?.steps?.coerceAtLeast(0),
                goal = row?.goal ?: 0,
                source = row?.let { sourceOf(it) }
            )
        }
    }

    /**
     * One bar per month of a YEAR range. A month with no rows
     * at all is a null gap; a month with rows sums them.
     * Months after the current month are omitted.
     */
    fun monthBars(
        range: PeriodRange,
        rows: List<DailyStepEntity>,
        today: LocalDate
    ): List<MonthBar> {
        val byMonth = rows.groupBy { it.date.take(7) }
        val lastMonth = minOf(range.end, today).withDayOfMonth(1)
        val bars = mutableListOf<MonthBar>()
        var month = range.start.withDayOfMonth(1)
        while (!month.isAfter(lastMonth)) {
            val monthRows = byMonth[Dates.monthOf(month)]
            bars += MonthBar(
                month = month,
                steps = monthRows?.sumOf { it.steps.coerceAtLeast(0) },
                goalDays = monthRows?.count {
                    it.goal > 0 && it.steps >= it.goal
                } ?: 0
            )
            month = month.plusMonths(1)
        }
        return bars
    }

    /** Goal-met elapsed days / elapsed days with a row or not. */
    fun goalDays(
        range: PeriodRange,
        rows: List<DailyStepEntity>,
        today: LocalDate
    ): Pair<Int, Int> {
        val elapsed = range.elapsedDays(today)
        val byDate = rows.associateBy { it.date }
        val met = elapsed.count { date ->
            val row = byDate[Dates.format(date)]
            row != null && row.goal > 0 && row.steps >= row.goal
        }
        return met to elapsed.size
    }

    fun totalSteps(rows: List<DailyStepEntity>): Int =
        rows.sumOf { it.steps.coerceAtLeast(0) }

    /** Which buckets fed a day: phone / Health Connect / manual. */
    fun sourceOf(row: DailyStepEntity): DaySource {
        val phone = row.backgroundSteps + row.liveWalkSteps
        val present = listOf(
            phone > 0, row.healthSteps > 0, row.manualSteps > 0
        ).count { it }
        return when {
            present > 1 -> DaySource.MIXED
            row.healthSteps > 0 -> DaySource.HEALTH_CONNECT
            row.manualSteps > 0 -> DaySource.MANUAL
            phone > 0 -> DaySource.PHONE
            // Legacy/imported row: steps with no bucket data.
            // Unknown, never invented as phone sensor.
            else -> DaySource.UNKNOWN
        }
    }
}

enum class DaySource { PHONE, HEALTH_CONNECT, MANUAL, MIXED, UNKNOWN }

data class DayBar(
    val date: LocalDate,
    val steps: Int?,
    val goal: Int,
    val source: DaySource?
) {
    val goalMet: Boolean get() = steps != null && goal > 0 && steps >= goal
}

data class MonthBar(
    val month: LocalDate,
    val steps: Int?,
    val goalDays: Int
)
