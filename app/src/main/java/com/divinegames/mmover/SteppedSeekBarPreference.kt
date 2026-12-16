package com.divinegames.mmover

import android.content.Context
import android.util.AttributeSet
import android.view.View
import android.widget.TextView
import androidx.preference.PreferenceViewHolder
import androidx.preference.SeekBarPreference

/** Buttons and dragging use the same AndroidX preference, validation and persisted value. */
open class SteppedSeekBarPreference @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = androidx.preference.R.attr.seekBarPreferenceStyle
) : SeekBarPreference(context, attrs, defStyleAttr) {
    override fun onBindViewHolder(holder: PreferenceViewHolder) {
        val slider = holder.findViewById(androidx.preference.R.id.seekbar) as StepperSeekBar
        // RecyclerView can reuse this row for a different preference.
        slider.onProgressSettled = null
        super.onBindViewHolder(holder)
        val decrease = holder.findViewById(R.id.cycleDurationDecrease) as RepeatingStepButton
        val increase = holder.findViewById(R.id.cycleDurationIncrease) as RepeatingStepButton
        decrease.bindRepeatOwner(this)
        increase.bindRepeatOwner(this)
        val summaryView = holder.findViewById(android.R.id.summary) as TextView
        decrease.contentDescription = context.getString(R.string.cycle_duration_decrease, title)
        increase.contentDescription = context.getString(R.string.cycle_duration_increase, title)

        fun render() {
            decrease.isEnabled = isEnabled && value > min
            increase.isEnabled = isEnabled && value < max
            decrease.alpha = if (decrease.isEnabled) 1f else 0.4f
            increase.alpha = if (increase.isEnabled) 1f else 0.4f
            // AndroidX avoids rebinding the row while dragging; refresh formatted summaries here.
            summaryView.text = summary
            summaryView.visibility = if (summary.isNullOrEmpty()) View.GONE else View.VISIBLE
        }

        fun step(delta: Int) {
            if (!isEnabled) return
            val next = (value + delta).coerceIn(min, max)
            if (next != value && callChangeListener(next)) {
                value = next
                slider.progress = value - min
            }
            render()
        }

        decrease.setOnClickListener { step(-1) }
        increase.setOnClickListener { step(1) }
        slider.onProgressSettled = ::render
        render()
    }
}
