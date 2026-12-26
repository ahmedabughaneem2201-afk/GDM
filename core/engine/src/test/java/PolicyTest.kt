package com.abdallahaler.admglass.engine

import org.junit.Assert.*
import org.junit.Test

class PolicyTest {
    @Test fun smartSharesConnectionsButManualStaysExplicit() {
        val wifi = NetInfo(true, true, false, 100_000)
        assertEquals(2, NetworkPolicy.connections(8, wifi, TransferMode.SMART, hostTransfers = 3))
        assertEquals(1, NetworkPolicy.connections(8, wifi, TransferMode.SMART, fileSizeBytes = 3L * 1024 * 1024))
        assertEquals(8, NetworkPolicy.connections(8, wifi, TransferMode.MANUAL, hostTransfers = 3))
        assertEquals(1, NetworkPolicy.connections(8, wifi, TransferMode.SMART, rangeVerified = false))
    }

    @Test fun runIdRoundTripsAndSeparatesAttempts() {
        val a = RunId.of(42, 1)
        val b = RunId.of(42, 2)
        assertNotEquals(a, b)
        assertEquals(42, RunId.task(b))
        assertEquals(2, RunId.attempt(b))
        assertEquals(5_000_000_000L, RunId.task(RunId.of(5_000_000_000L, 7)))
    }

    @Test fun speedMeterSmoothsAndEstimates() {
        val m = SpeedMeter()
        m.sample(0, 0)
        m.sample(1_000_000, 1_000)
        assertEquals(1_000_000.0, m.bytesPerSecond, 1.0)
        m.sample(1_500_000, 2_000)
        assertTrue(m.bytesPerSecond < 1_000_000 && m.bytesPerSecond > 500_000)
        assertNotNull(m.etaSeconds(1_500_000, 10_000_000))
        assertNull(m.etaSeconds(1_500_000, null))
    }

    @Test fun speedMeterHandlesBeyond4GiB() {
        val m = SpeedMeter()
        val base = 5L * 1024 * 1024 * 1024
        m.sample(base, 0)
        m.sample(base + 2_000_000, 1_000)
        assertEquals(2_000_000.0, m.bytesPerSecond, 1.0)
        assertEquals(1L, m.etaSeconds(base + 2_000_000, base + 4_000_000))
    }

    @Test fun retryBacksOffAndStops() {
        assertTrue(RetryPolicy.shouldRetry(Failure.NETWORK, 0))
        assertFalse(RetryPolicy.shouldRetry(Failure.NETWORK, RetryPolicy.MAX_NETWORK))
        assertFalse(RetryPolicy.shouldRetry(Failure.CERTIFICATE, 0))
        assertEquals(5_000, RetryPolicy.delayMillis(0))
        assertEquals(10_000, RetryPolicy.delayMillis(1))
        assertEquals(300_000, RetryPolicy.delayMillis(20))
    }

    @Test fun wifiOnlyRequiresWifiTransport() {
        val cell = NetInfo(connected = true, wifi = false, metered = false)
        assertFalse(NetworkPolicy.mayRun(cell, wifiOnly = true))
        assertTrue(NetworkPolicy.mayRun(cell, wifiOnly = false))
        assertFalse(NetworkPolicy.mayRun(NetInfo(false, true, false), wifiOnly = false))
    }

    @Test fun smartModeReducesConnections() {
        val wifi = NetInfo(true, true, false, 50_000)
        val cell = NetInfo(true, false, true, 20_000)
        val weak = NetInfo(true, false, true, 800)
        assertEquals(8, NetworkPolicy.connections(8, wifi, true))
        assertEquals(4, NetworkPolicy.connections(8, cell, true))
        assertEquals(2, NetworkPolicy.connections(8, weak, true))
        assertEquals(8, NetworkPolicy.connections(8, weak, false))
        assertEquals(16, NetworkPolicy.connections(99, wifi, false))
    }

    @Test fun weakLinksAndRetryPressure() {
        val weak = NetInfo(true, true, false, 300)
        val medium = weak.copy(downKbps = 4000)
        val fast = weak.copy(downKbps = 50000)
        assertEquals(1, NetworkPolicy.parallelism(3, weak, true))
        assertEquals(2, NetworkPolicy.parallelism(3, medium, true))
        assertEquals(3, NetworkPolicy.parallelism(3, weak, false))
        assertEquals(1, NetworkPolicy.connections(8, weak, true))
        assertEquals(4, NetworkPolicy.connections(8, medium, true))
        assertEquals(2, NetworkPolicy.connections(8, fast, true, 1))
        assertEquals(1, NetworkPolicy.connections(8, fast, true, 3))
        assertEquals(16, NetworkPolicy.connections(16, weak, false, 5))
    }
}
