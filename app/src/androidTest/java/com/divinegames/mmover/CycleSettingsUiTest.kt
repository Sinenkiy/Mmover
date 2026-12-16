package com.divinegames.mmover

import android.graphics.Rect
import android.os.SystemClock
import android.util.TypedValue
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.view.View
import android.widget.SeekBar
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.preference.PreferenceManager
import androidx.preference.SeekBarPreference
import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.action.ViewActions.click
import androidx.test.espresso.action.ViewActions.scrollTo
import androidx.test.espresso.assertion.ViewAssertions.matches
import androidx.test.espresso.matcher.ViewMatchers.isCompletelyDisplayed
import androidx.test.espresso.matcher.ViewMatchers.withId
import androidx.test.platform.app.InstrumentationRegistry
import com.google.android.material.chip.Chip
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import org.junit.Assert.*
import org.junit.Test

/** The Settings host avoids advertising/network while testing the shared editor. */
class CycleSettingsUiTest {
    @org.junit.Before fun configureTheme() = applyPortingTestTheme()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val prefs get() = PreferenceManager.getDefaultSharedPreferences(instrumentation.targetContext)

    @Test fun draftCancelAndApplyUseTheSamePersistedValuesAsSettings() = withSettings { scenario ->
        open(scenario)
        scenario.onActivity { activity ->
            val dialog = dialog(activity)
            slider(dialog, R.id.cycleMovementRow).progress = 16 // Stored value 17, offset by min=1.
            slider(dialog, R.id.cyclePauseRow).progress = 24 // Stored steps, 120 seconds.
            assertEquals(10, prefs.getInt("active_duration", -1))
            assertEquals(36, prefs.getInt("pause_duration", -1))
            dialog.findViewById<View>(R.id.cycleCancel)!!.performClick()
        }
        instrumentation.waitForIdleSync()
        assertEquals(10, prefs.getInt("active_duration", -1))
        assertEquals(36, prefs.getInt("pause_duration", -1))

        open(scenario)
        scenario.onActivity { activity ->
            val dialog = dialog(activity)
            slider(dialog, R.id.cycleMovementRow).progress = 16
            slider(dialog, R.id.cyclePauseRow).progress = 24
            dialog.findViewById<View>(R.id.cycleApply)!!.performClick()
        }
        assertEquals(17, prefs.getInt("active_duration", -1))
        assertEquals(24, prefs.getInt("pause_duration", -1))
        scenario.recreate()
        scenario.onActivity { activity ->
            val settings = activity.supportFragmentManager.findFragmentById(android.R.id.content) as SettingsFragment
            for (setting in CycleDurationSetting.entries) {
                val preference = settings.findPreference<SeekBarPreference>(setting.preferenceKey)!!
                assertEquals(prefs.getInt(setting.preferenceKey, -1), preference.value)
                assertEquals(setting.minimum, preference.min)
                assertEquals(setting.maximum, preference.max)
                assertEquals(CycleDurationUi.format(activity, setting, preference.value), preference.summary.toString())
            }
        }
    }

    @Test fun recreationKeepsDraftWithoutSavingAndActionsStayVisible() = withSettings { scenario ->
        open(scenario)
        scenario.onActivity { activity ->
            slider(dialog(activity), R.id.cycleMovementRow).progress = 3
            slider(dialog(activity), R.id.cyclePauseRow).progress = 0
        }
        scenario.recreate()
        awaitDialog(scenario)
        scenario.onActivity { activity ->
            val dialog = dialog(activity)
            assertEquals(3, slider(dialog, R.id.cycleMovementRow).progress)
            assertEquals(0, slider(dialog, R.id.cyclePauseRow).progress)
            assertEquals(10, prefs.getInt("active_duration", -1))
            assertEquals(36, prefs.getInt("pause_duration", -1))
            for (id in listOf(R.id.cycleApply, R.id.cycleCancel)) {
                val action = dialog.findViewById<TextView>(id)!!
                val visible = Rect()
                assertTrue(action.getGlobalVisibleRect(visible))
                assertEquals(action.height, visible.height())
                assertEquals(action.width, visible.width())
                assertTrue(action.height >= (48 * activity.resources.displayMetrics.density).toInt())
                assertFalse(action.layout?.let { layout ->
                    (0 until layout.lineCount).any { layout.getEllipsisCount(it) > 0 }
                } ?: true)
            }
            dialog.cancel()
        }
        assertEquals(10, prefs.getInt("active_duration", -1))
        assertEquals(36, prefs.getInt("pause_duration", -1))
    }

    @Test fun savingAfterRecreationKeepsIndependentDurationDrafts() = withSettings { scenario ->
        open(scenario)
        scenario.onActivity { activity ->
            slider(dialog(activity), R.id.cycleMovementRow).progress = 16
            slider(dialog(activity), R.id.cyclePauseRow).progress = 24
        }
        scenario.recreate()
        awaitDialog(scenario)
        scenario.onActivity { activity ->
            val dialog = dialog(activity)
            assertEquals(16, slider(dialog, R.id.cycleMovementRow).progress)
            assertEquals(24, slider(dialog, R.id.cyclePauseRow).progress)
            dialog.findViewById<View>(R.id.cycleApply)!!.performClick()
        }
        assertEquals(17, prefs.getInt("active_duration", -1))
        assertEquals(24, prefs.getInt("pause_duration", -1))
    }

    @Test fun steppersRespectBoundsAndPausePresetsTrackTheDraft() = withSettings { scenario ->
        open(scenario)
        scenario.onActivity { activity ->
            val dialog = dialog(activity)
            val movement = dialog.findViewById<View>(R.id.cycleMovementRow)!!
            val pause = dialog.findViewById<View>(R.id.cyclePauseRow)!!
            val minus = movement.findViewById<View>(R.id.cycleDurationDecrease)
            val plus = movement.findViewById<View>(R.id.cycleDurationIncrease)
            repeat(25) { minus.performClick() }
            assertEquals(0, slider(dialog, R.id.cycleMovementRow).progress)
            assertFalse(minus.isEnabled)
            repeat(25) { plus.performClick() }
            assertEquals(19, slider(dialog, R.id.cycleMovementRow).progress)
            assertFalse(plus.isEnabled)
            minus.performClick()
            assertEquals(18, slider(dialog, R.id.cycleMovementRow).progress)

            val pauseSlider = slider(dialog, R.id.cyclePauseRow)
            val presetIds = listOf(R.id.cyclePauseNone, R.id.cyclePauseFiveSeconds,
                R.id.cyclePauseThreeMinutes, R.id.cyclePauseFifteenMinutes)
            for ((id, value) in presetIds.zip(listOf(0, 1, 36, 180))) {
                val chip = pause.findViewById<Chip>(id)
                chip.performClick()
                assertEquals(value, pauseSlider.progress)
                assertTrue(chip.isChecked)
                chip.performClick()
                assertTrue("Tapping an already selected preset keeps it selected", chip.isChecked)
            }
            assertFalse(pause.findViewById<View>(R.id.cycleDurationIncrease).isEnabled)
            pause.findViewById<Chip>(R.id.cyclePauseThreeMinutes).performClick()
            pause.findViewById<View>(R.id.cycleDurationDecrease).performClick()
            assertEquals(35, pauseSlider.progress)
            assertTrue("A custom duration has no selected preset",
                presetIds.none { pause.findViewById<Chip>(it).isChecked })
            pause.findViewById<View>(R.id.cycleDurationIncrease).performClick()
            assertEquals(36, pauseSlider.progress)
            assertTrue(pause.findViewById<Chip>(R.id.cyclePauseThreeMinutes).isChecked)
            assertEquals(10, prefs.getInt("active_duration", -1))
            assertEquals(36, prefs.getInt("pause_duration", -1))
            for (row in listOf(movement, pause)) {
                for (id in listOf(R.id.cycleDurationDecrease, R.id.cycleDurationIncrease)) {
                    val button = row.findViewById<TextView>(id)
                    assertFalse("Icon-only buttons have no text scrollbars at large font sizes", button.isVerticalScrollBarEnabled)
                    val minimum = (48 * activity.resources.displayMetrics.density).toInt()
                    assertTrue(button.width >= minimum && button.height >= minimum)
                    assertTrue(button.contentDescription.isNotBlank())
                }
            }
        }
        scenario.recreate()
        awaitDialog(scenario)
        scenario.onActivity { activity ->
            val dialog = dialog(activity)
            assertEquals(18, slider(dialog, R.id.cycleMovementRow).progress)
            assertTrue(dialog.findViewById<Chip>(R.id.cyclePauseThreeMinutes)!!.isChecked)
            dialog.findViewById<View>(R.id.cycleApply)!!.performClick()
        }
        assertEquals(19, prefs.getInt("active_duration", -1))
        assertEquals(36, prefs.getInt("pause_duration", -1))
    }

    @Test fun quickSlidersUseSettingsPaletteWhenOpenedFromMainTheme() = withSettings { scenario ->
        scenario.onActivity { activity ->
            // Reproduce the Main host's theme without starting advertising or changing settings.
            val mainContext = ContextThemeWrapper(activity, R.style.Theme_MMover)
            val builder = MaterialAlertDialogBuilder(mainContext, R.style.ThemeOverlay_MouseMover_RewardDialog)
            val content = LayoutInflater.from(builder.context).inflate(R.layout.dialog_cycle_settings, null)
            val expected = TypedValue().also {
                assertTrue(activity.theme.resolveAttribute(androidx.appcompat.R.attr.colorControlActivated, it, true))
            }.data
            for (id in listOf(R.id.cycleMovementRow, R.id.cyclePauseRow)) {
                val seekBar = content.findViewById<View>(id)
                    .findViewById<SeekBar>(androidx.preference.R.id.seekbar)
                val actual = TypedValue().also {
                    assertTrue(seekBar.context.theme.resolveAttribute(androidx.appcompat.R.attr.colorControlActivated, it, true))
                }.data
                assertEquals("Quick editor and Settings must use the same slider accent", expected, actual)
            }
        }
    }

    @Test fun lastPausePresetCanBeScrolledToAndChosenWithActionsStillVisible() = withSettings { scenario ->
        open(scenario)
        onView(withId(R.id.cyclePauseFifteenMinutes)).perform(scrollTo(), click())
        onView(withId(R.id.cyclePauseFifteenMinutes)).check(matches(isCompletelyDisplayed()))
        onView(withId(R.id.cycleApply)).check(matches(isCompletelyDisplayed()))
        onView(withId(R.id.cycleCancel)).check(matches(isCompletelyDisplayed()))
        scenario.onActivity { activity ->
            val current = dialog(activity)
            assertEquals(180, slider(current, R.id.cyclePauseRow).progress)
            assertTrue(current.findViewById<Chip>(R.id.cyclePauseFifteenMinutes)!!.isChecked)
            assertEquals(36, prefs.getInt("pause_duration", -1))
            current.findViewById<View>(R.id.cycleCancel)!!.performClick()
        }
        assertEquals(36, prefs.getInt("pause_duration", -1))
    }

    private fun open(scenario: ActivityScenario<SettingsActivity>) {
        scenario.onActivity { CycleSettingsDialogFragment.newInstance().showNow(it.supportFragmentManager, CycleSettingsDialogFragment.TAG) }
        awaitDialog(scenario)
    }

    private fun awaitDialog(scenario: ActivityScenario<SettingsActivity>) {
        val deadline = SystemClock.uptimeMillis() + 5_000
        while (SystemClock.uptimeMillis() < deadline) {
            var ready = false
            scenario.onActivity {
                val current = it.supportFragmentManager.findFragmentByTag(CycleSettingsDialogFragment.TAG) as? CycleSettingsDialogFragment
                ready = current?.dialog?.findViewById<View>(R.id.cycleApply)?.let { button -> button.isShown && button.width > 0 } == true
            }
            if (ready) {
                scenario.onActivity { activity ->
                    val root = dialog(activity).window!!.decorView
                    val image = android.graphics.Bitmap.createBitmap(root.width, root.height, android.graphics.Bitmap.Config.ARGB_8888)
                    root.draw(android.graphics.Canvas(image))
                    val dir = java.io.File(activity.getExternalFilesDir(null), "cycle-ux").apply { mkdirs() }
                    java.io.File(dir, "editor.png").outputStream().use { image.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
                    image.recycle()
                }
                return
            }
            instrumentation.waitForIdleSync()
            SystemClock.sleep(20)
        }
        fail("Cycle settings dialog did not become ready")
    }

    private fun dialog(activity: SettingsActivity) =
        (activity.supportFragmentManager.findFragmentByTag(CycleSettingsDialogFragment.TAG) as CycleSettingsDialogFragment).dialog as AlertDialog

    private fun slider(dialog: AlertDialog, rowId: Int) =
        dialog.findViewById<View>(rowId)!!.findViewById<SeekBar>(androidx.preference.R.id.seekbar)

    private fun withSettings(block: (ActivityScenario<SettingsActivity>) -> Unit) {
        val keys = listOf("active_duration", "pause_duration")
        val original = keys.associateWith { prefs.all[it] }
        try {
            prefs.edit().putInt("active_duration", 10).putInt("pause_duration", 36).commit()
            ActivityScenario.launch(SettingsActivity::class.java).use(block)
        } finally {
            val edit = prefs.edit()
            original.forEach { (key, value) -> if (value is Int) edit.putInt(key, value) else edit.remove(key) }
            edit.commit()
        }
    }
}
