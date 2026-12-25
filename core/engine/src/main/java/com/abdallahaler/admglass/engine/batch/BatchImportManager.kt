package com.abdallahaler.admglass.engine.batch

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicInteger

/**
 * Orchestrates Smart Batch Import parsing, duplicate annotation, bounded async preflight link inspection,
 * optional opt-in metadata lookup, and optional pre-download Range track inspection without ever blocking UI.
 */
class BatchImportManager(
    val linkInspector: LinkInspector = LinkInspector(maxConcurrent = 4),
    val metadataResolver: MetadataResolver = MetadataResolver(),
) {
    private val idSeq = AtomicInteger(1)

    /** Fast local CPU-only parse (handles 1000+ links in milliseconds on Dispatchers.Default, never starts downloads). */
    suspend fun parseBatch(
        rawInput: String,
        fileExtensionHint: String? = null,
        existingQueue: List<ExistingQueueRecord> = emptyList(),
        skipServerCheck: Boolean = false,
    ): Pair<LinkExtractionReport, List<BatchImportItem>> = withContext(Dispatchers.Default) {
        val report = LinkExtractor.extract(rawInput, fileExtensionHint)
        val initial = report.entries.map { entry ->
            val resolved = FilenameResolver.resolve(
                rawUrl = entry.rawUrl,
                importHint = entry.hintFilename,
                fallbackIndex = entry.index + 1,
            )
            val parsed = MediaNameParser.parse(
                filename = resolved.normalizedFilename,
                hintSeries = entry.hintSeries,
                hintSeason = entry.hintSeason,
                hintEpisode = entry.hintEpisode,
            )
            BatchImportItem(
                id = "bi_${idSeq.getAndIncrement()}",
                importIndex = entry.index,
                rawUrl = entry.rawUrl,
                resolvedFilename = resolved,
                media = parsed,
                preflightStatus = if (skipServerCheck) PreflightStatus.SKIPPED else PreflightStatus.PENDING,
                selected = true,
            )
        }
        report to DuplicateDetector.annotate(initial, existingQueue)
    }

    /**
     * Runs bounded async preflight inspection (`HEAD` -> `Range 0-1`) + optional pre-download MKV/MP4 track scan
     * on all selected/pending items, emitting incremental updates via [onItemUpdated] so UI stays smooth.
     */
    suspend fun analyzeItems(
        items: List<BatchImportItem>,
        existingQueue: List<ExistingQueueRecord>,
        inspectTracks: Boolean = false,
        onItemUpdated: (BatchImportItem) -> Unit,
    ): List<BatchImportItem> = coroutineScope {
        val updated = ArrayList<BatchImportItem>(items.size)
        // Only four inspectors may allocate buffers at once. Publish results on the caller context.
        for (window in items.chunked(4)) {
            val results = window.map { item ->
                async(Dispatchers.IO) {
                    if (item.preflightStatus == PreflightStatus.READY && item.sizeBytes != null) {
                        return@async item
                    }

                    try {
                        val res = linkInspector.inspect(item.rawUrl, confirmRange206 = true)
                        val upgradedFilename = if (res.contentDisposition != null || res.finalUrl != null || res.mimeType != null) {
                            FilenameResolver.resolve(
                                rawUrl = item.rawUrl,
                                finalRedirectedUrl = res.finalUrl,
                                contentDisposition = res.contentDisposition,
                                mimeType = res.mimeType,
                                importHint = item.resolvedFilename.originalFilename.takeIf { item.resolvedFilename.origin == FilenameOrigin.IMPORT_TEXT_HINT },
                                userManualName = item.userEditedName,
                                fallbackIndex = item.importIndex + 1,
                            )
                        } else item.resolvedFilename

                        val upgradedMedia = if (upgradedFilename.normalizedFilename != item.resolvedFilename.normalizedFilename) {
                            MediaNameParser.parse(
                                filename = upgradedFilename.normalizedFilename,
                                hintSeries = item.media.title.takeIf { item.resolvedFilename.origin == FilenameOrigin.USER_MANUAL },
                                hintSeason = item.media.season,
                                hintEpisode = item.media.episode,
                            )
                        } else item.media

                        val tracks = if (inspectTracks && res.status == PreflightStatus.READY && res.resumeCapability == ResumeCapability.CONFIRMED_206) {
                            MediaTrackInspector.inspectRemotePreDownload(
                                rawUrl = res.finalUrl ?: item.rawUrl,
                                containerHint = upgradedMedia.container ?: upgradedFilename.extension,
                                resumeCapability = res.resumeCapability,
                                inspector = linkInspector,
                            )
                        } else item.trackSummary

                        val done = item.copy(
                            finalUrl = res.finalUrl,
                            resolvedFilename = upgradedFilename,
                            media = upgradedMedia,
                            preflightStatus = res.status,
                            httpStatus = res.httpStatus,
                            sizeBytes = res.sizeBytes ?: item.sizeBytes,
                            mimeType = res.mimeType ?: item.mimeType,
                            contentDisposition = res.contentDisposition ?: item.contentDisposition,
                            etag = res.etag ?: item.etag,
                            lastModified = res.lastModified ?: item.lastModified,
                            resumeCapability = res.resumeCapability,
                            problemDetail = res.problemDetail,
                            trackSummary = tracks,
                            // Auto-unselect broken/HTML/expired links unless user re-enables or replaces them
                            selected = item.selected && res.status == PreflightStatus.READY,
                        )
                        done
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (t: Throwable) {
                        val failed = item.copy(
                            preflightStatus = PreflightStatus.NETWORK_ERROR,
                            problemDetail = SecureLinkPolicy.redactForLogs(t.message ?: "Inspection failed").take(140),
                        )
                        failed
                    }
                }
            }.awaitAll()
            updated.addAll(results)
            results.forEach(onItemUpdated)
        }

        withContext(Dispatchers.Default) { DuplicateDetector.annotate(updated, existingQueue) }
    }

    /** Optional opt-in Metadata lookup (sends ONLY clean series/movie title + year — NEVER URLs or tokens!). */
    suspend fun resolveGroupMetadata(
        groups: List<SeriesGroup>,
    ): Map<String, ExternalMetadataMatch> = coroutineScope {
        val pairs = groups.take(15).map { group ->
            async(Dispatchers.IO) {
                val sampleYear = group.seasons.firstNotNullOfOrNull { s -> s.episodes.firstNotNullOfOrNull { it.media.year } }
                val maxEp = group.seasons.flatMap { it.episodes }.mapNotNull { it.media.episode }.maxOrNull()
                val match = metadataResolver.resolveForGroup(
                    title = group.title,
                    contentType = group.contentType,
                    yearHint = sampleYear,
                    maxImportedEpisode = maxEp,
                )
                if (match != null) group.groupKey to match else null
            }
        }.awaitAll().filterNotNull()
        pairs.toMap()
    }
}
