package com.divinegames.mmover

import android.content.Context
import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.view.View
import android.widget.TextView
import androidx.preference.PreferenceManager
import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.action.ViewActions.click
import androidx.test.espresso.action.ViewActions.scrollTo
import androidx.test.espresso.assertion.ViewAssertions.matches
import androidx.test.espresso.matcher.ViewMatchers.*
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Offline emulator tests: real SDK rejection; fallback navigation is intercepted. */
@RunWith(AndroidJUnit4::class)
class FaqReviewTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private fun faqIntent() = Intent(context, InfoActivity::class.java)
        .putExtra("EXTRA_TITLE_RES_ID", R.string.menu_faq)
        .putExtra("EXTRA_TEXT_RES_ID", R.string.faq_text)

    @Test fun faqButtonIsReachableAfterExpandingQuestionsAndRecreation() {
        ActivityScenario.launch<InfoActivity>(faqIntent()).use { scenario ->
            scenario.onActivity {
                val list = it.findViewById<android.widget.LinearLayout>(R.id.faqList)
                repeat(list.childCount) { index -> list.getChildAt(index).findViewById<View>(R.id.questionButton).performClick() }
            }
            onView(withId(R.id.rateAppButton)).perform(scrollTo()).check(matches(isDisplayed()))
            scenario.recreate()
            onView(withId(R.id.rateAppButton)).perform(scrollTo()).check(matches(isEnabled()))
            screenshot("faq-review-expanded")
        }
    }

    @Test fun otherInformationScreenDoesNotOfferReview() {
        ActivityScenario.launch<InfoActivity>(Intent(context, InfoActivity::class.java)
            .putExtra("EXTRA_TEXT_RES_ID", R.string.help_compatibility)).use { scenario ->
            scenario.onActivity {
                assertEquals(View.GONE, it.findViewById<View>(R.id.rateAppButton).visibility)
                assertEquals(View.GONE, it.findViewById<View>(R.id.rateAppMessage).visibility)
            }
        }
    }

    @androidx.test.filters.SdkSuppress(minSdkVersion = 23)
    @Test fun missingRuStoreOpensPublishedPageAllowsRetryAndPreservesUsage() {
        // This emulator test must never run against an installed store/account.
        @Suppress("DEPRECATION")
        val hasStore = try { context.packageManager.getPackageInfo("ru.vk.store", 0); true }
            catch (_: android.content.pm.PackageManager.NameNotFoundException) { false }
        org.junit.Assume.assumeFalse("Requires emulator without RuStore", hasStore)
        val prefs = PreferenceManager.getDefaultSharedPreferences(context)
        val reviewPrefs = context.getSharedPreferences("review_prompt", Context.MODE_PRIVATE)
        val oldPrefs = prefs.all.toMap()
        val oldReview = reviewPrefs.all.toMap()
        val store = PreferenceReviewStore(context)
        val filter = IntentFilter(Intent.ACTION_VIEW).apply {
            addDataScheme("rustore")
            addDataAuthority("apps.rustore.ru", null)
            addDataPath("/app/com.divinegames.mmover", android.os.PatternMatcher.PATTERN_LITERAL)
        }
        val monitor = instrumentation.addMonitor(filter,
            Instrumentation.ActivityResult(Activity.RESULT_OK, null), true)
        try {
            prefs.edit().putBoolean("never_show_rating", true).commit()
            val seeded = ReviewRecord(sessions = 31, usageMs = 60 * ReviewPolicy.MINUTE,
                firstDay = "2026-10-28", multipleDays = true, alreadyReviewed = false,
                nextRequestAt = System.currentTimeMillis() + 2 * ReviewPolicy.DAY)
            store.write(seeded)
            ActivityScenario.launch<InfoActivity>(faqIntent()).use { scenario ->
                assertEquals(seeded, store.read()) // Opening FAQ itself never asks for a rating.
                onView(withId(R.id.rateAppButton)).perform(scrollTo(), click())
                awaitStorePage(scenario, monitor, expectedOpens = 1)
                assertEquals(1, monitor.hits)
                onView(withId(R.id.rateAppMessage)).check(matches(isDisplayed()))
                onView(withId(R.id.rateAppButton)).check(matches(isEnabled()))
                val after = store.read()
                assertEquals(seeded.copy(nextRequestAt = after.nextRequestAt), after)
                assertTrue(after.nextRequestAt > System.currentTimeMillis())
                assertTrue(prefs.getBoolean("never_show_rating", false))
                onView(withId(R.id.rateAppButton)).perform(scrollTo(), click())
                awaitStorePage(scenario, monitor, expectedOpens = 2)
                assertEquals(2, monitor.hits)
                onView(withId(R.id.rateAppMessage)).check(matches(isDisplayed()))
                val beforeRecreate = store.read()
                screenshot("faq-review-store-fallback")
                scenario.recreate()
                assertEquals(beforeRecreate, store.read())
                onView(withId(R.id.rateAppButton)).perform(scrollTo()).check(matches(isEnabled()))
                scenario.onActivity { assertEquals(View.GONE, it.findViewById<TextView>(R.id.rateAppMessage).visibility) }
            }
        } finally {
            instrumentation.removeMonitor(monitor)
            restore(prefs, oldPrefs)
            restore(reviewPrefs, oldReview)
        }
    }

    private fun awaitStorePage(scenario: ActivityScenario<InfoActivity>,
        monitor: Instrumentation.ActivityMonitor, expectedOpens: Int) {
        val deadline = android.os.SystemClock.elapsedRealtime() + 20_000
        while (android.os.SystemClock.elapsedRealtime() < deadline) {
            var ready = false
            scenario.onActivity {
                ready = monitor.hits == expectedOpens &&
                    it.findViewById<TextView>(R.id.rateAppMessage).text ==
                    it.getString(R.string.manual_review_store_opened)
            }
            if (ready) return
            android.os.SystemClock.sleep(50)
        }
        fail("Store fallback was not shown")
    }

    private fun restore(prefs: SharedPreferences, values: Map<String, *>) {
        val edit = prefs.edit().clear()
        values.forEach { (key, value) -> when (value) {
            is String -> edit.putString(key, value)
            is Boolean -> edit.putBoolean(key, value)
            is Int -> edit.putInt(key, value)
            is Long -> edit.putLong(key, value)
            is Float -> edit.putFloat(key, value)
            is Set<*> -> edit.putStringSet(key, value.filterIsInstance<String>().toSet())
        } }
        edit.commit()
    }

    private fun screenshot(name: String) {
        android.os.SystemClock.sleep(500)
        val bitmap = instrumentation.uiAutomation.takeScreenshot() ?: return
        val dir = File(context.getExternalFilesDir(null), "faq-review").apply { mkdirs() }
        File(dir, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
    }
}
