package com.mashy.walkers.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.mashy.walkers.AppContainer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Re-arms everything a reboot would otherwise kill:
 * - the daily end-of-day reminder,
 * - the periodic Health Connect sync,
 * - and the tracking service itself when a live walk session survived
 *   the reboot (the session row is the only copy of that walk, so the
 *   sensor must keep counting it instead of silently dropping it).
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                AppContainer.init(context)
                ReminderScheduler.schedule(context)
                HealthSyncWorker.enqueuePeriodic(context)
                if (AppContainer.repository.getLiveSession() != null) {
                    TrackingService.start(context)
                }
            } catch (_: Exception) {
            } finally {
                pending.finish()
            }
        }
    }
}
