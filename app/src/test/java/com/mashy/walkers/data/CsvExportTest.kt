package com.mashy.walkers.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** fx_share: pure CSV export builders — headers, RFC 4180 escaping,
 * formula guard, chronological order, F5 distance/kcal. */
class CsvExportTest {

    private fun walk(
        id: Long = 1,
        startedAt: Long = 1_765_000_000_000L,
        steps: Int = 1000,
        gpsKm: Double? = null,
        buddyId: String? = null,
        kind: String = WalkKind.SOLO.name
    ) = WalkEntity(
        id = id,
        startedAt = startedAt,
        endedAt = startedAt + 600_000L,
        durationSec = 600,
        steps = steps,
        gpsKm = gpsKm,
        date = "2025-12-06",
        kind = kind,
        buddyId = buddyId,
        status = WalkStatus.FINISHED.name
    )

    @Test
    fun escapeQuotesCommasQuotesAndNewlines() {
        assertEquals("plain", CsvExport.escape("plain"))
        assertEquals("\"a,b\"", CsvExport.escape("a,b"))
        assertEquals("\"a\"\"b\"", CsvExport.escape("a\"b"))
        assertEquals("\"a\nb\"", CsvExport.escape("a\nb"))
        assertEquals("\"a\rb\"", CsvExport.escape("a\rb"))
        assertEquals("", CsvExport.escape(""))
    }

    @Test
    fun escapeGuardsSpreadsheetFormulas() {
        assertEquals("'=SUM(A1:A2)", CsvExport.escape("=SUM(A1:A2)"))
        assertEquals("'+123", CsvExport.escape("+123"))
        assertEquals("'-123", CsvExport.escape("-123"))
        assertEquals("'@handle", CsvExport.escape("@handle"))
        // A formula that also needs quoting gets both treatments.
        assertEquals("\"'=a,b\"", CsvExport.escape("=a,b"))
    }

    @Test
    fun walksCsvHasHeaderAndCrlfEvenWhenEmpty() {
        val csv = CsvExport.walksCsv(emptyList(), weightKg = 80)
        assertEquals(CsvExport.WALKS_HEADER.joinToString(",") + "\r\n", csv)
    }

    @Test
    fun walksCsvSortsChronologicallyAndEscapesBuddyId() {
        val later = walk(id = 2, startedAt = 1_765_100_000_000L)
        val earlier = walk(
            id = 1,
            buddyId = "uid,\"x\"\n=evil",
            kind = WalkKind.BUDDY.name
        )
        val lines = CsvExport.walksCsv(listOf(later, earlier), 80)
            .split("\r\n")
        assertEquals(CsvExport.WALKS_HEADER.joinToString(","), lines[0])
        assertTrue(lines[1].startsWith("1,2025-12-06,"))
        assertTrue(lines[1].contains("\"uid,\"\"x\"\"\n=evil\""))
        assertTrue(lines[2].startsWith("2,2025-12-06,"))
        // Trailing CRLF: last split part is empty.
        assertEquals("", lines.last())
    }

    @Test
    fun walksCsvUsesEffectiveKmAndWalkKcalForGpsExcess() {
        // 0 steps but a real 0.12 km GPS track: distance and kcal
        // must come from the GPS excess (F5), not read as zero.
        val csv = CsvExport.walksCsv(
            listOf(walk(steps = 0, gpsKm = 0.12)), weightKg = 80
        )
        val fields = csv.split("\r\n")[1].split(",")
        val header = CsvExport.WALKS_HEADER
        assertEquals("0.120", fields[header.indexOf("distance_km")])
        assertEquals("0.120", fields[header.indexOf("gps_km")])
        val expectedKcal = String.format(
            java.util.Locale.US, "%.1f",
            Constants.kcalForWalk(0, 0.12, 80)
        )
        assertEquals(expectedKcal, fields[header.indexOf("kcal")])
        assertTrue(fields[header.indexOf("kcal")].toDouble() > 0.0)
    }

    @Test
    fun walksCsvBlankGpsAndEndedAtWhenAbsent() {
        val noGps = walk().copy(endedAt = null)
        val fields = CsvExport.walksCsv(listOf(noGps), 80)
            .split("\r\n")[1].split(",")
        assertEquals("", fields[CsvExport.WALKS_HEADER.indexOf("gps_km")])
        assertEquals("", fields[CsvExport.WALKS_HEADER.indexOf("ended_at")])
        // Step-estimate distance still present.
        assertEquals(
            "0.780",
            fields[CsvExport.WALKS_HEADER.indexOf("distance_km")]
        )
    }

    @Test
    fun dailyStepsCsvSortsByDateAndMarksGoalMet() {
        val days = listOf(
            DailyStepEntity(
                date = "2026-12-12", steps = 9000, goal = 8000,
                liveWalkSteps = 3000, healthSteps = 0,
                manualSteps = 500, backgroundSteps = 5500
            ),
            DailyStepEntity(date = "2026-12-11", steps = 100, goal = 8000)
        )
        val lines = CsvExport.dailyStepsCsv(days).split("\r\n")
        assertEquals(
            CsvExport.DAILY_STEPS_HEADER.joinToString(","), lines[0]
        )
        assertEquals("2026-12-11,100,8000,false,0,0,0,0", lines[1])
        assertEquals(
            "2026-12-12,9000,8000,true,3000,0,500,5500", lines[2]
        )
    }

    @Test
    fun dailyStepsCsvEmptyIsHeaderOnly() {
        assertEquals(
            CsvExport.DAILY_STEPS_HEADER.joinToString(",") + "\r\n",
            CsvExport.dailyStepsCsv(emptyList())
        )
    }
}
