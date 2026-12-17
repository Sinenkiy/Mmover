package com.divinegames.mmover

import android.content.Intent
import android.content.SharedPreferences
import android.os.*
import android.util.Log
import android.view.MenuItem
import android.view.View
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import androidx.core.content.edit
import androidx.core.net.toUri
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.view.updatePadding
import androidx.preference.PreferenceManager
import com.divinegames.mmover.databinding.ActivityMainBinding

class MainActivity : BaseActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var prefs: SharedPreferences
    private val purchases get() = (application as MouseMoverApplication).lifetimePurchases
    private lateinit var motionController: MotionController
    private lateinit var rewardController: RewardAccessController
    private lateinit var timerRewardController: RewardAccessController
    private var timerRewardDialog: StealthRewardDialog? = null
    private var timerRewardNoticePending = false
    private var lastTimerAccessAttempt: String? = null
    private var timerDiagnosticsDialog: androidx.appcompat.app.AlertDialog? = null
    internal lateinit var adsController: MainAdsController
        private set
    internal lateinit var reviewController: ReviewController
        private set
    internal lateinit var sessionTimer: SessionTimerController
        private set
    private var timerDialogVisible = false
    private var returningFromPayment = false
    private var stealthDialog: StealthRewardDialog? = null
    private var renderingStealthSwitch = false
    private var backgroundDirty = false
    private var settingsResultReceived = false
    private var screenLanguage = ""
    private var backgroundStyle: String? = null
    private var exitRequestedAt: Long? = null
    private var exitToast: Toast? = null
    private val vibrator: Vibrator? by lazy {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            getSystemService(VibratorManager::class.java)?.defaultVibrator
        } else {
            androidx.core.content.ContextCompat.getSystemService(this, Vibrator::class.java)
        }
    }
    private val settingsLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        settingsResultReceived = it.resultCode == RESULT_OK
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        logMem("onCreate.start")
        PreferenceManager.setDefaultValues(this, R.xml.preferences, false)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        @Suppress("DEPRECATION")
        window.statusBarColor = androidx.core.content.ContextCompat.getColor(this, R.color.glass_header)
        WindowInsetsControllerCompat(window, binding.root).isAppearanceLightStatusBars = false
        binding.centerStatusTextView.visibility = View.GONE
        // The safe area belongs to the screen, not to the optional bottom ad.
        // Removing the ad after a purchase must not remove navigation-bar space.
        ViewCompat.setOnApplyWindowInsetsListener(binding.mainContainer) { view, insets ->
            val safe = insets.getInsets(
                WindowInsetsCompat.Type.navigationBars() or WindowInsetsCompat.Type.displayCutout()
            )
            view.updatePadding(left = safe.left, right = safe.right, bottom = safe.bottom)
            // Descendants receive only the remaining area (the header owns the top).
            insets.inset(safe.left, 0, safe.right, safe.bottom)
        }
        // A 48dp control row plus only the insets delivered to this window.
        // Older Android versions already place the content below the status bar.
        ViewCompat.setOnApplyWindowInsetsListener(binding.titleBar) { view, insets ->
            val safe = insets.getInsets(
                WindowInsetsCompat.Type.statusBars() or WindowInsetsCompat.Type.displayCutout()
            )
            view.updatePadding(left = safe.left, top = safe.top, right = safe.right)
            insets
        }
        ViewCompat.requestApplyInsets(binding.mainContainer)

        val locale = appLocale
        Log.d("RegionDebug", "Device locale: ${locale.language}-${locale.country}")
        prefs = PreferenceManager.getDefaultSharedPreferences(this)
        reviewController = ReviewController(
            ReviewPolicy(PreferenceReviewStore(this)), MainThreadScheduler(),
            createReviewGateway(applicationContext), canShow = ::canPromptForReview
        )
        rewardController = RewardAccessController(
            RewardAccess(PreferenceRewardAccessStore(prefs), permanentAccess = { purchases.state.value.owned }),
            MainThreadScheduler()
        ) { enabled -> renderStealthSwitch(enabled) }
        timerRewardController = RewardAccessController(
            RewardAccess(PreferenceRewardAccessStore(prefs,
                PreferenceRewardAccessStore.TIMER_DATE, PreferenceRewardAccessStore.TIMER_ENABLED), permanentAccess = { purchases.state.value.owned }),
            MainThreadScheduler()
        ) { refreshSessionTimerAccess() }
        adsController = MainAdsController(
            this, binding.mainContainer, binding.adViewContainerTop, binding.adViewContainerBottom,
            onReward = { rewardController.grant() },
            onStateChanged = ::updateStealthSwitchState,
            onMessage = { showSafeToast(it) },
            onFullscreenAd = { reviewController.onFullscreenAd() },
            permanentAccess = { purchases.state.value.owned }
        )
        motionController = MotionController(
            MainThreadScheduler(),
            settings = {
                MotionController.Settings(
                    activeSeconds = prefs.getInt("active_duration", 10),
                    pauseSteps = prefs.getInt("pause_duration", 36),
                    stealth = rewardController.isEnabled()
                )
            },
            onStateChanged = ::renderMotion
        )
        sessionTimer = SessionTimerController(
            MainThreadScheduler(), prefs.getInt(SessionTimerController.PREFERENCE, 0),
            onStateChanged = ::renderSessionTimer,
            onFinished = {
                motionController.stop()
                refreshSessionTimerAccess()
                reviewController.onAutomaticStop()
                showSafeToast(R.string.session_timer_finished)
            }
        )
        supportFragmentManager.setFragmentResultListener(SessionTimerDialogFragment.RESULT, this) { _, result ->
            val minutes = result.getInt(SessionTimerDialogFragment.MINUTES).coerceIn(0, SessionTimerController.MAX_MINUTES)
            val allowed = minutes == 0 || canUseSessionTimer()
            recordTimerAccessAttempt("apply", allowed, minutes)
            if (!allowed) showTimerRewardDialog(minutes)
            else applySessionTimer(minutes)
        }
        supportFragmentManager.setFragmentResultListener(CycleSettingsDialogFragment.RESULT, this) { _, _ ->
            updateModeDescription(rewardController.isEnabled())
        }
        refreshSessionTimerAccess()
        screenLanguage = appLocale.language
        backgroundStyle = prefs.getString("animation_style", "generated_contrast_noise")
        binding.loadingIndicator.visibility = View.VISIBLE
        setUiEnabled(false)
        binding.titleTextView.text = getString(R.string.app_name)
        updateStealthSwitchState()
        setupClickListeners()
        renderStoppedAppearance()

        var timerPreviouslyPaid = purchases.state.value.owned
        lifecycleScope.launch {
            purchases.state.collect { state ->
                val paidAccessLost = timerPreviouslyPaid && !state.owned
                timerPreviouslyPaid = state.owned
                adsController.setPaidAccess(state.owned)
                if (state.owned) {
                    stealthDialog?.dismiss(); stealthDialog = null
                    timerRewardDialog?.dismiss(); timerRewardDialog = null
                }
                updateStealthSwitchState()
                if (paidAccessLost && sessionTimer.state.minutes > 0 && !canUseSessionTimer()) {
                    // Revoking a running paid timer must not turn it into unbounded movement.
                    motionController.stop()
                    sessionTimer.stop()
                    reviewController.onAutomaticStop()
                }
                refreshSessionTimerAccess()
            }
        }
        adsController.initialize()
        returningFromPayment = savedInstanceState?.getBoolean(PaymentReturn.ACTION)
            ?: (intent.action == PaymentReturn.ACTION)
        adsController.setPaymentReturnVisible(returningFromPayment)
        logMem("before_bg_load")
        binding.movingBackground.loadBackgroundWithCallback {
            runOnUiThread {
                binding.loadingIndicator.visibility = View.GONE
                setUiEnabled(true)
            }
        }
    }

    private fun setUiEnabled(enabled: Boolean) {
        binding.playPauseButton.isEnabled = enabled
        binding.modeSwitch.isEnabled = enabled
        binding.backButton.isEnabled = enabled
        binding.optionsButton.isEnabled = enabled
        binding.settingsButton.isEnabled = enabled
        binding.removeAdsButton.isEnabled = enabled
        binding.timerButton.isEnabled = enabled
        binding.modeDescription.isEnabled = enabled
    }

    private fun renderMotion(state: MotionController.State) {
        when (state) {
            MotionController.State.Moving -> {
                setReadyStatusVisible(false)
                binding.movingBackground.stopMovement()
                stopVibration()
                binding.centerStatusTextView.visibility = View.GONE
                binding.movingBackground.setPowerSavingMode(false)
                keepScreenOn()
                restoreUserSettings()
                binding.playPauseButton.setText(R.string.motion_stop)
                binding.playPauseButton.setIconResource(R.drawable.ic_media_stop)
                binding.movingBackground.startMovement()
                startVibration()
            }
            MotionController.State.Stopped -> {
                if (::sessionTimer.isInitialized) {
                    sessionTimer.stop()
                    refreshSessionTimerAccess()
                }
                binding.movingBackground.stopMovement()
                stopVibration()
                allowScreenToLock()
                restoreUserSettings()
                binding.playPauseButton.setText(R.string.motion_start)
                binding.playPauseButton.setIconResource(R.drawable.ic_media_play2)
                binding.movingBackground.setPowerSavingMode(false)
                binding.centerStatusTextView.visibility = View.GONE
                renderStoppedAppearance()
            }
            is MotionController.State.Waiting -> {
                setReadyStatusVisible(false)
                if (binding.centerStatusTextView.visibility != View.VISIBLE) {
                    binding.movingBackground.stopMovement()
                    stopVibration()
                    binding.movingBackground.setPowerSavingMode(true)
                    if (timerDialogVisible || timerRewardDialog?.isShowing == true) restoreUserSettings() else setScreenBrightness(0.02f)
                }
                binding.centerStatusTextView.visibility = View.VISIBLE
                val minutes = state.secondsRemaining / 60
                val seconds = state.secondsRemaining % 60
                val modeLabel = getString(
                    if (state.stealth) R.string.mode_stealth_label else R.string.mode_normal_label
                )
                binding.centerStatusTextView.text = getString(
                    R.string.main_waiting_status, minutes, seconds, modeLabel
                )
            }
        }
    }

    private fun sendEmail() {
        val emailIntent = Intent(Intent.ACTION_SENDTO).apply {
            data = "mailto:divinegames42@gmail.com".toUri()
            putExtra(
                Intent.EXTRA_SUBJECT,
                getString(R.string.email_feedback_subject)
            )
        }
        try {
            startActivity(
                Intent.createChooser(
                    emailIntent,
                    getString(R.string.email_chooser_title)
                )
            )
        } catch (_: android.content.ActivityNotFoundException) {
            showSafeToast(R.string.email_client_not_found)
        }
    }

    private fun setupClickListeners() {
        val hints = ButtonHints(this)
        listOf(binding.settingsButton, binding.backButton, binding.optionsButton, binding.removeAdsButton, binding.timerButton)
            .forEach(hints::bind)
        binding.timerButton.setOnClickListener { showSessionTimer() }
        if (purchases.isTestEnvironment) {
            binding.timerButton.setOnLongClickListener { showTimerAccessDiagnostics(); true }
        }
        binding.modeDescription.setOnClickListener { showCycleSettings() }
        binding.settingsButton.setOnClickListener {
            reviewController.cancelPending()
            settingsLauncher.launch(Intent(this, SettingsActivity::class.java))
        }
        binding.removeAdsButton.setOnClickListener {
            reviewController.cancelPending()
            if (canShowUi() && !supportFragmentManager.isStateSaved &&
                supportFragmentManager.findFragmentByTag(PurchaseOfferDialog.TAG) == null &&
                supportFragmentManager.findFragmentByTag(LifetimePurchaseDialog.TAG) == null) {
                motionController.stop()
                reviewController.onAutomaticStop()
                restoreUserSettings()
                PurchaseOfferDialog().showNow(supportFragmentManager, PurchaseOfferDialog.TAG)
            }
        }
        binding.backButton.setOnClickListener {
            openHowToUse()
        }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                requestExit()
            }
        })

        binding.playPauseButton.setOnClickListener {
            if (motionController.state == MotionController.State.Stopped) {
                refreshSessionTimerAccess()
                val allowed = sessionTimer.state.minutes == 0 || canUseSessionTimer()
                recordTimerAccessAttempt("start", allowed, sessionTimer.state.minutes)
                if (!allowed) {
                    showTimerRewardDialog()
                    return@setOnClickListener
                }
                reviewController.onSessionStarted()
                sessionTimer.start()
                motionController.start()
            } else {
                motionController.stop()
                reviewController.onManualStop()
            }
        }
        binding.modeSwitch.setOnCheckedChangeListener { _, isChecked ->
            if (renderingStealthSwitch) return@setOnCheckedChangeListener
            reviewController.cancelPending()
            if (!rewardController.setEnabled(isChecked) && isChecked) {
                renderStealthSwitch(false)
                showStealthModeDialog()
            }
        }
        binding.optionsButton.setOnClickListener { view ->
            reviewController.cancelPending()
            val popup = createMainMenu(view) { menuItem: MenuItem ->
                when (menuItem.itemId) {
                    R.id.menu_how_to_use -> openHowToUse()
                    R.id.menu_settings -> settingsLauncher.launch(Intent(this, SettingsActivity::class.java))
                    R.id.menu_contact -> sendEmail() // <-- ДОБАВЛЕНО
                    R.id.menu_share -> shareAppLink()
                    R.id.menu_faq -> openInfoScreen(R.string.menu_faq, R.drawable.my_faq_image, R.string.faq_text)
                }
                true
            }
            popup.show()
        }
    }

    private fun openHowToUse() {
        reviewController.cancelPending()
        startActivity(InfoActivity.howToUseIntent(this))
    }

    private fun showCycleSettings() {
        if (!canShowUi() || supportFragmentManager.isStateSaved || adsController.isFullscreenShowing ||
            supportFragmentManager.findFragmentByTag(CycleSettingsDialogFragment.TAG) != null) return
        reviewController.cancelPending()
        motionController.stop()
        reviewController.onAutomaticStop()
        CycleSettingsDialogFragment.newInstance().showNow(supportFragmentManager, CycleSettingsDialogFragment.TAG)
    }

    private fun renderStoppedAppearance() {
        val calm = prefs.getBoolean("calm_background_before_start", true)
        binding.movingBackground.setCalmBackground(calm)
        setReadyStatusVisible(calm)
    }

    private fun setReadyStatusVisible(visible: Boolean) {
        val visibility = if (visible) View.VISIBLE else View.GONE
        binding.readyStatusContainer.visibility = visibility
        binding.readyStatusTextView.visibility = visibility
    }

    internal fun canUseSessionTimer() = timerRewardController.hasAccess()

    private fun refreshSessionTimerAccess() {
        if (!::sessionTimer.isInitialized) return
        if (sessionTimer.clearUnavailableSelection(canUseSessionTimer())) {
            // Only the chosen duration is reset. A genuine daily reward is never erased.
            prefs.edit { putInt(SessionTimerController.PREFERENCE, 0) }
        } else {
            renderSessionTimer(sessionTimer.state)
        }
    }

    /** Test-only evidence for a reported access mismatch. Never changes entitlements or logs secrets. */
    private fun recordTimerAccessAttempt(action: String, allowed: Boolean, minutes: Int) {
        if (!purchases.isTestEnvironment) return
        val reward = PreferenceRewardAccessStore(prefs,
            PreferenceRewardAccessStore.TIMER_DATE, PreferenceRewardAccessStore.TIMER_ENABLED).read()
        lastTimerAccessAttempt = "lastAction=$action\nlastActionAllowed=$allowed\n" +
            "lastActionMinutes=$minutes\nlastActionLocalTime=${java.time.ZonedDateTime.now()}\n" +
            "lastActionPaidAccess=${purchases.state.value.owned}\n" +
            "lastActionRewardDate=${reward.date}\nlastActionRewardEnabled=${reward.enabled}"
    }

    private fun showTimerAccessDiagnostics() {
        if (!purchases.isTestEnvironment || !canShowUi() ||
            supportFragmentManager.isStateSaved || adsController.isFullscreenShowing ||
            timerDiagnosticsDialog?.isShowing == true) return
        reviewController.cancelPending()
        val reward = PreferenceRewardAccessStore(prefs,
            PreferenceRewardAccessStore.TIMER_DATE, PreferenceRewardAccessStore.TIMER_ENABLED).read()
        val timer = sessionTimer.state
        val report = "timerDiagnostics=20261205\nversion=${BuildConfig.VERSION_NAME}\n" +
            "package=$packageName\nenvironment=${BuildConfig.PURCHASE_ENVIRONMENT}\n" +
            "localDate=${java.time.LocalDate.now()}\nsavedRewardDate=${reward.date}\n" +
            "savedRewardEnabled=${reward.enabled}\npaidAccess=${purchases.state.value.owned}\n" +
            "canUseTimer=${canUseSessionTimer()}\nphase=${timer.phase}\nminutes=${timer.minutes}\n" +
            "remainingSeconds=${timer.remainingSeconds}\nsessionRunning=${timer.sessionRunning}\n" +
            (lastTimerAccessAttempt ?: "lastAction=none")
        timerDiagnosticsDialog = com.google.android.material.dialog.MaterialAlertDialogBuilder(this, R.style.ThemeOverlay_MouseMover_RewardDialog)
            .setTitle(R.string.timer_diagnostics_title)
            .setMessage(getString(R.string.timer_diagnostics_hint) + "\n\n" + report)
            .setPositiveButton(R.string.timer_diagnostics_copy) { _, _ ->
                (getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager)
                    .setPrimaryClip(android.content.ClipData.newPlainText("Mouse Mover timer diagnostics", report))
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show().also { dialog ->
                dialog.findViewById<android.widget.TextView>(android.R.id.message)?.setTextIsSelectable(true)
                dialog.window?.let { window ->
                    window.attributes = window.attributes.apply {
                        screenBrightness = (prefs.getInt("brightness", 100) / 100f).coerceIn(0f, 1f)
                    }
                }
            }
    }

    private fun applySessionTimer(minutes: Int) {
        prefs.edit { putInt(SessionTimerController.PREFERENCE, minutes) }
        sessionTimer.configure(minutes)
    }

    private fun showTimerRewardDialog(minutes: Int? = null) {
        if (!canShowUi() || supportFragmentManager.isStateSaved || adsController.isFullscreenShowing ||
            timerRewardDialog?.isShowing == true) return
        reviewController.cancelPending()
        restoreUserSettings()
        timerRewardDialog = StealthRewardDialog(this,
            onRetry = { adsController.retryRewarded() },
            titleRes = R.string.session_timer_title,
            messageRes = R.string.session_timer_reward_message,
            onDismiss = { onTimerDialogVisibilityChanged(timerDialogVisible) }
        ) {
            // Do not depend on the SDK using a separate Activity to pause motion.
            motionController.stop()
            reviewController.onAutomaticStop()
            adsController.showRewarded {
                timerRewardController.grant()
                if (minutes != null) applySessionTimer(minutes)
                timerRewardNoticePending = true
            }
        }.also { it.show(adsController.rewardedState) }
    }

    private fun showTimerRewardNoticeIfReady() {
        if (timerRewardNoticePending && canShowUi() &&
            lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED) &&
            !adsController.isFullscreenShowing) {
            timerRewardNoticePending = false
            showSafeToast(R.string.session_timer_reward_granted)
        }
    }

    private fun showSessionTimer() {
        if (!canShowUi() || supportFragmentManager.isStateSaved ||
            supportFragmentManager.findFragmentByTag(SessionTimerDialogFragment.TAG) != null) return
        reviewController.cancelPending()
        SessionTimerDialogFragment.newInstance(sessionTimer.state.minutes)
            .showNow(supportFragmentManager, SessionTimerDialogFragment.TAG)
    }

    private fun renderSessionTimer(state: SessionTimerController.State) {
        // A countdown started with valid access may finish after midnight; new starts stay gated.
        val locked = !canUseSessionTimer() && state.phase != SessionTimerController.Phase.RUNNING
        binding.timerButton.isSelected = state.minutes > 0 && !locked
        val status = getString(when {
            locked -> R.string.session_timer_locked
            state.minutes > 0 -> R.string.session_timer_enabled
            else -> R.string.session_timer_disabled
        })
        if (ViewCompat.getStateDescription(binding.timerButton) != status)
            ViewCompat.setStateDescription(binding.timerButton, status)
        binding.mainContainer.setTimerStatusRequired(state.minutes > 0)
        binding.timerStatus.text = if (state.minutes > 0 && locked) getString(R.string.session_timer_locked) else when (state.phase) {
            SessionTimerController.Phase.OFF -> ""
            SessionTimerController.Phase.READY -> getString(R.string.session_timer_ready, formatSessionTime(state.remainingSeconds))
            SessionTimerController.Phase.RUNNING -> getString(R.string.session_timer_running, formatSessionTime(state.remainingSeconds))
            SessionTimerController.Phase.FINISHED -> getString(R.string.session_timer_finished)
        }
        binding.mainContainer.refreshTimerDescription()
        (supportFragmentManager.findFragmentByTag(SessionTimerDialogFragment.TAG) as? SessionTimerDialogFragment)?.render(state, canUseSessionTimer())
    }

    internal fun onTimerDialogVisibilityChanged(visible: Boolean) {
        timerDialogVisible = visible
        if (!canShowUi()) return
        if (visible || timerRewardDialog?.isShowing == true) {
            reviewController.cancelPending()
            restoreUserSettings()
        } else if (motionController.state is MotionController.State.Waiting) {
            setScreenBrightness(0.02f)
        }
    }

    private fun requestExit() {
        reviewController.cancelPending()
        val now = SystemClock.elapsedRealtime()
        val previous = exitRequestedAt
        if (previous != null && now - previous in 0L..2000L) {
            clearExitRequest()
            finishAffinity()
        } else {
            clearExitRequest()
            exitRequestedAt = now
            exitToast = Toast.makeText(this, R.string.main_back_to_exit, Toast.LENGTH_SHORT)
                .also { it.show() }
        }
    }

    private fun clearExitRequest() {
        exitRequestedAt = null
        exitToast?.cancel()
        exitToast = null
    }

    private fun showStealthModeDialog() {
        if (!canShowUi()) return

        if (stealthDialog?.isShowing == true) return
        stealthDialog = StealthRewardDialog(this, onRetry = { adsController.retryRewarded() }) {
            adsController.showRewarded()
        }.also {
            it.show(adsController.rewardedState)
        }
    }

    private fun renderStealthSwitch(enabled: Boolean) {
        renderingStealthSwitch = true
        try {
            binding.modeSwitch.isChecked = enabled
        } finally {
            renderingStealthSwitch = false
        }
        updateModeDescription(enabled)
    }

    private fun updateModeDescription(stealth: Boolean) {
        val pauseSeconds = prefs.getInt("pause_duration", 36).coerceIn(0, 180) * 5
        binding.modeDescription.text = if (stealth) {
            getString(R.string.motion_description_stealth)
        } else {
            getString(R.string.motion_description, prefs.getInt("active_duration", 10).coerceAtLeast(1),
                pauseSeconds / 60, pauseSeconds % 60)
        }
        binding.modeDescription.contentDescription =
            "${getString(R.string.cycle_settings_open)}. ${binding.modeDescription.text}"
    }

    private fun updateStealthSwitchState() {
        renderStealthSwitch(rewardController.isEnabled())
        if (::adsController.isInitialized) {
            stealthDialog?.render(adsController.rewardedState)
            timerRewardDialog?.render(adsController.rewardedState)
            showTimerRewardNoticeIfReady()
        }
    }

    private fun openInfoScreen(titleResId: Int, imageResId: Int, textResId: Int) {
        val intent = Intent(this, InfoActivity::class.java).apply {
            putExtra("EXTRA_TITLE_RES_ID", titleResId)
            putExtra("EXTRA_IMAGE_RES_ID", imageResId)
            putExtra("EXTRA_TEXT_RES_ID", textResId)
        }
        startActivity(intent)
    }

    private fun shareAppLink() {
        val url = "https://apps.rustore.ru/app/com.divinegames.mmover"
        val shareText = getString(R.string.share_app_text, url)

        val sendIntent = Intent().apply {
            action = Intent.ACTION_SEND
            putExtra(Intent.EXTRA_TEXT, shareText)
            type = "text/plain"
        }

        val shareIntent = Intent.createChooser(sendIntent, null)
        startActivity(shareIntent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.action == PaymentReturn.ACTION) {
            returningFromPayment = true
            adsController.setPaymentReturnVisible(true)
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean(PaymentReturn.ACTION, returningFromPayment)
        super.onSaveInstanceState(outState)
    }

    override fun onResumeFragments() {
        super.onResumeFragments()
        // onResume already refreshes the locally saved invoice. Reuse the open
        // dialog on warm return and restore it after Android reclaimed our process.
        if (returningFromPayment && !isFinishing && !supportFragmentManager.isStateSaved &&
            supportFragmentManager.findFragmentByTag(LifetimePurchaseDialog.TAG) == null) {
            LifetimePurchaseDialog().showNow(supportFragmentManager, LifetimePurchaseDialog.TAG)
        }
    }

    internal fun onPurchaseClosedByUser() {
        returningFromPayment = false
        adsController.setPaymentReturnVisible(false)
    }

    override fun onResume() {
        super.onResume()
        if (screenLanguage != LocaleHelper.getEffectiveLanguage(this)) {
            // Defer recreation until resume/result delivery finishes on Android 5.
            androidx.core.app.ActivityCompat.recreate(this)
            return
        }
        if (settingsResultReceived) {
            settingsResultReceived = false
            val newStyle = prefs.getString("animation_style", "generated_contrast_noise")
            backgroundDirty = backgroundStyle != newStyle
            backgroundStyle = newStyle
        }
        purchases.onForeground()
        reviewController.onResume()
        rewardController.onResume()
        timerRewardController.onResume()
        adsController.onResume()
        showTimerRewardNoticeIfReady()

        logMem("onResume")
        restoreUserSettings()
        if (motionController.state == MotionController.State.Stopped) renderStoppedAppearance()
        if (backgroundDirty) {
            backgroundDirty = false
            binding.movingBackground.loadBackgroundWithCallback {
                Log.d("MainActivity", "Фон перезагружен после возврата из SettingsActivity")
            }
        }
        updateStealthSwitchState()

    }

    override fun onPause() {
        clearExitRequest()
        super.onPause()
        logMem("onPause")
        purchases.onBackground()
        reviewController.onPause()
        motionController.stop()
        rewardController.onPause()
        timerRewardController.onPause()
        adsController.onPause()
    }

    override fun onDestroy() {
        clearExitRequest()
        reviewController.close()
        stealthDialog?.dismiss()
        stealthDialog = null
        timerRewardDialog?.dismiss()
        timerRewardDialog = null
        timerDiagnosticsDialog?.dismiss()
        timerDiagnosticsDialog = null
        adsController.close()
        rewardController.close()
        timerRewardController.close()
        sessionTimer.close()
        motionController.close()
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        stopVibration()
        super.onDestroy()
    }

    private fun keepScreenOn() {
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    private fun allowScreenToLock() {
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    private fun startVibration() {
        val vibrationEnabled = prefs.getBoolean("vibration_enabled", true)
        if (!vibrationEnabled) return

        val deviceVibrator = vibrator ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            deviceVibrator.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 100, 500), 0))
        } else {
            @Suppress("DEPRECATION")
            deviceVibrator.vibrate(longArrayOf(0, 100, 500), 0)
        }
    }

    private fun stopVibration() {
        vibrator?.cancel()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus) clearExitRequest()
        if (!hasFocus && ::reviewController.isInitialized) reviewController.cancelPending()
    }

    private fun canPromptForReview(): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.M &&
        canShowUi() && lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED) &&
            window.decorView.hasWindowFocus() &&
            motionController.state == MotionController.State.Stopped &&
            stealthDialog?.isShowing != true && timerRewardDialog?.isShowing != true &&
            !timerDialogVisible && !adsController.isFullscreenShowing &&
            supportFragmentManager.findFragmentByTag(CycleSettingsDialogFragment.TAG) == null &&
            supportFragmentManager.findFragmentByTag(LifetimePurchaseDialog.TAG) == null &&
            supportFragmentManager.findFragmentByTag(PurchaseOfferDialog.TAG) == null

    private fun logMem(tag: String) {
        val rt = Runtime.getRuntime()
        val used = (rt.totalMemory() - rt.freeMemory()) / (1024 * 1024)
        val free = rt.freeMemory() / (1024 * 1024)
        val total = rt.totalMemory() / (1024 * 1024)
        val max = rt.maxMemory() / (1024 * 1024)

        Log.d("MEM", "$tag used=${used}MB free=${free}MB total=${total}MB max=${max}MB")
    }

}
