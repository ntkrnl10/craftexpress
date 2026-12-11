package com.craftexpress.app.editing.export

sealed interface ExportResolution {
    data object Original : ExportResolution
    data class Custom(val width: Int, val height: Int) : ExportResolution
}

data class ExportSettings(
    val format: ExportFormat = ExportFormat.JPEG,
    val quality: Int = DEFAULT_QUALITY,
    val resolution: ExportResolution = ExportResolution.Original,
    val colorSpace: ExportColorSpace = ExportColorSpace.PRESERVE_SOURCE,
    val includeMetadata: Boolean = true,
    val includeLocationMetadata: Boolean = false,
    val dynamicRange: ExportDynamicRange = ExportDynamicRange.SDR_8BIT,
    val createExternalResultUri: Boolean = false,
) {
    fun validated(): ExportSettings {
        val clampedQuality = quality.coerceIn(MIN_QUALITY, MAX_QUALITY)
        val normalizedResolution = when (val res = resolution) {
            ExportResolution.Original -> ExportResolution.Original
            is ExportResolution.Custom -> ExportResolution.Custom(
                width = res.width.coerceIn(
                    ExportDimensionCalculator.MIN_DIMENSION_PX,
                    ExportDimensionCalculator.MAX_DIMENSION_PX,
                ),
                height = res.height.coerceIn(
                    ExportDimensionCalculator.MIN_DIMENSION_PX,
                    ExportDimensionCalculator.MAX_DIMENSION_PX,
                ),
            )
        }
        val effectiveDynamicRange = if (format == ExportFormat.DNG) {
            ExportDynamicRange.SDR_8BIT
        } else {
            dynamicRange
        }
        val effectiveFormat = if (effectiveDynamicRange == ExportDynamicRange.ULTRA_HDR) {
            ExportFormat.JPEG
        } else {
            format
        }
        return copy(
            format = effectiveFormat,
            dynamicRange = effectiveDynamicRange,
            quality = clampedQuality,
            resolution = normalizedResolution,
            includeLocationMetadata = includeMetadata && includeLocationMetadata,
        )
    }

    companion object {
        const val MIN_QUALITY = 1
        const val MAX_QUALITY = 100
        const val DEFAULT_QUALITY = 92
    }
}
