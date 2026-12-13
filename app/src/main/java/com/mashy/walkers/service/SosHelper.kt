package com.mashy.walkers.service

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Looper
import androidx.core.content.ContextCompat
import com.mashy.walkers.AppContainer
import com.mashy.walkers.ui.formatNum
import com.mashy.walkers.ui.toArabicDigits
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

/**
 * SOS hand-off to the trusted contacts the user added themselves.
 * Contacts are never invented — when the list is empty [prepareSos]
 * returns null and the UI must guide the user to add a real contact
 * first (never silently alert nobody).
 *
 * Both channels are pre-filled and user-sent, exactly alike: SMS
 * opens the default Messages app per contact (ACTION_SENDTO with an
 * smsto URI and the message in the sms_body extra) and WhatsApp
 * opens a pre-filled wa.me chat. The user taps Send in that app
 * themselves — Mashy never sends the SOS itself, needs no SMS
 * permission, and never reports an opened hand-off as sent.
 *
 * The message carries the user's name, the time, and — when a fix is
 * fresh — a Google Maps link to the current position, so contacts
 * can actually find the user. Location is a fresh snapshot: GPS up
 * to 5 s, then network up to 3 s (labelled approximate), total wait
 * <= 8 s. A stale or missing fix is reported honestly as "location
 * unavailable", never as a position.
 *
 * A drill ([drill]) only lists who would be alerted, on which
 * channel, with a preview of the exact message — and sends/opens
 * nothing. The channel is unset until the user picks one.
 */
object SosHelper {

    /** Drill outcome: who would be alerted, on which channel (null =
     * not chosen yet), and the exact message preview. Nothing sent. */
    data class DrillResult(
        val names: List<String>,
        val channel: SosChannel?,
        val messagePreview: String
    )

    /** One contact ready for the hand-off, in saved order. [uri]
     * is the wa.me link (WhatsApp) or the smsto URI (SMS); opening
     * it only pre-fills the other app — never a sent claim. */
    data class SosTarget(val name: String, val uri: String)

    /** Hand-off plan for one channel: targets in saved-contact
     * order, contacts whose number has no usable form for the
     * channel named in [skipped], and the exact message (built once,
     * one location snapshot, reused for every contact). For SMS the
     * UI puts [message] in the sms_body extra per contact; for
     * WhatsApp it is already encoded in each target URI. */
    data class SosPlan(
        val channel: SosChannel,
        val targets: List<SosTarget>,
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

    /** A fix older than this is stale and must not be sent as a position. */
    private const val MAX_FIX_AGE_MS = SosLocationPolicy.MAX_FIX_AGE_MS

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
     * Build the hand-off plan for [channel], or null when there are
     * no trusted contacts. The message is built once (one location
     * snapshot) and reused for every contact, in saved order;
     * contacts whose number is unusable on this channel are named
     * in [SosPlan.skipped], never silently dropped. Building the
     * plan sends and opens nothing.
     */
    suspend fun prepareSos(context: Context, channel: SosChannel): SosPlan? {
        AppContainer.init(context)
        val contacts = AppContainer.features.allContacts()
        if (contacts.isEmpty()) return null
        val message = buildMessage(context)
        val targets = mutableListOf<SosTarget>()
        val skipped = mutableListOf<String>()
        for (contact in contacts) {
            val uri = when (channel) {
                SosChannel.SMS -> SmsSos.uri(contact.phone)
                SosChannel.WHATSAPP -> WhatsAppSos.url(contact.phone, message)
            }
            if (uri == null) skipped += contact.name
            else targets += SosTarget(contact.name, uri)
        }
        return SosPlan(channel, targets, skipped, message)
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
