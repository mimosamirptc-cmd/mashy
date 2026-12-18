package com.mashy.walkers.ui.screens

import com.mashy.walkers.findActivity

import com.mashy.walkers.startActivityFromUi

import android.Manifest
import android.app.Activity
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.app.DatePickerDialog
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.IntentFilter
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.ContactsContract
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.MutableFloatState
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.navigation.NavController
import com.google.android.gms.auth.api.signin.GoogleSignIn
import com.google.android.gms.auth.api.signin.GoogleSignInOptions
import com.google.android.gms.auth.api.signin.GoogleSignInStatusCodes
import com.google.android.gms.common.api.ApiException
import com.google.firebase.FirebaseException
import com.google.firebase.auth.PhoneAuthCredential
import com.google.firebase.auth.PhoneAuthProvider
import com.mashy.walkers.AppContainer
import com.mashy.walkers.BuildConfig
import com.mashy.walkers.R
import com.mashy.walkers.data.AccountDeletionPolicy
import com.mashy.walkers.data.AccountSwitchPolicy
import com.mashy.walkers.data.Backup
import com.mashy.walkers.data.Constants
import com.mashy.walkers.data.Dates
import com.mashy.walkers.data.InvalidBackupException
import com.mashy.walkers.data.LiveWalkActiveException
import com.mashy.walkers.data.Levels
import com.mashy.walkers.data.MonthlyGoal
import com.mashy.walkers.data.NoAutoBackupException
import com.mashy.walkers.data.ProfileEntity
import com.mashy.walkers.data.PushPolicy
import com.mashy.walkers.data.TrustedContactEntity
import com.mashy.walkers.data.WalkEntity
import com.mashy.walkers.service.ContextualPromptPrefs
import com.mashy.walkers.service.HealthConnectManager
import com.mashy.walkers.service.HealthConnectManager.SyncResult
import com.mashy.walkers.service.NotificationPrefs
import com.mashy.walkers.service.Notifications
import com.mashy.walkers.service.PushTopics
import com.mashy.walkers.service.StepCountingOptIn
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
import com.mashy.walkers.ui.design.AppBottomSheet
import com.mashy.walkers.ui.design.FitText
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

/** m6: chooser chosen-component broadcast for backup export. */
private const val BACKUP_CHOSEN_ACTION =
    "com.mashy.walkers.BACKUP_SHARE_CHOSEN"

/** m4: sign-out timeout, matching LoginScreen's 30 s network timeout. */
private const val SIGN_OUT_TIMEOUT_MS = 30_000L

// D13: the single Health Connect flow. Samsung Health syncs THROUGH
// Health Connect, so there is no separate "Samsung Health" link —
// every connect / sync / retry in Profile links as this value.
private const val HEALTH_APP_KEY = "Health Connect"

/**
 * R5 (design sections 8 + 14): the old 4,512-line Profile
 * scroll is split into stateless MeContent / ProgressContent /
 * SettingsContent (MeContent.kt / ProgressContent.kt /
 * SettingsContent.kt) with thin wrappers below. This file keeps
 * the shared stateful host: every read/write, launcher and
 * confirm sheet from the pre-R5 Profile, unchanged, plus the
 * Settings detail screens whose section bodies moved here
 * verbatim (Health Connect, step source, goals, account +
 * name/city/avatar, contacts, notifications, blocked, backup,
 * language/appearance, about). profile?section=… deep links
 * redirect to the detail screens in Nav.kt.
 */
@Composable
fun ProfileScreen(navController: NavController) {
    ProfileHost(navController, ProfileDestination.ME)
}

@Composable
fun ProgressScreen(navController: NavController) {
    ProfileHost(navController, ProfileDestination.PROGRESS)
}

@Composable
fun BadgesScreen(navController: NavController) {
    ProfileHost(navController, ProfileDestination.BADGES)
}

@Composable
fun SettingsScreen(navController: NavController) {
    ProfileHost(navController, ProfileDestination.SETTINGS)
}

@Composable
fun SettingsDetailScreen(navController: NavController, section: String) {
    ProfileHost(navController, ProfileDestination.DETAIL, section)
}

private enum class ProfileDestination {
    ME, PROGRESS, BADGES, SETTINGS, DETAIL
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ProfileHost(
    navController: NavController,
    destination: ProfileDestination,
    detailSection: String? = null
) {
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
    // F14 + appearance + reminders + privacy/delete (Settings).
    var autoRouteEnabled by remember {
        mutableStateOf(
            com.mashy.walkers.data.AutoRoutePolicy.isEnabled(context)
        )
    }
    var bedtimeReminder by remember {
        mutableStateOf(
            com.mashy.walkers.data.AppPrefs
                .bedtimeReminderEnabled(context)
        )
    }
    var waterReminder by remember {
        mutableStateOf(
            com.mashy.walkers.data.AppPrefs
                .waterReminderEnabled(context)
        )
    }
    var showPrivacy by remember { mutableStateOf(false) }
    var showDeleteAccount by remember { mutableStateOf(false) }
    var deleteTyped by remember { mutableStateOf("") }
    var deleteBusy by remember { mutableStateOf(false) }
    var deleteStatusRes by remember { mutableStateOf<Int?>(null) }
    // FIX-M51 1: inline re-auth inside the delete dialog. When
    // deleteAccount answers REAUTH_REQUIRED (any session older
    // than ~5 minutes — i.e. every real user), the dialog offers
    // the methods this account actually has: password for email
    // accounts, the Google picker for Google accounts, an SMS
    // code for phone accounts. A successful re-auth retries the
    // deletion automatically with the same typed confirmation;
    // success is shown in the dialog before navigating away.
    var deleteReauthMethods by remember {
        mutableStateOf<List<AccountDeletionPolicy.ReauthMethod>>(emptyList())
    }
    var deleteReauthPhone by remember { mutableStateOf<String?>(null) }
    var deletePassword by remember { mutableStateOf("") }
    var deleteSmsCode by remember { mutableStateOf("") }
    var deleteVerificationId by remember { mutableStateOf<String?>(null) }
    var deleteSmsSent by remember { mutableStateOf(false) }
    var deleteSuccess by remember { mutableStateOf(false) }
    // Phone verification is asynchronous: callbacks from a round
    // the user already dismissed must not re-authenticate (and
    // auto-retry deletion) behind a closed dialog. Each send
    // starts a new round; reset invalidates the old one.
    var deletePhoneRound by remember { mutableIntStateOf(0) }

    fun resetDeleteDialog() {
        deletePhoneRound += 1
        deleteTyped = ""
        deletePassword = ""
        deleteSmsCode = ""
        deleteVerificationId = null
        deleteSmsSent = false
        deleteReauthMethods = emptyList()
        deleteReauthPhone = null
        deleteStatusRes = null
        deleteSuccess = false
    }

    fun finishDeleteSuccess() {
        showDeleteAccount = false
        resetDeleteDialog()
        navController.navigate(Routes.ONBOARDING) {
            popUpTo(0) { inclusive = true }
        }
    }

    // One deletion attempt's outcome -> dialog state. SUCCESS
    // stays in the dialog (success text + Done) instead of
    // navigating straight to onboarding unseen.
    fun onDeleteResult(
        result: com.mashy.walkers.data.AccountDeletionResult
    ) {
        when (result.status) {
            com.mashy.walkers.data.AccountDeletionStatus.SUCCESS -> {
                deleteSuccess = true
                deleteStatusRes = null
                deletePassword = ""
                deleteSmsCode = ""
            }
            com.mashy.walkers.data.AccountDeletionStatus
                .REAUTH_REQUIRED -> {
                val options = AppContainer.authRepository
                    .deleteReauthOptions()
                deleteReauthMethods = options.methods
                deleteReauthPhone = options.phoneNumber
                // Fresh re-auth round: no stale password/code from
                // a previous attempt carries over.
                deletePassword = ""
                deleteSmsCode = ""
                deleteVerificationId = null
                deleteSmsSent = false
                deleteStatusRes = if (options.methods.isEmpty()) {
                    R.string.fx_acct_delete_reauth_unavailable
                } else {
                    null
                }
            }
            com.mashy.walkers.data.AccountDeletionStatus
                .ACCOUNT_MISMATCH ->
                deleteStatusRes = R.string.fx_acct_delete_mismatch
            com.mashy.walkers.data.AccountDeletionStatus
                .LOCAL_WIPE_FAILED ->
                deleteStatusRes =
                    R.string.fx_acct_delete_local_wipe_failed
            else ->
                deleteStatusRes = R.string.fx_acct_delete_failed
        }
    }

    // Runs deleteAccount with the typed confirmation. Caller
    // owns deleteBusy (set before, cleared in its finally).
    suspend fun runDeleteAttempt() {
        onDeleteResult(
            AppContainer.authRepository.deleteAccount(deleteTyped)
        )
    }

    fun launchDelete() {
        if (deleteBusy) return
        deleteBusy = true
        deleteStatusRes = null
        scope.launch {
            try {
                runDeleteAttempt()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                deleteStatusRes = R.string.fx_acct_delete_failed
            } finally {
                deleteBusy = false
            }
        }
    }

    // Re-authenticate, then automatically retry the deletion.
    // A failed re-auth deletes nothing and says so; the typed
    // confirmation is preserved for the retry either way.
    fun launchReauth(reauthenticate: suspend () -> Boolean) {
        if (deleteBusy) return
        deleteBusy = true
        deleteStatusRes = null
        scope.launch {
            try {
                if (reauthenticate()) {
                    runDeleteAttempt()
                } else {
                    deleteStatusRes =
                        R.string.fx_acct_delete_reauth_failed
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                deleteStatusRes = R.string.fx_acct_delete_reauth_failed
            } finally {
                deleteBusy = false
            }
        }
    }

    // Google re-auth picker, mirroring LoginScreen's Google
    // flow. deleteBusy is set when the picker launches and
    // cleared on every outcome here (cancel included — a
    // cancelled picker is not a failure and shows no error).
    val deleteGoogleLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode != Activity.RESULT_OK &&
            result.data == null
        ) {
            deleteBusy = false
            return@rememberLauncherForActivityResult
        }
        scope.launch {
            try {
                val account = GoogleSignIn
                    .getSignedInAccountFromIntent(result.data)
                    .getResult(ApiException::class.java)
                val idToken = account?.idToken
                if (idToken.isNullOrBlank()) {
                    deleteStatusRes =
                        R.string.fx_acct_delete_reauth_failed
                    return@launch
                }
                if (AppContainer.authRepository
                        .reauthenticateWithGoogle(idToken)
                ) {
                    runDeleteAttempt()
                } else {
                    deleteStatusRes =
                        R.string.fx_acct_delete_reauth_failed
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: ApiException) {
                deleteStatusRes = if (e.statusCode ==
                    GoogleSignInStatusCodes.SIGN_IN_CANCELLED
                ) {
                    null
                } else {
                    R.string.fx_acct_delete_reauth_failed
                }
            } catch (_: Exception) {
                deleteStatusRes = R.string.fx_acct_delete_reauth_failed
            } finally {
                deleteBusy = false
            }
        }
    }

    fun launchDeleteGoogleReauth() {
        if (deleteBusy) return
        // Same runtime web-client-id lookup as LoginScreen (its
        // helper is file-private): missing id = honest
        // unavailable, never a doomed picker.
        val resId = context.resources.getIdentifier(
            "default_web_client_id", "string", context.packageName
        )
        val webClientId = if (resId == 0) {
            null
        } else {
            try {
                context.getString(resId)
            } catch (_: Exception) {
                null
            }
        }
        if (webClientId.isNullOrBlank()) {
            deleteStatusRes = R.string.fx_acct_delete_reauth_unavailable
            return
        }
        deleteBusy = true
        deleteStatusRes = null
        val options = GoogleSignInOptions
            .Builder(GoogleSignInOptions.DEFAULT_SIGN_IN)
            .requestIdToken(webClientId)
            .requestEmail()
            .build()
        val client = GoogleSignIn.getClient(context, options)
        // Sign the Google client out first so the account picker
        // actually shows (a cached account would silently
        // re-auth as whoever signed in last, possibly not the
        // account being deleted). This does not touch the
        // Firebase session.
        client.signOut().addOnCompleteListener {
            try {
                deleteGoogleLauncher.launch(client.signInIntent)
            } catch (_: Exception) {
                deleteBusy = false
                deleteStatusRes = R.string.fx_acct_delete_reauth_failed
            }
        }
    }

    // Phone re-auth: send an SMS code to the account's number,
    // then confirm it inline. Instant verification (no code to
    // type) re-authenticates and retries directly. Note phone
    // auth needs the Blaze plan — on Spark the send fails and
    // onVerificationFailed reports it honestly.
    fun launchDeletePhoneCode() {
        if (deleteBusy) return
        val phone = deleteReauthPhone
        val activity = context.findActivity()
        if (phone.isNullOrBlank() || activity == null) {
            deleteStatusRes = R.string.fx_acct_delete_reauth_unavailable
            return
        }
        deleteBusy = true
        deleteStatusRes = null
        deleteSmsSent = false
        deleteVerificationId = null
        deletePhoneRound += 1
        val round = deletePhoneRound
        fun roundAlive(): Boolean =
            round == deletePhoneRound && showDeleteAccount
        try {
            AppContainer.authRepository.startPhoneVerification(
                phone,
                activity,
                object :
                    PhoneAuthProvider.OnVerificationStateChangedCallbacks() {
                    override fun onVerificationCompleted(
                        credential: PhoneAuthCredential
                    ) {
                        if (!roundAlive()) return
                        // Auto-retrieval landing while a manual
                        // code confirm already runs must not start
                        // a second re-auth/delete attempt. (Instant
                        // verification before any code was sent has
                        // deleteSmsSent == false and proceeds.)
                        if (deleteSmsSent && deleteBusy) return
                        scope.launch {
                            try {
                                if (AppContainer.authRepository
                                        .reauthenticateWithPhoneCredential(
                                            credential
                                        )
                                ) {
                                    runDeleteAttempt()
                                } else {
                                    deleteStatusRes = R.string
                                        .fx_acct_delete_reauth_failed
                                }
                            } catch (e: CancellationException) {
                                throw e
                            } catch (_: Exception) {
                                deleteStatusRes = R.string
                                    .fx_acct_delete_reauth_failed
                            } finally {
                                deleteBusy = false
                            }
                        }
                    }

                    override fun onVerificationFailed(
                        e: FirebaseException
                    ) {
                        if (!roundAlive()) return
                        deleteBusy = false
                        deleteStatusRes =
                            R.string.fx_acct_delete_reauth_failed
                    }

                    override fun onCodeSent(
                        verificationId: String,
                        token: PhoneAuthProvider.ForceResendingToken
                    ) {
                        if (!roundAlive()) return
                        deleteVerificationId = verificationId
                        deleteSmsSent = true
                        deleteBusy = false
                    }
                }
            )
        } catch (_: Exception) {
            deleteBusy = false
            deleteStatusRes = R.string.fx_acct_delete_reauth_failed
        }
    }
    val contacts by features.contactsFlow().collectAsState(initial = emptyList())
    val walkers by features.walkersFlow().collectAsState(initial = emptyList())

    // ---- lifetime stats (loaded once, reloaded after a walk is deleted, and on date rollover) -------
    var lifetimeKm by remember { mutableStateOf(0.0) }
    var totalWalks by remember { mutableIntStateOf(0) }
    var streakNow by remember { mutableIntStateOf(0) }
    var streakLongest by remember { mutableIntStateOf(0) }
    var statsLoaded by remember { mutableStateOf(false) }
    var statsVersion by remember { mutableIntStateOf(0) }
    // R5: honest load error (with retry) instead of empty stats,
    // and goal days hit this month for the monthly-goal ring.
    var statsError by remember { mutableStateOf(false) }
    var monthlyGoalDone by remember { mutableIntStateOf(0) }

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
            lifetimeKm = repository.lifetimeKm()
            totalWalks = repository.totalWalks()
            val streak = repository.computeStreak(rows)
            streakNow = streak.currentStreak
            streakLongest = streak.longestStreak
            val monthPrefix = Dates.today().substring(0, 7)
            monthlyGoalDone = rows.count {
                it.date.startsWith(monthPrefix) &&
                    it.goal > 0 && it.steps >= it.goal
            }
            statsError = false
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
            statsError = true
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
    // R6.1: preset-avatar feedback on Me, kept apart from the
    // Settings status so a goal/language save never shows as
    // an avatar save under the Me grid.
    var meAvatarStatus by rememberSaveable { mutableStateOf<String?>(null) }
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
    // P3: birth year + sex save status on Me.
    var ageSexStatus by rememberSaveable { mutableStateOf<String?>(null) }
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
        ageSexStatus = null
        // R6.1: the Me preset-grid status too — otherwise a
        // "saved" under the grid outlives every later save.
        meAvatarStatus = null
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
        meAvatarStatus = null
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
                // R6.1: the grid lives on Me now — feedback goes
                // under the grid only, never as a stale Settings
                // "saved" under the photo picker.
                clearSaveStatuses()
                meAvatarStatus = "saved"
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                clearSaveStatuses()
                meAvatarStatus = "error"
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
    // R6 Health Connect screen: sleep switch reflects the real
    // sleep read permission (probed, never invented). Turning it
    // on explains first, then asks Health Connect; returning
    // without granting changes nothing (D11 silent). Turning it
    // off cannot revoke in-app, so it shows where to revoke.
    var hcSleepOn by remember { mutableStateOf(false) }
    var hcSleepRevokeNote by remember { mutableStateOf(false) }
    val hcSleepLauncher = rememberLauncherForActivityResult(
        HealthConnectManager.permissionContract()
    ) { granted ->
        hcSleepOn = HealthConnectManager.hasSleepPermission(granted)
        if (hcSleepOn) hcSleepRevokeNote = false
    }
    LaunchedEffect(detailSection) {
        if (detailSection == Routes.SECTION_HEALTH_CONNECT) {
            hcSleepOn = HealthConnectManager.sleepPermissionProbe(context) ==
                HealthConnectManager.PermissionProbe.Granted
        }
    }
    // Re-probe on resume too: the user may have revoked (or
    // granted) sleep in Health Connect itself while away — the
    // switch must follow the real permission, never a stale one.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        if (detailSection == Routes.SECTION_HEALTH_CONNECT) {
            scope.launch {
                hcSleepOn =
                    HealthConnectManager.sleepPermissionProbe(context) ==
                        HealthConnectManager.PermissionProbe.Granted
                if (!hcSleepOn) hcSleepRevokeNote = false
            }
        }
    }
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
                is SyncResult.Corrected -> "corrected:${result.steps}"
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
                    is SyncResult.Corrected -> "corrected:${result.steps}"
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
                context.startActivityFromUi(launch)
            } else {
                val market = Intent(
                    Intent.ACTION_VIEW,
                    Uri.parse("market://details?id=com.sec.android.app.shealth")
                ).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
                try {
                    context.startActivityFromUi(market)
                } catch (_: Exception) {
                    context.startActivityFromUi(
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
    // SOS channel choice lives with trusted contacts. Unset by
    // default; neither channel needs an SMS permission — SMS opens
    // Messages pre-filled and WhatsApp opens a pre-filled chat, and
    // the user taps Send there themselves either way.
    // R6 permission-in-time explainer: one sheet at a time,
    // shown before the system prompt it explains. Denied mode
    // states the reason and offers Open settings; it never
    // re-launches the prompt in a loop. Health Connect never
    // gets a denied sheet (D11).
    var explainerPermission by remember {
        mutableStateOf<MashyPermission?>(null)
    }
    var explainerDenied by remember { mutableStateOf(false) }
    var explainerAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    fun showExplainer(permission: MashyPermission, action: () -> Unit) {
        explainerDenied = false
        explainerAction = action
        explainerPermission = permission
    }
    fun showDeniedSheet(permission: MashyPermission) {
        explainerDenied = true
        explainerAction = null
        explainerPermission = permission
    }
    fun openAppSettingsR6() {
        try {
            context.startActivityFromUi(
                Intent(
                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.fromParts("package", context.packageName, null)
                )
            )
        } catch (_: Exception) {
        }
    }
    // R6 Permissions section: re-read real grant state on resume
    // (a grant may have happened in system Settings).
    var permissionsTick by remember { mutableIntStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        permissionsTick++
    }
    var sosChannel by remember { mutableStateOf(SosHelper.channel(context)) }
    // Channel may have been changed in the SOS card meanwhile.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        sosChannel = SosHelper.channel(context)
    }
    fun pickSosChannel(channel: SosChannel) {
        SosHelper.setChannel(context, channel)
        sosChannel = channel
    }
    var contactDeleteError by rememberSaveable { mutableStateOf(false) }
    // R6 SOS contacts: drill preview (sends nothing), system
    // contact picker and the add flow. The picker only fills the
    // drafts from the real picked contact — the user still taps
    // Add, and nobody is ever invented.
    var sosDrill by remember { mutableStateOf<SosDrillPreview?>(null) }
    var sosDrillBusy by remember { mutableStateOf(false) }
    var sosDrillError by remember { mutableStateOf(false) }
    var contactPickError by rememberSaveable { mutableStateOf(false) }
    val contactPickerLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val uri = result.data?.data
        if (uri == null) return@rememberLauncherForActivityResult
        try {
            val picked = context.contentResolver.query(
                uri,
                arrayOf(
                    ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                    ContactsContract.CommonDataKinds.Phone.NUMBER
                ),
                null, null, null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    cursor.getString(0) to cursor.getString(1)
                } else {
                    null
                }
            }
            val pickedName = picked?.first?.trim().orEmpty()
            val pickedPhone = picked?.second?.trim().orEmpty()
            if (pickedName.isNotEmpty() && pickedPhone.isNotEmpty()) {
                contactName = pickedName
                contactPhone = pickedPhone
                contactStatus = null
                contactPickError = false
            } else {
                contactPickError = true
            }
        } catch (_: Exception) {
            contactPickError = true
        }
    }
    fun pickContactFromPhone() {
        contactPickError = false
        try {
            contactPickerLauncher.launch(
                Intent(
                    Intent.ACTION_PICK,
                    ContactsContract.CommonDataKinds.Phone.CONTENT_URI
                )
            )
        } catch (_: Exception) {
            contactPickError = true
        }
    }
    fun runSosDrill() {
        if (sosDrillBusy) return
        sosDrillBusy = true
        sosDrillError = false
        scope.launch {
            try {
                // Existing drill: lists who would be alerted, on
                // which channel, with the exact preview. It sends
                // and opens nothing.
                val drill = SosHelper.drill(context)
                sosDrill = sosDrillPreview(
                    names = drill.names,
                    channel = drill.channel,
                    messagePreview = drill.messagePreview
                )
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                sosDrill = null
                sosDrillError = true
            } finally {
                sosDrillBusy = false
            }
        }
    }
    fun addTrustedContact() {
        // Synchronous guard: the enabled flag alone does not stop
        // a second tap landing before recomposition.
        if (contactBusy) return
        contactBusy = true
        scope.launch {
            try {
                val result = features.addContact(contactName, contactPhone)
                if (result.isSuccess) {
                    contactName = ""
                    contactPhone = ""
                    contactStatus = "added"
                    // The previewed drill predates this contact.
                    sosDrill = null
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
    // Permanent (all-day) step-counting opt-in (StepCountingOptIn,
    // default OFF for new installs, preserved ON for existing
    // counting installs). The switch in Settings → Step source is
    // the explicit on/off; turning it on without the activity
    // permission launches that permission request in context.
    var permanentCounting by remember {
        mutableStateOf(StepCountingOptIn.isOptedIn(context))
    }
    var countingPermissionGranted by remember {
        mutableStateOf(
            Build.VERSION.SDK_INT < Build.VERSION_CODES.Q ||
                ContextCompat.checkSelfPermission(
                    context, Manifest.permission.ACTIVITY_RECOGNITION
                ) == PackageManager.PERMISSION_GRANTED
        )
    }
    val countingPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        countingPermissionGranted = granted
        ContextualPromptPrefs.recordActivityResult(context, granted)
        if (granted && permanentCounting) {
            TrackingService.start(context)
        }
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
        // The opt-in may have changed outside this screen (idle
        // notification Turn off, Today card) and the permission in
        // system Settings — re-read both so the switches never lie.
        permanentCounting = StepCountingOptIn.isOptedIn(context)
        showStepNotification =
            Notifications.isStepNotificationShown(context)
        countingPermissionGranted =
            Build.VERSION.SDK_INT < Build.VERSION_CODES.Q ||
                ContextCompat.checkSelfPermission(
                    context, Manifest.permission.ACTIVITY_RECOGNITION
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
    // R6 Backup screen (UI layer only): last successful export
    // date in SharedPreferences, the post-import summary counts
    // read from the parsed backup file, the corrupt-file flag
    // and the typed import confirm word. Backup/import data
    // logic itself is untouched.
    val lastBackupState = remember {
        mutableStateOf(
            try {
                context.getSharedPreferences(
                    "mashy_backup_ui", Context.MODE_PRIVATE
                ).getLong("last_export_ms", 0L)
            } catch (_: Exception) {
                0L
            }
        )
    }
    var lastBackupMs by lastBackupState
    // m6 (Claude ed04673): "Last backup" must only move when
    // the user actually picks a share target. Opening the
    // chooser proved nothing (no apps / backed out), so the
    // timestamp is written from the chooser's chosen-component
    // callback, never at launch.
    DisposableEffect(context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context, intent: Intent) {
                val now = System.currentTimeMillis()
                lastBackupState.value = now
                try {
                    ctx.getSharedPreferences(
                        "mashy_backup_ui", Context.MODE_PRIVATE
                    ).edit().putLong("last_export_ms", now).apply()
                } catch (_: Exception) {
                }
            }
        }
        ContextCompat.registerReceiver(
            context,
            receiver,
            IntentFilter(BACKUP_CHOSEN_ACTION),
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        onDispose {
            try {
                context.unregisterReceiver(receiver)
            } catch (_: Exception) {
            }
        }
    }
    var importSummary by remember {
        mutableStateOf<ImportSummaryCounts?>(null)
    }
    var importCorrupt by rememberSaveable { mutableStateOf(false) }
    var importTyped by rememberSaveable { mutableStateOf("") }

    fun exportBackup() {
        // Disabled while an import, an undo or a walk delete runs
        // too (round 10): import/undo replace the whole database,
        // so an export running concurrently would read torn data;
        // a delete in flight changes the rows being exported.
        // Synchronous guard: the enabled flag alone does not stop
        // a second tap landing before recomposition — two rapid
        // taps used to launch two concurrent exports and two
        // share sheets.
        if (backupBusy || importBusy || undoBusy || deleteWalkBusy) return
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
                val chosenSender = PendingIntent.getBroadcast(
                    context,
                    0,
                    Intent(BACKUP_CHOSEN_ACTION)
                        .setPackage(context.packageName),
                    PendingIntent.FLAG_UPDATE_CURRENT or
                        PendingIntent.FLAG_IMMUTABLE
                )
                context.startActivityFromUi(
                    Intent.createChooser(
                        intent,
                        context.getString(R.string.prof_export_share_title),
                        chosenSender.intentSender
                    )
                )
                backupStatus = "export_ready"
                importCorrupt = false
                // m6: lastBackupMs is stamped by the chooser
                // callback above when a target is chosen.
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                backupStatus = "export_error"
            } finally {
                backupBusy = false
            }
        }
    }

    fun undoImport() {
        // Same four-way guard as Export / Import-confirm, plus
        // undoDone (round 29 LOW-3). Synchronous guard: the
        // enabled flag alone does not stop a second tap landing
        // before recomposition.
        if (undoBusy || importBusy || backupBusy || deleteWalkBusy || undoDone) return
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
                    // Only "no auto-backup exists" gets the "no
                    // backup to undo to" text: a corrupt
                    // auto-backup or a DB error mid-undo is a
                    // failed restore, not an absent backup.
                    result.exceptionOrNull() is NoAutoBackupException -> "undo_error"
                    result.exceptionOrNull() is LiveWalkActiveException -> "restore_live_walk"
                    else -> "undo_failed"
                }
                if (result.isSuccess) {
                    // Round 29 LOW-3: a successful undo consumes
                    // the one undo — disable until the next import.
                    undoDone = true
                    importSummary = null
                    statsVersion += 1
                    loadHistory(reset = true)
                    // Seed from the restored profile directly — do
                    // not wait on the flow emission timing.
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
                    importCorrupt = true
                } else {
                    // R6: read-only pre-parse with the same parser
                    // and profile check the import itself uses, so
                    // a corrupt / not-a-Mashy file gets its reason
                    // at once instead of after the typed confirm.
                    // Nothing is changed by parsing.
                    val parsed = withContext(Dispatchers.IO) {
                        try {
                            Backup.fromJson(text)
                        } catch (_: Exception) {
                            null
                        }
                    }
                    if (parsed == null || parsed.profile == null) {
                        backupStatus = "import_error"
                        importCorrupt = true
                        importSummary = null
                    } else {
                        importCorrupt = false
                        importSummary = null
                        importTyped = ""
                        pendingImport = text
                    }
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
    // badgesFor also returns endless generated tiers whose ids are
    // NOT in the fixed list; ProgressContent counts earned badges
    // against the fixed list only, so the counter never reads
    // "42 of 40".

    // ---- R5 host state: monthly goal, log-weight sheet, states ----
    var monthlyGoalDays by remember {
        mutableIntStateOf(MonthlyGoal.read(context))
    }
    var showMonthlyGoalSheet by remember { mutableStateOf(false) }
    var showLogWeightSheet by remember { mutableStateOf(false) }
    var logWeightSaving by remember { mutableStateOf(false) }
    var logWeightError by remember { mutableStateOf(false) }
    var logWeightStatus by rememberSaveable { mutableStateOf<String?>(null) }
    val hostAuthUser by AppContainer.authRepository.currentUser
        .collectAsState()
    var offline by remember { mutableStateOf(!isOnlineR5(context)) }
    // Re-probe on resume: connectivity may have changed while the
    // app was backgrounded (the banner must not go stale).
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        offline = !isOnlineR5(context)
    }
    val challengesOrNull by features.challengesFlow()
        .collectAsState(initial = null)

    fun retryStats() {
        offline = !isOnlineR5(context)
        statsError = false
        statsLoaded = false
        statsVersion++
    }

    // Height save (same validation as the pre-R5 inline editor):
    // blank = unset, non-blank must parse and be 100..250.
    fun saveHeight(heightText: String) {
        val normalised = normaliseDigits(heightText.trim())
        val height = if (normalised.isBlank()) {
            null
        } else {
            normalised.toIntOrNull()
        }
        if (normalised.isNotBlank() && height == null) {
            heightError = true
            heightStatus = null
        } else if (height == null || height in 100..250) {
            // Clear a previous "saved" first: MeContent closes the
            // editor when the status BECOMES "saved", so a second
            // save with the status already "saved" would leave the
            // editor open with no feedback.
            heightStatus = null
            scope.launch {
                try {
                    repository.updateHeight(height)
                    clearSaveStatuses()
                    heightStatus = "saved"
                    heightError = false
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    clearSaveStatuses()
                    heightStatus = "error"
                }
            }
        } else {
            heightError = true
            heightStatus = null
        }
    }

    // P3: save birth year + sex from Me. Both required; an
    // implausible year or missing sex is an honest error, never
    // a guessed default.
    fun saveAgeSex(birthYearText: String, sex: String?) {
        val year = normaliseDigits(birthYearText.trim()).toIntOrNull()
        if (!com.mashy.walkers.data.Calories.isValidBirthYear(
                year, com.mashy.walkers.data.Dates.todayLocalDate().year
            ) || !com.mashy.walkers.data.Calories.isValidSex(sex)
        ) {
            ageSexStatus = "error"
            return
        }
        // Clear a previous "saved" first so MeContent's
        // close-editor effect fires again on this save.
        ageSexStatus = null
        scope.launch {
            try {
                repository.updateBirthYearSex(year, sex)
                clearSaveStatuses()
                ageSexStatus = "saved"
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                clearSaveStatuses()
                ageSexStatus = "error"
            }
        }
    }

    // Log weight through the R4b sheet (same save as WeightScreen).
    fun saveLogWeight(weightText: String) {
        if (logWeightSaving) return
        val normalised = normaliseDigits(weightText).replace('٫', '.')
        val weight = normalised.toDoubleOrNull()
            ?.let { kotlin.math.round(it * 10) / 10.0 }
        if (weight == null || weight !in 30.0..300.0) {
            logWeightError = true
        } else {
            logWeightError = false
            logWeightStatus = null
            logWeightSaving = true
            scope.launch {
                try {
                    val saved = withTimeoutOrNull(30_000L) {
                        repository.logWeight(weight)
                    }
                    if (saved == null) {
                        logWeightStatus = "error"
                    } else {
                        logWeightStatus = "saved"
                        showLogWeightSheet = false
                        statsVersion++
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    logWeightStatus = "error"
                } finally {
                    logWeightSaving = false
                }
            }
        }
    }

    val signedOut = hostAuthUser == null
    when (destination) {
        ProfileDestination.ME -> MeContent(
            state = MeState(
                arabic = arabic,
                loaded = profile != null,
                statsLoaded = statsLoaded,
                loadError = statsError,
                offline = offline,
                signedOut = signedOut,
                name = profile?.name ?: "",
                city = profile?.city ?: "",
                avatarUri = profile?.avatarUri,
                avatarIndex = profile?.avatarIndex ?: -1,
                xp = xp,
                levelIndex = level.index,
                levelFraction = levelFraction,
                xpToNext = nextLevel.thresholdXp - xp,
                streakNow = streakNow,
                streakLongest = streakLongest,
                lifetimeKm = lifetimeKm,
                totalWalks = totalWalks,
                heightCm = profile?.heightCm,
                weightKg = profile?.weightKg
                    ?.takeIf { it != Constants.DEFAULT_WEIGHT_KG }
                    ?.toDouble(),
                heightStatus = heightStatus,
                heightError = heightError,
                birthYear = profile?.birthYear,
                sex = profile?.sex,
                ageSexStatus = ageSexStatus,
                avatarStatus = meAvatarStatus,
                weightSaveStatus = logWeightStatus
            ),
            callbacks = MeCallbacks(
                onOpenSettings = {
                    navController.navigate(Routes.SETTINGS)
                },
                onOpenProgress = {
                    navController.navigate(Routes.PROGRESS)
                },
                onOpenLevels = { navController.navigate(Routes.LEVELS) },
                onLogWeight = { showLogWeightSheet = true },
                onSaveHeight = { saveHeight(it) },
                onClearHeightFeedback = {
                    heightError = false
                    heightStatus = null
                },
                onSaveAgeSex = { yearText, sex ->
                    saveAgeSex(yearText, sex)
                },
                onClearAgeSexFeedback = { ageSexStatus = null },
                onOpenWeight = { navController.navigate(Routes.WEIGHT) },
                onRetry = { retryStats() },
                onSignIn = {
                    navController.navigate(
                        Routes.login(Routes.LOGIN_MODE_SIGNIN)
                    )
                },
                onPickIllustratedAvatar = { pickIllustratedAvatar(it) }
            )
        )
        ProfileDestination.PROGRESS -> ProgressContent(
            state = ProgressState(
                arabic = arabic,
                loaded = statsLoaded,
                loadError = statsError,
                offline = offline,
                signedOut = signedOut,
                xp = xp,
                levelIndex = level.index,
                levelFraction = levelFraction,
                xpToNext = nextLevel.thresholdXp - xp,
                streakNow = streakNow,
                streakLongest = streakLongest,
                challenges = challengesOrNull?.filter { it.joined },
                earnedBadgeIds = earnedIds,
                monthlyGoalDays = monthlyGoalDays,
                monthlyGoalDone = monthlyGoalDone
            ),
            callbacks = ProgressCallbacks(
                onBack = { navController.popBackStack() },
                onOpenLevels = { navController.navigate(Routes.LEVELS) },
                onOpenBadges = { navController.navigate(Routes.BADGES) },
                onOpenChallenges = {
                    navController.navigate(Routes.CHALLENGES)
                },
                onOpenHistory = {
                    navController.navigate(Routes.HISTORY)
                },
                onOpenReports = {
                    navController.navigate(Routes.report("week"))
                },
                onEditMonthlyGoal = { showMonthlyGoalSheet = true },
                onRetry = { retryStats() },
                onSignIn = {
                    navController.navigate(
                        Routes.login(Routes.LOGIN_MODE_SIGNIN)
                    )
                },
            ),
            historyContent = {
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
        )
        ProfileDestination.BADGES -> BadgesContent(
            state = BadgesState(
                arabic = arabic,
                loaded = statsLoaded,
                loadError = statsError,
                earnedBadgeIds = earnedIds
            ),
            callbacks = BadgesCallbacks(
                onBack = { navController.popBackStack() },
                onRetry = { retryStats() }
            )
        )
        ProfileDestination.SETTINGS -> SettingsContent(
            state = SettingsState(
                arabic = arabic,
                loaded = profile != null,
                // Settings sections do not read lifetime stats, so a
                // stats load failure must not block them (pre-R5
                // behaviour).
                loadError = false,
                offline = offline,
                signedOut = signedOut,
                healthConnected = profile?.healthConnected == true,
                monthlyGoalDays = monthlyGoalDays,
                dailyGoalSteps = profile?.goal?.coerceIn(3000, 20000) ?: 0,
                contactsCount = contacts.size,
                language = language ?: "en",
                autoRouteEnabled = autoRouteEnabled,
                themeMode = com.mashy.walkers.data.AppPrefs
                    .themeModeState.value.name,
                bedtimeReminderEnabled = bedtimeReminder,
                waterReminderEnabled = waterReminder
            ),
            callbacks = SettingsCallbacks(
                onBack = { navController.popBackStack() },
                onOpenSection = { section ->
                    navController.navigate(Routes.settingsDetail(section))
                },
                onEditMonthlyGoal = { showMonthlyGoalSheet = true },
                onRetry = { retryStats() },
                onSignIn = {
                    navController.navigate(
                        Routes.login(Routes.LOGIN_MODE_SIGNIN)
                    )
                },
                onAutoRouteChange = { enabled ->
                    autoRouteEnabled = enabled
                    com.mashy.walkers.data.AutoRoutePolicy
                        .setEnabled(context, enabled)
                },
                onThemeModeChange = { mode ->
                    com.mashy.walkers.data.AppPrefs.setThemeMode(
                        context,
                        runCatching {
                            com.mashy.walkers.data.AppPrefs
                                .ThemeMode.valueOf(mode)
                        }.getOrDefault(
                            com.mashy.walkers.data.AppPrefs
                                .ThemeMode.SYSTEM
                        )
                    )
                },
                onBedtimeReminderChange = { enabled ->
                    bedtimeReminder = enabled
                    com.mashy.walkers.data.AppPrefs
                        .setBedtimeReminderEnabled(context, enabled)
                    com.mashy.walkers.service
                        .HealthReminderScheduler.sync(context)
                },
                onWaterReminderChange = { enabled ->
                    waterReminder = enabled
                    com.mashy.walkers.data.AppPrefs
                        .setWaterReminderEnabled(context, enabled)
                    com.mashy.walkers.service
                        .HealthReminderScheduler.sync(context)
                },
                onOpenPrivacy = { showPrivacy = true },
                onDeleteAccount = { showDeleteAccount = true }
            )
        )
        ProfileDestination.DETAIL -> {
            val section = detailSection ?: Routes.SECTION_ABOUT
            LazyColumn(
                modifier = Modifier.fillMaxSize().imePadding(),
                contentPadding = PaddingValues(
                    horizontal = MashyScreenSidePadding,
                    vertical = 16.dp
                )
            ) {
                item(key = "detail_header") {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        IconButton(
                            onClick = { navController.popBackStack() }
                        ) {
                            Icon(
                                Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = stringResource(
                                    R.string.back
                                )
                            )
                        }
                        FitText(
                            text = stringResource(
                                when (section) {
                                    Routes.SECTION_HEALTH_CONNECT ->
                                        R.string.prof_health_app
                                    Routes.SECTION_STEP_SOURCE ->
                                        R.string.prof_step_source
                                    Routes.SECTION_GOALS ->
                                        R.string.prof_goal_title
                                    Routes.SECTION_ACCOUNT ->
                                        R.string.login_account_title
                                    Routes.SECTION_CONTACTS ->
                                        R.string.prof_contacts
                                    Routes.SECTION_NOTIFICATIONS ->
                                        R.string.prof_notifications
                                    Routes.SECTION_PRIVACY_BLOCKED ->
                                        R.string.r5_privacy_blocked
                                    Routes.SECTION_PERMISSIONS ->
                                        R.string.r6_permissions_title
                                    Routes.SECTION_BACKUP ->
                                        R.string.prof_backup
                                    Routes.SECTION_LANGUAGE_THEME ->
                                        R.string.r5_language_theme
                                    else -> R.string.r5_about
                                }
                            ),
                            style = MaterialTheme.typography.headlineMedium
                                .copy(fontWeight = FontWeight.Bold)
                        )
                    }
                    if (offline) {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = stringResource(
                                R.string.r5_offline_title
                            ) + " — " + stringResource(
                                R.string.r5_offline_body
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme
                                .onSurfaceVariant
                        )
                    }
                }
                // Honest loading: section bodies read the profile
                // (name/city drafts, HC link, mute switch), so they
                // must not render default values before it arrives.
                if (profile == null) {
                    item(key = "detail_loading") {
                        Row(
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(stringResource(R.string.common_loading))
                        }
                    }
                } else when (section) {
                    Routes.SECTION_HEALTH_CONNECT -> {
                item(key = "hc_status") {
                    // R6 status card: connected / not connected /
                    // needs update / not on this phone, last sync,
                    // the larger-of-the-two line and the sleep
                    // switch. D11: no denied state, ever.
                    val hcProvider = remember(permissionsTick) {
                        HealthConnectManager.providerState(context)
                    }
                    HcStatusContent(
                        state = HcStatusState(
                            status = hcLinkStatus(
                                hcProvider,
                                profile?.healthConnected == true
                            ),
                            lastSyncText =
                                if (profile?.healthConnected == true &&
                                    (profile?.healthLastSync ?: 0L) > 0L
                                ) {
                                    formatDateTimeLocal(
                                        profile?.healthLastSync ?: 0L,
                                        arabic
                                    )
                                } else {
                                    null
                                },
                            sleepOn = hcSleepOn,
                            sleepRevokeNoteVisible = hcSleepRevokeNote
                        ),
                        onSleepToggle = { want ->
                            if (want) {
                                // No provider to ask: report the
                                // reason (with its Install/Update
                                // action below) instead of an
                                // explainer leading to a dead launch.
                                when (
                                    HealthConnectManager
                                        .providerState(context)
                                ) {
                                    HealthConnectManager.ProviderState
                                        .AVAILABLE -> showExplainer(
                                        MashyPermission.HEALTH_CONNECT
                                    ) {
                                        try {
                                            hcSleepLauncher.launch(
                                                HealthConnectManager
                                                    .sleepPermissions()
                                            )
                                        } catch (_: Exception) {
                                            syncStatus = "failed"
                                        }
                                    }
                                    HealthConnectManager.ProviderState
                                        .UPDATE_REQUIRED -> {
                                        lastAttemptKey = HEALTH_APP_KEY
                                        syncStatus = "hc_update_required"
                                    }
                                    HealthConnectManager.ProviderState
                                        .NOT_INSTALLED -> {
                                        lastAttemptKey = HEALTH_APP_KEY
                                        syncStatus = "hc_not_installed"
                                    }
                                    HealthConnectManager.ProviderState
                                        .UNSUPPORTED -> {
                                        lastAttemptKey = HEALTH_APP_KEY
                                        syncStatus = "hc_unsupported"
                                    }
                                }
                            } else {
                                // Revoking lives in Health Connect;
                                // say so instead of faking an off
                                // state the permission does not have.
                                hcSleepRevokeNote = true
                            }
                        }
                    )
                    Spacer(Modifier.height(12.dp))
                }
                item(key = "health_connect") {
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
                            // P3.1: Connect stays hidden until
                            // Health Connect is actually available;
                            // needs-update / not-installed offer
                            // Update / Install instead.
                            val hcProviderNow = remember(permissionsTick) {
                                HealthConnectManager.providerState(context)
                            }
                            if (hcProviderNow ==
                                HealthConnectManager.ProviderState.AVAILABLE
                            ) {
                                Button(
                                    modifier = Modifier.height(56.dp),
                                    enabled = !syncBusy,
                                    onClick = {
                                        // R6: one-line explainer before
                                        // the Health Connect prompt, from
                                        // its own screen only.
                                        showExplainer(
                                            MashyPermission.HEALTH_CONNECT
                                        ) { connectApp() }
                                    }) {
                                    Text(
                                        stringResource(R.string.prof_connect_short),
                                        maxLines = 1,
                                        softWrap = false,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            } else if (hcProviderNow ==
                                HealthConnectManager.ProviderState.UPDATE_REQUIRED ||
                                hcProviderNow ==
                                HealthConnectManager.ProviderState.NOT_INSTALLED
                            ) {
                                Button(
                                    modifier = Modifier.height(56.dp),
                                    onClick = {
                                        leftForExternalApp =
                                            HealthConnectManager
                                                .openHealthConnectInPlayStore(context)
                                    }) {
                                    Text(
                                        stringResource(
                                            if (hcProviderNow ==
                                                HealthConnectManager.ProviderState
                                                    .UPDATE_REQUIRED
                                            ) R.string.prof_hc_update
                                            else R.string.prof_hc_install
                                        ),
                                        maxLines = 1,
                                        softWrap = false,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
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
                // the syncText when below); the Connect button above
                // is the only affordance on that path (D11).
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
                        status.startsWith("corrected:") -> {
                            val correctedSteps =
                                status.removePrefix("corrected:")
                                    .toLongOrNull() ?: 0L
                            pluralStringResource(
                                R.plurals.prof_sync_corrected_fmt,
                                correctedSteps.toInt(),
                                formatNum(correctedSteps, arabic)
                            )
                        }
                        status == "none" -> stringResource(R.string.prof_sync_no_new)
                        status == "failed" -> stringResource(R.string.prof_sync_failed)
                        // D11 silent fix: "denied" has no branch here —
                        // it falls through to else -> null, so no status
                        // text (and no Spacer / Text) is emitted at all,
                        // and no Retry button either (D11 silent).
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
                            // R6: explainer before any prompt
                            // the retry may launch.
                            onClick = {
                                showExplainer(
                                    MashyPermission.HEALTH_CONNECT
                                ) { connectApp() }
                            }
                        ) {
                            Text(
                                stringResource(R.string.common_retry),
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                } else if (status == "failed" || status == "hc_unreachable") {
                    // D11 silent: "denied" gets NO Retry button either —
                    // returning without granting shows no denied state
                    // at all, only the Connect button above remains.
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(
                        // D-L7 (round 4): 56dp high like the other primary
                        // actions — this Retry is the SOLE action of its
                        // failed/unreachable state, not a side-by-side
                        // pair member like the Install/Retry one above.
                        modifier = Modifier.height(56.dp),
                        enabled = lastAttemptKey != null && !syncBusy,
                        onClick = {
                            showExplainer(
                                MashyPermission.HEALTH_CONNECT
                            ) { connectApp() }
                        }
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
                    }
                    Routes.SECTION_STEP_SOURCE -> {
                item(key = "step_source") {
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
            // D17 (revised for the Play FGS declaration): Built-in
            // is the foundation source, but PERMANENT all-day
            // counting is an explicit opt-in with a real off-switch
            // — never always-on. Health Connect and Manual add
            // steps on top; a live walk the user starts counts
            // while it runs either way.
            // D12: labels share their row with the Switch — one
            // line, no wrap, Ellipsis.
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
            }
            Text(
                stringResource(R.string.prof_source_builtin_note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    stringResource(R.string.prof_permanent_counting),
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
                Switch(
                    checked = permanentCounting,
                    onCheckedChange = { checked ->
                        permanentCounting = checked
                        if (checked) {
                            StepCountingOptIn.setOptedIn(context, true)
                            if (countingPermissionGranted) {
                                TrackingService.start(context)
                            } else {
                                // Ask in context; the result starts
                                // counting on grant. A denial keeps
                                // the opt-in on with the honest
                                // permission note below.
                                try {
                                    countingPermissionLauncher.launch(
                                        Manifest.permission
                                            .ACTIVITY_RECOGNITION
                                    )
                                } catch (_: Exception) {
                                }
                            }
                        } else {
                            // Records the explicit opt-out and stops
                            // the service unless a live walk runs.
                            TrackingService
                                .stopBackgroundCounting(context)
                        }
                    }
                )
            }
            Text(
                stringResource(R.string.prof_permanent_counting_note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (permanentCounting && !countingPermissionGranted) {
                Spacer(Modifier.height(8.dp))
                Text(
                    stringResource(
                        R.string.prof_permanent_counting_permission_note
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
            }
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
                    }
                    Routes.SECTION_GOALS -> {
                item(key = "goals") {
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
            // weekly is that goal x 7; monthly goal days is the R5
            // editable setting (10..31, default 20, preferences —
            // monthlyGoalDays host state, edited by the button
            // below). Each goal row carries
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
            // Monthly goal days (R5: editable 10..31, default 20,
            // stored in preferences — monthlyGoalDays host state)
            // + its walks badge.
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

            Spacer(Modifier.height(8.dp))
            OutlinedButton(
                onClick = { showMonthlyGoalSheet = true },
                modifier = Modifier.fillMaxWidth().height(56.dp)
            ) {
                Text(
                    stringResource(R.string.r5_monthly_goal_edit),
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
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
                    }
                    Routes.SECTION_ACCOUNT -> {
                item(key = "account") {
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
                }
            )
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
                    }
                    Routes.SECTION_CONTACTS -> {
                item(key = "contacts") {
                    // R6 SOS contacts: channel, real list, system
                    // picker / manual add, drill preview. Neither
                    // channel asks for an SMS permission.
                    SosContactsContent(
                        state = SosContactsState(
                            arabic = arabic,
                            contacts = contacts.map {
                                SosContactRow(it.name, it.phone)
                            },
                            channel = sosChannel,
                            draftName = contactName,
                            draftPhone = contactPhone,
                            addBusy = contactBusy,
                            addError = contactStatus == "error",
                            added = contactStatus == "added",
                            pickError = contactPickError,
                            deleteError = contactDeleteError,
                            drill = sosDrill,
                            drillBusy = sosDrillBusy,
                            drillError = sosDrillError
                        ),
                        callbacks = SosContactsCallbacks(
                            onPickChannel = {
                                // A drill preview names the old
                                // channel: clear it, never show stale.
                                sosDrill = null
                                pickSosChannel(it)
                            },
                            onPickFromPhone = { pickContactFromPhone() },
                            onDraftNameChange = {
                                contactName = it; contactStatus = null
                            },
                            onDraftPhoneChange = {
                                contactPhone = it; contactStatus = null
                            },
                            onAdd = { addTrustedContact() },
                            onDelete = { row ->
                                deleteContact = contacts.firstOrNull {
                                    it.name == row.name &&
                                        it.phone == row.phone
                                }
                            },
                            onDrill = { runSosDrill() }
                        )
                    )
                }
                    }
                    Routes.SECTION_NOTIFICATIONS -> {
                item(key = "notifications") {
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
                // Polarity matches every other notification
                // switch: ON = notifications enabled.
                Switch(
                    checked = profile?.muteRequestNotifications != true,
                    onCheckedChange = { checked ->
                        scope.launch {
                            try {
                                repository.updateProfileAtomically { it.copy(muteRequestNotifications = !checked) }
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
            // Important-notification categories (default on).
            for ((category, labelRes) in listOf(
                NotificationPrefs.Category.CHAT to R.string.prof_notif_chat,
                NotificationPrefs.Category.FRIENDS to R.string.prof_notif_friends,
                NotificationPrefs.Category.ACHIEVEMENTS to R.string.prof_notif_achievements,
                NotificationPrefs.Category.WALKS to R.string.prof_notif_walks
            )) {
                var enabled by remember(category) { mutableStateOf(NotificationPrefs.isEnabled(context, category)) }
                Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                    Text(stringResource(labelRes), Modifier.weight(1f), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                    Switch(checked = enabled, onCheckedChange = {
                        enabled = it
                        NotificationPrefs.setEnabled(context, category, it)
                        // Sync to the private token doc so the push
                        // Worker honours the mute server-side (a
                        // system-displayed payload bypasses the local
                        // check when the app is killed).
                        val uid = profile?.firebaseUid.orEmpty()
                        if (uid.isNotBlank()) {
                            scope.launch {
                                AppContainer.firestoreRepository
                                    .syncNotificationPrefs(uid)
                            }
                        }
                    })
                }
            }
            // Step-counting notification toggle (default shown):
            // hides JUST the idle all-day counting notification,
            // never the alerts channel and never counting itself; a
            // live walk's notification is always visible. The flip
            // is synchronous — setStepNotificationShown writes the
            // preference, then refreshNotification re-posts at once
            // (and never starts the service when counting is off).
            // The notification stays ongoing/not swipe-dismissible;
            // permanent counting itself is turned off in Settings
            // → Step source or from the notification's Turn off.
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
                        // R6: one-line explainer before the
                        // notifications system prompt.
                        showExplainer(MashyPermission.NOTIFICATIONS) {
                            notificationsPermissionBusy = true
                            try {
                                notificationsPermissionLauncher.launch(
                                    Manifest.permission.POST_NOTIFICATIONS
                                )
                            } catch (_: Exception) {
                                notificationsPermissionBusy = false
                            }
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
                            context.startActivityFromUi(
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
                    }
                    Routes.SECTION_PRIVACY_BLOCKED -> {
                item(key = "privacy_blocked") {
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
                    }
                    Routes.SECTION_PERMISSIONS -> {
                item(key = "permissions") {
                    // R6 Settings → Permissions: real status of
                    // each permission + Open settings. A
                    // not-allowed row opens the denied sheet
                    // (reason + settings, never a re-prompt loop);
                    // Health Connect reports connected / not
                    // connected and opens its own screen (D11).
                    // Keyed on permissionsTick so a resume
                    // re-check recomposes the rows with fresh
                    // grant state.
                    val grantStates = remember(permissionsTick) {
                        fun grantedNow(permission: String): Boolean =
                            ContextCompat.checkSelfPermission(
                                context, permission
                            ) == PackageManager.PERMISSION_GRANTED
                        listOf(
                            Build.VERSION.SDK_INT <
                                Build.VERSION_CODES.Q ||
                                grantedNow(
                                    Manifest.permission
                                        .ACTIVITY_RECOGNITION
                                ),
                            grantedNow(
                                Manifest.permission.ACCESS_FINE_LOCATION
                            ) || grantedNow(
                                Manifest.permission
                                    .ACCESS_COARSE_LOCATION
                            ),
                            Build.VERSION.SDK_INT <
                                Build.VERSION_CODES.TIRAMISU ||
                                grantedNow(
                                    Manifest.permission
                                        .POST_NOTIFICATIONS
                                )
                        )
                    }
                    val activityGrantedNow = grantStates[0]
                    val locationGrantedNow = grantStates[1]
                    val notificationsGrantedNow = grantStates[2]
                    PermissionsContent(
                        state = PermissionsState(
                            activityGranted = activityGrantedNow,
                            locationGranted = locationGrantedNow,
                            notificationsGranted = notificationsGrantedNow,
                            healthConnected =
                                profile?.healthConnected == true
                        ),
                        callbacks = PermissionsCallbacks(
                            onRowTap = { permission ->
                                when (permission) {
                                    MashyPermission.HEALTH_CONNECT ->
                                        navController.navigate(
                                            Routes.settingsDetail(
                                                Routes
                                                    .SECTION_HEALTH_CONNECT
                                            )
                                        )
                                    MashyPermission.ACTIVITY ->
                                        if (!activityGrantedNow) {
                                            showDeniedSheet(permission)
                                        }
                                    MashyPermission.LOCATION ->
                                        if (!locationGrantedNow) {
                                            showDeniedSheet(permission)
                                        }
                                    MashyPermission.NOTIFICATIONS ->
                                        if (!notificationsGrantedNow) {
                                            showDeniedSheet(permission)
                                        }
                                }
                            },
                            onOpenSettings = { openAppSettingsR6() }
                        )
                    )
                }
                    }
                    Routes.SECTION_BACKUP -> {
                item(key = "backup") {
                    // R6 Backup: last backup date or none yet,
                    // Export / Import, corrupt reason, post-import
                    // summary counts and Undo. Import is gated by
                    // the typed-word confirm sheet below.
                    val backupText = when (backupStatus) {
                        "import_error" ->
                            stringResource(R.string.prof_import_error)
                        "import_failed" ->
                            stringResource(R.string.prof_restore_failed)
                        "import_done" ->
                            stringResource(R.string.prof_import_done)
                        "undo_done" ->
                            stringResource(R.string.prof_undo_done)
                        "undo_error" ->
                            stringResource(R.string.prof_undo_error)
                        "undo_failed" ->
                            stringResource(R.string.prof_restore_failed)
                        "restore_live_walk" ->
                            stringResource(R.string.prof_restore_live_walk)
                        "export_error" ->
                            stringResource(R.string.dt2_prof_export_error)
                        "export_ready" ->
                            stringResource(R.string.prof_export_ready)
                        else -> null
                    }
                    BackupContent(
                        state = BackupState(
                            arabic = arabic,
                            lastBackupText = if (lastBackupMs > 0L) {
                                formatDateTimeLocal(lastBackupMs, arabic)
                            } else {
                                null
                            },
                            exportBusy = backupBusy,
                            importBusy = importBusy || importReading,
                            undoBusy = undoBusy,
                            undoDone = undoDone,
                            undoAvailable =
                                com.mashy.walkers.data.Backup
                                    .autoBackupFile(context).exists(),
                            statusText = backupText,
                            statusIsError = backupStatus in setOf(
                                "import_error", "import_failed",
                                "undo_error", "undo_failed",
                                "restore_live_walk", "export_error"
                            ),
                            summary = importSummary,
                            corrupt = importCorrupt
                        ),
                        callbacks = BackupCallbacks(
                            onExport = { exportBackup() },
                            onImport = {
                                if (!importBusy && !undoBusy &&
                                    !importReading && !backupBusy &&
                                    !deleteWalkBusy
                                ) {
                                    importLauncher.launch(
                                        "application/json"
                                    )
                                }
                            },
                            onUndo = { undoImport() }
                        )
                    )
                }
                    }
                    Routes.SECTION_LANGUAGE_THEME -> {
                item(key = "language_theme") {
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

            Spacer(Modifier.height(16.dp))
            // Appearance lives here, matching the
            // "Language & appearance" label.
            Text(
                stringResource(R.string.fx_theme_title),
                style = MaterialTheme.typography.labelLarge,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val themeMode = com.mashy.walkers.data.AppPrefs
                    .themeModeState.value
                listOf(
                    com.mashy.walkers.data.AppPrefs.ThemeMode.SYSTEM to
                        R.string.fx_theme_system,
                    com.mashy.walkers.data.AppPrefs.ThemeMode.LIGHT to
                        R.string.fx_theme_light,
                    com.mashy.walkers.data.AppPrefs.ThemeMode.DARK to
                        R.string.fx_theme_dark
                ).forEach { (mode, labelRes) ->
                    FilterChip(
                        selected = themeMode == mode,
                        onClick = {
                            com.mashy.walkers.data.AppPrefs
                                .setThemeMode(context, mode)
                        },
                        label = {
                            Text(stringResource(labelRes))
                        }
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            Text(
                stringResource(R.string.r5_theme_system_note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
                }
                    }
                    Routes.SECTION_ABOUT -> {
                item(key = "about") {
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
                    }
                    else -> {
                item(key = "about_fallback") {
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
                    }
                }
            }
        }
    }

    if (showMonthlyGoalSheet) {
        MonthlyGoalSheet(
            arabic = arabic,
            currentDays = monthlyGoalDays,
            onDismiss = { showMonthlyGoalSheet = false },
            onSave = { days ->
                monthlyGoalDays = MonthlyGoal.write(context, days)
                showMonthlyGoalSheet = false
            }
        )
    }
    if (showLogWeightSheet) {
        LogWeightSheet(
            state = WeightState(
                arabic = arabic,
                loaded = true,
                saving = logWeightSaving,
                weightError = logWeightError,
                saveStatus = logWeightStatus
            ),
            onDismiss = { showLogWeightSheet = false },
            onSave = { saveLogWeight(it) }
        )
    }

    if (showPrivacy) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { showPrivacy = false },
            title = {
                Text(stringResource(R.string.fx_acct_privacy_title))
            },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(
                        rememberScrollState()
                    )
                ) {
                    Text(stringResource(R.string.fx_acct_privacy_body))
                }
            },
            confirmButton = {
                TextButton(onClick = { showPrivacy = false }) {
                    Text(stringResource(R.string.common_done))
                }
            },
            // Play requires a working in-app link to the hosted
            // policy (same URL as the Play listing). Deploy-ready:
            // public/privacy in the repo -> mashy1.firebaseapp.com.
            dismissButton = {
                TextButton(
                    onClick = {
                        openExternalUrl(context, PRIVACY_POLICY_URL)
                    }
                ) {
                    Text(stringResource(R.string.fx_privacy_web_title))
                }
            }
        )
    }
    if (showDeleteAccount) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = {
                // Busy: deletion/reauth is running, do not dismiss
                // under it. Success: the account is gone, so
                // dismissing continues to onboarding like Done —
                // never back into the deleted profile.
                if (!deleteBusy) {
                    if (deleteSuccess) {
                        finishDeleteSuccess()
                    } else {
                        showDeleteAccount = false
                        resetDeleteDialog()
                    }
                }
            },
            title = {
                Text(stringResource(R.string.fx_acct_delete_title))
            },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(
                        rememberScrollState()
                    )
                ) {
                    if (deleteSuccess) {
                        // FIX-M51 1: success is shown in the dialog
                        // before onboarding navigation.
                        Text(
                            stringResource(
                                R.string.fx_acct_delete_success
                            )
                        )
                    } else {
                        Text(
                            stringResource(R.string.fx_acct_delete_body)
                        )
                        Spacer(Modifier.height(12.dp))
                        OutlinedTextField(
                            value = deleteTyped,
                            onValueChange = { deleteTyped = it },
                            label = {
                                Text(
                                    stringResource(
                                        R.string.fx_acct_delete_type_prompt
                                    )
                                )
                            },
                            singleLine = true,
                            enabled = !deleteBusy,
                            modifier = Modifier.fillMaxWidth()
                        )
                        if (deleteReauthMethods.isNotEmpty()) {
                            // FIX-M51 1: inline re-auth. Only the
                            // methods this account actually has;
                            // success retries deletion automatically
                            // with the typed confirmation above.
                            Spacer(Modifier.height(16.dp))
                            Text(
                                stringResource(
                                    R.string.fx_acct_delete_reauth_title
                                ),
                                fontWeight = FontWeight.Bold
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(
                                stringResource(
                                    R.string.fx_acct_delete_reauth_body
                                )
                            )
                            if (AccountDeletionPolicy.ReauthMethod
                                    .EMAIL_PASSWORD in deleteReauthMethods
                            ) {
                                Spacer(Modifier.height(12.dp))
                                OutlinedTextField(
                                    value = deletePassword,
                                    onValueChange = {
                                        deletePassword = it
                                    },
                                    label = {
                                        Text(
                                            stringResource(
                                                R.string
                                                    .fx_acct_delete_password_hint
                                            )
                                        )
                                    },
                                    singleLine = true,
                                    enabled = !deleteBusy,
                                    visualTransformation =
                                        PasswordVisualTransformation(),
                                    keyboardOptions = KeyboardOptions(
                                        keyboardType =
                                            KeyboardType.Password
                                    ),
                                    modifier = Modifier.fillMaxWidth()
                                )
                                TextButton(
                                    enabled = !deleteBusy &&
                                        deletePassword.isNotEmpty(),
                                    onClick = {
                                        val password = deletePassword
                                        deletePassword = ""
                                        launchReauth {
                                            AppContainer.authRepository
                                                .reauthenticateWithEmail(
                                                    password
                                                )
                                        }
                                    }
                                ) {
                                    Text(
                                        stringResource(
                                            R.string
                                                .fx_acct_delete_reauth_password_button
                                        )
                                    )
                                }
                            }
                            if (AccountDeletionPolicy.ReauthMethod
                                    .GOOGLE in deleteReauthMethods
                            ) {
                                Spacer(Modifier.height(8.dp))
                                OutlinedButton(
                                    enabled = !deleteBusy,
                                    onClick = {
                                        launchDeleteGoogleReauth()
                                    },
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(
                                        stringResource(
                                            R.string
                                                .fx_acct_delete_reauth_google_button
                                        )
                                    )
                                }
                            }
                            if (AccountDeletionPolicy.ReauthMethod
                                    .PHONE_SMS in deleteReauthMethods
                            ) {
                                Spacer(Modifier.height(8.dp))
                                deleteReauthPhone?.let { phone ->
                                    Text(
                                        stringResource(
                                            R.string
                                                .fx_acct_delete_reauth_phone_body,
                                            phone
                                        )
                                    )
                                    Spacer(Modifier.height(4.dp))
                                }
                                OutlinedButton(
                                    enabled = !deleteBusy,
                                    onClick = { launchDeletePhoneCode() },
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(
                                        stringResource(
                                            R.string
                                                .fx_acct_delete_reauth_phone_button
                                        )
                                    )
                                }
                                if (deleteSmsSent) {
                                    Spacer(Modifier.height(8.dp))
                                    Text(
                                        stringResource(
                                            R.string
                                                .fx_acct_delete_sms_sent
                                        )
                                    )
                                    Spacer(Modifier.height(8.dp))
                                    OutlinedTextField(
                                        value = deleteSmsCode,
                                        onValueChange = {
                                            deleteSmsCode = it
                                        },
                                        label = {
                                            Text(
                                                stringResource(
                                                    R.string
                                                        .fx_acct_delete_sms_code_hint
                                                )
                                            )
                                        },
                                        singleLine = true,
                                        enabled = !deleteBusy,
                                        keyboardOptions = KeyboardOptions(
                                            keyboardType =
                                                KeyboardType.NumberPassword
                                        ),
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                    TextButton(
                                        enabled = !deleteBusy &&
                                            deleteVerificationId != null &&
                                            deleteSmsCode.isNotBlank(),
                                        onClick = {
                                            val verificationId =
                                                deleteVerificationId
                                            val code = deleteSmsCode
                                            deleteSmsCode = ""
                                            if (verificationId != null) {
                                                launchReauth {
                                                    AppContainer
                                                        .authRepository
                                                        .reauthenticateWithPhoneCode(
                                                            verificationId,
                                                            code
                                                        )
                                                }
                                            }
                                        }
                                    ) {
                                        Text(
                                            stringResource(
                                                R.string
                                                    .fx_acct_delete_reauth_code_button
                                            )
                                        )
                                    }
                                }
                            }
                        }
                    }
                    if (deleteBusy) {
                        Spacer(Modifier.height(12.dp))
                        CircularProgressIndicator(
                            modifier = Modifier.size(24.dp)
                        )
                    }
                    deleteStatusRes?.let {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            stringResource(it),
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }
            },
            confirmButton = {
                if (deleteSuccess) {
                    TextButton(onClick = { finishDeleteSuccess() }) {
                        Text(stringResource(R.string.common_done))
                    }
                } else {
                    TextButton(
                        // While re-auth is pending the inline
                        // actions drive the flow (success retries
                        // automatically); tapping Delete again
                        // would only loop back to REAUTH_REQUIRED.
                        enabled = !deleteBusy &&
                            deleteReauthMethods.isEmpty() &&
                            AccountDeletionPolicy
                                .isConfirmed(deleteTyped),
                        onClick = { launchDelete() }
                    ) {
                        Text(
                            stringResource(
                                R.string.fx_acct_delete_confirm
                            ),
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }
            },
            dismissButton = {
                if (!deleteSuccess) {
                    TextButton(
                        enabled = !deleteBusy,
                        onClick = {
                            showDeleteAccount = false
                            resetDeleteDialog()
                        }
                    ) {
                        Text(
                            stringResource(R.string.fx_acct_delete_cancel)
                        )
                    }
                }
            }
        )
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
                        // The previewed drill named this contact.
                        sosDrill = null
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
        // R6: import replaces everything, so the confirm asks
        // for the typed word (استبدال / REPLACE) before the
        // existing import path runs. Dismissing imports nothing.
        AppBottomSheet(onDismiss = { pendingImport = null }) {
            ImportConfirmContent(
                arabic = arabic,
                typed = importTyped,
                onTypedChange = { importTyped = it },
                onDismiss = { pendingImport = null },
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
                    return@ImportConfirmContent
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
                        importCorrupt =
                            result.exceptionOrNull() is
                                InvalidBackupException
                        backupStatus = when {
                            result.isSuccess -> "import_done"
                            // Only a parse/validation failure gets the
                            // "not a valid backup" text: a DB/IO failure
                            // mid-import is a failed restore instead.
                            result.exceptionOrNull() is InvalidBackupException -> "import_error"
                            result.exceptionOrNull() is LiveWalkActiveException -> "restore_live_walk"
                            else -> "import_failed"
                        }
                        if (result.isSuccess) {
                            // R6 summary: real counts read from the
                            // parsed backup file that was restored.
                            importSummary = try {
                                val parsed = Backup.fromJson(raw)
                                ImportSummaryCounts(
                                    walks = parsed.walks.size,
                                    stepDays = parsed.dailySteps.size,
                                    weights = parsed.weightEntries.size,
                                    contacts = parsed.trustedContacts.size
                                )
                            } catch (_: Exception) {
                                null
                            }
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
                }
            )
        }
    }
    // R6 permission explainer / denied sheet (one at a time).
    explainerPermission?.let { permission ->
        PermissionExplainerSheet(
            permission = permission,
            denied = explainerDenied,
            onAllow = {
                val action = explainerAction
                explainerPermission = null
                explainerAction = null
                action?.invoke()
            },
            onLater = {
                explainerPermission = null
                explainerAction = null
            },
            onOpenSettings = {
                explainerPermission = null
                explainerAction = null
                openAppSettingsR6()
            }
        )
    }
    // The import result is reported through backupStatus above.
}

@Composable
private fun HistoryRow(walk: WalkEntity, arabic: Boolean, weightKg: Int, deleteEnabled: Boolean, onDelete: () -> Unit) {
    val dateText = remember(walk.startedAt, arabic) {
        formatDateTimeLocal(walk.startedAt, arabic)
    }
    val km = Constants.effectiveWalkKm(walk.steps, walk.gpsKm)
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
                    Constants.kcalForWalk(walk.steps, walk.gpsKm, weightKg).roundToInt(),
                    formatKcal(Constants.kcalForWalk(walk.steps, walk.gpsKm, weightKg), arabic)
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

/**
 * Photo upload in Settings (H7). R6.1: the preset illustrated
 * grid moved to the Me screen; Settings keeps upload/remove.
 * Saving is the caller's job.
 */
@Composable
private fun AvatarPicker(
    avatarUri: String?,
    avatarIndex: Int,
    name: String,
    onPickPhoto: () -> Unit,
    onRemovePhoto: () -> Unit
) {
    Column {
        FitText(
            text = stringResource(R.string.prof_avatar_title),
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
                    FitText(
                        text = stringResource(R.string.prof_avatar_upload),
                        style = MaterialTheme.typography.labelLarge
                    )
                }
                if (!avatarUri.isNullOrBlank()) {
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(onClick = onRemovePhoto) {
                        FitText(
                            text = stringResource(
                                R.string.prof_avatar_remove_photo
                            ),
                            style = MaterialTheme.typography.labelLarge
                        )
                    }
                }
            }
        }
    }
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

/** R5 connectivity for the offline banner (no VALIDATED claim). */
private fun isOnlineR5(context: Context): Boolean = try {
    val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE)
        as? ConnectivityManager
    val caps = cm?.getNetworkCapabilities(cm.activeNetwork)
    caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
} catch (_: Exception) {
    true
}
