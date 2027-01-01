package com.example.data.remote

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.example.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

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

class PaymentApiException(val code: String, val httpStatus: Int) :
    Exception("Payment API request failed: $code")

/** Small HTTPS-only client. No provider credentials or panel secrets are shipped in the APK. */
class PaymentClient(context: Context) {
    private val appContext = context.applicationContext
    private val tokenStore = SessionTokenStore(appContext)
    private val baseUrl = BuildConfig.API_URL.trimEnd('/')

    init {
        require(baseUrl.startsWith("https://")) { "Payment API must use HTTPS" }
    }

    suspend fun requestCode(email: String) = withContext(Dispatchers.IO) {
        post("/v1/auth/code", JSONObject().put("email", email.trim()))
    }

    suspend fun verify(email: String, code: String) = withContext(Dispatchers.IO) {
        val result = post("/v1/auth/verify", JSONObject()
            .put("email", email.trim()).put("code", code.trim()))
        val token = result.optString("access_token")
        require(token.length == 43) { "Invalid session response" }
        tokenStore.save(token)
        post("/v1/account/provision", JSONObject(), authenticated = true)
        token
    }

    suspend fun account() = withContext(Dispatchers.IO) {
        request("GET", "/v1/account", authenticated = true)
    }

    suspend fun createInvoice(planGib: Int, asset: String) = withContext(Dispatchers.IO) {
        val json = post("/v1/payments/invoices", JSONObject()
            .put("plan_gib", planGib).put("asset", asset), authenticated = true)
        json.toInvoice()
    }

    suspend fun invoiceStatus(id: String) = withContext(Dispatchers.IO) {
        require(id.matches(Regex("[0-9a-f]{48}"))) { "Invalid invoice ID" }
        request("GET", "/v1/payments/invoices/$id", authenticated = true).toInvoice()
    }

    suspend fun logout() = withContext(Dispatchers.IO) {
        try {
            request("POST", "/v1/auth/logout", JSONObject(), authenticated = true)
        } finally {
            tokenStore.clear()
        }
    }

    fun hasSession(): Boolean = tokenStore.read() != null

    private fun post(path: String, body: JSONObject, authenticated: Boolean = false) =
        request("POST", path, body, authenticated)

    private fun request(
        method: String,
        path: String,
        body: JSONObject? = null,
        authenticated: Boolean = false,
    ): JSONObject {
        val connection = (URL(baseUrl + path).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 10_000
            readTimeout = 15_000
            useCaches = false
            setRequestProperty("Accept", "application/json")
            setRequestProperty("Cache-Control", "no-store")
            if (body != null) {
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
            }
            if (authenticated) {
                val token = tokenStore.read() ?: throw PaymentApiException("authentication_required", 401)
                setRequestProperty("Authorization", "Bearer $token")
            }
        }
        try {
            if (body != null) connection.outputStream.use {
                it.write(body.toString().toByteArray(Charsets.UTF_8))
            }
            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            val json = runCatching { JSONObject(text) }.getOrElse { JSONObject() }
            if (status !in 200..299) {
                throw PaymentApiException(json.optString("error", "http_$status"), status)
            }
            return json
        } finally {
            connection.disconnect()
        }
    }

    private fun JSONObject.toInvoice() = PaymentInvoice(
        id = getString("id"),
        asset = getString("asset"),
        network = getString("network"),
        destination = getString("destination"),
        amount = getString("amount"),
        planGib = getInt("plan_gib"),
        priceUsd = getString("price_usd"),
        expiresAt = getLong("expires_at"),
        state = getString("state"),
    )
}

/** Session token encrypted with a non-exportable Android Keystore AES-GCM key. */
private class SessionTokenStore(context: Context) {
    private val prefs = context.getSharedPreferences("avatar_ping_payment_session", Context.MODE_PRIVATE)
    private val alias = "avatar_ping_payment_session_v1"

    @Synchronized fun save(token: String) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val encrypted = cipher.doFinal(token.toByteArray(Charsets.UTF_8))
        val packed = cipher.iv + encrypted
        prefs.edit().putString("token", Base64.encodeToString(packed, Base64.NO_WRAP)).apply()
    }

    @Synchronized fun read(): String? {
        val packed = prefs.getString("token", null) ?: return null
        return try {
            val bytes = Base64.decode(packed, Base64.NO_WRAP)
            require(bytes.size > 12)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes.copyOfRange(0, 12)))
            String(cipher.doFinal(bytes.copyOfRange(12, bytes.size)), Charsets.UTF_8)
        } catch (_: Exception) {
            clear()
            null
        }
    }

    @Synchronized fun clear() {
        prefs.edit().remove("token").apply()
    }

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(alias, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(KeyGenParameterSpec.Builder(
            alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        ).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setRandomizedEncryptionRequired(true)
            .build())
        return generator.generateKey()
    }
}
