package com.mashy.walkers.service

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.mashy.walkers.AppContainer
import com.mashy.walkers.data.StepSource
import java.util.concurrent.TimeUnit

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
                val title = if (arabic) "تمت مزامنة خطواتك" else "Steps synced"
                val body = if (arabic) {
                    "أضافت المزامنة $added خطوة من ${profile.healthApp ?: "Health Connect"}."
                } else {
                    "Sync added $added steps from ${profile.healthApp ?: "Health Connect"}."
                }
                Notifications.showAndStore(
                    applicationContext, Notifications.NOTIF_SYNC_ID, "health_sync", title, body
                )
            }
            Result.success()
        } catch (_: Exception) {
            Result.retry()
        }
    }

    companion object {
        const val UNIQUE_NAME = "mashy_health_sync"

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
