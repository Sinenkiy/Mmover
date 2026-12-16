package com.divinegames.mmover

import android.content.Context
import android.util.AttributeSet
import android.widget.SeekBar
import androidx.appcompat.widget.AppCompatSeekBar

/** Observes the final progress after AndroidX has accepted or rejected a preference change. */
class StepperSeekBar @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = androidx.appcompat.R.attr.seekBarStyle
) : AppCompatSeekBar(context, attrs, defStyleAttr) {
    var onProgressSettled: (() -> Unit)? = null

    override fun setOnSeekBarChangeListener(listener: OnSeekBarChangeListener?) {
        super.setOnSeekBarChangeListener(object : OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar, progress: Int, fromUser: Boolean) {
                listener?.onProgressChanged(seekBar, progress, fromUser)
                // A rejected value may have restored progress inside the delegated callback.
                onProgressSettled?.invoke()
            }

            override fun onStartTrackingTouch(seekBar: SeekBar) {
                listener?.onStartTrackingTouch(seekBar)
            }

            override fun onStopTrackingTouch(seekBar: SeekBar) {
                listener?.onStopTrackingTouch(seekBar)
                onProgressSettled?.invoke()
            }
        })
    }
}
