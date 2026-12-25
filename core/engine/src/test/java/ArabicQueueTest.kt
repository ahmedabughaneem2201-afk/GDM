package com.abdallahaler.admglass.engine.batch

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class ArabicQueueTest {
    @Test fun names() {
        for (label in listOf("رحلة.الموسم.الثاني.الحلقة.١٢", "رحلة م٢ ح۱۲", "رحلة الموسم-02 الحلقه_12")) {
            val info = MediaNameParser.parse("$label.mkv")
            assertEquals(2, info.season)
            assertEquals(12, info.episode)
            assertEquals("رحلة", info.title)
        }
        assertEquals("فيلم.mkv", FilenameResolver.extractFromContentDisposition("attachment; FILENAME*=UTF-8''%D9%81%D9%8A%D9%84%D9%85.mkv"))
        assertEquals("real.mp4", FilenameResolver.resolve("https://example.org/real.mp4?download=true").normalizedFilename)
    }

    @Test fun offlineThousandLinks() = runBlocking {
        val lines = buildList {
            // 1,000 mixed unique episodes across 10 series (Arabic ordinals, Eastern Arabic/Persian digits, Season/Episode, S01E12, TorBox CDN signed URLs)
            for (seriesIdx in 1..10) {
                for (ep in 1..100) {
                    val season = if (ep <= 50) 1 else 2
                    val epInSeason = if (ep <= 50) ep else ep - 50
                    val url = when (seriesIdx % 4) {
                        0 -> "https://store-014.tb-cdn.st/dld/uuid-$seriesIdx-$ep?token=tok_$ep&filename=Fog.Hill.$seriesIdx.S0${season}E%02d.1080p.AV1.mkv.mkv".format(epInSeason)
                        1 -> {
                            val arEp = epInSeason.toString().map { "٠١٢٣٤٥٦٧٨٩"[it.digitToInt()] }.joinToString("")
                            val ord = if (season == 1) "الأول" else "الثاني"
                            "https://cdn.example.invalid/ar/$seriesIdx/رحلة_$seriesIdx.الموسم.$ord.الحلقة.$arEp.mkv"
                        }
                        2 -> "https://cdn.example.invalid/en/$seriesIdx/Chronicle.$seriesIdx.Season.$season.Episode.%02d.720p.mp4".format(epInSeason)
                        else -> "https://cdn.example.invalid/short/$seriesIdx/Show$seriesIdx.S0${season}E%02d.1080p.mkv".format(epInSeason)
                    }
                    add(url)
                }
            }
        }
        val input = lines.joinToString("\n")
        val rt = Runtime.getRuntime()
        System.gc()
        val beforeHeap = rt.totalMemory() - rt.freeMemory()
        val t0 = System.nanoTime()
        val (_, result) = BatchImportManager().parseBatch(input, skipServerCheck = true)
        val grouped = SeriesGroupingEngine.group(result)
        val elapsedMs = (System.nanoTime() - t0) / 1_000_000L
        val afterHeap = rt.totalMemory() - rt.freeMemory()
        val deltaMib = ((afterHeap - beforeHeap).coerceAtLeast(0L)).toDouble() / (1024.0 * 1024.0)
        println("BENCHMARK_1000_LINKS: count=${result.size}, groups=${grouped.seriesGroups.size}, elapsedMs=$elapsedMs, heapDeltaMiB=${"%.2f".format(java.util.Locale.US, deltaMib)}")
        assertEquals(1000, result.size)
        assertEquals(1000, result.map { it.id }.toSet().size)
        assertTrue("Distinct episodes with similar names must stay unique", result.all { it.duplicateStatus == DuplicateStatus.UNIQUE })
        assertTrue("No double extension .mkv.mkv should survive", result.none { it.resolvedFilename.normalizedFilename.endsWith(".mkv.mkv", ignoreCase = true) })
        assertTrue("1000-link offline import + grouping should stay responsive (<10s), was ${elapsedMs}ms", elapsedMs < 10_000L)
        assertEquals(10, grouped.seriesGroups.size)
        assertTrue(result.all { it.preflightStatus == PreflightStatus.SKIPPED })
    }

    @Test fun interruptedTorBoxLinkReplacementAndResumeSha256() = runBlocking {
        // Reference 24 KiB binary payload with deterministic content & SHA-256
        val reference = ByteArray(24 * 1024) { idx -> ((idx * 37 + 11) and 0xFF).toByte() }
        val expectedSha = java.security.MessageDigest.getInstance("SHA-256")
            .digest(reference).joinToString("") { "%02x".format(it) }
        val strongEtag = "\"tb-strong-v25-etag\""
        val differentPayload = ByteArray(reference.size) { idx -> ((idx * 13 + 99) and 0xFF).toByte() }

        val server = java.net.ServerSocket(0, 16, java.net.InetAddress.getByName("127.0.0.1"))
        val baseUrl = "http://127.0.0.1:${server.localPort}"
        val worker = Thread {
            while (!server.isClosed) {
                val sock = try { server.accept() } catch (_: Throwable) { break }
                sock.use { s ->
                    val br = java.io.BufferedReader(java.io.InputStreamReader(s.getInputStream()))
                    val reqLine = br.readLine() ?: return@use
                    val parts = reqLine.split(' ')
                    val method = parts.getOrNull(0) ?: "GET"
                    val path = parts.getOrNull(1) ?: "/"
                    val headers = LinkedHashMap<String, String>()
                    while (true) {
                        val line = br.readLine() ?: break
                        if (line.isEmpty()) break
                        val i = line.indexOf(':')
                        if (i > 0) headers[line.substring(0, i).trim().lowercase()] = line.substring(i + 1).trim()
                    }
                    fun writeRange(body: ByteArray, etag: String?) {
                        val range = headers["range"]
                        val m = Regex("""bytes=(\d+)-(\d*)""").find(range.orEmpty())
                        val start = m?.groupValues?.get(1)?.toIntOrNull() ?: 0
                        val end = m?.groupValues?.get(2)?.takeIf { it.isNotEmpty() }?.toIntOrNull()?.coerceAtMost(body.lastIndex) ?: body.lastIndex
                        val slice = body.copyOfRange(start, end + 1)
                        val etagHeader = if (etag != null) "ETag: $etag\r\n" else ""
                        val head = buildString {
                            append("HTTP/1.1 206 Partial Content\r\n")
                            append("Content-Type: video/x-matroska\r\n")
                            append("Accept-Ranges: bytes\r\n")
                            append("Content-Range: bytes $start-$end/${body.size}\r\n")
                            append("Content-Length: ${slice.size}\r\n")
                            append(etagHeader)
                            append("Connection: close\r\n\r\n")
                        }.toByteArray(Charsets.US_ASCII)
                        s.getOutputStream().write(head)
                        if (method != "HEAD") s.getOutputStream().write(slice)
                        s.getOutputStream().flush()
                    }
                    when {
                        path.startsWith("/expired") -> {
                            s.getOutputStream().write("HTTP/1.1 410 Gone\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
                            s.getOutputStream().flush()
                        }
                        path.startsWith("/different") -> writeRange(differentPayload, "\"other-etag\"")
                        path.startsWith("/no-etag") -> writeRange(reference, null)
                        path.startsWith("/fresh") -> writeRange(reference, strongEtag)
                    }
                }
            }
        }.apply { isDaemon = true; start() }

        val tempPartial = java.io.File.createTempFile("adm-resume-test-", ".part")
        try {
            // Simulate partial download of first 8 KiB saved before connection drop / link expiry
            val splitOffset = 8 * 1024
            tempPartial.writeBytes(reference.copyOfRange(0, splitOffset))
            val partialShaBefore = java.security.MessageDigest.getInstance("SHA-256").digest(tempPartial.readBytes()).joinToString("") { "%02x".format(it) }

            val inspector = LinkInspector()
            val recovery = DownloadRecoveryManager(inspector)

            // 1. Expired link returns LINK_INVALID_OR_UNAVAILABLE (410)
            val expiredCheck = recovery.verifyReplacementLink("$baseUrl/expired?token=old", reference.size.toLong(), strongEtag, null, tempPartial)
            assertEquals(RecoveryVerdict.LINK_INVALID_OR_UNAVAILABLE, expiredCheck.verdict)

            // 2. Different file is strictly rejected & partial untouched
            val diffCheck = recovery.verifyReplacementLink("$baseUrl/different?token=bad", reference.size.toLong(), strongEtag, null, tempPartial)
            assertEquals(RecoveryVerdict.MISMATCH_REQUIRES_CONFIRMATION, diffCheck.verdict)

            // 3. Missing strong ETag cannot prove identity -> requires confirmation, never auto-restarts
            val weakCheck = recovery.verifyReplacementLink("$baseUrl/no-etag?token=weak", reference.size.toLong(), strongEtag, null, tempPartial)
            assertEquals(RecoveryVerdict.UNVERIFIABLE_NEEDS_CONFIRMATION, weakCheck.verdict)

            // Verify partial bytes were NEVER deleted or modified across all 3 failed/unverified checks
            assertEquals(splitOffset.toLong(), tempPartial.length())
            assertEquals(partialShaBefore, java.security.MessageDigest.getInstance("SHA-256").digest(tempPartial.readBytes()).joinToString("") { "%02x".format(it) })

            // 4. Fresh TorBox-style CDN replacement with matching size + strong ETag + 4096-byte prefix passes!
            val okCheck = recovery.verifyReplacementLink("$baseUrl/fresh?token=new_valid&filename=Fog.Hill.S01E01.mkv", reference.size.toLong(), strongEtag, null, tempPartial)
            assertEquals(RecoveryVerdict.VERIFIED_SAFE_TO_RESUME, okCheck.verdict)

            // 5. Resume remaining bytes from splitOffset via HTTP Range 206 and verify full SHA-256 matches reference 100%
            val conn = (java.net.URL("$baseUrl/fresh?token=new_valid&filename=Fog.Hill.S01E01.mkv").openConnection() as java.net.HttpURLConnection).apply {
                setRequestProperty("Range", "bytes=$splitOffset-${reference.lastIndex}")
            }
            assertEquals(206, conn.responseCode)
            val tailBytes = conn.inputStream.use { it.readBytes() }
            java.io.FileOutputStream(tempPartial, true).use { it.write(tailBytes) }

            val finalSha = java.security.MessageDigest.getInstance("SHA-256")
                .digest(tempPartial.readBytes()).joinToString("") { "%02x".format(it) }
            assertEquals(reference.size.toLong(), tempPartial.length())
            assertEquals(expectedSha, finalSha)
        } finally {
            server.close()
            worker.join(500)
            tempPartial.delete()
        }
    }
}
