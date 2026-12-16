package com.divinegames.mmover

import android.content.Context
import android.content.pm.ActivityInfo
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.Lifecycle
import androidx.preference.PreferenceManager

// Leave tablets, unfolded large screens and multi-window sessions under system control.
internal fun preferredOrientation(smallestWidthDp: Int, inMultiWindow: Boolean): Int =
    if (!inMultiWindow && smallestWidthDp in 1 until 600) ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
    else ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED

abstract class BaseActivity : AppCompatActivity() {

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(LocaleHelper.onAttach(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val orientation = preferredOrientation(
            resources.configuration.smallestScreenWidthDp,
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && isInMultiWindowMode
        )
        if (requestedOrientation != orientation) requestedOrientation = orientation
    }

    override fun onResume() {
        super.onResume()
        if (this !is SplashScreenActivity) {
            restoreUserSettings()
        }
    }

    protected fun restoreUserSettings() {
        val prefs = PreferenceManager.getDefaultSharedPreferences(this)
        val brightnessValue = prefs.getInt("brightness", 100) / 100f
        setScreenBrightness(brightnessValue)
    }

    protected fun setScreenBrightness(level: Float) {
        val layoutParams = window.attributes
        layoutParams.screenBrightness = level.coerceIn(0f, 1f)
        window.attributes = layoutParams
    }

    protected fun canShowUi(): Boolean {
        return !isFinishing &&
                !isDestroyed &&
                lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
    }

    protected fun showSafeToast(message: String) {
        runOnUiThread {
            if (!canShowUi()) return@runOnUiThread
            Toast.makeText(applicationContext, message, Toast.LENGTH_SHORT).show()
        }
    }

    protected fun showSafeToast(resId: Int) {
        runOnUiThread {
            if (!canShowUi()) return@runOnUiThread
            Toast.makeText(applicationContext, getString(resId), Toast.LENGTH_SHORT).show()
        }
    }
}