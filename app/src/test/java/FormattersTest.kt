package com.abdallahaler.admglass.downloads

import org.junit.Assert.assertEquals
import org.junit.Test

class FormattersTest {
    @Test fun formatsDecimalAndBinarySizesIncludingOver4GiB() {
        assertEquals("\u2066512 B\u2069", Formatters.bytes(512, binary = false))
        assertEquals("\u20661.5 KB\u2069", Formatters.bytes(1500, binary = false))
        assertEquals("\u206674.7 MB\u2069", Formatters.bytes(74_700_000, binary = false))
        assertEquals("\u206671.2 MiB\u2069", Formatters.bytes(74_700_000, binary = true))
        assertEquals("\u20665.0 GiB\u2069", Formatters.bytes(5L * 1024 * 1024 * 1024, binary = true))
    }

    @Test fun formatsSpeedAndEta() {
        assertEquals("\u20660 B/s\u2069", Formatters.speed(0.0, binary = false))
        assertEquals("\u20661.0 MB/s\u2069", Formatters.speed(1_000_000.0, binary = false))
        assertEquals("--", Formatters.eta(null))
        assertEquals("\u206645s\u2069", Formatters.eta(45))
        assertEquals("\u20662m 05s\u2069", Formatters.eta(125))
        assertEquals("\u20661h 05m\u2069", Formatters.eta(3900))
    }

    @Test fun formatsBidiSafeFractionsCountsAndLtrFilenames() {
        val prev = Formatters.useBinaryUnits
        try {
            Formatters.useBinaryUnits = false
            // Single LTR isolate around "done / total" prevents Arabic RTL reversal!
            assertEquals("\u206612.0 MB / 100 MB\u2069", Formatters.sizeFraction(12_000_000L, 100_000_000L))
            assertEquals("\u20660 B / ?\u2069", Formatters.sizeFraction(0L, null))
            assertEquals("\u20663 / 7\u2069", Formatters.countFraction(3, 7))
            assertEquals("\u20660%\u2069", Formatters.percent(0f))
            assertEquals("\u20660.5%\u2069", Formatters.percent(0.005f))
            assertEquals("\u2066Fog.Hill.S01E01.mkv\u2069", Formatters.filenameLtr("Fog.Hill.S01E01.mkv"))
        } finally {
            Formatters.useBinaryUnits = prev
        }
    }
}
