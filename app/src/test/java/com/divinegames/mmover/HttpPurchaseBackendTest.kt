package com.divinegames.mmover

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class HttpPurchaseBackendTest {
    private var response = PurchaseHttpResponse(200, "{}")
    private lateinit var sent: PurchaseHttpRequest
    private fun backend(environment: String = "test") = HttpPurchaseBackend(
        BackendPaymentUrls.apiOrigin(environment), environment,
        PurchaseHttpTransport { sent = it; response }, { it() }, { it() })
    private val entitlement = """{"active":false,"environment":"test","product_id":"no_ads_forever"}"""
    private fun paymentUrl(test: String = "1") = "https://auth.robokassa.ru/Merchant/Index.aspx?MerchantLogin=mousemoverru&OutSum=499.00&InvId=123&SignatureValue=abcd&IsTest=$test"

    @Test fun leadingZeroOtpStaysStringAndNeverGoesInUrl() {
        response = PurchaseHttpResponse(200, """{"access_token":"secret","expires_in":604800,"token_type":"Bearer"}""")
        var result: BackendSession? = null
        backend().verifyCode("a@example.com", "challenge", "012345") { result = it.getOrThrow() }
        assertEquals("012345", JSONObject(sent.body!!).get("code"))
        assertEquals("POST", sent.method)
        assertFalse(sent.url.contains("012345"))
        assertNull(sent.token)
        assertEquals("secret", result!!.accessToken)
    }
    @Test fun deletionUsesSessionAndAnExplicitConfirmationWithSeparateChallenge() {
        val api = backend()
        val base = BackendPaymentUrls.apiOrigin("test")
        val challengeId = "delete-challenge-id-1234"
        response = PurchaseHttpResponse(200, """{"challenge_id":"$challengeId","expires_in":600}""")
        api.requestDeletionCode("bearer") { assertEquals(BackendCodeChallenge(challengeId, 600), it.getOrThrow()) }
        assertEquals(PurchaseHttpRequest("$base/v1/account/request-deletion-code", "POST", "bearer", "{}", null), sent)
        response = PurchaseHttpResponse(200, """{"ok":true,"deleted":true,"environment":"test"}""")
        api.deleteAccount("bearer", challengeId, "012345") { it.getOrThrow() }
        assertEquals("$base/v1/account/delete", sent.url)
        assertEquals("POST", sent.method)
        assertEquals("bearer", sent.token)
        val json = JSONObject(sent.body!!)
        assertEquals(3, json.length())
        assertEquals(challengeId, json.get("challenge_id"))
        assertEquals("012345", json.get("code"))
        assertEquals("DELETE_ACCOUNT", json.get("confirmation"))
    }

    @Test fun deletionRejectsIncompleteResponsesAndWrongEnvironment() {
        listOf("""{"ok":true}""", """{"ok":true,"deleted":false,"environment":"test"}""",
            """{"ok":false,"deleted":true,"environment":"test"}""",
            """{"ok":true,"deleted":"true","environment":"test"}""",
            """{"ok":true,"deleted":true,"environment":"production"}""").forEach { body ->
            response = PurchaseHttpResponse(200, body)
            backend().deleteAccount("token", "challenge-id-1234", "123456") {
                assertEquals("invalid_response", (it.exceptionOrNull() as PurchaseBackendFailure).code)
            }
        }
    }

    @Test fun signedUrlWithEncodedReceiptWorksInBothEnvironments() {
        val query = "&Receipt=%257B%2522items%2522%253A%255B%255D%257D"
        assertTrue(BackendPaymentUrls.isAllowed(paymentUrl() + query, "test"))
        assertTrue(BackendPaymentUrls.isAllowed(paymentUrl("0") + query, "production"))
        assertFalse(BackendPaymentUrls.isAllowed(paymentUrl() + query + query, "test"))
    }

    @Test fun nonActivatedAccessAcceptsNullDeviceWithoutGranting() {
        response = PurchaseHttpResponse(200, """{"active":false,"environment":"test","product_id":"no_ads_forever","user_id":"u","device_id":null,"checked_at":100,"offline_valid_until":100,"reason":"purchase_required","entitlement":$entitlement}""")
        backend().access("bearer") { assertFalse(it.getOrThrow().active); assertNull(it.getOrThrow().deviceId) }
        assertEquals("bearer", sent.token)
        assertFalse(sent.url.contains("bearer"))
    }
    @Test fun mismatchedEnvironmentFailsClosed() {
        response = PurchaseHttpResponse(200, """{"user_id":"u","email":"a@example.com","entitlement":$entitlement,"device_limit":3,"devices":[]}""")
        backend("production").profile("token") { assertEquals("invalid_response", (it.exceptionOrNull() as PurchaseBackendFailure).code) }
    }
    @Test fun booleanStringCannotGrantAccess() {
        response = PurchaseHttpResponse(200, """{"user_id":"u","email":"a@example.com","entitlement":${entitlement.replace("false", "\"true\"")},"device_limit":3,"devices":[]}""")
        backend().profile("token") { assertTrue(it.isFailure) }
    }
    @Test fun rateLimitKeepsRetryAfterAndSafeRequestId() {
        response = PurchaseHttpResponse(429, """{"error":"code_cooldown","request_id":"abc123"}""", 45)
        backend().requestCode("a@example.com") {
            val error = it.exceptionOrNull() as PurchaseBackendFailure
            assertEquals(429, error.httpStatus); assertEquals(45L, error.retryAfterSeconds); assertEquals("abc123", error.requestId)
        }
    }
    @Test fun htmlErrorBodyNeverLeaksIntoDiagnostic() {
        response = PurchaseHttpResponse(502, "private upstream payload")
        backend().profile("token") { assertEquals("server_error", it.exceptionOrNull()!!.message) }
    }
    @Test fun paidOrderDoesNotRequireCheckoutUrlAndIdempotencyKeyIsPreserved() {
        response = PurchaseHttpResponse(200, """{"invoice_id":"123","amount":"499.00","currency":"RUB","status":"paid","environment":"test","created_at":100}""")
        backend().createOrder("token", "same-retry-key") { assertEquals("paid", it.getOrThrow().status); assertNull(it.getOrThrow().paymentUrl) }
        assertEquals("same-retry-key", sent.idempotencyKey)
    }
    @Test fun checkoutMustStayInItsEnvironmentAndMerchant() {
        assertTrue(BackendPaymentUrls.isAllowed(paymentUrl(), "test"))
        assertFalse(BackendPaymentUrls.isAllowed(paymentUrl(), "production"))
        assertTrue(BackendPaymentUrls.isAllowed(paymentUrl("0"), "production"))
        for (invalid in listOf(paymentUrl().replace("https:", "http:"), paymentUrl().replace("auth.robokassa.ru", "auth.robokassa.ru.evil.test"),
            paymentUrl()+"&IsTest=0", paymentUrl()+"#fragment", paymentUrl().replace("mousemoverru", "another"), paymentUrl().replace("499.00", "999.00"))) {
            assertFalse(BackendPaymentUrls.isAllowed(invalid, "test"))
        }
    }
    @Test fun unexpectedRedirectIsNotParsedAsSuccess() {
        response = PurchaseHttpResponse(302, "{}")
        backend().profile("token") { assertEquals(302, (it.exceptionOrNull() as PurchaseBackendFailure).httpStatus) }
    }
    @Test fun invoiceCannotInjectAPath() {
        backend().order("token", "../access") { assertEquals("invalid_order", (it.exceptionOrNull() as PurchaseBackendFailure).code) }
    }
    @Test(expected = IllegalArgumentException::class) fun arbitraryApiOriginRejected() {
        HttpPurchaseBackend("https://example.com", "test")
    }
}
