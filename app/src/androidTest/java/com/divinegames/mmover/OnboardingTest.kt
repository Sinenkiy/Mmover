package com.divinegames.mmover

import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.view.KeyEvent
import android.view.View
import android.widget.TextView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleCallback
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class OnboardingTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private val prefs get() = context.getSharedPreferences("MyPrefs", Context.MODE_PRIVATE)
    private val mainScreens = mutableListOf<MainActivity>()
    private var mainConfigurationRecreations = 0

    @Test fun unfinishedOnboardingSurvivesRecreationAndNextLaunch() = withVersion(0) {
        ActivityScenario.launch(StartActivity::class.java).use { scenario ->
            scenario.onActivity { it.findViewById<View>(R.id.startButton).performClick() }
            repeat(2) {
                scenario.recreate()
                scenario.onActivity {
                    assertEquals(it.getString(R.string.guide_progress, 2, 3),
                        it.findViewById<TextView>(R.id.pageCounter).text.toString())
                }
                assertEquals(0, prefs.getInt("lastSeenVersionCode", 0))
            }
        }
        ActivityScenario.launch(StartActivity::class.java).use { scenario ->
            scenario.onActivity {
                assertEquals(it.getString(R.string.guide_progress, 2, 3),
                    it.findViewById<TextView>(R.id.pageCounter).text.toString())
            }
        }
        instrumentation.runOnMainSync { assertTrue(mainScreens.isEmpty()) }
    }

    @Test fun forcedOnboardingSurvivesRecreationForCompletedVersion() = withVersion(BuildConfig.VERSION_CODE) {
        val intent = Intent(context, StartActivity::class.java).putExtra("forceOnboarding", true)
        ActivityScenario.launch<StartActivity>(intent).use { scenario ->
            repeat(2) {
                scenario.recreate()
                scenario.onActivity { assertNotNull(it.findViewById<View>(R.id.startButton)) }
            }
        }
        assertEquals(BuildConfig.VERSION_CODE, prefs.getInt("lastSeenVersionCode", 0))
        instrumentation.runOnMainSync { assertTrue(mainScreens.isEmpty()) }
    }

    @Test fun startCompletesOnboardingAndFollowingLaunchSkipsIt() = withVersion(0) {
        ActivityScenario.launch(StartActivity::class.java).use { scenario ->
            repeat(2) {
                scenario.onActivity { it.findViewById<View>(R.id.startButton).performClick() }
                assertEquals(0, prefs.getInt("lastSeenVersionCode", 0))
                instrumentation.runOnMainSync { assertTrue(mainScreens.isEmpty()) }
            }
            scenario.onActivity {
                assertEquals(it.getString(R.string.guide_finish),
                    it.findViewById<TextView>(R.id.startButton).text.toString())
                it.findViewById<View>(R.id.startButton).performClick()
            }
            awaitMainCount(1)
            assertEquals(BuildConfig.VERSION_CODE, prefs.getInt("lastSeenVersionCode", 0))
            instrumentation.runOnMainSync {
                assertEquals(mainScreens.last().getString(R.string.motion_start),
                    mainScreens.last().findViewById<TextView>(R.id.playPauseButton).text.toString())
            }
        }
        instrumentation.runOnMainSync { mainScreens.toList().forEach { it.finish() } }
        instrumentation.waitForIdleSync()
        ActivityScenario.launch(StartActivity::class.java).use { awaitMainCount(2) }
    }

    @Test fun updateKeepsPreviouslyCompletedGuideSkipped() = withVersion(BuildConfig.VERSION_CODE - 1) {
        prefs.edit().putInt(StartActivity.PAGE_VERSION_KEY, BuildConfig.VERSION_CODE - 1)
            .putInt(StartActivity.PAGE_KEY, 2).commit()
        ActivityScenario.launch(StartActivity::class.java).use {
            awaitMainCount(1)
        }
        assertEquals(BuildConfig.VERSION_CODE - 1, prefs.getInt("lastSeenVersionCode", 0))
    }

    @Test fun replayPreservesUnfinishedHistoryAndDoesNotCreateMain() = withVersion(BuildConfig.VERSION_CODE - 1) {
        prefs.edit().putInt(StartActivity.PAGE_VERSION_KEY, BuildConfig.VERSION_CODE)
            .putInt(StartActivity.PAGE_KEY, 1).commit()
        val intent = Intent(context, StartActivity::class.java)
            .putExtra("forceOnboarding", true)
            .putExtra(StartActivity.RETURN_TO_MAIN, true)
        ActivityScenario.launch<StartActivity>(intent).use { scenario ->
            repeat(3) {
                scenario.onActivity { it.findViewById<View>(R.id.startButton).performClick() }
            }
        }
        assertEquals(BuildConfig.VERSION_CODE - 1, prefs.getInt("lastSeenVersionCode", 0))
        assertEquals(BuildConfig.VERSION_CODE, prefs.getInt(StartActivity.PAGE_VERSION_KEY, 0))
        assertEquals(1, prefs.getInt(StartActivity.PAGE_KEY, 0))
        instrumentation.runOnMainSync { assertTrue(mainScreens.isEmpty()) }
    }

    @Test fun systemBackRequiresTwoRecentPressesAndNeverOpensOnboarding() = withVersion(BuildConfig.VERSION_CODE) {
        prefs.edit().putInt(StartActivity.PAGE_VERSION_KEY, BuildConfig.VERSION_CODE)
            .putInt(StartActivity.PAGE_KEY, 1).commit()
        val history = listOf("lastSeenVersionCode", StartActivity.PAGE_VERSION_KEY, StartActivity.PAGE_KEY)
            .associateWith { prefs.all[it] }
        val monitor = ActivityLifecycleMonitorRegistry.getInstance()
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var main: MainActivity
            scenario.onFrameActivity { main = it }
            awaitUi("Main is ready for the system Back key") {
                main.hasWindowFocus() && main.lifecycle.currentState == androidx.lifecycle.Lifecycle.State.RESUMED
            }
            instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
            instrumentation.waitForIdleSync()
            instrumentation.runOnMainSync {
                assertFalse(main.isFinishing)
                assertTrue(main.hasWindowFocus())
                assertTrue(monitor.getActivitiesInStage(Stage.RESUMED).none { it is StartActivity })
            }
            // An expired request must prompt again instead of unexpectedly closing the app.
            SystemClock.sleep(2100)
            instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
            instrumentation.runOnMainSync { assertFalse(main.isFinishing) }
            instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
            awaitUi("Two recent Back presses exit without opening another activity") {
                main.isDestroyed &&
                    monitor.getActivitiesInStage(Stage.RESUMED).none { it is MainActivity || it is StartActivity }
            }
            assertEquals(history, history.keys.associateWith { prefs.all[it] })
            instrumentation.runOnMainSync {
                assertEquals("Exit must not launch another Main", 1,
                    mainScreens.size - mainConfigurationRecreations)
            }
        }
    }

    private fun awaitUi(message: String, condition: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + 10000
        while (SystemClock.elapsedRealtime() < deadline) {
            var ready = false
            instrumentation.runOnMainSync { ready = condition() }
            if (ready) return
            SystemClock.sleep(50)
        }
        fail(message)
    }

    private fun awaitMainCount(expected: Int) {
        val deadline = SystemClock.elapsedRealtime() + 10000
        var diagnostics = "No main screen observed"
        while (SystemClock.elapsedRealtime() < deadline) {
            var ready = false
            instrumentation.runOnMainSync {
                // A tablet's launcher may rotate between launches. Count a configuration
                // replacement as the same destination, but still reject duplicate launches.
                val destinations = mainScreens.size - mainConfigurationRecreations
                val resumed = mainScreens.count {
                    it.lifecycle.currentState == androidx.lifecycle.Lifecycle.State.RESUMED &&
                        !it.isFinishing && !it.isDestroyed
                }
                ready = destinations == expected && resumed == 1
                diagnostics = "created=${mainScreens.size}, configurationRecreations=$mainConfigurationRecreations, " +
                    "destinations=$destinations, resumed=$resumed; " + mainScreens.joinToString { activity ->
                    "${System.identityHashCode(activity)}:${activity.lifecycle.currentState}," +
                        "finishing=${activity.isFinishing},destroyed=${activity.isDestroyed}"
                }
            }
            if (ready) return
            SystemClock.sleep(50)
        }
        fail("MainActivity destinations did not reach $expected: $diagnostics")
    }

    private fun withVersion(version: Int, block: () -> Unit) {
        val keys = listOf("lastSeenVersionCode", StartActivity.PAGE_KEY, StartActivity.PAGE_VERSION_KEY)
        val previous = keys.associateWith { prefs.all[it] as? Int }
        prefs.edit().putInt("lastSeenVersionCode", version)
            .remove(StartActivity.PAGE_KEY).remove(StartActivity.PAGE_VERSION_KEY).commit()
        val monitor = ActivityLifecycleMonitorRegistry.getInstance()
        val callback = ActivityLifecycleCallback { activity, stage ->
            if (activity is MainActivity && stage == Stage.CREATED) {
                activity.adsController.requestPolicy.changingPrivacy = true
                mainScreens.add(activity)
            }
            if (activity is MainActivity && activity in mainScreens &&
                stage == Stage.DESTROYED && activity.isChangingConfigurations) {
                mainConfigurationRecreations++
            }
        }
        monitor.addLifecycleCallback(callback)
        try { block() } finally {
            instrumentation.runOnMainSync { mainScreens.toList().forEach { it.finish() } }
            instrumentation.waitForIdleSync()
            monitor.removeLifecycleCallback(callback)
            prefs.edit().apply {
                for ((key, value) in previous) {
                    if (value == null) remove(key) else putInt(key, value)
                }
            }.commit()
        }
    }
}
