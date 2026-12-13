package com.mashy.walkers.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * L1: the 50-level XP ladder (Claude plan section 3, approved
 * 2026-12-12). Thresholds, names, groups, beyond-50 growth and
 * milestone title badges.
 */
class LevelsLadderTest {

    @Test
    fun `all 50 thresholds exactly`() {
        val expected = listOf(
            0L, 150L, 650L, 1_500L, 2_700L, 4_300L, 6_300L, 8_700L, 11_500L, 14_500L,
            18_000L, 22_000L, 26_500L, 31_500L, 36_500L, 42_500L, 48_500L, 55_000L, 62_000L, 69_500L,
            77_000L, 85_500L, 94_000L, 103_000L, 113_000L, 123_000L, 133_000L, 144_000L, 156_000L, 168_000L,
            180_000L, 193_000L, 206_000L, 219_000L, 233_000L, 248_000L, 263_000L, 278_000L, 294_000L, 311_000L,
            328_000L, 345_000L, 363_000L, 381_000L, 400_000L, 419_000L, 438_000L, 458_000L, 479_000L, 500_000L
        )
        assertEquals(50, Levels.THRESHOLDS_XP.size)
        assertEquals(expected, Levels.THRESHOLDS_XP)
        for (index in expected.indices) {
            assertEquals(expected[index], Levels.thresholdXp(index))
        }
    }

    @Test
    fun `gaps never shrink and keep growing overall`() {
        // The approved rounded thresholds plateau on some steps
        // (e.g. levels 14->15 and 15->16 both gap 5,000), so gaps
        // are non-decreasing rather than strictly increasing; the
        // exact table above is the approved source of truth.
        var previousGap = -1L
        for (index in 1 until 50) {
            val gap = Levels.thresholdXp(index) - Levels.thresholdXp(index - 1)
            assertTrue("gap at level ${index + 1} ($gap) must not shrink below $previousGap", gap >= previousGap)
            previousGap = gap
        }
        assertEquals(21_000L, previousGap)
        // Beyond 50 the rounded gaps keep growing too.
        for (index in 50..60) {
            val gap = Levels.thresholdXp(index) - Levels.thresholdXp(index - 1)
            assertTrue("gap at level ${index + 1} ($gap) must exceed $previousGap", gap > previousGap)
            previousGap = gap
        }
    }

    @Test
    fun `820 XP is level 3 amateur 3`() {
        val level = Levels.levelForXp(820L)
        assertEquals(3, level.index + 1)
        assertEquals("Amateur 3", level.name)
        assertEquals("هاوي ٣", Levels.levelForXp(820L, arabic = true).name)
        assertEquals(650L, level.thresholdXp)
        val next = Levels.nextLevelForXp(820L, arabic = true)
        assertEquals(4, next.index + 1)
        assertEquals("هاوي ٤", next.name)
        assertEquals(1_500L, next.thresholdXp)
    }

    @Test
    fun `18000 XP is level 11 practitioner`() {
        val level = Levels.levelForXp(18_000L)
        assertEquals(11, level.index + 1)
        assertEquals(1, Levels.groupIndex(level.index + 1))
        assertEquals("Practitioner", Levels.groupName(level.index + 1))
        assertEquals("ممارس ١", Levels.levelName(level.index, arabic = true))
        // One XP below stays Amateur 10.
        assertEquals(10, Levels.levelForXp(17_999L).index + 1)
        assertEquals("هاوي ١٠", Levels.levelName(9, arabic = true))
    }

    @Test
    fun `500000 XP is level 50 legend 10`() {
        val level = Levels.levelForXp(500_000L)
        assertEquals(50, level.index + 1)
        assertEquals("Legend 10", level.name)
        assertEquals("أسطورة ١٠", Levels.levelName(49, arabic = true))
        assertEquals(49, Levels.levelForXp(499_999L).index + 1)
    }

    @Test
    fun `levels 51 to 55 thresholds`() {
        assertEquals(522_000L, Levels.thresholdXp(50))
        assertEquals(546_000L, Levels.thresholdXp(51))
        assertEquals(571_000L, Levels.thresholdXp(52))
        assertEquals(597_000L, Levels.thresholdXp(53))
        assertEquals(625_000L, Levels.thresholdXp(54))
        assertEquals("Legend +1", Levels.levelName(50))
        assertEquals("أسطورة +١", Levels.levelName(50, arabic = true))
        assertEquals(51, Levels.levelForXp(522_000L).index + 1)
    }

    @Test
    fun `groupIndex clamps at 4`() {
        assertEquals(0, Levels.groupIndex(1))
        assertEquals(0, Levels.groupIndex(10))
        assertEquals(1, Levels.groupIndex(11))
        assertEquals(2, Levels.groupIndex(21))
        assertEquals(3, Levels.groupIndex(31))
        assertEquals(4, Levels.groupIndex(41))
        assertEquals(4, Levels.groupIndex(50))
        assertEquals(4, Levels.groupIndex(500))
    }

    @Test
    fun `title badges earned and never lost`() {
        // Level 1 title from the start.
        val fresh = Levels.badgesFor(0.0, 0, 0, 0)
        assertTrue(fresh.any { it.id == "title-1" })
        assertTrue(fresh.none { it.id == "title-5" })
        // 820 XP = level 3: still only title-1.
        val mahmoud = Levels.badgesFor(8.2, 0, 0, 0, arabic = true)
        assertEquals(listOf("title-1"), mahmoud.filter { it.id.startsWith("title-") }.map { it.id })
        assertEquals("مشّاء جديد", mahmoud.first { it.id == "title-1" }.name)
        // Best-ever level 25 keeps titles up to 25 even with zero totals.
        val kept = Levels.badgesFor(0.0, 0, 0, 0, bestLevelEver = 25)
        assertEquals(
            listOf("title-1", "title-5", "title-10", "title-15", "title-20", "title-25"),
            kept.filter { it.id.startsWith("title-") }.map { it.id }
        )
        // bestLevelEver never drops.
        assertEquals(25, Levels.bestLevelEver(25, 3))
        assertEquals(30, Levels.bestLevelEver(25, 30))
        // All 11 titles are in the fixed list (40 total).
        val fixed = Levels.allFixedBadges()
        assertEquals(40, fixed.size)
        assertEquals(11, fixed.count { it.id.startsWith("title-") })
        assertEquals("Mashy Legend", fixed.first { it.id == "title-50" }.name)
        assertEquals("أسطورة ماشي", Levels.allFixedBadges(arabic = true).first { it.id == "title-50" }.name)
    }

    @Test
    fun `R5_1 five level groups cover 1 to 50 exactly`() {
        assertEquals(
            listOf(1..10, 11..20, 21..30, 31..40, 41..50),
            Levels.LEVEL_GROUP_RANGES
        )
        // Every displayed level is in exactly one group, and the
        // group name matches that group's range.
        val groupNamesAr = listOf("هاوي", "ممارس", "محترف", "خبير", "أسطورة")
        for ((groupPos, range) in Levels.LEVEL_GROUP_RANGES.withIndex()) {
            assertEquals(10, range.count())
            for (displayed in range) {
                assertEquals(groupPos, Levels.groupIndex(displayed))
                assertEquals(
                    groupNamesAr[groupPos],
                    Levels.groupName(displayed, arabic = true)
                )
            }
        }
        assertEquals(
            (1..50).toList(),
            Levels.LEVEL_GROUP_RANGES.flatMap { it.toList() }
        )
    }

    @Test
    fun `R5_1 milestone titles tag only 1 5 10 to 50`() {
        val tagged = (1..50).filter { Levels.isMilestoneLevel(it) }
        assertEquals(
            listOf(1, 5, 10, 15, 20, 25, 30, 35, 40, 45, 50),
            tagged
        )
        for (displayed in 1..50) {
            assertEquals(
                displayed in tagged,
                Levels.titleNameResId(displayed) != 0
            )
            assertEquals(
                displayed in tagged,
                Levels.titleName(displayed, arabic = true).isNotEmpty()
            )
        }
        assertFalse(Levels.isMilestoneLevel(0))
        assertFalse(Levels.isMilestoneLevel(51))
    }

    @Test
    fun `R5_1 badge preview is earned first up to 6`() {
        val all = Levels.allFixedBadges()
        val earned = setOf("title-1", "streak-3", "km-1", "km-5", "walks-1")
        val preview = Levels.badgePreview(all, earned)
        assertEquals(6, preview.size)
        // The 5 earned first (fixed-list order preserved), then
        // the first locked badge fills the preview.
        assertEquals(
            listOf("title-1", "streak-3", "km-1", "km-5", "walks-1", "title-5"),
            preview.map { it.id }
        )
        // More earned than the limit: 6 earned, no locked.
        val manyEarned = all.take(10).map { it.id }.toSet()
        val capped = Levels.badgePreview(all, manyEarned)
        assertEquals(6, capped.size)
        assertTrue(capped.all { it.id in manyEarned })
        // None earned: the first 6 fixed badges.
        assertEquals(
            all.take(6).map { it.id },
            Levels.badgePreview(all, emptySet()).map { it.id }
        )
        // Earned-first ordering is stable and total.
        val ordered = Levels.badgesEarnedFirst(all, earned)
        assertEquals(40, ordered.size)
        assertEquals(
            listOf("title-1", "streak-3", "km-1", "km-5", "walks-1"),
            ordered.take(5).map { it.id }
        )
        assertTrue(ordered.drop(5).none { it.id in earned })
    }

    @Test
    fun `R5_1 badges by category sections earned first`() {
        val all = Levels.allFixedBadges()
        val earned = setOf("title-1", "streak-3", "km-1", "km-5", "walks-1")
        val sections = Levels.badgesByCategory(all, earned)
        assertEquals(
            listOf(
                Levels.BadgeCategory.TITLES,
                Levels.BadgeCategory.STREAK,
                Levels.BadgeCategory.DISTANCE,
                Levels.BadgeCategory.WALKS
            ),
            sections.map { it.first }
        )
        assertEquals(listOf(11, 10, 12, 7), sections.map { it.second.size })
        assertEquals(40, sections.sumOf { it.second.size })
        // Earned first within each section.
        val byCategory = sections.toMap()
        assertEquals(
            "title-1",
            byCategory.getValue(Levels.BadgeCategory.TITLES).first().id
        )
        assertEquals(
            "streak-3",
            byCategory.getValue(Levels.BadgeCategory.STREAK).first().id
        )
        assertEquals(
            listOf("km-1", "km-5"),
            byCategory.getValue(Levels.BadgeCategory.DISTANCE)
                .take(2).map { it.id }
        )
        assertEquals(
            "walks-1",
            byCategory.getValue(Levels.BadgeCategory.WALKS).first().id
        )
        for ((_, badges) in sections) {
            val firstLocked = badges.indexOfFirst { it.id !in earned }
            assertTrue(
                badges.drop(firstLocked).none { it.id in earned }
            )
        }
        // Category parsing, incl. endless generated tiers.
        assertEquals(
            Levels.BadgeCategory.STREAK,
            Levels.badgeCategory("streak-1500")
        )
        assertEquals(
            Levels.BadgeCategory.DISTANCE,
            Levels.badgeCategory("km-37500")
        )
        assertEquals(null, Levels.badgeCategory("mystery-1"))
    }

    @Test
    fun `R5_1 badge copy arabic earned past locked imperative`() {
        val ar = Levels.allFixedBadges(arabic = true)
            .associateBy { it.id }
        // أول كيلو / أول مشية, never مشيت ١ كم / ١ مشية.
        assertEquals("أول كيلو", ar.getValue("km-1").name)
        assertEquals("أول مشية", ar.getValue("walks-1").name)
        assertEquals("كمّل أول مشية", ar.getValue("walks-1").description)
        assertEquals(
            "خلّصت أول مشية",
            ar.getValue("walks-1").earnedDescription
        )
        // Streak: كمّلت (earned) vs كمّل (locked), ٣ أيام.
        assertEquals("سلسلة ٣ أيام", ar.getValue("streak-3").name)
        assertEquals(
            "كمّل سلسلة ٣ أيام",
            ar.getValue("streak-3").description
        )
        assertEquals(
            "كمّلت سلسلة ٣ أيام",
            ar.getValue("streak-3").earnedDescription
        )
        // Distance: مشيت ٥ كم في المجمل vs امشي ٥ كم في المجمل.
        assertEquals(
            "امشي ٥ كم في المجمل",
            ar.getValue("km-5").description
        )
        assertEquals(
            "مشيت ٥ كم في المجمل",
            ar.getValue("km-5").earnedDescription
        )
        // Title: اوصل للمستوى vs وصلت للمستوى (never لليفل).
        assertEquals(
            "اوصل للمستوى ٥",
            ar.getValue("title-5").description
        )
        assertEquals(
            "وصلت للمستوى ٥",
            ar.getValue("title-5").earnedDescription
        )
        // يوم never يومًا, and earned/locked always differ.
        for (badge in ar.values) {
            assertFalse(badge.name.contains("يومًا"))
            assertFalse(badge.description.contains("يومًا"))
            assertFalse(badge.earnedDescription.contains("يومًا"))
            assertFalse(badge.description.contains("ليفل"))
            assertTrue(badge.description != badge.earnedDescription)
            assertTrue(badge.earnedDescResId != 0)
            assertTrue(badge.earnedDescResId != badge.descResId)
        }
        // Large streak tiers keep يوم (٣٠ يوم, not يومًا).
        assertEquals("سلسلة ٣٠ يوم", ar.getValue("streak-30").name)
        assertEquals(
            "كمّلت سلسلة ٣٠ يوم",
            ar.getValue("streak-30").earnedDescription
        )
    }

    @Test
    fun `R5_1 badge copy english earned past locked imperative`() {
        val en = Levels.allFixedBadges().associateBy { it.id }
        assertEquals("First kilometre", en.getValue("km-1").name)
        assertEquals("First walk", en.getValue("walks-1").name)
        assertEquals(
            "Finish your first walk",
            en.getValue("walks-1").description
        )
        assertEquals(
            "Finished your first walk",
            en.getValue("walks-1").earnedDescription
        )
        assertEquals(
            "Complete a 3-day streak",
            en.getValue("streak-3").description
        )
        assertEquals(
            "Completed a 3-day streak",
            en.getValue("streak-3").earnedDescription
        )
        assertEquals(
            "Walk 5 km in total",
            en.getValue("km-5").description
        )
        assertEquals(
            "Walked 5 km in total",
            en.getValue("km-5").earnedDescription
        )
        assertEquals(
            "Reach level 5",
            en.getValue("title-5").description
        )
        assertEquals(
            "Reached level 5",
            en.getValue("title-5").earnedDescription
        )
        for (badge in en.values) {
            assertTrue(badge.description != badge.earnedDescription)
        }
    }
}
