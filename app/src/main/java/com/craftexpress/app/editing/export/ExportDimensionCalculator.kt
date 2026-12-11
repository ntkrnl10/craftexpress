package com.craftexpress.app.editing.export

import kotlin.math.max
import kotlin.math.roundToInt

object ExportDimensionCalculator {

    const val MIN_DIMENSION_PX = 64
    const val MAX_DIMENSION_PX = 16_384

    fun resolveOutputDimensions(
        sourceWidth: Int,
        sourceHeight: Int,
        resolution: ExportResolution,
    ): Pair<Int, Int> {
        require(sourceWidth > 0 && sourceHeight > 0) {
            "Source dimensions must be positive ($sourceWidth x $sourceHeight)"
        }
        return when (resolution) {
            ExportResolution.Original -> sourceWidth to sourceHeight
            is ExportResolution.Custom ->
                resolution.width.coerceIn(MIN_DIMENSION_PX, MAX_DIMENSION_PX) to
                    resolution.height.coerceIn(MIN_DIMENSION_PX, MAX_DIMENSION_PX)
        }
    }

    fun scaleForLongEdge(
        sourceWidth: Int,
        sourceHeight: Int,
        longEdgePx: Int,
    ): Pair<Int, Int> {
        require(sourceWidth > 0 && sourceHeight > 0) {
            "Source dimensions must be positive"
        }
        val clampedEdge = longEdgePx.coerceIn(MIN_DIMENSION_PX, MAX_DIMENSION_PX)
        val currentLongEdge = max(sourceWidth, sourceHeight)
        if (clampedEdge >= currentLongEdge) {
            return sourceWidth to sourceHeight
        }
        val scale = clampedEdge.toDouble() / currentLongEdge.toDouble()
        val targetW = (sourceWidth * scale).roundToInt().coerceIn(MIN_DIMENSION_PX, MAX_DIMENSION_PX)
        val targetH = (sourceHeight * scale).roundToInt().coerceIn(MIN_DIMENSION_PX, MAX_DIMENSION_PX)
        return targetW to targetH
    }

    fun heightForWidth(
        sourceWidth: Int,
        sourceHeight: Int,
        targetWidth: Int,
    ): Int {
        require(sourceWidth > 0 && sourceHeight > 0) {
            "Source dimensions must be positive"
        }
        val clampedW = targetWidth.coerceIn(MIN_DIMENSION_PX, MAX_DIMENSION_PX)
        val ratio = sourceHeight.toDouble() / sourceWidth.toDouble()
        return (clampedW * ratio).roundToInt().coerceIn(MIN_DIMENSION_PX, MAX_DIMENSION_PX)
    }

    fun widthForHeight(
        sourceWidth: Int,
        sourceHeight: Int,
        targetHeight: Int,
    ): Int {
        require(sourceWidth > 0 && sourceHeight > 0) {
            "Source dimensions must be positive"
        }
        val clampedH = targetHeight.coerceIn(MIN_DIMENSION_PX, MAX_DIMENSION_PX)
        val ratio = sourceWidth.toDouble() / sourceHeight.toDouble()
        return (clampedH * ratio).roundToInt().coerceIn(MIN_DIMENSION_PX, MAX_DIMENSION_PX)
    }
}
