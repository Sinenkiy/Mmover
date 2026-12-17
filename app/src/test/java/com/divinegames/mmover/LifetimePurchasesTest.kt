package com.divinegames.mmover

import org.junit.Assert.*
import org.junit.Test

class LifetimePurchasesTest {
    private class Clock : TaskScheduler {
        override var nowMs = 100_000L
        var wallOffsetMs = 0L
        val work = mutableListOf<Pair<Long, () -> Unit>>()
        fun wall() = BASE_WALL + nowMs + wallOffsetMs
        override fun schedule(delayMs: Long, action: () -> Unit): () -> Unit {
            val task = nowMs + delayMs to action
            work += task
            return { work.remove(task) }
        }
        fun advance(ms: Long) {
            val target = nowMs + ms
            while (true) {
                val next = work.filter { it.first <= target }.minByOrNull { it.first } ?: break
                work.remove(next); nowMs = next.first; next.second()
            }
            nowMs = target
        }
    }

    private class Store(var record: PurchaseJournal) : PurchaseJournalStore {
        var writable = true
        var writes = 0
        override fun read() = record
        override fun write(value: PurchaseJournal): Boolean {
            writes++
            if (writable) record = value
            return writable
        }
    }

    private class Backend(private val clock: Clock) : PurchaseBackend {
        var paid = false
        var bound = false
        var userEmail = EMAIL
        var profileFailure: Throwable? = null
        var accessFailure: Throwable? = null
        var refreshFailure: Throwable? = null
        var createFailure: Throwable? = null
        var activationFailure: Throwable? = null
        var accessTransform: (BackendAccess) -> BackendAccess = { it }
        var profileCalls = 0
        var accessCalls = 0
        var refreshCalls = 0
        var activateCalls = 0
        var orderCalls = 0
        var logoutCalls = 0
        var deletionRequests = 0
        val deletionAttempts = mutableListOf<Pair<String, String>>()
        var heldDeletion: ((Result<Unit>) -> Unit)? = null
        var heldDeletionRequest: ((Result<BackendCodeChallenge>) -> Unit)? = null
        var holdDeletionRequest = false
        var deletionRequestFailure: Throwable? = null
        var requestedCodes = 0
        var verifiedCodes = mutableListOf<String>()
        var createKeys = mutableListOf<String>()
        var removedIds = mutableListOf<String>()
        var holdAccess = false
        var holdCreate = false
        var holdActivate = false
        var holdCode = false
        var holdVerify = false
        var heldAccess: ((Result<BackendAccess>) -> Unit)? = null
        var heldCreate: ((Result<BackendOrder>) -> Unit)? = null
        var heldActivate: ((Result<BackendActivation>) -> Unit)? = null
        var heldCode: ((Result<BackendCodeChallenge>) -> Unit)? = null
        var heldVerify: ((Result<BackendSession>) -> Unit)? = null
        var refreshExpiresSeconds = WEEK_SECONDS
        var nextOrder = orderValue()
        var extraDevices: List<BackendDevice> = emptyList()
        fun entitlement() = BackendEntitlement(paid, ENV, PRODUCT, if (paid) "1234" else null, if (paid) BASE_WALL / 1000 else null)
        fun accessValue(): BackendAccess {
            val now = clock.wall() / 1000
            return BackendAccess(paid && bound, ENV, PRODUCT, USER, if (bound) DEVICE else null,
                now, if (paid && bound) now + WEEK_SECONDS else now,
                if (!paid) "purchase_required" else if (bound) "active" else "device_not_activated", entitlement())
        }
        override fun requestCode(email: String, callback: (Result<BackendCodeChallenge>) -> Unit) {
            requestedCodes++; userEmail = email
            if (holdCode) heldCode = callback
            else callback(Result.success(BackendCodeChallenge("challenge-id-123456789", 600)))
        }
        override fun verifyCode(email: String, challengeId: String, code: String, callback: (Result<BackendSession>) -> Unit) {
            verifiedCodes += code; userEmail = email
            if (holdVerify) heldVerify = callback else callback(Result.success(BackendSession(TOKEN, WEEK_SECONDS)))
        }
        override fun refreshSession(token: String, callback: (Result<BackendSession>) -> Unit) {
            refreshCalls++
            callback(refreshFailure?.let { Result.failure(it) } ?: Result.success(BackendSession(token, refreshExpiresSeconds, ENV)))
        }
        override fun logout(token: String, callback: (Result<Unit>) -> Unit) {
            logoutCalls++; callback(Result.failure(PurchaseBackendFailure()))
        }
        override fun requestDeletionCode(token: String, callback: (Result<BackendCodeChallenge>) -> Unit) {
            assertEquals(TOKEN, token)
            deletionRequests++
            if (holdDeletionRequest) heldDeletionRequest = callback
            else callback(deletionRequestFailure?.let { Result.failure(it) }
                ?: Result.success(BackendCodeChallenge("delete-challenge-$deletionRequests", 600)))
        }
        override fun deleteAccount(token: String, challengeId: String, code: String, callback: (Result<Unit>) -> Unit) {
            assertEquals(TOKEN, token)
            deletionAttempts += challengeId to code
            heldDeletion = callback
        }
        override fun profile(token: String, callback: (Result<BackendProfile>) -> Unit) {
            profileCalls++
            callback(profileFailure?.let { Result.failure(it) } ?: Result.success(BackendProfile(USER, userEmail, entitlement(), 3,
                extraDevices + if (bound) listOf(BackendDevice(DEVICE, "Phone", BASE_WALL / 1000)) else emptyList())))
        }
        override fun access(token: String, callback: (Result<BackendAccess>) -> Unit) {
            accessCalls++
            if (holdAccess) heldAccess = callback
            else callback(accessFailure?.let { Result.failure(it) } ?: Result.success(accessTransform(accessValue())))
        }
        override fun activate(token: String, deviceId: String, label: String, callback: (Result<BackendActivation>) -> Unit) {
            activateCalls++
            if (holdActivate) heldActivate = callback
            else if (activationFailure != null) callback(Result.failure(activationFailure!!))
            else { bound = true; callback(Result.success(BackendActivation(deviceId, ENV, entitlement()))) }
        }
        override fun removeDevice(token: String, deviceId: String, callback: (Result<Unit>) -> Unit) {
            removedIds += deviceId
            if (deviceId == DEVICE) bound = false
            extraDevices = extraDevices.filterNot { it.deviceId == deviceId }
            activationFailure = null
            callback(Result.success(Unit))
        }
        override fun createOrder(token: String, idempotencyKey: String, callback: (Result<BackendOrder>) -> Unit) {
            createKeys += idempotencyKey
            if (holdCreate) heldCreate = callback
            else callback(createFailure?.let { Result.failure(it) } ?: Result.success(nextOrder))
        }
        override fun order(token: String, invoiceId: String, callback: (Result<BackendOrder>) -> Unit) {
            orderCalls++; callback(Result.success(nextOrder))
        }
    }

    private class Fixture(authenticated: Boolean = true) {
        val clock = Clock()
        val backend = Backend(clock)
        val session = PurchaseSession(TOKEN, EMAIL, clock.wall() + WEEK_SECONDS * 1000, clock.wall() + 90 * DAY_MS, USER)
        val store = Store(PurchaseJournal(ENV, DEVICE, if (authenticated) session else null))
        fun repo(env: String = ENV, api: PurchaseBackend? = backend) = LifetimePurchases(PRODUCT, api, store, clock, env, wallTime = clock::wall)
        fun ready() = repo().also { it.refresh(); assertTrue(it.state.value.canBuy) }
        fun owned(): LifetimePurchases {
            backend.paid = true; backend.bound = true
            return repo().also { it.refresh(); assertTrue(it.state.value.owned) }
        }
    }

    @Test fun browserReturnRequiresASignedInProductionOrder() {
        val f = Fixture()
        f.store.record = f.store.record.copy(pendingInvoiceId = "1234")
        assertFalse(f.repo().canReturnFromPayment)
        f.store.record = f.store.record.copy(environment = "production", pendingInvoiceId = null,
            idempotencyKey = "old-key-123456789")
        assertFalse(f.repo("production").canReturnFromPayment)
        f.store.record = f.store.record.copy(pendingInvoiceId = "1234")
        val purchases = f.repo("production")
        assertTrue(purchases.canReturnFromPayment)
        assertFalse(purchases.state.value.owned)
        assertNull(purchases.state.value.pendingPaymentUrl)
        assertTrue(f.backend.createKeys.isEmpty())
        f.store.record = f.store.record.copy(session = null)
        assertFalse(f.repo("production").canReturnFromPayment)
    }

    @Test fun browserReturnAcceptsOnlyTheExactGatewayPathsOrExplicitFallback() {
        val host = BuildConfig.PURCHASE_BASE_URL.removePrefix("https://")
        assertTrue(PaymentReturn.accepts("https", host, "/payment/success"))
        assertTrue(PaymentReturn.accepts("https", host, "/payment/fail"))
        assertTrue(PaymentReturn.accepts("mmover", "payment", "/return"))
        assertFalse(PaymentReturn.accepts("http", host, "/payment/success"))
        for (invalid in listOf(null, "user@$host", "$host:8080", "$host.example.com", "payment")) {
            assertFalse(PaymentReturn.accepts("https", invalid, "/payment/success"))
        }
        for (path in listOf(null, "/payment/success/", "/payment/%73uccess", "/robokassa/result", "/return")) {
            assertFalse(PaymentReturn.accepts("https", host, path))
        }
        assertFalse(PaymentReturn.accepts("mmover", "payment", "/payment/success"))
        assertFalse(PaymentReturn.accepts("mmover", host, "/return"))
    }

    @Test fun testUiIsEnabledOnlyForTheTestEnvironment() {
        assertTrue(Fixture().repo("test").isTestEnvironment)
        assertFalse(Fixture().repo("production").isTestEnvironment)
        assertFalse(Fixture().repo("unknown").isTestEnvironment)
    }

    @Test fun buildTypeUsesTheExpectedBackendAndTestUi() {
        val expected = mapOf(
            "debug" to "test",
            "purchaseTest" to "test",
            "reviewTest" to "test",
            "release" to "production",
            "reviewDiagnostic" to "production"
        ).getValue(BuildConfig.BUILD_TYPE)
        assertEquals(expected, BuildConfig.PURCHASE_ENVIRONMENT)
        assertEquals(BackendPaymentUrls.apiOrigin(expected), BuildConfig.PURCHASE_BASE_URL)
        assertEquals(expected == "test", Fixture().repo(BuildConfig.PURCHASE_ENVIRONMENT).isTestEnvironment)
    }

    @Test fun deletingAccountNeedsSessionAndSeparateFreshChallenge() {
        val f = Fixture(false); val p = f.repo()
        p.requestDeletionCode()
        p.requestCode(EMAIL)
        p.deleteAccount("012345")
        assertEquals(0, f.backend.deletionRequests)
        p.verifyCode(EMAIL, "012345")
        p.deleteAccount("012345")
        assertTrue(f.backend.deletionAttempts.isEmpty())
        p.requestDeletionCode()
        assertTrue(p.state.value.deletionRequested)
        assertTrue(p.state.value.deletionCodeRequested)
        assertFalse(p.state.value.codeRequested)
        assertFalse(p.state.value.canBuy)
        p.deleteAccount("12345")
        assertEquals("invalid_code_request", p.state.value.errorCode)
        f.clock.advance(600_000)
        p.deleteAccount("123456")
        assertEquals("invalid_or_expired_code", p.state.value.errorCode)
        assertTrue(f.backend.deletionAttempts.isEmpty())
        p.requestDeletionCode()
        p.deleteAccount(" 01 2345 ")
        assertEquals(listOf("delete-challenge-2" to "012345"), f.backend.deletionAttempts)
        assertEquals(2, p.state.value.deletionCodeRevision)
    }

    @Test fun confirmedDeletionClearsProfileAndLeaseAndChangesInstallationEvenAcrossRestart() {
        val f = Fixture(); val p = f.owned()
        assertTrue(p.state.value.devices.isNotEmpty())
        p.requestDeletionCode()
        p.deleteAccount("001122")
        p.deleteAccount("001122")
        p.cancelDeletion()
        assertEquals(1, f.backend.deletionAttempts.size)
        assertTrue(p.state.value.busy)
        assertTrue(p.state.value.owned)
        assertFalse(p.state.value.accountDeleted)
        f.backend.heldDeletion!!(Result.success(Unit))
        val state = p.state.value
        assertTrue(state.accountDeleted)
        assertFalse(state.authenticated || state.owned || state.deletionRequested || state.deletionCodeRequested)
        assertTrue(state.email.isEmpty() && state.devices.isEmpty())
        assertNotEquals(DEVICE, state.currentDeviceId)
        assertEquals(PurchaseJournal(ENV, state.currentDeviceId), f.store.record)
        assertFalse(f.repo().state.value.owned)
        assertEquals(0, f.backend.logoutCalls)
        p.requestCode(EMAIL)
        assertFalse(p.state.value.accountDeleted)
    }

    @Test fun codeResendAndVerificationCooldownAreSeparateAndSurviveBackground() {
        val f = Fixture(); val p = f.owned()
        p.onForeground(); p.requestDeletionCode(); p.requestDeletionCode()
        assertEquals(1, f.backend.deletionRequests)
        assertEquals(60L, p.state.value.deletionResendSeconds)
        p.onBackground(); f.clock.advance(20_000); p.onForeground()
        assertEquals(40L, p.state.value.deletionResendSeconds)
        assertEquals(0L, p.state.value.codeResendSeconds)
        p.deleteAccount("012345")
        f.backend.heldDeletion!!(Result.failure(PurchaseBackendFailure(429, "rate_limited", 30)))
        assertEquals(30L, p.state.value.deletionVerifyRetrySeconds)
        p.deleteAccount("012345")
        assertEquals(1, f.backend.deletionAttempts.size)
        f.clock.advance(40_000)
        f.backend.deletionRequestFailure = PurchaseBackendFailure(429, "code_cooldown", 12)
        p.requestDeletionCode()
        assertEquals(12L, p.state.value.deletionResendSeconds)
        assertTrue(p.state.value.deletionCodeRequested)
        p.deleteAccount("123456")
        f.backend.heldDeletion!!(Result.failure(PurchaseBackendFailure(400, "invalid_or_expired_code")))
        assertEquals("invalid_or_expired_code", p.state.value.errorCode)
        assertTrue(p.state.value.authenticated && p.state.value.owned)
        assertFalse(p.state.value.accountDeleted)
        p.cancelDeletion()
        assertFalse(p.state.value.deletionRequested)
        p.requestDeletionCode()
        assertEquals(2, f.backend.deletionRequests)
        assertFalse(p.state.value.deletionCodeRequested)
        assertEquals(12L, p.state.value.deletionResendSeconds)
    }

    @Test fun cancellationInvalidatesLateMailAndRestoresDeviceLimit() {
        val f = Fixture()
        f.backend.paid = true
        f.backend.activationFailure = PurchaseBackendFailure(409, "device_limit_reached")
        val p = f.repo(); p.restore()
        f.backend.holdDeletionRequest = true
        p.requestDeletionCode(); p.cancelDeletion()
        f.backend.heldDeletionRequest!!(Result.success(BackendCodeChallenge("late-deletion-code", 600)))
        assertFalse(p.state.value.deletionRequested || p.state.value.deletionCodeRequested)
        assertEquals(PurchaseStatus.DEVICE_LIMIT, p.state.value.status)
        assertFalse(p.state.value.canBuy)
        p.deleteAccount("123456")
        assertTrue(f.backend.deletionAttempts.isEmpty())
    }

    @Test fun pendingOrderPollingPausesDuringDeletionAndStopsAfterSuccess() {
        val f = Fixture(); val p = f.ready()
        p.onForeground(); p.buy(false)
        assertNotNull(p.state.value.pendingPaymentUrl)
        p.requestDeletionCode()
        assertNull(p.state.value.pendingPaymentUrl)
        p.onBackground(); p.onForeground()
        p.buy(false); p.refresh(); p.restore()
        f.clock.advance(10_000)
        assertEquals(0, f.backend.orderCalls)
        p.deleteAccount("123456")
        f.backend.heldDeletion!!(Result.success(Unit))
        f.clock.advance(60_000)
        assertFalse(p.state.value.unresolved)
        assertEquals(0, f.backend.orderCalls)
        assertEquals(PurchaseJournal(ENV, p.state.value.currentDeviceId), f.store.record)
    }

    @Test fun deletionTimeoutDoesNotReportSuccessAndLateResultCannotClearNewSession() {
        val f = Fixture(); val p = f.owned()
        p.requestDeletionCode(); p.deleteAccount("123456")
        val old = f.backend.heldDeletion!!
        f.clock.advance(25_000)
        assertFalse(p.state.value.accountDeleted)
        assertTrue(p.state.value.authenticated)
        assertEquals("network_timeout", p.state.value.errorCode)
        assertNull(f.store.record.access)
        p.logout()
        p.requestCode("other@example.com"); p.verifyCode("other@example.com", "456789")
        old(Result.success(Unit))
        assertEquals("other@example.com", p.state.value.email)
        assertFalse(p.state.value.accountDeleted || p.state.value.deletionRequested)
        assertTrue(p.state.value.authenticated)
    }

    @Test fun uncertainDeletionIsRecheckedBeforeReturningToAPaidAccount() {
        val f = Fixture(); val p = f.owned()
        p.requestDeletionCode(); p.deleteAccount("123456")
        f.backend.heldDeletion!!(Result.failure(PurchaseBackendFailure(503, "storage_unavailable")))
        assertFalse(p.state.value.accountDeleted || p.state.value.owned)
        p.cancelDeletion()
        assertTrue(p.state.value.owned)
        assertEquals(2, f.backend.profileCalls)
    }

    @Test fun expiredSessionWhileDeletingClearsLocalDataButDoesNotClaimDeletion() {
        val f = Fixture(); val p = f.owned()
        p.requestDeletionCode(); p.deleteAccount("123456")
        f.backend.heldDeletion!!(Result.failure(PurchaseBackendFailure(401, "session_invalid")))
        assertFalse(p.state.value.accountDeleted || p.state.value.authenticated || p.state.value.deletionRequested)
        assertEquals("", p.state.value.email)
        assertTrue(p.state.value.devices.isEmpty())
        assertNull(f.store.record.access)
    }

    @Test fun anonymousForegroundNeverSendsCodeOrStartsPayment() {
        val f = Fixture(false); val p = f.repo()
        p.onForeground(); p.restore(); p.buy(false)
        assertEquals(0, f.backend.requestedCodes); assertEquals(0, f.backend.profileCalls)
        assertTrue(f.backend.createKeys.isEmpty()); assertEquals(PurchaseStatus.LOGIN_REQUIRED, p.state.value.status)
    }

    @Test fun installationIdIsDurableAndEnvironmentChangeCannotCarrySession() {
        val f = Fixture(false); f.store.record = PurchaseJournal(ENV)
        val first = f.repo().state.value.currentDeviceId
        assertTrue(first.length >= 16); assertEquals(first, f.repo().state.value.currentDeviceId)
        f.store.record = f.store.record.copy(session = f.session)
        val production = f.repo("production")
        assertFalse(production.state.value.authenticated)
        assertNotEquals(first, production.state.value.currentDeviceId)
        assertEquals("production", f.store.record.environment)
    }

    @Test fun codeKeepsLeadingZeroAndIncompleteEntryDoesNotSendAnotherEmail() {
        val f = Fixture(false); val p = f.repo()
        p.requestCode(" Buyer@Example.com ")
        p.verifyCode(EMAIL, "01")
        assertEquals("invalid_code_request", p.state.value.errorCode)
        assertTrue(f.backend.verifiedCodes.isEmpty())
        p.verifyCode(EMAIL, " 01 2345 ")
        assertEquals(listOf("012345"), f.backend.verifiedCodes)
        assertEquals(1, f.backend.requestedCodes); assertTrue(p.state.value.authenticated)
        assertFalse(p.state.value.codeRequested); assertFalse(p.state.value.owned)
    }

    @Test fun duplicateOtpTapsDoNotSendSecondEmailOrConsumeCodeTwice() {
        val f = Fixture(false); val p = f.repo(); f.backend.holdCode = true
        p.requestCode(EMAIL); p.requestCode(EMAIL)
        assertEquals(1, f.backend.requestedCodes)
        f.backend.heldCode!!(Result.success(BackendCodeChallenge("challenge-id-123456789", 600)))
        f.backend.holdVerify = true
        p.verifyCode(EMAIL, "012345"); p.verifyCode(EMAIL, "012345")
        assertEquals(listOf("012345"), f.backend.verifiedCodes)
        f.backend.heldVerify!!(Result.success(BackendSession(TOKEN, WEEK_SECONDS)))
        assertTrue(p.state.value.authenticated)
    }

    @Test fun resendCountdownUsesMonotonicTimeAndResumesWithoutRestartingWait() {
        val f = Fixture(false); val p = f.repo(); p.onForeground()
        p.requestCode(EMAIL)
        assertEquals(60L, p.state.value.codeResendSeconds)
        f.clock.advance(15_000)
        assertEquals(45L, p.state.value.codeResendSeconds)
        p.onBackground(); f.clock.advance(20_000)
        p.onForeground()
        assertEquals(25L, p.state.value.codeResendSeconds)
        p.requestCode(EMAIL)
        assertEquals(1, f.backend.requestedCodes)
        assertTrue(p.state.value.codeRequested)
        f.clock.advance(25_000)
        assertEquals(0L, p.state.value.codeResendSeconds)
        assertNull(p.state.value.errorCode)
        p.requestCode(EMAIL)
        assertEquals(2, f.backend.requestedCodes)
        assertEquals(60L, p.state.value.codeResendSeconds)
        assertEquals(2, p.state.value.codeRevision)
    }

    @Test fun failedResendPreservesReceivedCodeAndSendRetryDoesNotBlockVerification() {
        val f = Fixture(false); val p = f.repo(); p.onForeground()
        p.requestCode(EMAIL); f.clock.advance(60_000)
        f.backend.holdCode = true
        p.requestCode(EMAIL)
        assertTrue("Existing code stays visible while resending", p.state.value.codeRequested)
        f.backend.heldCode!!(Result.failure(PurchaseBackendFailure(429, "rate_limited", 7200)))
        assertTrue(p.state.value.codeRequested)
        assertEquals(7200L, p.state.value.codeResendSeconds)
        assertEquals(0L, p.state.value.codeVerifyRetrySeconds)
        p.verifyCode(EMAIL, "012345")
        assertEquals(listOf("012345"), f.backend.verifiedCodes)
        assertTrue(p.state.value.authenticated)
        assertEquals(0L, p.state.value.codeResendSeconds)
    }

    @Test fun incorrectCodeRetainsChallengeAndVerificationRetryHasItsOwnDeadline() {
        val f = Fixture(false); val p = f.repo(); p.onForeground()
        p.requestCode(EMAIL); f.backend.holdVerify = true
        p.verifyCode(EMAIL, "111111")
        f.backend.heldVerify!!(Result.failure(PurchaseBackendFailure(401, "invalid_or_expired_code")))
        assertTrue(p.state.value.codeRequested)
        assertEquals(PurchaseStatus.CODE_SENT, p.state.value.status)
        p.verifyCode(EMAIL, "222222")
        f.backend.heldVerify!!(Result.failure(PurchaseBackendFailure(429, "rate_limited", 90)))
        assertEquals(90L, p.state.value.codeVerifyRetrySeconds)
        assertEquals(60L, p.state.value.codeResendSeconds)
        p.verifyCode(EMAIL, "333333")
        assertEquals(2, f.backend.verifiedCodes.size)
        f.clock.advance(60_000)
        p.requestCode(EMAIL)
        assertEquals(2, f.backend.requestedCodes)
        assertEquals(30L, p.state.value.codeVerifyRetrySeconds)
        p.verifyCode(EMAIL, "333333")
        assertEquals(2, f.backend.verifiedCodes.size)
        f.clock.advance(30_000); f.backend.holdVerify = false
        p.verifyCode(EMAIL, "012345")
        assertTrue(p.state.value.authenticated)
        assertEquals(listOf("111111", "222222", "012345"), f.backend.verifiedCodes)
    }

    @Test fun resendNetworkFailureKeepsChallengeAndDoesNotInventAWaitingTime() {
        val f = Fixture(false); val p = f.repo(); p.onForeground()
        p.requestCode(EMAIL); f.clock.advance(60_000)
        f.backend.holdCode = true; p.requestCode(EMAIL)
        f.backend.heldCode!!(Result.failure(PurchaseBackendFailure(code = "network_error")))
        assertEquals(0L, p.state.value.codeResendSeconds)
        assertTrue(p.state.value.codeRequested)
        p.verifyCode(EMAIL, "012345")
        assertTrue(p.state.value.authenticated)
    }

    @Test fun paidProfileAndBrowserReturnAloneNeverGrantUntilActivatedAccess() {
        val f = Fixture(); f.backend.paid = true; f.backend.holdAccess = true
        val p = f.repo(); p.returnedFromPayment()
        assertFalse(p.state.value.owned); assertEquals(0, f.backend.activateCalls)
        val unbound = f.backend.accessValue()
        f.backend.holdAccess = false
        f.backend.heldAccess!!(Result.success(unbound))
        assertEquals(1, f.backend.activateCalls); assertTrue(p.state.value.owned)
        assertEquals(DEVICE, f.store.record.access?.deviceId)
        assertTrue(p.state.value.devices.any { it.deviceId == DEVICE })
    }

    @Test fun rejectsWrongEnvironmentProductUserDeviceAndExcessiveLease() {
        val transforms: List<(BackendAccess) -> BackendAccess> = listOf(
            { it.copy(environment = "production") }, { it.copy(productId = "other") },
            { it.copy(userId = "other") }, { it.copy(deviceId = "other-device-123456") },
            { it.copy(offlineValidUntilSeconds = it.checkedAtSeconds + WEEK_SECONDS + 1) }
        )
        transforms.forEach { transform ->
            val f = Fixture(); f.backend.paid = true; f.backend.bound = true; f.backend.accessTransform = transform
            val p = f.repo(); p.refresh()
            assertFalse(p.state.value.owned); assertEquals("invalid_response", p.state.value.errorCode)
        }
    }

    @Test fun network429And5xxKeepOnlyPreviouslyVerifiedBoundedLease() {
        listOf(PurchaseBackendFailure(), PurchaseBackendFailure(429, "rate_limited", 60), PurchaseBackendFailure(503, "storage_unavailable")).forEach { failure ->
            val f = Fixture(); val p = f.owned(); val saved = f.store.record.access
            f.backend.profileFailure = failure
            p.refresh(); assertTrue(p.state.value.owned); assertEquals(saved, f.store.record.access)
            f.clock.advance(WEEK_SECONDS * 1000)
            assertFalse(p.state.value.owned)
        }
    }

    @Test fun nonpaidProfileClearsCacheBeforeSubsequentAccessNetworkFailure() {
        val f = Fixture(); val p = f.owned()
        f.backend.paid = false; f.backend.holdAccess = true
        p.refresh()
        assertFalse(p.state.value.owned); assertNull(f.store.record.access)
        assertTrue(p.state.value.busy)
        f.backend.heldAccess!!(Result.failure(PurchaseBackendFailure()))
        assertFalse(f.repo().state.value.owned)
    }

    @Test fun negativeAccessAndDeviceRemovalInvalidateImmediately() {
        val f = Fixture(); val p = f.owned()
        f.backend.accessTransform = { it.copy(active = false, reason = "purchase_required", entitlement = it.entitlement.copy(active = false)) }
        p.refresh(); assertFalse(p.state.value.owned); assertNull(f.store.record.access)
        f.backend.accessTransform = { it }; p.refresh(); assertTrue(p.state.value.owned)
        f.backend.profileFailure = PurchaseBackendFailure(401, "device_removed")
        p.refresh(); assertFalse(p.state.value.owned); assertFalse(p.state.value.authenticated)
        assertEquals(PurchaseStatus.LOGIN_REQUIRED, p.state.value.status)
    }

    @Test fun restartRetainsLeaseButRollbackAndRebootRequireOnlineVerification() {
        val f = Fixture(); f.owned()
        assertTrue(f.repo().state.value.owned)
        f.clock.wallOffsetMs = -60_000
        val rolledBack = f.repo()
        assertFalse(rolledBack.state.value.owned)
        f.clock.wallOffsetMs = 0; f.backend.profileFailure = PurchaseBackendFailure()
        rolledBack.refresh(); assertFalse(rolledBack.state.value.owned)
        f.backend.profileFailure = null; rolledBack.refresh(); assertTrue(rolledBack.state.value.owned)
        f.clock.nowMs = 0
        assertFalse(f.repo().state.value.owned)
    }

    @Test fun refreshUsesSameTokenAndCapsLeaseAtAbsoluteNinetyDayLimit() {
        val f = Fixture()
        f.store.record = f.store.record.copy(session = f.session.copy(expiresAtWallMs = f.clock.wall() + 100_000,
            absoluteExpiresAtWallMs = f.clock.wall() + 120_000))
        f.backend.paid = true; f.backend.bound = true; f.backend.refreshExpiresSeconds = 120
        val p = f.repo(); p.refresh()
        assertEquals(1, f.backend.refreshCalls); assertEquals(TOKEN, f.store.record.session?.accessToken)
        assertEquals(120L, f.store.record.access!!.offlineValidUntilSeconds - f.store.record.access!!.checkedAtSeconds)
        f.clock.advance(120_000); assertFalse(p.state.value.owned)
        f.backend.refreshFailure = PurchaseBackendFailure(401, "session_expired")
        p.refresh(); assertFalse(p.state.value.authenticated)
    }

    @Test fun lostRefreshResponseKeepsTokenAndDoesNotExtendOfflineLease() {
        val f = Fixture(); val p = f.owned(); val lease = f.store.record.access
        f.clock.advance(6 * DAY_MS)
        f.backend.refreshFailure = PurchaseBackendFailure()
        p.refresh()
        assertEquals(TOKEN, f.store.record.session?.accessToken); assertEquals(lease, f.store.record.access)
        assertTrue(p.state.value.owned)
        f.clock.advance(DAY_MS); assertFalse(p.state.value.owned)
    }

    @Test fun deviceLimitAllowsRemovingAnotherDeviceAndActivatingWithoutNewPurchase() {
        val f = Fixture(); f.backend.paid = true
        f.backend.extraDevices = listOf(BackendDevice("other-device-123456", "Old phone", 1))
        f.backend.activationFailure = PurchaseBackendFailure(409, "device_limit_reached")
        val p = f.repo(); p.restore()
        assertEquals(PurchaseStatus.DEVICE_LIMIT, p.state.value.status); assertFalse(p.state.value.owned)
        p.removeDevice("other-device-123456")
        assertTrue(p.state.value.owned); assertTrue(f.backend.createKeys.isEmpty())
        p.removeDevice(DEVICE)
        assertFalse(p.state.value.owned); assertFalse(p.state.value.authenticated)
    }

    @Test fun logoutClearsLocallyDespiteNetworkErrorAndDiscardsOldCallbacks() {
        val f = Fixture(); val p = f.owned()
        f.backend.holdAccess = true; p.refresh(); val stale = f.backend.heldAccess!!
        p.logout(); stale(Result.success(f.backend.accessValue()))
        assertFalse(p.state.value.owned); assertFalse(p.state.value.authenticated)
        assertNull(f.store.record.session); assertNull(f.store.record.access); assertEquals(1, f.backend.logoutCalls)
        assertEquals(DEVICE, f.store.record.installationId)
    }

    @Test fun newAccountAfterLogoutDiscardsInflightOldAccountAccess() {
        val f = Fixture(); val p = f.owned()
        f.backend.holdAccess = true; p.refresh(); val stale = f.backend.heldAccess!!
        p.logout(); p.requestCode("other@example.com")
        stale(Result.success(f.backend.accessValue()))
        assertFalse(p.state.value.owned); assertFalse(p.state.value.authenticated)
        assertEquals("other@example.com", p.state.value.email)
    }

    @Test fun orderIntentIsDurableBeforeNetworkAndRetryUsesSameKeyAcrossRestart() {
        val f = Fixture(); val p = f.ready(); f.backend.createFailure = PurchaseBackendFailure()
        p.buy(false)
        val key = f.store.record.idempotencyKey
        assertNotNull(key); assertEquals(key, f.backend.createKeys.single())
        assertTrue(p.state.value.unresolved); assertFalse(p.state.value.canBuy)
        val next = f.repo(); next.restore()
        assertEquals(listOf(key, key), f.backend.createKeys)
        f.backend.createFailure = null; next.buy(false)
        assertEquals(key, f.backend.createKeys.last()); assertEquals("1234", f.store.record.pendingInvoiceId)
    }

    @Test fun duplicateBuyTapDoesNotCreateSecondInvoiceAndEventIsAcknowledgedOnce() {
        val f = Fixture(); val p = f.ready(); f.backend.holdCreate = true
        p.buy(false); p.buy(false)
        assertEquals(1, f.backend.createKeys.size)
        f.backend.heldCreate!!(Result.success(orderValue()))
        assertFalse(p.state.value.owned); assertNotNull(p.state.value.pendingPaymentUrl)
        p.acknowledgePaymentLaunch(); assertNull(p.state.value.pendingPaymentUrl)
        p.returnedFromPayment(); assertNull(p.state.value.pendingPaymentUrl)
        assertFalse(p.state.value.owned); assertEquals(1, f.backend.createKeys.size)
        p.buy(false); assertNotNull(p.state.value.pendingPaymentUrl)
        assertEquals(1, f.backend.createKeys.size)
    }

    @Test fun pendingPollingUsesBoundedBackoffAndStopsInBackground() {
        val f = Fixture(); val p = f.ready(); p.onForeground(); p.buy(false); p.acknowledgePaymentLaunch()
        f.clock.advance(1999); assertEquals(0, f.backend.orderCalls)
        f.clock.advance(1); assertEquals(1, f.backend.orderCalls)
        f.clock.advance(3999); assertEquals(1, f.backend.orderCalls)
        f.clock.advance(1); assertEquals(2, f.backend.orderCalls)
        f.clock.advance(8000); assertEquals(3, f.backend.orderCalls)
        p.onBackground(); f.clock.advance(120_000)
        assertEquals(3, f.backend.orderCalls)
        p.onForeground(); f.clock.advance(180_000)
        val calls = f.backend.orderCalls
        f.clock.advance(180_000); assertEquals(calls, f.backend.orderCalls)
    }

    @Test fun retryAfterPreventsAggressivePollingAndManualRetry() {
        val f = Fixture(); val p = f.ready(); p.onForeground()
        f.backend.createFailure = PurchaseBackendFailure(429, "rate_limited", 60, "request-123")
        p.buy(false); p.refresh(); p.buy(false)
        assertEquals(1, f.backend.createKeys.size); assertEquals("request-123", p.state.value.requestId)
        f.clock.advance(59_999); assertEquals(1, f.backend.createKeys.size)
        f.clock.advance(1); assertEquals(2, f.backend.createKeys.size)
    }

    @Test fun disabledSalesDoNotBlockRestoringExistingEntitlement() {
        val f = Fixture(); val p = f.ready()
        f.backend.createFailure = PurchaseBackendFailure(503, "payments_disabled")
        p.buy(false); assertFalse(p.state.value.available); assertFalse(p.state.value.unresolved)
        f.backend.paid = true; f.backend.bound = true; p.restore()
        assertTrue(p.state.value.owned)
    }

    @Test fun replayedPaidOrRefundedOrderStillRequiresCurrentAccess() {
        for (status in listOf("paid", "refunded")) {
            val f = Fixture(); val p = f.ready()
            f.backend.nextOrder = orderValue().copy(status = status, paymentUrl = null)
            p.buy(false); assertFalse(p.state.value.owned)
            assertNull(f.store.record.idempotencyKey); assertFalse(p.state.value.unresolved)
        }
        val f = Fixture(); f.store.record = f.store.record.copy(pendingInvoiceId = "1234", idempotencyKey = "old-key-123456789")
        f.backend.nextOrder = orderValue().copy(status = "refunded", paymentUrl = null)
        f.backend.paid = true; f.backend.bound = true
        val p = f.repo(); p.restore(); assertTrue(p.state.value.owned)
    }

    @Test fun failedDurableWritesNeverGrantAccessOrStartNewCheckout() {
        val f = Fixture(); val p = f.ready(); f.store.writable = false
        p.buy(false); assertTrue(f.backend.createKeys.isEmpty()); assertFalse(p.state.value.owned)
        p.restore(); p.buy(false); assertTrue(f.backend.createKeys.isEmpty())
        f.store.writable = true; p.restore()
        assertEquals(f.store.record.idempotencyKey, f.backend.createKeys.single())
        val g = Fixture(); g.backend.paid = true; g.backend.bound = true; g.store.writable = false
        val other = g.repo(); other.restore(); assertFalse(other.state.value.owned)
    }

    @Test fun timeoutInvalidatesLateGrantAndRequiresNewRequest() {
        val f = Fixture(); f.backend.paid = true; f.backend.bound = true; f.backend.holdAccess = true
        val p = f.repo(); p.refresh(); val stale = f.backend.heldAccess!!
        f.clock.advance(25_000); assertEquals(PurchaseStatus.ERROR, p.state.value.status)
        stale(Result.success(f.backend.accessValue())); assertFalse(p.state.value.owned)
        f.backend.holdAccess = false; p.refresh(); assertTrue(p.state.value.owned)
    }

    @Test fun timeoutDuringActivationCannotContinueOldMultiStepGrant() {
        val f = Fixture(); f.backend.paid = true; f.backend.holdActivate = true
        val p = f.repo(); p.restore()
        assertEquals(1, f.backend.activateCalls); assertFalse(p.state.value.owned)
        val stale = f.backend.heldActivate!!
        val requestsBefore = f.backend.profileCalls + f.backend.accessCalls
        f.clock.advance(25_000)
        f.backend.bound = true
        stale(Result.success(BackendActivation(DEVICE, ENV, f.backend.entitlement())))
        assertEquals(requestsBefore, f.backend.profileCalls + f.backend.accessCalls)
        assertFalse(p.state.value.owned)
        p.restore(); assertTrue(p.state.value.owned)
        assertEquals(1, f.backend.activateCalls)
    }

    @Test fun ongoingForegroundChecksOnceAnHourAndBackgroundStopsChecks() {
        val f = Fixture(); val p = f.owned(); p.onForeground()
        val before = f.backend.profileCalls
        f.clock.advance(3_599_999); assertEquals(before, f.backend.profileCalls)
        f.clock.advance(1); assertEquals(before + 1, f.backend.profileCalls)
        p.onBackground(); f.clock.advance(3_600_000); assertEquals(before + 1, f.backend.profileCalls)
    }

    @Test fun disabledBackendCannotReadCacheOrRequestAnything() {
        val f = Fixture(); f.owned(); val p = f.repo(api = null)
        p.onForeground(); p.restore(); p.buy(false); p.requestCode(EMAIL)
        assertFalse(p.state.value.owned); assertFalse(p.state.value.canBuy); assertFalse(p.state.value.canRestore)
    }

    companion object {
        private const val ENV = "test"
        private const val PRODUCT = "no_ads_forever"
        private const val DEVICE = "installation-device-0001"
        private const val USER = "user-123"
        private const val EMAIL = "buyer@example.com"
        private val TOKEN = "t".repeat(43)
        private const val BASE_WALL = 1_800_000_000_000L
        private const val WEEK_SECONDS = 604800L
        private const val DAY_MS = 86400000L
        private fun orderValue() = BackendOrder("1234", "499.00", "RUB", "pending", ENV, BASE_WALL / 1000,
            "https://auth.robokassa.ru/Merchant/Index.aspx?InvId=1234&IsTest=1")
    }
}
