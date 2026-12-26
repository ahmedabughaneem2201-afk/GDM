package com.abdallahaler.admglass.engine.batch

import java.io.File
import java.io.RandomAccessFile

enum class RecoveryVerdict {
    VERIFIED_SAFE_TO_RESUME,
    MISMATCH_REQUIRES_CONFIRMATION,
    UNVERIFIABLE_NEEDS_CONFIRMATION,
    LINK_INVALID_OR_UNAVAILABLE,
}

data class RecoveryCheckResult(
    val verdict: RecoveryVerdict,
    val inspection: LinkInspectionResult,
    val reasonAr: String,
    val reasonEn: String,
)

/**
 * Expired Link & Partial Download Recovery Compatibility Checker (Section 8):
 * - Preserves partial file & byte progress when a signed CDN link expires.
 * - Verifies replacement link compatibility using total byte size, ETag, Last-Modified,
 *   AND a bounded Range prefix comparison against the existing partial file when present!
 * - If unsafe or unverifiable, explicitly demands user confirmation before restarting from 0.
 */
class DownloadRecoveryManager(private val inspector: LinkInspector) {

    suspend fun verifyReplacementLink(
        newUrl: String,
        expectedTotalBytes: Long?,
        expectedEtag: String?,
        expectedLastModified: String?,
        partialFile: File?,
        writtenPrefix: Long? = null,
    ): RecoveryCheckResult {
        val res = inspector.inspect(newUrl, confirmRange206 = true)
        if (res.status != PreflightStatus.READY) {
            return RecoveryCheckResult(
                verdict = RecoveryVerdict.LINK_INVALID_OR_UNAVAILABLE,
                inspection = res,
                reasonAr = "الرابط البديل غير متاح (${res.status.labelAr})",
                reasonEn = "Replacement link unavailable (${res.status.labelEn})",
            )
        }

        // 1. Strict size check whenever both sides know total length
        if (expectedTotalBytes != null && expectedTotalBytes > 0L && res.sizeBytes != null && res.sizeBytes > 0L) {
            if (res.sizeBytes != expectedTotalBytes) {
                return RecoveryCheckResult(
                    verdict = RecoveryVerdict.MISMATCH_REQUIRES_CONFIRMATION,
                    inspection = res,
                    reasonAr = "حجم الملف الجديد (${res.sizeBytes} بايت) يختلف عن الملف الجزئي السابق ($expectedTotalBytes بايت) — الاستكمال غير آمن",
                    reasonEn = "New file size (${res.sizeBytes} B) differs from partial file ($expectedTotalBytes B) — resume unsafe",
                )
            }
        }

        fun uncertain() = RecoveryCheckResult(
            RecoveryVerdict.UNVERIFIABLE_NEEDS_CONFIRMATION, res,
            "تعذر إثبات تطابق الملف. احتفظ بالتقدم أو أكّد البدء من الصفر.",
            "Identity not verified. Keep existing progress or confirm restart from zero."
        )
        fun different() = RecoveryCheckResult(
            RecoveryVerdict.MISMATCH_REQUIRES_CONFIRMATION, res,
            "تغيّر محتوى الملف أو معرّفه. لا يمكن دمج الأجزاء.",
            "Content or validator changed. Cannot merge partial data."
        )
        if (!expectedEtag.isNullOrBlank() && res.etag != null && res.etag != expectedEtag) return different()
        if (!expectedLastModified.isNullOrBlank() && res.lastModified != null &&
            expectedLastModified != res.lastModified) return different()
        if (res.resumeCapability != ResumeCapability.CONFIRMED_206 ||
            expectedTotalBytes == null || expectedTotalBytes <= 0 || res.sizeBytes != expectedTotalBytes) return uncertain()

        val strong = expectedEtag != null && expectedEtag.length > 2 && expectedEtag.startsWith('"') &&
            expectedEtag.endsWith('"') && expectedEtag == res.etag
        if (partialFile != null) {
            if (!partialFile.isFile || partialFile.length() > expectedTotalBytes) return uncertain()
            val count = minOf(4096L, partialFile.length(), writtenPrefix ?: Long.MAX_VALUE).coerceAtLeast(0L).toInt()
            if (count < 64) return uncertain()
            val local = ByteArray(count)
            try {
                RandomAccessFile(partialFile, "r").use { it.readFully(local) }
            } catch (_: java.io.IOException) { return uncertain() }
            val remote = inspector.fetchBoundedRangePrefix(newUrl, count) ?: return uncertain()
            if (!local.contentEquals(remote)) return different()
        }
        if (!strong) return uncertain()
        return RecoveryCheckResult(
            RecoveryVerdict.VERIFIED_SAFE_TO_RESUME, res,
            "تطابق المعرّف القوي والحجم واستجابة الاستئناف",
            "Strong ETag, length and range response match."
        )
    }
}
