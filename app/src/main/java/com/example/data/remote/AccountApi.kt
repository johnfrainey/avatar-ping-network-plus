package com.example.data.remote

import com.example.Config
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.concurrent.TimeUnit

data class AccountSummary(
    val email: String,
    val status: String,
    val initialGrant: Long,
    val quota: Long?,
    val used: Long?,
    val remaining: Long?,
    val paymentsEnabled: Boolean,
)

data class AccountSnapshot(val summary: AccountSummary, val configs: List<String>)

data class PaymentInvoice(
    val id: String,
    val asset: String,
    val network: String,
    val destination: String,
    val amount: String,
    val planGib: Int,
    val priceUsd: String,
    val expiresAt: Long,
    val state: String,
)

class AccountApiException(
    val status: Int, val errorCode: String, val activeInvoice: PaymentInvoice? = null,
) : Exception("Account API request failed")

/** The only API origin is the owner's HTTPS backend, never the admin panel. */
class AccountApi {
    private val client = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .callTimeout(50, TimeUnit.SECONDS)
        .retryOnConnectionFailure(false)
        .followRedirects(false)
        .followSslRedirects(false)
        .build()
    private val media = "application/json".toMediaType()
    private val allowedErrors = setOf(
        "invalid_email", "registration_closed", "invalid_code", "try_later", "mail_unavailable",
        "authentication_required", "panel_unavailable", "provisioning_required",
        "invalid_invoice_request", "invoice_already_open", "quote_unavailable", "json_required", "not_found",
    )

    private suspend fun request(path: String, token: String? = null, body: JSONObject? = null): JSONObject =
        withContext(Dispatchers.IO) {
            val builder = Request.Builder()
                .url(Config.ACCOUNT_API_BASE_URL + path)
                .header("Accept", "application/json")
                .header("Cache-Control", "no-store")
            if (token != null) builder.header("Authorization", "Bearer $token")
            if (body == null) builder.get() else builder.post(body.toString().toRequestBody(media))
            client.newCall(builder.build()).execute().use { response ->
                val source = response.body?.source() ?: throw AccountApiException(response.code, "invalid_response")
                if (source.request(1_048_577L)) throw AccountApiException(response.code, "invalid_response")
                val result = try {
                    JSONObject(source.readUtf8())
                } catch (_: Exception) {
                    throw AccountApiException(response.code, "invalid_response")
                }
                if (!response.isSuccessful) {
                    val code = result.optString("error").takeIf { it in allowedErrors } ?: "request_failed"
                    val activeInvoice = if (response.code == 409 && code == "invoice_already_open") {
                        result.optJSONObject("invoice")?.let { parseInvoice(it) }
                    } else null
                    throw AccountApiException(response.code, code, activeInvoice)
                }
                result
            }
        }

    suspend fun requestCode(email: String) {
        val reply = request("/v1/auth/code", body = JSONObject().put("email", email))
        if (reply.optString("status") != "sent") throw AccountApiException(200, "invalid_response")
    }

    suspend fun verify(email: String, code: String): String {
        val reply = request("/v1/auth/verify", body = JSONObject().put("email", email).put("code", code))
        val token = reply.optString("access_token")
        if (!token.matches(Regex("[A-Za-z0-9_-]{43}"))) throw AccountApiException(200, "invalid_response")
        return token
    }

    suspend fun logout(token: String) {
        request("/v1/auth/logout", token, JSONObject())
    }

    suspend fun provision(token: String) {
        val reply = request("/v1/account/provision", token, JSONObject())
        if (reply.optString("status") != "provisioned") throw AccountApiException(200, "invalid_response")
    }

    suspend fun status(token: String): AccountSummary = parseSummary(request("/v1/account", token))

    suspend fun createInvoice(token: String, planGib: Int, asset: String): PaymentInvoice {
        if (planGib !in setOf(50, 100) || asset !in setOf("TRX", "DOGE")) {
            throw AccountApiException(400, "invalid_invoice_request")
        }
        return parseInvoice(request("/v1/payments/invoices", token,
            JSONObject().put("plan_gib", planGib).put("asset", asset)))
    }

    suspend fun invoiceStatus(token: String, invoiceId: String): PaymentInvoice {
        if (!invoiceId.matches(Regex("[0-9a-f]{48}"))) throw AccountApiException(400, "invalid_invoice_request")
        return parseInvoice(request("/v1/payments/invoices/$invoiceId", token))
    }

    suspend fun configs(token: String): List<String> = parseConfigs(request("/v1/account/configs", token))

    suspend fun snapshot(token: String): AccountSnapshot {
        // Only fall back on an older backend that doesn't know the new route.
        try {
            return parseSnapshot(request("/v1/account/snapshot", token))
        } catch (e: AccountApiException) {
            if (e.status != 404) throw e
        }
        val summary = status(token)
        val configs = if (summary.status == "active" && (summary.remaining ?: 0) > 0) configs(token) else emptyList()
        return AccountSnapshot(summary, configs)
    }

    companion object {
        internal fun parseSnapshot(json: JSONObject): AccountSnapshot {
            val summary = parseSummary(json.getJSONObject("summary"))
            val configs = parseConfigs(json)
            if ((summary.status != "active" || (summary.remaining ?: 0) <= 0) && configs.isNotEmpty()) {
                throw AccountApiException(200, "invalid_response")
            }
            return AccountSnapshot(summary, configs)
        }

        private fun parseConfigs(json: JSONObject): List<String> {
            val array = json.getJSONArray("configs")
            if (array.length() > 100) throw AccountApiException(200, "invalid_response")
            return (0 until array.length()).map { i ->
                array.getString(i).also { value ->
                    if (value.length > 32768 || !value.startsWith("vless://") || value.contains('\n') || value.contains('\r')) {
                        throw AccountApiException(200, "invalid_response")
                    }
                }
            }
        }

        internal fun parseSummary(json: JSONObject): AccountSummary {
            fun amount(name: String): Long {
                val value = json.get(name)
                if (value !is Number || value.toLong() < 0 || value.toDouble() != value.toLong().toDouble()) {
                    throw AccountApiException(200, "invalid_response")
                }
                return value.toLong()
            }
            val email = json.getString("email")
            val status = json.getString("status")
            val grant = amount("initial_grant_bytes")
            if (email.isBlank() || email.length > 254 || grant <= 0) throw AccountApiException(200, "invalid_response")
            if (status == "not_provisioned") return AccountSummary(email, status, grant, null, null, null, false)
            if (status !in setOf("active", "disabled")) throw AccountApiException(200, "invalid_response")
            val total = amount("quota_bytes")
            val used = amount("used_bytes")
            val remaining = amount("remaining_bytes")
            if (total <= 0 || remaining != (total - used).coerceAtLeast(0L)) {
                throw AccountApiException(200, "invalid_response")
            }
            val paymentsEnabled = json.optBoolean("payments_enabled", false)
            return AccountSummary(email, status, grant, total, used, remaining, paymentsEnabled)
        }

        internal fun parseInvoice(json: JSONObject): PaymentInvoice {
            val id = json.optString("id")
            val asset = json.optString("asset")
            val network = json.optString("network")
            val destination = json.optString("destination")
            val amount = json.optString("amount")
            val plan = json.optInt("plan_gib", -1)
            val price = json.optString("price_usd")
            val expires = json.optLong("expires_at", 0L)
            val state = json.optString("state")
            val expectedNetwork = if (asset == "TRX") "TRON" else "Dogecoin"
            val expectedPrice = if (plan == 50) "1.00" else "2.00"
            val amountPattern = if (asset == "TRX") Regex("""[0-9]+\.[0-9]{6}""") else Regex("""[0-9]+\.[0-9]{8}""")
            if (!id.matches(Regex("[0-9a-f]{48}")) ||
                asset !in setOf("TRX", "DOGE") ||
                network != expectedNetwork ||
                destination.length !in 25..40 ||
                !amountPattern.matches(amount) ||
                plan !in setOf(50, 100) ||
                price != expectedPrice ||
                expires <= 0L ||
                state !in setOf("awaiting", "verified", "credited", "review", "expired")) {
                throw AccountApiException(200, "invalid_response")
            }
            return PaymentInvoice(id, asset, network, destination, amount, plan, price, expires, state)
        }
    }
}
