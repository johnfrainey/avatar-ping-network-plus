package com.example.data.remote

import com.example.Config
import com.squareup.moshi.Moshi
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

sealed interface FetchResult<out T> {
    data class Success<T>(val data: T) : FetchResult<T>
    data class Failure(val errorCode: FetchErrorCode, val detail: String) : FetchResult<Nothing>
}

enum class FetchErrorCode {
    EMPTY_URL,
    INSECURE_URL,
    NETWORK_ERROR,
    HTTP_ERROR,
    PAYLOAD_TOO_LARGE,
    INVALID_JSON,
    EMPTY_RESPONSE,
}

/**
 * HTTPS-only subscription & manifest fetcher.
 * Intentionally does NOT install any HTTP logging interceptor so subscription links, configs,
 * or user traffic metadata are never logged.
 */
class SubscriptionFetcher {
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(Config.NETWORK_CONNECT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .readTimeout(Config.NETWORK_READ_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .callTimeout(Config.NETWORK_CONNECT_TIMEOUT_SECONDS + Config.NETWORK_READ_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .followSslRedirects(false)
        .followRedirects(true)
        .build()

    private val manifestAdapter = Moshi.Builder().build().adapter(RemoteSourcesManifest::class.java)

    suspend fun fetchSourcesManifest(sourcesUrl: String): FetchResult<RemoteSourcesManifest> {
        val raw = fetchHttpsText(sourcesUrl)
        return when (raw) {
            is FetchResult.Failure -> raw
            is FetchResult.Success -> {
                try {
                    // A direct subscription endpoint is also accepted as a single remote source.
                    // Reject unrecognized text so an HTML error page cannot remove cached sources.
                    val payload = raw.data.trim()
                    val decoded = com.example.data.parser.Base64Codec.decodeToStringOrNull(payload).orEmpty()
                    val hasConfigs = listOf(payload, decoded).any { text ->
                        text.lineSequence().any { line ->
                            com.example.data.local.VpnProtocol.fromScheme(line.trim()) != null
                        }
                    }
                    val manifest = if (hasConfigs) {
                        RemoteSourcesManifest(1, listOf(RemoteSourceItem("Main", sourcesUrl, true)))
                    } else manifestAdapter.fromJson(payload)
                    if (manifest == null || manifest.version != Config.SUPPORTED_SCHEMA_VERSION ||
                        manifest.sources.any { !UrlValidator.isValidHttpsUrl(it.url) }) {
                        FetchResult.Failure(FetchErrorCode.INVALID_JSON, "Invalid manifest")
                    } else {
                        FetchResult.Success(manifest)
                    }
                } catch (_: Exception) {
                    FetchResult.Failure(FetchErrorCode.INVALID_JSON, "Invalid JSON format")
                }
            }
        }
    }

    suspend fun fetchHttpsText(url: String): FetchResult<String> = withContext(Dispatchers.IO) {
        val trimmed = url.trim()
        if (trimmed.isEmpty()) {
            return@withContext FetchResult.Failure(FetchErrorCode.EMPTY_URL, "URL is empty")
        }
        if (!UrlValidator.isValidHttpsUrl(trimmed)) {
            return@withContext FetchResult.Failure(FetchErrorCode.INSECURE_URL, "Only HTTPS URLs are allowed")
        }

        val request = try {
            Request.Builder()
                .url(trimmed)
                .get()
                .header("Accept", "application/json, text/plain, */*")
                .build()
        } catch (_: IllegalArgumentException) {
            return@withContext FetchResult.Failure(FetchErrorCode.INSECURE_URL, "Malformed URL")
        }

        try {
            client.newCall(request).execute().use { response ->
                // Verify final destination after redirects remained HTTPS
                if (!response.request.url.isHttps) {
                    return@withContext FetchResult.Failure(
                        FetchErrorCode.INSECURE_URL,
                        "Redirect to non-HTTPS URL blocked",
                    )
                }
                if (!response.isSuccessful) {
                    return@withContext FetchResult.Failure(
                        FetchErrorCode.HTTP_ERROR,
                        "HTTP ${response.code}",
                    )
                }
                val body = response.body
                    ?: return@withContext FetchResult.Failure(FetchErrorCode.EMPTY_RESPONSE, "Empty body")

                val contentLength = body.contentLength()
                if (contentLength > Config.NETWORK_MAX_RESPONSE_BYTES) {
                    return@withContext FetchResult.Failure(
                        FetchErrorCode.PAYLOAD_TOO_LARGE,
                        "Response exceeds limit",
                    )
                }

                val text = readBoundedUtf8(body.byteStream(), Config.NETWORK_MAX_RESPONSE_BYTES)
                    ?: return@withContext FetchResult.Failure(
                        FetchErrorCode.PAYLOAD_TOO_LARGE,
                        "Response exceeds limit",
                    )
                if (text.isBlank()) {
                    return@withContext FetchResult.Failure(FetchErrorCode.EMPTY_RESPONSE, "Empty content")
                }
                FetchResult.Success(text)
            }
        } catch (e: IOException) {
            FetchResult.Failure(
                FetchErrorCode.NETWORK_ERROR,
                e.javaClass.simpleName,
            )
        } catch (_: Exception) {
            FetchResult.Failure(FetchErrorCode.NETWORK_ERROR, "Request failed")
        }
    }

    private fun readBoundedUtf8(stream: java.io.InputStream, maxBytes: Long): String? {
        val output = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        var total = 0L
        while (true) {
            val read = stream.read(buffer)
            if (read == -1) break
            total += read
            if (total > maxBytes) return null
            output.write(buffer, 0, read)
        }
        return output.toString(Charsets.UTF_8.name())
    }
}
