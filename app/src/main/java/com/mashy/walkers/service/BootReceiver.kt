package com.mashy.walkers.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.mashy.walkers.AppContainer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Re-arms everything a reboot would otherwise kill:
 * - the daily end-of-day reminder,
 * - the periodic Health Connect sync,
 * - and the tracking service itself — always, not only when a live walk
 *   session survived the reboot. Background step counting runs all day,
 *   not only during walks, so a reboot must never leave the counter off
 *   until the user next opens the app. B0: the start is guarded inside
 *   TrackingService — after a reboot with no activity permission
 *   granted there is no claimable foreground-service type on
 *   Android 14+, so it does not start (and does not crash); counting
 *   begins when the permission is granted in the app.
 * - M4: a live walk session that survived the reboot is checked
 *   for real here (this receiver already runs on IO with goAsync,
 *   so the suspend DB read is safe): a GPS-only walk (no activity
 *   permission) then starts as a live walk and may claim
 *   `location` when fine location + services are on, instead of
 *   being refused as background counting and orphaned. With no
 *   session the start stays background health-only.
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
                // M4: real session check (async is safe here). A
                // failed read falls back to a plain start, whose
                // persisted-hint recovery still covers a GPS-only
                // walk; it must not skip the start entirely.
                val liveWalk = try {
                    AppContainer.repository.getLiveSession() != null
                } catch (_: Exception) {
                    false
                }
                TrackingService.start(context, liveWalk = liveWalk)
            } catch (e: Exception) {
                // Not silent: a failed re-arm leaves reminders / sync
                // / counting off until the next launch, so log it.
                Log.w("BootReceiver", "Re-arm after boot failed", e)
            } finally {
                pending.finish()
            }
        }
    }
}
