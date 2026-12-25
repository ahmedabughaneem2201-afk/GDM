package com.abdallahaler.admglass.engine.batch

import java.util.Locale

/** Lightweight projection of a Room Task for pure JVM-testable Downloads Series Grouping. */
data class QueueTaskRecord(
    val id: Long,
    val name: String,
    val originalName: String?,
    val displayName: String?,
    val url: String,
    val stateName: String,
    val bytes: Long,
    val total: Long?,
    val groupKey: String?,
    val groupTitle: String?,
    val seasonNumber: Int?,
    val episodeNumber: Int?,
    val formatLabel: String?,
    val tracksVerified: Boolean = false,
    val tracksJson: String? = null,
    val problem: String? = null,
    val uri: String? = null,
)

data class QueueSeasonSummary(
    val seasonNumber: Int,
    val label: String,
    val episodes: List<QueueTaskRecord>,
    val uniqueEpisodeCount: Int,
    val completedCount: Int,
    val activeCount: Int,
    val pausedCount: Int,
    val failedCount: Int,
    val downloadedBytes: Long,
    val knownTotalBytes: Long,
    val unknownSizeCount: Int,
) {
    /** Honest progress fraction in [0f, 1f]; never reports full when bytes are near 0! */
    val progressFraction: Float
        get() = when {
            knownTotalBytes > 0L -> (downloadedBytes.toDouble() / knownTotalBytes.toDouble()).toFloat().coerceIn(0f, 1f)
            uniqueEpisodeCount > 0 && completedCount > 0 -> (completedCount.toFloat() / uniqueEpisodeCount.toFloat()).coerceIn(0f, 1f)
            else -> 0f
        }
}

data class QueueSeriesSummary(
    val groupKey: String,
    val title: String,
    val seasons: List<QueueSeasonSummary>,
    val allTasks: List<QueueTaskRecord>,
    val uniqueEpisodeCount: Int,
    val completedCount: Int,
    val activeCount: Int,
    val pausedCount: Int,
    val failedCount: Int,
    val downloadedBytes: Long,
    val knownTotalBytes: Long,
    val unknownSizeCount: Int,
) {
    val progressFraction: Float
        get() = when {
            knownTotalBytes > 0L -> (downloadedBytes.toDouble() / knownTotalBytes.toDouble()).toFloat().coerceIn(0f, 1f)
            uniqueEpisodeCount > 0 && completedCount > 0 -> (completedCount.toFloat() / uniqueEpisodeCount.toFloat()).coerceIn(0f, 1f)
            else -> 0f
        }
}

data class GroupedQueueView(
    val seriesGroups: List<QueueSeriesSummary>,
    val standaloneTaskIds: Set<Long>,
    val groupedTaskIds: Set<Long>,
)

/**
 * Pure JVM-testable Downloads Queue Series Grouping Engine (Section 4):
 * - Groups tasks into Series -> Seasons -> Episodes sorted numerically.
 * - Counts UNIQUE imported episodes (deduplicating repeated URLs / retries on the same S/E slot).
 * - Never fabricates unverified official total episode counts.
 * - Strictly separates grouped tasks from standalone tasks so episodes are never duplicated in Grouped View!
 */
object QueueSeriesGrouper {
    private val activeStates = setOf("DOWNLOADING", "QUEUED", "WAITING_NETWORK", "ANALYZING", "MERGING", "VERIFYING")

    fun group(records: List<QueueTaskRecord>): GroupedQueueView {
        val groupedBuckets = LinkedHashMap<String, MutableList<QueueTaskRecord>>()
        val standaloneIds = LinkedHashSet<Long>()

        for (rec in records) {
            val resolvedKey = rec.groupKey?.trim()?.takeIf { it.isNotBlank() } ?: run {
                val parsed = MediaNameParser.parse(rec.originalName ?: rec.displayName ?: rec.name)
                if (parsed.isEpisodic && parsed.normalizedSeriesKey.isNotBlank()) parsed.normalizedSeriesKey else null
            }
            if (resolvedKey != null) {
                groupedBuckets.getOrPut(resolvedKey) { mutableListOf() }.add(rec)
            } else {
                standaloneIds.add(rec.id)
            }
        }

        val seriesList = mutableListOf<QueueSeriesSummary>()
        val groupedIds = LinkedHashSet<Long>()

        for ((key, list) in groupedBuckets) {
            val bestTitle = list.firstNotNullOfOrNull { it.groupTitle?.takeIf { t -> t.isNotBlank() } }
                ?: list.firstNotNullOfOrNull {
                    MediaNameParser.parse(it.originalName ?: it.displayName ?: it.name).title.takeIf { t -> t.isNotBlank() }
                }
                ?: key

            // Partition by season number (fallback to parsing filename if column was null)
            val bySeason = list.groupBy { r ->
                r.seasonNumber ?: MediaNameParser.parse(r.originalName ?: r.displayName ?: r.name).season ?: 1
            }
            val sortedSeasonKeys = bySeason.keys.sortedWith(compareBy<Int> { it == 0 }.thenBy { it })

            val seasons = sortedSeasonKeys.map { sNum ->
                val sTasks = bySeason[sNum].orEmpty().sortedWith(
                    compareBy<QueueTaskRecord> { r ->
                        r.episodeNumber ?: MediaNameParser.parse(r.originalName ?: r.displayName ?: r.name).episode ?: Int.MAX_VALUE
                    }.thenBy { it.id }
                )
                // Deduplicate episode slots for honest unique episode count
                val uniqueSlots = sTasks.groupBy { r ->
                    val ep = r.episodeNumber ?: MediaNameParser.parse(r.originalName ?: r.displayName ?: r.name).episode
                    if (ep != null) "S${sNum}_E${ep}" else "TASK_${r.id}"
                }
                val representatives = uniqueSlots.values.map { pickRepresentative(it) }
                val completed = representatives.count { it.stateName == "COMPLETED" }
                val active = representatives.count { it.stateName in activeStates }
                val paused = representatives.count { it.stateName == "PAUSED" }
                val failed = representatives.count { it.stateName == "FAILED" }
                var knownBytes = 0L
                var unknownCnt = 0
                var doneBytes = 0L
                for (r in representatives) {
                    doneBytes += r.bytes.coerceAtLeast(0L)
                    val tot = r.total?.takeIf { it > 0L }
                    if (tot != null) knownBytes += tot else unknownCnt++
                }
                val label = if (sNum == 0) "Specials / OVA" else "Season %02d".format(Locale.US, sNum)
                QueueSeasonSummary(
                    seasonNumber = sNum,
                    label = label,
                    episodes = sTasks,
                    uniqueEpisodeCount = representatives.size,
                    completedCount = completed,
                    activeCount = active,
                    pausedCount = paused,
                    failedCount = failed,
                    downloadedBytes = doneBytes,
                    knownTotalBytes = knownBytes,
                    unknownSizeCount = unknownCnt,
                )
            }

            list.forEach { groupedIds.add(it.id) }
            seriesList += QueueSeriesSummary(
                groupKey = key,
                title = bestTitle,
                seasons = seasons,
                allTasks = list,
                uniqueEpisodeCount = seasons.sumOf { it.uniqueEpisodeCount },
                completedCount = seasons.sumOf { it.completedCount },
                activeCount = seasons.sumOf { it.activeCount },
                pausedCount = seasons.sumOf { it.pausedCount },
                failedCount = seasons.sumOf { it.failedCount },
                downloadedBytes = seasons.sumOf { it.downloadedBytes },
                knownTotalBytes = seasons.sumOf { it.knownTotalBytes },
                unknownSizeCount = seasons.sumOf { it.unknownSizeCount },
            )
        }

        return GroupedQueueView(
            seriesGroups = seriesList.sortedBy { it.title.lowercase(Locale.ROOT) },
            standaloneTaskIds = standaloneIds,
            groupedTaskIds = groupedIds,
        )
    }

    /** When multiple tasks exist for the same episode slot (e.g. a failed attempt + a completed copy), pick the best representative. */
    private fun pickRepresentative(slotTasks: List<QueueTaskRecord>): QueueTaskRecord {
        if (slotTasks.size == 1) return slotTasks.first()
        return slotTasks.maxWith(
            compareBy<QueueTaskRecord> {
                when (it.stateName) {
                    "COMPLETED" -> 5
                    "DOWNLOADING", "VERIFYING", "MERGING" -> 4
                    "QUEUED", "WAITING_NETWORK", "ANALYZING" -> 3
                    "PAUSED" -> 2
                    else -> 1
                }
            }.thenBy { it.bytes }.thenBy { it.id }
        )
    }
}
