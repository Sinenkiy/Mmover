package com.divinegames.mmover.reviewtest

import android.os.Bundle
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import com.divinegames.mmover.R
import com.divinegames.mmover.databinding.ActivityReviewPreviewBinding

/** Local design preview; does not start MainActivity, ads, or the native review flow. */
class ReviewPreviewActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val binding = ActivityReviewPreviewBinding.inflate(layoutInflater)
        setContentView(binding.root)
        ViewCompat.setAccessibilityHeading(binding.previewTitle, true)
        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { view, insets ->
            val safe = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            view.updatePadding(left = safe.left, top = safe.top, right = safe.right, bottom = safe.bottom)
            insets
        }
        ViewCompat.requestApplyInsets(binding.root)
        binding.previewTheme.check(when (delegate.localNightMode) {
            AppCompatDelegate.MODE_NIGHT_NO -> R.id.preview_theme_light
            AppCompatDelegate.MODE_NIGHT_YES -> R.id.preview_theme_dark
            else -> R.id.preview_theme_system
        })
        binding.previewTheme.addOnButtonCheckedListener { _, id, checked ->
            if (checked) delegate.localNightMode = when (id) {
                R.id.preview_theme_light -> AppCompatDelegate.MODE_NIGHT_NO
                R.id.preview_theme_dark -> AppCompatDelegate.MODE_NIGHT_YES
                else -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
            }
        }
        binding.showInvitation.setOnClickListener {
            if (!supportFragmentManager.isStateSaved &&
                supportFragmentManager.findFragmentByTag(INVITATION_TAG) == null) {
                // Synchronous add also prevents duplicate windows from rapid taps.
                ReviewInvitationDialog().showNow(supportFragmentManager, INVITATION_TAG)
            }
        }
    }

    private companion object {
        const val INVITATION_TAG = "review_invitation_preview"
    }
}
