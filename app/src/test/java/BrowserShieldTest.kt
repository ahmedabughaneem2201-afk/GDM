package com.abdallahaler.admglass.browser

import org.junit.Assert.*
import org.junit.Test
import java.io.File

class BrowserShieldTest {
    @Test fun bundledRules() {
        val shield = File("src/main/assets/shield/light.txt").useLines { BrowserShield.parse(it) }
        assertTrue(shield.size > 90000)
        assertTrue(shield.block("news.example", "WWW.Google-Analytics.com.", false, true))
        assertFalse(shield.block("news.example", "google-analytics.com.example", false, true))
        assertFalse(shield.block("news.example", "mygoogle-analytics.com", false, true))
        assertTrue(shield.block("news.example", "google-analytics.com", true, true))
        assertFalse(shield.block("news.example", "google-analytics.com", false, false))
        assertFalse(shield.block("google-analytics.com", "google-analytics.com", false, true))
    }
}
