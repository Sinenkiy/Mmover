package com.divinegames.mmover

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.net.URI
import java.util.Locale
import java.util.UUID
import kotlin.math.abs
import kotlin.math.min

internal enum class PurchaseStatus { DISABLED, UNSUPPORTED, LOADING, READY, OPENING, PENDING, VERIFYING, OWNED, CANCELED, ERROR, NOT_FOUND, UNAVAILABLE, LOGIN_REQUIRED, REVOKED, DEVICE_LIMIT, CODE_SENT }
internal data class LifetimePurchaseState(
    val owned: Boolean = false,
    val status: PurchaseStatus = PurchaseStatus.DISABLED,
    val price: String? = null,
    val configured: Boolean = false,
    val available: Boolean = false,
    val authenticated: Boolean = false,
    val unresolved: Boolean = false,
    val email: String = "",
    val codeRequested: Boolean = false,
    val codeRevision: Int = 0,
    val codeResendSeconds: Long = 0,
    val codeVerifyRetrySeconds: Long = 0,
    val deletionRequested: Boolean = false,
    val deletionCodeRequested: Boolean = false,
    val deletionCodeRevision: Int = 0,
    val deletionResendSeconds: Long = 0,
    val deletionVerifyRetrySeconds: Long = 0,
    val accountDeleted: Boolean = false,
    val devices: List<BackendDevice> = emptyList(),
    val currentDeviceId: String = "",
    val deviceLimit: Int = 3,
    val errorCode: String? = null,
    val requestId: String? = null,
    val pendingPaymentUrl: String? = null
) {
    val busy get() = status in setOf(PurchaseStatus.LOADING, PurchaseStatus.OPENING, PurchaseStatus.VERIFYING)
    val canBuy get() = configured && available && authenticated && !owned && !unresolved && !price.isNullOrBlank() && !busy && !deletionRequested && status != PurchaseStatus.DEVICE_LIMIT
    val canRestore get() = configured && !busy && !deletionRequested
}

/** All calls and backend callbacks run on one thread. UI/browser results never grant access. */
internal class LifetimePurchases(
    private val productId: String,
    private val backend: PurchaseBackend?,
    private val store: PurchaseJournalStore,
    private val scheduler: TaskScheduler,
    private val environment: String,
    private val deviceLabel: String = "Android",
    private val wallTime: () -> Long = System::currentTimeMillis
) {
    private var storageReady = true
    private var clockUntrusted = false
    private var journal = loadJournal()
    private val mutable = MutableStateFlow(LifetimePurchaseState(
        owned = ownsAccess(),
        status = when { backend == null -> PurchaseStatus.DISABLED; !storageReady -> PurchaseStatus.ERROR; ownsAccess() -> PurchaseStatus.OWNED; journal.session == null -> PurchaseStatus.LOGIN_REQUIRED; else -> PurchaseStatus.READY },
        configured = backend != null && environment in setOf("test", "production"),
        available = backend != null && storageReady,
        authenticated = journal.session != null,
        price = "499 ₽",
        unresolved = hasPending(),
        email = journal.session?.email.orEmpty(),
        currentDeviceId = journal.installationId,
        errorCode = if (storageReady) null else "storage_unavailable"
    ))
    val state: StateFlow<LifetimePurchaseState> = mutable
    val isTestEnvironment: Boolean get() = environment == "test"
    val canReturnFromPayment: Boolean
        get() = environment == "production" && journal.session != null &&
            (journal.pendingInvoiceId != null || state.value.owned)
    private var generation = 0
    private var running = false
    private var foreground = false
    private var lastRefresh = Long.MIN_VALUE
    private var timeout: (() -> Unit)? = null
    private var poll: (() -> Unit)? = null
    private var periodicCheck: (() -> Unit)? = null
    private var leaseTimer: (() -> Unit)? = null
    private var pollingAttempt = 0
    private var backendRetryAtElapsedMs = 0L
    private var challenge: BackendCodeChallenge? = null
    private var challengeEmail = ""
    private var challengeExpiresElapsedMs = 0L
    private var codeRetryElapsedMs = 0L
    private var codeVerifyRetryElapsedMs = 0L
    private var authCountdown: (() -> Unit)? = null
    private enum class AuthOperation { SEND_CODE, VERIFY_CODE, SEND_DELETION_CODE, CONFIRM_DELETION }
    // Deletion challenges never enter the journal, login flow, or a new session.
    private var deletionChallenge: BackendCodeChallenge? = null
    private var deletionExpiresElapsedMs = 0L
    private var deletionRetryElapsedMs = 0L
    private var deletionVerifyRetryElapsedMs = 0L
    private var deletionReturnStatus = PurchaseStatus.READY
    private var revokedObserved = false
    private var explicitRestore = false

    init { scheduleLeaseExpiry() }

    private fun loadJournal(): PurchaseJournal {
        val saved = store.read()
        if (saved.environment == environment && SAFE_ID.matches(saved.installationId)) return saved
        val fresh = PurchaseJournal(environment, UUID.randomUUID().toString())
        storageReady = store.write(fresh)
        return fresh
    }

    private fun hasPending() = journal.pendingInvoiceId != null || journal.idempotencyKey != null

    private fun remainingLeaseMs(): Long {
        val access = journal.access ?: return 0
        val session = journal.session ?: return 0
        if (backend == null || !storageReady || clockUntrusted || journal.environment != environment ||
            access.environment != environment || access.productId != productId || access.userId != session.userId ||
            access.deviceId != journal.installationId || access.checkedAtSeconds <= 0 ||
            access.offlineValidUntilSeconds <= access.checkedAtSeconds) return 0
        val durationSeconds = access.offlineValidUntilSeconds - access.checkedAtSeconds
        if (durationSeconds !in 1..SESSION_SECONDS) return 0
        val elapsed = scheduler.nowMs - access.receivedElapsedTimeMs
        val wallElapsed = wallTime() - access.receivedWallTimeMs
        // A reboot or a wall-clock adjustment requires a fresh HTTPS check. Never revive a lease.
        if (elapsed < 0 || wallElapsed < 0 || abs(wallElapsed - elapsed) > CLOCK_TOLERANCE_MS) {
            clockUntrusted = true
            return 0
        }
        return min(durationSeconds * 1000 - maxOf(elapsed, wallElapsed),
            min(session.expiresAtWallMs, session.absoluteExpiresAtWallMs) - wallTime()).coerceAtLeast(0)
    }

    private fun ownsAccess() = remainingLeaseMs() > 0

    private fun publish(status: PurchaseStatus) {
        mutable.value = mutable.value.copy(owned = ownsAccess(), status = status,
            authenticated = journal.session != null, unresolved = hasPending(),
            currentDeviceId = journal.installationId)
        scheduleLeaseExpiry()
    }

    private fun scheduleLeaseExpiry() {
        leaseTimer?.invoke(); leaseTimer = null
        val remaining = remainingLeaseMs()
        if (remaining > 0) leaseTimer = scheduler.schedule(remaining) {
            leaseTimer = null
            if (!ownsAccess()) {
                clearAccess()
                // Expiry must not turn a running operation into a clickable, ready UI.
                if (!running) publish(if (journal.session == null) PurchaseStatus.LOGIN_REQUIRED else PurchaseStatus.READY)
            } else scheduleLeaseExpiry()
        }
    }

    private fun save(value: PurchaseJournal): Boolean {
        if (store.write(value)) {
            journal = value; storageReady = true
            // Reflect a negative profile/logout immediately, before the next network step completes.
            publish(state.value.status)
            return true
        }
        // Revocation/logout also takes effect in memory when persistent storage fails.
        journal = value.copy(access = null); storageReady = false
        mutable.value = mutable.value.copy(available = false, errorCode = "storage_unavailable", requestId = null)
        finish(PurchaseStatus.ERROR)
        return false
    }

    private fun clearAccess() {
        if (journal.access != null) {
            revokedObserved = true
            save(journal.copy(access = null))
        }
    }

    private fun begin(status: PurchaseStatus, operation: AuthOperation? = null): Int {
        timeout?.invoke(); poll?.invoke(); poll = null
        val id = ++generation
        running = true
        mutable.value = mutable.value.copy(errorCode = null, requestId = null)
        publish(status)
        timeout = scheduler.schedule(REQUEST_TIMEOUT_MS) {
            if (valid(id)) {
                generation++
                fail(PurchaseBackendFailure(code = "network_timeout"), operation)
            }
        }
        return id
    }

    private fun valid(id: Int) = running && id == generation

    private fun finish(status: PurchaseStatus) {
        running = false; timeout?.invoke(); timeout = null
        lastRefresh = scheduler.nowMs
        publish(status)
        schedulePoll()
        schedulePeriodicCheck()
    }

    private fun fail(error: Throwable, authOperation: AuthOperation? = null) {
        val failure = error as? PurchaseBackendFailure ?: PurchaseBackendFailure()
        val code = failure.code.takeIf { SAFE_ERROR.matches(it) } ?: "network_error"
        val requestId = failure.requestId?.takeIf { it.length <= 128 && it.all { c -> c.isLetterOrDigit() || c in "_-.:" } }
        val retry = failure.retryAfterSeconds
        if (retry != null && retry > 0) {
            val until = scheduler.nowMs + min(retry, 86400) * 1000
            when (authOperation) {
                AuthOperation.SEND_CODE -> codeRetryElapsedMs = maxOf(codeRetryElapsedMs, until)
                AuthOperation.VERIFY_CODE -> codeVerifyRetryElapsedMs = maxOf(codeVerifyRetryElapsedMs, until)
                AuthOperation.SEND_DELETION_CODE -> deletionRetryElapsedMs = maxOf(deletionRetryElapsedMs, until)
                AuthOperation.CONFIRM_DELETION -> deletionVerifyRetryElapsedMs = maxOf(deletionVerifyRetryElapsedMs, until)
                null -> backendRetryAtElapsedMs = until
            }
        }
        mutable.value = mutable.value.copy(errorCode = code, requestId = requestId)
        updateAuthCountdown()
        when {
            failure.httpStatus == 401 && code != "invalid_or_expired_code" -> {
                save(journal.copy(session = null, access = null, idempotencyKey = null, pendingInvoiceId = null))
                clearDeletionState()
                mutable.value = mutable.value.copy(email = "", devices = emptyList(), pendingPaymentUrl = null)
                finish(PurchaseStatus.LOGIN_REQUIRED)
            }
            authOperation == AuthOperation.SEND_DELETION_CODE || authOperation == AuthOperation.CONFIRM_DELETION -> {
                // A lost response is not proof of deletion. Don't keep an offline grant
                // if the server may already have committed the destructive operation.
                if (authOperation == AuthOperation.CONFIRM_DELETION &&
                    (failure.httpStatus == null || failure.httpStatus >= 500)) {
                    deletionReturnStatus = PurchaseStatus.ERROR
                    if (journal.access != null) save(journal.copy(access = null))
                }
                finish(PurchaseStatus.ERROR)
            }
            code == "purchase_required" -> { clearAccess(); finish(if (revokedObserved) PurchaseStatus.REVOKED else PurchaseStatus.NOT_FOUND) }
            code == "device_limit_reached" -> { clearAccess(); finish(PurchaseStatus.DEVICE_LIMIT) }
            code == "session_bound_to_another_device" -> {
                save(journal.copy(session = null, access = null))
                finish(PurchaseStatus.LOGIN_REQUIRED)
            }
            code == "invalid_response" -> { clearAccess(); finish(PurchaseStatus.ERROR) }
            else -> {
                if (code == "payments_disabled" || code == "public_url_not_configured") mutable.value = mutable.value.copy(available = false)
                finish(if (code == "invalid_or_expired_code") PurchaseStatus.CODE_SENT else PurchaseStatus.ERROR)
            }
        }
    }

    private fun invalidResponse() = fail(PurchaseBackendFailure(code = "invalid_response"))

    fun onForeground() {
        foreground = true
        updateAuthCountdown()
        publish(state.value.status)
        if (journal.session != null && !running && (hasPending() || lastRefresh == Long.MIN_VALUE || scheduler.nowMs - lastRefresh >= 60_000 || !ownsAccess())) {
            pollingAttempt = 0
            refresh()
        }
        schedulePeriodicCheck()
    }

    fun onBackground() {
        foreground = false; poll?.invoke(); poll = null
        authCountdown?.invoke(); authCountdown = null
        periodicCheck?.invoke(); periodicCheck = null
    }

    fun requestCode(email: String) {
        val api = backend ?: return
        if (running || state.value.deletionRequested) return
        if (state.value.accountDeleted) mutable.value = mutable.value.copy(accountDeleted = false)
        if (!storageReady && !save(journal)) return
        val normalized = email.trim().lowercase(Locale.ROOT)
        if (normalized.isBlank() || normalized.length > 254 || !EMAIL.matches(normalized)) {
            mutable.value = mutable.value.copy(errorCode = "invalid_email", requestId = null)
            return
        }
        if (scheduler.nowMs < codeRetryElapsedMs) {
            mutable.value = mutable.value.copy(errorCode = "code_cooldown", requestId = null)
            updateAuthCountdown()
            return
        }
        val id = begin(PurchaseStatus.LOADING)
        // Keep the previous challenge until a replacement is actually delivered. A failed
        // resend must not make an already received code unusable or hide its input field.
        mutable.value = mutable.value.copy(email = normalized,
            codeRequested = challenge != null && challengeEmail == normalized, pendingPaymentUrl = null)
        if (journal.session?.email != normalized) {
            if (!save(journal.copy(session = null, access = null, idempotencyKey = null, pendingInvoiceId = null))) return
            mutable.value = mutable.value.copy(devices = emptyList())
        }
        api.requestCode(normalized) { result ->
            if (!valid(id)) return@requestCode
            result.fold(onSuccess = {
                if (!SAFE_ID.matches(it.challengeId) || it.expiresInSeconds !in 1..600) { invalidResponse(); return@fold }
                challenge = it; challengeEmail = normalized
                challengeExpiresElapsedMs = scheduler.nowMs + it.expiresInSeconds * 1000
                codeRetryElapsedMs = scheduler.nowMs + 60_000
                mutable.value = mutable.value.copy(codeRequested = true, codeRevision = state.value.codeRevision + 1)
                updateAuthCountdown()
                finish(PurchaseStatus.CODE_SENT)
            }, onFailure = {
                fail(it, AuthOperation.SEND_CODE)
            })
        }
    }

    fun verifyCode(email: String, code: String) {
        val api = backend ?: return
        if (running || state.value.deletionRequested) return
        if (!storageReady && !save(journal)) return
        val normalized = email.trim().lowercase(Locale.ROOT)
        val cleanCode = code.filterNot { it.isWhitespace() }
        val savedChallenge = challenge
        if (!CODE.matches(cleanCode)) {
            mutable.value = mutable.value.copy(errorCode = "invalid_code_request", requestId = null)
            return
        }
        if (savedChallenge == null || normalized != challengeEmail || scheduler.nowMs >= challengeExpiresElapsedMs) {
            mutable.value = mutable.value.copy(errorCode = "invalid_or_expired_code", requestId = null)
            return
        }
        if (scheduler.nowMs < codeVerifyRetryElapsedMs) {
            updateAuthCountdown()
            return
        }
        val id = begin(PurchaseStatus.VERIFYING)
        val startedWall = wallTime()
        api.verifyCode(normalized, savedChallenge.challengeId, cleanCode) { result ->
            if (!valid(id)) return@verifyCode
            result.fold(onSuccess = {
                if (!validSession(it, allowMissingEnvironment = true)) { invalidResponse(); return@fold }
                val session = PurchaseSession(it.accessToken, normalized, startedWall + it.expiresInSeconds * 1000,
                    startedWall + ABSOLUTE_SESSION_MS)
                if (!save(journal.copy(session = session, access = null, idempotencyKey = null, pendingInvoiceId = null))) return@fold
                challenge = null; challengeEmail = ""; revokedObserved = false; pollingAttempt = 0
                mutable.value = mutable.value.copy(codeRequested = false, email = normalized, devices = emptyList())
                updateAuthCountdown()
                readProfile(id)
            }, onFailure = { fail(it, AuthOperation.VERIFY_CODE) })
        }
    }

    /** Monotonic deadlines survive dialog recreation/background without extending the wait. */
    private fun updateAuthCountdown() {
        authCountdown?.invoke(); authCountdown = null
        fun remaining(until: Long) = ((until - scheduler.nowMs).coerceAtLeast(0) + 999) / 1000
        val previous = state.value
        val send = if (previous.authenticated) 0 else remaining(codeRetryElapsedMs)
        val verify = if (previous.authenticated) 0 else remaining(codeVerifyRetryElapsedMs)
        val deletionSend = if (previous.deletionRequested) remaining(deletionRetryElapsedMs) else 0
        val deletionVerify = if (previous.deletionRequested) remaining(deletionVerifyRetryElapsedMs) else 0
        val expiredError = (previous.codeResendSeconds > 0 || previous.codeVerifyRetrySeconds > 0 ||
            previous.deletionResendSeconds > 0 || previous.deletionVerifyRetrySeconds > 0) &&
            send == 0L && verify == 0L && deletionSend == 0L && deletionVerify == 0L &&
            previous.errorCode in setOf("code_cooldown", "rate_limited")
        mutable.value = previous.copy(codeResendSeconds = send, codeVerifyRetrySeconds = verify,
            deletionResendSeconds = deletionSend, deletionVerifyRetrySeconds = deletionVerify,
            errorCode = if (expiredError) null else previous.errorCode,
            requestId = if (expiredError) null else previous.requestId,
            status = if (expiredError && !previous.authenticated && previous.status == PurchaseStatus.ERROR)
                (if (previous.codeRequested) PurchaseStatus.CODE_SENT else PurchaseStatus.LOGIN_REQUIRED) else previous.status)
        if (foreground && (send > 0 || verify > 0 || deletionSend > 0 || deletionVerify > 0)) {
            authCountdown = scheduler.schedule(1000) { authCountdown = null; updateAuthCountdown() }
        }
    }

    private fun validSession(value: BackendSession, allowMissingEnvironment: Boolean = false) =
        TOKEN.matches(value.accessToken) && value.tokenType.equals("Bearer", ignoreCase = true) &&
            value.expiresInSeconds in 1..SESSION_SECONDS &&
            (value.environment == environment || (allowMissingEnvironment && value.environment == null))

    fun refresh() { refreshInternal(false) }
    fun restore() { pollingAttempt = 0; refreshInternal(true) }
    fun returnedFromPayment() { pollingAttempt = 0; refreshInternal(false) }

    private fun refreshInternal(restoring: Boolean) {
        if (backend == null || running || state.value.deletionRequested || scheduler.nowMs < backendRetryAtElapsedMs) return
        if (journal.session == null) { publish(PurchaseStatus.LOGIN_REQUIRED); return }
        explicitRestore = restoring
        mutable.value = mutable.value.copy(available = storageReady)
        val id = begin(PurchaseStatus.VERIFYING)
        ensureSession(id) {
            when {
                journal.pendingInvoiceId != null -> readOrder(id, launch = false)
                journal.idempotencyKey != null -> createOrder(id, launch = false)
                else -> readProfile(id)
            }
        }
    }

    private fun ensureSession(id: Int, next: () -> Unit) {
        // A previous failed write may contain an uncommitted purchase intent. Persist it first.
        if (!storageReady && !save(journal)) return
        val session = journal.session ?: run { finish(PurchaseStatus.LOGIN_REQUIRED); return }
        if (session.expiresAtWallMs - wallTime() >= REFRESH_BEFORE_MS && !clockUntrusted) { next(); return }
        val startedWall = wallTime()
        backend!!.refreshSession(session.accessToken) { result ->
            if (!valid(id)) return@refreshSession
            result.fold(onSuccess = {
                if (!validSession(it) || it.accessToken != session.accessToken) { invalidResponse(); return@fold }
                val refreshed = session.copy(expiresAtWallMs = min(startedWall + it.expiresInSeconds * 1000, session.absoluteExpiresAtWallMs))
                if (save(journal.copy(session = refreshed))) next()
            }, onFailure = { fail(it) })
        }
    }

    private fun validEntitlement(value: BackendEntitlement) = value.environment == environment && value.productId == productId &&
        (!value.active || (!value.invoiceId.isNullOrBlank() && value.purchasedAtSeconds != null && value.purchasedAtSeconds > 0))

    private fun readProfile(id: Int, mayActivate: Boolean = true) {
        val session = journal.session ?: return
        backend!!.profile(session.accessToken) { result ->
            if (!valid(id)) return@profile
            result.fold(onSuccess = { profile ->
                if (profile.userId.isBlank() || !validEntitlement(profile.entitlement) || profile.deviceLimit !in 1..100 ||
                    profile.email.trim().lowercase(Locale.ROOT) != session.email ||
                    (session.userId != null && session.userId != profile.userId) ||
                    profile.devices.any { !SAFE_ID.matches(it.deviceId) }) { invalidResponse(); return@fold }
                if (!profile.entitlement.active) clearAccess()
                if (!valid(id)) return@fold
                if (!save(journal.copy(session = session.copy(userId = profile.userId)))) return@fold
                mutable.value = mutable.value.copy(email = profile.email, devices = profile.devices, deviceLimit = profile.deviceLimit)
                readAccess(id, mayActivate = mayActivate && profile.entitlement.active)
            }, onFailure = { fail(it) })
        }
    }

    private fun readAccess(id: Int, mayActivate: Boolean) {
        val session = journal.session ?: return
        val startedWall = wallTime()
        val startedElapsed = scheduler.nowMs
        backend!!.access(session.accessToken) { result ->
            if (!valid(id)) return@access
            result.fold(onSuccess = { access ->
                if (access.environment != environment || access.productId != productId || access.userId != session.userId ||
                    !validEntitlement(access.entitlement)) { invalidResponse(); return@fold }
                if (!access.active) {
                    clearAccess()
                    if (!valid(id)) return@fold
                    if (access.reason == "device_not_activated" && access.entitlement.active && mayActivate) activate(id)
                    else finish(restingStatus())
                    return@fold
                }
                val duration = access.offlineValidUntilSeconds - access.checkedAtSeconds
                if (access.deviceId != journal.installationId || !access.entitlement.active || access.reason != "active" ||
                    access.checkedAtSeconds <= 0 || duration !in 1..SESSION_SECONDS) { invalidResponse(); return@fold }
                val sessionRemaining = (min(session.expiresAtWallMs, session.absoluteExpiresAtWallMs) - startedWall) / 1000
                val boundedSeconds = min(duration, sessionRemaining)
                if (boundedSeconds <= 0) { fail(PurchaseBackendFailure(401, "session_expired")); return@fold }
                val lease = PaidAccess(environment, productId, access.userId, journal.installationId,
                    access.checkedAtSeconds, access.checkedAtSeconds + boundedSeconds, startedWall, startedElapsed)
                if (!save(journal.copy(access = lease, idempotencyKey = null, pendingInvoiceId = null))) return@fold
                clockUntrusted = false; revokedObserved = false
                mutable.value = mutable.value.copy(available = true, pendingPaymentUrl = null)
                finish(PurchaseStatus.OWNED)
            }, onFailure = { fail(it) })
        }
    }

    private fun activate(id: Int) {
        val token = journal.session?.accessToken ?: return
        val label = deviceLabel.filter { it.code >= 32 }.trim().take(64).ifBlank { "Android" }
        backend!!.activate(token, journal.installationId, label) { result ->
            if (!valid(id)) return@activate
            result.fold(onSuccess = {
                if (it.deviceId != journal.installationId || it.environment != environment || !validEntitlement(it.entitlement) || !it.entitlement.active) {
                    invalidResponse(); return@fold
                }
                // Refresh the list so this installation appears immediately after activation.
                readProfile(id, mayActivate = false)
            }, onFailure = { fail(it) })
        }
    }

    private fun restingStatus() = when {
        ownsAccess() -> PurchaseStatus.OWNED
        hasPending() -> PurchaseStatus.PENDING
        revokedObserved -> PurchaseStatus.REVOKED
        explicitRestore -> PurchaseStatus.NOT_FOUND
        else -> PurchaseStatus.READY
    }

    @Suppress("UNUSED_PARAMETER")
    fun buy(dark: Boolean) {
        if (backend == null || running || state.value.deletionRequested || journal.session == null || ownsAccess() || scheduler.nowMs < backendRetryAtElapsedMs) return
        val resume = hasPending()
        if (!resume && !state.value.canBuy) return
        if (!resume && !save(journal.copy(idempotencyKey = UUID.randomUUID().toString()))) return
        pollingAttempt = 0
        val id = begin(PurchaseStatus.OPENING)
        ensureSession(id) {
            if (journal.pendingInvoiceId != null) readOrder(id, launch = true) else createOrder(id, launch = true)
        }
    }

    private fun createOrder(id: Int, launch: Boolean) {
        val token = journal.session?.accessToken ?: return
        val key = journal.idempotencyKey ?: return
        backend!!.createOrder(token, key) { result ->
            if (!valid(id)) return@createOrder
            result.fold(onSuccess = { acceptOrder(id, it, launch) }, onFailure = {
                val failure = it as? PurchaseBackendFailure
                when (failure?.code) {
                    "already_purchased" -> if (save(journal.copy(idempotencyKey = null, pendingInvoiceId = null))) readProfile(id)
                    "payments_disabled", "public_url_not_configured" -> {
                        if (save(journal.copy(idempotencyKey = null, pendingInvoiceId = null))) fail(it)
                    }
                    else -> fail(it)
                }
            })
        }
    }

    private fun readOrder(id: Int, launch: Boolean) {
        val token = journal.session?.accessToken ?: return
        val invoice = journal.pendingInvoiceId ?: return
        backend!!.order(token, invoice) { result ->
            if (!valid(id)) return@order
            result.fold(onSuccess = {
                if (it.invoiceId != invoice) invalidResponse() else acceptOrder(id, it, launch)
            }, onFailure = { fail(it) })
        }
    }

    private fun acceptOrder(id: Int, order: BackendOrder, launch: Boolean) {
        if (order.environment != environment || !INVOICE.matches(order.invoiceId) || order.amount != "499.00" ||
            order.currency != "RUB" || order.status !in setOf("pending", "paid", "refunded")) { invalidResponse(); return }
        if (order.status == "pending") {
            if (!save(journal.copy(pendingInvoiceId = order.invoiceId))) return
            if (launch && order.paymentUrl != null) {
                if (!validPaymentUrl(order.paymentUrl)) { invalidResponse(); return }
                mutable.value = mutable.value.copy(pendingPaymentUrl = order.paymentUrl)
            } else if (launch) mutable.value = mutable.value.copy(available = false, errorCode = "payments_disabled")
            if (launch) finish(PurchaseStatus.PENDING) else readProfile(id)
        } else {
            if (!save(journal.copy(idempotencyKey = null, pendingInvoiceId = null))) return
            // Even a refunded historical order does not revoke a newer purchase. /access decides.
            mutable.value = mutable.value.copy(pendingPaymentUrl = null)
            readProfile(id)
        }
    }

    private fun validPaymentUrl(value: String): Boolean = try {
        val uri = URI(value)
        uri.scheme == "https" && uri.host == "auth.robokassa.ru" && uri.userInfo == null &&
            uri.port == -1 && uri.path == "/Merchant/Index.aspx" && uri.fragment == null && !uri.rawQuery.isNullOrBlank()
    } catch (_: Exception) { false }

    fun acknowledgePaymentLaunch() { mutable.value = mutable.value.copy(pendingPaymentUrl = null) }

    fun removeDevice(id: String) {
        val api = backend ?: return
        val token = journal.session?.accessToken ?: return
        if (running || state.value.deletionRequested || !SAFE_ID.matches(id) || scheduler.nowMs < backendRetryAtElapsedMs) return
        val operation = begin(PurchaseStatus.VERIFYING)
        api.removeDevice(token, id) { result ->
            if (!valid(operation)) return@removeDevice
            result.fold(onSuccess = {
                if (id == journal.installationId) {
                    if (save(journal.copy(session = null, access = null, idempotencyKey = null, pendingInvoiceId = null))) {
                        mutable.value = mutable.value.copy(devices = emptyList(), pendingPaymentUrl = null)
                        finish(PurchaseStatus.LOGIN_REQUIRED)
                    }
                } else readProfile(operation)
            }, onFailure = { fail(it) })
        }
    }

    fun requestDeletionCode() {
        val api = backend ?: return
        val session = journal.session ?: return
        if (running) return
        if (!state.value.deletionRequested) {
            deletionReturnStatus = state.value.status
            mutable.value = state.value.copy(deletionRequested = true, pendingPaymentUrl = null)
            poll?.invoke(); poll = null
            periodicCheck?.invoke(); periodicCheck = null
        }
        if (scheduler.nowMs < deletionRetryElapsedMs) {
            mutable.value = state.value.copy(errorCode = "code_cooldown", requestId = null)
            updateAuthCountdown()
            return
        }
        val id = begin(PurchaseStatus.LOADING, AuthOperation.SEND_DELETION_CODE)
        api.requestDeletionCode(session.accessToken) sent@{ result ->
            if (!valid(id)) return@sent
            result.fold(onSuccess = {
                if (!SAFE_ID.matches(it.challengeId) || it.expiresInSeconds !in 1..600) {
                    fail(PurchaseBackendFailure(code = "invalid_response"), AuthOperation.SEND_DELETION_CODE)
                    return@fold
                }
                deletionChallenge = it
                deletionExpiresElapsedMs = scheduler.nowMs + it.expiresInSeconds * 1000
                deletionRetryElapsedMs = scheduler.nowMs + 60_000
                mutable.value = state.value.copy(deletionCodeRequested = true,
                    deletionCodeRevision = state.value.deletionCodeRevision + 1)
                updateAuthCountdown()
                finish(statusAfterDeletionPrompt())
            }, onFailure = { fail(it, AuthOperation.SEND_DELETION_CODE) })
        }
    }

    fun deleteAccount(code: String) {
        val api = backend ?: return
        val session = journal.session ?: return
        if (running || !state.value.deletionRequested) return
        val saved = deletionChallenge
        val digits = code.filterNot { it.isWhitespace() }
        if (saved == null || scheduler.nowMs >= deletionExpiresElapsedMs) {
            mutable.value = state.value.copy(errorCode = "invalid_or_expired_code", requestId = null)
            return
        }
        if (!CODE.matches(digits)) {
            mutable.value = state.value.copy(errorCode = "invalid_code_request", requestId = null)
            return
        }
        if (scheduler.nowMs < deletionVerifyRetryElapsedMs) {
            updateAuthCountdown()
            return
        }
        val id = begin(PurchaseStatus.VERIFYING, AuthOperation.CONFIRM_DELETION)
        api.deleteAccount(session.accessToken, saved.challengeId, digits) confirmed@{ result ->
            if (!valid(id)) return@confirmed
            result.fold(onSuccess = { resetLocalAccount(deleted = true) },
                onFailure = { fail(it, AuthOperation.CONFIRM_DELETION) })
        }
    }

    private fun statusAfterDeletionPrompt() = when (deletionReturnStatus) {
        PurchaseStatus.DEVICE_LIMIT, PurchaseStatus.ERROR -> deletionReturnStatus
        else -> restingStatus()
    }

    fun cancelDeletion() {
        if (!state.value.deletionRequested || (running && state.value.status != PurchaseStatus.LOADING)) return
        // A cancelled email request can still deliver a code, but cannot reopen this prompt.
        generation++
        clearDeletionState(keepCooldown = true)
        mutable.value = state.value.copy(errorCode = null, requestId = null)
        finish(statusAfterDeletionPrompt())
        if (deletionReturnStatus == PurchaseStatus.ERROR) refresh()
    }

    private fun clearDeletionState(keepCooldown: Boolean = false) {
        deletionChallenge = null
        deletionExpiresElapsedMs = 0
        if (!keepCooldown) {
            deletionRetryElapsedMs = 0
            deletionVerifyRetryElapsedMs = 0
        }
        mutable.value = state.value.copy(deletionRequested = false, deletionCodeRequested = false,
            deletionResendSeconds = 0, deletionVerifyRetrySeconds = 0)
        updateAuthCountdown()
    }

    fun logout() {
        val token = journal.session?.accessToken
        resetLocalAccount(deleted = false)
        // Local logout succeeds even if the request times out. Old callbacks are already invalidated.
        if (token != null) backend?.logout(token) { }
    }

    private fun resetLocalAccount(deleted: Boolean) {
        generation++; running = false
        timeout?.invoke(); timeout = null; poll?.invoke(); poll = null
        periodicCheck?.invoke(); periodicCheck = null
        challenge = null; challengeEmail = ""; pollingAttempt = 0; revokedObserved = false
        clearDeletionState()
        if (deleted) {
            codeRetryElapsedMs = 0
            codeVerifyRetryElapsedMs = 0
            backendRetryAtElapsedMs = 0
        }
        save(PurchaseJournal(environment, if (deleted) UUID.randomUUID().toString() else journal.installationId))
        mutable.value = mutable.value.copy(email = "", devices = emptyList(), codeRequested = false, accountDeleted = deleted,
            pendingPaymentUrl = null, errorCode = if (storageReady) null else "storage_unavailable", requestId = null)
        publish(PurchaseStatus.LOGIN_REQUIRED)
        updateAuthCountdown()
    }

    private fun schedulePoll() {
        poll?.invoke(); poll = null
        if (foreground && !state.value.deletionRequested && storageReady && journal.session != null && hasPending() && pollingAttempt < POLL_DELAYS.size) {
            val delay = maxOf(POLL_DELAYS[pollingAttempt++], backendRetryAtElapsedMs - scheduler.nowMs)
            poll = scheduler.schedule(delay) { poll = null; refreshInternal(false) }
        }
    }

    private fun schedulePeriodicCheck() {
        periodicCheck?.invoke(); periodicCheck = null
        if (!foreground || journal.session == null || state.value.deletionRequested) return
        val delay = if (lastRefresh == Long.MIN_VALUE) HOUR_MS else maxOf(1000L, HOUR_MS - (scheduler.nowMs - lastRefresh))
        periodicCheck = scheduler.schedule(maxOf(delay, backendRetryAtElapsedMs - scheduler.nowMs)) {
            periodicCheck = null
            if (foreground) { refreshInternal(false); schedulePeriodicCheck() }
        }
    }

    companion object {
        private val SAFE_ID = Regex("[A-Za-z0-9_-]{16,128}")
        private val TOKEN = Regex("[A-Za-z0-9_-]{40,128}")
        private val CODE = Regex("[0-9]{6}")
        private val EMAIL = Regex("[^\\s@]+@[^\\s@]+\\.[^\\s@]+")
        private val SAFE_ERROR = Regex("[a-z][a-z0-9_]{0,80}")
        private val INVOICE = Regex("[1-9][0-9]{0,18}")
        private const val SESSION_SECONDS = 604800L
        private const val ABSOLUTE_SESSION_MS = 7776000000L
        private const val REFRESH_BEFORE_MS = 172800000L
        private const val HOUR_MS = 3600000L
        private const val REQUEST_TIMEOUT_MS = 25000L
        private const val CLOCK_TOLERANCE_MS = 5000L
        private val POLL_DELAYS = longArrayOf(2000, 4000, 8000, 15000, 15000, 15000, 15000, 15000, 15000)
    }
}
