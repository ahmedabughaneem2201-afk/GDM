package com.abdallahaler.admglass.settings

import android.content.Context
import androidx.room.withTransaction
import com.abdallahaler.admglass.AdmApp
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import android.net.Uri
import androidx.datastore.preferences.core.edit
import com.abdallahaler.admglass.db.Attempt
import com.abdallahaler.admglass.db.Bookmark
import com.abdallahaler.admglass.db.QueueDao
import com.abdallahaler.admglass.db.Segment
import com.abdallahaler.admglass.db.State
import com.abdallahaler.admglass.db.Task
import com.abdallahaler.admglass.downloads.DownloadPrefs
import com.abdallahaler.admglass.downloads.InspectorRedactor
import com.abdallahaler.admglass.downloads.PrefKeys
import com.abdallahaler.admglass.downloads.downloadPrefs
import com.abdallahaler.admglass.downloads.downloadSettings
import com.abdallahaler.admglass.downloads.scheduleSeries
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

data class FullBackupOptions(
    val includePartialFiles: Boolean = true,
    val redactSensitiveTokens: Boolean = false,
    val passphrase: String? = null,
    val maxPartialBundleBytes: Long = 512L * 1024L * 1024L, // 512 MiB safety cap
)

data class FullBackupSummary(
    val formatVersion: Int,
    val createdAtMs: Long,
    val encrypted: Boolean,
    val urlsRedacted: Boolean,
    val taskCount: Int,
    val segmentCount: Int,
    val attemptCount: Int,
    val bookmarkCount: Int,
    val partialFileCount: Int,
    val totalArchiveBytes: Long,
    val warnings: List<String> = emptyList(),
)

data class TaskPolicyBackup(
    val capKib: Int = 0,
    val priority: Int = 0,
)

data class BackupExtras(
    val cardDisplayMask: Int = 0,
    val taskPolicies: Map<Long, TaskPolicyBackup> = emptyMap(),
    val seriesSources: Map<String, String> = emptyMap(),
    val seriesWatchSeasons: Map<String, Int> = emptyMap(),
    val shieldExceptions: Set<String> = emptySet(),
    val resourceAllows: Set<String> = emptySet(),
)

data class BackupSnapshot(
    val tasks: List<Task>,
    val segments: List<Segment>,
    val attempts: List<Attempt>,
    val bookmarks: List<Bookmark>,
    val downloadPrefs: DownloadPrefs,
    val appearanceJson: String,
    /** Map of archive entry path (e.g. `partials/task_1_file`) -> raw file bytes. */
    val partialPayloads: Map<String, ByteArray> = emptyMap(),
    /** Backward-compatible C24/C25 local preferences (cards, per-task policies, series sources/alerts, shield allowlists). */
    val extras: BackupExtras = BackupExtras(),
)

data class DecodedBackup(
    val summary: FullBackupSummary,
    val snapshot: BackupSnapshot,
)

enum class BackupRestoreMode {
    MERGE_SAFE,
    REPLACE_ALL,
}

data class RestoreReport(
    val tasksRestored: Int,
    val tasksSkippedDuplicate: Int,
    val segmentsRestored: Int,
    val attemptsRestored: Int,
    val bookmarksRestored: Int,
    val partialFilesRestored: Int,
    val settingsRestored: Boolean,
    val warnings: List<String> = emptyList(),
)

/**
 * Real Integrity-Verified Full Backup & Restore Engine (Rule 7):
 * - Exports & restores the COMPLETE app state in a single verified `.admbackup` ZIP archive:
 *   1. Room `Task` queue (all columns including progress, state, ETag/modified, Room v7/v8 series & filename provenance)
 *   2. Room `Segment` multi-part offsets & `Attempt` history
 *   3. Browser `Bookmark` records
 *   4. `DownloadPrefs` (parallelism, speed limits, Gaming Mode, engines, units, Wi-Fi only)
 *   5. `AppearancePrefs` (themes, Liquid Glass optics, physics, layout)
 *   6. App-private partial files & Zajil `.state` resume files (with safe path remapping on restore)
 * - Security & Integrity:
 *   - Optional AES-256-GCM encryption (PBKDF2-HMAC-SHA256, 120k iterations, random 16B salt + 12B IV).
 *   - Optional sensitive-token redaction (`InspectorRedactor.sanitize`).
 *   - Fail-closed SHA-256 verification of EVERY archive entry BEFORE touching Room or disk!
 *   - Never wipes existing data on corrupt/invalid archive or wrong passphrase.
 */
object FullBackupArchive {
    const val FORMAT_VERSION = 1
    const val PACKAGE_ID = "com.abdallahaler.admglass"
    private const val PBKDF2_ITERATIONS = 120_000
    private const val SALT_LEN = 16
    private const val IV_LEN = 12
    private const val GCM_TAG_BITS = 128

    fun writeArchive(
        snapshot: BackupSnapshot,
        output: OutputStream,
        options: FullBackupOptions = FullBackupOptions(),
        nowMs: Long = System.currentTimeMillis(),
    ): FullBackupSummary {
        val pass = options.passphrase?.takeIf { it.isNotEmpty() }
        val encrypted = pass != null
        val warnings = mutableListOf<String>()

        val payloadJson = serializeSnapshotJson(
            snapshot = snapshot,
            redactTokens = options.redactSensitiveTokens,
        ).toByteArray(Charsets.UTF_8)

        val entries = LinkedHashMap<String, ByteArray>()
        entries["payload.bin"] = if (encrypted) encryptBytes(payloadJson, pass!!) else payloadJson

        var partialBytesAcc = 0L
        var includedPartials = 0
        if (options.includePartialFiles) {
            for ((entryName, rawBytes) in snapshot.partialPayloads) {
                if (!entryName.startsWith("partials/") || entryName.contains("..")) continue
                if (partialBytesAcc + rawBytes.size > options.maxPartialBundleBytes) {
                    warnings += "Skipped $entryName (exceeds partial bundle cap)"
                    continue
                }
                entries[entryName] = if (encrypted) encryptBytes(rawBytes, pass!!) else rawBytes
                partialBytesAcc += rawBytes.size
                includedPartials++
            }
        }

        val shaMap = JSONObject()
        for ((name, bytes) in entries) {
            shaMap.put(name, sha256Hex(bytes))
        }

        val manifest = JSONObject().apply {
            put("formatVersion", FORMAT_VERSION)
            put("packageName", PACKAGE_ID)
            put("createdAtMs", nowMs)
            put("encryption", if (encrypted) "AES-256-GCM-PBKDF2" else "none")
            put("urlsRedacted", options.redactSensitiveTokens)
            put("counts", JSONObject().apply {
                put("tasks", snapshot.tasks.size)
                put("segments", snapshot.segments.size)
                put("attempts", snapshot.attempts.size)
                put("bookmarks", snapshot.bookmarks.size)
                put("partialFiles", includedPartials)
            })
            put("entrySha256", shaMap)
        }
        val manifestBytes = manifest.toString(2).toByteArray(Charsets.UTF_8)

        val countingBuf = ByteArrayOutputStream()
        ZipOutputStream(countingBuf).use { zip ->
            zip.putNextEntry(ZipEntry("manifest.json"))
            zip.write(manifestBytes)
            zip.closeEntry()
            for ((name, bytes) in entries) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(bytes)
                zip.closeEntry()
            }
        }
        val finalBytes = countingBuf.toByteArray()
        output.write(finalBytes)
        output.flush()

        return FullBackupSummary(
            formatVersion = FORMAT_VERSION,
            createdAtMs = nowMs,
            encrypted = encrypted,
            urlsRedacted = options.redactSensitiveTokens,
            taskCount = snapshot.tasks.size,
            segmentCount = snapshot.segments.size,
            attemptCount = snapshot.attempts.size,
            bookmarkCount = snapshot.bookmarks.size,
            partialFileCount = includedPartials,
            totalArchiveBytes = finalBytes.size.toLong(),
            warnings = warnings,
        )
    }

    /** Reads, authenticates, and SHA-256 verifies EVERY entry fail-closed before returning decoded data. */
    fun readAndVerifyArchive(
        input: InputStream,
        passphrase: String? = null,
    ): DecodedBackup {
        val rawEntries = LinkedHashMap<String, ByteArray>()
        var available = 32L * 1024 * 1024
        ZipInputStream(input).use { zip ->
            var entry = zip.nextEntry
            while (entry != null) {
                val name = entry.name
                if (name.contains("..") || name.startsWith("/")) {
                    throw IllegalArgumentException("Unsafe archive entry path rejected: $name")
                }
                if (!entry.isDirectory) {
                    val out = ByteArrayOutputStream()
                    require(name !in rawEntries && rawEntries.size < 10000)
                    val buf = ByteArray(16384)
                    while (true) {
                        val n = zip.read(buf)
                        if (n < 0) break
                        available -= n
                        require(available >= 0) { "Legacy archive exceeds mobile memory limit" }
                        out.write(buf, 0, n)
                    }
                    rawEntries[name] = out.toByteArray()
                }
                zip.closeEntry()
                entry = zip.nextEntry
            }
        }

        val manifestBytes = rawEntries["manifest.json"]
            ?: throw IllegalArgumentException("Invalid backup archive: missing manifest.json")
        val manifest = JSONObject(String(manifestBytes, Charsets.UTF_8))

        val ver = manifest.optInt("formatVersion", 0)
        if (ver != FORMAT_VERSION) {
            throw IllegalArgumentException("Unsupported backup formatVersion: $ver")
        }
        val pkg = manifest.optString("packageName")
        if (pkg != PACKAGE_ID) {
            throw IllegalArgumentException("Backup package mismatch: $pkg")
        }
        val encMode = manifest.optString("encryption", "none")
        val encrypted = encMode != "none"
        if (encrypted && passphrase.isNullOrEmpty()) {
            throw IllegalArgumentException("Backup is encrypted; passphrase required")
        }

        // Verify SHA-256 of EVERY declared entry BEFORE decrypting or restoring anything!
        val expectedHashes = manifest.optJSONObject("entrySha256")
            ?: throw IllegalArgumentException("Invalid backup manifest: missing entrySha256 integrity table")
        require(expectedHashes.keys().asSequence().toSet() == rawEntries.keys - "manifest.json") {
            "SHA-256 table incomplete"
        }
        val hashKeys = expectedHashes.keys()
        while (hashKeys.hasNext()) {
            val key = hashKeys.next()
            val expectedHex = expectedHashes.optString(key).lowercase()
            val actualBytes = rawEntries[key]
                ?: throw IllegalStateException("Corrupt backup: missing archive entry $key")
            val actualHex = sha256Hex(actualBytes)
            if (actualHex != expectedHex) {
                throw IllegalStateException("Backup integrity check FAILED for $key (SHA-256 mismatch)")
            }
        }

        val payloadRaw = rawEntries["payload.bin"]
            ?: throw IllegalArgumentException("Corrupt backup: missing payload.bin")
        val payloadPlain = if (encrypted) decryptBytes(payloadRaw, passphrase!!) else payloadRaw
        val payloadJson = JSONObject(String(payloadPlain, Charsets.UTF_8))

        val partials = LinkedHashMap<String, ByteArray>()
        for ((name, bytes) in rawEntries) {
            if (name.startsWith("partials/")) {
                partials[name] = if (encrypted) decryptBytes(bytes, passphrase!!) else bytes
            }
        }

        val snapshot = deserializeSnapshotJson(payloadJson, partials)
        val totalSize = rawEntries.values.sumOf { it.size.toLong() }
        val summary = FullBackupSummary(
            formatVersion = ver,
            createdAtMs = manifest.optLong("createdAtMs", 0L),
            encrypted = encrypted,
            urlsRedacted = manifest.optBoolean("urlsRedacted", false),
            taskCount = snapshot.tasks.size,
            segmentCount = snapshot.segments.size,
            attemptCount = snapshot.attempts.size,
            bookmarkCount = snapshot.bookmarks.size,
            partialFileCount = partials.size,
            totalArchiveBytes = totalSize,
        )
        return DecodedBackup(summary, snapshot)
    }

    /** Safely normalizes active states to PAUSED so restored tasks never race unexpectedly. */
    fun sanitizeRestoredState(state: State): Pair<State, String?> = when (state) {
        State.DOWNLOADING, State.ANALYZING, State.MERGING, State.VERIFYING, State.QUEUED, State.WAITING_NETWORK ->
            State.PAUSED to "restored_from_backup"
        else -> state to null
    }

    private fun serializeSnapshotJson(snapshot: BackupSnapshot, redactTokens: Boolean): String {
        val root = JSONObject()
        val tasksArr = JSONArray()
        for (t in snapshot.tasks) {
            val safeUrl = if (redactTokens) InspectorRedactor.sanitize(t.url) else t.url
            val safeSource = t.sourcePageUrl?.let { if (redactTokens) InspectorRedactor.sanitize(it) else it }
            tasksArr.put(JSONObject().apply {
                put("id", t.id)
                put("url", safeUrl)
                put("name", t.name)
                put("state", t.state.name)
                put("bytes", t.bytes)
                if (t.total != null) put("total", t.total)
                if (!redactTokens && t.tag != null) put("tag", t.tag)
                if (t.modified != null) put("modified", t.modified)
                if (!redactTokens && t.uri != null) put("uri", t.uri)
                if (t.sha256 != null) put("sha256", t.sha256)
                put("revision", t.revision)
                put("attempt", t.attempt)
                if (!redactTokens && t.file != null) put("file", t.file)
                if (!redactTokens && t.stateFile != null) put("stateFile", t.stateFile)
                if (!redactTokens && t.problem != null) put("problem", t.problem)
                put("retries", t.retries)
                put("created", t.created)
                if (!redactTokens && t.thumbnail != null) put("thumbnail", t.thumbnail)
                if (t.platform != null) put("platform", t.platform)
                if (t.formatLabel != null) put("formatLabel", t.formatLabel)
                if (!redactTokens && t.formatSelector != null) put("formatSelector", t.formatSelector)
                if (t.durationSec != null) put("durationSec", t.durationSec)
                put("subtitles", t.subtitles)
                if (safeSource != null) put("sourcePageUrl", safeSource)
                if (t.extractorId != null) put("extractorId", t.extractorId)
                if (t.transferEngineId != null) put("transferEngineId", t.transferEngineId)
                if (t.mimeType != null) put("mimeType", t.mimeType)
                if (t.resumeSupported != null) put("resumeSupported", t.resumeSupported)
                if (t.startedAt != null) put("startedAt", t.startedAt)
                if (t.completedAt != null) put("completedAt", t.completedAt)
                put("updatedAt", t.updatedAt)
                put("activeDurationMs", t.activeDurationMs)
                if (t.subtitleStatus != null) put("subtitleStatus", t.subtitleStatus)
                if (t.originalName != null) put("originalName", t.originalName)
                if (t.relativeSubPath != null) put("relativeSubPath", t.relativeSubPath)
                if (t.groupKey != null) put("groupKey", t.groupKey)
                if (t.groupTitle != null) put("groupTitle", t.groupTitle)
                if (t.seasonNumber != null) put("seasonNumber", t.seasonNumber)
                if (t.episodeNumber != null) put("episodeNumber", t.episodeNumber)
                if (t.mediaCategory != null) put("mediaCategory", t.mediaCategory)
                if (!redactTokens && t.tracksJson != null) put("tracksJson", t.tracksJson)
                put("tracksVerified", t.tracksVerified)
                if (t.organizedName != null) put("organizedName", t.organizedName)
                if (t.displayName != null) put("displayName", t.displayName)
                if (t.filenameOrigin != null) put("filenameOrigin", t.filenameOrigin)
            })
        }
        root.put("tasks", tasksArr)

        val segArr = JSONArray()
        for (s in snapshot.segments) {
            segArr.put(JSONObject().apply {
                put("task", s.task)
                put("start", s.start)
                put("endExclusive", s.endExclusive)
                put("saved", s.saved)
            })
        }
        root.put("segments", segArr)

        val attArr = JSONArray()
        for (a in snapshot.attempts) {
            attArr.put(JSONObject().apply {
                put("task", a.task)
                put("time", a.time)
                put("reason", if (redactTokens) "[redacted]" else a.reason)
            })
        }
        root.put("attempts", attArr)

        val bmArr = JSONArray()
        for (b in snapshot.bookmarks) {
            bmArr.put(JSONObject().apply {
                put("url", if (redactTokens) InspectorRedactor.sanitize(b.url) else b.url)
                put("title", b.title)
            })
        }
        root.put("bookmarks", bmArr)

        val dp = snapshot.downloadPrefs
        root.put("downloadPrefs", JSONObject().apply {
            put("parallel", dp.parallel)
            put("connections", dp.connections)
            put("limitKib", dp.limitKib)
            put("previousLimitKib", dp.previousLimitKib)
            put("wifiOnly", dp.wifiOnly)
            put("smart", dp.smart)
            put("hash", dp.hash)
            put("enableNewPipe", dp.enableNewPipe)
            put("enableYtDlp", dp.enableYtDlp)
            put("enableCobalt", dp.enableCobalt)
            put("cobaltUrl", if (redactTokens) InspectorRedactor.sanitize(dp.cobaltUrl) else dp.cobaltUrl)
            put("preferredEngine", dp.preferredEngine)
            put("thumbnails", dp.thumbnails)
            put("binaryUnits", dp.binaryUnits)
            put("transferMode", dp.transferMode)
            put("directTransport", dp.directTransport)
        })

        root.put("appearanceJson", snapshot.appearanceJson)

        val ex = snapshot.extras
        if (ex != BackupExtras()) {
            root.put("extras", JSONObject().apply {
                put("cardDisplayMask", ex.cardDisplayMask)
                if (ex.taskPolicies.isNotEmpty()) {
                    val tpObj = JSONObject()
                    for ((tid, pol) in ex.taskPolicies) {
                        tpObj.put(tid.toString(), JSONObject().apply {
                            put("capKib", pol.capKib.coerceIn(0, 1_000_000))
                            put("priority", pol.priority.coerceIn(-1, 1))
                        })
                    }
                    put("taskPolicies", tpObj)
                }
                if (!redactTokens && ex.seriesSources.isNotEmpty()) {
                    val srcObj = JSONObject()
                    for ((k, u) in ex.seriesSources) srcObj.put(k, u)
                    put("seriesSources", srcObj)
                }
                if (!redactTokens && ex.seriesWatchSeasons.isNotEmpty()) {
                    val wObj = JSONObject()
                    for ((k, s) in ex.seriesWatchSeasons) wObj.put(k, s.coerceIn(0, 99))
                    put("seriesWatchSeasons", wObj)
                }
                if (ex.shieldExceptions.isNotEmpty()) {
                    val arr = JSONArray()
                    ex.shieldExceptions.sorted().forEach { arr.put(it) }
                    put("shieldExceptions", arr)
                }
                if (ex.resourceAllows.isNotEmpty()) {
                    val arr = JSONArray()
                    ex.resourceAllows.sorted().forEach { arr.put(it) }
                    put("resourceAllows", arr)
                }
            })
        }
        return root.toString()
    }

    private fun deserializeSnapshotJson(root: JSONObject, partials: Map<String, ByteArray>): BackupSnapshot {
        fun JSONObject.optStrNull(k: String): String? = if (has(k) && !isNull(k)) optString(k) else null
        fun JSONObject.optLongNull(k: String): Long? = if (has(k) && !isNull(k)) optLong(k) else null
        fun JSONObject.optIntNull(k: String): Int? = if (has(k) && !isNull(k)) optInt(k) else null

        val tasks = mutableListOf<Task>()
        val tasksArr = root.optJSONArray("tasks") ?: JSONArray()
        for (i in 0 until tasksArr.length()) {
            val o = tasksArr.getJSONObject(i)
            val state = runCatching { State.valueOf(o.optString("state", "PAUSED")) }.getOrDefault(State.PAUSED)
            tasks += Task(
                id = o.optLong("id", 0L),
                url = o.optString("url"),
                name = o.optString("name"),
                state = state,
                bytes = o.optLong("bytes", 0L),
                total = o.optLongNull("total"),
                tag = o.optStrNull("tag"),
                modified = o.optStrNull("modified"),
                uri = o.optStrNull("uri"),
                sha256 = o.optStrNull("sha256"),
                revision = o.optLong("revision", 0L),
                attempt = o.optLong("attempt", 0L),
                file = o.optStrNull("file"),
                stateFile = o.optStrNull("stateFile"),
                problem = o.optStrNull("problem"),
                retries = o.optInt("retries", 0),
                created = o.optLong("created", 0L),
                thumbnail = o.optStrNull("thumbnail"),
                platform = o.optStrNull("platform"),
                formatLabel = o.optStrNull("formatLabel"),
                formatSelector = o.optStrNull("formatSelector"),
                durationSec = o.optLongNull("durationSec"),
                subtitles = o.optBoolean("subtitles", false),
                sourcePageUrl = o.optStrNull("sourcePageUrl"),
                extractorId = o.optStrNull("extractorId"),
                transferEngineId = o.optStrNull("transferEngineId"),
                mimeType = o.optStrNull("mimeType"),
                resumeSupported = o.optIntNull("resumeSupported"),
                startedAt = o.optLongNull("startedAt"),
                completedAt = o.optLongNull("completedAt"),
                updatedAt = o.optLong("updatedAt", 0L),
                activeDurationMs = o.optLong("activeDurationMs", 0L),
                subtitleStatus = o.optStrNull("subtitleStatus"),
                originalName = o.optStrNull("originalName"),
                relativeSubPath = o.optStrNull("relativeSubPath"),
                groupKey = o.optStrNull("groupKey"),
                groupTitle = o.optStrNull("groupTitle"),
                seasonNumber = o.optIntNull("seasonNumber"),
                episodeNumber = o.optIntNull("episodeNumber"),
                mediaCategory = o.optStrNull("mediaCategory"),
                tracksJson = o.optStrNull("tracksJson"),
                tracksVerified = o.optInt("tracksVerified", 0),
                organizedName = o.optStrNull("organizedName"),
                displayName = o.optStrNull("displayName"),
                filenameOrigin = o.optStrNull("filenameOrigin"),
            )
        }

        val segments = mutableListOf<Segment>()
        val segArr = root.optJSONArray("segments") ?: JSONArray()
        for (i in 0 until segArr.length()) {
            val o = segArr.getJSONObject(i)
            segments += Segment(
                task = o.optLong("task"),
                start = o.optLong("start"),
                endExclusive = o.optLong("endExclusive"),
                saved = o.optLong("saved"),
            )
        }

        val attempts = mutableListOf<Attempt>()
        val attArr = root.optJSONArray("attempts") ?: JSONArray()
        for (i in 0 until attArr.length()) {
            val o = attArr.getJSONObject(i)
            attempts += Attempt(
                task = o.optLong("task"),
                time = o.optLong("time"),
                reason = o.optString("reason"),
            )
        }

        val bookmarks = mutableListOf<Bookmark>()
        val bmArr = root.optJSONArray("bookmarks") ?: JSONArray()
        for (i in 0 until bmArr.length()) {
            val o = bmArr.getJSONObject(i)
            val u = o.optString("url")
            if (u.isNotBlank()) bookmarks += Bookmark(url = u, title = o.optString("title", u))
        }

        val dpJson = root.optJSONObject("downloadPrefs")
        val dp = if (dpJson != null) {
            DownloadPrefs(
                parallel = dpJson.optInt("parallel", 3).coerceIn(1, 6),
                connections = dpJson.optInt("connections", 8).coerceIn(1, 16),
                limitKib = dpJson.optInt("limitKib", 0).coerceAtLeast(0),
                previousLimitKib = dpJson.optInt("previousLimitKib", -1),
                wifiOnly = dpJson.optBoolean("wifiOnly", false),
                smart = dpJson.optBoolean("smart", true),
                tree = null, // SAF URI grants are app-install scoped and must be re-picked on new installs
                hash = dpJson.optBoolean("hash", true),
                enableNewPipe = dpJson.optBoolean("enableNewPipe", true),
                enableYtDlp = dpJson.optBoolean("enableYtDlp", true),
                enableCobalt = dpJson.optBoolean("enableCobalt", false),
                cobaltUrl = dpJson.optString("cobaltUrl", ""),
                preferredEngine = dpJson.optString("preferredEngine", "AUTO"),
                thumbnails = dpJson.optBoolean("thumbnails", true),
                binaryUnits = dpJson.optBoolean("binaryUnits", false),
                transferMode = dpJson.optString("transferMode", if (dpJson.optBoolean("smart", true)) "SMART" else "MANUAL")
                    .takeIf { it in setOf("SMART", "ULTRA", "STABLE", "DATA_SAVER", "MANUAL") } ?: "SMART",
                directTransport = dpJson.optString("directTransport", "AUTO")
                    .takeIf { it in setOf("AUTO", "ZAJIL", "OKHTTP") } ?: "AUTO",
            )
        } else DownloadPrefs()

        val exJson = root.optJSONObject("extras")
        val extras = if (exJson != null) {
            val policies = LinkedHashMap<Long, TaskPolicyBackup>()
            exJson.optJSONObject("taskPolicies")?.let { tp ->
                val keys = tp.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val tid = k.toLongOrNull() ?: continue
                    val o = tp.optJSONObject(k) ?: continue
                    val cap = o.optInt("capKib", 0).coerceIn(0, 1_000_000)
                    val prio = o.optInt("priority", 0).coerceIn(-1, 1)
                    if (cap > 0 || prio != 0) policies[tid] = TaskPolicyBackup(cap, prio)
                }
            }
            val seriesSrc = LinkedHashMap<String, String>()
            exJson.optJSONObject("seriesSources")?.let { ss ->
                val keys = ss.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val u = ss.optString(k, "").trim()
                    if (k.isNotBlank() && u.startsWith("https://") && com.abdallahaler.admglass.browser.journalKey(u, false) != null) {
                        seriesSrc[k] = u
                    }
                }
            }
            val watchSeasons = LinkedHashMap<String, Int>()
            exJson.optJSONObject("seriesWatchSeasons")?.let { sw ->
                val keys = sw.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val s = sw.optInt(k, -1)
                    if (k.isNotBlank() && s in 0..99) watchSeasons[k] = s
                }
            }
            val shieldEx = LinkedHashSet<String>()
            exJson.optJSONArray("shieldExceptions")?.let { arr ->
                for (i in 0 until arr.length()) arr.optString(i).trim().takeIf { it.isNotBlank() }?.let(shieldEx::add)
            }
            val resAllows = LinkedHashSet<String>()
            exJson.optJSONArray("resourceAllows")?.let { arr ->
                for (i in 0 until arr.length()) arr.optString(i).trim().takeIf { it.isNotBlank() }?.let(resAllows::add)
            }
            BackupExtras(
                cardDisplayMask = exJson.optInt("cardDisplayMask", 0) and 0x3F,
                taskPolicies = policies,
                seriesSources = seriesSrc,
                seriesWatchSeasons = watchSeasons,
                shieldExceptions = shieldEx,
                resourceAllows = resAllows,
            )
        } else BackupExtras()

        return BackupSnapshot(
            tasks = tasks,
            segments = segments,
            attempts = attempts,
            bookmarks = bookmarks,
            downloadPrefs = dp,
            appearanceJson = root.optString("appearanceJson", "{}"),
            partialPayloads = partials,
            extras = extras,
        )
    }

    private fun deriveKey(passphrase: String, salt: ByteArray): SecretKeySpec {
        val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        val spec = PBEKeySpec(passphrase.toCharArray(), salt, PBKDF2_ITERATIONS, 256)
        return SecretKeySpec(factory.generateSecret(spec).encoded, "AES")
    }

    private fun encryptBytes(plain: ByteArray, passphrase: String): ByteArray {
        val rng = SecureRandom()
        val salt = ByteArray(SALT_LEN).also { rng.nextBytes(it) }
        val iv = ByteArray(IV_LEN).also { rng.nextBytes(it) }
        val key = deriveKey(passphrase, salt)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
        val ct = cipher.doFinal(plain)
        return ByteArray(SALT_LEN + IV_LEN + ct.size).apply {
            System.arraycopy(salt, 0, this, 0, SALT_LEN)
            System.arraycopy(iv, 0, this, SALT_LEN, IV_LEN)
            System.arraycopy(ct, 0, this, SALT_LEN + IV_LEN, ct.size)
        }
    }

    private fun decryptBytes(blob: ByteArray, passphrase: String): ByteArray {
        if (blob.size <= SALT_LEN + IV_LEN + 16) {
            throw IllegalArgumentException("Corrupt encrypted payload")
        }
        val salt = blob.copyOfRange(0, SALT_LEN)
        val iv = blob.copyOfRange(SALT_LEN, SALT_LEN + IV_LEN)
        val ct = blob.copyOfRange(SALT_LEN + IV_LEN, blob.size)
        val key = deriveKey(passphrase, salt)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
        return try {
            cipher.doFinal(ct)
        } catch (e: Exception) {
            throw IllegalArgumentException("Wrong passphrase or tampered encrypted backup", e)
        }
    }

    fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
}

/** Android Context + Room + DataStore + App-Private Partials orchestrator for Full Backup & Restore. */
object FullBackupManager {
    private val lock = Mutex()
    private val busy = setOf(State.DOWNLOADING, State.MERGING, State.VERIFYING, State.ANALYZING, State.QUEUED, State.WAITING_NETWORK)
    private fun requireIdle(tasks: List<Task>) {
        check(tasks.none { it.state in busy }) { "Pause downloads first / أوقف التنزيلات مؤقتًا أولًا" }
    }


    suspend fun exportToUri(
        context: Context,
        dao: QueueDao,
        uri: Uri,
        options: FullBackupOptions = FullBackupOptions(),
    ): Result<FullBackupSummary> = withContext(Dispatchers.IO) {
        runCatching {
            lock.withLock {
                val tasks = dao.allTasksSnapshot()
                val segments = dao.allSegmentsSnapshot()
                val attempts = dao.allAttemptsSnapshot()
                val bookmarks = dao.allBookmarksSnapshot()
                val dlPrefs = context.downloadPrefs().first()
                val apPrefs = context.appearancePrefsFlow().first()

                requireIdle(tasks)
                val partials = linkedMapOf<String, File>()
                val warnings = mutableListOf<String>()
                if (options.includePartialFiles && !options.redactSensitiveTokens) {
                    for (t in tasks.filter { it.state != State.COMPLETED && it.state != State.CANCELLED }) {
                        val state = t.stateFile?.takeIf { it.isNotBlank() }?.let(::File)
                        val file = if (state != null && state.name.endsWith(".zajil-state"))
                            File(state.path.removeSuffix(".zajil-state") + ".zajil-part")
                        else t.file?.takeIf { it.isNotBlank() }?.let(::File)
                        if (file == null && state == null && t.bytes > 0) {
                            warnings += "#${t.id} · ${t.bytes} B · missing partial / ملف جزئي غير متاح"
                            continue
                        }
                        for ((kind, f) in listOf("file" to file, "state" to state)) {
                            if (f == null) continue
                            require(f.canonicalFile.toPath().startsWith(context.filesDir.canonicalFile.toPath()))
                            check(f.isFile && f.canRead()) { "Task #${t.id} · $kind unavailable / ملف غير متاح" }
                            partials["partials/task_${t.id}_$kind"] = f
                        }
                    }
                } else warnings += "Partial files excluded / لم تُضمّن الملفات الجزئية"

                val cardMask = context.getSharedPreferences("cards", Context.MODE_PRIVATE).getInt("mask", 0)
                val policyPrefs = context.getSharedPreferences("transfer-policy", Context.MODE_PRIVATE).all
                val taskPolicies = LinkedHashMap<Long, TaskPolicyBackup>()
                for (t in tasks) {
                    val cap = (policyPrefs["cap:${t.id}"] as? Int)?.coerceIn(0, 1_000_000) ?: 0
                    val prio = (policyPrefs["priority:${t.id}"] as? Int)?.coerceIn(-1, 1) ?: 0
                    if (cap > 0 || prio != 0) taskPolicies[t.id] = TaskPolicyBackup(cap, prio)
                }
                val seriesSources = LinkedHashMap<String, String>()
                if (!options.redactSensitiveTokens) {
                    val rawSrc = context.getSharedPreferences("series-sources", Context.MODE_PRIVATE).all
                    for ((k, v) in rawSrc) {
                        val u = (v as? String)?.trim().orEmpty()
                        if (u.startsWith("https://") && com.abdallahaler.admglass.browser.journalKey(u, false) != null) {
                            seriesSources[k] = u
                        }
                    }
                }
                val seriesWatches = LinkedHashMap<String, Int>()
                if (!options.redactSensitiveTokens) {
                    val rawWatch = context.getSharedPreferences("series-watch", Context.MODE_PRIVATE).all
                    for ((k, v) in rawWatch) {
                        if (k.startsWith("season:")) {
                            val s = (v as? Int) ?: continue
                            if (s in 0..99) seriesWatches[k.removePrefix("season:")] = s
                        }
                    }
                }
                val protPrefs = context.getSharedPreferences("browser-protection", Context.MODE_PRIVATE)
                val shieldEx = protPrefs.getStringSet("allow", emptySet()).orEmpty().toSet()
                val resAllows = protPrefs.getStringSet("resources", emptySet()).orEmpty().toSet()

                val snapshot = BackupSnapshot(
                    tasks = tasks,
                    segments = segments,
                    attempts = attempts,
                    bookmarks = bookmarks,
                    downloadPrefs = dlPrefs,
                    appearanceJson = apPrefs.toExportJson(),
                    extras = BackupExtras(
                        cardDisplayMask = cardMask and 0x3F,
                        taskPolicies = taskPolicies,
                        seriesSources = seriesSources,
                        seriesWatchSeasons = seriesWatches,
                        shieldExceptions = shieldEx,
                        resourceAllows = resAllows,
                    ),
                )
                val summary = context.contentResolver.openOutputStream(uri, "w")?.use { out ->
                    StreamingBackup.write(snapshot, partials, out, options)
                } ?: error("Unable to open destination URI for writing backup")
                summary.copy(warnings = summary.warnings + warnings)
            }
        }
    }

    suspend fun restoreFromUri(
        context: Context,
        dao: QueueDao,
        uri: Uri,
        passphrase: String? = null,
        mode: BackupRestoreMode = BackupRestoreMode.MERGE_SAFE,
    ): Result<RestoreReport> = withContext(Dispatchers.IO) {
        runCatching {
            lock.withLock {
                val staging = java.nio.file.Files.createTempDirectory(context.filesDir.toPath(), "restore-").toFile()
                val previousPrefs = context.downloadSettings.data.first()
                val previousAppearance = context.appearanceStore.data.first()
                val cardsPrefs = context.getSharedPreferences("cards", Context.MODE_PRIVATE)
                val policyPrefs = context.getSharedPreferences("transfer-policy", Context.MODE_PRIVATE)
                val sourcesPrefs = context.getSharedPreferences("series-sources", Context.MODE_PRIVATE)
                val protPrefs = context.getSharedPreferences("browser-protection", Context.MODE_PRIVATE)
                val prevCardMask = cardsPrefs.getInt("mask", 0)
                val prevPolicies = HashMap(policyPrefs.all)
                val prevSources = HashMap(sourcesPrefs.all)
                val prevAllow = protPrefs.getStringSet("allow", emptySet()).orEmpty().toSet()
                val prevRes = protPrefs.getStringSet("resources", emptySet()).orEmpty().toSet()
                var changedPrefs = false
                var committed = false
                try {
                    val (decoded, staged) = context.contentResolver.openInputStream(uri)?.use { input ->
                        StreamingBackup.read(input, passphrase, staging)
                    } ?: error("Unable to open backup URI for reading")

                    val snap = decoded.snapshot
                    val warnings = mutableListOf<String>()
                    if (decoded.summary.urlsRedacted) {
                        warnings += "Backup had sensitive tokens redacted; signed CDN links will need Refresh Link before resuming"
                    }

                    check(snap.tasks.map { it.id }.distinct().size == snap.tasks.size)
                    require(JSONObject(snap.appearanceJson).optInt("schema") == 1)
                    val report = withContext(NonCancellable) {
                        (context.applicationContext as AdmApp).store.withTransaction {
                            requireIdle(dao.allTasksSnapshot())
                            if (mode == BackupRestoreMode.REPLACE_ALL) {
                                dao.clearRestoredAttempts()
                                dao.deleteAllTasksForRestore()
                                dao.deleteAllBookmarksForRestore()
                            }

                            val existing = dao.allTasksSnapshot()
                            val existingKeys = existing.map { "${it.url}|${it.name}" }.toMutableSet()

                            val restoredPartialsRoot = staging
                            val oldToNewId = HashMap<Long, Long>()
                            var tasksRestored = 0
                            var tasksSkipped = 0
                            var partialsRestored = 0

                            // Restore oldest first to preserve chronological ordering
                            for (oldTask in snap.tasks.sortedBy { it.id }) {
                                val dedupKey = "${oldTask.url}|${oldTask.name}"
                                if (mode == BackupRestoreMode.MERGE_SAFE && dedupKey in existingKeys) {
                                    tasksSkipped++
                                    continue
                                }
                                val (safeState, safeProblem) = FullBackupArchive.sanitizeRestoredState(oldTask.state)
                                val insertedId = dao.enqueue(
                                    oldTask.copy(
                                        id = 0L,
                                        state = safeState,
                                        problem = safeProblem ?: oldTask.problem,
                                        file = null,
                                        stateFile = null,
                                    )
                                )
                                oldToNewId[oldTask.id] = insertedId
                                existingKeys += dedupKey
                                tasksRestored++

                                // Restore private partial data + Zajil resume state under current app filesDir
                                val prefix = "partials/task_${oldTask.id}_"
                                val dir = File(restoredPartialsRoot, "task_$insertedId")
                                fun materialize(kind: String, name: String): File? {
                                    val source = staged[prefix + kind]
                                    val legacy = snap.partialPayloads[prefix + kind]
                                    if (source == null && legacy == null) return null
                                    require(name.isNotBlank() && name != "." && name != ".." && name == File(name).name)
                                    dir.mkdirs()
                                    val dest = File(dir, name)
                                    require(!dest.exists())
                                    if (source != null) check(source.renameTo(dest)) else dest.writeBytes(requireNotNull(legacy))
                                    partialsRestored++
                                    return dest
                                }
                                val stateName = oldTask.stateFile?.substringAfterLast('/') ?: "resume.state"
                                val zajil = stateName.endsWith(".zajil-state")
                                val leaf = if (zajil) stateName.removeSuffix(".zajil-state")
                                    else oldTask.file?.substringAfterLast('/') ?: "data.part"
                                require(leaf.isNotBlank() && leaf != "." && leaf != "..")
                                val file = materialize("file", if (zajil) "$leaf.zajil-part" else leaf)
                                val state = materialize("state", stateName)
                                if (zajil) check((file == null) == (state == null)) { "Incomplete Zajil file pair" }
                                if (file != null) check(dao.updatePartialFilePath(insertedId, File(dir, leaf).absolutePath, System.currentTimeMillis()) == 1)
                                if (state != null) check(dao.keepState(insertedId, oldTask.attempt, state.absolutePath) == 1)
                                if (file == null && state == null && oldTask.bytes > 0 && oldTask.state != State.COMPLETED) {
                                    dao.forgetFiles(insertedId)
                                    warnings += "#${oldTask.id} · no resume data / لا توجد بيانات استئناف"
                                }
                            }

                            // Restore segments with remapped task IDs
                            var segmentsRestored = 0
                            val remappedSegments = snap.segments.mapNotNull { seg ->
                                val newId = oldToNewId[seg.task] ?: return@mapNotNull null
                                seg.copy(task = newId)
                            }
                            if (remappedSegments.isNotEmpty()) {
                                dao.save(remappedSegments)
                                segmentsRestored = remappedSegments.size
                            }

                            // Restore attempt history with remapped task IDs
                            var attemptsRestored = 0
                            for (att in snap.attempts) {
                                val newId = oldToNewId[att.task] ?: continue
                                dao.log(att.copy(id = 0L, task = newId))
                                attemptsRestored++
                            }

                            // Restore browser bookmarks
                            var bookmarksRestored = 0
                            for (bm in snap.bookmarks) {
                                dao.saveBookmark(bm)
                                bookmarksRestored++
                            }

                            // Restore DownloadPrefs + AppearancePrefs + C24/C25 local extras
                            val dp = snap.downloadPrefs
                            changedPrefs = true
                            context.downloadSettings.edit { p ->
                                p[PrefKeys.parallel] = dp.parallel
                                p[PrefKeys.connections] = dp.connections
                                p[PrefKeys.limit] = dp.limitKib
                                p[PrefKeys.previousLimit] = dp.previousLimitKib
                                p[PrefKeys.wifiOnly] = dp.wifiOnly
                                p[PrefKeys.smart] = dp.smart
                                p[PrefKeys.hash] = dp.hash
                                p[PrefKeys.enableNewPipe] = dp.enableNewPipe
                                p[PrefKeys.enableYtDlp] = dp.enableYtDlp
                                p[PrefKeys.enableCobalt] = dp.enableCobalt
                                p[PrefKeys.cobaltUrl] = dp.cobaltUrl
                                p[PrefKeys.preferredEngine] = dp.preferredEngine
                                p[PrefKeys.thumbnails] = dp.thumbnails
                                p[PrefKeys.binaryUnits] = dp.binaryUnits
                                p[PrefKeys.transferMode] = dp.transferMode
                                p[PrefKeys.directTransport] = dp.directTransport
                            }
                            context.importAppearanceJson(snap.appearanceJson).getOrThrow()

                            val ex = snap.extras
                            cardsPrefs.edit().putInt("mask", ex.cardDisplayMask and 0x3F).apply()
                            policyPrefs.edit().apply {
                                if (mode == BackupRestoreMode.REPLACE_ALL) clear()
                                for ((oldId, pol) in ex.taskPolicies) {
                                    val newId = oldToNewId[oldId] ?: continue
                                    putInt("cap:$newId", pol.capKib.coerceIn(0, 1_000_000))
                                    putInt("priority:$newId", pol.priority.coerceIn(-1, 1))
                                }
                            }.apply()
                            sourcesPrefs.edit().apply {
                                if (mode == BackupRestoreMode.REPLACE_ALL) clear()
                                for ((k, u) in ex.seriesSources) {
                                    if (u.startsWith("https://") && com.abdallahaler.admglass.browser.journalKey(u, false) != null) {
                                        putString(k, u)
                                    }
                                }
                            }.apply()
                            for ((k, season) in ex.seriesWatchSeasons) {
                                if (sourcesPrefs.getString(k, null) != null) {
                                    runCatching { context.scheduleSeries(k, season) }
                                }
                            }
                            protPrefs.edit().apply {
                                val nextAllow = if (mode == BackupRestoreMode.REPLACE_ALL) ex.shieldExceptions else prevAllow + ex.shieldExceptions
                                val nextRes = if (mode == BackupRestoreMode.REPLACE_ALL) ex.resourceAllows else prevRes + ex.resourceAllows
                                putStringSet("allow", nextAllow.toSet())
                                putStringSet("resources", nextRes.toSet())
                            }.apply()

                            RestoreReport(
                                tasksRestored = tasksRestored,
                                tasksSkippedDuplicate = tasksSkipped,
                                segmentsRestored = segmentsRestored,
                                attemptsRestored = attemptsRestored,
                                bookmarksRestored = bookmarksRestored,
                                partialFilesRestored = partialsRestored,
                                settingsRestored = true,
                                warnings = warnings,
                            )
                        }
                        .also { committed = true }
                    }
                    staged.values.forEach { it.delete() }
                    staging.delete() // Only succeeds if no restored directories remain
                    report
                } catch (failure: Throwable) {
                    if (committed) throw failure
                    if (changedPrefs) withContext(NonCancellable) {
                        context.downloadSettings.updateData { previousPrefs }
                        context.appearanceStore.updateData { previousAppearance }
                        cardsPrefs.edit().putInt("mask", prevCardMask).apply()
                        policyPrefs.edit().apply {
                            clear()
                            for ((k, v) in prevPolicies) if (v is Int) putInt(k, v)
                        }.apply()
                        sourcesPrefs.edit().apply {
                            clear()
                            for ((k, v) in prevSources) if (v is String) putString(k, v)
                        }.apply()
                        protPrefs.edit().putStringSet("allow", prevAllow).putStringSet("resources", prevRes).apply()
                    }
                    staging.deleteRecursively()
                    throw failure
                }
            }
        }
    }
}
