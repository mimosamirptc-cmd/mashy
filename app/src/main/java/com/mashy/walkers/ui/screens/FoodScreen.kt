package com.mashy.walkers.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.navigation.NavController
import com.mashy.walkers.AppContainer
import com.mashy.walkers.R
import com.mashy.walkers.data.Calories
import com.mashy.walkers.data.Dates
import com.mashy.walkers.data.FoodCatalog
import com.mashy.walkers.data.FoodCatalogItem
import com.mashy.walkers.data.FoodMeal
import com.mashy.walkers.data.FoodSource
import com.mashy.walkers.data.FoodUnit
import com.mashy.walkers.data.FoodUserData
import com.mashy.walkers.data.FoodUserStore
import com.mashy.walkers.ui.design.AppBottomSheet
import com.mashy.walkers.ui.design.BannerTone
import com.mashy.walkers.ui.design.DesignCard
import com.mashy.walkers.ui.design.FitText
import com.mashy.walkers.ui.design.InlineBanner
import com.mashy.walkers.ui.design.LabelChip
import com.mashy.walkers.ui.design.MashyChip
import com.mashy.walkers.ui.design.PrimaryButton
import com.mashy.walkers.ui.design.SecondaryButton
import com.mashy.walkers.ui.design.StateKind
import com.mashy.walkers.ui.design.StateView
import com.mashy.walkers.ui.design.TextButton
import com.mashy.walkers.ui.design.ConfirmSheet as DesignConfirmSheet
import com.mashy.walkers.ui.formatDisplayDate
import com.mashy.walkers.ui.formatDisplayTime
import com.mashy.walkers.ui.formatNum
import com.mashy.walkers.ui.theme.LocalMashyColors
import com.mashy.walkers.ui.theme.MashyRadius
import com.mashy.walkers.ui.theme.MashySpacing
import com.mashy.walkers.ui.toArabicDigits
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.LocalDateTime
import java.util.Locale
import java.util.UUID

data class FoodEntryItem(
    val id: Long,
    val meal: String,
    val name: String,
    val kcal: Int,
    val portionLabel: String,
    val timeMs: Long,
    val source: String
)

data class FoodMealSection(
    val meal: String,
    val entries: List<FoodEntryItem> = emptyList(),
    /** «كرّر وجبة امبارح» shows only when yesterday had this meal. */
    val canRepeatYesterday: Boolean = false
) {
    val totalKcal: Int get() = entries.sumOf { it.kcal }
}

/**
 * P3 «أكلي» (inside صحتي, not a bottom tab): the viewed day's
 * four meals with entries + totals, add from the bundled
 * USDA-sourced list or manually, delete with undo, repeat
 * yesterday's meal, previous-day navigation, and the calories
 * tile / missing-age-sex card on top. Stateless
 * [FoodContent] + thin wrapper on Repository reads.
 */
data class FoodState(
    val arabic: Boolean = false,
    val loaded: Boolean = false,
    val loadError: Boolean = false,
    val date: String = "2026-12-12",
    val isToday: Boolean = true,
    val meals: List<FoodMealSection> = emptyList(),
    val calories: CaloriesUiState = CaloriesUiState(),
    val catalog: List<FoodCatalogItem> = emptyList(),
    val catalogError: Boolean = false,
    /** fx_food: favourites, recents and the user's own foods. */
    val userData: FoodUserData = FoodUserData(),
    val defaultMeal: String = FoodMeal.LUNCH.name,
    val busy: Boolean = false,
    val actionError: Boolean = false,
    val repeatDone: Boolean = false,
    /** Bumped on every successful add: closes the open sheet. */
    val addNonce: Int = 0,
    val undoEntry: FoodEntryItem? = null,
    val undoError: Boolean = false,
    val deletingIds: Set<Long> = emptySet(),
    val ageSexSaving: Boolean = false,
    val ageSexErrorRes: Int? = null,
    val ageSexSaved: Boolean = false,
    val isSample: Boolean = false
) {
    val totalKcalIn: Int get() = meals.sumOf { it.totalKcal }
    val isEmpty: Boolean get() = meals.all { it.entries.isEmpty() }
}

data class FoodCallbacks(
    val onBack: () -> Unit = {},
    val onRetry: () -> Unit = {},
    val onPreviousDay: () -> Unit = {},
    val onNextDay: () -> Unit = {},
    val onAddFood: (
        meal: String, item: FoodCatalogItem,
        unit: FoodUnit, quantity: Double
    ) -> Unit = { _, _, _, _ -> },
    val onAddManual: (meal: String, name: String, kcal: Int) -> Unit =
        { _, _, _ -> },
    val onDeleteEntry: (FoodEntryItem) -> Unit = {},
    val onUndoDelete: () -> Unit = {},
    val onRepeatMeal: (meal: String) -> Unit = {},
    val onSaveAgeSex: (birthYearText: String, sex: String?) -> Unit =
        { _, _ -> },
    /** fx_food: star toggle by [FoodCatalog.itemKey]. */
    val onToggleFavourite: (key: String) -> Unit = {},
    /**
     * fx_food: create a user food; true when saved, so the
     * sheet can select it (false keeps the form + error up).
     */
    val onCreateCustomFood: (
        id: String, name: String, kcalPer100: Int
    ) -> Boolean = { _, _, _ -> false },
    /** fx_food: delete a user food by its id. */
    val onDeleteCustomFood: (id: String) -> Unit = {}
)

internal fun mealNameRes(meal: String): Int = when (meal) {
    FoodMeal.BREAKFAST.name -> R.string.p3_meal_breakfast
    FoodMeal.LUNCH.name -> R.string.p3_meal_lunch
    FoodMeal.DINNER.name -> R.string.p3_meal_dinner
    else -> R.string.p3_meal_snack
}

/** Meal the top «ضيف أكل» button starts on, by Cairo hour. */
internal fun defaultMealForHour(hour: Int): String = when (hour) {
    in 5..10 -> FoodMeal.BREAKFAST.name
    in 11..15 -> FoodMeal.LUNCH.name
    in 16..21 -> FoodMeal.DINNER.name
    else -> FoodMeal.SNACK.name
}

@Composable
fun FoodScreen(navController: NavController) {
    val repository = AppContainer.repository
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val profile by repository.profileFlow().collectAsState(initial = null)
    val arabic = profile?.language == "ar"

    var dateStr by rememberSaveable { mutableStateOf(Dates.today()) }
    // True while the viewed day IS today (not navigated away):
    // at Cairo midnight the screen rolls to the new today
    // instead of silently logging into yesterday at noon.
    var followingToday by rememberSaveable { mutableStateOf(true) }
    val selectedDate = Dates.parse(dateStr)
    val isToday = dateStr == Dates.today()
    val previousDateStr = Dates.addDays(dateStr, -1)

    val entries by remember(dateStr) {
        repository.foodEntriesFlow(dateStr)
    }.collectAsState(initial = null)

    var yesterdayMeals by remember {
        mutableStateOf<Set<String>>(emptySet())
    }
    var stepsForDate by remember { mutableIntStateOf(0) }
    var dayLoaded by remember { mutableStateOf(false) }
    var dayError by remember { mutableStateOf(false) }
    var reloadToken by remember { mutableIntStateOf(0) }

    var catalog by remember {
        mutableStateOf<List<FoodCatalogItem>>(emptyList())
    }
    // fx_food: favourites / recents / own foods, read once from
    // preferences and written back on every change.
    var userData by remember {
        mutableStateOf(FoodUserStore.read(context))
    }
    var catalogLoaded by remember { mutableStateOf(false) }
    var catalogError by remember { mutableStateOf(false) }

    var busy by remember { mutableStateOf(false) }
    var actionError by remember { mutableStateOf(false) }
    var repeatDone by remember { mutableStateOf(false) }
    var addNonce by remember { mutableIntStateOf(0) }
    var undoEntry by remember { mutableStateOf<FoodEntryItem?>(null) }
    var undoError by remember { mutableStateOf(false) }
    var undoNonce by remember { mutableIntStateOf(0) }
    val deletingIds = remember { mutableStateOf(setOf<Long>()) }
    var ageSexSaving by remember { mutableStateOf(false) }
    var ageSexErrorRes by remember { mutableStateOf<Int?>(null) }
    var ageSexSaved by remember { mutableStateOf(false) }
    var nowMs by remember {
        mutableLongStateOf(System.currentTimeMillis())
    }

    // Bundled USDA-sourced list, read once. A failure is an
    // honest banner in the sheet; manual entry still works.
    LaunchedEffect(Unit) {
        try {
            val raw = withContext(Dispatchers.IO) {
                context.assets.open(FoodCatalog.ASSET_NAME)
                    .bufferedReader().use { it.readText() }
            }
            catalog = FoodCatalog.parse(raw)
            catalogError = false
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            catalogError = true
        } finally {
            catalogLoaded = true
        }
    }

    LaunchedEffect(dateStr, reloadToken) {
        try {
            if (isToday) repository.today()
            yesterdayMeals = repository
                .foodEntriesForDate(previousDateStr)
                .map { it.meal }.toSet()
            stepsForDate = repository.daysInRange(dateStr, dateStr)
                .firstOrNull()?.steps?.coerceAtLeast(0) ?: 0
            dayLoaded = true
            dayError = false
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            dayError = true
        }
    }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        nowMs = System.currentTimeMillis()
        reloadToken++
    }
    // Calories-out creeps with the day; refresh once a minute.
    // The reload also re-reads today's steps (they move while
    // the screen is open) and yesterday's meals.
    LaunchedEffect(Unit) {
        while (true) {
            delay(60_000L)
            nowMs = System.currentTimeMillis()
            reloadToken++
        }
    }
    // Cairo midnight rollover while following today (also
    // covers a saveable-restored date from before midnight).
    LaunchedEffect(nowMs) {
        if (followingToday && dateStr != Dates.today()) {
            dateStr = Dates.today()
            undoEntry = null
            repeatDone = false
        }
    }
    // 5 s delete-undo window (water parity).
    LaunchedEffect(undoEntry, undoNonce) {
        if (undoEntry != null) {
            delay(5_000L)
            undoEntry = null
            undoError = false
        }
    }

    fun entryTimeMs(): Long =
        if (isToday) System.currentTimeMillis() else Dates.noonMs(dateStr)

    // fx_food: persist first, then show — a failed write keeps
    // the old state on screen (star does not flip) and raises
    // the action error instead of pretending it saved.
    fun persistUserData(next: FoodUserData): Boolean {
        return if (FoodUserStore.write(context, next)) {
            userData = next
            true
        } else {
            actionError = true
            false
        }
    }

    fun addEntry(
        meal: String, name: String, kcal: Int,
        portionLabel: String, source: String,
        recentKey: String? = null
    ) {
        if (busy) return
        busy = true
        actionError = false
        repeatDone = false
        scope.launch {
            try {
                repository.addFoodEntry(
                    date = dateStr, meal = meal, name = name,
                    kcal = kcal, portionLabel = portionLabel,
                    source = source, timeMs = entryTimeMs()
                )
                // fx_food: only a successful log counts as
                // recent (a failed add must not reorder).
                if (recentKey != null) {
                    persistUserData(
                        FoodCatalog.recordRecent(userData, recentKey)
                    )
                }
                addNonce++
                reloadToken++
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                actionError = true
            } finally {
                busy = false
            }
        }
    }

    val dayEntries = entries.orEmpty()
    val meals = FoodMeal.entries.map { meal ->
        FoodMealSection(
            meal = meal.name,
            entries = dayEntries.filter { it.meal == meal.name }.map {
                FoodEntryItem(
                    id = it.id, meal = it.meal, name = it.name,
                    kcal = it.kcal, portionLabel = it.portionLabel,
                    timeMs = it.time, source = it.source
                )
            },
            canRepeatYesterday = meal.name in yesterdayMeals
        )
    }
    val calories = caloriesUiState(
        Calories.summary(
            kcalIn = dayEntries.sumOf { it.kcal },
            steps = stepsForDate,
            weightKg = profile?.weightKg ?: 0,
            heightCm = profile?.heightCm,
            birthYear = profile?.birthYear,
            sex = profile?.sex,
            nowMs = nowMs,
            fullDay = !isToday,
            referenceYear = selectedDate.year
        )
    )

    FoodContent(
        state = FoodState(
            arabic = arabic,
            loaded = profile != null && entries != null &&
                dayLoaded && catalogLoaded,
            loadError = dayError && !dayLoaded,
            date = dateStr,
            isToday = isToday,
            meals = meals,
            calories = calories,
            catalog = catalog,
            catalogError = catalogError,
            userData = userData,
            defaultMeal = defaultMealForHour(
                LocalDateTime.now(Dates.CAIRO).hour
            ),
            busy = busy,
            actionError = actionError,
            repeatDone = repeatDone,
            addNonce = addNonce,
            undoEntry = undoEntry,
            undoError = undoError,
            deletingIds = deletingIds.value,
            ageSexSaving = ageSexSaving,
            ageSexErrorRes = ageSexErrorRes,
            ageSexSaved = ageSexSaved
        ),
        callbacks = FoodCallbacks(
            onBack = { navController.popBackStack() },
            onRetry = {
                dayError = false
                reloadToken++
            },
            onPreviousDay = {
                dateStr = previousDateStr
                followingToday = false
                repeatDone = false
                actionError = false
                undoEntry = null
            },
            onNextDay = {
                // Never into the future, even from a restored
                // date ahead of a moved-back clock.
                if (dateStr < Dates.today()) {
                    dateStr = Dates.addDays(dateStr, 1)
                    followingToday = dateStr == Dates.today()
                    repeatDone = false
                    actionError = false
                    undoEntry = null
                }
            },
            onAddFood = { meal, item, unit, quantity ->
                val kcal = FoodCatalog.entryKcal(unit.kcal, quantity)
                if (kcal > 0) {
                    addEntry(
                        meal = meal,
                        name = if (arabic) item.nameAr else item.nameEn,
                        kcal = kcal,
                        portionLabel = formatQuantity(quantity, arabic) +
                            " × " +
                            if (arabic) unit.labelAr else unit.labelEn,
                        source = FoodSource.LIST.name,
                        recentKey = FoodCatalog.itemKey(item)
                    )
                }
            },
            onAddManual = { meal, name, kcal ->
                addEntry(
                    meal = meal, name = name, kcal = kcal,
                    portionLabel = "", source = FoodSource.MANUAL.name
                )
            },
            onDeleteEntry = { item ->
                if (item.id !in deletingIds.value) {
                    deletingIds.value += item.id
                    actionError = false
                    scope.launch {
                        try {
                            repository.deleteFoodEntry(item.id)
                            undoEntry = item
                            undoError = false
                            undoNonce++
                            reloadToken++
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            actionError = true
                        } finally {
                            deletingIds.value -= item.id
                        }
                    }
                }
            },
            onUndoDelete = {
                val item = undoEntry
                if (item != null && !busy) {
                    busy = true
                    scope.launch {
                        try {
                            repository.addFoodEntry(
                                date = dateStr, meal = item.meal,
                                name = item.name, kcal = item.kcal,
                                portionLabel = item.portionLabel,
                                source = item.source,
                                timeMs = item.timeMs
                            )
                            undoEntry = null
                            undoError = false
                            reloadToken++
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            // Keep undo offered; restart the window.
                            undoError = true
                            undoNonce++
                        } finally {
                            busy = false
                        }
                    }
                }
            },
            onRepeatMeal = { meal ->
                if (!busy) {
                    busy = true
                    actionError = false
                    repeatDone = false
                    scope.launch {
                        try {
                            val copied = repository.repeatMeal(
                                previousDateStr, dateStr, meal
                            )
                            repeatDone = copied > 0
                            reloadToken++
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            actionError = true
                        } finally {
                            busy = false
                        }
                    }
                }
            },
            onSaveAgeSex = { birthYearText, sex ->
                val year = normaliseFoodDigits(birthYearText)
                    .toIntOrNull()
                when {
                    year == null || sex == null ->
                        ageSexErrorRes = R.string.p3_age_sex_required
                    !Calories.isValidBirthYear(
                        year, Dates.todayLocalDate().year
                    ) -> ageSexErrorRes = if (
                        Calories.isUnderMinAge(
                            year, Dates.todayLocalDate().year
                        )
                    ) {
                        R.string.p3_birth_year_under_13
                    } else {
                        R.string.p3_birth_year_invalid
                    }
                    !ageSexSaving -> {
                        ageSexErrorRes = null
                        ageSexSaved = false
                        ageSexSaving = true
                        scope.launch {
                            try {
                                repository.updateBirthYearSex(year, sex)
                                ageSexSaved = true
                            } catch (e: CancellationException) {
                                throw e
                            } catch (_: Exception) {
                                ageSexErrorRes = R.string.p3_action_error
                            } finally {
                                ageSexSaving = false
                            }
                        }
                    }
                }
            },
            onToggleFavourite = { key ->
                persistUserData(
                    FoodCatalog.toggleFavourite(userData, key)
                )
            },
            onCreateCustomFood = { id, name, kcalPer100 ->
                val next = FoodCatalog.addCustomFood(
                    userData, id, name, kcalPer100
                )
                next != null && persistUserData(next)
            },
            onDeleteCustomFood = { id ->
                persistUserData(
                    FoodCatalog.deleteCustomFood(userData, id)
                )
            }
        )
    )
}

@Composable
fun FoodContent(
    state: FoodState,
    callbacks: FoodCallbacks = FoodCallbacks()
) {
    val colors = LocalMashyColors.current
    val arabic = state.arabic
    var addSheetMeal by rememberSaveable { mutableStateOf<String?>(null) }
    var manualSheetMeal by rememberSaveable {
        mutableStateOf<String?>(null)
    }
    var deleteItem by remember { mutableStateOf<FoodEntryItem?>(null) }
    // A successful add closes whichever sheet was open; a failed
    // one leaves it open under the error banner.
    LaunchedEffect(state.addNonce) {
        if (state.addNonce > 0) {
            addSheetMeal = null
            manualSheetMeal = null
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.background)
            .verticalScroll(rememberScrollState())
            .padding(MashySpacing.screenMargin),
        verticalArrangement = Arrangement.spacedBy(MashySpacing.cardGap)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = callbacks.onBack) {
                Icon(
                    Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = stringResource(R.string.back),
                    tint = colors.onSurface
                )
            }
            FitText(
                text = stringResource(R.string.p3_food_title),
                style = MaterialTheme.typography.headlineMedium,
                color = colors.onSurface,
                modifier = Modifier.weight(1f)
            )
            if (state.isSample) {
                LabelChip(stringResource(R.string.design_catalog_example))
            }
        }

        when {
            state.loadError -> StateView(
                kind = StateKind.ERROR,
                title = stringResource(R.string.common_error),
                actionLabel = stringResource(R.string.common_retry),
                onAction = callbacks.onRetry
            )
            !state.loaded -> StateView(
                kind = StateKind.LOADING,
                title = stringResource(R.string.common_loading)
            )
            else -> {
                // Date navigation: previous days, never the future.
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = callbacks.onPreviousDay) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(
                                R.string.p3_prev_day
                            ),
                            tint = colors.onSurface
                        )
                    }
                    Column(
                        modifier = Modifier.weight(1f),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        FitText(
                            text = formatDisplayDate(state.date, arabic),
                            style = MaterialTheme.typography.titleMedium,
                            color = colors.onSurface,
                            minScale = 0.6f
                        )
                        if (state.isToday) {
                            FitText(
                                text = stringResource(
                                    R.string.p3_today_label
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.onSurfaceVariant
                            )
                        }
                    }
                    IconButton(
                        onClick = callbacks.onNextDay,
                        enabled = !state.isToday
                    ) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowForward,
                            contentDescription = stringResource(
                                R.string.p3_next_day
                            ),
                            tint = if (state.isToday) {
                                colors.onSurfaceVariant
                            } else {
                                colors.onSurface
                            }
                        )
                    }
                }

                if (state.calories.missingAgeSex) {
                    MissingAgeSexCard(state, callbacks)
                } else {
                    CaloriesTileContent(
                        state = state.calories,
                        arabic = arabic
                    )
                }
                if (state.ageSexSaved) {
                    InlineBanner(
                        stringResource(R.string.p3_age_sex_saved)
                    )
                }
                if (state.actionError) {
                    InlineBanner(
                        stringResource(R.string.p3_action_error),
                        tone = BannerTone.ERROR
                    )
                }
                if (state.repeatDone) {
                    InlineBanner(
                        stringResource(R.string.p3_repeat_done)
                    )
                }
                state.undoEntry?.let { item ->
                    DesignCard {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            FitText(
                                text = stringResource(
                                    R.string.p3_deleted_fmt, item.name
                                ),
                                style = MaterialTheme.typography.bodyLarge,
                                color = colors.onSurface,
                                modifier = Modifier.weight(1f),
                                minScale = 0.6f
                            )
                            TextButton(
                                text = stringResource(R.string.today_undo),
                                onClick = callbacks.onUndoDelete,
                                enabled = !state.busy
                            )
                        }
                    }
                }
                if (state.undoError) {
                    InlineBanner(
                        stringResource(R.string.p3_action_error),
                        tone = BannerTone.ERROR
                    )
                }

                PrimaryButton(
                    text = stringResource(R.string.p3_add_food),
                    onClick = { addSheetMeal = state.defaultMeal },
                    enabled = !state.busy
                )

                if (state.isEmpty) {
                    DesignCard {
                        FitText(
                            text = stringResource(
                                R.string.p3_food_empty_title
                            ),
                            style = MaterialTheme.typography.titleMedium,
                            color = colors.onSurface
                        )
                        Spacer(Modifier.height(MashySpacing.xs))
                        Text(
                            text = stringResource(
                                R.string.p3_food_empty_body
                            ),
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.onSurfaceVariant
                        )
                    }
                }

                for (section in state.meals) {
                    MealSectionCard(
                        section = section,
                        arabic = arabic,
                        busy = state.busy,
                        deletingIds = state.deletingIds,
                        onAdd = { addSheetMeal = section.meal },
                        onRepeat = {
                            callbacks.onRepeatMeal(section.meal)
                        },
                        onDelete = { deleteItem = it }
                    )
                }

                Text(
                    text = stringResource(R.string.p3_source_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant
                )
            }
        }
    }

    addSheetMeal?.let { meal ->
        // B11: fully expanded — search, results, quantity/custom
        // grams and Add are reachable without dragging up first.
        AppBottomSheet(
            onDismiss = { addSheetMeal = null },
            skipPartiallyExpanded = true
        ) {
            AddFoodSheetContent(
                arabic = arabic,
                catalog = state.catalog,
                catalogError = state.catalogError,
                initialMeal = meal,
                busy = state.busy,
                isSample = state.isSample,
                onAdd = callbacks.onAddFood,
                userData = state.userData,
                onToggleFavourite = callbacks.onToggleFavourite,
                onCreateCustomFood = callbacks.onCreateCustomFood,
                onDeleteCustomFood = callbacks.onDeleteCustomFood,
                onManualClick = { selectedMeal ->
                    // Carry the meal chosen in the sheet, not
                    // the one the sheet was opened with.
                    manualSheetMeal = selectedMeal
                    addSheetMeal = null
                }
            )
        }
    }
    manualSheetMeal?.let { meal ->
        AppBottomSheet(
            onDismiss = { manualSheetMeal = null },
            skipPartiallyExpanded = true
        ) {
            ManualEntrySheetContent(
                arabic = arabic,
                initialMeal = meal,
                busy = state.busy,
                isSample = state.isSample,
                onAddManual = callbacks.onAddManual,
                onBackToList = { selectedMeal ->
                    addSheetMeal = selectedMeal
                    manualSheetMeal = null
                }
            )
        }
    }
    deleteItem?.let { item ->
        DesignConfirmSheet(
            title = stringResource(R.string.p3_delete_entry_title),
            body = stringResource(R.string.p3_delete_entry_body),
            confirmLabel = stringResource(R.string.common_delete),
            cancelLabel = stringResource(R.string.common_cancel),
            destructive = true,
            onConfirm = {
                callbacks.onDeleteEntry(item)
                deleteItem = null
            },
            onDismiss = { deleteItem = null }
        )
    }
}

/** The one-time age/sex card inside أكلي: shown instead of
 * calorie numbers until both are given, never guessed. */
@Composable
private fun MissingAgeSexCard(
    state: FoodState,
    callbacks: FoodCallbacks
) {
    val colors = LocalMashyColors.current
    var birthYearText by rememberSaveable { mutableStateOf("") }
    var sex by rememberSaveable { mutableStateOf<String?>(null) }
    DesignCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            FitText(
                text = stringResource(R.string.p3_calories_title),
                style = MaterialTheme.typography.titleMedium,
                color = colors.onSurfaceVariant,
                modifier = Modifier.weight(1f)
            )
            if (state.isSample) {
                LabelChip(stringResource(R.string.design_catalog_example))
            }
        }
        Spacer(Modifier.height(MashySpacing.m))
        Text(
            text = stringResource(R.string.p3_missing_age_sex),
            style = MaterialTheme.typography.bodyLarge,
            color = colors.onSurface
        )
        Spacer(Modifier.height(MashySpacing.xs))
        Text(
            text = stringResource(R.string.p3_age_sex_note),
            style = MaterialTheme.typography.bodyMedium,
            color = colors.onSurfaceVariant
        )
        Spacer(Modifier.height(MashySpacing.m))
        AgeSexFormContent(
            birthYearText = birthYearText,
            sex = sex,
            onBirthYearChange = { birthYearText = it },
            onSexChange = { sex = it },
            errorRes = state.ageSexErrorRes,
            onSave = { callbacks.onSaveAgeSex(birthYearText, sex) },
            saving = state.ageSexSaving
        )
    }
}

@Composable
private fun MealSectionCard(
    section: FoodMealSection,
    arabic: Boolean,
    busy: Boolean,
    deletingIds: Set<Long>,
    onAdd: () -> Unit,
    onRepeat: () -> Unit,
    onDelete: (FoodEntryItem) -> Unit
) {
    val colors = LocalMashyColors.current
    DesignCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            FitText(
                text = stringResource(mealNameRes(section.meal)),
                style = MaterialTheme.typography.titleMedium,
                color = colors.onSurface,
                modifier = Modifier.weight(1f)
            )
            FitText(
                text = stringResource(
                    R.string.p3_meal_total_fmt,
                    formatNum(section.totalKcal, arabic)
                ),
                style = MaterialTheme.typography.titleMedium,
                color = if (section.totalKcal > 0) {
                    colors.metricCalories
                } else {
                    colors.onSurfaceVariant
                }
            )
        }
        Spacer(Modifier.height(MashySpacing.s))
        if (section.entries.isEmpty()) {
            FitText(
                text = stringResource(R.string.p3_meal_empty),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.onSurfaceVariant
            )
        } else {
            section.entries.forEachIndexed { index, item ->
                if (index > 0) {
                    HorizontalDivider(color = colors.outlineVariant)
                }
                FoodEntryRow(
                    item = item,
                    arabic = arabic,
                    isDeleting = item.id in deletingIds,
                    onDelete = { onDelete(item) }
                )
            }
        }
        Spacer(Modifier.height(MashySpacing.s))
        Row(
            horizontalArrangement = Arrangement.spacedBy(MashySpacing.s),
            verticalAlignment = Alignment.CenterVertically
        ) {
            TextButton(
                text = stringResource(R.string.p3_add_short),
                onClick = onAdd,
                enabled = !busy
            )
            if (section.canRepeatYesterday) {
                TextButton(
                    text = stringResource(R.string.p3_repeat_yesterday),
                    onClick = onRepeat,
                    enabled = !busy
                )
            }
        }
    }
}

@Composable
private fun FoodEntryRow(
    item: FoodEntryItem,
    arabic: Boolean,
    isDeleting: Boolean,
    onDelete: () -> Unit
) {
    val colors = LocalMashyColors.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            FitText(
                text = item.name,
                style = MaterialTheme.typography.bodyLarge,
                color = colors.onSurface,
                minScale = 0.6f
            )
            val portion = item.portionLabel.ifBlank {
                stringResource(R.string.p3_manual_portion)
            }
            FitText(
                text = if (item.timeMs > 0) {
                    portion + " · " + formatDisplayTime(
                        Dates.timeOfDay(item.timeMs), arabic
                    )
                } else {
                    portion
                },
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant,
                minScale = 0.6f
            )
        }
        Spacer(Modifier.width(MashySpacing.s))
        FitText(
            text = stringResource(
                R.string.p3_kcal_fmt, formatNum(item.kcal, arabic)
            ),
            style = MaterialTheme.typography.titleMedium,
            color = colors.metricCalories
        )
        IconButton(onClick = onDelete, enabled = !isDeleting) {
            Icon(
                Icons.Filled.Delete,
                contentDescription = stringResource(
                    R.string.common_delete
                ),
                tint = colors.onSurfaceVariant
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun MealChips(
    selectedMeal: String,
    onSelect: (String) -> Unit
) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(MashySpacing.s)) {
        for (meal in FoodMeal.entries) {
            MashyChip(
                label = stringResource(mealNameRes(meal.name)),
                selected = selectedMeal == meal.name,
                onClick = { onSelect(meal.name) }
            )
        }
    }
}

/**
 * Add-food sheet body (search → unit → quantity), stateless
 * enough to screenshot inside a card like ConfirmSheetContent.
 * The production sheet and the sample render this exact body.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AddFoodSheetContent(
    arabic: Boolean,
    catalog: List<FoodCatalogItem>,
    catalogError: Boolean,
    initialMeal: String,
    busy: Boolean,
    isSample: Boolean = false,
    initialQuery: String = "",
    initialSelected: FoodCatalogItem? = null,
    /** fx_food: favourites/recents/own foods + their actions. */
    userData: FoodUserData = FoodUserData(),
    onToggleFavourite: (key: String) -> Unit = {},
    onCreateCustomFood: (
        id: String, name: String, kcalPer100: Int
    ) -> Boolean = { _, _, _ -> false },
    onDeleteCustomFood: (id: String) -> Unit = {},
    onAdd: (
        meal: String, item: FoodCatalogItem,
        unit: FoodUnit, quantity: Double
    ) -> Unit,
    onManualClick: (meal: String) -> Unit
) {
    val colors = LocalMashyColors.current
    var meal by rememberSaveable { mutableStateOf(initialMeal) }
    var query by rememberSaveable { mutableStateOf(initialQuery) }
    var selectedKey by rememberSaveable {
        mutableStateOf(initialSelected?.let { FoodCatalog.itemKey(it) })
    }
    // fx_food: create-own-food form + delete confirmation.
    var createOpen by rememberSaveable { mutableStateOf(false) }
    var createName by rememberSaveable { mutableStateOf("") }
    var createKcalText by rememberSaveable { mutableStateOf("") }
    var createErrorRes by rememberSaveable {
        mutableStateOf<Int?>(null)
    }
    var pendingDeleteKey by rememberSaveable {
        mutableStateOf<String?>(null)
    }
    var unitIndex by rememberSaveable { mutableIntStateOf(0) }
    var quantity by rememberSaveable { mutableStateOf(1f) }
    var customGramsMode by rememberSaveable { mutableStateOf(false) }
    var customGramsText by rememberSaveable { mutableStateOf("") }
    // fx_food: the user's own foods join the bundled list
    // (searchable the same way); favourites lead, then
    // recents, then the rest. No result cap: a cap silently
    // hid every food past it from browsing (only search
    // could reach them).
    val allItems = remember(catalog, userData.customFoods) {
        userData.customFoods.map { FoodCatalog.toCatalogItem(it) } +
            catalog
    }
    val results = remember(allItems, query, userData) {
        FoodCatalog.ordered(
            FoodCatalog.search(allItems, query), userData
        )
    }
    // Headed sections only while browsing (blank query);
    // search results stay one ordered list.
    val sections = remember(results, query, userData) {
        if (query.isBlank()) {
            FoodCatalog.sections(results, userData)
        } else {
            listOf(FoodCatalog.FoodSection.ALL to results)
        }
    }
    val showSectionHeaders = query.isBlank() &&
        sections.any { it.first != FoodCatalog.FoodSection.ALL }
    val selected = allItems.firstOrNull {
        FoodCatalog.itemKey(it) == selectedKey
    }
    val unit = selected?.let { item ->
        item.units.getOrNull(
            unitIndex.coerceIn(0, item.units.lastIndex)
        )
    }
    // Quantity cap: 20, but never so much that the total
    // passes the 5000 entry cap — entryKcal's clamp must not
    // silently turn 20 x 655 into a logged 5000.
    val maxQuantity = unit?.let {
        minOf(
            20f,
            ((FoodCatalog.MANUAL_KCAL_MAX.toDouble() / it.kcal) * 2)
                .toInt() / 2f
        ).coerceAtLeast(0.5f)
    } ?: 20f
    val effectiveQuantity = quantity.coerceAtMost(maxQuantity)

    // B11: the whole sheet body scrolls (and pads for the
    // keyboard) so the selected food, custom-grams field and
    // Add button stay reachable at full expansion; the custom
    // grams state itself is unchanged (rememberSaveable above).
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .imePadding()
            .verticalScroll(rememberScrollState())
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            FitText(
                text = stringResource(R.string.p3_add_food),
                style = MaterialTheme.typography.headlineMedium,
                color = colors.onSurface,
                modifier = Modifier.weight(1f)
            )
            if (isSample) {
                LabelChip(stringResource(R.string.design_catalog_example))
            }
        }
        Spacer(Modifier.height(MashySpacing.m))
        FitText(
            text = stringResource(R.string.p3_meal_label),
            style = MaterialTheme.typography.bodyMedium,
            color = colors.onSurfaceVariant
        )
        Spacer(Modifier.height(MashySpacing.s))
        MealChips(selectedMeal = meal, onSelect = { meal = it })
        Spacer(Modifier.height(MashySpacing.m))
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            placeholder = {
                FitText(
                    text = stringResource(R.string.p3_search_hint),
                    style = MaterialTheme.typography.bodyMedium,
                    minScale = 0.6f
                )
            },
            singleLine = true,
            keyboardOptions = KeyboardOptions(
                imeAction = ImeAction.Search
            ),
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(MashySpacing.m))
        if (catalogError) {
            // Bundled list failed; the user's own foods below
            // (and manual entry) still work.
            InlineBanner(
                stringResource(R.string.p3_catalog_error),
                tone = BannerTone.ERROR
            )
            Spacer(Modifier.height(MashySpacing.m))
        }
        if (results.isEmpty()) {
            if (!catalogError) {
                FitText(
                    text = stringResource(R.string.p3_no_results),
                    style = MaterialTheme.typography.bodyLarge,
                    color = colors.onSurfaceVariant
                )
                Spacer(Modifier.height(MashySpacing.m))
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 300.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                for ((section, sectionItems) in sections) {
                    if (showSectionHeaders) {
                        FitText(
                            text = stringResource(
                                when (section) {
                                    FoodCatalog.FoodSection.FAVOURITES ->
                                        R.string.fx_food_favourites
                                    FoodCatalog.FoodSection.RECENT ->
                                        R.string.fx_food_recent
                                    FoodCatalog.FoodSection.ALL ->
                                        R.string.fx_food_all
                                }
                            ),
                            style = MaterialTheme.typography.titleSmall,
                            color = colors.onSurfaceVariant,
                            modifier = Modifier.padding(
                                horizontal = MashySpacing.m,
                                vertical = MashySpacing.xs
                            )
                        )
                    }
                    for (item in sectionItems) {
                        val key = FoodCatalog.itemKey(item)
                        FxFoodRow(
                            item = item,
                            arabic = arabic,
                            isSelected = key == selectedKey,
                            isFavourite =
                                key in userData.favourites,
                            onSelect = {
                                selectedKey = key
                                unitIndex = 0
                                quantity = 1f
                                customGramsMode = false
                                customGramsText = ""
                            },
                            onToggleFavourite = {
                                onToggleFavourite(key)
                            },
                            onDeleteCustom = {
                                pendingDeleteKey = key
                            }
                        )
                    }
                }
            }
            Spacer(Modifier.height(MashySpacing.m))
        }

        if (selected != null && unit != null) {
            FitText(
                text = if (arabic) selected.nameAr else selected.nameEn,
                style = MaterialTheme.typography.titleMedium.copy(
                    fontWeight = FontWeight.Bold
                ),
                color = colors.onSurface,
                minScale = 0.6f
            )
            Spacer(Modifier.height(MashySpacing.s))
            FitText(
                text = stringResource(R.string.p3_unit),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.onSurfaceVariant
            )
            Spacer(Modifier.height(MashySpacing.s))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(
                    MashySpacing.s
                )
            ) {
                selected.units.forEachIndexed { index, option ->
                    MashyChip(
                        label = (if (arabic) {
                            option.labelAr
                        } else {
                            option.labelEn
                        }) + " · " + formatNum(option.kcal, arabic),
                        selected = !customGramsMode && index == unitIndex,
                        onClick = { unitIndex = index; customGramsMode = false }
                    )
                }
                MashyChip(
                    label = stringResource(R.string.p3_custom_grams),
                    selected = customGramsMode,
                    onClick = { customGramsMode = true }
                )
            }
            Spacer(Modifier.height(MashySpacing.m))
            if (customGramsMode) {
                val grams = normaliseFoodDigits(customGramsText).toIntOrNull()
                val gramsValid = grams != null && FoodCatalog.isValidCustomGrams(grams)
                OutlinedTextField(
                    value = customGramsText,
                    onValueChange = { customGramsText = it.filter { c -> isFoodDigit(c) }.take(4) },
                    label = { FitText(text = stringResource(R.string.p3_custom_grams_label), style = MaterialTheme.typography.bodyMedium, minScale = 0.6f) },
                    placeholder = { FitText(text = stringResource(R.string.p3_custom_grams_hint), style = MaterialTheme.typography.bodyMedium, minScale = 0.6f) },
                    singleLine = true,
                    isError = customGramsText.isNotEmpty() && !gramsValid,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Number,
                        imeAction = ImeAction.Done
                    ),
                    keyboardActions = KeyboardActions(
                        onDone = {
                            if (!busy && gramsValid) {
                                val g = grams!!
                                val kcal = FoodCatalog.customGramsKcal(selected, g)
                                onAdd(meal, selected, FoodUnit(labelAr = formatNum(g, true) + " جم", labelEn = "$g g", kcal = kcal), 1.0)
                            }
                        }
                    ),
                    modifier = Modifier.fillMaxWidth()
                )
                if (customGramsText.isNotEmpty() && !gramsValid) {
                    Spacer(Modifier.height(MashySpacing.s))
                    Text(text = stringResource(R.string.p3_custom_grams_error), style = MaterialTheme.typography.bodyMedium, color = colors.error)
                }
                Spacer(Modifier.height(MashySpacing.m))
                FitText(
                    text = stringResource(R.string.p3_total_kcal_fmt, formatNum(if (gramsValid) FoodCatalog.customGramsKcal(selected, grams!!) else 0, arabic)),
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.metricCalories
                )
                Spacer(Modifier.height(MashySpacing.m))
                PrimaryButton(
                    text = stringResource(R.string.p3_add_short),
                    onClick = {
                        val g = grams!!
                        val kcal = FoodCatalog.customGramsKcal(selected, g)
                        onAdd(meal, selected, FoodUnit(labelAr = formatNum(g, true) + " جم", labelEn = "$g g", kcal = kcal), 1.0)
                    },
                    enabled = !busy && gramsValid,
                    loading = busy
                )
            } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                FitText(
                    text = stringResource(R.string.p3_quantity),
                    style = MaterialTheme.typography.bodyLarge,
                    color = colors.onSurface,
                    modifier = Modifier.weight(1f)
                )
                IconButton(
                    onClick = {
                        quantity = (effectiveQuantity - 0.5f)
                            .coerceAtLeast(0.5f)
                    },
                    enabled = effectiveQuantity > 0.5f
                ) {
                    Icon(
                        Icons.Filled.Remove,
                        contentDescription = stringResource(
                            R.string.p3_quantity
                        ),
                        tint = colors.onSurface
                    )
                }
                FitText(
                    text = formatQuantity(
                        effectiveQuantity.toDouble(), arabic
                    ),
                    style = MaterialTheme.typography.titleLarge.copy(
                        fontWeight = FontWeight.Bold
                    ),
                    color = colors.onSurface
                )
                IconButton(
                    onClick = {
                        quantity = (effectiveQuantity + 0.5f)
                            .coerceAtMost(maxQuantity)
                    },
                    enabled = effectiveQuantity < maxQuantity
                ) {
                    Icon(
                        Icons.Filled.Add,
                        contentDescription = stringResource(
                            R.string.p3_quantity
                        ),
                        tint = colors.onSurface
                    )
                }
            }
            FitText(
                text = stringResource(
                    R.string.p3_total_kcal_fmt,
                    formatNum(
                        FoodCatalog.entryKcal(
                            unit.kcal, effectiveQuantity.toDouble()
                        ),
                        arabic
                    )
                ),
                style = MaterialTheme.typography.titleMedium,
                color = colors.metricCalories
            )
            Spacer(Modifier.height(MashySpacing.m))
            PrimaryButton(
                text = stringResource(R.string.p3_add_short),
                onClick = {
                    onAdd(
                        meal, selected, unit,
                        effectiveQuantity.toDouble()
                    )
                },
                enabled = !busy,
                loading = busy
            )
            }
        } else if (results.isNotEmpty()) {
            FitText(
                text = stringResource(R.string.p3_choose_food),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.onSurfaceVariant
            )
            Spacer(Modifier.height(MashySpacing.m))
        }
        SecondaryButton(
            text = stringResource(R.string.p3_manual_entry),
            onClick = { onManualClick(meal) },
            enabled = !busy
        )
        Spacer(Modifier.height(MashySpacing.s))
        // fx_food: create a composite food of your own
        // (name + kcal per 100 g), saved into the list above.
        SecondaryButton(
            text = stringResource(R.string.fx_food_create_own),
            onClick = {
                createOpen = !createOpen
                createErrorRes = null
            },
            enabled = !busy
        )
        if (createOpen) {
            Spacer(Modifier.height(MashySpacing.m))
            OutlinedTextField(
                value = createName,
                onValueChange = {
                    createName = it
                    createErrorRes = null
                },
                label = {
                    FitText(
                        text = stringResource(
                            R.string.fx_food_create_name_label
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                        minScale = 0.6f
                    )
                },
                placeholder = {
                    FitText(
                        text = stringResource(
                            R.string.fx_food_create_name_hint
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                        minScale = 0.6f
                    )
                },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(MashySpacing.m))
            OutlinedTextField(
                value = createKcalText,
                onValueChange = {
                    // 4 digits so 1000 shows the 1..900 error
                    // instead of silently truncating to 100.
                    createKcalText = it.filter { c -> isFoodDigit(c) }
                        .take(4)
                    createErrorRes = null
                },
                label = {
                    FitText(
                        text = stringResource(
                            R.string.fx_food_create_kcal_label
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                        minScale = 0.6f
                    )
                },
                placeholder = {
                    FitText(
                        text = stringResource(
                            R.string.fx_food_create_kcal_hint
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                        minScale = 0.6f
                    )
                },
                singleLine = true,
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Number,
                    imeAction = ImeAction.Done
                ),
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(MashySpacing.s))
            Text(
                text = stringResource(R.string.fx_food_create_note),
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant
            )
            createErrorRes?.let { res ->
                Spacer(Modifier.height(MashySpacing.s))
                InlineBanner(
                    text = stringResource(res),
                    tone = BannerTone.ERROR
                )
            }
            Spacer(Modifier.height(MashySpacing.m))
            PrimaryButton(
                text = stringResource(R.string.fx_food_create_save),
                onClick = {
                    val kcalPer100 = normaliseFoodDigits(createKcalText)
                        .toIntOrNull()
                    when {
                        createName.trim().isEmpty() ||
                            createName.trim().length >
                            FoodCatalog.CUSTOM_NAME_MAX ->
                            createErrorRes =
                                R.string.fx_food_create_name_error
                        kcalPer100 == null ||
                            !FoodCatalog.isValidCustomFood(
                                createName, kcalPer100
                            ) -> createErrorRes =
                            R.string.fx_food_create_kcal_error
                        else -> {
                            val id = UUID.randomUUID().toString()
                            if (onCreateCustomFood(
                                    id, createName.trim(), kcalPer100
                                )
                            ) {
                                // Straight into use: selected,
                                // custom-grams ready, list reset
                                // so the new food is visible.
                                selectedKey = "custom:$id"
                                unitIndex = 0
                                quantity = 1f
                                customGramsMode = true
                                customGramsText = ""
                                query = ""
                                createOpen = false
                                createName = ""
                                createKcalText = ""
                                createErrorRes = null
                            } else {
                                createErrorRes =
                                    R.string.fx_food_create_save_error
                            }
                        }
                    }
                },
                enabled = !busy
            )
        }
        Spacer(Modifier.height(MashySpacing.s))
        Text(
            text = stringResource(R.string.p3_source_note),
            style = MaterialTheme.typography.bodySmall,
            color = colors.onSurfaceVariant
        )
    }
    // fx_food: deleting a user food asks first; logged meals
    // keep their snapshot either way.
    pendingDeleteKey?.let { key ->
        DesignConfirmSheet(
            title = stringResource(
                R.string.fx_food_delete_custom_title
            ),
            body = stringResource(
                R.string.fx_food_delete_custom_body
            ),
            confirmLabel = stringResource(R.string.common_delete),
            cancelLabel = stringResource(R.string.common_cancel),
            destructive = true,
            onConfirm = {
                key.removePrefix("custom:").let { id ->
                    onDeleteCustomFood(id)
                }
                if (selectedKey == key) selectedKey = null
                pendingDeleteKey = null
            },
            onDismiss = { pendingDeleteKey = null }
        )
    }
}

/**
 * fx_food: one add-food list row — star toggle, name (with a
 * «أكلتي» chip on the user's own foods), first-unit kcal, and
 * a delete button on user foods only.
 */
@Composable
private fun FxFoodRow(
    item: FoodCatalogItem,
    arabic: Boolean,
    isSelected: Boolean,
    isFavourite: Boolean,
    onSelect: () -> Unit,
    onToggleFavourite: () -> Unit,
    onDeleteCustom: () -> Unit
) {
    val colors = LocalMashyColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(MashyRadius.button))
            .background(
                if (isSelected) {
                    colors.surfaceContainer
                } else {
                    colors.surface
                }
            )
            .clickable { onSelect() }
            .padding(horizontal = MashySpacing.xs)
            .heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconButton(onClick = onToggleFavourite) {
            Icon(
                if (isFavourite) {
                    Icons.Filled.Star
                } else {
                    Icons.Filled.StarBorder
                },
                contentDescription = stringResource(
                    if (isFavourite) {
                        R.string.fx_food_star_remove
                    } else {
                        R.string.fx_food_star_add
                    }
                ),
                tint = if (isFavourite) {
                    colors.metricCalories
                } else {
                    colors.onSurfaceVariant
                }
            )
        }
        FitText(
            text = if (arabic) item.nameAr else item.nameEn,
            style = MaterialTheme.typography.bodyLarge,
            color = colors.onSurface,
            modifier = Modifier.weight(1f),
            minScale = 0.6f
        )
        if (FoodCatalog.isCustomItem(item)) {
            LabelChip(stringResource(R.string.fx_food_my_food))
            Spacer(Modifier.width(MashySpacing.xs))
        }
        FitText(
            text = stringResource(
                R.string.p3_kcal_fmt,
                formatNum(item.units.first().kcal, arabic)
            ),
            style = MaterialTheme.typography.bodyMedium,
            color = colors.onSurfaceVariant
        )
        if (FoodCatalog.isCustomItem(item)) {
            IconButton(onClick = onDeleteCustom) {
                Icon(
                    Icons.Filled.Delete,
                    contentDescription = stringResource(
                        R.string.fx_food_delete_custom
                    ),
                    tint = colors.onSurfaceVariant
                )
            }
        }
    }
}

/** Manual-entry sheet body: name + kcal 1..5000, validated
 * here for the message and again in the Repository. */
@Composable
fun ManualEntrySheetContent(
    arabic: Boolean,
    initialMeal: String,
    busy: Boolean,
    isSample: Boolean = false,
    initialName: String = "",
    initialKcalText: String = "",
    onAddManual: (meal: String, name: String, kcal: Int) -> Unit,
    onBackToList: (meal: String) -> Unit
) {
    val colors = LocalMashyColors.current
    var meal by rememberSaveable { mutableStateOf(initialMeal) }
    var name by rememberSaveable { mutableStateOf(initialName) }
    var kcalText by rememberSaveable { mutableStateOf(initialKcalText) }
    var errorRes by rememberSaveable { mutableStateOf<Int?>(null) }

    fun submitManual() {
        val kcal = normaliseFoodDigits(kcalText).toIntOrNull()
        when {
            name.isBlank() -> errorRes = R.string.p3_manual_name_error
            kcal == null || !FoodCatalog.isValidManual(name, kcal) ->
                errorRes = R.string.p3_manual_kcal_error
            else -> onAddManual(meal, name.trim(), kcal)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .imePadding()
            .verticalScroll(rememberScrollState())
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            FitText(
                text = stringResource(R.string.p3_manual_title),
                style = MaterialTheme.typography.headlineMedium,
                color = colors.onSurface,
                modifier = Modifier.weight(1f)
            )
            if (isSample) {
                LabelChip(stringResource(R.string.design_catalog_example))
            }
        }
        Spacer(Modifier.height(MashySpacing.m))
        FitText(
            text = stringResource(R.string.p3_meal_label),
            style = MaterialTheme.typography.bodyMedium,
            color = colors.onSurfaceVariant
        )
        Spacer(Modifier.height(MashySpacing.s))
        MealChips(selectedMeal = meal, onSelect = { meal = it })
        Spacer(Modifier.height(MashySpacing.m))
        OutlinedTextField(
            value = name,
            onValueChange = {
                name = it
                errorRes = null
            },
            label = {
                FitText(
                    text = stringResource(R.string.p3_manual_name_label),
                    style = MaterialTheme.typography.bodyMedium
                )
            },
            placeholder = {
                FitText(
                    text = stringResource(R.string.p3_manual_name_hint),
                    style = MaterialTheme.typography.bodyMedium,
                    minScale = 0.6f
                )
            },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(MashySpacing.m))
        OutlinedTextField(
            value = kcalText,
            onValueChange = {
                // 5 digits so 10000 shows the 1..5000 error
                // instead of silently truncating to 1000.
                kcalText = it.filter { c -> isFoodDigit(c) }.take(5)
                errorRes = null
            },
            label = {
                FitText(
                    text = stringResource(R.string.p3_manual_kcal_label),
                    style = MaterialTheme.typography.bodyMedium
                )
            },
            placeholder = {
                FitText(
                    text = stringResource(R.string.p3_manual_kcal_hint),
                    style = MaterialTheme.typography.bodyMedium
                )
            },
            singleLine = true,
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Number,
                imeAction = ImeAction.Done
            ),
            keyboardActions = KeyboardActions(
                onDone = { if (!busy) submitManual() }
            ),
            modifier = Modifier.fillMaxWidth()
        )
        errorRes?.let { res ->
            Spacer(Modifier.height(MashySpacing.s))
            InlineBanner(
                text = stringResource(res),
                tone = BannerTone.ERROR
            )
        }
        Spacer(Modifier.height(MashySpacing.m))
        PrimaryButton(
            text = stringResource(R.string.p3_add_short),
            onClick = { submitManual() },
            enabled = !busy,
            loading = busy
        )
        Spacer(Modifier.height(MashySpacing.s))
        SecondaryButton(
            text = stringResource(R.string.p3_add_food),
            onClick = { onBackToList(meal) },
            enabled = !busy
        )
    }
}

/** 1 / 1.5 / 2 — Arabic-Indic digits and ٫ in Arabic. */
internal fun formatQuantity(quantity: Double, arabic: Boolean): String {
    val text = if (quantity == quantity.toInt().toDouble()) {
        quantity.toInt().toString()
    } else {
        "%.1f".format(Locale.US, quantity)
    }
    return if (arabic) toArabicDigits(text.replace('.', '٫')) else text
}

enum class FoodSampleVariant { ENTRIES, EMPTY, MISSING_AGE_SEX }

/** Small sample catalog mirroring foods_eg.json values. */
internal fun foodSampleCatalog(): List<FoodCatalogItem> = listOf(
    FoodCatalogItem(
        nameAr = "فول مدمس",
        nameEn = "Ful medames (fava beans, cooked)",
        units = listOf(
            FoodUnit("طبق (١٧٠ جم)", "bowl (170 g)", 185),
            FoodUnit("نصف طبق (٨٥ جم)", "half bowl (85 g)", 95),
            FoodUnit("١٠٠ جم", "100 g", 110)
        ),
        source = "USDA FoodData Central FDC 173753"
    ),
    FoodCatalogItem(
        nameAr = "طعمية",
        nameEn = "Taameya (falafel, home-prepared)",
        units = listOf(
            FoodUnit("قرص (١٧ جم)", "patty (17 g)", 55),
            FoodUnit("٣ أقراص (٥١ جم)", "3 patties (51 g)", 170)
        ),
        source = "USDA FoodData Central FDC 172455"
    ),
    FoodCatalogItem(
        nameAr = "عيش بلدي",
        nameEn = "Baladi bread (white pita)",
        units = listOf(
            FoodUnit("رغيف كبير (٦٠ جم)", "large loaf (60 g)", 165),
            FoodUnit("رغيف صغير (٢٨ جم)", "small loaf (28 g)", 75)
        ),
        source = "USDA FoodData Central FDC 174915"
    ),
    FoodCatalogItem(
        nameAr = "بيض مسلوق",
        nameEn = "Boiled egg",
        units = listOf(FoodUnit("بيضة (٥٠ جم)", "egg (50 g)", 80)),
        source = "USDA FoodData Central FDC 173424"
    ),
    FoodCatalogItem(
        nameAr = "رز أبيض مطبوخ",
        nameEn = "White rice, cooked",
        units = listOf(FoodUnit("كوب (١٥٨ جم)", "cup (158 g)", 205)),
        source = "USDA FoodData Central FDC 168878"
    )
)

/** Screenshot sample states, clearly labelled مثال/Example. */
internal fun foodSampleState(
    arabic: Boolean,
    variant: FoodSampleVariant
): FoodState {
    val today = LocalDate.of(2026, 12, 12)
    fun at(hour: Int): Long = today.atTime(hour, 15)
        .atZone(Dates.CAIRO).toInstant().toEpochMilli()
    val entries = if (variant == FoodSampleVariant.EMPTY) {
        emptyList()
    } else {
        listOf(
            FoodEntryItem(
                1, FoodMeal.BREAKFAST.name,
                if (arabic) "فول مدمس" else "Ful medames",
                185,
                if (arabic) "١ × طبق (١٧٠ جم)" else "1 × bowl (170 g)",
                at(9), FoodSource.LIST.name
            ),
            FoodEntryItem(
                2, FoodMeal.BREAKFAST.name,
                if (arabic) "طعمية" else "Taameya",
                110,
                if (arabic) "٢ × قرص (١٧ جم)" else "2 × patty (17 g)",
                at(9), FoodSource.LIST.name
            ),
            FoodEntryItem(
                3, FoodMeal.LUNCH.name,
                if (arabic) "رز أبيض مطبوخ" else "White rice, cooked",
                205,
                if (arabic) "١ × كوب (١٥٨ جم)" else "1 × cup (158 g)",
                at(14), FoodSource.LIST.name
            ),
            FoodEntryItem(
                4, FoodMeal.LUNCH.name,
                if (arabic) "صدر فراخ مشوي" else "Chicken breast, roasted",
                250,
                if (arabic) "١ × قطعة (١٥٠ جم)" else "1 × piece (150 g)",
                at(14), FoodSource.LIST.name
            ),
            FoodEntryItem(
                5, FoodMeal.DINNER.name,
                if (arabic) "زبادي بلدي" else "Plain yogurt",
                90,
                if (arabic) "١ × علبة (١٥٠ جم)" else "1 × pot (150 g)",
                at(20), FoodSource.LIST.name
            ),
            FoodEntryItem(
                6, FoodMeal.SNACK.name,
                if (arabic) "موز" else "Banana",
                105,
                if (arabic) {
                    "١ × موزة متوسطة (١١٨ جم)"
                } else {
                    "1 × medium banana (118 g)"
                },
                at(17), FoodSource.LIST.name
            )
        )
    }
    val meals = FoodMeal.entries.map { meal ->
        FoodMealSection(
            meal = meal.name,
            entries = entries.filter { it.meal == meal.name },
            canRepeatYesterday = meal == FoodMeal.LUNCH &&
                variant != FoodSampleVariant.EMPTY
        )
    }
    val kcalIn = entries.sumOf { it.kcal }
    return FoodState(
        arabic = arabic,
        loaded = true,
        date = Dates.format(today),
        isToday = true,
        meals = meals,
        calories = if (variant == FoodSampleVariant.MISSING_AGE_SEX) {
            caloriesSampleState(missingAgeSex = true)
        } else {
            CaloriesUiState(
                loaded = true, kcalIn = kcalIn, kcalOut = 1980,
                missingAgeSex = false, isSample = true
            )
        },
        catalog = foodSampleCatalog(),
        defaultMeal = FoodMeal.LUNCH.name,
        isSample = true
    )
}
