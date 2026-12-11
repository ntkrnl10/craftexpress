package com.craftexpress.app.editing.pipeline

import android.graphics.Bitmap
import com.craftexpress.app.editing.color.DynamicRangeType
import com.craftexpress.app.editing.color.SourceColorSpace
import com.craftexpress.app.editing.color.WorkingColorSpace

/**
 * Immutable orientation-corrected working bitmap decoded from the original source.
 * Rendering passes read from [bitmap] without mutating it.
 */
data class WorkingImage(
    val bitmap: Bitmap,
    val sourceWidth: Int,
    val sourceHeight: Int,
    val sourceColorSpace: SourceColorSpace = SourceColorSpace.UNKNOWN,
    val workingColorSpace: WorkingColorSpace = WorkingColorSpace.SRGB,
    val isRawDng: Boolean = false,
    val dynamicRange: DynamicRangeType = DynamicRangeType.SDR_8BIT,
    val sourceGainmap: Any? = null,
)

enum class ImageProcessingError {
    SOURCE_UNREADABLE,
    UNSUPPORTED_FORMAT,
    DECODE_FAILED,
    OUT_OF_MEMORY,
}

sealed interface ImageLoadResult {
    data class Success(val image: WorkingImage) : ImageLoadResult
    data class Failure(
        val error: ImageProcessingError,
        val message: String? = null,
    ) : ImageLoadResult
}
