package com.divinegames.mmover.reviewtest

import android.app.Dialog
import android.content.ActivityNotFoundException
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.core.net.toUri
import androidx.core.view.ViewCompat
import androidx.fragment.app.DialogFragment
import com.divinegames.mmover.R
import com.divinegames.mmover.databinding.DialogReviewInvitationBinding
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/** Our invitation to the store page, independent of the RuStore In-app Review SDK. */
class ReviewInvitationDialog : DialogFragment() {
    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val builder = MaterialAlertDialogBuilder(requireContext())
        val binding = DialogReviewInvitationBinding.inflate(requireActivity().layoutInflater.cloneInContext(builder.context))
        ViewCompat.setAccessibilityHeading(binding.invitationTitle, true)
        binding.invitationLater.setOnClickListener { dismiss() }
        binding.invitationOpenStore.setOnClickListener {
            if (openStorePage()) dismiss()
            else Toast.makeText(requireContext(), R.string.review_preview_no_store, Toast.LENGTH_LONG).show()
        }
        return builder.setView(binding.root).create()
    }

    private fun openStorePage(): Boolean {
        // Always link to the published app, never to BuildConfig.APPLICATION_ID (.reviewtest).
        val page = Intent(Intent.ACTION_VIEW, MMOVER_STORE_URL.toUri())
        if (tryOpen(Intent(page).setPackage(RUSTORE_PACKAGE))) return true
        return tryOpen(page) // Browser fallback when RuStore is absent or cannot handle the link.
    }

    private fun tryOpen(intent: Intent): Boolean = try {
        startActivity(intent)
        true
    } catch (_: ActivityNotFoundException) {
        false
    } catch (_: SecurityException) {
        false
    }

    private companion object {
        const val MMOVER_STORE_URL = "https://apps.rustore.ru/app/com.divinegames.mmover"
        const val RUSTORE_PACKAGE = "ru.vk.store"
    }
}
