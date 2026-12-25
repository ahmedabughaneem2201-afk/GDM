package com.abdallahaler.admglass.browser

import org.junit.Assert.*
import org.junit.Test

class Route23Test {
    @Test fun fileGestureTargets() {
        assertTrue(directFileLink("https://cdn.invalid/movie.MP4?signature=x"))
        for (s in listOf("file:///a.pdf","https://a:b@host/a.zip","https://host/?name=a.apk","https://host/frame.html","blob:https://host/v.mp4"))
            assertFalse(directFileLink(s))
    }
    @Test fun oldResponseCannotReenterNextPage() {
        val reg = PerTabMediaRegistry()
        val first = reg.beginNavigation(1)
        val old = MediaClassifier.classify("https://cdn.invalid/a.mp4","Network")!!
        reg.record(1,old,first)
        val next = reg.beginNavigation(1)
        val fresh = MediaClassifier.classify("https://cdn.invalid/b.mp4","Network")!!
        reg.record(1,fresh,next)
        assertEquals(listOf(fresh),reg.record(1,old,first))
    }
}

class DownloadPageTest {
    @Test fun attachmentKeepsTheDocumentButNotAnUnrelatedPage() {
        val page = "https://example.org/show"
        val file = "https://cdn.invalid/download"
        assertEquals(page,retainedPage(file,file,page,page))
        assertNull(retainedPage(file,file,"https://example.org/new",page))
        assertNull(retainedPage(page,file,page,page))
    }
}
