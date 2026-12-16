package com.divinegames.mmover

import android.annotation.SuppressLint
import android.content.Context
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import com.google.android.material.button.MaterialButton

/** A normal step button that repeats its existing click action while held. */
class RepeatingStepButton @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = com.google.android.material.R.attr.materialButtonStyle
) : MaterialButton(context, attrs, defStyleAttr) {
    private var pointerId = MotionEvent.INVALID_POINTER_ID
    private var suppressReleaseClick = false
    private var repeating = false
    private var generation = 0
    // Nullable because View can call overridden lifecycle methods during construction.
    private var repeatTask: Runnable? = null
    private var repeatOwner: Any? = null

    init {
        setOnLongClickListener {
            if (repeating) return@setOnLongClickListener true
            if (pointerId == MotionEvent.INVALID_POINTER_ID) {
                // Accessibility/keyboard long-click is a single step, never an endless hold.
                isEnabled && performClick()
            } else if (canRepeat()) {
                suppressReleaseClick = true
                repeating = true
                val startedGeneration = generation
                val task = object : Runnable {
                    override fun run() {
                        if (!repeating || generation != startedGeneration || !canRepeat()) return
                        performClick()
                        // A click can disable, detach or recycle this button synchronously.
                        if (repeating && generation == startedGeneration && canRepeat()) {
                            postDelayed(this, REPEAT_INTERVAL_MS)
                        }
                    }
                }
                repeatTask = task
                task.run()
                true
            } else {
                false
            }
        }
    }

    /** Rebinding the same preference preserves a hold; recycling it for another cancels it. */
    fun bindRepeatOwner(owner: Any) {
        if (repeatOwner !== owner) {
            cancelPendingInputEvents()
            repeatOwner = owner
        }
    }

    // Touch repeats and accessibility clicks dispatch the same existing step action.
    override fun performClick(): Boolean = super.performClick()

    // MaterialButton handles tap clicks through super; held steps call performClick above.
    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                cancelGesture()
                suppressReleaseClick = false
                if (isEnabled) pointerId = event.getPointerId(0)
            }
            MotionEvent.ACTION_MOVE -> {
                val index = event.findPointerIndex(pointerId)
                if (index < 0 || event.getX(index) < 0 || event.getX(index) >= width ||
                    event.getY(index) < 0 || event.getY(index) >= height
                ) {
                    cancelGesture()
                    sendCancelToSuper(event)
                    return true
                }
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                cancelGesture()
                sendCancelToSuper(event)
                return true
            }
            MotionEvent.ACTION_UP -> {
                val suppressClick = suppressReleaseClick
                // A short tap keeps the platform click/ripple/accessibility behavior.
                val handled = if (suppressClick) sendCancelToSuper(event) else super.onTouchEvent(event)
                cancelGesture()
                return handled
            }
            MotionEvent.ACTION_CANCEL -> {
                cancelGesture()
                return super.onTouchEvent(event)
            }
        }
        return super.onTouchEvent(event)
    }

    private fun sendCancelToSuper(event: MotionEvent): Boolean {
        val cancel = MotionEvent.obtain(event)
        return try {
            cancel.action = MotionEvent.ACTION_CANCEL
            super.onTouchEvent(cancel)
        } finally {
            cancel.recycle()
        }
    }

    private fun canRepeat(): Boolean = pointerId != MotionEvent.INVALID_POINTER_ID &&
        isEnabled && isPressed && isShown && isAttachedToWindow && hasWindowFocus()

    private fun cancelGesture() {
        generation++
        repeating = false
        repeatTask?.let { removeCallbacks(it) }
        repeatTask = null
        pointerId = MotionEvent.INVALID_POINTER_ID
        suppressReleaseClick = true
        cancelLongPress()
        isPressed = false
    }

    override fun setEnabled(enabled: Boolean) {
        super.setEnabled(enabled)
        if (!enabled) cancelGesture()
    }

    override fun onCancelPendingInputEvents() {
        super.onCancelPendingInputEvents()
        cancelGesture()
    }

    override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
        super.onWindowFocusChanged(hasWindowFocus)
        if (!hasWindowFocus) cancelGesture()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (visibility != View.VISIBLE) cancelGesture()
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (visibility != View.VISIBLE) cancelGesture()
    }

    override fun onDetachedFromWindow() {
        cancelGesture()
        super.onDetachedFromWindow()
    }

    private companion object {
        const val REPEAT_INTERVAL_MS = 120L
    }
}
