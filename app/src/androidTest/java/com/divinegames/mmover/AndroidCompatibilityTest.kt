package com.divinegames.mmover

import android.content.ComponentName
import android.content.res.Configuration
import android.content.pm.PackageManager
import android.os.Build
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import java.util.Locale

class AndroidCompatibilityTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext

    @Test fun optionalRuStoreGatewayAndComponentsRespectPlatformBoundary() {
        val supported = Build.VERSION.SDK_INT >= 23
        instrumentation.runOnMainSync {
            val gateway = createReviewGateway(context, detailedErrors = true)
            assertEquals(supported, gateway !is UnsupportedReviewGateway)
            if (!supported) {
                var failure: ReviewFailure? = null
                gateway.prepare({ fail("Android 5 must not prepare a native RuStore form") }, { failure = it })
                assertEquals(ReviewFailure.UNSUPPORTED_OS, failure)
                gateway.close()
                gateway.prepare({ fail("Closed gateway") }, { fail("Callback after close") })
            } else gateway.close()
        }
        assertEquals(supported, context.resources.getBoolean(R.bool.rustore_sdk_enabled))
        @Suppress("DEPRECATION")
        val activity = context.packageManager.getActivityInfo(ComponentName(context,
            "ru.rustore.sdk.activitylauncher.RuStoreActivityLauncher"), PackageManager.GET_DISABLED_COMPONENTS)
        @Suppress("DEPRECATION")
        val service = context.packageManager.getServiceInfo(ComponentName(context,
            "ru.rustore.sdk.metrics.internal.presentation.SendMetricsEventJobService"), PackageManager.GET_DISABLED_COMPONENTS)
        assertEquals(supported, activity.enabled)
        assertEquals(supported, service.enabled)
    }

    @Test fun robokassaDoesNotRequireRuStorePayComponentsOnAnyApi() {
        @Suppress("DEPRECATION")
        val flags=PackageManager.GET_DISABLED_COMPONENTS
        for(name in listOf("ru.rustore.sdk.pay.RuStorePayContentProvider","ru.rustore.sdk.imaging.ImageLoaderContentProvider")) {
            @Suppress("DEPRECATION")
            try {
                context.packageManager.getProviderInfo(ComponentName(context,name),flags)
                fail("Legacy payment provider must be absent: $name")
            } catch (_: PackageManager.NameNotFoundException) { }
        }
        for(name in listOf("ru.rustore.sdk.pay.internal.presentation.ui.PayActivity","com.divinegames.mmover.PurchaseReturnActivity")) {
            @Suppress("DEPRECATION")
            try {
                context.packageManager.getActivityInfo(ComponentName(context,name),flags)
                fail("Legacy payment activity must be absent: $name")
            } catch (_: PackageManager.NameNotFoundException) { }
        }
        assertEquals(BackendPaymentUrls.apiOrigin(BuildConfig.PURCHASE_ENVIRONMENT), BuildConfig.PURCHASE_BASE_URL)
    }

    @androidx.test.filters.SdkSuppress(maxSdkVersion = 22)
    @Test fun android5ManualReviewOpensWebPageAgainWithoutClaimingRating() {
        val filter = android.content.IntentFilter(android.content.Intent.ACTION_VIEW).apply {
            addDataScheme("https")
            addDataAuthority("www.rustore.ru", null)
        }
        val monitor = android.app.Instrumentation.ActivityMonitor(filter,
            android.app.Instrumentation.ActivityResult(android.app.Activity.RESULT_CANCELED, null), true)
        val store = PreferenceReviewStore(context)
        val before = store.read()
        store.write(before.copy(alreadyReviewed = false))
        instrumentation.addMonitor(monitor)
        try {
            val intent = android.content.Intent(context, InfoActivity::class.java)
                .putExtra("EXTRA_TEXT_RES_ID", R.string.faq_text)
            androidx.test.core.app.ActivityScenario.launch<InfoActivity>(intent).use { scenario ->
                repeat(2) { index ->
                    androidx.test.espresso.Espresso.onView(androidx.test.espresso.matcher.ViewMatchers.withId(R.id.rateAppButton))
                        .perform(androidx.test.espresso.action.ViewActions.scrollTo(), androidx.test.espresso.action.ViewActions.click())
                    assertEquals(index + 1, monitor.hits)
                    scenario.onActivity {
                        assertEquals(it.getString(R.string.manual_review_store_opened),
                            it.findViewById<android.widget.TextView>(R.id.rateAppMessage).text.toString())
                    }
                    assertFalse(store.read().alreadyReviewed)
                }
            }
        } finally {
            instrumentation.removeMonitor(monitor)
            store.write(before)
        }
    }

    @Test fun timerFormattingSupportsAllAppLanguagesOnThisAndroidVersion() {
        for (language in listOf("en", "ru", "de", "fr")) {
            val config = Configuration(context.resources.configuration).apply { setLocale(Locale.forLanguageTag(language)) }
            val localized = context.createConfigurationContext(config)
            assertEquals(language, localized.appLocale.language)
            assertEquals("00:30:00", localized.formatSessionTime(1800))
            assertEquals("23:59:00", localized.formatSessionTime(23 * 3600 + 59 * 60))
        }
    }
}
