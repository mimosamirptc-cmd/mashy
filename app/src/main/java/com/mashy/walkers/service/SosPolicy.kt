package com.mashy.walkers.service

import java.net.URLEncoder
import kotlin.math.roundToInt

/**
 * S1 two-channel SOS pure policy: channel choice, location timing /
 * labelling, message building and wa.me helpers. No Android types, so
 * every rule here is JVM-testable. SosHelper does the Android work
 * (permissions, LocationManager, SmsManager, intents) and must not
 * re-decide anything this file decides.
 */

/** How an SOS reaches trusted contacts. Null (unset) = not chosen yet;
 * the first SOS setup asks. SEND_SMS is requested ONLY for [SMS]. */
enum class SosChannel {
    SMS, WHATSAPP;

    companion object {
        fun fromStored(value: String?): SosChannel? = when (value) {
            "sms" -> SMS
            "whatsapp" -> WHATSAPP
            else -> null
        }
    }

    val storedValue: String get() = if (this == SMS) "sms" else "whatsapp"
}

enum class SosFixProvider { GPS, NETWORK }

/** One position snapshot for the SOS message. [accuracyM] is the
 * rounded ± metres, null when the fix carried no usable accuracy. */
data class SosFix(
    val latitude: Double,
    val longitude: Double,
    val accuracyM: Int?,
    val provider: SosFixProvider,
    val timeMs: Long
)

object SosLocationPolicy {
    /** Fresh GPS attempt budget. */
    const val GPS_WAIT_MS = 5_000L
    /** Network fallback budget, only after the GPS attempt. */
    const val NETWORK_WAIT_MS = 3_000L
    /** Hard cap: location never delays the send beyond this. */
    const val MAX_TOTAL_WAIT_MS = GPS_WAIT_MS + NETWORK_WAIT_MS
    /** A fix older than this is stale and must not be sent as a position. */
    const val MAX_FIX_AGE_MS = 5 * 60 * 1000L

    fun isUsable(fix: SosFix?, nowMs: Long): Boolean {
        if (fix == null || fix.timeMs <= 0L) return false
        if (!fix.latitude.isFinite() || !fix.longitude.isFinite()) return false
        if (fix.latitude !in -90.0..90.0 || fix.longitude !in -180.0..180.0) return false
        if (fix.latitude == 0.0 && fix.longitude == 0.0) return false
        val ageMs = nowMs - fix.timeMs
        return ageMs in 0..MAX_FIX_AGE_MS
    }

    /** GPS wins when usable; otherwise a usable network fix (labelled
     * approximate in the message); otherwise no location at all. */
    fun choose(gps: SosFix?, network: SosFix?, nowMs: Long): SosFix? = when {
        isUsable(gps, nowMs) -> gps
        isUsable(network, nowMs) -> network
        else -> null
    }

    /** Network budget left after [elapsedMs] already spent waiting, so
     * GPS + network can never exceed [MAX_TOTAL_WAIT_MS] even if the
     * GPS attempt overran its own budget. */
    fun remainingNetworkWaitMs(elapsedMs: Long): Long =
        (MAX_TOTAL_WAIT_MS - elapsedMs).coerceIn(0L, NETWORK_WAIT_MS)

    /** Rounded ± metres, or null when accuracy is missing / sub-metre
     * (unknown, never a false "±0 m"). */
    fun accuracyMetres(rawAccuracyM: Float, hasAccuracy: Boolean): Int? =
        if (hasAccuracy && rawAccuracyM.isFinite() && rawAccuracyM >= 1f) {
            rawAccuracyM.roundToInt()
        } else {
            null
        }
}

object SosMessage {

    private fun digits(value: Int, arabic: Boolean): String {
        val text = value.toString()
        if (!arabic) return text
        return text.map { if (it in '0'..'9') '٠' + (it - '0') else it }.joinToString("")
    }

    /**
     * Location line of the SOS message. It is a snapshot taken at send
     * time, never live location, and says so. A network fix is labelled
     * approximate («تقريبي»). No usable fix is stated plainly.
     */
    fun locationText(fix: SosFix?, arabic: Boolean): String {
        if (fix == null) return if (arabic) "الموقع مش متاح" else "Location unavailable"
        val link = "https://maps.google.com/?q=${fix.latitude},${fix.longitude}"
        val accuracy = fix.accuracyM?.let {
            if (arabic) "±${digits(it, true)} م" else "±${digits(it, false)} m"
        }
        return if (arabic) {
            when (fix.provider) {
                SosFixProvider.GPS ->
                    if (accuracy != null) "الموقع (لقطة وقت الإرسال، $accuracy): $link"
                    else "الموقع (لقطة وقت الإرسال): $link"
                SosFixProvider.NETWORK ->
                    if (accuracy != null) "الموقع تقريبي ($accuracy، لقطة وقت الإرسال): $link"
                    else "الموقع تقريبي (لقطة وقت الإرسال): $link"
            }
        } else {
            when (fix.provider) {
                SosFixProvider.GPS ->
                    if (accuracy != null) "Location (snapshot at send time, $accuracy): $link"
                    else "Location (snapshot at send time): $link"
                SosFixProvider.NETWORK ->
                    if (accuracy != null) "Approximate location ($accuracy, snapshot at send time): $link"
                    else "Approximate location (snapshot at send time): $link"
            }
        }
    }

    /** The exact SOS message for both channels. A blank sender name
     * omits "from <name>" — never "SOS alert from  — …". */
    fun build(senderName: String?, timeText: String, fix: SosFix?, arabic: Boolean): String {
        val sender = senderName?.takeIf { it.isNotBlank() }
        val location = locationText(fix, arabic)
        return if (arabic) {
            if (sender != null) "تنبيه SOS من $sender — محتاج مساعدة دلوقتي ($timeText). $location"
            else "تنبيه SOS — محتاج مساعدة دلوقتي ($timeText). $location"
        } else {
            if (sender != null) "SOS alert from $sender — I need help now ($timeText). $location"
            else "SOS alert — I need help now ($timeText). $location"
        }
    }
}

object WhatsAppSos {

    /**
     * wa.me digits (country code, no +, no trunk 0) for a stored phone,
     * or null when the number cannot be addressed internationally.
     * Egyptian spellings canonicalise exactly like
     * Features.normalisePhone (+20, 0020, 010… all → 20…); other
     * international numbers keep their digits; a bare national number
     * outside Egypt (leading 0, not Egyptian) is refused rather than
     * guessed into a wrong country.
     */
    fun waDigits(rawPhone: String): String? {
        val trimmed = rawPhone.trim()
        val hadPlus = trimmed.startsWith("+")
        val digits = StringBuilder()
        for (c in trimmed) {
            when (c) {
                in '٠'..'٩' -> digits.append('0' + (c - '٠'))
                in '۰'..'۹' -> digits.append('0' + (c - '۰'))
                in '0'..'9' -> digits.append(c)
            }
        }
        val d = digits.toString()
        val egyptianNational = when {
            d.length == 11 && d.startsWith("01") -> d.substring(1)
            d.length == 12 && d.startsWith("20") && !d.substring(2).startsWith("0") -> d.substring(2)
            d.length == 13 && d.startsWith("20") && d.substring(2).startsWith("01") -> d.substring(3)
            d.length == 14 && d.startsWith("0020") && !d.substring(4).startsWith("0") -> d.substring(4)
            d.length == 15 && d.startsWith("0020") && d.substring(4).startsWith("01") -> d.substring(5)
            else -> null
        }
        if (egyptianNational != null) return "20$egyptianNational"
        // Looks Egyptian but malformed (wrong length) — refuse, never guess.
        if (d.startsWith("01") || d.startsWith("20") || d.startsWith("0020")) return null
        val international = when {
            hadPlus -> d
            d.startsWith("00") -> d.substring(2)
            else -> return null // bare national number: country unknown
        }
        return international.takeIf { it.length in 7..15 && !it.startsWith("0") }
    }

    /** https://wa.me/<digits>?text=<URL-encoded message>, or null when
     * the phone has no wa.me form. Opening this only pre-fills the
     * chat — the user still taps Send in WhatsApp. */
    fun url(rawPhone: String, message: String): String? {
        val digits = waDigits(rawPhone) ?: return null
        val encoded = URLEncoder.encode(message, "UTF-8").replace("+", "%20")
        return "https://wa.me/$digits?text=$encoded"
    }
}
