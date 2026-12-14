package com.mashy.walkers.data

import android.content.Context
import com.mashy.walkers.BuildConfig

/**
 * F14: when may the background auto-walk route recorder start GPS?
 *
 * Before this, GPS started on the first step of any bout whenever
 * fine location was granted — moving around the house kept GPS on
 * all day (battery + location indicator). Now:
 *  - default ON ([isEnabled]): Mahmoud asked for it on by
 *    default; an explicit off in Settings is respected;
 *  - and only once the bout looks like a real walk: at least
 *    [MIN_BOUT_STEPS] steps or [MIN_BOUT_MS] of continuous
 *    stepping. The route then covers the walk from that point;
 *    distance/steps before it still count via steps (F5 excess
 *    only ever adds what GPS proves beyond steps).
 */
object AutoRoutePolicy {
    const val MIN_BOUT_STEPS = 300
    const val MIN_BOUT_MS = 180_000L

    private const val PREFS = "mashy_auto_route"
    private const val KEY_ENABLED = "auto_route_enabled"

    /** Release/Play builds hide and force-disable auto-route. */
    val isAvailable: Boolean get() = BuildConfig.AUTO_ROUTE_AVAILABLE

    fun isEnabled(context: Context): Boolean =
        isAvailable && context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_ENABLED, true)

    fun setEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_ENABLED, enabled && isAvailable).apply()
    }

    /** Pure gate, unit-tested (F14). */
    fun shouldStartGps(
        optIn: Boolean,
        boutSteps: Int,
        boutDurationMs: Long
    ): Boolean =
        optIn && (boutSteps >= MIN_BOUT_STEPS || boutDurationMs >= MIN_BOUT_MS)
}
