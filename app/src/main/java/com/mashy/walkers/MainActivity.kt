package com.mashy.walkers

import android.Manifest
import android.content.res.Configuration
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.mashy.walkers.service.HealthSyncWorker
import com.mashy.walkers.service.ReminderScheduler
import com.mashy.walkers.service.TrackingService
import com.mashy.walkers.ui.navigation.MashyNavHost
import com.mashy.walkers.ui.navigation.Routes
import com.mashy.walkers.ui.theme.MashyTheme
import kotlinx.coroutines.launch
import java.util.Locale

class MainActivity : ComponentActivity() {

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { /* Results are best-effort: features degrade gracefully without them. */ }

    /** Current locale language applied to this activity, to detect changes. */
    private var appliedLanguage: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Seed the database (first launch creates profile, walkers, groups…).
        lifecycleScope.launch {
            try {
                AppContainer.repository.ensureSeeded()
            } catch (_: Exception) {
                // Seeding failure must not block the UI; screens show their own errors.
            }
        }

        requestPermissions()

        // Start the tracking service (step sensor / GPS owner). It no-ops
        // when no live walk is running; LiveWalkScreen drives its actions.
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
                // recreating only when it actually changes.
                profile?.language?.let { language ->
                    if (appliedLanguage == null) {
                        appliedLanguage = language
                        applyLocale(language, recreateIfChanged = false)
                    } else if (appliedLanguage != language) {
                        appliedLanguage = language
                        applyLocale(language, recreateIfChanged = true)
                    }
                }

                if (profile == null) {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator()
                    }
                } else {
                    MashyNavHost(
                        startDestination = if (profile?.onboardingDone == true) Routes.HOME else Routes.ONBOARDING
                    )
                }
            }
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
