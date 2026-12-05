package com.mashy.walkers.ui.screens

import android.app.DatePickerDialog
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.navigation.NavController
import com.mashy.walkers.AppContainer
import com.mashy.walkers.R
import com.mashy.walkers.data.Constants
import com.mashy.walkers.data.Dates
import com.mashy.walkers.data.InvalidBackupException
import com.mashy.walkers.data.Levels
import com.mashy.walkers.data.NoAutoBackupException
import com.mashy.walkers.data.ProfileEntity
import com.mashy.walkers.data.TrustedContactEntity
import com.mashy.walkers.data.WalkEntity
import com.mashy.walkers.service.HealthConnectManager
import com.mashy.walkers.service.HealthConnectManager.SyncResult
import com.mashy.walkers.service.Notifications
import com.mashy.walkers.service.TrackingService
import com.mashy.walkers.ui.ConfirmSheet
import com.mashy.walkers.ui.formatDisplayDate
import com.mashy.walkers.ui.formatDisplayTime
import com.mashy.walkers.ui.formatKcal
import com.mashy.walkers.ui.formatKm
import com.mashy.walkers.ui.formatNum
import com.mashy.walkers.ui.formatPlainInt
import com.mashy.walkers.ui.parseStrictIsoDate
import com.mashy.walkers.ui.navigation.Routes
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
 * Profile, in this order: header (avatar, level + progress from lifetime km),
 * badges grid, walk history (paginated, delete with confirm sheet),
 * settings (language, goal presets + slider + goals (D19), weight), Step source,
 * trusted contacts, notification preferences, block list,
 * backup (export / import / undo), app version.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ProfileScreen(navController: NavController) {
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

    val level = Levels.levelFor(lifetimeKm)
    val nextLevel = Levels.nextLevelFor(lifetimeKm)
    val levelFraction = if (nextLevel.thresholdKm > level.thresholdKm) {
        ((lifetimeKm - level.thresholdKm) /
            (nextLevel.thresholdKm - level.thresholdKm)).toFloat().coerceIn(0f, 1f)
    } else 0f
    val earnedBadges = if (statsLoaded) {
        Levels.badgesFor(lifetimeKm, streakLongest, streakNow, totalWalks, arabic)
    } else emptyList()
    val earnedIds = earnedBadges.map { it.id }.toSet()
    val allBadges = Levels.allFixedBadges(arabic)
    // badgesFor also returns endless generated tiers whose ids are NOT in
    // the fixed list: count only earned badges that are in it, so the
    // header can never read "31 of 29".
    val fixedBadgeIds = allBadges.map { it.id }.toSet()
    val earnedFixedCount = earnedBadges.count { it.id in fixedBadgeIds }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp)
    ) {
        Text(
            text = stringResource(R.string.prof_title),
            style = MaterialTheme.typography.headlineMedium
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
                Text(stringResource(R.string.common_loading))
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
            Text(
                p.name.takeIf { it.isNotBlank() } ?: stringResource(R.string.common_you),
                style = MaterialTheme.typography.titleLarge
            )
            if (p.city.isNotBlank()) {
                Text(p.city, style = MaterialTheme.typography.bodyMedium)
            }
            Spacer(Modifier.height(8.dp))
            Text(
                stringResource(
                    R.string.prof_level_fmt,
                    level.index + 1,
                    levelName(level.index, arabic)
                )
            )
            Spacer(Modifier.height(4.dp))
            LinearProgressIndicator(
                progress = { levelFraction },
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(4.dp))
            Text(
                stringResource(
                    R.string.prof_level_progress_fmt,
                    formatKm(lifetimeKm, arabic),
                    formatKm(nextLevel.thresholdKm, arabic),
                    levelName(nextLevel.index, arabic)
                ),
                style = MaterialTheme.typography.bodySmall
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
                style = MaterialTheme.typography.bodySmall
            )
        }

        // ---- badges ------------------------------------------------------------------
        Spacer(Modifier.height(24.dp))
        Text(
            text = stringResource(R.string.prof_badges),
            style = MaterialTheme.typography.titleMedium
        )
        Text(
            // R15 sweep: plurals — the earned-badge count governs
            // (the total is the second arg).
            pluralStringResource(
                R.plurals.prof_badges_earned_fmt,
                earnedFixedCount,
                earnedFixedCount,
                allBadges.size
            ),
            style = MaterialTheme.typography.bodySmall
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
                        Column(Modifier.padding(8.dp)) {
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
                                style = MaterialTheme.typography.labelMedium,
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
                        }
                    }
                }
                repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }

        // ---- walk history -------------------------------------------------------------
        Spacer(Modifier.height(24.dp))
        Text(
            text = stringResource(R.string.prof_history),
            style = MaterialTheme.typography.titleMedium
        )
        historyStatus?.let {
            Spacer(Modifier.height(4.dp))
            Text(stringResource(it))
        }
        if (historyLoadError) {
            Spacer(Modifier.height(4.dp))
            Text(
                stringResource(R.string.dt2_his_load_error),
                color = MaterialTheme.colorScheme.error
            )
        }
        Spacer(Modifier.height(8.dp))
        if (history.isEmpty() && !historyLoading) {
            Text(stringResource(R.string.prof_no_walks))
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
                modifier = Modifier.fillMaxWidth()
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

        // ---- settings -------------------------------------------------------------------
        Spacer(Modifier.height(24.dp))
        Text(
            text = stringResource(R.string.prof_settings),
            style = MaterialTheme.typography.titleMedium
        )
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
            Text(stringResource(R.string.common_save))
        }
        nameCityError?.let {
            Spacer(Modifier.height(4.dp))
            Text(stringResource(it), color = MaterialTheme.colorScheme.error)
        }
        if (nameCityStatus == "saved") {
            Spacer(Modifier.height(4.dp))
            Text(stringResource(R.string.prof_saved))
        }
        if (nameCityStatus == "error") {
            Spacer(Modifier.height(4.dp))
            Text(
                stringResource(R.string.dt2_prof_save_error),
                color = MaterialTheme.colorScheme.error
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
        Text(stringResource(R.string.prof_language), style = MaterialTheme.typography.labelLarge)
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
            style = MaterialTheme.typography.labelLarge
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
        // qty plural path as the grid above, no new badge art): the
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
        Text(
            text = stringResource(R.string.prof_goal_title),
            style = MaterialTheme.typography.titleMedium
        )
        Text(
            text = stringResource(R.string.prof_goal_note),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(8.dp))
        // Daily goal (the user's own setting) + its streak badge.
        Card(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
            Column(Modifier.padding(12.dp)) {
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
        }
        // Weekly goal (daily goal x 7) + its distance badge.
        Card(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
            Column(Modifier.padding(12.dp)) {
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
        }
        // Monthly goal days (example: 20) + its walks badge.
        Card(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
            Column(Modifier.padding(12.dp)) {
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
        }
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = weightText,
            onValueChange = {
                weightText = it.filter { c -> isNormalisableDigit(c) || c == '.' || c == '٫' }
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
        Button(
            onClick = {
                // This Save reports only about weight (weightStatus).
                // The banners are cleared INSIDE the coroutine, just
                // before this save's own banner is set (as the avatar /
                // goal / language saves do) — see the name/city Save
                // above for why a synchronous clear shows two "Saved"
                // banners at once.
                // Round 42: a blank field means "keep the stored
                // weight", as the error string promises ("or leave
                // it empty") and as Onboarding's Finish does
                // (`?: p.weightKg`). Only a non-blank value is
                // validated — a decimal, non-numeric or out-of-range
                // entry still errors and saves nothing.
                val normalised = normaliseDigits(weightText)
                val weight = normalised.toIntOrNull()
                    ?: if (normalised.isBlank()) profile?.weightKg else null
                // D6 (round 51): 0 = no weight set (DEFAULT_WEIGHT_KG).
                // A blank field over an unset weight is a no-op save,
                // not an error — the old 30..300-only guard would have
                // shown the invalid-weight error to a user who never
                // set a weight and tapped Save on a blank field.
                if (weight != null && (weight == Constants.DEFAULT_WEIGHT_KG || weight in 30..300)) {
                    // Round 44: snapshot the field text at tap time —
                    // the save below suspends on the DB write, and the
                    // resumed coroutine must only re-display the kept
                    // weight if the user has not typed since the tap.
                    val textAtTap = weightText
                    scope.launch {
                        try {
                            repository.updateProfileAtomically { it.copy(weightKg = weight) }
                            clearSaveStatuses()
                            weightStatus = "saved"
                            weightError = false
                            // Round 43: re-display the kept weight —
                            // a blank save keeps the stored value, so
                            // the field must show it (e.g. "75"), not
                            // stay empty under "Saved". A typed value
                            // is unchanged by this (same string back).
                            // Round 44: only if the field is unchanged
                            // since the tap — text typed during the
                            // save must survive, never be overwritten.
                            // D6 (round 51): an unset weight (0) shows
                            // blank, never "0".
                            if (weightText == textAtTap) weightText = if (weight == Constants.DEFAULT_WEIGHT_KG) "" else weight.toString()
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            clearSaveStatuses()
                            weightStatus = "error"
                        }
                    }
                } else {
                    // Was a silent dead tap: invalid weight did nothing.
                    weightError = true
                }
            }
        ) {
            Text(stringResource(R.string.common_save))
        }
        if (weightError) {
            Spacer(Modifier.height(4.dp))
            Text(
                stringResource(R.string.dt2_prof_weight_error),
                color = MaterialTheme.colorScheme.error
            )
        }
        if (weightStatus == "saved") {
            Spacer(Modifier.height(4.dp))
            Text(stringResource(R.string.prof_saved))
        }
        if (weightStatus == "error") {
            Spacer(Modifier.height(4.dp))
            Text(
                stringResource(R.string.dt2_prof_save_error),
                color = MaterialTheme.colorScheme.error
            )
        }
        // Height field, mirroring the weight field's pattern exactly:
        // rememberSaveable text, blank = unset, integer cm, its own
        // Save with status/error lines. Null = no height set — no
        // default height is ever invented or displayed.
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = heightText,
            onValueChange = {
                heightText = it.filter { c -> isNormalisableDigit(c) }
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
        Button(
            onClick = {
                // This Save reports only about height (heightStatus).
                // The banners are cleared INSIDE the coroutine, just
                // before this save's own banner is set — see the weight
                // Save above for why a synchronous clear shows two
                // "Saved" banners at once.
                // A blank field means "unset" (null): the height is
                // cleared. Only a non-blank value is validated — a
                // non-numeric or out-of-range entry still errors and
                // saves nothing. A non-blank value that fails to parse
                // (e.g. 10+ digits overflowing Int) is an error too,
                // never a silent "unset" — mirroring the weight Save
                // next to it, which treats non-blank + unparseable as
                // invalid instead of blank.
                val normalised = normaliseDigits(heightText)
                val height = if (normalised.isBlank()) null else normalised.toIntOrNull()
                if (normalised.isNotBlank() && height == null) {
                    heightError = true
                } else if (height == null || height in 100..250) {
                    // Snapshot the field text at tap time — the save
                    // below suspends on the DB write, and the resumed
                    // coroutine must only re-display the saved height
                    // if the user has not typed since the tap.
                    val textAtTap = heightText
                    scope.launch {
                        try {
                            repository.updateHeight(height)
                            clearSaveStatuses()
                            heightStatus = "saved"
                            heightError = false
                            // Re-display the saved height — a blank save
                            // clears it, so the field must show blank
                            // (never a stale value). A typed value is
                            // unchanged by this (same string back).
                            // Only if the field is unchanged since the
                            // tap — text typed during the save must
                            // survive, never be overwritten.
                            if (heightText == textAtTap) heightText = height?.toString() ?: ""
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            clearSaveStatuses()
                            heightStatus = "error"
                        }
                    }
                } else {
                    // Was a silent dead tap: invalid height did nothing.
                    heightError = true
                }
            }
        ) {
            Text(stringResource(R.string.common_save))
        }
        if (heightError) {
            Spacer(Modifier.height(4.dp))
            Text(
                stringResource(R.string.prof_height_error),
                color = MaterialTheme.colorScheme.error,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
        }
        if (heightStatus == "saved") {
            Spacer(Modifier.height(4.dp))
            Text(
                stringResource(R.string.prof_height_saved),
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
        }
        if (heightStatus == "error") {
            Spacer(Modifier.height(4.dp))
            Text(
                stringResource(R.string.dt2_prof_save_error),
                color = MaterialTheme.colorScheme.error,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
        }
        // Weight & BMI screen entry, in the same settings section as
        // the weight / height fields.
        Spacer(Modifier.height(8.dp))
        OutlinedButton(
            onClick = { navController.navigate(Routes.WEIGHT) },
            modifier = Modifier.fillMaxWidth()
        ) {
            // D12: one line, no wrap, Ellipsis.
            Text(
                stringResource(R.string.wgt_open),
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
        }
        // Shared status for the avatar / goal / language saves only —
        // the two Save buttons above report through their own states.
        if (settingsStatus == "saved") {
            Spacer(Modifier.height(4.dp))
            Text(stringResource(R.string.prof_saved))
        }
        if (settingsStatus == "error") {
            Spacer(Modifier.height(4.dp))
            Text(
                stringResource(R.string.dt2_prof_save_error),
                color = MaterialTheme.colorScheme.error
            )
        }

        // ---- step source ------------------------------------------------------------------
        Spacer(Modifier.height(24.dp))
        Text(
            text = stringResource(R.string.prof_step_source),
            style = MaterialTheme.typography.titleMedium
        )
        Spacer(Modifier.height(8.dp))
        // Today's per-source breakdown: live walks, background sensor steps,
        // Health Connect imports and manual entries are separate buckets (H11).
        todayRow?.let { row ->
            if (row.steps > 0) {
                Text(
                    stringResource(R.string.prof_breakdown_title),
                    style = MaterialTheme.typography.labelLarge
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
        Text(
            stringResource(R.string.prof_manual_title),
            style = MaterialTheme.typography.labelLarge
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
            Text(stringResource(R.string.prof_manual_pick_date))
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
            Text(stringResource(R.string.prof_manual_add))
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
                else MaterialTheme.colorScheme.onSurface
            )
        }
        Spacer(Modifier.height(8.dp))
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
        Spacer(Modifier.height(16.dp))
        Text(
            text = stringResource(R.string.login_account_title),
            style = MaterialTheme.typography.labelLarge
        )
        Spacer(Modifier.height(8.dp))
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(12.dp)) {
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
                        style = MaterialTheme.typography.titleMedium,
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
                        modifier = Modifier.fillMaxWidth()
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
                        modifier = Modifier.fillMaxWidth()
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
        }
        // MINOR-1: the sign-out error renders OUTSIDE the authUser
        // branch (same pattern as disconnectStatus below): signOut()
        // signs out of Firebase first and only then runs the Room
        // unlink, so by the time the unlink result sets this value the
        // signed-in branch has already un-composed — rendered inside
        // it, the error was never seen.
        signOutErrorRes?.let {
            Spacer(Modifier.height(8.dp))
            Text(
                text = stringResource(it),
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodyMedium
            )
        }
        Spacer(Modifier.height(8.dp))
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
        Spacer(Modifier.height(16.dp))
        Text(
            text = stringResource(R.string.prof_health_app),
            style = MaterialTheme.typography.labelLarge
        )
        Spacer(Modifier.height(8.dp))
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(12.dp)) {
                Text(
                    stringResource(R.string.prof_hc_merged_label),
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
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
                        )
                    )
                    Spacer(Modifier.height(8.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(enabled = !syncBusy, onClick = { syncNow() }) {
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
                        Button(enabled = !syncBusy, onClick = { connectApp() }) {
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
                else MaterialTheme.colorScheme.error
            )
        }
        // No "Connected before / Last sync: <old date>" branch: disconnect
        // fully clears the link (H12), so a stale last-sync date can never
        // be shown here.
        syncStatus?.let { status ->
            val isError = status == "failed" || status == "denied" ||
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
                    status == "denied" -> stringResource(R.string.prof_hc_denied)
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
                    else MaterialTheme.colorScheme.onSurface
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

        // ---- trusted contacts ---------------------------------------------------------------
        Spacer(Modifier.height(24.dp))
        Text(
            text = stringResource(R.string.prof_contacts),
            style = MaterialTheme.typography.titleMedium
        )
        if (contacts.isEmpty()) {
            Text(stringResource(R.string.prof_no_contacts))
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
                    Text(stringResource(R.string.common_delete))
                }
            }
        }
        if (contactDeleteError) {
            Spacer(Modifier.height(4.dp))
            Text(
                stringResource(R.string.dt2_prof_delete_error),
                color = MaterialTheme.colorScheme.error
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
                else stringResource(R.string.prof_add)
            )
        }
        if (contactStatus == "error") {
            Spacer(Modifier.height(4.dp))
            Text(
                stringResource(R.string.prof_contact_error),
                color = MaterialTheme.colorScheme.error
            )
        }
        if (contactStatus == "added") {
            Spacer(Modifier.height(4.dp))
            Text(stringResource(R.string.prof_contact_added))
        }

        // ---- notification preferences ------------------------------------------------------------
        Spacer(Modifier.height(24.dp))
        Text(
            text = stringResource(R.string.prof_notifications),
            style = MaterialTheme.typography.titleMedium
        )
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
        if (notifError) {
            Spacer(Modifier.height(4.dp))
            Text(
                stringResource(R.string.dt2_prof_save_error),
                color = MaterialTheme.colorScheme.error
            )
        }

        // ---- block list ------------------------------------------------------------------------------
        Spacer(Modifier.height(24.dp))
        Text(
            text = stringResource(R.string.prof_block_list),
            style = MaterialTheme.typography.titleMedium
        )
        if (blockedIds.isEmpty()) {
            Text(stringResource(R.string.prof_no_blocks))
        }
        if (blockError) {
            Text(
                stringResource(R.string.dt2_prof_unblock_error),
                color = MaterialTheme.colorScheme.error
            )
        }
        if (unblockNotice.isNotBlank()) {
            Text(stringResource(R.string.prof_unblocked_fmt, unblockNotice))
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
                    Text(stringResource(R.string.prof_unblock))
                }
            }
        }

        // ---- backup --------------------------------------------------------------------------------------
        Spacer(Modifier.height(24.dp))
        Text(
            text = stringResource(R.string.prof_backup),
            style = MaterialTheme.typography.titleMedium
        )
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                // Disabled while an import, an undo or a walk delete
                // runs too (round 10): import/undo replace the whole
                // database, so an export running concurrently would
                // read torn data; a delete in flight changes the rows
                // being exported. Same guard on Export /
                // Import-confirm / Undo.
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
                    }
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

        Spacer(Modifier.height(24.dp))
        Text(
            text = stringResource(R.string.prof_version),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(16.dp))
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
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp)) {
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
                    Text(stringResource(R.string.common_delete))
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
            style = MaterialTheme.typography.labelLarge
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
                    Text(stringResource(R.string.prof_avatar_upload))
                }
                if (!avatarUri.isNullOrBlank()) {
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(onClick = onRemovePhoto) {
                        Text(stringResource(R.string.prof_avatar_remove_photo))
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
 * Level name from the single Levels.kt source of truth (no local copy):
 * the named levels resolve via [Levels.levelNameResId]; past the table
 * the eternal format takes the already locale-formatted "+N" number.
 * (The old claim that Levels.kt had no localised accessor was wrong —
 * see Levels.kt's localisation docs.)
 */
@Composable
private fun levelName(index: Int, arabic: Boolean): String {
    val resId = Levels.levelNameResId(index)
    return if (index < 11) stringResource(resId)
    else stringResource(resId, formatNum((index - 10).toLong(), arabic))
}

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
