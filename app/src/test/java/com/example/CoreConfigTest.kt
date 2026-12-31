package com.example

import com.example.data.local.ServerConfigEntity
import com.example.vpn.config.CoreConfig
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.Base64

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class CoreConfigTest {
    private val id = "aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee"
    private val host = "example.test"

    private fun server(uri: String, protocol: String) = ServerConfigEntity(
        sourceId = 1, fingerprint = "fixture", protocol = protocol, remark = "Fixture",
        host = host, port = 443, locationCode = "UNKNOWN",
        locationNameEn = "Unknown", locationNameFa = "نامشخص", flagEmoji = "",
        rawUri = uri,
    )

    private fun fixture(name: String, server: ServerConfigEntity): JSONObject {
        val json = CoreConfig.xray(server, 10808)
        // CI feeds the actual Android-generated JSON (synthetic credentials only)
        // into the pinned native Xray loader. Local unit tests need no native library.
        System.getenv("XRAY_CONFIG_TEST_DIR")?.takeIf { it.isNotBlank() }?.let {
            val directory = File(it).apply { mkdirs() }
            File(directory, "$name.json").writeText(json)
        }
        val outbound = JSONObject(json).getJSONArray("outbounds").getJSONObject(0)
        val settings = outbound.getJSONObject("settings")
        assertEquals(host, settings.getString("address"))
        assertEquals(443, settings.getInt("port"))
        assertFalse(settings.has("vnext"))
        assertFalse(settings.has("servers"))
        return outbound
    }

    @Test
    fun modernXrayVlessAndReality() {
        val plain = fixture("vless", server("vless://$id@$host:443?type=tcp&encryption=none", "VLESS"))
        assertEquals(id, plain.getJSONObject("settings").getString("id"))
        assertEquals("none", plain.getJSONObject("settings").getString("encryption"))
        val key = Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(32) { (it + 1).toByte() })
        val reality = fixture("vless-reality", server(
            "vless://$id@$host:443?type=tcp&security=reality&sni=example.test&fp=chrome&pbk=$key&sid=1234&flow=xtls-rprx-vision",
            "VLESS",
        ))
        assertEquals("xtls-rprx-vision", reality.getJSONObject("settings").getString("flow"))
        assertEquals(key, reality.getJSONObject("streamSettings").getJSONObject("realitySettings").getString("password"))
    }

    @Test
    fun modernXrayVmessTrojanAndShadowsocks() {
        val vmess = """{"v":"2","ps":"fixture","add":"example.test","port":"443","id":"$id","aid":"0","net":"ws","host":"example.test","path":"/ws","tls":"tls"}"""
        val encoded = Base64.getEncoder().encodeToString(vmess.toByteArray(Charsets.UTF_8))
        val vmessOut = fixture("vmess", server("vmess://$encoded", "VMESS"))
        assertEquals(id, vmessOut.getJSONObject("settings").getString("id"))
        assertEquals("auto", vmessOut.getJSONObject("settings").getString("security"))
        val trojan = fixture("trojan", server("trojan://fixture-password@$host:443?sni=example.test", "TROJAN"))
        assertEquals("fixture-password", trojan.getJSONObject("settings").getString("password"))
        val ss = fixture("shadowsocks", server("ss://aes-256-gcm:fixture-password@$host:443", "SHADOWSOCKS"))
        assertEquals("shadowsocks", ss.getString("protocol"))
        assertEquals("aes-256-gcm", ss.getJSONObject("settings").getString("method"))
    }

    @Test
    fun xhttpSupportedByXrayAndRejectedBySing() {
        val profile = server("vless://$id@$host:443?type=xhttp&security=tls&sni=example.test&host=example.test&path=%2Fbridge&mode=auto", "VLESS")
        val stream = fixture("vless-xhttp", profile).getJSONObject("streamSettings")
        assertEquals("xhttp", stream.getString("network"))
        val xhttp = stream.getJSONObject("xhttpSettings")
        assertEquals("/bridge", xhttp.getString("path"))
        assertEquals("auto", xhttp.getString("mode"))
        assertTrue(runCatching { CoreConfig.sing(profile) }.isFailure)
    }

    @Test
    fun singVlessKeepsItsOwnSchema() {
        val profile = server("vless://$id@$host:443?type=ws&security=tls&path=%2Fws", "VLESS")
        val outbound = JSONObject(CoreConfig.sing(profile)).getJSONArray("outbounds").getJSONObject(0)
        assertEquals(id, outbound.getString("uuid"))
        assertEquals(host, outbound.getString("server"))
        assertEquals(443, outbound.getInt("server_port"))
        assertEquals("/ws", outbound.getJSONObject("transport").getString("path"))
    }

    @Test
    fun underlyingEndpointResolutionPreservesTlsAndWebSocketHostname() {
        val profile = server("vless://$id@$host:443?type=ws&security=tls&path=%2Fws", "VLESS")
        val address = "192.0.2.42"
        val xrayJson = JSONObject(CoreConfig.xray(profile, 10808, address))
        val xrayOut = xrayJson.getJSONArray("outbounds").getJSONObject(0)
        assertEquals(address, xrayOut.getJSONObject("settings").getString("address"))
        val stream = xrayOut.getJSONObject("streamSettings")
        assertEquals(host, stream.getJSONObject("tlsSettings").getString("serverName"))
        assertEquals(host, stream.getJSONObject("wsSettings").getString("host"))
        assertEquals("proxy", xrayOut.getString("tag"))
        assertEquals("tun-socks", xrayJson.getJSONArray("inbounds").getJSONObject(0).getString("tag"))
        assertTrue(xrayJson.getJSONObject("policy").getJSONObject("system").getBoolean("statsInboundUplink"))
        assertTrue(xrayJson.getJSONObject("policy").getJSONObject("system").getBoolean("statsInboundDownlink"))
        val singOut = JSONObject(CoreConfig.sing(profile, address)).getJSONArray("outbounds").getJSONObject(0)
        assertEquals(address, singOut.getString("server"))
        assertEquals(host, singOut.getJSONObject("tls").getString("server_name"))
        assertEquals(host, singOut.getJSONObject("transport").getJSONObject("headers").getString("Host"))
    }
}
