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

class AccountApiException(val status: Int, val errorCode: String) :
    Exception("Account API request failed")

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
        "invalid_email", "invalid_code", "try_later", "mail_unavailable",
        "authentication_required", "panel_unavailable", "provisioning_required",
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
                    throw AccountApiException(response.code, code)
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

    suspend fun configs(token: String): List<String> {
        val array = request("/v1/account/configs", token).getJSONArray("configs")
        if (array.length() > 100) throw AccountApiException(200, "invalid_response")
        return (0 until array.length()).map { i ->
            array.getString(i).also { value ->
                if (value.length > 32768 || !value.startsWith("vless://") || value.contains('\n') || value.contains('\r')) {
                    throw AccountApiException(200, "invalid_response")
                }
            }
        }
    }

    companion object {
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
            // Payments remain disabled until chain verification is integrated.
            return AccountSummary(email, status, grant, total, used, remaining, false)
        }
    }
}
