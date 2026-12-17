package com.divinegames.mmover

import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.core.view.doOnLayout
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.withResumed
import com.yandex.mobile.ads.banner.BannerAdEventListener
import com.yandex.mobile.ads.banner.BannerAdSize
import com.yandex.mobile.ads.banner.BannerAdView
import com.yandex.mobile.ads.common.AdError
import com.yandex.mobile.ads.common.AdRequest
import com.yandex.mobile.ads.common.AdRequestError
import com.yandex.mobile.ads.common.ImpressionData
import com.yandex.mobile.ads.common.YandexAds
import com.yandex.mobile.ads.rewarded.Reward
import com.yandex.mobile.ads.rewarded.RewardedAd
import com.yandex.mobile.ads.rewarded.RewardedAdEventListener
import com.yandex.mobile.ads.rewarded.RewardedAdLoadListener
import com.yandex.mobile.ads.rewarded.RewardedAdLoader
import kotlinx.coroutines.launch

/** Yandex-only policy of the Russian app. SDK owns sticky banner refreshes. */
internal class MainAdsController(
    private val activity: BaseActivity,
    private val layoutRoot: View,
    private val topContainer: FrameLayout,
    private val bottomContainer: FrameLayout,
    onReward: () -> Unit,
    onStateChanged: () -> Unit,
    onMessage: (Int) -> Unit,
    onFullscreenAd: () -> Unit = {},
    private val permanentAccess: () -> Boolean = { false }
) {
    internal val requestPolicy = AdRequestPolicy()
    private var closed = false
    private var paidAccess = permanentAccess()
    private var paymentReturnVisible = false
    private val adsHidden get() = paidAccess || paymentReturnVisible
    private var resumed = false
    private var sdkStarted = false
    private var sdkReady = false
    private var sdkFailed = false
    private var bannersInitialized = false
    private var top: BannerAdView? = null
    private var bottom: BannerAdView? = null
    private var topLoaded = false
    private var bottomLoaded = false
    private var topSchedule: BannerRefreshController? = null
    private var bottomSchedule: BannerRefreshController? = null
    private var loader: RewardedAdLoader? = null
    private var rewarded: RewardedAd? = null
    private var showing: RewardedAd? = null
    private var session: RewardSession? = null
    private var loading = false
    private var loadFailed = false
    private var lastError: String? = null
    private var rewardCallback: (() -> Unit)? = onReward
    private var stateCallback: (() -> Unit)? = onStateChanged
    private var fullscreenCallback: (() -> Unit)? = onFullscreenAd
    val isFullscreenShowing: Boolean get() = session != null
    private var messageCallback: ((Int) -> Unit)? = onMessage

    // Both banners and the rewarded placement use demo inventory in debug builds.
    private val topId = if (BuildConfig.DEBUG) "demo-banner-yandex" else "R-M-17944676-1"
    private val bottomId = if (BuildConfig.DEBUG) "demo-banner-yandex" else "R-M-17944676-2"
    private val rewardedId = if (BuildConfig.DEBUG) "demo-rewarded-yandex" else "R-M-17944676-3"

    data class Diagnostics(
        val sdkInitializationStarted: Boolean, val sdkReady: Boolean,
        val bannersInitialized: Boolean, val topLoaded: Boolean, val bottomLoaded: Boolean,
        val rewardedLoaded: Boolean, val closed: Boolean, val rewardedLoading: Boolean,
        val yandexRewardedError: String?
    )
    val diagnostics get() = Diagnostics(sdkStarted, sdkReady, bannersInitialized,
        topLoaded, bottomLoaded, rewarded != null, closed, loading, lastError)
    val rewardedState: RewardedAdState get() = when {
        !allowed() || session != null -> RewardedAdState.UNAVAILABLE
        sdkFailed || loadFailed -> RewardedAdState.FAILED
        !sdkReady || loading -> RewardedAdState.LOADING
        rewarded != null -> RewardedAdState.READY
        else -> RewardedAdState.UNAVAILABLE
    }

    fun initialize() {
        if (!closed) requestPolicy.consentReady = true
        if (adsHidden) { topContainer.visibility = View.GONE; bottomContainer.visibility = View.GONE }
    }
    private fun allowed() = !closed && !adsHidden && !permanentAccess() && requestPolicy.isAllowed(true, false)
    private fun accepts(token: Int) = allowed() && requestPolicy.acceptsResult(token, true, false)
    private fun canRequest() = resumed && allowed() && !activity.isFinishing && !activity.isDestroyed

    fun onResume() {
        if (closed) return
        activity.lifecycleScope.launch {
            activity.lifecycle.withResumed {
                if (!closed) { resumed = true; resumeAds() }
            }
        }
    }

    fun onPause() {
        resumed = false
        topSchedule?.pause()
        bottomSchedule?.pause()
    }

    private fun resumeAds() {
        if (!canRequest()) return
        if (!sdkStarted && !sdkFailed) {
            sdkStarted = true
            val token = requestPolicy.generation
            try {
                // Apply the same restrictions to every user before the first ad request.
                // A failed privacy configuration must leave the SDK unavailable.
                YandexAds.setAgeRestricted(true)
                YandexAds.setUserConsent(false)
                YandexAds.setLocationTracking(false)
                YandexAds.setAppAdAnalyticsReporting(false)
                YandexAds.initialize(activity.applicationContext) {
                    activity.runOnUiThread {
                        if (accepts(token)) {
                            sdkReady = true
                            stateCallback?.invoke()
                            resumeAds()
                        }
                    }
                }
            } catch (error: Exception) {
                sdkFailed = true
                fail("initialize", error.message ?: error.javaClass.simpleName)
            }
        }
        if (!sdkReady) return
        layoutRoot.doOnLayout {
            if (canRequest() && !bannersInitialized) {
                bannersInitialized = true
                setupBanner(true)
                setupBanner(false)
            }
            if (canRequest()) { topSchedule?.resume(); bottomSchedule?.resume() }
        }
        if (!loadFailed) loadRewarded()
    }

    private fun setupBanner(isTop: Boolean) {
        val container = if (isTop) topContainer else bottomContainer
        val slot = if (isTop) "top" else "bottom"
        val adUnitId = if (isTop) topId else bottomId
        val widthPx = container.width.takeIf { it > 0 } ?: activity.resources.displayMetrics.widthPixels
        val widthDp = (widthPx / activity.resources.displayMetrics.density).toInt().coerceAtLeast(1)
        val logLabel = "banner slot=$slot unit=$adUnitId widthDp=$widthDp"
        val token = requestPolicy.generation
        var banner: BannerAdView? = null
        try {
            banner = BannerAdView(activity)
            val view = banner
            view.setAdSize(BannerAdSize.sticky(activity, widthDp))
            var attempt = 0
            var firstImpression = true
            val schedule = BannerRefreshController(MainThreadScheduler(),
                BannerTimingRegistry.slot(activity, slot),
                sdkOwnsRefresh = true, canLoad = ::canRequest,
                load = {
                    attempt++
                    Log.i("MainAds", "$logLabel request attempt=$attempt")
                    try { view.loadAd(AdRequest.Builder(adUnitId).build()) }
                    catch (error: Exception) {
                        (if (isTop) topSchedule else bottomSchedule)?.failed()
                        Log.w("MainAds", "$logLabel request failed: ${error.javaClass.simpleName}")
                    }
                })
            if (isTop) { top = view; topSchedule = schedule } else { bottom = view; bottomSchedule = schedule }
            view.setBannerAdEventListener(object : BannerAdEventListener {
                override fun onAdLoaded() {
                    if (!accepts(token)) return
                    val alreadyLoaded = if (isTop) topLoaded else bottomLoaded
                    if (!alreadyLoaded) Log.i("MainAds", "$logLabel loaded")
                    if (isTop) topLoaded = true else bottomLoaded = true
                    schedule.loaded()
                }
                override fun onAdFailedToLoad(error: AdRequestError) {
                    if (!accepts(token)) return
                    schedule.failed()
                    Log.w("MainAds", "$logLabel load failed code=${error.code}")
                }
                override fun onImpression(impressionData: ImpressionData?) {
                    if (!accepts(token)) return
                    if (firstImpression) {
                        firstImpression = false
                        Log.i("MainAds", "$logLabel impression")
                    }
                    schedule.impression()
                }
                override fun onAdClicked() {}
            })
            container.addView(view)
        } catch (error: Exception) {
            banner?.setBannerAdEventListener(null)
            banner?.destroy()
            Log.w("MainAds", "$logLabel initialization failed: ${error.javaClass.simpleName}")
        }
    }

    private fun loadRewarded() {
        if (!canRequest() || !sdkReady || loading || rewarded != null || session != null) return
        val token = requestPolicy.generation
        loading = true
        loadFailed = false
        lastError = null
        stateCallback?.invoke()
        try {
            val adLoader = loader ?: RewardedAdLoader(activity).also { loader = it }
            adLoader.loadAd(AdRequest.Builder(rewardedId).build(), object : RewardedAdLoadListener {
                override fun onAdLoaded(rewarded: RewardedAd) {
                    if (!accepts(token)) { rewarded.setAdEventListener(null); return }
                    loading = false
                    loadFailed = false
                    this@MainAdsController.rewarded = rewarded
                    stateCallback?.invoke()
                }
                override fun onAdFailedToLoad(error: AdRequestError) {
                    if (accepts(token)) fail("load", "${error.code}, ${error.description}")
                }
            })
        } catch (error: Exception) {
            fail("request", error.message ?: error.javaClass.simpleName)
        }
    }

    private fun fail(stage: String, detail: String) {
        loading = false
        loadFailed = true
        lastError = "$stage: $detail"
        Log.w("MainAds", "Yandex rewarded $stage failed: unit=$rewardedId, $detail")
        stateCallback?.invoke()
    }

    fun retryRewarded() {
        if (!canRequest() || rewardedState != RewardedAdState.FAILED) return
        loadFailed = false
        if (sdkFailed) { sdkFailed = false; sdkStarted = false; resumeAds() }
        else loadRewarded()
    }

    fun showRewarded(onReward: () -> Unit = { rewardCallback?.invoke() }) {
        if (!canRequest() || session != null) return
        val ad = rewarded ?: run { messageCallback?.invoke(R.string.rewarded_ad_not_ready); return }
        val token = requestPolicy.generation
        // Capture this presentation's feature; a timer reward must not enable stealth.
        val claim = RewardSession(onReward)
        session = claim
        fullscreenCallback?.invoke()
        rewarded = null
        showing = ad
        ad.setAdEventListener(object : RewardedAdEventListener {
            override fun onAdShown() { traceRewarded("shown") }
            override fun onAdClicked() {}
            override fun onAdImpression(impressionData: ImpressionData?) {}
            override fun onRewarded(reward: Reward) {
                // Grant immediately even while the presentation pauses MainActivity.
                val accepted = accepts(token) && session === claim
                traceRewarded("reward accepted=$accepted")
                if (accepted) claim.reward()
            }
            override fun onAdDismissed() {
                traceRewarded("dismissed")
                if (accepts(token) && session === claim) {
                    endPresentation()
                    stateCallback?.invoke()
                    loadRewarded()
                }
            }
            override fun onAdFailedToShow(adError: AdError) {
                traceRewarded("failed to show")
                if (accepts(token) && session === claim) {
                    endPresentation()
                    fail("show", adError.description)
                }
            }
        })
        stateCallback?.invoke()
        traceRewarded("show requested")
        try { ad.show(activity) }
        catch (error: Exception) { endPresentation(); fail("show", error.message ?: "SDK exception") }
    }

    private fun traceRewarded(event: String) {
        if (BuildConfig.DEBUG) Log.d("MainAds", "Yandex rewarded: $event")
    }

    private fun endPresentation() {
        if (session != null) fullscreenCallback?.invoke()
        session?.close()
        session = null
        showing?.setAdEventListener(null)
        showing = null
    }

    fun setPaidAccess(owned: Boolean) {
        if (closed || owned == paidAccess) return
        val wasHidden = adsHidden
        paidAccess = owned
        if (wasHidden != adsHidden) updateAdVisibility()
    }

    // Do not display ads on automatic return, including cancellation or delayed confirmation.
    fun setPaymentReturnVisible(visible: Boolean) {
        if (closed || paymentReturnVisible == visible) return
        val wasHidden = adsHidden
        paymentReturnVisible = visible
        if (wasHidden != adsHidden) updateAdVisibility()
    }

    private fun updateAdVisibility() {
        requestPolicy.invalidate()
        releaseAds()
        // An initialization callback from the previous generation must never revive ads.
        sdkStarted = false; sdkReady = false; sdkFailed = false
        topContainer.visibility = if (adsHidden) View.GONE else View.VISIBLE
        bottomContainer.visibility = if (adsHidden) View.GONE else View.VISIBLE
        stateCallback?.invoke()
        if (!adsHidden) resumeAds()
    }

    private fun releaseAds() {
        topSchedule?.close(); bottomSchedule?.close()
        topSchedule = null; bottomSchedule = null
        listOfNotNull(top, bottom).forEach {
            it.setBannerAdEventListener(null)
            (it.parent as? ViewGroup)?.removeView(it)
            it.destroy()
        }
        top = null; bottom = null
        topLoaded = false; bottomLoaded = false; bannersInitialized = false
        loader?.cancelLoading(); loader = null
        rewarded?.setAdEventListener(null); rewarded = null
        endPresentation()
        loading = false; loadFailed = false; lastError = null
    }

    fun close() {
        if (closed) return
        closed = true
        resumed = false
        requestPolicy.close()
        releaseAds()
        rewardCallback = null; stateCallback = null; messageCallback = null; fullscreenCallback = null
    }
}
