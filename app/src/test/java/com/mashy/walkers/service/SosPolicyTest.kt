package com.mashy.walkers.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** S1: SOS channel, location timing/labelling, message, wa.me helpers. */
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
}
