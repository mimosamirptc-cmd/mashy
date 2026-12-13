package com.mashy.walkers.data

import android.content.SharedPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * fx_food: favourite/recent ordering, star toggling, user
 * (composite) food validation/use/deletion, and the
 * SharedPreferences JSON store. Pure logic + a fake prefs,
 * like MonthlyGoalTest — no Room, no migration.
 */
class FoodUserDataTest {

    private fun item(nameEn: String) = FoodCatalogItem(
        nameAr = nameEn,
        nameEn = nameEn,
        units = listOf(FoodUnit("١٠٠ جم", "100 g", 100)),
        source = "USDA FoodData Central FDC 1, 100 kcal/100g"
    )

    private val a = item("A food")
    private val b = item("B food")
    private val c = item("C food")
    private val d = item("D food")
    private val all = listOf(a, b, c, d)

    private fun key(item: FoodCatalogItem) = FoodCatalog.itemKey(item)

    @Test
    fun orderedPutsFavouritesThenRecentsThenRest() {
        val data = FoodUserData(
            // Starred order: c before a. Recent: d, then a
            // (a is favourited, so it stays with favourites).
            favourites = listOf(key(c), key(a)),
            recents = listOf(key(d), key(a))
        )
        assertEquals(
            listOf("C food", "A food", "D food", "B food"),
            FoodCatalog.ordered(all, data).map { it.nameEn }
        )
        // No favourites/recents: given order untouched.
        assertEquals(
            all, FoodCatalog.ordered(all, FoodUserData())
        )
        // Ordering also leads search results.
        val hits = FoodCatalog.ordered(
            FoodCatalog.search(all, "food"), data
        )
        assertEquals("C food", hits.first().nameEn)
    }

    @Test
    fun sectionsNeverDuplicateAFood() {
        val data = FoodUserData(
            favourites = listOf(key(a)),
            recents = listOf(key(a), key(b))
        )
        val sections = FoodCatalog.sections(all, data)
        assertEquals(
            listOf(
                FoodCatalog.FoodSection.FAVOURITES,
                FoodCatalog.FoodSection.RECENT,
                FoodCatalog.FoodSection.ALL
            ),
            sections.map { it.first }
        )
        assertEquals(listOf(a), sections[0].second)
        assertEquals(listOf(b), sections[1].second)
        assertEquals(listOf(c, d), sections[2].second)
        // Nothing starred/recent: one ALL section only.
        val plain = FoodCatalog.sections(all, FoodUserData())
        assertEquals(1, plain.size)
        assertEquals(all, plain[0].second)
    }

    @Test
    fun toggleFavouriteStarsUnstarsAndCaps() {
        var data = FoodUserData()
        data = FoodCatalog.toggleFavourite(data, key(b))
        data = FoodCatalog.toggleFavourite(data, key(a))
        // Most recently starred first.
        assertEquals(listOf(key(a), key(b)), data.favourites)
        data = FoodCatalog.toggleFavourite(data, key(a))
        assertEquals(listOf(key(b)), data.favourites)

        var capped = FoodUserData(
            favourites = (1..FoodCatalog.FAVOURITES_CAP)
                .map { "cat:food $it" }
        )
        capped = FoodCatalog.toggleFavourite(capped, key(a))
        assertEquals(
            FoodCatalog.FAVOURITES_CAP, capped.favourites.size
        )
        assertEquals(key(a), capped.favourites.first())
    }

    @Test
    fun recordRecentMovesToFrontDedupesAndCaps() {
        var data = FoodUserData()
        data = FoodCatalog.recordRecent(data, key(a))
        data = FoodCatalog.recordRecent(data, key(b))
        data = FoodCatalog.recordRecent(data, key(a))
        assertEquals(listOf(key(a), key(b)), data.recents)

        var capped = FoodUserData()
        for (i in 1..(FoodCatalog.RECENTS_CAP + 5)) {
            capped = FoodCatalog.recordRecent(capped, "cat:food $i")
        }
        assertEquals(FoodCatalog.RECENTS_CAP, capped.recents.size)
        assertEquals(
            "cat:food ${FoodCatalog.RECENTS_CAP + 5}",
            capped.recents.first()
        )
    }

    @Test
    fun customFoodValidationBoundaries() {
        assertTrue(FoodCatalog.isValidCustomFood("ملوخية ماما", 1))
        assertTrue(FoodCatalog.isValidCustomFood("ملوخية ماما", 900))
        assertFalse(FoodCatalog.isValidCustomFood("ملوخية ماما", 0))
        assertFalse(FoodCatalog.isValidCustomFood("ملوخية ماما", 901))
        assertFalse(FoodCatalog.isValidCustomFood("", 120))
        assertFalse(FoodCatalog.isValidCustomFood("   ", 120))
        assertTrue(
            FoodCatalog.isValidCustomFood(
                "x".repeat(FoodCatalog.CUSTOM_NAME_MAX), 120
            )
        )
        assertFalse(
            FoodCatalog.isValidCustomFood(
                "x".repeat(FoodCatalog.CUSTOM_NAME_MAX + 1), 120
            )
        )
    }

    @Test
    fun addCustomFoodRejectsInvalidDuplicateAndOverflow() {
        val empty = FoodUserData()
        assertNull(
            FoodCatalog.addCustomFood(empty, "id1", " ", 120)
        )
        assertNull(
            FoodCatalog.addCustomFood(empty, "id1", "كشري بيتي", 0)
        )
        assertNull(
            FoodCatalog.addCustomFood(empty, "", "كشري بيتي", 120)
        )
        val one = FoodCatalog.addCustomFood(
            empty, "id1", "  كشري بيتي  ", 140
        )!!
        // Name stored trimmed.
        assertEquals("كشري بيتي", one.customFoods[0].name)
        assertNull(
            FoodCatalog.addCustomFood(one, "id1", "تاني", 100)
        )
        val full = FoodUserData(
            customFoods = (1..FoodCatalog.CUSTOM_FOODS_CAP).map {
                UserFood("id$it", "food $it", 100)
            }
        )
        assertNull(
            FoodCatalog.addCustomFood(full, "new", "جديد", 100)
        )
    }

    @Test
    fun customFoodIsSearchableAndUsableByGrams() {
        val food = UserFood("id1", "ملوخية ماما", 120)
        val row = FoodCatalog.toCatalogItem(food)
        assertTrue(FoodCatalog.isCustomItem(row))
        assertEquals("id1", FoodCatalog.customIdOf(row))
        assertEquals(120, FoodCatalog.per100Kcal(row))
        // 150 g of 120 kcal/100 g = 180; bounds enforced.
        assertEquals(180, FoodCatalog.customGramsKcal(row, 150))
        assertEquals(0, FoodCatalog.customGramsKcal(row, 0))
        // Searchable by the typed name, Arabic-normalised.
        assertEquals(
            listOf(row),
            FoodCatalog.search(listOf(a, row), "ملوخيه")
        )
        // A user food named like a bundled one never collides.
        val twin = FoodCatalog.toCatalogItem(
            UserFood("id2", "A food", 100)
        )
        assertFalse(key(twin) == key(a))
    }

    @Test
    fun deleteCustomFoodPurgesFavouriteAndRecent() {
        var data = FoodCatalog.addCustomFood(
            FoodUserData(), "id1", "كشري بيتي", 140
        )!!
        val customKey = "custom:id1"
        data = FoodCatalog.toggleFavourite(data, customKey)
        data = FoodCatalog.recordRecent(data, customKey)
        data = FoodCatalog.recordRecent(data, key(a))
        val after = FoodCatalog.deleteCustomFood(data, "id1")
        assertTrue(after.customFoods.isEmpty())
        assertTrue(after.favourites.isEmpty())
        assertEquals(listOf(key(a)), after.recents)
    }

    @Test
    fun storeRoundTripsAndCorruptReadsEmpty() {
        val data = FoodUserData(
            favourites = listOf(key(a), "custom:id1"),
            recents = listOf(key(b)),
            customFoods = listOf(UserFood("id1", "كشري بيتي", 140))
        )
        assertEquals(data, FoodUserStore.decode(FoodUserStore.encode(data)))
        assertEquals(FoodUserData(), FoodUserStore.decode(null))
        assertEquals(FoodUserData(), FoodUserStore.decode(""))
        assertEquals(FoodUserData(), FoodUserStore.decode("{broken"))

        val prefs = FakePrefs()
        assertEquals(FoodUserData(), FoodUserStore.read(prefs))
        assertTrue(FoodUserStore.write(prefs, data))
        assertEquals(data, FoodUserStore.read(prefs))
    }

    @Test
    fun decodeSanitisesInvalidAndOrphanedData() {
        val dirty = FoodUserData(
            favourites = listOf(
                key(a), key(a), "custom:gone", "custom:id1", ""
            ),
            recents = listOf("custom:gone", key(b)),
            customFoods = listOf(
                UserFood("id1", "  كشري بيتي ", 140),
                UserFood("id1", "duplicate id", 100),
                UserFood("id2", "bad kcal", 5000),
                UserFood("", "no id", 100)
            )
        )
        val clean = FoodUserStore.decode(FoodUserStore.encode(dirty))
        assertEquals(
            listOf(UserFood("id1", "كشري بيتي", 140)),
            clean.customFoods
        )
        assertEquals(
            listOf(key(a), "custom:id1"), clean.favourites
        )
        assertEquals(listOf(key(b)), clean.recents)
    }

    /** String-only fake, like MonthlyGoalTest's. */
    private class FakePrefs : SharedPreferences {
        private val values = mutableMapOf<String, Any>()

        override fun getAll(): Map<String, *> = values.toMap()
        override fun getString(key: String, defValue: String?): String? =
            (values[key] as? String) ?: defValue
        override fun getStringSet(
            key: String,
            defValues: Set<String>?
        ): Set<String>? = defValues
        override fun getInt(key: String, defValue: Int): Int = defValue
        override fun getLong(key: String, defValue: Long): Long = defValue
        override fun getFloat(key: String, defValue: Float): Float =
            defValue
        override fun getBoolean(key: String, defValue: Boolean): Boolean =
            defValue
        override fun contains(key: String): Boolean = key in values
        override fun edit(): SharedPreferences.Editor = FakeEditor()
        override fun registerOnSharedPreferenceChangeListener(
            listener: SharedPreferences
                .OnSharedPreferenceChangeListener?
        ) = Unit
        override fun unregisterOnSharedPreferenceChangeListener(
            listener: SharedPreferences
                .OnSharedPreferenceChangeListener?
        ) = Unit

        private inner class FakeEditor : SharedPreferences.Editor {
            override fun putString(
                key: String,
                value: String?
            ): SharedPreferences.Editor {
                if (value == null) values.remove(key)
                else values[key] = value
                return this
            }
            override fun putStringSet(
                key: String,
                values: Set<String>?
            ): SharedPreferences.Editor = this
            override fun putInt(
                key: String,
                value: Int
            ): SharedPreferences.Editor = this
            override fun putLong(
                key: String,
                value: Long
            ): SharedPreferences.Editor = this
            override fun putFloat(
                key: String,
                value: Float
            ): SharedPreferences.Editor = this
            override fun putBoolean(
                key: String,
                value: Boolean
            ): SharedPreferences.Editor = this
            override fun remove(
                key: String
            ): SharedPreferences.Editor {
                values.remove(key)
                return this
            }
            override fun clear(): SharedPreferences.Editor {
                values.clear()
                return this
            }
            override fun commit(): Boolean = true
            override fun apply() = Unit
        }
    }
}
