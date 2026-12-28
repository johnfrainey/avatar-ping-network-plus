package com.example.data.parser

import com.example.data.local.ServerConfigEntity
import com.example.data.local.VpnProtocol
import com.squareup.moshi.Moshi
import com.squareup.moshi.Types
import java.net.URLDecoder
import java.security.MessageDigest

data class ParsedServerConfig(
    val protocol: VpnProtocol,
    val remark: String,
    val host: String,
    val port: Int,
    val fingerprint: String,
    val location: ResolvedLocation,
    val rawUri: String,
)

/**
 * Parses plain-text or base64-encoded V2Ray/Xray subscriptions supporting:
 * `vmess://`, `vless://`, `trojan://`, and `ss://`.
 *
 * Invalid lines are silently skipped without crashing, and duplicates are removed using a
 * canonical SHA-256 fingerprint.
 */
object SubscriptionParser {
    private val moshi: Moshi = Moshi.Builder().build()
    private val mapAdapter = moshi.adapter<Map<String, Any?>>(
        Types.newParameterizedType(Map::class.java, String::class.java, Any::class.java),
    )

    fun parseSubscription(rawPayload: String): List<ParsedServerConfig> {
        val trimmed = rawPayload.removePrefix("\uFEFF").trim()
        if (trimmed.isEmpty()) return emptyList()

        val decodedText = expandIfBase64(trimmed)
        val seen = HashSet<String>()
        val results = ArrayList<ParsedServerConfig>()

        decodedText.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("#") && !it.startsWith("//") }
            .forEach { line ->
                val parsed = parseSingleLine(line) ?: return@forEach
                if (seen.add(parsed.fingerprint)) {
                    results.add(parsed)
                }
            }

        return results
    }

    fun toEntities(sourceId: Long, parsed: List<ParsedServerConfig>): List<ServerConfigEntity> {
        return parsed.map { item ->
            ServerConfigEntity(
                sourceId = sourceId,
                fingerprint = item.fingerprint,
                protocol = item.protocol.name,
                remark = item.remark,
                host = item.host,
                port = item.port,
                locationCode = item.location.code,
                locationNameEn = item.location.nameEn,
                locationNameFa = item.location.nameFa,
                flagEmoji = item.location.flagEmoji,
                rawUri = item.rawUri,
            )
        }
    }

    private fun expandIfBase64(input: String): String {
        if (containsSupportedScheme(input)) return input
        val decoded = Base64Codec.decodeToStringOrNull(input) ?: return input
        return if (containsSupportedScheme(decoded)) decoded else input
    }

    private fun containsSupportedScheme(text: String): Boolean {
        val lower = text.lowercase()
        return VpnProtocol.entries.any { lower.contains(it.schemePrefix) }
    }

    internal fun parseSingleLine(line: String): ParsedServerConfig? {
        return try {
            val protocol = VpnProtocol.fromScheme(line) ?: return null
            when (protocol) {
                VpnProtocol.VMESS -> parseVmess(line)
                VpnProtocol.VLESS -> parseUriWithUserInfo(line, VpnProtocol.VLESS)
                VpnProtocol.TROJAN -> parseUriWithUserInfo(line, VpnProtocol.TROJAN)
                VpnProtocol.SHADOWSOCKS -> parseShadowsocks(line)
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun parseVmess(line: String): ParsedServerConfig? {
        val encoded = line.substringAfter("://").trim().substringBefore("#")
        if (encoded.isEmpty()) return null
        val jsonText = Base64Codec.decodeToStringOrNull(encoded) ?: return null
        val map = mapAdapter.fromJson(jsonText) ?: return null

        val host = (map["add"] as? String)?.trim()?.trim('[', ']')?.takeIf { isValidHost(it) } ?: return null
        val port = parsePortValue(map["port"]) ?: return null
        val uuid = (map["id"] as? String)?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val remark = ((map["ps"] as? String)?.trim()?.takeIf { it.isNotEmpty() }) ?: "$host:$port"
        val net = (map["net"] as? String)?.trim()?.lowercase().orEmpty()
        val path = (map["path"] as? String)?.trim().orEmpty()
        val sni = (map["sni"] as? String)?.trim().orEmpty()

        val fingerprint = sha256("vmess|${host.lowercase()}|$port|${uuid.lowercase()}|$net|$path|$sni")
        val location = LocationResolver.resolveFromRemark(remark)

        return ParsedServerConfig(
            protocol = VpnProtocol.VMESS,
            remark = remark,
            host = host,
            port = port,
            fingerprint = fingerprint,
            location = location,
            rawUri = line,
        )
    }

    private fun parseUriWithUserInfo(line: String, protocol: VpnProtocol): ParsedServerConfig? {
        val afterScheme = line.substringAfter("://")
        val fragmentIdx = afterScheme.indexOf('#')
        val mainPart = if (fragmentIdx >= 0) afterScheme.substring(0, fragmentIdx) else afterScheme
        val rawRemark = if (fragmentIdx >= 0) afterScheme.substring(fragmentIdx + 1) else ""

        val queryIdx = mainPart.indexOf('?')
        val authorityAndPath = if (queryIdx >= 0) mainPart.substring(0, queryIdx) else mainPart
        val query = if (queryIdx >= 0) mainPart.substring(queryIdx + 1) else ""

        val authority = authorityAndPath.substringBefore('/')
        val atIdx = authority.lastIndexOf('@')
        if (atIdx <= 0 || atIdx >= authority.length - 1) return null

        val userInfo = safeUrlDecode(authority.substring(0, atIdx)).trim()
        if (userInfo.isEmpty()) return null
        val hostPort = splitHostPort(authority.substring(atIdx + 1)) ?: return null

        val decodedRemark = safeUrlDecode(rawRemark).trim().ifEmpty { "${hostPort.first}:${hostPort.second}" }
        val normalizedHost = hostPort.first.lowercase()
        val queryParams = parseQueryParams(query)
        val type = queryParams["type"].orEmpty().lowercase()
        val security = queryParams["security"].orEmpty().lowercase()
        val sni = queryParams["sni"].orEmpty().lowercase()
        val path = queryParams["path"].orEmpty()

        val fingerprint = sha256(
            "${protocol.name.lowercase()}|$normalizedHost|${hostPort.second}|$userInfo|$type|$security|$sni|$path",
        )
        val location = LocationResolver.resolveFromRemark(decodedRemark)

        return ParsedServerConfig(
            protocol = protocol,
            remark = decodedRemark,
            host = hostPort.first,
            port = hostPort.second,
            fingerprint = fingerprint,
            location = location,
            rawUri = line,
        )
    }

    private fun parseShadowsocks(line: String): ParsedServerConfig? {
        val afterScheme = line.substringAfter("://")
        val fragmentIdx = afterScheme.indexOf('#')
        val mainPart = if (fragmentIdx >= 0) afterScheme.substring(0, fragmentIdx) else afterScheme
        val rawRemark = if (fragmentIdx >= 0) afterScheme.substring(fragmentIdx + 1) else ""
        val withoutQuery = mainPart.substringBefore('?').substringBefore('/')

        val parsedHostPortAndAuth: Triple<String, Int, String> = if (withoutQuery.contains('@')) {
            // SIP002: ss://userinfo@host:port
            val atIdx = withoutQuery.lastIndexOf('@')
            val rawUserInfo = withoutQuery.substring(0, atIdx)
            val decodedUserInfo = Base64Codec.decodeToStringOrNull(rawUserInfo) ?: safeUrlDecode(rawUserInfo)
            val hostPort = splitHostPort(withoutQuery.substring(atIdx + 1)) ?: return null
            if (decodedUserInfo.isBlank()) return null
            Triple(hostPort.first, hostPort.second, decodedUserInfo.trim())
        } else {
            // Legacy: ss://base64(method:password@host:port)
            val decoded = Base64Codec.decodeToStringOrNull(withoutQuery) ?: return null
            val atIdx = decoded.lastIndexOf('@')
            if (atIdx <= 0 || atIdx >= decoded.length - 1) return null
            val userInfo = decoded.substring(0, atIdx).trim()
            val hostPort = splitHostPort(decoded.substring(atIdx + 1)) ?: return null
            if (userInfo.isBlank()) return null
            Triple(hostPort.first, hostPort.second, userInfo)
        }

        val (host, port, auth) = parsedHostPortAndAuth
        val decodedRemark = safeUrlDecode(rawRemark).trim().ifEmpty { "$host:$port" }
        val fingerprint = sha256("ss|${host.lowercase()}|$port|$auth")
        val location = LocationResolver.resolveFromRemark(decodedRemark)

        return ParsedServerConfig(
            protocol = VpnProtocol.SHADOWSOCKS,
            remark = decodedRemark,
            host = host,
            port = port,
            fingerprint = fingerprint,
            location = location,
            rawUri = line,
        )
    }

    private fun splitHostPort(rawHostPort: String): Pair<String, Int>? {
        val trimmed = rawHostPort.trim()
        if (trimmed.isEmpty()) return null

        val host: String
        val portString: String
        if (trimmed.startsWith('[')) {
            val closeBracket = trimmed.indexOf(']')
            if (closeBracket <= 1 || closeBracket + 1 >= trimmed.length || trimmed[closeBracket + 1] != ':') {
                return null
            }
            host = trimmed.substring(1, closeBracket).trim()
            portString = trimmed.substring(closeBracket + 2).trim()
        } else {
            val colonIdx = trimmed.lastIndexOf(':')
            if (colonIdx <= 0 || colonIdx >= trimmed.length - 1) return null
            host = trimmed.substring(0, colonIdx).trim()
            portString = trimmed.substring(colonIdx + 1).trim()
        }

        if (!isValidHost(host)) return null
        val port = portString.toIntOrNull() ?: return null
        if (port !in 1..65535) return null
        return host to port
    }

    private fun parsePortValue(value: Any?): Int? {
        val parsed = when (value) {
            is Number -> value.toInt()
            is String -> value.trim().toIntOrNull()
            else -> null
        } ?: return null
        return parsed.takeIf { it in 1..65535 }
    }

    private fun isValidHost(host: String): Boolean {
        if (host.isBlank() || host.length > 253) return false
        if (host.any { it.isWhitespace() || it == '/' || it == '?' || it == '@' }) return false
        return true
    }

    private fun parseQueryParams(query: String): Map<String, String> {
        if (query.isBlank()) return emptyMap()
        val result = LinkedHashMap<String, String>()
        query.split('&').forEach { pair ->
            if (pair.isBlank()) return@forEach
            val idx = pair.indexOf('=')
            val key = if (idx >= 0) pair.substring(0, idx) else pair
            val value = if (idx >= 0) pair.substring(idx + 1) else ""
            result[safeUrlDecode(key).lowercase()] = safeUrlDecode(value)
        }
        return result
    }

    private fun safeUrlDecode(value: String): String {
        if (value.isEmpty()) return value
        return try {
            // Preserve '+' characters that aren't intended as spaces by replacing raw '+' safely
            URLDecoder.decode(value.replace("+", "%2B"), "UTF-8")
        } catch (_: Exception) {
            value
        }
    }

    private fun sha256(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
        val sb = StringBuilder(digest.size * 2)
        for (b in digest) {
            val hex = (b.toInt() and 0xFF).toString(16)
            if (hex.length == 1) sb.append('0')
            sb.append(hex)
        }
        return sb.toString()
    }
}
