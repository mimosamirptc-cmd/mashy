package com.mashy.walkers.service

import android.content.Context
import android.util.Log
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import com.mashy.walkers.AppContainer
import com.mashy.walkers.R
import com.mashy.walkers.data.AccountSwitchPolicy
import com.mashy.walkers.data.PushPolicy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Receives Firebase Cloud Messaging pushes for walk requests and chat
 * messages. The manifest entry for this service already exists (owned
 * by another agent) — this file only implements the behaviour.
 *
 * What it does:
 * - [onNewToken]: stores the token in SharedPreferences ("mashy_prefs",
 *   key "fcm_token") and, when a user is signed in, writes it to the
 *   owner-only `profiles/{uid}/private/token` subcollection (see
 *   [com.mashy.walkers.data.FirestoreRepository.updateMyFcmToken]) for
 *   future phase-2 push sending. No other user can read that
 *   subcollection (firestore.rules:35-36), and nothing in phase 1
 *   reads the token for push sending.
 * - [onMessageReceived]: handles DATA messages only (BP Worker
 *   payloads). "walk_now" shows a Walk Now notification opening
 *   Buddy — but only when nearby alerts are opted in, a user is
 *   signed in, and the approximate distance from my last known
 *   cell to the request cell is within the request's rangeKm
 *   (the Worker's topic fan-out is over-inclusive; out-of-range
 *   pushes drop silently). "accepted" opens Buddy's accepted
 *   panel. "message" carries the sender's first name only — never
 *   the message text — and opens that request's chat, where the
 *   text loads from Firestore. All go through
 *   [Notifications.showAndStore], so the alert is also stored in
 *   the in-app notifications table and the mute switches apply.
 *
 * Honest limits:
 * - Nothing is ever fabricated: the title/body come from the
 *   message's own data fields, with the generic "walking buddy"
 *   label when no first name rode the payload. An unknown data
 *   type is ignored, and a legacy payload without the BP fields
 *   (geohash6/rangeKm) fails the distance filter and drops.
 * - Notification-only (non-data) FCM messages are NOT handled here:
 *   the system displays those itself when the app is in the
 *   background, and the server must send data messages for Mashy to
 *   route them. Sending is the BP Cloudflare Worker
 *   (push-worker/); this service only receives.
 * - Strings resolve in the PROFILE language (the "profile_language"
 *   SharedPreferences cache MainActivity writes), not the device
 *   locale — a background service has no activity locale.
 * - All work runs on [serviceScope]; a failure posting a notification
 *   is logged and swallowed (showAndStore already returns false
 *   instead of throwing), except [CancellationException], rethrown.
 */
class MashyMessagingService : FirebaseMessagingService() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onDestroy() {
        serviceScope.cancel()
        super.onDestroy()
    }

    override fun onNewToken(token: String) {
        try {
            getSharedPreferences("mashy_prefs", Context.MODE_PRIVATE)
                .edit().putString("fcm_token", token).apply()
        } catch (e: Exception) {
            Log.w(TAG, "Could not store FCM token", e)
            return
        }
        val uid = try {
            FirebaseAuth.getInstance().currentUser?.uid
        } catch (_: Exception) {
            null
        } ?: return
        serviceScope.launch {
            try {
                // B1.1 / B1-1: only publish the token under an
                // account the local profile is linked to. While an
                // account switch awaits the user's choice, Firebase
                // may be signed in as the new account over the
                // previous account's data — nothing is written
                // under that UID. The token stays in prefs and is
                // re-pushed on the next rotation / linked session.
                val profile = AppContainer.repository.getProfile()
                if (!AccountSwitchPolicy.canUseCloud(profile.firebaseUid, uid)) {
                    return@launch
                }
                AppContainer.firestoreRepository.updateMyFcmToken(uid, token)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Could not push FCM token to Firestore", e)
            }
        }
    }

    override fun onMessageReceived(message: RemoteMessage) {
        val data = message.data
        if (data.isEmpty()) return // notification-only payload: system handles it
        serviceScope.launch {
            try {
                handleDataMessage(data)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Could not handle FCM data message", e)
            }
        }
    }

    private suspend fun handleDataMessage(data: Map<String, String>) {
        // Profile language, not device locale (see class KDoc).
        val language = try {
            getSharedPreferences("mashy_prefs", Context.MODE_PRIVATE)
                .getString("profile_language", "en") ?: "en"
        } catch (_: Exception) {
            "en"
        }
        val ctx = Notifications.localizedContext(this, language)
        when (data["type"]) {
            "walk_now", "request" -> {
                // BP receive filter: opt-in + signed in + my last
                // cell within the request's range. Anything else
                // drops silently — an over-inclusive topic push
                // must never become a wrong notification.
                if (!PushTopics.isOptedIn(this)) return
                val myUid = try {
                    FirebaseAuth.getInstance().currentUser?.uid
                } catch (_: Exception) {
                    null
                } ?: return
                val inRange = PushPolicy.shouldShowWalkNow(
                    myGeohash6 = PushTopics.lastCell6(this),
                    requestGeohash6 = data["geohash6"],
                    rangeKm = data["rangeKm"]?.toIntOrNull(),
                    creatorUid = data["creatorUid"],
                    myUid = myUid,
                    expiresAtMs = data["expiresAt"]?.toLongOrNull()
                )
                if (!inRange) return
                // Topic fan-out cannot exclude people I blocked;
                // the phone can. Fail closed if the block list
                // cannot be read.
                val creatorUid = data["creatorUid"]
                if (!creatorUid.isNullOrBlank()) {
                    val blocked = try {
                        AppContainer.features.isBlocked(creatorUid)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        true
                    }
                    if (blocked) return
                }
                val senderName = data["firstName"]?.takeIf { it.isNotBlank() }
                    ?: data["senderName"] ?: data["creatorName"]
                    ?: ctx.getString(R.string.chat_walker_fallback)
                val area = data["district"] ?: data["area"] ?: data["city"].orEmpty()
                val title = ctx.getString(R.string.notif_fcm_walk_now_title)
                val body = if (area.isBlank()) {
                    ctx.getString(R.string.notif_fcm_walk_now_body_no_area, senderName)
                } else {
                    ctx.getString(R.string.notif_fcm_walk_now_body, senderName, area)
                }
                val requestId = data["requestId"]
                val id = requestId?.let { Notifications.requestNotifId(it.hashCode().toLong()) }
                    ?: Notifications.NOTIF_REQUEST_ID
                Notifications.showAndStore(ctx, id, "walk_request", title, body, Notifications.DEST_BUDDY)
            }
            "accepted" -> {
                if (!isForCurrentUser(data)) return
                val senderName = data["firstName"]?.takeIf { it.isNotBlank() }
                    ?: ctx.getString(R.string.chat_walker_fallback)
                val title = ctx.getString(R.string.notif_fcm_accepted_title)
                val body = ctx.getString(R.string.notif_fcm_accepted_body, senderName)
                val requestId = data["requestId"]
                val id = requestId?.let { Notifications.requestNotifId(it.hashCode().toLong()) }
                    ?: Notifications.NOTIF_REQUEST_ID
                Notifications.showAndStore(ctx, id, "walk_request", title, body, Notifications.DEST_BUDDY)
            }
            "message" -> {
                if (!isForCurrentUser(data)) return
                // BP: first name only, never the message text —
                // the chat screen loads the real text from
                // Firestore when opened.
                val requestId = data["requestId"] ?: return
                val senderName = data["firstName"]?.takeIf { it.isNotBlank() }
                    ?: ctx.getString(R.string.chat_walker_fallback)
                val title = ctx.getString(R.string.notif_fcm_message_title)
                val body = ctx.getString(R.string.notif_fcm_message_body, senderName)
                val destination = Notifications.chatDestination(requestId, false, senderName)
                Notifications.showAndStore(
                    ctx,
                    Notifications.requestNotifId(requestId.hashCode().toLong()),
                    "chat",
                    title,
                    body,
                    destination
                )
            }
            "direct_message" -> {
                if (!isForCurrentUser(data)) return
                val senderUid = data["senderUid"]
                    ?.takeIf { it.isNotBlank() } ?: return
                // Blocked sender: no notification. Fail closed if
                // the block list cannot be read.
                val blocked = try {
                    AppContainer.features.isBlocked(senderUid)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    true
                }
                if (blocked) return
                val senderName = data["firstName"]
                    ?.takeIf { it.isNotBlank() }
                    ?: ctx.getString(R.string.chat_walker_fallback)
                val title = ctx.getString(
                    R.string.notif_fcm_message_title
                )
                val body = ctx.getString(
                    R.string.notif_fcm_message_body, senderName
                )
                val destination = Notifications.chatDestination(
                    "direct:$senderUid", false, senderName
                )
                Notifications.showAndStore(
                    ctx,
                    Notifications.requestNotifId(
                        "direct:$senderUid".hashCode().toLong()
                    ),
                    "chat",
                    title,
                    body,
                    destination
                )
            }
            "friend_added", "partner_ended" -> {
                if (!isForCurrentUser(data)) return
                val senderUid = data["senderUid"]?.takeIf { it.isNotBlank() }
                if (senderUid != null) {
                    val blocked = try { AppContainer.features.isBlocked(senderUid) }
                    catch (e: CancellationException) { throw e } catch (_: Exception) { true }
                    if (blocked) return
                }
                val senderName = data["firstName"]?.takeIf { it.isNotBlank() }
                    ?: ctx.getString(R.string.chat_walker_fallback)
                val friend = data["type"] == "friend_added"
                Notifications.showAndStore(ctx,
                    Notifications.requestNotifId((data["requestId"] ?: senderUid ?: "event").hashCode().toLong()),
                    if (friend) "friend" else "partner_ended",
                    ctx.getString(if (friend) R.string.notif_friend_title else R.string.notif_partner_ended_title),
                    ctx.getString(if (friend) R.string.notif_friend_body else R.string.notif_partner_ended_body, senderName),
                    Notifications.DEST_BUDDY)
            }
            "chat" -> {
                // Legacy payload (pre-BP senders): text rode the
                // push. Kept readable; the BP Worker never sends
                // this type. No text = nothing honest to show.
                val requestId = data["requestId"] ?: return
                val text = data["text"] ?: data["body"] ?: return
                if (text.isBlank()) return
                val senderName = data["senderName"]
                    ?: ctx.getString(R.string.chat_walker_fallback)
                val destination = Notifications.chatDestination(requestId, false, senderName)
                Notifications.showAndStore(
                    ctx,
                    Notifications.requestNotifId(requestId.hashCode().toLong()),
                    "chat",
                    senderName,
                    text,
                    destination
                )
            }
            else -> {
                Log.w(TAG, "Ignoring FCM message with unknown type: ${data["type"]}")
            }
        }
    }

    /**
     * BP: accept/message payloads name their recipient. Show only
     * for the account signed in now — a stale FCM token can deliver
     * the previous account's alert after sign-out/account switch.
     */
    private fun isForCurrentUser(data: Map<String, String>): Boolean {
        val myUid = try {
            FirebaseAuth.getInstance().currentUser?.uid
        } catch (_: Exception) {
            null
        }
        return PushPolicy.isForCurrentUser(data["recipientUid"], myUid)
    }

    companion object {
        private const val TAG = "MashyMessagingService"
    }
}
