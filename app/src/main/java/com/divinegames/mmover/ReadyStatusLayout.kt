package com.divinegames.mmover

import android.content.Context
import android.util.AttributeSet
import android.view.View
import android.widget.LinearLayout

/** Keeps the decorative mouse inside the free space between the two control panels. */
class ReadyStatusLayout @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : LinearLayout(context, attrs) {
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val icon = findViewById<View>(R.id.readyMouseIcon)
        val label = findViewById<View>(R.id.readyStatusTextView)
        val availableHeight = (MeasureSpec.getSize(heightMeasureSpec) - paddingTop - paddingBottom)
            .coerceAtLeast(0)
        val bounded = MeasureSpec.getMode(heightMeasureSpec) != MeasureSpec.UNSPECIFIED
        val labelWidth = getChildMeasureSpec(widthMeasureSpec, paddingLeft + paddingRight,
            LayoutParams.MATCH_PARENT)
        label.measure(labelWidth, MeasureSpec.makeMeasureSpec(availableHeight,
            if (bounded) MeasureSpec.AT_MOST else MeasureSpec.UNSPECIFIED))

        val gap = dp(12)
        val iconSize = if (bounded) minOf(dp(88), availableHeight - label.measuredHeight - gap) else dp(88)
        val showIcon = iconSize >= dp(40)
        icon.visibility = if (showIcon) View.VISIBLE else View.GONE
        (icon.layoutParams as LayoutParams).apply {
            width = iconSize.coerceAtLeast(0)
            height = width
            bottomMargin = if (showIcon) gap else 0
        }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density + 0.5f).toInt()
}
