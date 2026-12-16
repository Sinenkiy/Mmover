package com.divinegames.mmover

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Bundle
import android.os.SystemClock
import android.view.View
import android.view.WindowManager
import android.widget.Button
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
import java.time.LocalDate
import java.util.Locale

class TimerRewardUiTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private val prefs get() = PreferenceManager.getDefaultSharedPreferences(context)
    private val clock = OffsetClock()

    @Test fun storedTimerWithoutAccessIsDisabledOnLaunchAndOrdinaryStartStaysFree() = withMain(30) { scenario ->
        scenario.onFrameActivity {
            assertEquals(SessionTimerController.Phase.OFF, it.sessionTimer.state.phase)
            assertEquals(0, it.sessionTimer.state.minutes)
            assertEquals(0, prefs.getInt(SessionTimerController.PREFERENCE, -1))
            it.findViewById<View>(R.id.playPauseButton).performClick()
            assertTrue(it.sessionTimer.state.sessionRunning)
            assertEquals(SessionTimerController.Phase.OFF, it.sessionTimer.state.phase)
            assertFalse(it.canUseSessionTimer())
            assertFalse(rewardDialog(it)?.isShowing == true)
        }
    }

    @Test fun unavailableAdAndCancelCannotApplyTimerOrGrantAccess() = withMain(0) { scenario ->
        openTimer(scenario)
        scenario.onFrameActivity {
            val dialog = timerDialog(it)!!
            dialog.findViewById<View>(R.id.timerPreset15)!!.performClick()
            dialog.findViewById<View>(R.id.timerApply)!!.performClick()
        }
        await(scenario) { rewardDialog(it)?.isShowing == true }
        scenario.onFrameActivity {
            val dialog = rewardDialog(it)!!
            assertFalse(dialog.findViewById<android.widget.Button>(R.id.rewardWatch)!!.isEnabled)
            dialog.findViewById<android.widget.Button>(R.id.rewardWatch)!!.performClick()
            assertEquals(0, it.sessionTimer.state.minutes)
            assertFalse(it.canUseSessionTimer())
            assertEquals("", prefs.getString(PreferenceRewardAccessStore.TIMER_DATE, ""))
            dialog.findViewById<android.widget.Button>(R.id.rewardCancel)!!.performClick()
        }
        awaitMain(scenario)
        scenario.recreate()
        awaitMain(scenario)
        scenario.onFrameActivity {
            assertFalse(it.canUseSessionTimer())
            assertEquals(0, it.sessionTimer.state.minutes)
            // A restored/programmatic FragmentResult is checked again by MainActivity.
            it.supportFragmentManager.setFragmentResult(SessionTimerDialogFragment.RESULT,
                Bundle().apply { putInt(SessionTimerDialogFragment.MINUTES, 60) })
        }
        await(scenario) { rewardDialog(it)?.isShowing == true }
        scenario.onFrameActivity { assertEquals(0, it.sessionTimer.state.minutes) }
    }

    @Test fun timerRewardSurvivesToggleAndRecreationWithoutEnablingStealth() = withMain(0) { scenario ->
        scenario.onFrameActivity {
            // Simulate the verified SDK callback at the real entitlement controller boundary.
            timerAccess(it).grant()
            assertTrue(it.canUseSessionTimer())
            assertFalse(prefs.getBoolean("stealth_mode_enabled", false))
            assertEquals("", prefs.getString("last_stealth_activation_date", ""))
        }
        openTimer(scenario)
        scenario.onFrameActivity {
            timerDialog(it)!!.findViewById<View>(R.id.timerPreset15)!!.performClick()
            timerDialog(it)!!.findViewById<View>(R.id.timerApply)!!.performClick()
        }
        awaitMain(scenario)
        scenario.onFrameActivity {
            assertEquals(15, it.sessionTimer.state.minutes)
            assertFalse(it.sessionTimer.state.sessionRunning)
        }
        openTimer(scenario)
        scenario.onFrameActivity { timerDialog(it)!!.findViewById<View>(R.id.timerOff)!!.performClick() }
        awaitMain(scenario)
        openTimer(scenario)
        scenario.onFrameActivity {
            timerDialog(it)!!.findViewById<View>(R.id.timerPreset30)!!.performClick()
            timerDialog(it)!!.findViewById<View>(R.id.timerApply)!!.performClick()
        }
        awaitMain(scenario)
        scenario.recreate()
        awaitMain(scenario)
        scenario.onFrameActivity {
            assertTrue(it.canUseSessionTimer())
            assertEquals(30, it.sessionTimer.state.minutes)
            assertFalse(prefs.getBoolean("stealth_mode_enabled", false))
            it.findViewById<View>(R.id.playPauseButton).performClick()
            assertEquals(SessionTimerController.Phase.RUNNING, it.sessionTimer.state.phase)
        }
    }

    @Test fun stealthRewardDoesNotUnlockTimer() = withMain(0) { scenario ->
        scenario.onFrameActivity {
            val stealth = field(it, "rewardController") as RewardAccessController
            stealth.grant()
            assertTrue(stealth.isEnabled())
            assertFalse(it.canUseSessionTimer())
            it.supportFragmentManager.setFragmentResult(SessionTimerDialogFragment.RESULT,
                Bundle().apply { putInt(SessionTimerDialogFragment.MINUTES, 15) })
        }
        await(scenario) { rewardDialog(it)?.isShowing == true }
        scenario.onFrameActivity {
            assertEquals(0, it.sessionTimer.state.minutes)
            assertEquals("", prefs.getString(PreferenceRewardAccessStore.TIMER_DATE, ""))
        }
    }

    @Test fun expiredDailyRewardKeepsRunningDeadlineThenDisablesTimerForTheNextStart() = withMain(1, granted = true) { scenario ->
        scenario.onFrameActivity {
            it.findViewById<View>(R.id.playPauseButton).performClick()
            assertEquals(SessionTimerController.Phase.RUNNING, it.sessionTimer.state.phase)
            prefs.edit().putString(PreferenceRewardAccessStore.TIMER_DATE, LocalDate.now().minusDays(1).toString()).commit()
            timerAccess(it).onResume()
            assertFalse(it.canUseSessionTimer())
            assertEquals(SessionTimerController.Phase.RUNNING, it.sessionTimer.state.phase)
            clock.offset += 60_000
        }
        await(scenario) { it.sessionTimer.state.phase == SessionTimerController.Phase.OFF &&
            !it.sessionTimer.state.sessionRunning }
        scenario.onFrameActivity {
            assertEquals(0, it.sessionTimer.state.minutes)
            assertEquals(0, prefs.getInt(SessionTimerController.PREFERENCE, -1))
            assertEquals(0, it.window.attributes.flags and WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            assertEquals(it.getString(R.string.motion_start), it.findViewById<TextView>(R.id.playPauseButton).text.toString())
            it.findViewById<View>(R.id.playPauseButton).performClick()
            assertTrue(it.sessionTimer.state.sessionRunning)
            assertEquals(SessionTimerController.Phase.OFF, it.sessionTimer.state.phase)
            assertFalse(rewardDialog(it)?.isShowing == true)
        }
    }

    @Test fun verifiedPermanentAccessBypassesAdWithoutWritingRewardDate() = withMain(0) { scenario ->
        var purchased = true
        scenario.onFrameActivity {
            val access = field(timerAccess(it), "access") as RewardAccess
            val verifiedPurchase: () -> Boolean = { purchased }
            RewardAccess::class.java.getDeclaredField("permanentAccess").apply { isAccessible = true }.set(access, verifiedPurchase)
            timerAccess(it).onResume()
            assertTrue(it.canUseSessionTimer())
        }
        openTimer(scenario)
        scenario.onFrameActivity {
            timerDialog(it)!!.findViewById<View>(R.id.timerPreset15)!!.performClick()
            timerDialog(it)!!.findViewById<View>(R.id.timerApply)!!.performClick()
        }
        awaitMain(scenario)
        scenario.onFrameActivity {
            assertEquals(15, it.sessionTimer.state.minutes)
            assertEquals("", prefs.getString(PreferenceRewardAccessStore.TIMER_DATE, ""))
            it.findViewById<View>(R.id.playPauseButton).performClick()
            assertEquals(SessionTimerController.Phase.RUNNING, it.sessionTimer.state.phase)
            it.findViewById<View>(R.id.playPauseButton).performClick()
            purchased = false
            timerAccess(it).onResume()
            assertFalse(it.canUseSessionTimer())
            assertEquals(0, it.sessionTimer.state.minutes)
            assertEquals(0, prefs.getInt(SessionTimerController.PREFERENCE, -1))
            it.findViewById<View>(R.id.playPauseButton).performClick()
            assertTrue(it.sessionTimer.state.sessionRunning)
            assertEquals(SessionTimerController.Phase.OFF, it.sessionTimer.state.phase)
            assertFalse(rewardDialog(it)?.isShowing == true)
        }
    }

    @Test fun lockedConfigurationAndRewardMessagesAreLocalized() {
        for (language in listOf("ru", "en", "de", "fr")) withMain(15, language = language) { scenario ->
            openTimer(scenario)
            scenario.onFrameActivity {
                val button = timerDialog(it)!!.findViewById<Button>(R.id.timerApply)!!
                assertEquals(it.getString(R.string.session_timer_unlock), button.text.toString())
                assertEquals(it.getString(R.string.session_timer_unlock_hint),
                    timerDialog(it)!!.findViewById<TextView>(R.id.timerDialogHint)!!.text.toString())
            }
            screenshot("locked-config-$language")
            scenario.onFrameActivity { timerDialog(it)!!.findViewById<View>(R.id.timerApply)!!.performClick() }
            await(scenario) { rewardDialog(it)?.window?.decorView?.hasWindowFocus() == true }
            scenario.onFrameActivity {
                val dialog = rewardDialog(it)!!
                assertTrue(dialog.findViewById<TextView>(R.id.rewardMessage)!!.text.toString()
                    .startsWith(it.getString(R.string.session_timer_reward_message)))
            }
            screenshot("reward-$language")
            scenario.onFrameActivity {
                rewardDialog(it)!!.findViewById<android.widget.ScrollView>(R.id.rewardDialogScroll)!!.fullScroll(View.FOCUS_DOWN)
            }
            await(scenario) {
                val cancel = rewardDialog(it)!!.findViewById<android.widget.Button>(R.id.rewardCancel)!!
                val bounds = Rect()
                cancel.getGlobalVisibleRect(bounds) && bounds.height() == cancel.height
            }
            scenario.onFrameActivity {
                val cancel = rewardDialog(it)!!.findViewById<android.widget.Button>(R.id.rewardCancel)!!
                val rect = Rect()
                assertTrue(cancel.getGlobalVisibleRect(rect))
                assertEquals(cancel.height, rect.height())
            }
            screenshot("reward-actions-$language")
        }
    }

    private fun field(owner: Any, name: String): Any = owner.javaClass.getDeclaredField(name)
        .apply { isAccessible = true }.get(owner)!!
    private fun timerAccess(activity: MainActivity) = field(activity, "timerRewardController") as RewardAccessController
    private fun rewardDialog(activity: MainActivity): AlertDialog? {
        val wrapper = MainActivity::class.java.getDeclaredField("timerRewardDialog")
            .apply { isAccessible = true }.get(activity) ?: return null
        return field(wrapper, "dialog") as AlertDialog
    }
    private fun timerDialog(activity: MainActivity) =
        (activity.supportFragmentManager.findFragmentByTag(SessionTimerDialogFragment.TAG) as? SessionTimerDialogFragment)?.dialog as? AlertDialog

    private fun openTimer(scenario: ActivityScenario<MainActivity>) {
        awaitMain(scenario)
        scenario.onFrameActivity { it.findViewById<View>(R.id.timerButton).performClick() }
        await(scenario) { timerDialog(it)?.window?.decorView?.hasWindowFocus() == true }
    }
    private fun awaitMain(scenario: ActivityScenario<MainActivity>) = await(scenario) {
        it.findViewById<View>(R.id.timerButton).isEnabled && it.window.decorView.hasWindowFocus()
    }
    private fun await(scenario: ActivityScenario<MainActivity>, predicate: (MainActivity) -> Boolean) {
        val end = SystemClock.elapsedRealtime() + 15_000
        while (SystemClock.elapsedRealtime() < end) {
            var ready = false
            scenario.onFrameActivity { ready = predicate(it) }
            if (ready) return
            SystemClock.sleep(50)
        }
        fail("Timer reward UI state was not reached")
    }
    private fun withMain(minutes: Int, granted: Boolean = false, language: String? = null,
        block: (ActivityScenario<MainActivity>) -> Unit) {
        val saved = prefs.all.toMap()
        val reviewPrefs = context.getSharedPreferences("review_prompt", Context.MODE_PRIVATE)
        val savedReview = reviewPrefs.all.toMap()
        val locale = Locale.getDefault()
        prefs.edit().putInt(SessionTimerController.PREFERENCE, minutes)
            .putString(PreferenceRewardAccessStore.TIMER_DATE, if (granted) LocalDate.now().toString() else "")
            .putBoolean(PreferenceRewardAccessStore.TIMER_ENABLED, granted)
            .putBoolean("stealth_mode_enabled", false).putString("last_stealth_activation_date", "")
            .putBoolean("vibration_enabled", false).putBoolean("never_show_rating", true)
            .putInt("brightness", 80).putInt("active_duration", 1).putInt("pause_duration", 180).commit()
        if (language != null) LocaleHelper.setNewLocale(context, language)
        val callback = ActivityLifecycleCallback { activity, stage ->
            if (activity is MainActivity && stage == Stage.CREATED) {
                activity.adsController.requestPolicy.changingPrivacy = true
                SessionTimerController::class.java.getDeclaredField("scheduler")
                    .apply { isAccessible = true }.set(activity.sessionTimer, clock)
            }
        }
        val monitor = ActivityLifecycleMonitorRegistry.getInstance()
        monitor.addLifecycleCallback(callback)
        try {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                awaitMain(scenario)
                block(scenario)
            }
        } finally {
            monitor.removeLifecycleCallback(callback)
            restore(prefs, saved); restore(reviewPrefs, savedReview)
            Locale.setDefault(locale)
        }
    }
    private fun restore(target: SharedPreferences, values: Map<String, *>) {
        val editor = target.edit().clear()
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
    private fun screenshot(name: String) {
        SystemClock.sleep(300)
        val bitmap = instrumentation.uiAutomation.takeScreenshot() ?: return
        val dir = File(context.getExternalFilesDir(null), "timer-access").apply { mkdirs() }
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
