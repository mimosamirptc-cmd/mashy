package com.mashy.walkers.data

import android.content.Context
import android.content.SharedPreferences

/**
 * R5 monthly goal: how many days in a month the user wants to
 * hit the daily step goal. Editable 10..31 days, default 20
 * (Mahmoud 2026-12-12). Stored in app preferences
 * (SharedPreferences "mashy_home", the same file as the best
 * level), never in Room — no schema change, no migration.
 *
 * Every read and write passes through [clamp], so a hand-edited
 * or corrupt preference can never surface outside 10..31, and a
 * missing value reads as the default 20 (the old hard-coded
 * example value, so existing users see no change until they
 * edit it).
 */
object MonthlyGoal {

    const val MIN_DAYS = 10
    const val MAX_DAYS = 31
    const val DEFAULT_DAYS = 20

    const val PREFS_NAME = "mashy_home"
    const val KEY = "monthly_goal_days"

    /** Range enforcement: null (unset) -> default, else 10..31. */
    fun clamp(days: Int?): Int =
        (days ?: DEFAULT_DAYS).coerceIn(MIN_DAYS, MAX_DAYS)

    /** Stepper move with the range enforced at both ends. */
    fun stepped(current: Int, delta: Int): Int =
        clamp(clamp(current) + delta)

    fun read(prefs: SharedPreferences): Int = try {
        clamp(
            if (prefs.contains(KEY)) prefs.getInt(KEY, DEFAULT_DAYS)
            else null
        )
    } catch (_: ClassCastException) {
        // A hand-edited preference of the wrong type must read as
        // the default, never crash the host composition.
        DEFAULT_DAYS
    }

    /** Persists the clamped value and returns what was stored. */
    fun write(prefs: SharedPreferences, days: Int): Int {
        val stored = clamp(days)
        prefs.edit().putInt(KEY, stored).apply()
        return stored
    }

    fun read(context: Context): Int = read(prefs(context))

    fun write(context: Context, days: Int): Int =
        write(prefs(context), days)

    private fun prefs(context: Context): SharedPreferences =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
}
