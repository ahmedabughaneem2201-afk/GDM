package com.abdallahaler.admglass.browser

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

internal data class TabRecord(val id: Int, val url: String, val title: String,
    val desktop: Boolean, val strict: Boolean, val parent: Int?, val selected: Boolean,val trail:List<PageStep> = emptyList(),val pinned:Boolean=false,val light:Boolean=false)

internal fun BrowserUiState.records(): List<TabRecord> {
    val normal = tabs.filterNot { it.isPrivate }
    val ids = normal.mapTo(hashSetOf()) { it.id }
    return normal.map { tab ->
        val key = if (tab.isStartPage) null else journalKey(tab.committedUrl, false)
        TabRecord(tab.id, key.orEmpty(), if (key == null || "://" in tab.title) "" else tab.title.take(160),
            tab.desktopMode, tab.strictNavigation, tab.openerId?.takeIf { id -> id in ids },
            tab.id == activeTabId || (activeTab.isPrivate && tab.id==(activeTab.openerId?.takeIf { it in ids }?:normal.firstOrNull()?.id)),
            tab.trail.filter { journalKey(it.url,false)!=null }.takeLast(32),tab.pinned,tab.lightShield)
    }
}

internal class TabStore(context: Context) {
    private val prefs = context.getSharedPreferences("normal-tabs", Context.MODE_PRIVATE)
    fun read() = TabCodec.decode(prefs.getString("open","[]").orEmpty())
    fun save(records: List<TabRecord>) {
        prefs.edit().putString("open",TabCodec.encode(records)).apply()
    }
}

internal object TabCodec {
    fun decode(payload: String): Pair<List<BrowserTabState>,Int> = runCatching {
        val data = JSONArray(payload)
        var active = 0
        val tabs = (0 until data.length()).map { i ->
            val row = data.getJSONObject(i)
            val key = journalKey(row.optString("url"),false).orEmpty()
            val id = row.getInt("id")
            require(id in 1 until Int.MAX_VALUE)
            if (row.optBoolean("selected")) active = id
            val stack=row.optJSONArray("trail")?:JSONArray()
            val trail=(maxOf(0,stack.length()-32) until stack.length()).mapNotNull { j ->
                val step=stack.optJSONObject(j)?:return@mapNotNull null
                val url=journalKey(step.optString("url"),false)?:return@mapNotNull null
                PageStep(url,step.optInt("y").coerceAtLeast(0))
            }
            BrowserTabState(id = id, committedUrl = key, isStartPage = key.isEmpty(),trail=trail,
                title = row.optString("title").ifBlank { key.ifBlank { "صفحة البداية" } },
                pinned=row.optBoolean("pinned"),lightShield=row.optBoolean("light"),
                desktopMode = row.optBoolean("desktop"), strictNavigation = row.optBoolean("strict"),
                openerId = row.optInt("parent").takeIf { it > 0 && it != id })
        }
        require(tabs.isNotEmpty() && tabs.distinctBy { it.id }.size == tabs.size)
        tabs to (active.takeIf { it > 0 } ?: tabs.first().id)
    }.getOrElse { listOf(BrowserTabState(1)) to 1 }

    fun encode(records: List<TabRecord>): String {
        val arr = JSONArray()
        records.forEach { t ->
            val trail=JSONArray()
            t.trail.forEach { trail.put(JSONObject().put("url",it.url).put("y",it.y)) }
            arr.put(JSONObject().put("trail",trail).put("url", t.url).put("title",t.title).put("id",t.id)
                .put("pinned",t.pinned).put("light",t.light).put("desktop",t.desktop).put("strict",t.strict).put("selected",t.selected).put("parent",t.parent))
        }
        return arr.toString()
    }
}
