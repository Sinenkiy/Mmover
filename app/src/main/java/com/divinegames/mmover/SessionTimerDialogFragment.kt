package com.divinegames.mmover

import android.app.Dialog
import android.content.DialogInterface
import android.os.Bundle
import androidx.core.view.isVisible
import androidx.fragment.app.DialogFragment
import com.divinegames.mmover.databinding.DialogSessionTimerBinding
import com.google.android.material.dialog.MaterialAlertDialogBuilder

class SessionTimerDialogFragment : DialogFragment() {
    private var binding: DialogSessionTimerBinding? = null
    private var timerState: SessionTimerController.State? = null
    private var accessAllowed = false

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val builder = MaterialAlertDialogBuilder(requireContext(), R.style.ThemeOverlay_MouseMover_RewardDialog)
        val ui = DialogSessionTimerBinding.inflate(layoutInflater.cloneInContext(builder.context))
        binding = ui
        val initial = arguments?.getInt(MINUTES, 0)?.coerceIn(0, SessionTimerController.MAX_MINUTES) ?: 0
        val selected = savedInstanceState?.getInt(DRAFT) ?: initial.takeIf { it > 0 } ?: 30
        ui.timerHoursPicker.apply {
            minValue = 0
            maxValue = 23
            value = selected / 60
            setFormatter { String.format(requireContext().appLocale, "%02d", it) }
            setOnValueChangedListener { _, _, _ -> selectionChanged() }
        }
        ui.timerMinutesPicker.apply {
            minValue = 0
            maxValue = 59
            value = selected % 60
            setFormatter { String.format(requireContext().appLocale, "%02d", it) }
            setOnValueChangedListener { _, _, _ -> selectionChanged() }
        }
        presets().forEach { (chip, minutes) ->
            chip.setOnClickListener {
                ui.timerHoursPicker.value = minutes / 60
                ui.timerMinutesPicker.value = minutes % 60
                selectionChanged()
            }
        }
        ui.timerApply.setOnClickListener {
            val minutes = selectedMinutes()
            if (minutes > 0) {
                applyMinutes(minutes)
                dismiss()
            }
        }
        ui.timerOff.setOnClickListener { applyMinutes(0); dismiss() }
        ui.timerCancel.setOnClickListener { dismiss() }
        return builder.setTitle(R.string.session_timer_title)
            .setView(ui.root)
            .create()
    }

    override fun onStart() {
        super.onStart()
        val host = activity as? MainActivity
        host?.onTimerDialogVisibilityChanged(true)
        host?.let { render(it.sessionTimer.state, it.canUseSessionTimer()) }
        selectionChanged()
    }

    internal fun render(state: SessionTimerController.State, canUseTimer: Boolean) {
        timerState = state
        accessAllowed = canUseTimer
        binding?.timerOff?.isVisible = state.minutes > 0
        renderSummary()
    }

    private fun renderSummary() {
        val ui = binding ?: return
        val phase = timerState?.phase
        val running = phase == SessionTimerController.Phase.RUNNING
        val finished = phase == SessionTimerController.Phase.FINISHED
        ui.timerDialogStateLabel.setText(when {
            running -> R.string.session_timer_remaining_label
            finished -> R.string.session_timer_completed_label
            else -> R.string.session_timer_duration_label
        })
        val seconds = if (running || finished) timerState!!.remainingSeconds else selectedMinutes() * 60
        ui.timerDialogCountdown.text = requireContext().formatSessionTime(seconds)
        ui.timerApply.setText(if (accessAllowed) R.string.session_timer_apply else R.string.session_timer_unlock)
        ui.timerDialogHint.setText(when {
            !accessAllowed -> R.string.session_timer_unlock_hint
            timerState?.sessionRunning == true -> R.string.session_timer_update_hint
            else -> R.string.session_timer_start_hint
        })
    }

    private fun selectionChanged() {
        val ui = binding ?: return
        val minutes = selectedMinutes()
        ui.timerApply.isEnabled = minutes > 0
        ui.timerApply.alpha = if (minutes > 0) 1f else 0.45f
        ui.timerZeroError.isVisible = minutes == 0
        presets().forEach { (chip, preset) -> chip.isChecked = minutes == preset }
        renderSummary()
    }

    private fun presets() = binding?.let {
        listOf(it.timerPreset15 to 15, it.timerPreset30 to 30, it.timerPreset60 to 60, it.timerPreset120 to 120)
    }.orEmpty()

    private fun selectedMinutes(): Int = binding?.let { it.timerHoursPicker.value * 60 + it.timerMinutesPicker.value } ?: 0

    private fun applyMinutes(minutes: Int) {
        parentFragmentManager.setFragmentResult(RESULT, Bundle().apply { putInt(MINUTES, minutes) })
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putInt(DRAFT, selectedMinutes())
        super.onSaveInstanceState(outState)
    }

    override fun onDismiss(dialog: DialogInterface) {
        super.onDismiss(dialog)
        (activity as? MainActivity)?.onTimerDialogVisibilityChanged(false)
    }

    override fun onDestroyView() {
        binding = null
        super.onDestroyView()
    }

    companion object {
        const val TAG = "session_timer_dialog"
        const val RESULT = "session_timer_selection"
        const val MINUTES = "minutes"
        private const val DRAFT = "draft_minutes"
        fun newInstance(minutes: Int) = SessionTimerDialogFragment().apply {
            arguments = Bundle().apply { putInt(MINUTES, minutes) }
        }
    }
}

internal fun android.content.Context.formatSessionTime(seconds: Int): String {
    val safe = seconds.coerceAtLeast(0)
    return String.format(appLocale, "%02d:%02d:%02d", safe / 3600, safe / 60 % 60, safe % 60)
}
