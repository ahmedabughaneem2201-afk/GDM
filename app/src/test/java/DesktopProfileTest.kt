package com.abdallahaler.admglass.browser

import org.junit.Assert.*
import org.junit.Test

class DesktopProfileTest {
    @Test fun usesInstalledEngineVersion() {
        val desktop = desktopAgent("Mozilla/5.0 (Linux; Android 13; wv) Chrome/146.0.7619.1 Mobile Safari/537.36")
        assertTrue(desktop.contains("Chrome/146.0.7619.1"))
        assertTrue(desktop.contains("Linux x86_64"))
        assertFalse(desktop.contains("Mobile") || desktop.contains("Android"))
    }
}
