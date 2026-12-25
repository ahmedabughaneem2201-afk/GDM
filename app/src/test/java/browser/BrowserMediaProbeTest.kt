package com.abdallahaler.admglass.browser

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import kotlin.concurrent.thread

/**
 * Localhost loopback fixture tests for `BrowserMediaProbeScheduler` (META-01):
 * Verifies HEAD metadata probing, 405 -> Range bytes=0-1 fallback parsing `Content-Range` total
 * (NEVER taking the 2-byte sample as total!), HTTP 429 Retry-After backoff, HTML rejection,
 * and HLS master manifest variant extraction without any external internet dependency.
 */
class BrowserMediaProbeTest {

    private fun cand(url: String, cat: MediaCategory, filename: String, ext: String) = MediaCandidate(
        id = url,
        discoveryIndex = 1,
        url = url,
        originalFilename = filename,
        displayTitle = filename,
        rawTechnicalName = filename,
        titleSource = TitleSource.URL_FILENAME,
        isTitleEstimated = false,
        category = cat,
        containerExt = ext,
        source = "TEST",
    )

    private fun startFixtureServer(
        handler: (method: String, path: String, headers: Map<String, String>) -> String,
    ): Pair<ServerSocket, String> {
        val server = ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))
        val baseUrl = "http://127.0.0.1:${server.localPort}"
        thread(isDaemon = true, name = "probe-fixture-${server.localPort}") {
            while (!server.isClosed) {
                val sock = try {
                    server.accept()
                } catch (_: Throwable) {
                    break
                }
                thread(isDaemon = true) {
                    sock.use { s ->
                        val reader = BufferedReader(InputStreamReader(s.getInputStream()))
                        val reqLine = reader.readLine() ?: return@use
                        val parts = reqLine.split(' ')
                        val method = parts.getOrNull(0) ?: "GET"
                        val path = parts.getOrNull(1) ?: "/"
                        val headers = LinkedHashMap<String, String>()
                        while (true) {
                            val line = reader.readLine() ?: break
                            if (line.isEmpty()) break
                            val idx = line.indexOf(':')
                            if (idx > 0) {
                                headers[line.substring(0, idx).trim().lowercase()] = line.substring(idx + 1).trim()
                            }
                        }
                        val resp = handler(method, path, headers)
                        s.getOutputStream().write(resp.toByteArray(Charsets.UTF_8))
                        s.getOutputStream().flush()
                    }
                }
            }
        }
        return server to baseUrl
    }

    @Test
    fun parseContentRangeTotalHandlesValidAndWildcardRanges() {
        assertEquals(427_819_008L, BrowserMediaProbeScheduler.parseContentRangeTotal("bytes 0-1/427819008"))
        assertEquals(1024L, BrowserMediaProbeScheduler.parseContentRangeTotal("bytes 0-0/1024"))
        assertEquals(null, BrowserMediaProbeScheduler.parseContentRangeTotal("bytes 0-1/*"))
        assertEquals(null, BrowserMediaProbeScheduler.parseContentRangeTotal(null))
    }

    @Test
    fun meta01_probeSchedulerHandlesHeadRangeFallbackHtmlRejectAndRateLimit() = runBlocking {
        val (server, baseUrl) = startFixtureServer { method, path, headers ->
            when (path) {
                "/exact.mp4" -> buildString {
                    append("HTTP/1.1 200 OK\r\n")
                    append("Content-Type: video/mp4\r\n")
                    append("Content-Length: 46766490\r\n")
                    append("Accept-Ranges: bytes\r\n")
                    append("Content-Disposition: attachment; filename=\"lecture_hd.mp4\"\r\n")
                    append("Connection: close\r\n\r\n")
                }

                "/range-only.bin" -> {
                    if (method == "HEAD") {
                        "HTTP/1.1 405 Method Not Allowed\r\nConnection: close\r\n\r\n"
                    } else if (headers["range"] == "bytes=0-1") {
                        buildString {
                            append("HTTP/1.1 206 Partial Content\r\n")
                            append("Content-Type: application/pdf\r\n")
                            append("Content-Length: 2\r\n")
                            append("Content-Range: bytes 0-1/9437184\r\n")
                            append("Accept-Ranges: bytes\r\n")
                            append("Connection: close\r\n\r\n")
                            append("%P")
                        }
                    } else {
                        "HTTP/1.1 400 Bad Request\r\nConnection: close\r\n\r\n"
                    }
                }

                "/fake-html.mp4" -> buildString {
                    append("HTTP/1.1 200 OK\r\n")
                    append("Content-Type: text/html; charset=utf-8\r\n")
                    append("Content-Length: 1500\r\n")
                    append("Connection: close\r\n\r\n")
                }

                "/rate-limited.mp4" -> buildString {
                    append("HTTP/1.1 429 Too Many Requests\r\n")
                    append("Retry-After: 1\r\n")
                    append("Connection: close\r\n\r\n")
                }

                "/master.m3u8" -> {
                    val body = """
                        #EXTM3U
                        #EXT-X-STREAM-INF:BANDWIDTH=3200000,RESOLUTION=1280x720
                        720p.m3u8
                        #EXT-X-STREAM-INF:BANDWIDTH=6400000,RESOLUTION=1920x1080
                        1080p.m3u8
                    """.trimIndent()
                    buildString {
                        append("HTTP/1.1 200 OK\r\n")
                        append("Content-Type: application/vnd.apple.mpegurl\r\n")
                        append("Content-Length: ${body.toByteArray().size}\r\n")
                        append("Connection: close\r\n\r\n")
                        append(body)
                    }
                }

                else -> "HTTP/1.1 404 Not Found\r\nConnection: close\r\n\r\n"
            }
        }

        try {
            val scheduler = BrowserMediaProbeScheduler(maxConcurrent = 2)

            // 1. HEAD exact metadata + Content-Disposition; server claims Accept-Ranges on HEAD but replies 200 to Range 0-1
            val headOutcome = scheduler.probe(cand("$baseUrl/exact.mp4", MediaCategory.VIDEO, "exact.mp4", "mp4"))
            assertEquals(DownloadEligibility.READY, headOutcome.eligibility)
            assertEquals(46_766_490L, headOutcome.sizeBytes)
            assertEquals(SizeKind.EXACT, headOutcome.sizeKind)
            assertEquals(false, headOutcome.resumable)
            assertEquals(ResumeStatus.UNSUPPORTED, headOutcome.resumeStatus)
            assertEquals("video/mp4", headOutcome.mimeType)
            assertTrue(headOutcome.contentDisposition?.contains("lecture_hd.mp4") == true)

            // 2. HEAD 405 -> Range: bytes=0-1 -> MUST read Content-Range total (9,437,184), NOT 2!
            val rangeOutcome = scheduler.probe(cand("$baseUrl/range-only.bin", MediaCategory.DOCUMENT, "range-only.bin", "pdf"))
            assertEquals(DownloadEligibility.READY, rangeOutcome.eligibility)
            assertEquals(9_437_184L, rangeOutcome.sizeBytes)
            assertEquals(SizeKind.EXACT, rangeOutcome.sizeKind)
            assertEquals(true, rangeOutcome.resumable)
            assertEquals(ResumeStatus.VERIFIED_206, rangeOutcome.resumeStatus)
            assertEquals("application/pdf", rangeOutcome.mimeType)

            // 3. HTML response on a .mp4 URL MUST be rejected (isHtmlRejection = true)
            val htmlOutcome = scheduler.probe(cand("$baseUrl/fake-html.mp4", MediaCategory.VIDEO, "fake-html.mp4", "mp4"))
            assertTrue(htmlOutcome.isHtmlRejection)
            assertEquals(DownloadEligibility.UNSUPPORTED, htmlOutcome.eligibility)

            // 4. HTTP 429 MUST honor Retry-After and settle cleanly to ACCESS_RESTRICTED after bounded retry
            val limitedOutcome = scheduler.probe(cand("$baseUrl/rate-limited.mp4", MediaCategory.VIDEO, "rate-limited.mp4", "mp4"))
            assertEquals(DownloadEligibility.ACCESS_RESTRICTED, limitedOutcome.eligibility)

            // 5. HLS master playlist returns grouped variants
            val hlsOutcome = scheduler.probe(cand("$baseUrl/master.m3u8", MediaCategory.STREAM, "master.m3u8", "m3u8"))
            assertEquals(DownloadEligibility.READY, hlsOutcome.eligibility)
            assertEquals(2, hlsOutcome.variants.size)
            assertEquals(1080, hlsOutcome.variants.first().heightPx)
        } finally {
            server.close()
        }
    }
}
