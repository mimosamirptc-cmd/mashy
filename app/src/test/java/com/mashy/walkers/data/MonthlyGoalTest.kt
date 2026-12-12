package com.mashy.walkers.data

import android.content.SharedPreferences
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * R5 monthly goal: editable 10..31 days, default 20, stored in
 * app preferences (not Room). Clamp, default, stepper bounds
 * and persistence round-trip through a fake SharedPreferences.
 */
class MonthlyGoalTest {

    @Test
    fun defaultIs20WhenUnset() {
        assertEquals(20, MonthlyGoal.DEFAULT_DAYS)
        assertEquals(20, MonthlyGoal.clamp(null))
        assertEquals(20, MonthlyGoal.read(FakePrefs()))
    }

    @Test
    fun clampEnforcesRange() {
        assertEquals(10, MonthlyGoal.clamp(0))
        assertEquals(10, MonthlyGoal.clamp(9))
        assertEquals(10, MonthlyGoal.clamp(10))
        assertEquals(20, MonthlyGoal.clamp(20))
        assertEquals(31, MonthlyGoal.clamp(31))
        assertEquals(31, MonthlyGoal.clamp(32))
        assertEquals(31, MonthlyGoal.clamp(1_000))
        assertEquals(10, MonthlyGoal.clamp(-5))
    }

    @Test
    fun stepperStopsAtBothEnds() {
        assertEquals(10, MonthlyGoal.stepped(10, -1))
        assertEquals(31, MonthlyGoal.stepped(31, 1))
        assertEquals(21, MonthlyGoal.stepped(20, 1))
        assertEquals(19, MonthlyGoal.stepped(20, -1))
        // A corrupt current value is clamped before stepping.
        assertEquals(11, MonthlyGoal.stepped(0, 1))
        assertEquals(30, MonthlyGoal.stepped(99, -1))
    }

    @Test
    fun persistenceRoundTrip() {
        val prefs = FakePrefs()
        assertEquals(20, MonthlyGoal.read(prefs))
        assertEquals(25, MonthlyGoal.write(prefs, 25))
        assertEquals(25, MonthlyGoal.read(prefs))
        // Out-of-range writes persist the clamped value.
        assertEquals(31, MonthlyGoal.write(prefs, 40))
        assertEquals(31, MonthlyGoal.read(prefs))
        assertEquals(10, MonthlyGoal.write(prefs, 3))
        assertEquals(10, MonthlyGoal.read(prefs))
    }

    @Test
    fun corruptStoredValueReadsClamped() {
        val prefs = FakePrefs()
        prefs.edit().putInt(MonthlyGoal.KEY, 500).apply()
        assertEquals(31, MonthlyGoal.read(prefs))
        prefs.edit().putInt(MonthlyGoal.KEY, -1).apply()
        assertEquals(10, MonthlyGoal.read(prefs))
    }

    @Test
    fun wrongTypeStoredValueReadsDefault() {
        val prefs = FakePrefs()
        prefs.edit().putString(MonthlyGoal.KEY, "25").apply()
        assertEquals(20, MonthlyGoal.read(prefs))
    }

    /** Minimal in-memory SharedPreferences. getInt on a value
     * stored as another type throws ClassCastException, exactly
     * like Android's implementation. */
    private class FakePrefs : SharedPreferences {
        private val values = mutableMapOf<String, Any>()

        override fun getAll(): Map<String, *> = values.toMap()
        override fun getString(key: String, defValue: String?): String? =
            defValue
        override fun getStringSet(
            key: String,
            defValues: Set<String>?
        ): Set<String>? = defValues
        override fun getInt(key: String, defValue: Int): Int {
            return (values[key] ?: return defValue) as Int
        }
        override fun getLong(key: String, defValue: Long): Long = defValue
        override fun getFloat(key: String, defValue: Float): Float =
            defValue
        override fun getBoolean(key: String, defValue: Boolean): Boolean =
            defValue
        override fun contains(key: String): Boolean = key in values
        override fun edit(): SharedPreferences.Editor = FakeEditor()
        override fun registerOnSharedPreferenceChangeListener(
            listener: SharedPreferences
                .OnSharedPreferenceChangeListener?
        ) = Unit
        override fun unregisterOnSharedPreferenceChangeListener(
            listener: SharedPreferences
                .OnSharedPreferenceChangeListener?
        ) = Unit

        private inner class FakeEditor : SharedPreferences.Editor {
            override fun putString(
                key: String,
                value: String?
            ): SharedPreferences.Editor {
                if (value == null) values.remove(key)
                else values[key] = value
                return this
            }
            override fun putStringSet(
                key: String,
                values: Set<String>?
            ): SharedPreferences.Editor = this
            override fun putInt(
                key: String,
                value: Int
            ): SharedPreferences.Editor {
                values[key] = value
                return this
            }
            override fun putLong(
                key: String,
                value: Long
            ): SharedPreferences.Editor = this
            override fun putFloat(
                key: String,
                value: Float
            ): SharedPreferences.Editor = this
            override fun putBoolean(
                key: String,
                value: Boolean
            ): SharedPreferences.Editor = this
            override fun remove(key: String): SharedPreferences.Editor {
                values.remove(key)
                return this
            }
            override fun clear(): SharedPreferences.Editor {
                values.clear()
                return this
            }
            override fun commit(): Boolean = true
            override fun apply() = Unit
        }
    }
}
