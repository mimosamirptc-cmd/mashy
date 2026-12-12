package com.mashy.walkers.service

import android.Manifest
import android.app.Activity
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.Looper
import android.telephony.SmsManager
import androidx.core.content.ContextCompat
import com.mashy.walkers.AppContainer
import com.mashy.walkers.ui.formatNum
import com.mashy.walkers.ui.toArabicDigits
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

/**
 * Real SOS: sends an SMS alert to every trusted contact the user added
 * themselves. Contacts are never invented — when the list is empty the
 * result is [Result.NoContacts] and the UI must guide the user to add a
 * real contact first (never silently "send" to nobody).
 *
 * The message carries the user's name, the time, and — when a GPS fix is
 * fresh (under 5 minutes old) — a Google Maps link to the current
 * position, so contacts can actually find the user. A stale or missing
 * fix is reported honestly as "location unavailable", never as a position.
 * Sending needs the SEND_SMS runtime permission; without it the result is
 * [Result.PermissionMissing].
 *
 * Delivery is reported genuinely (M4): every SMS is sent with a sent
 * [PendingIntent], and the result says what actually happened —
 * [Result.Sent] (the radio confirmed sending), [Result.Failed] (the radio
 * refused), or [Result.Unknown] (no confirmation arrived in time). The UI
 * must never show a blanket "sent" when the phone never confirmed it.
 * Handset-delivery receipts are deliberately NOT tracked: no delivery
 * PendingIntent is attached, so nothing claims a message was delivered —
 * the sent-confirmation is the signal, and the old deliveredOutcomes map
 * (recorded but never read) was deleted rather than left as dead state.
 * A receiver-registration failure is surfaced as
 * [Result.RegistrationFailed] instead of being swallowed — without the
 * receiver every send would silently report Unknown.
 *
 * A drill ([drill]) only lists who would be alerted, on which channel,
 * with a preview of the exact message — and sends/opens nothing.
 *
 * S1 two channels: SMS auto-send (this object) or WhatsApp pre-filled
 * chat ([prepareWhatsApp] + the UI opening wa.me links; the user taps
 * Send there, so WhatsApp is never reported as sent). The channel is
 * unset until the user picks one; SEND_SMS is requested only when the
 * user picks SMS. Location is a fresh snapshot: GPS up to 5 s, then
 * network up to 3 s (labelled approximate), total wait <= 8 s.
 */
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
object SosHelper {

    sealed interface Result {
        /** SMS sending was confirmed by the radio for every contact. */
        data class Sent(val names: List<String>, val skipped: List<String> = emptyList()) : Result
        /** No trusted contacts exist yet — nothing was sent. */
        object NoContacts : Result
        /** SEND_SMS permission not granted — nothing was sent. */
        object PermissionMissing : Result
        /** Sending failed part-way; [sent] names the contacts reached,
         * [failed] names the contacts whose SMS definitively failed
         * (radio refused or send threw) — never silently dropped. */
        data class Failed(val sent: List<String>, val reason: String, val skipped: List<String> = emptyList(), val failed: List<String> = emptyList()) : Result
        /**
         * Sent to the radio but never confirmed (no sent-callback in time).
         * [confirmed] were confirmed sent; [unknown] were not confirmed.
         * [failed] names any contacts whose SMS definitively failed in
         * the same call — a mixed call reports both, not one or the other.
         */
        data class Unknown(val confirmed: List<String>, val unknown: List<String>, val skipped: List<String> = emptyList(), val failed: List<String> = emptyList()) : Result
        /** The SOS status receiver could not be registered — nothing was
         * sent, because without it every SMS would report Unknown and the
         * user would never know why. */
        object RegistrationFailed : Result
    }

    /** Drill outcome: who would be alerted, on which channel (null =
     * not chosen yet), and the exact message preview. Nothing sent. */
    data class DrillResult(
        val names: List<String>,
        val channel: SosChannel?,
        val messagePreview: String
    )

    /** One contact ready for the WhatsApp hand-off, in saved order. */
    data class WhatsAppTarget(val name: String, val url: String)

    /** WhatsApp plan: targets in order, contacts with no wa.me form
     * named in [skipped], and the exact message. Opening a target only
     * pre-fills the chat — never a sent claim. */
    data class WhatsAppPlan(
        val targets: List<WhatsAppTarget>,
        val skipped: List<String>,
        val message: String
    )

    private const val PREFS_NAME = "mashy_prefs"
    private const val KEY_SOS_CHANNEL = "sos_channel"

    /** The user's chosen SOS channel, or null when never chosen. */
    fun channel(context: Context): SosChannel? = try {
        SosChannel.fromStored(
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getString(KEY_SOS_CHANNEL, null)
        )
    } catch (_: Exception) {
        null
    }

    fun setChannel(context: Context, channel: SosChannel) {
        try {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit().putString(KEY_SOS_CHANNEL, channel.storedValue).commit()
        } catch (_: Exception) {
            // Best-effort persistence; the in-memory UI state still
            // reflects the choice for this session.
        }
    }

    /** True when WhatsApp (or WhatsApp Business) is installed. Needs
     * the <queries> entries in the manifest on Android 11+. */
    fun isWhatsAppInstalled(context: Context): Boolean =
        whatsAppPackage(context) != null

    /** Installed WhatsApp package to pin the wa.me intent to, so the
     * link cannot land in a browser/chooser while the UI says
     * "WhatsApp opened". */
    fun whatsAppPackage(context: Context): String? =
        listOf("com.whatsapp", "com.whatsapp.w4b").firstOrNull { pkg ->
            try {
                context.packageManager.getPackageInfo(pkg, 0)
                true
            } catch (_: Exception) {
                false
            }
        }

    internal const val ACTION_SMS_SENT = "com.mashy.walkers.SMS_SENT"
    internal const val EXTRA_CODE = "request_code"
    private const val SENT_WAIT_MS = 2_500L
    /** A fix older than this is stale and must not be sent as a position. */
    private const val MAX_FIX_AGE_MS = SosLocationPolicy.MAX_FIX_AGE_MS

    private val sentOutcomes = ConcurrentHashMap<Int, Int>()
    private val requestCodeSeq = AtomicInteger(10_000)
    private val receiverLock = Any()
    private var receiverRegistered = false

    /**
     * The registered receiver instance is a [SosStatusReceiver], and the
     * PendingIntents below are package-scoped implicit intents matched by
     * action — that combination is what actually delivers the callbacks
     * to this dynamic registration. (Explicit intents addressed to the
     * receiver class would NOT be delivered: explicit broadcasts only
     * reach manifest-declared receivers, and this class is not declared.)
     */
    private val statusReceiver = SosStatusReceiver()

    /** Called by [SosStatusReceiver] when a sent callback arrives. */
    internal fun recordOutcome(action: String?, code: Int, resultCode: Int) {
        if (code < 0) return
        if (action == ACTION_SMS_SENT) sentOutcomes[code] = resultCode
    }

    /**
     * Register the status receiver. Returns false (instead of swallowing
     * the failure) when registration throws — the caller surfaces that as
     * [Result.RegistrationFailed] and sends nothing.
     */
    private fun ensureReceiverRegistered(appContext: Context): Boolean {
        synchronized(receiverLock) {
            if (receiverRegistered) return true
            return try {
                val filter = IntentFilter().apply {
                    addAction(ACTION_SMS_SENT)
                }
                ContextCompat.registerReceiver(
                    appContext, statusReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED
                )
                receiverRegistered = true
                true
            } catch (_: Exception) {
                // N8: never swallow this — without the receiver every
                // send reports Unknown, never Sent, with no surfaced error.
                false
            }
        }
    }

    /**
     * The PendingIntent is a package-scoped IMPLICIT intent (action +
     * setPackage, no component class) so it matches the dynamically
     * registered [statusReceiver] by action. The old code addressed it
     * explicitly to [SosStatusReceiver::class.java] — but an explicit
     * broadcast is only ever delivered to a MANIFEST-declared receiver,
     * and SosStatusReceiver is not declared in AndroidManifest.xml, so
     * the sent callbacks never arrived and every SOS reported
     * "Unknown" instead of "Sent". The hard Android 12+ requirement
     * for a PendingIntent is the mutability flag — FLAG_IMMUTABLE is
     * set below; setPackage() does not make an implicit intent
     * "explicit enough for the platform", it only scopes the intent
     * to this package so it still matches this app's dynamic receiver
     * and no other app can intercept it. (If the app process dies
     * during the
     * 2.5 s wait the dynamic receiver dies with it and the outcome stays
     * Unknown — a manifest declaration would survive that. This fix
     * makes callbacks work without any manifest change.)
     * No delivery PendingIntent is attached (see the class doc): delivery
     * receipts are not tracked.
     */
    private fun sentIntent(appContext: Context, code: Int): PendingIntent {
        val intent = Intent(ACTION_SMS_SENT)
            .setPackage(appContext.packageName)
            .putExtra(EXTRA_CODE, code)
        return PendingIntent.getBroadcast(
            appContext, code, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    /**
     * Drop every recorded sent outcome. Called at the start of
     * each SOS send (stale codes from an earlier send must never confirm
     * this one) and when the tracking service stops, so the map stays
     * bounded instead of growing by one entry per SMS part forever.
     */
    fun clearOutcomes() {
        sentOutcomes.clear()
    }

    /**
     * Drill: who would be alerted, on which channel, and a preview of
     * the exact message (including the location label). Sends and
     * opens nothing — acquiring the location snapshot for the preview
     * is the only side effect, bounded by the same <= 8 s budget.
     */
    suspend fun drill(context: Context): DrillResult {
        AppContainer.init(context)
        val contacts = AppContainer.features.allContacts()
        val message = if (contacts.isEmpty()) "" else buildMessage(context)
        return DrillResult(contacts.map { it.name }, channel(context), message)
    }

    /**
     * Build the WhatsApp hand-off plan, or null when there are no
     * trusted contacts. The message is built once (one location
     * snapshot) and reused for every contact.
     */
    suspend fun prepareWhatsApp(context: Context): WhatsAppPlan? {
        AppContainer.init(context)
        val contacts = AppContainer.features.allContacts()
        if (contacts.isEmpty()) return null
        val message = buildMessage(context)
        val targets = mutableListOf<WhatsAppTarget>()
        val skipped = mutableListOf<String>()
        for (contact in contacts) {
            val url = WhatsAppSos.url(contact.phone, message)
            if (url == null) skipped += contact.name
            else targets += WhatsAppTarget(contact.name, url)
        }
        return WhatsAppPlan(targets, skipped, message)
    }

    /**
     * The exact SOS message for either channel: sender name, Cairo
     * time, and the location snapshot line (fresh GPS up to 5 s, then
     * network up to 3 s labelled approximate; total wait <= 8 s).
     * Building the message sends and opens nothing.
     */
    suspend fun buildMessage(context: Context): String {
        AppContainer.init(context)
        val profile = AppContainer.repository.getProfile()
        val arabic = profile.language == "ar"
        val time = LocalDateTime.now(ZoneId.of("Africa/Cairo"))
            .format(DateTimeFormatter.ofPattern("HH:mm", Locale.US))
            .let { if (arabic) toArabicDigits(it) else it }
        val fix = acquireLocation(context)
        return SosMessage.build(profile.name, time, fix, arabic)
    }

    /**
     * Fresh location snapshot for SOS: GPS for up to
     * [SosLocationPolicy.GPS_WAIT_MS], then network for the remaining
     * budget (elapsed on the monotonic clock, so a wall-clock change
     * cannot break the 8 s cap). A GPS fix from the last 30 s is used
     * at once; a last-known fix under 60 s old is the fallback when
     * the live attempt times out — older is never dressed up as a
     * send-time snapshot. No location permission = no location (SOS
     * and the drill never request it).
     */
    suspend fun acquireLocation(context: Context): SosFix? {
        val fine = ContextCompat.checkSelfPermission(
            context, Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        val coarse = ContextCompat.checkSelfPermission(
            context, Manifest.permission.ACCESS_COARSE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        if (!fine && !coarse) return null
        val manager = try {
            context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        } catch (_: Exception) {
            return null
        }
        val startedAtElapsed = android.os.SystemClock.elapsedRealtime()
        fun lastKnown(provider: String, kind: SosFixProvider, maxAgeMs: Long): SosFix? = try {
            @Suppress("MissingPermission")
            manager.getLastKnownLocation(provider)?.let { toSosFix(it, kind) }
                ?.takeIf { fix ->
                    val ageMs = System.currentTimeMillis() - fix.timeMs
                    ageMs in 0..maxAgeMs &&
                        SosLocationPolicy.isUsable(fix, System.currentTimeMillis())
                }
        } catch (_: Exception) {
            null
        }
        lastKnown(LocationManager.GPS_PROVIDER, SosFixProvider.GPS, 30_000L)
            ?.let { return it }
        var gpsFix: SosFix? = null
        if (fine && isProviderEnabled(manager, LocationManager.GPS_PROVIDER)) {
            gpsFix = requestSingleFix(
                manager, LocationManager.GPS_PROVIDER, SosFixProvider.GPS,
                SosLocationPolicy.GPS_WAIT_MS
            )
        }
        if (SosLocationPolicy.isUsable(gpsFix, System.currentTimeMillis())) return gpsFix
        var networkFix: SosFix? = null
        val networkWait = SosLocationPolicy.remainingNetworkWaitMs(
            android.os.SystemClock.elapsedRealtime() - startedAtElapsed
        )
        if (networkWait > 0 && isProviderEnabled(manager, LocationManager.NETWORK_PROVIDER)) {
            networkFix = requestSingleFix(
                manager, LocationManager.NETWORK_PROVIDER, SosFixProvider.NETWORK,
                networkWait
            )
        }
        return SosLocationPolicy.choose(
            gpsFix ?: lastKnown(LocationManager.GPS_PROVIDER, SosFixProvider.GPS, 60_000L),
            networkFix ?: lastKnown(LocationManager.NETWORK_PROVIDER, SosFixProvider.NETWORK, 60_000L),
            System.currentTimeMillis()
        )
    }

    private fun isProviderEnabled(manager: LocationManager, provider: String): Boolean = try {
        manager.isProviderEnabled(provider)
    } catch (_: Exception) {
        false
    }

    private fun toSosFix(location: Location, kind: SosFixProvider): SosFix? {
        val lat = location.latitude
        val lng = location.longitude
        if (!lat.isFinite() || !lng.isFinite()) return null
        if (lat !in -90.0..90.0 || lng !in -180.0..180.0) return null
        if (lat == 0.0 && lng == 0.0) return null
        return SosFix(
            latitude = lat,
            longitude = lng,
            accuracyM = SosLocationPolicy.accuracyMetres(location.accuracy, location.hasAccuracy()),
            provider = kind,
            timeMs = location.time
        )
    }

    /** One live fix from [provider], or null after [timeoutMs]. The
     * listener is always removed (success, timeout, cancellation) and
     * resume goes through resumeOnce (atomic guard) so a fix racing the timeout can
     * never double-resume. An invalid fix resumes null at once. */
    private suspend fun requestSingleFix(
        manager: LocationManager,
        provider: String,
        kind: SosFixProvider,
        timeoutMs: Long
    ): SosFix? = withTimeoutOrNull(timeoutMs) {
        suspendCancellableCoroutine { continuation ->
            val done = java.util.concurrent.atomic.AtomicBoolean(false)
            fun resumeOnce(value: SosFix?) {
                if (done.compareAndSet(false, true) && continuation.isActive) {
                    continuation.resume(value)
                }
            }
            val listener = object : LocationListener {
                override fun onLocationChanged(location: Location) {
                    try { manager.removeUpdates(this) } catch (_: Exception) {}
                    resumeOnce(toSosFix(location, kind))
                }
                @Deprecated("Deprecated in Java")
                override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
                override fun onProviderEnabled(provider: String) {}
                override fun onProviderDisabled(provider: String) {
                    try { manager.removeUpdates(this) } catch (_: Exception) {}
                    resumeOnce(null)
                }
            }
            continuation.invokeOnCancellation {
                try { manager.removeUpdates(listener) } catch (_: Exception) {}
            }
            try {
                @Suppress("MissingPermission")
                manager.requestLocationUpdates(provider, 0L, 0f, listener, Looper.getMainLooper())
            } catch (_: Exception) {
                resumeOnce(null)
            }
        }
    }

    /**
     * Send a real SOS SMS to every trusted contact — except the ones in
     * [excludeNames], which an earlier call in this SOS already confirmed
     * (D1 retry latch).
     */
    suspend fun sendSos(context: Context, excludeNames: Set<String> = emptySet()): Result {
        AppContainer.init(context)
        val contacts = AppContainer.features.allContacts()
        if (contacts.isEmpty()) return Result.NoContacts
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.SEND_SMS)
            != PackageManager.PERMISSION_GRANTED
        ) return Result.PermissionMissing
        // All already confirmed: report Sent at once, without an 8 s
        // location wait or receiver setup.
        val alreadySent = contacts.filter { it.name in excludeNames }.map { it.name }
        val pending = contacts.filter { it.name !in excludeNames }
        if (pending.isEmpty()) return Result.Sent(alreadySent)
        val profile = AppContainer.repository.getProfile()
        val arabic = profile.language == "ar"
        val separator = if (arabic) "، " else ", "
        val message = buildMessage(context)
        val appContext = context.applicationContext
        if (!ensureReceiverRegistered(appContext)) return Result.RegistrationFailed
        clearOutcomes()

        val sent = alreadySent.toMutableList()
        val newlySent = mutableListOf<String>()
        val unknown = mutableListOf<String>()
        val skipped = mutableListOf<String>()
        // A1-N1: names whose SMS definitively failed (radio refused or
        // send threw) — carried on the result so the UI can name them
        // instead of silently dropping them from every branch.
        val failed = mutableListOf<String>()
        var failure: String? = null
        for (contact in pending) {
            // R8-3: stop between contacts when cancelled (screen popped,
            // scope cancelled) — never move on to the next contact after
            // a cancellation.
            currentCoroutineContext().ensureActive()
            // normalisePhone strips every non-digit, including a leading
            // "+". Keep the "+" here so an international number stays
            // international for the SMS. (Contacts are stored in the
            // canonical +20 form — addContact stores normalisePhone's
            // output and the H-3 backfill canonicalised legacy rows —
            // so the stored value normally already carries "+"; the
            // re-add below is only a guard for a stored number that
            // somehow is not canonical.)
            val hasPlus = contact.phone.trimStart().startsWith("+")
            val phone = AppContainer.features.normalisePhone(contact.phone).let {
                if (hasPlus && !it.startsWith("+")) "+$it" else it
            }
            if (phone.isBlank() || phone == "+") {
                // M7: never silently drop a contact — report it as skipped.
                skipped += contact.name
                continue
            }
            try {
                // getSystemService(SmsManager) is the API 31+ path;
                // getDefault() is kept for the minSdk 26 fallback.
                val sms = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    appContext.getSystemService(SmsManager::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    SmsManager.getDefault()
                }
                val parts = sms.divideMessage(message)
                val codes = parts.map { requestCodeSeq.incrementAndGet() }
                val sentIntents = codes.map { sentIntent(appContext, it) }
                if (parts.size <= 1) {
                    sms.sendTextMessage(phone, null, message, sentIntents.first(), null)
                } else {
                    sms.sendMultipartTextMessage(phone, null, parts, ArrayList(sentIntents), null)
                }
                // Wait briefly for the radio's sent-callback for every part.
                val deadline = System.currentTimeMillis() + SENT_WAIT_MS
                var reported: List<Int?>
                do {
                    reported = codes.map { sentOutcomes[it] }
                    if (reported.all { it != null }) break
                    delay(100L)
                } while (System.currentTimeMillis() < deadline)
                // Bound the map: these codes are spent, never reused.
                codes.forEach { sentOutcomes.remove(it) }
                when {
                    reported.all { it == Activity.RESULT_OK } -> {
                        sent += contact.name
                        newlySent += contact.name
                    }
                    reported.any { it != null && it != Activity.RESULT_OK } -> {
                        failed += contact.name
                        failure = "send failed"
                    }
                    else -> unknown += contact.name
                }
            } catch (e: CancellationException) {
                // R8-3: the delay(100L) sent-wait loop throws this when
                // the SOS coroutine is cancelled — rethrow it instead of
                // treating the cancellation as a send failure and moving
                // on to the next contact with a returned Result.
                throw e
            } catch (e: Exception) {
                // A1-N1: a thrown send is a definitive failure for this
                // contact — name them, so they are neither "sent" nor
                // "unknown" nor silently missing from the result.
                failed += contact.name
                failure = e.message ?: "send failed"
            }
        }
        // D1: notify only about the contacts newly confirmed by this
        // call — the already-confirmed ones were notified on the call
        // that reached them, and must not be announced twice.
        if (newlySent.isNotEmpty()) {
            // R9-2: best-effort only — notify() is a raw DB insert that
            // can throw, and it must never turn a successful SOS into a
            // reported failure (the SMS were already confirmed sent).
            try {
                AppContainer.features.notify(
                    "sos", "SOS",
                    if (arabic) "تم إرسال SOS إلى ${newlySent.joinToString(separator)}"
                    else "SOS sent to ${newlySent.joinToString(separator)}"
                )
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
            }
        }
        // A1-N1: a definitively-failed contact is named on the result —
        // Unknown carries it alongside the unconfirmed names (a mixed
        // call reports both), and Failed carries it so the pure-failure
        // case names who failed instead of only a generic error.
        return when {
            unknown.isNotEmpty() -> Result.Unknown(sent, unknown, skipped, failed)
            failure != null -> Result.Failed(sent, failure, skipped, failed)
            sent.isEmpty() -> Result.Failed(emptyList(), "skipped", skipped)
            else -> Result.Sent(sent, skipped)
        }
    }

    /**
     * Localised location line for the SOS card, so the user sees before
     * sending whether their position will be included (M5).
     */
    suspend fun locationStatus(context: Context): String {
        AppContainer.init(context)
        // L-1: digits must match the language of the strings being
        // formatted — the caller (LiveWalkScreen) passes the
        // locale-wrapped activity context, so derive it from the
        // configuration instead of a DB read: the digits can then never
        // disagree with the plural form the same resources select.
        val arabic = try {
            context.resources.configuration.locales.get(0)?.language == "ar"
        } catch (_: Exception) {
            false
        }
        return try {
            val tracker = GpsTracker(context)
            val gpsFix = tracker.lastKnownFix()
            if (gpsFix == null) {
                // S1: no fresh GPS — a fresh network fix still counts,
                // labelled approximate, matching what the SOS message
                // would carry indoors.
                val networkFix = try {
                    val hasLocationPermission =
                        ContextCompat.checkSelfPermission(
                            context, Manifest.permission.ACCESS_FINE_LOCATION
                        ) == PackageManager.PERMISSION_GRANTED ||
                        ContextCompat.checkSelfPermission(
                            context, Manifest.permission.ACCESS_COARSE_LOCATION
                        ) == PackageManager.PERMISSION_GRANTED
                    if (!hasLocationPermission) {
                        null
                    } else {
                        val manager = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
                        @Suppress("MissingPermission")
                        manager.getLastKnownLocation(LocationManager.NETWORK_PROVIDER)
                            ?.let { toSosFix(it, SosFixProvider.NETWORK) }
                    }
                } catch (_: Exception) {
                    null
                }
                if (SosLocationPolicy.isUsable(networkFix, System.currentTimeMillis())) {
                    val accuracy = networkFix!!.accuracyM
                    return if (accuracy != null) {
                        context.getString(
                            com.mashy.walkers.R.string.sos_location_approx_fmt,
                            formatNum(accuracy, arabic)
                        )
                    } else {
                        context.getString(com.mashy.walkers.R.string.sos_location_approx_noacc)
                    }
                }
                return context.getString(com.mashy.walkers.R.string.live_sos_location_unavailable)
            }
            val fix = gpsFix
            if (toSosFix(fix, SosFixProvider.GPS) == null) {
                // Coordinate-invalid GPS: same network fallback as the
                // no-GPS path above would be ideal; report unavailable
                // rather than a false fresh fix.
                return context.getString(com.mashy.walkers.R.string.live_sos_location_unavailable)
            }
            val ageMs = System.currentTimeMillis() - fix.time
            if (fix.time <= 0L || ageMs < 0L || ageMs > MAX_FIX_AGE_MS) {
                return context.getString(com.mashy.walkers.R.string.live_sos_location_unavailable)
            }
            // R6-3: sub-metre accuracy is unknown, not "±0 m" (see
            // SosLocationPolicy) — round, and only show it at >= 1 m.
            val hasAccuracy = fix.hasAccuracy() && fix.accuracy >= 1f
            // Under a minute old: "just now", never a false "1 min ago".
            // Accuracy unknown: a separate no-accuracy format — passing 0
            // would render a false-precision "(±0 m)" in an SOS context.
            return if (ageMs < 60_000L) {
                if (hasAccuracy) {
                    context.getString(
                        com.mashy.walkers.R.string.live_sos_location_fresh_just_now_fmt,
                        formatNum(Math.round(fix.accuracy), arabic)
                    )
                } else {
                    context.getString(
                        com.mashy.walkers.R.string.live_sos_location_fresh_just_now_noacc
                    )
                }
            } else {
                val ageMin = ageMs / 60_000L
                if (hasAccuracy) {
                    // R15 sweep: plurals — the age in minutes governs
                    // (at most 5: MAX_FIX_AGE_MS bounds it, so toInt
                    // cannot overflow); the minute count stays the
                    // %1$s display arg, localised with formatNum (L-1)
                    // so AR shows ٢ not a Latin 2.
                    context.resources.getQuantityString(
                        com.mashy.walkers.R.plurals.live_sos_location_fresh_fmt,
                        ageMin.toInt(),
                        formatNum(ageMin, arabic),
                        formatNum(Math.round(fix.accuracy), arabic)
                    )
                } else {
                    context.resources.getQuantityString(
                        com.mashy.walkers.R.plurals.live_sos_location_fresh_noacc_fmt,
                        ageMin.toInt(),
                        formatNum(ageMin, arabic)
                    )
                }
            }
        } catch (e: CancellationException) {
            // R9-6: never swallow cancellation — a cancelled status
            // lookup must propagate, not report "unavailable".
            throw e
        } catch (_: Exception) {
            context.getString(com.mashy.walkers.R.string.live_sos_location_unavailable)
        }
    }
}

/**
 * BroadcastReceiver class for the SOS sent PendingIntent. The
 * instance actually registered is [SosHelper]'s dynamic receiver, and the
 * PendingIntent is a package-scoped implicit intent matched by action,
 * so the callback reaches that instance. This class is NOT declared in
 * AndroidManifest.xml — and must not be relied on as a manifest receiver.
 */
class SosStatusReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        SosHelper.recordOutcome(
            intent.action,
            intent.getIntExtra(SosHelper.EXTRA_CODE, -1),
            resultCode
        )
    }
}
