package com.mashy.walkers.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.mashy.walkers.AppContainer
import com.mashy.walkers.R

/**
 * All system notifications Mashy posts. Two channels exist:
 * - [CHANNEL_WALK]: the persistent foreground-service notification while
 *   tracking (low importance, never noisy).
 * - [CHANNEL_ALERTS]: reminders, walk-request acceptances, SOS and sync
 *   results (default importance).
 *
 * Storing a row in the in-app notifications table is a separate step done by
 * the caller through [com.mashy.walkers.data.MashyFeatures.notify]; this
 * object only talks to the system NotificationManager.
 */
object Notifications {
    const val CHANNEL_WALK = "mashy_walk"
    const val CHANNEL_ALERTS = "mashy_alerts"

    const val NOTIF_WALK_ID = 1001
    const val NOTIF_REMINDER_ID = 1002
    const val NOTIF_REQUEST_ID = 1003
    const val NOTIF_SOS_ID = 1004
    const val NOTIF_SYNC_ID = 1005
    const val NOTIF_STILL_WALKING_ID = 1006
    const val NOTIF_PERMISSION_ID = 1007

    fun createChannels(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_WALK, "Walking", NotificationManager.IMPORTANCE_LOW
            ).apply { description = "Live walk tracking status" }
        )
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ALERTS, "Alerts", NotificationManager.IMPORTANCE_DEFAULT
            ).apply { description = "Reminders, walk requests, SOS and sync results" }
        )
    }

    /**
     * Intent that opens the app's launcher activity. Resolved through the
     * package manager instead of referencing the Activity class directly,
     * so the services layer never depends on the UI layer.
     */
    private fun openAppIntent(context: Context): PendingIntent? {
        val intent = context.packageManager
            .getLaunchIntentForPackage(context.packageName)?.apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
            } ?: return null
        return PendingIntent.getActivity(
            context, 0, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun serviceActionIntent(context: Context, action: String, requestCode: Int): PendingIntent {
        val intent = Intent(context, TrackingService::class.java).setAction(action)
        return PendingIntent.getService(
            context, requestCode, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    /**
     * Foreground notification for the tracking service. While a live walk is
     * running it shows live steps and distance; while idle it shows that the
     * step counter is watching in the background. Pause/Resume/Stop actions
     * are offered so the user can control the walk from the notification.
     */
    fun walkNotification(
        context: Context,
        steps: Int,
        km: Double,
        paused: Boolean,
        walking: Boolean
    ): Notification {
        createChannels(context)
        val title = if (walking) {
            if (paused) context.getString(R.string.notif_walk_paused)
            else context.getString(R.string.notif_walk_title)
        } else {
            context.getString(R.string.notif_idle_title)
        }
        val body = if (walking) {
            context.getString(R.string.notif_walk_body, steps, km)
        } else {
            context.getString(R.string.notif_idle_body, steps)
        }
        val builder = NotificationCompat.Builder(context, CHANNEL_WALK)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(title)
            .setContentText(body)
            .setContentIntent(openAppIntent(context))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
        if (walking) {
            if (paused) {
                builder.addAction(
                    0, context.getString(R.string.notif_resume),
                    serviceActionIntent(context, TrackingService.ACTION_RESUME, 11)
                )
            } else {
                builder.addAction(
                    0, context.getString(R.string.notif_pause),
                    serviceActionIntent(context, TrackingService.ACTION_PAUSE, 12)
                )
            }
            builder.addAction(
                0, context.getString(R.string.notif_stop),
                serviceActionIntent(context, TrackingService.ACTION_STOP, 13)
            )
        }
        return builder.build()
    }

    /** Post a one-shot alert notification (no DB row — see [showAndStore]). */
    fun show(context: Context, id: Int, title: String, body: String) {
        createChannels(context)
        val notification = NotificationCompat.Builder(context, CHANNEL_ALERTS)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setContentIntent(openAppIntent(context))
            .setAutoCancel(true)
            .build()
        NotificationManagerCompat.from(context).notify(id, notification)
    }

    /**
     * Post a system notification and store the same message in the in-app
     * notifications table, so it shows up in the app even if the system
     * notification was dismissed. Returns false when the system post was
     * refused (e.g. notifications permission missing) — the in-app row is
     * still stored so the message is never lost silently.
     */
    suspend fun showAndStore(context: Context, id: Int, type: String, title: String, body: String): Boolean {
        AppContainer.features.notify(type, title, body)
        return try {
            show(context, id, title, body)
            true
        } catch (_: SecurityException) {
            false
        }
    }
}
