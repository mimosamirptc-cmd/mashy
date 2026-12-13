package com.mashy.walkers.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

/**
 * P3 bundled food list: parsing, Arabic-normalised search,
 * entry rounding, manual validation, and the shipped asset's
 * integrity (60–150 foods, every kcal sourced to a USDA
 * FoodData Central FDC id, rounded to the nearest 5).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class FoodCatalogTest {

    private val sampleJson = """
        [
          {"name_ar":"فول مدمس","name_en":"Ful medames",
           "units":[{"label_ar":"طبق (١٧٠ جم)",
                     "label_en":"bowl (170 g)","kcal":185}],
           "source":"USDA FoodData Central FDC 173753"},
          {"name_ar":"طعمية","name_en":"Taameya (falafel)",
           "units":[{"label_ar":"قرص (١٧ جم)",
                     "label_en":"patty (17 g)","kcal":55}],
           "source":"USDA FoodData Central FDC 172455"},
          {"name_ar":"بدون وحدات","name_en":"No units",
           "units":[],"source":"USDA FoodData Central FDC 1"}
        ]
    """.trimIndent()

    @Test
    fun parseDropsUnitlessItems() {
        val items = FoodCatalog.parse(sampleJson)
        assertEquals(2, items.size)
        assertEquals("فول مدمس", items[0].nameAr)
        assertEquals(185, items[0].units[0].kcal)
    }

    @Test
    fun parseThrowsOnMalformedJson() {
        try {
            FoodCatalog.parse("{not json")
            fail("malformed catalog must throw, not read as empty")
        } catch (_: Exception) {
            // expected: the screen shows an honest error state
        }
    }

    @Test
    fun searchNormalisesArabicTyping() {
        val items = FoodCatalog.parse(sampleJson)
        // ة typed as ه, and a plain substring, both find طعمية.
        assertEquals(
            listOf("طعمية"),
            FoodCatalog.search(items, "طعميه").map { it.nameAr }
        )
        assertEquals(
            listOf("فول مدمس"),
            FoodCatalog.search(items, "فول").map { it.nameAr }
        )
        // English, case-insensitive.
        assertEquals(
            listOf("Ful medames"),
            FoodCatalog.search(items, "FUL").map { it.nameEn }
        )
        // Blank = everything; no match = empty, not everything.
        assertEquals(2, FoodCatalog.search(items, "  ").size)
        assertTrue(FoodCatalog.search(items, "بيتزا").isEmpty())
        // Word order does not matter; every word must match.
        assertEquals(
            listOf("فول مدمس"),
            FoodCatalog.search(items, "مدمس فول").map { it.nameAr }
        )
        assertTrue(FoodCatalog.search(items, "فول بيتزا").isEmpty())
    }

    @Test
    fun entryKcalRoundsToNearestFiveAndCaps() {
        assertEquals(185, FoodCatalog.entryKcal(185, 1.0))
        // 55 × 1.5 = 82.5 → 85 (nearest 5).
        assertEquals(85, FoodCatalog.entryKcal(55, 1.5))
        // 55 × 0.5 = 27.5 → 30.
        assertEquals(30, FoodCatalog.entryKcal(55, 0.5))
        // Never below 5, never above the 5000 cap.
        assertEquals(5, FoodCatalog.entryKcal(5, 0.5))
        assertEquals(5000, FoodCatalog.entryKcal(900, 20.0))
        // Caller bugs yield 0 so Add stays disabled.
        assertEquals(0, FoodCatalog.entryKcal(0, 1.0))
        assertEquals(0, FoodCatalog.entryKcal(100, 0.0))
        assertEquals(0, FoodCatalog.entryKcal(100, -1.0))
    }

    @Test
    fun manualValidationBoundaries() {
        assertTrue(FoodCatalog.isValidManual("كشري", 1))
        assertTrue(FoodCatalog.isValidManual("كشري", 5000))
        assertFalse(FoodCatalog.isValidManual("كشري", 0))
        assertFalse(FoodCatalog.isValidManual("كشري", 5001))
        assertFalse(FoodCatalog.isValidManual("", 450))
        assertFalse(FoodCatalog.isValidManual("   ", 450))
    }

    @Test
    fun customGramsUsesPer100AndValidates() {
        val item = FoodCatalogItem(
            nameAr = "فول", nameEn = "Ful",
            units = listOf(FoodUnit("طبق", "bowl", 185)),
            source = "USDA FoodData Central FDC 173753, 110 kcal/100g"
        )
        assertEquals(110, FoodCatalog.per100Kcal(item))
        assertEquals(165, FoodCatalog.customGramsKcal(item, 150))
        assertEquals(45, FoodCatalog.customGramsKcal(item, 40))
        assertEquals(0, FoodCatalog.customGramsKcal(item, 0))
        assertEquals(0, FoodCatalog.customGramsKcal(item, 2001))
        assertTrue(FoodCatalog.isValidCustomGrams(1))
        assertTrue(FoodCatalog.isValidCustomGrams(2000))
    }

    @Test
    fun shippedAssetIsSourcedAndRounded() {
        val raw = readCatalogAsset()
        val items = FoodCatalog.parse(raw)
        assertTrue(
            "catalog size ${items.size} outside 60..150",
            items.size in 60..150
        )
        for (item in items) {
            assertTrue(item.nameAr.isNotBlank())
            assertTrue(item.nameEn.isNotBlank())
            assertTrue(
                "unsourced food: ${item.nameEn}",
                item.source.contains("FDC")
            )
            assertTrue(item.units.isNotEmpty())
            for (unit in item.units) {
                assertTrue(unit.labelAr.isNotBlank())
                assertTrue(unit.labelEn.isNotBlank())
                assertTrue(
                    "${item.nameEn} unit kcal ${unit.kcal} " +
                        "not a positive multiple of 5",
                    unit.kcal > 0 && unit.kcal % 5 == 0
                )
            }
        }
        // The Egyptian staples that ARE genuinely sourced.
        val names = items.map { it.nameEn }
        assertTrue(names.any { it.contains("Ful medames") })
        assertTrue(names.any { it.contains("Taameya") })
        assertTrue(names.any { it.contains("Baladi bread") })
    }

    private fun readCatalogAsset(): String {
        // Robolectric serves the real assets (unitTests include
        // Android resources); the file fallback keeps this test
        // honest if asset serving ever changes.
        try {
            return RuntimeEnvironment.getApplication().assets
                .open(FoodCatalog.ASSET_NAME)
                .bufferedReader().use { it.readText() }
        } catch (_: Exception) {
            // fall through to the source tree
        }
        for (path in listOf(
            "src/main/assets/${FoodCatalog.ASSET_NAME}",
            "app/src/main/assets/${FoodCatalog.ASSET_NAME}"
        )) {
            val file = File(path)
            if (file.exists()) return file.readText()
        }
        fail("foods_eg.json not found via assets or source tree")
        return ""
    }
}
