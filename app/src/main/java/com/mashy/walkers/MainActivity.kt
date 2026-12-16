package com.mashy.walkers

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.res.Configuration
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.TextButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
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
import com.mashy.walkers.service.AchievementNotifier
import com.mashy.walkers.service.Notifications
import com.mashy.walkers.service.PushTokenSync
import com.mashy.walkers.service.PushTopics
import com.mashy.walkers.service.ReminderScheduler
import com.mashy.walkers.service.StepCountingOptIn
import com.mashy.walkers.service.TrackingService
import com.mashy.walkers.ui.navigation.MashyNavHost
import com.mashy.walkers.ui.navigation.Routes
import com.mashy.walkers.ui.navigation.navigateToChat
import com.mashy.walkers.ui.navigation.RoutePolicy
import com.mashy.walkers.ui.navigation.navigateToTab
import com.mashy.walkers.ui.screens.SplashContent
import com.mashy.walkers.ui.screens.TodayPermissionState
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

    /** Bumped on every onResume so permission checks in composition
     * re-run after a grant made in system Settings. */
    private var permissionTick by mutableStateOf(0)

    /** B0.1: bumped when Home dismisses the one-time Health
     * Connect offer (it writes "hc_offer_shown" in the
     * "mashy_home" prefs). hcOfferPending below reads that flag
     * live, but a prefs read is not snapshot state: without this
     * tick the dismissal changed nothing this activity's
     * composition observes, so the notifications card stayed
     * suppressed until the next resume / navigation / rotation
     * instead of following the offer in the same session. The
     * listener is held in a field because SharedPreferences keeps
     * only a weak reference to it. */
    private var hcOfferShownTick by mutableStateOf(0)
    private val hcOfferPrefsListener =
        SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == "hc_offer_shown") hcOfferShownTick++
        }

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
        // Edge-to-edge on every API level (enforced at targetSdk
        // 35+, no opt-out at 36): content draws behind the system
        // bars and the root Scaffold (Nav.kt) pads it back with
        // systemBars + displayCutout insets. The initial style
        // follows the system theme; the composition below re-applies
        // it for the in-app light/dark choice.
        enableEdgeToEdge()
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
        // B0.1: watch Home's Health Connect offer dismissal so
        // hcOfferPending recomposes the moment it is dismissed
        // (see hcOfferShownTick). Unregistered in onDestroy.
        try {
            getSharedPreferences("mashy_home", MODE_PRIVATE)
                .registerOnSharedPreferenceChangeListener(hcOfferPrefsListener)
        } catch (_: Exception) {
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
            enqueueDestination(fcmChatDestination(intent))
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
        // app start. The start is guarded inside TrackingService:
        // permanent background counting runs only after the
        // explicit opt-in (StepCountingOptIn — existing counting
        // installs are preserved ON), a live walk always may run,
        // and with no claimable foreground-service type (nothing
        // granted yet) it does not start instead of crashing on
        // Android 14+. Counting begins when the user opts in and
        // grants the activity permission from the explanation card.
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
        try {
            com.mashy.walkers.service.HealthReminderScheduler.sync(this)
        } catch (_: Exception) {
        }
        com.mashy.walkers.data.AppPrefs.loadThemeMode(this)

        setContent {
            val themeMode =
                com.mashy.walkers.data.AppPrefs.themeModeState.value
            val darkTheme = when (themeMode) {
                com.mashy.walkers.data.AppPrefs.ThemeMode.LIGHT ->
                    false
                com.mashy.walkers.data.AppPrefs.ThemeMode.DARK ->
                    true
                com.mashy.walkers.data.AppPrefs.ThemeMode.SYSTEM ->
                    androidx.compose.foundation
                        .isSystemInDarkTheme()
            }
            // System-bar icon contrast follows the IN-APP theme
            // (which may differ from the system theme), and updates
            // live when Settings flips it.
            LaunchedEffect(darkTheme) { applyEdgeToEdge(darkTheme) }
            val profile by AppContainer.repository.profileFlow()
                .collectAsState(initial = null)
            // M2 (Claude 0345fe5): provide the profile locale to the
            // composition itself. The old updateConfiguration()+recreate()
            // path could leave Arabic strings under an LTR layout after
            // ar -> en until restart. A localized context/configuration
            // recomposes stringResource and layout direction immediately,
            // in both directions, without losing navigation/form state.
            val language = profile?.language
            val safeLanguage =
                if (language == "en" || language == "ar") language
                else resources.configuration.locales.get(0)?.language
                    ?.takeIf { it == "en" || it == "ar" } ?: "en"
            val localizedConfiguration = remember(safeLanguage) {
                Configuration(resources.configuration).apply {
                    setLocale(Locale(safeLanguage))
                    setLayoutDirection(Locale(safeLanguage))
                }
            }
            val localizedContext = remember(safeLanguage) {
                LocalizedActivityContext(this@MainActivity, localizedConfiguration)
            }
            LaunchedEffect(language) {
                if (language == null) return@LaunchedEffect
                // Cache only the normalised value for attachBaseContext
                // on the next launch.
                try {
                    this@MainActivity.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                        .edit().putString(KEY_PROFILE_LANGUAGE, safeLanguage).apply()
                } catch (_: Exception) {
                }
            }
            CompositionLocalProvider(
                LocalContext provides localizedContext,
                LocalConfiguration provides localizedConfiguration,
                LocalLayoutDirection provides
                    if (safeLanguage == "ar") LayoutDirection.Rtl
                    else LayoutDirection.Ltr
            ) {
            MashyTheme(darkTheme = darkTheme) {

                if (profile == null) {
                    if (seedFailed) {
                        Column(
                            // Outside the root Scaffold: pad for the
                            // system bars / cutout explicitly.
                            modifier = Modifier.fillMaxSize()
                                .safeDrawingPadding().padding(24.dp),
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
                        // R6 splash: logo while the profile loads
                        // and the start destination is decided.
                        SplashContent()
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
                    // B0.1 (review B0-2): computed before the
                    // NavHost so Home can gate the one-time Health
                    // Connect offer on it — after onboarding the
                    // activity-recognition card comes FIRST and
                    // the offer only once that prompt is settled
                    // (granted, or resolved by Allow/Later/denial).
                    // There is deliberately no session latch
                    // deferring the activity card/banner behind
                    // the offer any more: that left a new user
                    // with counting off and nothing saying so
                    // until a cold start.
                    val onboardingDone = profile?.onboardingDone == true
                    // L1: below API 29 activity recognition counts
                    // as granted (shared policy helper) — no card,
                    // no banner, counting runs.
                    val activityGranted = remember(
                        permissionTick, activityPromptResolved, activityDenied
                    ) { isActivityGranted() }
                    // No step-counter sensor: step counting can
                    // never run, so the activity prompt counts
                    // as resolved for sequencing (Today shows
                    // no count-steps CTA, and the notifications
                    // prompt / Health Connect offer — the real
                    // alternative step source — are not blocked
                    // behind a prompt that cannot help).
                    val stepSensorAvailable = remember {
                        (getSystemService(Context.SENSOR_SERVICE)
                            as? SensorManager)
                            ?.getDefaultSensor(
                                Sensor.TYPE_STEP_COUNTER
                            ) != null
                    }
                    val effectiveActivityPromptResolved =
                        activityPromptResolved || !stepSensorAvailable
                    // Permanent-counting opt-in decision (null =
                    // never decided). Re-read on resume / prompt
                    // resolution so Settings flips and card answers
                    // recompose Today at once.
                    val countingDecision = remember(
                        permissionTick,
                        activityPromptResolved,
                        contextualResolvedThisSession
                    ) { StepCountingOptIn.decision(this@MainActivity) }
                    val activityPromptSettled =
                        ForegroundServicePolicy.canShowHealthConnectOffer(
                            sdkInt = Build.VERSION.SDK_INT,
                            onboardingDone = onboardingDone,
                            activityRecognitionGranted = activityGranted,
                            activityPromptResolved =
                                effectiveActivityPromptResolved
                        ) && (countingDecision != null ||
                            effectiveActivityPromptResolved)
                    // R2: hoisted above the NavHost (pure reads, same
                    // values as the old overlay computation) so the
                    // B0 activity state can be handed to Today,
                    // which now renders the card / counting-off
                    // banner in-flow. Conditions are exactly the
                    // pre-R2 overlay branches: activity card when
                    // it is the next contextual permission; else
                    // the counting-off banner when onboarding is
                    // done, activity is not granted and the banner
                    // is not suppressed this session (Settings
                    // action after a denial, Allow otherwise).
                    // Today only composes on the HOME route, which
                    // preserves the old onHome gating.
                    val hcOfferPending = remember(
                        hcOfferShownTick,
                        onboardingDone,
                        profile?.healthConnected
                    ) {
                        onboardingDone &&
                            profile?.healthConnected != true &&
                            !hcOfferAlreadyShown()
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
                            activityPromptResolved =
                                effectiveActivityPromptResolved,
                            postNotificationsGranted = notificationsGranted,
                            notificationsPromptResolved = notificationsPromptResolved,
                            resolvedPromptThisSession = contextualResolvedThisSession
                        )
                    val todayPermissionState = when {
                        // No step sensor: never a count-steps
                        // card/banner (Today also gates this).
                        !stepSensorAvailable ->
                            TodayPermissionState.NONE
                        // Explicitly off (Settings / notification
                        // Turn off): never nag on Today — Settings
                        // is the way back on.
                        countingDecision == false ->
                            TodayPermissionState.NONE
                        nextPermission ==
                            ForegroundServicePolicy.ContextualPermission
                                .ACTIVITY_RECOGNITION ->
                            TodayPermissionState.CARD
                        // Permission granted (e.g. in system
                        // Settings) but permanent counting never
                        // decided: the same explanation card is the
                        // opt-in — Allow records it and starts
                        // counting, Later leaves the banner below.
                        onboardingDone && countingDecision == null &&
                            activityGranted && !activityPromptResolved &&
                            !contextualResolvedThisSession ->
                            TodayPermissionState.CARD
                        // Not while the notifications card overlay
                        // is up: pre-R2 the banner was the else-if
                        // of that card, so the two never stacked.
                        // Shows when counting cannot run (permission
                        // missing) or was never decided (Later).
                        onboardingDone &&
                            (!activityGranted ||
                                countingDecision == null) &&
                            !activityBannerSuppressedThisSession &&
                            !(nextPermission ==
                                ForegroundServicePolicy.ContextualPermission
                                    .POST_NOTIFICATIONS &&
                                !hcOfferPending) ->
                            if (activityDenied && !activityGranted) {
                                TodayPermissionState.BANNER_SETTINGS
                            } else {
                                TodayPermissionState.BANNER_ALLOW
                            }
                        else -> TodayPermissionState.NONE
                    }
                    // R6: the start destination is decided ONCE,
                    // from the first loaded profile, and never
                    // recomputed — onboarding finishing (or any
                    // later profile emission) must not swap it
                    // under the live NavHost and flicker. The
                    // remember key only flips when the profile
                    // first loads; a recreation re-decides from
                    // the then-current profile, which is the
                    // correct start for the fresh NavHost.
                    val startDestination = remember(profile != null) {
                        if (profile?.onboardingDone == true) {
                            Routes.HOME
                        } else {
                            Routes.login(Routes.LOGIN_MODE_SIGNUP)
                        }
                    }
                    Box(modifier = Modifier.fillMaxSize()) {
                        MashyNavHost(
                            navController = navController,
                            activityPromptSettled = activityPromptSettled,
                            todayPermissionState = todayPermissionState,
                            onAllowActivity = {
                                // The card/banner copy states all-day
                                // counting, the persistent
                                // notification, the reboot restart
                                // and the Settings off-switch: this
                                // tap is the explicit opt-in. Record
                                // it before the system dialog so a
                                // denial keeps the decision (banner
                                // offers Settings) and a grant —
                                // including an already-granted
                                // permission, which returns at once —
                                // starts counting.
                                StepCountingOptIn.setOptedIn(
                                    this@MainActivity, true
                                )
                                launchContextualPermission(
                                    Manifest.permission.ACTIVITY_RECOGNITION
                                )
                            },
                            onLaterActivity = {
                                resolveContextualPrompt(
                                    Manifest.permission.ACTIVITY_RECOGNITION
                                )
                            },
                            onOpenAppSettings = { openAppSettings() },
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
                            startDestination = startDestination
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
                                        .statusBarsPadding()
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
                                        .statusBarsPadding()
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
                        // B0.1 (review B0-2): the one-time Health
                        // Connect offer is sequenced AFTER the
                        // activity prompt (Home gates it on
                        // activityPromptSettled above), never the
                        // other way round — the activity card and
                        // the counting-off banner are never deferred
                        // behind it, latched or otherwise, so a user
                        // finishing onboarding always sees one of
                        // them in the same session. hcOfferPending
                        // is read live (not latched) and only keeps
                        // the later-session notifications card from
                        // stacking under the offer dialog; once the
                        // offer is dismissed or linked the
                        // notifications card may follow it, still
                        // one at a time and still in a later session
                        // than the activity resolution.
                        // hcOfferShownTick is read so Home's
                        // dismissal of the offer recomposes this
                        // immediately (the prefs flag alone is not
                        // observable state).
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
                        // R2: only the notifications explanation
                        // remains an overlay; the activity card /
                        // counting-off banner render in-flow on
                        // Today (todayPermissionState above). The
                        // notifications card still waits for the
                        // Health Connect offer (B0.1).
                        // M4 (Claude ed04673): do NOT gate this card
                        // on todayPermissionState == NONE. After an
                        // activity-permission denial Today shows the
                        // counting-off banner forever, so the card
                        // never appeared and notifications were
                        // never asked. The banner is in-flow at the
                        // top; this card overlays the bottom, so
                        // they can coexist. Only the activity CARD
                        // itself must not stack with it.
                        if (onHome && nextPermission ==
                            ForegroundServicePolicy.ContextualPermission
                                .POST_NOTIFICATIONS &&
                            !hcOfferPending &&
                            todayPermissionState !=
                            TodayPermissionState.CARD
                        ) {
                            Surface(
                                modifier = Modifier.align(Alignment.BottomCenter)
                                    .navigationBarsPadding()
                                    .fillMaxWidth()
                                    .padding(start = 12.dp, end = 12.dp, bottom = 92.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant,
                                tonalElevation = 4.dp
                            ) {
                                Column(modifier = Modifier.padding(16.dp)) {
                                    Text(
                                        stringResource(R.string.perm_notifications_explain_title),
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
                                        stringResource(R.string.perm_notifications_explain_body),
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
                                                Manifest.permission.POST_NOTIFICATIONS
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
                                                Manifest.permission.POST_NOTIFICATIONS
                                            )
                                        }) {
                                            Text(
                                                stringResource(R.string.perm_allow_notifications),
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
    }

    /**
     * B0: a grant made in system Settings bypasses the permission
     * launcher, so grants are re-checked here: the card/banner
     * recompose (permissionTick), a newly granted activity
     * permission starts counting at once, and a revoked one is
     * reflected honestly instead of the app claiming to count.
     * Nothing is requested here — resume never fires a dialog.
     */
    override fun onDestroy() {
        try {
            getSharedPreferences("mashy_home", MODE_PRIVATE)
                .unregisterOnSharedPreferenceChangeListener(hcOfferPrefsListener)
        } catch (_: Exception) {
        }
        super.onDestroy()
    }

    override fun onResume() {
        super.onResume()
        permissionTick++
        // BP: foreground — move the opt-in nearby-alerts topic to
        // the current coarse cell if a fresh fix exists (no-op
        // when opted out / no Worker configured; never prompts,
        // never starts location updates).
        PushTokenSync.refresh(this)
        PushTopics.refreshFromLastKnownFix(this)
        lifecycleScope.launch { AchievementNotifier.check(this@MainActivity) }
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
        // B0.1 (review B0-1): GPS was paused because the service
        // (re)started in the background and Android refused the
        // while-in-use `location` type. The app is in the
        // foreground now, so re-claim `location` through the
        // existing refresh path: onStartCommand re-promotes as a
        // live walk (the persisted hint says one is running) and
        // startTracking restarts GPS. Counting never stopped.
        if (TrackingService.gpsState.value ==
            TrackingService.GPS_PAUSED_BACKGROUND
        ) {
            TrackingService.refreshNotification(this)
        }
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

    /** Home's one-time Health Connect offer flag ("mashy_home"
     * prefs, written by HomeScreen when the offer is dismissed).
     * Read live for the notifications-card sequencing above; the
     * offer itself is gated in HomeScreen on the activity prompt
     * being settled (B0.1 / review B0-2). */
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
        enqueueDestination(fcmChatDestination(intent))
    }

    /** System-displayed FCM chat notification tap: the data payload
     * arrives as intent extras (type/senderUid or requestId).
     * Route to that chat; anything else is ignored. */
    private fun fcmChatDestination(intent: Intent?): String? {
        intent ?: return null
        return when (intent.getStringExtra("type")) {
            "direct_message" -> intent.getStringExtra("senderUid")
                ?.takeIf { it.isNotBlank() }
                ?.let {
                    Notifications.chatDestination(
                        "direct:$it", false,
                        intent.getStringExtra("firstName").orEmpty()
                    )
                }
            "message" -> intent.getStringExtra("requestId")
                ?.takeIf { it.isNotBlank() }
                ?.let {
                    Notifications.chatDestination(
                        it, false,
                        intent.getStringExtra("firstName").orEmpty()
                    )
                }
            else -> null
        }
    }

    /**
     * Navigate to a notification-tap destination: "buddy" → Buddy tab,
     * "livewalk" → Live Walk, "chat/<id>/<isGroup>/<title>" → that chat.
     * A malformed or unknown destination is ignored (Home stays) — a bad
     * extra must never crash the launch.
     */
    private fun navigateToDestination(navController: NavController, destination: String) {
        try {
            // R2: parsing lives in RoutePolicy (unit-tested route
            // map); destination strings are unchanged, so already-
            // posted notifications and FCM opens resolve as before.
            val route = RoutePolicy.notificationRoute(destination)
            val chat = RoutePolicy.parseChatDestination(destination)
            when {
                route == Routes.BUDDY -> {
                    // Through navigateToTab — the same tab
                    // navigation as the bottom bar (B-L4).
                    navController.navigateToTab(Routes.BUDDY)
                }
                route == Routes.LIVE_WALK -> {
                    navController.navigate(Routes.LIVE_WALK) {
                        launchSingleTop = true
                    }
                }
                chat != null -> {
                    // chatId/title are Uri-encoded by Notifications
                    // .chatDestination; decode after the split. The
                    // title travels via SavedStateHandle.
                    val chatId = Uri.decode(chat.chatIdEncoded)
                    val title = Uri.decode(chat.titleEncoded)
                    if (chatId.isNotEmpty()) {
                        navController.navigateToChat(chatId, chat.isGroup, title)
                    }
                }
            }
        } catch (_: Exception) {
            // A bad destination must never crash the launch; Today stays.
        }
    }

    /**
     * Edge-to-edge with system-bar styles matching the in-app
     * theme: transparent bars (the Scaffold background shows
     * through) and icon contrast for [darkTheme]. Safe to re-call
     * when the theme flips in Settings.
     */
    private fun applyEdgeToEdge(darkTheme: Boolean) {
        val transparent = android.graphics.Color.TRANSPARENT
        if (darkTheme) {
            enableEdgeToEdge(
                statusBarStyle = SystemBarStyle.dark(transparent),
                navigationBarStyle = SystemBarStyle.dark(transparent)
            )
        } else {
            enableEdgeToEdge(
                statusBarStyle =
                    SystemBarStyle.light(transparent, transparent),
                navigationBarStyle =
                    SystemBarStyle.light(transparent, transparent)
            )
        }
    }

}
