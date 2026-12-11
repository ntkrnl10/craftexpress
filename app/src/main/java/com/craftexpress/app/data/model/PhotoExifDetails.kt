package com.craftexpress.app.data.model

import androidx.compose.runtime.Immutable
import com.craftexpress.app.editing.color.DynamicRangeType
import com.craftexpress.app.editing.color.SourceColorSpace

@Immutable
data class PhotoExifDetails(
    val displayName: String,
    val dimensions: String?,
    val fileSize: String?,
    val mimeType: String?,
    val dateTaken: String?,
    val camera: String?,
    val focalLength: String?,
    val aperture: String?,
    val exposureTime: String?,
    val iso: String?,
    val colorSpace: String? = null,
    val sourceColorSpace: SourceColorSpace = SourceColorSpace.UNKNOWN,
    val focalLengthMm: Double? = null,
    val focalLength35mm: Int? = null,
    val lensModel: String? = null,
    val dynamicRange: DynamicRangeType = DynamicRangeType.SDR_8BIT,
    val isRawDng: Boolean = false,
) {
    /**
     * Compact single-line summary for the detail view caption bar.
     */
    fun toCompactSummary(): String? {
        val exposureSummary = listOfNotNull(focalLength, aperture, exposureTime, iso)
        if (exposureSummary.isNotEmpty()) {
            return exposureSummary.joinToString(" · ")
        }
        return listOfNotNull(camera, dimensions).takeIf { it.isNotEmpty() }?.joinToString(" · ")
    }
}
