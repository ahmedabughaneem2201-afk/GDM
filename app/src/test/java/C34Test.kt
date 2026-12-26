package com.abdallahaler.admglass

import com.abdallahaler.admglass.db.State
import com.abdallahaler.admglass.downloads.queueRank
import com.abdallahaler.admglass.browser.*
import com.abdallahaler.admglass.update.DeltaPatcher
import org.junit.Assert.*
import org.junit.Test

class C34Test {
    @Test fun currentBeforeCompleted() {
        val states = State.entries.sortedBy { it.queueRank() }
        assertEquals(State.DOWNLOADING, states.first())
        assertEquals(State.COMPLETED, states.last())
        assertTrue(State.VERIFYING.queueRank() < State.QUEUED.queueRank())
    }
    @Test fun actualWatchHistoryOnly() {
        val page = BrowserHistoryItem("https://example.org", "home")
        val midway = page.copy(seconds = 60, duration = 120)
        val history = listOf(page, midway.copy(seconds = 119), midway)
        assertEquals(midway, history.continueWatching(false))
        assertNull(history.continueWatching(true))
        assertNull(listOf(page).continueWatching(false))
    }
    @Test fun matchingBaseAndNewerTargetRequired() {
        assertEquals("أنت تستخدم هذا الإصدار بالفعل.", DeltaPatcher.rejection(32, 33, 33, true))
        assertNotNull(DeltaPatcher.rejection(31, 32, 33, true))
        assertNotNull(DeltaPatcher.rejection(32, 34, 33, false))
        assertNull(DeltaPatcher.rejection(33, 34, 33, true))
    }
}
