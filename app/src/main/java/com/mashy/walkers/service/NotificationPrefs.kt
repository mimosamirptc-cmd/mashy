package com.mashy.walkers.service

import android.content.Context

/** User-controlled important-notification categories. Default ON; safety alerts are separate. */
object NotificationPrefs {
    enum class Category(val key: String) {
        CHAT("notif_chat"), FRIENDS("notif_friends"),
        ACHIEVEMENTS("notif_achievements"), WALKS("notif_walks")
    }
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
