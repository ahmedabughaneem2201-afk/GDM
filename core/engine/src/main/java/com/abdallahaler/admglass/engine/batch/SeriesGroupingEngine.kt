package com.abdallahaler.admglass.engine.batch

import java.util.Locale

data class SeasonGroup(
    val seasonNumber: Int,
    val label: String,
    val episodes: List<BatchImportItem>,
    /** Honest gaps detected ONLY among imported episode numbers (never claims to know total real show length!). */
    val missingImportedEpisodes: List<Int>,
    val knownTotalBytes: Long,
    val unknownSizeCount: Int,
    val selectedCount: Int,
) {
    val allSelected: Boolean get() = episodes.isNotEmpty() && selectedCount == episodes.size
}

data class SeriesGroup(
    val groupKey: String,
    val title: String,
    val contentType: MediaContentType,
    val seasons: List<SeasonGroup>,
    val metadata: ExternalMetadataMatch? = null,
    val mergesIntoExistingGroup: Boolean = false,
    val knownTotalBytes: Long,
    val unknownSizeCount: Int,
    val totalEpisodes: Int,
    val selectedCount: Int,
    val duplicateCount: Int,
) {
    val allSelected: Boolean get() = totalEpisodes > 0 && selectedCount == totalEpisodes
}

data class GroupedBatchView(
    val seriesGroups: List<SeriesGroup>,
    val standaloneItems: List<BatchImportItem>,
    val totalCount: Int,
    val selectedCount: Int,
    val duplicateCount: Int,
    val knownSelectedBytes: Long,
    val unknownSelectedCount: Int,
)

/**
 * Automatic Series & Season Grouping Engine (Section 4):
 * - Groups episodic items (Series, Anime, Donghua, Specials) under their normalized real series title.
 * - Sorts Seasons numerically (Season 1, 2, ... then Specials/0) and Episodes numerically (1, 2, ..., 10, 11).
 * - Detects gaps strictly between imported episode numbers without claiming external episode totals unless verified.
 * - Flags groups that merge seamlessly into already-existing series groups in the Downloads queue.
 */
object SeriesGroupingEngine {
    fun group(
        items: List<BatchImportItem>,
        metadataByGroupKey: Map<String, ExternalMetadataMatch> = emptyMap(),
        existingGroupKeys: Set<String> = emptySet(),
        hideDuplicates: Boolean = false,
    ): GroupedBatchView {
        val visible = if (hideDuplicates) {
            items.filterNot { it.isTrueDuplicate && it.duplicateResolution != DuplicateResolution.KEEP_BOTH }
        } else {
            items
        }

        val episodic = mutableListOf<BatchImportItem>()
        val standalone = mutableListOf<BatchImportItem>()

        // Group items that are episodic OR share a normalized series key with >= 2 video items
        val keyCounts = visible.groupingBy { it.media.normalizedSeriesKey }.eachCount()
        for (item in visible) {
            val isSeriesLike = item.media.isEpisodic ||
                (item.media.contentType in setOf(MediaContentType.SERIES, MediaContentType.ANIME, MediaContentType.DONGHUA, MediaContentType.SPECIAL) &&
                    (keyCounts[item.media.normalizedSeriesKey] ?: 0) >= 2)
            if (isSeriesLike && item.media.normalizedSeriesKey.isNotBlank()) {
                episodic += item
            } else {
                standalone += item
            }
        }

        val bySeries = episodic.groupBy { it.media.normalizedSeriesKey }
        val seriesGroups = bySeries.entries.map { (key, groupItems) ->
            val meta = metadataByGroupKey[key]
            val bestTitle = meta?.officialTitle?.takeIf { it.isNotBlank() }
                ?: groupItems.firstOrNull { it.media.title.isNotBlank() }?.media?.title
                ?: key
            val bestType = groupItems
                .groupingBy { it.media.contentType }
                .eachCount()
                .maxByOrNull { it.value }?.key ?: MediaContentType.SERIES

            val bySeason = groupItems.groupBy { it.media.season ?: 1 }
            val sortedSeasonKeys = bySeason.keys.sortedWith(
                compareBy<Int> { it == 0 } // Regular seasons 1, 2, 3... first; Specials (0) after
                    .thenBy { it }
            )

            val seasons = sortedSeasonKeys.map { seasonNum ->
                val sortedEps = bySeason[seasonNum].orEmpty().sortedWith(
                    compareBy<BatchImportItem> { it.media.episode ?: Int.MAX_VALUE }
                        .thenBy { it.media.episodeEnd ?: Int.MAX_VALUE }
                        .thenBy { it.importIndex }
                )
                val gaps = detectImportedEpisodeGaps(sortedEps, seasonNum)
                var sBytes = 0L
                var sUnknown = 0
                var sSelected = 0
                for (ep in sortedEps) {
                    val b = ep.sizeBytes
                    if (b != null && b > 0L) sBytes += b else sUnknown++
                    if (ep.selected) sSelected++
                }
                val label = if (seasonNum == 0) "Specials / OVA" else "Season %02d".format(Locale.US, seasonNum)
                SeasonGroup(
                    seasonNumber = seasonNum,
                    label = label,
                    episodes = sortedEps,
                    missingImportedEpisodes = gaps,
                    knownTotalBytes = sBytes,
                    unknownSizeCount = sUnknown,
                    selectedCount = sSelected,
                )
            }

            SeriesGroup(
                groupKey = key,
                title = bestTitle,
                contentType = bestType,
                seasons = seasons,
                metadata = meta,
                mergesIntoExistingGroup = key in existingGroupKeys,
                knownTotalBytes = seasons.sumOf { it.knownTotalBytes },
                unknownSizeCount = seasons.sumOf { it.unknownSizeCount },
                totalEpisodes = groupItems.size,
                selectedCount = groupItems.count { it.selected },
                duplicateCount = groupItems.count { it.isTrueDuplicate },
            )
        }.sortedBy { it.title.lowercase(Locale.ROOT) }

        val selectedVisible = visible.filter { it.selected }
        var knownSel = 0L
        var unknownSel = 0
        for (it in selectedVisible) {
            val b = it.sizeBytes
            if (b != null && b > 0L) knownSel += b else unknownSel++
        }

        return GroupedBatchView(
            seriesGroups = seriesGroups,
            standaloneItems = standalone.sortedBy { it.importIndex },
            totalCount = visible.size,
            selectedCount = selectedVisible.size,
            duplicateCount = items.count { it.isTrueDuplicate },
            knownSelectedBytes = knownSel,
            unknownSelectedCount = unknownSel,
        )
    }

    /**
     * Detects gaps strictly between the minimum and maximum imported episode numbers in a season
     * (e.g., imported `[1, 2, 4, 5]` -> missing `[3]`, `[2, 3]` -> missing `[1]` only if min == 2? No —
     * only interior gaps between min..max so we never assume episode 1 was missing unless requested,
     * OR if min == 2 and max >= 3 we can report interior gaps cleanly!).
     * Capped to avoid huge gap lists on sparse imports (e.g. Ep 1 and Ep 500).
     */
    fun detectImportedEpisodeGaps(episodes: List<BatchImportItem>, seasonNumber: Int): List<Int> {
        if (seasonNumber == 0) return emptyList()
        val present = HashSet<Int>()
        for (ep in episodes) {
            val start = ep.media.episode ?: continue
            val end = ep.media.episodeEnd ?: start
            if (start > 0 && end >= start && (end - start) <= 10) {
                for (n in start..end) present.add(n)
            }
        }
        if (present.size < 2) return emptyList()
        val min = present.min()
        val max = present.max()
        if (max - min > 200) return emptyList()
        val gaps = mutableListOf<Int>()
        for (n in min..max) {
            if (n !in present) gaps += n
        }
        return gaps
    }
}
