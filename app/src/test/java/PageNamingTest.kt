package com.abdallahaler.admglass.browser

import org.junit.Test
import org.junit.Assert.*
import com.abdallahaler.admglass.downloads.publishedMediaName
import com.abdallahaler.admglass.db.Task

class PageNamingTest {
    private val page="https://site.invalid/episode/1"
    private fun stream(file:String="master.m3u8",owner:String=page)=
        MediaClassifier.classify("https://host.invalid/stream/123/$file","Network",owner)!!
    private fun tab(label:String)=BrowserTabState(1,committedUrl=page,isStartPage=false,episode=label)
    @Test fun screenshot(){
        val t=tab("انمي Kikansha no Mahou wa Tokubetsu desu 2nd Season الحلقة 1 مترجمة")
        val original=stream()
        val item=original.namedFor(t)
        val name="Kikansha no Mahou wa Tokubetsu desu - S02E01"
        assertEquals(name,item.title)
        assertEquals("$name.mp4",item.toDownloadRequest().suggestedFilename)
        assertEquals("$name.webm",publishedMediaName(Task(url=item.url,name="$name.mp4",filenameOrigin="BROWSER_EXPLORER"),"master.webm"))
    }
    @Test fun protectExplicitNames(){
        val t=tab("Another Series S02E01")
        val original=stream()
        assertEquals("خاص",original.copy(userEditedName="خاص").namedFor(t).title)
        assertEquals(original,original.namedFor(t.copy(committedUrl="https://site.invalid/other")))
        assertEquals("Lecture.mp4",stream("Lecture.mp4").namedFor(t).title)
        assertEquals("My Clip.mp4",original.namedFor(t).toDownloadRequest(customName="My Clip").suggestedFilename)
    }
    @Test fun delayedHeadingAndNavigation(){
        val a=stream()
        val blank=tab("")
        assertTrue(a.namedFor(blank).isTitleEstimated)
        val t=tab("انمي Black Clover 2nd Season الحلقة 11 مترجمة")
        assertEquals("Black Clover - S02E11",a.namedFor(t).title)
        val next=t.copy(committedUrl="https://site.invalid/black-clover-2nd-season-الحلقة-12/")
        assertEquals("S02E12",episodeInfo(stream(owner=next.committedUrl).namedFor(next).title)?.episodeCode)
        val bleach=tab("انمي Bleach: Sennen Kessen-hen – Kashin-tan الحلقة 10 و الاخيرة مترجمة")
        assertTrue(a.namedFor(bleach).title.contains("Kashin"))
        assertEquals(1180,episodeInfo(a.namedFor(tab("انمي ون بيس One Piece الحلقة 1180 مترجمة")).title)?.episode)
    }
    @Test fun matrix(){
        for(s in 1..10) for(e in listOf(1,2,9,10,17,36,99,100,222,999)){
            val digits=e.toString().map{"٠١٢٣٤٥٦٧٨٩"[it.digitToInt()]}.joinToString("")
            for(label in listOf("Orion Season $s Episode $e","Orion الموسم $s الحلقة $digits","Orion S${s}E$e")){
                val owner=tab(label)
                for(file in listOf("master.m3u8","index.m3u8","manifest.mpd","123456789.mp4")){
                    val result=stream(file).namedFor(owner).toDownloadRequest()
                    assertEquals("$label $file","Orion - S%02dE%02d.mp4".format(java.util.Locale.US,s,e),result.suggestedFilename)
                }
            }
        }
    }
    @Test fun publicSample(){
        val rows=javaClass.getResourceAsStream("/public25.tsv")!!.bufferedReader().readLines()
        assertTrue(rows.size>=40)
        val failures=mutableListOf<String>()
        rows.forEach { row ->
            val (url,n,label)=row.split('\t')
            val t=tab(label).copy(committedUrl=url)
            for(owner in listOf(t,t.copy(episode=""))){
                val result=stream(owner=url).namedFor(owner).toDownloadRequest()
                if(episodeInfo(result.originalTitle)?.episode!=n.toInt() || "host.invalid" in result.suggestedFilename)
                    failures.add("$n · $label · ${result.suggestedFilename}")
            }
        }
        assertTrue(failures.joinToString("\n"),failures.isEmpty())
    }
    @Test fun encodedAndOrdinalSlugs() {
        val encodedUrl = "https://site.invalid/watch/Fog+Hill+%D8%A7%D9%84%D9%85%D9%88%D8%B3%D9%85+%D8%A7%D9%84%D8%AB%D8%A7%D9%86%D9%8A+%D8%A7%D9%84%D8%AD%D9%84%D9%82%D8%A9+12"
        val encodedTab = BrowserTabState(1, committedUrl = encodedUrl, isStartPage = false, title = "Watch")
        val resolved = stream(owner = encodedUrl).namedFor(encodedTab).toDownloadRequest()
        assertEquals("Fog Hill - S02E12.mp4", resolved.suggestedFilename)

        val rawBracketUrl = "https://site.invalid/watch/[Sub]+Orion+S02E09"
        val rawTab = BrowserTabState(1, committedUrl = rawBracketUrl, isStartPage = false, title = "Watch")
        assertEquals("S02E09", episodeInfo(stream(owner = rawBracketUrl).namedFor(rawTab).title)?.episodeCode)

        val shortArabic = tab("رحلة م٢ ح١٢")
        assertEquals("رحلة - S02E12", stream().namedFor(shortArabic).title)
    }
}
