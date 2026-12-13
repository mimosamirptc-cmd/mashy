package com.mashy.walkers.service

import java.net.URLEncoder
import kotlin.math.roundToInt

/**
 * Two-channel SOS pure policy: channel choice, location timing /
 * labelling, message building, wa.me / smsto hand-off helpers and the
 * per-contact queue rules. No Android types, so every rule here is
 * JVM-testable. SosHelper does the Android work (LocationManager,
 * intents) and must not re-decide anything this file decides.
 *
 * Both channels are pre-filled hand-offs: Mashy opens the other app
 * with the message ready and the user taps Send there themselves.
 * Mashy never sends the SOS itself and never claims it was sent.
 */

/** How an SOS reaches trusted contacts. Null (unset) = not chosen yet;
 * the first SOS setup asks. Neither channel needs an SMS permission:
 * [SMS] opens the Messages app pre-filled, [WHATSAPP] opens a
 * pre-filled chat — the user taps Send in that app either way. */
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

/** Digits of a stored phone (Arabic-Indic digits folded to Latin,
 * separators dropped) plus whether it carried a leading +. */
private fun sosPhoneDigits(rawPhone: String): Pair<String, Boolean> {
    val trimmed = rawPhone.trim()
    val digits = StringBuilder()
    for (c in trimmed) {
        when (c) {
            in '٠'..'٩' -> digits.append('0' + (c - '٠'))
            in '۰'..'۹' -> digits.append('0' + (c - '۰'))
            in '0'..'9' -> digits.append(c)
        }
    }
    return digits.toString() to trimmed.startsWith("+")
}

/** The 10 Egyptian national digits for every accepted Egyptian
 * spelling (+20, 0020, 010…), or null when [d] is not one of them. */
private fun egyptianNationalDigits(d: String): String? = when {
    d.length == 11 && d.startsWith("01") -> d.substring(1)
    d.length == 12 && d.startsWith("20") && !d.substring(2).startsWith("0") -> d.substring(2)
    d.length == 13 && d.startsWith("20") && d.substring(2).startsWith("01") -> d.substring(3)
    d.length == 14 && d.startsWith("0020") && !d.substring(4).startsWith("0") -> d.substring(4)
    d.length == 15 && d.startsWith("0020") && d.substring(4).startsWith("01") -> d.substring(5)
    else -> null
}

/** Looks Egyptian but did not canonicalise: malformed (wrong length),
 * so it is refused rather than guessed into a wrong number. */
private fun looksEgyptian(d: String): Boolean =
    d.startsWith("01") || d.startsWith("20") || d.startsWith("0020")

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
        val (d, hadPlus) = sosPhoneDigits(rawPhone)
        egyptianNationalDigits(d)?.let { return "20$it" }
        if (looksEgyptian(d)) return null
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

object SmsSos {

    /** Intent extra the default SMS app reads the pre-filled body
     * from. The body travels in this extra verbatim — it is NOT
     * URL/form encoded and NOT put in the smsto URI. */
    const val BODY_EXTRA = "sms_body"

    /** What the UI hands to the SMS app for one contact: open
     * [uri] (ACTION_SENDTO) with [body] in the [BODY_EXTRA] extra.
     * Opening it only pre-fills the message — the user taps Send in
     * the Messages app, so this is never a sent claim. */
    data class IntentSpec(val uri: String, val body: String)

    /**
     * Dialable phone for the smsto URI, or null when the stored
     * number cannot be addressed. Egyptian spellings canonicalise to
     * +20… exactly like Features.normalisePhone; other international
     * numbers (+… / 00…) keep their country code; a bare national
     * number is kept as dialled (the Messages app dials it in the
     * user's own country, unlike wa.me). A malformed Egyptian-looking
     * number is refused, never guessed.
     */
    fun phone(rawPhone: String): String? {
        val (d, hadPlus) = sosPhoneDigits(rawPhone)
        egyptianNationalDigits(d)?.let { return "+20$it" }
        if (looksEgyptian(d)) return null
        return when {
            hadPlus -> d.takeIf { it.length in 7..15 && !it.startsWith("0") }
                ?.let { "+$it" }
            d.startsWith("00") -> d.substring(2)
                .takeIf { it.length in 7..15 && !it.startsWith("0") }
                ?.let { "+$it" }
            else -> d.takeIf { it.length in 7..15 }
        }
    }

    /** smsto:<phone> for ACTION_SENDTO, or null for an unusable
     * number. The message is never in this URI. */
    fun uri(rawPhone: String): String? = phone(rawPhone)?.let { "smsto:$it" }

    /** The pre-filled body: the exact SOS message, verbatim. No
     * encoding is applied — the [BODY_EXTRA] extra carries the raw
     * text (Arabic, links, punctuation) to the Messages app. */
    fun body(message: String): String = message

    /** Full hand-off for one contact, or null when the number is
     * unusable (the caller names that contact as skipped). */
    fun spec(rawPhone: String, message: String): IntentSpec? =
        uri(rawPhone)?.let { IntentSpec(it, body(message)) }
}

/**
 * Pure rules for the one-by-one SOS queue both channels share:
 * targets open in saved-contact order, only the next unopened target
 * may open, an opened target is never a sent claim, and a persisted
 * queue older than [MAX_AGE_MS] carries a stale time/location
 * snapshot and must never be offered as a current SOS.
 */
object SosQueuePolicy {

    /** A persisted queue older than this is stale and expires. */
    const val MAX_AGE_MS = 30 * 60 * 1000L

    /** True when a persisted queue with targets must be dropped:
     * saved more than [MAX_AGE_MS] ago, never stamped, or stamped in
     * the future (clock moved — the snapshot age is unknowable). An
     * empty queue has nothing stale to expire. */
    fun isExpired(hasTargets: Boolean, savedAtMs: Long, nowMs: Long): Boolean =
        hasTargets && (savedAtMs <= 0L || nowMs < savedAtMs ||
            nowMs - savedAtMs > MAX_AGE_MS)

    /** Only the next unopened target may open, and never while a
     * prepare/open is already in flight (double-tap guard). */
    fun canOpen(
        requestedIndex: Int,
        currentIndex: Int,
        targetCount: Int,
        busy: Boolean,
        opening: Boolean
    ): Boolean = !busy && !opening &&
        requestedIndex == currentIndex + 1 &&
        requestedIndex in 0 until targetCount

    /** The queue is mid-flow: a target was opened, the user has not
     * stopped, and they have not returned from the last target. */
    fun isActive(
        targetCount: Int,
        index: Int,
        stopped: Boolean,
        returned: Boolean
    ): Boolean = targetCount > 0 && index >= 0 && !stopped &&
        !(returned && index >= targetCount - 1)

    /** "Opened for X — tap Send yourself" shows while more contacts
     * remain or the user has not come back yet; the done line
     * replaces it after the last return. */
    fun showOpened(
        targetCount: Int,
        index: Int,
        openedCount: Int,
        stopped: Boolean,
        returned: Boolean
    ): Boolean = openedCount > 0 && !stopped &&
        !(returned && targetCount > 0 && index >= targetCount - 1)

    /** Next-contact button: back from an opened target, not stopped,
     * and at least one target still unopened. */
    fun hasNext(
        targetCount: Int,
        index: Int,
        stopped: Boolean,
        returned: Boolean
    ): Boolean = returned && !stopped && index in 0 until targetCount - 1

    /** Stop button: a target was opened and the queue is not done. */
    fun showStop(
        targetCount: Int,
        index: Int,
        stopped: Boolean,
        returned: Boolean
    ): Boolean = targetCount > 0 && index >= 0 && !stopped &&
        !(returned && index >= targetCount - 1)

    /** Done line: the user stopped, or returned from the last
     * target — and at least one target was actually opened. It says
     * "opened", never "sent". */
    fun isDone(
        targetCount: Int,
        index: Int,
        openedCount: Int,
        stopped: Boolean,
        returned: Boolean
    ): Boolean = openedCount > 0 &&
        (stopped || (returned && targetCount > 0 && index >= targetCount - 1))

    /**
     * A persisted queue is only restored when it is internally
     * consistent: names and URIs pair up, the index points at the
     * last opened target (or -1 before the first), the opened list
     * matches the index, and a channel whose body travels outside
     * the URI (SMS) still has its message. Anything else is dropped
     * whole rather than half-restored into a wrong hand-off.
     */
    fun restoredValid(
        nameCount: Int,
        uriCount: Int,
        index: Int,
        openedCount: Int,
        messageRequired: Boolean,
        messageBlank: Boolean
    ): Boolean {
        if (nameCount != uriCount) return false
        if (nameCount == 0) return index == -1 && openedCount == 0
        if (index !in -1 until nameCount) return false
        if (openedCount != index + 1) return false
        if (messageRequired && messageBlank) return false
        return true
    }
}
