package com.abdallahaler.admglass.downloads

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Optional, privacy-respecting Cobalt API client.
 * Disabled by default: NEVER sends user URLs to any external server unless the user explicitly
 * configures their own self-hosted Cobalt instance URL in Engine Center.
 */
class CobaltEngine {
    private val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .build()

    suspend fun healthCheck(baseUrl: String): Result<String> = withContext(Dispatchers.IO) {
        val clean = baseUrl.trim().trimEnd('/')
        if (clean.isBlank() || (!clean.startsWith("https://") && !clean.startsWith("http://"))) {
            return@withContext Result.failure(IllegalArgumentException("No Cobalt instance URL configured"))
        }
        runCatching {
            val req = Request.Builder().url(clean).header("Accept", "application/json").get().build()
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) throw IllegalStateException("HTTP ${resp.code}")
                "Reachable (HTTP ${resp.code})"
            }
        }
    }

    suspend fun extractInfo(baseUrl: String, targetUrl: String, platformHint: String): Result<MediaInfo> = withContext(Dispatchers.IO) {
        val clean = baseUrl.trim().trimEnd('/')
        if (clean.isBlank()) return@withContext Result.failure(IllegalStateException("Cobalt server not configured"))
        runCatching {
            val payload = JSONObject().put("url", targetUrl).toString()
            val req = Request.Builder()
                .url(clean)
                .header("Accept", "application/json")
                .header("Content-Type", "application/json")
                .post(payload.toRequestBody("application/json".toMediaType()))
                .build()
            http.newCall(req).execute().use { resp ->
                val text = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) throw IllegalStateException("Cobalt HTTP ${resp.code}")
                val json = JSONObject(text)
                val status = json.optString("status")
                if (status != "tunnel" && status != "redirect" && status != "stream") {
                    val err = json.optJSONObject("error")?.optString("code") ?: status
                    throw IllegalStateException("Cobalt refused: $err")
                }
                val directUrl = json.optString("url").takeIf { it.startsWith("http") }
                    ?: throw IllegalStateException("Cobalt returned no stream URL")
                val filename = json.optString("filename").ifBlank { "media.mp4" }
                val ext = filename.substringAfterLast('.', "mp4").lowercase()
                val title = filename.substringBeforeLast('.')
                val probedSize = MediaSizeResolver.extractClenFromUrl(directUrl) ?: runCatching {
                    val headClient = http.newBuilder()
                        .connectTimeout(3, TimeUnit.SECONDS)
                        .readTimeout(3, TimeUnit.SECONDS)
                        .build()
                    val headReq = Request.Builder().url(directUrl).head().build()
                    headClient.newCall(headReq).execute().use { hr ->
                        hr.header("Content-Length")?.trim()?.toLongOrNull()?.takeIf { it > 0L }
                    }
                }.getOrNull()
                MediaInfo(
                    url = targetUrl,
                    title = title,
                    thumbnail = null,
                    durationSec = null,
                    uploader = null,
                    platform = platformHint,
                    formats = listOf(
                        MediaFormatOption(
                            id = "cobalt_direct",
                            label = "Best • Cobalt",
                            ext = ext,
                            height = null,
                            fps = null,
                            vcodec = null,
                            acodec = null,
                            sizeBytes = probedSize,
                            mode = MediaMode.VIDEO_AUDIO,
                            selector = "best",
                            directStreamUrl = directUrl,
                        )
                    ),
                    engineTag = "Cobalt",
                )
            }
        }
    }
}
