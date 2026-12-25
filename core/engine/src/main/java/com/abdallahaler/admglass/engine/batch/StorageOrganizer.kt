package com.abdallahaler.admglass.engine.batch

import com.abdallahaler.admglass.engine.FilenameSanitizer
import java.util.Locale

data class PlannedStorageTarget(
    /** Relative folder path under Downloads/ADM Glass (or user SAF tree), e.g. `Fog Hill of Five Elements/Season 01`. */
    val relativeSubPath: String?,
    /** Final sanitized filename with collision protection, e.g. `Fog Hill of Five Elements - S01E01.mkv`. */
    val finalFilename: String,
    /** Original filename kept in DB for provenance. */
    val originalFilename: String,
) {
    val displayPath: String
        get() = if (relativeSubPath.isNullOrBlank()) finalFilename else "$relativeSubPath/$finalFilename"
}

/**
 * Smart Storage Organizer (Section 10):
 * Computes safe, collision-free folder and filename targets:
 *   Downloads/ADM Glass/<Series Title>/Season 01/<Series Title> - S01E01.mkv
 * Protects against path traversal (`..`, `/`, `\`) and repeated extensions (`.mkv.mkv`).
 */
object StorageOrganizer {

    fun plan(
        item: BatchImportItem,
        config: StorageOrganizationConfig,
        existingNames: Set<String> = emptySet(),
        metadataTitle: String? = null,
    ): PlannedStorageTarget {
        val ext = item.media.container ?: item.resolvedFilename.extension
        val effectiveTitle = metadataTitle?.takeIf { it.isNotBlank() } ?: item.media.title

        val subSegments = mutableListOf<String>()
        if(config.folder.isNotBlank()){
            subSegments += SecureLinkPolicy.sanitizeFolderSegment(config.folder)
        } else if (item.media.isEpisodic || item.media.contentType in setOf(MediaContentType.SERIES, MediaContentType.ANIME, MediaContentType.DONGHUA)) {
            if (config.createSeriesFolder && effectiveTitle.isNotBlank()) {
                subSegments += SecureLinkPolicy.sanitizeFolderSegment(effectiveTitle, "Series")
            }
            if (config.createSeasonFolder && item.media.season != null) {
                val seasonDir = if (item.media.season == 0) {
                    "Specials"
                } else {
                    "Season %02d".format(Locale.US, item.media.season)
                }
                subSegments += seasonDir
            }
        }
        val subPath = SecureLinkPolicy.sanitizeRelativeSubPath(subSegments.joinToString("/"))

        val rawDesired = when {
            !item.userEditedName.isNullOrBlank() -> item.userEditedName.trim()
            config.useOrganizedFilename -> {
                val effectiveMedia = if (metadataTitle != null) item.media.copy(title = metadataTitle) else item.media
                effectiveMedia.organizedFilename(item.resolvedFilename.normalizedFilename)
            }
            else -> item.resolvedFilename.normalizedFilename
        }
        val deduped = FilenameResolver.deduplicateRepeatedExtensions(rawDesired)
        val sanitized = FilenameSanitizer.sanitize(deduped, ext)
        val unique = FilenameSanitizer.nextAvailableName(sanitized, existingNames)

        return PlannedStorageTarget(
            relativeSubPath = subPath,
            finalFilename = unique,
            originalFilename = item.resolvedFilename.originalFilename,
        )
    }

    /** Checks whether free storage meets the required batch total with a safe 100 MiB headroom margin. */
    fun hasEnoughSpace(availableBytes: Long, requiredBytes: Long, headroomBytes: Long = 100L * 1024L * 1024L): Boolean {
        if (availableBytes <= 0L || requiredBytes <= 0L) return true
        return availableBytes >= (requiredBytes + headroomBytes)
    }
}
