package com.example

/**
 * Single centralized configuration for Avatar Ping Free VPN.
 *
 * The app owner controls remote subscription sources by hosting a JSON document at [SOURCES_URL]
 * matching:
 * ```json
 * {
 *   "version": 1,
 *   "sources": [
 *     { "name": "Main", "url": "https://example.com/sub.txt", "enabled": true }
 *   ]
 * }
 * ```
 * Only HTTPS URLs are accepted. Leave [SOURCES_URL] empty or pointing to a placeholder URL to run
 * strictly with cached and user-added local sources without crashing.
 */
object Config {
    // Set to your HTTPS manifest URL, for example https://example.com/sources.json.
    // An empty value keeps local sources usable without a remote manifest.
    val SOURCES_URL: String = BuildConfig.SOURCES_URL
    val ACCOUNT_MODE: Boolean = BuildConfig.ACCOUNT_MODE
    const val ACCOUNT_API_BASE_URL = "https://api.avatar-ping.com"

    const val NETWORK_CONNECT_TIMEOUT_SECONDS: Long = 10L
    const val NETWORK_READ_TIMEOUT_SECONDS: Long = 15L
    const val NETWORK_MAX_RESPONSE_BYTES: Long = 4L * 1024L * 1024L

    const val TCP_PING_TIMEOUT_MS: Int = 2500
    const val TCP_PING_MAX_CONCURRENCY: Int = 12
    const val TCP_PING_UNREACHABLE_MS: Int = -1

    val APP_VERSION_NAME: String = BuildConfig.VERSION_NAME
    const val SUPPORTED_SCHEMA_VERSION: Int = 1
}
