package com.example

import com.example.data.local.VpnProtocol
import com.example.data.parser.LocationResolver
import com.example.data.parser.SubscriptionParser
import com.example.data.remote.UrlValidator
import java.util.Base64
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SubscriptionParserTest {

    @Test
    fun parsePlainTextAllSupportedProtocolsAndSkipInvalidAndDuplicates() {
        val vmessJson = """{"v":"2","ps":"🇩🇪 Frankfurt Alpha","add":"de.example.com","port":"443","id":"11111111-2222-3333-4444-555555555555","aid":"0","net":"ws","host":"de.example.com","path":"/ws","tls":"tls"}"""
        val vmessUri = "vmess://" + Base64.getEncoder().encodeToString(vmessJson.toByteArray(Charsets.UTF_8))
        val vlessUri = "vless://aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee@nl.example.com:443?type=ws&security=tls&sni=nl.example.com#Netherlands%20Node"
        val trojanUri = "trojan://secretpass@tr.example.com:8443?sni=tr.example.com#Istanbul-Fast"
        val ssUserInfo = Base64.getEncoder().withoutPadding().encodeToString("aes-256-gcm:mypass".toByteArray(Charsets.UTF_8))
        val ssSip002 = "ss://$ssUserInfo@198.51.100.10:9000#PlainServer"
        val ssLegacy = "ss://" + Base64.getEncoder().encodeToString("chacha20-ietf-poly1305:pw@203.0.113.5:8388".toByteArray(Charsets.UTF_8)) + "#%F0%9F%87%AF%F0%9F%87%B5%20Tokyo"

        val payload = listOf(
            "# comment line",
            "not-a-valid-uri",
            "http://ignored.example.com",
            "vmess://%%%invalid-base64%%%",
            vmessUri,
            vmessUri, // duplicate
            vlessUri,
            trojanUri,
            ssSip002,
            ssLegacy,
            "vless://bad-no-port@example.com#Broken",
        ).joinToString("\n")

        val parsed = SubscriptionParser.parseSubscription(payload)
        assertEquals(5, parsed.size)

        assertEquals(VpnProtocol.VMESS, parsed[0].protocol)
        assertEquals("DE", parsed[0].location.code)
        assertEquals("de.example.com", parsed[0].host)
        assertEquals(443, parsed[0].port)

        assertEquals(VpnProtocol.VLESS, parsed[1].protocol)
        assertEquals("NL", parsed[1].location.code)
        assertEquals("Netherlands Node", parsed[1].remark)

        assertEquals(VpnProtocol.TROJAN, parsed[2].protocol)
        assertEquals("TR", parsed[2].location.code)

        assertEquals(VpnProtocol.SHADOWSOCKS, parsed[3].protocol)
        assertEquals("UNKNOWN", parsed[3].location.code)
        assertEquals("Unknown", parsed[3].location.nameEn)
        assertEquals("", parsed[3].location.flagEmoji)

        assertEquals(VpnProtocol.SHADOWSOCKS, parsed[4].protocol)
        assertEquals("JP", parsed[4].location.code)
    }

    @Test
    fun parseBase64EncodedSubscription() {
        val plain = "vless://1234@fi.example.com:443#Finland-1\ntrojan://pw@no-location.example.com:443#Node-99"
        val encoded = Base64.getEncoder().encodeToString(plain.toByteArray(Charsets.UTF_8))

        val parsed = SubscriptionParser.parseSubscription(encoded)
        assertEquals(2, parsed.size)
        assertEquals("FI", parsed[0].location.code)
        assertEquals("UNKNOWN", parsed[1].location.code)
        assertEquals("نامشخص", parsed[1].location.nameFa)
    }

    @Test
    fun locationResolverNeverInventsLocation() {
        val unknown = LocationResolver.resolveFromRemark("VIP Server #4 WS TLS CDN")
        assertEquals("UNKNOWN", unknown.code)
        assertEquals("Unknown", unknown.nameEn)
        assertEquals("", unknown.flagEmoji)

        val persian = LocationResolver.resolveFromRemark("سرور پرسرعت آلمان ۰۱")
        assertEquals("DE", persian.code)
        assertEquals("آلمان", persian.nameFa)
    }

    @Test
    fun urlValidatorRequiresHttps() {
        assertTrue(UrlValidator.isValidHttpsUrl("https://example.com/sub.txt"))
        assertFalse(UrlValidator.isValidHttpsUrl("http://example.com/sub.txt"))
        assertFalse(UrlValidator.isValidHttpsUrl("ftp://example.com/sub.txt"))
        assertFalse(UrlValidator.isValidHttpsUrl(""))
        assertFalse(UrlValidator.isValidHttpsUrl("https://"))
    }
}
