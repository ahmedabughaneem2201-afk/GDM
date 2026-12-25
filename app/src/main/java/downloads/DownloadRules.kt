package com.abdallahaler.admglass.downloads

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.util.UUID

/**
 * Automated download rule (ADM-032-C33 Ultra):
 * Matches by domain substring and/or file extension, assigning target subfolder, per-task speed cap,
 * and queue priority boost without altering Room schema.
 */
data class DownloadRule(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val enabled: Boolean = true,
    val hostContains: String = "",
    val extensionMatch: String = "",
    val targetSubfolder: String = "",
    val maxSpeedKib: Int = 0,
    val priorityBoost: Int = 0,
)

object DownloadRuleEngine {
    fun defaultRules(): List<DownloadRule> = listOf(
        DownloadRule(
            id = "preset_video",
            name = "Video Files → Video",
            enabled = false,
            extensionMatch = "mp4,mkv,webm,mov,avi,m4v",
            targetSubfolder = "Video",
        ),
        DownloadRule(
            id = "preset_apk",
            name = "APK Packages → APK",
            enabled = false,
            extensionMatch = "apk,apks,xapk",
            targetSubfolder = "APK",
        ),
        DownloadRule(
            id = "preset_archives",
            name = "Archives → Archives",
            enabled = false,
            extensionMatch = "zip,rar,7z,tar,gz",
            targetSubfolder = "Archives",
        ),
    )

    fun matchFirst(rules: List<DownloadRule>, url: String, filename: String): DownloadRule? {
        val host = runCatching { URI(url.trim()).host?.lowercase().orEmpty() }.getOrDefault("")
        val ext = filename.substringAfterLast('.', "").trim().lowercase()
        for (rule in rules) {
            if (!rule.enabled) continue
            val hostFilter = rule.hostContains.trim().lowercase()
            val extFilters = rule.extensionMatch.split(',', ';', ' ')
                .map { it.trim().trimStart('.').lowercase() }
                .filter { it.isNotEmpty() }
            if (hostFilter.isEmpty() && extFilters.isEmpty()) continue
            val hostOk = hostFilter.isEmpty() || host.contains(hostFilter)
            val extOk = extFilters.isEmpty() || ext in extFilters
            if (hostOk && extOk) return rule
        }
        return null
    }

    fun toJson(rules: List<DownloadRule>): String {
        val arr = JSONArray()
        for (r in rules) {
            arr.put(
                JSONObject().apply {
                    put("id", r.id)
                    put("name", r.name)
                    put("enabled", r.enabled)
                    put("hostContains", r.hostContains)
                    put("extensionMatch", r.extensionMatch)
                    put("targetSubfolder", r.targetSubfolder)
                    put("maxSpeedKib", r.maxSpeedKib.coerceAtLeast(0))
                    put("priorityBoost", r.priorityBoost.coerceIn(-5, 10))
                },
            )
        }
        return arr.toString()
    }

    fun fromJson(raw: String): List<DownloadRule> {
        if (raw.isBlank()) return defaultRules()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val name = o.optString("name").trim()
                    if (name.isEmpty()) continue
                    add(
                        DownloadRule(
                            id = o.optString("id").ifBlank { UUID.randomUUID().toString() },
                            name = name,
                            enabled = o.optBoolean("enabled", true),
                            hostContains = o.optString("hostContains"),
                            extensionMatch = o.optString("extensionMatch"),
                            targetSubfolder = o.optString("targetSubfolder"),
                            maxSpeedKib = o.optInt("maxSpeedKib", 0).coerceAtLeast(0),
                            priorityBoost = o.optInt("priorityBoost", 0).coerceIn(-5, 10),
                        ),
                    )
                }
            }
        }.getOrElse { defaultRules() }
    }
}

object DownloadRulesStore {
    private const val PREFS = "download_rules"
    private const val KEY_JSON = "rules_json"

    fun load(context: Context): List<DownloadRule> {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_JSON, null)
        return if (raw.isNullOrBlank()) DownloadRuleEngine.defaultRules() else DownloadRuleEngine.fromJson(raw)
    }

    fun save(context: Context, rules: List<DownloadRule>) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_JSON, DownloadRuleEngine.toJson(rules))
            .apply()
    }

    fun match(context: Context, url: String, filename: String): DownloadRule? =
        DownloadRuleEngine.matchFirst(load(context), url, filename)
}
