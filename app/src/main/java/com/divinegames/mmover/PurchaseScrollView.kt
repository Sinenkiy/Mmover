package com.divinegames.mmover

import android.content.Context
import android.graphics.Rect
import android.util.AttributeSet
import android.view.View
import androidx.core.widget.NestedScrollView

/** Keep cursor/focus scrolling in sync with the form's changing keyboard viewport. */
class PurchaseScrollView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : NestedScrollView(context, attrs) {
    override fun requestChildRectangleOnScreen(child: View, rectangle: Rect, immediate: Boolean): Boolean {
        // TextView.bringPointIntoView requests an animated rectangle even when smoothScrolling
        // is disabled. Its remaining deltas can move a field again after IME insets aligned it.
        // Only these automatic requests are immediate; touch scrolling and flings stay unchanged.
        return super.requestChildRectangleOnScreen(child, rectangle, true)
    }
}
