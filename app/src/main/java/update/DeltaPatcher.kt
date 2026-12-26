package com.abdallahaler.admglass.update

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import com.abdallahaler.admglass.engine.FileIntegrityValidator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.DataInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.zip.GZIPInputStream

data class DeltaManifest(
    val schemaVersion: Int,
    val packageName: String,
    val channel: String,
    val buildId: String,
    val baseVersionCode: Long,
    val baseVersionName: String,
    val baseApkSha256: String,
    val baseApkSize: Long,
    val targetVersionCode: Long,
    val targetVersionName: String,
    val targetApkSha256: String,
    val targetApkSize: Long,
    val abi: String,
    val minSdk: Int,
    val signingCertSha256: String,
    val algorithm: String,
    val payloadOffset: Long,
    val patchFileSize: Long,
    val notesAr: String,
    val notesEn: String,
) {
    val bytesSaved: Long get() = (targetApkSize - patchFileSize).coerceAtLeast(0L)
}

/**
 * ADM Glass Local Binary Delta Patcher (.adm8 v1 — inspired by MPV67 L8).
 *
 * Binary layout:
 * - 4 bytes ASCII magic: "ADM8"
 * - 2 bytes big-endian uint16: format version (1)
 * - 4 bytes big-endian uint32: JSON manifest length (bounded <= 65536 bytes)
 * - N bytes UTF-8 JSON manifest
 * - Remaining bytes: GZIP-compressed stream of opcodes:
 *     0x01 (COPY):   uint64 baseOffset + uint32 length  -> copy from base APK
 *     0x02 (INSERT): uint32 length + raw bytes          -> write literal bytes
 *     0x00 (EOF):    end of patch
 *
 * Security invariants (fail-closed):
 * - Rejects unknown magic, oversize manifests, wrong package, downgrades, mismatched base APK SHA-256,
 *   mismatched target SHA-256 or size, non-APK output, and mismatched signing certificate.
 */
object DeltaPatcher {
    private val MAGIC = byteArrayOf('A'.code.toByte(), 'D'.code.toByte(), 'M'.code.toByte(), '8'.code.toByte())
    private const val MAX_MANIFEST_BYTES = 65_536
    private const val OP_EOF = 0
    private const val OP_COPY = 1
    private const val OP_INSERT = 2

    internal fun rejection(base: Long, target: Long, current: Long, ar: Boolean): String? = when {
        target == current -> if (ar) "أنت تستخدم هذا الإصدار بالفعل." else "This version is already installed."
        target < current -> if (ar) "الإصدار المثبّت أحدث من هذا الملف." else "The installed version is newer."
        base != current -> if (ar) "هذا الملف يحتاج الإصدار رقم $base. اختر التحديث المناسب أو التطبيق الكامل." else "Requires build $base. Choose a matching patch or the full APK."
        else -> null
    }

    fun inspectPatchFile(patchFile: File): Result<DeltaManifest> = runCatching {
        require(patchFile.isFile && patchFile.length() > 16) { "Patch file is missing or too small" }
        DataInputStream(BufferedInputStream(FileInputStream(patchFile))).use { dis ->
            val magic = ByteArray(4)
            dis.readFully(magic)
            require(magic.contentEquals(MAGIC)) { "Not a valid ADM8 delta package (invalid magic header)" }
            val fmtVer = dis.readUnsignedShort()
            require(fmtVer == 1) { "Unsupported ADM8 format version: $fmtVer" }
            val manifestLen = dis.readInt()
            require(manifestLen in 2..MAX_MANIFEST_BYTES) { "Invalid manifest size: $manifestLen" }
            val manifestBytes = ByteArray(manifestLen)
            dis.readFully(manifestBytes)
            val json = JSONObject(String(manifestBytes, Charsets.UTF_8))
            val notes = json.optJSONObject("releaseNotes")
            DeltaManifest(
                schemaVersion = json.optInt("schemaVersion", 0),
                packageName = json.optString("packageName"),
                channel = json.optString("channel", "alpha"),
                buildId = json.optString("buildId"),
                baseVersionCode = json.optLong("baseVersionCode", 0),
                baseVersionName = json.optString("baseVersionName"),
                baseApkSha256 = json.optString("baseApkSha256").lowercase(),
                baseApkSize = json.optLong("baseApkSize", 0),
                targetVersionCode = json.optLong("targetVersionCode", 0),
                targetVersionName = json.optString("targetVersionName"),
                targetApkSha256 = json.optString("targetApkSha256").lowercase(),
                targetApkSize = json.optLong("targetApkSize", 0),
                abi = json.optString("abi", "arm64-v8a"),
                minSdk = json.optInt("minSdk", 26),
                signingCertSha256 = json.optString("signingCertSha256").lowercase(),
                algorithm = json.optString("algorithm", "adm8-copy-insert-zlib-v1"),
                payloadOffset = 10L + manifestLen.toLong(),
                patchFileSize = patchFile.length(),
                notesAr = notes?.optString("ar").orEmpty(),
                notesEn = notes?.optString("en").orEmpty(),
            )
        }
    }

    /**
     * Pure-JVM byte-identical APK reconstruction from [baseApk] + [patchFile] -> [targetApk].
     * Strictly verifies base SHA-256 before patching and target SHA-256 + size after patching.
     */
    fun applyPatch(
        baseApk: File,
        patchFile: File,
        targetApk: File,
        expectedPackage: String,
        currentVersionCode: Long,
        onProgress: (Float) -> Unit = {},
    ): Result<DeltaManifest> = runCatching {
        val manifest = inspectPatchFile(patchFile).getOrThrow()
        require(manifest.schemaVersion == 1) { "Unsupported delta schema: ${manifest.schemaVersion}" }
        require(manifest.packageName == expectedPackage) { "Package mismatch: ${manifest.packageName}" }
        require(manifest.targetVersionCode > currentVersionCode) {
            "Downgrade or same-version patch rejected (target ${manifest.targetVersionCode} <= current $currentVersionCode)"
        }
        require(manifest.baseApkSha256.length == 64 && manifest.targetApkSha256.length == 64) {
            "Incomplete SHA-256 metadata in delta manifest"
        }

        // 1. Verify installed base APK byte-for-byte via SHA-256 (never trust versionCode alone)
        onProgress(5f)
        val actualBaseSha = sha256File(baseApk)
        require(actualBaseSha == manifest.baseApkSha256) {
            "Installed base APK does not match this delta patch (base SHA-256 mismatch)"
        }

        // 2. Check free disk space
        val parentDir = targetApk.parentFile ?: File(".")
        parentDir.mkdirs()
        val needed = manifest.targetApkSize + (16L * 1024L * 1024L)
        require(parentDir.usableSpace >= needed) { "Insufficient storage space to reconstruct APK" }

        // 3. Stream COPY/INSERT opcodes from GZIP payload
        val md = MessageDigest.getInstance("SHA-256")
        var written = 0L
        val buf = ByteArray(64 * 1024)
        RandomAccessFile(baseApk, "r").use { baseRaf ->
            FileInputStream(patchFile).use { fis ->
                var skipped = 0L
                while (skipped < manifest.payloadOffset) {
                    val s = fis.skip(manifest.payloadOffset - skipped)
                    if (s <= 0) error("Unexpected EOF seeking to delta payload")
                    skipped += s
                }
                DataInputStream(BufferedInputStream(GZIPInputStream(fis))).use { pin ->
                    FileOutputStream(targetApk).use { out ->
                        var done = false
                        while (!done) {
                            val op = pin.readUnsignedByte()
                            when (op) {
                                OP_EOF -> done = true
                                OP_COPY -> {
                                    val offset = pin.readLong()
                                    val len = pin.readInt()
                                    require(offset >= 0 && len >= 0 && offset + len <= baseRaf.length()) {
                                        "Invalid COPY range in delta patch"
                                    }
                                    baseRaf.seek(offset)
                                    var rem = len
                                    while (rem > 0) {
                                        val chunk = minOf(rem, buf.size)
                                        baseRaf.readFully(buf, 0, chunk)
                                        md.update(buf, 0, chunk)
                                        out.write(buf, 0, chunk)
                                        rem -= chunk
                                        written += chunk
                                    }
                                }
                                OP_INSERT -> {
                                    val len = pin.readInt()
                                    require(len >= 0 && written + len <= manifest.targetApkSize + 1024) {
                                        "Invalid INSERT length in delta patch"
                                    }
                                    var rem = len
                                    while (rem > 0) {
                                        val chunk = minOf(rem, buf.size)
                                        pin.readFully(buf, 0, chunk)
                                        md.update(buf, 0, chunk)
                                        out.write(buf, 0, chunk)
                                        rem -= chunk
                                        written += chunk
                                    }
                                }
                                else -> error("Unknown delta opcode: $op")
                            }
                            if (manifest.targetApkSize > 0) {
                                onProgress(10f + (written * 85f / manifest.targetApkSize).coerceIn(0f, 85f))
                            }
                        }
                    }
                }
            }
        }

        // 4. Verify exact reconstructed size & SHA-256 (byte-identical guarantee)
        if (written != manifest.targetApkSize) {
            targetApk.delete()
            error("Reconstructed APK size mismatch: $written != ${manifest.targetApkSize}")
        }
        val actualTargetSha = md.digest().joinToString("") { "%02x".format(it) }
        if (actualTargetSha != manifest.targetApkSha256) {
            targetApk.delete()
            error("Reconstructed APK SHA-256 mismatch! Update rejected.")
        }
        onProgress(100f)
        manifest
    }

    /**
     * Copies a single user-selected SAF URI (Google Drive or local storage) into private cache
     * once so Drive is never fetched twice, then inspects its .adm8 header.
     */
    suspend fun stageFromSafUri(context: Context, uri: Uri): Result<Pair<File, DeltaManifest>> = withContext(Dispatchers.IO) {
        runCatching {
            val dir = File(context.cacheDir, "updates").apply { mkdirs() }
            val staged = File(dir, "staged_update.adm8")
            context.contentResolver.openInputStream(uri)?.use { input ->
                staged.outputStream().use { output -> input.copyTo(output, 64 * 1024) }
            } ?: error("Cannot read selected file from provider")
            val manifest = inspectPatchFile(staged).getOrElse {
                staged.delete()
                throw it
            }
            staged to manifest
        }
    }

    /**
     * End-to-end Android delta reconstruction + fail-closed APK signature verification.
     */
    suspend fun reconstructAndVerifyOnDevice(
        context: Context,
        stagedPatch: File,
        onProgress: (Float) -> Unit,
    ): Result<Pair<File, DeltaManifest>> = withContext(Dispatchers.IO) {
        runCatching {
            val baseApk = File(context.applicationInfo.sourceDir)
            require(baseApk.isFile && baseApk.canRead()) { "Cannot read installed base APK" }
            val pm = context.packageManager
            val pkgInfo = pm.getPackageInfo(context.packageName, 0)
            val currentCode = if (Build.VERSION.SDK_INT >= 28) pkgInfo.longVersionCode else @Suppress("DEPRECATION") pkgInfo.versionCode.toLong()

            val dir = File(context.cacheDir, "updates").apply { mkdirs() }
            val outApk = File(dir, "ADM-Glass-reconstructed.apk")
            if (outApk.exists()) outApk.delete()

            val manifest = applyPatch(
                baseApk = baseApk,
                patchFile = stagedPatch,
                targetApk = outApk,
                expectedPackage = context.packageName,
                currentVersionCode = currentCode,
                onProgress = onProgress,
            ).getOrThrow()

            // Fail-closed APK structure & signing certificate verification
            val integrity = FileIntegrityValidator.validate(outApk, outApk.name)
            if (!integrity.valid || integrity.detectedKind != "zip/apk") {
                outApk.delete()
                error("Reconstructed output is not a valid APK (${integrity.detectedKind})")
            }
            val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else @Suppress("DEPRECATION") PackageManager.GET_SIGNATURES
            val installedInfo = pm.getPackageInfo(context.packageName, flags)
            val archiveInfo = pm.getPackageArchiveInfo(outApk.absolutePath, flags)
                ?: run { outApk.delete(); error("Android failed to parse reconstructed APK archive") }
            if (archiveInfo.packageName != context.packageName) {
                outApk.delete()
                error("Reconstructed APK package mismatch: ${archiveInfo.packageName}")
            }
            val installedCert = certSha256(installedInfo)
                ?: run { outApk.delete(); error("Could not verify installed signing certificate") }
            val archiveCert = certSha256(archiveInfo)
                ?: run { outApk.delete(); error("Could not verify reconstructed APK signing certificate") }
            if (installedCert != archiveCert || (manifest.signingCertSha256.isNotBlank() && archiveCert != manifest.signingCertSha256)) {
                outApk.delete()
                error("Signing certificate mismatch! Update rejected.")
            }
            outApk to manifest
        }
    }

    fun sha256File(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(64 * 1024)
        FileInputStream(file).use { fis ->
            while (true) {
                val n = fis.read(buf)
                if (n < 0) break
                md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    private fun certSha256(info: PackageInfo): String? {
        val certBytes = if (Build.VERSION.SDK_INT >= 28) {
            info.signingInfo?.apkContentsSigners?.firstOrNull()?.toByteArray()
        } else {
            @Suppress("DEPRECATION") info.signatures?.firstOrNull()?.toByteArray()
        } ?: return null
        return MessageDigest.getInstance("SHA-256").digest(certBytes).joinToString("") { "%02x".format(it) }
    }
}
