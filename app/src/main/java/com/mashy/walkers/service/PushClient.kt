package com.mashy.walkers.service

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.util.Log
import androidx.core.content.ContextCompat
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.messaging.FirebaseMessaging
import com.mashy.walkers.AppContainer
import com.mashy.walkers.BuildConfig
import com.mashy.walkers.data.AccountSwitchPolicy
import com.mashy.walkers.data.GeoHash
import com.mashy.walkers.data.PushPolicy
import com.mashy.walkers.data.awaitTask
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * BP: Android side of the Cloudflare push Worker.
 *
 * [PushNotifier] tells the Worker "this Firestore write just
 * happened" (ids only — the Worker re-reads the truth from
 * Firestore and derives names/recipients itself). Fire-and-forget
 * with one retry, on its own scope: it never blocks the UI, never
 * surfaces an error to the user (the write itself already
 * succeeded; a missed push degrades to the pre-BP open-app
 * behaviour), and does nothing at all while
 * [BuildConfig.PUSH_WORKER_URL] is empty.
 *
 * Account-switch gate: a notify is sent only when the local
 * profile is linked to the signed-in account
 * ([AccountSwitchPolicy.canUseCloud]) and that account is the one
 * that performed the write — the same rule every other cloud
 * write follows.
 *
 * [PushTopics] owns the opt-in nearby-alerts subscription: one
 * FCM topic `wn_<gh5>` for the phone's current coarse cell,
 * updated in the foreground from a fresh fix, previous cell
 * unsubscribed. The cell lives in local SharedPreferences only —
 * never Firestore, never the profile. Default OFF.
 */
object PushNotifier {

    private const val TAG = "PushNotifier"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** After a successful Walk Now create (NOW only — PLANNED has no push). */
    fun requestCreated(requestId: String, creatorUid: String) =
        notify("request_created", requestId, null, creatorUid)

    /** After a successful accept. */
    fun requestAccepted(requestId: String, accepterUid: String) =
        notify("request_accepted", requestId, null, accepterUid)

    /** After a successful chat message write. */
    fun messageSent(requestId: String, messageId: String, senderUid: String) =
        notify("message_sent", requestId, messageId, senderUid)

    /**
     * After a successful direct (1:1) message write. requestId
     * field carries the direct chat id (sorted uid pair); the
     * Worker re-verifies participants/sender/block/token from
     * Firestore and never sends message text.
     */
    fun friendAdded(friendUid: String, uid: String) =
        notify("friend_added", friendUid, null, uid)
    fun requestEnded(requestId: String, uid: String) =
        notify("request_ended", requestId, null, uid)
    fun directMessageSent(
        directChatId: String,
        messageId: String,
        senderUid: String
    ) = notify("direct_message_sent", directChatId, messageId, senderUid)

    private fun notify(
        eventType: String,
        requestId: String,
        messageId: String?,
        expectedUid: String
    ) {
        if (!PushPolicy.isPushConfigured()) return
        if (requestId.isBlank() || expectedUid.isBlank()) return
        scope.launch {
            try {
                val user = FirebaseAuth.getInstance().currentUser ?: return@launch
                if (user.uid != expectedUid) return@launch
                val profile = AppContainer.repository.getProfile()
                if (!AccountSwitchPolicy.canUseCloud(profile.firebaseUid, user.uid)) {
                    return@launch
                }
                // getIdToken(false): cached token, no forced refresh.
                val idToken = user.getIdToken(false).awaitTask().token
                    ?.takeIf { it.isNotBlank() } ?: return@launch
                val body = JSONObject()
                    .put("eventType", eventType)
                    .put("requestId", requestId)
                if (messageId != null) body.put("messageId", messageId)
                // One retry on a transient failure; a 4xx (401/403/
                // 429) is a definitive answer and is not retried.
                if (!post(idToken, body.toString())) {
                    delay(2_000)
                    post(idToken, body.toString())
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "notify $eventType failed (push skipped)", e)
            }
        }
    }

    /** True when the Worker answered definitively (2xx or 4xx). */
    private fun post(idToken: String, jsonBody: String): Boolean {
        var connection: HttpURLConnection? = null
        return try {
            val base = BuildConfig.PUSH_WORKER_URL.trimEnd('/')
            connection = URL("$base/notify").openConnection() as HttpURLConnection
            connection.requestMethod = "POST"
            connection.connectTimeout = 10_000
            connection.readTimeout = 10_000
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/json")
            connection.setRequestProperty("Authorization", "Bearer $idToken")
            connection.outputStream.use { it.write(jsonBody.toByteArray(Charsets.UTF_8)) }
            val code = connection.responseCode
            if (code !in 200..299) {
                Log.w(TAG, "notify answered HTTP $code")
            }
            code in 200..499
        } catch (e: Exception) {
            Log.w(TAG, "notify POST failed", e)
            false
        } finally {
            connection?.disconnect()
        }
    }
}

object PushTokenSync {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /**
     * Reconcile the current FCM token on every foreground resume.
     * onNewToken can fire before sign-in/profile linking; without
     * this, profiles/{uid}/private/token may never be written and
     * the Worker correctly skips every push as no_recipient_token.
     */
    fun refresh(context: Context) {
        val appContext = context.applicationContext
        scope.launch {
            try {
                val token = FirebaseMessaging.getInstance().token.awaitTask()
                    ?.takeIf { it.isNotBlank() } ?: return@launch
                appContext.getSharedPreferences("mashy_prefs", Context.MODE_PRIVATE)
                    .edit().putString("fcm_token", token).apply()
                val uid = FirebaseAuth.getInstance().currentUser?.uid
                    ?: return@launch
                val profile = AppContainer.repository.getProfile()
                if (!AccountSwitchPolicy.canUseCloud(profile.firebaseUid, uid)) {
                    return@launch
                }
                AppContainer.firestoreRepository.updateMyFcmToken(uid, token)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("PushTokenSync", "FCM token refresh failed", e)
            }
        }
    }
}

object PushTopics {

    private const val TAG = "PushTopics"
    private const val PREFS = "mashy_prefs"
    private const val KEY_OPT_IN = "push_nearby_opt_in"
    /** Last subscribed geohash5 (local only — never uploaded). */
    private const val KEY_CELL5 = "push_topic_cell5"
    /** Last known geohash6 for the receive-side distance filter (local only). */
    private const val KEY_CELL6 = "push_last_cell6"

    fun isOptedIn(context: Context): Boolean = try {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_OPT_IN, false)
    } catch (_: Exception) {
        false
    }

    /** My last known cell for the Walk Now receive filter, or null. */
    fun lastCell6(context: Context): String? = try {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_CELL6, null)?.takeIf { it.isNotBlank() }
    } catch (_: Exception) {
        null
    }

    /**
     * Flip the opt-in. ON subscribes from the freshest last-known
     * fix available right now (if none, the next foreground fix
     * subscribes — [refreshFromLastKnownFix] / [onFreshCell]);
     * OFF unsubscribes the current cell at once. With no Worker
     * configured the preference still saves, but nothing subscribes
     * (there is no sender yet — subscribing would share the coarse
     * cell with FCM for nothing).
     */
    fun setOptedIn(context: Context, optedIn: Boolean) {
        try {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putBoolean(KEY_OPT_IN, optedIn).apply()
        } catch (e: Exception) {
            Log.w(TAG, "could not save push opt-in", e)
            return
        }
        if (!optedIn) {
            unsubscribeCurrent(context)
        } else {
            refreshFromLastKnownFix(context)
        }
    }

    /**
     * Foreground refresh (MainActivity.onResume): if opted in and
     * a fresh last-known fix exists, move the subscription to its
     * cell. Never starts location updates and never prompts.
     */
    fun refreshFromLastKnownFix(context: Context) {
        if (!PushPolicy.isPushConfigured()) {
            // No sender configured: nothing may stay subscribed
            // (covers a URL removed after a previous opt-in).
            unsubscribeCurrent(context)
            return
        }
        if (!isOptedIn(context)) {
            // Retry a pending unsubscribe (opt-out whose FCM call
            // failed or never completed): the stored cell5 is the
            // retry record, cleared only on success.
            unsubscribeCurrent(context)
            return
        }
        // Consent belongs to the signed-in account: never move or
        // create a subscription while signed out.
        if (!isSignedIn()) return
        val fix = freshLastKnownFix(context) ?: return
        onFreshCell(context, GeoHash.encode(fix.latitude, fix.longitude, 6))
    }

    private fun isSignedIn(): Boolean = try {
        FirebaseAuth.getInstance().currentUser != null
    } catch (_: Exception) {
        false
    }

    /**
     * Sign-out / account switch: the opt-in consent was the
     * previous account's, so it does not carry over. Opt-in goes
     * OFF, the stored cell is forgotten and the topic is
     * unsubscribed (retried on later foregrounds until FCM
     * confirms). Called from AuthRepository's auth-state listener.
     */
    fun clearForAccountChange(context: Context) {
        try {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putBoolean(KEY_OPT_IN, false).remove(KEY_CELL6).apply()
        } catch (e: Exception) {
            Log.w(TAG, "could not clear push opt-in on account change", e)
        }
        unsubscribeCurrent(context)
    }

    /**
     * A fresh fix was acquired in the foreground (Buddy viewer
     * cell, Walk Now send): remember the cell locally and move the
     * topic subscription if the geohash5 changed.
     */
    fun onFreshCell(context: Context, geohash6: String) {
        if (!PushPolicy.isPushConfigured() || !isOptedIn(context) || !isSignedIn()) return
        if (geohash6.length != 6 || !GeoHash.isValid(geohash6)) return
        val prefs = try {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        } catch (_: Exception) {
            return
        }
        val newCell5 = geohash6.take(5)
        val oldCell5 = prefs.getString(KEY_CELL5, null)
        prefs.edit()
            .putString(KEY_CELL6, geohash6)
            .putString(KEY_CELL5, newCell5)
            .apply()
        try {
            val messaging = FirebaseMessaging.getInstance()
            if (!oldCell5.isNullOrBlank() && oldCell5 != newCell5) {
                messaging.unsubscribeFromTopic(PushPolicy.topicForCell(oldCell5))
            }
            // Subscribe unconditionally, even when the cell is
            // unchanged: the stored cell5 is written before the
            // FCM call, so a failed/killed subscribe would
            // otherwise never be retried while the user stays in
            // this cell. FCM subscribe is idempotent.
            messaging.subscribeToTopic(PushPolicy.topicForCell(newCell5))
        } catch (e: Exception) {
            Log.w(TAG, "topic subscription update failed", e)
        }
    }

    private fun unsubscribeCurrent(context: Context) {
        val prefs = try {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        } catch (_: Exception) {
            return
        }
        val cell5 = prefs.getString(KEY_CELL5, null)
        // Forget the receive-filter cell at once (any in-flight
        // Walk Now push then drops), but keep cell5 until FCM
        // confirms the unsubscribe — it is the retry record for
        // refreshFromLastKnownFix, so a failed unsubscribe cannot
        // silently leave a stale subscription sharing the cell.
        prefs.edit().remove(KEY_CELL6).apply()
        if (cell5.isNullOrBlank()) return
        try {
            FirebaseMessaging.getInstance()
                .unsubscribeFromTopic(PushPolicy.topicForCell(cell5))
                .addOnSuccessListener {
                    // Only clear if still opted out: a quick
                    // re-opt-in rewrites cell5 and re-subscribes.
                    if (!isOptedIn(context)) {
                        try {
                            val current = context
                                .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                            if (current.getString(KEY_CELL5, null) == cell5) {
                                current.edit().remove(KEY_CELL5).apply()
                            }
                        } catch (_: Exception) {
                        }
                    }
                }
        } catch (e: Exception) {
            Log.w(TAG, "topic unsubscribe failed", e)
        }
    }

    /** Fresh (<= GpsTracker.MAX_FIX_AGE_MS) GPS or network last-known fix. */
    private fun freshLastKnownFix(context: Context): Location? {
        if (ContextCompat.checkSelfPermission(
                context, Manifest.permission.ACCESS_FINE_LOCATION
            ) != PackageManager.PERMISSION_GRANTED &&
            ContextCompat.checkSelfPermission(
                context, Manifest.permission.ACCESS_COARSE_LOCATION
            ) != PackageManager.PERMISSION_GRANTED
        ) return null
        return try {
            val manager =
                context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
            listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)
                .mapNotNull { provider ->
                    try {
                        manager.getLastKnownLocation(provider)
                    } catch (_: Exception) {
                        null
                    }
                }
                .filter { fix ->
                    fix.time > 0L &&
                        System.currentTimeMillis() - fix.time in 0..GpsTracker.MAX_FIX_AGE_MS
                }
                .maxByOrNull { it.time }
        } catch (_: Exception) {
            null
        }
    }
}
