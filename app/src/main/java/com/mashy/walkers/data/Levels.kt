package com.mashy.walkers.data

import com.mashy.walkers.R
import java.text.NumberFormat
import java.util.Locale
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.roundToLong

/**
 * Levels and badges (L1, 2026-12-12): the 50-level XP ladder approved
 * with Claude. Levels are computed live from XP; nothing about the
 * level itself is stored and there is no migration. XP formula is
 * unchanged (100/km + 50/finished non-detected walk + 25/best-streak
 * day — detected walks earn no +50 and are not in walk badges, B1).
 *
 * Level name = group + tier within the group (displayed level =
 * index + 1): هاوي ١…١٠, ممارس (11–20), محترف (21–30), خبير
 * (31–40), أسطورة (41–50); past 50, "أسطورة +N" / "Legend +N".
 * Arabic names use Arabic-Indic digits. Metal names are streak-only.
 * The old 11 named levels (incl. "Golden legend / أسطورة ذهبية")
 * are gone; some of those names live on as milestone title badges.
 *
 * Localisation: group names and title-badge names have string
 * resources (lvl_group_*, lvl_title_*); [levelName] is the
 * plain-Kotlin path and mirrors them. Badge rendering follows the
 * resId + qty contract documented on [Badge].
 */
object Levels {

    data class Level(val index: Int, val name: String, val thresholdKm: Double)

    /** A level expressed in XP, mirroring [Level]. */
    data class XpLevel(val index: Int, val name: String, val thresholdXp: Long)

    /** XP thresholds for displayed levels 1–50 (index 0 = level 1). */
    val THRESHOLDS_XP: List<Long> = listOf(
        0L, 150L, 650L, 1_500L, 2_700L, 4_300L, 6_300L, 8_700L, 11_500L, 14_500L,
        18_000L, 22_000L, 26_500L, 31_500L, 36_500L, 42_500L, 48_500L, 55_000L, 62_000L, 69_500L,
        77_000L, 85_500L, 94_000L, 103_000L, 113_000L, 123_000L, 133_000L, 144_000L, 156_000L, 168_000L,
        180_000L, 193_000L, 206_000L, 219_000L, 233_000L, 248_000L, 263_000L, 278_000L, 294_000L, 311_000L,
        328_000L, 345_000L, 363_000L, 381_000L, 400_000L, 419_000L, 438_000L, 458_000L, 479_000L, 500_000L
    )

    /** SharedPreferences file/key holding the best-ever displayed level (title badges). */
    const val BEST_LEVEL_PREFS = "mashy_home"
    const val BEST_LEVEL_KEY = "best_level_ever"

    /** Integer with grouping, Arabic-Indic digits when [arabic] is true. */
    private fun formatInt(n: Long, arabic: Boolean): String {
        val grouped = NumberFormat.getIntegerInstance(Locale.US).format(n)
        if (!arabic) return grouped
        val digits = charArrayOf('٠', '١', '٢', '٣', '٤', '٥', '٦', '٧', '٨', '٩')
        // Arabic grouping separator is ٬ (U+066C), not ٫ (decimal) or the Latin "," from Locale.US.
        return grouped.map { if (it in '0'..'9') digits[it - '0'] else it }
            .joinToString("").replace(',', '٬')
    }

    /**
     * XP threshold for level [index] (0-based). Past level 50 the gap
     * grows 6% per level: gap_k = 21000 * 1.06^k (k = 1, 2, …). The
     * running total stays unrounded and each threshold is rounded to
     * the nearest 1000 (51 = 522000, 52 = 546000, 53 = 571000,
     * 54 = 597000, 55 = 625000).
     */
    fun thresholdXp(index: Int): Long {
        require(index >= 0) { "level index must be >= 0" }
        if (index < THRESHOLDS_XP.size) return THRESHOLDS_XP[index]
        var total = 500_000.0
        for (k in 1..(index - THRESHOLDS_XP.size + 1)) {
            total += 21_000.0 * 1.06.pow(k)
            if (total > 9.0e18) return Long.MAX_VALUE
        }
        return (total / 1_000.0).roundToLong() * 1_000L
    }

    /** Km equivalent of the XP threshold (100 XP = 1 km), for display. */
    fun thresholdKm(index: Int): Double = thresholdXp(index) / 100.0

    /**
     * Level groups — groups of 10 by DISPLAYED level number:
     * 1–10 Amateur/هاوي, 11–20 Practitioner/ممارس, 21–30 Pro/محترف,
     * 31–40 Expert/خبير, 41+ Legend/أسطورة. [groupIndex] clamps at 4.
     */
    fun groupIndex(displayedLevel: Int): Int =
        ((displayedLevel - 1) / 10).coerceIn(0, 4)

    /** String-resource id for the group of displayed level [displayedLevel]. */
    fun groupNameResId(displayedLevel: Int): Int {
        return when (groupIndex(displayedLevel)) {
            0 -> R.string.lvl_group_amateur
            1 -> R.string.lvl_group_practitioner
            2 -> R.string.lvl_group_pro
            3 -> R.string.lvl_group_expert
            else -> R.string.lvl_group_legend
        }
    }

    /** Legacy English group name for displayed level [displayedLevel]. */
    fun groupName(displayedLevel: Int): String = groupName(displayedLevel, arabic = false)

    /** Localised group name for displayed level [displayedLevel]. */
    fun groupName(displayedLevel: Int, arabic: Boolean): String {
        return when (groupIndex(displayedLevel)) {
            0 -> if (arabic) "هاوي" else "Amateur"
            1 -> if (arabic) "ممارس" else "Practitioner"
            2 -> if (arabic) "محترف" else "Pro"
            3 -> if (arabic) "خبير" else "Expert"
            else -> if (arabic) "أسطورة" else "Legend"
        }
    }

    /**
     * The 5 level groups as displayed-level ranges (R5.1): the
     * Levels screen sections are these groups — هاوي ١–١٠،
     * ممارس ١١–٢٠، محترف ٢١–٣٠، خبير ٣١–٤٠، أسطورة ٤١–٥٠ —
     * never the 11 milestone titles, which only tag their rows.
     */
    val LEVEL_GROUP_RANGES: List<IntRange> = listOf(
        1..10, 11..20, 21..30, 31..40, 41..50
    )

    /** True when displayed level [displayedLevel] carries a milestone title tag. */
    fun isMilestoneLevel(displayedLevel: Int): Boolean =
        displayedLevel in TITLE_LEVELS

    /** Legacy English name for level [index]. Kept for existing call sites. */
    fun levelName(index: Int): String = levelName(index, arabic = false)

    /**
     * Localised name for level [index] (0-based): group + tier within
     * the group (1–10), e.g. index 2 = "هاوي ٣" / "Amateur 3";
     * past level 50, "أسطورة +N" / "Legend +N".
     */
    fun levelName(index: Int, arabic: Boolean): String {
        require(index >= 0) { "level index must be >= 0" }
        val displayed = index + 1
        if (displayed > THRESHOLDS_XP.size) {
            val n = displayed - THRESHOLDS_XP.size
            return if (arabic) "أسطورة +${formatInt(n.toLong(), true)}"
            else "Legend +${formatInt(n.toLong(), false)}"
        }
        val tier = (displayed - 1) % 10 + 1
        return "${groupName(displayed, arabic)} ${formatInt(tier.toLong(), arabic)}"
    }

    /**
     * XP — computed live from real stored totals; nothing is stored
     * and XP can never drop (best streak, never current):
     * 100 XP per km + 50 per finished walk + 25 per best-streak day.
     * Mahmoud's example: 8.2 km, 0 walks, 0 streak -> 820 XP = level 3.
     */
    fun xpFor(lifetimeKm: Double, totalWalks: Int, bestStreakDays: Int): Long =
        // Float guard: 100.0 * 8.2 is 819.9999999999999 in binary
        // floating point, so a bare floor() would give 819 XP.
        floor(100.0 * lifetimeKm + 1e-9).toLong() + 50L * totalWalks + 25L * bestStreakDays

    fun levelForXp(xp: Long): XpLevel = levelForXp(xp, arabic = false)

    fun levelForXp(xp: Long, arabic: Boolean): XpLevel {
        var idx = 0
        // Cap: thresholdXp saturates at Long.MAX_VALUE for absurd
        // indices, so an xp at/near MAX (corrupt backup) must not
        // loop forever.
        while (thresholdXp(idx + 1) <= xp && thresholdXp(idx + 1) != Long.MAX_VALUE) idx++
        return XpLevel(idx, levelName(idx, arabic), thresholdXp(idx))
    }

    fun nextLevelForXp(xp: Long): XpLevel = nextLevelForXp(xp, arabic = false)

    fun nextLevelForXp(xp: Long, arabic: Boolean): XpLevel {
        val cur = levelForXp(xp, arabic)
        val next = cur.index + 1
        return XpLevel(next, levelName(next, arabic), thresholdXp(next))
    }

    /** Level for a lifetime distance alone (km -> XP at 100/km). */
    fun levelFor(totalKm: Double): Level = levelFor(totalKm, arabic = false)

    fun levelFor(totalKm: Double, arabic: Boolean): Level {
        val xpLevel = levelForXp(floor(100.0 * totalKm + 1e-9).toLong(), arabic)
        return Level(xpLevel.index, xpLevel.name, thresholdKm(xpLevel.index))
    }

    fun nextLevelFor(totalKm: Double): Level = nextLevelFor(totalKm, arabic = false)

    fun nextLevelFor(totalKm: Double, arabic: Boolean): Level {
        val cur = levelFor(totalKm, arabic)
        val next = cur.index + 1
        return Level(next, levelName(next, arabic), thresholdKm(next))
    }

    /** Best-ever displayed level: stored value vs current, never drops. */
    fun bestLevelEver(storedBest: Int, currentDisplayed: Int): Int =
        maxOf(storedBest, currentDisplayed, 1)

    /**
     * Streak metal ranks (build 35) — metal names belong to STREAKS, not
     * to levels. The rank is derived from the number of days the CURRENT
     * streak has hit the daily walking goal:
     *
     *  - 3–6 days   -> Bronze / برونزي    (index 0)
     *  - 7–13 days  -> Silver / فضي       (index 1)
     *  - 14–29 days -> Gold / ذهبي        (index 2)
     *  - 30–59 days -> Platinum / بلاتيني (index 3)
     *  - 60+ days   -> Diamond / ماسي     (index 4, top rank, open-ended)
     *  - Under 3 days -> NO rank yet — never invent one.
     *
     * The LIVE rank follows the CURRENT streak: it can drop if the
     * streak breaks (honest and game-like). Earned streak badges are a
     * different thing — they are keyed to the BEST (longest-ever) streak
     * in [badgesFor] and stay earned forever; this rank never touches
     * badge triggers, ids, or earned logic. Badge tiers and metal ranks
     * line up at the same thresholds: 3 -> Bronze, 7 -> Silver,
     * 14 -> Gold, 30 -> Platinum, and 60/90/180/365/730/1000 -> Diamond.
     *
     * Example: Mahmoud's current streak is 0 -> no rank yet
     * (index -1, resId 0, name "").
     *
     * [streakMetalRankIndex] is for logic; [streakMetalRankResId] is the
     * Compose path (resolve with stringResource; 0 means "no rank" —
     * the same nameResId == 0 fallback pattern as [Badge]); the
     * [streakMetalRankName] overloads are the plain-Kotlin fallback,
     * following the [groupName] pattern.
     */
    fun streakMetalRankIndex(days: Int): Int = when {
        days < 3 -> -1
        days < 7 -> 0
        days < 14 -> 1
        days < 30 -> 2
        days < 60 -> 3
        else -> 4
    }

    /** String-resource id for the metal rank of [days] current-streak days; 0 when there is no rank yet. */
    fun streakMetalRankResId(days: Int): Int {
        return when (streakMetalRankIndex(days)) {
            0 -> R.string.lvl_metal_bronze
            1 -> R.string.lvl_metal_silver
            2 -> R.string.lvl_metal_gold
            3 -> R.string.lvl_metal_platinum
            4 -> R.string.lvl_metal_diamond
            else -> 0
        }
    }

    /** Legacy English metal-rank name for [days] current-streak days; "" when there is no rank yet. */
    fun streakMetalRankName(days: Int): String = streakMetalRankName(days, arabic = false)

    /** Localised metal-rank name for [days] current-streak days (English unless [arabic] is true); "" when there is no rank yet. */
    fun streakMetalRankName(days: Int, arabic: Boolean): String {
        return when (streakMetalRankIndex(days)) {
            0 -> if (arabic) "برونزي" else "Bronze"
            1 -> if (arabic) "فضي" else "Silver"
            2 -> if (arabic) "ذهبي" else "Gold"
            3 -> if (arabic) "بلاتيني" else "Platinum"
            4 -> if (arabic) "ماسي" else "Diamond"
            else -> ""
        }
    }

    /** Badge sections on the Badges screen, in display order (R5.1). */
    enum class BadgeCategory { TITLES, STREAK, DISTANCE, WALKS }

    /** Category of a badge id ("title-"/"streak-"/"km-"/"walks-"); null if unknown. */
    fun badgeCategory(badgeId: String): BadgeCategory? = when {
        badgeId.startsWith("title-") -> BadgeCategory.TITLES
        badgeId.startsWith("streak-") -> BadgeCategory.STREAK
        badgeId.startsWith("km-") -> BadgeCategory.DISTANCE
        badgeId.startsWith("walks-") -> BadgeCategory.WALKS
        else -> null
    }

    /**
     * Earned badges first, locked after, stable within each half
     * (the fixed-list order — category, then tier — is preserved).
     */
    fun badgesEarnedFirst(
        badges: List<Badge>,
        earnedBadgeIds: Set<String>
    ): List<Badge> = badges.sortedBy { it.id !in earnedBadgeIds }

    /** Progress preview: earned first, at most [limit] badges (R5.1: 6). */
    fun badgePreview(
        badges: List<Badge>,
        earnedBadgeIds: Set<String>,
        limit: Int = 6
    ): List<Badge> = badgesEarnedFirst(badges, earnedBadgeIds).take(limit)

    /**
     * Badges grouped into the Badges-screen sections (الألقاب /
     * السلسلة / المسافة / المشيات), earned first within each
     * section. Unknown ids are dropped; empty sections are omitted.
     */
    fun badgesByCategory(
        badges: List<Badge>,
        earnedBadgeIds: Set<String>
    ): List<Pair<BadgeCategory, List<Badge>>> =
        BadgeCategory.entries.mapNotNull { category ->
            val inCategory = badges.filter {
                badgeCategory(it.id) == category
            }
            if (inCategory.isEmpty()) {
                null
            } else {
                category to badgesEarnedFirst(inCategory, earnedBadgeIds)
            }
        }

    /**
     * A badge. [name]/[description]/[earnedDescription] are
     * FALLBACK-ONLY display strings in the locale requested from
     * [badgesFor]/[allFixedBadges] (English by default) — the UI
     * never renders them when a resId exists (see the file header).
     * [description] is the LOCKED copy (imperative: كمّل سلسلة… /
     * امشي ٥ كم في المجمل) and [earnedDescription] the EARNED copy
     * (past tense: كمّلت سلسلة… / مشيت ٥ كم في المجمل); the UI picks
     * by earned state, so the two always differ (R5.1).
     * [nameResId]/[descResId]/[earnedDescResId] are the resources
     * behind them and [arg] is the already locale-formatted number
     * to pass as their %1$s argument — e.g. pluralStringResource(
     * badge.nameResId, badge.qty, badge.arg). [qty] is the raw tier
     * number (streak days / km / walks) that selects the <plurals>
     * form — the km badge is plurals too, so its "one" form can be
     * أول كيلو / First kilometre; it is 0 only for title badges,
     * whose resources are plain <string>s resolved with
     * stringResource(resId, arg) instead. Arabic badge copy always
     * uses يوم, never يومًا.
     */
    data class Badge(
        val id: String,
        val name: String,
        val description: String,
        val earnedDescription: String = description,
        val nameResId: Int = 0,
        val descResId: Int = 0,
        val earnedDescResId: Int = 0,
        val arg: String = "",
        val qty: Int = 0
    )

    /** Arabic day count after سلسلة: يومين / ٣ أيام / ٣٠ يوم — never يومًا. */
    private fun arabicStreakDays(t: Int, arg: String): String = when {
        t == 2 -> "يومين"
        t in 3..10 -> "$arg أيام"
        else -> "$arg يوم"
    }

    /** Arabic walk count: مشيتين / ١٠ مشيات / ٥٠ مشية. */
    private fun arabicWalks(t: Int, arg: String): String = when {
        t == 2 -> "مشيتين"
        t in 3..10 -> "$arg مشيات"
        else -> "$arg مشية"
    }

    private fun streakBadge(t: Int, arabic: Boolean): Badge {
        val arg = formatInt(t.toLong(), arabic)
        val days = arabicStreakDays(t, arg)
        return Badge(
            id = "streak-$t",
            name = if (arabic) "سلسلة $days" else "$arg-day streak",
            description = if (arabic) {
                "كمّل سلسلة $days"
            } else {
                "Complete a $arg-day streak"
            },
            earnedDescription = if (arabic) {
                "كمّلت سلسلة $days"
            } else {
                "Completed a $arg-day streak"
            },
            nameResId = R.plurals.lvl_badge_streak_fmt,
            descResId = R.plurals.lvl_badge_streak_desc_fmt,
            earnedDescResId = R.plurals.lvl_badge_streak_earned_desc_fmt,
            arg = arg,
            qty = t
        )
    }

    private fun kmBadge(t: Double, arabic: Boolean): Badge {
        val arg = formatInt(t.toLong(), arabic)
        return Badge(
            id = "km-${t.toInt()}",
            // أول كيلو / First kilometre — never مشيت ١ كم.
            name = when {
                t == 1.0 && arabic -> "أول كيلو"
                t == 1.0 -> "First kilometre"
                arabic -> "مشيت $arg كم"
                else -> "$arg km walked"
            },
            description = if (arabic) {
                "امشي $arg كم في المجمل"
            } else {
                "Walk $arg km in total"
            },
            earnedDescription = if (arabic) {
                "مشيت $arg كم في المجمل"
            } else {
                "Walked $arg km in total"
            },
            nameResId = R.plurals.lvl_badge_km_fmt,
            descResId = R.plurals.lvl_badge_km_desc_fmt,
            earnedDescResId = R.plurals.lvl_badge_km_earned_desc_fmt,
            arg = arg,
            qty = t.toInt()
        )
    }

    private fun walksBadge(t: Int, arabic: Boolean): Badge {
        val arg = formatInt(t.toLong(), arabic)
        val walks = arabicWalks(t, arg)
        return Badge(
            id = "walks-$t",
            // أول مشية / First walk — never ١ مشية.
            name = when {
                t == 1 && arabic -> "أول مشية"
                t == 1 -> "First walk"
                arabic -> walks
                else -> "$arg walks"
            },
            description = when {
                t == 1 && arabic -> "كمّل أول مشية"
                t == 1 -> "Finish your first walk"
                arabic -> "كمّل $walks"
                else -> "Finish $arg walks"
            },
            earnedDescription = when {
                t == 1 && arabic -> "خلّصت أول مشية"
                t == 1 -> "Finished your first walk"
                arabic -> "خلّصت $walks"
                else -> "Finished $arg walks"
            },
            nameResId = R.plurals.lvl_badge_walks_fmt,
            descResId = R.plurals.lvl_badge_walks_desc_fmt,
            earnedDescResId = R.plurals.lvl_badge_walks_earned_desc_fmt,
            arg = arg,
            qty = t
        )
    }


    /** Milestone title levels (displayed), earned forever. */
    val TITLE_LEVELS: List<Int> = listOf(1, 5, 10, 15, 20, 25, 30, 35, 40, 45, 50)

    /** String-resource id of the milestone title at [displayedLevel]; 0 if none. */
    fun titleNameResId(displayedLevel: Int): Int = when (displayedLevel) {
        1 -> R.string.lvl_title_1
        5 -> R.string.lvl_title_5
        10 -> R.string.lvl_title_10
        15 -> R.string.lvl_title_15
        20 -> R.string.lvl_title_20
        25 -> R.string.lvl_title_25
        30 -> R.string.lvl_title_30
        35 -> R.string.lvl_title_35
        40 -> R.string.lvl_title_40
        45 -> R.string.lvl_title_45
        50 -> R.string.lvl_title_50
        else -> 0
    }

    /** Plain-Kotlin milestone title at [displayedLevel]; "" if none. Mirrors lvl_title_*. */
    fun titleName(displayedLevel: Int, arabic: Boolean): String = when (displayedLevel) {
        1 -> if (arabic) "مشّاء جديد" else "New Walker"
        5 -> if (arabic) "خطوات أولى" else "First Steps"
        10 -> if (arabic) "مشّاء منتظم" else "Regular Walker"
        15 -> if (arabic) "رفيق الطريق" else "Road Companion"
        20 -> if (arabic) "مستكشف الأحياء" else "Neighbourhood Explorer"
        25 -> if (arabic) "صائد الكيلومترات" else "Kilometre Hunter"
        30 -> if (arabic) "قاهر المسافات" else "Distance Conqueror"
        35 -> if (arabic) "روح الماراثون" else "Marathon Soul"
        40 -> if (arabic) "رحّال" else "Wayfarer"
        45 -> if (arabic) "حارس الدروب" else "Trail Keeper"
        50 -> if (arabic) "أسطورة ماشي" else "Mashy Legend"
        else -> ""
    }

    private fun titleBadge(displayedLevel: Int, arabic: Boolean): Badge {
        val arg = formatInt(displayedLevel.toLong(), arabic)
        return Badge(
            id = "title-$displayedLevel",
            name = titleName(displayedLevel, arabic),
            description = if (arabic) {
                "اوصل للمستوى $arg"
            } else {
                "Reach level $arg"
            },
            earnedDescription = if (arabic) {
                "وصلت للمستوى $arg"
            } else {
                "Reached level $arg"
            },
            nameResId = titleNameResId(displayedLevel),
            descResId = R.string.lvl_badge_title_desc_fmt,
            earnedDescResId = R.string.lvl_badge_title_earned_desc_fmt,
            arg = arg
        )
    }

    /**
     * Fixed tiers + endless generated tiers. Returns all badges earned.
     * One badge per trigger (M16): the old "first walk" badge duplicated the
     * "1 walk" badge (same trigger — finishing a first walk), so it is gone;
     * "walks-1" is the single badge for that trigger.
     */
    fun badgesFor(
        totalKm: Double,
        bestStreakDays: Int,
        currentStreakDays: Int,
        totalWalks: Int,
        arabic: Boolean = false,
        bestLevelEver: Int = 0
    ): List<Badge> {
        val earned = mutableListOf<Badge>()
        // Milestone title badges: keyed to the BEST-EVER displayed
        // level (current level from live XP, or the stored best —
        // whichever is higher), so they are earned forever even if
        // totals later shrink (e.g. a deleted walk).
        val currentDisplayed = levelForXp(xpFor(totalKm, totalWalks, bestStreakDays)).index + 1
        val bestDisplayed = bestLevelEver(bestLevelEver, currentDisplayed)
        for (t in TITLE_LEVELS) {
            if (bestDisplayed >= t) earned += titleBadge(t, arabic)
        }
        // Streak badges
        val streakTiers = listOf(3, 7, 14, 30, 60, 90, 180, 365, 730, 1_000)
        for (t in streakTiers) {
            if (bestStreakDays >= t) earned += streakBadge(t, arabic)
        }
        var nextStreak = 1_500
        while (bestStreakDays >= nextStreak) {
            earned += streakBadge(nextStreak, arabic)
            nextStreak = (nextStreak * 1.5).toInt()
        }
        // Distance badges
        val kmTiers = listOf(1.0, 5.0, 25.0, 50.0, 100.0, 250.0, 500.0, 1_000.0, 2_500.0, 5_000.0, 10_000.0, 25_000.0)
        for (t in kmTiers) {
            if (totalKm >= t) earned += kmBadge(t, arabic)
        }
        var nextKm = 37_500.0
        while (totalKm >= nextKm) {
            earned += kmBadge(nextKm, arabic)
            nextKm *= 1.5
        }
        // Walk-count badges
        val walkTiers = listOf(1, 10, 25, 50, 100, 250, 500)
        for (t in walkTiers) {
            if (totalWalks >= t) earned += walksBadge(t, arabic)
        }
        var nextWalks = 750
        while (totalWalks >= nextWalks) {
            earned += walksBadge(nextWalks, arabic)
            nextWalks = (nextWalks * 1.5).toInt()
        }
        return earned
    }

    /**
     * All badge ids the user could ever earn (for display grids) — fixed
     * tiers only (40 badges: 11 title + 10 streak + 12 distance +
     * 7 walk-count).
     * NOTE for the Profile agent (M16): [badgesFor] can also return endless
     * generated badges that are NOT in this list — the generated tiers keep
     * the SAME plain prefixes and continue x1.5 (streak-1500, streak-2250,
     * …; km-37500, km-56250, …; walks-750, walks-1125, …). There is NO
     * "g-" prefix anywhere in this API: no generated id starts with "g-",
     * and no code here handles one. So counting earned badges against this
     * list's size can read e.g. "42 of 40". Display the header as
     * earned-of-displayed-total: count only earned badges whose id is in
     * this list, or cap the earned count at this list's size.
     */
    fun allFixedBadges(arabic: Boolean = false): List<Badge> {
        val fixed = mutableListOf<Badge>()
        for (t in TITLE_LEVELS) fixed += titleBadge(t, arabic)
        for (t in listOf(3, 7, 14, 30, 60, 90, 180, 365, 730, 1_000)) fixed += streakBadge(t, arabic)
        for (t in listOf(1.0, 5.0, 25.0, 50.0, 100.0, 250.0, 500.0, 1_000.0, 2_500.0, 5_000.0, 10_000.0, 25_000.0)) fixed += kmBadge(t, arabic)
        for (t in listOf(1, 10, 25, 50, 100, 250, 500)) fixed += walksBadge(t, arabic)
        return fixed
    }
}
