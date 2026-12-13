package com.mashy.walkers.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Area C: pure Web-Mercator / tile-grid math behind [RouteMap].
 * No Android framework here — these run on the plain JVM.
 */
class RouteMapTest {

    @Test
    fun `equator and prime meridian map to the centre tile at zoom 0`() {
        assertEquals(0.5, lonToTileX(0.0, 0), 1e-9)
        assertEquals(0.5, latToTileY(0.0, 0), 1e-9)
    }

    @Test
    fun `tile projection round-trips for Cairo`() {
        val lat = 30.0444
        val lng = 31.2357
        val zoom = 15
        assertEquals(lng, tileXToLon(lonToTileX(lng, zoom), zoom), 1e-6)
        assertEquals(lat, tileYToLat(latToTileY(lat, zoom), zoom), 1e-6)
    }

    @Test
    fun `tile url follows the OSM pattern`() {
        assertEquals(
            "https://tile.openstreetmap.org/15/123/456.png",
            tileUrl(15, 123, 456)
        )
    }

    @Test
    fun `dark tile url follows the Esri World Dark Gray pattern`() {
        // Esri takes {z}/{y}/{x} — the x and y are SWAPPED versus
        // OSM's {z}/{x}/{y}. tileUrl(15, x=123, y=456) must land on
        // .../tile/15/456/123, not .../tile/15/123/456.
        assertEquals(
            "https://server.arcgisonline.com/ArcGIS/rest/services/Canvas/World_Dark_Gray_Base/MapServer/tile/15/456/123",
            tileUrl(15, 123, 456, dark = true)
        )
        assertEquals(
            "https://tile.openstreetmap.org/15/123/456.png",
            tileUrl(15, 123, 456, dark = false)
        )
    }

    @Test
    fun `tile template substitution keeps provider axis order`() {
        assertEquals(
            "https://tiles.example/15/123/456.png",
            tileUrlFromTemplate(
                "https://tiles.example/{z}/{x}/{y}.png", 15, 123, 456
            )
        )
        assertEquals(
            "https://tiles.example/15/456/123",
            tileUrlFromTemplate(
                "https://tiles.example/{z}/{y}/{x}", 15, 123, 456
            )
        )
    }

    @Test
    fun `user agent identifies the app with a contact url`() {
        // OSMF tile policy: distinct UA naming the app, optional
        // contact URL; never a library default or a browser.
        assertTrue(OSM_USER_AGENT.contains("Mashy"))
        assertTrue(
            OSM_USER_AGENT.contains(
                "https://mashy1.firebaseapp.com/privacy"
            )
        )
        assertFalse(OSM_USER_AGENT.contains("Mozilla"))
        assertFalse(OSM_USER_AGENT.contains("okhttp"))
    }

    @Test
    fun `tile cache freshness honours the seven day policy minimum`() {
        val day = 24L * 60 * 60 * 1000
        assertTrue(isTileCacheFresh(0))
        assertTrue(isTileCacheFresh(6 * day))
        assertFalse(isTileCacheFresh(7 * day))
        assertFalse(isTileCacheFresh(30 * day))
        assertFalse(isTileCacheFresh(-1))
        assertEquals(2, MAX_TILE_DOWNLOADS)
    }

    @Test
    fun `default tile urls carry no api key`() {
        assertFalse(tileUrl(15, 123, 456, dark = false).contains("key"))
        assertFalse(tileUrl(15, 123, 456, dark = true).contains("key"))
        assertFalse(tileUrl(15, 123, 456, dark = true).contains("token"))
    }

    @Test
    fun `tile cache keys and filenames differ by style`() {
        // A cached light tile must never be served as a dark tile or
        // vice versa: the style is part of the key and the filename.
        assertEquals("esri-dark/15/123/456", tileCacheKey(15, 123, 456, dark = true))
        assertEquals("light/15/123/456", tileCacheKey(15, 123, 456, dark = false))
        assertTrue(tileCacheKey(15, 123, 456, dark = true) != tileCacheKey(15, 123, 456, dark = false))
        assertEquals(
            tileCacheKey(15, 123, 456, dark = true),
            tileCacheKey(15, 123, 456, dark = true)
        )
        assertEquals("esri-dark-15-123-456.png", tileCacheFileName(15, 123, 456, dark = true))
        assertEquals("light-15-123-456.png", tileCacheFileName(15, 123, 456, dark = false))
        assertTrue(tileCacheFileName(15, 123, 456, dark = true) != tileCacheFileName(15, 123, 456, dark = false))
        assertTrue(tileCacheFileName(15, 123, 456, dark = true).startsWith("esri-dark-"))
        assertTrue(tileCacheFileName(15, 123, 456, dark = false).startsWith("light-"))
        // Build 32 cached CARTO watermark tiles under the old "dark"
        // style: the new key/filename must never resolve to them.
        assertTrue(tileCacheKey(15, 123, 456, dark = true) != "dark/15/123/456")
        assertTrue(tileCacheFileName(15, 123, 456, dark = true) != "dark-15-123-456.png")
    }

    @Test
    fun `stale cache cleanup patterns never touch a live file`() {
        // Pre-style files ("15-123-456.png") match the legacy pattern
        // only; build-32 CARTO watermark files ("dark-15-123-456.png")
        // match the CARTO pattern only; live files match neither.
        assertTrue(LEGACY_TILE_FILE_PATTERN.matches("15-123-456.png"))
        assertFalse(LEGACY_TILE_FILE_PATTERN.matches("dark-15-123-456.png"))
        assertFalse(LEGACY_TILE_FILE_PATTERN.matches("esri-dark-15-123-456.png"))
        assertFalse(LEGACY_TILE_FILE_PATTERN.matches("light-15-123-456.png"))
        assertTrue(CARTO_WATERMARK_TILE_FILE_PATTERN.matches("dark-15-123-456.png"))
        assertFalse(CARTO_WATERMARK_TILE_FILE_PATTERN.matches("esri-dark-15-123-456.png"))
        assertFalse(CARTO_WATERMARK_TILE_FILE_PATTERN.matches("light-15-123-456.png"))
        assertFalse(CARTO_WATERMARK_TILE_FILE_PATTERN.matches("15-123-456.png"))
    }

    @Test
    fun `short street-level route stays at zoom 16`() {
        // ~100 m apart in Cairo: fits in one or two tiles at 17.
        val points = listOf(30.0444 to 31.2357, 30.0453 to 31.2357)
        val grid = tileGridFor(points)
        assertEquals(16, grid.zoom)
        assertTrue(grid.tileCountX <= 3)
        assertTrue(grid.tileCountY <= 3)
    }

    @Test
    fun `coincident points stay at zoom 16 on three by three tiles`() {
        val points = listOf(30.0444 to 31.2357, 30.0444 to 31.2357, 30.0444 to 31.2357)
        val grid = tileGridFor(points)
        assertEquals(16, grid.zoom)
        assertEquals(3, grid.tileCountX)
        assertEquals(3, grid.tileCountY)
    }

    @Test
    fun `two kilometre route zooms out but stays in the normal range`() {
        // ~2 km north in Cairo: too wide for 3 tiles at zoom 16.
        val points = listOf(30.0444 to 31.2357, 30.0624 to 31.2357)
        val grid = tileGridFor(points)
        assertTrue(grid.zoom in 14..16)
        assertTrue(grid.zoom < 16)
        assertTrue(grid.tileCountX <= 3)
        assertTrue(grid.tileCountY <= 3)
    }

    @Test
    fun `very long route zooms below 14 but never exceeds nine tiles`() {
        // Cairo -> Alexandria, ~180 km: the 9-tile cap wins over
        // unbounded zoom-out.
        val points = listOf(30.0444 to 31.2357, 31.2001 to 29.9187)
        val grid = tileGridFor(points)
        assertTrue(grid.zoom < 14)
        assertTrue(grid.tileCountX <= 3)
        assertTrue(grid.tileCountY <= 3)
        assertTrue(grid.tiles().size <= 9)
    }

    @Test
    fun `tile grid covers every point`() {
        val points = listOf(
            30.0444 to 31.2357,
            30.0500 to 31.2400,
            30.0480 to 31.2300
        )
        val grid = tileGridFor(points)
        for ((lat, lng) in points) {
            val tileX = lonToTileX(lng, grid.zoom).toInt()
            val tileY = latToTileY(lat, grid.zoom).toInt()
            assertTrue(tileX in grid.minTileX until grid.minTileX + grid.tileCountX)
            assertTrue(tileY in grid.minTileY until grid.minTileY + grid.tileCountY)
        }
    }

    @Test
    fun `projected points land inside the canvas`() {
        val points = listOf(30.0444 to 31.2357, 30.0500 to 31.2400, 30.0480 to 31.2300)
        val grid = tileGridFor(points)
        val w = 800f
        val h = 600f
        for ((lat, lng) in points) {
            val (x, y) = projectPoint(lat, lng, grid, w, h, 8f)
            assertTrue("x=$x", x in 0f..w)
            assertTrue("y=$y", y in 0f..h)
        }
    }

    @Test
    fun `projection is linear along a route and shares x for one longitude`() {
        // Same longitude -> same canvas x; the projected midpoint of a
        // north-south route is the average of its projected endpoints
        // (Mercator is near-linear over a short walk). The transform
        // centres the TILE GRID, not the route, so no canvas-centre
        // claim is made here.
        val points = listOf(30.0400 to 31.2357, 30.0500 to 31.2357)
        val grid = tileGridFor(points)
        val w = 800f
        val h = 600f
        val (x1, y1) = projectPoint(30.0400, 31.2357, grid, w, h, 8f)
        val (x2, y2) = projectPoint(30.0500, 31.2357, grid, w, h, 8f)
        val (xm, ym) = projectPoint(30.0450, 31.2357, grid, w, h, 8f)
        assertEquals(x1, x2, 0.001f)
        assertEquals(x1, xm, 0.001f)
        assertEquals((y1 + y2) / 2f, ym, 1.0f)
    }

    @Test
    fun `empty points return a three by three tiles grid instead of throwing`() {
        val grid = tileGridFor(emptyList())
        assertEquals(16, grid.zoom)
        assertEquals(3, grid.tileCountX)
        assertEquals(3, grid.tileCountY)
    }
}
