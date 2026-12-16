package com.divinegames.mmover

import android.graphics.Rect
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage

/** Test-only support for the unlabelled skip/close icons in the current Yandex demo. */
internal object DemoAdControls {
    // Invoke only AFTER asserting a genuine onRewarded grant. Never click the creative/CTA.
    fun closeEarnedDemo(): Boolean {
        check(BuildConfig.DEBUG)
        var clicked = false
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val ad = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)
                .singleOrNull { it.javaClass.name == "com.yandex.mobile.ads.common.AdActivity" }
                ?: return@runOnMainSync
            val decor = ad.window.decorView
            if (!decor.hasWindowFocus()) return@runOnMainSync
            val density = decor.resources.displayMetrics.density
            val bounds = Rect()
            if (!decor.getGlobalVisibleRect(bounds)) return@runOnMainSync
            // Demo v8.6 has an image-only skip, then a delayed image-only close at top right.
            // Derive the hit target from a visible ImageView, not guessed screen coordinates.
            val candidates = descendants(decor).filterIsInstance<ImageView>().filter { view ->
                val rect = Rect()
                view.isShown && view.isEnabled && view.alpha > 0f && view.isClickable &&
                    view.getGlobalVisibleRect(rect) &&
                    rect.width() / density in 16f..56f && rect.height() / density in 16f..56f &&
                    rect.left >= bounds.left + bounds.width() * 0.85f &&
                    rect.bottom <= bounds.top + 96 * density
            }.toList()
            // Ambiguity is a failure to find the control, never an excuse to click arbitrary ads.
            if (candidates.size == 1) clicked = candidates.single().performClick()
        }
        return clicked
    }

    private fun descendants(view: View): Sequence<View> = sequence {
        yield(view)
        if (view is ViewGroup) for (i in 0 until view.childCount) yieldAll(descendants(view.getChildAt(i)))
    }
}
