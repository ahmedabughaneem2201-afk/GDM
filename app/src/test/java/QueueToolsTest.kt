package com.abdallahaler.admglass

import com.abdallahaler.admglass.db.*
import org.junit.Assert.*
import org.junit.Test

class QueueToolsTest {
    @Test fun groupsAreDistinct() {
        State.entries.filterNot { it == State.CANCELLED }.forEach { state ->
            assertEquals(1, Filter.entries.drop(1).count { it.matches(state) })
        }
        assertTrue(Filter.WAITING.matches(State.WAITING_NETWORK))
        assertFalse(Filter.ACTIVE.matches(State.QUEUED))
    }
    @Test fun arabicAndHost() {
        val task = Task(url = "https://media.example/movie?token=secret", name = "الأميـرُ.mkv", episodeNumber = 12)
        assertTrue(task.matchesSearch(searchText("الامير حلقة ١٢ MEDIA").split(" ")))
        assertFalse(task.matchesSearch(listOf("secret")))
    }
}
