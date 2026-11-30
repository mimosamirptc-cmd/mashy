package com.mashy.walkers.data

import com.mashy.walkers.R
import java.text.NumberFormat
import java.util.Locale

/**
 * Levels and badges, generated endlessly (web Build 24 parity).
 * Named levels end at 10,000 km; beyond that thresholds keep growing x1.5
 * as "Eternal walker +N". Badges also generate endlessly past the fixed tiers.
 *
 * Localisation (H3): level and badge names/descriptions are NO LONGER
 * English-only. Two paths exist, both backed by the same string resources
 * (the lvl_name_* and lvl_badge_*_fmt entries in values + values-ar):
 *
 *  1. Compose path (preferred): [levelNameResId] and [Badge.nameResId] /
 *     [Badge.descResId] give the resource id. Resolve them with
 *     stringResource(resId, badge.arg) for the plain-string km badge, or
 *     pluralStringResource(resId, badge.qty, badge.arg) for the streak
 *     and walks badges, whose resources are <plurals> — [Badge.qty] is
 *     the raw tier number that selects the plural form, while [Badge.arg]
 *     is the already locale-formatted number (e.g. "٧" in Arabic,
 *     "1,000" in English) shown as %1$s. [Badge.qty] is 0 exactly for
 *     the km badge (plain string, "كم" is invariant); a non-zero qty
 *     always means a plurals resource. MainActivity applies the profile
 *     language to the activity locale, so stringResource follows the
 *     profile language.
 *  2. Plain-Kotlin path: the overloads taking [arabic] — [levelName],
 *     [levelFor], [nextLevelFor], [badgesFor], [allFixedBadges] — return
 *     localised text directly. Their Arabic tables mirror the string
 *     resources exactly; keep the two in sync when editing either.
 *
 * The legacy no-[arabic] signatures still exist and return English, so
 * existing call sites keep compiling until they migrate.
 *
 * Profile call-site migration (Profile agent — Levels.kt cannot do this,
 * ProfileScreen.kt is owned by another agent):
 *   val level = Levels.levelFor(lifetimeKm, arabic)
 *   val nextLevel = Levels.nextLevelFor(lifetimeKm, arabic)
 *   // or: stringResource(Levels.levelNameResId(level.index))
 *   val earnedBadges = Levels.badgesFor(lifetimeKm, streakLongest, streakNow, totalWalks, arabic)
 *   val allBadges = Levels.allFixedBadges(arabic)
 *   // or resolve each badge: pluralStringResource(badge.nameResId,
 *     badge.qty, badge.arg) for streak/walks badges (qty != 0),
 *     stringResource(badge.nameResId, badge.arg) for the km badge
 *     (qty == 0) — see [Badge.qty].
 *
 * The hardcoded [Badge.name]/[Badge.description] strings are
 * FALLBACK-ONLY (kept so the plain-Kotlin path and the Profile
 * nameResId == 0 fallback keep compiling): Profile always renders
 * through nameResId/descResId, never through them, so they are not a
 * live leak — but they are a dual-source hazard, and the Arabic ones
 * cannot express the plural forms (e.g. they still read "سلسلة ٣ يوم").
 * Do not render them when a resId exists, and keep them in sync only
 * loosely; the resId + qty path is authoritative.
 */
object Levels {

    data class Level(val index: Int, val name: String, val thresholdKm: Double)

    private val NAMED_EN = listOf(
        0.0 to "New walker",
        5.0 to "First steps",
        25.0 to "Getting going",
        50.0 to "Steady walker",
        100.0 to "Regular",
        250.0 to "Committed",
        500.0 to "Strong walker",
        1_000.0 to "Kilometre hunter",
        2_000.0 to "Golden legend",
        5_000.0 to "Marathon soul",
        10_000.0 to "Eternal walker"
    )

    /** Arabic names, mirroring R.string.lvl_name_0..10. */
    private val NAMED_AR = listOf(
        0.0 to "مشّاء جديد",
        5.0 to "خطوات أولى",
        25.0 to "بداية الانطلاق",
        50.0 to "مشّاء ثابت",
        100.0 to "منتظم",
        250.0 to "ملتزم",
        500.0 to "مشّاء قوي",
        1_000.0 to "صائد الكيلومترات",
        2_000.0 to "أسطورة ذهبية",
        5_000.0 to "روح الماراثون",
        10_000.0 to "مشّاء أبدي"
    )

    /** Resource id of the name for each named level; mirrors NAMED_EN/AR. */
    private val NAMED_RES = listOf(
        R.string.lvl_name_0,
        R.string.lvl_name_1,
        R.string.lvl_name_2,
        R.string.lvl_name_3,
        R.string.lvl_name_4,
        R.string.lvl_name_5,
        R.string.lvl_name_6,
        R.string.lvl_name_7,
        R.string.lvl_name_8,
        R.string.lvl_name_9,
        R.string.lvl_name_10
    )

    /** Integer with grouping, Arabic-Indic digits when [arabic] is true. */
    private fun formatInt(n: Long, arabic: Boolean): String {
        val grouped = NumberFormat.getIntegerInstance(Locale.US).format(n)
        if (!arabic) return grouped
        val digits = charArrayOf('٠', '١', '٢', '٣', '٤', '٥', '٦', '٧', '٨', '٩')
        // Arabic grouping separator is ٫, not the Latin "," from
        // Locale.US (same rule as UiHelpers.formatNum) — "١,٠٠٠" must
        // read "١٫٠٠٠", in badge args and "Eternal walker +N" names.
        return grouped.map { if (it in '0'..'9') digits[it - '0'] else it }.joinToString("").replace(',', '٫')
    }

    /** Threshold for level [index] (0-based). Endless past the named table. */
    fun thresholdKm(index: Int): Double {
        if (index < NAMED_EN.size) return NAMED_EN[index].first
        var t = 10_000.0
        repeat(index - NAMED_EN.size + 1) { t *= 1.5 }
        return t
    }

    /**
     * String-resource id for the name of level [index]. For the named levels
     * this is R.string.lvl_name_0..10; past the table it is
     * R.string.lvl_eternal_fmt ("Eternal walker +%1$s"), whose argument is
     * the "+N" number — pass formatNum(index - 10, arabic) as the argument.
     */
    fun levelNameResId(index: Int): Int {
        if (index < NAMED_RES.size) return NAMED_RES[index]
        return R.string.lvl_eternal_fmt
    }

    /** Legacy English name for level [index]. Kept for existing call sites. */
    fun levelName(index: Int): String = levelName(index, arabic = false)

    /** Localised name for level [index] (English unless [arabic] is true). */
    fun levelName(index: Int, arabic: Boolean): String {
        if (index < NAMED_EN.size) {
            return if (arabic) NAMED_AR[index].second else NAMED_EN[index].second
        }
        val n = index - NAMED_EN.size + 1
        return if (arabic) "مشّاء أبدي +${formatInt(n.toLong(), true)}"
        else "Eternal walker +$n"
    }

    fun levelFor(totalKm: Double): Level = levelFor(totalKm, arabic = false)

    fun levelFor(totalKm: Double, arabic: Boolean): Level {
        var idx = 0
        while (thresholdKm(idx + 1) <= totalKm) idx++
        return Level(idx, levelName(idx, arabic), thresholdKm(idx))
    }

    fun nextLevelFor(totalKm: Double): Level = nextLevelFor(totalKm, arabic = false)

    fun nextLevelFor(totalKm: Double, arabic: Boolean): Level {
        val cur = levelFor(totalKm, arabic)
        val next = cur.index + 1
        return Level(next, levelName(next, arabic), thresholdKm(next))
    }

    /**
     * A badge. [name]/[description] are FALLBACK-ONLY display strings in
     * the locale requested from [badgesFor]/[allFixedBadges] (English by
     * default) — Profile never renders them when a resId exists (see the
     * file header). [nameResId]/[descResId] are the string resources
     * behind them and [arg] is the already locale-formatted number to
     * pass as their %1$s argument — e.g. pluralStringResource(
     * badge.nameResId, badge.qty, badge.arg). [qty] is the raw tier
     * number (days for a streak badge, walks for a walks badge) that
     * selects the <plurals> form; it is 0 for the km badge, whose
     * resources are plain <string>s ("كم" is invariant) and which is
     * resolved with stringResource(resId, arg) instead.
     */
    data class Badge(
        val id: String,
        val name: String,
        val description: String,
        val nameResId: Int = 0,
        val descResId: Int = 0,
        val arg: String = "",
        val qty: Int = 0
    )

    private fun streakBadge(t: Int, arabic: Boolean): Badge {
        val arg = formatInt(t.toLong(), arabic)
        return Badge(
            id = "streak-$t",
            name = if (arabic) "سلسلة $arg يوم" else "$arg-day streak",
            description = if (arabic) "حقق سلسلة $arg يوم" else "Reach a $arg-day streak",
            nameResId = R.plurals.lvl_badge_streak_fmt,
            descResId = R.plurals.lvl_badge_streak_desc_fmt,
            arg = arg,
            qty = t
        )
    }

    private fun kmBadge(t: Double, arabic: Boolean): Badge {
        val arg = formatInt(t.toLong(), arabic)
        return Badge(
            id = "km-${t.toInt()}",
            name = if (arabic) "مشيت $arg كم" else "$arg km walked",
            description = if (arabic) "امشِ $arg كم إجمالاً" else "Walk $arg km in total",
            nameResId = R.string.lvl_badge_km_fmt,
            descResId = R.string.lvl_badge_km_desc_fmt,
            arg = arg
        )
    }

    private fun walksBadge(t: Int, arabic: Boolean): Badge {
        val arg = formatInt(t.toLong(), arabic)
        return Badge(
            id = "walks-$t",
            name = if (arabic) "$arg مشية" else "$arg walks",
            description = if (arabic) "أكمل $arg مشية" else "Finish $arg walks",
            nameResId = R.plurals.lvl_badge_walks_fmt,
            descResId = R.plurals.lvl_badge_walks_desc_fmt,
            arg = arg,
            qty = t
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
        arabic: Boolean = false
    ): List<Badge> {
        val earned = mutableListOf<Badge>()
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
     * tiers only (29 badges: 10 streak + 12 distance + 7 walk-count).
     * NOTE for the Profile agent (M16): [badgesFor] can also return endless
     * generated badges that are NOT in this list — the generated tiers keep
     * the SAME plain prefixes and continue x1.5 (streak-1500, streak-2250,
     * …; km-37500, km-56250, …; walks-750, walks-1125, …). There is NO
     * "g-" prefix anywhere in this API: no generated id starts with "g-",
     * and no code here handles one. So counting earned badges against this
     * list's size can read e.g. "31 of 29". Display the header as
     * earned-of-displayed-total: count only earned badges whose id is in
     * this list, or cap the earned count at this list's size.
     */
    fun allFixedBadges(arabic: Boolean = false): List<Badge> {
        val fixed = mutableListOf<Badge>()
        for (t in listOf(3, 7, 14, 30, 60, 90, 180, 365, 730, 1_000)) fixed += streakBadge(t, arabic)
        for (t in listOf(1.0, 5.0, 25.0, 50.0, 100.0, 250.0, 500.0, 1_000.0, 2_500.0, 5_000.0, 10_000.0, 25_000.0)) fixed += kmBadge(t, arabic)
        for (t in listOf(1, 10, 25, 50, 100, 250, 500)) fixed += walksBadge(t, arabic)
        return fixed
    }
}
