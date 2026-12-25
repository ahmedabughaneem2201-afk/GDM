package com.abdallahaler.admglass.browser

import org.junit.Assert.*
import org.junit.Test

class JournalTest {
    @Test fun skipSensitiveAndPrivate() {
        val url = "https://watch.invalid/episode?id=7"
        assertEquals(url, journalKey(url,false))
        assertNull(journalKey(url,true))
        for (bad in listOf("https://a:b@watch.invalid/", "file:///secret", "$url&sign=x",
            "$url#access_token=x", "https://watch.invalid/oauth/callback", "$url&%74oken=x"))
            assertNull(journalKey(bad,false))
    }
    @Test fun revisitKeepsPositionAndBoundsHistory() {
        val items = (1..130).fold(emptyList<BrowserHistoryItem>()) { l,i -> l.visited("https://watch.invalid/$i","Title") }
        assertEquals(120,items.size)
        val entry = items.last().copy(seconds=156, y=142)
        val next = (items.dropLast(1)+entry).visited(entry.url,"Episode 11")
        assertEquals(120,next.size)
        assertEquals(142,next.first().y)
        assertEquals("2:36",clockText(next.first().seconds))
        assertEquals("Episode 11",next.first().title)
    }
}
