package com.abdallahaler.admglass.browser

import org.junit.Assert.*
import org.junit.Test

class TabStoreTest {
    @Test fun pinnedLightRoundtrip(){
        val t=BrowserTabState(1,pinned=true,lightShield=true)
        val saved=TabCodec.decode(TabCodec.encode(BrowserUiState(tabs=listOf(t),activeTabId=1).records())).first.single()
        assertTrue(saved.pinned && saved.lightShield)
    }
    @Test fun orderSelectionPrivacyAndOpener() {
        val rows = BrowserUiState(tabs = listOf(BrowserTabState(6, isPrivate=true),
            BrowserTabState(9, openerId=6, committedUrl="https://test.invalid/?token=abc", isStartPage=false),
            BrowserTabState(4, openerId=9, desktopMode=true, strictNavigation=true,
                isStartPage=false, committedUrl="https://example.org/")),activeTabId=4).records()
        assertEquals(listOf(9,4),rows.map { it.id })
        assertNull(rows.first().parent)
        assertEquals("",rows.first().url)
        assertTrue(rows.last().selected && rows.last().strict && rows.last().desktop)
        assertEquals(9,rows.last().parent)
    }
}

class SessionRoundTripTest {
    @Test fun restartRestoresOrderAndSelectionWithoutPrivateData() {
        val session = BrowserUiState(tabs = listOf(
            BrowserTabState(3,committedUrl="https://example.org/1",title="حلقة",isStartPage=false),
            BrowserTabState(8,isPrivate=true,title="private-marker"),
            BrowserTabState(9,committedUrl="https://example.org/2",isStartPage=false,openerId=3,desktopMode=true),
            BrowserTabState(11,committedUrl="https://example.org/3?token=secret-marker",title="secret-marker",isStartPage=false)
        ),activeTabId=9)
        val data = TabCodec.encode(session.records())
        assertFalse(data.contains("marker"))
        val (tabs,active) = TabCodec.decode(data)
        assertEquals(9,active)
        assertEquals(listOf(3,9,11),tabs.map { it.id })
        assertTrue(tabs.last().isStartPage)
        assertEquals("حلقة",tabs.first().title)
        assertEquals(3,tabs[1].openerId)
        assertTrue(tabs[1].desktopMode)
        assertNotEquals(session.tabs.first().sessionId,tabs.first().sessionId)
    }
    @Test fun corruptStateStartsCleanly() {
        assertTrue(TabCodec.decode("[").first.single().isStartPage)
        assertTrue(JournalCodec.decode("{invalid").isEmpty())
    }
    @Test fun savedPlaybackAndScrollRoundTrip() {
        val record = BrowserHistoryItem("https://example.org/4","الحلقة الرابعة",y=1230,seconds=317,
            origin="https://player.invalid",duration=1440)
        val restored = JournalCodec.decode(JournalCodec.encode(listOf(record))).single()
        assertEquals(record, restored)
        assertEquals(317,resumePoint(restored,restored.origin,1440))
        assertEquals(0,resumePoint(restored.copy(seconds=1440),restored.origin,1440))
    }
}

class TrailTest {
    private fun url(i:Int)="https://example.org/watch/$i"
    @Test fun restoredBackAcrossTabs(){
        val trail=(1..4).fold(emptyList<PageStep>()){ t,i -> t.visitPage(url(i)).atPosition(url(i),i*100) }
        val tabs=listOf(BrowserTabState(1,committedUrl=url(4),isStartPage=false,trail=trail),
            BrowserTabState(2,committedUrl=url(4),openerId=1,isStartPage=false,trail=trail.atPosition(url(4),88)))
        val (saved,active)=TabCodec.decode(TabCodec.encode(BrowserUiState(tabs=tabs,activeTabId=2).records()))
        assertEquals(2,active)
        assertEquals(400,saved.first().trail.last().y)
        assertEquals(88,saved.last().trail.last().y)
        var tab=saved.last()
        for(i in 3 downTo 1){
            val page=tab.savedPrevious()!!
            assertEquals(PageStep(url(i),i*100),page)
            tab=tab.copy(committedUrl=page.url,trail=tab.trail.visitPage(page.url))
        }
        assertNull(tab.savedPrevious())
        assertEquals(1,tab.openerId)
        assertEquals(2,saved.size)
    }
    @Test fun boundsAndPrivacy(){
        val t=(1..99).fold(emptyList<PageStep>()){ a,i -> a.visitPage(url(i)) }
        assertEquals(32,t.size)
        assertEquals(t,t.visitPage(url(99)))
        val normal=BrowserTabState(1,trail=t+PageStep(url(5)+"?token=secret"))
        val private=BrowserTabState(2,isPrivate=true,openerId=1,trail=listOf(PageStep("https://secret.invalid/")))
        val data=TabCodec.encode(BrowserUiState(tabs=listOf(normal,private),activeTabId=2).records())
        assertFalse(data.contains("secret"))
        assertEquals(1,TabCodec.decode(data).second)
    }
    @Test fun popSavedBackPreventsPingPongAndSkipsBlocked() {
        val trail = (1..4).fold(emptyList<PageStep>()) { acc, i -> acc.visitPage(url(i)).atPosition(url(i), i * 50) }
        var tab = BrowserTabState(2, committedUrl = url(4), openerId = 1, isStartPage = false, trail = trail)
        // Simulate blocking page 3 (e.g. ad/blocked host) — popSavedBack must skip 3 and jump to 2, truncating trail
        val (first, trailAfterFirst) = tab.popSavedBack { it != url(3) }!!
        assertEquals(PageStep(url(2), 100), first)
        assertEquals(listOf(url(1), url(2)), trailAfterFirst.map { it.url })
        // Even if Back is pressed again BEFORE committedUrl changes to url(2), trail truncation prevents ping-ponging back to url(4)!
        tab = tab.copy(trail = trailAfterFirst)
        val (second, trailAfterSecond) = tab.popSavedBack { true }!!
        assertEquals(PageStep(url(2), 100), second)
        tab = tab.copy(committedUrl = first.url, trail = trailAfterSecond)
        val (third, trailAfterThird) = tab.popSavedBack { true }!!
        assertEquals(PageStep(url(1), 50), third)
        tab = tab.copy(committedUrl = third.url, trail = trailAfterThird)
        assertNull(tab.popSavedBack { true })
        assertEquals(1, tab.openerId)
    }
}
