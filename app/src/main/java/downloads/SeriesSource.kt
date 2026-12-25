package com.abdallahaler.admglass.downloads

import com.abdallahaler.admglass.browser.safeDownloadUrl
import com.abdallahaler.admglass.browser.episodeInfo
import com.abdallahaler.admglass.engine.RouteKind
import com.abdallahaler.admglass.engine.UrlResolver
import com.abdallahaler.admglass.engine.batch.MediaNameParser
import com.abdallahaler.admglass.engine.batch.QueueSeriesSummary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.jsoup.Jsoup
import java.net.URI
import java.util.Locale
import java.util.concurrent.TimeUnit

internal data class SeriesEntry(val season: Int, val episode: Int, val url: String, val label: String,
                               val ext: String, val extractor: Boolean) {
    val code get() = "S%02dE%02d".format(Locale.US,season,episode)
    val canQueue get() = extractor || ext.isNotBlank()
}

internal object SeriesSource {
    private val video = setOf("mp4","mkv","webm","mov","m4v","avi")
    private val episodePattern = Regex("""(?i)(?:الحلق[ةه]|حلق[ةه]|ح|episode|ep|\bE)[ ._:#-]*([0-9٠-٩۰-۹]{1,4})(?!\d)""")
    private val slot = Regex("""(?i)S(\d{1,2})[ ._-]*E(\d{1,4})""")
    private fun asciiDigits(raw: String): String =
        raw.map { if (it.isDigit()) it.digitToInt().digitToChar() else it }.joinToString("")
    private fun extension(url: String) = URI(url).path.orEmpty().substringAfterLast('.', "").lowercase()
    fun entry(url: String, label: String, fallbackSeason: Int, manual: Int? = null): SeriesEntry? {
        if (!safeDownloadUrl(url)) return null
        val path = URI(url).path.orEmpty().substringAfterLast('/')
        val name = label.ifBlank { path }.take(220)
        val normName = asciiDigits(name)
        val normPath = asciiDigits(path)
        val known = slot.find(normName) ?: slot.find(normPath)
        val parsed = episodeInfo(normName) ?: MediaNameParser.parse(normName).takeIf { it.episode != null }
        val ep = manual ?: known?.groupValues?.get(2)?.toIntOrNull() ?: parsed?.episode ?:
            episodePattern.find("$normName $normPath")?.groupValues?.get(1)?.let(::asciiDigits)?.toIntOrNull() ?: return null
        val season = when {
            manual != null -> fallbackSeason
            known != null -> known.groupValues[1].toInt()
            Regex("(?i)season|موسم|(?:^|[\\s._-])م\\s*\\d|[0-9]x[0-9]").containsMatchIn(normName) -> parsed?.season ?: fallbackSeason
            else -> fallbackSeason
        }
        if (season !in 0..99 || ep !in 1..9999) return null
        val kind = UrlResolver.resolve(url)?.kind ?: return null
        val extractor = kind in setOf(RouteKind.MEDIA_EXTRACTOR,RouteKind.HLS,RouteKind.DASH)
        val ext = extension(url).takeIf { it in video }.orEmpty()
        return SeriesEntry(season,ep,url,name,if (extractor) "mp4" else ext,extractor)
    }

    fun html(base: String, body: String, season: Int): List<SeriesEntry> =
        Jsoup.parse(body,base).select("a[href]").asSequence().take(2500).mapNotNull { a ->
            val target = a.absUrl("href")
            if (!safeDownloadUrl(target) || (base.startsWith("https:") && !target.startsWith("https:"))) null
            else entry(target,a.text().ifBlank { a.attr("title") },season)
        }.distinctBy { it.url }.take(500).toList()

    suspend fun inspect(url: String, season: Int, manual: Int?): List<SeriesEntry> = withContext(Dispatchers.IO) {
        require(safeDownloadUrl(url))
        if (PlaylistExtractor.isPlaylistUrl(url)) {
            val list = PlaylistExtractor.extractFirstPage(url,forceRefresh=true).getOrThrow()
            return@withContext list.items.mapNotNull { entry(it.url,it.title,season) }
        }
        val single = entry(url,"",season,manual)
        if (single != null && single.canQueue) return@withContext listOf(single)
        if (extension(url) in video || UrlResolver.resolve(url)?.kind in setOf(RouteKind.HLS,RouteKind.DASH,RouteKind.MEDIA_EXTRACTOR))
            return@withContext emptyList()
        val client = OkHttpClient.Builder().followSslRedirects(false).callTimeout(20,TimeUnit.SECONDS).build()
        client.newCall(Request.Builder().url(url).header("Accept","text/html").build()).execute().use { res ->
            require(res.isSuccessful)
            val body = requireNotNull(res.body)
            require(body.contentType()?.subtype == "html")
            require(!body.source().request(2_000_001))
            html(res.request.url.toString(),body.string(),season)
        }
    }

    fun replacement(rows:List<SeriesEntry>,season:Int,episode:Int?,url:String)=rows.singleOrNull {
        it.season==season && it.episode==episode && it.url!=url && !it.extractor && it.canQueue
    }

    fun fresh(series: QueueSeriesSummary, input: List<SeriesEntry>): List<SeriesEntry> {
        val urls = series.allTasks.mapTo(hashSetOf()) { it.url.substringBefore('#') }
        val existing = series.seasons.flatMap { season ->
            season.episodes.mapNotNull { item ->
                val ep = item.episodeNumber ?: MediaNameParser.parse(item.originalName ?: item.name).episode
                ep?.let { season.seasonNumber to it }
            }
        }.toSet()
        return input.filter { it.url.substringBefore('#') !in urls && (it.season to it.episode) !in existing }
            .sortedByDescending { it.canQueue }.distinctBy { it.season to it.episode }
            .sortedWith(compareBy({ it.season },{ it.episode }))
    }
}
