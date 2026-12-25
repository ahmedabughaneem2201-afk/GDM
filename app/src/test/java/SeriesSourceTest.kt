package com.abdallahaler.admglass.downloads

import com.abdallahaler.admglass.engine.batch.QueueSeriesGrouper
import com.abdallahaler.admglass.engine.batch.QueueTaskRecord
import org.junit.Assert.*
import org.junit.Test

class SeriesSourceTest {
    private val series = QueueSeriesGrouper.group(listOf(
        QueueTaskRecord(1,"Show S02E01.mp4",null,null,"https://show.invalid/1.mp4",
            "PAUSED",500,1000,"show","Show",2,1,null))).seriesGroups.single()

    @Test fun newEpisodesOnly() {
        val rows=SeriesSource.html("https://show.invalid/list","""
            <a href="/1.mp4">Episode 1</a>
            <a href="/another.mp4">الحلقة ١</a>
            <a href="/episode-2">الحلقة ٢</a>
            <a href="/2.mp4?x=1">Episode 2</a>
            <a href="/episode-3">الحلقة ٣</a>
            <a href="javascript:void(0)">Episode 4</a>
            <a href="/ad">Advertisement</a>
        """,2)
        val fresh=SeriesSource.fresh(series,rows)
        assertEquals(listOf("S02E02","S02E03"),fresh.map { it.code })
        assertEquals("https://show.invalid/2.mp4?x=1",fresh.first().url)
        assertFalse(fresh.last().canQueue)
        assertEquals(500L,series.allTasks.single().bytes)
    }

    @Test fun separateSeasonsAndManualFile() {
        val item=SeriesSource.entry("https://show.invalid/download.mkv","",3,1)!!
        assertTrue(item.canQueue)
        assertEquals("S03E01",SeriesSource.fresh(series,listOf(item)).single().code)
        assertNull(SeriesSource.entry("file:///tmp/foo.mp4","Episode 12",1))
        assertNull(SeriesSource.entry("https://show.invalid/noepisode.mp4","",1))
    }

    @Test fun uniqueReplacement(){
        val ep=SeriesSource.entry("https://show.invalid/new.mp4","S02E01",2)!!
        assertEquals(ep,SeriesSource.replacement(listOf(ep,ep.copy(season=3)),2,1,"old"))
        assertNull(SeriesSource.replacement(listOf(ep),2,1,ep.url))
        assertNull(SeriesSource.replacement(listOf(ep),2,2,"old"))
        assertNull(SeriesSource.replacement(listOf(ep,ep.copy(url="https://show.invalid/other.mp4")),2,1,"old"))
        assertNull(SeriesSource.replacement(listOf(ep.copy(extractor=true)),2,1,"old"))
    }

    @Test fun arabicNumeralsAndOrdinalSeasons() {
        val arabicDigits = SeriesSource.entry("https://show.invalid/ep12.mp4", "الحلقة ١٢", 2)!!
        assertEquals("S02E12", arabicDigits.code)
        val persianDigits = SeriesSource.entry("https://show.invalid/ep14.mkv", "الموسم الثاني ح۱۴", 1)!!
        assertEquals(2, persianDigits.season)
        assertEquals(14, persianDigits.episode)
        val ordinal = SeriesSource.entry("https://show.invalid/file.mkv", "رحلة الموسم الثالث الحلقة ١٥", 1)!!
        assertEquals("S03E15", ordinal.code)
    }
}
