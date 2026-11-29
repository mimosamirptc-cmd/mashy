package com.mashy.walkers.service

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.mashy.walkers.AppContainer
import java.time.Duration
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * End-of-day reminder. Runs once a day around the user's reminder time
 * (profile.reminderTime, default 20:00). If the daily goal has not been
 * reached yet it posts a visible notification and stores the same message
 * in the in-app notifications table. It also refreshes the streak freezes
 * after the day boundary, so a missed day consumes a freeze correctly.
 *
 * The work is periodic (24 h) rather than exact-alarm based, so it works
 * without the exact-alarm permission and survives Doze.
 */
class ReminderWorker(appContext: Context, params: WorkerParameters) :
    CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        AppContainer.init(applicationContext)
        val repository = AppContainer.repository
        return try {
            repository.refreshStreakFreezes()
            val profile = repository.getProfile()
            val today = repository.today()
            if (today.steps < today.goal) {
                val arabic = profile.language == "ar"
                val title = if (arabic) "لسه فاضل ${today.goal - today.steps} خطوة" else "Still ${today.goal - today.steps} steps to go"
                val body = if (arabic) {
                    "وصلت ${today.steps} من هدف ${today.goal} خطوة النهاردة — تمشية قصيرة تكمل يومك."
                } else {
                    "You are at ${today.steps} of your ${today.goal}-step goal today — a short walk finishes the day."
                }
                Notifications.showAndStore(
                    applicationContext, Notifications.NOTIF_REMINDER_ID, "reminder", title, body
                )
            }
            Result.success()
        } catch (_: Exception) {
            Result.retry()
        }
    }

    companion object {
        const val UNIQUE_NAME = "mashy_end_of_day_reminder"
    }
}

/** Schedules (and reschedules) the daily end-of-day reminder. */
object ReminderScheduler {
    private val CAIRO: ZoneId = ZoneId.of("Africa/Cairo")

    /**
     * Non-suspending entry point: reads the profile on a background thread
     * and enqueues the periodic work. Safe to call from MainActivity,
     * BootReceiver, or the profile screen after the reminder time changes.
     */
    fun schedule(context: Context) {
        CoroutineScope(Dispatchers.IO).launch {
            AppContainer.init(context)
            val reminderTime = try {
                AppContainer.repository.getProfile().reminderTime
            } catch (_: Exception) {
                "20:00"
            }
            val delay = delayUntilNextReminder(reminderTime)
            val request = PeriodicWorkRequestBuilder<ReminderWorker>(1, TimeUnit.DAYS)
                .setInitialDelay(delay.toMillis(), TimeUnit.MILLISECONDS)
                .addTag("reminder")
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                ReminderWorker.UNIQUE_NAME, ExistingPeriodicWorkPolicy.UPDATE, request
            )
        }
    }

    fun cancel(context: Context) {
        WorkManager.getInstance(context).cancelUniqueWork(ReminderWorker.UNIQUE_NAME)
    }

    /** Delay until the next occurrence of the given reminder time (HH:mm). */
    fun delayUntilNextReminder(reminderTime: String): Duration {
        val now = LocalDateTime.now(CAIRO)
        val time = try {
            LocalTime.parse(reminderTime)
        } catch (_: Exception) {
            LocalTime.of(20, 0)
        }
        var next = now.toLocalDate().atTime(time)
        if (!next.isAfter(now)) next = next.plusDays(1)
        return Duration.between(now, next)
    }
}
