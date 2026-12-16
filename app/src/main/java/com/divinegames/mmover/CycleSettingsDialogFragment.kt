package com.divinegames.mmover

import android.app.Dialog
import android.os.Bundle
import android.view.View
import androidx.fragment.app.DialogFragment
import androidx.preference.PreferenceManager
import com.divinegames.mmover.databinding.DialogCycleSettingsBinding
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/** Edits only cycle lengths. Opening/closing this dialog never starts a session. */
class CycleSettingsDialogFragment : DialogFragment() {
    private var movementDraft = CycleDurationSetting.MOVEMENT.defaultValue
    private var pauseDraft = CycleDurationSetting.PAUSE.defaultValue

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val prefs = PreferenceManager.getDefaultSharedPreferences(requireContext())
        fun read(setting: CycleDurationSetting): Int = setting.normalize(
            savedInstanceState?.takeIf { it.containsKey(setting.preferenceKey) }?.getInt(setting.preferenceKey)
                ?: prefs.getInt(setting.preferenceKey, setting.defaultValue))
        movementDraft = read(CycleDurationSetting.MOVEMENT)
        pauseDraft = read(CycleDurationSetting.PAUSE)

        // Material's tall default background insets waste the space needed by quick presets
        // on short phones. Keep a visible margin without changing window/system-bar insets.
        val verticalInset = (16 * resources.displayMetrics.density + 0.5f).toInt()
        val builder = MaterialAlertDialogBuilder(requireContext(), R.style.ThemeOverlay_MouseMover_RewardDialog)
            .setBackgroundInsetTop(verticalInset)
            .setBackgroundInsetBottom(verticalInset)
        val ui = DialogCycleSettingsBinding.inflate(layoutInflater.cloneInContext(builder.context))
        CycleDurationUi.bindRow(ui.root.findViewById<View>(R.id.cycleMovementRow),
            CycleDurationSetting.MOVEMENT, movementDraft) { movementDraft = it }
        CycleDurationUi.bindRow(ui.root.findViewById<View>(R.id.cyclePauseRow),
            CycleDurationSetting.PAUSE, pauseDraft) { pauseDraft = it }
        ui.cycleApply.setOnClickListener {
            // A single edit saves the pair; dragging, Cancel and Back change only the draft.
            prefs.edit()
                .putInt(CycleDurationSetting.MOVEMENT.preferenceKey, movementDraft)
                .putInt(CycleDurationSetting.PAUSE.preferenceKey, pauseDraft)
                .apply()
            parentFragmentManager.setFragmentResult(RESULT, Bundle())
            dismiss()
        }
        ui.cycleCancel.setOnClickListener { dismiss() }
        return builder.setTitle(R.string.cycle_settings_title).setView(ui.root).create()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putInt(CycleDurationSetting.MOVEMENT.preferenceKey, movementDraft)
        outState.putInt(CycleDurationSetting.PAUSE.preferenceKey, pauseDraft)
        super.onSaveInstanceState(outState)
    }

    companion object {
        const val TAG = "cycle_settings_dialog"
        const val RESULT = "cycle_settings_applied"
        fun newInstance() = CycleSettingsDialogFragment()
    }
}
