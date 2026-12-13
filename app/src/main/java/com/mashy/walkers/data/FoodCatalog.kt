package com.mashy.walkers.data

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.math.roundToInt

/** One portion of a catalog food, kcal already rounded to 5. */
@Serializable
data class FoodUnit(
    @SerialName("label_ar") val labelAr: String,
    @SerialName("label_en") val labelEn: String,
    val kcal: Int
)

/**
 * One food in assets/foods_eg.json. Every kcal traces to the
 * public reference named in [source] (USDA FoodData Central
 * FDC id, with the per-100 g value and unit gram math shown
 * where a unit is not 100 g). Unsourced foods are left out.
 */
@Serializable
data class FoodCatalogItem(
    @SerialName("name_ar") val nameAr: String,
    @SerialName("name_en") val nameEn: String,
    val units: List<FoodUnit>,
    val source: String
)

/**
 * P3 bundled food list: parsing, search and entry math.
 * Pure Kotlin (the asset read lives in the food screen
 * wrapper), unit-tested in FoodCatalogTest.
 */
object FoodCatalog {

    const val ASSET_NAME = "foods_eg.json"

    /** Manual entry kcal range, enforced in UI and Repository. */
    const val MANUAL_KCAL_MIN = 1
    const val MANUAL_KCAL_MAX = 5000

    private val json = Json { ignoreUnknownKeys = true }

    /**
     * Parse the catalog asset. Throws on malformed JSON — the
     * caller shows an honest error state and manual entry
     * still works; a silently empty list would look like
     * "no foods exist".
     */
    fun parse(raw: String): List<FoodCatalogItem> =
        json.decodeFromString<List<FoodCatalogItem>>(raw)
            .filter { it.units.isNotEmpty() }

    /**
     * Search by Arabic or English name. Arabic is normalised
     * the way people actually type it (إ/أ/آ → ا, ة → ه,
     * ى → ي, diacritics and tatweel dropped), so "طعميه" finds
     * «طعمية» and "فول" finds «فول مدمس». Blank query = all.
     */
    fun search(
        items: List<FoodCatalogItem>,
        query: String
    ): List<FoodCatalogItem> {
        val tokens = normalise(query).split(Regex("\\s+"))
            .filter { it.isNotEmpty() }
        if (tokens.isEmpty()) return items
        // Every typed word must match (either language), so
        // "بلدي عيش" finds «عيش بلدي» in any word order.
        return items.filter { item ->
            val ar = normalise(item.nameAr)
            val en = normalise(item.nameEn)
            tokens.all { ar.contains(it) || en.contains(it) }
        }
    }

    internal fun normalise(text: String): String {
        val out = StringBuilder()
        for (c in text.trim().lowercase()) {
            when (c) {
                'إ', 'أ', 'آ' -> out.append('ا')
                'ؤ' -> out.append('و')
                'ئ' -> out.append('ي')
                'ة' -> out.append('ه')
                'ى' -> out.append('ي')
                'ـ' -> Unit // tatweel
                in 'ً'..'ٟ', 'ٰ' -> Unit // diacritics
                else -> out.append(c)
            }
        }
        return out.toString()
    }

    /**
     * Entry total for [quantity] × a unit: rounded to the
     * nearest 5 kcal like every catalog value, at least 5,
     * never above the manual cap. Quantity is in half steps
     * in the UI; anything non-positive is a caller bug and
     * yields 0 so the UI can disable Add instead of logging.
     */
    fun entryKcal(unitKcal: Int, quantity: Double): Int {
        if (unitKcal <= 0 || quantity <= 0.0 || !quantity.isFinite()) {
            return 0
        }
        val rounded = (unitKcal * quantity / 5.0).roundToInt() * 5
        return rounded.coerceIn(5, MANUAL_KCAL_MAX)
    }

    const val CUSTOM_GRAMS_MIN = 1
    const val CUSTOM_GRAMS_MAX = 2000

    /** Per-100g kcal from the sourced note, else the 100 g unit. */
    fun per100Kcal(item: FoodCatalogItem): Int? {
        Regex("""([0-9]+(?:\.[0-9]+)?) kcal/100g""").find(item.source)
            ?.groupValues?.get(1)?.toDoubleOrNull()?.let { return it.roundToInt() }
        return item.units.firstOrNull { it.labelEn == "100 g" }?.kcal
    }

    fun isValidCustomGrams(grams: Int): Boolean =
        grams in CUSTOM_GRAMS_MIN..CUSTOM_GRAMS_MAX

    /** Custom grams -> kcal, rounded nearest 5, capped like entries. */
    fun customGramsKcal(item: FoodCatalogItem, grams: Int): Int {
        val per100 = per100Kcal(item) ?: return 0
        if (!isValidCustomGrams(grams) || per100 <= 0) return 0
        return entryKcal(per100, grams / 100.0)
    }

    /** Manual entry validation: a name and kcal 1..5000. */
    fun isValidManual(name: String, kcal: Int): Boolean =
        name.isNotBlank() && kcal in MANUAL_KCAL_MIN..MANUAL_KCAL_MAX
}
