package com.mashy.walkers.data

import android.content.Context
import android.content.SharedPreferences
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

    // -------------------------------------------------- fx_food:
    // favourites, recents and the user's own (composite) foods.
    // Persisted as one JSON blob in SharedPreferences via
    // [FoodUserStore] (the MonthlyGoal precedent) — no Room
    // schema change, no migration. The diary model stores kcal
    // only (no protein/macros anywhere), so a user food is a
    // name + kcal per 100 g, nothing invented beyond that.

    /** kcal/100 g for a user food: 1..900 (pure fat is ~900). */
    const val CUSTOM_KCAL_PER100_MIN = 1
    const val CUSTOM_KCAL_PER100_MAX = 900
    const val CUSTOM_NAME_MAX = 60
    const val RECENTS_CAP = 20
    const val FAVOURITES_CAP = 100
    const val CUSTOM_FOODS_CAP = 200

    private const val CUSTOM_SOURCE_PREFIX = "user:"

    /**
     * Stable identity of a list row, for favourites/recents:
     * bundled foods key on their English name (already the
     * sheet's selection id), user foods on their own id, so a
     * user food named like a bundled one never collides.
     */
    fun itemKey(item: FoodCatalogItem): String =
        customIdOf(item)?.let { "custom:$it" } ?: "cat:${item.nameEn}"

    fun isCustomItem(item: FoodCatalogItem): Boolean =
        customIdOf(item) != null

    /** The user-food id encoded in [item]'s source, else null. */
    fun customIdOf(item: FoodCatalogItem): String? {
        if (!item.source.startsWith(CUSTOM_SOURCE_PREFIX)) return null
        val id = item.source.removePrefix(CUSTOM_SOURCE_PREFIX)
            .substringBefore(' ')
        return id.ifBlank { null }
    }

    /**
     * A user food as a list row: one 100 g unit, so the
     * quantity stepper and the custom-grams field both work
     * unchanged ([per100Kcal] reads the source note). The name
     * is shown exactly as typed in both languages.
     */
    fun toCatalogItem(food: UserFood): FoodCatalogItem =
        FoodCatalogItem(
            nameAr = food.name,
            nameEn = food.name,
            units = listOf(
                FoodUnit("١٠٠ جم", "100 g", food.kcalPer100)
            ),
            source = "$CUSTOM_SOURCE_PREFIX${food.id} " +
                "${food.kcalPer100} kcal/100g"
        )

    fun isValidCustomFood(name: String, kcalPer100: Int): Boolean =
        name.trim().isNotEmpty() &&
            name.trim().length <= CUSTOM_NAME_MAX &&
            kcalPer100 in CUSTOM_KCAL_PER100_MIN..CUSTOM_KCAL_PER100_MAX

    /** Star on/off. Newly starred goes first; capped. */
    fun toggleFavourite(
        data: FoodUserData, key: String
    ): FoodUserData = if (key in data.favourites) {
        data.copy(favourites = data.favourites - key)
    } else {
        data.copy(
            favourites = (listOf(key) + data.favourites)
                .take(FAVOURITES_CAP)
        )
    }

    /** Most-recently logged first, de-duplicated, capped. */
    fun recordRecent(
        data: FoodUserData, key: String
    ): FoodUserData = data.copy(
        recents = (listOf(key) + (data.recents - key))
            .take(RECENTS_CAP)
    )

    /**
     * Add a user food, or null when invalid / id already used /
     * the cap is hit — the caller keeps the form open with an
     * error instead of silently dropping the food.
     */
    fun addCustomFood(
        data: FoodUserData, id: String,
        name: String, kcalPer100: Int
    ): FoodUserData? {
        if (id.isBlank() || !isValidCustomFood(name, kcalPer100)) {
            return null
        }
        if (data.customFoods.size >= CUSTOM_FOODS_CAP) return null
        if (data.customFoods.any { it.id == id }) return null
        return data.copy(
            customFoods = data.customFoods + UserFood(
                id = id, name = name.trim(), kcalPer100 = kcalPer100
            )
        )
    }

    /**
     * Delete a user food and purge its key from favourites and
     * recents. Diary entries already logged from it keep their
     * own name/kcal snapshot and are untouched.
     */
    fun deleteCustomFood(
        data: FoodUserData, id: String
    ): FoodUserData {
        val key = "custom:$id"
        return data.copy(
            customFoods = data.customFoods.filterNot { it.id == id },
            favourites = data.favourites - key,
            recents = data.recents - key
        )
    }

    enum class FoodSection { FAVOURITES, RECENT, ALL }

    /**
     * List order for the add-food sheet: favourites first (in
     * starred order), then recents not already favourited
     * (most recent first), then everything else in its given
     * order. Applied to search results too, so a starred food
     * still leads its matches.
     */
    fun ordered(
        items: List<FoodCatalogItem>, data: FoodUserData
    ): List<FoodCatalogItem> {
        val favIndex = data.favourites.withIndex()
            .associate { (i, k) -> k to i }
        val recentIndex = data.recents.withIndex()
            .associate { (i, k) -> k to i }
        fun group(item: FoodCatalogItem): Int = when {
            itemKey(item) in favIndex -> 0
            itemKey(item) in recentIndex -> 1
            else -> 2
        }
        return items.withIndex().sortedWith(
            compareBy(
                { group(it.value) },
                {
                    favIndex[itemKey(it.value)]
                        ?: recentIndex[itemKey(it.value)]
                        ?: Int.MAX_VALUE
                },
                { it.index }
            )
        ).map { it.value }
    }

    /**
     * [ordered] split into headed sections (blank-query
     * browsing). A food appears once: favourited recents live
     * under Favourites only. Empty sections are omitted.
     */
    fun sections(
        items: List<FoodCatalogItem>, data: FoodUserData
    ): List<Pair<FoodSection, List<FoodCatalogItem>>> {
        val sorted = ordered(items, data)
        val favs = sorted.filter { itemKey(it) in data.favourites }
        val recents = sorted.filter {
            itemKey(it) in data.recents &&
                itemKey(it) !in data.favourites
        }
        val rest = sorted.filter {
            itemKey(it) !in data.favourites &&
                itemKey(it) !in data.recents
        }
        return listOf(
            FoodSection.FAVOURITES to favs,
            FoodSection.RECENT to recents,
            FoodSection.ALL to rest
        ).filter { it.second.isNotEmpty() }
    }

    /**
     * Defensive cleanup of decoded data: invalid/duplicate
     * user foods dropped, keys de-duplicated and capped, and
     * favourite/recent keys pointing at a user food that no
     * longer exists purged (bundled keys are kept as-is; the
     * list simply never matches a vanished bundled food).
     */
    fun sanitise(data: FoodUserData): FoodUserData {
        val foods = data.customFoods
            .filter {
                it.id.isNotBlank() &&
                    isValidCustomFood(it.name, it.kcalPer100)
            }
            .distinctBy { it.id }
            .take(CUSTOM_FOODS_CAP)
            .map { it.copy(name = it.name.trim()) }
        val liveCustomKeys = foods.map { "custom:${it.id}" }.toSet()
        fun cleanKeys(keys: List<String>, cap: Int): List<String> =
            keys.filter {
                it.isNotBlank() &&
                    (!it.startsWith("custom:") || it in liveCustomKeys)
            }.distinct().take(cap)
        return FoodUserData(
            favourites = cleanKeys(data.favourites, FAVOURITES_CAP),
            recents = cleanKeys(data.recents, RECENTS_CAP),
            customFoods = foods
        )
    }
}

/** One user-created (composite) food: name + kcal per 100 g. */
@Serializable
data class UserFood(
    val id: String,
    val name: String,
    val kcalPer100: Int
)

/**
 * Everything fx_food persists: starred keys (starred order),
 * recently logged keys (most recent first) and the user's own
 * foods. Keys are [FoodCatalog.itemKey] values.
 */
@Serializable
data class FoodUserData(
    val favourites: List<String> = emptyList(),
    val recents: List<String> = emptyList(),
    val customFoods: List<UserFood> = emptyList()
) {
    val isEmpty: Boolean
        get() = favourites.isEmpty() && recents.isEmpty() &&
            customFoods.isEmpty()
}

/**
 * SharedPreferences JSON store for [FoodUserData] (the
 * MonthlyGoal precedent: app preferences, never Room, so no
 * schema change or migration). A corrupt blob reads as empty
 * rather than crashing the food screen; the bundled list and
 * manual entry keep working either way.
 */
object FoodUserStore {

    const val PREFS_NAME = "mashy_food"
    const val KEY = "fx_food_user_data_v1"

    private val json = Json { ignoreUnknownKeys = true }

    fun encode(data: FoodUserData): String =
        json.encodeToString(FoodUserData.serializer(), data)

    fun decode(raw: String?): FoodUserData {
        if (raw.isNullOrBlank()) return FoodUserData()
        return try {
            FoodCatalog.sanitise(
                json.decodeFromString(FoodUserData.serializer(), raw)
            )
        } catch (_: Exception) {
            FoodUserData()
        }
    }

    fun read(prefs: SharedPreferences): FoodUserData = try {
        decode(prefs.getString(KEY, null))
    } catch (_: ClassCastException) {
        // Hand-edited preference of the wrong type: empty,
        // never a crash in composition.
        FoodUserData()
    }

    /** True when the value actually landed on disk. */
    fun write(prefs: SharedPreferences, data: FoodUserData): Boolean =
        prefs.edit().putString(KEY, encode(data)).commit()

    fun read(context: Context): FoodUserData = read(prefs(context))

    fun write(context: Context, data: FoodUserData): Boolean =
        write(prefs(context), data)

    fun hasData(context: Context): Boolean = !read(context).isEmpty

    /** Account-switch wipe: the next account inherits none of it. */
    fun clear(context: Context) {
        prefs(context).edit().remove(KEY).apply()
    }

    private fun prefs(context: Context): SharedPreferences =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
}
