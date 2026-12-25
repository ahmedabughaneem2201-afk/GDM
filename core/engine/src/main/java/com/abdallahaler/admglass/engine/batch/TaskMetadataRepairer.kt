package com.abdallahaler.admglass.engine.batch

import java.util.Locale

/** Pure projection of an existing queue task passed into [TaskMetadataRepairer]. */
data class RepairableTaskInput(
    val taskId: Long,
    val url: String,
    val currentName: String,
    val currentOriginalName: String?,
    val currentDisplayName: String?,
    val currentGroupKey: String?,
    val currentGroupTitle: String?,
    val currentSeason: Int?,
    val currentEpisode: Int?,
    val currentRelativeSubPath: String?,
    val currentMimeType: String?,
    val currentFilenameOrigin: String?,
)

data class RepairedTaskMetadata(
    val taskId: Long,
    val changed: Boolean,
    val name: String,
    val originalName: String,
    val organizedName: String,
    val displayName: String,
    val filenameOrigin: FilenameOrigin,
    val relativeSubPath: String?,
    val groupKey: String?,
    val groupTitle: String?,
    val seasonNumber: Int?,
    val episodeNumber: Int?,
    val mediaCategory: String,
    val formatLabel: String?,
    val mimeType: String?,
    val reason: String,
)

/**
 * Safe Metadata & Filename Repair Engine for Previously Imported Downloads (Section 3):
 * - Extracts real filenames from stored URLs (including signed CDN `?filename=...` and optional server headers)
 *   without ever modifying URLs, losing progress, deleting partial files, or overriding user manual names.
 * - Rebuilds series/season grouping, relativeSubPath, originalName, organizedName, displayName, and filenameOrigin.
 */
object TaskMetadataRepairer {

    fun needsRepair(input: RepairableTaskInput): Boolean {
        if (input.currentFilenameOrigin == FilenameOrigin.USER_MANUAL.name &&
            !FilenameResolver.isBrokenOrFallbackSavedName(input.currentName)
        ) {
            return false
        }
        if (FilenameResolver.isBrokenOrFallbackSavedName(input.currentName)) {
            val resolved = FilenameResolver.resolve(rawUrl = input.url, mimeType = input.currentMimeType)
            return resolved.origin != FilenameOrigin.FALLBACK_GENERATED
        }
        // Also repair if episodic series metadata or original/organized fields are missing
        val parsed = MediaNameParser.parse(input.currentOriginalName ?: input.currentName)
        val missingGroup = parsed.isEpisodic && input.currentGroupKey.isNullOrBlank()
        val missingProvenance = input.currentOriginalName.isNullOrBlank() || input.currentFilenameOrigin.isNullOrBlank()
        return missingGroup || missingProvenance
    }

    fun computeRepair(
        input: RepairableTaskInput,
        contentDisposition: String? = null,
        finalRedirectedUrl: String? = null,
        serverMimeType: String? = null,
        existingNames: Set<String> = emptySet(),
        useOrganizedFilename: Boolean = false,
    ): RepairedTaskMetadata {
        val effectiveMime = serverMimeType ?: input.currentMimeType
        val isManual = input.currentFilenameOrigin == FilenameOrigin.USER_MANUAL.name &&
            !FilenameResolver.isBrokenOrFallbackSavedName(input.currentName)

        val resolved = FilenameResolver.resolve(
            rawUrl = input.url,
            finalRedirectedUrl = finalRedirectedUrl,
            contentDisposition = contentDisposition,
            mimeType = effectiveMime,
            userManualName = if (isManual) input.currentName else null,
        )

        val canImproveName = resolved.origin != FilenameOrigin.FALLBACK_GENERATED
        val baseFilename = if (canImproveName) {
            resolved.normalizedFilename
        } else {
            FilenameResolver.deduplicateRepeatedExtensions(input.currentName)
        }
        val parsed = MediaNameParser.parse(baseFilename)
        val organized = parsed.organizedFilename(baseFilename)
        val desiredFinal = when {
            isManual -> input.currentName
            useOrganizedFilename && parsed.isEpisodic -> organized
            else -> baseFilename
        }
        val otherNames = existingNames.filterNot { it.equals(input.currentName, ignoreCase = true) }.toSet()
        val uniqueFinal = com.abdallahaler.admglass.engine.FilenameSanitizer.nextAvailableName(desiredFinal, otherNames)

        val subPath = if (parsed.isEpisodic && parsed.title.isNotBlank()) {
            val segs = mutableListOf(SecureLinkPolicy.sanitizeFolderSegment(parsed.title, "Series"))
            parsed.season?.let { s ->
                segs += if (s == 0) "Specials" else "Season %02d".format(Locale.US, s)
            }
            SecureLinkPolicy.sanitizeRelativeSubPath(segs.joinToString("/"))
        } else {
            input.currentRelativeSubPath
        }

        val groupKey = parsed.normalizedSeriesKey.takeIf { parsed.isEpisodic && it.isNotBlank() } ?: input.currentGroupKey
        val groupTitle = parsed.title.takeIf { parsed.isEpisodic && it.isNotBlank() } ?: input.currentGroupTitle
        val seasonNum = parsed.season ?: input.currentSeason
        val episodeNum = parsed.episode ?: input.currentEpisode
        val fmtLabel = listOfNotNull(
            parsed.resolution,
            parsed.videoCodec,
            (parsed.container ?: resolved.extension)?.uppercase(Locale.US),
        ).joinToString(" · ").ifBlank { null }

        val finalMime = effectiveMime?.takeUnless { it == "application/octet-stream" }
            ?: extensionToMime(parsed.container ?: resolved.extension)
            ?: effectiveMime

        val changed = uniqueFinal != input.currentName ||
            resolved.originalFilename != input.currentOriginalName ||
            groupKey != input.currentGroupKey ||
            seasonNum != input.currentSeason ||
            episodeNum != input.currentEpisode ||
            subPath != input.currentRelativeSubPath ||
            resolved.origin.name != input.currentFilenameOrigin

        val reason = when {
            !changed -> "Metadata already accurate"
            FilenameResolver.isBrokenOrFallbackSavedName(input.currentName) && canImproveName ->
                "Recovered real filename from ${resolved.origin.name}"
            else -> "Updated series & filename provenance metadata"
        }

        return RepairedTaskMetadata(
            taskId = input.taskId,
            changed = changed,
            name = uniqueFinal,
            originalName = if (canImproveName) resolved.originalFilename else (input.currentOriginalName ?: input.currentName),
            organizedName = organized,
            displayName = baseFilename,
            filenameOrigin = if (canImproveName) resolved.origin else (
                runCatching { FilenameOrigin.valueOf(input.currentFilenameOrigin.orEmpty()) }.getOrDefault(FilenameOrigin.FALLBACK_GENERATED)
                ),
            relativeSubPath = subPath,
            groupKey = groupKey,
            groupTitle = groupTitle,
            seasonNumber = seasonNum,
            episodeNumber = episodeNum,
            mediaCategory = parsed.contentType.name,
            formatLabel = fmtLabel,
            mimeType = finalMime,
            reason = reason,
        )
    }

    private fun extensionToMime(ext: String?): String? = when (ext?.lowercase(Locale.US)) {
        "mkv" -> "video/x-matroska"
        "mp4" -> "video/mp4"
        "webm" -> "video/webm"
        "mov" -> "video/quicktime"
        "avi" -> "video/x-msvideo"
        "mp3" -> "audio/mpeg"
        "m4a" -> "audio/mp4"
        "flac" -> "audio/flac"
        "srt" -> "application/x-subrip"
        "vtt" -> "text/vtt"
        "pdf" -> "application/pdf"
        "zip" -> "application/zip"
        "apk" -> "application/vnd.android.package-archive"
        else -> null
    }
}
