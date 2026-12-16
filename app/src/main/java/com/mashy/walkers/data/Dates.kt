package com.mashy.walkers.data

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

/** All dates are Africa/Cairo calendar dates, yyyy-MM-dd. */
object Dates {
    val CAIRO: ZoneId = ZoneId.of("Africa/Cairo")
    private val DATE_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd", Locale.US)
    private val MONTH_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM", Locale.US)

    fun today(): String = LocalDate.now(CAIRO).format(DATE_FMT)
    fun todayLocalDate(): LocalDate = LocalDate.now(CAIRO)

    /** Milliseconds from [epochMs] until the next Cairo midnight. */
    fun millisUntilNextMidnight(epochMs: Long): Long {
        val next = Instant.ofEpochMilli(epochMs).atZone(CAIRO)
            .toLocalDate().plusDays(1).atStartOfDay(CAIRO)
            .toInstant().toEpochMilli()
        return (next - epochMs).coerceAtLeast(1L)
    }

    fun format(date: LocalDate): String = date.format(DATE_FMT)
    fun parse(date: String): LocalDate = LocalDate.parse(date, DATE_FMT)

    fun monthOf(date: String): String = parse(date).format(MONTH_FMT)
    fun monthOf(date: LocalDate): String = date.format(MONTH_FMT)

    fun addDays(date: String, days: Long): String = parse(date).plusDays(days).format(DATE_FMT)

    /** Saturday-start week containing [date], as in the web app. */
    fun weekStart(date: LocalDate): LocalDate {
        // DayOfWeek: MONDAY=1 .. SUNDAY=7; Saturday = 6
        val dow = date.dayOfWeek.value // 1..7
        val back = (dow + 1) % 7 // days since Saturday
        return date.minusDays(back.toLong())
    }

    fun monthStart(date: LocalDate): LocalDate = date.withDayOfMonth(1)
    fun yearStart(date: LocalDate): LocalDate = date.withDayOfYear(1)

    fun monthDays(year: Int, month: Int): List<String> {
        val first = LocalDate.of(year, month, 1)
        return (0 until first.lengthOfMonth()).map { format(first.plusDays(it.toLong())) }
    }

    /** Epoch ms -> yyyy-MM-dd in Cairo. */
    fun dateOf(epochMs: Long): String =
        Instant.ofEpochMilli(epochMs).atZone(CAIRO).toLocalDate().format(DATE_FMT)

    /**
     * B1 / QA #6: the night a bedtime belongs to — the Cairo date of
     * (bedtime − 12 h). Going to bed at 00:30 on Dec 12 is the night
     * of Dec 11; going to bed at 23:30 on Dec 12 is the night of
     * Dec 12. The old rule (Cairo date of bedtime) put both on
     * Dec 12, so logging the second night deleted the first. Noon is
     * the boundary: a bedtime before noon belongs to the previous
     * night, from noon on to that evening's night. Single derivation
     * used by manual logging, Health Connect grouping, the v13→v14
     * migration and backup import, so they can never disagree.
     */
    fun nightDateOf(bedtimeMs: Long): String =
        dateOf(bedtimeMs - 12L * 60 * 60 * 1000)

    /** Epoch ms of noon (Cairo) on a yyyy-MM-dd date. P3: entries
     * logged for a past day in أكلي are stamped at that day's
     * noon, never with today's clock time. */
    fun noonMs(date: String): Long =
        parse(date).atTime(12, 0).atZone(CAIRO).toInstant().toEpochMilli()

    fun timeOfDay(epochMs: Long): String {
        val cal = Calendar.getInstance(TimeZone.getTimeZone(CAIRO))
        cal.timeInMillis = epochMs
        // ND-1 (round 18): machine-readable "HH:mm" fed to
        // Dates.minutesOf (ASCII-only) — Locale.US so an
        // Arabic-default-locale device cannot emit Arabic-Indic digits.
        return "%02d:%02d".format(Locale.US, cal.get(Calendar.HOUR_OF_DAY), cal.get(Calendar.MINUTE))
    }

    /** "HH:mm" -> minutes since midnight. */
    fun minutesOf(hhmm: String): Int {
        val parts = hhmm.split(":")
        return (parts.getOrNull(0)?.toIntOrNull() ?: 0) * 60 +
            (parts.getOrNull(1)?.toIntOrNull() ?: 0)
    }
}
