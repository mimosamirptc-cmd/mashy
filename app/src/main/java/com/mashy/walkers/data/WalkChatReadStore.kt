package com.mashy.walkers.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Last-read markers for walk-request chats. Direct chats carry
 * server read metadata; walk chats do not, so unread state is
 * derived on-device: a walk chat is unread when its newest
 * message is from the partner and newer than the last time this
 * phone opened that chat. Markers persist per account+chat and
 * are exposed as a flow so inbox dots and badges update live.
 */
object WalkChatReadStore {

    private val _lastRead = MutableStateFlow<Map<String, Long>>(emptyMap())
    val lastRead: StateFlow<Map<String, Long>> = _lastRead

    private fun key(uid: String, chatId: String) =
        "walk_chat_read_${uid}_$chatId"

    fun lastReadMs(context: Context, uid: String, chatId: String): Long {
        val k = key(uid, chatId)
        _lastRead.value[k]?.let { return it }
        val stored = context.getSharedPreferences(
            "mashy_prefs", Context.MODE_PRIVATE
        ).getLong(k, 0L)
        if (stored > 0L) _lastRead.value = _lastRead.value + (k to stored)
        return stored
    }

    fun markRead(
        context: Context, uid: String, chatId: String, atMs: Long
    ) {
        if (uid.isBlank() || chatId.isBlank() || atMs <= 0L) return
        val k = key(uid, chatId)
        if ((_lastRead.value[k] ?: 0L) >= atMs) return
        _lastRead.value = _lastRead.value + (k to atMs)
        context.getSharedPreferences(
            "mashy_prefs", Context.MODE_PRIVATE
        ).edit().putLong(k, atMs).apply()
    }

    /** Pure unread decision (JVM-tested). */
    fun isUnread(
        myUid: String,
        lastSenderUid: String?,
        lastMessageAtMs: Long?,
        lastReadMs: Long
    ): Boolean =
        !lastSenderUid.isNullOrBlank() &&
            lastSenderUid != myUid &&
            lastMessageAtMs != null &&
            lastMessageAtMs > lastReadMs
}
