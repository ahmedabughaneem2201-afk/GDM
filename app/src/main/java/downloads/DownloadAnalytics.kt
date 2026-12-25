package com.abdallahaler.admglass.downloads

import android.content.Context
import com.abdallahaler.admglass.db.State
import com.abdallahaler.admglass.db.Task
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

data class TrafficSnapshot(
    val todayBytes: Long = 0L,
    val weekBytes: Long = 0L,
    val monthBytes: Long = 0L,
    val wifiBytes: Long = 0L,
    val mobileBytes: Long = 0L,
    val peakSpeedBps: Double = 0.0,
    val completedCount: Int = 0,
    val failedCount: Int = 0,
) {
    val totalNetworkBytes: Long get() = (wifiBytes + mobileBytes).coerceAtLeast(0L)
    val wifiFraction: Float get() = if (totalNetworkBytes <= 0L) 0f else (wifiBytes.toDouble() / totalNetworkBytes).toFloat().coerceIn(0f, 1f)
    val totalOutcomes: Int get() = completedCount + failedCount
    val successRatePercent: Int get() = if (totalOutcomes <= 0) 100 else ((completedCount * 100) / totalOutcomes).coerceIn(0, 100)
}

data class StorageFileEntry(
    val taskId: Long,
    val name: String,
    val sizeBytes: Long,
)

data class DuplicateFileGroup(
    val normalizedName: String,
    val count: Int,
    val wastedBytes: Long,
)

data class StorageInsights(
    val totalCompletedBytes: Long,
    val completedFileCount: Int,
    val largestFiles: List<StorageFileEntry>,
    val duplicateGroups: List<DuplicateFileGroup>,
)

/**
 * Pure-JVM daily/weekly/monthly traffic & storage analytics engine (ADM-032-C33 Ultra).
 * Zero Room schema change — persists compact daily byte buckets via SharedPreferences JSON.
 */
object AnalyticsAggregator {
    private fun dayKey(epochMillis: Long): String {
        val fmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        return fmt.format(Date(epochMillis))
    }

    fun recordDelta(
        dailyBuckets: MutableMap<String, Long>,
        deltaBytes: Long,
        nowMillis: Long = System.currentTimeMillis(),
        maxDaysToKeep: Int = 35,
    ) {
        if (deltaBytes <= 0L) return
        val key = dayKey(nowMillis)
        dailyBuckets[key] = (dailyBuckets[key] ?: 0L) + deltaBytes
        // Prune buckets older than maxDaysToKeep
        if (dailyBuckets.size > maxDaysToKeep) {
            val cutoff = Calendar.getInstance().apply {
                timeInMillis = nowMillis
                add(Calendar.DAY_OF_YEAR, -maxDaysToKeep)
            }.timeInMillis
            val cutoffKey = dayKey(cutoff)
            dailyBuckets.keys.filter { it < cutoffKey }.forEach { dailyBuckets.remove(it) }
        }
    }

    fun snapshot(
        dailyBuckets: Map<String, Long>,
        wifiBytes: Long,
        mobileBytes: Long,
        peakSpeedBps: Double,
        completedCount: Int,
        failedCount: Int,
        nowMillis: Long = System.currentTimeMillis(),
    ): TrafficSnapshot {
        val today = dayKey(nowMillis)
        val cal7 = Calendar.getInstance().apply { timeInMillis = nowMillis; add(Calendar.DAY_OF_YEAR, -6) }
        val cal30 = Calendar.getInstance().apply { timeInMillis = nowMillis; add(Calendar.DAY_OF_YEAR, -29) }
        val key7 = dayKey(cal7.timeInMillis)
        val key30 = dayKey(cal30.timeInMillis)

        var todaySum = 0L
        var weekSum = 0L
        var monthSum = 0L
        for ((k, v) in dailyBuckets) {
            if (k == today) todaySum += v
            if (k >= key7) weekSum += v
            if (k >= key30) monthSum += v
        }
        return TrafficSnapshot(
            todayBytes = todaySum,
            weekBytes = weekSum,
            monthBytes = monthSum,
            wifiBytes = wifiBytes.coerceAtLeast(0L),
            mobileBytes = mobileBytes.coerceAtLeast(0L),
            peakSpeedBps = peakSpeedBps.coerceAtLeast(0.0),
            completedCount = completedCount.coerceAtLeast(0),
            failedCount = failedCount.coerceAtLeast(0),
        )
    }

    fun analyzeStorage(tasks: List<Task>): StorageInsights {
        val done = tasks.filter { it.state == State.COMPLETED }
        val sized = done.map { t ->
            StorageFileEntry(t.id, t.displayName ?: t.name, (t.total ?: t.bytes).coerceAtLeast(0L))
        }
        val total = sized.sumOf { it.sizeBytes }
        val largest = sized.sortedByDescending { it.sizeBytes }.take(8)
        val duplicates = sized
            .groupBy { it.name.trim().lowercase() }
            .filter { (k, list) -> k.isNotBlank() && list.size > 1 }
            .map { (_, list) ->
                val sorted = list.sortedByDescending { it.sizeBytes }
                DuplicateFileGroup(
                    normalizedName = sorted.first().name,
                    count = list.size,
                    wastedBytes = sorted.drop(1).sumOf { it.sizeBytes },
                )
            }
            .sortedByDescending { it.wastedBytes }
            .take(8)
        return StorageInsights(total, done.size, largest, duplicates)
    }
}

object DownloadAnalyticsStore {
    private const val PREFS = "download_analytics"
    private const val KEY_BUCKETS = "daily_buckets_json"
    private const val KEY_WIFI = "wifi_bytes"
    private const val KEY_MOBILE = "mobile_bytes"
    private const val KEY_PEAK = "peak_speed_bps"
    private const val KEY_DONE = "completed_count"
    private const val KEY_FAIL = "failed_count"

    @Synchronized
    private fun readBuckets(context: Context): MutableMap<String, Long> {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_BUCKETS, null) ?: return mutableMapOf()
        return runCatching {
            val obj = JSONObject(raw)
            val map = mutableMapOf<String, Long>()
            val it = obj.keys()
            while (it.hasNext()) {
                val k = it.next()
                map[k] = obj.optLong(k, 0L)
            }
            map
        }.getOrDefault(mutableMapOf())
    }

    @Synchronized
    fun recordTransferBytes(context: Context, deltaBytes: Long, isWifi: Boolean, currentSpeedBps: Double = 0.0) {
        if (deltaBytes <= 0L && currentSpeedBps <= 0.0) return
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val edit = prefs.edit()
        if (deltaBytes > 0L) {
            val buckets = readBuckets(context)
            AnalyticsAggregator.recordDelta(buckets, deltaBytes)
            val obj = JSONObject()
            buckets.forEach { (k, v) -> obj.put(k, v) }
            edit.putString(KEY_BUCKETS, obj.toString())
            if (isWifi) {
                edit.putLong(KEY_WIFI, prefs.getLong(KEY_WIFI, 0L) + deltaBytes)
            } else {
                edit.putLong(KEY_MOBILE, prefs.getLong(KEY_MOBILE, 0L) + deltaBytes)
            }
        }
        val prevPeak = java.lang.Double.longBitsToDouble(prefs.getLong(KEY_PEAK, java.lang.Double.doubleToRawLongBits(0.0)))
        if (currentSpeedBps > prevPeak) {
            edit.putLong(KEY_PEAK, java.lang.Double.doubleToRawLongBits(currentSpeedBps))
        }
        edit.apply()
    }

    @Synchronized
    fun recordCompletion(context: Context, succeeded: Boolean) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val key = if (succeeded) KEY_DONE else KEY_FAIL
        prefs.edit().putInt(key, prefs.getInt(key, 0) + 1).apply()
    }

    @Synchronized
    fun loadSnapshot(context: Context): TrafficSnapshot {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val peak = java.lang.Double.longBitsToDouble(prefs.getLong(KEY_PEAK, java.lang.Double.doubleToRawLongBits(0.0)))
        return AnalyticsAggregator.snapshot(
            dailyBuckets = readBuckets(context),
            wifiBytes = prefs.getLong(KEY_WIFI, 0L),
            mobileBytes = prefs.getLong(KEY_MOBILE, 0L),
            peakSpeedBps = peak,
            completedCount = prefs.getInt(KEY_DONE, 0),
            failedCount = prefs.getInt(KEY_FAIL, 0),
        )
    }

    @Synchronized
    fun reset(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().clear().apply()
    }
}
