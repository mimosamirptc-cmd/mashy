package com.mashy.walkers.service

import android.content.Context
import android.util.Log
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import com.mashy.walkers.AppContainer
import com.mashy.walkers.R
import com.mashy.walkers.data.AccountSwitchPolicy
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
 * - [onMessageReceived]: handles DATA messages only. A "walk_now" (or
 *   "request") message shows a Walk Now notification opening Buddy; a
 *   "chat" message shows the sender's name + their message text and
 *   opens that request's chat. Both go through
 *   [Notifications.showAndStore], so the message is also stored in the
 *   in-app notifications table and the profile mute switches apply.
 *
 * Honest limits:
 * - Nothing is ever fabricated: the title/body come from the message's
 *   own data fields. A chat message with no text is SKIPPED (never
 *   shown with an invented body), and an unknown data type is ignored.
 * - Notification-only (non-data) FCM messages are NOT handled here:
 *   the system displays those itself when the app is in the
 *   background, and the server must send data messages for Mashy to
 *   route them. Sending pushes (who sends, Cloud Functions or another
 *   client) is phase 2 — this service only receives.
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
                val senderName = data["senderName"] ?: data["creatorName"]
                    ?: ctx.getString(R.string.chat_walker_fallback)
                val area = data["area"] ?: data["city"].orEmpty()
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
            "chat" -> {
                val requestId = data["requestId"] ?: return
                // No text in the payload = nothing honest to show: skip
                // rather than inventing a message body.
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

    companion object {
        private const val TAG = "MashyMessagingService"
    }
}
