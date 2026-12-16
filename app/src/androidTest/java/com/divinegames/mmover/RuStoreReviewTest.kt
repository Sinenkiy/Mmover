package com.divinegames.mmover

import android.content.Context
import android.content.SharedPreferences
import android.os.SystemClock
import android.view.View
import androidx.lifecycle.Lifecycle
import androidx.preference.PreferenceManager
import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.action.ViewActions.click
import androidx.test.espresso.assertion.ViewAssertions.matches
import androidx.test.espresso.matcher.ViewMatchers.isDisplayed
import androidx.test.espresso.matcher.ViewMatchers.withId
import androidx.test.espresso.matcher.ViewMatchers.withText
import androidx.test.espresso.matcher.RootMatchers.isDialog
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleCallback
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Exercise the real MainActivity wiring and preferences; only time and the SDK boundary are replaced. */
@RunWith(AndroidJUnit4::class)
class RuStoreReviewTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private val prefs get() = PreferenceManager.getDefaultSharedPreferences(context)
    private val store get() = PreferenceReviewStore(context)
    private val reviewPrefs get() = context.getSharedPreferences("review_prompt", Context.MODE_PRIVATE)
    private val clock = UsageClock()
    private val gateway = Gateway()

    private class UsageClock : TaskScheduler {
        private val real = MainThreadScheduler()
        var offset = 0L
        override val nowMs: Long get() = real.nowMs + offset
        override fun schedule(delayMs: Long, action: () -> Unit) = real.schedule(delayMs, action)
    }
    private class Gateway : ReviewGateway {
        private object Ticket : ReviewGateway.PreparedReview
        @Volatile var requests = 0
        @Volatile var launches = 0
        var autoReady = true
        lateinit var ready: (ReviewGateway.PreparedReview) -> Unit
        lateinit var finish: (ReviewFailure?) -> Unit
        override fun prepare(onReady: (ReviewGateway.PreparedReview) -> Unit, onFailure: (ReviewFailure) -> Unit) {
            requests++; ready = onReady
            if (autoReady) respond()
        }
        fun respond() { ready(Ticket) }
        override fun launch(review: ReviewGateway.PreparedReview, onFinished: (ReviewFailure?) -> Unit) {
            launches++; finish = onFinished
        }
        override fun close() {}
    }

    @androidx.test.filters.SdkSuppress(minSdkVersion = 23)
    @Test fun qualifyingStopLaunchesOnceAndCompletionSurvivesRecreationAsCooldown() = withMain { scenario ->
        stopEligibleSession(scenario)
        await(scenario) { gateway.launches == 1 }
        assertEquals(1, store.read().attempts.size)
        scenario.onFrameActivity { gateway.finish(null) }
        assertFalse(store.read().alreadyReviewed)
        scenario.recreate()
        await(scenario) { it.window.decorView.hasWindowFocus() }
        assertEquals(3, store.read().sessions)
        assertEquals(1, store.read().attempts.size)
        assertFalse(ReviewPolicy(store).canPrompt())
        assertEquals(1, gateway.launches)
    }

    @Test fun shortAndRapidClicksDoNotReuseOldStopClickCounter() = withMain { scenario ->
        prefs.edit().putInt("stop_click_count", 9).commit()
        scenario.onFrameActivity { activity -> repeat(20) { activity.findViewById<View>(R.id.playPauseButton).performClick() } }
        SystemClock.sleep(1300)
        assertEquals(0, gateway.requests)
        assertEquals(2, store.read().sessions)
        assertEquals(9, prefs.getInt("stop_click_count", 0))
    }

    @androidx.test.filters.SdkSuppress(minSdkVersion = 23)
    @Test fun automaticWaitingNeverPromptsUntilExplicitStop() = withMain { scenario ->
        prefs.edit().putInt("active_duration", 1).putInt("pause_duration", 36).commit()
        scenario.onFrameActivity { it.findViewById<View>(R.id.playPauseButton).performClick(); clock.offset += 120_000 }
        await(scenario) { it.findViewById<View>(R.id.centerStatusTextView).visibility == View.VISIBLE }
        SystemClock.sleep(1300)
        assertEquals(0, gateway.requests)
        assertEquals(2, store.read().sessions)
        scenario.onFrameActivity { it.findViewById<View>(R.id.playPauseButton).performClick() }
        await(scenario) { gateway.launches == 1 }
    }

    @Test fun backgroundStopsUsageWithoutCountingOrPromptingOnReturn() = withMain { scenario ->
        scenario.onFrameActivity { it.findViewById<View>(R.id.playPauseButton).performClick(); clock.offset += 120_000 }
        scenario.moveToState(Lifecycle.State.CREATED)
        scenario.moveToState(Lifecycle.State.RESUMED)
        SystemClock.sleep(1300)
        assertEquals(2, store.read().sessions)
        assertEquals(0, gateway.requests)
    }

    @Test fun restartingInsideDelayCancelsPrompt() = withMain { scenario ->
        stopEligibleSession(scenario, R.id.playPauseButton)
        SystemClock.sleep(1300)
        assertEquals(0, gateway.requests)
    }

    @Test fun informationalDialogCancelsPromptAndDoesNotGrantReward() = withMain { scenario ->
        stopEligibleSession(scenario, R.id.removeAdsButton)
        onView(withId(R.id.offerContinue)).inRoot(isDialog())
            .perform(awaitDisplayed()).check(matches(isDisplayed()))
        SystemClock.sleep(1300)
        assertEquals(0, gateway.requests)
        assertFalse(prefs.getBoolean("stealth_mode_enabled", false))
        onView(withId(R.id.offerClose)).inRoot(isDialog()).perform(click())
    }

    @Test fun settingsNavigationCancelsPendingPrompt() = withMain { scenario ->
        stopEligibleSession(scenario, R.id.settingsButton)
        SystemClock.sleep(1300)
        assertEquals(0, gateway.requests)
        androidx.test.espresso.Espresso.pressBack()
    }

    @androidx.test.filters.SdkSuppress(minSdkVersion = 23)
    @Test fun lateSdkPreparationCannotLaunchOverNewSession() = withMain { scenario ->
        gateway.autoReady = false
        stopEligibleSession(scenario)
        await(scenario) { gateway.requests == 1 }
        scenario.onFrameActivity {
            it.findViewById<View>(R.id.playPauseButton).performClick()
            gateway.respond()
        }
        assertEquals(0, gateway.launches)
        assertTrue(store.read().attempts.isEmpty())
    }

    @Test fun oldRefusalIsPreserved() = withMain { scenario ->
        prefs.edit().putBoolean("never_show_rating", true).commit()
        stopEligibleSession(scenario)
        SystemClock.sleep(1300)
        assertEquals(0, gateway.requests)
        assertTrue(prefs.getBoolean("never_show_rating", false))

    }

    @Test fun fullscreenAdBlocksPromptAndPersistsQuietPeriod() = withMain { scenario ->
        stopEligibleSession(scenario)
        scenario.onFrameActivity { it.reviewController.onFullscreenAd() }
        SystemClock.sleep(1300)
        assertEquals(0, gateway.requests)
        assertTrue(store.read().adQuietUntil > System.currentTimeMillis())
        scenario.recreate()
        assertFalse(ReviewPolicy(store).canPrompt())
    }

    @androidx.test.filters.SdkSuppress(minSdkVersion = 23)
    @Test fun realSdkWithoutRuStoreReturnsUnavailableAndKeepsMainUsable() = withMain { scenario ->
        val complete = CountDownLatch(1)
        var failure: ReviewFailure? = null
        var prepared = false
        val real = RuStoreReviewGateway(context)
        try {
            scenario.onFrameActivity {
                real.prepare(onReady = { prepared = true; complete.countDown() }, onFailure = {
                    failure = it; complete.countDown()
                })
            }
            assertTrue("Real SDK must finish its missing-store check", complete.await(30, TimeUnit.SECONDS))
            assertFalse("This test device must have no RuStore client", prepared)
            assertEquals(ReviewFailure.UNAVAILABLE, failure)
            scenario.onFrameActivity { activity ->
                assertTrue(activity.window.decorView.hasWindowFocus())
                activity.findViewById<View>(R.id.playPauseButton).performClick()
                assertEquals(activity.getString(R.string.motion_stop),
                    activity.findViewById<android.widget.TextView>(R.id.playPauseButton).text.toString())
                activity.findViewById<View>(R.id.playPauseButton).performClick()
            }
        } finally { instrumentation.runOnMainSync { real.close() } }
    }

    @androidx.test.filters.SdkSuppress(maxSdkVersion = 22)
    @Test fun qualifyingStopOnAndroid5KeepsUsageWithoutRequestingNativeReview() = withMain { scenario ->
        stopEligibleSession(scenario)
        SystemClock.sleep(1300)
        assertEquals(3, store.read().sessions)
        assertEquals(0, gateway.requests)
        assertEquals(0, gateway.launches)
        assertTrue(store.read().attempts.isEmpty())
        assertTrue(ReviewPolicy(store).canPrompt()) // No false 24-hour SDK backoff.
        scenario.onFrameActivity { assertTrue(it.window.decorView.hasWindowFocus()) }
    }

    private fun stopEligibleSession(scenario: ActivityScenario<MainActivity>, nextClick: Int? = null) {
        scenario.onFrameActivity {
            val button = it.findViewById<View>(R.id.playPauseButton)
            button.performClick(); clock.offset += 120_000; button.performClick()
            nextClick?.let { id -> it.findViewById<View>(id).performClick() }
        }
    }

    private fun withMain(block: (ActivityScenario<MainActivity>) -> Unit) {
        val saved = prefs.all.toMap()
        val savedReview = reviewPrefs.all.toMap()
        prefs.edit().putInt(SessionTimerController.PREFERENCE, 0).putInt("active_duration", 10).putInt("pause_duration", 36)
            .putBoolean("vibration_enabled", false).putBoolean("stealth_mode_enabled", false)
            .putString("last_stealth_activation_date", "").putBoolean("never_show_rating", false).commit()
        reviewPrefs.edit().clear().commit()
        store.write(ReviewRecord(sessions = 2, usageMs = 480_000, firstDay = "2026-10-24", multipleDays = true))
        val callback = ActivityLifecycleCallback { activity, stage ->
            if (activity is MainActivity && stage == Stage.CREATED) {
                activity.adsController.requestPolicy.changingPrivacy = true
                // Keep the production controller, policy and UI predicate; replace just clock and external SDK.
                val controller = activity.reviewController
                for ((name, value) in listOf("scheduler" to clock, "gateway" to gateway)) {
                    ReviewController::class.java.getDeclaredField(name).apply { isAccessible = true }.set(controller, value)
                }
            }
        }
        val monitor = ActivityLifecycleMonitorRegistry.getInstance()
        monitor.addLifecycleCallback(callback)
        try {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                await(scenario) { it.findViewById<View>(R.id.playPauseButton).isEnabled && it.window.decorView.hasWindowFocus() }
                block(scenario)
            }
        } finally {
            monitor.removeLifecycleCallback(callback)
            restore(prefs, saved); restore(reviewPrefs, savedReview)
        }
    }

    private fun restore(target: SharedPreferences, saved: Map<String, *>) {
        val editor = target.edit().clear()
        saved.forEach { (key, value) -> when (value) {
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
        val deadline = SystemClock.elapsedRealtime() + 15_000
        while (SystemClock.elapsedRealtime() < deadline) {
            var ready = false
            scenario.onFrameActivity { ready = condition(it) }
            if (ready) return
            SystemClock.sleep(50)
        }
        fail("Timed out waiting for review test condition")
    }

    // performClick() returns before a new window has drawn / completed its enter transition.
    // Target that window explicitly and wait for real visibility, retaining the visibility assertion.
    private fun awaitDisplayed() = object : androidx.test.espresso.ViewAction {
        override fun getConstraints() = org.hamcrest.Matchers.isA(View::class.java)
        override fun getDescription() = "wait up to five seconds for the new window to display the view"
        override fun perform(ui: androidx.test.espresso.UiController, view: View) {
            val deadline = SystemClock.elapsedRealtime() + 5000
            while (!isDisplayed().matches(view) && SystemClock.elapsedRealtime() < deadline) {
                ui.loopMainThreadForAtLeast(50)
            }
            assertTrue("New window did not display its content", isDisplayed().matches(view))
        }
    }
}
