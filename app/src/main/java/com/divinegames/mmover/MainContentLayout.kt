package com.divinegames.mmover

import android.content.Context
import android.util.AttributeSet
import android.util.TypedValue
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.constraintlayout.widget.ConstraintLayout
import kotlin.math.ceil

/** Reserve room for status text before spending the remaining height on a repeated hint. */
class MainContentLayout @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : ConstraintLayout(context, attrs) {
    private var timerStatusRequired = false

    fun setTimerStatusRequired(required: Boolean) {
        if (timerStatusRequired == required) return
        timerStatusRequired = required
        findViewById<View>(R.id.timerStatus).visibility = if (required) View.VISIBLE else View.GONE
        requestLayout()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val hint = findViewById<TextView>(R.id.mainHint)
        val action = findViewById<TextView>(R.id.playPauseButton)
        val timerStatus = findViewById<TextView>(R.id.timerStatus)
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        if (MeasureSpec.getMode(heightMeasureSpec) != MeasureSpec.UNSPECIFIED) {
            fun occupied(id: Int): Int {
                val view = findViewById<View>(id)
                if (view.visibility == View.GONE) return 0
                val margins = view.layoutParams as? ViewGroup.MarginLayoutParams
                return view.measuredHeight + (margins?.topMargin ?: 0) + (margins?.bottomMargin ?: 0)
            }
            val available = measuredHeight - paddingTop - paddingBottom
            var occupied = listOf(R.id.titleBar, R.id.ad_view_container_top, R.id.modePanel,
                R.id.controlsPanel, R.id.ad_view_container_bottom).sumOf(::occupied)
            fun textHeight(text: TextView, panelId: Int): Int {
                val margins = text.layoutParams as ViewGroup.MarginLayoutParams
                // Measure hidden text at its actual width instead of toggling visibility
                // every pass, which would continually request another layout.
                if (text.visibility == View.GONE) {
                    val panel = findViewById<View>(panelId)
                    val width = (panel.measuredWidth - panel.paddingLeft - panel.paddingRight -
                        margins.leftMargin - margins.rightMargin).coerceAtLeast(0)
                    text.measure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY),
                        MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
                }
                return text.measuredHeight + margins.topMargin + margins.bottomMargin
            }
            val hintHeight = textHeight(hint, R.id.controlsPanel)
            val timerHeight = if (timerStatusRequired) textHeight(timerStatus, R.id.modePanel) else 0
            if (hint.visibility == View.GONE) occupied += hintHeight
            if (timerStatusRequired && timerStatus.visibility == View.GONE) occupied += timerHeight
            // Two lines at the countdown's minimum 12sp, plus line leading and padding.
            val statusHeight = ceil(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP,
                12f, resources.displayMetrics) * 2.5f +
                4f * resources.displayMetrics.density).toInt()
            val visibility = if (available - occupied < statusHeight) View.GONE else View.VISIBLE
            val afterHint = occupied - if (visibility == View.GONE) hintHeight else 0
            val timerVisibility = if (timerStatusRequired && available - afterHint >= statusHeight)
                View.VISIBLE else View.GONE
            if (hint.visibility != visibility || timerStatus.visibility != timerVisibility) {
                hint.visibility = visibility
                timerStatus.visibility = timerVisibility
                super.onMeasure(widthMeasureSpec, heightMeasureSpec)
            }
        }
        val description = if (hint.visibility == View.GONE) "${action.text}. ${hint.text}" else null
        if (action.contentDescription != description) action.contentDescription = description
        refreshTimerDescription()
    }

    internal fun refreshTimerDescription() {
        val timerStatus = findViewById<TextView>(R.id.timerStatus)
        val timer = findViewById<View>(R.id.timerButton)
        val title = context.getString(R.string.session_timer_title)
        val timerDescription = if (timerStatusRequired && timerStatus.visibility == View.GONE)
            "$title. ${timerStatus.text}" else title
        if (timer.contentDescription != timerDescription) timer.contentDescription = timerDescription
    }
}
