package com.abdallahaler.admglass.downloads
import com.abdallahaler.admglass.engine.batch.*
import org.junit.Assert.*
import org.junit.Test

class FolderTest {
    @Test fun singleVsSeries(){
        val t=QueueTaskRecord(1,"Show S02E01.mp4",null,null,"https://example.org/a","PAUSED",0,null,"show","Show",2,1,null)
        val single=QueueSeriesGrouper.group(listOf(t)).singleEpisodesAsFiles()
        assertEquals(setOf(1L),single.standaloneTaskIds)
        assertTrue(single.seriesGroups.isEmpty())
        val group=QueueSeriesGrouper.group(listOf(t,t.copy(id=2,episodeNumber=2,name="Show S02E02.mp4"))).singleEpisodesAsFiles()
        assertEquals(2,group.seriesGroups.single().uniqueEpisodeCount)
        assertTrue(group.standaloneTaskIds.isEmpty())
    }
    @Test fun safeFolder(){
        assertEquals("مكتبتي",folderSegment("../مكتبتي"))
        assertNull(folderSegment(".."))
        assertNull(folderSegment(""))
    }
}
