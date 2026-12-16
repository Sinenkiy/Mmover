package com.divinegames.mmover

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.content.IntentFilter
import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.action.ViewActions.click
import androidx.test.espresso.action.ViewActions.scrollTo
import androidx.test.espresso.assertion.ViewAssertions.matches
import androidx.test.espresso.matcher.ViewMatchers.*
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleCallback
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Store navigation is intercepted, so this test never opens an account or submits a rating. */
@RunWith(AndroidJUnit4::class)
class ManualReviewNavigationTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private class FailureGateway(private val failure: ReviewFailure) : ReviewGateway {
        var calls = 0
        override fun prepare(onReady: (ReviewGateway.PreparedReview) -> Unit, onFailure: (ReviewFailure) -> Unit) {
            calls++; onFailure(failure)
        }
        override fun launch(review: ReviewGateway.PreparedReview, onFinished: (ReviewFailure?) -> Unit) = error("Unavailable form cannot launch")
        override fun close() {}
    }

    @Test fun quotaNavigatesToRuStoreOnceForEachExplicitTap() = withFaq(false) { scenario, gateway, monitor ->
        assertEquals(0, monitor.hits)
        onView(withId(R.id.rateAppButton)).perform(scrollTo(), click())
        assertEquals(1, gateway.calls)
        assertEquals(1, monitor.hits)
        onView(withId(R.id.rateAppMessage)).check(matches(withText(R.string.manual_review_store_opened)))
        onView(withId(R.id.rateAppButton)).perform(scrollTo(), click())
        assertEquals(2, gateway.calls)
        assertEquals(2, monitor.hits)
        scenario.recreate()
        assertEquals(2, monitor.hits)
    }

    @Test fun knownRatingSkipsNativeRequestAndNavigation() = withFaq(true) { _, gateway, monitor ->
        val before = PreferenceReviewStore(context).read()
        onView(withId(R.id.rateAppButton)).perform(scrollTo(), click())
        onView(withId(R.id.rateAppMessage)).check(matches(withText(R.string.manual_review_exists)))
        assertEquals(0, gateway.calls)
        assertEquals(0, monitor.hits)
        assertEquals(before, PreferenceReviewStore(context).read())
    }

    @Test fun unknownSdkFailureNavigatesToPublishedAppInsteadOfOnlyShowingAnError() =
        withFaq(false, ReviewFailure.UNAVAILABLE) { _, gateway, monitor ->
            onView(withId(R.id.rateAppButton)).perform(scrollTo(), click())
            assertEquals(1, gateway.calls)
            assertEquals(1, monitor.hits)
            onView(withId(R.id.rateAppMessage)).check(matches(withText(R.string.manual_review_store_opened)))
            assertFalse(PreferenceReviewStore(context).read().alreadyReviewed)
        }

    private fun withFaq(reviewed: Boolean, failure: ReviewFailure = ReviewFailure.RATE_LIMITED,
        block: (ActivityScenario<InfoActivity>, FailureGateway, Instrumentation.ActivityMonitor) -> Unit) {
        val store = PreferenceReviewStore(context)
        val saved = store.read()
        store.write(saved.copy(alreadyReviewed = reviewed))
        val gateway = FailureGateway(failure)
        val lifecycle = ActivityLifecycleMonitorRegistry.getInstance()
        val callback = ActivityLifecycleCallback { activity, stage ->
            if (activity is InfoActivity && stage == Stage.CREATED) {
                val controller = InfoActivity::class.java.getDeclaredField("manualReview")
                    .apply { isAccessible = true }.get(activity)
                ManualReviewController::class.java.getDeclaredField("gateway")
                    .apply { isAccessible = true }.set(controller, gateway)
            }
        }
        val filter = IntentFilter(Intent.ACTION_VIEW).apply {
            addDataScheme("rustore"); addDataAuthority("apps.rustore.ru", null)
            addDataPath("/app/com.divinegames.mmover", android.os.PatternMatcher.PATTERN_LITERAL)
        }
        val monitor = instrumentation.addMonitor(filter, Instrumentation.ActivityResult(Activity.RESULT_OK, null), true)
        lifecycle.addLifecycleCallback(callback)
        try {
            val intent = Intent(context, InfoActivity::class.java)
                .putExtra("EXTRA_TITLE_RES_ID", R.string.menu_faq)
                .putExtra("EXTRA_TEXT_RES_ID", R.string.faq_text)
            ActivityScenario.launch<InfoActivity>(intent).use { scenario ->
                onView(withId(R.id.rateAppButton)).perform(scrollTo()).check(matches(isEnabled()))
                block(scenario, gateway, monitor)
            }
        } finally {
            lifecycle.removeLifecycleCallback(callback)
            instrumentation.removeMonitor(monitor)
            store.write(saved)
        }
    }
}
