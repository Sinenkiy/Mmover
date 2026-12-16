package com.divinegames.mmover

import android.content.Intent
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.appcompat.app.AppCompatDelegate
import androidx.appcompat.widget.SwitchCompat
import androidx.core.widget.NestedScrollView
import androidx.preference.PreferenceGroupAdapter
import androidx.preference.PreferenceManager
import androidx.preference.SwitchPreferenceCompat
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test

class CoreUiRegressionTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    @Test fun vibrationRowPersistsAcrossRecreationAndReopeningInLightTheme() =
        verifyVibrationRow(AppCompatDelegate.MODE_NIGHT_NO)

    @Test fun vibrationRowPersistsAcrossRecreationAndReopeningInDarkTheme() =
        verifyVibrationRow(AppCompatDelegate.MODE_NIGHT_YES)

    private fun verifyVibrationRow(mode: Int) {
        val prefs = PreferenceManager.getDefaultSharedPreferences(instrumentation.targetContext)
        val original = prefs.all["vibration_enabled"]
        val originalMode = AppCompatDelegate.getDefaultNightMode()
        try {
            prefs.edit().putBoolean("vibration_enabled", false).commit()
            instrumentation.runOnMainSync { AppCompatDelegate.setDefaultNightMode(mode) }
            ActivityScenario.launch(SettingsActivity::class.java).use { scenario ->
                toggleRowOnce(scenario, expectedBefore = false)
                assertTrue(prefs.getBoolean("vibration_enabled", false))
                scenario.recreate()
                toggleRowOnce(scenario, expectedBefore = true)
                assertFalse(prefs.getBoolean("vibration_enabled", true))
            }
            ActivityScenario.launch(SettingsActivity::class.java).use { scenario ->
                scenario.onActivity {
                    val fragment = it.supportFragmentManager.findFragmentById(android.R.id.content) as SettingsFragment
                    assertFalse(fragment.findPreference<SwitchPreferenceCompat>("vibration_enabled")!!.isChecked)
                }
            }
        } finally {
            prefs.edit().apply {
                if (original is Boolean) putBoolean("vibration_enabled", original) else remove("vibration_enabled")
            }.commit()
            instrumentation.runOnMainSync { AppCompatDelegate.setDefaultNightMode(originalMode) }
        }
    }

    private fun toggleRowOnce(scenario: ActivityScenario<SettingsActivity>, expectedBefore: Boolean) {
        var calls = 0
        scenario.onActivity {
            val fragment = it.supportFragmentManager.findFragmentById(android.R.id.content) as SettingsFragment
            val preference = fragment.findPreference<SwitchPreferenceCompat>("vibration_enabled")!!
            val previousListener = preference.onPreferenceChangeListener
            preference.setOnPreferenceChangeListener { p, value ->
                calls++
                previousListener?.onPreferenceChange(p, value) ?: true
            }
            fragment.scrollToPreference(preference)
        }
        await {
            var ready = false
            scenario.onActivity {
                val fragment = it.supportFragmentManager.findFragmentById(android.R.id.content) as SettingsFragment
                val adapter = fragment.listView.adapter as PreferenceGroupAdapter
                val position = adapter.getPreferenceAdapterPosition("vibration_enabled")
                ready = fragment.listView.findViewHolderForAdapterPosition(position) != null
            }
            ready
        }
        scenario.onActivity {
            val fragment = it.supportFragmentManager.findFragmentById(android.R.id.content) as SettingsFragment
            val preference = fragment.findPreference<SwitchPreferenceCompat>("vibration_enabled")!!
            val adapter = fragment.listView.adapter as PreferenceGroupAdapter
            val holder = fragment.listView.findViewHolderForAdapterPosition(adapter.getPreferenceAdapterPosition(preference))!!
            val toggle = holder.itemView.findViewById<SwitchCompat>(androidx.preference.R.id.switchWidget)
            assertEquals(expectedBefore, preference.isChecked)
            assertEquals(expectedBefore, toggle.isChecked)
            assertFalse(toggle.isClickable)
            assertFalse(toggle.isFocusable)
            assertTrue(holder.itemView.performClick())
            assertEquals("A row click must dispatch exactly one change", 1, calls)
            assertEquals(!expectedBefore, preference.isChecked)
        }
        instrumentation.waitForIdleSync()
        scenario.onActivity {
            val fragment = it.supportFragmentManager.findFragmentById(android.R.id.content) as SettingsFragment
            val adapter = fragment.listView.adapter as PreferenceGroupAdapter
            val holder = fragment.listView.findViewHolderForAdapterPosition(adapter.getPreferenceAdapterPosition("vibration_enabled"))!!
            assertEquals(!expectedBefore, holder.itemView.findViewById<SwitchCompat>(androidx.preference.R.id.switchWidget).isChecked)
            assertEquals(1, calls)
        }
    }

    @Test fun onboardingAccessibilityExposesScrollOnlyWhenNeeded() {
        val context = instrumentation.targetContext
        val intent = Intent(context, StartActivity::class.java).putExtra("forceOnboarding", true)
        var needsScroll = false
        ActivityScenario.launch<StartActivity>(intent).use { scenario ->
            await {
                var ready = false
                scenario.onActivity {
                    val scroll = it.findViewById<NestedScrollView>(R.id.onboardingScroll)
                    ready = scroll.isLaidOut && scroll.height > 0
                }
                ready
            }
            scenario.onActivity {
                val scroll = it.findViewById<NestedScrollView>(R.id.onboardingScroll)
                val node = scroll.createAccessibilityNodeInfo()
                try {
                    needsScroll = scroll.canScrollVertically(1)
                    if (needsScroll) {
                        assertTrue(node.isScrollable)
                        assertTrue(node.actionList.contains(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD))
                        assertTrue(scroll.performAccessibilityAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD, null))
                    } else {
                        assertFalse(node.actionList.contains(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD))
                        assertTrue(scroll.getChildAt(0).height <= scroll.height - scroll.paddingTop - scroll.paddingBottom)
                    }
                } finally {
                    @Suppress("DEPRECATION")
                    node.recycle()
                }
            }
            if (needsScroll) await {
                var scrolled = false
                scenario.onActivity { scrolled = it.findViewById<NestedScrollView>(R.id.onboardingScroll).scrollY > 0 }
                scrolled
            }
        }
    }

    private fun await(condition: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + 5000
        do {
            if (condition()) return
            SystemClock.sleep(50)
        } while (SystemClock.elapsedRealtime() < deadline)
        throw AssertionError("UI state was not reached within 5 seconds")
    }
}
