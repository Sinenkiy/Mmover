package com.divinegames.mmover

import android.os.Handler
import android.os.Looper
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URLDecoder
import java.util.concurrent.Executors
import org.json.JSONObject

/** Fixed-origin HTTPS only. Redirects cannot forward the bearer token to another host. */
internal class HttpPurchaseBackend(
    private val baseUrl: String,
    private val environment: String,
    private val transport: PurchaseHttpTransport = UrlConnectionPurchaseTransport,
    private val dispatch: ((() -> Unit) -> Unit) = { action -> executor.execute(action) },
    private val deliver: ((() -> Unit) -> Unit) = { action -> Handler(Looper.getMainLooper()).post(action) }
) : PurchaseBackend {
    init { require(BackendPaymentUrls.apiOrigin(environment) == baseUrl) }

    private fun <T> request(method: String, path: String, token: String? = null,
                            body: JSONObject? = null, key: String? = null,
                            parser: (JSONObject) -> T, callback: (Result<T>) -> Unit) {
        dispatch {
            val result = try {
                val response = transport.execute(PurchaseHttpRequest(baseUrl + path, method, token, body?.toString(), key))
                val json = runCatching { JSONObject(response.body) }.getOrNull()
                if (response.status != 200) {
                    val code = json?.optString("error")?.takeIf { it.matches(Regex("[a-z0-9_]{1,80}")) }
                        ?: if (response.status == 404) "backend_update_required" else "server_error"
                    throw PurchaseBackendFailure(response.status, code, response.retryAfterSeconds,
                        json?.optString("request_id")?.takeIf { it.matches(Regex("[a-zA-Z0-9_-]{1,80}")) })
                }
                if (json == null) throw PurchaseBackendFailure(code = "invalid_response")
                Result.success(parser(json))
            } catch (failure: PurchaseBackendFailure) {
                Result.failure(failure)
            } catch (_: org.json.JSONException) {
                Result.failure(PurchaseBackendFailure(code = "invalid_response"))
            } catch (_: IllegalArgumentException) {
                Result.failure(PurchaseBackendFailure(code = "invalid_response"))
            } catch (_: Exception) {
                Result.failure(PurchaseBackendFailure(code = "network_error"))
            }
            deliver { callback(result) }
        }
    }

    override fun requestCode(email: String, callback: (Result<BackendCodeChallenge>) -> Unit) =
        request("POST", "/v1/auth/request-code", body = JSONObject().put("email", email),
            parser = { BackendCodeChallenge(it.requiredString("challenge_id"), it.requiredLong("expires_in")) }, callback = callback)
    override fun verifyCode(email: String, challengeId: String, code: String, callback: (Result<BackendSession>) -> Unit) =
        request("POST", "/v1/auth/verify-code", body = JSONObject().put("email", email).put("challenge_id", challengeId).put("code", code),
            parser = { session(it, false) }, callback = callback)
    override fun refreshSession(token: String, callback: (Result<BackendSession>) -> Unit) =
        request("POST", "/v1/auth/refresh", token, JSONObject(), parser = { session(it, true) }, callback = callback)
    override fun logout(token: String, callback: (Result<Unit>) -> Unit) =
        request("POST", "/v1/auth/logout", token, JSONObject(), parser = ::ok, callback = callback)
    override fun requestDeletionCode(token: String, callback: (Result<BackendCodeChallenge>) -> Unit) =
        request("POST", "/v1/account/request-deletion-code", token, JSONObject(), parser = {
            BackendCodeChallenge(it.requiredString("challenge_id"), it.requiredLong("expires_in"))
        }, callback = callback)
    override fun deleteAccount(token: String, challengeId: String, code: String, callback: (Result<Unit>) -> Unit) =
        request("POST", "/v1/account/delete", token,
            JSONObject().put("challenge_id", challengeId).put("code", code).put("confirmation", "DELETE_ACCOUNT"),
            parser = {
                checkEnvironment(it)
                ok(it)
                require(it.requiredBoolean("deleted"))
            }, callback = callback)
    override fun profile(token: String, callback: (Result<BackendProfile>) -> Unit) =
        request("GET", "/v1/me", token, parser = { json ->
            val devices = json.getJSONArray("devices")
            require(devices.length() <= 100)
            BackendProfile(json.requiredString("user_id"), json.requiredString("email"), entitlement(json.getJSONObject("entitlement")),
                json.requiredLong("device_limit").also { require(it in 1..100) }.toInt(),
                List(devices.length()) { i -> devices.getJSONObject(i).let {
                    BackendDevice(it.requiredString("device_id"), it.requiredString("label"), it.requiredLong("added_at"))
                } })
        }, callback = callback)
    override fun access(token: String, callback: (Result<BackendAccess>) -> Unit) =
        request("GET", "/v1/access", token, parser = {
            checkEnvironment(it)
            BackendAccess(it.requiredBoolean("active"), it.requiredString("environment"), it.requiredString("product_id"),
                it.requiredString("user_id"), it.optionalString("device_id"), it.requiredLong("checked_at"),
                it.requiredLong("offline_valid_until"), it.requiredString("reason"), entitlement(it.getJSONObject("entitlement")))
        }, callback = callback)
    override fun activate(token: String, deviceId: String, label: String, callback: (Result<BackendActivation>) -> Unit) =
        request("POST", "/v1/devices/activate", token, JSONObject().put("device_id", deviceId).put("label", label), parser = {
            checkEnvironment(it)
            BackendActivation(it.requiredString("device_id"), it.requiredString("environment"), entitlement(it.getJSONObject("entitlement")))
        }, callback = callback)
    override fun removeDevice(token: String, deviceId: String, callback: (Result<Unit>) -> Unit) =
        request("POST", "/v1/devices/remove", token, JSONObject().put("device_id", deviceId), parser = ::ok, callback = callback)
    override fun createOrder(token: String, idempotencyKey: String, callback: (Result<BackendOrder>) -> Unit) =
        request("POST", "/v1/orders", token, JSONObject(), idempotencyKey, ::parseOrder, callback)
    override fun order(token: String, invoiceId: String, callback: (Result<BackendOrder>) -> Unit) {
        if (!invoiceId.matches(Regex("[0-9]{1,20}"))) { callback(Result.failure(PurchaseBackendFailure(code = "invalid_order"))); return }
        request("GET", "/v1/orders/$invoiceId", token, parser = ::parseOrder, callback = callback)
    }

    private fun session(json: JSONObject, checkEnv: Boolean): BackendSession {
        if (checkEnv) checkEnvironment(json)
        return BackendSession(json.requiredString("access_token"), json.requiredLong("expires_in"),
            json.optionalString("environment"), json.requiredString("token_type"))
    }
    private fun entitlement(json: JSONObject): BackendEntitlement {
        checkEnvironment(json)
        require(json.requiredString("product_id") == "no_ads_forever")
        return BackendEntitlement(json.requiredBoolean("active"), json.requiredString("environment"), json.requiredString("product_id"),
            json.optionalString("invoice_id"), if (json.has("purchased_at")) json.requiredLong("purchased_at") else null)
    }
    private fun parseOrder(json: JSONObject): BackendOrder {
        checkEnvironment(json)
        val url = json.optionalString("payment_url")
        require(url == null || BackendPaymentUrls.isAllowed(url, environment))
        require(json.requiredString("amount") == "499.00" && json.requiredString("currency") == "RUB")
        require(json.requiredString("status") in setOf("pending", "paid", "refunded"))
        return BackendOrder(json.requiredString("invoice_id"), json.requiredString("amount"), json.requiredString("currency"),
            json.requiredString("status"), json.requiredString("environment"), json.requiredLong("created_at"), url)
    }
    private fun checkEnvironment(json: JSONObject) { require(json.requiredString("environment") == environment) }
    private fun ok(json: JSONObject) { require(json.requiredBoolean("ok")) }

    companion object {
        private val executor = Executors.newFixedThreadPool(2) { task -> Thread(task, "purchase-network").apply { isDaemon = true } }
    }
}

internal data class PurchaseHttpRequest(val url: String, val method: String, val token: String?, val body: String?, val idempotencyKey: String?)
internal data class PurchaseHttpResponse(val status: Int, val body: String, val retryAfterSeconds: Long? = null)
internal fun interface PurchaseHttpTransport { fun execute(request: PurchaseHttpRequest): PurchaseHttpResponse }

internal object UrlConnectionPurchaseTransport : PurchaseHttpTransport {
    override fun execute(request: PurchaseHttpRequest): PurchaseHttpResponse {
        require(URI(request.url).scheme == "https")
        val connection = URI(request.url).toURL().openConnection() as HttpURLConnection
        try {
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 12_000
            connection.readTimeout = 20_000
            connection.useCaches = false
            connection.requestMethod = request.method
            connection.setRequestProperty("Accept", "application/json")
            request.token?.let { connection.setRequestProperty("Authorization", "Bearer $it") }
            request.idempotencyKey?.let { connection.setRequestProperty("Idempotency-Key", it) }
            request.body?.let {
                val bytes = it.toByteArray(Charsets.UTF_8)
                require(bytes.size <= 16_384)
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                connection.setFixedLengthStreamingMode(bytes.size)
                connection.outputStream.use { output -> output.write(bytes) }
            }
            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val output = ByteArrayOutputStream()
            stream?.use { input ->
                val buffer = ByteArray(4096)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    if (output.size() + count > 65_536) throw PurchaseBackendFailure(code = "invalid_response")
                    output.write(buffer, 0, count)
                }
            }
            return PurchaseHttpResponse(status, output.toString("UTF-8"), connection.getHeaderField("Retry-After")?.toLongOrNull()?.coerceIn(0, 86_400))
        } finally { connection.disconnect() }
    }
}

internal object BackendPaymentUrls {
    fun apiOrigin(environment: String): String = when (environment) {
        "test" -> "https://d5dhotmgfie38k7tghpd.i99u1wfk.apigw.yandexcloud.net"
        "production" -> "https://d5d4ejbkj6e875c09721.nm0huug4.apigw.yandexcloud.net"
        else -> throw IllegalArgumentException("Unknown purchase environment")
    }
    fun isAllowed(url: String, environment: String): Boolean = runCatching {
        val uri = URI(url)
        require(uri.scheme == "https" && uri.host == "auth.robokassa.ru" && uri.port == -1 && uri.userInfo == null && uri.fragment == null)
        require(uri.path == "/Merchant/Index.aspx" && environment in setOf("test", "production"))
        val pairs = uri.rawQuery.orEmpty().split('&').map { item ->
            val pair = item.split('=', limit = 2)
            require(pair.size == 2)
            URLDecoder.decode(pair[0], "UTF-8") to URLDecoder.decode(pair[1], "UTF-8")
        }
        require(pairs.map { it.first.lowercase(java.util.Locale.ROOT) }.distinct().size == pairs.size)
        val params = pairs.toMap()
        require(params["IsTest"] == if (environment == "test") "1" else "0")
        require(params["MerchantLogin"] == "mousemoverru" && params["OutSum"] == "499.00")
        require(params["InvId"]?.matches(Regex("[0-9]{1,20}")) == true && !params["SignatureValue"].isNullOrBlank())
        true
    }.getOrDefault(false)
}

private fun JSONObject.requiredString(key: String) = (get(key) as? String)?.takeIf { it.isNotBlank() && it.length <= 16_384 }
    ?: throw IllegalArgumentException("Invalid response")
private fun JSONObject.optionalString(key: String): String? = if (!has(key) || isNull(key)) null else requiredString(key)
private fun JSONObject.requiredBoolean(key: String) = get(key) as? Boolean ?: throw IllegalArgumentException("Invalid response")
private fun JSONObject.requiredLong(key: String): Long = when (val value = get(key)) {
    is Int -> value.toLong()
    is Long -> value
    else -> throw IllegalArgumentException("Invalid response")
}
