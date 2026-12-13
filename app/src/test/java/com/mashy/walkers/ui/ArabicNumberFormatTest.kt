package com.mashy.walkers.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/**
 * Claude QA (emulator, B01): Arabic thousands grouping must use
 * U+066C (٬). U+066B (٫) is the Arabic DECIMAL separator, so
 * "٨٫٠٠٠ خطوة" read as 8.000 steps (and TalkBack says "8 point 000").
 */
class ArabicNumberFormatTest {
    @Test fun groupingUsesArabicThousandsSeparator() {
        assertEquals("٨٬٠٠٠", formatNum(8000, true))
        assertEquals("١٬٢٣٤٬٥٦٧", formatNum(1_234_567L, true))
        assertEquals("8,000", formatNum(8000, false))
        assertFalse(formatNum(10000, true).contains('٫'))
    }
}
