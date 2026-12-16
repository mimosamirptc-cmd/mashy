package com.mashy.walkers.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.mashy.walkers.AppContainer
import com.mashy.walkers.data.FirestoreRepository.CloudWalkRequest
import com.mashy.walkers.data.RequestStatus
import com.mashy.walkers.data.WalkChatReadStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * Unread walk-chat count for badges: accepted walk chats whose
 * newest message is from the partner and newer than this
 * phone's last-read marker. Blocked partners never badge.
 * Observes messages only for currently-accepted chats.
 */
@Composable
internal fun rememberWalkChatUnreadCount(
    myUid: String?,
    myRequests: List<CloudWalkRequest>,
    blockedIds: Set<String>
): Int {
    val context = LocalContext.current
    val firestore = AppContainer.firestoreRepository
    val accepted = myRequests.filter { req ->
        req.status == RequestStatus.ACCEPTED.name &&
            (if (req.creatorUid == myUid) req.accepterUid
            else req.creatorUid) !in blockedIds
    }
    val idsKey = accepted.map { it.id }.sorted().joinToString(",")
    var lastByChat by remember(idsKey) {
        mutableStateOf<Map<String, Pair<String, Long>>>(emptyMap())
    }
    LaunchedEffect(idsKey, myUid) {
        if (myUid.isNullOrBlank()) return@LaunchedEffect
        accepted.forEach { req ->
            launch {
                try {
                    firestore.observeMessages(req.id).collect { result ->
                        val last = result.getOrNull()?.lastOrNull()
                        if (last != null) {
                            lastByChat = lastByChat +
                                (req.id to (last.senderUid to last.time))
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // Badge keeps its last honest value.
                }
            }
        }
    }
    val lastRead by WalkChatReadStore.lastRead.collectAsState()
    if (myUid.isNullOrBlank()) return 0
    return accepted.count { req ->
        val last = lastByChat[req.id] ?: return@count false
        val readMs = lastRead["walk_chat_read_${myUid}_${req.id}"]
            ?: WalkChatReadStore.lastReadMs(context, myUid, req.id)
        WalkChatReadStore.isUnread(myUid, last.first, last.second, readMs)
    }
}
