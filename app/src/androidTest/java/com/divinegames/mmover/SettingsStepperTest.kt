package com.divinegames.mmover

import android.graphics.Bitmap
import android.graphics.Rect
import android.os.SystemClock
import android.view.View
import android.widget.SeekBar
import android.widget.TextView
import androidx.preference.PreferenceGroupAdapter
import androidx.preference.PreferenceManager
import androidx.preference.SeekBarPreference
import androidx.recyclerview.widget.RecyclerView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Exercise the real preference rows and their persistence/listeners without opening Main or ads. */
@RunWith(AndroidJUnit4::class)
class SettingsStepperTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val prefs get() = PreferenceManager.getDefaultSharedPreferences(instrumentation.targetContext)
    private val initial = linkedMapOf("active_duration" to 10, "pause_duration" to 36,
        "brightness" to 60, "movement_speed" to 500)

    @Before fun configureTheme() = applyPortingTestTheme()

    @Test fun buttonsUpdateAllSlidersSummariesAndPersistAcrossRecreation() = withSettings { scenario ->
        for ((key, start) in initial) {
            showRow(scenario, key)
            if (key == "active_duration" || key == "brightness") capture(key)
            var originalSummary = ""
            scenario.onActivity { activity ->
                val row = row(activity, key)
                originalSummary = row.findViewById<TextView>(android.R.id.summary).text.toString()
                val minimum = (48 * activity.resources.displayMetrics.density).toInt()
                for (id in listOf(R.id.cycleDurationDecrease, R.id.cycleDurationIncrease)) {
                    val button = row.findViewById<View>(id)
                    assertTrue("$key: buttons retain a 48dp touch target", button.width >= minimum && button.height >= minimum)
                    assertFalse(button.contentDescription.isNullOrBlank())
                }
                row.findViewById<View>(R.id.cycleDurationDecrease).performClick()
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                assertValue(activity, key, start - 1)
                val summary = row(activity, key).findViewById<TextView>(android.R.id.summary).text.toString()
                assertNotEquals("$key: displayed summary follows the button", originalSummary, summary)
                if (key == "brightness") assertEquals(0.59f, activity.window.attributes.screenBrightness, 0.001f)
                row(activity, key).findViewById<View>(R.id.cycleDurationIncrease).performClick()
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                assertValue(activity, key, start)
                assertEquals(originalSummary, row(activity, key).findViewById<TextView>(android.R.id.summary).text.toString())
                row(activity, key).findViewById<View>(R.id.cycleDurationIncrease).performClick()
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { assertValue(it, key, start + 1) }
        }
        scenario.recreate()
        for ((key, start) in initial) {
            showRow(scenario, key)
            scenario.onActivity { assertValue(it, key, start + 1) }
        }
    }

    @Test fun limitsAndRejectedChangesKeepButtonsAndPersistedValuesConsistent() = withSettings { scenario ->
        for (key in initial.keys) {
            showRow(scenario, key)
            scenario.onActivity { preference(it, key).value = preference(it, key).min + 1 }
            instrumentation.waitForIdleSync()
            scenario.onActivity { row(it, key).findViewById<View>(R.id.cycleDurationDecrease).performClick() }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val preference = preference(activity, key)
                assertValue(activity, key, preference.min)
                assertFalse(row(activity, key).findViewById<View>(R.id.cycleDurationDecrease).isEnabled)
                assertTrue(row(activity, key).findViewById<View>(R.id.cycleDurationIncrease).isEnabled)
                preference.value = preference.max - 1
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { row(it, key).findViewById<View>(R.id.cycleDurationIncrease).performClick() }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                val preference = preference(activity, key)
                assertValue(activity, key, preference.max)
                assertFalse(row(activity, key).findViewById<View>(R.id.cycleDurationIncrease).isEnabled)
                assertTrue(row(activity, key).findViewById<View>(R.id.cycleDurationDecrease).isEnabled)
                val originalListener = preference.onPreferenceChangeListener
                var callbacks = 0
                try {
                    preference.setOnPreferenceChangeListener { _, _ -> callbacks++; false }
                    row(activity, key).findViewById<View>(R.id.cycleDurationDecrease).performClick()
                    assertEquals("$key: button consults the preference listener once", 1, callbacks)
                    assertValue(activity, key, preference.max)
                } finally {
                    preference.onPreferenceChangeListener = originalListener
                }
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                assertFalse(row(activity, key).findViewById<View>(R.id.cycleDurationIncrease).isEnabled)
                row(activity, key).findViewById<View>(R.id.cycleDurationDecrease).performClick()
            }
            instrumentation.waitForIdleSync()
            scenario.onActivity { activity ->
                assertValue(activity, key, preference(activity, key).max - 1)
                assertTrue(row(activity, key).findViewById<View>(R.id.cycleDurationIncrease).isEnabled)
            }
        }
    }

    private fun assertValue(activity: SettingsActivity, key: String, expected: Int) {
        val preference = preference(activity, key)
        assertEquals("$key: preference", expected, preference.value)
        assertEquals("$key: persisted value", expected, prefs.getInt(key, -1))
        assertEquals("$key: slider", expected - preference.min,
            row(activity, key).findViewById<SeekBar>(androidx.preference.R.id.seekbar).progress)
    }

    private fun fragment(activity: SettingsActivity) =
        activity.supportFragmentManager.findFragmentById(android.R.id.content) as SettingsFragment

    private fun preference(activity: SettingsActivity, key: String) = fragment(activity).findPreference<SeekBarPreference>(key)!!

    private fun row(activity: SettingsActivity, key: String): View {
        val fragment = fragment(activity)
        val position = (fragment.listView.adapter as PreferenceGroupAdapter).getPreferenceAdapterPosition(preference(activity, key))
        return fragment.listView.findViewHolderForAdapterPosition(position)!!.itemView
    }

    private fun showRow(scenario: ActivityScenario<SettingsActivity>, key: String) {
        scenario.onActivity { fragment(it).scrollToPreference(key) }
        val deadline = SystemClock.uptimeMillis() + 10_000
        while (SystemClock.uptimeMillis() < deadline) {
            instrumentation.waitForIdleSync()
            var ready = false
            scenario.onActivity { activity ->
                val fragment = fragment(activity)
                val list = fragment.listView
                val position = (list.adapter as PreferenceGroupAdapter).getPreferenceAdapterPosition(preference(activity, key))
                val row = list.findViewHolderForAdapterPosition(position)?.itemView
                // RecyclerView can return an attached/cached holder before scrollToPreference
                // has brought it into the viewport. Wait for the actual controls, not isShown.
                ready = list.scrollState == RecyclerView.SCROLL_STATE_IDLE &&
                    !list.isLayoutRequested && !list.hasPendingAdapterUpdates() &&
                    row != null && listOf(R.id.cycleDurationDecrease, R.id.cycleDurationIncrease).all { id ->
                        row.findViewById<View>(id)?.let { button ->
                            val visible = Rect()
                            button.width > 0 && button.height > 0 &&
                                button.getGlobalVisibleRect(visible) &&
                                visible.width() == button.width && visible.height() == button.height
                        } == true
                    }
            }
            if (ready) return
            SystemClock.sleep(25)
        }
        fail("Settings row did not become ready: $key")
    }

    private fun capture(name: String) {
        val bitmap = instrumentation.uiAutomation.takeScreenshot() ?: return
        val dir = File(instrumentation.targetContext.getExternalFilesDir(null), "settings-stepper").apply { mkdirs() }
        File(dir, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
    }

    private fun withSettings(block: (ActivityScenario<SettingsActivity>) -> Unit) {
        val saved = initial.keys.associateWith { prefs.all[it] }
        try {
            prefs.edit().apply { initial.forEach { (key, value) -> putInt(key, value) } }.commit()
            ActivityScenario.launch(SettingsActivity::class.java).use(block)
        } finally {
            prefs.edit().apply {
                saved.forEach { (key, value) -> if (value is Int) putInt(key, value) else remove(key) }
            }.commit()
        }
    }
}
