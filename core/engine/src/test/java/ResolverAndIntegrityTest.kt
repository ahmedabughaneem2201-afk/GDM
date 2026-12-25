package com.abdallahaler.admglass.engine

import org.junit.Assert.*
import org.junit.Test

class ResolverAndIntegrityTest {
    @Test fun routesVideoPlatformsToMediaExtractor() {
        val urls = listOf(
            "https://youtu.be/DfmFviMYCUY?si=EKkAOJNcJjmdAubm",
            "https://www.youtube.com/watch?v=dQw4w9WgXcQ",
            "https://www.youtube.com/shorts/abc123",
            "https://www.instagram.com/reel/Cx12345/",
            "https://www.tiktok.com/@user/video/12345",
            "https://x.com/user/status/12345",
            "https://vimeo.com/123456",
            "https://soundcloud.com/artist/track",
        )
        urls.forEach { u ->
            val r = UrlResolver.resolve(u)
            assertNotNull("Expected resolved route for $u", r)
            assertEquals("Expected MEDIA_EXTRACTOR for $u", RouteKind.MEDIA_EXTRACTOR, r!!.kind)
        }
    }

    @Test fun routesHlsDashDriveAndDirect() {
        assertEquals(RouteKind.HLS, UrlResolver.resolve("https://cdn.example.com/live/master.m3u8")?.kind)
        assertEquals(RouteKind.DASH, UrlResolver.resolve("https://cdn.example.com/vod/manifest.mpd")?.kind)
        val drive = UrlResolver.resolve("https://drive.google.com/file/d/1AbCdEfGhIjKlMnOpQrStUvWxYz/view?usp=sharing")
        assertEquals(RouteKind.GOOGLE_DRIVE, drive?.kind)
        assertTrue(drive!!.resolvedUrl.contains("id=1AbCdEfGhIjKlMnOpQrStUvWxYz"))
        assertEquals(RouteKind.DIRECT, UrlResolver.resolve("https://example.com/archive.zip")?.kind)
    }

    @Test fun rejectsHtmlFakeVideoDownload() {
        val html = "<!DOCTYPE html><html><head><title>YouTube</title></head><body></body></html>".toByteArray()
        val report = FileIntegrityValidator.validateHeader(html, "DfmFviMYCUY.mp4", expectMedia = true)
        assertFalse(report.valid)
        assertEquals("html", report.detectedKind)
    }

    @Test fun acceptsValidMp4MkvAndZipMagicBytes() {
        val mp4 = byteArrayOf(0, 0, 0, 24, 'f'.code.toByte(), 't'.code.toByte(), 'y'.code.toByte(), 'p'.code.toByte(), 'i'.code.toByte(), 's'.code.toByte(), 'o'.code.toByte(), 'm'.code.toByte())
        val mkv = byteArrayOf(0x1A, 0x45, 0xDF.toByte(), 0xA3.toByte(), 0, 0)
        val zip = byteArrayOf('P'.code.toByte(), 'K'.code.toByte(), 3, 4, 0, 0)
        assertTrue(FileIntegrityValidator.validateHeader(mp4, "video.mp4", expectMedia = true).valid)
        assertEquals("mp4", FileIntegrityValidator.detectMagic(mp4))
        assertTrue(FileIntegrityValidator.validateHeader(mkv, "movie.mkv", expectMedia = true).valid)
        assertEquals("mkv/webm", FileIntegrityValidator.detectMagic(mkv))
        assertTrue(FileIntegrityValidator.validateHeader(zip, "files.zip", expectMedia = false).valid)
    }
}
