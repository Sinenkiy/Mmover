package com.divinegames.mmover

import android.content.Intent
import android.os.Bundle
import androidx.activity.OnBackPressedCallback
import androidx.core.content.edit
import androidx.core.view.isInvisible
import com.divinegames.mmover.databinding.ActivityOnboardingBinding

class StartActivity : BaseActivity() {
    companion object {
        internal const val RETURN_TO_MAIN = "returnToExistingMain"
        internal const val PAGE_KEY = "onboarding_page"
        internal const val PAGE_VERSION_KEY = "onboarding_page_version"
    }

    private lateinit var binding: ActivityOnboardingBinding
    private var showingOnboarding = false
    private var navigated = false
    private var page = 0
    private val onboardingPrefs by lazy { getSharedPreferences("MyPrefs", MODE_PRIVATE) }
    private val returningToMain get() = intent.getBooleanExtra(RETURN_TO_MAIN, false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val force = intent.getBooleanExtra("forceOnboarding", false)
        intent.removeExtra("forceOnboarding")
        val restoredState = savedInstanceState?.takeIf {
            it.getInt(PAGE_VERSION_KEY, 0) == BuildConfig.VERSION_CODE
        }
        showingOnboarding = restoredState?.getBoolean("showing_onboarding")
            // A completed guide stays completed across app updates, including older installs.
            ?: (force || onboardingPrefs.getInt("lastSeenVersionCode", 0) <= 0)
        if (!showingOnboarding) {
            goToMainActivity()
            return
        }
        page = (restoredState?.getInt(PAGE_KEY) ?: if (!force &&
            onboardingPrefs.getInt(PAGE_VERSION_KEY, 0) == BuildConfig.VERSION_CODE
        ) onboardingPrefs.getInt(PAGE_KEY, 0) else 0).coerceIn(0, 2)
        binding = ActivityOnboardingBinding.inflate(layoutInflater)
        setContentView(binding.root)
        applyHelpInsets(binding.root)
        binding.previousButton.setOnClickListener { showPage(page - 1) }
        binding.startButton.setOnClickListener {
            if (page < 2) {
                showPage(page + 1)
            } else {
                // This is the only completion write. A replay preserves onboarding history.
                if (!returningToMain) {
                    onboardingPrefs.edit {
                        putInt("lastSeenVersionCode", BuildConfig.VERSION_CODE)
                        remove(PAGE_KEY)
                        remove(PAGE_VERSION_KEY)
                    }
                }
                goToMainActivity()
            }
        }
        binding.onboardingScroll.onPageSwipe = { showPage(page + it) }
        binding.onboardingScroll.addOnLayoutChangeListener { view, _, _, _, _, _, _, _, _ ->
            binding.guideContent.fitToViewport(view.height)
        }
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (page > 0) showPage(page - 1)
                else finish()
            }
        })
        renderPage()
    }

    private fun showPage(value: Int) {
        val next = value.coerceIn(0, 2)
        if (next == page) return
        page = next
        if (!returningToMain) {
            onboardingPrefs.edit {
                putInt(PAGE_VERSION_KEY, BuildConfig.VERSION_CODE)
                putInt(PAGE_KEY, page)
            }
        }
        renderPage()
        binding.onboardingScroll.scrollTo(0, 0)
    }

    private fun renderPage() {
        binding.guideContent.showPage(page)
        binding.guideContent.fitToViewport(binding.onboardingScroll.height)
        binding.previousButton.isInvisible = page == 0
        binding.previousButton.isEnabled = page != 0
        binding.startButton.setText(if (page == 2) R.string.guide_finish else R.string.guide_next)
        binding.pageCounter.text = getString(R.string.guide_progress, page + 1, 3)
        binding.pageCounter.contentDescription = getString(R.string.guide_progress_description, page + 1, 3)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean("showing_onboarding", showingOnboarding)
        outState.putInt(PAGE_KEY, page)
        outState.putInt(PAGE_VERSION_KEY, BuildConfig.VERSION_CODE)
        super.onSaveInstanceState(outState)
    }

    private fun goToMainActivity() {
        if (navigated) return
        navigated = true
        if (!returningToMain) startActivity(Intent(this, MainActivity::class.java))
        finish()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
    }
}
