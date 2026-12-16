package com.divinegames.mmover

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.SystemClock
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.NumberPicker
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.lifecycle.Lifecycle
import androidx.preference.PreferenceManager
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleCallback
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.util.Locale

class SessionTimerUiTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private val prefs get() = PreferenceManager.getDefaultSharedPreferences(context)
    private val clock = OffsetClock()

    @Test fun presetsAndCustomDurationPersistWithoutStartingMovement() = withMain(0) { scenario ->
        open(scenario)
        scenario.onFrameActivity { activity ->
            val dialog = dialog(activity)!!
            dialog.findViewById<View>(R.id.timerPreset120)!!.performClick()
            assertEquals(2, dialog.findViewById<NumberPicker>(R.id.timerHoursPicker)!!.value)
            dialog.findViewById<NumberPicker>(R.id.timerMinutesPicker)!!.value = 5
            dialog.findViewById<android.widget.Button>(R.id.timerApply)!!.performClick()
            assertEquals(125, prefs.getInt(SessionTimerController.PREFERENCE, 0))
            assertEquals(SessionTimerController.Phase.READY, activity.sessionTimer.state.phase)
            assertStopped(activity)
        }
        scenario.recreate()
        await(scenario) { it.findViewById<View>(R.id.timerButton).isEnabled }
        scenario.onFrameActivity { assertEquals(125, it.sessionTimer.state.minutes); assertStopped(it) }
    }

    @Test fun zeroDurationIsRejectedAndCancelPreservesSelection() = withMain(0) { scenario ->
        open(scenario)
        scenario.onFrameActivity { activity ->
            val dialog = dialog(activity)!!
            val picker = dialog.findViewById<NumberPicker>(R.id.timerMinutesPicker)!!
            picker.value = 1
            assertTrue(picker.accessibilityNodeProvider.performAction(View.NO_ID,
                AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD, null))
        }
        // NumberPicker scrolls to the next value over several frames, even at animator scale 0.
        await(scenario) { dialog(it)!!.findViewById<NumberPicker>(R.id.timerMinutesPicker)!!.value == 0 }
        scenario.onFrameActivity { activity ->
            val dialog = dialog(activity)!!
            val picker = dialog.findViewById<NumberPicker>(R.id.timerMinutesPicker)!!
            assertEquals(0, picker.value)
            assertFalse(dialog.findViewById<android.widget.Button>(R.id.timerApply)!!.isEnabled)
            assertEquals(View.VISIBLE, dialog.findViewById<View>(R.id.timerZeroError)!!.visibility)
            dialog.findViewById<View>(R.id.timerPreset15)!!.performClick()
            assertTrue(dialog.findViewById<android.widget.Button>(R.id.timerApply)!!.isEnabled)
            dialog.findViewById<android.widget.Button>(R.id.timerCancel)!!.performClick()
            assertEquals(SessionTimerController.Phase.OFF, activity.sessionTimer.state.phase)
            assertEquals(0, prefs.getInt(SessionTimerController.PREFERENCE, 0))
        }
    }

    @Test fun expiryDuringWaitingRestoresScreenAndDoesNotAskForReview() = withMain(1) { scenario ->
        val reviewPrefs = context.getSharedPreferences("review_prompt", Context.MODE_PRIVATE)
        val before = reviewPrefs.all.toMap()
        scenario.onFrameActivity { it.findViewById<View>(R.id.playPauseButton).performClick() }
        await(scenario) { it.findViewById<View>(R.id.centerStatusTextView).visibility == View.VISIBLE }
        scenario.onFrameActivity { assertEquals(0.02f, it.window.attributes.screenBrightness, 0.001f) }
        open(scenario)
        scenario.onFrameActivity { activity ->
            assertEquals(0.8f, activity.window.attributes.screenBrightness, 0.001f)
            clock.offset += 60_000
        }
        await(scenario) { it.sessionTimer.state.phase == SessionTimerController.Phase.FINISHED }
        scenario.onFrameActivity { activity ->
            assertStopped(activity)
            assertEquals(activity.getString(R.string.session_timer_finished), activity.findViewById<TextView>(R.id.timerStatus).text.toString())
            assertEquals(activity.getString(R.string.session_timer_completed_label),
                dialog(activity)!!.findViewById<TextView>(R.id.timerDialogStateLabel)!!.text.toString())
            dialog(activity)!!.findViewById<android.widget.Button>(R.id.timerCancel)!!.performClick()
        }
        assertEquals(before, reviewPrefs.all)
        SystemClock.sleep(1200)
        scenario.onFrameActivity { assertStopped(it) }
    }

    @Test fun timerCanBeDisabledAndEnabledWhileMovementContinues() = withMain(1) { scenario ->
        scenario.onFrameActivity { it.findViewById<View>(R.id.playPauseButton).performClick() }
        open(scenario)
        scenario.onFrameActivity { activity ->
            dialog(activity)!!.findViewById<android.widget.Button>(R.id.timerOff)!!.performClick()
        }
        await(scenario) { it.sessionTimer.state.phase == SessionTimerController.Phase.OFF }
        scenario.onFrameActivity { activity ->
            assertEquals(SessionTimerController.Phase.OFF, activity.sessionTimer.state.phase)
            assertTrue(activity.sessionTimer.state.sessionRunning)
            assertEquals(activity.getString(R.string.motion_stop), activity.findViewById<TextView>(R.id.playPauseButton).text.toString())
            clock.offset += 70_000
        }
        open(scenario)
        scenario.onFrameActivity { activity ->
            val dialog = dialog(activity)!!
            assertEquals(activity.getString(R.string.session_timer_update_hint), dialog.findViewById<TextView>(R.id.timerDialogHint)!!.text.toString())
            dialog.findViewById<View>(R.id.timerPreset30)!!.performClick()
            dialog.findViewById<android.widget.Button>(R.id.timerApply)!!.performClick()
            assertEquals(SessionTimerController.Phase.RUNNING, activity.sessionTimer.state.phase)
            assertEquals(1800, activity.sessionTimer.state.remainingSeconds)
            activity.findViewById<View>(R.id.playPauseButton).performClick()
            assertEquals(SessionTimerController.Phase.READY, activity.sessionTimer.state.phase)
        }
    }

    @Test fun backgroundAndRecreationStopCountdownAndPreserveDialogDraft() = withMain(1) { scenario ->
        scenario.onFrameActivity { it.findViewById<View>(R.id.playPauseButton).performClick() }
        scenario.moveToState(Lifecycle.State.CREATED)
        clock.offset += 90_000
        scenario.moveToState(Lifecycle.State.RESUMED)
        scenario.onFrameActivity {
            assertEquals(SessionTimerController.Phase.READY, it.sessionTimer.state.phase)
            assertEquals(60, it.sessionTimer.state.remainingSeconds)
            assertStopped(it)
        }
        open(scenario)
        scenario.onFrameActivity { dialog(it)!!.findViewById<View>(R.id.timerPreset120)!!.performClick() }
        scenario.recreate()
        await(scenario) { dialog(it)?.findViewById<NumberPicker>(R.id.timerHoursPicker)?.isShown == true }
        scenario.onFrameActivity { activity ->
            assertEquals(2, dialog(activity)!!.findViewById<NumberPicker>(R.id.timerHoursPicker)!!.value)
            assertEquals(1, activity.sessionTimer.state.minutes)
            dialog(activity)!!.findViewById<android.widget.Button>(R.id.timerCancel)!!.performClick()
            assertStopped(activity)
        }
    }

    @Test fun allLanguagesFitPanelAndScrollableDialog() {
        for (language in listOf("ru", "en", "de", "fr")) withMain(30, language) { scenario ->
            scenario.onFrameActivity { activity ->
                val panel = activity.findViewById<View>(R.id.modePanel)
                val panelRect = Rect().also(panel::getGlobalVisibleRect)
                for (id in listOf(R.id.timerButton, R.id.removeAdsButton, R.id.modeSwitch)) {
                    val control = activity.findViewById<View>(id)
                    val rect = Rect().also(control::getGlobalVisibleRect)
                    assertTrue("Visible control inside mode panel", panelRect.contains(rect))
                    assertTrue(control.height >= (48 * activity.resources.displayMetrics.density).toInt())
                    assertTrue(control.width >= (48 * activity.resources.displayMetrics.density).toInt())
                }
                assertTrue(panel.bottom < activity.findViewById<View>(R.id.controlsPanel).top)
                val status = activity.findViewById<TextView>(R.id.timerStatus)
                repeat(status.lineCount) { assertEquals(0, status.layout.getEllipsisCount(it)) }
            }
            screenshot("main-$language")
            open(scenario)
            scenario.onFrameActivity { activity ->
                val dialog = dialog(activity)!!
                assertTrue(dialog.findViewById<View>(R.id.timerDialogScroll)!!.height > 0)
                val title = dialog.findViewById<TextView>(androidx.appcompat.R.id.alertTitle)!!
                repeat(title.lineCount) { assertEquals("Full dialog title", 0, title.layout.getEllipsisCount(it)) }
            }
            screenshot("dialog-$language")
            scenario.onFrameActivity { activity ->
                val dialog = dialog(activity)!!
                val scroll = dialog.findViewById<androidx.core.widget.NestedScrollView>(R.id.timerDialogScroll)!!
                scroll.scrollTo(0, scroll.getChildAt(0).height)
            }
            await(scenario) { activity ->
                val button = dialog(activity)!!.findViewById<View>(R.id.timerCancel)!!
                val rect = Rect()
                button.getGlobalVisibleRect(rect) && rect.height() == button.height
            }
            scenario.onFrameActivity { activity ->
                val dialog = dialog(activity)!!
                for (id in listOf(R.id.timerApply, R.id.timerCancel, R.id.timerOff)) {
                    val button = dialog.findViewById<android.widget.Button>(id)!!
                    val rect = Rect()
                    assertTrue("Dialog action is visible", button.getGlobalVisibleRect(rect))
                    assertEquals(button.height, rect.height())
                    assertEquals(button.width, rect.width())
                    assertEquals("Action label is not split into pieces", 1, button.lineCount)
                    repeat(button.lineCount) { assertEquals(0, button.layout.getEllipsisCount(it)) }
                }
            }
            screenshot("dialog-bottom-$language")
        }
    }

    private fun open(scenario: ActivityScenario<MainActivity>) {
        await(scenario) { it.supportFragmentManager.findFragmentByTag(SessionTimerDialogFragment.TAG) == null &&
            it.window.decorView.hasWindowFocus() }
        scenario.onFrameActivity { it.findViewById<View>(R.id.timerButton).performClick() }
        await(scenario) { dialog(it)?.window?.decorView?.hasWindowFocus() == true &&
            (dialog(it)?.findViewById<View>(R.id.timerApply)?.height ?: 0) > 0 }
    }

    private fun dialog(activity: MainActivity) =
        (activity.supportFragmentManager.findFragmentByTag(SessionTimerDialogFragment.TAG) as? SessionTimerDialogFragment)?.dialog as? AlertDialog

    private fun assertStopped(activity: MainActivity) {
        assertEquals(activity.getString(R.string.motion_start), activity.findViewById<TextView>(R.id.playPauseButton).text.toString())
        assertEquals(View.GONE, activity.findViewById<View>(R.id.centerStatusTextView).visibility)
        assertEquals(0, activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        assertEquals(0.8f, activity.window.attributes.screenBrightness, 0.001f)
    }

    private fun withMain(minutes: Int, language: String? = null, block: (ActivityScenario<MainActivity>) -> Unit) {
        val saved = prefs.all.toMap()
        val reviewPrefs = context.getSharedPreferences("review_prompt", Context.MODE_PRIVATE)
        val savedReview = reviewPrefs.all.toMap()
        val locale = Locale.getDefault()
        prefs.edit().putString(PreferenceRewardAccessStore.TIMER_DATE, java.time.LocalDate.now().toString())
            .putBoolean(PreferenceRewardAccessStore.TIMER_ENABLED, true)
            .putInt(SessionTimerController.PREFERENCE, minutes)
            .putInt("active_duration", 1).putInt("pause_duration", 180).putInt("brightness", 80)
            .putBoolean("vibration_enabled", false).putBoolean("stealth_mode_enabled", false)
            .putString("last_stealth_activation_date", "").putBoolean("never_show_rating", true).commit()
        if (language != null) LocaleHelper.setNewLocale(context, language)
        val callback = ActivityLifecycleCallback { activity, stage ->
            if (activity is MainActivity && stage == Stage.CREATED) {
                activity.adsController.requestPolicy.changingPrivacy = true
                SessionTimerController::class.java.getDeclaredField("scheduler").apply { isAccessible = true }
                    .set(activity.sessionTimer, clock)
            }
        }
        val monitor = ActivityLifecycleMonitorRegistry.getInstance()
        monitor.addLifecycleCallback(callback)
        try {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                await(scenario) { it.findViewById<View>(R.id.timerButton).isEnabled && it.window.decorView.hasWindowFocus() }
                block(scenario)
            }
        } finally {
            monitor.removeLifecycleCallback(callback)
            restore(prefs, saved); restore(reviewPrefs, savedReview)
            Locale.setDefault(locale)
        }
    }

    private fun restore(prefs: SharedPreferences, values: Map<String, *>) {
        val editor = prefs.edit().clear()
        values.forEach { (key, value) -> when (value) {
            is String -> editor.putString(key, value)
            is Boolean -> editor.putBoolean(key, value)
            is Int -> editor.putInt(key, value)
            is Long -> editor.putLong(key, value)
            is Float -> editor.putFloat(key, value)
            is Set<*> -> editor.putStringSet(key, value.filterIsInstance<String>().toSet())
        } }
        editor.commit()
    }

    private fun await(scenario: ActivityScenario<MainActivity>, condition: (MainActivity) -> Boolean) {
        val end = SystemClock.elapsedRealtime() + 15_000
        while (SystemClock.elapsedRealtime() < end) {
            var ready = false
            scenario.onFrameActivity { ready = condition(it) }
            if (ready) return
            SystemClock.sleep(50)
        }
        fail("Timer UI state was not reached")
    }

    private fun screenshot(name: String) {
        SystemClock.sleep(400)
        val bitmap = instrumentation.uiAutomation.takeScreenshot() ?: return
        val dir = File(context.getExternalFilesDir(null), "session-timer").apply { mkdirs() }
        File(dir, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
    }

    private class OffsetClock : TaskScheduler {
        private val delegate = MainThreadScheduler()
        var offset = 0L
        override val nowMs get() = delegate.nowMs + offset
        override fun schedule(delayMs: Long, action: () -> Unit) = delegate.schedule(delayMs, action)
    }
}
