package com.divinegames.mmover

import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.widget.NestedScrollView
import androidx.lifecycle.Lifecycle
import androidx.preference.PreferenceManager
import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.action.ViewActions.click
import androidx.test.espresso.matcher.RootMatchers.isDialog
import androidx.test.espresso.matcher.ViewMatchers.withId
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleCallback
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import com.google.android.material.textfield.TextInputLayout
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Fake HTTPS boundary only. No email, payment, browser or advertising requests are made. */
@RunWith(AndroidJUnit4::class)
class LifetimePurchaseUiTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val app = context.applicationContext as MouseMoverApplication
    private val prefs = PreferenceManager.getDefaultSharedPreferences(context)
    private class Store : PurchaseJournalStore {
        var value = PurchaseJournal()
        override fun read() = value
        override fun write(value: PurchaseJournal): Boolean { this.value = value; return true }
    }
    private class Backend : PurchaseBackend {
        var email = "buyer@example.com"
        var paid = false
        var invoiceStatus = "pending"
        var boundDevice: String? = null
        val devices = mutableListOf<BackendDevice>()
        var requestCalls = 0
        var verifyCalls = 0
        var orderCalls = 0
        var activationCalls = 0
        var removalCalls = 0
        var logoutCalls = 0
        var deletionCodes = 0
        var deletionCalls = 0
        var finishOrder: ((Result<BackendOrder>) -> Unit)? = null
        private val token = "fake-token-for-purchase-ui-test-0000000000000000000000"
        private val userId = "fake-purchase-ui-user"
        private fun entitlement() = BackendEntitlement(paid, "test", "no_ads_forever",
            if (paid) "1403321267396106" else null, if (paid) 1795907706L else null)
        private fun session() = BackendSession(token, 604800, "test")
        fun orderValue() = BackendOrder("1403321267396106", "499.00", "RUB", invoiceStatus, "test", 1795890531, null)
        override fun requestCode(email: String, callback: (Result<BackendCodeChallenge>) -> Unit) {
            requestCalls++; this.email = email
            callback(Result.success(BackendCodeChallenge("fake-challenge-000000000000000000", 600)))
        }
        override fun verifyCode(email: String, challengeId: String, code: String, callback: (Result<BackendSession>) -> Unit) {
            verifyCalls++; callback(Result.success(session()))
        }
        override fun refreshSession(token: String, callback: (Result<BackendSession>) -> Unit) = callback(Result.success(session()))
        override fun logout(token: String, callback: (Result<Unit>) -> Unit) { logoutCalls++; callback(Result.success(Unit)) }
        override fun requestDeletionCode(token: String, callback: (Result<BackendCodeChallenge>) -> Unit) {
            assertEquals(this.token, token)
            deletionCodes++
            callback(Result.success(BackendCodeChallenge("fake-deletion-challenge-000000000000", 600)))
        }
        override fun deleteAccount(token: String, challengeId: String, code: String, callback: (Result<Unit>) -> Unit) {
            assertEquals(this.token, token)
            assertEquals("fake-deletion-challenge-000000000000", challengeId)
            deletionCalls++
            if (code != "654321") {
                callback(Result.failure(PurchaseBackendFailure(400, "invalid_or_expired_code")))
                return
            }
            devices.clear()
            boundDevice = null
            callback(Result.success(Unit))
        }
        override fun profile(token: String, callback: (Result<BackendProfile>) -> Unit) =
            callback(Result.success(BackendProfile(userId, email, entitlement(), 3, devices.toList())))
        override fun access(token: String, callback: (Result<BackendAccess>) -> Unit) {
            val now = System.currentTimeMillis() / 1000
            val active = paid && boundDevice != null
            callback(Result.success(BackendAccess(active, "test", "no_ads_forever", userId, boundDevice,
                now, now + 604800, if (active) "active" else if (paid) "device_not_activated" else "purchase_inactive", entitlement())))
        }
        override fun activate(token: String, deviceId: String, label: String, callback: (Result<BackendActivation>) -> Unit) {
            activationCalls++
            if (devices.none { it.deviceId == deviceId } && devices.size >= 3) {
                callback(Result.failure(PurchaseBackendFailure(409, "device_limit_reached"))); return
            }
            boundDevice = deviceId
            if (devices.none { it.deviceId == deviceId }) devices.add(BackendDevice(deviceId, label, System.currentTimeMillis() / 1000))
            callback(Result.success(BackendActivation(deviceId, "test", entitlement())))
        }
        override fun removeDevice(token: String, deviceId: String, callback: (Result<Unit>) -> Unit) {
            removalCalls++; devices.removeAll { it.deviceId == deviceId }
            if (boundDevice == deviceId) boundDevice = null
            callback(Result.success(Unit))
        }
        override fun createOrder(token: String, idempotencyKey: String, callback: (Result<BackendOrder>) -> Unit) {
            orderCalls++; finishOrder = callback
        }
        override fun order(token: String, invoiceId: String, callback: (Result<BackendOrder>) -> Unit) = callback(Result.success(orderValue()))
    }
    private val store = Store()
    private val backend = Backend()
    private fun newRepo() = LifetimePurchases("no_ads_forever", backend, store, MainThreadScheduler(), "test", "UI test device")

    @Test fun purchaseBrightnessUsesAppPreferenceAcrossRecreationAndResume() = withMain("ru") { scenario ->
        prefs.edit().putInt("brightness", 40).commit()
        scenario.onFrameActivity { activity ->
            // A pause may dim Main independently. The purchase window must read the setting.
            activity.window.attributes = activity.window.attributes.apply { screenBrightness = 0.02f }
            PurchaseOfferDialog().showNow(activity.supportFragmentManager, PurchaseOfferDialog.TAG)
            assertEquals(0.02f, activity.window.attributes.screenBrightness, 0.001f)
        }
        awaitOffer(scenario)
        scenario.onFrameActivity {
            assertEquals(0.4f, offer(it).requireDialog().window!!.attributes.screenBrightness, 0.001f)
        }
        openAccount(scenario)
        scenario.onFrameActivity {
            assertEquals(0.4f, fragment(it).requireDialog().window!!.attributes.screenBrightness, 0.001f)
        }
        scenario.recreate()
        awaitDialogFrame(scenario)
        scenario.onFrameActivity {
            assertEquals(0.4f, offer(it).requireDialog().window!!.attributes.screenBrightness, 0.001f)
            assertEquals(0.4f, fragment(it).requireDialog().window!!.attributes.screenBrightness, 0.001f)
        }
        scenario.moveToState(Lifecycle.State.STARTED)
        prefs.edit().putInt("brightness", 65).commit()
        scenario.moveToState(Lifecycle.State.RESUMED)
        awaitDialogFrame(scenario)
        scenario.onFrameActivity {
            assertEquals(0.65f, offer(it).requireDialog().window!!.attributes.screenBrightness, 0.001f)
            assertEquals(0.65f, fragment(it).requireDialog().window!!.attributes.screenBrightness, 0.001f)
        }
    }

    @Test fun reopeningAccountKeepsCodeCountdownThenRestoredDevicesWithoutAnotherPurchase() = withMain("ru") { scenario ->
        backend.paid = true
        backend.devices.add(BackendDevice("fake-existing-installation", "Other phone", 1795950222))
        open(scenario)
        scenario.onFrameActivity { activity ->
            val dialog = fragment(activity).requireDialog()
            dialog.findViewById<EditText>(R.id.purchaseEmail).setText(backend.email)
            dialog.findViewById<View>(R.id.purchaseRequestCode).performClick()
        }
        await(scenario) { app.lifetimePurchases.state.value.codeRequested &&
            app.lifetimePurchases.state.value.codeResendSeconds > 0 }
        val remaining = app.lifetimePurchases.state.value.codeResendSeconds
        closeAccount(scenario)
        awaitOffer(scenario)
        assertEquals(1, backend.requestCalls)
        assertEquals(0, backend.orderCalls)
        openAccount(scenario)
        scenario.onFrameActivity { activity ->
            val dialog = fragment(activity).requireDialog()
            assertEquals(backend.email, dialog.findViewById<EditText>(R.id.purchaseEmail).text.toString())
            assertEquals(View.VISIBLE, dialog.findViewById<View>(R.id.purchaseCodeSection).visibility)
            assertFalse(dialog.findViewById<View>(R.id.purchaseRequestCode).isEnabled)
            assertTrue(app.lifetimePurchases.state.value.codeResendSeconds in 1..remaining)
            dialog.findViewById<EditText>(R.id.purchaseCode).setText("123456")
            dialog.findViewById<View>(R.id.purchaseVerifyCode).performClick()
        }
        await(scenario) { app.lifetimePurchases.state.value.owned }
        val currentDeviceId = app.lifetimePurchases.state.value.currentDeviceId
        closeAccount(scenario)
        awaitOffer(scenario)
        await(scenario) { activity ->
            offer(activity).requireDialog().findViewById<TextView>(R.id.offerContinue).text.toString() ==
                activity.getString(R.string.purchase_manage_access)
        }
        openAccount(scenario)
        scenario.onFrameActivity { activity ->
            val dialog = fragment(activity).requireDialog()
            assertEquals(View.GONE, dialog.findViewById<View>(R.id.purchaseSignIn).visibility)
            assertEquals(View.GONE, dialog.findViewById<View>(R.id.purchaseBuy).visibility)
            assertEquals(2, dialog.findViewById<ViewGroup>(R.id.purchaseDeviceList).childCount)
            assertEquals(currentDeviceId, app.lifetimePurchases.state.value.currentDeviceId)
        }
        assertEquals(1, backend.requestCalls)
        assertEquals(1, backend.verifyCalls)
        assertEquals(0, backend.orderCalls)
        assertEquals(2, backend.devices.size)
        assertEquals(1, backend.devices.count { it.deviceId == currentDeviceId })
    }

    @Test fun allLanguagesHaveReadableScrollingStatesAndStableInsetsAfterRecreation() {
        for (language in listOf("en", "ru", "de", "fr")) withMain(language) { scenario ->
            openOffer(scenario)
            scenario.onFrameActivity { activity ->
                checkLayout(offer(activity).requireDialog().findViewById(R.id.offerRoot), "$language/offer",
                    R.id.offerColumn, R.id.offerScroll)
            }
            screenshot("$language-offer")
            openAccount(scenario)
            for (status in PurchaseStatus.entries) {
                currentPhase = "$language-${status.name.lowercase()}"
                scenario.onFrameActivity { activity ->
                    fragment(activity).render(LifetimePurchaseState(owned = status == PurchaseStatus.OWNED,
                        status = status, price = "499 ₽", configured = status != PurchaseStatus.DISABLED,
                        available = true, authenticated = status !in setOf(PurchaseStatus.LOGIN_REQUIRED, PurchaseStatus.CODE_SENT),
                        email = "buyer@example.com", codeRequested = status == PurchaseStatus.CODE_SENT,
                        currentDeviceId = "fake-current-installation-0000",
                        devices = if (status in setOf(PurchaseStatus.OWNED, PurchaseStatus.DEVICE_LIMIT))
                            listOf(BackendDevice("fake-device-one-000000", "A device with a longer name", 1795950222)) else emptyList()))
                }
                instrumentation.waitForIdleSync(); SystemClock.sleep(60)
                if (status == PurchaseStatus.CODE_SENT) awaitVisibleInput(scenario, R.id.purchaseCode)
                scenario.onFrameActivity { activity ->
                    val root = fragment(activity).requireDialog().findViewById<View>(R.id.purchaseRoot)
                    checkLayout(root, "$language/$status")
                    if (status == PurchaseStatus.CODE_SENT) {
                        assertTrue("$language code receives focus", root.findViewById<View>(R.id.purchaseCode).hasFocus())
                        assertTrue("$language focused code stays inside scroll viewport", inputFullyVisible(root, R.id.purchaseCode))
                    }
                }
                if (status in setOf(PurchaseStatus.CODE_SENT, PurchaseStatus.PENDING, PurchaseStatus.OWNED, PurchaseStatus.DEVICE_LIMIT)) {
                    awaitDialogFrame(scenario)
                    screenshot("$language-${status.name.lowercase()}")
                }
            }
            // Compare equivalent system-bar-only states, not a pre-IME frame with a
            // post-recreation keyboard frame. OTP focus/IME is verified separately below.
            hideKeyboardAndAwaitInsets(scenario)
            var padding = Rect()
            scenario.onFrameActivity { activity ->
                val root = fragment(activity).requireDialog().findViewById<View>(R.id.purchaseRoot)
                padding = Rect(root.paddingLeft, root.paddingTop, root.paddingRight, root.paddingBottom)
                val insets = ViewCompat.getRootWindowInsets(root)!!
                repeat(3) { ViewCompat.dispatchApplyWindowInsets(root, insets) }
                assertEquals(padding, Rect(root.paddingLeft, root.paddingTop, root.paddingRight, root.paddingBottom))
            }
            scenario.recreate()
            await(scenario) { it.supportFragmentManager.findFragmentByTag(LifetimePurchaseDialog.TAG)?.isResumed == true }
            hideKeyboardAndAwaitInsets(scenario)
            scenario.onFrameActivity { activity ->
                val root = fragment(activity).requireDialog().findViewById<View>(R.id.purchaseRoot)
                assertEquals(padding, Rect(root.paddingLeft, root.paddingTop, root.paddingRight, root.paddingBottom))
                val scroll = root.findViewById<NestedScrollView>(R.id.purchaseScroll)
                scroll.fullScroll(View.FOCUS_DOWN)
            }
            instrumentation.waitForIdleSync()
            scenario.onFrameActivity { activity ->
                val close = fragment(activity).requireDialog().findViewById<View>(R.id.purchaseClose)
                val rect = Rect(); assertTrue("Close remains visible while scrolling", close.getGlobalVisibleRect(rect))
                assertEquals(close.height, rect.height())
                close.performClick()
            }
            await(scenario) { it.supportFragmentManager.findFragmentByTag(LifetimePurchaseDialog.TAG) == null }
        }
    }

    @Test fun legalButtonsOpenLocalDocumentsAndReturnToOfferWithoutAnAccount() = withMain("en") { scenario ->
        fun chooser(activity: MainActivity) =
            offer(activity).childFragmentManager.findFragmentByTag(PurchaseLegalDialog.TAG) as? PurchaseLegalDialog
        fun reader(activity: MainActivity) =
            chooser(activity)?.childFragmentManager?.findFragmentByTag(LegalReaderDialog.TAG) as? LegalReaderDialog

        openOffer(scenario)
        scenario.onFrameActivity { offer(it).requireDialog().findViewById<View>(R.id.offerLegal).performClick() }
        await(scenario) { chooser(it)?.isResumed == true }
        scenario.onFrameActivity {
            val dialog = requireNotNull(chooser(it)).requireDialog()
            assertEquals("Terms and privacy", dialog.findViewById<TextView>(R.id.legalTitle).text.toString())
        }
        for ((button, heading) in listOf(
            R.id.legalTerms to "Условия покупки и публичная оферта",
            R.id.legalPrivacy to "Политика конфиденциальности"
        )) {
            scenario.onFrameActivity {
                requireNotNull(chooser(it)).requireDialog().findViewById<View>(button).performClick()
            }
            await(scenario) { activity ->
                val body = reader(activity)?.dialog?.findViewById<LinearLayout>(R.id.readerBody)
                body != null && body.childCount > 1 && body.height > 0 && !body.isLayoutRequested
            }
            scenario.onFrameActivity {
                val dialog = requireNotNull(reader(it)).requireDialog()
                val body = dialog.findViewById<LinearLayout>(R.id.readerBody)
                assertEquals(heading, (body.getChildAt(1) as TextView).text.toString())
                val scroll = dialog.findViewById<NestedScrollView>(R.id.readerScroll)
                val contents = (0 until body.childCount).map { i -> body.getChildAt(i) as TextView }
                    .first { row -> row.text.toString() == "На этой странице" }
                val firstLink = body.getChildAt(body.indexOfChild(contents) + 1)
                scroll.scrollTo(0, contents.top)
                val before = scroll.scrollY
                assertTrue(firstLink.performClick())
                assertTrue(scroll.scrollY > before)
                dialog.findViewById<View>(R.id.readerBack).performClick()
                assertEquals(before, scroll.scrollY)
                dialog.findViewById<View>(R.id.readerBack).performClick()
            }
            await(scenario) { reader(it) == null && chooser(it)?.isResumed == true }
        }
        scenario.onFrameActivity {
            requireNotNull(chooser(it)).requireDialog().findViewById<View>(R.id.legalClose).performClick()
        }
        awaitOffer(scenario)
        scenario.onFrameActivity {
            assertNull(chooser(it))
            assertEquals(0, backend.requestCalls)
            assertEquals(0, backend.orderCalls)
        }
    }

    @Test fun offerOpensSeparateAccountWithoutSendingEmailOrOrderingAndShortCodeNeverReachesBackend() = withMain("ru") { scenario ->
        openOffer(scenario)
        scenario.onFrameActivity { activity ->
            val dialog = offer(activity).requireDialog()
            assertNull(dialog.findViewById<View>(R.id.purchaseEmail))
            assertNull(dialog.findViewById<View>(R.id.purchaseDevicesSection))
            assertNull(dialog.findViewById<View>(R.id.purchaseStatus))
            assertNull(dialog.findViewById<View>(R.id.purchaseRequestCode))
            assertTrue(dialog.findViewById<View>(R.id.offerLegal).isShown)
            assertNull(activity.supportFragmentManager.findFragmentByTag(LifetimePurchaseDialog.TAG))
            assertEquals(0, backend.requestCalls)
            assertEquals(0, backend.orderCalls)
        }
        openAccount(scenario)
        scenario.onFrameActivity { activity ->
            val dialog = fragment(activity).requireDialog()
            assertTrue(dialog.findViewById<View>(R.id.purchaseEmail).isShown)
            assertEquals(View.GONE, dialog.findViewById<View>(R.id.purchaseBuy).visibility)
            assertTrue(offer(activity).isAdded)
            assertEquals(0, backend.requestCalls)
            assertEquals(0, backend.orderCalls)
        }
        scenario.onFrameActivity { activity ->
            val dialog = fragment(activity).requireDialog()
            dialog.findViewById<EditText>(R.id.purchaseEmail).setText("buyer@example.com")
            dialog.findViewById<View>(R.id.purchaseRequestCode).performClick()
        }
        await(scenario) { app.lifetimePurchases.state.value.status == PurchaseStatus.CODE_SENT }
        scenario.onFrameActivity { activity ->
            val dialog = fragment(activity).requireDialog()
            dialog.findViewById<EditText>(R.id.purchaseCode).setText("12345")
            dialog.findViewById<View>(R.id.purchaseVerifyCode).performClick()
            assertNotNull(dialog.findViewById<TextInputLayout>(R.id.purchaseCodeLayout).error)
            assertEquals(0, backend.verifyCalls)
            dialog.findViewById<EditText>(R.id.purchaseCode).setText("123456")
            dialog.findViewById<View>(R.id.purchaseVerifyCode).performClick()
        }
        await(scenario) { app.lifetimePurchases.state.value.authenticated && app.lifetimePurchases.state.value.status == PurchaseStatus.READY }
        assertEquals(1, backend.requestCalls)
        assertEquals(1, backend.verifyCalls)
        assertFalse(app.lifetimePurchases.state.value.owned)
        scenario.onFrameActivity { activity ->
            val dialog = fragment(activity).requireDialog()
            assertEquals(View.GONE, dialog.findViewById<View>(R.id.purchaseSignIn).visibility)
            assertTrue(dialog.findViewById<EditText>(R.id.purchaseCode).text.isEmpty())
            val email = dialog.findViewById<TextView>(R.id.purchaseAccountEmail)
            assertTrue(email.isShown)
            assertEquals(backend.email, email.text.toString())
            assertEquals(ViewGroup.LayoutParams.MATCH_PARENT, email.layoutParams.width)
            assertEquals(View.TEXT_ALIGNMENT_CENTER, email.textAlignment)
            assertEquals(Gravity.CENTER_HORIZONTAL, email.gravity and Gravity.HORIZONTAL_GRAVITY_MASK)
        }
    }

    @Test fun codeIsVisibleAndResendWaitSurvivesRecreationWithoutAnotherEmail() = withMain("ru") { scenario ->
        open(scenario)
        scenario.onFrameActivity { activity ->
            val dialog = fragment(activity).requireDialog()
            assertEquals(View.GONE, dialog.findViewById<View>(R.id.purchaseRefresh).visibility)
            dialog.findViewById<EditText>(R.id.purchaseEmail).setText("buyer@example.com")
            dialog.findViewById<View>(R.id.purchaseRequestCode).performClick()
        }
        currentPhase = "ru-code-before-recreation"
        await(scenario) { app.lifetimePurchases.state.value.codeRequested }
        awaitVisibleInput(scenario, R.id.purchaseCode)
        scenario.onFrameActivity { activity ->
            val dialog = fragment(activity).requireDialog()
            assertTrue(dialog.findViewById<View>(R.id.purchaseCode).hasFocus())
            assertNull("Account entry does not contain the offer illustration", dialog.findViewById<View>(R.id.purchaseHero))
            val resend = dialog.findViewById<TextView>(R.id.purchaseRequestCode)
            assertFalse(resend.isEnabled)
            assertTrue(resend.text.toString().contains(":"))
            resend.performClick()
            assertEquals(1, backend.requestCalls)
        }
        val before = app.lifetimePurchases.state.value.codeResendSeconds
        assertTrue(before in 1..60)
        scenario.recreate()
        currentPhase = "ru-code-after-recreation"
        awaitVisibleInput(scenario, R.id.purchaseCode)
        scenario.onFrameActivity { activity ->
            val dialog = fragment(activity).requireDialog()
            assertEquals("buyer@example.com", dialog.findViewById<EditText>(R.id.purchaseEmail).text.toString())
            assertFalse(dialog.findViewById<View>(R.id.purchaseRequestCode).isEnabled)
            assertTrue(app.lifetimePurchases.state.value.codeResendSeconds in 1..before)
            assertEquals(1, backend.requestCalls)
        }
        awaitDialogFrame(scenario)
        screenshot("ru-code-countdown-after-recreation")
    }

    @Test fun cursorRequestDoesNotContinueScrollingAfterFieldIsRevealed() = withMain("ru") { scenario ->
        open(scenario)
        scenario.onFrameActivity { activity ->
            val dialog = fragment(activity).requireDialog()
            dialog.findViewById<EditText>(R.id.purchaseEmail).setText("buyer@example.com")
            dialog.findViewById<View>(R.id.purchaseRequestCode).performClick()
        }
        awaitVisibleInput(scenario, R.id.purchaseCode)
        currentPhase = "ru-cursor-request-after-reveal"
        var viewportHeight = 0
        scenario.onFrameActivity { activity ->
            val dialog = fragment(activity).requireDialog()
            val scroll = dialog.findViewById<NestedScrollView>(R.id.purchaseScroll)
            val field = dialog.findViewById<View>(R.id.purchaseCodeLayout)
            // Reproduce a keyboard-constrained viewport on every emulator, independent of which
            // Gboard promo is currently visible, without extending beneath the actual IME.
            viewportHeight = minOf(scroll.height, field.height + 2 * scroll.verticalFadingEdgeLength + 8)
            scroll.layoutParams = (scroll.layoutParams as android.widget.LinearLayout.LayoutParams).apply {
                height = viewportHeight
                weight = 0f
            }
        }
        await(scenario) { activity ->
            fragment(activity).requireDialog().findViewById<View>(R.id.purchaseScroll).height == viewportHeight
        }
        var correctedScroll = 0
        scenario.onFrameActivity { activity ->
            val dialog = fragment(activity).requireDialog()
            val root = dialog.findViewById<View>(R.id.purchaseRoot)
            val scroll = dialog.findViewById<NestedScrollView>(R.id.purchaseScroll)
            val code = dialog.findViewById<EditText>(R.id.purchaseCode)
            val field = dialog.findViewById<View>(R.id.purchaseCodeLayout)
            scroll.scrollTo(0, 0)
            assertFalse("Setup puts the focused code below the viewport", inputFullyVisible(root, R.id.purchaseCode))
            assertTrue("Actual TextView cursor request scrolls the parent", code.bringPointIntoView(0))
            // This is the same public rectangle request used after an IME viewport change.
            field.requestRectangleOnScreen(Rect(0, 0, field.width, field.height), true)
            assertTrue("Immediate reveal shows the entire code", inputFullyVisible(root, R.id.purchaseCode))
            correctedScroll = scroll.scrollY
        }
        // Await a stable, drawn field rather than accepting its first correct pre-animation frame.
        awaitVisibleInput(scenario, R.id.purchaseCode)
        scenario.onFrameActivity { activity ->
            val root = fragment(activity).requireDialog().findViewById<View>(R.id.purchaseRoot)
            assertEquals("An old cursor animation must not move the revealed field", correctedScroll,
                root.findViewById<NestedScrollView>(R.id.purchaseScroll).scrollY)
            assertTrue(inputFullyVisible(root, R.id.purchaseCode))
        }
    }

    @Test fun pendingNeverGrantsAccessThenConfirmedRestoreReleasesAdsAndRefundRevokes() = withMain("ru") { scenario ->
        scenario.onFrameActivity { activity ->
            activity.findViewById<View>(R.id.playPauseButton).performClick()
            for ((field, id) in listOf("top" to R.id.ad_view_container_top, "bottom" to R.id.ad_view_container_bottom)) {
                val banner = com.yandex.mobile.ads.banner.BannerAdView(activity)
                activity.findViewById<ViewGroup>(id).addView(banner)
                MainAdsController::class.java.getDeclaredField(field).apply { isAccessible = true }.set(activity.adsController, banner)
            }
        }
        open(scenario)
        signIn(scenario)
        scenario.onFrameActivity { activity ->
            assertEquals(activity.getString(R.string.motion_start), activity.findViewById<TextView>(R.id.playPauseButton).text.toString())
            val buy = fragment(activity).requireDialog().findViewById<View>(R.id.purchaseBuy)
            buy.performClick(); buy.performClick()
            assertEquals(1, backend.orderCalls)
            backend.finishOrder!!(Result.success(backend.orderValue()))
        }
        await(scenario) { app.lifetimePurchases.state.value.status == PurchaseStatus.PENDING }
        assertFalse(app.lifetimePurchases.state.value.owned)
        scenario.recreate()
        await(scenario) { it.supportFragmentManager.findFragmentByTag(LifetimePurchaseDialog.TAG)?.isResumed == true }
        scenario.onFrameActivity { activity ->
            backend.paid = true; backend.invoiceStatus = "paid"
            fragment(activity).requireDialog().findViewById<View>(R.id.purchaseRefresh).performClick()
        }
        await(scenario) { app.lifetimePurchases.state.value.owned && it.findViewById<View>(R.id.ad_view_container_top).visibility == View.GONE }
        scenario.onFrameActivity { activity ->
            assertFalse(activity.adsController.diagnostics.sdkInitializationStarted)
            assertFalse(activity.adsController.diagnostics.rewardedLoading)
            assertFalse(activity.adsController.diagnostics.rewardedLoaded)
            for (id in listOf(R.id.ad_view_container_top, R.id.ad_view_container_bottom)) {
                val container = activity.findViewById<ViewGroup>(id)
                assertEquals(0, container.childCount); assertEquals(View.GONE, container.visibility)
            }
        }
        closePurchase(scenario)
        scenario.onFrameActivity { activity ->
            activity.findViewById<View>(R.id.modeSwitch).performClick()
            assertTrue(prefs.getBoolean("stealth_mode_enabled", false))
            assertTrue(activity.canUseSessionTimer())
            assertEquals("", prefs.getString(PreferenceRewardAccessStore.TIMER_DATE, ""))
            assertEquals("", prefs.getString("last_stealth_activation_date", ""))
            app.lifetimePurchases.onBackground(); app.lifetimePurchases = newRepo()
        }
        scenario.recreate(); await(scenario) { it.window.decorView.hasWindowFocus() }
        scenario.onFrameActivity {
            assertTrue(app.lifetimePurchases.state.value.owned)
            backend.paid = false; backend.invoiceStatus = "refunded"
            app.lifetimePurchases.restore()
        }
        await(scenario) { !app.lifetimePurchases.state.value.owned && it.findViewById<View>(R.id.ad_view_container_top).visibility == View.VISIBLE }
        assertEquals(1, backend.orderCalls)
    }

    @Test fun activeAccessStartsWithOneLargerStatusCardAndRestoresDeletionHeading() = withMain("ru") { scenario ->
        backend.paid = true
        open(scenario)
        signIn(scenario, PurchaseStatus.OWNED)
        awaitDialogFrame(scenario)
        scenario.onFrameActivity { activity ->
            val dialog = fragment(activity).requireDialog()
            val content = dialog.findViewById<LinearLayout>(R.id.purchaseContent)
            val status = dialog.findViewById<TextView>(R.id.purchaseStatus)
            val badge = dialog.findViewById<TextView>(R.id.purchaseBadge)
            val metrics = status.resources.displayMetrics
            assertEquals(View.GONE, dialog.findViewById<View>(R.id.purchaseAccountIcon).visibility)
            assertEquals(View.GONE, badge.visibility)
            assertEquals(View.GONE, dialog.findViewById<View>(R.id.purchaseCompactTitle).visibility)
            assertEquals(Gravity.TOP, content.gravity and Gravity.VERTICAL_GRAVITY_MASK)
            assertEquals(content.paddingTop, dialog.findViewById<View>(R.id.purchaseAccount).top)
            assertTrue(status.isShown)
            assertTrue(ViewCompat.isAccessibilityHeading(status))
            assertEquals(activity.getString(R.string.purchase_owned), status.text.toString())
            assertEquals(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 18f, metrics), status.textSize, 0.5f)
            assertTrue(dialog.findViewById<View>(R.id.purchaseSignedIn).isShown)
            assertTrue(dialog.findViewById<View>(R.id.purchaseDevicesSection).isShown)
            dialog.findViewById<View>(R.id.purchaseDeleteAccount).performClick()
            assertTrue(badge.isShown)
            assertEquals(activity.getString(R.string.purchase_delete_title), badge.text.toString())
            assertFalse(ViewCompat.isAccessibilityHeading(status))
            assertEquals(Gravity.CENTER_VERTICAL, content.gravity and Gravity.VERTICAL_GRAVITY_MASK)
            assertEquals(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 16f, metrics), status.textSize, 0.5f)
            dialog.findViewById<View>(R.id.deletionCancel).performClick()
            assertEquals(View.GONE, badge.visibility)
            assertTrue(status.isShown)
            assertEquals(Gravity.TOP, content.gravity and Gravity.VERTICAL_GRAVITY_MASK)
        }
    }

    @Test fun deletionNeedsSeparateCodeAndExplicitTapThenClearsAccountAndRestoresPurchaseOnLogin() = withMain("ru") { scenario ->
        backend.paid = true
        open(scenario)
        signIn(scenario, PurchaseStatus.OWNED)
        val installation = store.value.installationId
        scenario.onFrameActivity { activity ->
            val dialog = fragment(activity).requireDialog()
            dialog.findViewById<View>(R.id.purchaseDeleteAccount).performClick()
            assertTrue(dialog.findViewById<View>(R.id.deletionExplanation).isShown)
            assertFalse(dialog.findViewById<View>(R.id.purchaseLogout).isShown)
            assertEquals(0, backend.deletionCodes)
            dialog.findViewById<View>(R.id.deletionCancel).performClick()
            assertTrue(dialog.findViewById<View>(R.id.purchaseLogout).isShown)
            assertTrue(app.lifetimePurchases.state.value.owned)
            dialog.findViewById<View>(R.id.purchaseDeleteAccount).performClick()
            dialog.findViewById<View>(R.id.deletionRequest).performClick()
        }
        await(scenario) { app.lifetimePurchases.state.value.deletionCodeRequested }
        scenario.onFrameActivity { activity ->
            val dialog = fragment(activity).requireDialog()
            assertEquals(1, backend.deletionCodes)
            assertTrue(app.lifetimePurchases.state.value.deletionResendSeconds > 0)
            assertFalse(dialog.findViewById<View>(R.id.deletionRequest).isEnabled)
            assertFalse(dialog.findViewById<View>(R.id.purchaseBuy).isShown)
            val code = dialog.findViewById<EditText>(R.id.deletionCode)
            assertTrue(code.isShown)
            code.setText("12345")
            assertFalse(dialog.findViewById<View>(R.id.deletionConfirm).isEnabled)
            code.setText("123456")
            assertEquals(0, backend.deletionCalls)
            dialog.findViewById<View>(R.id.deletionConfirm).performClick()
        }
        await(scenario) { app.lifetimePurchases.state.value.errorCode == "invalid_or_expired_code" }
        assertTrue(app.lifetimePurchases.state.value.owned)
        scenario.recreate()
        awaitDialogFrame(scenario)
        scenario.onFrameActivity { activity ->
            val dialog = fragment(activity).requireDialog()
            val code = dialog.findViewById<EditText>(R.id.deletionCode)
            assertTrue(code.isShown)
            assertEquals(0, code.length())
            assertEquals(1, backend.deletionCodes)
            code.setText("654321")
            assertEquals(1, backend.deletionCalls)
            assertTrue(dialog.findViewById<View>(R.id.deletionConfirm).isEnabled)
            dialog.findViewById<View>(R.id.deletionConfirm).performClick()
        }
        await(scenario) { app.lifetimePurchases.state.value.accountDeleted }
        assertFalse(app.lifetimePurchases.state.value.owned)
        assertNull(store.value.session)
        assertNull(store.value.access)
        assertNotEquals(installation, store.value.installationId)
        scenario.onFrameActivity { activity ->
            val dialog = fragment(activity).requireDialog()
            assertTrue(dialog.findViewById<View>(R.id.purchaseSignIn).isShown)
            assertFalse(dialog.findViewById<View>(R.id.purchaseDeleteAccount).isShown)
            assertEquals(0, dialog.findViewById<EditText>(R.id.purchaseEmail).length())
            assertEquals(0, dialog.findViewById<EditText>(R.id.deletionCode).length())
            assertEquals(activity.getString(R.string.purchase_deleted), dialog.findViewById<TextView>(R.id.purchaseStatus).text.toString())
        }
        signIn(scenario, PurchaseStatus.OWNED)
        assertEquals(0, backend.orderCalls)
        assertEquals(0, backend.logoutCalls)
        assertEquals(2, backend.deletionCalls)
        assertEquals(store.value.installationId, backend.devices.single().deviceId)
    }

    @Test fun deviceLimitShowsDevicesAndDisconnectFreesPlaceWithoutAnotherPurchase() = withMain("en") { scenario ->
        backend.paid = true
        repeat(3) { backend.devices.add(BackendDevice("fake-other-device-00000$it", "Device ${it + 1}", 1795950222)) }
        open(scenario); signIn(scenario, PurchaseStatus.DEVICE_LIMIT)
        scenario.onFrameActivity { activity ->
            val dialog = fragment(activity).requireDialog()
            assertEquals(View.GONE, dialog.findViewById<View>(R.id.purchaseBuy).visibility)
            assertTrue(dialog.findViewById<View>(R.id.purchaseDeleteAccount).isShown)
            val rows = dialog.findViewById<ViewGroup>(R.id.purchaseDeviceList)
            assertEquals(3, rows.childCount)
            val first = rows.getChildAt(0) as ViewGroup
            first.getChildAt(first.childCount - 1).performClick()
        }
        onView(withId(android.R.id.button1)).inRoot(isDialog()).perform(click())
        await(scenario) { app.lifetimePurchases.state.value.owned }
        assertEquals(1, backend.removalCalls)
        assertEquals(3, backend.devices.size)
        assertEquals(0, backend.orderCalls)
        scenario.onFrameActivity { activity ->
            fragment(activity).requireDialog().findViewById<View>(R.id.purchaseLogout).performClick()
        }
        onView(withId(android.R.id.button1)).inRoot(isDialog()).perform(click())
        await(scenario) { !app.lifetimePurchases.state.value.authenticated && !app.lifetimePurchases.state.value.owned }
        assertTrue("Signing out does not cancel the account purchase", backend.paid)
        assertEquals(1, backend.logoutCalls)
    }

    @Test fun sameDeviceLabelAtLimitDoesNotGrantAccessButDailyTimerRemainsIndependent() = withMain("en") { scenario ->
        backend.paid = true
        val oldInstallation = "fake-old-installation-same-label"
        val currentInstallation = app.lifetimePurchases.state.value.currentDeviceId
        backend.devices.add(BackendDevice(oldInstallation, "UI test device", 1795950222))
        repeat(2) { backend.devices.add(BackendDevice("fake-other-device-00000$it", "Device ${it + 1}", 1795950222)) }
        prefs.edit().putString(PreferenceRewardAccessStore.TIMER_DATE, java.time.LocalDate.now().toString())
            .putBoolean(PreferenceRewardAccessStore.TIMER_ENABLED, true).commit()
        scenario.onFrameActivity { activity ->
            // Real banner views, without loading ads, prove the verified transition disposes them.
            for ((field, id) in listOf("top" to R.id.ad_view_container_top, "bottom" to R.id.ad_view_container_bottom)) {
                val banner = com.yandex.mobile.ads.banner.BannerAdView(activity)
                activity.findViewById<ViewGroup>(id).addView(banner)
                MainAdsController::class.java.getDeclaredField(field).apply { isAccessible = true }
                    .set(activity.adsController, banner)
            }
        }
        open(scenario); signIn(scenario, PurchaseStatus.DEVICE_LIMIT)
        scenario.onFrameActivity { activity ->
            val state = app.lifetimePurchases.state.value
            assertFalse(state.owned)
            assertFalse(state.devices.any { it.deviceId == currentInstallation })
            val dialog = fragment(activity).requireDialog()
            val rows = dialog.findViewById<ViewGroup>(R.id.purchaseDeviceList)
            val oldRow = rows.getChildAt(0) as ViewGroup
            assertEquals("UI test device", (oldRow.getChildAt(0) as TextView).text.toString())
            assertEquals(activity.getString(R.string.purchase_badge_device_limit),
                dialog.findViewById<TextView>(R.id.purchaseBadge).text.toString())
            for (id in listOf(R.id.purchaseHero, R.id.purchaseBenefits)) {
                assertNull("The account screen does not repeat marketing content", dialog.findViewById<View>(id))
            }
            assertEquals("The device limit focuses on restoring access", View.GONE,
                dialog.findViewById<View>(R.id.purchaseBuy).visibility)
            assertEquals(activity.getString(R.string.purchase_device_identifier, oldInstallation.takeLast(8)),
                (oldRow.getChildAt(1) as TextView).text.toString())
            assertTrue("The limit message identifies this unactivated installation",
                dialog.findViewById<TextView>(R.id.purchaseDevicesHint).text.contains(currentInstallation.takeLast(8)))
        }
        closePurchase(scenario)
        scenario.onFrameActivity { activity ->
            for (id in listOf(R.id.ad_view_container_top, R.id.ad_view_container_bottom)) {
                assertEquals(View.VISIBLE, activity.findViewById<View>(id).visibility)
                assertEquals(1, activity.findViewById<ViewGroup>(id).childCount)
            }
            assertTrue("Only today's timer reward is available", activity.canUseSessionTimer())
            activity.findViewById<View>(R.id.modeSwitch).performClick()
            assertFalse("A timer reward does not enable stealth", prefs.getBoolean("stealth_mode_enabled", false))
        }
        onView(withId(R.id.rewardCancel)).inRoot(isDialog()).perform(
            androidx.test.espresso.action.ViewActions.scrollTo(), click())
        scenario.onFrameActivity { it.findViewById<View>(R.id.timerButton).performClick() }
        await(scenario) { it.supportFragmentManager.findFragmentByTag(SessionTimerDialogFragment.TAG)?.isResumed == true }
        scenario.onFrameActivity { activity ->
            val timer = activity.supportFragmentManager.findFragmentByTag(SessionTimerDialogFragment.TAG) as SessionTimerDialogFragment
            assertEquals(activity.getString(R.string.session_timer_apply),
                timer.requireDialog().findViewById<TextView>(R.id.timerApply).text.toString())
            timer.requireDialog().findViewById<View>(R.id.timerPreset30).performClick()
            timer.requireDialog().findViewById<View>(R.id.timerApply).performClick()
        }
        await(scenario) { it.supportFragmentManager.findFragmentByTag(SessionTimerDialogFragment.TAG) == null }
        scenario.onFrameActivity {
            assertEquals(30, it.sessionTimer.state.minutes)
            prefs.edit().putString(PreferenceRewardAccessStore.TIMER_DATE, "")
                .putBoolean(PreferenceRewardAccessStore.TIMER_ENABLED, false).commit()
            assertFalse("No permanent access was inferred from the model name", it.canUseSessionTimer())
        }
        open(scenario)
        await(scenario) { app.lifetimePurchases.state.value.status == PurchaseStatus.DEVICE_LIMIT }
        scenario.onFrameActivity { activity ->
            val rows = fragment(activity).requireDialog().findViewById<ViewGroup>(R.id.purchaseDeviceList)
            val oldRow = rows.getChildAt(0) as ViewGroup
            oldRow.getChildAt(oldRow.childCount - 1).performClick()
        }
        onView(withId(android.R.id.button1)).inRoot(isDialog()).perform(click())
        await(scenario) { app.lifetimePurchases.state.value.owned &&
            it.findViewById<View>(R.id.ad_view_container_bottom).visibility == View.GONE }
        assertEquals(1, backend.removalCalls)
        assertEquals(0, backend.orderCalls)
        assertEquals(3, backend.devices.size)
        assertFalse(backend.devices.any { it.deviceId == oldInstallation })
        assertEquals(1, backend.devices.count { it.deviceId == currentInstallation })
        closePurchase(scenario)
        assertMainUsesVerifiedPermanentAccess(scenario)
    }

    @Test fun exactCurrentInstallationAtFullRosterSignsInWithoutRemovingOrBuyingAgain() = withMain("en") { scenario ->
        backend.paid = true
        val currentInstallation = app.lifetimePurchases.state.value.currentDeviceId
        backend.devices.add(BackendDevice(currentInstallation, "UI test device", 1795950222))
        repeat(2) { backend.devices.add(BackendDevice("fake-other-device-00000$it", "Device ${it + 1}", 1795950222)) }
        assertNull("The new login has not bound a device yet", backend.boundDevice)
        open(scenario); signIn(scenario, PurchaseStatus.OWNED)
        await(scenario) { it.findViewById<View>(R.id.ad_view_container_bottom).visibility == View.GONE }
        scenario.onFrameActivity { activity ->
            val rows = fragment(activity).requireDialog().findViewById<ViewGroup>(R.id.purchaseDeviceList)
            val currentRow = rows.getChildAt(0) as ViewGroup
            assertEquals(activity.getString(R.string.purchase_device_current),
                (currentRow.getChildAt(1) as TextView).text.toString())
        }
        assertEquals(1, backend.activationCalls)
        assertEquals(currentInstallation, backend.boundDevice)
        assertEquals(3, backend.devices.size)
        assertEquals(1, backend.devices.count { it.deviceId == currentInstallation })
        assertEquals(0, backend.removalCalls)
        assertEquals(0, backend.orderCalls)
        closePurchase(scenario)
        assertMainUsesVerifiedPermanentAccess(scenario)
    }

    @Test fun loggingOutClearsPaidTimerAndLeavesOrdinaryStartFreeButNewTimerSelectionGated() = withMain("en") { scenario ->
        backend.paid = true
        open(scenario); signIn(scenario, PurchaseStatus.OWNED)
        closePurchase(scenario)
        configureTimerThroughUi(scenario, R.id.timerPreset15)
        scenario.onFrameActivity { activity ->
            assertEquals("A purchase must not manufacture a daily timer reward", "",
                prefs.getString(PreferenceRewardAccessStore.TIMER_DATE, ""))
            activity.findViewById<View>(R.id.playPauseButton).performClick()
            assertEquals(SessionTimerController.Phase.RUNNING, activity.sessionTimer.state.phase)
        }
        // Opening the real account screen stops the running session before logout.
        open(scenario)
        scenario.onFrameActivity { activity ->
            assertFalse(activity.sessionTimer.state.sessionRunning)
            fragment(activity).requireDialog().findViewById<View>(R.id.purchaseLogout).performClick()
        }
        onView(withId(android.R.id.button1)).inRoot(isDialog()).perform(click())
        await(scenario) { !app.lifetimePurchases.state.value.authenticated &&
            !app.lifetimePurchases.state.value.owned && it.sessionTimer.state.minutes == 0 }
        closePurchase(scenario)
        scenario.onFrameActivity { activity ->
            assertTrue("Logout does not refund the account's purchase", backend.paid)
            assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.ad_view_container_bottom).visibility)
            assertFalse(activity.canUseSessionTimer())
            assertEquals(0, activity.sessionTimer.state.minutes)
            assertEquals(0, prefs.getInt(SessionTimerController.PREFERENCE, -1))
            assertEquals(SessionTimerController.Phase.OFF, activity.sessionTimer.state.phase)
            activity.findViewById<View>(R.id.playPauseButton).performClick()
            assertTrue("Ordinary movement starts without asking for the disabled timer", activity.sessionTimer.state.sessionRunning)
            assertEquals(SessionTimerController.Phase.OFF, activity.sessionTimer.state.phase)
            assertFalse(timerRewardPrompt(activity)?.isShowing == true)
            activity.findViewById<View>(R.id.playPauseButton).performClick()
        }
        scenario.recreate()
        await(scenario) { it.window.decorView.hasWindowFocus() }
        scenario.onFrameActivity { activity ->
            assertEquals("The disabled timer must stay disabled after recreation", 0, activity.sessionTimer.state.minutes)
        }
        configureTimerThroughUi(scenario, R.id.timerPreset30, expectUnlocked = false)
        scenario.onFrameActivity { activity ->
            assertEquals("A new timer selection is still gated after logout", 0, activity.sessionTimer.state.minutes)
            assertFalse(activity.sessionTimer.state.sessionRunning)
            assertTrue(timerRewardPrompt(activity)?.isShowing == true)
            assertEquals("", prefs.getString(PreferenceRewardAccessStore.TIMER_DATE, ""))
            timerRewardPrompt(activity)?.dismiss()
        }
        await(scenario) { it.window.decorView.hasWindowFocus() }
        scenario.onFrameActivity { it.findViewById<View>(R.id.timerButton).performLongClick() }
        onView(withId(android.R.id.message)).inRoot(isDialog()).check { view, _ ->
            val message = view as TextView
            val report = message.text.toString()
            assertTrue(message.isTextSelectable)
            assertTrue(report.contains("timerDiagnostics=20261205"))
            assertTrue(report.contains("paidAccess=false\ncanUseTimer=false"))
            assertTrue(report.contains("lastAction=apply\nlastActionAllowed=false"))
            assertTrue(report.contains("lastActionMinutes=30"))
            assertFalse("Diagnostics contain no buyer email", report.contains(backend.email))
            assertFalse("Diagnostics contain no installation ID", report.contains(app.lifetimePurchases.state.value.currentDeviceId))
            assertEquals("The diagnostic dialog cannot grant access", "",
                prefs.getString(PreferenceRewardAccessStore.TIMER_DATE, ""))
        }
        onView(withId(android.R.id.button2)).inRoot(isDialog()).perform(click())
    }

    @Test fun serverRevocationStopsPaidCountdownAndRestoringAccessDoesNotReenableIt() = withMain("en") { scenario ->
        backend.paid = true
        open(scenario); signIn(scenario, PurchaseStatus.OWNED)
        closePurchase(scenario)
        configureTimerThroughUi(scenario, R.id.timerPreset30)
        scenario.onFrameActivity { activity ->
            activity.findViewById<View>(R.id.playPauseButton).performClick()
            assertEquals(SessionTimerController.Phase.RUNNING, activity.sessionTimer.state.phase)
            // A server-side revocation must also work without opening the account screen.
            backend.paid = false
            backend.invoiceStatus = "refunded"
            app.lifetimePurchases.restore()
        }
        await(scenario) { !app.lifetimePurchases.state.value.owned &&
            it.sessionTimer.state.minutes == 0 && !it.sessionTimer.state.sessionRunning }
        scenario.onFrameActivity { activity ->
            assertEquals(SessionTimerController.Phase.OFF, activity.sessionTimer.state.phase)
            assertEquals(0, prefs.getInt(SessionTimerController.PREFERENCE, -1))
            assertEquals("", prefs.getString(PreferenceRewardAccessStore.TIMER_DATE, ""))
            assertEquals(activity.getString(R.string.motion_start),
                activity.findViewById<TextView>(R.id.playPauseButton).text.toString())
            activity.findViewById<View>(R.id.playPauseButton).performClick()
            assertTrue(activity.sessionTimer.state.sessionRunning)
            assertEquals(SessionTimerController.Phase.OFF, activity.sessionTimer.state.phase)
            assertFalse(timerRewardPrompt(activity)?.isShowing == true)
            activity.findViewById<View>(R.id.playPauseButton).performClick()
            backend.paid = true
            backend.invoiceStatus = "paid"
            app.lifetimePurchases.restore()
        }
        await(scenario) { app.lifetimePurchases.state.value.owned }
        scenario.onFrameActivity { activity ->
            assertEquals("Restored access must not silently restore the old countdown", 0, activity.sessionTimer.state.minutes)
            assertEquals(0, prefs.getInt(SessionTimerController.PREFERENCE, -1))
            assertFalse(activity.sessionTimer.state.sessionRunning)
        }
    }

    @Test fun logoutKeepsRealDailyTimerRewardButDoesNotGrantStealth() = withMain("en") { scenario ->
        val earnedDate = java.time.LocalDate.now().toString()
        // This fixture represents a separate reward already earned before the purchase.
        prefs.edit().putString(PreferenceRewardAccessStore.TIMER_DATE, earnedDate)
            .putBoolean(PreferenceRewardAccessStore.TIMER_ENABLED, true).commit()
        backend.paid = true
        open(scenario); signIn(scenario, PurchaseStatus.OWNED)
        closePurchase(scenario)
        configureTimerThroughUi(scenario, R.id.timerPreset15)
        open(scenario)
        scenario.onFrameActivity { activity ->
            fragment(activity).requireDialog().findViewById<View>(R.id.purchaseLogout).performClick()
        }
        onView(withId(android.R.id.button1)).inRoot(isDialog()).perform(click())
        await(scenario) { !app.lifetimePurchases.state.value.authenticated &&
            !app.lifetimePurchases.state.value.owned }
        closePurchase(scenario)
        scenario.onFrameActivity { activity ->
            assertEquals(earnedDate, prefs.getString(PreferenceRewardAccessStore.TIMER_DATE, ""))
            assertTrue(activity.canUseSessionTimer())
            assertEquals("A genuine daily reward keeps the configured timer available", 15, activity.sessionTimer.state.minutes)
            assertEquals(15, prefs.getInt(SessionTimerController.PREFERENCE, -1))
            assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.ad_view_container_bottom).visibility)
            assertEquals("", prefs.getString("last_stealth_activation_date", ""))
            assertFalse(prefs.getBoolean("stealth_mode_enabled", false))
            activity.findViewById<View>(R.id.playPauseButton).performClick()
            assertEquals(SessionTimerController.Phase.RUNNING, activity.sessionTimer.state.phase)
        }
    }

    private fun configureTimerThroughUi(scenario: ActivityScenario<MainActivity>, presetId: Int, expectUnlocked: Boolean = true) {
        scenario.onFrameActivity { it.findViewById<View>(R.id.timerButton).performClick() }
        await(scenario) { it.supportFragmentManager.findFragmentByTag(SessionTimerDialogFragment.TAG)?.isResumed == true }
        scenario.onFrameActivity { activity ->
            val timer = activity.supportFragmentManager.findFragmentByTag(SessionTimerDialogFragment.TAG) as SessionTimerDialogFragment
            val dialog = timer.requireDialog()
            assertEquals(activity.getString(if (expectUnlocked) R.string.session_timer_apply else R.string.session_timer_unlock),
                dialog.findViewById<TextView>(R.id.timerApply).text.toString())
            dialog.findViewById<View>(presetId).performClick()
            dialog.findViewById<View>(R.id.timerApply).performClick()
        }
        await(scenario) { it.supportFragmentManager.findFragmentByTag(SessionTimerDialogFragment.TAG) == null }
    }

    private fun timerRewardPrompt(activity: MainActivity) = MainActivity::class.java
        .getDeclaredField("timerRewardDialog").apply { isAccessible = true }.get(activity) as? StealthRewardDialog

    private fun closePurchase(scenario: ActivityScenario<MainActivity>) {
        closeAccount(scenario)
        scenario.onFrameActivity { activity ->
            (activity.supportFragmentManager.findFragmentByTag(PurchaseOfferDialog.TAG) as? PurchaseOfferDialog)
                ?.requireDialog()?.findViewById<View>(R.id.offerClose)?.performClick()
        }
        await(scenario) { it.supportFragmentManager.findFragmentByTag(PurchaseOfferDialog.TAG) == null &&
            it.window.decorView.hasWindowFocus() }
    }

    private fun closeAccount(scenario: ActivityScenario<MainActivity>) {
        scenario.onFrameActivity { activity ->
            fragment(activity).requireDialog().findViewById<View>(R.id.purchaseClose).performClick()
        }
        await(scenario) { it.supportFragmentManager.findFragmentByTag(LifetimePurchaseDialog.TAG) == null }
    }

    private fun assertMainUsesVerifiedPermanentAccess(scenario: ActivityScenario<MainActivity>) {
        scenario.onFrameActivity { activity ->
            assertTrue(app.lifetimePurchases.state.value.owned)
            for (id in listOf(R.id.ad_view_container_top, R.id.ad_view_container_bottom)) {
                val container = activity.findViewById<ViewGroup>(id)
                assertEquals(View.GONE, container.visibility)
                assertEquals(0, container.childCount)
            }
            assertTrue("The verified purchase unlocks the timer without a daily reward", activity.canUseSessionTimer())
            assertEquals("", prefs.getString(PreferenceRewardAccessStore.TIMER_DATE, ""))
            assertEquals("", prefs.getString("last_stealth_activation_date", ""))
            activity.findViewById<View>(R.id.modeSwitch).performClick()
            assertTrue("The same verified purchase unlocks stealth", prefs.getBoolean("stealth_mode_enabled", false))
            assertFalse(activity.adsController.diagnostics.sdkInitializationStarted)
            assertFalse(activity.adsController.diagnostics.rewardedLoading)
        }
    }

    private fun signIn(scenario: ActivityScenario<MainActivity>, expected: PurchaseStatus = PurchaseStatus.READY) {
        scenario.onFrameActivity { activity ->
            val dialog = fragment(activity).requireDialog()
            dialog.findViewById<EditText>(R.id.purchaseEmail).setText(backend.email)
            dialog.findViewById<View>(R.id.purchaseRequestCode).performClick()
        }
        await(scenario) { app.lifetimePurchases.state.value.codeRequested }
        scenario.onFrameActivity { activity ->
            val dialog = fragment(activity).requireDialog()
            dialog.findViewById<EditText>(R.id.purchaseCode).setText("123456")
            dialog.findViewById<View>(R.id.purchaseVerifyCode).performClick()
        }
        await(scenario) { app.lifetimePurchases.state.value.status == expected }
    }
    private fun hideKeyboardAndAwaitInsets(scenario: ActivityScenario<MainActivity>) {
        scenario.onFrameActivity { activity ->
            val dialog = fragment(activity).requireDialog()
            val root = dialog.findViewById<View>(R.id.purchaseRoot)
            dialog.findViewById<View>(R.id.purchaseEmail).clearFocus()
            dialog.findViewById<View>(R.id.purchaseCode).clearFocus()
            dialog.window?.let { WindowInsetsControllerCompat(it, root).hide(WindowInsetsCompat.Type.ime()) }
        }
        await(scenario) { activity ->
            val root = fragment(activity).requireDialog().findViewById<View>(R.id.purchaseRoot)
            val insets = ViewCompat.getRootWindowInsets(root)
            val bars = insets?.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            insets != null && !insets.isVisible(WindowInsetsCompat.Type.ime()) && bars != null &&
                root.paddingLeft == bars.left && root.paddingTop == bars.top &&
                root.paddingRight == bars.right && root.paddingBottom == bars.bottom
        }
    }

    private fun fragment(activity: MainActivity) = activity.supportFragmentManager.findFragmentByTag(LifetimePurchaseDialog.TAG) as LifetimePurchaseDialog
    private fun offer(activity: MainActivity) = activity.supportFragmentManager.findFragmentByTag(PurchaseOfferDialog.TAG) as PurchaseOfferDialog
    private var lastInputGeometry: String? = null
    private var currentPhase = "purchase-ui"
    private var timeoutScreenshotIndex = 0
    private fun inputFullyVisible(root: View, inputId: Int): Boolean {
        val input = root.findViewById<View>(inputId)
        val visibleRect = Rect(0, 0, input.width, input.height)
        val viewportRect = Rect()
        val scroll = root.findViewById<View>(R.id.purchaseScroll)
        // Follow View's clipping calculation directly. TextInputEditText's override reports the
        // enclosing TextInputLayout instead; parent.getChildVisibleRect keeps this read-only.
        // Measure both rectangles even when the input is clipped, so a failed assertion does not
        // misleadingly report a zero viewport simply because && skipped the second measurement.
        val inputVisible = input.parent?.getChildVisibleRect(input, visibleRect, null) == true
        val viewportVisible = scroll.getGlobalVisibleRect(viewportRect)
        val fullyVisible = input.isShown && input.width > 0 && input.height > 0 &&
            inputVisible && viewportVisible &&
            visibleRect.width() == input.width && visibleRect.height() == input.height &&
            viewportRect.contains(visibleRect)
        val insets = ViewCompat.getRootWindowInsets(root)
        val rootLocation = IntArray(2).also(root::getLocationOnScreen)
        val geometry = "phase=$currentPhase input=$inputId physical=${input.width}x${input.height} " +
            "visible=$visibleRect inputVisible=$inputVisible viewport=$viewportRect viewportVisible=$viewportVisible " +
            "scroll=${scroll.width}x${scroll.height} scrollY=${scroll.scrollY} " +
            "root=${root.width}x${root.height}@${rootLocation.contentToString()} " +
            "padding=${root.paddingLeft},${root.paddingTop},${root.paddingRight},${root.paddingBottom} " +
            "decor=${root.rootView.width}x${root.rootView.height} windowFocus=${root.rootView.hasWindowFocus()} " +
            "attached=${ViewCompat.isAttachedToWindow(root)} shown=${root.isShown} " +
            "ime=${insets?.getInsets(WindowInsetsCompat.Type.ime())} " +
            "imeVisible=${insets?.isVisible(WindowInsetsCompat.Type.ime())} full=$fullyVisible"
        if (geometry != lastInputGeometry) android.util.Log.d("PurchaseInputGeometry", geometry)
        lastInputGeometry = geometry
        return fullyVisible
    }

    private fun dialogDisplayed(activity: MainActivity): Boolean {
        val fragment = activity.supportFragmentManager.findFragmentByTag(LifetimePurchaseDialog.TAG) as? LifetimePurchaseDialog
        val dialog = fragment?.dialog
        val decor = dialog?.window?.decorView
        val root = dialog?.findViewById<View>(R.id.purchaseRoot)
        return fragment?.isResumed == true && dialog?.isShowing == true && decor != null &&
            decor.hasWindowFocus() && decor.isShown && root != null && root.isShown &&
            ViewCompat.isAttachedToWindow(root) && root.width > 0 && root.height > 0
    }

    private fun awaitVisibleInput(scenario: ActivityScenario<MainActivity>, inputId: Int) {
        var stableSince = 0L
        var stableGeometry: String? = null
        fun ready(activity: MainActivity): Boolean {
            val root = (activity.supportFragmentManager.findFragmentByTag(LifetimePurchaseDialog.TAG) as? LifetimePurchaseDialog)
                ?.dialog?.findViewById<View>(R.id.purchaseRoot) ?: return false
            val fullyVisible = inputFullyVisible(root, inputId)
            return dialogDisplayed(activity) && root.findViewById<View>(inputId).hasFocus() &&
                ViewCompat.getRootWindowInsets(root)?.isVisible(WindowInsetsCompat.Type.ime()) == true && fullyVisible
        }
        // A pre-draw layout can already have focus and cached insets while the compositor still
        // shows MainActivity. Also let the keyboard/scroll animation settle before taking evidence.
        await(scenario) { activity ->
            val ready = ready(activity)
            val now = SystemClock.elapsedRealtime()
            if (!ready || stableGeometry != lastInputGeometry) stableSince = now
            stableGeometry = lastInputGeometry
            ready && now - stableSince >= 250
        }
        awaitDialogFrame(scenario)
        await(scenario, ::ready)
    }

    private fun awaitDialogFrame(scenario: ActivityScenario<MainActivity>) {
        await(scenario, ::dialogDisplayed)
        val committed = CountDownLatch(1)
        var decor: View? = null
        var drawListener: ViewTreeObserver.OnDrawListener? = null
        val frameCommit = Runnable { committed.countDown() }
        scenario.onFrameActivity { activity ->
            val view = fragment(activity).requireDialog().window!!.decorView
            decor = view
            if (Build.VERSION.SDK_INT >= 29 && view.isHardwareAccelerated) {
                view.viewTreeObserver.registerFrameCommitCallback(frameCommit)
            } else {
                var drawn = false
                drawListener = ViewTreeObserver.OnDrawListener {
                    if (!drawn) {
                        drawn = true
                        // OnDraw happens before submission. Cross two frame boundaries on older
                        // Android versions, which do not expose the frame-commit callback.
                        view.postOnAnimation { view.postOnAnimation { committed.countDown() } }
                    }
                }
                view.viewTreeObserver.addOnDrawListener(drawListener)
            }
            view.invalidate()
        }
        val completed = committed.await(5, TimeUnit.SECONDS)
        instrumentation.runOnMainSync {
            decor?.viewTreeObserver?.takeIf { it.isAlive }?.let { observer ->
                drawListener?.let(observer::removeOnDrawListener)
                if (Build.VERSION.SDK_INT >= 29) observer.unregisterFrameCommitCallback(frameCommit)
            }
        }
        if (!completed) timeout("Dialog frame was not committed")
        // A committed buffer still needs a compositor frame before UiAutomation captures it.
        SystemClock.sleep(100)
        await(scenario, ::dialogDisplayed)
    }

    private fun open(scenario: ActivityScenario<MainActivity>) {
        openOffer(scenario)
        openAccount(scenario)
    }

    private fun openOffer(scenario: ActivityScenario<MainActivity>) {
        scenario.onFrameActivity { it.findViewById<View>(R.id.removeAdsButton).performClick() }
        awaitOffer(scenario)
    }

    private fun awaitOffer(scenario: ActivityScenario<MainActivity>) {
        await(scenario) { activity ->
            val fragment = activity.supportFragmentManager.findFragmentByTag(PurchaseOfferDialog.TAG) as? PurchaseOfferDialog
            val root = fragment?.dialog?.findViewById<View>(R.id.offerRoot)
            fragment?.isResumed == true && root != null && root.isShown && root.width > 0 && root.height > 0 &&
                fragment.dialog?.window?.decorView?.hasWindowFocus() == true
        }
    }

    private fun openAccount(scenario: ActivityScenario<MainActivity>) {
        scenario.onFrameActivity { offer(it).requireDialog().findViewById<View>(R.id.offerContinue).performClick() }
        awaitDialogFrame(scenario)
    }
    private fun checkLayout(root: View, tag: String, columnId: Int = R.id.purchaseColumn, scrollId: Int = R.id.purchaseScroll) {
        val density = root.resources.displayMetrics.density
        val column = root.findViewById<View>(columnId)
        assertTrue("$tag tablet width cap", column.width / density <= 560.1f)
        assertTrue("$tag scroll viewport", root.findViewById<View>(scrollId).height > 0)
        fun visit(view: View) {
            if (view.visibility != View.VISIBLE) return
            if (view is TextView && view !is EditText && view.text.isNotEmpty()) {
                assertNotNull("$tag text measured ${view.id}", view.layout)
                assertTrue("$tag text lines ${view.id}", view.lineCount > 0)
                assertEquals("$tag full text ${view.id}", view.text.length, view.layout.getLineEnd(view.lineCount - 1))
                repeat(view.lineCount) { assertEquals("$tag no ellipsis ${view.id}", 0, view.layout.getEllipsisCount(it)) }
                assertTrue("$tag no vertical clipping ${view.id}", view.layout.height <= view.height - view.compoundPaddingTop - view.compoundPaddingBottom)
            }
            if (view.isClickable && view !is EditText && view !is TextInputLayout && view !is TextView || view is com.google.android.material.button.MaterialButton) {
                assertTrue("$tag 48dp target ${view.id}", view.height / density >= 47.9f)
            }
            if (view is ViewGroup) repeat(view.childCount) { visit(view.getChildAt(it)) }
        }
        visit(column)
    }
    private fun screenshot(name: String) {
        val file = File(context.getExternalFilesDir(null), "lifetime-purchase/$name.png"); file.parentFile!!.mkdirs()
        instrumentation.uiAutomation.takeScreenshot().let { bitmap -> file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }; bitmap.recycle() }
    }
    private fun withMain(language: String, block: (ActivityScenario<MainActivity>) -> Unit) {
        currentPhase = "$language-open"
        lastInputGeometry = null
        val saved = prefs.all.toMap(); val previous = app.lifetimePurchases; val locale = java.util.Locale.getDefault()
        store.value = PurchaseJournal()
        prefs.edit().putBoolean("never_show_rating", true).putBoolean("vibration_enabled", false)
            .putString(PreferenceRewardAccessStore.TIMER_DATE, "").putString("last_stealth_activation_date", "")
            .putBoolean("stealth_mode_enabled", false).commit()
        LocaleHelper.setNewLocale(context, language)
        instrumentation.runOnMainSync { app.lifetimePurchases = newRepo() }
        val callback = ActivityLifecycleCallback { activity, stage ->
            if (activity is MainActivity && stage == Stage.CREATED) activity.adsController.requestPolicy.changingPrivacy = true
        }
        val monitor = ActivityLifecycleMonitorRegistry.getInstance(); monitor.addLifecycleCallback(callback)
        try {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                await(scenario) { it.findViewById<View>(R.id.removeAdsButton).isEnabled && it.window.decorView.hasWindowFocus() }; block(scenario)
            }
        } finally {
            monitor.removeLifecycleCallback(callback)
            instrumentation.runOnMainSync { app.lifetimePurchases.onBackground(); app.lifetimePurchases = previous }
            val editor = prefs.edit().clear()
            saved.forEach { (key, value) -> when (value) {
                is String -> editor.putString(key, value); is Boolean -> editor.putBoolean(key, value); is Int -> editor.putInt(key, value)
                is Long -> editor.putLong(key, value); is Float -> editor.putFloat(key, value)
                is Set<*> -> editor.putStringSet(key, value.filterIsInstance<String>().toSet())
            } }
            editor.commit(); java.util.Locale.setDefault(locale)
        }
    }
    private fun await(scenario: ActivityScenario<MainActivity>, condition: (MainActivity) -> Boolean) {
        val end = SystemClock.elapsedRealtime() + 15000
        while (SystemClock.elapsedRealtime() < end) {
            var ready = false; scenario.onFrameActivity { ready = condition(it) }; if (ready) return; SystemClock.sleep(50)
        }
        timeout("Purchase UI condition timed out")
    }
    private fun timeout(reason: String): Nothing {
        val name = "timeout-${++timeoutScreenshotIndex}-$currentPhase"
        captureImeTimeoutDiagnostics(name)
        runCatching { screenshot(name) }
            .onFailure { android.util.Log.w("PurchaseInputGeometry", "Could not capture $name", it) }
        throw AssertionError("$reason; screenshot=$name; last input geometry: $lastInputGeometry")
    }

    /** Read-only snapshot before ActivityScenario cleanup closes the dialog and its input session. */
    private fun captureImeTimeoutDiagnostics(name: String) {
        val commands = linkedMapOf(
            "input-method" to "dumpsys input_method",
            "window" to "dumpsys window",
            "activity" to "dumpsys activity top",
            "hardware-keyboard-policy" to "settings get secure show_ime_with_hard_keyboard",
        )
        for ((suffix, command) in commands) runCatching {
            val file = File(context.getExternalFilesDir(null), "lifetime-purchase/$name-$suffix.txt")
            file.parentFile!!.mkdirs()
            file.outputStream().use { output ->
                output.write("elapsedRealtime=${SystemClock.elapsedRealtime()} command=$command\n".toByteArray())
                ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(command))
                    .use { input -> input.copyTo(output) }
            }
        }.onFailure { android.util.Log.w("PurchaseInputGeometry", "Could not capture $name-$suffix", it) }
    }
}
