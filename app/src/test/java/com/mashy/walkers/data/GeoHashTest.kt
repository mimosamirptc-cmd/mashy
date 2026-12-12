package com.mashy.walkers.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/**
 * BZ / QA #9: geohash cells are the only location that leaves the
 * phone, so encode/centre/neighbours/coverage/distance are pinned
 * here. Cairo reference point: Dokki ~30.038, 31.211.
 */
class GeoHashTest {

    @Test
    fun encodeDecodeRoundTripContainsPoint() {
        val hash = GeoHash.encode(30.038, 31.211, 6)
        assertEquals(6, hash.length)
        assertTrue(GeoHash.isValid(hash))
        val cell = GeoHash.decode(hash)
        assertTrue(30.038 in cell.minLat..cell.maxLat)
        assertTrue(31.211 in cell.minLng..cell.maxLng)
        // geohash5 is the prefix of geohash6.
        assertEquals(hash.take(5), GeoHash.encode(30.038, 31.211, 5))
    }

    @Test
    fun knownGeohashVector() {
        // Widely published vector: (57.64911, 10.40744) -> u4pruydqqvj.
        assertEquals("u4pruy", GeoHash.encode(57.64911, 10.40744, 6))
        val cell = GeoHash.decode("u4pruy")
        assertTrue(57.64911 in cell.minLat..cell.maxLat)
        assertTrue(10.40744 in cell.minLng..cell.maxLng)
    }

    @Test
    fun cellSizesAreCoarse() {
        // geohash6 in Cairo: roughly 1.1 x 0.6 km — neighbourhood,
        // never a person. geohash5: roughly 4.2 x 4.9 km.
        val cell6 = GeoHash.decode(GeoHash.encode(30.038, 31.211, 6))
        val width6 = GeoHash.approxDistanceKm(
            GeoHash.encode(cell6.centreLat, cell6.minLng, 6),
            GeoHash.encode(cell6.centreLat, cell6.maxLng, 6)
        )
        assertTrue("geohash6 width $width6", width6 in 0.5..1.5)
        val cell5 = GeoHash.decode(GeoHash.encode(30.038, 31.211, 5))
        assertTrue(cell5.latHeightDeg in 0.04..0.05)
        assertTrue(cell5.lngWidthDeg in 0.04..0.05)
    }

    @Test
    fun neighboursAreAdjacentDistinctCells() {
        val hash = GeoHash.encode(30.038, 31.211, 6)
        val neighbours = GeoHash.neighbours(hash)
        assertEquals(8, neighbours.size)
        assertEquals(8, neighbours.distinct().size)
        assertTrue(hash !in neighbours)
        val centre = GeoHash.decode(hash)
        for (neighbour in neighbours) {
            val cell = GeoHash.decode(neighbour)
            assertTrue(abs(cell.centreLat - centre.centreLat) <= centre.latHeightDeg + 1e-9)
            assertTrue(abs(cell.centreLng - centre.centreLng) <= centre.lngWidthDeg + 1e-9)
        }
    }

    @Test
    fun cellsCoveringRadiusStaysWithinTwelveAndCovers() {
        // Sweep points across greater Cairo, including cell edges:
        // the whereIn list must stay <= 12 cells and must contain
        // the geohash5 of every sampled request centre within 5 km.
        var lat = 29.95
        while (lat <= 30.15) {
            var lng = 31.05
            while (lng <= 31.45) {
                val myCell = GeoHash.encode(lat, lng, 6)
                val cells = GeoHash.cellsCoveringRadius(myCell, 5.0)
                assertTrue("cells=${cells.size} at $lat,$lng", cells.size <= 12)
                assertTrue(cells.all { it.length == 5 && GeoHash.isValid(it) })
                assertTrue(myCell.take(5) in cells)
                // Brute-force coverage over a fine grid around me.
                var dLat = -0.05
                while (dLat <= 0.05) {
                    var dLng = -0.06
                    while (dLng <= 0.06) {
                        val other = GeoHash.encode(lat + dLat, lng + dLng, 6)
                        if (GeoHash.approxDistanceKm(myCell, other) <= 5.0) {
                            assertTrue(
                                "missed $other from $myCell",
                                other.take(5) in cells
                            )
                        }
                        dLng += 0.004
                    }
                    dLat += 0.004
                }
                lng += 0.037
            }
            lat += 0.031
        }
    }

    @Test
    fun approxDistanceBetweenCentres() {
        val a = GeoHash.encode(30.038, 31.211, 6) // Dokki
        val b = GeoHash.encode(30.062, 31.249, 6) // ~4.6 km away
        val distance = GeoHash.approxDistanceKm(a, b)
        assertTrue("distance=$distance", distance in 3.5..6.0)
        assertEquals(0.0, GeoHash.approxDistanceKm(a, a), 1e-9)
        // Same cell, different exact points: distance is centre-based.
        val sameCell = GeoHash.encode(30.0385, 31.2115, 6)
        if (sameCell == a) {
            assertEquals(0.0, GeoHash.approxDistanceKm(a, sameCell), 1e-9)
        }
    }

    @Test
    fun antimeridianNeighboursWrap() {
        val hash = GeoHash.encode(0.0, 179.999, 5)
        val neighbours = GeoHash.neighbours(hash)
        assertTrue(neighbours.isNotEmpty())
        assertTrue(neighbours.all { GeoHash.isValid(it) })
        val cells = GeoHash.cellsCoveringRadius(GeoHash.encode(0.0, 179.999, 6), 5.0)
        assertTrue(cells.size <= 12)
    }

    @Test
    fun cellsCoveringRadiusParityVectors() {
        // BP: exact literals asserted identically in the push
        // Worker's test/geohash.test.ts — the wn_<gh5> topic
        // fan-out must cover the same cells this app queries.
        assertEquals("stq4yh", GeoHash.encode(30.038, 31.211, 6)) // Dokki
        assertEquals(
            listOf("stq4y", "stq4v"),
            GeoHash.cellsCoveringRadius("stq4yh", 1.0)
        )
        assertEquals(
            listOf("stq4y", "stq4v", "stq5n", "stq5j", "stq4w", "stq4t"),
            GeoHash.cellsCoveringRadius("stq4yh", 3.0)
        )
        assertEquals(
            listOf(
                "stq4y", "stq4v", "stq5n", "stq5j", "stq4w",
                "stq4t", "stq4z", "stq5p", "stq4x", "stq4u"
            ),
            GeoHash.cellsCoveringRadius("stq4yh", 5.0)
        )
        assertEquals("stq4s3", GeoHash.encode(29.979, 31.134, 6)) // Haram
        assertEquals(
            listOf("stq4s", "stq4k", "stq4e", "stq47", "stq4t", "stq4m"),
            GeoHash.cellsCoveringRadius("stq4s3", 3.0)
        )
        assertEquals(
            listOf(
                "stq4s", "stq4k", "stq4e", "stq47", "stq4t",
                "stq4m", "stq4u", "stq4g", "stq4v"
            ),
            GeoHash.cellsCoveringRadius("stq4s3", 5.0)
        )
        assertEquals("xbpbpb", GeoHash.encode(0.0, 179.999, 6))
        assertEquals(
            listOf(
                "xbpbp", "rzzzz", "80000", "2pbpb",
                "xbpbn", "rzzzy", "xbpbr", "80002"
            ),
            GeoHash.cellsCoveringRadius("xbpbpb", 5.0)
        )
    }

    @Test
    fun bz2DistanceRoundingAndCap() {
        // Nearest 0.5, capped at 10, never negative.
        assertEquals(0.0, GeoHash.roundApproxDistanceKm(0.0), 0.0)
        assertEquals(0.0, GeoHash.roundApproxDistanceKm(0.24), 0.0)
        assertEquals(0.5, GeoHash.roundApproxDistanceKm(0.25), 0.0)
        assertEquals(1.5, GeoHash.roundApproxDistanceKm(1.44), 0.0)
        assertEquals(1.5, GeoHash.roundApproxDistanceKm(1.74), 0.0)
        assertEquals(2.0, GeoHash.roundApproxDistanceKm(1.75), 0.0)
        assertEquals(10.0, GeoHash.roundApproxDistanceKm(10.4), 0.0)
        assertEquals(10.0, GeoHash.roundApproxDistanceKm(42.0), 0.0)
        assertEquals(0.0, GeoHash.roundApproxDistanceKm(-3.0), 0.0)
        assertEquals(0.0, GeoHash.roundApproxDistanceKm(Double.NaN), 0.0)
        // Cell-centre form is always a 0.5 multiple in 0..10.
        val a = GeoHash.encode(30.038, 31.211, 6)
        val b = GeoHash.encode(29.9602, 31.2569, 6)
        val stored = GeoHash.roundedApproxDistanceKm(a, b)
        assertTrue(stored in 0.0..10.0)
        assertEquals(stored * 2, kotlin.math.floor(stored * 2), 0.0)
        assertEquals(0.0, GeoHash.roundedApproxDistanceKm(a, a), 0.0)
    }
}
