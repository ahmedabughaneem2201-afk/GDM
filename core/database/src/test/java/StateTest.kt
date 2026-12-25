package com.abdallahaler.admglass.db

import org.junit.Assert.*
import org.junit.Test

class StateTest {
    @Test fun completionRequiresVerification() {
        assertEquals(listOf(State.VERIFYING), State.entries.filter { it.allows(State.COMPLETED) })
    }

    @Test fun terminalStatesAreFinal() {
        for (state in listOf(State.COMPLETED, State.CANCELLED)) assertFalse(State.entries.any(state::allows))
    }

    @Test fun pausedTaskMustRequeue() {
        assertTrue(State.PAUSED.allows(State.QUEUED))
        assertFalse(State.PAUSED.allows(State.DOWNLOADING))
    }

    @Test fun lostNetworkCanReturnToQueue() {
        assertTrue(State.DOWNLOADING.allows(State.WAITING_NETWORK))
        assertTrue(State.WAITING_NETWORK.allows(State.QUEUED))
    }
}
