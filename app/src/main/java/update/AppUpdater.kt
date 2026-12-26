package com.abdallahaler.admglass.update

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.StatFs
import androidx.core.content.FileProvider
import com.abdallahaler.admglass.engine.FileIntegrityValidator
import com.abdallahaler.admglass.engine.GoogleDriveResolver
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

data class UpdateArtifact(
    val abi: String,
    val driveFileId: String,
    val sizeBytes: Long,
    val sha256: String,
    val signingCertSha256: String,
    val downloadUrl: String? = null,
)

data class DeltaArtifact(
    val baseVersionCode: Long,
    val baseVersionName: String,
    val baseApkSha256: String,
    val targetVersionCode: Long,
    val abi: String,
    val fileName: String,
    val driveFileId: String,
    val sizeBytes: Long,
    val sha256: String,
    val algorithm: String,
    val downloadUrl: String? = null,
)

data class UpdateManifest(
    val schemaVersion: Int,
    val packageName: String,
    val channel: String,
    val versionName: String,
    val versionCode: Long,
    val buildId: String,
    val publishedAt: String,
    val minSdk: Int,
    val artifact: UpdateArtifact,
    val deltas: List<DeltaArtifact> = emptyList(),
    val notesAr: String,
    val notesEn: String,
)

sealed interface UpdateCheckResult {
    data class Available(
        val manifest: UpdateManifest,
        val matchedDelta: DeltaArtifact? = null,
        val deltaUnavailableReason: String? = null,
    ) : UpdateCheckResult

    data class UpToDate(val currentVersion: String, val currentCode: Long) : UpdateCheckResult
    data class Error(val message: String) : UpdateCheckResult
}

/**
 * Verified Google Drive In-App Update System (Audit P0-A Hardened):
 * - Delta-first update discovery matching ACTUAL installed APK SHA-256 + versionCode.
 * - Split-APK guard refusing unsafe delta reconstruction with an explicit explanation.
 * - Strict fail-closed APK verification (never bypasses null archiveInfo or null signing certs).
 * - Resumable HTTP Range downloads (.part) + StatFs free-space verification.
 * - Never auto-downloads full APK without explicit user confirmation.
 */
object AppUpdater {
    private val http = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    fun parseManifest(
        rawJson: String,
        expectedPackage: String,
        currentVersionCode: Long,
        installedApkSha256: String? = null,
        isSplitApk: Boolean = false,
    ): UpdateCheckResult {
        return try {
            val json = JSONObject(rawJson)
            val schema = json.optInt("schemaVersion", 0)
            if (schema != 1) return UpdateCheckResult.Error("Unsupported manifest schema: $schema")
            val pkg = json.optString("packageName").ifBlank { json.optString("appId") }
            if (pkg != expectedPackage) return UpdateCheckResult.Error("Manifest package mismatch: $pkg")
            val verCode = json.optLong("versionCode", 0)
            val verName = json.optString("versionName")
            if (verCode <= 0 || verName.isBlank()) return UpdateCheckResult.Error("Invalid manifest version")
            if (verCode <= currentVersionCode) {
                return UpdateCheckResult.UpToDate(verName, currentVersionCode)
            }

            val topSigningCert = json.optString("signingCertSha256").lowercase()
            var chosen: UpdateArtifact? = null

            // Support both `artifacts` array (v1 schema) and singular `artifact` object
            val artifacts = json.optJSONArray("artifacts")
            if (artifacts != null) {
                for (i in 0 until artifacts.length()) {
                    val a = artifacts.getJSONObject(i)
                    val abi = a.optString("abi", "arm64-v8a")
                    if (abi == "arm64-v8a" || abi == "universal") {
                        chosen = UpdateArtifact(
                            abi = abi,
                            driveFileId = a.optString("driveFileId"),
                            sizeBytes = a.optLong("sizeBytes", 0),
                            sha256 = a.optString("sha256").lowercase(),
                            signingCertSha256 = a.optString("signingCertSha256").ifBlank { topSigningCert }.lowercase(),
                            downloadUrl = a.optString("downloadUrl").ifBlank { a.optString("url") }.trim().takeIf { it.startsWith("https://") },
                        )
                        if (abi == "arm64-v8a") break
                    }
                }
            }
            if (chosen == null) {
                json.optJSONObject("artifact")?.let { a ->
                    chosen = UpdateArtifact(
                        abi = a.optString("abi", "arm64-v8a"),
                        driveFileId = a.optString("driveFileId"),
                        sizeBytes = a.optLong("sizeBytes", 0),
                        sha256 = a.optString("sha256").lowercase(),
                        signingCertSha256 = a.optString("signingCertSha256").ifBlank { topSigningCert }.lowercase(),
                        downloadUrl = a.optString("downloadUrl").ifBlank { a.optString("url") }.trim().takeIf { it.startsWith("https://") },
                    )
                }
            }

            val art = chosen ?: return UpdateCheckResult.Error("No compatible ARM64 artifact found")
            if ((art.driveFileId.isBlank() && art.downloadUrl.isNullOrBlank()) || art.sha256.length != 64) {
                return UpdateCheckResult.Error("Incomplete artifact metadata")
            }

            // Parse deltaArtifacts / deltas array
            val deltaList = mutableListOf<DeltaArtifact>()
            val deltasArr = json.optJSONArray("deltaArtifacts") ?: json.optJSONArray("deltas")
            if (deltasArr != null) {
                for (i in 0 until deltasArr.length()) {
                    val d = deltasArr.getJSONObject(i)
                    val dId = d.optString("driveFileId")
                    val dUrl = d.optString("downloadUrl").ifBlank { d.optString("url") }.trim().takeIf { it.startsWith("https://") }
                    val dSha = d.optString("sha256").lowercase()
                    val bCode = d.optLong("baseVersionCode", 0L)
                    if ((dId.isNotBlank() || !dUrl.isNullOrBlank()) && dSha.length == 64 && bCode > 0L) {
                        deltaList += DeltaArtifact(
                            baseVersionCode = bCode,
                            baseVersionName = d.optString("baseVersionName"),
                            baseApkSha256 = d.optString("baseApkSha256").lowercase(),
                            targetVersionCode = d.optLong("targetVersionCode", verCode),
                            abi = d.optString("abi", "arm64-v8a"),
                            fileName = d.optString("fileName", "ADM-Glass-delta.adm8"),
                            driveFileId = dId,
                            sizeBytes = d.optLong("sizeBytes", 0L),
                            sha256 = dSha,
                            algorithm = d.optString("algorithm", "adm8-copy-insert-zlib-v1"),
                            downloadUrl = dUrl,
                        )
                    }
                }
            }

            val (matchedDelta, reason) = selectMatchingDelta(
                deltas = deltaList.filter { it.targetVersionCode == verCode },
                currentVersionCode = currentVersionCode,
                installedApkSha256 = installedApkSha256,
                isSplitApk = isSplitApk,
            )

            val notes = json.optJSONObject("releaseNotes")
            val notesAr = notes?.optString("ar")?.ifBlank { null } ?: json.optString("notesAr")
            val notesEn = notes?.optString("en")?.ifBlank { null } ?: json.optString("notesEn")

            UpdateCheckResult.Available(
                manifest = UpdateManifest(
                    schemaVersion = schema,
                    packageName = pkg,
                    channel = json.optString("channel", "alpha"),
                    versionName = verName,
                    versionCode = verCode,
                    buildId = json.optString("buildId"),
                    publishedAt = json.optString("publishedAt").ifBlank { json.optString("releasedAt") },
                    minSdk = json.optInt("minSdk", json.optInt("minAndroidSdk", 26)),
                    artifact = art,
                    deltas = deltaList,
                    notesAr = notesAr,
                    notesEn = notesEn,
                ),
                matchedDelta = matchedDelta,
                deltaUnavailableReason = reason,
            )
        } catch (e: Exception) {
            UpdateCheckResult.Error("Invalid manifest: ${e.message}")
        }
    }

    /**
     * Pure JVM-testable delta matching policy:
     * - Refuses split-APK installs explicitly.
     * - Requires matching `baseVersionCode`, `abi` (`arm64-v8a`/`universal`), and when
     *   `baseApkSha256` is published, strictly requires exact SHA-256 match against installed APK.
     */
    internal fun selectMatchingDelta(
        deltas: List<DeltaArtifact>,
        currentVersionCode: Long,
        installedApkSha256: String?,
        isSplitApk: Boolean,
    ): Pair<DeltaArtifact?, String?> {
        if (isSplitApk) {
            return null to "التطبيق مثبّت بصيغة Split APK؛ التحديث التفاضلي يتطلب APK موحّدًا."
        }
        if (deltas.isEmpty()) {
            return null to "لا يوجد ملف تحديث تفاضلي (.adm8) لهذا الإصدار في الـ manifest."
        }
        val byVersion = deltas.filter {
            it.baseVersionCode == currentVersionCode && (it.abi == "arm64-v8a" || it.abi == "universal")
        }
        if (byVersion.isEmpty()) {
            return null to "لا يوجد ملف فرق مخصص للنسخة المثبّتة (v$currentVersionCode)؛ يمكنك استخدام APK الكامل."
        }
        val shaNorm = installedApkSha256?.lowercase()
        val exact = byVersion.filter { d ->
            d.sizeBytes > 0 && d.algorithm in setOf("adm8-copy-insert-zlib-v1", "adm8-zip-copy-insert-zlib-v1") &&
                (d.baseApkSha256.isBlank() || (shaNorm != null && d.baseApkSha256 == shaNorm))
        }.minWithOrNull(compareBy<DeltaArtifact> { it.baseApkSha256.isBlank() }.thenBy { it.sizeBytes })
        return if (exact != null) {
            exact to null
        } else {
            null to "بصمة APK المثبّت لا تطابق قاعدة ملف الفرق (baseApkSha256 mismatch)."
        }
    }

    suspend fun check(context: Context, manifestDriveIdOrUrl: String): UpdateCheckResult = withContext(Dispatchers.IO) {
        val url = if (manifestDriveIdOrUrl.startsWith("http")) {
            GoogleDriveResolver.toDirectDownloadUrl(manifestDriveIdOrUrl) ?: manifestDriveIdOrUrl
        } else {
            "https://drive.usercontent.google.com/download?id=${manifestDriveIdOrUrl.trim()}&export=download&confirm=t"
        }
        val pkgInfo = context.packageManager.getPackageInfo(context.packageName, 0)
        val currentCode = if (Build.VERSION.SDK_INT >= 28) pkgInfo.longVersionCode else @Suppress("DEPRECATION") pkgInfo.versionCode.toLong()
        val isSplit = !context.applicationInfo.splitSourceDirs.isNullOrEmpty()
        val baseApk = context.applicationInfo.sourceDir?.let { File(it) }
        val installedSha = if (!isSplit && baseApk != null && baseApk.isFile) {
            runCatching { DeltaPatcher.sha256File(baseApk) }.getOrNull()
        } else null

        try {
            val req = Request.Builder().url(url).get().build()
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@withContext UpdateCheckResult.Error("HTTP ${resp.code}")
                val body = resp.body?.string().orEmpty()
                if (body.trimStart().startsWith("<")) {
                    return@withContext UpdateCheckResult.Error("Drive returned HTML (file may be private or require sign-in)")
                }
                parseManifest(body, context.packageName, currentCode, installedSha, isSplit)
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            UpdateCheckResult.Error(e.message ?: "Network error")
        }
    }

    fun resolveDownloadUrl(downloadUrl: String?, driveFileId: String): String {
        val cleanUrl = downloadUrl?.trim().orEmpty()
        if (cleanUrl.startsWith("https://")) return cleanUrl
        return "https://drive.usercontent.google.com/download?id=${driveFileId.trim()}&export=download&confirm=t"
    }

    /**
     * Delta-First resumable download + local byte-identical APK reconstruction + strict verification.
     */
    suspend fun downloadDeltaAndReconstruct(
        context: Context,
        manifest: UpdateManifest,
        delta: DeltaArtifact,
        onProgress: (Float) -> Unit,
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            if (!context.applicationInfo.splitSourceDirs.isNullOrEmpty()) {
                throw IllegalStateException("Split APK installation cannot be patched via single-file .adm8 delta.")
            }
            val dir = File(context.cacheDir, "updates").apply { mkdirs() }
            val requiredBytes = delta.sizeBytes + (manifest.artifact.sizeBytes.coerceAtLeast(80L * 1024 * 1024) * 2L)
            ensureSufficientDiskSpace(dir, requiredBytes)

            val partFile = File(dir, "${delta.fileName}.part")
            val finalPatch = File(dir, delta.fileName)
            val dlUrl = resolveDownloadUrl(delta.downloadUrl, delta.driveFileId)

            resumableDownload(dlUrl, partFile, finalPatch, delta.sizeBytes) { pct ->
                onProgress((pct * 0.55f).coerceIn(0f, 55f))
            }

            // Verify downloaded patch SHA-256 before passing to DeltaPatcher
            val actualPatchSha = DeltaPatcher.sha256File(finalPatch)
            if (!actualPatchSha.equals(delta.sha256, ignoreCase = true)) {
                finalPatch.delete()
                throw IllegalStateException("Delta patch SHA-256 mismatch! Rejected safely.")
            }

            val (rebuiltApk, _) = DeltaPatcher.reconstructAndVerifyOnDevice(context, finalPatch) { rebuildPct ->
                onProgress((55f + rebuildPct * 0.45f).coerceIn(55f, 100f))
            }.getOrThrow()

            // Double fail-closed verification on reconstructed APK
            verifyApkArchiveFailClosed(
                context = context,
                apkFile = rebuiltApk,
                expectedSha256 = manifest.artifact.sha256,
                expectedCertSha256 = manifest.artifact.signingCertSha256,
            )
            finalPatch.delete()
            rebuiltApk
        }
    }

    /**
     * Full APK download — ONLY called when explicitly confirmed by the user.
     * Supports HTTP Range resume, disk-space preflight, and strict fail-closed verification.
     */
    suspend fun downloadAndVerify(
        context: Context,
        manifest: UpdateManifest,
        onProgress: (Float) -> Unit,
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val dir = File(context.cacheDir, "updates").apply { mkdirs() }
            ensureSufficientDiskSpace(dir, manifest.artifact.sizeBytes.coerceAtLeast(80L * 1024 * 1024) + 32L * 1024 * 1024)
            val part = File(dir, "ADM-Glass-${manifest.versionName}.apk.part")
            val out = File(dir, "ADM-Glass-${manifest.versionName}.apk")
            val dlUrl = resolveDownloadUrl(manifest.artifact.downloadUrl, manifest.artifact.driveFileId)

            resumableDownload(dlUrl, part, out, manifest.artifact.sizeBytes, onProgress)

            val integrity = FileIntegrityValidator.validate(out, out.name)
            if (!integrity.valid || integrity.detectedKind != "zip/apk") {
                out.delete()
                throw IllegalStateException("Downloaded file is not a valid APK (${integrity.detectedKind})")
            }

            verifyApkArchiveFailClosed(
                context = context,
                apkFile = out,
                expectedSha256 = manifest.artifact.sha256,
                expectedCertSha256 = manifest.artifact.signingCertSha256,
            )
            out
        }
    }

    private fun resumableDownload(
        url: String,
        partFile: File,
        finalFile: File,
        expectedSize: Long,
        onProgress: (Float) -> Unit,
    ) {
        val existingLen = if (partFile.isFile && partFile.length() > 0L) partFile.length() else 0L
        val reqBuilder = Request.Builder().url(url).get()
        if (existingLen > 0L && (expectedSize <= 0L || existingLen < expectedSize)) {
            reqBuilder.header("Range", "bytes=$existingLen-")
        }
        http.newCall(reqBuilder.build()).execute().use { resp ->
            if (!resp.isSuccessful && resp.code != 416) {
                throw IllegalStateException("Download failed: HTTP ${resp.code}")
            }
            if (resp.code == 416 && expectedSize > 0L && existingLen == expectedSize) {
                if (!partFile.renameTo(finalFile)) {
                    partFile.copyTo(finalFile, overwrite = true)
                    partFile.delete()
                }
                onProgress(100f)
                return
            }
            val body = resp.body ?: throw IllegalStateException("Empty response body")
            val isAppend = resp.code == 206 && existingLen > 0L
            val startOffset = if (isAppend) existingLen else 0L
            val contentLen = body.contentLength().takeIf { it > 0 } ?: 0L
            val total = if (expectedSize > 0) expectedSize else (startOffset + contentLen)

            body.byteStream().use { input ->
                FileOutputStream(partFile, isAppend).use { output ->
                    val buf = ByteArray(64 * 1024)
                    var done = startOffset
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        output.write(buf, 0, n)
                        done += n
                        if (total > 0L) onProgress((done * 100f / total).coerceIn(0f, 100f))
                    }
                }
            }
        }
        if (finalFile.exists()) finalFile.delete()
        if (!partFile.renameTo(finalFile)) {
            partFile.copyTo(finalFile, overwrite = true)
            partFile.delete()
        }
    }

    /**
     * Strict fail-closed verification: ANY missing metadata, null archiveInfo, null certificate,
     * package mismatch, downgrade, or SHA-256 mismatch deletes the file and throws immediately.
     */
    private fun verifyApkArchiveFailClosed(
        context: Context,
        apkFile: File,
        expectedSha256: String,
        expectedCertSha256: String,
    ) {
        val actualSha = DeltaPatcher.sha256File(apkFile)
        if (!actualSha.equals(expectedSha256, ignoreCase = true)) {
            apkFile.delete()
            throw IllegalStateException("SHA-256 mismatch! Update rejected.")
        }

        val pm = context.packageManager
        val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else @Suppress("DEPRECATION") PackageManager.GET_SIGNATURES
        val archiveInfo = pm.getPackageArchiveInfo(apkFile.absolutePath, flags)
            ?: run {
                apkFile.delete()
                throw IllegalStateException("Failed to parse APK archive metadata — rejected (fail-closed).")
            }

        if (archiveInfo.packageName != context.packageName) {
            apkFile.delete()
            throw IllegalStateException("APK package mismatch: ${archiveInfo.packageName}")
        }

        val installedPkg = pm.getPackageInfo(context.packageName, 0)
        val installedCode = if (Build.VERSION.SDK_INT >= 28) installedPkg.longVersionCode else @Suppress("DEPRECATION") installedPkg.versionCode.toLong()
        val archiveCode = if (Build.VERSION.SDK_INT >= 28) archiveInfo.longVersionCode else @Suppress("DEPRECATION") archiveInfo.versionCode.toLong()
        if (archiveCode <= installedCode) {
            apkFile.delete()
            throw IllegalStateException("Downgrade rejected: archive v$archiveCode <= installed v$installedCode")
        }

        val installedCert = installedSigningCertSha256(context)
            ?: run {
                apkFile.delete()
                throw IllegalStateException("Cannot verify installed signing certificate — update rejected.")
            }
        val apkCert = certSha256FromPackageInfo(archiveInfo)
            ?: run {
                apkFile.delete()
                throw IllegalStateException("APK signing certificate unreadable — update rejected.")
            }
        if (!installedCert.equals(apkCert, ignoreCase = true)) {
            apkFile.delete()
            throw IllegalStateException("APK signing certificate does not match installed ADM Glass!")
        }
        if (expectedCertSha256.isNotBlank() && !apkCert.equals(expectedCertSha256, ignoreCase = true)) {
            apkFile.delete()
            throw IllegalStateException("APK signing certificate does not match manifest signingCertSha256!")
        }
    }

    private fun ensureSufficientDiskSpace(dir: File, requiredBytes: Long) {
        val avail = runCatching { StatFs(dir.absolutePath).availableBytes }.getOrDefault(Long.MAX_VALUE)
        if (avail < requiredBytes) {
            throw IllegalStateException(
                "Insufficient storage space: need ${requiredBytes / (1024 * 1024)} MB, available ${avail / (1024 * 1024)} MB."
            )
        }
    }

    fun launchInstaller(context: Context, apkFile: File) {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", apkFile)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }

    private fun installedSigningCertSha256(context: Context): String? = runCatching {
        val pm = context.packageManager
        val info = if (Build.VERSION.SDK_INT >= 28) {
            pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
        } else {
            @Suppress("DEPRECATION") pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNATURES)
        }
        certSha256FromPackageInfo(info)
    }.getOrNull()

    private fun certSha256FromPackageInfo(info: android.content.pm.PackageInfo): String? {
        val certBytes = if (Build.VERSION.SDK_INT >= 28) {
            info.signingInfo?.apkContentsSigners?.firstOrNull()?.toByteArray()
        } else {
            @Suppress("DEPRECATION") info.signatures?.firstOrNull()?.toByteArray()
        } ?: return null
        return MessageDigest.getInstance("SHA-256").digest(certBytes).joinToString("") { "%02x".format(it) }
    }
}
