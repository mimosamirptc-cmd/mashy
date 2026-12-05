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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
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
 */
class MashyWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        val pending = goAsync()
        updateWidgets(context, appWidgetIds) {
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

        @Volatile
        private var lastUpdateMs: Long = 0L

        /** A requestUpdate-driven update is running (guarded by the
         * companion monitor, like [lastUpdateMs]). */
        private var updateInFlight: Boolean = false

        private val widgetScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        /**
         * Refresh all widget instances. Primary entry point for the step
         * service ([com.mashy.walkers.service.TrackingService] calls this
         * after a successful step commit). Throttled: a call inside the
         * 60 s window is dropped. Never throws. The throttle stamp is
         * taken only after a successful update — a failed update leaves
         * the stamp alone, so the next step event retries instead of
         * waiting out the whole window with a stale widget.
         */
        fun requestUpdate(context: Context) {
            val now = System.currentTimeMillis()
            synchronized(this) {
                if (now - lastUpdateMs < THROTTLE_MS || updateInFlight) return
                updateInFlight = true
            }
            updateWidgets(context.applicationContext, null) { success ->
                synchronized(this) {
                    updateInFlight = false
                    if (success) lastUpdateMs = System.currentTimeMillis()
                }
            }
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
                        try {
                            val profile = repo.getProfile()
                            goal = profile.goal
                            arabic = profile.language == "ar"
                        } catch (_: Exception) {
                            // Goal stays 0 unless today() below supplies one.
                        }
                        try {
                            val today = repo.today()
                            steps = today.steps.coerceAtLeast(0)
                            if (goal <= 0) goal = today.goal
                        } catch (_: Exception) {
                            // Steps stay 0; the profile goal above (if read) still shows.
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
            views.setTextViewText(R.id.wdg_steps, formatNum(steps, arabic))
            // Reuses the existing home plurals: the goal count selects the
            // form ("of 10,000 steps" / "من ١٠٬٠٠٠ خطوة"), in both locales.
            val goalText = context.resources.getQuantityString(
                R.plurals.home_steps_of_goal,
                goal.coerceAtLeast(0),
                formatNum(goal.coerceAtLeast(0), arabic)
            )
            views.setTextViewText(R.id.wdg_of_goal, goalText)
            val progress = if (goal > 0) {
                ((steps.toLong() * 100L / goal).toInt()).coerceIn(0, 100)
            } else {
                0
            }
            views.setProgressBar(R.id.wdg_progress, 100, progress, false)
            val openApp = Intent(context, MainActivity::class.java)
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
