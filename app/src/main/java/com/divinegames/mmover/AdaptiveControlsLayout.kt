package com.divinegames.mmover

import android.content.Context
import android.util.AttributeSet
import android.widget.LinearLayout

/** Keeps the reference row, wrapping its two groups when translated/scaled labels need more room. */
class AdaptiveControlsLayout @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : LinearLayout(context, attrs) {
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val available = (MeasureSpec.getSize(widthMeasureSpec) - paddingLeft - paddingRight).coerceAtLeast(0)
        var naturalWidth = 0
        for (index in 0 until childCount) {
            val child = getChildAt(index)
            if (child.visibility == GONE) continue
            child.measure(MeasureSpec.makeMeasureSpec(available, MeasureSpec.AT_MOST),
                MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
            naturalWidth += child.measuredWidth
        }
        val direction = if (naturalWidth > available) VERTICAL else HORIZONTAL
        if (orientation != direction) orientation = direction
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }
}
