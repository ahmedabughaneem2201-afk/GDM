package com.abdallahaler.admglass.downloads

enum class SuggestedFixAction {
    REFRESH_LINK,
    RETRY_NOW,
    FREE_STORAGE,
    OPEN_NETWORK_SETTINGS,
    REDUCE_CONNECTIONS,
    OPEN_BROWSER,
}

data class FailureDiagnosis(
    val titleAr: String,
    val titleEn: String,
    val reasonAr: String,
    val reasonEn: String,
    val action: SuggestedFixAction,
    val actionLabelAr: String,
    val actionLabelEn: String,
)

/**
 * Pure-JVM root-cause diagnostics engine (ADM-032-C33 Ultra):
 * Classifies download failures and suggests a clear 1-tap remediation without losing partial progress.
 */
object FailureDiagnosticsEngine {
    fun diagnose(problem: String?, httpHint: Int? = null): FailureDiagnosis {
        val raw = problem.orEmpty()
        val lower = raw.lowercase()
        val code = httpHint ?: Regex("""\bhttp\s+(\d{3})\b""", RegexOption.IGNORE_CASE)
            .find(raw)?.groupValues?.getOrNull(1)?.toIntOrNull()

        return when {
            code == 401 || code == 403 || lower.contains("refused") || lower.contains("forbidden") || lower.contains("unauthorized") ->
                FailureDiagnosis(
                    titleAr = "انتهى التصريح أو الرابط المؤقت",
                    titleEn = "Link expired or access refused",
                    reasonAr = "رفض الخادم الطلب (HTTP ${code ?: 403}). حدّث الرابط من المصدر دون حذف الجزء المحمّل.",
                    reasonEn = "Server refused the request (HTTP ${code ?: 403}). Refresh the link without losing downloaded bytes.",
                    action = SuggestedFixAction.REFRESH_LINK,
                    actionLabelAr = "تحديث الرابط",
                    actionLabelEn = "Refresh Link",
                )

            code == 404 || code == 410 || lower.contains("bad_link") || lower.contains("not found") || lower.contains("gone") ->
                FailureDiagnosis(
                    titleAr = "الرابط لم يعد متاحًا",
                    titleEn = "Link no longer available",
                    reasonAr = "الملف غير موجود على الرابط الحالي (HTTP ${code ?: 404}). استبدله برابط جديد مطابق.",
                    reasonEn = "File is missing at the current URL (HTTP ${code ?: 404}). Replace it with a matching fresh link.",
                    action = SuggestedFixAction.REFRESH_LINK,
                    actionLabelAr = "استبدال الرابط",
                    actionLabelEn = "Replace Link",
                )

            code == 429 || lower.contains("retry-after") || lower.contains("too many requests") || lower.contains("rate limit") ->
                FailureDiagnosis(
                    titleAr = "الخادم يحدّ من عدد الطلبات",
                    titleEn = "Server rate limit (HTTP 429)",
                    reasonAr = "تم إرسال طلبات كثيرة بالتوازي. قلّل عدد الاتصالات أو فعّل الوضع المستقر ثم أعد المحاولة.",
                    reasonEn = "Too many parallel requests. Lower connections or switch to Stable mode and retry.",
                    action = SuggestedFixAction.REDUCE_CONNECTIONS,
                    actionLabelAr = "تقليل الاتصالات",
                    actionLabelEn = "Lower Connections",
                )

            code == 416 || lower.contains("source_changed") || lower.contains("etag changed") || lower.contains("content-range") ->
                FailureDiagnosis(
                    titleAr = "تغيّر الملف أو نطاق الاستئناف",
                    titleEn = "Remote file or range changed",
                    reasonAr = "أعاد الخادم بيانات مختلفة عن الجزء المحفوظ. لم يُحذف تقدمك؛ حدّث الرابط وتحقق من التطابق.",
                    reasonEn = "Server returned data inconsistent with your saved bytes. Progress is safe; refresh & verify.",
                    action = SuggestedFixAction.REFRESH_LINK,
                    actionLabelAr = "فحص وتحديث",
                    actionLabelEn = "Verify & Refresh",
                )

            lower.contains("enospc") || lower.contains("no space") || lower.contains("low storage") || lower.contains("insufficient") ->
                FailureDiagnosis(
                    titleAr = "المساحة التخزينية غير كافية",
                    titleEn = "Insufficient storage space",
                    reasonAr = "امتلأت مساحة الحفظ المتاحة. حرّر بعض المساحة ثم استأنف التنزيل من حيث توقف.",
                    reasonEn = "Storage is nearly full. Free up space and resume where you left off.",
                    action = SuggestedFixAction.FREE_STORAGE,
                    actionLabelAr = "إدارة المساحة",
                    actionLabelEn = "Check Storage",
                )

            lower.contains("wifi") || lower.contains("network") || lower.contains("offline") || lower.contains("unreachable") ->
                FailureDiagnosis(
                    titleAr = "انقطاع الشبكة أو قيد Wi-Fi",
                    titleEn = "Network offline or Wi-Fi required",
                    reasonAr = "تعذّر الوصول للخادم بالاتصال الحالي. تحقق من الشبكة أو إعداد «Wi-Fi فقط».",
                    reasonEn = "Could not reach server over current connection. Check network or Wi-Fi-only rule.",
                    action = SuggestedFixAction.OPEN_NETWORK_SETTINGS,
                    actionLabelAr = "إعدادات الشبكة",
                    actionLabelEn = "Network Settings",
                )

            lower.contains("html") || lower.contains("webpage") ->
                FailureDiagnosis(
                    titleAr = "الرابط يفتح صفحة ويب وليس ملفًا",
                    titleEn = "URL returned a web page",
                    reasonAr = "أرسل الخادم صفحة HTML. افتح الرابط بالمتصفح المدمج لالتقاط مصدر الوسائط الحقيقي.",
                    reasonEn = "Server responded with HTML. Open it in the built-in browser to capture the real media link.",
                    action = SuggestedFixAction.OPEN_BROWSER,
                    actionLabelAr = "فتح بالمتصفح",
                    actionLabelEn = "Open Browser",
                )

            else ->
                FailureDiagnosis(
                    titleAr = "انقطاع مؤقت في التنزيل",
                    titleEn = "Temporary transfer interruption",
                    reasonAr = if (raw.isNotBlank()) raw.take(120) else "توقف الاتصال قبل اكتمال الملف. يمكنك الاستئناف بأمان.",
                    reasonEn = if (raw.isNotBlank()) raw.take(120) else "Connection dropped before completion. You can resume safely.",
                    action = SuggestedFixAction.RETRY_NOW,
                    actionLabelAr = "إعادة المحاولة",
                    actionLabelEn = "Retry Now",
                )
        }
    }
}
