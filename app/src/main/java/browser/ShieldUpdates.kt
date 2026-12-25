package com.abdallahaler.admglass.browser

import android.content.Context
import android.util.AtomicFile
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

internal const val BUNDLED_VERSION = "2026.1216.0748.39"
private const val MAX_BYTES = 6_000_000
private const val SOURCE = "https://raw.githubusercontent.com/hagezi/dns-blocklists/main/wildcard/light-onlydomains.txt"
internal data class RuleSnapshot(val version: String, val rules: BrowserShield)

internal fun validateRules(bytes: ByteArray, supplement: List<String>, minimum: String): RuleSnapshot {
    require(bytes.size <= MAX_BYTES)
    val text = bytes.toString(Charsets.UTF_8)
    require(text.startsWith("# Title: HaGeZi's Multi LIGHT"))
    val head = text.take(4096)
    val version = requireNotNull(Regex("""(?m)^# Version: (\d{4}\.\d{4}\.\d{4}\.\d{1,4})$""").find(head)).groupValues[1]
    fun number(v: String) = v.substringBeforeLast('.').replace(".","") + v.substringAfterLast('.').padStart(4,'0')
    require(number(version) >= number(minimum))
    val count = requireNotNull(Regex("""(?m)^# Number of entries: (\d+)$""").find(head)).groupValues[1].toInt()
    require(count in 40000..200000)
    val unique = HashSet<String>(count)
    for (line in text.lineSequence()) {
        if (line.startsWith('#') || line.isEmpty()) continue
        require(validHost(line) && unique.add(line) && unique.size <= count)
    }
    require(unique.size == count && "google-analytics.com" in unique && "google.com" !in unique)
    return RuleSnapshot(version, BrowserShield.parse((unique.asSequence() + supplement.asSequence()).distinct()))
}

internal fun validHost(host: String) = host.length in 3..253 && '.' in host &&
    host.split('.').all { part -> part.length in 1..63 && part.first() != '-' && part.last() != '-' &&
        part.all { it in 'a'..'z' || it in '0'..'9' || it == '-' } }

internal fun allowedResource(page: String, host: String, mainFrame: Boolean, allowed: Set<String>) =
    !mainFrame && validHost(page) && validHost(host) && "$page|$host" in allowed

/** Only the fixed HTTPS domain list is accepted. The local digest detects damaged cache files. */
internal class ShieldUpdates(private val context: Context, private val supplement: List<String>) {
    private val file = AtomicFile(File(context.noBackupFilesDir,"light-domains.dat"))
    private fun digest(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes)
    private fun bundled() = context.assets.open("shield/light.txt").use {
        validateRules(it.readBytes(),supplement,BUNDLED_VERSION)
    }
    fun load(): RuleSnapshot = runCatching {
        val cached = file.readFully()
        require(cached.size in 33..(MAX_BYTES+32))
        val data = cached.copyOfRange(32,cached.size)
        require(MessageDigest.isEqual(digest(data),cached.copyOfRange(0,32)))
        validateRules(data,supplement,BUNDLED_VERSION)
    }.getOrElse { bundled() }

    fun reset(): RuleSnapshot = bundled().also { file.delete() }

    fun refresh(current: String): RuleSnapshot? {
        val client = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
            .callTimeout(40,TimeUnit.SECONDS).build()
        val bytes = client.newCall(Request.Builder().url(SOURCE).build()).execute().use { response ->
            require(response.code == 200)
            val source = requireNotNull(response.body).source()
            require(!source.request(MAX_BYTES + 1L))
            source.readByteArray()
        }
        val next = validateRules(bytes,supplement,current)
        if (next.version == current) return null
        val stream = file.startWrite()
        try {
            stream.write(digest(bytes))
            stream.write(bytes)
            file.finishWrite(stream)
        } catch (e: Exception) {
            file.failWrite(stream)
            throw e
        }
        return next
    }
}
