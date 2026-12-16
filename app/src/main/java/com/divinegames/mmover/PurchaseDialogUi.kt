package com.divinegames.mmover

import android.content.ActivityNotFoundException
import android.content.Intent
import android.view.Window
import android.widget.Toast
import androidx.core.net.toUri
import androidx.fragment.app.DialogFragment
import androidx.preference.PreferenceManager
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/** Both purchase windows and their confirmations use the saved app brightness. */
internal fun DialogFragment.applyPreferredBrightness(window: Window?) {
    window ?: return
    val level = PreferenceManager.getDefaultSharedPreferences(requireContext())
        .getInt("brightness", 100) / 100f
    window.attributes = window.attributes.apply { screenBrightness = level.coerceIn(0f, 1f) }
}

internal fun DialogFragment.showLegalLinks() {
    val labels = arrayOf(getString(R.string.purchase_terms), getString(R.string.purchase_privacy))
    val urls = arrayOf("https://mousemover.space/ru/purchase.html", "https://mousemover.space/ru/privacy-rustore.html")
    MaterialAlertDialogBuilder(requireDialog().context).setTitle(R.string.purchase_legal)
        .setItems(labels) { _, index ->
            try {
                startActivity(Intent(Intent.ACTION_VIEW, urls[index].toUri()).addCategory(Intent.CATEGORY_BROWSABLE))
            } catch (_: ActivityNotFoundException) {
                Toast.makeText(requireContext(), R.string.purchase_link_error, Toast.LENGTH_LONG).show()
            } catch (_: SecurityException) {
                Toast.makeText(requireContext(), R.string.purchase_link_error, Toast.LENGTH_LONG).show()
            }
        }.setNegativeButton(R.string.purchase_close, null).show()
        .also { applyPreferredBrightness(it.window) }
}
