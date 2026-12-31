package com.example

import com.example.data.local.AppRouting
import com.example.data.local.DnsSettings
import com.example.data.local.RoutingMode
import org.junit.Assert.*
import org.junit.Test

class NetworkSettingsTest {
    @Test
    fun dnsAcceptsNumericAddressesOnly() {
        assertTrue(DnsSettings().valid())
        assertTrue(DnsSettings(" 9.9.9.9 ", "2606:4700:4700::1111").valid())
        assertTrue(DnsSettings("1.1.1.1", "").valid())
        assertFalse(DnsSettings("https://example.test/dns-query").valid())
        assertFalse(DnsSettings("example.test").valid())
        assertFalse(DnsSettings("256.1.1.1").valid())
        assertFalse(DnsSettings("1.1.1.1", "invalid").valid())
        assertEquals(listOf("1.1.1.1"), DnsSettings("1.1.1.1", "1.1.1.1").addresses())
    }

    @Test
    fun selectedAppModesCannotBeSavedEmpty() {
        assertTrue(AppRouting().valid())
        assertFalse(AppRouting(RoutingMode.ONLY_SELECTED).valid())
        assertFalse(AppRouting(RoutingMode.BYPASS_SELECTED).valid())
        assertTrue(AppRouting(RoutingMode.ONLY_SELECTED, setOf("com.example.app")).valid())
    }
}
