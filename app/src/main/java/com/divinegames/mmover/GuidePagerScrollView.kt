package com.divinegames.mmover

import android.content.Context
import android.util.AttributeSet
import android.view.MotionEvent
import androidx.core.widget.NestedScrollView
import kotlin.math.abs

/** Horizontal paging without replacing the accessible vertical scroll container. */
class GuidePagerScrollView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : NestedScrollView(context, attrs) {
    var onPageSwipe: ((Int) -> Unit)? = null
    private var downX = 0f
    private var downY = 0f
    private var horizontal = false

    override fun onInterceptTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
                horizontal = false
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = event.x - downX
                val dy = event.y - downY
                if (abs(dx) > 48 * resources.displayMetrics.density && abs(dx) > abs(dy) * 1.5f) {
                    horizontal = true
                    parent?.requestDisallowInterceptTouchEvent(true)
                    return true
                }
            }
        }
        return super.onInterceptTouchEvent(event)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_MOVE && !horizontal) {
            val dx = event.x - downX
            val dy = event.y - downY
            if (abs(dx) > 48 * resources.displayMetrics.density && abs(dx) > abs(dy) * 1.5f) {
                horizontal = true
                val cancel = MotionEvent.obtain(event)
                cancel.action = MotionEvent.ACTION_CANCEL
                super.onTouchEvent(cancel)
                cancel.recycle()
                parent?.requestDisallowInterceptTouchEvent(true)
            }
        }
        if (horizontal) {
            if (event.actionMasked == MotionEvent.ACTION_UP) {
                val next = if (layoutDirection == LAYOUT_DIRECTION_RTL) event.x > downX else event.x < downX
                onPageSwipe?.invoke(if (next) 1 else -1)
                horizontal = false
                parent?.requestDisallowInterceptTouchEvent(false)
            } else if (event.actionMasked == MotionEvent.ACTION_CANCEL) {
                horizontal = false
                parent?.requestDisallowInterceptTouchEvent(false)
            }
            return true
        }
        return super.onTouchEvent(event)
    }
}
