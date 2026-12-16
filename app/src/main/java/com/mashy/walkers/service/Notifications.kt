package com.mashy.walkers.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.mashy.walkers.AppContainer
import com.mashy.walkers.R
import kotlinx.coroutines.CancellationException
import java.util.Locale

/**
 * All system notifications Mashy posts. Two channels exist:
 * - [CHANNEL_WALK]: the persistent foreground-service notification while
 *   tracking (low importance, never noisy).
 * - [CHANNEL_ALERTS]: reminders, walk-request acceptances, SOS and sync
 *   results (default importance).
 *
 * Storing a row in the in-app notifications table is a separate step done by
 * the caller through [com.mashy.walkers.data.MashyFeatures.notify]; this
 * object only talks to the system NotificationManager, except for
 * [showAndStore], which does both.
 *
 * Mute switches (Profile: muteRequestNotifications) are honoured here,
 * centrally, for every non-safety notification: a muted notification is
 * still stored in the in-app table, it is just not posted to the system
 * tray. Safety alerts (SOS, permission, still-walking, sync) are never
 * muted. There is no friend/chat notification type and no switch for one.
 *
 * Step-counting notification toggle (Settings: "Show step-counting
 * notification", default ON): the persistent foreground notification
 * lives on [CHANNEL_WALK]. A foreground service MUST show a
 * notification, so the toggle never cancels it and never calls
 * stopForeground() — instead it changes the channel's importance.
 * OFF deletes CHANNEL_WALK and recreates it with IMPORTANCE_NONE for
 * the IDLE permanent-counting notification: it is still posted (same
 * id 1001, foreground requirement satisfied, counting untouched) but
 * the system does not show it. A LIVE WALK notification is always
 * visible (IMPORTANCE_LOW) whatever the toggle says — the user
 * started that walk and its Pause/Stop controls must stay reachable.
 * ON deletes + recreates it with IMPORTANCE_LOW and re-posts, so it
 * comes back. Channel importance can only change by delete +
 * recreate, and only a re-post binds the already-posted notification
 * to the new channel — so every flip recreates the channel AND
 * re-posts (via [TrackingService.refreshNotification]).
 * [createChannels] takes the live-walk state from its caller, so a
 * reboot / restart / alert post can never silently reset the channel
 * either way. CHANNEL_ALERTS is never touched by this toggle:
 * reminders, walk requests, SOS and sync keep working as before.
 * The idle notification also carries a Turn off action that opts
 * out of permanent counting entirely ([StepCountingOptIn]).
 *
 * Deep links: every notification carries an extra
 * [EXTRA_DESTINATION] ("buddy", "livewalk", or
 * "chat/<chatId>/<isGroup>/<title>") on its tap intent, and MainActivity
 * reads it (including onNewIntent) and navigates to it. The tap intent
 * brings the existing task forward (SINGLE_TOP) instead of clearing it,
 * so tapping a notification never destroys a live-walk screen.
 * Notification IDs are distinct per walk request ([requestNotifId]) so one
 * acceptance no longer overwrites the previous one.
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

    /** Notifications that must not survive account deletion. */
    val accountDeletionNotificationIds: List<Int> = listOf(
        NOTIF_WALK_ID, NOTIF_STILL_WALKING_ID
    )

    fun cancelAccountDeletionNotifications(context: Context) {
        try {
            val manager = NotificationManagerCompat.from(context)
            accountDeletionNotificationIds.forEach(manager::cancel)
        } catch (_: Exception) {
        }
    }

    /** Intent extra carrying the in-app destination a tap should open. */
    const val EXTRA_DESTINATION = "mashy_destination"
    const val DEST_BUDDY = "buddy"
    const val DEST_BADGES = "badges"
    const val DEST_LIVE_WALK = "livewalk"

    /** Deep-link destination for a 1:1 or group chat. */
    // Both the id and the title are encoded: a chatId containing "/"
    // used to break MainActivity's split("/") / parts.size == 4 parse and
    // the tap was silently ignored. MainActivity Uri.decodes the id.
    fun chatDestination(chatId: String, isGroup: Boolean, title: String): String =
        "chat/${Uri.encode(chatId)}/$isGroup/${Uri.encode(title)}"

    /** A stable, distinct system-notification id per walk request, so
     * acceptances for different requests never overwrite each other.
     * The full request id is folded into the int (high bits XORed in),
     * not taken modulo 10,000 — the old `% 10_000` collided for every
     * request id 10,000 apart. */
    /** True when this app's process is in the foreground (user is
     * looking at the app, so an in-app prompt needs no duplicate
     * system notification). Fails open to false on any error. */
    fun isAppForeground(context: Context): Boolean = try {
        val manager = context.getSystemService(Context.ACTIVITY_SERVICE)
            as? ActivityManager
        manager?.runningAppProcesses?.any {
            it.processName == context.packageName &&
                it.importance ==
                    ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND
        } ?: false
    } catch (_: Exception) {
        false
    }

    fun requestNotifId(requestId: Long): Int {
        val folded = (requestId xor (requestId ushr 32)).toInt()
        return 2000 + (folded and 0x0FFF_FFFF)
    }

    /**
     * A context whose resources resolve in the profile [language]
     * ("en"/"ar"), not the device locale. Background workers have no
     * activity, so the profile locale — applied only to the Activity —
     * never reaches them; wrapping the application context this way
     * makes worker notification titles/bodies match the app language.
     */
    fun localizedContext(context: Context, language: String): Context {
        val config = Configuration(context.resources.configuration)
        config.setLocale(Locale(language))
        return context.createConfigurationContext(config)
    }

    /**
     * Profile-language cache, shared with walkNotification: the
     * language comes from the same SharedPreferences cache MainActivity
     * writes for attachBaseContext (last-known profile language), not a
     * suspend Room read — createChannels/show are not suspend.
     */
    private fun cachedProfileLanguage(context: Context): String {
        return try {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getString("profile_language", "en") ?: "en"
        } catch (_: Exception) {
            "en"
        }
    }

    /** SharedPreferences file shared with MainActivity's language cache. */
    private const val PREFS_NAME = "mashy_prefs"

    /**
     * Step-counting notification toggle (Option A: SharedPreferences, no
     * DB migration — see [isStepNotificationShown]). Default true: fresh
     * and existing installs show the notification exactly as today.
     * A synchronous read, so [createChannels] (non-suspend) can honour
     * it on every call, including service restarts and reboots.
     */
    private const val KEY_SHOW_STEP_NOTIFICATION = "show_step_notification"

    /**
     * True when the persistent step-counting notification should be
     * shown (default true). Fails open to true: a read error must never
     * silently hide the notification.
     */
    fun isStepNotificationShown(context: Context): Boolean {
        return try {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getBoolean(KEY_SHOW_STEP_NOTIFICATION, true)
        } catch (_: Exception) {
            true
        }
    }

    /**
     * Persist the step-counting notification toggle and apply it to the
     * channel right away: [createChannels] deletes + recreates
     * CHANNEL_WALK with IMPORTANCE_NONE (hidden) or IMPORTANCE_LOW
     * (shown) when its importance differs from the toggle. The caller
     * must also re-post the foreground notification for the change to
     * take effect on the already-posted notification — Profile does
     * that via TrackingService.refreshNotification(). CHANNEL_ALERTS is
     * never deleted or changed here. apply() updates the in-memory
     * SharedPreferences cache synchronously, so the createChannels call
     * below already reads the new value.
     */
    fun setStepNotificationShown(context: Context, shown: Boolean) {
        try {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit().putBoolean(KEY_SHOW_STEP_NOTIFICATION, shown).apply()
        } catch (_: Exception) {
        }
        // liveWalk = null: flipping the toggle must not change a
        // live walk's always-visible notification; the refresh
        // re-post that follows applies the toggle to the idle
        // notification (and walk end re-applies it via
        // walkNotification(walking = false)).
        createChannels(context, liveWalk = null)
    }

    /**
     * [liveWalk]: true forces the walk channel visible
     * (IMPORTANCE_LOW), false applies the step-notification toggle,
     * null keeps the existing channel's importance (alert posts,
     * toggle flips, service creation — callers that do not know the
     * walk state must not flip it either way).
     */
    fun createChannels(context: Context, liveWalk: Boolean? = null) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        // Channel names/descriptions resolve in the profile language,
        // not the device locale: they used to be hardcoded English even
        // in the Arabic app. (Android only applies the name/description
        // when the channel is first created; an already-created channel
        // keeps its original name until the app is reinstalled or its
        // data is cleared.)
        val ctx = localizedContext(context, cachedProfileLanguage(context))
        val manager = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        // Step-counting toggle: the walk channel's importance follows
        // the toggle — IMPORTANCE_LOW when shown, IMPORTANCE_NONE when
        // hidden (posted but not displayed; the foreground requirement
        // is still satisfied). Importance can only change by deleting
        // and recreating the channel, so delete + recreate ONLY when
        // the existing channel's importance differs from the toggle —
        // recreating on every call would churn the channel and drop
        // any user customisation on it for no reason. CHANNEL_ALERTS
        // is never deleted: the toggle must not touch reminders, walk
        // requests, SOS or sync.
        val existingWalk = manager.getNotificationChannel(CHANNEL_WALK)
        val walkImportance = when {
            liveWalk == true -> NotificationManager.IMPORTANCE_LOW
            liveWalk == false && !isStepNotificationShown(ctx) ->
                NotificationManager.IMPORTANCE_NONE
            liveWalk == false -> NotificationManager.IMPORTANCE_LOW
            else -> existingWalk?.importance
                ?: if (isStepNotificationShown(ctx)) {
                    NotificationManager.IMPORTANCE_LOW
                } else {
                    NotificationManager.IMPORTANCE_NONE
                }
        }
        if (existingWalk == null || existingWalk.importance != walkImportance) {
            if (existingWalk != null) manager.deleteNotificationChannel(CHANNEL_WALK)
            manager.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_WALK, ctx.getString(R.string.notif_channel_walk_name), walkImportance
                ).apply { description = ctx.getString(R.string.notif_channel_walk_desc) }
            )
        }
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ALERTS, ctx.getString(R.string.notif_channel_alerts_name), NotificationManager.IMPORTANCE_DEFAULT
            ).apply { description = ctx.getString(R.string.notif_channel_alerts_desc) }
        )
    }

    /**
     * Stable PendingIntent request code for a destination. A bare
     * `destination.hashCode()` could collide across destination types,
     * and FLAG_UPDATE_CURRENT would then overwrite one tap's extra with
     * another's. The scheme below puts a per-type base in the high bits
     * ("buddy", "livewalk", "chat/…", anything else) and a mixed hash of
     * the full destination string in the low 28 bits, so destinations of
     * different types can never share a code, and two destinations of
     * the same type differ unless their mixed hashes collide.
     * String.hashCode is specified stable across runs, so the code is
     * stable too. Null (no destination) is 0.
     */
    fun destinationRequestCode(destination: String?): Int {
        if (destination == null) return 0
        val base = when {
            destination == DEST_BUDDY -> 0x1000_0000
            destination == DEST_LIVE_WALK -> 0x2000_0000
            destination.startsWith("chat/") -> 0x3000_0000
            else -> 0x4000_0000
        }
        val h = destination.hashCode()
        return base or ((h xor (h ushr 16)) and 0x0FFF_FFFF)
    }

    /**
     * Intent that opens the app's launcher activity. Resolved through the
     * package manager instead of referencing the Activity class directly,
     * so the services layer never depends on the UI layer. The optional
     * [destination] (see [EXTRA_DESTINATION]) is carried as an extra for
     * MainActivity to navigate to; the request code is derived from it
     * (see [destinationRequestCode]) so taps for different destinations
     * never overwrite each other.
     * SINGLE_TOP (not CLEAR_TASK): the existing task is brought forward
     * and the destination is delivered via onNewIntent, so a live-walk
     * screen is never destroyed by tapping a notification.
     */
    private fun openAppIntent(context: Context, destination: String? = null): PendingIntent? {
        val intent = context.packageManager
            .getLaunchIntentForPackage(context.packageName)?.apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
                if (destination != null) putExtra(EXTRA_DESTINATION, destination)
            } ?: return null
        return PendingIntent.getActivity(
            context, destinationRequestCode(destination), intent,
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
        createChannels(context, liveWalk = walking)
        // Profile locale, not the device locale: the service context
        // resolves in the device language, so wrap it like
        // showStillWalkingAlert does. This function is not suspend, so the
        // language comes from the same SharedPreferences cache MainActivity
        // writes for attachBaseContext (last-known profile language),
        // not a suspend Room read.
        val language = cachedProfileLanguage(context)
        val ctx = localizedContext(context, language)
        val title = if (walking) {
            if (paused) ctx.getString(R.string.notif_walk_paused)
            else ctx.getString(R.string.notif_walk_title)
        } else {
            ctx.getString(R.string.notif_idle_title)
        }
        val body = if (walking) {
            // R15 H-7: plurals — the raw step count is the quantity
            // and also the %1$d display arg; km stays the %2$.1f arg.
            ctx.resources.getQuantityString(
                R.plurals.notif_walk_body, steps, steps, km
            )
        } else {
            // R15 H-7: plurals — same pattern, steps only.
            ctx.resources.getQuantityString(
                R.plurals.notif_idle_body, steps, steps
            )
        }
        val builder = NotificationCompat.Builder(ctx, CHANNEL_WALK)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(body)
            .setContentIntent(openAppIntent(context))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setWhen(System.currentTimeMillis())
            .setShowWhen(true)
        if (walking) {
            if (paused) {
                builder.addAction(
                    0, ctx.getString(R.string.notif_resume),
                    serviceActionIntent(context, TrackingService.ACTION_RESUME, 11)
                )
            } else {
                builder.addAction(
                    0, ctx.getString(R.string.notif_pause),
                    serviceActionIntent(context, TrackingService.ACTION_PAUSE, 12)
                )
            }
            builder.addAction(
                0, ctx.getString(R.string.notif_stop),
                serviceActionIntent(context, TrackingService.ACTION_STOP, 13)
            )
        } else {
            // Idle permanent counting: one tap opts out entirely
            // (records the decision and stops the service), so the
            // persistent notification is never a dead end.
            builder.addAction(
                0, ctx.getString(R.string.notif_turn_off_counting),
                serviceActionIntent(
                    context,
                    TrackingService.ACTION_STOP_BACKGROUND_COUNTING,
                    14
                )
            )
        }
        return builder.build()
    }

    /**
     * True when the user's mute switches cover this notification [type].
     * "walk_request" follows muteRequestNotifications; "reminder" has no
     * dedicated switch, so it follows the same walk-alerts switch. There
     * is no "friend"/"chat" notification type — no caller ever sends one,
     * and the Profile screen has no switch for it — so unknown types are
     * never muted here. Safety types ("sos", "permission",
     * "still_walking", "health_sync") are never muted. On any read error
     * the notification is NOT muted — failing open, so a DB hiccup never
     * silently swallows an alert.
     */
    suspend fun isMutedForType(type: String): Boolean {
        return try {
            val profile = AppContainer.repository.getProfile()
            val category = NotificationPrefs.categoryForType(type)
            if (category != null && !NotificationPrefs.isEnabled(AppContainer.appContext, category)) return true
            when (type) {
                "walk_request", "reminder", "partner_ended", "proximity" -> profile.muteRequestNotifications
                "friend" -> profile.muteFriendNotifications
                else -> false
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            false
        }
    }

    /** Post a one-shot alert notification (no DB row — see [showAndStore]).
     * Returns false when the system post was refused (e.g. notifications
     * permission missing). This raw path does NOT apply mute switches: it
     * is used for safety alerts (still-walking, SOS) and the foreground
     * service, which must always show. */
    fun show(
        context: Context,
        id: Int,
        title: String,
        body: String,
        destination: String? = null
    ): Boolean {
        // Build and channel creation are inside the try: Builder.build()
        // and createChannels() can throw non-security failures too, and
        // showAndStore's "never throws" contract must hold for those as
        // well — a failed post returns false, it never propagates.
        // The context is wrapped in the profile locale (same cache as
        // walkNotification/createChannels): raw show() used to build
        // with the caller's context, so any future non-Activity caller
        // got device-locale strings. Titles/bodies arrive already
        // localised; the wrap covers channel creation and the builder.
        return try {
            val ctx = localizedContext(context, cachedProfileLanguage(context))
            createChannels(ctx)
            val notification = NotificationCompat.Builder(ctx, CHANNEL_ALERTS)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(title)
                .setContentText(body)
                .setStyle(NotificationCompat.BigTextStyle().bigText(body))
                .setContentIntent(openAppIntent(ctx, destination))
                .setAutoCancel(true)
                .build()
            NotificationManagerCompat.from(ctx).notify(id, notification)
            true
        } catch (e: CancellationException) {
            throw e
        } catch (_: SecurityException) {
            false
        } catch (_: Exception) {
            false
        }
    }

    /** Post a system notification only (no DB row), honouring the mute
     * switches for [type]. Returns false when muted or when the system
     * post was refused. Use this when the DB row was already stored by the
     * caller (e.g. walk-request events in MashyFeatures). */
    suspend fun showSystemOnly(
        context: Context,
        id: Int,
        type: String,
        title: String,
        body: String,
        destination: String? = null
    ): Boolean {
        if (isMutedForType(type)) return false
        return show(context, id, title, body, destination)
    }

    /**
     * Post a system notification and store the same message in the in-app
     * notifications table, so it shows up in the app even if the system
     * notification was dismissed. Returns false when the system post was
     * refused or muted (e.g. notifications permission missing) — the in-app
     * row is still stored so the message is never lost silently; that
     * stored row is the visible fallback callers should rely on.
     */
    suspend fun showAndStore(
        context: Context,
        id: Int,
        type: String,
        title: String,
        body: String,
        destination: String? = null
    ): Boolean {
        try {
            AppContainer.features.notify(type, title, body)
        } catch (e: CancellationException) {
            // Cancellation must propagate, like in notifyEvent.
            throw e
        } catch (_: Exception) {
            // The DB row failed, but the system post below is still
            // attempted: a DB throw must never silently swallow the
            // notification itself (the still-walking alert used to
            // vanish this way — TrackingService swallows the exception).
        }
        if (isMutedForType(type)) return false
        return show(context, id, title, body, destination)
    }

    /**
     * Still-walking alert, stored in the in-app table AND posted as a
     * system notification (previously system-only, so it vanished when
     * dismissed). Returns false when the system post was refused — the
     * stored row is the fallback. TrackingService.postStillWalkingAlert
     * should call this instead of [show]; it is a safety alert, so it is
     * never muted.
     */
    suspend fun showStillWalkingAlert(context: Context): Boolean {
        // Profile locale, not the device locale: the service context
        // resolves in the device language, so wrap it like the workers do.
        val language = try {
            AppContainer.repository.getProfile().language
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            "en"
        }
        val ctx = localizedContext(context, language)
        return showAndStore(
            ctx,
            NOTIF_STILL_WALKING_ID,
            "still_walking",
            ctx.getString(R.string.notif_still_walking_title),
            ctx.getString(R.string.notif_still_walking_body),
            DEST_LIVE_WALK
        )
    }
}
