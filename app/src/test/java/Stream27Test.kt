package com.abdallahaler.admglass.browser

import org.junit.Assert.*
import org.junit.Test

class Stream27Test {
    val base="https://cdn.invalid/a/master.m3u"
    val body="""#EXTM3U
#EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="sound",NAME="Arabic",LANGUAGE="ar",URI="ar.m3u8"
#EXT-X-STREAM-INF:AVERAGE-BANDWIDTH=700000,BANDWIDTH=1200000,RESOLUTION=1280x720,AUDIO="sound"
720.m3u8
#EXT-X-STREAM-INF:BANDWIDTH=2500000,RESOLUTION=1920x1080
1080.m3u8"""
    @Test fun strictChoice(){
        val parsed=StreamManifestParser.parseHlsFull(base,body)
        val master=MediaClassifier.classify(base,"Network")!!.copy(variants=parsed.variants)
        assertEquals(MediaCategory.STREAM,master.category)
        val choice=master.preferredVariant(720)!!
        assertEquals(1200000L,choice.bandwidthBps)
        assertEquals(parsed.audioTracks.single().group,choice.audioGroup)
        val req=master.toDownloadRequest(choice,audioLanguage="ar",subtitleLanguage="en")
        assertEquals(base,req.mediaUrl)
        assertEquals("bestvideo[height=720]+bestaudio[language=ar]|subs=en:srt",req.formatSelector)
        assertFalse(master.toDownloadRequest(choice,audioLanguage="ar]/best").formatSelector!!.contains("language"))
        assertEquals(1080,master.preferredVariant(1080)?.heightPx)
    }
    @Test fun hideOnlyOwnedChildren(){
        val master=MediaClassifier.classify(base,"Network")!!.copy(variants=StreamManifestParser.parseHlsMaster(base,body))
        val child=MediaClassifier.classify("https://cdn.invalid/a/720.m3u8","Network")!!
        val other=child.copy(sourcePage="https://other.invalid")
        assertEquals(listOf(master,other),listOf(child,master,other).groupManifests())
        assertEquals(listOf(child),listOf(child).groupManifests())
    }
    @Test fun endedEvent(){
        assertFalse(StreamManifestParser.parseHlsFull(base,"#EXTM3U\n#EXT-X-PLAYLIST-TYPE:EVENT\n#EXTINF:3,\na.ts\n#EXT-X-ENDLIST").isLive)
    }
}
