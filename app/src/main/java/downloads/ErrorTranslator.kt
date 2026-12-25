package com.abdallahaler.admglass.downloads

import java.util.Locale

enum class ErrorCategory {
    SUBTITLE_RATE_LIMITED,
    SUBTITLE_FAILED,
    MERGE_FAILED,
    EXTRACTION_FAILED,
    ACCESS_FORBIDDEN,
    PLATFORM_RATE_LIMITED,
    STORAGE,
    HTML_RESPONSE,
    TLS_SSL,
    NETWORK_INTERRUPTED,
    UNKNOWN,
}

data class TranslatedError(
    val userMessage: String,
    val technicalDetail: String,
    val canResume: Boolean,
    val suggestFallback: Boolean,
    val category: ErrorCategory = ErrorCategory.UNKNOWN,
)

/**
 * Separates WARNING from ERROR lines in yt-dlp / engine logs and accurately distinguishes:
 * - Subtitle HTTP 429 rate limits vs Subtitle download failures
 * - FFmpeg merge/mux failures
 * - Video extraction failures vs Media download interruptions
 */
object ErrorTranslator {
    fun extractRealErrorLine(raw: String): String {
        val lines = raw.lines().map { it.trim() }.filter { it.isNotEmpty() }
        val errLine = lines.lastOrNull { it.startsWith("ERROR:", ignoreCase = true) }
        if (errLine != null) return errLine.removePrefix("ERROR:").removePrefix("error:").trim()
        val nonWarn = lines.lastOrNull { !it.startsWith("WARNING:", ignoreCase = true) }
        return (nonWarn ?: raw.trim()).take(220)
    }

    fun translate(raw: String?, arabic: Boolean = Locale.getDefault().language == "ar"): TranslatedError {
        val full = raw?.trim().orEmpty()
        val core = extractRealErrorLine(full)
        val low = core.lowercase()
        val isSubtitleContext = low.contains("subtitle") || low.contains("captions") || low.contains("convert-subs") || low.contains("sub-langs")
        val isMergeContext = low.contains("ffmpeg") || low.contains("mux") || low.contains("merge") || low.contains("postprocessing")

        return when {
            isSubtitleContext && (low.contains("429") || low.contains("too many requests")) ->
                TranslatedError(
                    userMessage = if (arabic) "تقييد مؤقت من المنصة (HTTP 429) أثناء تنزيل الترجمة فقط. يكتمل الفيديو بصورة طبيعية ويمكنك إعادة تنزيل الترجمة لاحقًا."
                    else "Platform temporarily rate-limited subtitle download (HTTP 429). Video is unaffected and you can retry subtitles later.",
                    technicalDetail = core,
                    canResume = true,
                    suggestFallback = false,
                    category = ErrorCategory.SUBTITLE_RATE_LIMITED,
                )
            isSubtitleContext ->
                TranslatedError(
                    userMessage = if (arabic) "تعذر تنزيل مسار الترجمة المطلوب. يمكنك إعادة المحاولة للترجمة وحدها دون إعادة تنزيل الفيديو."
                    else "Could not download the requested subtitle track. You can retry subtitles alone without re-downloading the video.",
                    technicalDetail = core,
                    canResume = true,
                    suggestFallback = false,
                    category = ErrorCategory.SUBTITLE_FAILED,
                )
            isMergeContext ->
                TranslatedError(
                    userMessage = if (arabic) "فشل دمج الصوت أو الترجمة عبر FFmpeg. تم الحفاظ على الملف الأصلي بأمان."
                    else "FFmpeg merge/mux failed. The original downloaded file was preserved safely.",
                    technicalDetail = core,
                    canResume = true,
                    suggestFallback = false,
                    category = ErrorCategory.MERGE_FAILED,
                )
            low.contains("403") || low.contains("forbidden") || low.contains("expired") ->
                TranslatedError(
                    userMessage = if (arabic) "انتهت صلاحية الرابط أو رفض الخادم الطلب (403). جرّب تحديث المحرك أو تبديل الرابط."
                    else "Link expired or access refused (HTTP 403). Try updating the engine or replacing the link.",
                    technicalDetail = core,
                    canResume = true,
                    suggestFallback = true,
                    category = ErrorCategory.ACCESS_FORBIDDEN,
                )
            low.contains("429") || low.contains("too many requests") || low.contains("recaptcha") || low.contains("sign in") ->
                TranslatedError(
                    userMessage = if (arabic) "المنصة قيّدت الطلبات مؤقتًا (429). انتظر قليلًا أو جرّب محركًا بديلًا من مركز المحركات."
                    else "Platform rate-limited the request (429). Wait briefly or try an alternative engine in Engine Center.",
                    technicalDetail = core,
                    canResume = true,
                    suggestFallback = true,
                    category = ErrorCategory.PLATFORM_RATE_LIMITED,
                )
            low.contains("no space") || low.contains("enospc") || low.contains("not_enough_space") ->
                TranslatedError(
                    userMessage = if (arabic) "المساحة التخزينية غير كافية على الجهاز." else "Not enough storage space on device.",
                    technicalDetail = core,
                    canResume = true,
                    suggestFallback = false,
                    category = ErrorCategory.STORAGE,
                )
            low.contains("html") || low.contains("web page") ->
                TranslatedError(
                    userMessage = if (arabic) "الرابط يعيد صفحة ويب وليس ملفًا مباشرًا." else "The link returned a web page (HTML) instead of a downloadable file.",
                    technicalDetail = core,
                    canResume = false,
                    suggestFallback = true,
                    category = ErrorCategory.HTML_RESPONSE,
                )
            low.contains("certificate") || low.contains("ssl") || low.contains("tls") ->
                TranslatedError(
                    userMessage = if (arabic) "تعذر التحقق من شهادة الأمان HTTPS للخادم." else "Could not verify the server's HTTPS certificate.",
                    technicalDetail = core,
                    canResume = false,
                    suggestFallback = false,
                    category = ErrorCategory.TLS_SSL,
                )
            low.contains("interrupted") || low.contains("timed out") || low.contains("timeout") ||
                low.contains("connection reset") || low.contains("eof") || low.contains("unable to download") ||
                low.contains("network") || low.contains("socket") || low.contains("broken pipe") ->
                TranslatedError(
                    userMessage = if (arabic) "انقطع الاتصال، ويمكن استكمال التنزيل من حيث توقف." else "Connection interrupted. You can resume from where it stopped.",
                    technicalDetail = core,
                    canResume = true,
                    suggestFallback = false,
                    category = ErrorCategory.NETWORK_INTERRUPTED,
                )
            low.contains("unsupported url") || low.contains("not initialized") || low.contains("extract") ->
                TranslatedError(
                    userMessage = if (arabic) "تعذر استخراج بيانات الفيديو. جرّب تحديث yt-dlp أو استخدام محرك بديل." else "Could not extract video data. Try updating yt-dlp or switching engines.",
                    technicalDetail = core,
                    canResume = false,
                    suggestFallback = true,
                    category = ErrorCategory.EXTRACTION_FAILED,
                )
            else ->
                TranslatedError(
                    userMessage = if (arabic) "تعذر إكمال التنزيل. افتح التفاصيل للاطلاع على السبب." else "Download could not complete. Open Details for diagnostics.",
                    technicalDetail = core.ifBlank { full },
                    canResume = true,
                    suggestFallback = true,
                    category = ErrorCategory.UNKNOWN,
                )
        }
    }
}
