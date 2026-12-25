package com.abdallahaler.admglass.engine

import com.abdallahaler.admglass.engine.batch.FilenameResolver
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import javax.net.ssl.SSLException

/**
 * Pure-JVM / Android OkHttp direct-download backend implementing [DownloadEngine]:
 * - Connection pooling & HTTP/2 via OkHttp (strict TLS; never disables cert checks).
 * - Fixed 64 KiB streaming buffers (never buffers whole files in RAM).
 * - Atomic `.adm-http-state` checkpoint storing URL, total size, ETag, Last-Modified,
 *   verified Range capability, and exact per-segment offsets.
 * - Safe single-connection fallback when Range is unsupported or file < 2 MiB.
 * - Fail-closed identity check on resume: refuses to merge if total size or strong ETag changed.
 * - Propagates HTTP 429 Retry-After, 401/403 REFUSED, 404/410 BAD_LINK, and low-space NO_SPACE cleanly.
 */
class OkHttpDirectEngine(
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build(),
) : DownloadEngine {

    companion object {
        const val STATE_SUFFIX = ".adm-http-state"
        private const val BUFFER_BYTES = 64 * 1024
        private const val MIN_PARALLEL_BYTES = 2L * 1024L * 1024L
        private const val FLUSH_INTERVAL_MS = 250L
        private const val DEFAULT_UA = "ADM-Glass/0.27 (Linux; Android)"
    }

    internal data class Seg(val start: Long, @Volatile var endExclusive: Long, @Volatile var done: Long)

    /**
     * Dynamic Work-Stealing Segment Rebalancer (ADM-032-C33 Ultra):
     * When a fast worker finishes its range, it splits the largest remaining tail (>= 2× minChunkBytes)
     * in half so slow servers never bottleneck the download finish.
     */
    internal object SegmentWorkStealer {
        const val MIN_STEAL_CHUNK_BYTES = 512L * 1024L

        fun trySteal(
            segments: MutableList<Seg>,
            minChunkBytes: Long = MIN_STEAL_CHUNK_BYTES,
            maxTotalSegments: Int = 24,
        ): Seg? {
            if (segments.size >= maxTotalSegments) return null
            var best: Seg? = null
            var bestRemaining = 0L
            for (s in segments) {
                if (s.endExclusive <= 0L) continue
                val rem = s.endExclusive - (s.start + s.done)
                if (rem >= minChunkBytes * 2L && rem > bestRemaining) {
                    best = s
                    bestRemaining = rem
                }
            }
            val victim = best ?: return null
            val cursor = victim.start + victim.done
            val remNow = victim.endExclusive - cursor
            if (remNow < minChunkBytes * 2L) return null
            val oldEnd = victim.endExclusive
            val mid = cursor + (remNow / 2L)
            if (mid <= cursor || mid >= oldEnd) return null
            victim.endExclusive = mid
            val stolen = Seg(mid, oldEnd, 0L)
            segments.add(stolen)
            return stolen
        }
    }

    internal data class Checkpoint(
        var url: String,
        val filePath: String,
        val statePath: String,
        val totalBytes: Long?,
        val etag: String?,
        val lastModified: String?,
        val rangeVerified: Boolean,
        val segments: MutableList<Seg>,
    ) {
        fun totalDone(): Long = segments.sumOf { it.done }

        fun toJson(): String {
            val sb = StringBuilder()
            fun kv(k: String, v: String) {
                val esc = v.replace("\\", "\\\\").replace("\n", "\\n").replace("\r", "\\r")
                sb.append(k).append('=').append(esc).append('\n')
            }
            kv("v", "1")
            kv("url", url)
            kv("file", filePath)
            if (totalBytes != null) kv("total", totalBytes.toString())
            if (etag != null) kv("etag", etag)
            if (lastModified != null) kv("lastModified", lastModified)
            kv("rangeVerified", rangeVerified.toString())
            kv("segCount", segments.size.toString())
            segments.forEachIndexed { idx, s ->
                kv("seg.$idx", "${s.start}:${s.endExclusive}:${s.done}")
            }
            return sb.toString()
        }

        companion object {
            private fun unescape(raw: String): String {
                val out = StringBuilder(raw.length)
                var i = 0
                while (i < raw.length) {
                    val ch = raw[i]
                    if (ch == '\\' && i + 1 < raw.length) {
                        when (raw[i + 1]) {
                            'n' -> out.append('\n')
                            'r' -> out.append('\r')
                            '\\' -> out.append('\\')
                            else -> out.append(raw[i + 1])
                        }
                        i += 2
                    } else {
                        out.append(ch)
                        i++
                    }
                }
                return out.toString()
            }

            fun fromFile(file: File): Checkpoint {
                val map = HashMap<String, String>()
                file.readLines(Charsets.UTF_8).forEach { line ->
                    val eq = line.indexOf('=')
                    if (eq > 0) map[line.substring(0, eq)] = unescape(line.substring(eq + 1))
                }
                val count = map["segCount"]?.toIntOrNull() ?: 0
                val segs = ArrayList<Seg>(count)
                for (i in 0 until count) {
                    val parts = map["seg.$i"]?.split(':') ?: continue
                    if (parts.size == 3) {
                        segs += Seg(parts[0].toLong(), parts[1].toLong(), parts[2].toLong())
                    }
                }
                return Checkpoint(
                    url = map["url"] ?: error("Missing url in checkpoint"),
                    filePath = map["file"] ?: error("Missing file in checkpoint"),
                    statePath = file.absolutePath,
                    totalBytes = map["total"]?.toLongOrNull(),
                    etag = map["etag"],
                    lastModified = map["lastModified"],
                    rangeVerified = map["rangeVerified"]?.toBooleanStrictOrNull() ?: false,
                    segments = segs,
                )
            }
        }
    }

    private data class ActiveRun(
        val run: Long,
        val paused: AtomicBoolean = AtomicBoolean(false),
        val failed: AtomicBoolean = AtomicBoolean(false),
        val calls: CopyOnWriteArrayList<Call> = CopyOnWriteArrayList(),
        @Volatile var stateFile: String? = null,
        @Volatile var controllerFuture: Future<*>? = null,
    )

    @Volatile private var sink: (EngineEvent) -> Unit = {}
    @Volatile private var speedLimitBps: Long? = null
    private val runs = ConcurrentHashMap<Long, ActiveRun>()
    private val supervisor = Executors.newCachedThreadPool { r ->
        Thread(r, "adm-okhttp-run").apply { isDaemon = true }
    }
    private val rateLock = Any()
    private var nextRateSlotNs = 0L

    override fun setListener(listener: (EngineEvent) -> Unit) { sink = listener }

    override fun setSpeedLimit(bytesPerSecond: Long?) {
        speedLimitBps = bytesPerSecond?.takeIf { it > 0L }
    }

    override fun isRunning(run: Long): Boolean = runs.containsKey(run)

    override fun pause(run: Long) {
        val active = runs[run] ?: return
        active.paused.set(true)
        active.calls.forEach { runCatching { it.cancel() } }
    }

    override fun refreshLink(stateFile: String, url: String) {
        val sf = File(stateFile)
        if (!sf.isFile) throw EngineException(Failure.BAD_LINK, "State file missing")
        val cp = Checkpoint.fromFile(sf)
        cp.url = url
        saveCheckpoint(cp)
    }

    override fun probe(url: String, tune: Tune): LinkInfo {
        val p = probeCapabilities(url, tune)
        if (p.failure != null) throw EngineException(p.failure, p.detail ?: p.failure.name)
        return LinkInfo(
            name = p.filename,
            size = p.totalBytes,
            resumable = p.rangeVerified,
            contentType = p.contentType,
            isPage = p.isHtml,
        )
    }

    override fun start(run: Long, url: String, dir: String, tune: Tune) {
        val active = ActiveRun(run)
        if (runs.putIfAbsent(run, active) != null) return
        active.controllerFuture = supervisor.submit {
            try {
                executeNew(active, url, File(dir), tune)
            } catch (t: Throwable) {
                if (active.paused.get()) {
                    emit(EngineEvent.Paused(run, active.stateFile))
                } else {
                    val (fail, msg) = classifyError(t)
                    emit(EngineEvent.Failed(run, fail, msg, active.stateFile))
                }
            } finally {
                runs.remove(run)
            }
        }
    }

    override fun resume(run: Long, stateFile: String, tune: Tune) {
        val active = ActiveRun(run, stateFile = stateFile)
        if (runs.putIfAbsent(run, active) != null) return
        active.controllerFuture = supervisor.submit {
            try {
                executeResume(active, File(stateFile), tune)
            } catch (t: Throwable) {
                if (active.paused.get()) {
                    emit(EngineEvent.Paused(run, active.stateFile))
                } else {
                    val (fail, msg) = classifyError(t)
                    emit(EngineEvent.Failed(run, fail, msg, active.stateFile))
                }
            } finally {
                runs.remove(run)
            }
        }
    }

    private data class ProbeCap(
        val filename: String,
        val totalBytes: Long?,
        val etag: String?,
        val lastModified: String?,
        val contentType: String?,
        val rangeVerified: Boolean,
        val isHtml: Boolean,
        val failure: Failure? = null,
        val detail: String? = null,
    )

    private fun isStrongEtag(etag: String?): Boolean =
        etag != null && etag.length > 2 && etag.startsWith('"') && etag.endsWith('"')

    private fun parseContentRangeTotal(header: String?): Long? {
        if (header.isNullOrBlank()) return null
        val total = header.substringAfter('/', "").trim()
        return if (total == "*" || total.isEmpty()) null else total.toLongOrNull()?.takeIf { it > 0L }
    }

    private fun probeCapabilities(url: String, tune: Tune, active: ActiveRun? = null): ProbeCap {
        val req = Request.Builder()
            .url(url)
            .get()
            .header("Range", "bytes=0-1")
            .header("Accept-Encoding", "identity")
            .header("User-Agent", tune.userAgent?.takeIf { it.isNotBlank() } ?: DEFAULT_UA)
            .apply { tune.referrer?.takeIf { it.isNotBlank() }?.let { header("Referer", it) } }
            .build()
        val call = client.newCall(req)
        active?.calls?.add(call)
        try {
            call.execute().use { resp ->
                val code = resp.code
                if (code == 429) {
                    val ra = resp.header("Retry-After")?.trim().orEmpty()
                    val detail = if (ra.isNotEmpty()) "HTTP 429 Retry-After=$ra" else "HTTP 429"
                    return ProbeCap("", null, null, null, null, false, false, Failure.SERVER, detail)
                }
                if (code == 401 || code == 403) {
                    return ProbeCap("", null, null, null, null, false, false, Failure.REFUSED, "HTTP $code")
                }
                if (code == 404 || code == 410) {
                    return ProbeCap("", null, null, null, null, false, false, Failure.BAD_LINK, "HTTP $code")
                }
                if (code == 503 || code in 500..599) {
                    val ra = resp.header("Retry-After")?.trim().orEmpty()
                    val detail = if (ra.isNotEmpty()) "HTTP $code Retry-After=$ra" else "HTTP $code"
                    return ProbeCap("", null, null, null, null, false, false, Failure.SERVER, detail)
                }
                if (code == 416) {
                    return ProbeCap("", null, null, null, null, false, false, Failure.SERVER, "HTTP 416 Range Not Satisfiable")
                }
                if (code != 200 && code != 206) {
                    return ProbeCap("", null, null, null, null, false, false, Failure.SERVER, "HTTP $code")
                }
                val mime = resp.header("Content-Type")?.substringBefore(';')?.trim()?.lowercase()
                val isHtml = mime == "text/html"
                val encoding = resp.header("Content-Encoding").orEmpty().lowercase()
                val identity = encoding.isEmpty() || encoding == "identity"
                val contentRange = resp.header("Content-Range")
                val rangeOk = code == 206 && identity && contentRange?.trim()?.startsWith("bytes 0-1/", ignoreCase = true) == true
                val total = if (code == 206) parseContentRangeTotal(contentRange)
                    else resp.header("Content-Length")?.toLongOrNull()?.takeIf { it > 0L }
                val cd = resp.header("Content-Disposition")
                val resolvedName = FilenameResolver.resolve(
                    rawUrl = url,
                    finalRedirectedUrl = resp.request.url.toString(),
                    contentDisposition = cd,
                    mimeType = mime,
                    userManualName = tune.name,
                ).normalizedFilename
                return ProbeCap(
                    filename = resolvedName,
                    totalBytes = total,
                    etag = resp.header("ETag")?.trim(),
                    lastModified = resp.header("Last-Modified")?.trim(),
                    contentType = mime,
                    rangeVerified = rangeOk && total != null,
                    isHtml = isHtml,
                )
            }
        } finally {
            active?.calls?.remove(call)
        }
    }

    private fun executeNew(active: ActiveRun, url: String, dir: File, tune: Tune) {
        if (!dir.exists() && !dir.mkdirs()) {
            emit(EngineEvent.Failed(active.run, Failure.NO_SPACE, "Cannot create target directory", null))
            return
        }
        val cap = probeCapabilities(url, tune, active)
        if (active.paused.get()) {
            emit(EngineEvent.Paused(active.run, null))
            return
        }
        if (cap.failure != null) {
            emit(EngineEvent.Failed(active.run, cap.failure, cap.detail ?: cap.failure.name, null))
            return
        }
        if (cap.isHtml) {
            emit(EngineEvent.Failed(active.run, Failure.REFUSED, "HTML page returned instead of file", null))
            return
        }
        if (cap.totalBytes != null && dir.usableSpace > 0L && dir.usableSpace < cap.totalBytes + 4L * 1024L * 1024L) {
            emit(EngineEvent.Failed(active.run, Failure.NO_SPACE, "Insufficient storage space", null))
            return
        }

        val target = File(dir, cap.filename)
        val stateFile = File(dir, "${cap.filename}$STATE_SUFFIX")
        val wantedConns = (tune.connections ?: 2).coerceIn(1, 8)
        val segs = if (cap.rangeVerified && cap.totalBytes != null && cap.totalBytes >= MIN_PARALLEL_BYTES && wantedConns > 1) {
            partition(cap.totalBytes, wantedConns)
        } else {
            mutableListOf(Seg(0L, cap.totalBytes ?: -1L, 0L))
        }
        val cp = Checkpoint(
            url = url,
            filePath = target.absolutePath,
            statePath = stateFile.absolutePath,
            totalBytes = cap.totalBytes,
            etag = cap.etag,
            lastModified = cap.lastModified,
            rangeVerified = cap.rangeVerified,
            segments = segs,
        )
        active.stateFile = stateFile.absolutePath
        if (cap.totalBytes != null && cap.rangeVerified) {
            RandomAccessFile(target, "rw").use { it.setLength(cap.totalBytes) }
        }
        saveCheckpoint(cp)
        emit(EngineEvent.Started(active.run, target.absolutePath, stateFile.absolutePath, cap.totalBytes, 0L))
        transferSegments(active, cp, tune)
    }

    private fun executeResume(active: ActiveRun, stateFile: File, tune: Tune) {
        if (!stateFile.isFile) {
            emit(EngineEvent.Failed(active.run, Failure.BAD_LINK, "Checkpoint state file missing", null))
            return
        }
        val cp = Checkpoint.fromFile(stateFile)
        val target = File(cp.filePath)
        if (!target.isFile) {
            emit(EngineEvent.Failed(active.run, Failure.BAD_LINK, "Partial file missing", stateFile.absolutePath))
            return
        }
        val cap = probeCapabilities(cp.url, tune, active)
        if (active.paused.get()) {
            emit(EngineEvent.Paused(active.run, stateFile.absolutePath))
            return
        }
        if (cap.failure != null) {
            emit(EngineEvent.Failed(active.run, cap.failure, cap.detail ?: cap.failure.name, stateFile.absolutePath))
            return
        }
        // Fail-closed content identity verification before reusing ANY partial byte!
        if (cp.totalBytes != null && cap.totalBytes != null && cap.totalBytes != cp.totalBytes) {
            emit(EngineEvent.Failed(active.run, Failure.SERVER, "SOURCE_CHANGED: file size mismatch (${cap.totalBytes} != ${cp.totalBytes})", stateFile.absolutePath))
            return
        }
        if (isStrongEtag(cp.etag) && cap.etag != null && cap.etag != cp.etag) {
            emit(EngineEvent.Failed(active.run, Failure.SERVER, "SOURCE_CHANGED: ETag mismatch", stateFile.absolutePath))
            return
        }
        if (!cp.rangeVerified || !cap.rangeVerified || cp.totalBytes == null) {
            // Cannot safely resume without verified Range support — never silently overwrite partial!
            if (cp.totalDone() > 0L) {
                emit(EngineEvent.Failed(active.run, Failure.SERVER, "SOURCE_CHANGED: range resume unverified", stateFile.absolutePath))
                return
            }
            cp.segments.clear()
            cp.segments.add(Seg(0L, cp.totalBytes ?: -1L, 0L))
        }
        saveCheckpoint(cp)
        emit(EngineEvent.Started(active.run, target.absolutePath, stateFile.absolutePath, cp.totalBytes, cp.totalDone()))
        transferSegments(active, cp, tune)
    }

    private fun partition(total: Long, count: Int): MutableList<Seg> {
        val parts = count.coerceIn(1, 8)
        val chunk = total / parts
        val out = ArrayList<Seg>(parts)
        var pos = 0L
        for (i in 0 until parts) {
            val end = if (i == parts - 1) total else pos + chunk
            out += Seg(pos, end, 0L)
            pos = end
        }
        return out
    }

    private fun transferSegments(active: ActiveRun, cp: Checkpoint, tune: Tune) {
        val target = File(cp.filePath)
        val pending = cp.segments.filter { it.endExclusive < 0L || it.start + it.done < it.endExclusive }
        if (pending.isEmpty()) {
            finishClean(active, cp, target)
            return
        }

        val lastFlushNs = AtomicLong(System.nanoTime())
        val firstFailure = java.util.concurrent.atomic.AtomicReference<Pair<Failure, String>?>(null)

        fun reportProgress(force: Boolean) {
            val now = System.nanoTime()
            val prev = lastFlushNs.get()
            if (force || (now - prev) >= FLUSH_INTERVAL_MS * 1_000_000L) {
                if (force || lastFlushNs.compareAndSet(prev, now)) {
                    synchronized(cp) { saveCheckpoint(cp) }
                    emit(EngineEvent.Progress(active.run, cp.totalDone(), cp.totalBytes))
                }
            }
        }

        fun runSingle(seg: Seg) {
            if (active.paused.get() || active.failed.get()) return
            val useRange = cp.rangeVerified && seg.endExclusive > 0L
            val from = seg.start + seg.done
            val plannedEnd = seg.endExclusive
            if (useRange && from >= plannedEnd) return
            val reqBuilder = Request.Builder()
                .url(cp.url)
                .get()
                .header("Accept-Encoding", "identity")
                .header("User-Agent", tune.userAgent?.takeIf { it.isNotBlank() } ?: DEFAULT_UA)
                .apply { tune.referrer?.takeIf { it.isNotBlank() }?.let { header("Referer", it) } }
            if (useRange) {
                reqBuilder.header("Range", "bytes=$from-${plannedEnd - 1}")
            }
            val call = client.newCall(reqBuilder.build())
            active.calls.add(call)
            try {
                call.execute().use { resp ->
                    val code = resp.code
                    if (code == 429) {
                        val ra = resp.header("Retry-After")?.trim().orEmpty()
                        throw EngineException(Failure.SERVER, if (ra.isNotEmpty()) "HTTP 429 Retry-After=$ra" else "HTTP 429")
                    }
                    if (code == 401 || code == 403) throw EngineException(Failure.REFUSED, "HTTP $code")
                    if (code == 404 || code == 410) throw EngineException(Failure.BAD_LINK, "HTTP $code")
                    if (code == 416) throw EngineException(Failure.SERVER, "HTTP 416 Range Not Satisfiable")
                    if (useRange && code != 206) {
                        throw EngineException(Failure.SERVER, "SOURCE_CHANGED: expected HTTP 206 but received $code")
                    }
                    if (!useRange && code !in 200..299) {
                        throw EngineException(Failure.SERVER, "HTTP $code")
                    }
                    val remoteEtag = resp.header("ETag")?.trim()
                    if (isStrongEtag(cp.etag) && remoteEtag != null && remoteEtag != cp.etag) {
                        throw EngineException(Failure.SERVER, "SOURCE_CHANGED: ETag changed mid-transfer")
                    }
                    if (useRange) {
                        val cr = resp.header("Content-Range").orEmpty().trim()
                        val expectedPrefix = "bytes $from-${plannedEnd - 1}/${cp.totalBytes}"
                        if (!cr.equals(expectedPrefix, ignoreCase = true)) {
                            throw EngineException(Failure.SERVER, "SOURCE_CHANGED: invalid Content-Range '$cr'")
                        }
                    }
                    val stream = resp.body?.byteStream() ?: throw EngineException(Failure.SERVER, "Empty body")
                    val buf = ByteArray(BUFFER_BYTES)
                    if (useRange) {
                        RandomAccessFile(target, "rw").use { raf ->
                            raf.seek(from)
                            while (!active.paused.get() && !active.failed.get()) {
                                val remaining = seg.endExclusive - (seg.start + seg.done)
                                if (remaining <= 0L) break
                                val n = stream.read(buf, 0, minOf(buf.size.toLong(), remaining).toInt())
                                if (n < 0) break
                                if (n == 0) continue
                                throttle(n)
                                val toWrite = minOf(n.toLong(), (seg.endExclusive - (seg.start + seg.done)).coerceAtLeast(0L)).toInt()
                                if (toWrite <= 0) break
                                raf.write(buf, 0, toWrite)
                                seg.done += toWrite
                                reportProgress(false)
                            }
                        }
                        if (!active.paused.get() && !active.failed.get() && seg.start + seg.done < seg.endExclusive) {
                            throw IOException("Truncated segment (${seg.done}/${seg.endExclusive - seg.start})")
                        }
                    } else {
                        seg.done = 0L
                        target.outputStream().buffered(BUFFER_BYTES).use { out ->
                            while (!active.paused.get() && !active.failed.get()) {
                                val n = stream.read(buf)
                                if (n < 0) break
                                if (n == 0) continue
                                throttle(n)
                                out.write(buf, 0, n)
                                seg.done += n
                                reportProgress(false)
                            }
                            out.flush()
                        }
                        if (!active.paused.get() && !active.failed.get() && cp.totalBytes != null && seg.done != cp.totalBytes) {
                            throw IOException("Truncated stream (${seg.done}/${cp.totalBytes})")
                        }
                    }
                }
            } catch (t: Throwable) {
                if (!active.paused.get()) {
                    active.failed.set(true)
                    firstFailure.compareAndSet(null, classifyError(t))
                    active.calls.forEach { if (it !== call) runCatching { it.cancel() } }
                }
            } finally {
                active.calls.remove(call)
            }
        }

        val workerCount = if (!cp.rangeVerified) 1 else maxOf(pending.size, tune.connections ?: 4).coerceIn(1, 8)
        if (workerCount <= 1 && pending.size == 1) {
            runSingle(pending.first())
        } else {
            val workQueue = ArrayDeque(pending)
            val pool = Executors.newFixedThreadPool(workerCount)
            try {
                val futures = (0 until workerCount).map {
                    pool.submit {
                        while (!active.paused.get() && !active.failed.get()) {
                            val nextSeg: Seg? = synchronized(cp) {
                                if (workQueue.isNotEmpty()) {
                                    workQueue.removeFirst()
                                } else if (cp.rangeVerified) {
                                    SegmentWorkStealer.trySteal(cp.segments)?.also { saveCheckpoint(cp) }
                                } else null
                            }
                            if (nextSeg == null) break
                            runSingle(nextSeg)
                        }
                    }
                }
                futures.forEach { f -> runCatching { f.get() } }
            } finally {
                pool.shutdownNow()
            }
        }

        reportProgress(true)
        when {
            active.paused.get() -> emit(EngineEvent.Paused(active.run, cp.statePath))
            firstFailure.get() != null -> {
                val (f, detail) = firstFailure.get()!!
                emit(EngineEvent.Failed(active.run, f, detail, cp.statePath))
            }
            else -> finishClean(active, cp, target)
        }
    }

    private fun finishClean(active: ActiveRun, cp: Checkpoint, target: File) {
        val bytes = cp.totalBytes ?: cp.totalDone()
        if (target.length() != bytes) {
            emit(EngineEvent.Failed(active.run, Failure.SERVER, "Final size mismatch (${target.length()} != $bytes)", cp.statePath))
            return
        }
        File(cp.statePath).delete()
        emit(EngineEvent.Finished(active.run, target.absolutePath, bytes))
    }

    private fun throttle(bytes: Int) {
        val limit = speedLimitBps ?: return
        if (limit <= 0L || bytes <= 0) return
        val durationNs = (bytes * 1_000_000_000L) / limit
        val sleepNs: Long
        synchronized(rateLock) {
            val now = System.nanoTime()
            val slot = maxOf(now, nextRateSlotNs)
            nextRateSlotNs = slot + durationNs
            sleepNs = slot - now
        }
        if (sleepNs > 500_000L) {
            val ms = sleepNs / 1_000_000L
            val ns = (sleepNs % 1_000_000L).toInt()
            runCatching { Thread.sleep(ms, ns) }
        }
    }

    private fun saveCheckpoint(cp: Checkpoint) {
        val dest = File(cp.statePath)
        val tmp = File(cp.statePath + ".tmp")
        tmp.writeText(cp.toJson(), Charsets.UTF_8)
        if (!tmp.renameTo(dest)) {
            dest.writeText(cp.toJson(), Charsets.UTF_8)
            tmp.delete()
        }
    }

    private fun classifyError(t: Throwable): Pair<Failure, String> = when (t) {
        is EngineException -> t.failure to (t.message ?: t.failure.name)
        is SSLException -> Failure.CERTIFICATE to (t.message ?: "TLS error")
        is IOException -> {
            val m = t.message.orEmpty()
            if (m.contains("No space left", ignoreCase = true) || m.contains("ENOSPC", ignoreCase = true)) {
                Failure.NO_SPACE to m
            } else {
                Failure.NETWORK to m.ifBlank { t.javaClass.simpleName }
            }
        }
        else -> Failure.OTHER to (t.message ?: t.javaClass.simpleName)
    }

    private fun emit(event: EngineEvent) {
        runCatching { sink(event) }
    }
}
