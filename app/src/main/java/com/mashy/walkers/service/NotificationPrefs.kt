package com.mashy.walkers.service

import android.content.Context

/** User-controlled important-notification categories. Default ON; safety alerts are separate. */
object NotificationPrefs {
    enum class Category(val key: String, val serverField: String) {
        CHAT("notif_chat", "notifChat"), FRIENDS("notif_friends", "notifFriends"),
        ACHIEVEMENTS("notif_achievements", "notifAchievements"),
        WALKS("notif_walks", "notifWalks")
    }

    /**
     * Snapshot for the owner-only Firestore private/token doc. The push
     * Worker reads the recipient's copy before sending, because a
     * system-displayed FCM notification payload bypasses the local
     * receiver (and therefore the local mute check) when the app is
     * killed. Only booleans ride along — no content, no identifiers
     * beyond the doc's own uid path.
     */
    fun serverFields(context: Context): Map<String, Boolean> =
        Category.entries.associate { it.serverField to isEnabled(context, it) }
    fun isEnabled(context: Context, category: Category): Boolean = try {
        context.getSharedPreferences("mashy_prefs", Context.MODE_PRIVATE)
            .getBoolean(category.key, true)
    } catch (_: Exception) { true }
    fun setEnabled(context: Context, category: Category, enabled: Boolean) {
        try {
            context.getSharedPreferences("mashy_prefs", Context.MODE_PRIVATE)
                .edit().putBoolean(category.key, enabled).apply()
        } catch (_: Exception) { }
    }
    fun categoryForType(type: String): Category? = when (type) {
        "chat" -> Category.CHAT
        "friend" -> Category.FRIENDS
        "achievement" -> Category.ACHIEVEMENTS
        "walk_request", "partner_ended", "proximity" -> Category.WALKS
        else -> null
    }
}
