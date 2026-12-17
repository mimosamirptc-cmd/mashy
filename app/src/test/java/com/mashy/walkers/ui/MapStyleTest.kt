package com.mashy.walkers.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class MapStyleTest {

    @Test
    fun `map style follows app dark and light mode`() {
        assertEquals(
            "https://tiles.openfreemap.org/styles/liberty",
            openFreeMapStyleUrl(darkTheme = false)
        )
        assertEquals(
            "https://tiles.openfreemap.org/styles/dark",
            openFreeMapStyleUrl(darkTheme = true)
        )
    }
}
