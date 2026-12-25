package com.abdallahaler.admglass.engine.batch

enum class PreflightStatus(val labelAr: String, val labelEn: String) {
    PENDING("بانتظار الفحص", "Pending"),
    SKIPPED("تم تجاوز الفحص", "Skipped"),
    CHECKING("جاري الفحص...", "Checking..."),
    READY("جاهز للتنزيل", "Ready"),
    EXPIRED("انتهت صلاحية الرابط", "Link Expired"),
    AUTH_ERROR("يتطلب مصادقة / 401-403", "Auth Required"),
    NOT_FOUND("الملف غير موجود (404)", "Not Found (404)"),
    RATE_LIMITED("تقييد مؤقت (429)", "Rate Limited (429)"),
    HTML_REJECTED("صفحة HTML وليست ملفًا", "HTML Page Rejected"),
    NETWORK_ERROR("تعذر الاتصال بالخادم", "Network Error"),
}

enum class ResumeCapability(val labelAr: String, val labelEn: String) {
    UNKNOWN("غير معروف", "Unknown"),
    CONFIRMED_206("يدعم الاستكمال (206)", "Resumable (206)"),
    HEADER_ONLY("يُعلن Range (غير مؤكد)", "Claims Range (Unverified)"),
    NOT_SUPPORTED("لا يدعم الاستكمال", "No Resume"),
}

enum class DuplicateStatus(val labelAr: String, val labelEn: String) {
    UNIQUE("فريد", "Unique"),
    EXACT_URL("رابط مكرر مطابق", "Exact URL Duplicate"),
    SAME_FILE_DIFFERENT_CDN("نفس الملف من رابط آخر", "Same File (Different CDN/Token)"),
    EXACT_EPISODE_DUPLICATE("حلقة مكررة بنفس الجودة", "Duplicate Episode (Same Quality)"),
    DIFFERENT_QUALITY_VARIANT("نسخة أخرى بجودة/ترميز مختلف", "Different Quality/Codec Variant"),
    EXISTS_IN_QUEUE("موجود مسبقًا في التنزيلات", "Already in Downloads"),
    REFRESHES_EXPIRED_TASK("يحدّث رابط مهمة متوقفة/منتهية", "Refreshes Existing Task Link"),
}

enum class DuplicateResolution(val labelAr: String, val labelEn: String) {
    IMPORT_NORMALLY("استيراد طبيعي", "Import"),
    SKIP("تخطي المكرر", "Skip"),
    KEEP_BOTH("الاحتفاظ بالنسختين", "Keep Both"),
    REPLACE_OLD_LINK("استبدال الرابط القديم", "Replace Old Link"),
    REFRESH_EXPIRED_LINK("تحديث الرابط المنتهي", "Refresh Expired Link"),
}

enum class TrackType { VIDEO, AUDIO, SUBTITLE }

data class MediaTrackInfo(
    val type: TrackType,
    val codec: String,
    val language: String? = null,
    val title: String? = null,
    val isDefault: Boolean = false,
    val isEmbedded: Boolean = true,
)

enum class TrackVerificationStatus(val labelAr: String, val labelEn: String) {
    NOT_VERIFIED("غير متحقق بعد", "Not Verified"),
    VERIFIED_PRE_DOWNLOAD("متحقق قبل التنزيل (Range)", "Verified Pre-Download"),
    VERIFIED_LOCAL_FILE("متحقق من الملف المحلي", "Verified from File"),
    UNAVAILABLE("تعذر الفحص قبل التنزيل", "Unavailable Pre-Download"),
}

data class VerifiedTrackSummary(
    val status: TrackVerificationStatus = TrackVerificationStatus.NOT_VERIFIED,
    val container: String? = null,
    val tracks: List<MediaTrackInfo> = emptyList(),
) {
    val audioTracks: List<MediaTrackInfo> get() = tracks.filter { it.type == TrackType.AUDIO }
    val subtitleTracks: List<MediaTrackInfo> get() = tracks.filter { it.type == TrackType.SUBTITLE }
    val videoTracks: List<MediaTrackInfo> get() = tracks.filter { it.type == TrackType.VIDEO }

    val hasVerifiedArabicSubtitle: Boolean
        get() = status != TrackVerificationStatus.NOT_VERIFIED &&
            subtitleTracks.any { it.language?.lowercase() in setOf("ar", "ara", "arb", "arabic") }

    val hasVerifiedEnglishSubtitle: Boolean
        get() = status != TrackVerificationStatus.NOT_VERIFIED &&
            subtitleTracks.any { it.language?.lowercase() in setOf("en", "eng", "english") }
}

data class ExternalMetadataMatch(
    val provider: String,
    val externalId: String,
    val officialTitle: String,
    val originalTitle: String? = null,
    val arabicTitle: String? = null,
    val posterUrl: String? = null,
    val backdropUrl: String? = null,
    val releaseYear: Int? = null,
    val seasonCount: Int? = null,
    val episodeCount: Int? = null,
    val description: String? = null,
    val genres: List<String> = emptyList(),
    val episodeTitles: Map<Pair<Int, Int>, String> = emptyMap(),
    val confidence: Float = 0f,
)

data class StorageOrganizationConfig(
    val useOrganizedFilename: Boolean = false,
    val createSeriesFolder: Boolean = true,
    val createSeasonFolder: Boolean = true,
    val folder:String="",
)

/**
 * Full-state item inside a Smart Batch Import session.
 * `rawUrl` is NEVER mutated; `maskedUrl` is used for UI display and logging.
 */
data class BatchImportItem(
    val id: String,
    val importIndex: Int,
    val rawUrl: String,
    val finalUrl: String? = null,
    val resolvedFilename: ResolvedFilename,
    val media: ParsedMediaInfo,
    val userEditedName: String? = null,
    val preflightStatus: PreflightStatus = PreflightStatus.PENDING,
    val httpStatus: Int? = null,
    val sizeBytes: Long? = null,
    val mimeType: String? = null,
    val contentDisposition: String? = null,
    val etag: String? = null,
    val lastModified: String? = null,
    val resumeCapability: ResumeCapability = ResumeCapability.UNKNOWN,
    val problemDetail: String? = null,
    val duplicateStatus: DuplicateStatus = DuplicateStatus.UNIQUE,
    val duplicateOfId: String? = null,
    val matchedExistingTaskId: Long? = null,
    val duplicateResolution: DuplicateResolution = DuplicateResolution.IMPORT_NORMALLY,
    val trackSummary: VerifiedTrackSummary = VerifiedTrackSummary(),
    val selected: Boolean = true,
) {
    val maskedUrl: String get() = SecureLinkPolicy.maskSensitiveUrl(rawUrl)

    val isTrueDuplicate: Boolean
        get() = duplicateStatus in setOf(
            DuplicateStatus.EXACT_URL,
            DuplicateStatus.SAME_FILE_DIFFERENT_CDN,
            DuplicateStatus.EXACT_EPISODE_DUPLICATE,
            DuplicateStatus.EXISTS_IN_QUEUE,
        )

    fun displayFilename(config: StorageOrganizationConfig): String {
        userEditedName?.trim()?.takeIf { it.isNotBlank() }?.let { return it }
        return if (config.useOrganizedFilename) {
            media.organizedFilename(resolvedFilename.normalizedFilename)
        } else {
            resolvedFilename.normalizedFilename
        }
    }
}

/** Existing Room queue record projection used by DuplicateDetector without coupling core:engine to Room. */
data class ExistingQueueRecord(
    val taskId: Long,
    val url: String,
    val name: String,
    val originalName: String? = null,
    val sizeBytes: Long? = null,
    val groupKey: String? = null,
    val season: Int? = null,
    val episode: Int? = null,
    val isPausedOrFailed: Boolean = false,
    val isCompleted: Boolean = false,
)
