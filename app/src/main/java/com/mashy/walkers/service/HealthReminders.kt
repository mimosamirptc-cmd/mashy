package com.mashy.walkers.service

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.mashy.walkers.AppContainer
import com.mashy.walkers.R
import com.mashy.walkers.data.AppPrefs
import java.time.Duration
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException

/**
 * Optional bedtime / water reminders (off by default, Settings
 * toggles). Periodic WorkManager work like the end-of-day
 * reminder — no exact-alarm permission, survives Doze:
 *  - bedtime: daily ~23:00 Cairo;
 *  - water: every 2 hours, but only posts 08:00–22:00 Cairo and
 *    only while today's logged water is under the goal.
 * Each run re-checks its toggle, so turning a reminder off stops
 * it even before the unique work is cancelled.
 */
class HealthReminderWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val kind = inputData.getString(KEY_KIND) ?: return Result.success()
        return try {
            AppContainer.init(applicationContext)
            val profile = AppContainer.repository.getProfile()
            val ctx = Notifications.localizedContext(
                applicationContext, profile.language
            )
            when (kind) {
                KIND_BEDTIME -> {
                    if (AppPrefs.bedtimeReminderEnabled(applicationContext)) {
                        Notifications.showAndStore(
                            applicationContext,
                            NOTIF_BEDTIME,
                            "reminder",
                            ctx.getString(R.string.fx_bedtime_title),
                            ctx.getString(R.string.fx_bedtime_body)
                        )
                    }
                }
                KIND_WATER -> {
                    val hour = LocalDateTime.now(CAIRO).hour
                    if (AppPrefs.waterReminderEnabled(applicationContext) &&
                        hour in 8..21
                    ) {
                        val today = com.mashy.walkers.data.Dates.today()
                        val ml = AppContainer.repository.waterToday(today)
                        if (ml < profile.waterGoalMl) {
                            Notifications.showAndStore(
                                applicationContext,
                                NOTIF_WATER,
                                "reminder",
                                ctx.getString(R.string.fx_water_title),
                                ctx.getString(R.string.fx_water_body)
                            )
                        }
                    }
                }
            }
            Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            Result.success()
        }
    }

    companion object {
        const val KEY_KIND = "kind"
        const val KIND_BEDTIME = "bedtime"
        const val KIND_WATER = "water"
        const val UNIQUE_BEDTIME = "mashy_bedtime_reminder"
        const val UNIQUE_WATER = "mashy_water_reminder"
        private const val NOTIF_BEDTIME = 9101
        private const val NOTIF_WATER = 9102
        private val CAIRO: ZoneId = ZoneId.of("Africa/Cairo")
    }
}

object HealthReminderScheduler {
    private val CAIRO: ZoneId = ZoneId.of("Africa/Cairo")

    /** Arm/cancel both reminders from the stored toggles. */
    fun sync(context: Context) {
        try {
            val wm = WorkManager.getInstance(context)
            if (AppPrefs.bedtimeReminderEnabled(context)) {
                val now = LocalDateTime.now(CAIRO)
                var next = now.toLocalDate().atTime(LocalTime.of(23, 0))
                if (!next.isAfter(now)) next = next.plusDays(1)
                val request = PeriodicWorkRequestBuilder<HealthReminderWorker>(
                    1, TimeUnit.DAYS
                )
                    .setInitialDelay(
                        Duration.between(now, next).toMillis(),
                        TimeUnit.MILLISECONDS
                    )
                    .setInputData(
                        workDataOf(
                            HealthReminderWorker.KEY_KIND to
                                HealthReminderWorker.KIND_BEDTIME
                        )
                    )
                    .build()
                wm.enqueueUniquePeriodicWork(
                    HealthReminderWorker.UNIQUE_BEDTIME,
                    ExistingPeriodicWorkPolicy.UPDATE, request
                )
            } else {
                wm.cancelUniqueWork(HealthReminderWorker.UNIQUE_BEDTIME)
            }
            if (AppPrefs.waterReminderEnabled(context)) {
                val request = PeriodicWorkRequestBuilder<HealthReminderWorker>(
                    2, TimeUnit.HOURS
                )
                    .setInputData(
                        workDataOf(
                            HealthReminderWorker.KEY_KIND to
                                HealthReminderWorker.KIND_WATER
                        )
                    )
                    .build()
                wm.enqueueUniquePeriodicWork(
                    HealthReminderWorker.UNIQUE_WATER,
                    ExistingPeriodicWorkPolicy.UPDATE, request
                )
            } else {
                wm.cancelUniqueWork(HealthReminderWorker.UNIQUE_WATER)
            }
        } catch (_: Exception) {
            // A missed enrolment must never crash the app.
        }
    }
}
