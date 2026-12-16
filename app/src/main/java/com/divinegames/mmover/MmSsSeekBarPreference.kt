package com.divinegames.mmover

import android.content.Context
import android.util.AttributeSet
import androidx.preference.Preference

class MmSsSeekBarPreference @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = androidx.preference.R.attr.seekBarPreferenceStyle
) : SteppedSeekBarPreference(context, attrs, defStyleAttr) {

    init {
        // The localized summary displays minutes/seconds. AndroidX's numeric label
        // would overwrite that format with raw five-second steps during dragging.
        showSeekBarValue = false
        CycleDurationSetting.forKey(key)?.let { setting ->
            min = setting.minimum
            max = setting.maximum
            setDefaultValue(setting.defaultValue)
            updatesContinuously = true
            summaryProvider = Preference.SummaryProvider<MmSsSeekBarPreference> {
                CycleDurationUi.format(context, setting, it.value)
            }
        }
    }
}
