package com.divinegames.mmover

import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import com.google.android.material.chip.Chip

/** Both the full settings screen and quick editor use settings_seekbar and this formatter. */
internal object CycleDurationUi {
    fun title(setting: CycleDurationSetting): Int = when (setting) {
        CycleDurationSetting.MOVEMENT -> R.string.active_duration_title
        CycleDurationSetting.PAUSE -> R.string.pause_duration_title
    }

    fun format(context: Context, setting: CycleDurationSetting, value: Int): String {
        val seconds = setting.seconds(value)
        val locale = context.appLocale
        return when (setting) {
            CycleDurationSetting.MOVEMENT -> String.format(locale, "%d %s", seconds,
                context.getString(R.string.seconds_abbreviation_single))
            CycleDurationSetting.PAUSE -> String.format(locale, "%02d %s %02d %s",
                seconds / 60, context.getString(R.string.minutes_abbreviation),
                seconds % 60, context.getString(R.string.seconds_abbreviation))
        }
    }

    fun bindRow(row: View, setting: CycleDurationSetting, initialValue: Int, onChange: (Int) -> Unit) {
        // Included preference rows reuse child IDs. The dialog's Bundle owns the draft;
        // restoring the shared hierarchy would overwrite both sliders with the last row.
        row.isSaveFromParentEnabled = false
        val titleView = row.findViewById<TextView>(android.R.id.title)
        val summary = row.findViewById<TextView>(android.R.id.summary)
        val parent = row as LinearLayout
        val density = row.resources.displayMetrics.density
        fun dp(value: Int) = (value * density + 0.5f).toInt()
        // The quick editor keeps full touch targets but needs less decorative row padding.
        parent.setPaddingRelative(dp(12), dp(8), dp(12), dp(12))
        val decrease = row.findViewById<View>(R.id.cycleDurationDecrease)
        val increase = row.findViewById<View>(R.id.cycleDurationIncrease)
        val slider = row.findViewById<SeekBar>(androidx.preference.R.id.seekbar)
        (slider.layoutParams as LinearLayout.LayoutParams).topMargin = 0
        titleView.setText(title(setting))
        decrease.contentDescription = row.context.getString(R.string.cycle_duration_decrease, titleView.text)
        increase.contentDescription = row.context.getString(R.string.cycle_duration_increase, titleView.text)
        val presets = if (setting == CycleDurationSetting.PAUSE) {
            val group = LayoutInflater.from(row.context).inflate(R.layout.cycle_pause_presets, parent, false)
            parent.addView(group)
            listOf(R.id.cyclePauseNone to 0, R.id.cyclePauseFiveSeconds to 1,
                R.id.cyclePauseThreeMinutes to 36, R.id.cyclePauseFifteenMinutes to 180)
                .map { (id, value) -> group.findViewById<Chip>(id) to value }
        } else emptyList()

        fun render(value: Int) {
            summary.text = format(row.context, setting, value)
            decrease.isEnabled = value > setting.minimum
            increase.isEnabled = value < setting.maximum
            decrease.alpha = if (decrease.isEnabled) 1f else 0.4f
            increase.alpha = if (increase.isEnabled) 1f else 0.4f
            presets.forEach { (chip, preset) -> chip.isChecked = value == preset }
        }
        // Use an offset instead of SeekBar.min, which was only added in API 26.
        slider.max = setting.maximum - setting.minimum
        slider.progress = setting.normalize(initialValue) - setting.minimum
        slider.keyProgressIncrement = 1
        slider.isFocusable = true
        slider.contentDescription = titleView.text
        render(setting.normalize(initialValue))
        slider.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar, progress: Int, fromUser: Boolean) {
                val value = setting.normalize(progress + setting.minimum)
                render(value)
                onChange(value)
            }
            override fun onStartTrackingTouch(seekBar: SeekBar) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar) = Unit
        })
        decrease.setOnClickListener { slider.progress = (slider.progress - 1).coerceAtLeast(0) }
        increase.setOnClickListener { slider.progress = (slider.progress + 1).coerceAtMost(slider.max) }
        presets.forEach { (chip, value) ->
            chip.setOnClickListener {
                slider.progress = value - setting.minimum
                // Tapping the selected preset must not leave a matching value unchecked.
                render(setting.normalize(slider.progress + setting.minimum))
            }
        }
    }
}
