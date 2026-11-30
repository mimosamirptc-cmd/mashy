package com.mashy.walkers.service

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.mashy.walkers.AppContainer
import com.mashy.walkers.R
import com.mashy.walkers.data.StepSource
import com.mashy.walkers.ui.formatNum
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException

/**
 * Background Health Connect sync. Runs every 6 hours while the user's step
 * source is Health Connect: imports the day total through
 * [HealthConnectManager] (delta-only, never double-counts live-walk steps)
 * and posts a visible notification only when steps were actually added.
 * When the permission is missing or Health Connect is unavailable the sync
 * is a silent no-op — it never invents steps and never clears the link.
 */
class HealthSyncWorker(appContext: Context, params: WorkerParameters) :
    CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        AppContainer.init(applicationContext)
        return try {
            val profile = AppContainer.repository.getProfile()
            if (profile.stepSource != StepSource.HEALTH.name || !profile.healthConnected) {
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
                val body = ctx.getString(
                    R.string.notif_health_sync_body,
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
            // Capped retries, like the other workers: a sync that keeps
            // failing must fail visibly instead of retrying forever.
            if (runAttemptCount >= MAX_ATTEMPTS) Result.failure() else Result.retry()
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
