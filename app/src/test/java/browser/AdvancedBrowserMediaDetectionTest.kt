package com.abdallahaler.admglass.browser

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import kotlin.concurrent.thread

/**
 * Functional acceptance tests for the Advanced Browser Media Detection Engine (Prompt #2 §12):
 * - Direct MP4 + thumbnail separation (images NEVER appear in Videos tab!)
 * - Multi-quality HLS (.m3u8) with FPS, codecs, audio/subtitle tracks, VOD vs Live
 * - MPEG-DASH (.mpd) with separate video & audio AdaptationSets (isSeparateAudio=true) + subtitles
 * - Strict suppression of .ts / .m4s segments as standalone videos
 * - Honest MSE / Blob playback classification & manifest superseding
 * - VTT/SRT subtitle classification into Subtitles tab
 * - Site-specific recognition (YouTube Video vs Playlist vs Home, Vimeo, SoundCloud, DRM-only Netflix)
 * - Per-tab isolation & SPA navigation generation reset (no stale or reload duplicates)
 */
class AdvancedBrowserMediaDetectionTest {

    private fun startFixtureServer(
        handler: (method: String, path: String) -> String,
    ): Pair<ServerSocket, String> {
        val server = ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))
        val baseUrl = "http://127.0.0.1:${server.localPort}"
        thread(isDaemon = true, name = "browser-adv-fixture-${server.localPort}") {
            while (!server.isClosed) {
                val sock = try { server.accept() } catch (_: Throwable) { break }
                thread(isDaemon = true) {
                    sock.use { s ->
                        val reader = BufferedReader(InputStreamReader(s.getInputStream()))
                        val reqLine = reader.readLine() ?: return@use
                        val parts = reqLine.split(' ')
                        val method = parts.getOrNull(0) ?: "GET"
                        val path = parts.getOrNull(1) ?: "/"
                        while (true) {
                            val line = reader.readLine() ?: break
                            if (line.isEmpty()) break
                        }
                        val resp = handler(method, path)
                        s.getOutputStream().write(resp.toByteArray(Charsets.UTF_8))
                        s.getOutputStream().flush()
                    }
                }
            }
        }
        return server to baseUrl
    }

    @Test
    fun thumbnailsAndTrackersExcludedFromVideosTab_keptInImagesOrDropped() {
        val page = "https://watch.example.com/episode/1"
        val video = MediaClassifier.classify(
            rawUrl = "https://cdn.example.com/media/Fog.Hill.S01E01.1080p.mp4",
            source = "DOM",
            sourcePage = page,
            domHint = DomMediaHint(
                url = "https://cdn.example.com/media/Fog.Hill.S01E01.1080p.mp4",
                elementKind = "video",
                poster = "https://cdn.example.com/thumbs/poster_hq.jpg",
                durationSec = 1440L,
                widthPx = 1920,
                heightPx = 1080,
                pageTitle = "Fog Hill Episode 1",
                isPrimaryMedia = true,
            ),
        )
        val thumb = MediaClassifier.classify(
            rawUrl = "https://cdn.example.com/thumbs/poster_hq.jpg",
            source = "DOM",
            sourcePage = page,
            domHint = DomMediaHint(
                url = "https://cdn.example.com/thumbs/poster_hq.jpg",
                elementKind = "img",
                widthPx = 640,
                heightPx = 360,
            ),
        )
        val tracker = MediaClassifier.classify("https://www.google-analytics.com/collect?v=2", source = "Network", sourcePage = page)
        val css = MediaClassifier.classify("https://cdn.example.com/assets/app.css", source = "Network", sourcePage = page)
        val js = MediaClassifier.classify("https://cdn.example.com/assets/player.js", source = "Network", sourcePage = page)
        val tsSeg = MediaClassifier.classify("https://cdn.example.com/hls/seg_0001.ts", source = "Network", sourcePage = page)
        val m4sSeg = MediaClassifier.classify("https://cdn.example.com/dash/video_chunk_12.m4s", source = "Network", sourcePage = page)
        val vttSub = MediaClassifier.classify(
            rawUrl = "https://cdn.example.com/subs/arabic.vtt",
            source = "DOM",
            sourcePage = page,
            domHint = DomMediaHint(url = "https://cdn.example.com/subs/arabic.vtt", elementKind = "track", title = "Arabic", srclang = "ar"),
        )

        assertNotNull(video)
        assertNotNull(thumb)
        assertNotNull(vttSub)
        assertNull("Trackers must be rejected", tracker)
        assertNull("CSS must be rejected", css)
        assertNull("JS must be rejected", js)
        assertNull("HLS .ts segment must NEVER appear as standalone video", tsSeg)
        assertNull("DASH .m4s segment must NEVER appear as standalone video", m4sSeg)

        assertTrue(video!!.category.matchesTab(ExplorerTabFilter.VIDEOS))
        assertTrue(video.isVideoLike)
        assertFalse("Thumbnails MUST NOT appear in Videos tab", thumb!!.category.matchesTab(ExplorerTabFilter.VIDEOS))
        assertFalse(thumb.isVideoLike)
        assertTrue("Thumbnails stay in Images tab", thumb.category.matchesTab(ExplorerTabFilter.IMAGES))
        assertEquals(MediaCategory.SUBTITLE, vttSub!!.category)
        assertTrue(vttSub.category.matchesTab(ExplorerTabFilter.SUBTITLES))
    }

    @Test
    fun hlsAndDashManifestProbing_extractsQualitiesFpsCodecsSeparateAudioSubtitlesAndLiveStatus() = runBlocking {
        val hlsMaster = """
            #EXTM3U
            #EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="aud",NAME="Arabic",LANGUAGE="ar",URI="audio_ar.m3u8"
            #EXT-X-MEDIA:TYPE=SUBTITLES,GROUP-ID="subs",NAME="Arabic VTT",LANGUAGE="ar",URI="subs_ar.m3u8"
            #EXT-X-STREAM-INF:BANDWIDTH=6000000,RESOLUTION=1920x1080,FRAME-RATE=60.000,CODECS="avc1.640028,mp4a.40.2",AUDIO="aud"
            v1080.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=2800000,RESOLUTION=1280x720,FRAME-RATE=30.000,CODECS="avc1.4d401f,mp4a.40.2",AUDIO="aud"
            v720.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=900000,RESOLUTION=640x360,FRAME-RATE=24.000,CODECS="avc1.42c01e,mp4a.40.2"
            v360.m3u8
        """.trimIndent()

        val dashMpd = """
            <?xml version="1.0" encoding="UTF-8"?>
            <MPD type="static" mediaPresentationDuration="PT24M10S">
              <Period>
                <AdaptationSet mimeType="video/mp4">
                  <Representation id="v1080" width="1920" height="1080" frameRate="60" bandwidth="5000000" codecs="av01.0.08M.08"/>
                  <Representation id="v720" width="1280" height="720" frameRate="30" bandwidth="2500000" codecs="avc1.64001f"/>
                </AdaptationSet>
                <AdaptationSet mimeType="audio/mp4" lang="ar">
                  <Representation id="a1" bandwidth="192000" codecs="mp4a.40.2"/>
                </AdaptationSet>
                <AdaptationSet mimeType="text/vtt" lang="ar">
                  <Representation id="s1"><BaseURL>arabic.vtt</BaseURL></Representation>
                </AdaptationSet>
              </Period>
            </MPD>
        """.trimIndent()

        val liveHls = """
            #EXTM3U
            #EXT-X-VERSION:3
            #EXT-X-TARGETDURATION:4
            #EXT-X-MEDIA-SEQUENCE:99120
            #EXTINF:4.0,
            chunk_99120.ts
            #EXTINF:4.0,
            chunk_99121.ts
        """.trimIndent()

        val (server, baseUrl) = startFixtureServer { _, path ->
            when (path) {
                "/master.m3u8" -> "HTTP/1.1 200 OK\r\nContent-Type: application/vnd.apple.mpegurl\r\nConnection: close\r\n\r\n$hlsMaster"
                "/manifest.mpd" -> "HTTP/1.1 200 OK\r\nContent-Type: application/dash+xml\r\nConnection: close\r\n\r\n$dashMpd"
                "/live.m3u8" -> "HTTP/1.1 200 OK\r\nContent-Type: application/vnd.apple.mpegurl\r\nConnection: close\r\n\r\n$liveHls"
                else -> "HTTP/1.1 404 Not Found\r\nConnection: close\r\n\r\n"
            }
        }
        try {
            val probe = BrowserMediaProbeScheduler(maxConcurrent = 2)

            // 1. Multi-quality HLS
            val hlsCand = MediaClassifier.classify("$baseUrl/master.m3u8", source = "Network", sourcePage = baseUrl)!!
            val hlsOut = probe.probe(hlsCand)
            assertEquals(StreamType.HLS_VOD, hlsOut.streamType)
            assertEquals(3, hlsOut.variants.size)
            assertEquals(1080, hlsOut.variants[0].heightPx)
            assertEquals(60.0, hlsOut.variants[0].fps!!, 0.01)
            assertEquals(1, hlsOut.audioTracks.size)
            assertEquals("ar", hlsOut.audioTracks[0].language)
            assertEquals(1, hlsOut.subtitleTracks.size)
            assertEquals(DownloadEligibility.READY, hlsOut.eligibility)

            // 2. DASH with separate video + audio tracks
            val dashCand = MediaClassifier.classify("$baseUrl/manifest.mpd", source = "Network", sourcePage = baseUrl)!!
            val dashOut = probe.probe(dashCand)
            assertEquals(StreamType.DASH_VOD, dashOut.streamType)
            assertEquals(1450L, dashOut.durationSec) // 24m10s
            val videoVariants = dashOut.variants.filter { !it.isAudioOnly }
            val audioOnlyVariants = dashOut.variants.filter { it.isAudioOnly }
            assertEquals(2, videoVariants.size)
            assertEquals(1, audioOnlyVariants.size)
            assertTrue("Separate DASH video track MUST flag isSeparateAudio=true", videoVariants[0].isSeparateAudio)
            assertFalse("Video-only DASH track MUST NOT pretend hasAudio=true", videoVariants[0].hasAudio)
            assertEquals(1, dashOut.audioTracks.size)
            assertEquals(1, dashOut.subtitleTracks.size)

            // 3. Live HLS (no #EXT-X-ENDLIST)
            val liveCand = MediaClassifier.classify("$baseUrl/live.m3u8", source = "Network", sourcePage = baseUrl)!!
            val liveOut = probe.probe(liveCand)
            assertEquals(StreamType.HLS_LIVE, liveOut.streamType)
            assertEquals(DownloadEligibility.LIVE_STREAM, liveOut.eligibility)
        } finally {
            server.close()
        }
    }

    @Test
    fun mseBlobPlayback_isHonestlyClassifiedAndSupersededWhenRealManifestArrives() {
        val registry = PerTabMediaRegistry()
        val page = "https://player.example.com/watch/42"

        val blobCand = MediaClassifier.classify(
            rawUrl = "blob:https://player.example.com/550e8400-e29b-41d4-a716-446655440000",
            source = "DOM",
            sourcePage = page,
            domHint = DomMediaHint(
                url = "blob:https://player.example.com/550e8400-e29b-41d4-a716-446655440000",
                elementKind = "video",
                pageTitle = "Episode 42 Player",
                durationSec = 1200L,
                isPrimaryMedia = true,
                isBlobMse = true,
            ),
        )
        assertNotNull(blobCand)
        assertEquals(StreamType.MSE_BLOB_ONLY, blobCand!!.streamType)
        assertEquals(DownloadEligibility.MSE_NO_DIRECT_SOURCE, blobCand.eligibility)

        val gen = registry.currentGeneration(1)
        registry.record(1, blobCand, expectedGeneration = gen)
        assertEquals(1, registry.list(1).size)

        // When the real HLS manifest is observed, it replaces the temporary blob entry!
        val realManifest = MediaClassifier.classify(
            rawUrl = "https://cdn.example.com/ep42/master.m3u8",
            source = "LiveNet",
            sourcePage = page,
            mimeType = "application/vnd.apple.mpegurl",
        )!!
        val after = registry.record(1, realManifest, expectedGeneration = gen)
        assertEquals(1, after.size)
        assertEquals(StreamType.HLS_VOD, after.first().streamType)
        assertEquals(DownloadEligibility.READY, after.first().eligibility)
    }

    @Test
    fun siteRecognizerAndSpaTabIsolation_workAccurately() {
        // Site recognition
        val ytVideo = BrowserSiteRecognizer.recognize("https://m.youtube.com/watch?v=dQw4w9WgXcQ")
        assertNotNull(ytVideo)
        assertEquals(RecognizedSiteKind.VIDEO_PAGE, ytVideo!!.kind)
        assertEquals("YouTube", ytVideo.platformName)
        assertTrue(ytVideo.supportsDownloadViaExtractor)

        val ytPlaylist = BrowserSiteRecognizer.recognize("https://www.youtube.com/playlist?list=PL1234567890")
        assertNotNull(ytPlaylist)
        assertEquals(RecognizedSiteKind.PLAYLIST_PAGE, ytPlaylist!!.kind)

        assertNull("YouTube homepage is NOT a video", BrowserSiteRecognizer.recognize("https://m.youtube.com/"))

        val netflix = BrowserSiteRecognizer.recognize("https://www.netflix.com/watch/80057281")
        assertNotNull(netflix)
        assertEquals(RecognizedSiteKind.DRM_PROTECTED_PLATFORM, netflix!!.kind)
        assertFalse("DRM platform must NEVER be marked downloadable", netflix.supportsDownloadViaExtractor)
        assertNotNull(netflix.restrictionReasonEn)

        // Per-tab & SPA navigation isolation
        val registry = PerTabMediaRegistry()
        val g1 = registry.currentGeneration(1)
        val g2 = registry.currentGeneration(2)
        val v1 = MediaClassifier.classify("https://cdn.example.com/tab1_video.mp4", source = "DOM", sourcePage = "https://a.test")!!
        val v2 = MediaClassifier.classify("https://cdn.example.com/tab2_video.mp4", source = "DOM", sourcePage = "https://b.test")!!
        registry.record(1, v1, g1)
        registry.record(2, v2, g2)
        assertEquals(1, registry.list(1).size)
        assertEquals(1, registry.list(2).size)
        assertNotEquals(registry.list(1).first().url, registry.list(2).first().url)

        // SPA navigation on tab 1 resets tab 1 without touching tab 2 or duplicating on reload
        val g1Next = registry.beginNavigation(1)
        assertEquals(0, registry.list(1).size)
        assertEquals(1, registry.list(2).size)
        // Stale event from old generation is rejected
        registry.record(1, v1, expectedGeneration = g1)
        assertEquals(0, registry.list(1).size)
        // Fresh event recorded once even if reported twice
        registry.record(1, v1, expectedGeneration = g1Next)
        registry.record(1, v1, expectedGeneration = g1Next)
        assertEquals(1, registry.list(1).size)
    }
}
