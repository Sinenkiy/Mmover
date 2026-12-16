package com.divinegames.mmover

import android.app.Dialog
import android.content.res.Configuration
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.util.TypedValue
import android.view.ViewGroup
import androidx.appcompat.app.AppCompatDialog
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.view.isVisible
import androidx.fragment.app.DialogFragment
import androidx.lifecycle.lifecycleScope
import com.divinegames.mmover.databinding.DialogPurchaseOfferBinding
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** A compact offer. Authentication and checkout belong to the separate account window. */
class PurchaseOfferDialog : DialogFragment() {
    private var binding: DialogPurchaseOfferBinding? = null
    private var observer: Job? = null
    private val purchases get() = (requireActivity().application as MouseMoverApplication).lifetimePurchases

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val dialog = AppCompatDialog(requireContext(), R.style.Theme_MMover_Purchase)
        val ui = DialogPurchaseOfferBinding.inflate(layoutInflater.cloneInContext(dialog.context))
        binding = ui
        dialog.setContentView(ui.root)
        dialog.setCanceledOnTouchOutside(false)
        ViewCompat.setOnApplyWindowInsetsListener(ui.root) { view, insets ->
            val safe = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            view.setPadding(safe.left, safe.top, safe.right, safe.bottom)
            insets
        }
        ui.root.addOnLayoutChangeListener { root, _, _, _, _, _, _, _, _ ->
            val maxWidth = (560 * resources.displayMetrics.density).roundToInt()
            val width = minOf(root.width - root.paddingLeft - root.paddingRight, maxWidth).coerceAtLeast(0)
            if (width > 0 && ui.offerColumn.layoutParams.width != width) {
                ui.offerColumn.layoutParams = ui.offerColumn.layoutParams.apply { this.width = width }
            }
        }
        ui.offerClose.setOnClickListener { dismiss() }
        ui.offerLegal.setOnClickListener { showLegalLinks() }
        ui.offerContinue.setOnClickListener {
            if (isResumed && !parentFragmentManager.isStateSaved &&
                parentFragmentManager.findFragmentByTag(LifetimePurchaseDialog.TAG) == null) {
                // Opening this window never requests a code, creates an order or launches payment.
                LifetimePurchaseDialog().showNow(parentFragmentManager, LifetimePurchaseDialog.TAG)
            }
        }
        return dialog
    }

    override fun onStart() {
        super.onStart()
        val ui = binding ?: return
        dialog?.window?.let { window ->
            applyPreferredBrightness(window)
            window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            WindowCompat.setDecorFitsSystemWindows(window, false)
            @Suppress("DEPRECATION")
            window.statusBarColor = if (Build.VERSION.SDK_INT < 23)
                ContextCompat.getColor(requireContext(), R.color.settings_status_bar) else Color.TRANSPARENT
            @Suppress("DEPRECATION")
            window.navigationBarColor = if (Build.VERSION.SDK_INT < 26) Color.BLACK else Color.TRANSPARENT
            val dark = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
            WindowInsetsControllerCompat(window, ui.root).apply {
                isAppearanceLightStatusBars = !dark
                isAppearanceLightNavigationBars = !dark
            }
        }
        ViewCompat.requestApplyInsets(ui.root)
        render(purchases.state.value)
        observer = lifecycleScope.launch { purchases.state.collect(::render) }
        purchases.onForeground()
    }

    override fun onResume() {
        super.onResume()
        applyPreferredBrightness(dialog?.window)
        render(purchases.state.value)
    }

    private fun render(state: LifetimePurchaseState) {
        val ui = binding ?: return
        ui.offerPrice.text = state.price ?: getString(R.string.purchase_price_unknown)
        ui.offerPrice.setTextSize(TypedValue.COMPLEX_UNIT_SP, if (state.price == null) 14f else 24f)
        ui.offerPriceCard.isVisible = !state.owned
        ui.offerContinue.setText(if (state.owned || state.status == PurchaseStatus.DEVICE_LIMIT)
            R.string.purchase_manage_access else R.string.purchase_buy)
    }

    override fun onStop() {
        observer?.cancel()
        observer = null
        super.onStop()
    }

    override fun onDestroyView() {
        binding = null
        super.onDestroyView()
    }

    companion object { const val TAG = "purchase_offer" }
}
