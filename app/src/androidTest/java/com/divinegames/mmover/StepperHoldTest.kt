package com.divinegames.mmover

import android.graphics.Rect
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.SeekBar
import androidx.appcompat.app.AlertDialog
import androidx.lifecycle.Lifecycle
import androidx.preference.PreferenceGroupAdapter
import androidx.preference.PreferenceManager
import androidx.preference.SeekBarPreference
import androidx.recyclerview.widget.RecyclerView
import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.action.ViewActions.scrollTo
import androidx.test.espresso.matcher.ViewMatchers.isDescendantOfA
import androidx.test.espresso.matcher.ViewMatchers.withId
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.hamcrest.Matchers.allOf
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.atomic.AtomicInteger

/** Real pointer gestures through Settings/quick-editor hosts, without opening Main or advertising. */
@RunWith(AndroidJUnit4::class)
class StepperHoldTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val prefs get() = PreferenceManager.getDefaultSharedPreferences(instrumentation.targetContext)

    @Before fun configureTheme() = applyPortingTestTheme()

    @Test fun settingsHoldSurvivesRebindingAppliesBrightnessAndStopsOnReleaseOrMoveOut() = withSettings { scenario, activity ->
        showBrightness(activity)
        tap(onMain { settingsButton(activity, R.id.cycleDurationIncrease) })
        await("A short tap increments exactly once") { brightness(activity) == 51 }
        tap(onMain { settingsButton(activity, R.id.cycleDurationDecrease) })
        await("A short tap decrements exactly once") { brightness(activity) == 50 }

        val valueAtUp = AtomicInteger(-1)
        val plus = onMain {
            settingsButton(activity, R.id.cycleDurationIncrease).also { button ->
                // Observe UP before the real button consumes it, avoiding a race between
                // sampling the current value and the next scheduled repeat.
                button.setOnTouchListener { _, event ->
                    if (event.actionMasked == MotionEvent.ACTION_UP) valueAtUp.set(prefs.getInt("brightness", -1))
                    false
                }
            }
        }
        Gesture(plus).use { gesture ->
            await("Holding + must survive preference row rebinding and repeat several times") {
                val current = brightness(activity)
                assertEquals(current / 100f, activity.window.attributes.screenBrightness, 0.001f)
                current >= 54
            }
            gesture.up()
            assertTrue("The real UP reached the held button", valueAtUp.get() >= 54)
            assertStable("Releasing a hold must not add a tap or leave repeats scheduled", valueAtUp.get()) {
                brightness(activity)
            }
        }
        val start = onMain { brightness(activity) }
        Gesture(onMain { settingsButton(activity, R.id.cycleDurationDecrease) }).use { gesture ->
            await("Holding - must repeat and update window brightness") {
                val current = brightness(activity)
                assertEquals(current / 100f, activity.window.attributes.screenBrightness, 0.001f)
                current <= start - 4
            }
            gesture.moveOutside()
            val stopped = onMain { brightness(activity) }
            assertStable("Moving outside the button cancels the repeat", stopped) { brightness(activity) }
            gesture.up()
            assertStable("UP outside must not change the value", stopped) { brightness(activity) }
        }
        // Keep the scenario parameter in the test's explicit host lifetime.
        assertEquals(Lifecycle.State.RESUMED, scenario.state)
    }

    @Test fun leavingSettingsWhileHoldingStopsChangesAndReturningDoesNotResumeThem() = withSettings { scenario, activity ->
        showBrightness(activity)
        Gesture(onMain { settingsButton(activity, R.id.cycleDurationIncrease) }).use {
            await("Settings hold starts before leaving the screen") { brightness(activity) >= 53 }
            scenario.moveToState(Lifecycle.State.CREATED)
            val stopped = prefs.getInt("brightness", -1)
            assertStable("A stopped screen must not keep modifying its preference", stopped) {
                prefs.getInt("brightness", -1)
            }
            scenario.moveToState(Lifecycle.State.RESUMED)
            assertStable("Returning to Settings must not resume the old hold", stopped) { brightness(activity) }
        }
    }

    @Test fun quickEditorHoldStopsAtLimitAndOnlyApplyPersistsTheDraft() = withSettings { _, activity ->
        openQuickPause(activity)
        onMain {
            quickDialog(activity).findViewById<View>(R.id.cyclePauseFifteenMinutes)!!.performClick()
            repeat(2) { quickButton(activity, R.id.cycleDurationDecrease).performClick() }
            assertEquals(178, quickPause(activity))
        }
        Gesture(onMain { quickButton(activity, R.id.cycleDurationIncrease) }).use { gesture ->
            await("Quick-editor hold reaches the pause maximum") { quickPause(activity) == 180 }
            onMain {
                assertFalse(quickButton(activity, R.id.cycleDurationIncrease).isEnabled)
                assertEquals("Repeated draft changes are not persisted", 36, prefs.getInt("pause_duration", -1))
            }
            assertStable("A disabled maximum must stop repeats", 180) { quickPause(activity) }
            gesture.up()
        }
        onMain { quickDialog(activity).findViewById<View>(R.id.cycleCancel)!!.performClick() }
        assertEquals("Cancel discards the held-button draft", 36, prefs.getInt("pause_duration", -1))

        openQuickPause(activity)
        Gesture(onMain { quickButton(activity, R.id.cycleDurationDecrease) }).use { gesture ->
            await("Holding - changes the new draft several times") { quickPause(activity) <= 32 }
            gesture.up()
        }
        val draft = onMain { quickPause(activity) }
        assertStable("Released quick-editor hold stops changing the draft", draft) { quickPause(activity) }
        onMain {
            assertEquals(36, prefs.getInt("pause_duration", -1))
            quickDialog(activity).findViewById<View>(R.id.cycleApply)!!.performClick()
        }
        assertEquals("Apply persists exactly the final held-button draft", draft, prefs.getInt("pause_duration", -1))
    }

    private fun fragment(activity: SettingsActivity) =
        activity.supportFragmentManager.findFragmentById(android.R.id.content) as SettingsFragment

    private fun brightness(activity: SettingsActivity): Int {
        val value = fragment(activity).findPreference<SeekBarPreference>("brightness")!!.value
        assertEquals("The visible preference and persisted brightness agree", value, prefs.getInt("brightness", -1))
        return value
    }

    private fun settingsButton(activity: SettingsActivity, id: Int): View {
        val fragment = fragment(activity)
        val preference = fragment.findPreference<SeekBarPreference>("brightness")!!
        val position = (fragment.listView.adapter as PreferenceGroupAdapter).getPreferenceAdapterPosition(preference)
        return fragment.listView.findViewHolderForAdapterPosition(position)!!.itemView.findViewById(id)
    }

    private fun showBrightness(activity: SettingsActivity) {
        onMain { fragment(activity).scrollToPreference("brightness") }
        await("Brightness buttons are completely visible") {
            val list = fragment(activity).listView
            val preference = fragment(activity).findPreference<SeekBarPreference>("brightness")!!
            val position = (list.adapter as PreferenceGroupAdapter).getPreferenceAdapterPosition(preference)
            val row = list.findViewHolderForAdapterPosition(position)?.itemView
            activity.hasWindowFocus() && list.scrollState == RecyclerView.SCROLL_STATE_IDLE &&
                !list.isLayoutRequested && !list.hasPendingAdapterUpdates() && row != null &&
                listOf(R.id.cycleDurationDecrease, R.id.cycleDurationIncrease).all { id -> fullyVisible(row.findViewById(id)) }
        }
    }

    private fun quickDialog(activity: SettingsActivity) =
        (activity.supportFragmentManager.findFragmentByTag(CycleSettingsDialogFragment.TAG) as CycleSettingsDialogFragment).dialog as AlertDialog

    private fun quickButton(activity: SettingsActivity, id: Int): View =
        quickDialog(activity).findViewById<View>(R.id.cyclePauseRow)!!.findViewById(id)

    private fun quickPause(activity: SettingsActivity): Int =
        quickDialog(activity).findViewById<View>(R.id.cyclePauseRow)!!
            .findViewById<SeekBar>(androidx.preference.R.id.seekbar).progress

    private fun openQuickPause(activity: SettingsActivity) {
        onMain { CycleSettingsDialogFragment.newInstance().showNow(activity.supportFragmentManager, CycleSettingsDialogFragment.TAG) }
        await("Quick dialog has focus") { quickDialog(activity).window?.decorView?.hasWindowFocus() == true }
        // Only wait for Espresso idle before a gesture; a held button intentionally posts callbacks.
        onView(allOf(withId(R.id.cycleDurationIncrease), isDescendantOfA(withId(R.id.cyclePauseRow)))).perform(scrollTo())
        await("Quick-editor pause buttons are completely visible") {
            fullyVisible(quickButton(activity, R.id.cycleDurationDecrease)) && fullyVisible(quickButton(activity, R.id.cycleDurationIncrease))
        }
    }

    private fun fullyVisible(view: View): Boolean {
        val visible = Rect()
        return view.width > 0 && view.height > 0 && view.getGlobalVisibleRect(visible) &&
            visible.width() == view.width && visible.height() == view.height
    }

    private fun tap(button: View) = Gesture(button).use { it.up() }

    private inner class Gesture(button: View) : AutoCloseable {
        private val bounds = onMain {
            assertTrue("Gesture target must be completely visible", fullyVisible(button))
            // getGlobalVisibleRect is relative to the root view. A floating dialog's
            // window can be offset from the screen coordinates required by sendPointerSync.
            val position = IntArray(2)
            button.getLocationOnScreen(position)
            Rect(position[0], position[1], position[0] + button.width, position[1] + button.height)
        }
        private val down = SystemClock.uptimeMillis()
        private var x = bounds.exactCenterX()
        private val y = bounds.exactCenterY()
        private var ended = false

        init { send(MotionEvent.ACTION_DOWN) }
        fun up() { if (!ended) { send(MotionEvent.ACTION_UP); ended = true } }
        fun moveOutside() {
            val slop = ViewConfiguration.get(instrumentation.targetContext).scaledTouchSlop
            x = bounds.left - slop * 2f - 8f
            send(MotionEvent.ACTION_MOVE)
        }
        override fun close() { if (!ended) { send(MotionEvent.ACTION_CANCEL); ended = true } }
        private fun send(action: Int) {
            val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, y, 0)
            event.source = InputDevice.SOURCE_TOUCHSCREEN
            try { instrumentation.sendPointerSync(event) } finally { event.recycle() }
        }
    }

    private fun await(message: String, condition: () -> Boolean) {
        val deadline = SystemClock.uptimeMillis() + 5_000
        while (SystemClock.uptimeMillis() < deadline) {
            if (onMain(condition)) return
            SystemClock.sleep(25)
        }
        fail(message)
    }

    private fun assertStable(message: String, expected: Int, value: () -> Int) {
        // More than two normal repeat intervals, without depending on the exact repeat rate.
        val deadline = SystemClock.uptimeMillis() + 400
        do {
            assertEquals(message, expected, onMain(value))
            SystemClock.sleep(25)
        } while (SystemClock.uptimeMillis() < deadline)
    }

    private fun <T> onMain(block: () -> T): T {
        // Propagate assertion failures to the test thread, rather than crashing the host Activity.
        var result: Result<T>? = null
        instrumentation.runOnMainSync { result = runCatching(block) }
        return checkNotNull(result).getOrThrow()
    }

    private fun withSettings(block: (ActivityScenario<SettingsActivity>, SettingsActivity) -> Unit) {
        val initial = mapOf("brightness" to 50, "active_duration" to 10, "pause_duration" to 36)
        val saved = initial.keys.associateWith { prefs.all[it] }
        try {
            prefs.edit().apply { initial.forEach { (key, value) -> putInt(key, value) } }.commit()
            ActivityScenario.launch(SettingsActivity::class.java).use { scenario ->
                lateinit var activity: SettingsActivity
                scenario.onActivity { activity = it }
                block(scenario, activity)
            }
        } finally {
            prefs.edit().apply { saved.forEach { (key, value) -> if (value is Int) putInt(key, value) else remove(key) } }.commit()
        }
    }
}
