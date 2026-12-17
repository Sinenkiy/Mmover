package com.divinegames.mmover

import android.app.Dialog
import android.content.ActivityNotFoundException
import android.content.DialogInterface
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Rect
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.util.Patterns
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatDialog
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.view.doOnLayout
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import androidx.fragment.app.DialogFragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import com.divinegames.mmover.databinding.DialogLifetimePurchaseBinding
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** Account, checkout and devices. Only the application controller grants or removes paid access. */
class LifetimePurchaseDialog : DialogFragment() {
    private var binding: DialogLifetimePurchaseBinding? = null
    private var observer: Job? = null
    private var lastDeviceRows: Triple<List<BackendDevice>, String, Boolean>? = null
    private var localPaymentError = false
    private var hadAuthentication = false
    private var wasManagingAccess = false
    private var hadCodeChallenge = false
    private var lastCodeRevision = 0
    // The preview has no side effects. An actual challenge belongs to the controller.
    private var deletionPreview = false
    private var lastDeletionRevision: Int? = null
    private var showedDeletionSuccess = false
    private var pendingKeyboard: KeyboardRequest? = null
    private val purchases get() = (requireActivity().application as MouseMoverApplication).lifetimePurchases

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val dialog = AppCompatDialog(requireContext(), R.style.Theme_MMover_Purchase)
        val ui = DialogLifetimePurchaseBinding.inflate(layoutInflater.cloneInContext(dialog.context))
        binding = ui
        ViewCompat.setAccessibilityHeading(ui.purchaseBadge, true)
        ViewCompat.setAccessibilityHeading(ui.purchaseCompactTitle, true)
        ViewCompat.setAccessibilityHeading(ui.purchaseDevicesTitle, true)
        ViewCompat.setAccessibilityPaneTitle(ui.purchaseDeletion.root, getString(R.string.purchase_delete_title))
        // NestedScrollView otherwise animates its focus correction when the IME changes height.
        // That animation can keep applying stale deltas after revealFormField has already aligned
        // the field to the new viewport. Direct focus scrolling leaves touch drag/fling unchanged.
        ui.purchaseScroll.isSmoothScrollingEnabled = false
        dialog.setContentView(ui.root)
        dialog.setCanceledOnTouchOutside(false)
        ViewCompat.setOnApplyWindowInsetsListener(ui.root) { view, insets ->
            val safe = insets.getInsets(WindowInsetsCompat.Type.systemBars() or
                WindowInsetsCompat.Type.displayCutout() or WindowInsetsCompat.Type.ime())
            view.setPadding(safe.left, safe.top, safe.right, safe.bottom)
            if (insets.isVisible(WindowInsetsCompat.Type.ime())) {
                when (view.findFocus()) {
                    ui.purchaseEmail -> revealFormField(ui.purchaseEmailLayout)
                    ui.purchaseCode -> revealFormField(ui.purchaseCodeLayout)
                    ui.purchaseDeletion.deletionCode -> revealFormField(ui.purchaseDeletion.deletionCodeLayout)
                }
            }
            insets
        }
        ui.root.addOnLayoutChangeListener { root, _, _, _, _, _, _, _, _ ->
            val width = minOf(root.width - root.paddingLeft - root.paddingRight, dp(560)).coerceAtLeast(0)
            if (width > 0 && ui.purchaseColumn.layoutParams.width != width) {
                ui.purchaseColumn.layoutParams = ui.purchaseColumn.layoutParams.apply { this.width = width }
            }
        }
        ui.purchaseBuy.setOnClickListener {
            localPaymentError = false
            if (purchases.state.value.authenticated) purchases.buy(isDark()) else focusSignIn()
        }
        ui.purchaseRefresh.setOnClickListener {
            localPaymentError = false
            if (purchases.state.value.authenticated) purchases.refresh()
        }
        ui.purchaseRequestCode.setOnClickListener { requestCode() }
        ui.purchaseVerifyCode.setOnClickListener { verifyCode() }
        ui.purchaseEmail.setOnEditorActionListener { _, action, _ ->
            if (action == EditorInfo.IME_ACTION_DONE) { requestCode(); true } else false
        }
        ui.purchaseCode.setOnEditorActionListener { _, action, _ ->
            if (action == EditorInfo.IME_ACTION_DONE) { verifyCode(); true } else false
        }
        ui.purchaseEmail.doAfterTextChanged {
            ui.purchaseEmailLayout.error = null
            updateAuthentication(purchases.state.value)
        }
        ui.purchaseCode.doAfterTextChanged { ui.purchaseCodeLayout.error = null }
        ui.purchaseLogout.setOnClickListener {
            MaterialAlertDialogBuilder(dialog.context)
                .setTitle(R.string.purchase_sign_out_title)
                .setMessage(R.string.purchase_sign_out_message)
                .setNegativeButton(R.string.purchase_cancel, null)
                .setPositiveButton(R.string.purchase_sign_out) { _, _ ->
                    localPaymentError = false
                    ui.purchaseCode.text?.clear()
                    purchases.logout()
                }.show().also { applyPreferredBrightness(it.window) }
        }
        ui.purchaseDeleteAccount.setOnClickListener {
            val state = purchases.state.value
            if (state.authenticated && !state.busy) {
                localPaymentError = false
                deletionPreview = true
                render(state)
            }
        }
        ui.purchaseDeletion.apply {
            deletionRequest.setOnClickListener { purchases.requestDeletionCode() }
            deletionCode.doAfterTextChanged { updateDeletionButton(purchases.state.value) }
            // Never submit a destructive operation on IME Done or completion of the sixth digit.
            deletionConfirm.setOnClickListener {
                if (deletionConfirm.isEnabled) purchases.deleteAccount(deletionCode.text.toString())
            }
            deletionCancel.setOnClickListener {
                deletionPreview = false
                purchases.cancelDeletion()
                render(purchases.state.value)
            }
        }
        ui.purchaseClose.setOnClickListener {
            (activity as? MainActivity)?.onPurchaseClosedByUser()
            if (purchases.state.value.deletionRequested) purchases.cancelDeletion()
            dismiss()
        }
        return dialog
    }

    override fun onCancel(dialog: DialogInterface) {
        (activity as? MainActivity)?.onPurchaseClosedByUser()
        if (purchases.state.value.deletionRequested) purchases.cancelDeletion()
        super.onCancel(dialog)
    }

    private fun isDark() = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
    private fun dp(value: Int) = (value * resources.displayMetrics.density).roundToInt()

    override fun onStart() {
        super.onStart()
        val ui = binding ?: return
        dialog?.window?.let { window ->
            applyPreferredBrightness(window)
            window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
            WindowCompat.setDecorFitsSystemWindows(window, false)
            @Suppress("DEPRECATION")
            window.statusBarColor = if (Build.VERSION.SDK_INT < 23)
                ContextCompat.getColor(requireContext(), R.color.settings_status_bar) else Color.TRANSPARENT
            @Suppress("DEPRECATION")
            window.navigationBarColor = if (Build.VERSION.SDK_INT < 26) Color.BLACK else Color.TRANSPARENT
            WindowInsetsControllerCompat(window, ui.root).apply {
                isAppearanceLightStatusBars = !isDark()
                isAppearanceLightNavigationBars = !isDark()
            }
        }
        ViewCompat.requestApplyInsets(ui.root)
        observer = lifecycleScope.launch { purchases.state.collect(::render) }
        purchases.onForeground()
    }

    override fun onResume() {
        super.onResume()
        applyPreferredBrightness(dialog?.window)
        render(purchases.state.value)
        pendingKeyboard?.schedule()
    }

    override fun onStop() {
        cancelKeyboardRequest()
        observer?.cancel()
        observer = null
        // Release input while this window still owns it, before DialogFragment hides it.
        dialog?.window?.let { WindowInsetsControllerCompat(it, it.decorView).hide(WindowInsetsCompat.Type.ime()) }
        super.onStop()
    }
    override fun onDestroyView() {
        cancelKeyboardRequest()
        binding?.purchaseCode?.text?.clear()
        binding?.purchaseDeletion?.deletionCode?.text?.clear()
        lastDeletionRevision = null
        binding = null
        lastDeviceRows = null
        super.onDestroyView()
    }

    private fun requestCode() {
        val ui = binding ?: return
        if (!purchases.state.value.configured || purchases.state.value.busy || purchases.state.value.codeResendSeconds > 0) return
        val email = ui.purchaseEmail.text?.toString()?.trim().orEmpty()
        if (!Patterns.EMAIL_ADDRESS.matcher(email).matches()) {
            ui.purchaseEmailLayout.error = getString(R.string.purchase_invalid_email)
            ui.purchaseEmail.requestFocus()
            return
        }
        localPaymentError = false
        ui.purchaseCodeLayout.error = null
        purchases.requestCode(email)
    }

    private fun verifyCode() {
        val ui = binding ?: return
        val state = purchases.state.value
        if (state.busy || !state.codeRequested || state.codeVerifyRetrySeconds > 0) return
        val code = ui.purchaseCode.text?.toString().orEmpty()
        if (!Regex("[0-9]{6}").matches(code)) {
            ui.purchaseCodeLayout.error = getString(R.string.purchase_invalid_code)
            ui.purchaseCode.requestFocus()
            return
        }
        localPaymentError = false
        purchases.verifyCode(ui.purchaseEmail.text?.toString()?.trim().orEmpty(), code)
    }

    private fun focusSignIn() {
        val ui = binding ?: return
        ui.purchaseEmail.requestFocus()
        requestKeyboard(ui.purchaseEmail)
        revealFormField(ui.purchaseEmailLayout)
    }

    private fun requestKeyboard(target: View) {
        val ui = binding ?: return
        if (!lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) return
        cancelKeyboardRequest()
        pendingKeyboard = KeyboardRequest(ui, target).also { it.start() }
    }

    private fun cancelKeyboardRequest() {
        pendingKeyboard?.cancel()
        pendingKeyboard = null
    }

    /** A recreated dialog can focus its EditText before its window owns input, notably on API 25. */
    private inner class KeyboardRequest(
        private val ui: DialogLifetimePurchaseBinding,
        private val target: View,
    ) : View.OnAttachStateChangeListener, ViewTreeObserver.OnWindowFocusChangeListener {
        private var registeredObserver: ViewTreeObserver? = null
        private val show = Runnable {
            if (pendingKeyboard === this) {
                val currentDialog = dialog
                val window = currentDialog?.window
                if (binding !== ui || currentDialog == null || window == null) {
                    cancelKeyboardRequest()
                } else if (isResumed && currentDialog.isShowing && ViewCompat.isAttachedToWindow(target) &&
                    window.decorView.hasWindowFocus()) {
                    // Consume before showing. A later render or window-focus change must not
                    // reopen an IME which the user deliberately dismissed.
                    cancelKeyboardRequest()
                    if (target.isShown && target.isEnabled && target.hasFocus()) {
                        WindowInsetsControllerCompat(window, target).show(WindowInsetsCompat.Type.ime())
                    }
                }
            }
        }

        fun start() {
            target.addOnAttachStateChangeListener(this)
            if (ViewCompat.isAttachedToWindow(target)) observeWindow()
        }

        private fun observeWindow() {
            registeredObserver = target.viewTreeObserver.also { it.addOnWindowFocusChangeListener(this) }
            schedule()
        }

        fun schedule() {
            target.removeCallbacks(show)
            target.post(show)
        }

        override fun onWindowFocusChanged(hasFocus: Boolean) {
            if (hasFocus) schedule()
        }

        override fun onViewAttachedToWindow(view: View) = observeWindow()
        override fun onViewDetachedFromWindow(view: View) {
            if (pendingKeyboard === this) cancelKeyboardRequest() else cancel()
        }

        fun cancel() {
            target.removeCallbacks(show)
            target.removeOnAttachStateChangeListener(this)
            registeredObserver?.takeIf { it.isAlive }?.removeOnWindowFocusChangeListener(this)
            registeredObserver = null
        }
    }

    private fun revealFormField(field: View) {
        val ui = binding ?: return
        // The newly shown code field and the IME inset both change the scroll viewport.
        field.doOnLayout {
            ui.purchaseScroll.post {
                if (binding === ui && field.isShown) {
                    field.requestRectangleOnScreen(Rect(0, 0, field.width, field.height), true)
                }
            }
        }
    }

    internal fun render(state: LifetimePurchaseState) {
        val ui = binding ?: return
        if (!state.authenticated || state.deletionRequested) deletionPreview = false
        val deleting = state.authenticated && (deletionPreview || state.deletionRequested)
        val profile = state.authenticated && !deleting
        val managingAccess = profile && state.owned
        val committingDeletion = state.deletionRequested && state.status == PurchaseStatus.VERIFYING
        isCancelable = !committingDeletion
        ui.purchaseClose.isEnabled = !committingDeletion
        if (managingAccess && !wasManagingAccess) ui.purchaseScroll.scrollTo(0, 0)
        wasManagingAccess = managingAccess
        if ((state.accountDeleted && !showedDeletionSuccess) ||
            (hadAuthentication && !state.authenticated && state.email.isEmpty())) {
            ui.purchaseEmail.text?.clear()
            ui.purchaseCode.text?.clear()
            ui.purchaseScroll.scrollTo(0, 0)
        }
        showedDeletionSuccess = state.accountDeleted
        val status = when {
            state.accountDeleted -> R.string.purchase_deleted
            deleting -> deletionStatus(state)
            localPaymentError -> R.string.purchase_browser_error
            else -> errorText(state) ?: when (state.status.name) {
                "DISABLED" -> R.string.purchase_disabled
                "UNSUPPORTED" -> R.string.purchase_unsupported
                "LOADING" -> R.string.purchase_checking
                "OPENING" -> R.string.purchase_opened
                "PENDING" -> R.string.purchase_pending
                "VERIFYING" -> R.string.purchase_verifying
                "OWNED" -> R.string.purchase_owned
                "CANCELED" -> R.string.purchase_canceled
                "ERROR" -> if (state.owned) R.string.purchase_error_owned else R.string.purchase_error
                "NOT_FOUND" -> R.string.purchase_not_found
                "UNAVAILABLE" -> R.string.purchase_unavailable
                "LOGIN_REQUIRED" -> R.string.purchase_login
                "REVOKED" -> R.string.purchase_revoked
                "CODE_SENT" -> R.string.purchase_code_sent
                "DEVICE_LIMIT" -> R.string.purchase_device_limit
                else -> null
            }
        }
        ui.purchaseStatus.isVisible = status != null &&
            (state.accountDeleted || state.status != PurchaseStatus.LOGIN_REQUIRED || state.errorCode != null || localPaymentError)
        ui.purchaseStatus.text = when {
            !state.authenticated && state.errorCode in setOf("code_cooldown", "rate_limited") &&
                state.codeVerifyRetrySeconds > 0 -> getString(R.string.purchase_verify_wait)
            !state.authenticated && state.errorCode in setOf("code_cooldown", "rate_limited") &&
                state.codeResendSeconds > 0 -> getString(R.string.purchase_send_wait)
            else -> status?.let(::getString).orEmpty()
        }
        val requestId = state.requestId?.takeIf { it.matches(Regex("[A-Za-z0-9-]{8,64}")) }
        ui.purchaseRequestId.isVisible = requestId != null && !deletionPreview
        ui.purchaseRequestId.text = requestId?.let { getString(R.string.purchase_request_id, it) }.orEmpty()
        val deviceLimited = state.status == PurchaseStatus.DEVICE_LIMIT
        // The status card is the only heading when managing an active purchase.
        ui.purchaseContent.setVerticalGravity(if (managingAccess) Gravity.TOP else Gravity.CENTER_VERTICAL)
        ViewCompat.setAccessibilityHeading(ui.purchaseStatus, managingAccess)
        ui.purchaseStatus.setTextSize(TypedValue.COMPLEX_UNIT_SP, if (managingAccess) 18f else 16f)
        ui.purchaseBadge.setText(when {
            deleting -> R.string.purchase_delete_title
            deviceLimited -> R.string.purchase_badge_device_limit
            else -> R.string.purchase_account_title
        })
        ui.purchaseBadge.isVisible = state.authenticated && !managingAccess
        ui.purchaseCompactTitle.isVisible = !state.authenticated
        ui.purchaseCompactTitle.setText(R.string.purchase_login_title)
        val enteringCode = state.codeRequested && !state.authenticated
        ui.purchaseAccountIcon.isVisible = !enteringCode && !deleting && !managingAccess
        val showCheckout = profile && !state.owned && !deviceLimited
        ui.purchasePaymentNote.isVisible = showCheckout
        ui.purchasePriceCard.isVisible = showCheckout
        ui.purchasePrice.text = state.price ?: getString(R.string.purchase_price_unknown)
        ui.purchasePrice.setTextSize(TypedValue.COMPLEX_UNIT_SP, if (state.price == null) 14f else 24f)
        val canContinue = state.unresolved && state.authenticated && !state.busy
        val canBuy = state.canBuy || canContinue
        ui.purchaseBuy.isVisible = showCheckout
        ui.purchaseBuy.setText(if (state.unresolved) R.string.purchase_continue_payment else R.string.purchase_pay)
        ui.purchaseBuy.isEnabled = canBuy
        ui.purchaseBuyGlow.isVisible = ui.purchaseBuy.isVisible
        ui.purchaseBuyGlow.background.alpha = if (canBuy) 255 else 0
        // Login and freeing a slot already restore access automatically. Only an
        // actual pending/error state needs a separate manual status check.
        ui.purchaseRefresh.isVisible = profile &&
            (state.unresolved || state.status == PurchaseStatus.ERROR)
        ui.purchaseRefresh.isEnabled = state.canRestore
        ui.purchaseTestNotice.isVisible = !deleting && !enteringCode && (BuildConfig.DEBUG || purchases.isTestEnvironment)
        ui.purchaseTestNotice.setText(if (purchases.isTestEnvironment) R.string.purchase_test_notice else R.string.purchase_debug_notice)
        if (!state.authenticated && ui.purchaseEmail.text.isNullOrEmpty() && state.email.isNotBlank()) {
            ui.purchaseEmail.setText(state.email)
        }
        if (state.authenticated && !hadAuthentication) {
            cancelKeyboardRequest()
            ui.purchaseEmail.text?.clear()
            ui.purchaseCode.text?.clear()
            ui.purchaseEmail.clearFocus()
            ui.purchaseCode.clearFocus()
            dialog?.window?.let { WindowInsetsControllerCompat(it, ui.root).hide(WindowInsetsCompat.Type.ime()) }
        }
        hadAuthentication = state.authenticated
        updateAuthentication(state)
        ui.purchaseSignedIn.isVisible = profile
        ui.purchaseDeleteAccount.isVisible = profile
        ui.purchaseDeleteAccount.isEnabled = !state.busy
        renderDeletion(state, deleting)
        if (deleting) {
            ui.purchaseDevicesSection.isVisible = false
            return
        }
        // The controller can publish the new challenge while the request is still LOADING.
        // A disabled EditText cannot take focus. Do not mark the challenge as presented until
        // the final non-busy state enables the field (also applies to synchronous callbacks).
        if (!state.codeRequested || state.authenticated) {
            hadCodeChallenge = false
        } else if (!state.busy) {
            if (!hadCodeChallenge || lastCodeRevision != state.codeRevision) {
                ui.purchaseCode.text?.clear()
                hadCodeChallenge = ui.purchaseCode.requestFocus()
                if (hadCodeChallenge) lastCodeRevision = state.codeRevision
                ui.purchaseCode.post {
                    if (binding === ui && ui.purchaseCode.isShown && ui.purchaseCode.isEnabled) {
                        if (!ui.purchaseCode.hasFocus()) ui.purchaseCode.requestFocus()
                        if (ui.purchaseCode.hasFocus()) {
                            hadCodeChallenge = true
                            lastCodeRevision = state.codeRevision
                            requestKeyboard(ui.purchaseCode)
                            revealFormField(ui.purchaseCodeLayout)
                        }
                    }
                }
            }
        }
        renderDevices(state)
        // A background response must not open another app. Consume only a resumed launch attempt.
        if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) launchPendingPayment(state)
    }

    private fun updateAuthentication(state: LifetimePurchaseState) {
        val ui = binding ?: return
        ui.purchaseAccount.isVisible = state.configured || state.authenticated || ui.purchaseStatus.isVisible
        ui.purchaseSignIn.isVisible = state.configured && !state.authenticated
        ui.purchaseAccountEmail.text = state.email
        val sameEmail = ui.purchaseEmail.text?.toString()?.trim().equals(state.email, ignoreCase = true)
        ui.purchaseCodeSection.isVisible = state.codeRequested && sameEmail && !state.authenticated
        ui.purchaseAccountHint.isVisible = !state.codeRequested || !sameEmail
        ui.purchaseRequestCode.text = if (state.codeResendSeconds > 0)
            getString(R.string.purchase_resend_countdown, formatCountdown(state.codeResendSeconds))
            else getString(if (state.codeRequested && sameEmail) R.string.purchase_resend_code else R.string.purchase_request_code)
        ui.purchaseRequestCode.isEnabled = state.configured && !state.busy && state.codeResendSeconds == 0L
        ui.purchaseVerifyCode.text = if (state.codeVerifyRetrySeconds > 0)
            getString(R.string.purchase_verify_countdown, formatCountdown(state.codeVerifyRetrySeconds))
            else getString(R.string.purchase_sign_in)
        ui.purchaseVerifyCode.isEnabled = state.configured && !state.busy && state.codeRequested && sameEmail && state.codeVerifyRetrySeconds == 0L
        ui.purchaseEmail.isEnabled = !state.busy
        ui.purchaseCode.isEnabled = !state.busy
        ui.purchaseLogout.isEnabled = !state.busy
    }

    private fun deletionStatus(state: LifetimePurchaseState): Int? = when {
        !state.deletionRequested -> null
        state.busy -> if (state.status == PurchaseStatus.VERIFYING) R.string.purchase_deleting
            else R.string.purchase_delete_sending
        state.errorCode in setOf("network_error", "network_timeout", "timeout") -> R.string.purchase_network_error
        state.errorCode in setOf("rate_limited", "code_cooldown") -> R.string.purchase_delete_wait
        state.errorCode != null -> errorText(state) ?: R.string.purchase_delete_failed
        state.deletionCodeRequested -> R.string.purchase_delete_sent
        else -> null
    }

    private fun updateDeletionButton(state: LifetimePurchaseState) {
        val pane = binding?.purchaseDeletion ?: return
        pane.deletionConfirm.isEnabled = state.authenticated && state.deletionCodeRequested &&
            !state.busy && state.deletionVerifyRetrySeconds == 0L && pane.deletionCode.length() == 6
    }

    private fun renderDeletion(state: LifetimePurchaseState, deleting: Boolean) {
        val ui = binding ?: return
        val pane = ui.purchaseDeletion
        if (pane.root.isVisible != deleting) {
            pane.root.isVisible = deleting
            ui.purchaseScroll.scrollTo(0, 0)
            if (!deleting) {
                cancelKeyboardRequest()
                pane.deletionCode.clearFocus()
                pane.deletionCode.text?.clear()
                pane.deletionEmail.text = ""
                lastDeletionRevision = null
                dialog?.window?.let { WindowInsetsControllerCompat(it, ui.root).hide(WindowInsetsCompat.Type.ime()) }
            }
        }
        if (!deleting) return
        val sent = state.deletionCodeRequested
        pane.deletionEmail.text = state.email
        pane.deletionExplanation.isVisible = !sent
        pane.deletionCodeLayout.isVisible = sent
        pane.deletionCode.isEnabled = !state.busy
        pane.deletionConfirm.isVisible = sent
        pane.deletionConfirm.text = if (state.deletionVerifyRetrySeconds > 0)
            getString(R.string.purchase_delete_countdown, formatCountdown(state.deletionVerifyRetrySeconds))
            else getString(R.string.purchase_delete_account)
        pane.deletionRequest.text = if (state.deletionResendSeconds > 0)
            getString(R.string.purchase_resend_countdown, formatCountdown(state.deletionResendSeconds))
            else getString(if (sent) R.string.purchase_resend_code else R.string.purchase_delete_request)
        pane.deletionRequest.isEnabled = !state.busy && state.deletionResendSeconds == 0L
        pane.deletionCancel.isEnabled = isCancelable
        if (!sent) {
            lastDeletionRevision = null
            if (pane.deletionCode.length() > 0) pane.deletionCode.text?.clear()
        } else if (!state.busy && lastDeletionRevision != state.deletionCodeRevision) {
            lastDeletionRevision = state.deletionCodeRevision
            pane.deletionCode.text?.clear()
            pane.deletionCode.requestFocus()
            requestKeyboard(pane.deletionCode)
            revealFormField(pane.deletionCodeLayout)
        }
        updateDeletionButton(state)
    }

    private fun formatCountdown(seconds: Long): String = if (seconds >= 3600)
        String.format(java.util.Locale.getDefault(), "%d:%02d:%02d", seconds / 3600, seconds / 60 % 60, seconds % 60)
        else String.format(java.util.Locale.getDefault(), "%d:%02d", seconds / 60, seconds % 60)

    private fun errorText(state: LifetimePurchaseState): Int? = when (state.errorCode) {
        "invalid_email" -> R.string.purchase_invalid_email
        "invalid_code_request" -> R.string.purchase_invalid_code
        "invalid_or_expired_code" -> R.string.purchase_expired_code
        "code_cooldown", "rate_limited" -> R.string.purchase_rate_limit
        "mail_delivery_failed", "test_email_not_allowed" -> R.string.purchase_mail_failed
        "authentication_required", "session_expired", "session_invalid", "session_bound_to_another_device" -> R.string.purchase_session_expired
        "device_removed" -> R.string.purchase_device_removed
        "device_limit_reached" -> R.string.purchase_device_limit
        "payments_disabled", "public_url_not_configured" -> R.string.purchase_unavailable
        "network_error", "network_timeout", "timeout" -> if (state.owned) R.string.purchase_offline_active else R.string.purchase_network_error
        "offline_expired" -> R.string.purchase_offline_expired
        "storage_error", "storage_unavailable" -> R.string.purchase_storage_error
        "invalid_response", "environment_mismatch", "invalid_payment_url" -> R.string.purchase_response_error
        else -> null
    }

    private fun renderDevices(state: LifetimePurchaseState) {
        val ui = binding ?: return
        ui.purchaseDevicesSection.isVisible = state.authenticated
        ui.purchaseDevicesHint.text = when {
            state.status == PurchaseStatus.DEVICE_LIMIT && state.devices.none { it.deviceId == state.currentDeviceId } ->
                getString(R.string.purchase_device_not_activated, state.currentDeviceId.takeLast(8))
            state.devices.isEmpty() -> getString(R.string.purchase_empty_devices)
            else -> getString(R.string.purchase_devices_hint, state.devices.size, state.deviceLimit)
        }
        val key = Triple(state.devices, state.currentDeviceId, state.busy)
        if (lastDeviceRows == key) return
        lastDeviceRows = key
        ui.purchaseDeviceList.removeAllViews()
        for (device in state.devices) {
            val label = device.label.ifBlank { getString(R.string.purchase_device_unknown) }
            val row = LinearLayout(ui.root.context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(16), dp(16), dp(16), dp(8))
                background = ContextCompat.getDrawable(context, R.drawable.purchase_price_surface)
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) }
            }
            row.addView(TextView(row.context).apply {
                text = label
                gravity = Gravity.CENTER
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
                setTextColor(ContextCompat.getColor(context, R.color.glass_text))
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            })
            row.addView(TextView(row.context).apply {
                text = if (device.deviceId == state.currentDeviceId) getString(R.string.purchase_device_current)
                    else getString(R.string.purchase_device_identifier, device.deviceId.takeLast(8))
                gravity = Gravity.CENTER
                setPadding(0, dp(4), 0, dp(8))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                setTextColor(ContextCompat.getColor(context, R.color.glass_secondary_text))
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            })
            row.addView(MaterialButton(row.context).apply {
                setText(R.string.purchase_remove_device)
                contentDescription = getString(R.string.purchase_remove_device_description, label)
                isAllCaps = false
                letterSpacing = 0f
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
                cornerRadius = dp(14)
                minHeight = dp(48)
                isEnabled = !state.busy
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                setOnClickListener {
                    MaterialAlertDialogBuilder(row.context)
                        .setTitle(R.string.purchase_remove_device_title)
                        .setMessage(getString(R.string.purchase_remove_device_message, label))
                        .setNegativeButton(R.string.purchase_cancel, null)
                        .setPositiveButton(R.string.purchase_remove_device) { _, _ -> purchases.removeDevice(device.deviceId) }
                        .show().also { applyPreferredBrightness(it.window) }
                }
            })
            ui.purchaseDeviceList.addView(row)
        }
    }

    private fun launchPendingPayment(state: LifetimePurchaseState) {
        val url = state.pendingPaymentUrl ?: return
        purchases.acknowledgePaymentLaunch()
        if (!BackendPaymentUrls.isAllowed(url, BuildConfig.PURCHASE_ENVIRONMENT)) {
            localPaymentError = true
            binding?.purchaseStatus?.apply { isVisible = true; setText(R.string.purchase_browser_error) }
            return
        }
        try {
            startActivity(Intent(Intent.ACTION_VIEW, url.toUri()).addCategory(Intent.CATEGORY_BROWSABLE))
        } catch (_: ActivityNotFoundException) {
            localPaymentError = true
        } catch (_: SecurityException) {
            localPaymentError = true
        }
        if (localPaymentError) binding?.purchaseStatus?.apply { isVisible = true; setText(R.string.purchase_browser_error) }
    }

    companion object { const val TAG = "lifetime_purchase" }
}
