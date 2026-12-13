package com.mashy.walkers.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** SOS channel, location timing/labelling, message, wa.me /
 * smsto hand-off helpers and queue policy. */
class SosPolicyTest {

    private fun fix(
        provider: SosFixProvider,
        timeMs: Long,
        accuracyM: Int? = 12
    ) = SosFix(30.0444, 31.2357, accuracyM, provider, timeMs)

    @Test
    fun channel_unsetByDefault_andRoundTrips() {
        assertNull(SosChannel.fromStored(null))
        assertNull(SosChannel.fromStored(""))
        assertNull(SosChannel.fromStored("pigeon"))
        assertEquals(SosChannel.SMS, SosChannel.fromStored(SosChannel.SMS.storedValue))
        assertEquals(
            SosChannel.WHATSAPP,
            SosChannel.fromStored(SosChannel.WHATSAPP.storedValue)
        )
    }

    @Test
    fun locationBudget_gps5s_network3s_totalNeverOver8s() {
        assertEquals(5_000L, SosLocationPolicy.GPS_WAIT_MS)
        assertEquals(3_000L, SosLocationPolicy.NETWORK_WAIT_MS)
        assertEquals(8_000L, SosLocationPolicy.MAX_TOTAL_WAIT_MS)
        // GPS used its full budget: exactly the network budget remains.
        assertEquals(3_000L, SosLocationPolicy.remainingNetworkWaitMs(5_000L))
        // GPS returned fast: network still capped at its own 3 s.
        assertEquals(3_000L, SosLocationPolicy.remainingNetworkWaitMs(1_000L))
        // GPS overran: total cap eats into the network budget.
        assertEquals(1_000L, SosLocationPolicy.remainingNetworkWaitMs(7_000L))
        assertEquals(0L, SosLocationPolicy.remainingNetworkWaitMs(8_000L))
        assertEquals(0L, SosLocationPolicy.remainingNetworkWaitMs(60_000L))
    }

    @Test
    fun choose_gpsWins_networkFallback_staleRefused() {
        val now = 1_000_000L
        val gps = fix(SosFixProvider.GPS, now - 1_000)
        val network = fix(SosFixProvider.NETWORK, now - 1_000)
        assertEquals(gps, SosLocationPolicy.choose(gps, network, now))
        assertEquals(network, SosLocationPolicy.choose(null, network, now))
        val staleGps = fix(SosFixProvider.GPS, now - SosLocationPolicy.MAX_FIX_AGE_MS - 1)
        assertEquals(network, SosLocationPolicy.choose(staleGps, network, now))
        val staleNetwork = fix(SosFixProvider.NETWORK, now - SosLocationPolicy.MAX_FIX_AGE_MS - 1)
        assertNull(SosLocationPolicy.choose(staleGps, staleNetwork, now))
        assertNull(SosLocationPolicy.choose(null, null, now))
        assertFalse(SosLocationPolicy.isUsable(fix(SosFixProvider.GPS, 0), now))
        assertFalse(SosLocationPolicy.isUsable(fix(SosFixProvider.GPS, now + 1_000), now))
    }

    @Test
    fun accuracy_subMetreIsUnknown_neverZero() {
        assertNull(SosLocationPolicy.accuracyMetres(0.4f, true))
        assertNull(SosLocationPolicy.accuracyMetres(30f, false))
        assertEquals(30, SosLocationPolicy.accuracyMetres(30.4f, true))
        assertEquals(1, SosLocationPolicy.accuracyMetres(1f, true))
    }

    @Test
    fun message_gpsSnapshot_arabicAndEnglish() {
        val gps = fix(SosFixProvider.GPS, 1_000, accuracyM = 5)
        val ar = SosMessage.build("محمود", "١٤:٣٢", gps, arabic = true)
        assertTrue(ar.startsWith("تنبيه SOS من محمود — محتاج مساعدة دلوقتي (١٤:٣٢). "))
        assertTrue(ar.contains("الموقع (لقطة وقت الإرسال، ±٥ م): https://maps.google.com/?q=30.0444,31.2357"))
        val en = SosMessage.build("Mahmoud", "14:32", gps, arabic = false)
        assertTrue(en.contains("Location (snapshot at send time, ±5 m): https://maps.google.com/?q=30.0444,31.2357"))
    }

    @Test
    fun message_networkLabelledApproximate() {
        val network = fix(SosFixProvider.NETWORK, 1_000, accuracyM = 30)
        val ar = SosMessage.build("محمود", "١٤:٣٢", network, arabic = true)
        assertTrue(ar.contains("الموقع تقريبي (±٣٠ م، لقطة وقت الإرسال):"))
        val en = SosMessage.build(null, "14:32", network, arabic = false)
        assertTrue(en.startsWith("SOS alert — I need help now (14:32). "))
        assertTrue(en.contains("Approximate location (±30 m, snapshot at send time):"))
    }

    @Test
    fun message_noFix_unavailable_andBlankNameOmitted() {
        assertEquals(
            "تنبيه SOS — محتاج مساعدة دلوقتي (١٤:٣٢). الموقع مش متاح",
            SosMessage.build("  ", "١٤:٣٢", null, arabic = true)
        )
        assertEquals(
            "SOS alert — I need help now (14:32). Location unavailable",
            SosMessage.build(null, "14:32", null, arabic = false)
        )
        // No accuracy: no false-precision ± figure.
        val noAcc = fix(SosFixProvider.NETWORK, 1_000, accuracyM = null)
        assertTrue(
            SosMessage.locationText(noAcc, arabic = true)
                .startsWith("الموقع تقريبي (لقطة وقت الإرسال):")
        )
    }

    @Test
    fun waDigits_egyptianSpellingsAllCanonicalise() {
        val expected = "201012345678"
        assertEquals(expected, WhatsAppSos.waDigits("+201012345678"))
        assertEquals(expected, WhatsAppSos.waDigits("00201012345678"))
        assertEquals(expected, WhatsAppSos.waDigits("01012345678"))
        assertEquals(expected, WhatsAppSos.waDigits("201012345678"))
        assertEquals(expected, WhatsAppSos.waDigits("+20 101 234 5678"))
        assertEquals(expected, WhatsAppSos.waDigits("٠١٠١٢٣٤٥٦٧٨"))
    }

    @Test
    fun waDigits_internationalKept_bareNationalAndMalformedRefused() {
        assertEquals("447911123456", WhatsAppSos.waDigits("+44 7911 123456"))
        assertEquals("447911123456", WhatsAppSos.waDigits("00447911123456"))
        assertNull(WhatsAppSos.waDigits("07911123456")) // bare national, country unknown
        assertNull(WhatsAppSos.waDigits("0101234567")) // Egyptian-looking, wrong length
        assertNull(WhatsAppSos.waDigits(""))
        assertNull(WhatsAppSos.waDigits("+"))
        assertNull(WhatsAppSos.waDigits("123"))
    }

    @Test
    fun waUrl_encodesArabicAndEnglishMessage() {
        val ar = WhatsAppSos.url("01012345678", "تنبيه SOS — محتاج مساعدة دلوقتي")
        assertTrue(ar!!.startsWith("https://wa.me/201012345678?text="))
        assertFalse(ar.contains(" "))
        assertFalse(ar.contains("+")) // spaces are %20, never form-style +
        assertTrue(ar.contains("%D8%AA")) // ت percent-encoded UTF-8
        val en = WhatsAppSos.url("+201012345678", "SOS alert — I need help now")
        assertEquals(
            "https://wa.me/201012345678?text=SOS%20alert%20%E2%80%94%20I%20need%20help%20now",
            en
        )
        assertNull(WhatsAppSos.url("07911123456", "SOS"))
    }

    @Test
    fun smsPhone_egyptianSpellingsAllCanonicalise() {
        val expected = "+201012345678"
        assertEquals(expected, SmsSos.phone("+201012345678"))
        assertEquals(expected, SmsSos.phone("00201012345678"))
        assertEquals(expected, SmsSos.phone("01012345678"))
        assertEquals(expected, SmsSos.phone("201012345678"))
        assertEquals(expected, SmsSos.phone("+20 101 234 5678"))
        assertEquals(expected, SmsSos.phone("٠١٠١٢٣٤٥٦٧٨"))
        assertEquals("smsto:+201012345678", SmsSos.uri("01012345678"))
    }

    @Test
    fun smsPhone_internationalAndBareNationalKept_malformedRefused() {
        assertEquals("+447911123456", SmsSos.phone("+44 7911 123456"))
        assertEquals("+447911123456", SmsSos.phone("00447911123456"))
        // Bare national: the Messages app dials it as-is (unlike wa.me).
        assertEquals("07911123456", SmsSos.phone("07911123456"))
        assertEquals("smsto:07911123456", SmsSos.uri("07911 123456"))
        // Malformed Egyptian-looking numbers are refused, never guessed.
        assertNull(SmsSos.phone("0101234567"))
        assertNull(SmsSos.phone("+200101234567"))
        assertNull(SmsSos.phone(""))
        assertNull(SmsSos.phone("+"))
        assertNull(SmsSos.phone("123"))
        assertNull(SmsSos.phone("+0123456789"))
        assertNull(SmsSos.uri("0101234567"))
    }

    @Test
    fun smsSpec_bodyIsVerbatimExtra_neverEncodedIntoUri() {
        val message = "تنبيه SOS من محمود — محتاج مساعدة دلوقتي (١٤:٣٢). " +
            "الموقع: https://maps.google.com/?q=30.0444,31.2357 & a+b 100% #sos"
        val spec = SmsSos.spec("01012345678", message)
        assertEquals("smsto:+201012345678", spec!!.uri)
        // The sms_body extra carries the exact message: no percent or
        // form encoding, Arabic and punctuation untouched.
        assertEquals("sms_body", SmsSos.BODY_EXTRA)
        assertEquals(message, spec.body)
        assertEquals(message, SmsSos.body(message))
        assertFalse(spec.uri.contains(" "))
        assertFalse(spec.uri.contains("%"))
        assertFalse(spec.uri.contains("SOS"))
        assertNull(SmsSos.spec("123", message))
    }

    @Test
    fun queueExpiry_30MinSnapshotLimit() {
        val savedAt = 1_000_000L
        assertEquals(30 * 60 * 1000L, SosQueuePolicy.MAX_AGE_MS)
        assertFalse(SosQueuePolicy.isExpired(true, savedAt, savedAt))
        assertFalse(
            SosQueuePolicy.isExpired(
                true, savedAt, savedAt + SosQueuePolicy.MAX_AGE_MS
            )
        )
        assertTrue(
            SosQueuePolicy.isExpired(
                true, savedAt, savedAt + SosQueuePolicy.MAX_AGE_MS + 1
            )
        )
        // Never stamped / stamped in the future: age unknowable.
        assertTrue(SosQueuePolicy.isExpired(true, 0L, savedAt))
        assertTrue(SosQueuePolicy.isExpired(true, savedAt + 1, savedAt))
        // An empty queue has nothing stale to expire.
        assertFalse(SosQueuePolicy.isExpired(false, 0L, savedAt))
    }

    @Test
    fun queueOpen_onlyNextUnopened_andNeverWhileBusy() {
        assertTrue(SosQueuePolicy.canOpen(0, -1, 3, busy = false, opening = false))
        assertTrue(SosQueuePolicy.canOpen(1, 0, 3, busy = false, opening = false))
        // Re-opening an opened target / skipping ahead is refused.
        assertFalse(SosQueuePolicy.canOpen(0, 0, 3, busy = false, opening = false))
        assertFalse(SosQueuePolicy.canOpen(2, 0, 3, busy = false, opening = false))
        assertFalse(SosQueuePolicy.canOpen(3, 2, 3, busy = false, opening = false))
        assertFalse(SosQueuePolicy.canOpen(0, -1, 0, busy = false, opening = false))
        // Double-tap guards.
        assertFalse(SosQueuePolicy.canOpen(0, -1, 3, busy = true, opening = false))
        assertFalse(SosQueuePolicy.canOpen(0, -1, 3, busy = false, opening = true))
    }

    @Test
    fun queueStates_openedNextStopDone_areHonest() {
        // Opened first of three, not back yet: active, opened line,
        // stop offered, no next/done yet.
        assertTrue(SosQueuePolicy.isActive(3, 0, stopped = false, returned = false))
        assertTrue(
            SosQueuePolicy.showOpened(3, 0, 1, stopped = false, returned = false)
        )
        assertFalse(SosQueuePolicy.hasNext(3, 0, stopped = false, returned = false))
        assertTrue(SosQueuePolicy.showStop(3, 0, stopped = false, returned = false))
        assertFalse(
            SosQueuePolicy.isDone(3, 0, 1, stopped = false, returned = false)
        )
        // Back from first of three: next + stop, still not done.
        assertTrue(SosQueuePolicy.hasNext(3, 0, stopped = false, returned = true))
        assertTrue(SosQueuePolicy.isActive(3, 0, stopped = false, returned = true))
        // Back from the last: done (opened), no next/stop/opened line.
        assertTrue(
            SosQueuePolicy.isDone(3, 2, 3, stopped = false, returned = true)
        )
        assertFalse(SosQueuePolicy.isActive(3, 2, stopped = false, returned = true))
        assertFalse(SosQueuePolicy.hasNext(3, 2, stopped = false, returned = true))
        assertFalse(SosQueuePolicy.showStop(3, 2, stopped = false, returned = true))
        assertFalse(
            SosQueuePolicy.showOpened(3, 2, 3, stopped = false, returned = true)
        )
        // Stopped mid-queue: done with what was opened, nothing else.
        assertTrue(SosQueuePolicy.isDone(3, 0, 1, stopped = true, returned = true))
        assertFalse(SosQueuePolicy.isActive(3, 0, stopped = true, returned = true))
        assertFalse(SosQueuePolicy.hasNext(3, 0, stopped = true, returned = true))
        // Nothing opened yet: no done/opened claim of any kind.
        assertFalse(SosQueuePolicy.isDone(3, -1, 0, stopped = true, returned = false))
        assertFalse(
            SosQueuePolicy.showOpened(3, -1, 0, stopped = false, returned = false)
        )
    }

    @Test
    fun queueRestored_onlyWhenConsistent() {
        // Fresh queue, mid-queue and finished queue all restore.
        assertTrue(SosQueuePolicy.restoredValid(3, 3, -1, 0, true, false))
        assertTrue(SosQueuePolicy.restoredValid(3, 3, 0, 1, true, false))
        assertTrue(SosQueuePolicy.restoredValid(3, 3, 2, 3, true, false))
        assertTrue(SosQueuePolicy.restoredValid(0, 0, -1, 0, true, true))
        // WhatsApp needs no separate message (it is in the URI).
        assertTrue(SosQueuePolicy.restoredValid(2, 2, 0, 1, false, true))
        // SMS without its message cannot pre-fill: drop the queue.
        assertFalse(SosQueuePolicy.restoredValid(2, 2, 0, 1, true, true))
        // Name/URI mismatch, index past the end, opened != index + 1.
        assertFalse(SosQueuePolicy.restoredValid(3, 2, 0, 1, true, false))
        assertFalse(SosQueuePolicy.restoredValid(3, 3, 3, 3, true, false))
        assertFalse(SosQueuePolicy.restoredValid(3, 3, 1, 1, true, false))
        assertFalse(SosQueuePolicy.restoredValid(0, 0, 0, 1, true, false))
    }
}
