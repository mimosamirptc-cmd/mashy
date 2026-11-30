package com.mashy.walkers.ui.screens

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.produceState
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import com.mashy.walkers.AppContainer
import com.mashy.walkers.R
import com.mashy.walkers.data.Constants
import com.mashy.walkers.data.StepSource
import com.mashy.walkers.service.HealthConnectManager
import com.mashy.walkers.service.HealthConnectManager.SyncResult
import com.mashy.walkers.ui.ConfirmSheet
import com.mashy.walkers.ui.formatNum
import com.mashy.walkers.ui.navigation.Routes
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import java.io.File
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Welcome / onboarding: language chooser, then profile setup asking for
 * CITY ONLY (name + city) plus an avatar, goal presets, optional weight,
 * and finally a step-source + Health Connect step.
 * Nothing is persisted until the user finishes — EXCEPT the language
 * choice, which is the user's explicit choice and is saved (and applied
 * at once, via MainActivity watching the profile language) the moment a
 * chip is tapped, so the onboarding UI itself switches language. The
 * Health Connect link + import are likewise deferred: step 3 only
 * records the choice locally and applies it at Finish. On finish the
 * profile is saved with onboardingDone = true and we go to Routes.HOME.
 */
@OptIn(ExperimentalLayoutApi::class)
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
    // drafts. Transient sync/launch state stays plain remember.
    // L-26: the Int drafts use mutableStateOf, not mutableIntStateOf —
    // MutableIntState has no rememberSaveable saver, so the old form
    // could not survive rotation (and could throw at save time). Int
    // itself is Bundle-saveable, so mutableStateOf<Int> restores fine.
    var step by rememberSaveable { mutableStateOf(0) }
    var language by rememberSaveable { mutableStateOf("en") }
    var name by rememberSaveable { mutableStateOf("") }
    var city by rememberSaveable { mutableStateOf("") }
    var goal by rememberSaveable { mutableStateOf(Constants.DEFAULT_GOAL) }
    var weightText by rememberSaveable { mutableStateOf("") }
    var errorRes by rememberSaveable { mutableStateOf<Int?>(null) }
    // Interleave guard for the language chips (A4-23): rapid ar->en taps
    // used to launch two concurrent updateProfileAtomically calls, and the
    // second chip's `previous` captured the first tap's un-persisted value,
    // so a failed second persist reverted the UI to a language the DB does
    // not hold. Same shape as the syncBusy guard: set synchronously on tap,
    // checked synchronously, cleared in finally. Plain remember — a save in
    // flight is transient, never restored state.
    var languageSaving by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var seeded by rememberSaveable { mutableStateOf(false) }
    // Avatar (H7, step 1) and step source (M13, step 3): local only until finish.
    var avatarUri by rememberSaveable { mutableStateOf<String?>(null) }
    var avatarIndex by rememberSaveable { mutableStateOf(-1) }
    // The avatar photo the existing profile already had when this screen
    // seeded (null on a fresh install). Session-picked files may be
    // deleted on re-pick/remove; the seeded file may only be deleted at
    // Finish, once its removal has actually been saved — abandoning
    // onboarding must not delete the photo the profile still points at.
    var seededAvatarUri by rememberSaveable { mutableStateOf<String?>(null) }
    // R47: `stateSaver` (not `saver`) + mutableStateOf — the `saver`
    // overloads return the plain value, which has no getValue/setValue
    // for `by` (CI run 46453925208). The `stateSaver` overload returns
    // MutableState, so `by` works.
    var obSource by rememberSaveable(stateSaver = stepSourceSaver) { mutableStateOf(StepSource.BUILTIN) }
    var syncBusy by remember { mutableStateOf(false) }
    var syncStatus by rememberSaveable { mutableStateOf<String?>(null) }
    // Sticky "failed" from a blocked replace-confirm (L-23, same as
    // ProfileScreen): the replace sheet sets syncStatus = "failed"
    // while a link is in flight, and the in-flight link's own
    // completion (markObLinked's "pending", or its "denied") must not
    // overwrite it — the failed replace stays until the user retries
    // (connectObApp clears this on entry) or dismisses it (the
    // BUILTIN/MANUAL chips and the Finish fallback clear it).
    var replaceFailedSticky by rememberSaveable { mutableStateOf(false) }
    var lastAttemptKey by remember { mutableStateOf<String?>(null) }
    // Health Connect choice recorded locally only until Finish (never
    // persisted or imported here): the app key the user picked once the
    // Steps permission was granted.
    var obPendingHealthApp by rememberSaveable { mutableStateOf<String?>(null) }
    // App key the user asked to link while another app is already pending.
    var pendingReplaceApp by remember { mutableStateOf<String?>(null) }

    // Pick-generation token (same shape as ProfileScreen): the photo
    // copy runs on IO, so a remove-photo or illustrated-avatar tap
    // landing mid-copy must win — the stale copy must not overwrite
    // it when it lands. Every pick bumps the token synchronously; the
    // copy applies only if its token is still current.
    var obAvatarPickGen by remember { mutableIntStateOf(0) }

    val arabic = language == "ar"

    // P-3: system Back on steps 1-3 goes to the previous step (same as
    // the in-app Back button) instead of popping the start destination
    // and finishing the activity, which discarded the rememberSaveable
    // drafts. On step 0 the handler is disabled, so system Back keeps
    // its default behaviour (exit onboarding as before).
    BackHandler(enabled = step > 0) { step -= 1; errorRes = null }

    // Seed the form from any existing profile values once, in an effect
    // keyed on the profile flow — never during composition: mutating
    // eleven state vars mid-composition is the exact pattern the
    // ProfileScreen fix removed. The seeded guard stays as a
    // belt-and-braces. Draft texts seed ONLY when empty, so a
    // rememberSaveable-restored draft is never overwritten with the
    // stored values (the effect runs after saveable restore, as in
    // ProfileScreen). goal / avatarIndex / obSource have no "empty"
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
            obSource = try {
                StepSource.valueOf(existing.stepSource)
            } catch (_: Exception) {
                StepSource.BUILTIN
            }
            // Seed the pending app too when the profile already uses HEALTH:
            // otherwise Finish would skip the re-sync (obPendingHealthApp ==
            // null) yet persist stepSource = HEALTH with no fresh import.
            if (obSource == StepSource.HEALTH) {
                if (obPendingHealthApp == null) obPendingHealthApp = existing.healthApp
            }
            if (weightText.isEmpty() && existing.weightKg != Constants.DEFAULT_WEIGHT_KG) {
                weightText = existing.weightKg.toString()
            }
        }
    }

    // ---- Health Connect choice for step 3: record it locally ONLY.
    // The link + import are applied at Finish. Nothing here calls
    // healthSync()/setStepSource(): step 3 must not persist anything
    // (the old code linked and imported the moment step 3 was shown).
    fun markObLinked(appKey: String) {
        obPendingHealthApp = appKey
        obSource = StepSource.HEALTH
        // L-23: the in-flight link's "pending" must not overwrite a
        // blocked replace-confirm's sticky "failed" (a fresh connect
        // clears the flag on entry, so a retry still reports).
        if (!replaceFailedSticky) syncStatus = "pending"
        syncBusy = false
    }

    val obHealthPermissionLauncher = rememberLauncherForActivityResult(
        HealthConnectManager.permissionContract()
    ) { granted ->
        val attemptKey = lastAttemptKey
        if (attemptKey == null) {
            syncBusy = false
            return@rememberLauncherForActivityResult
        }
        if (HealthConnectManager.hasStepsPermission(granted)) {
            markObLinked(attemptKey)
        } else {
            syncBusy = false
            // L-23: the in-flight attempt's denial must not overwrite
            // a blocked replace-confirm's sticky "failed".
            if (!replaceFailedSticky) syncStatus = "denied"
        }
    }

    fun connectObApp(appKey: String) {
        // Synchronous busy guard: syncBusy is set synchronously below
        // but never CHECKED — a second tap before recomposition
        // launched a second permission-launcher call.
        if (syncBusy) return
        // L-23: a fresh connect is a retry — its own outcome may
        // replace a blocked replace-confirm's sticky "failed".
        replaceFailedSticky = false
        lastAttemptKey = appKey
        syncBusy = true
        scope.launch {
            var handedOff = false
            try {
                // D4 (round 51): branch on the resolved providerState,
                // never on the raw SDK status — UPDATE_REQUIRED alone
                // cannot tell "not installed" from "installed but too
                // old", and the PackageManager check inside providerState
                // is what separates them.
                when (HealthConnectManager.providerState(context)) {
                    HealthConnectManager.ProviderState.AVAILABLE -> { /* proceed */ }
                    HealthConnectManager.ProviderState.UPDATE_REQUIRED -> {
                        if (!replaceFailedSticky) syncStatus = "hc_update_required"
                        return@launch
                    }
                    HealthConnectManager.ProviderState.NOT_INSTALLED -> {
                        if (!replaceFailedSticky) syncStatus = "hc_not_installed"
                        return@launch
                    }
                    HealthConnectManager.ProviderState.UNSUPPORTED -> {
                        if (!replaceFailedSticky) syncStatus = "hc_unsupported"
                        return@launch
                    }
                }
                // D4 (round 51, case (b)): probe the permission state
                // instead of a boolean check — a provider that cannot be
                // reached at all must show "could not reach it", never
                // launch a permission sheet that cannot open.
                when (HealthConnectManager.permissionProbe(context)) {
                    HealthConnectManager.PermissionProbe.Granted -> {
                        // Permission already granted: record the choice, do
                        // NOT sync yet — the import happens at Finish.
                        markObLinked(appKey)
                        return@launch
                    }
                    HealthConnectManager.PermissionProbe.NotGranted -> { /* fall through to the sheet */ }
                    HealthConnectManager.PermissionProbe.ProviderBroken -> {
                        if (!replaceFailedSticky) syncStatus = "hc_unreachable"
                        return@launch
                    }
                }
                obHealthPermissionLauncher.launch(HealthConnectManager.requiredPermissions())
                handedOff = true
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (!replaceFailedSticky) syncStatus = "failed"
            } finally {
                if (!handedOff) syncBusy = false
            }
        }
    }

    fun openSamsungHealth() {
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
            // Area-4 L3: same !replaceFailedSticky guard as the other
            // syncStatus writes — a failed Samsung Health launch must
            // not overwrite a sticky "failed" from a blocked
            // replace-confirm.
            if (!replaceFailedSticky) syncStatus = "failed"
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

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(24.dp)
    ) {
        Text(
            text = stringResource(R.string.ob_app_name),
            style = MaterialTheme.typography.headlineMedium
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = stringResource(R.string.ob_step_of, step + 1, 4),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(24.dp))

        when (step) {
            0 -> {
                Text(
                    text = stringResource(R.string.ob_welcome_title),
                    style = MaterialTheme.typography.titleLarge
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = stringResource(R.string.ob_welcome_sub),
                    style = MaterialTheme.typography.bodyMedium
                )
                Spacer(Modifier.height(24.dp))
                Text(
                    text = stringResource(R.string.ob_lang_title),
                    style = MaterialTheme.typography.titleMedium
                )
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    FilterChip(
                        selected = language == "ar",
                        enabled = !languageSaving,
                        // The language is the user's explicit choice: it
                        // is persisted immediately, and MainActivity
                        // applies it at once (profile flow + recreate),
                        // so this screen itself switches language now.
                        // Everything else stays local until Finish.
                        onClick = {
                            // A persist failure must not leave the chip
                            // showing the new language while the DB keeps
                            // the old one (A4-N3): revert the local choice
                            // and surface the error via errorRes (rendered
                            // below the step content), so the user can retry
                            // instead of the screen silently reverting on
                            // recreation.
                            if (languageSaving) return@FilterChip
                            languageSaving = true
                            val previous = language
                            language = "ar"; errorRes = null
                            scope.launch {
                                try {
                                    repository.updateProfileAtomically { it.copy(language = "ar") }
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (_: Exception) {
                                    language = previous
                                    errorRes = R.string.dt2_ob_save_error
                                } finally {
                                    languageSaving = false
                                }
                            }
                        },
                        label = { Text(stringResource(R.string.ob_lang_ar)) }
                    )
                    FilterChip(
                        selected = language == "en",
                        enabled = !languageSaving,
                        onClick = {
                            // Same A4-N3 handling as the Arabic chip: a
                            // failed persist reverts the local choice and
                            // shows the save error instead of silently
                            // diverging from the stored language.
                            if (languageSaving) return@FilterChip
                            languageSaving = true
                            val previous = language
                            language = "en"; errorRes = null
                            scope.launch {
                                try {
                                    repository.updateProfileAtomically { it.copy(language = "en") }
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (_: Exception) {
                                    language = previous
                                    errorRes = R.string.dt2_ob_save_error
                                } finally {
                                    languageSaving = false
                                }
                            }
                        },
                        label = { Text(stringResource(R.string.ob_lang_en)) }
                    )
                }
            }
            1 -> {
                Text(
                    text = stringResource(R.string.ob_profile_title),
                    style = MaterialTheme.typography.titleLarge
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = stringResource(R.string.ob_city_only_note),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(16.dp))
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it; errorRes = null },
                    label = { Text(stringResource(R.string.ob_name_label)) },
                    placeholder = { Text(stringResource(R.string.ob_name_hint)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = city,
                    onValueChange = { city = it; errorRes = null },
                    label = { Text(stringResource(R.string.ob_city_label)) },
                    placeholder = { Text(stringResource(R.string.ob_city_hint)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(24.dp))
                Text(
                    text = stringResource(R.string.ob_avatar_title),
                    style = MaterialTheme.typography.titleMedium
                )
                Spacer(Modifier.height(12.dp))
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
                        // state (L-28, round 10) — the old fire-and-
                        // forget launch left a process-death gap where
                        // the photo was already dropped while its file
                        // still sat orphaned under filesDir/avatars/.
                        // A seeded photo is NOT deleted here — Finish
                        // deletes it once the removal has been saved.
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
            2 -> {
                Text(
                    text = stringResource(R.string.ob_goal_title),
                    style = MaterialTheme.typography.titleLarge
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
                            selected = goal == preset,
                            onClick = { goal = preset },
                            label = { Text(formatNum(preset.toLong(), arabic)) }
                        )
                    }
                }
                Spacer(Modifier.height(16.dp))
                // Custom goal: presets alone can't pick e.g. 12,000.
                Text(
                    text = formatNum(goal.toLong(), arabic) + " " +
                        stringResource(R.string.common_steps),
                    style = MaterialTheme.typography.titleMedium
                )
                Slider(
                    value = goal.toFloat(),
                    onValueChange = { goal = (it / 1000).toInt() * 1000 },
                    valueRange = 3000f..20000f,
                    steps = 16,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(24.dp))
                OutlinedTextField(
                    value = weightText,
                    onValueChange = {
                        weightText = it.filter { c -> isNormalisableDigit(c) || c == '.' || c == '٫' }
                        errorRes = null
                    },
                    // Arabic-Indic digits are converted at save time (M8).
                    label = {
                        Text(
                            stringResource(R.string.ob_weight_label) +
                                " — " + stringResource(R.string.common_optional)
                        )
                    },
                    placeholder = { Text(stringResource(R.string.ob_weight_hint)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth()
                )
            }
            else -> {
                // Step source + Health Connect, one compact step (M13).
                Text(
                    text = stringResource(R.string.ob_source_title),
                    style = MaterialTheme.typography.titleLarge
                )
                Spacer(Modifier.height(16.dp))
                // R50: FlowRow, not Row — "Built-in step sensor" +
                // "Manual entry" barely fit on the M51 at an enlarged
                // font (16dp spare); a plain Row would crush the second
                // chip at a larger scale.
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for ((labelRes, value) in listOf(
                        R.string.prof_source_builtin to StepSource.BUILTIN,
                        R.string.prof_source_manual to StepSource.MANUAL
                    )) {
                        FilterChip(
                            selected = obSource == value,
                            onClick = {
                                obSource = value
                                syncStatus = null
                                // L-23: changing source dismisses a sticky
                                // failed replace as well.
                                replaceFailedSticky = false
                                obPendingHealthApp = null
                            },
                            label = {
                                Text(
                                    stringResource(labelRes),
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    text = stringResource(R.string.prof_source_health_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(16.dp))
                Text(
                    text = stringResource(R.string.prof_health_app),
                    style = MaterialTheme.typography.labelLarge
                )
                Spacer(Modifier.height(8.dp))
                for ((appRes, appKey) in listOf(
                    R.string.prof_app_samsung to "Samsung Health",
                    R.string.prof_app_health_connect to "Health Connect"
                )) {
                    val appLabel = stringResource(appRes)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(appLabel, modifier = Modifier.weight(1f))
                        if (obPendingHealthApp == appKey) {
                            // Permission granted only — nothing has synced
                            // yet (the sync runs at Finish). Saying
                            // "Connected" here lied when the Finish sync
                            // then failed (A4-22); Profile shows
                            // prof_connected_short only once
                            // healthConnected is actually true.
                            Text(
                                stringResource(R.string.ob_hc_permission_granted),
                                color = MaterialTheme.colorScheme.primary
                            )
                        } else {
                            Button(
                                enabled = !syncBusy,
                                onClick = {
                                    // Another app already pending: confirm
                                    // before replacing the choice.
                                    if (obPendingHealthApp != null) {
                                        pendingReplaceApp = appKey
                                    } else {
                                        connectObApp(appKey)
                                    }
                                }
                            ) {
                                Text(stringResource(R.string.prof_connect_app_fmt, appLabel))
                            }
                        }
                    }
                    if (appKey == "Samsung Health") {
                        Spacer(Modifier.height(4.dp))
                        Text(
                            stringResource(R.string.prof_hc_samsung_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.height(8.dp))
                        OutlinedButton(onClick = { openSamsungHealth() }) {
                            Text(stringResource(R.string.prof_samsung_open))
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                }
                syncStatus?.let { status ->
                    // Area-4 L4: unknown values render nothing at all —
                    // the old `else -> ""` still emitted an empty Text
                    // plus its Spacer. Known statuses only; the retry
                    // buttons below are already gated on known statuses.
                    val statusText = when (status) {
                        "pending" -> stringResource(R.string.ob_hc_pending)
                        "failed" -> stringResource(R.string.prof_sync_failed)
                        "denied" -> stringResource(R.string.prof_hc_denied)
                        // D4 (round 51): "hc_not_installed" is the honest
                        // not-installed message (Install button below);
                        // "hc_unavailable" is kept only as a legacy alias
                        // for a pre-round-51 saved syncStatus, and renders
                        // the same message + Install button.
                        "hc_not_installed", "hc_unavailable" -> stringResource(R.string.prof_hc_unavailable)
                        "hc_update_required" -> stringResource(R.string.prof_hc_update_required)
                        "hc_unsupported" -> stringResource(R.string.prof_hc_unsupported)
                        "hc_unreachable" -> stringResource(R.string.prof_hc_unreachable)
                        else -> null
                    }
                    if (statusText != null) {
                        Spacer(Modifier.height(4.dp))
                        Text(
                            statusText,
                            color = if (status == "failed" || status == "denied" ||
                                status == "hc_not_installed" || status == "hc_unavailable" ||
                                status == "hc_update_required" ||
                                status == "hc_unsupported" || status == "hc_unreachable"
                            ) MaterialTheme.colorScheme.error
                            else MaterialTheme.colorScheme.onSurface
                        )
                    }
                    if (status == "hc_not_installed" || status == "hc_unavailable" ||
                        status == "hc_update_required"
                    ) {
                        Spacer(Modifier.height(8.dp))
                        // R50: FlowRow, not Row — "Install/Update Health
                        // Connect" + "Try again" barely fit on the M51 at
                        // an enlarged font; a plain Row would crush the
                        // Retry button at a larger scale.
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            // D4 (round 51): the button is derived from
                            // the status itself, never from a stored
                            // hcCanInstall flag (removed — D4-4): a
                            // not-installed status always offers Install,
                            // an outdated provider always offers Update,
                            // so no stale flag can ever hide the button.
                            Button(
                                onClick = { HealthConnectManager.openHealthConnectInPlayStore(context) }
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
                                onClick = { lastAttemptKey?.let { connectObApp(it) } }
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
                            onClick = { lastAttemptKey?.let { connectObApp(it) } }
                        ) {
                            Text(stringResource(R.string.common_retry))
                        }
                    }
                }
            }
        }

        errorRes?.let {
            Spacer(Modifier.height(12.dp))
            Text(stringResource(it), color = MaterialTheme.colorScheme.error)
        }

        Spacer(Modifier.height(32.dp))
        Row(
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (step > 0) {
                OutlinedButton(onClick = { step -= 1; errorRes = null }) {
                    Text(stringResource(R.string.common_back))
                }
            }
            Button(
                enabled = !saving,
                onClick = {
                    when (step) {
                        0 -> {
                            step = 1
                        }
                        1 -> {
                            when {
                                name.isBlank() -> errorRes = R.string.ob_name_required
                                city.isBlank() -> errorRes = R.string.ob_city_required
                                else -> {
                                    errorRes = null
                                    step = 2
                                }
                            }
                        }
                        2 -> {
                            val weight = normaliseDigits(weightText).toIntOrNull()
                            if (weightText.isNotBlank() && (weight == null || weight !in 30..300)) {
                                errorRes = R.string.ob_weight_invalid
                                return@Button
                            }
                            errorRes = null
                            step = 3
                        }
                        else -> {
                            // A stale failure from the previous Finish
                            // attempt must not sit next to the saving
                            // spinner during the retry: clear it when the
                            // attempt starts.
                            errorRes = null
                            // Synchronous guard: enabled = !saving alone
                            // does not stop a second tap landing before
                            // recomposition — two Finish coroutines would
                            // duplicate the sync, the profile save and the
                            // navigate(HOME).
                            if (saving) return@Button
                            saving = true
                            scope.launch {
                                try {
                                    // HEALTH with no linked app is a dead
                                    // source: disconnectHealth leaves
                                    // stepSource alone, and a seeded
                                    // profile can already hold HEALTH with
                                    // a null healthApp (the seed copies
                                    // the nullable healthApp). Do NOT
                                    // persist that — fall back to on-phone
                                    // counting and stay on this step with
                                    // a visible message, so the user sees
                                    // the fallback instead of completing
                                    // onboarding with a dead source. The
                                    // next Finish tap saves with BUILTIN.
                                    if (obSource == StepSource.HEALTH && obPendingHealthApp == null) {
                                        obSource = StepSource.BUILTIN
                                        // A stale syncStatus from a
                                        // failed link attempt must not
                                        // stay rendered next to the
                                        // fallback message (the
                                        // BUILTIN/MANUAL chips already
                                        // clear it when the source changes).
                                        syncStatus = null
                                        // L-23: the fallback dismisses a
                                        // sticky failed replace as well.
                                        replaceFailedSticky = false
                                        errorRes = R.string.ob_hc_fallback_builtin
                                        return@launch
                                    }
                                    // The deferred Health Connect link +
                                    // import runs BEFORE the profile is
                                    // saved with HEALTH as the source: the
                                    // sync does not need the source set
                                    // first (healthSync records the link
                                    // itself), and persisting HEALTH +
                                    // onboardingDone = true first would
                                    // leave a dead HEALTH source if the
                                    // process died before the fallback —
                                    // or if the fallback itself threw.
                                    // Only a successful sync persists
                                    // HEALTH. A failure saves NOTHING and
                                    // stays on this step: the HEALTH choice
                                    // is kept pending (obSource is NOT
                                    // downgraded, obPendingHealthApp is NOT
                                    // cleared), so a second Finish tap
                                    // retries the sync instead of
                                    // completing onboarding with BUILTIN
                                    // while the failure is still on screen.
                                    // Only an explicit source change (the
                                    // step-3 chips clear the pending app)
                                    // drops the HEALTH choice.
                                    var healthSyncFailed = false
                                    var finishFailedGeneric = false
                                    if (obSource == StepSource.HEALTH && obPendingHealthApp != null) {
                                        try {
                                            // D4-3 (round 51): the Finish
                                            // sync keeps the specific
                                            // outcome instead of collapsing
                                            // everything into "failed" —
                                            // same status values (and
                                            // Install/Update buttons) as
                                            // the connect path above, so an
                                            // update that became due between
                                            // connect and Finish still shows
                                            // the update guidance. The
                                            // `when` stays exhaustive over
                                            // SyncResult: a new outcome
                                            // cannot silently fall through
                                            // to a generic failure.
                                            when (val finishResult = HealthConnectManager.syncTodayDetailed(
                                                context, obPendingHealthApp!!
                                            )) {
                                                is SyncResult.Added,
                                                SyncResult.NoNewSteps -> { /* linked */ }
                                                SyncResult.UpdateRequired -> {
                                                    if (!replaceFailedSticky) syncStatus = "hc_update_required"
                                                    healthSyncFailed = true
                                                }
                                                SyncResult.NotInstalled -> {
                                                    if (!replaceFailedSticky) syncStatus = "hc_not_installed"
                                                    healthSyncFailed = true
                                                }
                                                SyncResult.Unavailable -> {
                                                    if (!replaceFailedSticky) syncStatus = "hc_unsupported"
                                                    healthSyncFailed = true
                                                }
                                                SyncResult.Unreachable -> {
                                                    if (!replaceFailedSticky) syncStatus = "hc_unreachable"
                                                    healthSyncFailed = true
                                                }
                                                SyncResult.NoPermission -> {
                                                    if (!replaceFailedSticky) syncStatus = "denied"
                                                    healthSyncFailed = true
                                                }
                                                SyncResult.Failed -> {
                                                    if (!replaceFailedSticky) syncStatus = "failed"
                                                    healthSyncFailed = true
                                                    finishFailedGeneric = true
                                                }
                                            }
                                        } catch (e: CancellationException) {
                                            throw e
                                        } catch (_: Exception) {
                                            if (!replaceFailedSticky) syncStatus = "failed"
                                            healthSyncFailed = true
                                            finishFailedGeneric = true
                                        }
                                        if (healthSyncFailed) {
                                            // Area-4 L3: same
                                            // !replaceFailedSticky guard as
                                            // the other syncStatus writes —
                                            // a Finish sync failure must not
                                            // overwrite a sticky "failed"
                                            // from a blocked replace-confirm.
                                            // Only a true failure gets the
                                            // generic retry line: the
                                            // specific statuses above
                                            // already explain themselves
                                            // (with the Install/Update
                                            // button where one applies),
                                            // and "sync failed" would be
                                            // the wrong words for e.g. an
                                            // update that became due.
                                            if (finishFailedGeneric) {
                                                errorRes = R.string.ob_hc_finish_failed_retry
                                            }
                                            return@launch
                                        }
                                    }
                                    // Save atomically from the FRESH
                                    // post-sync row: the sync writes
                                    // healthLastSync / healthConnected /
                                    // healthApp, and saving from a
                                    // pre-sync copy would clobber them.
                                    // The transform receives the row as
                                    // read under the lock, so the weight
                                    // fallback below still uses the
                                    // stored weight when the field is blank.
                                    // R17: read the trimmed drafts into
                                    // locals BEFORE the atomic save, so the
                                    // copy call takes plain values — the
                                    // bare `name` reference inside the
                                    // p.copy(name = ...) argument list was
                                    // the unresolved reference at 922 in
                                    // run 46331179639. Same values, same
                                    // read point, same atomic save.
                                    val trimmedName = name.trim()
                                    val trimmedCity = city.trim()
                                    // R27: normalise again at save time
                                    // (defence in depth — the seed above
                                    // already guarantees en/ar, but this
                                    // is the last write).
                                    val saveLanguage = if (language == "en" || language == "ar") language else "en"
                                    repository.updateProfileAtomically { p ->
                                        p.copy(
                                            name = trimmedName,
                                            city = trimmedCity,
                                            goal = goal,
                                            weightKg = normaliseDigits(weightText).toIntOrNull()
                                                ?: p.weightKg,
                                            language = saveLanguage,
                                            avatarUri = avatarUri,
                                            avatarIndex = avatarIndex,
                                            stepSource = obSource.name,
                                            onboardingDone = true
                                        )
                                    }
                                    // A seeded photo that is no longer
                                    // referenced — removed, or replaced by
                                    // a new photo — is now unreferenced:
                                    // delete its file. (The old check only
                                    // deleted it when the photo was
                                    // removed, so picking a new photo over
                                    // a seeded one orphaned its file.)
                                    // Ordering is deliberate (Area-4 L2):
                                    // the delete runs AFTER the save above,
                                    // not before it. Deleting first could
                                    // destroy the photo the profile still
                                    // points at if the save then failed,
                                    // leaving the profile referencing a
                                    // deleted file. If the process dies
                                    // between the save and this delete, the
                                    // file is merely orphaned, and the
                                    // startup sweep in MainActivity
                                    // (sweepOrphanAvatars) removes it.
                                    // File I/O off Main (canonicalPath +
                                    // delete).
                                    if (seededAvatarUri != null && avatarUri != seededAvatarUri) {
                                        withContext(Dispatchers.IO) {
                                            deletePrivateAvatarFile(context, seededAvatarUri)
                                        }
                                    }
                                    // A failed sync never reaches here: it
                                    // returns early above, unsaved, so the
                                    // user stays on this step and Finish
                                    // can retry it. Reaching here means
                                    // the sync (if any) succeeded.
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
                    }
                }
            ) {
                if (saving) {
                    CircularProgressIndicator(
                        modifier = Modifier
                            .size(18.dp)
                            .padding(end = 8.dp)
                    )
                    Text(stringResource(R.string.ob_saving))
                } else if (step == 3) {
                    Text(stringResource(R.string.ob_finish))
                } else {
                    Text(stringResource(R.string.ob_continue))
                }
            }
        }
    }

    // Replace-link confirm (same as Profile): only after an explicit tap.
    pendingReplaceApp?.let { appKey ->
        ConfirmSheet(
            title = stringResource(R.string.prof_replace_title),
            message = stringResource(
                R.string.prof_replace_msg_fmt,
                if (obPendingHealthApp == "Samsung Health") {
                    stringResource(R.string.prof_app_samsung)
                } else {
                    stringResource(R.string.prof_app_health_connect)
                },
                if (appKey == "Samsung Health") {
                    stringResource(R.string.prof_app_samsung)
                } else {
                    stringResource(R.string.prof_app_health_connect)
                }
            ),
            confirmLabel = stringResource(R.string.common_confirm),
            onConfirm = {
                pendingReplaceApp = null
                // Mirror the Profile replace sheet: connectObApp returns
                // silently when a sync is already in flight, so surface
                // feedback instead of doing nothing.
                if (syncBusy) {
                    // L-23: sticky — the in-flight link's completion
                    // (markObLinked's "pending", or its "denied") must
                    // not overwrite this "failed".
                    replaceFailedSticky = true
                    syncStatus = "failed"
                } else {
                    connectObApp(appKey)
                }
            },
            onDismiss = { pendingReplaceApp = null }
        )
    }
}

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

/** StepSource is an enum, so rememberSaveable needs an explicit saver
 * (round 10): saved as its name, restored with a BUILTIN fallback. */
private val stepSourceSaver = Saver<StepSource, String>(
    save = { it.name },
    restore = { try { StepSource.valueOf(it) } catch (_: Exception) { StepSource.BUILTIN } }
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
private fun ObAvatarPicker(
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
