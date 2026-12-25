package com.abdallahaler.admglass.engine.batch

import java.util.Locale

/**
 * Multi-Signal Smart Duplicate Detector (Section 7):
 * - Compares across BOTH the active batch AND existing Room queue tasks.
 * - Catches same file across different CDN mirrors / signed tokens / expiry query params.
 * - Distinguishes EXACT episode duplicate (same series + season + episode + same quality/codec)
 *   from DIFFERENT_QUALITY_VARIANT (same episode in 1080p AV1 vs 720p H.264 — NOT auto-flagged as duplicate!).
 * - Identifies paused/failed/expired queue tasks so the user can choose REFRESH_EXPIRED_LINK cleanly.
 */
object DuplicateDetector {

    private data class EpisodeSignature(
        val seriesKey: String,
        val season: Int,
        val episode: Int,
    )

    private fun qualityKey(m: ParsedMediaInfo): String = listOf(
        m.resolution.orEmpty().lowercase(Locale.US),
        m.videoCodec.orEmpty().lowercase(Locale.US),
        m.hdrTag.orEmpty().lowercase(Locale.US),
        m.releaseTag.orEmpty().lowercase(Locale.US),
    ).joinToString("|")

    fun annotate(
        items: List<BatchImportItem>,
        existingQueue: List<ExistingQueueRecord> = emptyList(),
    ): List<BatchImportItem> {
        val seenByUrl = HashMap<String, BatchImportItem>()
        val seenByFilename = HashMap<String, BatchImportItem>()
        val seenByEpisode = HashMap<EpisodeSignature, MutableList<BatchImportItem>>()

        val queueByUrl = existingQueue.associateBy { it.url }
        val queueByNormName = existingQueue.associateBy {
            FilenameResolver.deduplicateRepeatedExtensions(it.name).lowercase(Locale.ROOT)
        }
        val queueByOrigName = existingQueue
            .filter { !it.originalName.isNullOrBlank() }
            .associateBy { FilenameResolver.deduplicateRepeatedExtensions(it.originalName!!).lowercase(Locale.ROOT) }
        val queueByEp = existingQueue
            .filter { !it.groupKey.isNullOrBlank() && it.season != null && it.episode != null }
            .associateBy { EpisodeSignature(it.groupKey!!, it.season!!, it.episode!!) }

        return items.map { item ->
            val normNameKey = item.resolvedFilename.normalizedFilename.lowercase(Locale.ROOT)
            val epSig = if (item.media.normalizedSeriesKey.isNotBlank() && item.media.season != null && item.media.episode != null) {
                EpisodeSignature(item.media.normalizedSeriesKey, item.media.season, item.media.episode)
            } else null

            var status = DuplicateStatus.UNIQUE
            var dupOfId: String? = null
            var existingTaskId: Long? = null
            var defaultResolution = item.duplicateResolution
            var selected = item.selected

            // 1. Check within current import batch first
            val sameUrl = seenByUrl[item.rawUrl]
            val sameFile = seenByFilename[normNameKey]
            val sameEpList = epSig?.let { seenByEpisode[it] }

            when {
                sameUrl != null -> {
                    status = DuplicateStatus.EXACT_URL
                    dupOfId = sameUrl.id
                    if (defaultResolution == DuplicateResolution.IMPORT_NORMALLY) {
                        defaultResolution = DuplicateResolution.SKIP
                        selected = false
                    }
                }
                sameFile != null && sizesCompatible(sameFile.sizeBytes, item.sizeBytes) -> {
                    status = DuplicateStatus.SAME_FILE_DIFFERENT_CDN
                    dupOfId = sameFile.id
                    if (defaultResolution == DuplicateResolution.IMPORT_NORMALLY) {
                        defaultResolution = DuplicateResolution.SKIP
                        selected = false
                    }
                }
                !sameEpList.isNullOrEmpty() -> {
                    val myQ = qualityKey(item.media)
                    val exactQMatch = sameEpList.firstOrNull { qualityKey(it.media) == myQ }
                    if (exactQMatch != null) {
                        status = DuplicateStatus.EXACT_EPISODE_DUPLICATE
                        dupOfId = exactQMatch.id
                        if (defaultResolution == DuplicateResolution.IMPORT_NORMALLY) {
                            defaultResolution = DuplicateResolution.SKIP
                            selected = false
                        }
                    } else {
                        // Different quality or codec (e.g. 1080p AV1 vs 720p H.264) -> NOT a duplicate!
                        status = DuplicateStatus.DIFFERENT_QUALITY_VARIANT
                        dupOfId = sameEpList.first().id
                    }
                }
            }

            // 2. Check against existing Room Downloads queue (never auto-deletes existing records!)
            if (status == DuplicateStatus.UNIQUE) {
                val qMatch = queueByUrl[item.rawUrl]
                    ?: queueByNormName[normNameKey]
                    ?: queueByOrigName[normNameKey]
                    ?: epSig?.let { queueByEp[it] }?.takeIf {
                        sizesCompatible(it.sizeBytes, item.sizeBytes)
                    }
                if (qMatch != null) {
                    existingTaskId = qMatch.taskId
                    if (qMatch.isPausedOrFailed && qMatch.url != item.rawUrl) {
                        status = DuplicateStatus.REFRESHES_EXPIRED_TASK
                        if (defaultResolution == DuplicateResolution.IMPORT_NORMALLY) {
                            defaultResolution = DuplicateResolution.REFRESH_EXPIRED_LINK
                        }
                    } else {
                        status = DuplicateStatus.EXISTS_IN_QUEUE
                        if (defaultResolution == DuplicateResolution.IMPORT_NORMALLY) {
                            defaultResolution = DuplicateResolution.SKIP
                            selected = false
                        }
                    }
                }
            }

            seenByUrl.putIfAbsent(item.rawUrl, item)
            seenByFilename.putIfAbsent(normNameKey, item)
            if (epSig != null) {
                seenByEpisode.getOrPut(epSig) { mutableListOf() }.add(item)
            }

            item.copy(
                duplicateStatus = status,
                duplicateOfId = dupOfId,
                matchedExistingTaskId = existingTaskId,
                duplicateResolution = defaultResolution,
                selected = selected,
            )
        }
    }

    private fun sizesCompatible(a: Long?, b: Long?): Boolean {
        if (a == null || b == null || a <= 0L || b <= 0L) return true
        return a == b
    }
}
