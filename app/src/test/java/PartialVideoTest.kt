package com.abdallahaler.admglass.downloads

import org.junit.Test
import org.junit.Assert.*
import java.io.File

class PartialVideoTest {
    @Test fun headers(){
        val h=ByteArray(377)
        assertNull(previewMime(h))
        assertNull(previewMime(byteArrayOf(71)))
        "ftyp".toByteArray().copyInto(h,4)
        assertEquals("video/mp4",previewMime(h))
        h.fill(0)
        for(i in listOf(0,188,376)) h[i]=71
        assertEquals("video/mp2t",previewMime(h))
        byteArrayOf(26,69,-33,-93).copyInto(h)
        assertEquals("video/x-matroska",previewMime(h))
    }
    @Test fun onlyTaskFiles(){
        val dir=kotlin.io.path.createTempDirectory().toFile().canonicalFile
        try{
            val task=File(dir,"1").apply{mkdir()}
            val other=File(dir,"outside").apply{writeBytes(ByteArray(8192))}
            val ok=File(task,"clip.mp4.part").apply{writeBytes(ByteArray(8192))}
            assertTrue(scopedVideo(task,ok))
            assertFalse(scopedVideo(task,other))
            val alias=java.nio.file.Files.createSymbolicLink(File(task,"alias").toPath(),other.toPath()).toFile()
            assertFalse(scopedVideo(task,alias))
        }finally{dir.deleteRecursively()}
    }
}
