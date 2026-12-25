package com.abdallahaler.admglass.browser

import org.junit.Assert.*
import org.junit.Test
import java.io.File

class NavigationPolicyTest {
    private val list = File("src/main/assets/shield/blockads/domains.txt").useLines { BrowserShield.parse(it) }
    private fun action(to: String, popup: Boolean = false, gesture: Boolean = false,
                       redirect: Boolean = false, committed: Boolean = true, enabled: Boolean = true) =
        NavigationPolicy.decide("https://www.example.org/video", to, popup, gesture, redirect, committed, enabled, list)

    @Test fun mainFramesAndPopups() {
        assertEquals(PageAction.DENY, action("https://x.popads.net/go", gesture = true))
        assertEquals(PageAction.DENY, action("https://example.org/pagead/slot"))
        assertEquals(PageAction.DENY, action("https://example.net/", popup = true))
        assertEquals(PageAction.ASK, action("https://example.net/", popup = true, gesture = true))
        assertEquals(PageAction.DENY, action("intent://app", gesture = true))
        assertEquals(PageAction.DENY, action("https://www.example.org@other.net/", gesture = true))
    }
    @Test fun distinguishRedirectsFromClicks() {
        val next = "https://other.example.net/file"
        assertEquals(PageAction.ASK, action(next))
        assertEquals(PageAction.ALLOW, action(next, committed = false, redirect = true))
        assertEquals(PageAction.ALLOW, action(next, gesture = true))
        assertEquals(PageAction.ALLOW, action("https://cdn.example.org/file"))
        assertEquals(PageAction.ALLOW, action("https://cdn.example.org/movie.mp4?ref=/ads.js&src=popads.net"))
        assertEquals(PageAction.ALLOW, action("https://popads.net/go", enabled = false))
        assertEquals(PageAction.DENY, action("https://popads.net/go", redirect = true))
    }
    @Test fun sameHostResources() {
        fun blocked(path:String) = list.block("news.example","news.example",false,true,path)
        assertTrue(blocked("/scripts/ads.js"))
        assertTrue(blocked("/ads/banner.gif"))
        assertFalse(blocked("/downloads/ads-guide.mp4"))
        assertFalse(blocked("/js/on.js"))
        assertFalse(blocked("/feeds/content?ref=/ads.js"))
        assertFalse(list.block("news.example","news.example",false,false,"/ads.js"))
    }
    @Test fun backKeepsParent() {
        assertEquals(ReturnAction.HISTORY, NavigationPolicy.back(true,true))
        assertEquals(ReturnAction.OPENER, NavigationPolicy.back(false,true))
        assertEquals(ReturnAction.LEAVE_BROWSER, NavigationPolicy.back(false,false))
    }

    @Test fun skipsBlankAdAndDuplicateBackEntries() {
        val history = listOf("https://origin.example/", "https://a.popads.net/track",
            "about:blank", "https://example.org/watch", "https://example.org/watch")
        assertEquals(-4, NavigationPolicy.previousOffset(4, history::get, list, true))
        assertEquals(-3, NavigationPolicy.previousOffset(4, history::get, list, false))
        assertEquals(0, NavigationPolicy.previousOffset(0, history::get, list, true))
    }
    @Test fun strictTabGuardsCrossSiteTapsAndRedirects() {
        fun navigate(to: String, redirect: Boolean) = NavigationPolicy.decide("https://example.org/watch", to,
            false, true, redirect, true, true, list, strict = true)
        assertEquals(PageAction.ASK, navigate("https://external.example/ad",false))
        assertEquals(PageAction.ASK, navigate("https://external.example/redirect",true))
        assertEquals(PageAction.ALLOW, navigate("https://cdn.example.org/watch",false))
    }
}
