package com.abdallahaler.admglass.downloads

import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.Assert.*
import org.junit.Test
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

class SubtitlePipelineTest {

    @Test
    fun specParser_neverInjectsDefaultArEnWhenEmpty() {
        assertNull(SubtitleSpecParser.parse("bestvideo+bestaudio/best"))
        assertNull(SubtitleSpecParser.parse("subs::srt"))
        assertNull(SubtitleSpecParser.parse("best|subs=:srt"))

        val explicit = SubtitleSpecParser.parse("bestvideo+bestaudio|subs=ar,en:vtt:embed")
        assertNotNull(explicit)
        assertEquals(listOf("ar", "en"), explicit!!.langs)
        assertEquals("vtt", explicit.format)
        assertTrue(explicit.embed)
        assertEquals("bestvideo+bestaudio", SubtitleSpecParser.stripSubtitlesFromSelector("bestvideo+bestaudio|subs=ar,en:vtt:embed"))
    }

    @Test
    fun subtitleValidator_acceptsRealSrtVttAssAndRejectsHtml() {
        val dir = java.nio.file.Files.createTempDirectory("sub_val").toFile()
        try {
            val srt = File(dir, "ok.srt").apply { writeText("1\n00:00:01,000 --> 00:00:03,000\nمرحبا بكم\n") }
            val vtt = File(dir, "ok.vtt").apply { writeText("WEBVTT\n\n00:00:01.000 --> 00:00:03.000\nHello\n") }
            val ass = File(dir, "ok.ass").apply { writeText("[Script Info]\nTitle: Test\n[Events]\nDialogue: 0,0:00:01.00,0:00:03.00,Default,,0,0,0,,Hi\n") }
            val html = File(dir, "bad.srt").apply { writeText("<!DOCTYPE html><html><body>HTTP Error 429 Too Many Requests</body></html>") }
            val empty = File(dir, "empty.srt").apply { writeText("   ") }

            assertTrue(SubtitleValidator.validate(srt, "srt").first)
            assertTrue(SubtitleValidator.validate(vtt, "vtt").first)
            assertTrue(SubtitleValidator.validate(ass, "ass").first)
            assertFalse(SubtitleValidator.validate(html, "srt").first)
            assertFalse(SubtitleValidator.validate(empty, "srt").first)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun errorTranslator_distinguishesSubtitle429FromVideoAndMergeErrors() {
        val sub429 = ErrorTranslator.translate("ERROR: Unable to download video subtitles for 'ar': HTTP Error 429: Too Many Requests", arabic = true)
        assertEquals(ErrorCategory.SUBTITLE_RATE_LIMITED, sub429.category)
        assertTrue(sub429.userMessage.contains("429"))

        val mergeErr = ErrorTranslator.translate("ERROR: Postprocessing: FFmpeg mux failed", arabic = false)
        assertEquals(ErrorCategory.MERGE_FAILED, mergeErr.category)

        val general429 = ErrorTranslator.translate("HTTP Error 429: Too Many Requests", arabic = false)
        assertEquals(ErrorCategory.PLATFORM_RATE_LIMITED, general429.category)
    }

    @Test
    fun loopbackSubtitle429Recovery_honorsRetryAfterAndSupportsPartialSuccess() = runBlocking {
        val arHits = AtomicInteger(0)
        val frHits = AtomicInteger(0)
        val server = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
        val port = server.localPort
        val running = java.util.concurrent.atomic.AtomicBoolean(true)
        val t = thread(isDaemon = true) {
            while (running.get() && !server.isClosed) {
                val sock = runCatching { server.accept() }.getOrNull() ?: break
                runCatching {
                    val reader = BufferedReader(InputStreamReader(sock.getInputStream()))
                    val req = reader.readLine().orEmpty()
                    val os = sock.getOutputStream()
                    when {
                        req.contains("/en.vtt") -> {
                            val body = "WEBVTT\n\n00:00:01.000 --> 00:00:03.000\nEnglish Line\n"
                            os.write("HTTP/1.1 200 OK\r\nContent-Length: ${body.toByteArray().size}\r\nConnection: close\r\n\r\n$body".toByteArray())
                        }
                        req.contains("/ar.srt") -> {
                            val hit = arHits.incrementAndGet()
                            if (hit == 1) {
                                os.write("HTTP/1.1 429 Too Many Requests\r\nRetry-After: 1\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
                            } else {
                                val body = "1\n00:00:01,000 --> 00:00:04,000\nترجمة عربية صالحة\n"
                                os.write("HTTP/1.1 200 OK\r\nContent-Length: ${body.toByteArray().size}\r\nConnection: close\r\n\r\n$body".toByteArray())
                            }
                        }
                        req.contains("/fr.srt") -> {
                            frHits.incrementAndGet()
                            os.write("HTTP/1.1 429 Too Many Requests\r\nRetry-After: 1\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
                        }
                        else -> {
                            val html = "<!DOCTYPE html><html><body>Rate Limited</body></html>"
                            os.write("HTTP/1.1 200 OK\r\nContent-Length: ${html.toByteArray().size}\r\nConnection: close\r\n\r\n$html".toByteArray())
                        }
                    }
                    os.flush()
                    sock.close()
                }
            }
        }

        val dir = java.nio.file.Files.createTempDirectory("sub429_test").toFile()
        try {
            val client = OkHttpClient()
            val en = SubtitleRetryPolicy.downloadDirectSubtitleWithPolicy(client, "http://127.0.0.1:$port/en.vtt", "en", "vtt", File(dir, "v.en.vtt"), maxAttempts = 2, baseDelayScaleMs = 50L)
            val ar = SubtitleRetryPolicy.downloadDirectSubtitleWithPolicy(client, "http://127.0.0.1:$port/ar.srt", "ar", "srt", File(dir, "v.ar.srt"), maxAttempts = 2, baseDelayScaleMs = 50L)
            val fr = SubtitleRetryPolicy.downloadDirectSubtitleWithPolicy(client, "http://127.0.0.1:$port/fr.srt", "fr", "srt", File(dir, "v.fr.srt"), maxAttempts = 2, baseDelayScaleMs = 50L)
            val bad = SubtitleRetryPolicy.downloadDirectSubtitleWithPolicy(client, "http://127.0.0.1:$port/bad.srt", "bad", "srt", File(dir, "v.bad.srt"), maxAttempts = 2, baseDelayScaleMs = 50L)

            assertEquals(SubtitleTrackStatus.SUCCEEDED, en.status)
            assertEquals(SubtitleTrackStatus.SUCCEEDED, ar.status)
            assertEquals(2, ar.attemptsUsed)
            assertEquals(SubtitleTrackStatus.RATE_LIMITED_429, fr.status)
            assertEquals(2, frHits.get()) // Bounded! Never infinite!
            assertEquals(SubtitleTrackStatus.INVALID_HTML, bad.status)
            assertFalse(File(dir, "v.bad.srt").exists()) // Rejected HTML deleted!

            val batch = SubtitleBatchResult(listOf(en, ar, fr, bad), listOfNotNull(en.file, ar.file), hadRateLimit429 = true)
            assertTrue(batch.partialSuccess)
            assertEquals(2, batch.downloadedFiles.size) // Both EN & AR saved!
        } finally {
            running.set(false)
            runCatching { server.close() }
            runCatching { t.join(300) }
            dir.deleteRecursively()
        }
    }
}
