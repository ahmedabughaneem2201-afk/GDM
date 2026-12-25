package com.abdallahaler.admglass.engine.batch

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * Optional Privacy-Safe Real Metadata Resolver (Section 5):
 * - STRICTLY sends ONLY the clean parsed title + optional year to public licensed APIs
 *   (AniList GraphQL for Anime/Donghua, TVmaze REST for Series/TV).
 * - NEVER sends any download URL, CDN hostname, query parameter, or signed token!
 * - Uses multi-factor confidence scoring (title similarity + year + episode/season consistency);
 *   rejects weak matches (`confidence < 0.72`) so a show is NEVER mislinked to an unrelated title.
 * - Optional & resilient: failures never block importing or downloading.
 */
class MetadataResolver(
    private val tvmazeBaseUrl: String = "https://api.tvmaze.com",
    private val anilistEndpoint: String = "https://graphql.anilist.co",
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .build(),
) {
    private data class CacheSlot(val value: ExternalMetadataMatch?)
    private val cache = ConcurrentHashMap<String, CacheSlot>()
    private val minConfidence = 0.72f

    suspend fun resolveForGroup(
        title: String,
        contentType: MediaContentType,
        yearHint: Int? = null,
        maxImportedEpisode: Int? = null,
    ): ExternalMetadataMatch? = withContext(Dispatchers.IO) {
        val cleanQuery = title.trim()
        if (cleanQuery.length < 2) return@withContext null
        val cacheKey = "${MediaNameParser.normalizeKey(cleanQuery)}|${contentType.name}|${yearHint ?: 0}"
        cache[cacheKey]?.let { return@withContext it.value }

        val match = when (contentType) {
            MediaContentType.ANIME, MediaContentType.DONGHUA -> {
                queryAniList(cleanQuery, yearHint, maxImportedEpisode)
                    ?: queryTvMaze(cleanQuery, yearHint, maxImportedEpisode)
            }
            MediaContentType.SERIES, MediaContentType.SPECIAL -> {
                queryTvMaze(cleanQuery, yearHint, maxImportedEpisode)
                    ?: queryAniList(cleanQuery, yearHint, maxImportedEpisode)
            }
            MediaContentType.MOVIE -> queryAniList(cleanQuery, yearHint, null)
            else -> null
        }

        val accepted = match?.takeIf { it.confidence >= minConfidence }
        cache[cacheKey] = CacheSlot(accepted)
        accepted
    }

    private fun queryTvMaze(title: String, yearHint: Int?, maxEp: Int?): ExternalMetadataMatch? = runCatching {
        val encoded = URLEncoder.encode(title, "UTF-8")
        val req = Request.Builder()
            .url("$tvmazeBaseUrl/search/shows?q=$encoded")
            .get()
            .header("Accept", "application/json")
            .build()
        val body = client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return@runCatching null
            resp.body?.string().orEmpty()
        }
        if (body.isBlank() || !body.trimStart().startsWith("[")) return@runCatching null

        // Parse top candidates lightweight without Android org.json dependency so core:engine runs on pure JVM too
        val shows = Regex("""\{"score":[^}]*"show":\{(.*?)\}\}(?=,\{"score"|\]$)""", RegexOption.DOT_MATCHES_ALL)
            .findAll(body)
            .take(5)
            .toList()
        if (shows.isEmpty()) return@runCatching null

        var best: ExternalMetadataMatch? = null
        for (m in shows) {
            val block = m.groupValues[1]
            val id = Regex(""""id"\s*:\s*(\d+)""").find(block)?.groupValues?.get(1) ?: continue
            val name = extractJsonStr(block, "name") ?: continue
            val premiered = extractJsonStr(block, "premiered")
            val year = premiered?.take(4)?.toIntOrNull()
            val poster = extractJsonStr(block, "medium") ?: extractJsonStr(block, "original")
            val summary = extractJsonStr(block, "summary")?.replace(Regex("<[^>]+>"), "")?.trim()
            val genresBlock = Regex(""""genres"\s*:\s*\[([^\]]*)\]""").find(block)?.groupValues?.get(1).orEmpty()
            val genres = Regex(""""([^"]+)"""").findAll(genresBlock).map { it.groupValues[1] }.toList()

            val conf = computeConfidence(title, listOf(name), yearHint, year, maxEp, null)
            if (best == null || conf > best.confidence) {
                best = ExternalMetadataMatch(
                    provider = "TVmaze",
                    externalId = id,
                    officialTitle = name,
                    posterUrl = poster,
                    releaseYear = year,
                    description = summary?.take(400),
                    genres = genres,
                    confidence = conf,
                )
            }
        }
        best
    }.getOrNull()

    private fun queryAniList(title: String, yearHint: Int?, maxEp: Int?): ExternalMetadataMatch? = runCatching {
        val safeTitle = title.replace("\\", "\\\\").replace("\"", "\\\"")
        val graphql = """{"query":"query(${'$'}s:String){Page(perPage:5){media(search:${'$'}s,type:ANIME){id title{romaji english native} seasonYear episodes description(asHtml:false) genres coverImage{large} bannerImage}}}","variables":{"s":"$safeTitle"}}"""
        val req = Request.Builder()
            .url(anilistEndpoint)
            .post(graphql.toRequestBody("application/json; charset=utf-8".toMediaType()))
            .header("Accept", "application/json")
            .build()
        val body = client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return@runCatching null
            resp.body?.string().orEmpty()
        }
        if (!body.contains("\"media\"")) return@runCatching null

        val items = Regex("""\{"id":(\d+),"title":\{(.*?)\}(.*?)(?=,\{"id":|\}\]\}\})""", RegexOption.DOT_MATCHES_ALL)
            .findAll(body)
            .take(5)
            .toList()

        var best: ExternalMetadataMatch? = null
        for (m in items) {
            val id = m.groupValues[1]
            val titleObj = m.groupValues[2]
            val rest = m.groupValues[3]
            val english = extractJsonStr(titleObj, "english")
            val romaji = extractJsonStr(titleObj, "romaji")
            val native = extractJsonStr(titleObj, "native")
            val official = english ?: romaji ?: native ?: continue
            val year = Regex(""""seasonYear"\s*:\s*(\d{4})""").find(rest)?.groupValues?.get(1)?.toIntOrNull()
            val eps = Regex(""""episodes"\s*:\s*(\d+)""").find(rest)?.groupValues?.get(1)?.toIntOrNull()
            val poster = extractJsonStr(rest, "large")
            val banner = extractJsonStr(rest, "bannerImage")
            val desc = extractJsonStr(rest, "description")?.replace(Regex("<[^>]+>"), "")?.trim()
            val genresBlock = Regex(""""genres"\s*:\s*\[([^\]]*)\]""").find(rest)?.groupValues?.get(1).orEmpty()
            val genres = Regex(""""([^"]+)"""").findAll(genresBlock).map { it.groupValues[1] }.toList()

            val candidateNames = listOfNotNull(english, romaji, native)
            val conf = computeConfidence(title, candidateNames, yearHint, year, maxEp, eps)
            if (best == null || conf > best.confidence) {
                best = ExternalMetadataMatch(
                    provider = "AniList",
                    externalId = id,
                    officialTitle = official,
                    originalTitle = native ?: romaji,
                    posterUrl = poster,
                    backdropUrl = banner,
                    releaseYear = year,
                    episodeCount = eps,
                    description = desc?.take(400),
                    genres = genres,
                    confidence = conf,
                )
            }
        }
        best
    }.getOrNull()

    /** Multi-factor match confidence combining token similarity, exact/prefix match, year, and episode range. */
    internal fun computeConfidence(
        queryTitle: String,
        candidateTitles: List<String>,
        queryYear: Int?,
        candidateYear: Int?,
        maxImportedEpisode: Int?,
        candidateEpisodeCount: Int?,
    ): Float {
        val qNorm = MediaNameParser.normalizeKey(queryTitle)
        val qTokens = qNorm.split(' ').filter { it.isNotBlank() }.toSet()
        if (qTokens.isEmpty()) return 0f

        var bestTitleSim = 0f
        for (cand in candidateTitles) {
            val cNorm = MediaNameParser.normalizeKey(cand)
            if (cNorm == qNorm) {
                bestTitleSim = 1.0f
                break
            }
            val cTokens = cNorm.split(' ').filter { it.isNotBlank() }.toSet()
            if (cTokens.isEmpty()) continue
            val inter = qTokens.intersect(cTokens).size.toFloat()
            val union = qTokens.union(cTokens).size.toFloat()
            val jaccard = inter / union
            val containment = if (cNorm.contains(qNorm) || qNorm.contains(cNorm)) 0.85f else 0f
            bestTitleSim = maxOf(bestTitleSim, jaccard, containment)
        }

        var score = bestTitleSim * 0.85f
        if (queryYear != null && candidateYear != null) {
            score += when {
                queryYear == candidateYear -> 0.15f
                kotlin.math.abs(queryYear - candidateYear) <= 1 -> 0.08f
                else -> -0.25f
            }
        } else {
            score += bestTitleSim * 0.12f
        }
        if (maxImportedEpisode != null && candidateEpisodeCount != null && candidateEpisodeCount > 0) {
            if (maxImportedEpisode <= candidateEpisodeCount) score += 0.05f
            else if (maxImportedEpisode > candidateEpisodeCount * 2) score -= 0.15f
        }
        return score.coerceIn(0f, 1f)
    }

    private fun extractJsonStr(json: String, key: String): String? {
        val m = Regex(""""$key"\s*:\s*"((?:\\.|[^"\\])*)"""").find(json) ?: return null
        return m.groupValues[1]
            .replace("\\/", "/")
            .replace("\\\"", "\"")
            .replace("\\n", " ")
            .replace("\\\\", "\\")
            .trim()
            .ifBlank { null }
    }
}
