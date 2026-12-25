package com.abdallahaler.admglass.browser

import org.junit.Assert.*
import org.junit.Test
import java.io.File

class ShieldUpdateTest {
    private val bytes = File("src/main/assets/shield/light.txt").readBytes()
    @Test fun officialFixture() {
        val result = validateRules(bytes,emptyList(),BUNDLED_VERSION)
        assertEquals(91597,result.rules.size)
        assertTrue(result.rules.block("example.org","google-analytics.com",false,true))
    }
    @Test fun rejectBrokenAndOld() {
        for (input in listOf(bytes.copyOf(bytes.size-100),"<html>".toByteArray(),bytes+"\n<script>".toByteArray()))
            assertTrue(runCatching { validateRules(input,emptyList(),BUNDLED_VERSION) }.isFailure)
        assertTrue(runCatching { validateRules(bytes,emptyList(),"9999.1231.0000.1") }.isFailure)
    }
    @Test fun exactHostAndSiteOnly() {
        val allow = setOf("example.org|cdn.invalid")
        assertTrue(allowedResource("example.org","cdn.invalid",false,allow))
        assertFalse(allowedResource("example.org","cdn.invalid",true,allow))
        assertFalse(allowedResource("example.org","x.cdn.invalid",false,allow))
        assertFalse(allowedResource("other.org","cdn.invalid",false,allow))
        assertFalse(validHost("cdn.invalid/path?key=x"))
    }
}
