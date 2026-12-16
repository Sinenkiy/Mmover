package com.divinegames.mmover

import android.content.Intent
import android.os.Bundle

/** Legacy entry point delegates to the shared wizard without writing completion itself. */
class OnboardingActivity : BaseActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        startActivity(Intent(this, StartActivity::class.java)
            .putExtra("forceOnboarding", true)
            .putExtra(StartActivity.RETURN_TO_MAIN,
                intent.getBooleanExtra(StartActivity.RETURN_TO_MAIN, false)))
        finish()
    }
}
