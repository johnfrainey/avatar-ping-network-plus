package com.example

import com.example.vpn.SessionTraffic
import com.example.vpn.SessionTrafficSampler
import com.example.ui.screens.formatBytes
import com.example.ui.screens.formatDuration
import org.junit.Assert.*
import org.junit.Test

class SessionTrafficTest {
    @Test
    fun actualCounterDeltasUseElapsedTimeNotAssumedOneSecond() {
        val sampler = SessionTrafficSampler(1000)
        val first = sampler.sample(1000, 0L to 0L, SessionTraffic())
        val second = sampler.sample(3000, 2048L to 8192L, first)
        assertEquals(2048L, second.uploaded)
        assertEquals(8192L, second.downloaded)
        assertEquals(1024L, second.uploadPerSecond)
        assertEquals(4096L, second.downloadPerSecond)
        assertEquals(2000L, second.elapsedMillis)
        val idle = sampler.sample(4000, 2048L to 8192L, second)
        assertEquals(0L, idle.uploadPerSecond)
        assertEquals(0L, idle.downloadPerSecond)
    }

    @Test
    fun missingCountersAreNotPresentedAsMeasuredZeroTraffic() {
        val sampler = SessionTrafficSampler(1000)
        val unavailable = sampler.sample(2000, null, SessionTraffic())
        assertFalse(unavailable.available)
        assertTrue(unavailable.active)
        assertEquals(1000L, unavailable.elapsedMillis)
        val restored = sampler.sample(3000, 4000L to 6000L, unavailable)
        assertTrue(restored.available)
        assertEquals(2000L, restored.uploadPerSecond)
        assertEquals(3000L, restored.downloadPerSecond)
    }

    @Test
    fun metricUnitsAndTimer() {
        assertEquals("0 B", formatBytes(0))
        assertEquals("1.0 KiB", formatBytes(1024))
        assertEquals("01:00:01", formatDuration(3601000))
        assertEquals("25:00:00", formatDuration(90000000))
    }
}
