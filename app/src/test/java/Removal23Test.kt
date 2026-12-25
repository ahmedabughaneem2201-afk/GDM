package com.abdallahaler.admglass.downloads
import com.abdallahaler.admglass.db.Task
import com.abdallahaler.admglass.db.State
import org.junit.Assert.*
import org.junit.Test

class Removal23Test {
    private val t = Task(id=1,url="https://example.org/a",name="file",state=State.COMPLETED,uri="content://downloads/1",seasonNumber=2)
    @Test fun rejectRaceAndSharedFile() {
        val entries = listOf(t,t.copy(id=2))
        assertTrue(canRemove(t,t,false,entries))
        assertFalse(canRemove(t,t,true,entries))
        assertFalse(canRemove(t,t.copy(seasonNumber=1),false,entries))
        assertFalse(canRemove(t,t.copy(attempt=5),false,entries))
        assertFalse(canRemove(t,t.copy(state=State.MERGING),false,entries))
        assertTrue(canRemove(t,t,true,listOf(t)))
    }
}
