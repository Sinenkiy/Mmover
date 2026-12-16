package com.divinegames.mmover

/** Values from the fixed HTTPS backend. Tokens and payment URLs must never be logged. */
internal data class BackendCodeChallenge(val challengeId: String, val expiresInSeconds: Long)
internal data class BackendSession(
    val accessToken: String,
    val expiresInSeconds: Long,
    val environment: String? = null,
    val tokenType: String = "Bearer"
)
internal data class BackendDevice(val deviceId: String, val label: String, val addedAtSeconds: Long)
internal data class BackendEntitlement(
    val active: Boolean,
    val environment: String,
    val productId: String,
    val invoiceId: String? = null,
    val purchasedAtSeconds: Long? = null
)
internal data class BackendProfile(
    val userId: String,
    val email: String,
    val entitlement: BackendEntitlement,
    val deviceLimit: Int,
    val devices: List<BackendDevice>
)
internal data class BackendAccess(
    val active: Boolean,
    val environment: String,
    val productId: String,
    val userId: String,
    val deviceId: String?,
    val checkedAtSeconds: Long,
    val offlineValidUntilSeconds: Long,
    val reason: String,
    val entitlement: BackendEntitlement
)
internal data class BackendActivation(
    val deviceId: String,
    val environment: String,
    val entitlement: BackendEntitlement
)
internal data class BackendOrder(
    val invoiceId: String,
    val amount: String,
    val currency: String,
    val status: String,
    val environment: String,
    val createdAtSeconds: Long,
    val paymentUrl: String? = null
)

/** Safe diagnostics only: do not pass an underlying exception or response body. */
internal class PurchaseBackendFailure(
    val httpStatus: Int? = null,
    val code: String = "network_error",
    val retryAfterSeconds: Long? = null,
    val requestId: String? = null
) : Exception(code)

/** Implementations invoke callbacks on the controller's thread (the Android main thread). */
internal interface PurchaseBackend {
    fun requestCode(email: String, callback: (Result<BackendCodeChallenge>) -> Unit)
    fun verifyCode(email: String, challengeId: String, code: String, callback: (Result<BackendSession>) -> Unit)
    fun refreshSession(token: String, callback: (Result<BackendSession>) -> Unit)
    fun logout(token: String, callback: (Result<Unit>) -> Unit)
    fun requestDeletionCode(token: String, callback: (Result<BackendCodeChallenge>) -> Unit)
    fun deleteAccount(token: String, challengeId: String, code: String, callback: (Result<Unit>) -> Unit)
    fun profile(token: String, callback: (Result<BackendProfile>) -> Unit)
    fun access(token: String, callback: (Result<BackendAccess>) -> Unit)
    fun activate(token: String, deviceId: String, label: String, callback: (Result<BackendActivation>) -> Unit)
    fun removeDevice(token: String, deviceId: String, callback: (Result<Unit>) -> Unit)
    fun createOrder(token: String, idempotencyKey: String, callback: (Result<BackendOrder>) -> Unit)
    fun order(token: String, invoiceId: String, callback: (Result<BackendOrder>) -> Unit)
}

internal data class PurchaseSession(
    val accessToken: String,
    val email: String,
    val expiresAtWallMs: Long,
    val absoluteExpiresAtWallMs: Long,
    val userId: String? = null
)
/** A bounded cache of a successful /access reply, never a permanent local license. */
internal data class PaidAccess(
    val environment: String,
    val productId: String,
    val userId: String,
    val deviceId: String,
    val checkedAtSeconds: Long,
    val offlineValidUntilSeconds: Long,
    val receivedWallTimeMs: Long,
    val receivedElapsedTimeMs: Long
)
internal data class PurchaseJournal(
    val environment: String = "",
    val installationId: String = "",
    val session: PurchaseSession? = null,
    val access: PaidAccess? = null,
    val idempotencyKey: String? = null,
    val pendingInvoiceId: String? = null
)
internal interface PurchaseJournalStore {
    fun read(): PurchaseJournal
    /** False means the value was not durably stored. A new access grant requires true. */
    fun write(value: PurchaseJournal): Boolean
}
