package com.divinegames.mmover.diagnostics

import android.content.Intent
import android.os.Bundle
import androidx.activity.enableEdgeToEdge
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import androidx.lifecycle.ViewModelProvider
import com.divinegames.mmover.BaseActivity
import com.divinegames.mmover.BuildConfig
import com.divinegames.mmover.PreferenceReviewStore
import com.divinegames.mmover.R
import com.divinegames.mmover.ReviewPolicy
import com.divinegames.mmover.SplashScreenActivity
import com.divinegames.mmover.databinding.ActivityReviewDiagnosticsBinding

class ReviewDiagnosticsActivity : BaseActivity() {
    private lateinit var binding: ActivityReviewDiagnosticsBinding
    private lateinit var model: ReviewDiagnosticsViewModel
    private var resumed = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        binding = ActivityReviewDiagnosticsBinding.inflate(layoutInflater)
        setContentView(binding.root)
        ViewCompat.setAccessibilityHeading(binding.diagnosticTitle, true)
        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { view, insets ->
            val safe = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            view.updatePadding(left = safe.left, top = safe.top, right = safe.right, bottom = safe.bottom)
            insets
        }
        ViewCompat.requestApplyInsets(binding.root)
        binding.diagnosticVersion.text = getString(R.string.diagnostic_version,
            BuildConfig.APPLICATION_ID, BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE)
        model = ViewModelProvider(this)[ReviewDiagnosticsViewModel::class.java]
        model.state.observe(this) { render(it) }
        binding.requestNativeReview.setOnClickListener { model.controller.request() }
        binding.openMainApp.setOnClickListener {
            startActivity(Intent(this, SplashScreenActivity::class.java))
        }
    }

    override fun onResume() {
        super.onResume()
        resumed = true
        model.controller.setForeground(window.decorView.hasWindowFocus())
        renderStoredPolicy()
    }

    override fun onPause() {
        resumed = false
        model.controller.setForeground(false)
        super.onPause()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (::model.isInitialized) model.controller.setForeground(resumed && hasFocus)
    }

    private fun render(state: DiagnosticState) {
        binding.requestNativeReview.isEnabled = !state.busy
        binding.openMainApp.isEnabled = !state.busy
        binding.diagnosticStatus.text = when (state.phase) {
            DiagnosticPhase.IDLE -> getString(R.string.diagnostic_idle)
            DiagnosticPhase.PREPARING -> getString(R.string.diagnostic_preparing)
            DiagnosticPhase.LAUNCHED -> getString(R.string.diagnostic_launched)
            DiagnosticPhase.FINISHED -> getString(R.string.diagnostic_finished)
            DiagnosticPhase.CANCELLED -> getString(R.string.diagnostic_cancelled)
            DiagnosticPhase.TIMED_OUT -> getString(R.string.diagnostic_timed_out)
            DiagnosticPhase.FAILED -> getString(R.string.diagnostic_failed,
                state.operation, state.errorName, getString(errorExplanation(state.errorName)))
        }
    }

    private fun errorExplanation(name: String): Int = when {
        "RuStoreUserUnauthorizedException" in name -> R.string.diagnostic_error_auth
        "RuStoreNotInstalledException" in name -> R.string.diagnostic_error_missing
        "RuStoreOutdatedException" in name -> R.string.diagnostic_error_outdated
        "RuStoreReviewExists" in name -> R.string.diagnostic_error_exists
        "RuStoreRequestLimitReached" in name -> R.string.diagnostic_error_limit
        "RuStoreUserBannedException" in name || "RuStoreApplicationBannedException" in name -> R.string.diagnostic_error_banned
        "RuStoreInvalidReviewInfo" in name -> R.string.diagnostic_error_info
        else -> R.string.diagnostic_error_other
    }

    private fun renderStoredPolicy() {
        val store = PreferenceReviewStore(this)
        val record = store.read()
        val remaining = (record.nextRequestAt - System.currentTimeMillis()).coerceAtLeast(0)
        fun yesNo(value: Boolean) = getString(if (value) R.string.diagnostic_yes else R.string.diagnostic_no)
        val pause = if (remaining > 0) getString(R.string.diagnostic_remaining_minutes, (remaining + 59_999) / 60_000)
            else getString(R.string.diagnostic_no)
        binding.diagnosticPolicy.text = getString(R.string.diagnostic_policy_summary,
            record.sessions, record.usageMs / 60_000, yesNo(record.multipleDays), pause,
            yesNo(store.optedOut), yesNo(record.alreadyReviewed), yesNo(ReviewPolicy(store).canPrompt()))
    }
}
