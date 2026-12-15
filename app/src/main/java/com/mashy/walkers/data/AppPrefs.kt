package com.mashy.walkers.data

import android.content.Context
import androidx.compose.runtime.mutableStateOf

/**
 * Small user preferences that are not profile data: theme choice
 * and optional health reminders. Theme mode is held in a Compose
 * state so changing it in Settings re-themes the running app
 * immediately (no restart), and persisted for the next launch.
 */
object AppPrefs {
    enum class ThemeMode { SYSTEM, LIGHT, DARK }

    private const val PREFS = "mashy_app_prefs"
    private const val KEY_THEME = "theme_mode"
    private const val KEY_BEDTIME_REMINDER = "bedtime_reminder"
    private const val KEY_WATER_REMINDER = "water_reminder"
    private const val KEY_LEADERBOARD_OPT_IN = "leaderboard_opt_in_"

    /** Live theme mode; MainActivity reads it, Settings writes it. */
    val themeModeState = mutableStateOf(ThemeMode.SYSTEM)

    fun loadThemeMode(context: Context): ThemeMode {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_THEME, ThemeMode.SYSTEM.name)
        val mode = runCatching { ThemeMode.valueOf(raw ?: "") }
            .getOrDefault(ThemeMode.SYSTEM)
        themeModeState.value = mode
        return mode
    }

    fun setThemeMode(context: Context, mode: ThemeMode) {
        themeModeState.value = mode
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_THEME, mode.name).apply()
    }

    fun bedtimeReminderEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_BEDTIME_REMINDER, false)

    fun setBedtimeReminderEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_BEDTIME_REMINDER, enabled).apply()
    }

    fun waterReminderEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_WATER_REMINDER, false)

    fun setWaterReminderEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_WATER_REMINDER, enabled).apply()
    }

    /** Leaderboard consent is per account and OFF by default: step
     * totals are published only after the user joins ranking. */
    fun leaderboardOptIn(context: Context, uid: String): Boolean =
        uid.isNotBlank() && context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_LEADERBOARD_OPT_IN + uid, false)

    fun setLeaderboardOptIn(context: Context, uid: String, enabled: Boolean) {
        if (uid.isBlank()) return
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_LEADERBOARD_OPT_IN + uid, enabled).apply()
    }
}
