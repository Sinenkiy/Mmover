package com.divinegames.mmover

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Rect
import android.os.SystemClock
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.preference.PreferenceManager
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleCallback
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.io.File

class MainUxTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val prefs get() = PreferenceManager.getDefaultSharedPreferences(instrumentation.targetContext)
    @Before fun theme() = applyPortingTestTheme()

    @Test fun calmMovingWaitingAndStoppedKeepTheTextureAndButtonPosition() = withMain { scenario ->
        var texture: Any? = null
        var buttonBounds = Rect()
        scenario.onFrameActivity { activity ->
            capture(activity, "ready")
            texture = field(background(activity), "bitmap")
            assertNotNull(texture)
            assertEquals(ContextCompat.getColor(activity, R.color.main_calm_background), sample(background(activity)))
            val ready = activity.findViewById<View>(R.id.readyStatusContainer)
            val label = activity.findViewById<TextView>(R.id.readyStatusTextView)
            val icon = activity.findViewById<View>(R.id.readyMouseIcon)
            assertTrue("Ready text stays visible", label.isShown)
            assertTrue("Ready text must fit", label.layout.height <=
                label.height - label.compoundPaddingTop - label.compoundPaddingBottom)
            val density = activity.resources.displayMetrics.density
            val remainingHeight = ready.height - ready.paddingTop - ready.paddingBottom - label.height
            val minimumArtworkHeight = (40 * density + 0.5f).toInt() + (12 * density + 0.5f).toInt()
            assertEquals("Decorative mouse uses free space only", remainingHeight >= minimumArtworkHeight, icon.isShown)
            if (activity.resources.configuration.fontScale <= 1f) {
                assertTrue("Normal text leaves room for the mouse", icon.isShown)
            }
            buttonBounds = bounds(activity.findViewById(R.id.playPauseButton))
            activity.findViewById<View>(R.id.playPauseButton).performClick()
        }
        await(scenario) { field(background(it), "isMoving") == true }
        scenario.onFrameActivity { activity ->
            assertSame(texture, field(background(activity), "bitmap"))
            assertEquals(View.GONE, activity.findViewById<View>(R.id.readyStatusTextView).visibility)
            assertFalse(activity.findViewById<View>(R.id.readyMouseIcon).isShown)
            assertEquals(buttonBounds, bounds(activity.findViewById(R.id.playPauseButton)))
        }
        await(scenario) { it.findViewById<View>(R.id.centerStatusTextView).visibility == View.VISIBLE }
        scenario.onFrameActivity { activity ->
            assertEquals(Color.BLACK, sample(background(activity)))
            assertFalse(activity.findViewById<View>(R.id.readyMouseIcon).isShown)
            assertEquals(0.02f, activity.window.attributes.screenBrightness, 0.001f)
            assertSame(texture, field(background(activity), "bitmap"))
            assertEquals(buttonBounds, bounds(activity.findViewById(R.id.playPauseButton)))
            capture(activity, "waiting")
            activity.findViewById<View>(R.id.playPauseButton).performClick()
        }
        await(scenario) { it.findViewById<View>(R.id.readyStatusTextView).visibility == View.VISIBLE }
        scenario.onFrameActivity { activity ->
            assertEquals(ContextCompat.getColor(activity, R.color.main_calm_background), sample(background(activity)))
            assertSame(texture, field(background(activity), "bitmap"))
            assertEquals(buttonBounds, bounds(activity.findViewById(R.id.playPauseButton)))
        }
    }

    @Test fun quickCycleStopsTheSessionAndCancelDoesNotRestartIt() = withMain { scenario ->
        scenario.onFrameActivity { it.findViewById<View>(R.id.playPauseButton).performClick() }
        await(scenario) { field(background(it), "isMoving") == true }
        scenario.onFrameActivity { it.findViewById<View>(R.id.modeDescription).performClick() }
        await(scenario) {
            (it.supportFragmentManager.findFragmentByTag(CycleSettingsDialogFragment.TAG) as? CycleSettingsDialogFragment)
                ?.dialog?.isShowing == true
        }
        scenario.onFrameActivity { activity ->
            assertEquals(false, field(background(activity), "isMoving"))
            val fragment = activity.supportFragmentManager.findFragmentByTag(CycleSettingsDialogFragment.TAG) as CycleSettingsDialogFragment
            fragment.dialog!!.findViewById<View>(R.id.cycleCancel).performClick()
        }
        SystemClock.sleep(250)
        scenario.onFrameActivity { activity ->
            assertEquals(false, field(background(activity), "isMoving"))
            assertEquals(activity.getString(R.string.motion_start), activity.findViewById<TextView>(R.id.playPauseButton).text.toString())
            assertEquals(2, prefs.getInt("active_duration", -1))
        }
    }

    @Test fun calmPreferenceSurvivesRecreationAndLoadedBannersLeaveControlsAccessible() = withMain { scenario ->
        prefs.edit().putBoolean("calm_background_before_start", false).commit()
        scenario.recreate()
        await(scenario) { it.findViewById<View>(R.id.playPauseButton).isEnabled }
        scenario.onFrameActivity { activity ->
            assertEquals(View.GONE, activity.findViewById<View>(R.id.readyStatusTextView).visibility)
            assertFalse(activity.findViewById<View>(R.id.readyMouseIcon).isShown)
            assertEquals(false, field(background(activity), "calmBackgroundEnabled"))
            assertNotNull(field(background(activity), "bitmap"))
            // Match the height occupied by a pair of small-screen banner slots without requesting ads.
            for (id in listOf(R.id.ad_view_container_top, R.id.ad_view_container_bottom)) {
                val container = activity.findViewById<FrameLayout>(id)
                container.addView(View(activity), FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT,
                    (50 * activity.resources.displayMetrics.density).toInt()))
            }
        }
        await(scenario) { !it.findViewById<View>(R.id.controlsPanel).isLayoutRequested }
        scenario.onFrameActivity { activity ->
            val upper = bounds(activity.findViewById(R.id.modePanel))
            val controls = bounds(activity.findViewById(R.id.controlsPanel))
            capture(activity, "pattern-with-two-banner-slots")
            assertTrue("Main panels do not overlap: upper=$upper controls=$controls", upper.bottom <= controls.top)
            for (id in listOf(R.id.playPauseButton, R.id.modeDescription)) {
                val button = activity.findViewById<TextView>(id)
                val visible = Rect()
                assertTrue(button.getGlobalVisibleRect(visible))
                assertEquals(button.height, visible.height())
                assertTrue(button.height >= (48 * activity.resources.displayMetrics.density).toInt())
                assertFalse((0 until button.layout.lineCount).any { button.layout.getEllipsisCount(it) > 0 })
            }
            capture(activity, "pattern-with-two-banner-slots")
            activity.findViewById<View>(R.id.playPauseButton).performClick()
        }
        await(scenario) { it.findViewById<View>(R.id.centerStatusTextView).visibility == View.VISIBLE &&
            !it.findViewById<View>(R.id.centerStatusTextView).isLayoutRequested }
        scenario.onFrameActivity { activity ->
            val countdown = activity.findViewById<TextView>(R.id.centerStatusTextView)
            capture(activity, "waiting-with-two-banner-slots")
            assertTrue("Entire countdown fits: text=${countdown.layout.height}, view=${countdown.height}, " +
                "size=${countdown.textSize}, type=${countdown.javaClass.simpleName}", countdown.layout.height <=
                countdown.height - countdown.compoundPaddingTop - countdown.compoundPaddingBottom)
            activity.findViewById<View>(R.id.playPauseButton).performClick()
        }
    }

    @Test fun readyArtworkStaysInsideFreeSpaceWithTwoBanners() = withMain { scenario ->
        scenario.onFrameActivity { activity ->
            for (id in listOf(R.id.ad_view_container_top, R.id.ad_view_container_bottom)) {
                activity.findViewById<FrameLayout>(id).addView(View(activity),
                    FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT,
                        (50 * activity.resources.displayMetrics.density).toInt()))
            }
        }
        await(scenario) { !it.findViewById<View>(R.id.readyStatusContainer).isLayoutRequested }
        scenario.onFrameActivity { activity ->
            val slot = bounds(activity.findViewById(R.id.readyStatusContainer))
            val label = activity.findViewById<TextView>(R.id.readyStatusTextView)
            val icon = activity.findViewById<View>(R.id.readyMouseIcon)
            capture(activity, "ready-with-two-banner-slots")
            assertTrue("Ready text stays between the panels", slot.contains(bounds(label)))
            assertTrue("Ready text must fit", label.layout.height <=
                label.height - label.compoundPaddingTop - label.compoundPaddingBottom)
            if (icon.isShown) {
                val iconBounds = bounds(icon)
                assertTrue("Decorative mouse stays inside the free slot", slot.contains(iconBounds))
                assertTrue("Mouse does not overlap the ready text", iconBounds.bottom <= bounds(label).top)
            }
            assertTrue(slot.top >= bounds(activity.findViewById(R.id.modePanel)).bottom)
            assertTrue(slot.bottom <= bounds(activity.findViewById(R.id.controlsPanel)).top)
            capture(activity, "ready-with-two-banner-slots")
        }
    }

    @Test fun configuredTimerWithTwoBannersKeepsStatusAndActionsAccessible() = withMain { scenario ->
        scenario.onFrameActivity { activity ->
            activity.sessionTimer.configure(30)
            for (id in listOf(R.id.ad_view_container_top, R.id.ad_view_container_bottom)) {
                activity.findViewById<FrameLayout>(id).addView(View(activity),
                    FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT,
                        (50 * activity.resources.displayMetrics.density).toInt()))
            }
        }
        await(scenario) { !it.findViewById<View>(R.id.readyStatusContainer).isLayoutRequested }
        scenario.onFrameActivity { activity ->
            capture(activity, "timer-with-two-banner-slots")
            val timerStatus = activity.findViewById<TextView>(R.id.timerStatus)
            assertTrue("Timer status remains visible or accessible from its button", timerStatus.isShown ||
                activity.findViewById<View>(R.id.timerButton).contentDescription.toString().contains(timerStatus.text))
            val slot = bounds(activity.findViewById(R.id.readyStatusContainer))
            val label = activity.findViewById<TextView>(R.id.readyStatusTextView)
            assertTrue("Ready label remains inside the slot with timer configured: $slot", slot.contains(bounds(label)))
            assertTrue(label.layout.height <= label.height - label.compoundPaddingTop - label.compoundPaddingBottom)
            assertTrue(bounds(activity.findViewById(R.id.modePanel)).bottom <=
                bounds(activity.findViewById(R.id.controlsPanel)).top)
            val hint = activity.findViewById<TextView>(R.id.mainHint)
            if (!hint.isShown) assertTrue(activity.findViewById<View>(R.id.playPauseButton)
                .contentDescription.toString().contains(hint.text))
            for (id in listOf(R.id.ad_view_container_top, R.id.ad_view_container_bottom)) {
                activity.findViewById<FrameLayout>(id).removeAllViews()
            }
            activity.sessionTimer.configure(0)
        }
        await(scenario) { !it.findViewById<View>(R.id.controlsPanel).isLayoutRequested }
        scenario.onFrameActivity { assertTrue("Hint returns when space is available", it.findViewById<View>(R.id.mainHint).isShown) }
    }

    private fun withMain(block: (ActivityScenario<MainActivity>) -> Unit) {
        val keys = listOf("active_duration", "pause_duration", "calm_background_before_start", "brightness",
            "stealth_mode_enabled", "last_stealth_activation_date", "never_show_rating", "animation_style", "auto_stop_minutes", "Locale.Helper.Selected.Language", "language")
        val saved = keys.associateWith { prefs.all[it] }
        prefs.edit().putInt("active_duration", 2).putInt("pause_duration", 2).putInt("brightness", 80)
            .putBoolean("calm_background_before_start", true).putBoolean("stealth_mode_enabled", false)
            .putString("last_stealth_activation_date", "").putBoolean("never_show_rating", true)
            .putString("animation_style", "generated_mosaic").putInt("auto_stop_minutes", 0).commit()
        InstrumentationRegistry.getArguments().getString("portLanguage")?.let {
            LocaleHelper.setNewLocale(instrumentation.targetContext, it)
        }
        val callback = ActivityLifecycleCallback { activity, stage ->
            if (activity is MainActivity && stage == Stage.CREATED) activity.adsController.requestPolicy.changingPrivacy = true
        }
        val monitor = ActivityLifecycleMonitorRegistry.getInstance()
        monitor.addLifecycleCallback(callback)
        try {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                await(scenario) { it.findViewById<View>(R.id.playPauseButton).isEnabled &&
                    it.findViewById<View>(R.id.playPauseButton).height > 0 }
                block(scenario)
            }
        } finally {
            monitor.removeLifecycleCallback(callback)
            val edit = prefs.edit()
            saved.forEach { (key, value) -> when (value) {
                null -> edit.remove(key)
                is Int -> edit.putInt(key, value)
                is Boolean -> edit.putBoolean(key, value)
                is String -> edit.putString(key, value)
            } }
            edit.commit()
        }
    }

    private fun await(scenario: ActivityScenario<MainActivity>, predicate: (MainActivity) -> Boolean) {
        val deadline = SystemClock.uptimeMillis() + 12_000
        while (SystemClock.uptimeMillis() < deadline) {
            var ready = false
            scenario.onFrameActivity { ready = predicate(it) }
            if (ready) return
            SystemClock.sleep(30)
        }
        fail("Main UX state did not become ready")
    }
    private fun background(activity: MainActivity) = activity.findViewById<MovingBackgroundView>(R.id.movingBackground)
    private fun field(instance: Any, name: String): Any? = instance.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(instance)
    private fun bounds(view: View): Rect = IntArray(2).also(view::getLocationOnScreen).let { Rect(it[0], it[1], it[0] + view.width, it[1] + view.height) }
    private fun sample(view: View): Int {
        val image = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(image))
        return image.getPixel(0, 0).also { image.recycle() }
    }
    private fun capture(activity: MainActivity, name: String) {
        val root = activity.findViewById<View>(android.R.id.content)
        val image = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
        root.draw(Canvas(image))
        val dir = File(activity.getExternalFilesDir(null), "main-ux").apply { mkdirs() }
        File(dir, "$name.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
        image.recycle()
    }
}
