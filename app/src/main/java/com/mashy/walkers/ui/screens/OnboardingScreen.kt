package com.mashy.walkers.ui.screens

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import androidx.activity.compose.BackHandler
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
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.produceState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.navigation.NavController
import com.mashy.walkers.AppContainer
import com.mashy.walkers.R
import com.mashy.walkers.data.Constants
import com.mashy.walkers.data.StepSource
import com.mashy.walkers.service.ContextualPromptPrefs
import com.mashy.walkers.ui.formatNum
import com.mashy.walkers.ui.MashyScreenSidePadding
import com.mashy.walkers.ui.design.FitText
import com.mashy.walkers.ui.design.LabelChip
import com.mashy.walkers.ui.navigation.Routes
import com.mashy.walkers.ui.theme.LocalMashyColors
import com.mashy.walkers.ui.theme.MashySpacing
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import java.io.File
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Welcome / onboarding (R6, design section 1): three steps —
 * (1) name + city (language chips and avatar stay on this step,
 * so the first screen is usable in Arabic at once), (2) height /
 * weight / goal, which may be left empty, (3) a one-line step
 * counting explainer, after which ONLY the Activity permission
 * is asked. Then Today. No step-source choice (D15/D17):
 * Built-in is the default and always on, so Finish saves
 * stepSource = BUILTIN and Health Connect linking lives only in
 * its Settings screen. Nothing is persisted until the user
 * finishes — EXCEPT the language choice, which is the user's
 * explicit choice and is saved (and applied at once, via
 * MainActivity watching the profile language) the moment a chip
 * is tapped, so the onboarding UI itself switches language.
 *
 * The Activity result (grant, denial or Later) is recorded in
 * [ContextualPromptPrefs], so Today never re-asks in a loop:
 * a denial leaves the counting-off banner with Open settings,
 * Later leaves the banner's Allow. Rendering lives in stateless
 * [OnboardingContent]; this wrapper owns drafts and writes.
 */
@Composable
fun OnboardingScreen(navController: NavController) {
    val context = LocalContext.current
    val repository = AppContainer.repository
    val profile by repository.profileFlow().collectAsState(initial = null)
    val scope = rememberCoroutineScope()

    // Draft state is rememberSaveable (round 10): tapping a step-0
    // language chip persists the language, MainActivity recreates the
    // activity to apply the locale, and this screen remounts — plain
    // remember drafts were silently discarded by the re-seed from the
    // DB on remount (a name/city typed on step 1, then Back to step 0
    // and a language tap, was lost, and name re-seeded to the stored
    // value — on a fresh install the stored value used to be a
    // pre-filled name (D6, round 51: the fresh-install profile is now
    // blank, so the re-seed seeds blank and the user types their own).
    // Rotation lost it too. With saveable drafts the
    // typed-but-unsaved text survives the recreation; the seeding
    // effect below seeds each draft only when empty, and `seeded`
    // itself is saveable, so a remount never re-seeds over restored
    // drafts. Transient state stays plain remember.
    // L-26: the Int drafts use mutableStateOf, not mutableIntStateOf —
    // MutableIntState has no rememberSaveable saver, so the old form
    // could not survive rotation (and could throw at save time). Int
    // itself is Bundle-saveable, so mutableStateOf<Int> restores fine.
    var step by rememberSaveable { mutableStateOf(0) }
    var language by rememberSaveable { mutableStateOf("en") }
    var name by rememberSaveable { mutableStateOf("") }
    var city by rememberSaveable { mutableStateOf("") }
    var goal by rememberSaveable { mutableStateOf(Constants.DEFAULT_GOAL) }
    var heightText by rememberSaveable { mutableStateOf("") }
    var weightText by rememberSaveable { mutableStateOf("") }
    var errorRes by rememberSaveable { mutableStateOf<Int?>(null) }
    // Interleave guard for the language chips (A4-23): rapid ar->en taps
    // used to launch two concurrent updateProfileAtomically calls, and the
    // second chip's `previous` captured the first tap's un-persisted value,
    // so a failed second persist reverted the UI to a language the DB does
    // not hold. Set synchronously on tap, checked synchronously, cleared
    // in finally. Plain remember — a save in flight is transient, never
    // restored state.
    var languageSaving by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var seeded by rememberSaveable { mutableStateOf(false) }
    // Avatar (H7, step 0): local only until finish.
    var avatarUri by rememberSaveable { mutableStateOf<String?>(null) }
    var avatarIndex by rememberSaveable { mutableStateOf(-1) }
    // The avatar photo the existing profile already had when this screen
    // seeded (null on a fresh install). Session-picked files may be
    // deleted on re-pick/remove; the seeded file may only be deleted at
    // Finish, once its removal has actually been saved — abandoning
    // onboarding must not delete the photo the profile still points at.
    var seededAvatarUri by rememberSaveable { mutableStateOf<String?>(null) }

    // Pick-generation token (same shape as ProfileScreen): the photo
    // copy runs on IO, so a remove-photo or illustrated-avatar tap
    // landing mid-copy must win — the stale copy must not overwrite
    // it when it lands. Every pick bumps the token synchronously; the
    // copy applies only if its token is still current.
    var obAvatarPickGen by remember { mutableIntStateOf(0) }

    // System Back on steps 1-2 goes to the previous step (same as
    // the in-app Back button) instead of popping the start destination
    // and finishing the activity, which discarded the rememberSaveable
    // drafts. On step 0 the handler is disabled, so system Back keeps
    // its default behaviour (exit onboarding as before).
    BackHandler(enabled = step > 0) { step -= 1; errorRes = null }

    // A rememberSaveable step restored from an older build could
    // still be 3 — clamp it to the counting step instead of
    // rendering a step with no content.
    LaunchedEffect(Unit) { if (step > 2) step = 2 }

    // Seed the form from any existing profile values once, in an effect
    // keyed on the profile flow — never during composition: mutating
    // state vars mid-composition is the exact pattern the
    // ProfileScreen fix removed. The seeded guard stays as a
    // belt-and-braces. Draft texts seed ONLY when empty, so a
    // rememberSaveable-restored draft is never overwritten with the
    // stored values (the effect runs after saveable restore, as in
    // ProfileScreen). goal / avatarIndex have no "empty"
    // value, so they seed only inside the !seeded block: a restored
    // draft implies seeded was restored true too, so this block is
    // skipped on a remount and they keep the restored values.
    LaunchedEffect(profile) {
        val existing = profile
        if (existing != null && !seeded) {
            seeded = true
            if (name.isEmpty()) name = existing.name
            if (city.isEmpty()) city = existing.city
            // R27: normalise the seeded values exactly as the import
            // clamps do (Repository import): a pre-round-24 hand-edited
            // backup can hold a goal outside 3000..20000 or a language
            // other than en/ar — re-seeding either verbatim would
            // re-persist it at Finish and leave Profile with no
            // language chip selected.
            goal = existing.goal.coerceIn(3000, 20000)
            language = if (existing.language == "en" || existing.language == "ar") existing.language else "en"
            if (avatarUri == null) avatarUri = existing.avatarUri
            avatarIndex = existing.avatarIndex
            seededAvatarUri = existing.avatarUri
            if (heightText.isEmpty() && existing.heightCm != null) {
                heightText = existing.heightCm.toString()
            }
            if (weightText.isEmpty() && existing.weightKg != Constants.DEFAULT_WEIGHT_KG) {
                weightText = existing.weightKg.toString()
            }
        }
    }

    val photoPickerLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        obAvatarPickGen += 1
        val pickGen = obAvatarPickGen
        scope.launch {
            // GetContent grants are transient and the persistable
            // permission is swallowed for providers that do not grant
            // it: copy into app-private storage so the photo survives
            // restarts, and keep the private path in local state.
            val previous = avatarUri
            val stored = withContext(Dispatchers.IO) {
                copyPickedAvatarToPrivate(context, uri)
            }
            // A newer pick (or a remove / illustrated pick) landed
            // while this copy was in flight: this result is stale.
            // Drop it instead of overwriting the user's newer choice,
            // and delete the file this copy just wrote so it does not
            // orphan in filesDir/avatars/.
            if (pickGen != obAvatarPickGen) {
                if (stored != null) {
                    withContext(Dispatchers.IO) {
                        deletePrivateAvatarFile(context, stored)
                    }
                }
                return@launch
            }
            if (stored != null) {
                // A photo-copy failure reported here clears itself on
                // the next successful pick, so a stale error never sits
                // next to the new photo (mirrors ProfileScreen clearing
                // its error status on a successful pick).
                if (errorRes == R.string.ob_avatar_photo_error) errorRes = null
                // Keep avatarIndex: the photo wins in display, and the
                // illustrated avatar stays the fallback when the photo
                // is removed later. Delete the previous session-picked
                // file BEFORE it is replaced in state (L-28), so
                // re-picks do not leak one file per pick and a crash
                // cannot leave the new photo in state with the old file
                // still present; the seeded photo is never deleted here
                // (see seededAvatarUri).
                if (previous != null && previous != seededAvatarUri) {
                    withContext(Dispatchers.IO) {
                        deletePrivateAvatarFile(context, previous)
                    }
                }
                avatarUri = stored
            } else {
                // M3 (mirrors ProfileScreen.kt photo pick, which sets
                // its error status on a null copy): a null copy used to
                // show nothing — the tap looked dead. Report it on the
                // shared bottom error slot, with a retry cue; the
                // previous photo (if any) is left untouched, and
                // tapping "Upload a photo" again retries the pick.
                errorRes = R.string.ob_avatar_photo_error
            }
        }
    }

    // Removing the photo only drops the photo; the illustrated avatar is
    // the fallback (avatarIndex is kept). A session-picked file is deleted
    // at once; a seeded photo is deleted at Finish, once the removal has
    // been saved.
    fun removeObPhoto() {
        // Invalidate any photo copy still in flight: the removal must
        // not be undone when that copy lands.
        obAvatarPickGen += 1
        val current = avatarUri
        if (current != null && current != seededAvatarUri) {
            // Delete BEFORE clearing the state (L-28): the old
            // fire-and-forget launch left a process-death gap where
            // the photo was already dropped from state while its file
            // still sat orphaned under filesDir/avatars/. The delete
            // is awaited here, then the state clears.
            scope.launch {
                withContext(Dispatchers.IO) { deletePrivateAvatarFile(context, current) }
                avatarUri = null
            }
        } else {
            avatarUri = null
        }
    }

    fun pickLanguage(picked: String) {
        // The language is the user's explicit choice: it is
        // persisted immediately, and MainActivity applies it at
        // once (profile flow + recreate), so this screen itself
        // switches language now. Everything else stays local
        // until Finish. A persist failure must not leave the chip
        // showing the new language while the DB keeps the old one
        // (A4-N3): revert the local choice and surface the error
        // via errorRes, so the user can retry instead of the
        // screen silently reverting on recreation.
        if (languageSaving) return
        languageSaving = true
        val previous = language
        language = picked; errorRes = null
        scope.launch {
            try {
                repository.updateProfileAtomically { it.copy(language = picked) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                language = previous
                errorRes = R.string.dt2_ob_save_error
            } finally {
                languageSaving = false
            }
        }
    }

    // Finish: save the profile once and go to Today. Reached from
    // the counting step after the Activity result, after Later,
    // or at once when counting needs no prompt (below API 29, or
    // already granted).
    fun finishOnboarding() {
        // A stale failure from a previous Finish attempt must not
        // sit next to the saving spinner during the retry: clear
        // it when the attempt starts.
        errorRes = null
        // Synchronous guard: enabled = !saving alone does not stop
        // a second tap landing before recomposition — two Finish
        // coroutines would duplicate the profile save and the
        // navigate(HOME).
        if (saving) return
        saving = true
        scope.launch {
            try {
                // D15/D17: no step-source choice in onboarding —
                // Built-in is the default and always on. The stored
                // default is BUILTIN too (Entities.kt), so a fresh
                // install can never finish without a step source.
                // Health Connect linking lives only in Settings.
                // The transform receives the row as read under the
                // lock, so the weight fallback below still uses the
                // stored weight when the field is blank. Height
                // blank keeps the stored height (null on a fresh
                // install: BMI stays unset, never invented).
                // R17: read the trimmed drafts into locals BEFORE
                // the atomic save, so the copy call takes plain
                // values. Same values, same read point, same
                // atomic save.
                val trimmedName = name.trim()
                val trimmedCity = city.trim()
                // R27: normalise again at save time (defence in
                // depth — the seed above already guarantees en/ar,
                // but this is the last write).
                val saveLanguage = if (language == "en" || language == "ar") language else "en"
                val parsedHeight = normaliseDigits(heightText)
                    .toIntOrNull()?.takeIf { it in 100..250 }
                val parsedWeight = normaliseDigits(weightText).toIntOrNull()
                repository.updateProfileAtomically { p ->
                    p.copy(
                        name = trimmedName,
                        city = trimmedCity,
                        goal = goal,
                        heightCm = parsedHeight ?: p.heightCm,
                        weightKg = parsedWeight ?: p.weightKg,
                        language = saveLanguage,
                        avatarUri = avatarUri,
                        avatarIndex = avatarIndex,
                        stepSource = StepSource.BUILTIN.name,
                        onboardingDone = true
                    )
                }
                // L1: a brand-new user never had the old ladder, so
                // the one-time ladder banner is pre-dismissed here;
                // only upgraders (onboarding already done before
                // L1) ever see it.
                context.getSharedPreferences(
                    "mashy_home", Context.MODE_PRIVATE
                ).edit()
                    .putBoolean("l1_ladder_banner_dismissed", true)
                    .apply()
                // A seeded photo that is no longer referenced —
                // removed, or replaced by a new photo — is now
                // unreferenced: delete its file. (The old check
                // only deleted it when the photo was removed, so
                // picking a new photo over a seeded one orphaned
                // its file.) Ordering is deliberate (Area-4 L2):
                // the delete runs AFTER the save above, not before
                // it. Deleting first could destroy the photo the
                // profile still points at if the save then failed,
                // leaving the profile referencing a deleted file.
                // If the process dies between the save and this
                // delete, the file is merely orphaned, and the
                // startup sweep in MainActivity
                // (sweepOrphanAvatars) removes it. File I/O off
                // Main (canonicalPath + delete).
                if (seededAvatarUri != null && avatarUri != seededAvatarUri) {
                    withContext(Dispatchers.IO) {
                        deletePrivateAvatarFile(context, seededAvatarUri)
                    }
                }
                navController.navigate(Routes.HOME) {
                    popUpTo(Routes.ONBOARDING) { inclusive = true }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                errorRes = R.string.dt2_ob_save_error
            } finally {
                saving = false
            }
        }
    }

    // R6 counting step: ONLY the Activity permission is asked
    // here, after its one-line explainer. Either answer finishes
    // onboarding to Today; the result is recorded so Today never
    // re-asks in a loop (denied → banner with Open settings).
    // Synchronous guard: a rapid double-tap on Allow must not
    // launch the system prompt twice (saving only flips after
    // the result returns).
    var activityAsking by remember { mutableStateOf(false) }
    val activityPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        activityAsking = false
        ContextualPromptPrefs.recordActivityResult(context, granted)
        finishOnboarding()
    }

    fun onPrimary() {
        when (step.coerceIn(0, 2)) {
            0 -> when {
                name.isBlank() -> errorRes = R.string.ob_name_required
                city.isBlank() -> errorRes = R.string.ob_city_required
                else -> {
                    errorRes = null
                    step = 1
                }
            }
            1 -> {
                val height = normaliseDigits(heightText).toIntOrNull()
                val weight = normaliseDigits(weightText).toIntOrNull()
                when {
                    heightText.isNotBlank() &&
                        (height == null || height !in 100..250) ->
                        errorRes = R.string.r6_ob_height_invalid
                    weightText.isNotBlank() &&
                        (weight == null || weight !in 30..300) ->
                        errorRes = R.string.ob_weight_invalid
                    else -> {
                        errorRes = null
                        step = 2
                    }
                }
            }
            else -> {
                val needsPrompt =
                    Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
                        ContextCompat.checkSelfPermission(
                            context,
                            Manifest.permission.ACTIVITY_RECOGNITION
                        ) != PackageManager.PERMISSION_GRANTED
                if (needsPrompt) {
                    if (activityAsking) return
                    activityAsking = true
                    try {
                        activityPermissionLauncher.launch(
                            Manifest.permission.ACTIVITY_RECOGNITION
                        )
                    } catch (_: Exception) {
                        activityAsking = false
                        // A failed launch must not strand the user
                        // on this step: finish, and Today's banner
                        // carries the honest counting-off state.
                        finishOnboarding()
                    }
                } else {
                    finishOnboarding()
                }
            }
        }
    }

    OnboardingContent(
        state = OnboardingState(
            step = step.coerceIn(0, 2),
            language = language,
            languageSaving = languageSaving,
            name = name,
            city = city,
            goal = goal,
            heightText = heightText,
            weightText = weightText,
            errorRes = errorRes,
            saving = saving
        ),
        callbacks = OnboardingCallbacks(
            onLanguage = ::pickLanguage,
            onNameChange = { name = it; errorRes = null },
            onCityChange = { city = it; errorRes = null },
            onGoalChange = { goal = it },
            onHeightChange = {
                heightText = it.filter { c -> isNormalisableDigit(c) }
                errorRes = null
            },
            onWeightChange = {
                weightText = it.filter { c ->
                    isNormalisableDigit(c) || c == '.' || c == '٫'
                }
                errorRes = null
            },
            onBack = { step -= 1; errorRes = null },
            onPrimary = ::onPrimary,
            onLaterCounting = {
                // Later is resolved, not a denial: Today's banner
                // keeps offering Allow instead of only Settings.
                // Never while the system prompt is already up.
                if (!activityAsking) {
                    ContextualPromptPrefs.recordActivityLater(context)
                    finishOnboarding()
                }
            }
        ),
        avatarContent = {
            ObAvatarPicker(
                avatarUri = avatarUri,
                avatarIndex = avatarIndex,
                name = name,
                onPickPhoto = { photoPickerLauncher.launch("image/*") },
                // Keep avatarIndex: removing the photo only drops
                // the photo; the illustrated avatar is the fallback.
                onRemovePhoto = { removeObPhoto() },
                onPickIllustrated = {
                    // Invalidate any photo copy still in flight: the
                    // illustrated choice must not be overwritten
                    // when that copy lands.
                    obAvatarPickGen += 1
                    // The previous photo file is about to become
                    // unreferenced: delete it BEFORE clearing the
                    // state (L-28, round 10) — the old
                    // fire-and-forget launch left a process-death
                    // gap where the photo was already dropped while
                    // its file still sat orphaned under
                    // filesDir/avatars/. The seeded photo is NOT
                    // deleted here — Finish deletes it once the
                    // removal has been saved.
                    val previous = avatarUri
                    val pickedIndex = it
                    scope.launch {
                        if (previous != null && previous != seededAvatarUri) {
                            withContext(Dispatchers.IO) {
                                deletePrivateAvatarFile(context, previous)
                            }
                        }
                        avatarIndex = pickedIndex; avatarUri = null
                    }
                }
            )
        }
    )
}

data class OnboardingState(
    val step: Int = 0,
    val language: String = "en",
    val languageSaving: Boolean = false,
    val name: String = "",
    val city: String = "",
    val goal: Int = Constants.DEFAULT_GOAL,
    val heightText: String = "",
    val weightText: String = "",
    val errorRes: Int? = null,
    val saving: Boolean = false,
    val isSample: Boolean = false
) {
    val arabic: Boolean get() = language == "ar"
}

data class OnboardingCallbacks(
    val onLanguage: (String) -> Unit = {},
    val onNameChange: (String) -> Unit = {},
    val onCityChange: (String) -> Unit = {},
    val onGoalChange: (Int) -> Unit = {},
    val onHeightChange: (String) -> Unit = {},
    val onWeightChange: (String) -> Unit = {},
    val onBack: () -> Unit = {},
    val onPrimary: () -> Unit = {},
    val onLaterCounting: () -> Unit = {}
)

/**
 * Stateless onboarding rendering (R6): step 1 name + city,
 * step 2 height / weight / goal (may be left empty), step 3
 * the one-line step-counting explainer before the Activity
 * prompt. Labels shrink to one line (D12); sentences wrap.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun OnboardingContent(
    state: OnboardingState,
    callbacks: OnboardingCallbacks = OnboardingCallbacks(),
    avatarContent: @Composable () -> Unit = {}
) {
    val colors = LocalMashyColors.current
    val step = state.step.coerceIn(0, 2)
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = MashyScreenSidePadding, vertical = 24.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            FitText(
                text = stringResource(R.string.ob_app_name),
                style = MaterialTheme.typography.headlineMedium.copy(
                    fontWeight = FontWeight.Bold
                ),
                color = colors.onSurface,
                modifier = Modifier.weight(1f)
            )
            if (state.isSample) {
                LabelChip(stringResource(R.string.design_catalog_example))
            }
        }
        Spacer(Modifier.height(8.dp))
        FitText(
            text = stringResource(R.string.ob_step_of, step + 1, 3),
            style = MaterialTheme.typography.labelMedium,
            color = colors.onSurfaceVariant
        )
        Spacer(Modifier.height(24.dp))

        when (step) {
            0 -> {
                FitText(
                    text = stringResource(R.string.ob_welcome_title),
                    style = MaterialTheme.typography.titleLarge.copy(
                        fontWeight = FontWeight.Bold
                    ),
                    color = colors.onSurface
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = stringResource(R.string.ob_welcome_sub),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurfaceVariant
                )
                Spacer(Modifier.height(16.dp))
                FitText(
                    text = stringResource(R.string.ob_lang_title),
                    style = MaterialTheme.typography.titleMedium.copy(
                        fontWeight = FontWeight.Bold
                    ),
                    color = colors.onSurface
                )
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    FilterChip(
                        selected = state.language == "ar",
                        enabled = !state.languageSaving,
                        onClick = { callbacks.onLanguage("ar") },
                        label = { Text(stringResource(R.string.ob_lang_ar)) }
                    )
                    FilterChip(
                        selected = state.language == "en",
                        enabled = !state.languageSaving,
                        onClick = { callbacks.onLanguage("en") },
                        label = { Text(stringResource(R.string.ob_lang_en)) }
                    )
                }
                Spacer(Modifier.height(24.dp))
                FitText(
                    text = stringResource(R.string.ob_profile_title),
                    style = MaterialTheme.typography.titleLarge.copy(
                        fontWeight = FontWeight.Bold
                    ),
                    color = colors.onSurface
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = stringResource(R.string.ob_city_only_note),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurfaceVariant
                )
                Spacer(Modifier.height(16.dp))
                OutlinedTextField(
                    value = state.name,
                    onValueChange = callbacks.onNameChange,
                    label = { Text(stringResource(R.string.ob_name_label)) },
                    placeholder = { Text(stringResource(R.string.ob_name_hint)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = state.city,
                    onValueChange = callbacks.onCityChange,
                    label = { Text(stringResource(R.string.ob_city_label)) },
                    placeholder = { Text(stringResource(R.string.ob_city_hint)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(24.dp))
                FitText(
                    text = stringResource(R.string.ob_avatar_title),
                    style = MaterialTheme.typography.titleMedium.copy(
                        fontWeight = FontWeight.Bold
                    ),
                    color = colors.onSurface
                )
                Spacer(Modifier.height(12.dp))
                avatarContent()
            }
            1 -> {
                FitText(
                    text = stringResource(R.string.r6_ob_body_title),
                    style = MaterialTheme.typography.titleLarge.copy(
                        fontWeight = FontWeight.Bold
                    ),
                    color = colors.onSurface
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = stringResource(R.string.r6_ob_optional_note),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurfaceVariant
                )
                Spacer(Modifier.height(16.dp))
                OutlinedTextField(
                    value = state.heightText,
                    onValueChange = callbacks.onHeightChange,
                    label = {
                        Text(
                            stringResource(R.string.r6_ob_height_label) +
                                " — " + stringResource(R.string.common_optional)
                        )
                    },
                    placeholder = {
                        Text(stringResource(R.string.r6_ob_height_hint))
                    },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Number
                    ),
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = state.weightText,
                    onValueChange = callbacks.onWeightChange,
                    // Arabic-Indic digits are converted at save time (M8).
                    label = {
                        Text(
                            stringResource(R.string.ob_weight_label) +
                                " — " + stringResource(R.string.common_optional)
                        )
                    },
                    placeholder = { Text(stringResource(R.string.ob_weight_hint)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Number
                    ),
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(24.dp))
                FitText(
                    text = stringResource(R.string.ob_goal_title),
                    style = MaterialTheme.typography.titleLarge.copy(
                        fontWeight = FontWeight.Bold
                    ),
                    color = colors.onSurface
                )
                Spacer(Modifier.height(16.dp))
                // 5 preset chips do not fit in one Row on a 360dp phone
                // (~400dp needed vs ~312dp available) — wrap to a second row.
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    for (preset in Constants.GOAL_PRESETS) {
                        FilterChip(
                            selected = state.goal == preset,
                            onClick = { callbacks.onGoalChange(preset) },
                            label = {
                                Text(formatNum(preset.toLong(), state.arabic))
                            }
                        )
                    }
                }
                Spacer(Modifier.height(16.dp))
                // Custom goal: presets alone can't pick e.g. 12,000.
                // The goal is the step's hero number (Google Fit's
                // big-value style), not a body title.
                FitText(
                    text = formatNum(state.goal.toLong(), state.arabic) +
                        " " + stringResource(R.string.common_steps),
                    style = MaterialTheme.typography.titleLarge.copy(
                        fontWeight = FontWeight.Bold
                    ),
                    color = colors.onSurface
                )
                Slider(
                    value = state.goal.toFloat(),
                    onValueChange = {
                        callbacks.onGoalChange((it / 1000).toInt() * 1000)
                    },
                    valueRange = 3000f..20000f,
                    steps = 16,
                    modifier = Modifier.fillMaxWidth()
                )
            }
            else -> {
                FitText(
                    text = stringResource(R.string.r6_ob_counting_title),
                    style = MaterialTheme.typography.titleLarge.copy(
                        fontWeight = FontWeight.Bold
                    ),
                    color = colors.onSurface
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = stringResource(R.string.r6_ob_counting_body),
                    style = MaterialTheme.typography.bodyLarge,
                    color = colors.onSurfaceVariant
                )
            }
        }

        state.errorRes?.let {
            Spacer(Modifier.height(12.dp))
            Text(
                stringResource(it),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.error
            )
        }

        Spacer(Modifier.height(MashySpacing.xxl))
        Row(
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (step > 0) {
                OutlinedButton(
                    onClick = callbacks.onBack,
                    enabled = !state.saving,
                    modifier = Modifier.height(56.dp)
                ) {
                    FitText(
                        text = stringResource(R.string.common_back),
                        style = MaterialTheme.typography.labelLarge
                    )
                }
            }
            if (step == 2) {
                TextButton(
                    onClick = callbacks.onLaterCounting,
                    enabled = !state.saving,
                    modifier = Modifier.height(56.dp)
                ) {
                    FitText(
                        text = stringResource(R.string.later),
                        style = MaterialTheme.typography.labelLarge
                    )
                }
            }
            // The primary action fills the row at 56dp, matching
            // the auth buttons' height.
            Button(
                enabled = !state.saving,
                modifier = Modifier.weight(1f).height(56.dp),
                onClick = callbacks.onPrimary
            ) {
                if (state.saving) {
                    CircularProgressIndicator(
                        modifier = Modifier
                            .size(18.dp)
                            .padding(end = 8.dp)
                    )
                    FitText(
                        text = stringResource(R.string.ob_saving),
                        style = MaterialTheme.typography.labelLarge
                    )
                } else {
                    FitText(
                        text = stringResource(
                            if (step == 2) R.string.r6_ob_allow_counting
                            else R.string.ob_continue
                        ),
                        style = MaterialTheme.typography.labelLarge
                    )
                }
            }
        }
    }
}

/** Screenshot sample states, clearly labelled مثال/Example. */
internal fun onboardingSampleState(
    arabic: Boolean,
    step: Int
): OnboardingState = OnboardingState(
    step = step,
    language = if (arabic) "ar" else "en",
    name = if (arabic) "سارة" else "Sara",
    city = if (arabic) "القاهرة" else "Cairo",
    goal = 8_000,
    heightText = if (arabic) "١٧٥" else "175",
    weightText = if (arabic) "٧٠" else "70",
    isSample = true
)

/** Digits normaliseDigits actually converts: ASCII, Arabic-Indic and
 * Extended Arabic-Indic. Any other Unicode digit (e.g. Devanagari ७
 * U+096D) is NOT converted, so the input filters below must reject it
 * at the door — Char.isDigit() accepts it, normaliseDigits leaves it,
 * and toIntOrNull() then fails, blocking step 2 with a misleading
 * ob_weight_invalid (P-1). Same helper as ProfileScreen. */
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

private val OB_AVATAR_DRAWABLES = listOf(
    R.drawable.avatar_1,
    R.drawable.avatar_2,
    R.drawable.avatar_3,
    R.drawable.avatar_4,
    R.drawable.avatar_5,
    R.drawable.avatar_6
)


/** Photo (wins when set) / illustrated avatar / placeholder circle. */
@Composable
private fun ObAvatarView(uri: String?, index: Int, name: String, size: Dp) {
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
            index in OB_AVATAR_DRAWABLES.indices -> Image(
                painter = painterResource(OB_AVATAR_DRAWABLES[index]),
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

/** Photo upload + 6 illustrated avatars for onboarding (H7). Picks are kept
 * in local state and only persisted when onboarding finishes. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ObAvatarPicker(
    avatarUri: String?,
    avatarIndex: Int,
    name: String,
    onPickPhoto: () -> Unit,
    onRemovePhoto: () -> Unit,
    onPickIllustrated: (Int) -> Unit
) {
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            ObAvatarView(uri = avatarUri, index = avatarIndex, name = name, size = 56.dp)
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
            for (i in OB_AVATAR_DRAWABLES.indices) {
                Image(
                    painter = painterResource(OB_AVATAR_DRAWABLES[i]),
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

/** Copy a picked image into app-private storage and return its absolute
 * path, or null on failure. The stored path — not the provider URI — is
 * what gets saved at Finish, so the photo survives app restarts
 * (GetContent grants are transient). Previous avatar files are deleted by
 * the caller after the new photo is picked ([deletePrivateAvatarFile]),
 * not here: if this copy fails, the previous photo is still the one shown.
 * A failed copy also deletes the destination file it just created, so an
 * empty or partial file never orphans in filesDir/avatars/ forever. */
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
 * just leaves an orphaned file, never an error. */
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
