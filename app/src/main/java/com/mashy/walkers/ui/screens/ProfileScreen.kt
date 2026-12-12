package com.mashy.walkers.ui.screens

import android.Manifest
import android.app.DatePickerDialog
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.MutableFloatState
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.navigation.NavController
import com.mashy.walkers.AppContainer
import com.mashy.walkers.BuildConfig
import com.mashy.walkers.R
import com.mashy.walkers.data.AccountSwitchPolicy
import com.mashy.walkers.data.BmiCategory
import com.mashy.walkers.data.Constants
import com.mashy.walkers.data.Dates
import com.mashy.walkers.data.HealthMath
import com.mashy.walkers.data.InvalidBackupException
import com.mashy.walkers.data.Levels
import com.mashy.walkers.data.NoAutoBackupException
import com.mashy.walkers.data.ProfileEntity
import com.mashy.walkers.data.PushPolicy
import com.mashy.walkers.data.TrustedContactEntity
import com.mashy.walkers.data.WalkEntity
import com.mashy.walkers.service.ContextualPromptPrefs
import com.mashy.walkers.service.HealthConnectManager
import com.mashy.walkers.service.HealthConnectManager.SyncResult
import com.mashy.walkers.service.Notifications
import com.mashy.walkers.service.PushTopics
import com.mashy.walkers.service.SosChannel
import com.mashy.walkers.service.SosHelper
import com.mashy.walkers.service.TrackingService
import com.mashy.walkers.ui.ConfirmSheet
import com.mashy.walkers.ui.MashyCard
import com.mashy.walkers.ui.MashyScreenSidePadding
import com.mashy.walkers.ui.SectionTitle
import com.mashy.walkers.ui.formatDisplayDate
import com.mashy.walkers.ui.formatDisplayTime
import com.mashy.walkers.ui.formatKcal
import com.mashy.walkers.ui.formatKm
import com.mashy.walkers.ui.formatNum
import com.mashy.walkers.ui.formatPlainInt
import com.mashy.walkers.ui.parseStrictIsoDate
import com.mashy.walkers.ui.navigation.Routes
import com.mashy.walkers.ui.toArabicDigits
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.roundToInt
import java.io.File
import java.util.Calendar
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.TextStyle
import java.util.Locale

private const val HISTORY_PAGE = 20

/** m4: sign-out timeout, matching LoginScreen's 30 s network timeout. */
private const val SIGN_OUT_TIMEOUT_MS = 30_000L

// D13: the single Health Connect flow. Samsung Health syncs THROUGH
// Health Connect, so there is no separate "Samsung Health" link —
// every connect / sync / retry in Profile links as this value.
private const val HEALTH_APP_KEY = "Health Connect"

/**
 * Profile, in this order (Defect 6): header (avatar, level + progress from
 * lifetime km), height / weight (saved-value rows with pencil edit, Defect 5)
 * + Weight & BMI entry, Health Connect (deep-link target, Defect 3), walk
 * history (paginated, delete with confirm sheet), settings (language, goal
 * presets + slider + goals (D19)), Step source, account, trusted contacts,
 * notification preferences, block list, backup (export / import / undo), app
 * version, badges grid at the end.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ProfileScreen(navController: NavController, initialSection: String? = null) {
    val context = LocalContext.current
    val repository = AppContainer.repository
    val features = AppContainer.features
    val scope = rememberCoroutineScope()

    val profile by repository.profileFlow().collectAsState(initial = null)
    // Round 31 item 4 (mirrors HomeScreen L-3): the observed date is
    // state, not a value captured once at composition —
    // repository.todayFlow() observes Dates.today() as called, so
    // re-creating the flow when the date changes (resume across
    // midnight, or the ticker below) switches the row observed, and
    // the per-source breakdown below stops showing yesterday's row.
    var todayDate by remember { mutableStateOf(Dates.today()) }
    val todayRow by remember(todayDate) { repository.todayFlow() }.collectAsState(initial = null)

    // Re-derive today on resume — a screen left open across midnight
    // must switch to the new day's row, not yesterday's.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        val resumedDate = Dates.today()
        if (resumedDate != todayDate) todayDate = resumedDate
    }

    // Midnight rollover while Profile stays in the foreground (no
    // resume fires): re-check the date once a minute.
    LaunchedEffect(Unit) {
        while (true) {
            delay(60_000L)
            val nowDate = Dates.today()
            if (nowDate != todayDate) todayDate = nowDate
        }
    }
    // Round 27: normalise the stored language exactly like the round-24
    // import clamp (Repository restoreProfile): a pre-round-24
    // hand-edited backup can hold something other than "en"/"ar", which
    // left neither language chip selected. Null (profile flow not yet
    // emitted) stays null, so no chip is pre-selected before load.
    // Display-only: the stored value is not rewritten on view; tapping
    // a chip persists a valid value through the existing live path.
    val language = profile?.language?.let { if (it == "en" || it == "ar") it else "en" }
    val arabic = language == "ar"
    val contacts by features.contactsFlow().collectAsState(initial = emptyList())
    val walkers by features.walkersFlow().collectAsState(initial = emptyList())

    // ---- lifetime stats (loaded once, reloaded after a walk is deleted, and on date rollover) -------
    var lifetimeKm by remember { mutableStateOf(0.0) }
    var totalWalks by remember { mutableIntStateOf(0) }
    var streakNow by remember { mutableIntStateOf(0) }
    var streakLongest by remember { mutableIntStateOf(0) }
    var statsLoaded by remember { mutableStateOf(false) }
    var statsVersion by remember { mutableIntStateOf(0) }

    // Round 31 residual (item 4): key on todayDate as well — the
    // ticker / ON_RESUME date change above already switches the
    // observed today row, and this reloads streakNow/streakLongest
    // (with lifetimeKm/totalWalks in the same load) for the new day
    // instead of showing yesterday's streak until a walk is deleted.
    // Bumping statsVersion from the date-change sites instead would
    // need its declaration moved above them; the key achieves the
    // identical reload with no other effect. Ticker interval unchanged.
    LaunchedEffect(statsVersion, todayDate) {
        try {
            // Round 25 LOW-4 residual: a bad-date row from a
            // pre-round-22 backup (e.g. "2026-02-30") sorts inside
            // the lifetime range and would inflate lifetime km.
            // computeStreak filters bad dates itself via
            // Streak.fromDailySteps, but the km sum below does not, so
            // filter once here for both uses.
            val rows = repository.lifetimeDailySteps()
                .filter { parseStrictIsoDate(it.date) != null }
            lifetimeKm = rows.sumOf { it.steps } * Constants.KM_PER_STEP
            totalWalks = repository.totalWalks()
            val streak = repository.computeStreak(rows)
            streakNow = streak.currentStreak
            streakLongest = streak.longestStreak
            statsLoaded = true
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // A malformed date in a hand-edited/corrupt restored backup
            // is skipped by the strict filter in Streak.fromDailySteps,
            // so computeStreak no longer throws on it; this catch
            // remains as a safety net — fall back to empty stats instead
            // of crashing on opening Profile.
            lifetimeKm = 0.0
            totalWalks = 0
            streakNow = 0
            streakLongest = 0
            statsLoaded = true
        }
    }

    // ---- walk history (paginated) ---------------------------------------------
    var history by remember { mutableStateOf<List<WalkEntity>>(emptyList()) }
    var historyOffset by remember { mutableIntStateOf(0) }
    var historyHasMore by remember { mutableStateOf(false) }
    var historyLoading by remember { mutableStateOf(false) }
    // Load generation token (same as HistoryScreen.load): each load
    // captures the generation it started under; only the current
    // generation may write its result or clear `historyLoading`. A
    // reset load arriving while a page is in flight is NOT dropped —
    // it is remembered in historyResetPending and re-run when the
    // in-flight load finishes, so the in-flight page (fetched before a
    // delete) cannot append pre-delete rows and resurrect the walk.
    var historyLoadGen by remember { mutableIntStateOf(0) }
    var historyResetPending by remember { mutableStateOf(false) }
    var deleteWalk by remember { mutableStateOf<WalkEntity?>(null) }
    // Synchronous guard for the delete-walk confirm sheet: the sheet's
    // onConfirm launches the delete in a coroutine and dismisses the
    // sheet, so a double-tap before recomposition would otherwise run
    // deleteWalk() twice — the second run returns false and shows a
    // false delete-error. Set synchronously in onConfirm, cleared when
    // the delete coroutine finishes.
    var deleteWalkBusy by remember { mutableStateOf(false) }
    var historyStatus by rememberSaveable { mutableStateOf<Int?>(null) }
    var historyLoadError by rememberSaveable { mutableStateOf(false) }
    // Generation counter for the history banner: the ~8 s auto-clear
    // timer below is keyed on this, not on the res id — deleting two
    // walks < 8 s apart sets the same res id twice, and keying on the
    // id left the banner clearing 8 s after the FIRST delete instead
    // of the second. Every set goes through setHistoryStatus().
    var historyStatusGen by remember { mutableIntStateOf(0) }
    fun setHistoryStatus(res: Int?) {
        historyStatus = res
        historyStatusGen += 1
    }

    fun loadHistory(reset: Boolean, clearBanner: Boolean = true) {
        // A reset load starts from a clean slate, including any stale
        // "Walk deleted" banner from an earlier delete: it is cleared
        // here, synchronously, before the new load runs. (The delete
        // confirm sets its banner AFTER calling this, so its own message
        // is not erased by its own reload.) The pending re-run in the
        // finally below passes clearBanner = false: it runs AFTER the
        // delete set its banner, and clearing there would erase the
        // just-set "Walk deleted" confirmation.
        if (reset && clearBanner) historyStatus = null
        // Busy guard (same as HistoryScreen.load): set synchronously here
        // (not inside the coroutine) so a second tap before recomposition
        // sees it — otherwise both loads read the same historyOffset and
        // append the same page twice. Covers the reset loads fired after
        // delete/import/undo too, since they all call this function.
        // A reset dropped here is remembered, not lost: it re-runs when
        // the in-flight load finishes (see finally below).
        if (historyLoading) {
            if (reset) historyResetPending = true
            return
        }
        historyLoading = true
        val gen = historyLoadGen + 1
        historyLoadGen = gen
        scope.launch {
            try {
                val offset = if (reset) 0 else historyOffset
                // Fetch one row past the page (HISTORY_PAGE + 1): hasMore
                // is true only when a further row actually exists, so the
                // Load-more button never appears for an exact multiple of
                // HISTORY_PAGE and can never be a dead tap.
                val fetched = repository.walksPage(HISTORY_PAGE + 1, offset)
                val page = fetched.take(HISTORY_PAGE)
                // Generation guard: a stale load must not write anything —
                // its rows predate a delete (or a newer load) and would
                // resurrect a deleted walk on screen.
                if (historyLoadGen == gen) {
                    history = if (reset) page else history + page
                    // Offset is derived from the list just written, atomically
                    // with it: if a delete landed between the fetch and this
                    // write, the offset still matches the list on screen, so
                    // the next page neither skips nor re-fetches a row.
                    historyOffset = history.size
                    historyHasMore = fetched.size > HISTORY_PAGE
                    historyLoadError = false
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (historyLoadGen == gen) historyLoadError = true
            } finally {
                // Only the current generation may clear the guard: a
                // stale load's finally must not clear `historyLoading`
                // while a newer load is running. A reset dropped while
                // this load was in flight re-runs now, fresh.
                if (historyLoadGen == gen) {
                    historyLoading = false
                    if (historyResetPending) {
                        historyResetPending = false
                        loadHistory(reset = true, clearBanner = false)
                    }
                }
            }
        }
    }

    LaunchedEffect(Unit) { loadHistory(reset = true) }

    // "Walk deleted" (or its delete error) must not stay on screen
    // indefinitely across Load-more, imports and revisits: auto-clear
    // ~8 s after it is set, like the other banners in the app. Keyed
    // on the generation counter (see setHistoryStatus): setting the
    // same message twice restarts the timer.
    LaunchedEffect(historyStatusGen) {
        if (historyStatus != null) {
            delay(8000)
            historyStatus = null
        }
    }

    // ---- settings state ---------------------------------------------------------
    // Draft texts are rememberSaveable: tapping a language chip
    // persists the language, MainActivity recreates the activity to
    // apply the locale, and this screen remounts — plain remember
    // drafts were silently discarded by the re-seed from the DB on
    // remount. With saveable drafts the typed-but-unsaved text is
    // still in the fields after the recreation (see the
    // LaunchedEffect(profile) below, which seeds only empty fields).
    var nameText by rememberSaveable { mutableStateOf("") }
    var cityText by rememberSaveable { mutableStateOf("") }
    var nameCityError by rememberSaveable { mutableStateOf<Int?>(null) }
    // Goal drafts are rememberSaveable too (L-26): the slider only saves
    // on onValueChangeFinished, so plain remember lost a mid-drag value
    // on rotation. MutableIntState / MutableFloatState have no built-in
    // saveable saver (they are not MutableState<Int/Float>), so each
    // gets an explicit Saver — without one the draft is not restored
    // and saving may throw at rotation time.
    var goalState by rememberSaveable(
        saver = Saver<MutableIntState, Int>(
            save = { it.value },
            restore = { mutableIntStateOf(it) }
        )
    ) { mutableIntStateOf(Constants.DEFAULT_GOAL) }
    var goalSlider by rememberSaveable(
        saver = Saver<MutableFloatState, Float>(
            save = { it.value },
            restore = { mutableFloatStateOf(it) }
        )
    ) { mutableFloatStateOf(Constants.DEFAULT_GOAL.toFloat()) }
    var weightText by rememberSaveable { mutableStateOf("") }
    // Saveable too (L-26): after a recreation the seed effect below is
    // skipped, so it cannot clobber the restored goal/slider drafts
    // with the stored profile values.
    var settingsSeeded by rememberSaveable { mutableStateOf(false) }
    var settingsStatus by rememberSaveable { mutableStateOf<String?>(null) }
    // Double-tap guard for the language chips (P-4): same shape as
    // Onboarding's languageSaving (A4-23) — set synchronously on tap,
    // checked synchronously, cleared in finally. Two rapid taps used to
    // launch two concurrent updateProfileAtomically calls and the last
    // write to land — not necessarily the last tap — won, with both
    // reporting "Saved". Plain remember: a save in flight is transient.
    var languageSaving by remember { mutableStateOf(false) }
    // Per-section save status: the name/city Save and the weight Save
    // used to share settingsStatus, so editing both and tapping one
    // Save reported "Saved" while the other edit was still unsaved.
    // Each Save now reports only about its own section; settingsStatus
    // is left for the avatar / goal / language saves below.
    var nameCityStatus by rememberSaveable { mutableStateOf<String?>(null) }
    var weightStatus by rememberSaveable { mutableStateOf<String?>(null) }
    var weightError by rememberSaveable { mutableStateOf(false) }
    // Height mirrors the weight field exactly: its own text, status and
    // error, reported only about height (see the height Save below).
    var heightText by rememberSaveable { mutableStateOf("") }
    var heightStatus by rememberSaveable { mutableStateOf<String?>(null) }
    var heightError by rememberSaveable { mutableStateOf(false) }
    // Defect 5: a saved height / weight shows as a display row with a
    // pencil; these flags open the inline editor for that row only.
    // An unset value never opens the editor by itself — it shows a
    // "Not set" row with an Add button instead.
    var editingHeight by rememberSaveable { mutableStateOf(false) }
    var editingWeight by rememberSaveable { mutableStateOf(false) }
    // Seed the settings fields from a profile object. Used both when the
    // profile flow first emits AND after an import/undo: re-seeding from
    // the restored profile directly avoids the race where re-seeding runs
    // with the still-cached old profile before Room's flow emits the
    // imported one (stale name/city/goal/weight until revisit).
    fun seedSettings(p: ProfileEntity) {
        settingsSeeded = true
        nameText = p.name
        cityText = p.city
        // Round 27: clamp exactly like the round-24 import clamp —
        // a pre-round-24 hand-edited backup can hold an out-of-range
        // goal; live paths only ever write presets/slider values.
        val clampedGoal = p.goal.coerceIn(3000, 20000)
        goalState = clampedGoal
        goalSlider = clampedGoal.toFloat()
        // D6 (round 51): 0 = no weight set — show a blank field, never "0".
        weightText = if (p.weightKg == Constants.DEFAULT_WEIGHT_KG) "" else p.weightKg.toString()
        // Height: null = unset — show a blank field, never a default.
        heightText = p.heightCm?.toString() ?: ""
    }
    // Clear ALL save banners at once: the name/city, weight and shared
    // (avatar / goal / language) statuses used to go stale independently,
    // so "Saved" could show under two sections at once after a name save
    // followed by a goal-preset tap. Every save below clears all three
    // first, then sets only its own.
    fun clearSaveStatuses() {
        settingsStatus = null
        nameCityStatus = null
        weightStatus = null
        heightStatus = null
    }
    // Seeding runs in an effect keyed on the profile flow, not during
    // composition: mutating five state vars mid-composition only worked
    // because of the settingsSeeded guard. Re-seeding after import/undo
    // still goes through the explicit seedSettings(...) calls at those
    // sites; the guard stays as a belt-and-braces. settingsSeeded is
    // rememberSaveable (L-26), so after an activity recreation
    // (language switch / rotation) the effect is skipped and the
    // restored drafts survive — the goal slider mid-drag included.
    // The empty-field seeding below is belt-and-braces for a mount
    // with no restored state, so typed-but-unsaved text is never
    // overwritten with the stored values. The goal has no "empty"
    // value, so it seeds from the profile whenever the effect runs.
    LaunchedEffect(profile) {
        val p = profile
        if (p != null && !settingsSeeded) {
            settingsSeeded = true
            if (nameText.isEmpty()) nameText = p.name
            if (cityText.isEmpty()) cityText = p.city
            // D6 (round 51): 0 = no weight set — seed blank, never "0".
            if (weightText.isEmpty()) weightText = if (p.weightKg == Constants.DEFAULT_WEIGHT_KG) "" else p.weightKg.toString()
            // Height: null = unset — seed blank, never a default.
            if (heightText.isEmpty()) heightText = p.heightCm?.toString() ?: ""
            // Round 27: same clamp as seedSettings above (round-24
            // import clamp) — see the comment there.
            val clampedGoal = p.goal.coerceIn(3000, 20000)
            goalState = clampedGoal
            goalSlider = clampedGoal.toFloat()
        }
    }

    // ---- avatar (H7): photo upload + 6 illustrated avatars -----------------
    // Pick-generation token: the photo copy runs on IO and takes time,
    // so a remove-photo or illustrated-avatar tap landing mid-copy
    // must win — the stale copy must not overwrite it when it lands.
    // Every pick bumps the token synchronously; the copy applies only
    // if its token is still current (see the picker callback below).
    // Removes and illustrated picks bump it too.
    var avatarPickGen by remember { mutableIntStateOf(0) }
    val photoPickerLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        avatarPickGen += 1
        val pickGen = avatarPickGen
        scope.launch {
            try {
                // Capture the previous profile BEFORE the copy: the copy
                // runs on IO and takes time, so reading the previous
                // photo only after it lets two rapid picks interleave —
                // the first new file is never the `previous` of either
                // delete and one file is orphaned per rapid re-pick.
                val previous = repository.getProfile()
                // GetContent grants are transient: they vanish after a
                // restart, and takePersistableUriPermission is swallowed
                // for providers that do not grant it. Copy the image
                // into app-private storage and store OUR path instead,
                // so the photo survives restarts.
                val stored = withContext(Dispatchers.IO) {
                    copyPickedAvatarToPrivate(context, uri)
                }
                // A newer pick (or a remove / illustrated pick) landed
                // while this copy was in flight: this result is stale.
                // Drop it instead of overwriting the user's newer
                // choice, and delete the file this copy just wrote so
                // it does not orphan in filesDir/avatars/.
                if (pickGen != avatarPickGen) {
                    if (stored != null) {
                        withContext(Dispatchers.IO) {
                            deletePrivateAvatarFile(context, stored)
                        }
                    }
                    return@launch
                }
                if (stored == null) {
                    // No nearer (avatar-adjacent) status slot exists —
                    // the shared bottom status is the only display, so
                    // the failure still reports there, but the other
                    // two section banners are cleared with it.
                    clearSaveStatuses()
                    settingsStatus = "error"
                    return@launch
                }
                // Keep avatarIndex: the photo wins in display, and the
                // illustrated avatar stays the fallback when the photo is
                // removed later (resetting it to -1 left only the initial
                // letter). Delete the previous private avatar file
                // BEFORE saving the new one (L-28), so re-picks do not
                // leak a file per pick under filesDir/avatars/ and a
                // crash cannot leave the DB updated with the old file
                // still present.
                // File I/O off Main (canonicalPath + delete), like the
                // copy above.
                withContext(Dispatchers.IO) {
                    deletePrivateAvatarFile(context, previous.avatarUri)
                }
                repository.updateProfileAtomically { it.copy(avatarUri = stored) }
                clearSaveStatuses()
                settingsStatus = "saved"
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                clearSaveStatuses()
                settingsStatus = "error"
            }
        }
    }

    fun pickIllustratedAvatar(index: Int) {
        // Invalidate any photo copy still in flight: the illustrated
        // choice must not be overwritten when that copy lands.
        avatarPickGen += 1
        scope.launch {
            try {
                // The previous photo file is about to become
                // unreferenced: delete it (round 10) BEFORE the save
                // (L-28) instead of orphaning a full-resolution copy
                // under filesDir/avatars/ on every switch — a crash
                // after the save would otherwise leave it behind.
                val previous = repository.getProfile()
                withContext(Dispatchers.IO) {
                    deletePrivateAvatarFile(context, previous.avatarUri)
                }
                repository.updateProfileAtomically { it.copy(avatarIndex = index, avatarUri = null) }
                clearSaveStatuses()
                settingsStatus = "saved"
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                clearSaveStatuses()
                settingsStatus = "error"
            }
        }
    }

    fun saveGoal(newGoal: Int) {
        goalState = newGoal
        goalSlider = newGoal.toFloat()
        scope.launch {
            try {
                repository.updateProfileAtomically { it.copy(goal = newGoal) }
                clearSaveStatuses()
                settingsStatus = "saved"
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                clearSaveStatuses()
                settingsStatus = "error"
            }
        }
    }

    // ---- step source (D13/D14/D16/D17) -----------------------------------------
    // Built-in is ALWAYS ON and can never be turned off: it is the
    // foundation, not a choice. Health Connect and Manual are additional
    // options ON TOP of it, never replacements that switch it off — so
    // there are no step-source chips/radios anywhere in Profile, and no
    // setStepSource call: the link state (healthConnected / healthApp)
    // is written by the Health Connect sync itself.
    // There is exactly ONE Health Connect flow (D13): Samsung Health
    // and Health Connect are not two options — Samsung Health syncs
    // THROUGH Health Connect, so the merged section below is labelled
    // "Samsung Health (Health Connect)" and always links as
    // HEALTH_APP_KEY. A stored healthApp of "Samsung Health" from an
    // older build is normalised to it on the next sync.
    var syncBusy by remember { mutableStateOf(false) }
    var syncStatus by rememberSaveable { mutableStateOf<String?>(null) }
    var showDisconnectConfirm by remember { mutableStateOf(false) }
    var disconnectStatus by rememberSaveable { mutableStateOf<String?>(null) }
    // Set on the last link attempt, so error states can offer a retry.
    // Always HEALTH_APP_KEY now: there is only one flow to retry.
    var lastAttemptKey by remember { mutableStateOf<String?>(null) }
    // D11: true while Mashy is left for an external app (Samsung
    // Health, the Play Store, the Health Connect permission sheet).
    // ON_RESUME re-probes + re-syncs only when it is still set — the
    // permission-sheet callback clears it first, so a return from the
    // sheet never double-syncs. Plain remember: transient by nature.
    var leftForExternalApp by remember { mutableStateOf(false) }
    // Manual-entry state (H1). Drafts are rememberSaveable (round 10):
    // a language switch recreates the activity and remounts this
    // screen — plain remember drafts were silently discarded, like
    // name/city/weight before round 9. There is no seeding effect for
    // these (manualDate just defaults to today), so the restored value
    // wins automatically.
    var manualDate by rememberSaveable { mutableStateOf(Dates.today()) }
    var manualStepsText by rememberSaveable { mutableStateOf("") }
    var manualStatus by rememberSaveable { mutableStateOf<String?>(null) }
    // Synchronous guard for the manual-add button (same as undo /
    // contact-add): a rapid double-tap used to run addManualSteps
    // twice with the same value — the text field is only cleared inside
    // the coroutine after the DB write, so 500 steps became 1000.
    var manualBusy by remember { mutableStateOf(false) }

    // Runs after the Steps permission is granted: import today's total
    // FIRST and report exactly what happened. The link itself
    // (healthConnected / healthApp / last sync) is written by
    // syncTodayDetailed — there is no step-source switch any more
    // (D17: Built-in is always on; Health Connect adds on top of it).
    suspend fun finishConnect() {
        syncBusy = true
        try {
            val result = HealthConnectManager.syncTodayDetailed(context, HEALTH_APP_KEY)
            // D4 (round 51): one status → one message, same as the
            // connect path and Home — Unavailable is truly-unsupported
            // (no button), NotInstalled offers Install, UpdateRequired
            // offers Update, Unreachable offers a retry. The old mapping
            // sent Unavailable to "hc_unavailable" + Install here while
            // the connect tap sent it to "hc_unsupported" + no button.
            val outcome = when (result) {
                is SyncResult.Added -> "added:${result.steps}"
                SyncResult.NoNewSteps -> "none"
                SyncResult.Unavailable -> "hc_unsupported"
                SyncResult.NotInstalled -> "hc_not_installed"
                SyncResult.UpdateRequired -> "hc_update_required"
                SyncResult.Unreachable -> "hc_unreachable"
                SyncResult.NoPermission -> "denied"
                SyncResult.Failed -> "failed"
            }
            syncStatus = outcome
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            syncStatus = "failed"
        } finally {
            syncBusy = false
        }
    }

    // Health Connect permission sheet. This is what the old code never did:
    // it called syncToday() directly, which silently returns 0 without the
    // permission — so every Connect tap looked dead.
    val healthPermissionLauncher = rememberLauncherForActivityResult(
        HealthConnectManager.permissionContract()
    ) { granted ->
        // D11: the sheet's own callback finishes the link, so it clears
        // the external-app flag — the ON_RESUME re-sync below must not
        // run a second sync over this result.
        leftForExternalApp = false
        if (lastAttemptKey == null) {
            syncBusy = false
            return@rememberLauncherForActivityResult
        }
        if (HealthConnectManager.hasStepsPermission(granted)) {
            scope.launch { finishConnect() }
        } else {
            syncBusy = false
            syncStatus = "denied"
        }
    }

    fun connectApp() {
        // Synchronous busy guard: syncBusy is set synchronously below
        // but never CHECKED — a second tap before recomposition
        // launched a second permission-launcher call. (finishConnect
        // manages syncBusy itself once the launcher hands off.)
        if (syncBusy) return
        lastAttemptKey = HEALTH_APP_KEY
        syncBusy = true
        scope.launch {
            var handedOff = false
            try {
                // D4 (round 51): branch on the resolved providerState,
                // never on the raw SDK status — see OnboardingScreen
                // connectObApp for why the raw value cannot separate
                // "not installed" from "installed but too old".
                when (HealthConnectManager.providerState(context)) {
                    HealthConnectManager.ProviderState.AVAILABLE -> { /* proceed */ }
                    HealthConnectManager.ProviderState.UPDATE_REQUIRED -> {
                        syncStatus = "hc_update_required"
                        return@launch
                    }
                    HealthConnectManager.ProviderState.NOT_INSTALLED -> {
                        syncStatus = "hc_not_installed"
                        return@launch
                    }
                    HealthConnectManager.ProviderState.UNSUPPORTED -> {
                        syncStatus = "hc_unsupported"
                        return@launch
                    }
                }
                // D4 (round 51, case (b)): probe, do not boolean-check —
                // an unreachable provider shows "could not reach it"
                // instead of launching a permission sheet that cannot open.
                when (HealthConnectManager.permissionProbe(context)) {
                    HealthConnectManager.PermissionProbe.Granted -> {
                        finishConnect()
                        return@launch
                    }
                    HealthConnectManager.PermissionProbe.NotGranted -> { /* fall through to the sheet */ }
                    HealthConnectManager.PermissionProbe.ProviderBroken -> {
                        syncStatus = "hc_unreachable"
                        return@launch
                    }
                }
                // No permission yet: ask the user through Health Connect.
                // The launcher callback above finishes the link.
                // D11: leaving Mashy for the sheet — the return
                // re-sync below must not double-sync over the callback.
                leftForExternalApp = true
                healthPermissionLauncher.launch(HealthConnectManager.requiredPermissions())
                handedOff = true
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                syncStatus = "failed"
                // The permission sheet never launched: clear the flag so
                // the next unrelated ON_RESUME does not fire a spurious
                // refreshAfterExternalReturn().
                leftForExternalApp = false
            } finally {
                // finishConnect manages syncBusy itself; the launcher callback
                // resolves it after the user answers the permission sheet.
                if (!handedOff) syncBusy = false
            }
        }
    }

    fun syncNow() {
        // Synchronous busy guard: syncBusy is set synchronously below
        // but never CHECKED — a second tap before recomposition
        // launched a second syncTodayDetailed whose "No new steps"
        // could overwrite the first run's "Added: N".
        if (syncBusy) return
        // Only the STORED link is ever synced; if nothing is linked,
        // say so instead of syncing under an invented label (M7).
        if (profile?.healthConnected != true) {
            syncStatus = "no_linked_app"
            return
        }
        // The single flow is the retry target too, so a later failure
        // offers Retry on it (D4-4: lastAttemptKey is set here, not only
        // on a denied pre-check, so the Retry button always has a target).
        lastAttemptKey = HEALTH_APP_KEY
        syncBusy = true
        scope.launch {
            try {
                // Major 2 (D18): never sync mid-walk. A live walk's steps
                // live only in the session row until Finish banks them,
                // so importing now would bank them here and again on
                // Finish (6,000 + 6,000 = 12,000). Skip with the existing
                // "none" status (no new string): nothing was added, and
                // a sync after Finish imports the delta. No lock is held
                // here, so getLiveSession() cannot deadlock; syncTodayDetailed
                // guards the same way as the backstop.
                if (repository.getLiveSession() != null) {
                    syncStatus = "none"
                    return@launch
                }
                // D4 (round 51): no hasStepsPermission pre-check here —
                // it ran BEFORE the SDK-status check, so a provider
                // uninstalled after linking reported "denied" instead of
                // "not installed". syncTodayDetailed checks the provider
                // state first and the (revoked) permission second, and
                // reports each honestly; a revoked permission still lands
                // on "denied" below.
                val outcome = when (val result = HealthConnectManager.syncTodayDetailed(context, HEALTH_APP_KEY)) {
                    is SyncResult.Added -> "added:${result.steps}"
                    SyncResult.NoNewSteps -> "none"
                    SyncResult.Unavailable -> "hc_unsupported"
                    SyncResult.NotInstalled -> "hc_not_installed"
                    SyncResult.UpdateRequired -> "hc_update_required"
                    SyncResult.Unreachable -> "hc_unreachable"
                    SyncResult.NoPermission -> "denied"
                    SyncResult.Failed -> "failed"
                }
                syncStatus = outcome
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                syncStatus = "failed"
            } finally {
                syncBusy = false
            }
        }
    }

    // D11: verifiable re-sync on return. The user leaves Mashy for
    // Samsung Health (to enable step sharing in Settings → Health
    // Connect) or the Play Store (to install / update Health Connect)
    // and comes back — the link result must be visible on return, not
    // silent. Re-probes providerState + permission, then syncs if
    // linked or finishes the link if permission is now granted; every
    // branch reports through syncStatus. Never auto-relaunches the
    // permission sheet: coming back without granting is reported as
    // "denied" and the Connect button is the retry.
    fun refreshAfterExternalReturn() {
        if (syncBusy) return
        scope.launch {
            try {
                when (HealthConnectManager.providerState(context)) {
                    HealthConnectManager.ProviderState.AVAILABLE -> { /* proceed */ }
                    HealthConnectManager.ProviderState.UPDATE_REQUIRED -> {
                        syncStatus = "hc_update_required"
                        return@launch
                    }
                    HealthConnectManager.ProviderState.NOT_INSTALLED -> {
                        syncStatus = "hc_not_installed"
                        return@launch
                    }
                    HealthConnectManager.ProviderState.UNSUPPORTED -> {
                        syncStatus = "hc_unsupported"
                        return@launch
                    }
                }
                when (HealthConnectManager.permissionProbe(context)) {
                    HealthConnectManager.PermissionProbe.Granted -> {
                        if (profile?.healthConnected == true) syncNow()
                        else finishConnect()
                    }
                    HealthConnectManager.PermissionProbe.NotGranted -> {
                        syncStatus = "denied"
                    }
                    HealthConnectManager.PermissionProbe.ProviderBroken -> {
                        syncStatus = "hc_unreachable"
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                syncStatus = "failed"
            }
        }
    }

    // D11: ON_RESUME re-sync, guarded by leftForExternalApp. The
    // 300 ms grace lets the permission-sheet callback — which clears
    // the flag and finishes the link itself — land first, so a return
    // from the sheet never double-syncs and overwrites its own
    // "Added: N" with a second sync's "no new steps".
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        if (leftForExternalApp) {
            scope.launch {
                delay(300)
                if (!leftForExternalApp) return@launch
                leftForExternalApp = false
                refreshAfterExternalReturn()
            }
        }
    }

    fun openSamsungHealth() {
        // D11: leaving Mashy for Samsung Health — the return re-sync
        // above re-probes and reports the link result. Samsung Health
        // has NO direct link API: the only bridge is Samsung Health →
        // Health Connect → Mashy, so opening the app only lets the user
        // enable step sharing in Settings → Health Connect.
        leftForExternalApp = true
        try {
            val launch = context.packageManager
                .getLaunchIntentForPackage("com.sec.android.app.shealth")
            if (launch != null) {
                context.startActivity(launch)
            } else {
                val market = Intent(
                    Intent.ACTION_VIEW,
                    Uri.parse("market://details?id=com.sec.android.app.shealth")
                ).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
                try {
                    context.startActivity(market)
                } catch (_: Exception) {
                    context.startActivity(
                        Intent(
                            Intent.ACTION_VIEW,
                            Uri.parse("https://play.google.com/store/apps/details?id=com.sec.android.app.shealth")
                        ).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
                    )
                }
            }
        } catch (_: Exception) {
            syncStatus = "failed"
            // Samsung Health never opened: clear the flag so the next
            // unrelated ON_RESUME does not fire a spurious
            // refreshAfterExternalReturn().
            leftForExternalApp = false
        }
    }

    // ---- trusted contacts --------------------------------------------------------
    // Drafts are rememberSaveable (round 10): a language switch
    // recreates the activity and remounts this screen — plain remember
    // drafts were silently discarded, like name/city/weight before
    // round 9.
    var contactName by rememberSaveable { mutableStateOf("") }
    var contactPhone by rememberSaveable { mutableStateOf("") }
    var contactBusy by remember { mutableStateOf(false) }
    var contactStatus by rememberSaveable { mutableStateOf<String?>(null) }
    var deleteContact by remember { mutableStateOf<TrustedContactEntity?>(null) }
    // S1: SOS channel choice lives with trusted contacts. Unset by
    // default; SEND_SMS is requested ONLY when SMS is picked here (or
    // in the SOS card) — WhatsApp needs no permission.
    var sosChannel by remember { mutableStateOf(SosHelper.channel(context)) }
    var sosSmsPermissionBusy by remember { mutableStateOf(false) }
    val sosSmsPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { sosSmsPermissionBusy = false }
    // Channel may have been changed in the SOS card meanwhile.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        sosChannel = SosHelper.channel(context)
    }
    fun pickSosChannel(channel: SosChannel) {
        SosHelper.setChannel(context, channel)
        sosChannel = channel
        if (channel == SosChannel.SMS && !sosSmsPermissionBusy &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.SEND_SMS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            sosSmsPermissionBusy = true
            try {
                sosSmsPermissionLauncher.launch(Manifest.permission.SEND_SMS)
            } catch (_: Exception) {
                sosSmsPermissionBusy = false
            }
        }
    }
    var contactDeleteError by rememberSaveable { mutableStateOf(false) }

    // ---- blocked walkers -----------------------------------------------------------
    var blockedIds by remember { mutableStateOf<List<String>>(emptyList()) }
    var blockError by rememberSaveable { mutableStateOf(false) }
    var unblockNotice by rememberSaveable { mutableStateOf("") }
    var notifError by rememberSaveable { mutableStateOf(false) }
    // Step-counting notification toggle (SharedPreferences
    // "show_step_notification", default true — NOT a ProfileEntity
    // field, so no DB migration). Read once per composition; the
    // preference is the source of truth and the flip below writes it
    // before re-posting, so the Switch never disagrees with it.
    var showStepNotification by remember {
        mutableStateOf(Notifications.isStepNotificationShown(context))
    }
    // BP: nearby Walk Now push opt-in (SharedPreferences, default
    // OFF — explicit consent before the phone shares its coarse
    // geohash5 cell with FCM as a topic subscription).
    var pushNearbyOptIn by remember {
        mutableStateOf(PushTopics.isOptedIn(context))
    }
    // B0 (QA #13): notifications permission state for the
    // notifications section below — its contextual home. Re-checked
    // on resume (a grant may have happened in system Settings) and
    // after the in-app request. Below API 33 no runtime permission
    // exists, so it always reads granted.
    var notificationsGranted by remember {
        mutableStateOf(
            Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                ContextCompat.checkSelfPermission(
                    context, Manifest.permission.POST_NOTIFICATIONS
                ) == PackageManager.PERMISSION_GRANTED
        )
    }
    var notificationsPermissionBusy by remember { mutableStateOf(false) }
    val notificationsPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        notificationsPermissionBusy = false
        notificationsGranted = granted
        // M2: record the result in the shared B0 prompt record —
        // a denial here resolves the MainActivity notifications
        // explanation prompt instead of Home re-asking it in the
        // same session.
        ContextualPromptPrefs.recordNotificationsResult(context, granted)
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        notificationsGranted =
            Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                ContextCompat.checkSelfPermission(
                    context, Manifest.permission.POST_NOTIFICATIONS
                ) == PackageManager.PERMISSION_GRANTED
    }
    LaunchedEffect(walkers) {
        try {
            // One allBlocked() read (A4-26), not one isBlocked query per
            // walker. Blocked ids with no walker row (e.g. restored backup)
            // are kept — they render with the generic label below (A4-25).
            blockedIds = features.allBlockedIds()
            blockError = false
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            blockedIds = emptyList()
            blockError = true
        }
    }

    // ---- backup ----------------------------------------------------------------------
    var backupBusy by remember { mutableStateOf(false) }
    var backupStatus by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingImport by remember { mutableStateOf<String?>(null) }
    var importBusy by remember { mutableStateOf(false) }
    // True while a picked backup file is still being read: the Import
    // button stays disabled until the read finishes, so a re-pick cannot
    // launch a second read whose result silently discards the first file.
    // Set synchronously in the picker callback, cleared when the read ends.
    var importReading by remember { mutableStateOf(false) }
    // Undo runs its own import, so it needs its own busy guard: two
    // rapid taps used to run two concurrent undo imports, and the second
    // one's auto-backup could capture the first import's already-replaced
    // data. Round 29 LOW-3: the undo import now skips the pre-import
    // auto-backup snapshot (isUndo), so the file keeps the pre-import
    // state after an undo — and the button disables after a successful
    // undo (undoDone) until the next successful import re-enables it,
    // so a second tap cannot re-apply the import.
    var undoBusy by remember { mutableStateOf(false) }
    var undoDone by rememberSaveable { mutableStateOf(false) }

    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        importReading = true
        scope.launch {
            try {
                // File I/O off Main: the read runs on Dispatchers.IO.
                val text = withContext(Dispatchers.IO) {
                    // Round 46: .use closes the stream (and the reader)
                    // on every path, including a read failure — readText()
                    // alone does not close.
                    context.contentResolver.openInputStream(uri)
                        ?.bufferedReader()?.use { it.readText() }
                }
                if (text == null) {
                    // The file was never read (e.g. the provider
                    // returned no stream): a read failure, not a
                    // malformed backup — report a failed restore.
                    backupStatus = "import_failed"
                } else if (text.isBlank()) {
                    backupStatus = "import_error"
                } else {
                    pendingImport = text
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Read failure (revoked provider permission, I/O
                // error): the file was never read, so it cannot be
                // called an invalid backup — generic restore failure.
                backupStatus = "import_failed"
            } finally {
                importReading = false
            }
        }
    }

    // Build 35: XP drives the level header (Levels.xpFor). XP is
    // computed live from the real stored totals — 100 XP per km +
    // 50 per finished walk + 25 per day of the BEST (longest-ever)
    // streak, never the current streak, so breaking a streak loses
    // no XP. Nothing is stored and XP can never drop.
    val xp = Levels.xpFor(lifetimeKm, totalWalks, streakLongest)
    val level = Levels.levelForXp(xp)
    val nextLevel = Levels.nextLevelForXp(xp)
    val levelFraction = if (nextLevel.thresholdXp > level.thresholdXp) {
        ((xp - level.thresholdXp).toDouble() /
            (nextLevel.thresholdXp - level.thresholdXp).toDouble()).toFloat().coerceIn(0f, 1f)
    } else 0f
    // L1: milestone title badges are keyed to the best-ever level.
    // The stored best lives in SharedPreferences (no DB migration);
    // the live level can only raise it, never lower it.
    val bestLevelPrefs = remember {
        context.getSharedPreferences(Levels.BEST_LEVEL_PREFS, Context.MODE_PRIVATE)
    }
    val storedBestLevel = remember {
        bestLevelPrefs.getInt(Levels.BEST_LEVEL_KEY, 0)
    }
    val bestLevelEver = Levels.bestLevelEver(storedBestLevel, level.index + 1)
    LaunchedEffect(statsLoaded, bestLevelEver) {
        if (statsLoaded && bestLevelEver > storedBestLevel) {
            bestLevelPrefs.edit().putInt(Levels.BEST_LEVEL_KEY, bestLevelEver).apply()
        }
    }
    val earnedBadges = if (statsLoaded) {
        Levels.badgesFor(
            lifetimeKm, streakLongest, streakNow, totalWalks, arabic,
            bestLevelEver = bestLevelEver
        )
    } else emptyList()
    val earnedIds = earnedBadges.map { it.id }.toSet()
    val allBadges = Levels.allFixedBadges(arabic)
    // badgesFor also returns endless generated tiers whose ids are NOT in
    // the fixed list: count only earned badges that are in it, so the
    // header can never read "42 of 40".
    val fixedBadgeIds = allBadges.map { it.id }.toSet()
    val earnedFixedCount = earnedBadges.count { it.id in fixedBadgeIds }

    // Defect 3 (deep link): the Health Connect section's scroll index
    // is computed from this list — never a hardcoded magic number — so
    // it stays correct when sections move (defect 6 reorder). The
    // LazyColumn below has exactly one item per key, in this order.
    val profileSectionKeys = listOf(
        "title_header", "height_weight", "health_connect", "history",
        "settings", "step_source", "account", "contacts",
        "notifications", "block_list", "backup", "version", "badges"
    )
    val profileListState = rememberLazyListState()
    // Defect 3 (deep link): scroll to Health Connect on first
    // composition with section=health_connect. LaunchedEffect
    // (initialSection) fires once per composition with that value; a
    // repeat deep-link with the same section value does NOT re-fire
    // it, and a re-scroll on plain back-navigation to a Profile HC
    // entry is accepted behaviour (round 3, C-L2: the earlier
    // destination-changed listener / nonce mechanism claimed to
    // exclude back-nav, but that claim was false — the listener
    // fires on (re)mount and plain back-nav happens while Profile
    // is not composed, so the stack shrink was never observed — and
    // it has been removed). Residual edge, still open: whether
    // navigation-compose 2.7.7 dispatches on an identical-args
    // launchSingleTop re-nav, and whether NavHost recomposes
    // ProfileScreen with refreshed args on entry reuse.
    LaunchedEffect(initialSection) {
        if (initialSection == "health_connect") {
            // C-L1: indexOf returns -1 if the key is ever removed from
            // profileSectionKeys — scrollToItem(-1) throws, so degrade
            // safely (stay at the top) instead.
            val index = profileSectionKeys.indexOf("health_connect")
            if (index >= 0) {
                profileListState.scrollToItem(index)
            }
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        state = profileListState,
        // Defect 8: the shared 20dp side padding.
        contentPadding = PaddingValues(horizontal = MashyScreenSidePadding, vertical = 16.dp)
    ) {
        item(key = "title_header") {
            // Defect 8: the screen title is bold, one line (D12).
            Text(
                text = stringResource(R.string.prof_title),
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(16.dp))

            // ---- header ------------------------------------------------------------------
            val p = profile
            if (p == null) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(20.dp))
                    Text(
                        stringResource(R.string.common_loading),
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            } else {
                AvatarView(
                    uri = p.avatarUri,
                    index = p.avatarIndex,
                    name = p.name,
                    size = 72.dp
                )
                Spacer(Modifier.height(8.dp))
                // R51/D6: blank name (fresh install / restored blank-name
                // backup) shows the neutral "You" label — the same placeholder
                // the leaderboard and group members use — never an empty title
                // line. A blank city line is omitted entirely.
                // Defect 8: the profile name is bold, one line (D12).
                Text(
                    p.name.takeIf { it.isNotBlank() } ?: stringResource(R.string.common_you),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
                if (p.city.isNotBlank()) {
                    Text(
                        p.city,
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(Modifier.height(8.dp))
                // Build 35: XP-driven level header. The whole header
                // is tappable and opens the Levels screen (the user's
                // choice — no auto-navigation anywhere).
                Column(
                    modifier = Modifier.fillMaxWidth()
                        .clickable { navController.navigate(Routes.LEVELS) }
                ) {
                    // Level line + group chip on one row. The level
                    // text shrinks to fit (D12) so the chip is never
                    // pushed off-screen.
                    val levelLine = stringResource(
                        R.string.prof_level_fmt,
                        formatNum(level.index + 1, arabic),
                        levelName(level.index, arabic)
                    ) + " · " + stringResource(
                        R.string.lvl_xp_fmt,
                        formatNum(xp, arabic)
                    )
                    var levelFontSize by remember(levelLine) { mutableStateOf(16.sp) }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = levelLine,
                            fontSize = levelFontSize,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                            onTextLayout = { result ->
                                if (result.hasVisualOverflow) {
                                    levelFontSize = maxOf(levelFontSize.value * 0.9f, 10f).sp
                                }
                            },
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        // Group chip: group of 10 by displayed level
                        // number (Levels.groupNameResId) — human
                        // titles, e.g. displayed Level 2 is Amateur.
                        PillChip(text = stringResource(Levels.groupNameResId(level.index + 1)))
                    }
                    Spacer(Modifier.height(4.dp))
                    LinearProgressIndicator(
                        progress = { levelFraction },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        stringResource(
                            R.string.lvl_xp_progress_fmt,
                            formatNum(xp, arabic),
                            formatNum(nextLevel.thresholdXp, arabic)
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                    // Prominent "how much is left" line.
                    Text(
                        stringResource(
                            R.string.lvl_xp_to_next_fmt,
                            formatNum(nextLevel.thresholdXp - xp, arabic),
                            levelName(nextLevel.index, arabic)
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                // Explainer caption: how XP is calculated + how many
                // levels (50 in 5 groups, then Legend +N). Informational text
                // only — it sits OUTSIDE the tappable header above,
                // so tapping it does nothing. Two lines, not one: the
                // delivered string measures 490 dp at 12sp (M51 header
                // width is 371 dp), so one line would need ~9sp on the
                // M51 and ~7.8sp at 360 dp, or truncate at a 10sp
                // floor — a truncated explainer explains nothing.
                // Two short lines at full bodySmall stay compact and
                // legible in both locales; the shrink loop below is
                // only a backstop.
                val xpCaption = stringResource(R.string.lvl_xp_caption)
                var captionFontSize by remember(xpCaption) { mutableStateOf(12.sp) }
                Text(
                    text = xpCaption,
                    style = MaterialTheme.typography.bodySmall,
                    fontSize = captionFontSize,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    onTextLayout = { result ->
                        if (result.hasVisualOverflow) {
                            captionFontSize = maxOf(captionFontSize.value * 0.9f, 10f).sp
                        }
                    }
                )
                Text(
                    text = stringResource(
                        R.string.prof_total_km_fmt,
                        formatKm(lifetimeKm, arabic)
                    ) + " · " + pluralStringResource(
                        // R15 sweep: the walk count governs.
                        R.plurals.prof_total_walks_fmt, totalWalks, totalWalks
                    ) + " · " + pluralStringResource(
                        // R15 sweep: the streak count governs.
                        R.plurals.prof_streak_fmt, streakNow, streakNow
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
                // Build 35: live streak metal rank (metal = streaks
                // only). Driven by the CURRENT streak (streakNow) —
                // the rank can drop if the streak breaks. Under 3
                // days there is no rank yet: say so honestly, never
                // invent one.
                val streakRankResId = Levels.streakMetalRankResId(streakNow)
                Spacer(Modifier.height(4.dp))
                if (streakRankResId != 0) {
                    PillChip(text = stringResource(streakRankResId))
                } else {
                    Text(
                        text = stringResource(R.string.lvl_metal_none),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        item(key = "height_weight") {
            // Defect 6: height / weight / info sit right under the
            // header, in their own card (Google Fit / Samsung Health
            // style: one card, one row per measurement, small muted
            // sub-lines). The Weight & BMI screen entry sits under
            // the card, where it was.
            // Defect 5: a saved height / weight shows as a value with
            // a pencil; tapping it opens the inline editor (field +
            // Save/Cancel). An unset value shows "Not set" with an Add
            // button instead of a display row. The BMI value + category
            // also show directly under the rows in this card (build-30
            // finding, Mahmoud 2026-12-07); the full BMI card, log
            // form, history and chart stay in the Weight screen.
            val heightCm = profile?.heightCm
            val weightKg = profile?.weightKg ?: Constants.DEFAULT_WEIGHT_KG
            Spacer(Modifier.height(24.dp))
            // Defect 8: the shared section header.
            SectionTitle(text = stringResource(R.string.prof_hw_title))
            Spacer(Modifier.height(8.dp))
            // Defect 8: 24dp soft card.
            MashyCard(modifier = Modifier.fillMaxWidth()) {
                    // ---- height -------------------------------------------------
                    if (editingHeight) {
                        Text(
                            text = stringResource(R.string.prof_height),
                            style = MaterialTheme.typography.labelLarge,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(Modifier.height(4.dp))
                        OutlinedTextField(
                            value = heightText,
                            onValueChange = {
                                // C-L3/C-L4: no silent stripping — letters,
                                // "-", "." and anything else stay in the
                                // field so Save can reject them with an
                                // error instead of silently collapsing them
                                // to a blank (which would clear the stored
                                // height and still report "Height saved")
                                // or to a positive number ("-175" -> 175).
                                heightText = it
                                heightError = false
                                heightStatus = null
                            },
                            label = { Text(stringResource(R.string.prof_height)) },
                            placeholder = { Text(stringResource(R.string.prof_height_hint)) },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.fillMaxWidth()
                        )
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                // D-L7: 56dp high like the other primary
                                // actions.
                                modifier = Modifier.height(56.dp),
                                onClick = {
                                    // This Save reports only about height
                                    // (heightStatus). The banners are
                                    // cleared INSIDE the coroutine, just
                                    // before this save's own banner is set
                                    // — see the name/city Save for why a
                                    // synchronous clear shows two "Saved"
                                    // banners at once.
                                    // A blank field means "unset" (null):
                                    // the height is cleared. Only a
                                    // non-blank value is validated — a
                                    // non-numeric or out-of-range entry
                                    // still errors and saves nothing. A
                                    // non-blank value that fails to parse
                                    // (e.g. 10+ digits overflowing Int)
                                    // is an error too, never a silent
                                    // "unset". The field is NOT stripped
                                    // at typing (C-L3/C-L4), so "abc",
                                    // "-175" and "175.5" all reach this
                                    // validation and error here instead of
                                    // collapsing to a blank or a positive.
                                    // On success the editor closes, so the
                                    // display row returns with the updated
                                    // value.
                                    val normalised = normaliseDigits(heightText.trim())
                                    val height = if (normalised.isBlank()) null else normalised.toIntOrNull()
                                    if (normalised.isNotBlank() && height == null) {
                                        heightError = true
                                    } else if (height == null || height in 100..250) {
                                        // Snapshot the field text at tap
                                        // time — the save below suspends
                                        // on the DB write, and the resumed
                                        // coroutine must only re-display
                                        // the saved height if the user has
                                        // not typed since the tap.
                                        val textAtTap = heightText
                                        scope.launch {
                                            try {
                                                repository.updateHeight(height)
                                                clearSaveStatuses()
                                                heightStatus = "saved"
                                                heightError = false
                                                // Re-display the saved
                                                // height — a blank save
                                                // clears it, so the field
                                                // must show blank (never a
                                                // stale value). A typed
                                                // value is unchanged by
                                                // this (same string back).
                                                // Only if the field is
                                                // unchanged since the tap —
                                                // text typed during the
                                                // save must survive, never
                                                // be overwritten.
                                                if (heightText == textAtTap) heightText = height?.toString() ?: ""
                                                editingHeight = false
                                            } catch (e: CancellationException) {
                                                throw e
                                            } catch (e: Exception) {
                                                clearSaveStatuses()
                                                heightStatus = "error"
                                            }
                                        }
                                    } else {
                                        // Was a silent dead tap: invalid
                                        // height did nothing.
                                        heightError = true
                                    }
                                }
                            ) {
                                Text(
                                    stringResource(R.string.common_save),
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            OutlinedButton(
                                onClick = {
                                    // Cancel drops the draft and restores
                                    // the stored value in the field, so a
                                    // half-typed edit never lingers.
                                    editingHeight = false
                                    heightText = heightCm?.toString() ?: ""
                                    heightError = false
                                }
                            ) {
                                Text(
                                    stringResource(R.string.common_cancel),
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        if (heightError) {
                            Spacer(Modifier.height(4.dp))
                            Text(
                                stringResource(R.string.prof_height_error),
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                        if (heightStatus == "error") {
                            Spacer(Modifier.height(4.dp))
                            Text(
                                stringResource(R.string.dt2_prof_save_error),
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                    } else if (heightCm != null) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            // D12: the label shares the row with the
                            // value and the pencil — one line, no wrap,
                            // Ellipsis instead of wrapping/breaking apart.
                            Text(
                                text = stringResource(R.string.prof_height),
                                modifier = Modifier.weight(1f),
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = stringResource(
                                    R.string.prof_height_value_fmt,
                                    formatNum(heightCm.toLong(), arabic)
                                ),
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                            IconButton(onClick = { editingHeight = true }) {
                                Icon(
                                    Icons.Filled.Edit,
                                    contentDescription = stringResource(R.string.prof_edit_height)
                                )
                            }
                        }
                        if (heightStatus == "saved") {
                            Text(
                                stringResource(R.string.prof_height_saved),
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    } else {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = stringResource(R.string.prof_height),
                                modifier = Modifier.weight(1f),
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = stringResource(R.string.prof_not_set),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                            TextButton(onClick = { editingHeight = true }) {
                                Text(
                                    stringResource(R.string.prof_add),
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        if (heightStatus == "saved") {
                            Text(
                                stringResource(R.string.prof_height_saved),
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    // ---- weight -------------------------------------------------
                    // Mirrors the height row exactly: saved value +
                    // pencil, "Not set" + Add when unset (D6: 0 = no
                    // weight set, DEFAULT_WEIGHT_KG), inline editor on
                    // tap. Same validation as before: 30..300 kg, blank
                    // = keep the stored weight, non-blank unparseable =
                    // error, never a silent clear.
                    if (editingWeight) {
                        Text(
                            text = stringResource(R.string.prof_weight),
                            style = MaterialTheme.typography.labelLarge,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(Modifier.height(4.dp))
                        OutlinedTextField(
                            value = weightText,
                            onValueChange = {
                                // C-L3/C-L4: no silent stripping — the old
                                // filter dropped letters and "-", so "abc"
                                // collapsed to a blank (kept the weight yet
                                // still reported "Weight saved") and "-80"
                                // collapsed to 80 and saved. Invalid input
                                // now stays in the field so Save can reject
                                // it with an error. "." and "٫" stay
                                // admittable because decimals are accepted
                                // on Save (C-L6).
                                weightText = it
                                weightError = false
                                weightStatus = null
                            },
                            label = { Text(stringResource(R.string.prof_weight)) },
                            placeholder = { Text(stringResource(R.string.prof_weight_hint)) },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.fillMaxWidth()
                        )
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                // C-L7: disabled until the profile flow has
                                // first emitted — a blank Save before that
                                // would read weight = null and show a
                                // spurious weight error.
                                // D-L7: 56dp high like the other primary
                                // actions.
                                enabled = profile != null,
                                modifier = Modifier.height(56.dp),
                                onClick = {
                                    // This Save reports only about weight
                                    // (weightStatus). The banners are
                                    // cleared INSIDE the coroutine, just
                                    // before this save's own banner is set
                                    // — see the name/city Save for why a
                                    // synchronous clear shows two "Saved"
                                    // banners at once.
                                    // Round 42: a blank field means "keep
                                    // the stored weight", as the error
                                    // string promises ("or leave it
                                    // empty") and as Onboarding's Finish
                                    // does (`?: p.weightKg`). Only a
                                    // non-blank value is validated.
                                    // C-L6: decimals are accepted like
                                    // WeightScreen — the Arabic decimal
                                    // separator '٫' is normalised to '.',
                                    // the value parses as a Double and is
                                    // rounded to the nearest whole kilogram
                                    // for storage (profile weight is an
                                    // Int), so "75.5" saves as 76 instead
                                    // of always erroring.
                                    // C-L3/C-L4/C-L5: a typed value must
                                    // parse AND round into 30..300 — "abc"
                                    // (unparseable), "-80" (negative) and
                                    // "0" (neither blank nor in range) all
                                    // error and save nothing; nothing is
                                    // silently stripped or flipped at
                                    // typing any more. On success the
                                    // editor closes, so the display row
                                    // returns with the updated value.
                                    val normalised = normaliseDigits(weightText.trim()).replace('٫', '.')
                                    val weight: Int? = if (normalised.isBlank()) {
                                        profile?.weightKg
                                    } else {
                                        normalised.toDoubleOrNull()?.roundToInt()?.takeIf { it in 30..300 }
                                    }
                                    if (normalised.isNotBlank() && weight == null) {
                                        // Typed but unparseable or out of
                                        // range (including 0 and negatives):
                                        // error, save nothing.
                                        weightError = true
                                    } else if (weight != null) {
                                        // Round 44: snapshot the field text
                                        // at tap time — the save below
                                        // suspends on the DB write, and the
                                        // resumed coroutine must only
                                        // re-display the kept weight if the
                                        // user has not typed since the tap.
                                        val textAtTap = weightText
                                        scope.launch {
                                            try {
                                                repository.updateProfileAtomically { it.copy(weightKg = weight) }
                                                clearSaveStatuses()
                                                weightStatus = "saved"
                                                weightError = false
                                                // Round 43: re-display the
                                                // kept weight — a blank save
                                                // keeps the stored value, so
                                                // the field must show it
                                                // (e.g. "75"), not stay
                                                // empty under "Saved". A
                                                // typed value is unchanged
                                                // by this (same string back).
                                                // Round 44: only if the
                                                // field is unchanged since
                                                // the tap — text typed
                                                // during the save must
                                                // survive, never be
                                                // overwritten.
                                                // D6 (round 51): an unset
                                                // weight (0) shows blank,
                                                // never "0".
                                                if (weightText == textAtTap) weightText = if (weight == Constants.DEFAULT_WEIGHT_KG) "" else weight.toString()
                                                editingWeight = false
                                            } catch (e: CancellationException) {
                                                throw e
                                            } catch (e: Exception) {
                                                clearSaveStatuses()
                                                weightStatus = "error"
                                            }
                                        }
                                    } else {
                                        // Blank field while the profile has
                                        // not emitted yet (C-L7): the Save
                                        // button is disabled until it does,
                                        // so this is unreachable in practice
                                        // — ignore the tap, never show a
                                        // spurious weight error for it.
                                    }
                                }
                            ) {
                                Text(
                                    stringResource(R.string.common_save),
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            OutlinedButton(
                                onClick = {
                                    // Cancel drops the draft and restores
                                    // the stored value in the field, so a
                                    // half-typed edit never lingers. D6: an
                                    // unset weight shows blank, never "0".
                                    editingWeight = false
                                    weightText = if (weightKg == Constants.DEFAULT_WEIGHT_KG) "" else weightKg.toString()
                                    weightError = false
                                }
                            ) {
                                Text(
                                    stringResource(R.string.common_cancel),
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        if (weightError) {
                            Spacer(Modifier.height(4.dp))
                            Text(
                                stringResource(R.string.dt2_prof_weight_error),
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                        if (weightStatus == "error") {
                            Spacer(Modifier.height(4.dp))
                            Text(
                                stringResource(R.string.dt2_prof_save_error),
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                    } else if (weightKg != Constants.DEFAULT_WEIGHT_KG) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = stringResource(R.string.prof_weight),
                                modifier = Modifier.weight(1f),
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = stringResource(
                                    R.string.prof_weight_value_fmt,
                                    formatNum(weightKg.toLong(), arabic)
                                ),
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                            IconButton(onClick = { editingWeight = true }) {
                                Icon(
                                    Icons.Filled.Edit,
                                    contentDescription = stringResource(R.string.prof_edit_weight)
                                )
                            }
                        }
                        if (weightStatus == "saved") {
                            Text(
                                stringResource(R.string.prof_weight_saved),
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    } else {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = stringResource(R.string.prof_weight),
                                modifier = Modifier.weight(1f),
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = stringResource(R.string.prof_not_set),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                            TextButton(onClick = { editingWeight = true }) {
                                Text(
                                    stringResource(R.string.prof_add),
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        if (weightStatus == "saved") {
                            Text(
                                stringResource(R.string.prof_weight_saved),
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                    // BMI under the height / weight rows (build-30
                    // finding, Mahmoud 2026-12-07): the BMI must be
                    // visible here with no button press. Same
                    // HealthMath computation, value and category as
                    // the Weight screen's BMI card; shown only when
                    // weight AND height both exist, otherwise nothing
                    // (the rows above already show "Not set").
                    // Hidden while either editor is open: the BMI
                    // below must not show the stored weight's value
                    // while the row above it is a draft field.
                    if (weightKg != Constants.DEFAULT_WEIGHT_KG && heightCm != null && !editingHeight && !editingWeight) {
                        val bmi = HealthMath.bmi(weightKg.toDouble(), heightCm)
                        if (bmi != null) {
                            Spacer(Modifier.height(12.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = stringResource(R.string.wgt_bmi),
                                    style = MaterialTheme.typography.labelLarge,
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                Text(
                                    text = formatOneDecimal(bmi, arabic),
                                    style = MaterialTheme.typography.titleLarge,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            // bmiCategory is null for a non-finite BMI:
                            // no category line is shown rather than an
                            // invented one (same guard as WeightScreen).
                            val category = HealthMath.bmiCategory(bmi)
                            if (category != null) {
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    text = stringResource(bmiCategoryRes(category)),
                                    style = MaterialTheme.typography.bodyMedium,
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                            // BMI ranges line (Mahmoud 2026-12-07 ~02:35):
                            // same line as the Weight screen, under the
                            // BMI here too. Same style as WeightScreen
                            // (bodySmall + onSurfaceVariant, one line).
                            Spacer(Modifier.height(4.dp))
                            // BMI ranges line (D12 shrink-to-fit, same
                            // loop as RouteMap's attribution): the full
                            // line must fit on one line, never wrap or
                            // truncate. Measured (Liberation metrics,
                            // conservative vs Roboto): 381 dp at 12sp,
                            // 318 dp at 10sp, 254 dp at 8sp, against
                            // 331 dp (M51 card inner) / 280 dp (360 dp
                            // card inner) — so the loop settles ~9.7sp
                            // on the M51 and ~8.7sp at 360 dp. Floor
                            // 8sp: a 10sp floor would still truncate
                            // on 360 dp-wide phones (318 dp needed vs
                            // 280 dp available), and cutting ~12% of
                            // the label text to fit 10sp there would
                            // harm the medical labels' clarity, so the
                            // strings stay untouched (both locales).
                            val bmiRangesText = stringResource(R.string.wgt_bmi_ranges)
                            var bmiRangesFontSize by remember(bmiRangesText) { mutableStateOf(12.sp) }
                            Text(
                                text = bmiRangesText,
                                style = MaterialTheme.typography.bodySmall,
                                fontSize = bmiRangesFontSize,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis,
                                onTextLayout = { result ->
                                    if (result.hasVisualOverflow) {
                                        bmiRangesFontSize = maxOf(bmiRangesFontSize.value * 0.9f, 8f).sp
                                    }
                                },
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }
            }
            // Weight & BMI screen entry, in the same section as the
            // weight / height rows (it was in settings with the fields).
            Spacer(Modifier.height(8.dp))
            OutlinedButton(
                onClick = { navController.navigate(Routes.WEIGHT) },
                modifier = Modifier.fillMaxWidth().height(56.dp)
            ) {
                // D12: one line, no wrap, Ellipsis.
                Text(
                    stringResource(R.string.wgt_open),
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        item(key = "health_connect") {
            // D13/D14: ONE merged Health Connect option — Samsung Health
            // and Health Connect are not two options (picking one must not
            // cancel the other; it is the same thing). The section is
            // labelled "Samsung Health (Health Connect)" with a clarifying
            // sub-line, and holds the Connect flow, the sync status, and
            // the "Open Samsung Health" helper (which only opens the app so
            // the user can enable step sharing in Settings → Health
            // Connect — Samsung Health has no direct link API, D11).
            // The ONLY "Connected" shown anywhere is the Health Connect
            // link state + last sync below: the old per-card Samsung
            // "Connected" badge was unverifiable and is gone.
            // D12: the label gets its own full-width line — it never shares
            // a row with the Connect button again (that squeeze broke it
            // word-by-word, D12). Buttons sit in a FlowRow and wrap instead
            // of squeezing each other; every button label is one line,
            // no-wrap, Ellipsis.
            // Defect 6: 24 dp, like every other section lead on this screen.
            Spacer(Modifier.height(24.dp))
            // Defect 8: the shared section header.
            SectionTitle(text = stringResource(R.string.prof_health_app))
            Spacer(Modifier.height(8.dp))
            // Defect 8: 24dp soft card.
            MashyCard(modifier = Modifier.fillMaxWidth()) {
                    // D12 shrink-to-fit (same loop as RouteMap's
                    // attribution): "Samsung Health (Health Connect)"
                    // is 354 dp at titleLarge 22sp bold against
                    // 331 dp (M51 card inner) / 280 dp (360 dp card
                    // inner) — the loop settles ~19.8sp on the M51
                    // and ~16.0sp at 360 dp. Title text unchanged.
                    val hcLabelText = stringResource(R.string.prof_hc_merged_label)
                    var hcLabelFontSize by remember(hcLabelText) { mutableStateOf(22.sp) }
                    Text(
                        text = hcLabelText,
                        style = MaterialTheme.typography.titleLarge,
                        fontSize = hcLabelFontSize,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                        onTextLayout = { result ->
                            if (result.hasVisualOverflow) {
                                hcLabelFontSize = maxOf(hcLabelFontSize.value * 0.9f, 10f).sp
                            }
                        }
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        stringResource(R.string.prof_hc_merged_note),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        stringResource(R.string.prof_hc_samsung_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(12.dp))
                    if (profile?.healthConnected == true) {
                        val lastSync = profile?.healthLastSync ?: 0L
                        Text(
                            stringResource(
                                R.string.prof_connected_fmt,
                                if (lastSync > 0) formatDateTimeLocal(lastSync, arabic) else "-"
                            ),
                        )
                        Spacer(Modifier.height(8.dp))
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                modifier = Modifier.height(56.dp),
                                enabled = !syncBusy, onClick = { syncNow() }) {
                                Text(
                                    if (syncBusy) stringResource(R.string.prof_syncing)
                                    else stringResource(R.string.prof_sync_now),
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            OutlinedButton(onClick = { showDisconnectConfirm = true }) {
                                Text(
                                    stringResource(R.string.prof_disconnect),
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            OutlinedButton(onClick = { openSamsungHealth() }) {
                                Text(
                                    stringResource(R.string.prof_samsung_open),
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    } else {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                modifier = Modifier.height(56.dp),
                                enabled = !syncBusy, onClick = { connectApp() }) {
                                Text(
                                    stringResource(R.string.prof_connect_short),
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            OutlinedButton(onClick = { openSamsungHealth() }) {
                                Text(
                                    stringResource(R.string.prof_samsung_open),
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
            }
            // Disconnect feedback lives OUTSIDE the healthConnected block:
            // inside it, the text un-composed the moment disconnect succeeded
            // (healthConnected became false) and the user saw nothing.
            disconnectStatus?.let {
                Spacer(Modifier.height(4.dp))
                Text(
                    if (it == "done") stringResource(R.string.prof_disconnected)
                    else stringResource(R.string.dt2_prof_save_error),
                    color = if (it == "done") MaterialTheme.colorScheme.onSurface
                    else MaterialTheme.colorScheme.error,
                )
            }
            // No "Connected before / Last sync: <old date>" branch: disconnect
            // fully clears the link (H12), so a stale last-sync date can never
            // be shown here.
            syncStatus?.let { status ->
                // D11 silent fix: "denied" is NOT an error display —
                // it renders no status text and no error colour (see
                // the syncText when below); the Connect / Retry button
                // is the only affordance on that path.
                val isError = status == "failed" ||
                    status == "hc_not_installed" || status == "hc_unavailable" ||
                    status == "hc_update_required" || status == "hc_unsupported" ||
                    status == "hc_unreachable"
                // Unknown / empty status renders nothing at all (no Spacer,
                // no empty Text): the old else -> "" still emitted both.
                // The retry blocks below only match known statuses, so they
                // are unaffected.
                val syncText = when {
                        status.startsWith("added:") -> {
                            // R15 sweep: plurals — the added-steps count
                            // governs.
                            val addedSteps =
                                status.removePrefix("added:").toLongOrNull() ?: 0L
                            pluralStringResource(
                                R.plurals.prof_synced_fmt,
                                addedSteps.toInt(),
                                formatNum(addedSteps, arabic)
                            )
                        }
                        status == "none" -> stringResource(R.string.prof_sync_no_new)
                        status == "failed" -> stringResource(R.string.prof_sync_failed)
                        // D11 silent fix: "denied" has no branch here —
                        // it falls through to else -> null, so no status
                        // text (and no Spacer / Text) is emitted at all.
                        // The internal "denied" token is unchanged, and
                        // the Retry button branch below still matches it.
                        // D4 (round 51): same legacy alias as Onboarding —
                        // "hc_unavailable" is only ever a pre-round-51 saved
                        // value now; it renders as not-installed + Install.
                        status == "hc_not_installed" || status == "hc_unavailable" -> stringResource(R.string.prof_hc_unavailable)
                        status == "hc_update_required" -> stringResource(R.string.prof_hc_update_required)
                        status == "hc_unsupported" -> stringResource(R.string.prof_hc_unsupported)
                        status == "hc_unreachable" -> stringResource(R.string.prof_hc_unreachable)
                        status == "no_linked_app" -> stringResource(R.string.prof_no_linked_app)
                        else -> null
                    }
                if (syncText != null) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        syncText,
                        color = if (isError) MaterialTheme.colorScheme.error
                        else MaterialTheme.colorScheme.onSurface,
                    )
                }
                if (status == "hc_not_installed" || status == "hc_unavailable" ||
                    status == "hc_update_required"
                ) {
                    Spacer(Modifier.height(8.dp))
                    // R50: FlowRow, not Row — same borderline shape as the
                    // Onboarding Install/Retry pair.
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        // D4 (round 51): the button is derived from the
                        // status itself, never from a stored hcCanInstall
                        // flag (removed — D4-4): not-installed always offers
                        // Install, an outdated provider always offers Update,
                        // so no stale flag can ever hide the button.
                        Button(
                            // D11: leaving Mashy for the Play Store — the
                            // return re-sync re-probes and reports the link
                            // result.
                            // D-L7 (round 4): 56dp high like the other
                            // primary actions.
                            modifier = Modifier.height(56.dp),
                            onClick = {
                                // The flag is set only if the Play Store (or
                                // fallback browser) actually opened — a failed
                                // launch must not arm the ON_RESUME re-sync.
                                leftForExternalApp =
                                    HealthConnectManager.openHealthConnectInPlayStore(context)
                            }
                        ) {
                            Text(
                                stringResource(
                                    if (status == "hc_update_required") R.string.prof_hc_update
                                    else R.string.prof_hc_install
                                ),
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        OutlinedButton(
                            enabled = lastAttemptKey != null && !syncBusy,
                            onClick = { connectApp() }
                        ) {
                            Text(
                                stringResource(R.string.common_retry),
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                } else if (status == "denied" || status == "failed" || status == "hc_unreachable") {
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(
                        // D-L7 (round 4): 56dp high like the other primary
                        // actions — this Retry is the SOLE action of its
                        // denied/failed/unreachable state, not a side-by-side
                        // pair member like the Install/Retry one above.
                        modifier = Modifier.height(56.dp),
                        enabled = lastAttemptKey != null && !syncBusy,
                        onClick = { connectApp() }
                    ) {
                        // D12: one line, no wrap, Ellipsis — like the
                        // Install/Retry pair above.
                        Text(
                            stringResource(R.string.common_retry),
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            Text(
                stringResource(R.string.prof_sync_note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        item(key = "history") {
            // ---- walk history -------------------------------------------------------------
            Spacer(Modifier.height(24.dp))
            // Defect 8: the shared section header.
            SectionTitle(text = stringResource(R.string.prof_history))
            historyStatus?.let {
                Spacer(Modifier.height(4.dp))
                Text(
                    stringResource(it),
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (historyLoadError) {
                Spacer(Modifier.height(4.dp))
                Text(
                    stringResource(R.string.dt2_his_load_error),
                    color = MaterialTheme.colorScheme.error,
                )
            }
            Spacer(Modifier.height(8.dp))
            if (history.isEmpty() && !historyLoading) {
                Text(
                    stringResource(R.string.prof_no_walks),
                )
            }
            for (walk in history) {
                HistoryRow(
                    walk = walk,
                    arabic = arabic,
                    weightKg = profile?.weightKg ?: Constants.DEFAULT_WEIGHT_KG,
                    deleteEnabled = !deleteWalkBusy,
                    onDelete = { deleteWalk = walk }
                )
                Spacer(Modifier.height(8.dp))
            }
            if (historyHasMore) {
                OutlinedButton(
                    enabled = !historyLoading,
                    onClick = { loadHistory(reset = false) },
                    modifier = Modifier.fillMaxWidth().height(56.dp)
                ) {
                    // D12: one line, no wrap, Ellipsis.
                    Text(
                        stringResource(R.string.common_load_more),
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            // Full History and Report screens exist but had no entry point
            // anywhere in the app — these buttons open them.
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = { navController.navigate(Routes.HISTORY) },
                    modifier = Modifier.weight(1f)
                ) {
                    // D12: each label shares a half-width button — one
                    // line, no wrap, Ellipsis.
                    Text(
                        stringResource(R.string.prof_view_history),
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                OutlinedButton(
                    onClick = { navController.navigate(Routes.report("week")) },
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        stringResource(R.string.prof_view_reports),
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        item(key = "settings") {
            // ---- settings -------------------------------------------------------------------
            Spacer(Modifier.height(24.dp))
            // Defect 8: the shared section header.
            SectionTitle(text = stringResource(R.string.prof_settings))
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = nameText,
                onValueChange = { nameText = it; nameCityError = null; nameCityStatus = null },
                label = { Text(stringResource(R.string.ob_name_label)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = cityText,
                onValueChange = { cityText = it; nameCityError = null; nameCityStatus = null },
                label = { Text(stringResource(R.string.ob_city_label)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(8.dp))
            Button(
                // D-L7 (round 4): 56dp high like the other primary actions.
                modifier = Modifier.height(56.dp),
                onClick = {
                    // This Save reports only about name/city (nameCityStatus).
                    // The banners are cleared INSIDE the coroutine, just
                    // before this save's own banner is set (as the avatar /
                    // goal / language saves do): clearing them synchronously
                    // here let a goal/avatar/language save completing in
                    // the window set its "Saved" first, and this save then
                    // set its own — two "Saved" banners at once.
                    when {
                        nameText.isBlank() -> nameCityError = R.string.ob_name_required
                        cityText.isBlank() -> nameCityError = R.string.ob_city_required
                        else -> {
                            nameCityError = null
                            scope.launch {
                                try {
                                    repository.updateProfileAtomically {
                                        it.copy(
                                            name = nameText.trim(),
                                            city = cityText.trim()
                                        )
                                    }
                                    clearSaveStatuses()
                                    nameCityStatus = "saved"
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (e: Exception) {
                                    clearSaveStatuses()
                                    nameCityStatus = "error"
                                }
                            }
                        }
                    }
                }
            ) {
                Text(
                    stringResource(R.string.common_save),
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
            }
            nameCityError?.let {
                Spacer(Modifier.height(4.dp))
                // B2 (QA #20): error text wraps, never truncates.
                Text(
                    stringResource(it),
                    color = MaterialTheme.colorScheme.error
                )
            }
            if (nameCityStatus == "saved") {
                Spacer(Modifier.height(4.dp))
                Text(
                    stringResource(R.string.prof_saved),
                )
            }
            if (nameCityStatus == "error") {
                Spacer(Modifier.height(4.dp))
                Text(
                    stringResource(R.string.dt2_prof_save_error),
                    color = MaterialTheme.colorScheme.error,
                )
            }
            Spacer(Modifier.height(16.dp))
            AvatarPicker(
                avatarUri = profile?.avatarUri,
                avatarIndex = profile?.avatarIndex ?: -1,
                name = profile?.name ?: "",
                onPickPhoto = { photoPickerLauncher.launch("image/*") },
                onRemovePhoto = {
                    // Invalidate any photo copy still in flight: the
                    // removal must not be undone when that copy lands.
                    avatarPickGen += 1
                    scope.launch {
                        try {
                            // Keep avatarIndex: removing the photo only drops
                            // the photo; the illustrated avatar is the fallback.
                            val previous = repository.getProfile()
                            // The removed photo is about to become
                            // unreferenced: delete its private file BEFORE
                            // the save (L-28) instead of orphaning it — a
                            // crash after the save would leave it behind.
                            // File I/O off Main (canonicalPath + delete).
                            withContext(Dispatchers.IO) {
                                deletePrivateAvatarFile(context, previous.avatarUri)
                            }
                            repository.updateProfileAtomically { it.copy(avatarUri = null) }
                            clearSaveStatuses()
                            settingsStatus = "saved"
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            clearSaveStatuses()
                            settingsStatus = "error"
                        }
                    }
                },
                onPickIllustrated = { pickIllustratedAvatar(it) }
            )
            Spacer(Modifier.height(16.dp))
            Text(
                stringResource(R.string.prof_language),
                style = MaterialTheme.typography.labelLarge,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = language == "en",
                    enabled = !languageSaving,
                    onClick = {
                        // P-4: synchronous check-and-set — enabled alone
                        // does not stop a second tap landing before
                        // recomposition. A failed persist needs no revert
                        // here (unlike Onboarding): the language comes
                        // from the profile flow, so the chip shows the
                        // stored language — except for a legacy unknown
                        // value, which the normalised `language` val
                        // above displays as "en" (display only; the DB
                        // still holds the unknown value until a chip
                        // is tapped).
                        if (languageSaving) return@FilterChip
                        languageSaving = true
                        scope.launch {
                            try {
                                repository.updateProfileAtomically { it.copy(language = "en") }
                                clearSaveStatuses()
                                settingsStatus = "saved"
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                clearSaveStatuses()
                                settingsStatus = "error"
                            } finally {
                                languageSaving = false
                            }
                        }
                    },
                    label = { Text(stringResource(R.string.ob_lang_en)) }
                )
                FilterChip(
                    selected = language == "ar",
                    enabled = !languageSaving,
                    onClick = {
                        if (languageSaving) return@FilterChip
                        languageSaving = true
                        scope.launch {
                            try {
                                repository.updateProfileAtomically { it.copy(language = "ar") }
                                clearSaveStatuses()
                                settingsStatus = "saved"
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                clearSaveStatuses()
                                settingsStatus = "error"
                            } finally {
                                languageSaving = false
                            }
                        }
                    },
                    label = { Text(stringResource(R.string.ob_lang_ar)) }
                )
            }
            Text(
                stringResource(R.string.prof_lang_note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(16.dp))
            Text(
                text = stringResource(R.string.prof_goal) + ": " +
                    formatNum(goalState.toLong(), arabic),
                style = MaterialTheme.typography.labelLarge,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
            // Goal presets wrap like the Onboarding chips (FlowRow):
            // five chips in one Row overflowed on narrow screens.
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (preset in Constants.GOAL_PRESETS) {
                    FilterChip(
                        selected = goalState == preset,
                        onClick = { saveGoal(preset) },
                        label = { Text(formatNum(preset.toLong(), arabic)) }
                    )
                }
            }
            Slider(
                value = goalSlider,
                onValueChange = {
                    goalSlider = it
                    goalState = (it / 1000).toInt() * 1000
                },
                onValueChangeFinished = { saveGoal(goalState) },
                valueRange = 3000f..20000f,
                steps = 16,
                modifier = Modifier.fillMaxWidth()
            )
            // ---- D19: goals -------------------------------------------------------
            // The old challenge presets (weekly 56,000 / monthly 20 days)
            // live here now as GOALS, not as challenges the user never
            // joined. Daily is the user's own goal setting (goalState,
            // live — change the presets/slider above and this row follows);
            // weekly is that goal x 7; monthly goal days has NO stored
            // setting in ProfileEntity, so 20 is the example value (the
            // middle of the old 15/20/25 presets and the old seed value)
            // — the note above says so, honestly. Each goal row carries
            // the badge tied to it, reusing the badge grid's own data and
            // rendering (Levels.badgesFor / allFixedBadges, same resId +
            // qty plural path as the grid at the end of this screen, no new
            // badge art): the
            // highest badge of that kind earned so far, or the next one to
            // unlock, shown with prof_locked. Streak badges track hitting
            // the daily goal day after day; km badges track the weekly
            // distance; walks badges track finishing walks across the
            // month. D12: every label row here is shrink-to-fit
            // (maxLines = 1, softWrap = false, Ellipsis), never wrapped
            // into a narrow column.
            val weeklyGoal = goalState * 7
            val monthlyGoalDays = 20
            // Badge name through the grid's own R16 path (plurals for
            // streak/walks badges, plain string for the km badge).
            val goalBadgeName: @Composable (Levels.Badge) -> String = { badge ->
                if (badge.nameResId != 0) {
                    if (badge.qty != 0) pluralStringResource(badge.nameResId, badge.qty, badge.arg)
                    else stringResource(badge.nameResId, badge.arg)
                } else badge.name
            }
            // Highest earned badge of this kind, or the next one to unlock.
            fun goalBadge(prefix: String): Pair<Levels.Badge, Boolean> {
                val topEarned = earnedBadges.filter { it.id.startsWith(prefix) }.lastOrNull()
                if (topEarned != null) return topEarned to true
                val next = allBadges.firstOrNull { it.id.startsWith(prefix) && it.id !in earnedIds }
                return (next ?: allBadges.first { it.id.startsWith(prefix) }) to false
            }
            Spacer(Modifier.height(16.dp))
            // Defect 8: the shared section header.
            SectionTitle(text = stringResource(R.string.prof_goal_title))
            Text(
                text = stringResource(R.string.prof_goal_note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(8.dp))
            // Daily goal (the user's own setting) + its streak badge.
            // Defect 8: 24dp soft card, 20dp inner padding.
            MashyCard(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = stringResource(R.string.prof_goal_daily),
                            style = MaterialTheme.typography.labelLarge,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            text = pluralStringResource(
                                R.plurals.common_steps_fmt,
                                goalState,
                                formatNum(goalState.toLong(), arabic)
                            ),
                            style = MaterialTheme.typography.bodyMedium,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                    val (dailyBadge, dailyBadgeEarned) = goalBadge("streak-")
                    Text(
                        text = goalBadgeName(dailyBadge) +
                            if (dailyBadgeEarned) "" else " · " + stringResource(R.string.prof_locked),
                        style = MaterialTheme.typography.bodySmall,
                        color = if (dailyBadgeEarned) MaterialTheme.colorScheme.onSurface else Color.Gray,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.fillMaxWidth()
                    )
            }
            // Weekly goal (daily goal x 7) + its distance badge.
            // Defect 8: 24dp soft card, 20dp inner padding.
            MashyCard(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = stringResource(R.string.prof_goal_weekly),
                            style = MaterialTheme.typography.labelLarge,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            text = pluralStringResource(
                                R.plurals.ch_preset_weekly_fmt,
                                weeklyGoal,
                                formatNum(weeklyGoal.toLong(), arabic)
                            ),
                            style = MaterialTheme.typography.bodyMedium,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                    val (weeklyBadge, weeklyBadgeEarned) = goalBadge("km-")
                    Text(
                        text = goalBadgeName(weeklyBadge) +
                            if (weeklyBadgeEarned) "" else " · " + stringResource(R.string.prof_locked),
                        style = MaterialTheme.typography.bodySmall,
                        color = if (weeklyBadgeEarned) MaterialTheme.colorScheme.onSurface else Color.Gray,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.fillMaxWidth()
                    )
            }
            // Monthly goal days (example: 20) + its walks badge.
            // Defect 8: 24dp soft card, 20dp inner padding.
            MashyCard(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = stringResource(R.string.prof_goal_monthly),
                            style = MaterialTheme.typography.labelLarge,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            text = pluralStringResource(
                                R.plurals.ch_preset_monthly_fmt,
                                monthlyGoalDays,
                                formatNum(monthlyGoalDays.toLong(), arabic)
                            ),
                            style = MaterialTheme.typography.bodyMedium,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                    val (monthlyBadge, monthlyBadgeEarned) = goalBadge("walks-")
                    Text(
                        text = goalBadgeName(monthlyBadge) +
                            if (monthlyBadgeEarned) "" else " · " + stringResource(R.string.prof_locked),
                        style = MaterialTheme.typography.bodySmall,
                        color = if (monthlyBadgeEarned) MaterialTheme.colorScheme.onSurface else Color.Gray,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.fillMaxWidth()
                    )
            }

            // Shared status for the avatar / goal / language saves only —
            // the name/city Save above reports through its own state, and
            // the height / weight Saves live in the height-weight card
            // above settings with their own states too.
            if (settingsStatus == "saved") {
                Spacer(Modifier.height(4.dp))
                Text(
                    stringResource(R.string.prof_saved),
                )
            }
            if (settingsStatus == "error") {
                Spacer(Modifier.height(4.dp))
                Text(
                    stringResource(R.string.dt2_prof_save_error),
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }

        item(key = "step_source") {
            // ---- step source ------------------------------------------------------------------
            Spacer(Modifier.height(24.dp))
            // Defect 8: the shared section header.
            SectionTitle(text = stringResource(R.string.prof_step_source))
            Spacer(Modifier.height(8.dp))
            // Today's per-source breakdown: live walks, background sensor steps,
            // Health Connect imports and manual entries are separate buckets (H11).
            todayRow?.let { row ->
                if (row.steps > 0) {
                    // D12: one line, no wrap, Ellipsis (round 3, L-5).
                    Text(
                        stringResource(R.string.prof_breakdown_title),
                        style = MaterialTheme.typography.labelLarge,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        stringResource(
                            R.string.prof_breakdown_fmt,
                            formatNum(row.liveWalkSteps, arabic),
                            formatNum(row.backgroundSteps, arabic),
                            formatNum(row.healthSteps, arabic),
                            formatNum(row.manualSteps, arabic)
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(8.dp))
                }
            }
            // D17: Built-in is ALWAYS ON and can never be turned off — it
            // is the foundation, not a choice, so it is shown as a
            // non-toggleable row, never a chip/radio/toggle. Health Connect
            // (merged section below) and Manual (fallback below) add steps
            // ON TOP of it; they never replace it or switch it off.
            // D12: the label shares its row with the "Always on" badge, so
            // both shrink to one line (maxLines=1, softWrap=false,
            // Ellipsis) instead of wrapping/breaking apart.
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    stringResource(R.string.prof_source_builtin),
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    stringResource(R.string.prof_source_always_on),
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Text(
                stringResource(R.string.prof_source_builtin_note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(16.dp))
            // Manual entry (H1/D16): date + steps, wired to addManualSteps().
            // Always shown — it is the fallback for when the built-in
            // sensor does not count steps, not a source that replaces
            // Built-in (D17: Built-in stays on; Manual adds on top).
            // Defect 8: the manual-entry sub-title is bold, one line (D12).
            Text(
                stringResource(R.string.prof_manual_title),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                stringResource(R.string.prof_source_manual_note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = manualDate,
                onValueChange = {
                    // A4-1: same door filter as the steps field below —
                    // Devanagari digits are not normalisable (see
                    // isNormalisableDigit), so reject them — and anything
                    // but the '-' separator — at input instead of
                    // surfacing the generic manual error at parse.
                    manualDate = it.filter { c -> isNormalisableDigit(c) || c == '-' }
                    manualStatus = null
                },
                label = { Text(stringResource(R.string.prof_manual_date)) },
                placeholder = { Text(stringResource(R.string.prof_manual_date_hint)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(8.dp))
            OutlinedButton(
                onClick = {
                    showDatePicker(context, normaliseDigits(manualDate.trim())) {
                        manualDate = it
                        manualStatus = null
                    }
                }
            ) {
                Text(
                    stringResource(R.string.prof_manual_pick_date),
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = manualStepsText,
                onValueChange = {
                    manualStepsText = it.filter { c -> isNormalisableDigit(c) }
                    manualStatus = null
                },
                label = { Text(stringResource(R.string.prof_manual_steps)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(8.dp))
            Button(
                // D-L7 (round 4): 56dp high like the other primary actions.
                modifier = Modifier.height(56.dp),
                enabled = !manualBusy,
                onClick = {
                    // Synchronous guard: the enabled flag alone does not
                    // stop a second tap landing before recomposition.
                    if (manualBusy) return@Button
                    val steps = normaliseDigits(manualStepsText).toIntOrNull()
                    // LOW-3 (round 24): strict parse — Dates.parse is
                    // SMART and silently resolves "2026-02-30" to
                    // 2026-02-28, crediting the steps to a different
                    // date than typed. parseStrictIsoDate returns null
                    // for an impossible date, so the existing check
                    // below reports manualStatus = "error".
                    // Arabic-Indic digits in the date field normalise
                    // just like steps/weight (previously only those did).
                    val parsed = parseStrictIsoDate(normaliseDigits(manualDate.trim()))
                    // 0 steps is not a successful entry: it used to report
                    // "added" while adding nothing.
                    if (steps == null || steps <= 0 || parsed == null ||
                        parsed.isAfter(Dates.todayLocalDate())
                    ) {
                        manualStatus = "error"
                    } else {
                        manualBusy = true
                        scope.launch {
                            try {
                                repository.addManualSteps(Dates.format(parsed), steps)
                                manualStatus = "added:$steps:${Dates.format(parsed)}"
                                manualStepsText = ""
                            } catch (e: CancellationException) {
                                throw e
                            } catch (_: Exception) {
                                manualStatus = "error"
                            } finally {
                                manualBusy = false
                            }
                        }
                    }
                }
            ) {
                Text(
                    stringResource(R.string.prof_manual_add),
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
            }
            manualStatus?.let {
                Spacer(Modifier.height(4.dp))
                Text(
                    when {
                        it.startsWith("added:") -> {
                            val parts = it.removePrefix("added:").split(":")
                            // R15 sweep: plurals — the added-steps
                            // count governs.
                            val addedSteps =
                                parts.getOrNull(0)?.toIntOrNull() ?: 0
                            pluralStringResource(
                                R.plurals.prof_manual_added_fmt,
                                addedSteps,
                                formatNum(addedSteps, arabic),
                                formatDisplayDate(parts.getOrNull(1) ?: "", arabic)
                            )
                        }
                        else -> stringResource(R.string.prof_manual_error)
                    },
                    color = if (it == "error") MaterialTheme.colorScheme.error
                    else MaterialTheme.colorScheme.onSurface,
                )
            }
        }

        item(key = "account") {
            // ---- account (Firebase login) -------------------------------------------
            // Signed-in state comes from the LIVE Firebase user flow
            // (AuthRepository.currentUser, kept in sync by an
            // AuthStateListener) — never from a stored flag and never from
            // a remember-initialised currentUid() snapshot, which only
            // re-reads on ON_RESUME and goes stale when the session
            // changes elsewhere (m2). The method shown here is the local
            // profile's stored authMethod (written by AuthRepository at
            // sign-in); the id line is the live Firebase user's
            // email/phone, with the stored authId only as a fallback. An
            // unknown or blank method string falls back to the generic
            // signed-in line rather than inventing a method name. Sign-out
            // is two-tap and goes through AuthRepository.signOut(), which
            // also clears the local firebaseUid — this screen never clears
            // it itself.
            // Live Firebase user (email / phone for the account line below,
            // and the signed-in gate). Declared here, unconditionally: a
            // collectAsState inside the signed-in branch would be a
            // conditional composable call.
            val authUser by AppContainer.authRepository.currentUser.collectAsState()
            var signOutArmed by remember { mutableStateOf(false) }
            var signOutBusy by remember { mutableStateOf(false) }
            // LOW: rememberSaveable, not remember — a rotation landing
            // after auth.signOut() but before the Room unlink result would
            // otherwise write the error into a detached state object and
            // the fresh composition would show the signed-out branch with
            // no error (local profile still linked). Int? is Bundle-safe.
            var signOutErrorRes by rememberSaveable { mutableStateOf<Int?>(null) }
            LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
                signOutArmed = false
            }
            // Defect 6: 24 dp, like every other section lead on this screen.
            Spacer(Modifier.height(24.dp))
            // Defect 8: the shared section header.
            SectionTitle(text = stringResource(R.string.login_account_title))
            Spacer(Modifier.height(8.dp))
            // Defect 8: 24dp soft card.
            MashyCard(modifier = Modifier.fillMaxWidth()) {
                    // m2: gated on the live authUser flow, not on a
                    // remember-initialised uid snapshot.
                    if (authUser != null) {
                        // authMethod is a stored String: compare the raw
                        // value, not the AuthMethod enum (NONE, GOOGLE,
                        // PHONE, EMAIL). An unrecognised value shows the
                        // generic line.
                        val methodLabel = when (profile?.authMethod) {
                            "GOOGLE" -> stringResource(R.string.login_method_google)
                            "PHONE" -> stringResource(R.string.login_method_phone)
                            "EMAIL" -> stringResource(R.string.login_method_email)
                            else -> null
                        }
                        Text(
                            text = if (methodLabel != null) {
                                stringResource(R.string.login_signed_in_via_fmt, methodLabel)
                            } else {
                                stringResource(R.string.login_signed_in)
                            },
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                        // The email/phone comes from the live Firebase user;
                        // the stored authId is only the fallback — linkProfile
                        // writes authId = UID at sign-in, so it is usually
                        // the UID; a blank id must simply hide the line,
                        // never render as an empty row.
                        val accountId = authUser?.email?.takeIf { it.isNotBlank() }
                            ?: authUser?.phoneNumber?.takeIf { it.isNotBlank() }
                            ?: profile?.authId.orEmpty()
                        if (accountId.isNotBlank()) {
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = accountId,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Spacer(Modifier.height(12.dp))
                        OutlinedButton(
                            onClick = {
                                if (signOutBusy) return@OutlinedButton
                                if (!signOutArmed) {
                                    signOutArmed = true
                                    return@OutlinedButton
                                }
                                signOutArmed = false
                                signOutErrorRes = null
                                signOutBusy = true
                                scope.launch {
                                    try {
                                        // m4: 30 s timeout like LoginScreen —
                                        // a hung unlink must end in a visible
                                        // error, not a forever spinner. m3:
                                        // signOut() returns false when the
                                        // local unlink write failed; only a
                                        // true result means signed out (the
                                        // branch itself follows the live
                                        // authUser flow, so no local uid flag
                                        // is cleared here).
                                        val unlinked = withTimeoutOrNull(SIGN_OUT_TIMEOUT_MS) {
                                            AppContainer.authRepository.signOut()
                                        }
                                        when (unlinked) {
                                            true -> { /* authUser flow flips the branch */ }
                                            false -> signOutErrorRes =
                                                R.string.login_error_sign_out
                                            null -> signOutErrorRes =
                                                R.string.login_error_timeout
                                        }
                                    } catch (e: CancellationException) {
                                        throw e
                                    } catch (_: Exception) {
                                        signOutErrorRes = R.string.login_error_sign_out
                                    } finally {
                                        signOutBusy = false
                                    }
                                }
                            },
                            enabled = !signOutBusy,
                            modifier = Modifier.fillMaxWidth().height(56.dp)
                        ) {
                            if (signOutBusy) {
                                CircularProgressIndicator(
                                    modifier = Modifier
                                        .size(18.dp)
                                        .padding(end = 8.dp)
                                )
                            }
                            Text(
                                text = stringResource(
                                    if (signOutArmed) R.string.login_sign_out_tap_again
                                    else R.string.login_sign_out
                                ),
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    } else {
                        Text(
                            text = stringResource(R.string.login_sign_in_needed_note),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.height(12.dp))
                        Button(
                            onClick = {
                                // A stale sign-out error must not survive a
                                // fresh sign-in: the error renders below the
                                // card now, outside the authUser branch.
                                signOutErrorRes = null
                                navController.navigate(Routes.login(Routes.LOGIN_MODE_SIGNIN))
                            },
                            // D-L7 (round 4): 56dp high like the other
                            // primary actions.
                            modifier = Modifier.fillMaxWidth().height(56.dp)
                        ) {
                            Text(
                                text = stringResource(R.string.login_sign_in),
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
            }
            // MINOR-1: the sign-out error renders OUTSIDE the authUser
            // branch (same pattern as disconnectStatus below): signOut()
            // signs out of Firebase first and only then runs the Room
            // unlink, so by the time the unlink result sets this value the
            // signed-in branch has already un-composed — rendered inside
            // it, the error was never seen.
            signOutErrorRes?.let {
                Spacer(Modifier.height(8.dp))
                // B2 (QA #20): error text wraps, never truncates.
                Text(
                    text = stringResource(it),
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodyMedium
                )
            }
        }

        item(key = "contacts") {
            // ---- trusted contacts ---------------------------------------------------------------
            Spacer(Modifier.height(24.dp))
            // Defect 8: the shared section header.
            SectionTitle(text = stringResource(R.string.prof_contacts))
            // S1 channel choice (default unset).
            Text(
                stringResource(R.string.sos_channel_title),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
            if (sosChannel == null) {
                Text(stringResource(R.string.sos_channel_unset))
            }
            // Full-width stacked: the exact channel labels are long
            // and must not squeeze/wrap inside half-width chips (D12).
            FilterChip(
                selected = sosChannel == SosChannel.SMS,
                onClick = { pickSosChannel(SosChannel.SMS) },
                label = { Text(stringResource(R.string.sos_channel_sms), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis) },
                modifier = Modifier.fillMaxWidth()
            )
            FilterChip(
                selected = sosChannel == SosChannel.WHATSAPP,
                onClick = { pickSosChannel(SosChannel.WHATSAPP) },
                label = { Text(stringResource(R.string.sos_channel_whatsapp), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis) },
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(12.dp))
            if (contacts.isEmpty()) {
                Text(
                    stringResource(R.string.prof_no_contacts),
                )
            }
            for (contact in contacts) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        // D12: name/phone share the row with the Delete
                        // button — one line each, no wrap, Ellipsis, so a
                        // long name can never squeeze into a narrow column.
                        Text(
                            contact.name,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            contact.phone,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    OutlinedButton(onClick = { deleteContact = contact }) {
                        Text(
                            stringResource(R.string.common_delete),
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
            if (contactDeleteError) {
                Spacer(Modifier.height(4.dp))
                Text(
                    stringResource(R.string.dt2_prof_delete_error),
                    color = MaterialTheme.colorScheme.error,
                )
            }
            Spacer(Modifier.height(12.dp))
            OutlinedTextField(
                value = contactName,
                onValueChange = { contactName = it; contactStatus = null },
                label = { Text(stringResource(R.string.prof_contact_name)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = contactPhone,
                onValueChange = { contactPhone = it; contactStatus = null },
                label = { Text(stringResource(R.string.prof_contact_phone)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(8.dp))
            Button(
                // D-L7 (round 4): 56dp high like the other primary actions.
                modifier = Modifier.height(56.dp),
                enabled = !contactBusy,
                onClick = {
                    // Synchronous guard: the enabled flag alone does not stop
                    // a second tap landing before recomposition.
                    if (contactBusy) return@Button
                    contactBusy = true
                    scope.launch {
                        try {
                            val result = features.addContact(contactName, contactPhone)
                            if (result.isSuccess) {
                                contactName = ""
                                contactPhone = ""
                                contactStatus = "added"
                            } else {
                                contactStatus = "error"
                            }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            contactStatus = "error"
                        } finally {
                            contactBusy = false
                        }
                    }
                }
            ) {
                Text(
                    if (contactBusy) stringResource(R.string.prof_adding)
                    else stringResource(R.string.prof_add),
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (contactStatus == "error") {
                Spacer(Modifier.height(4.dp))
                Text(
                    stringResource(R.string.prof_contact_error),
                    color = MaterialTheme.colorScheme.error,
                )
            }
            if (contactStatus == "added") {
                Spacer(Modifier.height(4.dp))
                Text(
                    stringResource(R.string.prof_contact_added),
                )
            }
        }

        item(key = "notifications") {
            // ---- notification preferences ------------------------------------------------------------
            Spacer(Modifier.height(24.dp))
            // Defect 8: the shared section header.
            SectionTitle(text = stringResource(R.string.prof_notifications))
            // (No "mute friend notifications" switch: the profile field exists
            // and is backed up, but no friend/chat notification type exists
            // anywhere, so the switch was a placebo. Removed, not wired to an
            // invented notification type. The mute-requests switch below is
            // real — walk-request notifications exist.)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                // D12: the label shares the row with the Switch — one
                // line, no wrap, Ellipsis instead of wrapping/breaking apart.
                Text(
                    stringResource(R.string.prof_mute_requests),
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
                Switch(
                    checked = profile?.muteRequestNotifications == true,
                    onCheckedChange = { checked ->
                        scope.launch {
                            try {
                                repository.updateProfileAtomically { it.copy(muteRequestNotifications = checked) }
                                notifError = false
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                notifError = true
                            }
                        }
                    }
                )
            }
            // Step-counting notification toggle: hides JUST the persistent
            // "counting your steps" foreground notification, never the
            // alerts channel (reminders, walk requests, SOS, sync keep
            // working) and never step counting itself. The flip is
            // synchronous — setStepNotificationShown writes the preference
            // and recreates the walk channel (IMPORTANCE_NONE when hidden,
            // IMPORTANCE_LOW when shown), then refreshNotification re-posts
            // the foreground notification at once, so the change applies
            // immediately instead of waiting for the next step event.
            // No setOngoing change: the notification stays ongoing and not
            // swipe-dismissible — this toggle is the only off-switch.
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                // D12: the label shares the row with the Switch — one
                // line, no wrap, Ellipsis instead of wrapping/breaking apart.
                Text(
                    stringResource(R.string.prof_show_step_notification),
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
                Switch(
                    checked = showStepNotification,
                    onCheckedChange = { checked ->
                        showStepNotification = checked
                        Notifications.setStepNotificationShown(context, checked)
                        TrackingService.refreshNotification(context)
                    }
                )
            }
            Text(
                stringResource(R.string.prof_show_step_notification_note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            // BP: nearby Walk Now alerts opt-in. The note below is
            // the consent text: coarse ~5 km cell shared with the
            // notification service, never exact location, never
            // stored on the profile, force-stop honesty. The flip
            // subscribes/unsubscribes the wn_<gh5> topic at once
            // (PushTopics); with no Worker deployed yet the
            // preference saves but nothing subscribes.
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                // D12: label shares the row with the Switch — one
                // line, shrink/ellipsis instead of wrapping apart.
                Text(
                    stringResource(R.string.prof_push_nearby),
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
                Switch(
                    checked = pushNearbyOptIn,
                    // BP honesty: until the Worker is deployed and
                    // its URL configured, nearby alerts cannot
                    // arrive — the switch is disabled and the note
                    // below says so instead of promising alerts.
                    // (Still enabled while ON, so a previous
                    // opt-in can always be turned back off.)
                    enabled = PushPolicy.isPushConfigured(BuildConfig.PUSH_WORKER_URL) ||
                        pushNearbyOptIn,
                    onCheckedChange = { checked ->
                        pushNearbyOptIn = checked
                        PushTopics.setOptedIn(context, checked)
                    }
                )
            }
            Text(
                stringResource(
                    if (PushPolicy.isPushConfigured(BuildConfig.PUSH_WORKER_URL)) {
                        R.string.prof_push_nearby_note
                    } else {
                        R.string.prof_push_nearby_note_unavailable
                    }
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            // B0: honest state when the notifications permission is
            // denied — alerts then only appear inside the app, and
            // this section (where notification preferences live) is
            // where it is said and fixed, not a launch dialog.
            if (!notificationsGranted) {
                Spacer(Modifier.height(12.dp))
                Text(
                    stringResource(R.string.perm_notifications_title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    stringResource(R.string.perm_notifications_body),
                    style = MaterialTheme.typography.bodyMedium
                )
                Spacer(Modifier.height(8.dp))
                Button(
                    onClick = {
                        if (notificationsPermissionBusy) return@Button
                        notificationsPermissionBusy = true
                        try {
                            notificationsPermissionLauncher.launch(
                                Manifest.permission.POST_NOTIFICATIONS
                            )
                        } catch (_: Exception) {
                            notificationsPermissionBusy = false
                        }
                    },
                    enabled = !notificationsPermissionBusy,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        stringResource(R.string.perm_allow_notifications),
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(Modifier.height(8.dp))
                OutlinedButton(
                    onClick = {
                        try {
                            context.startActivity(
                                Intent(
                                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                    Uri.fromParts("package", context.packageName, null)
                                )
                            )
                        } catch (_: Exception) {
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        stringResource(R.string.live_open_settings),
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            if (notifError) {
                Spacer(Modifier.height(4.dp))
                Text(
                    stringResource(R.string.dt2_prof_save_error),
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }

        item(key = "block_list") {
            // ---- block list ------------------------------------------------------------------------------
            Spacer(Modifier.height(24.dp))
            // Defect 8: the shared section header.
            SectionTitle(text = stringResource(R.string.prof_block_list))
            if (blockedIds.isEmpty()) {
                Text(
                    stringResource(R.string.prof_no_blocks),
                )
            }
            if (blockError) {
                Text(
                    stringResource(R.string.dt2_prof_unblock_error),
                    color = MaterialTheme.colorScheme.error,
                )
            }
            if (unblockNotice.isNotBlank()) {
                Text(
                    stringResource(R.string.prof_unblocked_fmt, unblockNotice),
                )
            }
            for (walkerId in blockedIds) {
                val walker = walkers.firstOrNull { it.id == walkerId }
                // A blocked walker with no walker row must never leak its
                // raw internal id into the UI (A4-25): generic label instead.
                val blockedName = walker?.name
                    ?: stringResource(R.string.prof_blocked_walker_unknown)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // D12: the name shares the row with the Unblock
                    // button — one line, no wrap, Ellipsis.
                    Text(
                        blockedName,
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                    OutlinedButton(
                        onClick = {
                            scope.launch {
                                try {
                                    features.unblockWalker(walkerId)
                                    // BZ: remove the server block mirror
                                    // too — only when the local profile
                                    // is linked to the signed-in account
                                    // (account-switch gate). Best-effort:
                                    // a stale mirror only ever refuses
                                    // that user's accepts of my requests
                                    // until the next successful delete.
                                    // Queue under the profile's linked uid
                                    // even while unlinked/switched, so the
                                    // mirror delete is never lost; drain
                                    // only when that account is signed in.
                                    val linkedUid = profile?.firebaseUid.orEmpty()
                                    if (linkedUid.isNotBlank()) {
                                        AppContainer.firestoreRepository
                                            .queueServerBlock(linkedUid, walkerId, block = false)
                                        val uid = AppContainer.authRepository.currentUid()
                                        if (uid != null && AccountSwitchPolicy.canUseCloud(
                                                linkedUid, uid
                                            )
                                        ) {
                                            AppContainer.firestoreRepository
                                                .drainBlockOutbox(uid)
                                        }
                                    }
                                    blockedIds = blockedIds - walkerId
                                    blockError = false
                                    unblockNotice = blockedName
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (e: Exception) {
                                    blockError = true
                                }
                            }
                        }
                    ) {
                        Text(
                            stringResource(R.string.prof_unblock),
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }

        item(key = "backup") {
            // ---- backup --------------------------------------------------------------------------------------
            Spacer(Modifier.height(24.dp))
            // Defect 8: the shared section header.
            SectionTitle(text = stringResource(R.string.prof_backup))
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    // Disabled while an import, an undo or a walk delete
                    // runs too (round 10): import/undo replace the whole
                    // database, so an export running concurrently would
                    // read torn data; a delete in flight changes the rows
                    // being exported. Same guard on Export /
                    // Import-confirm / Undo.
                    // D-L7 (round 4): 56dp high like the other primary
                    // actions.
                    modifier = Modifier.height(56.dp),
                    enabled = !backupBusy && !importBusy && !undoBusy && !deleteWalkBusy,
                    onClick = {
                        // Synchronous guard: the enabled flag alone does not
                        // stop a second tap landing before recomposition —
                        // two rapid taps used to launch two concurrent
                        // exports and two share sheets.
                        if (backupBusy || importBusy || undoBusy || deleteWalkBusy) return@Button
                        backupBusy = true
                        scope.launch {
                            try {
                                // JSON encode + file write off Main: the whole
                                // export (DAO reads dispatch internally, the
                                // encode and writeText do not) runs on IO.
                                val file = withContext(Dispatchers.IO) {
                                    val json = repository.exportBackupJson()
                                    // Share a real file (EXTRA_STREAM via the
                                    // FileProvider), not the whole JSON as intent
                                    // text — the text form is truncated by some
                                    // share targets and has no success feedback.
                                    val dir = File(context.cacheDir, "backup").apply { mkdirs() }
                                    File(dir, "mashy-backup.json")
                                        .apply { writeText(json) }
                                }
                                val uri = FileProvider.getUriForFile(
                                    context,
                                    "${context.packageName}.fileprovider",
                                    file
                                )
                                val intent = Intent(Intent.ACTION_SEND).apply {
                                    type = "application/json"
                                    putExtra(Intent.EXTRA_STREAM, uri)
                                    putExtra(Intent.EXTRA_SUBJECT, "mashy-backup.json")
                                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                }
                                context.startActivity(
                                    Intent.createChooser(
                                        intent,
                                        context.getString(R.string.prof_export_share_title)
                                    )
                                )
                                backupStatus = "export_ready"
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                backupStatus = "export_error"
                            } finally {
                                backupBusy = false
                            }
                        }
                    }
                ) {
                    // D12: button labels are one line, no wrap, Ellipsis.
                    if (backupBusy) {
                        CircularProgressIndicator(
                            modifier = Modifier
                                .size(18.dp)
                                .padding(end = 8.dp)
                        )
                        Text(
                            stringResource(R.string.prof_exporting),
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                    } else {
                        Text(
                            stringResource(R.string.prof_export),
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                OutlinedButton(
                    // Disabled while an import, an undo, an export or a
                    // walk delete runs (L-22): import replaces the whole
                    // database, export reads it, and a delete in flight
                    // changes the rows being imported. Also disabled while
                    // a picked file is still being read.
                    // D-L7 (round 4): 56dp high like the other primary
                    // actions.
                    modifier = Modifier.height(56.dp),
                    enabled = !importBusy && !undoBusy && !importReading && !backupBusy && !deleteWalkBusy,
                    onClick = { importLauncher.launch("application/json") }
                ) {
                    // While a picked backup file is still being read the
                    // button is disabled but must still show busy feedback
                    // (spinner + importing label), like the importBusy state
                    // — not a plain "Import" that looks like a dead tap.
                    // D12: button labels are one line, no wrap, Ellipsis.
                    if (importBusy || importReading) {
                        CircularProgressIndicator(
                            modifier = Modifier
                                .size(18.dp)
                                .padding(end = 8.dp)
                        )
                        Text(
                            stringResource(R.string.prof_importing),
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                    } else {
                        Text(
                            stringResource(R.string.prof_import),
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
            backupStatus?.let {
                // Unknown / empty status renders nothing at all (no Spacer,
                // no empty Text): the old else -> "" still emitted both.
                val backupText = when (it) {
                        "import_error" -> stringResource(R.string.prof_import_error)
                        "import_failed" -> stringResource(R.string.prof_restore_failed)
                        "import_done" -> stringResource(R.string.prof_import_done)
                        "undo_done" -> stringResource(R.string.prof_undo_done)
                        "undo_error" -> stringResource(R.string.prof_undo_error)
                        "undo_failed" -> stringResource(R.string.prof_restore_failed)
                        "export_error" -> stringResource(R.string.dt2_prof_export_error)
                        "export_ready" -> stringResource(R.string.prof_export_ready)
                        else -> null
                    }
                if (backupText != null) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        backupText,
                        color = if (it == "import_error" || it == "import_failed" ||
                            it == "undo_error" || it == "undo_failed" || it == "export_error") {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        },
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            OutlinedButton(
                // Same four-way guard as Export / Import-confirm:
                // an undo launched while an import, an export or
                // a walk delete runs would have its pre-import auto-backup
                // capture already-replaced data, silently destroying the
                // undo chain (or export/delete torn data). Round 29 LOW-3:
                // also disabled after a successful undo (undoDone) until
                // the next successful import — a second Undo would
                // otherwise re-apply the import and still report success.
                // D-L7 (round 4): 56dp high like the other primary actions.
                modifier = Modifier.height(56.dp),
                enabled = !undoBusy && !importBusy && !backupBusy && !deleteWalkBusy && !undoDone,
                onClick = {
                    // Synchronous guard: the enabled flag alone does not stop
                    // a second tap landing before recomposition. It checks
                    // all four flags (see enabled above), plus undoDone.
                    if (undoBusy || importBusy || backupBusy || deleteWalkBusy || undoDone) return@OutlinedButton
                    undoBusy = true
                    scope.launch {
                        try {
                            // JSON decode + auto-backup file read + DB replace
                            // off Main: the undo runs on Dispatchers.IO.
                            val result = withContext(Dispatchers.IO) {
                                repository.undoLastImport()
                            }
                            backupStatus = when {
                                result.isSuccess -> "undo_done"
                                // Only "no auto-backup exists" gets the
                                // "no backup to undo to" text: a corrupt
                                // auto-backup or a DB error mid-undo is a
                                // failed restore, not an absent backup.
                                result.exceptionOrNull() is NoAutoBackupException -> "undo_error"
                                else -> "undo_failed"
                            }
                            if (result.isSuccess) {
                                // Round 29 LOW-3: a successful undo consumes
                                // the one undo — disable until the next import.
                                undoDone = true
                                statsVersion += 1
                                loadHistory(reset = true)
                                // Seed from the restored profile directly —
                                // do not wait on the flow emission timing.
                                result.getOrNull()?.let { seedSettings(it) }
                            }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            backupStatus = "undo_failed"
                        } finally {
                            undoBusy = false
                        }
                    }
                }
            ) {
                // D12: button label is one line, no wrap, Ellipsis.
                if (undoBusy) {
                    CircularProgressIndicator(
                        modifier = Modifier
                            .size(18.dp)
                            .padding(end = 8.dp)
                    )
                    Text(
                        stringResource(R.string.prof_undoing),
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                } else {
                    Text(
                        stringResource(R.string.prof_undo_import),
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        item(key = "version") {
            Spacer(Modifier.height(24.dp))
            Text(
                text = stringResource(R.string.prof_version),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(16.dp))
        }

        item(key = "badges") {
            // ---- badges ------------------------------------------------------------------
            Spacer(Modifier.height(24.dp))
            // Defect 8: the shared section header.
            SectionTitle(text = stringResource(R.string.prof_badges))
            Text(
                // R15 sweep: plurals — the earned-badge count governs
                // (the total is the second arg).
                pluralStringResource(
                    R.plurals.prof_badges_earned_fmt,
                    earnedFixedCount,
                    earnedFixedCount,
                    allBadges.size
                ),
                style = MaterialTheme.typography.bodySmall,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(8.dp))
            for (row in allBadges.chunked(3)) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    for (badge in row) {
                        val earned = badge.id in earnedIds
                        Card(
                            modifier = Modifier
                                .weight(1f)
                                .padding(vertical = 4.dp)
                        ) {
                            Column(Modifier.padding(horizontal = 6.dp, vertical = 8.dp)) {
                                Text(
                                    // R16: streak/walks badges are <plurals>
                                    // (qty != 0 selects the form, arg is the
                                    // locale-formatted number); the km badge
                                    // is a plain string (qty == 0) — a
                                    // pluralStringResource call on it would
                                    // crash, so the two paths stay distinct.
                                    if (badge.nameResId != 0) {
                                        if (badge.qty != 0) pluralStringResource(badge.nameResId, badge.qty, badge.arg)
                                        else stringResource(badge.nameResId, badge.arg)
                                    } else badge.name,
                                    // Defect 6: the label is one line in a
                                    // ~1/3-width card — "25,000 km walked"
                                    // truncated to "10,000 km wal…" at
                                    // labelMedium (12sp), so every badge
                                    // label renders one step smaller
                                    // (10sp) with 2 dp more text width.
                                    // The D12 triple below stays as the
                                    // backstop for the endless generated
                                    // tiers (e.g. "56,250 km walked").
                                    style = MaterialTheme.typography.labelMedium.copy(fontSize = 10.sp),
                                    // LOW: a long badge name must not wrap
                                    // onto a second line inside the ~1/3-width
                                    // card — one line, truncated (standing
                                    // shrink rule).
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis,
                                    color = if (earned) MaterialTheme.colorScheme.onSurface
                                    else Color.Gray
                                )
                                Text(
                                    if (earned) {
                                        // R16: see the badge-name Text above —
                                        // plurals for streak/walks (qty != 0),
                                        // plain string for the km badge.
                                        if (badge.descResId != 0) {
                                            if (badge.qty != 0) pluralStringResource(badge.descResId, badge.qty, badge.arg)
                                            else stringResource(badge.descResId, badge.arg)
                                        } else badge.description
                                    } else stringResource(R.string.prof_locked),
                                    style = MaterialTheme.typography.bodySmall,
                                    // LOW: same shrink rule as the name — the
                                    // description gets at most two lines, then
                                    // truncates instead of growing the card.
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    color = Color.Gray
                                )
                                // Build 35: streak badges carry their
                                // metal rank as a subtitle (metal =
                                // streaks only; human titles are level
                                // groups). qty is the tier days;
                                // streakMetalRankResId is 0 below 3
                                // days — no streak tier is that low,
                                // but guard anyway. Km/walks badges
                                // get no subtitle.
                                if (badge.id.startsWith("streak-")) {
                                    val rankResId = Levels.streakMetalRankResId(badge.qty)
                                    if (rankResId != 0) {
                                        Text(
                                            text = stringResource(rankResId),
                                            style = MaterialTheme.typography.labelSmall,
                                            maxLines = 1,
                                            softWrap = false,
                                            overflow = TextOverflow.Ellipsis,
                                            color = Color.Gray
                                        )
                                    }
                                }
                            }
                        }
                    }
                    repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }

    // ---- confirm sheets (only after an explicit tap) ------------------------------------------------------
    if (showDisconnectConfirm) {
        ConfirmSheet(
            title = stringResource(R.string.prof_disconnect_title),
            message = stringResource(R.string.prof_disconnect_msg),
            confirmLabel = stringResource(R.string.prof_disconnect),
            onConfirm = {
                showDisconnectConfirm = false
                scope.launch {
                    try {
                        repository.disconnectHealth()
                        // Clear the stale sync feedback too: it described
                        // the link that has just been removed.
                        syncStatus = null
                        disconnectStatus = "done"
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        disconnectStatus = "error"
                    }
                }
            },
            onDismiss = { showDisconnectConfirm = false }
        )
    }
    // D13: no replace-confirm flow any more — there is only ONE
    // Health Connect option, so there is nothing to replace it with.
    deleteWalk?.let { walk ->
        ConfirmSheet(
            title = stringResource(R.string.prof_delete_walk_title),
            message = stringResource(R.string.prof_delete_walk_msg),
            confirmLabel = stringResource(R.string.common_delete),
            onConfirm = {
                // Defense-in-depth alongside the shared ConfirmSheet
                // one-shot fix: a second confirm before recomposition
                // dismisses the sheet must not re-run the delete — the
                // second deleteWalk() returns false and would show a
                // false delete-error. Dismiss the sheet here too: the
                // sheet has already marked itself confirmed and disabled
                // its Confirm button, so returning without dismissing
                // would leave a sheet whose Confirm is permanently dead.
                if (deleteWalkBusy) {
                    deleteWalk = null
                    return@ConfirmSheet
                }
                // Round 10, reverse direction of the same guard: a delete
                // confirmed while an import / undo / export runs would
                // subtract from restored day rows or delete a restored
                // walk whose regenerated id collides. Dismiss and report
                // it instead of deleting against replaced data.
                if (importBusy || undoBusy || backupBusy) {
                    deleteWalk = null
                    setHistoryStatus(R.string.dt2_prof_walk_delete_error)
                    return@ConfirmSheet
                }
                deleteWalkBusy = true
                scope.launch {
                    try {
                        if (repository.deleteWalk(walk.id)) {
                            statsVersion += 1
                            // Reload FIRST, then set the banner: a reset
                            // load clears any stale historyStatus, and
                            // setting the banner after the call keeps
                            // this delete's own message visible (until
                            // its ~8 s auto-clear). Set through
                            // setHistoryStatus so the auto-clear timer
                            // restarts even for a repeat message.
                            loadHistory(reset = true)
                            setHistoryStatus(R.string.prof_walk_deleted)
                        } else {
                            setHistoryStatus(R.string.dt2_prof_walk_delete_error)
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        setHistoryStatus(R.string.dt2_prof_walk_delete_error)
                    } finally {
                        deleteWalkBusy = false
                    }
                }
                deleteWalk = null
            },
            onDismiss = { deleteWalk = null }
        )
    }
    deleteContact?.let { contact ->
        ConfirmSheet(
            title = stringResource(R.string.prof_contact_delete_title),
            message = stringResource(R.string.prof_contact_delete_msg),
            confirmLabel = stringResource(R.string.common_delete),
            onConfirm = {
                scope.launch {
                    try {
                        features.deleteContact(contact)
                        contactDeleteError = false
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        contactDeleteError = true
                    }
                }
                deleteContact = null
            },
            onDismiss = { deleteContact = null }
        )
    }
    pendingImport?.let { raw ->
        ConfirmSheet(
            title = stringResource(R.string.prof_import_confirm_title),
            message = stringResource(R.string.prof_import_confirm_msg),
            confirmLabel = stringResource(R.string.common_confirm),
            onConfirm = {
                // Defense-in-depth alongside the shared ConfirmSheet
                // one-shot fix: a second confirm before recomposition
                // must not launch a second concurrent import. Checks
                // ALL four flags (round 10): an import launched while
                // an undo, an export or a walk delete runs
                // would have its pre-import auto-backup capture the
                // other operation's already-replaced data, silently
                // destroying the undo chain, or delete a restored walk
                // whose regenerated id collides. Dismiss the sheet here
                // too, mirroring the delete guard: the sheet has already
                // marked itself confirmed and disabled its Confirm
                // button, so returning without dismissing would leave a
                // sheet whose Confirm is permanently dead.
                if (importBusy || undoBusy || backupBusy || deleteWalkBusy) {
                    pendingImport = null
                    // M-17: report the blocked import instead of
                    // dismissing silently — mirroring the delete-walk
                    // busy branch above, which reports through its own
                    // status. import_failed renders prof_restore_failed.
                    backupStatus = "import_failed"
                    return@ConfirmSheet
                }
                pendingImport = null
                importBusy = true
                scope.launch {
                    try {
                        // JSON decode + auto-backup file write + DB replace
                        // off Main: the import runs on Dispatchers.IO.
                        val result = withContext(Dispatchers.IO) {
                            repository.importBackupJson(raw)
                        }
                        backupStatus = when {
                            result.isSuccess -> "import_done"
                            // Only a parse/validation failure gets the
                            // "not a valid backup" text: a DB/IO failure
                            // mid-import is a failed restore instead.
                            result.exceptionOrNull() is InvalidBackupException -> "import_error"
                            else -> "import_failed"
                        }
                        if (result.isSuccess) {
                            // Round 29 LOW-3: a new successful import
                            // creates a fresh undo — re-enable the button.
                            undoDone = false
                            statsVersion += 1
                            loadHistory(reset = true)
                            // Seed from the restored profile directly —
                            // do not wait on the flow emission timing.
                            result.getOrNull()?.let { seedSettings(it) }
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        backupStatus = "import_failed"
                    } finally {
                        importBusy = false
                    }
                }
            },
            onDismiss = { pendingImport = null }
        )
    }
    // The import result is reported through backupStatus above.
}

@Composable
private fun HistoryRow(walk: WalkEntity, arabic: Boolean, weightKg: Int, deleteEnabled: Boolean, onDelete: () -> Unit) {
    val dateText = remember(walk.startedAt, arabic) {
        formatDateTimeLocal(walk.startedAt, arabic)
    }
    val km = walk.gpsKm ?: Constants.kmForSteps(walk.steps)
    // Round like HistoryScreen ((durationSec + 30) / 60): a 90 s walk reads
    // "2 min" in both places, not "1 min" here and "2 min" there.
    // A walk under a minute still reads at least 1 min, never "0 min".
    val mins = if (walk.durationSec > 0) ((walk.durationSec + 30) / 60).coerceAtLeast(1) else 0
    // Defect 8: 24dp soft card.
    MashyCard(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                // D12: the date shares the row with the Delete
                // button — one line, no wrap, Ellipsis.
                Text(
                    dateText,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
                // Disabled while a walk delete is in flight: confirming a
                // second walk's delete mid-flight would otherwise leave a
                // sheet whose Confirm button is permanently dead.
                OutlinedButton(enabled = deleteEnabled, onClick = onDelete) {
                    Text(
                        stringResource(R.string.common_delete),
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            Text(
                // R15 sweep: plurals — the step count, the minute
                // count and the calorie count each govern their own
                // noun. kcal is a Double, so its quantity is the
                // ROUNDED whole number, matching formatKcal (which
                // rounds, not truncates) — a .toInt() floor here
                // picked the wrong plural at .5+ (R16 L-9).
                text = pluralStringResource(
                    R.plurals.his_steps_fmt,
                    walk.steps,
                    formatNum(walk.steps.toLong(), arabic)
                ) + " · " + pluralStringResource(
                    R.plurals.his_duration_min_fmt,
                    mins,
                    formatNum(mins.toLong(), arabic)
                ) + " · " + stringResource(
                    R.string.his_distance_fmt,
                    formatKm(km, arabic)
                ) + " · " + pluralStringResource(
                    R.plurals.his_kcal_fmt,
                    Constants.kcalForSteps(walk.steps, weightKg).roundToInt(),
                    formatKcal(Constants.kcalForSteps(walk.steps, weightKg), arabic)
                ),
                style = MaterialTheme.typography.bodySmall,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
    }
}

/** Digits normaliseDigits actually converts: ASCII, Arabic-Indic and
 * Extended Arabic-Indic. Any other Unicode digit (e.g. Devanagari) is NOT
 * converted, so the input filters below must reject it at the door —
 * Char.isDigit() accepts it, normaliseDigits leaves it, and toIntOrNull()
 * then fails (A3-19). */
private fun isNormalisableDigit(c: Char): Boolean =
    c in '0'..'9' || c in '٠'..'٩' || c in '۰'..'۹'

/** Convert Arabic-Indic / Extended Arabic-Indic digits to Latin digits. */
private fun normaliseDigits(text: String): String {
    val sb = StringBuilder()
    for (c in text) {
        when (c) {
            in '٠'..'٩' -> sb.append('0' + (c - '٠'))
            in '۰'..'۹' -> sb.append('0' + (c - '۰'))
            else -> sb.append(c)
        }
    }
    return sb.toString()
}

/** BMI category → its localised label. Never the raw enum name. Mirrors
 * WeightScreen.kt's bmiCategoryRes exactly (same strings). */
private fun bmiCategoryRes(category: BmiCategory): Int = when (category) {
    BmiCategory.UNDERWEIGHT -> R.string.wgt_bmi_underweight
    BmiCategory.NORMAL -> R.string.wgt_bmi_normal
    BmiCategory.OVERWEIGHT -> R.string.wgt_bmi_overweight
    BmiCategory.OBESE -> R.string.wgt_bmi_obese
}

/** One decimal, locale digits (Arabic-Indic + ٫ separator in AR). Mirrors
 * WeightScreen.kt's formatOneDecimal exactly (same rounding). */
private fun formatOneDecimal(value: Double, arabic: Boolean): String {
    val text = "%.1f".format(Locale.US, value)
    return if (arabic) toArabicDigits(text.replace('.', '٫')) else text
}

/** Epoch ms -> "30 Nov 2026, 14:05" in the profile locale, digits run through
 * formatNum/formatDisplayTime so Arabic UI gets Arabic-Indic digits (L7). */
private fun formatDateTimeLocal(epochMs: Long, arabic: Boolean): String {
    return try {
        val dt = LocalDateTime.ofInstant(
            Instant.ofEpochMilli(epochMs), ZoneId.of("Africa/Cairo")
        )
        val month = dt.month.getDisplayName(
            TextStyle.FULL, Locale(if (arabic) "ar" else "en")
        )
        // D2 (round 50): the year is not a count — formatNum's grouping
        // turned 2026 into "2,026".
        "${formatPlainInt(dt.dayOfMonth, arabic)} $month ${formatPlainInt(dt.year, arabic)}, " +
            formatDisplayTime("%02d:%02d".format(Locale.US, dt.hour, dt.minute), arabic)
    } catch (_: Exception) {
        ""
    }
}

/** The 6 illustrated avatars (res/drawable/avatar_1..6.xml). */
private val AVATAR_DRAWABLES = listOf(
    R.drawable.avatar_1,
    R.drawable.avatar_2,
    R.drawable.avatar_3,
    R.drawable.avatar_4,
    R.drawable.avatar_5,
    R.drawable.avatar_6
)

/** Photo (wins when set) / illustrated avatar / first-letter fallback. */
@Composable
private fun AvatarView(uri: String?, index: Int, name: String, size: Dp) {
    val context = LocalContext.current
    // Decoded off the main thread and downsampled: a full-resolution
    // camera photo must never be decoded on the UI thread.
    val bitmap by produceState<Bitmap?>(initialValue = null, uri) {
        value = withContext(Dispatchers.Default) { decodeAvatarBitmap(context, uri) }
    }
    // R17: `bitmap` is a delegated property (produceState), so it cannot
    // be smart-cast after the null check — copy it to a local first.
    val bmp = bitmap
    Box(
        modifier = Modifier
            .size(size)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.primaryContainer),
        contentAlignment = Alignment.Center
    ) {
        when {
            bmp != null -> Image(
                bitmap = bmp.asImageBitmap(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
            index in AVATAR_DRAWABLES.indices -> Image(
                painter = painterResource(AVATAR_DRAWABLES[index]),
                contentDescription = null,
                modifier = Modifier.fillMaxSize()
            )
            else -> Text(
                text = name.firstOrNull()?.toString() ?: "?",
                style = MaterialTheme.typography.titleLarge
            )
        }
    }
}

/** Photo upload + 6 illustrated avatars (H7). Saving is the caller's job:
 * [onPickPhoto] launches the picker, [onPickIllustrated] persists the pick. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AvatarPicker(
    avatarUri: String?,
    avatarIndex: Int,
    name: String,
    onPickPhoto: () -> Unit,
    onRemovePhoto: () -> Unit,
    onPickIllustrated: (Int) -> Unit
) {
    Column {
        Text(
            stringResource(R.string.prof_avatar_title),
            style = MaterialTheme.typography.labelLarge,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis
        )
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            AvatarView(
                uri = avatarUri,
                index = avatarIndex,
                name = name,
                size = 56.dp
            )
            Spacer(Modifier.width(12.dp))
            Column {
                OutlinedButton(onClick = onPickPhoto) {
                    Text(
                        stringResource(R.string.prof_avatar_upload),
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (!avatarUri.isNullOrBlank()) {
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(onClick = onRemovePhoto) {
                        Text(
                            stringResource(R.string.prof_avatar_remove_photo),
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(
            stringResource(R.string.prof_avatar_illustrated),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(8.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (i in AVATAR_DRAWABLES.indices) {
                Image(
                    painter = painterResource(AVATAR_DRAWABLES[i]),
                    contentDescription = null,
                    modifier = Modifier
                        .size(56.dp)
                        .clip(CircleShape)
                        .border(
                            width = if (avatarIndex == i && avatarUri.isNullOrBlank()) 3.dp else 0.dp,
                            color = MaterialTheme.colorScheme.primary,
                            shape = CircleShape
                        )
                        .clickable { onPickIllustrated(i) }
                )
            }
        }
    }
}

/**
 * Small pill chip for a group/rank name (level group in the header,
 * live streak metal rank under the totals line). Group/rank name
 * only, one line (D12).
 */
@Composable
private fun PillChip(text: String) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.secondaryContainer)
            .padding(horizontal = 8.dp, vertical = 2.dp)
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSecondaryContainer,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/**
 * Level name from the single Levels.kt source of truth (no local
 * copy): group + tier within the group, "أسطورة +N" past level 50.
 */
private fun levelName(index: Int, arabic: Boolean): String =
    Levels.levelName(index, arabic)

/** Copy a picked image into app-private storage and return its absolute
 * path, or null on failure. The stored path — not the provider URI — is
 * what gets saved, so the photo survives app restarts (GetContent grants
 * are transient). Previous avatar files are deleted by the caller before
 * the new photo is saved ([deletePrivateAvatarFile]), not here: if this
 * copy fails, the previous photo is still the one shown. A failed copy
 * also deletes the destination file it just created, so an empty or
 * partial file never orphans in filesDir/avatars/ forever. */
private fun copyPickedAvatarToPrivate(context: Context, uri: Uri): String? {
    val dir = File(context.filesDir, "avatars").apply { mkdirs() }
    // nanoTime suffix: two picks in the same millisecond used to
    // collide on the same filename and overwrite each other.
    val file = File(dir, "avatar_${System.currentTimeMillis()}_${System.nanoTime()}.jpg")
    return try {
        val stream = context.contentResolver.openInputStream(uri)
        if (stream == null) {
            // Null stream: delete the destination file just created
            // instead of leaving an orphan behind, matching the
            // catch path below and the KDoc. Best effort only.
            try {
                if (file.exists()) file.delete()
            } catch (_: Exception) {
            }
            return null
        }
        stream.use { input ->
            file.outputStream().use { output -> input.copyTo(output) }
        }
        file.absolutePath
    } catch (_: Exception) {
        // The copy threw mid-way: delete the empty/partial file instead of
        // leaving an orphan behind. Best effort only.
        try {
            if (file.exists()) file.delete()
        } catch (_: Exception) {
        }
        null
    }
}

/** Delete a previously stored private avatar file. Only files this app
 * created under filesDir/avatars/ are ever deleted (canonical-path check,
 * so ".." cannot escape the directory); arbitrary URIs, content:// URIs
 * and pre-private-copy paths are left alone. Best effort: a failed delete
 * just leaves an orphaned file, never an error, and it never throws, so
 * it cannot fail the save that follows. Call BEFORE the save that
 * unreferences the file (L-28), so a crash cannot leave the DB updated
 * with the file still present: the residual risk (file deleted, save
 * then fails) only shows the illustrated/letter fallback, since a
 * missing file decodes to null. */
private fun deletePrivateAvatarFile(context: Context, path: String?) {
    if (path.isNullOrBlank()) return
    try {
        val dir = File(context.filesDir, "avatars")
        val file = File(path)
        if (file.canonicalPath.startsWith(dir.canonicalPath + File.separator)) {
            if (file.exists()) file.delete()
        }
    } catch (_: Exception) {
        // Best effort only.
    }
}

/** Decode an avatar bitmap downsampled to at most [maxSize] px on its
 * longest side. Accepts app-private file paths, file:// URIs and
 * content:// URIs (photos stored before the private-copy fix). */
private fun decodeAvatarBitmap(context: Context, uriString: String?, maxSize: Int = 512): Bitmap? {
    if (uriString.isNullOrBlank()) return null
    return try {
        val filePath = when {
            uriString.startsWith("/") -> uriString
            uriString.startsWith("file://") -> Uri.parse(uriString).path
            else -> null
        }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        if (filePath != null) {
            BitmapFactory.decodeFile(filePath, bounds)
        } else {
            context.contentResolver.openInputStream(Uri.parse(uriString))
                ?.use { BitmapFactory.decodeStream(it, null, bounds) }
        }
        var sample = 1
        val longest = maxOf(bounds.outWidth, bounds.outHeight)
        while (longest / sample > maxSize) sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        if (filePath != null) {
            BitmapFactory.decodeFile(filePath, opts)
        } else {
            context.contentResolver.openInputStream(Uri.parse(uriString))
                ?.use { BitmapFactory.decodeStream(it, null, opts) }
        }
    } catch (_: Exception) {
        null
    }
}

/** Date picker (same shape as BuddyScreen's): picks a yyyy-MM-dd date. */
private fun showDatePicker(context: Context, current: String, onPicked: (String) -> Unit) {
    val normalised = normaliseDigits(current.trim())
    val parts = normalised.split("-")
    val y = (parts.getOrNull(0)?.toIntOrNull() ?: Calendar.getInstance().get(Calendar.YEAR)).coerceIn(1900, 2100)
    // Clamp typed input to real ranges before the dialog: the lenient
    // Calendar rolls month 00 / 13 and day 32 over silently, so the
    // dialog opened on a different date than typed. Day is clamped to
    // the typed month's real length (Feb 30 -> Feb 28/29).
    val mRaw = parts.getOrNull(1)?.toIntOrNull() ?: 1
    val m = mRaw.coerceIn(1, 12) - 1
    val maxDay = Calendar.getInstance().apply {
        set(Calendar.YEAR, y)
        set(Calendar.MONTH, m)
        set(Calendar.DAY_OF_MONTH, 1)
    }.getActualMaximum(Calendar.DAY_OF_MONTH)
    val d = (parts.getOrNull(2)?.toIntOrNull() ?: 1).coerceIn(1, maxDay)
    DatePickerDialog(context, { _, year, month, day ->
        onPicked("%04d-%02d-%02d".format(Locale.US, year, month + 1, day))
    }, y, m, d).show()
}
