package com.abdallahaler.admglass.browser

import android.content.Context
import java.net.URI
import org.json.JSONArray
import org.json.JSONObject

data class BrowserHistoryItem(
    val url: String, val title: String, val visitedAt: Long = System.currentTimeMillis(),
    val y: Int = 0, val seconds: Int = 0, val duration: Int = 0, val origin: String = "",
)

internal fun journalKey(url: String, privateTab: Boolean): String? {
    if (privateTab || url.length > 2048) return null
    val uri = runCatching { URI(url) }.getOrNull() ?: return null
    if (uri.scheme !in setOf("https", "http") || uri.host == null || uri.userInfo != null) return null
    if (Regex("(?i)/(oauth|login|reset-password|callback|authorize|token)(/|$)").containsMatchIn(uri.path)) return null
    val allowed = setOf("id","v","episode","ep","page","p","season","watch","s","q","list","t","lang")
    if (uri.query?.split('&',';')?.any { it.substringBefore('=').lowercase() !in allowed } == true) return null
    if (uri.fragment?.let { '=' in it || '?' in it || it.length > 100 } == true) return null
    return url
}

internal fun List<BrowserHistoryItem>.visited(key: String, name: String): List<BrowserHistoryItem> {
    val old = firstOrNull { it.url == key } ?: BrowserHistoryItem(key, key)
    val title = name.trim().take(180).takeUnless { it.isBlank() || "://" in it } ?: old.title
    return (listOf(old.copy(title = title, visitedAt = System.currentTimeMillis())) + filterNot { it.url == key }).take(120)
}

internal fun clockText(seconds: Int) = "%d:%02d".format(java.util.Locale.ROOT, seconds/60, seconds%60)

internal class BrowserJournal(context: Context, name: String = "adm-history") {
    private val prefs = context.getSharedPreferences(name, Context.MODE_PRIVATE)
    fun read() = JournalCodec.decode(prefs.getString("pages","[]").orEmpty())
    fun save(items: List<BrowserHistoryItem>) {
        prefs.edit().putString("pages",JournalCodec.encode(items)).apply()
    }
}

internal object JournalCodec {
    fun decode(payload: String) = runCatching {
        val arr = JSONArray(payload)
        (0 until minOf(120, arr.length())).mapNotNull {
            val o = arr.getJSONObject(it)
            val key = journalKey(o.getString("url"), false) ?: return@mapNotNull null
            BrowserHistoryItem(key, o.getString("title"), o.getLong("at"), o.optInt("y"),
                o.optInt("sec"), o.optInt("duration"), o.optString("origin"))
        }
    }.getOrDefault(emptyList())
    fun encode(items: List<BrowserHistoryItem>): String {
        val arr = JSONArray()
        for (h in items) arr.put(JSONObject().put("url", h.url).put("title", h.title)
            .put("at", h.visitedAt).put("y", h.y).put("sec", h.seconds)
            .put("duration", h.duration).put("origin", h.origin))
        return arr.toString()
    }
}

internal fun List<BrowserHistoryItem>.continueWatching(privateTab: Boolean): BrowserHistoryItem? =
    if (privateTab) null else firstOrNull { it.duration >= 30 && it.seconds in 5 until (it.duration - 3) }
