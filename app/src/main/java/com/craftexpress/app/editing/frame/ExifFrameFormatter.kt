package com.craftexpress.app.editing.frame

import androidx.compose.runtime.Immutable
import com.craftexpress.app.data.model.PhotoExifDetails
import java.util.Locale

@Immutable
data class ExifFrameCaption(
    val cameraTitle: String?,
    val specsLine: String?,
    val combinedLine: String,
)

/**
 * Formats EXIF camera & exposure tags cleanly for [PhotoFrameStyle] captions,
 * with graceful fallback when tags are missing.
 */
object ExifFrameFormatter {

    const val DEFAULT_FALLBACK_CAPTION = "CRAFTEXPRESS"

    private val INTEGER_APERTURE_REGEX = Regex("^f/(\\d+)$", RegexOption.IGNORE_CASE)

    fun format(details: PhotoExifDetails?): ExifFrameCaption {
        if (details == null) {
            return ExifFrameCaption(
                cameraTitle = null,
                specsLine = null,
                combinedLine = DEFAULT_FALLBACK_CAPTION,
            )
        }
        return formatFromFields(
            camera = details.camera,
            focalLength = details.focalLength,
            aperture = details.aperture,
            exposureTime = details.exposureTime,
            iso = details.iso,
            dateTaken = details.dateTaken,
        )
    }

    fun formatFromFields(
        camera: String?,
        focalLength: String?,
        aperture: String?,
        exposureTime: String?,
        iso: String?,
        dateTaken: String? = null,
    ): ExifFrameCaption {
        val cleanCamera = camera?.trim()?.takeIf { it.isNotEmpty() }?.uppercase(Locale.US)
        val formattedFocal = focalLength?.trim()?.replace(" mm", "mm", ignoreCase = true)
            ?.takeIf { it.isNotEmpty() }
        val formattedAperture = aperture?.trim()?.takeIf { it.isNotEmpty() }?.let { raw ->
            val match = INTEGER_APERTURE_REGEX.matchEntire(raw)
            if (match != null) "f/${match.groupValues[1]}.0" else raw.lowercase(Locale.US)
        }
        val formattedShutter = exposureTime?.trim()?.replace(" s", "s", ignoreCase = true)
            ?.takeIf { it.isNotEmpty() }
        val formattedIso = iso?.trim()?.uppercase(Locale.US)?.takeIf { it.isNotEmpty() }

        val specParts = listOfNotNull(
            formattedFocal,
            formattedAperture,
            formattedShutter,
            formattedIso,
        )
        val specsLine = specParts.takeIf { it.isNotEmpty() }?.joinToString("  ")

        val combined = when {
            cleanCamera != null && specsLine != null -> "$cleanCamera  |  $specsLine"
            cleanCamera != null -> cleanCamera
            specsLine != null -> specsLine
            !dateTaken.isNullOrBlank() -> dateTaken.trim()
            else -> DEFAULT_FALLBACK_CAPTION
        }
        return ExifFrameCaption(
            cameraTitle = cleanCamera,
            specsLine = specsLine,
            combinedLine = combined,
        )
    }
}
