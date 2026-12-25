package com.abdallahaler.admglass.engine.batch

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.io.BufferedReader
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import kotlin.concurrent.thread

/**
 * Localhost loopback acceptance tests for Section 15 network, recovery, metadata, and real container parsing:
 * - Servers rejecting HEAD (405) + >4GB (5 GiB) Range 206 Content-Range
 * - Servers ignoring Range (returning 200 full stream) -> immediate abort & ResumeCapability.NOT_SUPPORTED
 * - Unknown file size (`*`), expired signed URLs (410 / 403), HTML rejection, HTTP 429 Retry-After
 * - DownloadRecoveryManager: compatible 64-byte head + size match vs incompatible size/bytes rejection
 * - Real Matroska (MKV EBML) & MP4 (ISO BMFF) verified audio + Arabic/English subtitle track inspection
 * - MetadataResolver: real match parsing (verifying zero download URLs leaked), mismatch rejection, and HTTP 500 fallback
 */
class SmartBatchNetworkAcceptanceTest {

    private fun startBinaryFixtureServer(
        handler: (method: String, path: String, headers: Map<String, String>) -> ByteArray,
    ): Pair<ServerSocket, String> {
        val server = ServerSocket(0, 32, InetAddress.getByName("127.0.0.1"))
        val baseUrl = "http://127.0.0.1:${server.localPort}"
        thread(isDaemon = true, name = "batch-fixture-${server.localPort}") {
            while (!server.isClosed) {
                val sock = try { server.accept() } catch (_: Throwable) { break }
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
                            if (idx > 0) headers[line.substring(0, idx).trim().lowercase()] = line.substring(idx + 1).trim()
                        }
                        val payload = handler(method, path, headers)
                        runCatching {
                            s.getOutputStream().write(payload)
                            s.getOutputStream().flush()
                        }
                    }
                }
            }
        }
        return server to baseUrl
    }

    /** Builds a real, standards-compliant minimal Matroska (MKV) binary containing AV1 video, Chinese AAC audio, and Arabic ASS + English SRT subtitles. */
    private fun buildSyntheticMkvWithMultiSubtitles(): ByteArray {
        fun vintSize(len: Int): ByteArray = if (len < 127) byteArrayOf((0x80 or len).toByte()) else byteArrayOf((0x40 or (len shr 8)).toByte(), (len and 0xFF).toByte())
        fun el(idBytes: ByteArray, body: ByteArray): ByteArray = idBytes + vintSize(body.size) + body
        fun trackEntry(type: Int, codec: String, lang: String, defaultFlag: Int, name: String): ByteArray {
            val body = ByteArrayOutputStream().apply {
                write(el(byteArrayOf(0x83.toByte()), byteArrayOf(type.toByte())))
                write(el(byteArrayOf(0x88.toByte()), byteArrayOf(defaultFlag.toByte())))
                write(el(byteArrayOf(0x86.toByte()), codec.toByteArray(Charsets.UTF_8)))
                write(el(byteArrayOf(0x22, 0xB5.toByte(), 0x9C.toByte()), lang.toByteArray(Charsets.UTF_8)))
                write(el(byteArrayOf(0x53, 0x6E), name.toByteArray(Charsets.UTF_8)))
            }.toByteArray()
            return el(byteArrayOf(0xAE.toByte()), body)
        }

        val tracksBody = ByteArrayOutputStream().apply {
            write(trackEntry(1, "V_AV1", "und", 1, "Main Video"))
            write(trackEntry(2, "A_AAC", "zho", 1, "Chinese Original"))
            write(trackEntry(17, "S_TEXT/ASS", "ara", 1, "Arabic AMS"))
            write(trackEntry(17, "S_TEXT/UTF8", "eng", 0, "English"))
        }.toByteArray()

        return ByteArrayOutputStream().apply {
            // EBML Header (0x1A45DFA3) with small body
            write(el(byteArrayOf(0x1A, 0x45, 0xDF.toByte(), 0xA3.toByte()), byteArrayOf(0x42, 0x86.toByte(), 0x81.toByte(), 0x01)))
            // Segment -> Tracks (0x1654AE6B)
            write(el(byteArrayOf(0x16, 0x54, 0xAE.toByte(), 0x6B), tracksBody))
        }.toByteArray()
    }

    /** Builds a minimal ISO BMFF MP4 with `ftyp` + `moov` containing `vide` (av01) and `sbtl` (tx3g, ara). */
    private fun buildSyntheticMp4WithArabicSub(): ByteArray {
        fun box(fourCc: String, body: ByteArray): ByteArray {
            val size = body.size + 8
            return byteArrayOf(
                ((size shr 24) and 0xFF).toByte(),
                ((size shr 16) and 0xFF).toByte(),
                ((size shr 8) and 0xFF).toByte(),
                (size and 0xFF).toByte(),
            ) + fourCc.toByteArray(Charsets.US_ASCII) + body
        }
        fun packLang(iso3: String): ByteArray {
            val v = (((iso3[0].code - 0x60) and 0x1F) shl 10) or
                (((iso3[1].code - 0x60) and 0x1F) shl 5) or
                ((iso3[2].code - 0x60) and 0x1F)
            return byteArrayOf(((v shr 8) and 0xFF).toByte(), (v and 0xFF).toByte())
        }
        fun trak(handler: String, codec4cc: String, lang: String): ByteArray {
            val mdhdBody = ByteArray(20).apply {
                val p = packLang(lang)
                this[16] = p[0]; this[17] = p[1]
            }
            val hdlrBody = ByteArray(24).apply {
                handler.toByteArray(Charsets.US_ASCII).copyInto(this, 8)
            }
            val stsdBody = ByteArray(20).apply {
                codec4cc.toByteArray(Charsets.US_ASCII).copyInto(this, 12)
            }
            val mdia = box("mdia", box("mdhd", mdhdBody) + box("hdlr", hdlrBody) + box("minf", box("stbl", box("stsd", stsdBody))))
            return box("trak", mdia)
        }
        val ftyp = box("ftyp", "isom\u0000\u0000\u0002\u0000isom".toByteArray(Charsets.US_ASCII))
        val moov = box("moov", trak("vide", "av01", "und") + trak("soun", "mp4a", "jpn") + trak("sbtl", "tx3g", "ara"))
        return ftyp + moov
    }

    @Test
    fun preflightInspectsHeadRejectOver4GbNoRangeExpiredUnknown429AndTracks() = runBlocking {
        val fiveGb = 5L * 1024L * 1024L * 1024L
        val mkvBytes = buildSyntheticMkvWithMultiSubtitles()
        val sameFileBytes = ByteArray(256) { (it * 7 and 0xFF).toByte() }
        val diffFileBytes = ByteArray(256) { (0xFF - it).toByte() }

        val (server, baseUrl) = startBinaryFixtureServer { method, path, headers ->
            when {
                // 1. Server rejects HEAD (405) + returns >4GB total via Range 206 Content-Range
                path == "/over4gb.mkv" -> {
                    if (method == "HEAD") {
                        "HTTP/1.1 405 Method Not Allowed\r\nConnection: close\r\n\r\n".toByteArray()
                    } else {
                        (
                            "HTTP/1.1 206 Partial Content\r\n" +
                                "Content-Type: video/x-matroska\r\n" +
                                "Content-Length: 2\r\n" +
                                "Content-Range: bytes 0-1/$fiveGb\r\n" +
                                "ETag: \"v1-5gb\"\r\n" +
                                "Connection: close\r\n\r\n" +
                                "AB"
                            ).toByteArray()
                    }
                }
                // 2. Server does NOT support Range (returns 200 OK on Range GET) -> inspector MUST abort early!
                path == "/no-range.mp4" -> {
                    (
                        "HTTP/1.1 200 OK\r\n" +
                            "Content-Type: video/mp4\r\n" +
                            "Content-Length: 104857600\r\n" +
                            "Accept-Ranges: none\r\n" +
                            "Connection: close\r\n\r\n"
                        ).toByteArray()
                }
                // 3. Unknown size (`*`)
                path == "/unknown-size.bin" -> {
                    if (method == "HEAD") {
                        "HTTP/1.1 200 OK\r\nContent-Type: application/octet-stream\r\nConnection: close\r\n\r\n".toByteArray()
                    } else {
                        "HTTP/1.1 206 Partial Content\r\nContent-Type: application/octet-stream\r\nContent-Range: bytes 0-1/*\r\nContent-Length: 2\r\nConnection: close\r\n\r\nXY".toByteArray()
                    }
                }
                // 4. Expired signed URL
                path.startsWith("/expired.mkv") -> {
                    "HTTP/1.1 410 Gone\r\nConnection: close\r\n\r\n".toByteArray()
                }
                // 5. Rate limited 429
                path == "/rate429.mp4" -> {
                    "HTTP/1.1 429 Too Many Requests\r\nRetry-After: 1\r\nConnection: close\r\n\r\n".toByteArray()
                }
                // 6. Real MKV with multi-subtitle tracks over Range 206
                path == "/tracks.mkv" -> {
                    if (method == "HEAD") {
                        (
                            "HTTP/1.1 200 OK\r\n" +
                                "Content-Type: video/x-matroska\r\n" +
                                "Content-Length: ${mkvBytes.size}\r\n" +
                                "Accept-Ranges: bytes\r\n" +
                                "Connection: close\r\n\r\n"
                            ).toByteArray()
                    } else {
                        val range = headers["range"] ?: "bytes=0-1"
                        val endReq = range.substringAfter('-').toIntOrNull()?.coerceAtMost(mkvBytes.size - 1) ?: 1
                        val slice = mkvBytes.copyOfRange(0, endReq + 1)
                        (
                            "HTTP/1.1 206 Partial Content\r\n" +
                                "Content-Type: video/x-matroska\r\n" +
                                "Content-Length: ${slice.size}\r\n" +
                                "Content-Range: bytes 0-$endReq/${mkvBytes.size}\r\n" +
                                "Connection: close\r\n\r\n"
                            ).toByteArray() + slice
                    }
                }
                // 7. Recovery target (compatible vs mismatched)
                path == "/recovery-same.mkv" || path == "/recovery-diff.mkv" -> {
                    val data = if (path == "/recovery-same.mkv") sameFileBytes else diffFileBytes
                    if (method == "HEAD") {
                        "HTTP/1.1 200 OK\r\nContent-Type: video/x-matroska\r\nContent-Length: ${data.size}\r\nAccept-Ranges: bytes\r\nETag: \"same-tag\"\r\nConnection: close\r\n\r\n".toByteArray()
                    } else {
                        val endReq = headers["range"]?.substringAfter('-')?.toIntOrNull()?.coerceAtMost(data.size - 1) ?: 1
                        val slice = data.copyOfRange(0, endReq + 1)
                        "HTTP/1.1 206 Partial Content\r\nContent-Type: video/x-matroska\r\nContent-Length: ${slice.size}\r\nContent-Range: bytes 0-$endReq/${data.size}\r\nETag: \"same-tag\"\r\nConnection: close\r\n\r\n".toByteArray() + slice
                    }
                }
                else -> "HTTP/1.1 404 Not Found\r\nConnection: close\r\n\r\n".toByteArray()
            }
        }

        try {
            val inspector = LinkInspector(maxConcurrent = 4)

            // 1. HEAD rejected (405) + >4GB Long exact size + 206 confirmed
            val over4 = inspector.inspect("$baseUrl/over4gb.mkv")
            assertEquals(PreflightStatus.READY, over4.status)
            assertEquals(fiveGb, over4.sizeBytes)
            assertEquals(ResumeCapability.CONFIRMED_206, over4.resumeCapability)

            // 2. Server does not support Range
            val noRange = inspector.inspect("$baseUrl/no-range.mp4")
            assertEquals(PreflightStatus.READY, noRange.status)
            assertEquals(ResumeCapability.NOT_SUPPORTED, noRange.resumeCapability)

            // 3. Unknown size
            val unk = inspector.inspect("$baseUrl/unknown-size.bin")
            assertEquals(PreflightStatus.READY, unk.status)
            assertNull(unk.sizeBytes)

            // 4. Expired signed URL
            val exp = inspector.inspect("$baseUrl/expired.mkv?token=expired12345678901234567890")
            assertEquals(PreflightStatus.EXPIRED, exp.status)

            // 5. Rate limited 429
            val lim = inspector.inspect("$baseUrl/rate429.mp4")
            assertEquals(PreflightStatus.RATE_LIMITED, lim.status)

            // 6. Real pre-download Range MKV multi-subtitle verification (Arabic ASS + English SRT + Chinese AAC + AV1)
            val tracksProbe = inspector.inspect("$baseUrl/tracks.mkv")
            assertEquals(ResumeCapability.CONFIRMED_206, tracksProbe.resumeCapability)
            val summary = MediaTrackInspector.inspectRemotePreDownload("$baseUrl/tracks.mkv", "mkv", tracksProbe.resumeCapability, inspector)
            assertEquals(TrackVerificationStatus.VERIFIED_PRE_DOWNLOAD, summary.status)
            assertTrue(summary.hasVerifiedArabicSubtitle)
            assertTrue(summary.hasVerifiedEnglishSubtitle)
            assertEquals("AV1", summary.videoTracks.first().codec)
            assertEquals("zho", summary.audioTracks.first().language)
            assertEquals(2, summary.subtitleTracks.size)

            // Also verify MP4 local container track inspection
            val tmpMp4 = File.createTempFile("adm_test_", ".mp4").apply {
                writeBytes(buildSyntheticMp4WithArabicSub())
                deleteOnExit()
            }
            val mp4Summary = MediaTrackInspector.inspectLocalFile(tmpMp4)
            assertEquals(TrackVerificationStatus.VERIFIED_LOCAL_FILE, mp4Summary.status)
            assertTrue(mp4Summary.hasVerifiedArabicSubtitle)
            assertEquals("AV1", mp4Summary.videoTracks.first().codec)
            assertEquals("jpn", mp4Summary.audioTracks.first().language)

            // 7. DownloadRecoveryManager: compatible partial file resumes safely, mismatched head bytes BLOCKED!
            val partialFile = File.createTempFile("adm_partial_", ".part").apply {
                writeBytes(sameFileBytes.copyOfRange(0, 128))
                deleteOnExit()
            }
            val recovery = DownloadRecoveryManager(inspector)
            val safeRes = recovery.verifyReplacementLink(
                newUrl = "$baseUrl/recovery-same.mkv",
                expectedTotalBytes = sameFileBytes.size.toLong(),
                expectedEtag = "\"same-tag\"",
                expectedLastModified = null,
                partialFile = partialFile,
            )
            assertEquals(RecoveryVerdict.VERIFIED_SAFE_TO_RESUME, safeRes.verdict)

            // A matching prefix or size is insufficient to identify the rest of a file.
            for (tag in listOf(null, "W/\"same-tag\"", "\"another-version\"")) {
                val result = recovery.verifyReplacementLink("$baseUrl/recovery-same.mkv",
                    sameFileBytes.size.toLong(), tag, null, partialFile)
                assertTrue(result.verdict != RecoveryVerdict.VERIFIED_SAFE_TO_RESUME)
            }
            val badRes = recovery.verifyReplacementLink(
                newUrl = "$baseUrl/recovery-diff.mkv",
                expectedTotalBytes = sameFileBytes.size.toLong(),
                expectedEtag = "\"same-tag\"",
                expectedLastModified = null,
                partialFile = partialFile,
            )
            assertEquals(RecoveryVerdict.MISMATCH_REQUIRES_CONFIRMATION, badRes.verdict)
            assertTrue("Partial file MUST NOT be deleted automatically on mismatch!", partialFile.exists())
        } finally {
            server.close()
        }
    }

    @Test
    fun metadataResolverHandlesMatchRejectsMismatchAndSurvivesServiceFailure() = runBlocking {
        var lastRequestedPath = ""
        val (server, baseUrl) = startBinaryFixtureServer { _, path, _ ->
            lastRequestedPath = path
            when {
                path.contains("Fog+Hill") -> {
                    val json = """[{"score":0.95,"show":{"id":777,"name":"Fog Hill of Five Elements","premiered":"2020-07-26","genres":["Action","Fantasy"],"image":{"medium":"https://img.example/poster.jpg"},"summary":"<p>Donghua masterpiece</p>"}}]"""
                    "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: ${json.toByteArray().size}\r\nConnection: close\r\n\r\n$json".toByteArray()
                }
                path.contains("CompletelyWrong") -> {
                    val json = """[{"score":0.5,"show":{"id":999,"name":"Unrelated Cooking Show 1998","premiered":"1998-01-01","genres":["Food"]}}]"""
                    "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: ${json.toByteArray().size}\r\nConnection: close\r\n\r\n$json".toByteArray()
                }
                else -> "HTTP/1.1 500 Internal Server Error\r\nConnection: close\r\n\r\n".toByteArray()
            }
        }

        try {
            val resolver = MetadataResolver(tvmazeBaseUrl = baseUrl, anilistEndpoint = "$baseUrl/fail-anilist")
            // 1. Confident match succeeds & NEVER leaks any download URL or token
            val matched = resolver.resolveForGroup("Fog Hill of Five Elements", MediaContentType.SERIES, yearHint = 2020)
            assertNotNull(matched)
            assertEquals("Fog Hill of Five Elements", matched!!.officialTitle)
            assertEquals(2020, matched.releaseYear)
            assertEquals("https://img.example/poster.jpg", matched.posterUrl)
            assertFalse(lastRequestedPath.contains("token"))

            // 2. Weak/unrelated match rejected cleanly (returns null -> falls back to local title)
            val wrong = resolver.resolveForGroup("CompletelyWrong Show Title", MediaContentType.SERIES)
            assertNull(wrong)

            // 3. HTTP 500 failure handled gracefully without throwing
            val failed = resolver.resolveForGroup("ServerDown Title", MediaContentType.SERIES)
            assertNull(failed)
        } finally {
            server.close()
        }
    }

    @Test fun rangeMustCoverExactlyRequestedStartAndLength() {
        assertTrue(LinkInspector.validRange("bytes 0-1/5368709120", 1, "2"))
        assertTrue(LinkInspector.validRange("bytes 0-0/1", 1, null))
        for (header in listOf("bytes 1-2/100", "bytes 0-2/100", "bytes 0-1/*", "bytes 0-1/1", "0-1/100"))
            assertTrue(!LinkInspector.validRange(header, 1, "2"))
        assertTrue(!LinkInspector.validRange("bytes 0-1/100", 1, "99"))
    }
}
