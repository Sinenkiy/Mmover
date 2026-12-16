package com.divinegames.mmover

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.os.SystemClock
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import androidx.appcompat.app.AlertDialog
import androidx.lifecycle.Lifecycle
import androidx.preference.PreferenceManager
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.time.LocalDate

/** Opt-in: real Yandex SDK with debug demo IDs, never production ads. */
class TimerRewardPlaybackTest {
    @Test fun completedDemoUnlocksOnlyTimerAndDoesNotResumeMovement() {
        assumeTrue(BuildConfig.DEBUG && InstrumentationRegistry.getArguments().getString("livePlayback") == "true")
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val prefs = PreferenceManager.getDefaultSharedPreferences(context)
        val reviewPrefs = context.getSharedPreferences("review_prompt", Context.MODE_PRIVATE)
        val saved = prefs.all.toMap()
        val savedReview = reviewPrefs.all.toMap()
        val dir = File(context.getExternalFilesDir(null), "timer-access").apply { mkdirs() }
        prefs.edit().putInt(SessionTimerController.PREFERENCE, 0)
            .putString(PreferenceRewardAccessStore.TIMER_DATE, "").putBoolean(PreferenceRewardAccessStore.TIMER_ENABLED, false)
            .putString("last_stealth_activation_date", "").putBoolean("stealth_mode_enabled", false)
            .putBoolean("never_show_rating", true).putBoolean("vibration_enabled", false).commit()
        try {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                lateinit var main: MainActivity
                var ready = false
                val deadline = SystemClock.elapsedRealtime() + 90_000
                while (!ready && SystemClock.elapsedRealtime() < deadline) {
                    scenario.onFrameActivity {
                        main = it
                        ready = it.adsController.rewardedState == RewardedAdState.READY && it.findViewById<View>(R.id.timerButton).isEnabled
                    }
                    if (!ready) SystemClock.sleep(100)
                }
                assertTrue("Yandex demo rewarded ad loaded", ready)
                scenario.onFrameActivity { it.findViewById<View>(R.id.timerButton).performClick() }
                waitFor(10_000) {
                    var focused = false
                    instrumentation.runOnMainSync { focused = timerDialog(main)?.window?.decorView?.hasWindowFocus() == true }
                    focused
                }
                scenario.onFrameActivity {
                    timerDialog(it)!!.findViewById<View>(R.id.timerPreset15)!!.performClick()
                    timerDialog(it)!!.findViewById<View>(R.id.timerApply)!!.performClick()
                }
                waitFor(10_000) {
                    var focused = false
                    instrumentation.runOnMainSync { focused = rewardDialog(main)?.window?.decorView?.hasWindowFocus() == true }
                    focused
                }
                scenario.onFrameActivity {
                    val watch = rewardDialog(it)!!.findViewById<android.widget.Button>(R.id.rewardWatch)!!
                    assertTrue(watch.isEnabled)
                    watch.performClick()
                }
                var nextSnapshot = 0L
                waitFor(120_000) {
                    if (SystemClock.elapsedRealtime() >= nextSnapshot) {
                        nextSnapshot = SystemClock.elapsedRealtime() + 10_000
                        var state = ""
                        instrumentation.runOnMainSync {
                            state = "date=${LocalDate.now()}, lifecycle=${main.lifecycle.currentState}, destroyed=${main.isDestroyed}, " +
                                "fullscreen=${main.adsController.isFullscreenShowing}, access=${main.canUseSessionTimer()}, timer=${main.sessionTimer.state}"
                        }
                        File(dir, "demo-progress.txt").appendText(state + "\n" + prefs.all.filterKeys { "timer" in it || "stealth" in it } + "\n")
                        instrumentation.uiAutomation.takeScreenshot()?.let { bitmap ->
                            File(dir,"demo-progress.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG,100,it) }
                            bitmap.recycle()
                        }
                    }
                    prefs.getString(PreferenceRewardAccessStore.TIMER_DATE, "") == LocalDate.now().toString() &&
                        prefs.getInt(SessionTimerController.PREFERENCE, 0) == 15
                }
                assertTrue(prefs.getBoolean(PreferenceRewardAccessStore.TIMER_ENABLED, false))
                assertEquals(15, prefs.getInt(SessionTimerController.PREFERENCE, 0))
                assertFalse(prefs.getBoolean("stealth_mode_enabled", false))
                assertEquals("", prefs.getString("last_stealth_activation_date", ""))
                instrumentation.uiAutomation.takeScreenshot()?.let { bitmap ->
                    File(dir,"demo-reward-earned.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG,100,it) }
                    bitmap.recycle()
                }
                val closeDeadline = SystemClock.elapsedRealtime() + 60_000
                var returned = false
                while (!returned && SystemClock.elapsedRealtime() < closeDeadline) {
                    instrumentation.runOnMainSync {
                        returned = main.lifecycle.currentState == Lifecycle.State.RESUMED &&
                            !main.adsController.isFullscreenShowing && main.window.decorView.hasWindowFocus()
                    }
                    if (!returned) {
                        if (!DemoAdControls.closeEarnedDemo())
                            clickClose(instrumentation.uiAutomation.rootInActiveWindow)
                        SystemClock.sleep(750)
                    }
                }
                assertTrue("Return to Main after closing the demo", returned)
                scenario.onFrameActivity {
                    assertTrue(it.canUseSessionTimer())
                    assertFalse(it.sessionTimer.state.sessionRunning)
                    assertEquals(15, it.sessionTimer.state.minutes)
                    assertFalse(it.findViewById<androidx.appcompat.widget.SwitchCompat>(R.id.modeSwitch).isChecked)
                    it.findViewById<View>(R.id.playPauseButton).performClick()
                    assertEquals(SessionTimerController.Phase.RUNNING, it.sessionTimer.state.phase)
                    it.findViewById<View>(R.id.playPauseButton).performClick()
                }
            }
        } finally { restore(prefs,saved); restore(reviewPrefs,savedReview) }
    }

    private fun timerDialog(activity: MainActivity) =
        (activity.supportFragmentManager.findFragmentByTag(SessionTimerDialogFragment.TAG) as? SessionTimerDialogFragment)?.dialog as? AlertDialog
    private fun rewardDialog(activity: MainActivity): AlertDialog? {
        val wrapper = MainActivity::class.java.getDeclaredField("timerRewardDialog").apply { isAccessible = true }.get(activity) ?: return null
        return wrapper.javaClass.getDeclaredField("dialog").apply { isAccessible = true }.get(wrapper) as AlertDialog
    }
    private fun waitFor(timeout: Long, condition: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + timeout
        while (!condition() && SystemClock.elapsedRealtime() < deadline) SystemClock.sleep(100)
        assertTrue("Demo state reached before timeout",condition())
    }
    private fun clickClose(node: AccessibilityNodeInfo?): Boolean {
        if (node == null) return false
        val labels = listOfNotNull(node.text, node.contentDescription).map { it.toString().trim() }
        val closeLabel = Regex("(?i)^(close|close ad|закрыть|закрыть рекламу|schließen|fermer)$").let { pattern -> labels.any(pattern::matches) }
        val closeId = node.viewIdResourceName?.substringAfter(":id/") in listOf("close","close_button","closeButton","ad_close")
        if ((closeLabel || closeId) && node.isVisibleToUser && node.isClickable && node.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
        return (0 until node.childCount).any { clickClose(node.getChild(it)) }
    }
    private fun restore(prefs: SharedPreferences, values: Map<String,*>) {
        val editor = prefs.edit().clear()
        values.forEach { (key,value) -> when (value) {
            is String -> editor.putString(key,value)
            is Boolean -> editor.putBoolean(key,value)
            is Int -> editor.putInt(key,value)
            is Long -> editor.putLong(key,value)
            is Float -> editor.putFloat(key,value)
            is Set<*> -> editor.putStringSet(key,value.filterIsInstance<String>().toSet())
        } }
        editor.commit()
    }
}
