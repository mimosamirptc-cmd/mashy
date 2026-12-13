package com.mashy.walkers.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/**
 * B01 regression: Arabic grouping uses U+066C (٬), never the
 * decimal separator U+066B (٫) — "٨٫٠٠٠" would read as 8.000.
 */
class ArabicNumberFormatTest {

    @Test
    fun arabicThousandsUseGroupingSeparator() {
        assertEquals("٨٬٠٠٠", formatNum(8000, arabic = true))
        assertEquals("٨٬٠٠٠", formatNum(8000L, arabic = true))
        assertEquals("١٬٢٣٤٬٥٦٧", formatNum(1_234_567, arabic = true))
    }

    @Test
    fun arabicGroupingNeverUsesDecimalSeparator() {
        val formatted = formatNum(8000, arabic = true)
        assertFalse(formatted.contains('٫')) // U+066B
        assertFalse(formatted.contains(','))
    }

    @Test
    fun smallArabicNumbersStayPlain() {
        assertEquals("٠", formatNum(0, arabic = true))
        assertEquals("٩٩٩", formatNum(999, arabic = true))
    }

    @Test
    fun englishGroupingUnchanged() {
        assertEquals("8,000", formatNum(8000, arabic = false))
        assertEquals("8,000", formatNum(8000L, arabic = false))
    }

    @Test
    fun birthYearHasNoGroupingSeparator() {
        assertEquals("١٩٩٠", formatPlainInt(1990, arabic = true))
        assertEquals("1990", formatPlainInt(1990, arabic = false))
    }

    @Test
    fun arabicDecimalKeepsDecimalSeparator() {
        // formatKm is the decimal path: ٫ is correct there.
        assertEquals("٠٫٤٢", formatKm(0.42, arabic = true))
        assertEquals("١٫٥", formatKm(1.5, arabic = true))
    }
}
