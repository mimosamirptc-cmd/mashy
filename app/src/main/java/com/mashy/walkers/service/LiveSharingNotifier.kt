package com.mashy.walkers.service

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import com.mashy.walkers.AppContainer
import com.mashy.walkers.MainActivity
import com.mashy.walkers.R
import com.mashy.walkers.data.LiveSharingStopBus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Background indicator for consented live-location sharing: while
 * sharing is on, an ongoing notification says so and offers Stop,
 * so sharing is never invisible when Mashy is backgrounded.
 * Shown only after the first fix actually published (the panel
 * calls [show] then), cancelled the moment sharing stops.
 */
object LiveSharingNotifier {

    const val ACTION_STOP_SHARING =
        "com.mashy.walkers.action.STOP_LIVE_SHARING"
    const val EXTRA_REQUEST_ID = "request_id"
    const val EXTRA_UID = "uid"
    private const val CHANNEL_ID = "live_location_sharing"
    private const val NOTIF_ID = 4711

    fun show(context: Context, requestId: String, uid: String,
             partnerName: String) {
        try {
            val manager = context.getSystemService(
                Context.NOTIFICATION_SERVICE
            ) as? NotificationManager ?: return
            manager.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    context.getString(R.string.live_loc_notif_channel),
                    NotificationManager.IMPORTANCE_LOW
                )
            )
            val stopIntent = Intent(context, LiveSharingStopReceiver::class.java)
                .setAction(ACTION_STOP_SHARING)
                .putExtra(EXTRA_REQUEST_ID, requestId)
                .putExtra(EXTRA_UID, uid)
            val stopPending = PendingIntent.getBroadcast(
                context, NOTIF_ID, stopIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or
                    PendingIntent.FLAG_IMMUTABLE
            )
            val openPending = PendingIntent.getActivity(
                context, NOTIF_ID + 1,
                Intent(context, MainActivity::class.java)
                    .addFlags(
                        Intent.FLAG_ACTIVITY_SINGLE_TOP or
                            Intent.FLAG_ACTIVITY_CLEAR_TOP
                    ),
                PendingIntent.FLAG_UPDATE_CURRENT or
                    PendingIntent.FLAG_IMMUTABLE
            )
            val body = if (partnerName.isBlank()) {
                context.getString(R.string.live_loc_notif_body)
            } else {
                context.getString(
                    R.string.live_loc_notif_body_fmt, partnerName
                )
            }
            val notification = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(
                    context.getString(R.string.live_loc_notif_title)
                )
                .setContentText(body)
                .setStyle(NotificationCompat.BigTextStyle().bigText(body))
                .setContentIntent(openPending)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .addAction(
                    0, context.getString(R.string.live_loc_stop),
                    stopPending
                )
                .build()
            manager.notify(NOTIF_ID, notification)
        } catch (_: Exception) {
            // Notifications permission off: the in-app panel and
            // its Stop button remain the indicator.
        }
    }

    fun cancel(context: Context) {
        try {
            val manager = context.getSystemService(
                Context.NOTIFICATION_SERVICE
            ) as? NotificationManager ?: return
            manager.cancel(NOTIF_ID)
        } catch (_: Exception) {
        }
    }
}

/** Stop action of the sharing notification. */
class LiveSharingStopReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != LiveSharingNotifier.ACTION_STOP_SHARING) return
        val requestId = intent.getStringExtra(
            LiveSharingNotifier.EXTRA_REQUEST_ID
        ).orEmpty()
        val uid = intent.getStringExtra(
            LiveSharingNotifier.EXTRA_UID
        ).orEmpty()
        LiveSharingNotifier.cancel(context)
        if (requestId.isBlank() || uid.isBlank()) return
        // Tell any live session to stop claiming it shares.
        LiveSharingStopBus.requestStop(requestId, uid)
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                AppContainer.init(context.applicationContext)
                AppContainer.firestoreRepository
                    .stopLiveLocation(requestId, uid)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Short expiry (<=35 min) is the backstop.
            } finally {
                pending.finish()
            }
        }
    }
}
