package com.example

import com.example.vpn.config.AppSettings
import com.example.vpn.config.ConfigParser
import com.example.vpn.config.ParseResult
import com.example.vpn.config.SecurityType
import com.example.vpn.config.TransportType
import com.example.vpn.config.XrayJsonBuilder
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VpnConfigTest {
    @Test
    fun realityWebsocketFieldsArePreserved() {
        val result = ConfigParser.parse(
            "vless://11111111-1111-4111-8111-111111111111@example.org:443" +
                "?type=ws&security=reality&pbk=public-key&sid=abcd&sni=example.org&path=%2Ftest",
        ) as ParseResult.Success
        assertEquals(SecurityType.REALITY, result.profile.security)
        assertEquals(TransportType.WEBSOCKET, result.profile.transport)
        val json = Json.parseToJsonElement(
            XrayJsonBuilder.buildClientConfig(result.profile, AppSettings()),
        ).jsonObject
        val inbound = json.getValue("inbounds").jsonArray.first().jsonObject
        assertEquals("127.0.0.1", inbound.getValue("listen").jsonPrimitive.content)
        val outbound = json.getValue("outbounds").jsonArray.first().jsonObject
        val stream = outbound.getValue("streamSettings").jsonObject
        assertEquals("reality", stream.getValue("security").jsonPrimitive.content)
        assertEquals("/test", stream.getValue("wsSettings").jsonObject.getValue("path").jsonPrimitive.content)
    }

    @Test
    fun unsupportedSecurityIsRejected() {
        assertTrue(ConfigParser.parse("vless://id@example.org:443?security=unknown") is ParseResult.Failure)
    }

    @Test
    fun trojanDefaultsToTls() {
        val result = ConfigParser.parse("trojan://password@example.org:443") as ParseResult.Success
        assertEquals(SecurityType.TLS, result.profile.security)
    }
}
