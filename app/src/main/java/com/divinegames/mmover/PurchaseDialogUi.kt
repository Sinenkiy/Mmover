package com.divinegames.mmover

import android.os.Bundle
import android.view.ViewGroup
import android.view.Window
import androidx.appcompat.app.AppCompatDialog
import androidx.core.view.ViewCompat
import androidx.fragment.app.DialogFragment
import androidx.preference.PreferenceManager
import com.divinegames.mmover.databinding.DialogPurchaseLegalBinding
import kotlin.math.roundToInt

/** Both purchase windows and their confirmations use the saved app brightness. */
internal fun DialogFragment.applyPreferredBrightness(window: Window?) {
    window ?: return
    val level = PreferenceManager.getDefaultSharedPreferences(requireContext())
        .getInt("brightness", 100) / 100f
    window.attributes = window.attributes.apply { screenBrightness = level.coerceIn(0f, 1f) }
}

internal fun PurchaseOfferDialog.showLegalLinks() {
    if (isResumed && !childFragmentManager.isStateSaved &&
        childFragmentManager.findFragmentByTag(PurchaseLegalDialog.TAG) == null) {
        PurchaseLegalDialog().showNow(childFragmentManager, PurchaseLegalDialog.TAG)
    }
}

class PurchaseLegalDialog : DialogFragment() {
    override fun onCreateDialog(savedInstanceState: Bundle?): AppCompatDialog {
        val sheet = AppCompatDialog(requireContext(), R.style.Theme_MMover_Legal)
        val ui = DialogPurchaseLegalBinding.inflate(sheet.layoutInflater)
        ui.root.clipToOutline = true
        sheet.setContentView(ui.root)
        ViewCompat.setAccessibilityHeading(ui.legalTitle, true)
        ui.legalTerms.setOnClickListener { read(LegalDocument.TERMS) }
        ui.legalPrivacy.setOnClickListener { read(LegalDocument.PRIVACY) }
        ui.legalClose.setOnClickListener { dismiss() }
        return sheet
    }

    private fun read(document: LegalDocument) {
        if (isResumed && !childFragmentManager.isStateSaved &&
            childFragmentManager.findFragmentByTag(LegalReaderDialog.TAG) == null) {
            LegalReaderDialog.create(document).showNow(childFragmentManager, LegalReaderDialog.TAG)
        }
    }

    override fun onStart() {
        super.onStart()
        val widthDp = (resources.configuration.screenWidthDp - 32).coerceIn(1, 420)
        dialog?.window?.apply {
            setLayout((widthDp * resources.displayMetrics.density).roundToInt(), ViewGroup.LayoutParams.WRAP_CONTENT)
            applyPreferredBrightness(this)
        }
    }

    override fun onResume() {
        super.onResume()
        applyPreferredBrightness(dialog?.window)
    }

    companion object { const val TAG = "purchase_legal" }
}
