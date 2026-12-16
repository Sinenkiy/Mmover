package com.divinegames.mmover

import android.content.Context
import android.text.TextPaint
import android.util.AttributeSet
import android.util.TypedValue
import com.google.android.material.button.MaterialButton

/** Use one text size for both actions so a longer Stop label cannot resize the button. */
class MotionActionButton @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : MaterialButton(context, attrs) {
    private val preferredTextSize = textSize
    private val sizingPaint = TextPaint()

    init { maxLines = 1 }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        val available = measuredWidth - compoundPaddingLeft - compoundPaddingRight
        if (available <= 0) return
        sizingPaint.set(paint)
        val labels = listOf(context.getString(R.string.motion_start), context.getString(R.string.motion_stop))
        var size = preferredTextSize
        val minimum = minOf(preferredTextSize,
            TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 14f, resources.displayMetrics))
        val step = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 1f, resources.displayMetrics)
        while (true) {
            sizingPaint.textSize = size
            if (labels.all { sizingPaint.measureText(it) <= available } || size <= minimum) break
            size = (size - step).coerceAtLeast(minimum)
        }
        if (textSize != size) {
            setTextSize(TypedValue.COMPLEX_UNIT_PX, size)
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        }
    }
}
