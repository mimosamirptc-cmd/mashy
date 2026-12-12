package com.mashy.walkers

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.TextButton
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.navigation.NavController
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.mashy.walkers.service.ContextualPromptPrefs
import com.mashy.walkers.service.ForegroundServicePolicy
import com.mashy.walkers.service.HealthSyncWorker
import com.mashy.walkers.service.Notifications
import com.mashy.walkers.service.ReminderScheduler
import com.mashy.walkers.service.TrackingService
import com.mashy.walkers.ui.navigation.MashyNavHost
import com.mashy.walkers.ui.navigation.Routes
import com.mashy.walkers.ui.navigation.navigateToChat
import com.mashy.walkers.ui.navigation.navigateToTab
import com.mashy.walkers.ui.theme.MashyTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.util.Locale

class MainActivity : ComponentActivity() {

    companion object {
        /** SharedPreferences holding the cached profile language (for
         * attachBaseContext, which runs before any suspend Room read is
         * possible) and the B0 contextual-permission prompt flags. */
        private const val PREFS_NAME = "mashy_prefs"
        private const val KEY_PROFILE_LANGUAGE = "profile_language"

        /** B0 (QA #13): a contextual permission explanation is
         * resolved once the user taps Allow (whatever the system
         * dialog then decides) or Later. Resolved prompts are never
         * shown again on cold start, rotation or language change;
         * the honest "off" state lives in the Home banner / Profile
         * instead of repeated dialogs. The resolved/denied flags
         * themselves live in [ContextualPromptPrefs], shared with
         * the LiveWalk/Profile launchers (M2). */
        private const val KEY_CONTEXTUAL_RESOLVED_THIS_SESSION =
            "b0_contextual_resolved_this_session"
        /** L3: which permission the in-flight system dialog is for,
         * saved across recreation/process death so its result is
         * still recorded against the right prompt. */
        private const val KEY_PENDING_CONTEXTUAL_PERMISSION =
            "b0_pending_contextual_permission"
        /** L2: Later on the activity card suppresses the Home
         * banner for the rest of this session. */
        private const val KEY_ACTIVITY_BANNER_SUPPRESSED_THIS_SESSION =
            "b0_activity_banner_suppressed_this_session"
        /** M3: B0 card/banner deferred this session because the
         * one-time Health Connect offer owns first Home. */
        private const val KEY_B0_DEFERRED_FOR_HC_THIS_SESSION =
            "b0_deferred_for_hc_this_session"
        private const val KEY_PENDING_DESTINATIONS = "pending_destinations"
    }

    /** B0: one permission at a time, only from its explanation card
     * (see ForegroundServicePolicy.nextContextualPermission). The
     * old RequestMultiplePermissions barrage — activity, location,
     * SMS and notifications on first open, repeated on every cold
     * start — is gone: location is asked at the first live walk /
     * Walk Now, SMS at the SOS action, each by the screen that owns
     * the feature. */
    private var pendingContextualPermission: String? = null
    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted -> onContextualPermissionResult(granted) }

    /** Contextual-prompt state, persisted in [PREFS_NAME] and mirrored
     * here as observable state so the card/banner recompose when it
     * changes. Loaded in onCreate. */
    private var activityPromptResolved by mutableStateOf(false)
    private var activityDenied by mutableStateOf(false)
    private var notificationsPromptResolved by mutableStateOf(false)

    /** True once a contextual prompt was resolved in this app
     * session: at most one explanation per session, so activity and
     * notifications never stack. Saved across recreation (rotation,
     * language change, process death) so a recreate cannot re-ask;
     * a genuine cold start starts a new session. */
    private var contextualResolvedThisSession by mutableStateOf(false)

    /** L2: true after Later on the activity explanation card —
     * the Home "step counting is off" banner stays hidden for the
     * rest of this session instead of replacing the card the user
     * just dismissed. It returns next session; a denial is not
     * suppressed (its Settings recovery shows at once). Saved
     * across recreation like [contextualResolvedThisSession]. */
    private var activityBannerSuppressedThisSession by mutableStateOf(false)

    /** M3: null until first evaluated with onboarding done, then
     * latched for the session: true when the one-time Health
     * Connect offer is still pending (not shown yet, not already
     * connected), so the B0 card/banner must not stack with it on
     * first Home. The B0 prompt is NOT resolved by deferring — it
     * appears next session, and counting is never claimed while
     * the permission is missing. Saved across recreation. */
    private var b0DeferredForHcThisSession by mutableStateOf<Boolean?>(null)

    /** Bumped on every onResume so permission checks in composition
     * re-run after a grant made in system Settings. */
    private var permissionTick by mutableStateOf(0)

    /** Last known ACTIVITY_RECOGNITION grant, to start counting when
     * a Settings grant is first seen on resume. */
    private var lastKnownActivityGranted = false

    /**
     * Apply the profile locale BEFORE the first composition: the profile
     * language lives in Room (suspend-only), so it cannot be read here —
     * instead the last-known language is cached in SharedPreferences
     * (written from the LaunchedEffect below whenever the profile loads
     * or changes; default "en" is also the profile default, so a fresh
     * install is correct by construction). Without this, the first
     * composition resolves every stringResource in the device locale and
     * the LaunchedEffect's later applyLocale (recreateIfChanged = false)
     * triggers no recomposition, so Home can stay in the wrong language
     * until the user navigates or a tick fires. Later switches still go
     * through the LaunchedEffect/recreate() path.
     */
    override fun attachBaseContext(newBase: Context) {
        val language = try {
            newBase.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getString(KEY_PROFILE_LANGUAGE, "en") ?: "en"
        } catch (_: Exception) {
            "en"
        }
        val config = Configuration(newBase.resources.configuration)
        config.setLocale(Locale(language))
        super.attachBaseContext(newBase.createConfigurationContext(config))
    }

    /** Current locale language applied to this activity, to detect changes. */
    private var appliedLanguage: String? = null

    /** Notification-tap destinations ("buddy", "livewalk", or
     * "chat/<id>/<isGroup>/<title>") from launch / tap intents, consumed
     * in order once the NavHost is ready. A FIFO queue, not a single
     * slot: a second tap arriving before the first is consumed must not
     * overwrite and lose the first destination. Observable so a tap
     * arriving while the app is already running (onNewIntent) navigates
     * too. */
    private var pendingDestinations by mutableStateOf<List<String>>(emptyList())

    /** Append a destination to the queue; a null extra adds nothing. */
    private fun enqueueDestination(destination: String?) {
        if (destination != null) pendingDestinations = pendingDestinations + destination
    }

    /** True once seeding has failed (A4-24): while profile == null the UI
     * is otherwise only a spinner, so a seed failure used to look like an
     * infinite load with no error and no retry. Set false again on retry,
     * so the retry shows the spinner while it runs. */
    private var seedFailed by mutableStateOf(false)

    /** True while a seed run is in flight (LM-3): runSeed() is only ever
     * called from onCreate and from button onClicks, i.e. on the main
     * thread, so this plain flag's check-and-set is atomic — a second
     * call while a run is in flight returns immediately instead of
     * launching a second ensureSeeded(). Without it, two rapid Retry
     * taps could both see an empty posts table and insert the seed
     * posts twice (the post step is check-then-insert with a plain
     * @Insert). Reset in runSeed()'s finally, so a finished run —
     * success or failure — always allows the next retry. */
    private var seedRunning = false

    /** True once the user dismissed the partial-seed banner (L-11): the
     * banner collapses to a small warning chip, but the failure stays
     * visible until a retry succeeds. Dismiss never clears [seedFailed]
     * — it only collapses — and runSeed() resets this, so a fresh
     * failure after a retry shows the full banner again. */
    private var seedBannerDismissed by mutableStateOf(false)

    /** Seed the database, reporting failure instead of swallowing it. */
    private fun runSeed() {
        // LM-3: guard against a concurrent run (see [seedRunning]).
        if (seedRunning) return
        seedRunning = true
        seedFailed = false
        seedBannerDismissed = false
        lifecycleScope.launch {
            try {
                AppContainer.repository.ensureSeeded()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Seeding failure must not block the UI, but it must be
                // VISIBLE: with no profile the screens below are never
                // reached, so nothing else can show this error.
                seedFailed = true
            } finally {
                seedRunning = false
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Notification-tap destination carried by the launch intent.
        // On a config change the Activity is recreated with the same
        // intent: restore the queue from saved state instead of
        // re-enqueueing only the launch intent's single destination,
        // which used to drop any additional queued tap destinations.
        contextualResolvedThisSession =
            savedInstanceState?.getBoolean(KEY_CONTEXTUAL_RESOLVED_THIS_SESSION) == true
        activityBannerSuppressedThisSession =
            savedInstanceState?.getBoolean(
                KEY_ACTIVITY_BANNER_SUPPRESSED_THIS_SESSION
            ) == true
        // L3: restore which permission an in-flight dialog is for,
        // so a recreation/process death during the dialog still
        // records its result against the right prompt.
        pendingContextualPermission =
            savedInstanceState?.getString(KEY_PENDING_CONTEXTUAL_PERMISSION)
        b0DeferredForHcThisSession =
            if (savedInstanceState?.containsKey(
                    KEY_B0_DEFERRED_FOR_HC_THIS_SESSION
                ) == true
            ) {
                savedInstanceState?.getBoolean(
                    KEY_B0_DEFERRED_FOR_HC_THIS_SESSION
                ) ?: false
            } else {
                null
            }
        val promptState = ContextualPromptPrefs.read(this)
        activityPromptResolved = promptState.activityPromptResolved
        activityDenied = promptState.activityDenied
        notificationsPromptResolved = promptState.notificationsPromptResolved
        lastKnownActivityGranted = isActivityGranted()
        val restoredDestinations = savedInstanceState?.getStringArrayList(KEY_PENDING_DESTINATIONS)
        if (restoredDestinations != null) {
            pendingDestinations = restoredDestinations
        } else {
            enqueueDestination(intent?.getStringExtra(Notifications.EXTRA_DESTINATION))
        }

        // Safety net: complete any accepted Buddy request whose walk
        // already finished, even if the finish screen never called
        // completeBuddyRequest (the Buddy tab runs the same check on
        // every refresh; this covers walks finished outside the tab).
        lifecycleScope.launch {
            try {
                AppContainer.features.completeFinishedBuddyRequests(this@MainActivity)
            } catch (e: CancellationException) {
                // Never swallow cancellation: rethrow so the scope's
                // cancellation propagates instead of being treated as a
                // plain sweep failure.
                throw e
            } catch (e: Exception) {
                // Not silent: Buddy's refresh() surfaces a sweep failure
                // as loadError, but this launch-time run has no UI yet —
                // log it instead of swallowing it in an empty catch.
                Log.w("MainActivity", "Launch-time buddy sweep failed", e)
            }
        }

        // Seed the database (first launch creates profile, walkers, groups…).
        // A failure surfaces as an error + retry below (A4-24) instead of
        // being swallowed into an endless spinner.
        runSeed()

        // L-28: sweep orphan avatar files (a photo replaced or removed
        // while the app died mid-save leaves a file no profile points
        // at). Best-effort, never blocks launch.
        // Gated on onboardingDone (M2): the Onboarding photo lives only
        // in rememberSaveable state until Finish writes it to the
        // profile, so the sweep — which treats only the profile's
        // avatarUri as referenced — would see a pre-Finish photo as an
        // orphan and delete it, while the restored saved state still
        // points at the deleted file. Skipping the sweep until
        // onboarding completes cannot lose a real orphan: before Finish
        // there is no adopted profile avatar to orphan against, and
        // once Finish runs the next launch sweeps normally. A profile
        // read failure also skips the sweep (fail closed, like the
        // sweep itself does when the profile cannot be read).
        lifecycleScope.launch {
            try {
                if (!AppContainer.repository.getProfile().onboardingDone) return@launch
                AppContainer.repository.sweepOrphanAvatars(this@MainActivity)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("MainActivity", "Orphan avatar sweep failed", e)
            }
        }

        // B0 (QA #13): NO permission request at launch. Permissions
        // are explained and asked one at a time in context: activity
        // recognition (then, in a later session, notifications) from
        // the card below once onboarding is done, location at the
        // first live walk / Walk Now, SMS at the SOS action.
        //
        // Start the tracking service (step sensor / GPS owner) at
        // app start — no manual walk start required. The start is
        // guarded inside TrackingService (B0/QA #2): with no
        // claimable foreground-service type (fresh install, nothing
        // granted yet) it does not start at all instead of crashing
        // on Android 14+, and counting begins when the activity
        // permission is granted from the explanation card.
        TrackingService.start(this)

        // Arm the background work: daily end-of-day reminder and periodic
        // Health Connect sync. Both are idempotent (unique work), so calling
        // them on every launch is safe.
        try {
            ReminderScheduler.schedule(this)
        } catch (_: Exception) {
        }
        try {
            HealthSyncWorker.enqueuePeriodic(this)
        } catch (_: Exception) {
        }

        setContent {
            MashyTheme {
                val profile by AppContainer.repository.profileFlow()
                    .collectAsState(initial = null)

                // Apply the profile language (en/ar) to the activity locale,
                // recreating only when it actually changes. This runs as a
                // side-effect, never during composition: recreate() inside
                // composition restarts the activity mid-compose.
                val language = profile?.language
                LaunchedEffect(language) {
                    if (language == null) return@LaunchedEffect
                    // C-2: normalise before caching — only "en"/"ar" may
                    // ever reach the profile_language preference, so a
                    // stale invalid value (e.g. "xx" from a pre-round-24
                    // hand-edited backup) is not re-applied by
                    // attachBaseContext on the next launch. Mirrors the
                    // Onboarding/Profile save clamp exactly.
                    val safeLanguage = if (language == "en" || language == "ar") language else "en"
                    // Cache for attachBaseContext on the next launch /
                    // recreation (see above).
                    try {
                        this@MainActivity.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                            .edit().putString(KEY_PROFILE_LANGUAGE, safeLanguage).apply()
                    } catch (_: Exception) {
                    }
                    if (appliedLanguage == null) {
                        appliedLanguage = language
                        applyLocale(language, recreateIfChanged = false)
                    } else if (appliedLanguage != language) {
                        appliedLanguage = language
                        applyLocale(language, recreateIfChanged = true)
                    }
                }

                if (profile == null) {
                    if (seedFailed) {
                        Column(
                            modifier = Modifier.fillMaxSize().padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center
                        ) {
                            Text(
                                stringResource(R.string.main_seed_error),
                                color = MaterialTheme.colorScheme.error
                            )
                            Spacer(Modifier.height(16.dp))
                            Button(onClick = { runSeed() }) {
                                Text(
                                    stringResource(R.string.common_retry),
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    } else {
                        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator()
                        }
                    }
                } else {
                    val navController = rememberNavController()
                    // P-2: a partial seed (profile created, a later seed
                    // step threw) used to proceed silently — seedFailed
                    // was only shown in the profile == null branch, and
                    // Retry was unreachable there. Surface it as a
                    // non-blocking banner over the NavHost even when a
                    // profile exists: the app stays usable, and Retry
                    // re-runs runSeed() (ensureSeeded is idempotent —
                    // each step is guarded on empty — so re-running only
                    // fills what is missing; concurrent runs are
                    // guarded in runSeed() itself, LM-3). runSeed()
                    // clears the flag up front and sets it again only
                    // if the retry fails, so a successful retry
                    // dismisses the banner. L-11: the banner has an X
                    // that collapses it to a small warning chip — the
                    // failure stays visible, the top strip is freed.
                    Box(modifier = Modifier.fillMaxSize()) {
                        MashyNavHost(
                            navController = navController,
                            // First-run order (Mahmoud 2026-12-03): the
                            // sign-in / sign-up choice comes FIRST, before
                            // the name/weight onboarding. A fresh install
                            // (profile never completed) starts on the
                            // login screen — sign-up leads, sign-in sits
                            // below it. There is no way past the login
                            // screen without an account. A completed
                            // profile goes straight to Home either way
                            // (signed in or signed out); sign-in stays
                            // available in Profile → Account.
                            startDestination = if (profile?.onboardingDone == true) Routes.HOME else Routes.login(Routes.LOGIN_MODE_SIGNUP)
                        )
                        if (seedFailed) {
                            if (seedBannerDismissed) {
                                // L-11: collapsed indicator — the failure
                                // stays visible, but the banner no longer
                                // covers the top strip of Home/Onboarding.
                                // Tapping re-expands the full banner (with
                                // Retry); dismiss never clears seedFailed,
                                // so this chip survives until a retry
                                // succeeds, and a failed retry re-expands
                                // the banner (runSeed resets the flag).
                                Surface(
                                    modifier = Modifier.align(Alignment.TopEnd)
                                        .padding(12.dp)
                                        .clickable { seedBannerDismissed = false },
                                    color = MaterialTheme.colorScheme.errorContainer,
                                    tonalElevation = 4.dp,
                                    shape = CircleShape
                                ) {
                                    // A1-5: short TalkBack label — the full
                                    // partial-error sentence stays as the
                                    // visible Text in the expanded banner
                                    // below, not as this icon's description.
                                    Icon(
                                        Icons.Filled.Warning,
                                        contentDescription = stringResource(R.string.main_seed_warning_chip),
                                        tint = MaterialTheme.colorScheme.onErrorContainer,
                                        modifier = Modifier.padding(10.dp)
                                    )
                                }
                            } else {
                                Surface(
                                    modifier = Modifier.align(Alignment.TopCenter)
                                        .fillMaxWidth().padding(12.dp),
                                    color = MaterialTheme.colorScheme.errorContainer,
                                    tonalElevation = 4.dp
                                ) {
                                    Row(
                                        modifier = Modifier.padding(12.dp),
                                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            stringResource(R.string.main_seed_partial_error),
                                            color = MaterialTheme.colorScheme.onErrorContainer,
                                            modifier = Modifier.weight(1f)
                                        )
                                        Button(onClick = { runSeed() }) {
                                            Text(
                                                stringResource(R.string.common_retry),
                                                maxLines = 1,
                                                softWrap = false,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                        // L-11: dismiss collapses the
                                        // banner to the warning chip above
                                        // — it does not clear the failure.
                                        IconButton(onClick = { seedBannerDismissed = true }) {
                                            Icon(
                                                Icons.Filled.Close,
                                                contentDescription = stringResource(R.string.close),
                                                tint = MaterialTheme.colorScheme.onErrorContainer
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        // B0 (QA #13): contextual permission
                        // explanation — at most one, only after
                        // onboarding, never a first-open barrage and
                        // never repeated on cold start / rotation /
                        // language change (resolved flags persist;
                        // one-per-session survives recreation via
                        // saved state). Location and SMS are NOT
                        // asked here: LiveWalk/Buddy own location,
                        // the SOS card owns SMS.
                        val onboardingDone = profile?.onboardingDone == true
                        // L1: below API 29 activity recognition counts
                        // as granted (shared policy helper) — no card,
                        // no banner, counting runs.
                        val activityGranted = remember(
                            permissionTick, activityPromptResolved, activityDenied
                        ) { isActivityGranted() }
                        // M3: sequence with the one-time Health
                        // Connect offer, which also owns first Home.
                        // While that offer is still pending (never
                        // shown, not already connected) the B0 card
                        // and banner are deferred for this whole
                        // session — computed synchronously here so
                        // they never stack with the offer even on
                        // the first frame, then latched by the effect
                        // below so dismissing the offer does not pop
                        // the B0 card up in the same session. Nothing
                        // is marked resolved: the activity prompt
                        // appears next session, and until it is
                        // granted counting simply stays off (no
                        // surface claims otherwise).
                        val hcOfferPending = onboardingDone &&
                            profile?.healthConnected != true &&
                            !hcOfferAlreadyShown()
                        val b0DeferredForHc =
                            b0DeferredForHcThisSession ?: hcOfferPending
                        LaunchedEffect(onboardingDone, hcOfferPending) {
                            if (onboardingDone &&
                                b0DeferredForHcThisSession == null
                            ) {
                                b0DeferredForHcThisSession = hcOfferPending
                            }
                        }
                        val notificationsGranted = remember(
                            permissionTick, notificationsPromptResolved
                        ) {
                            Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                                isGranted(Manifest.permission.POST_NOTIFICATIONS)
                        }
                        val nextPermission =
                            ForegroundServicePolicy.nextContextualPermission(
                                sdkInt = Build.VERSION.SDK_INT,
                                onboardingDone = onboardingDone,
                                activityRecognitionGranted = activityGranted,
                                activityPromptResolved = activityPromptResolved,
                                postNotificationsGranted = notificationsGranted,
                                notificationsPromptResolved = notificationsPromptResolved,
                                resolvedPromptThisSession = contextualResolvedThisSession
                            )
                        // Home only: onboarding/sign-in land there,
                        // and the card must never overlay LiveWalk
                        // controls or a chat.
                        val navBackStackEntry by
                            navController.currentBackStackEntryAsState()
                        val onHome =
                            navBackStackEntry?.destination?.route == Routes.HOME
                        // M2: a denial/grant recorded by the
                        // LiveWalk/Profile launchers while this
                        // activity stayed alive must be honoured
                        // when Home becomes current again — re-read
                        // the shared record instead of re-asking
                        // from the stale onCreate flags.
                        LaunchedEffect(onHome) {
                            if (onHome) reloadPromptFlags()
                        }
                        if (onHome && !b0DeferredForHc && nextPermission !=
                            ForegroundServicePolicy.ContextualPermission.NONE
                        ) {
                            val isActivity = nextPermission ==
                                ForegroundServicePolicy.ContextualPermission
                                    .ACTIVITY_RECOGNITION
                            Surface(
                                modifier = Modifier.align(Alignment.BottomCenter)
                                    .fillMaxWidth()
                                    .padding(start = 12.dp, end = 12.dp, bottom = 92.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant,
                                tonalElevation = 4.dp
                            ) {
                                Column(modifier = Modifier.padding(16.dp)) {
                                    Text(
                                        stringResource(
                                            if (isActivity) {
                                                R.string.perm_activity_explain_title
                                            } else {
                                                R.string.perm_notifications_explain_title
                                            }
                                        ),
                                        style = MaterialTheme.typography.titleMedium,
                                        maxLines = 1,
                                        softWrap = false,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Spacer(Modifier.height(8.dp))
                                    // Explanation body may wrap: it is
                                    // the reason for the request, not a
                                    // label (D12 covers labels).
                                    Text(
                                        stringResource(
                                            if (isActivity) {
                                                R.string.perm_activity_explain_body
                                            } else {
                                                R.string.perm_notifications_explain_body
                                            }
                                        ),
                                        style = MaterialTheme.typography.bodyMedium
                                    )
                                    Spacer(Modifier.height(12.dp))
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.End,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        TextButton(onClick = {
                                            resolveContextualPrompt(
                                                if (isActivity) {
                                                    Manifest.permission.ACTIVITY_RECOGNITION
                                                } else {
                                                    Manifest.permission.POST_NOTIFICATIONS
                                                }
                                            )
                                        }) {
                                            Text(
                                                stringResource(R.string.later),
                                                maxLines = 1,
                                                softWrap = false,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                        Spacer(Modifier.width(8.dp))
                                        Button(onClick = {
                                            launchContextualPermission(
                                                if (isActivity) {
                                                    Manifest.permission.ACTIVITY_RECOGNITION
                                                } else {
                                                    Manifest.permission.POST_NOTIFICATIONS
                                                }
                                            )
                                        }) {
                                            Text(
                                                stringResource(
                                                    if (isActivity) {
                                                        R.string.live_allow_steps
                                                    } else {
                                                        R.string.perm_allow_notifications
                                                    }
                                                ),
                                                maxLines = 1,
                                                softWrap = false,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                }
                            }
                        } else if (onboardingDone && !activityGranted &&
                            !b0DeferredForHc &&
                            !activityBannerSuppressedThisSession
                        ) {
                            // Honest visible state after a denial
                            // (and, from the next session, after
                            // Later — L2 suppresses it for the rest
                            // of the session Later was tapped in):
                            // step counting is OFF, said on
                            // Home (where the step total is), with
                            // the recovery action. No dialog is
                            // re-fired; Allow only launches on this
                            // explicit tap, and after a system denial
                            // the action is app Settings, where the
                            // permission can actually be changed.
                            if (onHome) {
                                Surface(
                                    modifier = Modifier.align(Alignment.BottomCenter)
                                        .fillMaxWidth()
                                        .padding(start = 12.dp, end = 12.dp, bottom = 92.dp),
                                    color = MaterialTheme.colorScheme.errorContainer,
                                    tonalElevation = 4.dp
                                ) {
                                    Row(
                                        modifier = Modifier.padding(12.dp),
                                        horizontalArrangement =
                                            Arrangement.spacedBy(12.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            stringResource(R.string.perm_activity_title),
                                            color = MaterialTheme.colorScheme
                                                .onErrorContainer,
                                            modifier = Modifier.weight(1f),
                                            maxLines = 1,
                                            softWrap = false,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        if (activityDenied) {
                                            OutlinedButton(onClick = {
                                                openAppSettings()
                                            }) {
                                                Text(
                                                    stringResource(
                                                        R.string.live_open_settings
                                                    ),
                                                    maxLines = 1,
                                                    softWrap = false,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                        } else {
                                            Button(onClick = {
                                                launchContextualPermission(
                                                    Manifest.permission
                                                        .ACTIVITY_RECOGNITION
                                                )
                                            }) {
                                                Text(
                                                    stringResource(
                                                        R.string.live_allow_steps
                                                    ),
                                                    maxLines = 1,
                                                    softWrap = false,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                    // Notification-tap destinations: navigate in queue
                    // order once the profile (and onboarding state) is
                    // known. Dropped when onboarding is not done, so a
                    // tap can never skip onboarding — the queue is kept
                    // in that case, not cleared; unknown destinations
                    // stay on Home. The queue is keyed on, and drained
                    // inside, this effect: the list used to be snapshotted
                    // at composition time and then unconditionally
                    // cleared, so a tap enqueued between the snapshot and
                    // the effect was dropped. Reading + clearing here, in
                    // one main-thread step with no suspension between
                    // them, is atomic — a tap arriving during navigation
                    // re-triggers the effect with the new queue.
                    LaunchedEffect(pendingDestinations, profile?.onboardingDone) {
                        val done = profile?.onboardingDone ?: return@LaunchedEffect
                        if (!done) return@LaunchedEffect
                        val toNavigate = pendingDestinations
                        if (toNavigate.isEmpty()) return@LaunchedEffect
                        pendingDestinations = emptyList()
                        toNavigate.forEach { navigateToDestination(navController, it) }
                    }
                }
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putStringArrayList(KEY_PENDING_DESTINATIONS, ArrayList(pendingDestinations))
        // B0: one contextual explanation per session must survive
        // rotation / language-change recreation and process death,
        // or a recreate would re-ask in the same session.
        outState.putBoolean(
            KEY_CONTEXTUAL_RESOLVED_THIS_SESSION, contextualResolvedThisSession
        )
        // L3: an in-flight permission dialog's target permission
        // survives recreation/process death with it.
        outState.putString(
            KEY_PENDING_CONTEXTUAL_PERMISSION, pendingContextualPermission
        )
        outState.putBoolean(
            KEY_ACTIVITY_BANNER_SUPPRESSED_THIS_SESSION,
            activityBannerSuppressedThisSession
        )
        b0DeferredForHcThisSession?.let {
            outState.putBoolean(KEY_B0_DEFERRED_FOR_HC_THIS_SESSION, it)
        }
    }

    /**
     * B0: a grant made in system Settings bypasses the permission
     * launcher, so grants are re-checked here: the card/banner
     * recompose (permissionTick), a newly granted activity
     * permission starts counting at once, and a revoked one is
     * reflected honestly instead of the app claiming to count.
     * Nothing is requested here — resume never fires a dialog.
     */
    override fun onResume() {
        super.onResume()
        permissionTick++
        // M2: pick up a result the LiveWalk/Profile launchers
        // recorded while this activity was alive, before deciding
        // anything from the in-memory flags.
        reloadPromptFlags()
        val activityGranted = isActivityGranted()
        if (activityGranted && !lastKnownActivityGranted) {
            activityPromptResolved = true
            activityDenied = false
            ContextualPromptPrefs.recordActivityResult(this, granted = true)
            TrackingService.start(this)
        }
        lastKnownActivityGranted = activityGranted
    }

    private fun isGranted(permission: String): Boolean =
        ContextCompat.checkSelfPermission(this, permission) ==
            PackageManager.PERMISSION_GRANTED

    /** L1: the one activity-permission check for this activity —
     * below API 29 it counts as granted (shared policy helper). */
    private fun isActivityGranted(): Boolean =
        ForegroundServicePolicy.isActivityRecognitionGranted(
            Build.VERSION.SDK_INT,
            isGranted(Manifest.permission.ACTIVITY_RECOGNITION)
        )

    /** M3: Home's one-time Health Connect offer flag ("mashy_home"
     * prefs, written by HomeScreen when the offer is dismissed). */
    private fun hcOfferAlreadyShown(): Boolean = try {
        getSharedPreferences("mashy_home", MODE_PRIVATE)
            .getBoolean("hc_offer_shown", false)
    } catch (_: Exception) {
        false
    }

    /**
     * M2: re-read the shared prompt record ([ContextualPromptPrefs])
     * into the observable flags. Called on resume and when the
     * Home route becomes current, so a denial/grant in the
     * LiveWalk or Profile launcher is honoured in the same
     * session: no re-ask on Home, and the banner offers Settings
     * after a denial instead of Allow. A prompt that transitions
     * to resolved during this session also counts as this
     * session's one explanation, so the other permission's card
     * does not stack straight after it.
     */
    private fun reloadPromptFlags() {
        val state = ContextualPromptPrefs.read(this)
        if ((!activityPromptResolved && state.activityPromptResolved) ||
            (!notificationsPromptResolved && state.notificationsPromptResolved)
        ) {
            contextualResolvedThisSession = true
        }
        activityPromptResolved = state.activityPromptResolved
        // A live grant wins over a stale denied flag.
        activityDenied = state.activityDenied && !isActivityGranted()
        notificationsPromptResolved = state.notificationsPromptResolved
    }

    /** Later on an explanation card: resolved, never re-shown; the
     * Home banner / Profile row carries the honest off state from
     * the next session (L2: Later suppresses the activity banner
     * for the rest of this session instead of swapping the card
     * for the banner in the same spot). */
    private fun resolveContextualPrompt(permission: String) {
        contextualResolvedThisSession = true
        when (permission) {
            Manifest.permission.ACTIVITY_RECOGNITION -> {
                activityPromptResolved = true
                activityBannerSuppressedThisSession = true
                ContextualPromptPrefs.recordActivityLater(this)
            }
            Manifest.permission.POST_NOTIFICATIONS -> {
                notificationsPromptResolved = true
                ContextualPromptPrefs.recordNotificationsLater(this)
            }
        }
    }

    /** Allow on an explanation card (or the Home banner): the one
     * system dialog for that one permission, in context. */
    private fun launchContextualPermission(permission: String) {
        pendingContextualPermission = permission
        try {
            permissionLauncher.launch(permission)
        } catch (e: Exception) {
            // A failed launch resolves nothing: the card/banner
            // stays, so the state is visible and retryable.
            pendingContextualPermission = null
            Log.w("MainActivity", "Permission request failed to launch", e)
        }
    }

    private fun onContextualPermissionResult(granted: Boolean) {
        val permission = pendingContextualPermission
        pendingContextualPermission = null
        contextualResolvedThisSession = true
        when (permission) {
            Manifest.permission.ACTIVITY_RECOGNITION -> {
                activityPromptResolved = true
                activityDenied = !granted
                // A denial's banner (Settings recovery) shows at
                // once — L2 suppression is for Later only.
                if (!granted) activityBannerSuppressedThisSession = false
                ContextualPromptPrefs.recordActivityResult(this, granted)
                lastKnownActivityGranted = granted
                if (granted) {
                    // Counting starts now that it lawfully can.
                    TrackingService.start(this)
                }
                // Denied: no toast/notification spam — the Home
                // banner states step counting is off, with the
                // Settings recovery action.
            }
            Manifest.permission.POST_NOTIFICATIONS -> {
                notificationsPromptResolved = true
                ContextualPromptPrefs.recordNotificationsResult(this, granted)
                // Denied: the Profile notifications section states
                // notifications are off, with its own recovery
                // action. Nothing else changes.
            }
        }
        permissionTick++
    }

    private fun openAppSettings() {
        try {
            startActivity(
                Intent(
                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.fromParts("package", packageName, null)
                )
            )
        } catch (e: Exception) {
            Log.w("MainActivity", "Could not open app settings", e)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        // A notification tap while the app is already running: the
        // SINGLE_TOP tap intent arrives here, and the pending queue
        // below navigates on top of the existing stack instead of
        // restarting the app.
        enqueueDestination(intent.getStringExtra(Notifications.EXTRA_DESTINATION))
    }

    /**
     * Navigate to a notification-tap destination: "buddy" → Buddy tab,
     * "livewalk" → Live Walk, "chat/<id>/<isGroup>/<title>" → that chat.
     * A malformed or unknown destination is ignored (Home stays) — a bad
     * extra must never crash the launch.
     */
    private fun navigateToDestination(navController: NavController, destination: String) {
        try {
            when {
                destination == Notifications.DEST_BUDDY -> {
                    // B-L4 (round 2): the notification path goes through
                    // navigateToTab — the same tab navigation as the
                    // bottom bar — instead of duplicating its NavOptions
                    // inline. The old inline copy bypassed the helper
                    // and could restore a stale Buddy stack from a
                    // notification tap; the shared helper is the one
                    // place the save/restore flags live.
                    navController.navigateToTab(Routes.BUDDY)
                }
                destination == Notifications.DEST_LIVE_WALK -> {
                    navController.navigate(Routes.LIVE_WALK) { launchSingleTop = true }
                }
                destination.startsWith("chat/") -> {
                    val parts = destination.split("/")
                    if (parts.size == 4) {
                        // chatId is Uri-encoded by Notifications
                        // .chatDestination (a "/" in an id must not break
                        // this split), so decode it back here. The title
                        // travels via SavedStateHandle (see navigateToChat),
                        // not in the route.
                        val chatId = Uri.decode(parts[1])
                        val isGroup = parts[2].toBooleanStrictOrNull() ?: return
                        val title = Uri.decode(parts[3])
                        if (chatId.isNotEmpty()) {
                            navController.navigateToChat(chatId, isGroup, title)
                        }
                    }
                }
            }
        } catch (_: Exception) {
            // A bad destination must never crash the launch; Home stays.
        }
    }

    /**
     * Apply [language] ("en" or "ar") as this activity's locale.
     * Arabic is RTL; the manifest already declares supportsRtl.
     */
    private fun applyLocale(language: String, recreateIfChanged: Boolean) {
        val locale = Locale(language)
        val current = resources.configuration.locales.get(0)
        if (current?.language == locale.language) return
        val config = Configuration(resources.configuration)
        config.setLocale(locale)
        @Suppress("DEPRECATION")
        resources.updateConfiguration(config, resources.displayMetrics)
        if (recreateIfChanged) recreate()
    }
}
