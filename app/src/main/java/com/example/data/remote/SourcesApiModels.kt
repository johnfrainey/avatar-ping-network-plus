package com.example.data.remote

import com.squareup.moshi.JsonClass
import java.net.URI

@JsonClass(generateAdapter = true)
data class RemoteSourcesManifest(
    val version: Int = 1,
    val sources: List<RemoteSourceItem> = emptyList(),
)

@JsonClass(generateAdapter = true)
data class RemoteSourceItem(
    val name: String = "",
    val url: String = "",
    val enabled: Boolean = true,
)

/**
 * Validates that URLs use HTTPS exclusively and have a valid host component.
 */
object UrlValidator {
    fun isValidHttpsUrl(rawUrl: String): Boolean {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) return false
        return try {
            val uri = URI(trimmed)
            uri.scheme.equals("https", ignoreCase = true) && !uri.host.isNullOrBlank()
        } catch (_: Exception) {
            false
        }
    }
}
