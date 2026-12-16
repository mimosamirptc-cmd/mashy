package com.mashy.walkers.service

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat

/**
 * Explicit opt-in for PERMANENT (all-day background) step counting —
 * the foreground-service `health` claim that runs outside a live
 * walk, restarts after reboot, and shows the persistent
 * "counting your steps" notification.
 *
 * Default: OFF for a new install. The background service starts only
 * after the user explicitly turns it on — the onboarding counting
 * step, the Today explanation card/banner (whose copy states the
 * all-day counting, the persistent notification, the reboot restart
 * and the Settings off-switch), or Settings → Step source. A live
 * walk the user starts themselves is its own explicit action and
 * never needs this opt-in; when the walk ends, counting continues
 * in the background only if this opt-in is on.
 *
 * Existing users are preserved: installs that were already counting
 * under the old always-on model (activity permission granted, and
 * evidence the old flow ran — the B0 prompt was resolved, the step
 * sensor baseline exists, or the step-notification toggle was set)
 * are migrated to ON the first time this is read, so an update never
 * silently stops their counting. An explicit OFF (Settings toggle
 * or the notification's Turn off action) is stored and always wins
 * over the preserve-migration.
 *
 * Tri-state storage in the shared "mashy_prefs" file: key absent =
 * never decided (Today may still offer the card/banner), true =
 * opted in, false = explicitly off (Today does not nag; Settings is
 * the way back on). The prefs file is excluded from Auto Backup /
 * device transfer (res/xml/backup_rules.xml +
 * data_extraction_rules.xml), so consent given on one phone never
 * silently starts permanent counting on another.
 */
object StepCountingOptIn {

    private const val PREFS_NAME = "mashy_prefs"
    private const val KEY_OPT_IN = "permanent_step_counting_opt_in"

    /** Evidence keys written by pre-opt-in versions. */
    private const val KEY_ACTIVITY_PROMPT_RESOLVED =
        "b0_activity_prompt_resolved"
    private const val KEY_SHOW_STEP_NOTIFICATION =
        "show_step_notification"
    private const val TRACKING_PREFS_NAME = "mashy_tracking"
    private const val KEY_STEP_LAST_VALUE = "step_last_value"
    private const val KEY_STEP_LAST_VALUE_AT = "step_last_value_at"

    /**
     * Pure resolution, unit-tested: a stored decision always wins;
     * with no stored decision, an existing counting install is
     * preserved ON; anything else is undecided (null) and must not
     * start background counting.
     */
    fun resolve(
        stored: Boolean?,
        activityGranted: Boolean,
        existingCountingEvidence: Boolean
    ): Boolean? = when {
        stored != null -> stored
        activityGranted && existingCountingEvidence -> true
        else -> null
    }

    /**
     * Pure start gate, unit-tested: a live walk (explicitly started
     * by the user) may always run the service; background/permanent
     * counting may run only with the opt-in on.
     */
    fun canRunService(liveWalk: Boolean, optedIn: Boolean): Boolean =
        liveWalk || optedIn

    /**
     * The current decision: true = opted in, false = explicitly
     * off, null = never decided. Reading performs the one-time
     * preserve-migration for existing counting installs (writes
     * true), so every caller — app launch, boot, service start,
     * Settings — sees the same answer.
     */
    fun decision(context: Context): Boolean? {
        return try {
            val prefs =
                context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val stored = if (prefs.contains(KEY_OPT_IN)) {
                prefs.getBoolean(KEY_OPT_IN, false)
            } else {
                null
            }
            val resolved = resolve(
                stored = stored,
                activityGranted = activityGranted(context),
                // Final audit: a step-sensor baseline is NOT consent
                // evidence — a live walk creates one too, and a
                // restored baseline must never switch permanent
                // counting on. Only pre-opt-in prompt/notification
                // evidence in mashy_prefs (backup-excluded) counts.
                existingCountingEvidence =
                    prefs.getBoolean(KEY_ACTIVITY_PROMPT_RESOLVED, false) ||
                        prefs.contains(KEY_SHOW_STEP_NOTIFICATION)
            )
            if (stored == null && resolved == true) {
                // Preserve-migration: persist it, so a later
                // permission revocation cannot flip an existing
                // user back to undecided.
                prefs.edit().putBoolean(KEY_OPT_IN, true).apply()
            }
            resolved
        } catch (_: Exception) {
            // Fail closed: an unreadable preference must never start
            // permanent counting the user may not have agreed to.
            // Live walks are unaffected (canRunService).
            null
        }
    }

    /** True only when permanent counting is explicitly/preserved ON. */
    fun isOptedIn(context: Context): Boolean = decision(context) == true

    /** Record an explicit user decision (on or off). */
    fun setOptedIn(context: Context, optedIn: Boolean) {
        try {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit().putBoolean(KEY_OPT_IN, optedIn).apply()
            // Final audit: any explicit on/off transition re-baselines
            // the step sensor. Otherwise steps walked while counting
            // was off would be credited wholesale to the next live
            // walk / restart day on the first sensor event.
            context.getSharedPreferences(TRACKING_PREFS_NAME, Context.MODE_PRIVATE)
                .edit().remove(KEY_STEP_LAST_VALUE)
                .remove(KEY_STEP_LAST_VALUE_AT).apply()
        } catch (_: Exception) {
        }
    }

    private fun activityGranted(context: Context): Boolean =
        ForegroundServicePolicy.isActivityRecognitionGranted(
            Build.VERSION.SDK_INT,
            ContextCompat.checkSelfPermission(
                context, Manifest.permission.ACTIVITY_RECOGNITION
            ) == PackageManager.PERMISSION_GRANTED
        )
}
