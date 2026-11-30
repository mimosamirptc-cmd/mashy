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
import java.time.Duration
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.util.concurrent.TimeUnit
import android.util.Log
import kotlinx.coroutines.CancellationException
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
            // A legacy row can carry goal <= 0 (pre-round-24 hand-edited
            // backup; no backfill) — 0 >= 0 must not count as goal-met,
            // so fall back to the clamped profile goal for the reminder
            // test and the remaining count. Normal rows already carry
            // the clamped profile goal, so this is a no-op for them.
            val goal = if (today.goal > 0) today.goal else profile.goal.coerceIn(3000, 20000)
            if (today.steps < goal) {
                val arabic = profile.language == "ar"
                val remaining = goal - today.steps
                // Profile locale, not the device locale: this worker has
                // no activity, so the Activity-only locale never reaches
                // it — resolve the strings from a locale-wrapped context.
                val ctx = Notifications.localizedContext(applicationContext, profile.language)
                // R15 sweep: plurals — the worker has no Composable
                // receiver, so getQuantityString on the locale-wrapped
                // context; the raw counts are the quantities and the
                // formatted numbers stay the display args.
                val title = ctx.resources.getQuantityString(
                    R.plurals.notif_reminder_title,
                    remaining, formatNum(remaining, arabic)
                )
                // R15 H-7: plurals — the walked-steps count governs
                // (the goal is the second arg).
                val body = ctx.resources.getQuantityString(
                    R.plurals.notif_reminder_body,
                    today.steps,
                    formatNum(today.steps, arabic), formatNum(goal, arabic)
                )
                // showAndStore stores the in-app row first, then posts the
                // system notification unless muted (mute switches are read
                // inside Notifications). A false return means the system
                // post was refused or muted — the stored row is the visible
                // fallback, so there is nothing silent left to lose.
                Notifications.showAndStore(
                    ctx, Notifications.NOTIF_REMINDER_ID, "reminder", title, body
                )
            }
            Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Capped retries — at most 3 executions total: runAttemptCount
            // is 0-based, so the 3rd execution (count 2) fails instead of
            // retrying. An end-of-day reminder that keeps failing must fail
            // visibly instead of retrying forever.
            if (runAttemptCount >= MAX_ATTEMPTS - 1) Result.failure() else Result.retry()
        }
    }

    companion object {
        const val UNIQUE_NAME = "mashy_end_of_day_reminder"
        private const val MAX_ATTEMPTS = 3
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
            // The enqueue runs async, so MainActivity's try/catch around
            // schedule() cannot cover it: a WorkManager throw (e.g. not
            // initialised) used to be uncaught in this scope and crash
            // the process. Swallow/log it here instead — a missed reminder
            // enrolment must never crash the app. Same exposure via
            // BootReceiver, which also calls schedule().
            try {
                AppContainer.init(context)
                val reminderTime = try {
                    AppContainer.repository.getProfile().reminderTime
                } catch (e: CancellationException) {
                    throw e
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
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("ReminderScheduler", "Failed to schedule daily reminder", e)
            }
        }
    }

    fun cancel(context: Context) {
        // Guarded like schedule(): WorkManager.getInstance can throw (e.g.
        // not yet initialised). Currently no callers, so latent until one
        // is added — a cancel that throws must not crash the caller.
        try {
            WorkManager.getInstance(context).cancelUniqueWork(ReminderWorker.UNIQUE_NAME)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("ReminderScheduler", "Failed to cancel daily reminder", e)
        }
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
