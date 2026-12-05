package com.mashy.walkers

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.widget.Toast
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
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
import androidx.navigation.compose.rememberNavController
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
         * possible) and the activity-recognition denial warning flag. */
        private const val PREFS_NAME = "mashy_prefs"
        private const val KEY_PROFILE_LANGUAGE = "profile_language"
        private const val KEY_ACTIVITY_DENIED_WARNED = "activity_recognition_denied_warned"
        private const val KEY_LOCATION_DENIED_WARNED = "location_denied_warned"
        private const val KEY_SMS_DENIED_WARNED = "sms_denied_warned"
        private const val KEY_NOTIFICATIONS_DENIED_WARNED = "notifications_denied_warned"
        private const val KEY_PENDING_DESTINATIONS = "pending_destinations"

        /** Distinct system-notification ids, one per permission-denial
         * warning (M1): all four used to share
         * Notifications.NOTIF_PERMISSION_ID (1007), so
         * NotificationManager.notify() overwrote the earlier warnings
         * and only the last one survived in the shade. Activity keeps
         * 1007; location / SMS / notifications take the next free ids
         * (1008–1010 — no other id in Notifications uses them). */
        private const val NOTIF_PERMISSION_ACTIVITY_ID = Notifications.NOTIF_PERMISSION_ID
        private const val NOTIF_PERMISSION_LOCATION_ID = 1008
        private const val NOTIF_PERMISSION_SMS_ID = 1009
        private const val NOTIF_PERMISSION_NOTIFICATIONS_ID = 1010
    }

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results -> onPermissionResult(results) }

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

        // Request permissions on a fresh launch AND on a process-death
        // restore — but not on rotation. savedInstanceState == null used
        // to be the only guard, and it is also true when the system
        // recreates the activity with saved state after process death,
        // so a user who denied once and whose process later died had no
        // in-app path to ever be prompted again (only via system
        // Settings). isChangingConfigurations distinguishes the two:
        // true only when the recreation is due to a configuration
        // change (rotation), false on a fresh process.
        if (savedInstanceState == null || !isChangingConfigurations) requestPermissions()

        // Start the tracking service (step sensor / GPS owner) at app start
        // — no manual walk start required. When no live walk is running it
        // counts steps in the background into the day total; LiveWalkScreen
        // drives its walk actions.
        try {
            TrackingService.start(this)
        } catch (_: Exception) {
            // Service class is owned by the services agent; if it is not
            // present yet the app still launches and the walk screens retry.
        }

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
    }

    /**
     * A grant made in system Settings bypasses onPermissionResult, so the
     * denial-warning flag is also re-checked here: returning from Settings
     * with the permission granted clears the stale flag, so the next
     * denial warns again instead of staying silent.
     */
    override fun onResume() {
        super.onResume()
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACTIVITY_RECOGNITION) ==
            PackageManager.PERMISSION_GRANTED
        ) {
            try {
                getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
                    .edit().remove(KEY_ACTIVITY_DENIED_WARNED).apply()
            } catch (_: Exception) {
            }
        }
        // L-9: same Settings-grant reset for the other permissions —
        // returning with one granted clears its stale warned flag, so
        // the next denial warns again instead of staying silent.
        // GPS needs FINE location (GpsTracker checks FINE only), so a
        // coarse-only grant does not clear the location flag.
        clearWarnedFlagIfGranted(Manifest.permission.ACCESS_FINE_LOCATION, KEY_LOCATION_DENIED_WARNED)
        clearWarnedFlagIfGranted(Manifest.permission.SEND_SMS, KEY_SMS_DENIED_WARNED)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            clearWarnedFlagIfGranted(Manifest.permission.POST_NOTIFICATIONS, KEY_NOTIFICATIONS_DENIED_WARNED)
        }
    }

    /** Clear a once-per-denial warned flag when its permission is now granted. */
    private fun clearWarnedFlagIfGranted(permission: String, warnedKey: String) {
        if (ContextCompat.checkSelfPermission(this, permission) ==
            PackageManager.PERMISSION_GRANTED
        ) {
            try {
                getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
                    .edit().remove(warnedKey).apply()
            } catch (_: Exception) {
            }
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

    private fun requestPermissions() {
        val permissions = mutableListOf(
            Manifest.permission.ACTIVITY_RECOGNITION,
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION,
            Manifest.permission.SEND_SMS
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            permissions += Manifest.permission.POST_NOTIFICATIONS
        }
        val missing = permissions.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isNotEmpty()) {
            permissionLauncher.launch(missing.toTypedArray())
        }
    }

    /**
     * ACTIVITY_RECOGNITION decides whether automatic counting works at all:
     * without it the step sensor delivers nothing (Android 10+), and the
     * service may already have started — and registered its listener —
     * before the user answered the dialog, so a grant must re-start the
     * service to register the listener now that it is allowed. A denial
     * must be visible, never silent: otherwise the app shows "counting
     * your steps" while counting nothing.
     */
    private fun onPermissionResult(results: Map<String, Boolean>) {
        val granted = results[Manifest.permission.ACTIVITY_RECOGNITION] == true ||
            ContextCompat.checkSelfPermission(
                this, Manifest.permission.ACTIVITY_RECOGNITION
            ) == PackageManager.PERMISSION_GRANTED
        if (granted) {
            // A later denial must warn again: clear the warned flag now
            // that the permission is granted.
            try {
                getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
                    .edit().remove(KEY_ACTIVITY_DENIED_WARNED).apply()
            } catch (_: Exception) {
            }
            try {
                TrackingService.start(this)
            } catch (_: Exception) {
            }
        } else {
            // Post/store the warning at most once per denial: without this
            // every cold start re-fired the Toast plus a system
            // notification AND a new in-app DB row, growing the
            // notifications table on every launch while denied.
            val prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
            val alreadyWarned = try {
                prefs.getBoolean(KEY_ACTIVITY_DENIED_WARNED, false)
            } catch (_: Exception) {
                false
            }
            if (!alreadyWarned) {
                // The warned flag is set only AFTER the warning has been
                // shown successfully: it used to be set first, so a throw
                // in the Toast would mark the user warned without any
                // warning shown. If showing throws, the flag stays clear
                // and the next denial warns again.
                try {
                    showActivityRecognitionDenied()
                    prefs.edit().putBoolean(KEY_ACTIVITY_DENIED_WARNED, true).apply()
                } catch (_: Exception) {
                }
            }
        }

        // L-9: a denial of any other permission used to degrade its
        // feature silently (no GPS route, no SOS SMS, no notifications).
        // Surface each one, once per denial, like the activity warning.
        // The check is the live permission state, not the results map
        // (which only covers permissions actually requested this run).
        warnIfDenied(
            Manifest.permission.ACCESS_FINE_LOCATION,
            KEY_LOCATION_DENIED_WARNED,
            R.string.perm_location_toast,
            R.string.perm_location_title,
            R.string.perm_location_body,
            NOTIF_PERMISSION_LOCATION_ID
        )
        warnIfDenied(
            Manifest.permission.SEND_SMS,
            KEY_SMS_DENIED_WARNED,
            R.string.perm_sms_toast,
            R.string.perm_sms_title,
            R.string.perm_sms_body,
            NOTIF_PERMISSION_SMS_ID
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            warnIfDenied(
                Manifest.permission.POST_NOTIFICATIONS,
                KEY_NOTIFICATIONS_DENIED_WARNED,
                R.string.perm_notifications_toast,
                R.string.perm_notifications_title,
                R.string.perm_notifications_body,
                NOTIF_PERMISSION_NOTIFICATIONS_ID
            )
        }
    }

    /**
     * L-9: warn once per denial that [permission] is missing and name
     * the feature it degrades (GPS route, SOS SMS, notifications).
     * A grant clears the warned flag so a later denial warns again.
     * POST_NOTIFICATIONS is special: with it denied the system post
     * inside showAndStore is refused, but the Toast still shows and
     * the in-app row is still stored, so the message is not lost.
     * [notificationId] is distinct per permission (M1): sharing one
     * id let NotificationManager overwrite the earlier warnings.
     */
    private fun warnIfDenied(
        permission: String,
        warnedKey: String,
        toastRes: Int,
        titleRes: Int,
        bodyRes: Int,
        notificationId: Int
    ) {
        if (ContextCompat.checkSelfPermission(this, permission) ==
            PackageManager.PERMISSION_GRANTED
        ) {
            clearWarnedFlagIfGranted(permission, warnedKey)
            return
        }
        val prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
        val alreadyWarned = try {
            prefs.getBoolean(warnedKey, false)
        } catch (_: Exception) {
            false
        }
        if (!alreadyWarned) {
            // Same ordering as the activity warning: the flag is set
            // only after the warning has been shown successfully.
            try {
                showPermissionDenied(toastRes, titleRes, bodyRes, notificationId)
                prefs.edit().putBoolean(warnedKey, true).apply()
            } catch (_: Exception) {
            }
        }
    }

    /** Visible warning for a denied permission: Toast + stored/system notification. */
    private fun showPermissionDenied(
        toastRes: Int,
        titleRes: Int,
        bodyRes: Int,
        notificationId: Int
    ) {
        Toast.makeText(this, getString(toastRes), Toast.LENGTH_LONG).show()
        lifecycleScope.launch {
            try {
                Notifications.showAndStore(
                    this@MainActivity,
                    notificationId,
                    "permission",
                    getString(titleRes),
                    getString(bodyRes)
                )
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
            }
        }
    }

    /** Visible bilingual warning that automatic step counting is off. */
    private fun showActivityRecognitionDenied() {
        Toast.makeText(this, getString(R.string.perm_activity_toast), Toast.LENGTH_LONG).show()
        // Also post it as a system notification and store it in the
        // in-app notifications table, so the message survives the toast.
        // (There is no in-app bell/inbox yet — see the UX audit — so the
        // system notification is the way the user sees it again.)
        lifecycleScope.launch {
            try {
                Notifications.showAndStore(
                    this@MainActivity,
                    NOTIF_PERMISSION_ACTIVITY_ID,
                    "permission",
                    getString(R.string.perm_activity_title),
                    getString(R.string.perm_activity_body)
                )
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
            }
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
