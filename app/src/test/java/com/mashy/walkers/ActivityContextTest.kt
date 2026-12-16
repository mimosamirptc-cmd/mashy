package com.mashy.walkers

import android.app.Activity
import android.content.ContextWrapper
import android.content.res.Configuration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Locale

/** M2 (Claude 3b7c6f9): localized context must unwrap to the Activity. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class ActivityContextTest {

    @Test
    fun localizedContextUnwrapsToActivity() {
        val activity = Robolectric.buildActivity(Activity::class.java).create().get()
        val config = Configuration(activity.resources.configuration).apply {
            setLocale(Locale("ar"))
            setLayoutDirection(Locale("ar"))
        }
        val localized = LocalizedActivityContext(activity, config)
        assertSame(activity, localized.findActivity())
        assertEquals("ar", localized.resources.configuration.locales[0].language)
        // Nested wrappers (dialog/theme) still unwrap.
        assertSame(activity, ContextWrapper(localized).findActivity())
    }

    @Test
    fun nonActivityContextHasNoActivity() {
        val activity = Robolectric.buildActivity(Activity::class.java).create().get()
        assertNull(activity.applicationContext.findActivity())
    }
}
