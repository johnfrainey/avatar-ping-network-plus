package com.example.vpn.config

import com.example.data.local.ServerConfigEntity
import com.example.data.local.DnsSettings
import com.example.data.parser.Base64Codec
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLDecoder

/** Converts supported share links into engine-specific configurations. */
object CoreConfig {
    private fun obj(vararg pairs: Pair<String, Any?>) = JSONObject().apply {
        pairs.forEach { (key, value) -> if (value != null) put(key, value) }
    }
    private fun arr(vararg values: Any) = JSONArray().apply { values.forEach { put(it) } }
    private fun decode(s: String) = URLDecoder.decode(s.replace("+", "%2B"), "UTF-8")
    private data class Profile(
        val protocol: String, val host: String, val port: Int, val id: String,
        val password: String = "", val options: Map<String, String> = emptyMap(),
    )
    private fun profile(server: ServerConfigEntity): Profile {
        val raw = server.rawUri.substringBefore('#')
        val scheme = raw.substringBefore("://").lowercase()
        val body = raw.substringAfter("://")
        if (scheme == "vmess") {
            val json = JSONObject(Base64Codec.decodeToStringOrNull(body) ?: error("Invalid configuration"))
            val opts = listOf("net", "type", "host", "path", "tls", "sni", "alpn", "fp", "aid", "scy")
                .associateWith { json.optString(it, "") }
            return Profile(scheme, server.host, server.port, json.getString("id"), options = opts)
        }
        val query = body.substringAfter('?', "").split('&').filter { it.isNotEmpty() }.associate {
            decode(it.substringBefore('=')) to decode(it.substringAfter('=', ""))
        }
        val authority = body.substringBefore('?').removeSuffix("/")
        if (scheme == "ss") {
            require(query["plugin"].isNullOrEmpty()) { "Unsupported transport" }
            val auth = if ('@' in authority) {
                val s = authority.substringBeforeLast('@')
                if (':' in s) decode(s) else Base64Codec.decodeToStringOrNull(s) ?: error("Invalid configuration")
            } else {
                val full = Base64Codec.decodeToStringOrNull(authority) ?: error("Invalid configuration")
                full.substringBeforeLast('@')
            }
            require(':' in auth)
            return Profile(scheme, server.host, server.port, auth.substringBefore(':'), auth.substringAfter(':'), query)
        }
        require(scheme == "vless" || scheme == "trojan")
        require('@' in authority)
        return Profile(scheme, server.host, server.port, decode(authority.substringBeforeLast('@')), options = query)
    }

    private fun validate(p: Profile, xray: Boolean) {
        val o = p.options
        require(p.host.isNotBlank() && p.port in 1..65535 && p.id.isNotBlank())
        require(o["allowInsecure"] !in listOf("1", "true") && o["insecure"] !in listOf("1", "true"))
        val transport = o["type"]?.takeIf { p.protocol != "vmess" } ?: o["net"].orEmpty()
        val supported = listOf("", "tcp", "raw", "ws", "grpc", "httpupgrade") +
            if (xray) listOf("xhttp", "splithttp") else emptyList()
        require(transport in supported) { "Unsupported transport" }
        if (p.protocol == "vmess") require(o["type"].isNullOrEmpty() || o["type"] == "none")
        val security = o["security"] ?: o["tls"].orEmpty()
        require(security in listOf("", "none", "tls", "reality")) { "Unsupported security" }
        if (security == "reality") require(!o["pbk"].isNullOrBlank() && !o["sni"].isNullOrBlank())
        if (p.protocol == "vless" && !xray) require(o["encryption"].isNullOrEmpty() || o["encryption"] == "none")
    }

    private fun tlsName(p: Profile): String = p.options["sni"]?.takeIf { it.isNotBlank() }
        ?: p.options["host"]?.takeIf { DnsSettings.isNumericAddress(p.host) && it.isNotBlank() && !it.contains(',') && !it.contains(':') }
        ?: p.host

    // Resolve the proxy endpoint on Android's underlying network before establishing
    // the VPN. Keep the original share-link hostname for TLS and transport headers.
    fun xray(server: ServerConfigEntity, socksPort: Int, endpoint: String = server.host): String {
        val p = profile(server)
        validate(p, xray = true)
        val o = p.options
        val protocol = if (p.protocol == "ss") "shadowsocks" else p.protocol
        // The pinned Xray-core removed legacy settings.vnext/settings.servers.
        // All four outbound protocols now take a flat settings object.
        val settings = obj("address" to endpoint, "port" to p.port)
        when (p.protocol) {
            "vless" -> {
                settings.put("id", p.id)
                settings.put("encryption", o["encryption"]?.ifBlank { "none" } ?: "none")
                o["flow"]?.takeIf { it.isNotBlank() }?.let { settings.put("flow", it) }
            }
            "vmess" -> {
                // Modern Xray supports AEAD VMess only.
                require(o["aid"].isNullOrBlank() || o["aid"] == "0") { "Unsupported VMess alterId" }
                settings.put("id", p.id)
                settings.put("security", o["scy"]?.ifBlank { "auto" } ?: "auto")
            }
            "trojan" -> settings.put("password", p.id)
            "ss" -> { settings.put("method", p.id); settings.put("password", p.password) }
            else -> error("Unsupported protocol")
        }
        val network = (if (p.protocol == "vmess") o["net"] else o["type"]).orEmpty().ifBlank { "tcp" }
        val security = (o["security"] ?: o["tls"]).orEmpty().ifBlank { if (p.protocol == "trojan") "tls" else "none" }
        val stream = obj("network" to when (network) {
            "tcp" -> "raw"
            "splithttp" -> "xhttp"
            else -> network
        }, "security" to security)
        if (security == "tls") stream.put("tlsSettings", obj(
            "serverName" to tlsName(p),
            "fingerprint" to o["fp"]?.takeIf { it.isNotBlank() },
            "alpn" to o["alpn"]?.takeIf { it.isNotBlank() }?.let { JSONArray(it.split(',')) },
        ))
        if (security == "reality") stream.put("realitySettings", obj(
            "serverName" to o["sni"], "fingerprint" to (o["fp"]?.ifBlank { "chrome" } ?: "chrome"),
            "password" to o["pbk"], "shortId" to o["sid"].orEmpty(), "spiderX" to (o["spx"] ?: "/"),
        ))
        when (network) {
            "ws" -> stream.put("wsSettings", obj(
                "path" to (o["path"]?.ifBlank { "/" } ?: "/"),
                "host" to (o["host"]?.takeIf { it.isNotBlank() } ?: if (endpoint != p.host) tlsName(p) else null),
            ))
            "grpc" -> stream.put("grpcSettings", obj(
                "serviceName" to (o["serviceName"] ?: o["path"].orEmpty()),
                "multiMode" to (o["mode"] == "multi"),
                "authority" to (o["authority"]?.takeIf { it.isNotBlank() } ?: if (endpoint != p.host) tlsName(p) else null),
            ))
            "xhttp", "splithttp" -> stream.put("xhttpSettings", obj(
                "path" to (o["path"]?.ifBlank { "/" } ?: "/"),
                "host" to (o["host"]?.takeIf { it.isNotBlank() } ?: if (endpoint != p.host) tlsName(p) else null),
                "mode" to (o["mode"]?.ifBlank { "auto" } ?: "auto"),
                "extra" to o["extra"]?.takeIf { it.isNotBlank() }?.let { JSONObject(it) },
            ))
            "httpupgrade" -> stream.put("httpupgradeSettings", obj("path" to (o["path"] ?: "/"),
                "host" to (o["host"]?.takeIf { it.isNotBlank() } ?: if (endpoint != p.host) tlsName(p) else null)))
        }
        return obj("log" to obj("loglevel" to "none"),
            "stats" to obj(),
            // Count at the local SOCKS boundary, including the first payload even when
            // the native outbound coalesces it with a buffered protocol header.
            "policy" to obj("system" to obj("statsInboundUplink" to true, "statsInboundDownlink" to true)),
            "inbounds" to arr(obj("tag" to "tun-socks", "listen" to "127.0.0.1", "port" to socksPort, "protocol" to "socks",
                "settings" to obj("auth" to "noauth", "udp" to true, "ip" to "127.0.0.1"))),
            "outbounds" to arr(obj("tag" to "proxy", "protocol" to protocol, "settings" to settings, "streamSettings" to stream))).toString()
    }

    fun sing(server: ServerConfigEntity, endpoint: String = server.host): String {
        val p = profile(server)
        validate(p, xray = false)
        val o = p.options
        val outbound = obj("type" to when (p.protocol) { "ss" -> "shadowsocks"; else -> p.protocol },
            "tag" to "proxy", "server" to endpoint, "server_port" to p.port)
        when (p.protocol) {
            "vless", "vmess" -> outbound.put("uuid", p.id)
            "trojan" -> outbound.put("password", p.id)
            "ss" -> { outbound.put("method", p.id); outbound.put("password", p.password) }
        }
        if (p.protocol == "vmess") {
            outbound.put("alter_id", o["aid"]?.toIntOrNull() ?: 0)
            outbound.put("security", o["scy"]?.ifBlank { "auto" } ?: "auto")
        }
        if (p.protocol == "vless") o["flow"]?.takeIf { it.isNotBlank() }?.let { outbound.put("flow", it) }
        val security = (o["security"] ?: o["tls"]).orEmpty().ifBlank { if (p.protocol == "trojan") "tls" else "none" }
        if (security != "none") {
            val tls = obj("enabled" to true, "server_name" to tlsName(p))
            o["alpn"]?.takeIf { it.isNotBlank() }?.let { tls.put("alpn", JSONArray(it.split(','))) }
            if (security == "reality" || !o["fp"].isNullOrBlank()) tls.put("utls",
                obj("enabled" to true, "fingerprint" to (o["fp"]?.ifBlank { "chrome" } ?: "chrome")))
            if (security == "reality") tls.put("reality", obj("enabled" to true, "public_key" to o["pbk"], "short_id" to o["sid"].orEmpty()))
            outbound.put("tls", tls)
        }
        val network = (if (p.protocol == "vmess") o["net"] else o["type"]).orEmpty().ifBlank { "tcp" }
        if (network in listOf("ws", "grpc", "httpupgrade")) {
            val transport = obj("type" to network)
            when (network) {
                "ws" -> {
                    transport.put("path", o["path"]?.ifBlank { "/" } ?: "/")
                    (o["host"]?.takeIf { it.isNotBlank() } ?: if (endpoint != p.host) tlsName(p) else null)
                        ?.let { transport.put("headers", obj("Host" to it)) }
                }
                "grpc" -> transport.put("service_name", o["serviceName"] ?: o["path"].orEmpty())
                "httpupgrade" -> {
                    transport.put("path", o["path"] ?: "/")
                    (o["host"]?.takeIf { it.isNotBlank() } ?: if (endpoint != p.host) tlsName(p) else null)
                        ?.let { transport.put("host", it) }
                }
            }
            outbound.put("transport", transport)
        }
        return obj("log" to obj("disabled" to true),
            "inbounds" to arr(obj("type" to "tun", "tag" to "tun-in", "address" to arr("10.8.0.2/24", "fd00:8::2/64"),
                "auto_route" to true, "mtu" to 1500)),
            "outbounds" to arr(outbound),
            "route" to obj("auto_detect_interface" to true, "final" to "proxy")).toString()
    }
}
