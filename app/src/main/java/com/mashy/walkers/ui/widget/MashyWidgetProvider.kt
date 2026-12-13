package com.mashy.walkers.ui.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import com.mashy.walkers.AppContainer
import com.mashy.walkers.MainActivity
import com.mashy.walkers.R
import com.mashy.walkers.ui.formatNum
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Home-screen widget (Phase 1 health features): today's steps, the daily
 * goal, and a progress bar. Tap anywhere to open the app.
 *
 * - Room is never read on the main thread: every update runs on
 *   Dispatchers.IO (goAsync keeps the broadcast alive in onUpdate).
 * - Never invents data: the numbers always come from a DB read. On any
 *   read failure the widget shows 0 steps and the goal from the profile
 *   if that read succeeded — 0 is honest, a stale or invented number
 *   is not.
 * - Service-driven refreshes go through [requestUpdate], throttled to at
 *   most once per 60 s so step events cannot cause an update storm.
 *   The throttle is trailing-edge: a refresh requested inside the
 *   window (or while an update is in flight) is not dropped, it runs
 *   once when the window ends — otherwise stopping walking right
 *   after a dropped request left the widget stale until the system's
 *   30-minute period.
 * - Goal shown is today's daily-row goal first (the same goal the
 *   Today screen shows: `today?.goal ?: profile?.goal`), so a midday
 *   goal change cannot make widget and app disagree; the profile goal
 *   is only the fallback when the daily row cannot be read.
 * - Label/goal text follow the in-app language (profile), not the
 *   phone locale: the launcher inflates the layout with the phone
 *   locale, so every text is set explicitly from a configuration
 *   context in the profile language, matching the digits.
 */
class MashyWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        val pending = goAsync()
        updateWidgets(context, appWidgetIds) { success ->
            // A system update counts for the service throttle too, so a
            // step commit a second later schedules one trailing refresh
            // instead of pushing a duplicate update immediately.
            if (success) {
                synchronized(lock) {
                    lastUpdateMs = System.currentTimeMillis()
                }
            }
            try {
                pending.finish()
            } catch (_: Exception) {
            }
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == ACTION_REFRESH) {
            // Fallback path if the provider ever runs in another process:
            // same throttled update as the direct static call.
            requestUpdate(context)
            return
        }
        super.onReceive(context, intent)
    }

    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        // No per-widget state to clean up.
    }

    override fun onDisabled(context: Context) {
        // No shared state to clean up.
    }

    companion object {
        /** Broadcast action for refresh requests from the step service. */
        const val ACTION_REFRESH = "com.mashy.walkers.action.REFRESH_WIDGET"

        /** Service-driven refreshes: at most once per 60 s. */
        private const val THROTTLE_MS = 60_000L

        /** Guards [lastUpdateMs], [updateInFlight], [refreshPending]
         * and [trailingScheduled]. */
        private val lock = Any()

        @Volatile
        private var lastUpdateMs: Long = 0L

        /** A requestUpdate-driven update is running (guarded by
         * [lock], like [lastUpdateMs]). */
        private var updateInFlight: Boolean = false

        /** A refresh was requested while an update was in flight; run
         * one more when it finishes (guarded like [lastUpdateMs]). */
        private var refreshPending: Boolean = false

        /** A trailing-edge refresh is already scheduled for the end of
         * the throttle window (guarded like [lastUpdateMs]). */
        private var trailingScheduled: Boolean = false

        private val widgetScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        /**
         * Refresh all widget instances. Primary entry point for the step
         * service ([com.mashy.walkers.service.TrackingService] calls this
         * after a successful step commit). Throttled to once per 60 s,
         * trailing-edge: a call inside the window schedules exactly one
         * refresh for when the window ends, and a call during an
         * in-flight update queues one more after it — the last steps
         * before stopping are never left unshown until the 30-minute
         * system period. Never throws. The throttle stamp is taken only
         * after a successful update — a failed update leaves the stamp
         * alone, so a queued/next step event retries instead of waiting
         * out the whole window with a stale widget.
         */
        fun requestUpdate(context: Context) {
            val appContext = context.applicationContext
            val now = System.currentTimeMillis()
            var trailingDelayMs = -1L
            synchronized(lock) {
                when {
                    updateInFlight -> {
                        refreshPending = true
                        return
                    }
                    refreshDelayMs(now, lastUpdateMs) > 0L -> {
                        if (trailingScheduled) return
                        trailingScheduled = true
                        trailingDelayMs =
                            refreshDelayMs(now, lastUpdateMs)
                    }
                    else -> updateInFlight = true
                }
            }
            if (trailingDelayMs >= 0L) {
                widgetScope.launch {
                    delay(trailingDelayMs)
                    synchronized(lock) {
                        trailingScheduled = false
                    }
                    requestUpdate(appContext)
                }
                return
            }
            updateWidgets(appContext, null) { success ->
                val queued = synchronized(lock) {
                    updateInFlight = false
                    if (success) {
                        lastUpdateMs = System.currentTimeMillis()
                    }
                    val pending = refreshPending
                    refreshPending = false
                    pending
                }
                // One queued retry/refresh at most: if it also fails
                // and nothing new was requested, it stops here.
                if (queued) requestUpdate(appContext)
            }
        }

        /**
         * Pure throttle rule (unit-tested): 0 when a refresh may run
         * now, otherwise how long until the 60 s window ends. A stamp
         * in the future (clock moved backwards) never waits longer
         * than one full window.
         */
        internal fun refreshDelayMs(nowMs: Long, lastUpdateMs: Long): Long {
            if (lastUpdateMs <= 0L) return 0L
            val elapsed = nowMs - lastUpdateMs
            if (elapsed >= THROTTLE_MS) return 0L
            return (THROTTLE_MS - elapsed).coerceIn(1L, THROTTLE_MS)
        }

        /** Pure progress rule (unit-tested): percent of goal, 0..100. */
        internal fun progressPercent(steps: Int, goal: Int): Int =
            if (goal > 0 && steps > 0) {
                ((steps.toLong() * 100L / goal).toInt()).coerceIn(0, 100)
            } else {
                0
            }

        /**
         * Read today's steps + goal off the main thread and push them to
         * [appWidgetIds], or to all instances when null. [onDone] runs
         * after the update (used to finish the goAsync result) and
         * receives true when the update actually ran, false when it
         * failed before pushing anything.
         */
        private fun updateWidgets(
            context: Context,
            appWidgetIds: IntArray?,
            onDone: ((Boolean) -> Unit)?
        ) {
            widgetScope.launch {
                var success = false
                try {
                    val appContext = context.applicationContext
                    var steps = 0
                    var goal = 0
                    var arabic = false
                    try {
                        AppContainer.init(appContext)
                        val repo = AppContainer.repository
                        var profileGoal = 0
                        try {
                            val profile = repo.getProfile()
                            profileGoal = profile.goal
                            arabic = profile.language == "ar"
                        } catch (_: Exception) {
                            // Profile goal/language stay unset; today()
                            // below can still supply the goal.
                        }
                        try {
                            val today = repo.today()
                            steps = today.steps.coerceAtLeast(0)
                            // Today's row goal first — the goal the
                            // Today screen shows for this day. The
                            // profile goal is only a fallback.
                            goal = if (today.goal > 0) {
                                today.goal
                            } else {
                                profileGoal
                            }
                        } catch (_: Exception) {
                            // Steps stay 0; the profile goal (if read)
                            // still shows.
                            goal = profileGoal
                        }
                    } catch (_: Exception) {
                        // Container init failed: 0 steps, 0 goal — honest, never a crash.
                    }
                    val views = buildViews(appContext, steps, goal, arabic)
                    val manager = AppWidgetManager.getInstance(appContext)
                    val ids = appWidgetIds ?: manager.getAppWidgetIds(
                        ComponentName(appContext, MashyWidgetProvider::class.java)
                    )
                    for (id in ids) {
                        try {
                            manager.updateAppWidget(id, views)
                        } catch (_: Exception) {
                        }
                    }
                    success = true
                } catch (_: Exception) {
                } finally {
                    try {
                        onDone?.invoke(success)
                    } catch (_: Exception) {
                    }
                }
            }
        }

        private fun buildViews(
            context: Context,
            steps: Int,
            goal: Int,
            arabic: Boolean
        ): RemoteViews {
            val views = RemoteViews(context.packageName, R.layout.mashy_widget)
            // In-app language, not phone locale (see class KDoc): the
            // launcher resolves layout @string with the phone locale,
            // so label + goal line are set explicitly here.
            val localized = try {
                val config = android.content.res.Configuration(
                    context.resources.configuration
                )
                config.setLocale(Locale(if (arabic) "ar" else "en"))
                context.createConfigurationContext(config)
            } catch (_: Exception) {
                context
            }
            val safeSteps = steps.coerceAtLeast(0)
            val safeGoal = goal.coerceAtLeast(0)
            views.setTextViewText(
                R.id.wdg_label,
                localized.getString(R.string.wdg_label)
            )
            views.setTextViewText(R.id.wdg_steps, formatNum(safeSteps, arabic))
            // Reuses the existing home plurals: the goal count selects the
            // form ("of 10,000 steps" / "من ١٠٬٠٠٠ خطوة"), in both locales.
            val goalText = localized.resources.getQuantityString(
                R.plurals.home_steps_of_goal,
                safeGoal,
                formatNum(safeGoal, arabic)
            )
            views.setTextViewText(R.id.wdg_of_goal, goalText)
            views.setProgressBar(
                R.id.wdg_progress, 100,
                progressPercent(safeSteps, safeGoal), false
            )
            views.setContentDescription(
                R.id.wdg_root,
                localized.getString(
                    R.string.fx_trust_widget_steps_description,
                    formatNum(safeSteps, arabic),
                    formatNum(safeGoal, arabic)
                )
            )
            val openApp = Intent(context, MainActivity::class.java).apply {
                // From the launcher there is no existing task to reuse
                // reliably; NEW_TASK + CLEAR_TOP opens Mashy (or brings
                // its task forward) instead of stacking a second copy.
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val pending = PendingIntent.getActivity(
                context,
                0,
                openApp,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.wdg_root, pending)
            return views
        }
    }
}
