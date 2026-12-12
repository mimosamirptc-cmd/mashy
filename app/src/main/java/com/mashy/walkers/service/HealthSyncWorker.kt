package com.mashy.walkers.service

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.mashy.walkers.AppContainer
import com.mashy.walkers.R
import com.mashy.walkers.ui.formatNum
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException

/**
 * Background Health Connect sync. Runs every 6 hours while Health Connect
 * is linked: imports the day total through
 * [HealthConnectManager] (max-reconciled, computed after any live walk has
 * finished) and posts a visible notification only when steps were
 * actually added.
 * Major 2 (D18): a run that lands while a live walk is in progress is
 * SKIPPED, not imported — live-walk steps live only in the session row
 * until Finish banks them, so a mid-walk import would count them twice
 * (6,000 sensor + 6,000 Health Connect = 12,000). The skipped run is
 * NOT rescheduled; the next periodic run, or a manual sync after the
 * walk finishes, imports the delta then. [HealthConnectManager] guards
 * the same way, so this check is defence in depth, not the only guard.
 * When the permission is missing or Health Connect is unavailable the sync
 * is a silent no-op — it never invents steps and never clears the link.
 */
class HealthSyncWorker(appContext: Context, params: WorkerParameters) :
    CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        AppContainer.init(applicationContext)
        return try {
            val profile = AppContainer.repository.getProfile()
            // D17: the sync runs whenever Health Connect is linked —
            // Built-in is always on and there is no source mode to
            // check; stepSource no longer gates anything.
            if (!profile.healthConnected) {
                return Result.success()
            }
            // Major 2 (D18): skip this run while a live walk is in
            // progress — do not import mid-walk. The walk's steps are
            // counted exactly once, on Finish; the next periodic run
            // (or a manual sync after Finish) imports the delta. A
            // skipped run succeeds silently: no notification, no retry,
            // no reschedule. No lock is held here, so getLiveSession()
            // (which takes pauseMutex) cannot deadlock. syncToday /
            // syncTodayDetailed guard the same way, so a concurrent
            // manual sync is covered even if this check races it.
            if (AppContainer.repository.getLiveSession() != null) {
                return Result.success()
            }
            val added = HealthConnectManager.syncToday(
                applicationContext, profile.healthApp ?: "Health Connect"
            )
            if (added > 0) {
                val arabic = profile.language == "ar"
                // Profile locale, not the device locale, and no hardcoded
                // strings: titles/bodies live in resources (both locales)
                // and the step count is formatted with Arabic digits when
                // the profile language is Arabic.
                val ctx = Notifications.localizedContext(applicationContext, profile.language)
                val title = ctx.getString(R.string.notif_health_sync_title)
                // Localised fallback for the app name: the old hardcoded
                // "Health Connect" leaked English into an Arabic
                // notification when no app was linked. (The syncToday
                // call above keeps its own literal: that value is the
                // stored link key, not user-visible text.)
                val appName = profile.healthApp ?: ctx.getString(R.string.notif_health_app_fallback)
                // R15 sweep: plurals — the worker has no Composable
                // receiver, so getQuantityString on the locale-wrapped
                // context; the raw added-steps count is the quantity.
                val body = ctx.resources.getQuantityString(
                    R.plurals.notif_health_sync_body,
                    added,
                    formatNum(added, arabic),
                    appName
                )
                Notifications.showAndStore(
                    ctx, Notifications.NOTIF_SYNC_ID, "health_sync", title, body
                )
            }
            Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Capped retries — at most 3 executions total: runAttemptCount
            // is 0-based, so the 3rd execution (count 2) fails instead of
            // retrying. A sync that keeps failing must fail visibly instead
            // of retrying forever.
            if (runAttemptCount >= MAX_ATTEMPTS - 1) Result.failure() else Result.retry()
        }
    }

    companion object {
        const val UNIQUE_NAME = "mashy_health_sync"
        private const val MAX_ATTEMPTS = 3

        /** Every 6 hours, kept across app restarts. Safe to call repeatedly. */
        fun enqueuePeriodic(context: Context) {
            val request = PeriodicWorkRequestBuilder<HealthSyncWorker>(6, TimeUnit.HOURS)
                .addTag("health_sync")
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                UNIQUE_NAME, ExistingPeriodicWorkPolicy.KEEP, request
            )
        }
    }
}
