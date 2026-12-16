package com.mashy.walkers

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.res.AssetManager
import android.content.res.Configuration
import android.content.res.Resources

/**
 * M2 (Claude 3b7c6f9): MainActivity provides a localized context to
 * the composition so language switches recompose immediately. The
 * raw createConfigurationContext() result is NOT an Activity and
 * NOT a ContextWrapper around one, so every screen calling
 * LocalContext.current.startActivity(...) (SOS share, Settings
 * links, share sheets, system settings) crashed with
 * "Calling startActivity() from outside of an Activity context
 * requires FLAG_ACTIVITY_NEW_TASK", and the existing
 * ContextWrapper-unwrap sites (profile delete, login finish,
 * Walk Now / live-location permission) silently found no Activity.
 *
 * [LocalizedActivityContext] keeps the localized resources while
 * wrapping the Activity itself: startActivity delegates to the
 * Activity, and [findActivity] unwraps to it. [startActivityFromUi]
 * is the belt-and-braces path for any context that still is not
 * activity-backed (e.g. a service/application context): it adds
 * FLAG_ACTIVITY_NEW_TASK instead of crashing.
 */
class LocalizedActivityContext(
    base: Activity,
    configuration: Configuration
) : ContextWrapper(base) {
    private val localized: Context = base.createConfigurationContext(configuration)

    override fun getResources(): Resources = localized.resources
    override fun getAssets(): AssetManager = localized.assets
    override fun createConfigurationContext(
        overrideConfiguration: Configuration
    ): Context = LocalizedActivityContext(
        baseContext as Activity,
        overrideConfiguration
    )
}

/** Unwrap ContextWrappers (incl. [LocalizedActivityContext]) to the Activity, if any. */
fun Context.findActivity(): Activity? {
    var current: Context? = this
    while (current != null) {
        if (current is Activity) return current
        current = (current as? ContextWrapper)?.baseContext
    }
    return null
}

/**
 * Start [intent] from a UI context that may be localized/wrapped.
 * Activity-backed contexts start normally (correct task/back stack);
 * anything else gets FLAG_ACTIVITY_NEW_TASK on a copy, never a crash
 * and never mutating the caller's intent.
 */
fun Context.startActivityFromUi(intent: Intent) {
    val activity = findActivity()
    if (activity != null) {
        activity.startActivity(intent)
    } else {
        startActivity(
            Intent(intent).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }
}
