package com.craftexpress.app.editing.masking

import com.craftexpress.app.editing.color.WorkingColorSpace
import com.craftexpress.app.editing.detail.DetailMath
import com.craftexpress.app.editing.pipeline.AdjustmentMath
import com.craftexpress.app.editing.pipeline.OutputQuantizer
import kotlin.math.exp
import kotlin.math.roundToInt

/**
 * Applies selective local tone/color and halo-free mask-weighted Gaussian background blur
 * using a compact [SoftMaskBuffer] and identical math across full-buffer preview and horizontal
 * strip export.
 */
object MaskingProcessor {

    private const val MAX_BLUR_RADIUS_PX: Int = 24

    fun computeBlurRadiusPx(
        blurAmount: Float,
        width: Int,
        height: Int,
    ): Int {
        val validBlur = if (blurAmount.isFinite()) blurAmount.coerceIn(0f, 100f) else 0f
        if (validBlur <= 0f || width <= 0 || height <= 0) return 0
        val resScale = DetailMath.computeResolutionScale(width, height)
        val rawRadius = (1.5f + (validBlur / 100f) * 14f) * resScale
        return rawRadius.roundToInt().coerceIn(1, MAX_BLUR_RADIUS_PX)
    }

    fun computeHaloRows(
        masking: MaskingAdjustments,
        width: Int,
        height: Int,
    ): Int {
        val valid = masking.validated()
        if (!valid.hasActiveEffect) return 0
        return computeBlurRadiusPx(valid.adjustments.blurAmount, width, height)
    }

    fun applyToArgbPixels(
        source: IntArray,
        destination: IntArray,
        width: Int,
        height: Int,
        masking: MaskingAdjustments,
        subjectMask: SoftMaskBuffer,
        workingColorSpace: WorkingColorSpace = WorkingColorSpace.SRGB,
    ) {
        if (width <= 0 || height <= 0) return
        val total = width * height
        require(source.size >= total && destination.size >= total) {
            "Buffers too small for $width x $height"
        }
        applyToRegion(
            sourcePixels = source,
            destinationPixels = destination,
            width = width,
            readRows = height,
            interiorStartRow = 0,
            interiorRows = height,
            globalStartRow = 0,
            fullImageHeight = height,
            masking = masking,
            subjectMask = subjectMask,
            workingColorSpace = workingColorSpace,
        )
    }

    /**
     * Evaluates local adjustments for rows `[interiorStartRow until interiorStartRow + interiorRows]`
     * inside [sourcePixels] (`width * readRows`), writing directly to `[0 until interiorRows * width]`
     * of [destinationPixels]. Safe for rolling horizontal strip export with zero horizontal seams.
     */
    fun applyToRegion(
        sourcePixels: IntArray,
        destinationPixels: IntArray,
        width: Int,
        readRows: Int,
        interiorStartRow: Int,
        interiorRows: Int,
        globalStartRow: Int,
        fullImageHeight: Int,
        masking: MaskingAdjustments,
        subjectMask: SoftMaskBuffer,
        workingColorSpace: WorkingColorSpace = WorkingColorSpace.SRGB,
    ) {
        if (width <= 0 || interiorRows <= 0 || readRows <= 0 || fullImageHeight <= 0) return
        val valid = masking.validated()
        if (!valid.hasActiveEffect) {
            for (r in 0 until interiorRows) {
                System.arraycopy(
                    sourcePixels,
                    (interiorStartRow + r) * width,
                    destinationPixels,
                    r * width,
                    width,
                )
            }
            return
        }

        val blurRadius = computeBlurRadiusPx(valid.adjustments.blurAmount, width, fullImageHeight)
        val hasToneColor = valid.adjustments.hasToneOrColorChanges
        val localCompiled = if (hasToneColor) {
            AdjustmentMath.compile(valid.adjustments.toEditAdjustments(), workingColorSpace)
        } else {
            null
        }
        val invertForBackground = valid.target == MaskTarget.BACKGROUND
        val maxX = (width - 1).coerceAtLeast(1).toFloat()
        val maxY = (fullImageHeight - 1).coerceAtLeast(1).toFloat()

        // Precompute target mask weights for all readRows (small slice) and separable halo-free blur
        // when blurAmount > 0. Normalized mask weighting excludes subject colors from background blur.
        val regionPixelCount = width * readRows
        val blurNormR: FloatArray
        val blurNormG: FloatArray
        val blurNormB: FloatArray
        val blurNormW: FloatArray
        val gaussWeights: FloatArray

        if (blurRadius > 0) {
            blurNormR = FloatArray(regionPixelCount)
            blurNormG = FloatArray(regionPixelCount)
            blurNormB = FloatArray(regionPixelCount)
            blurNormW = FloatArray(regionPixelCount)

            val sigma = (blurRadius * 0.52f).coerceAtLeast(0.65f)
            val invTwoSigmaSq = 1f / (2f * sigma * sigma)
            gaussWeights = FloatArray(blurRadius * 2 + 1) { k ->
                val d = k - blurRadius
                exp(-(d * d) * invTwoSigmaSq)
            }

            // Pass 1: horizontal mask-weighted accumulation over every row in readBuf
            val rowMask = FloatArray(width)
            val rowR = FloatArray(width)
            val rowG = FloatArray(width)
            val rowB = FloatArray(width)
            val srcFirstGlobalRow = globalStartRow - interiorStartRow

            for (ry in 0 until readRows) {
                val gY = (srcFirstGlobalRow + ry).coerceIn(0, fullImageHeight - 1)
                val ny = gY / maxY
                val rowOff = ry * width
                for (x in 0 until width) {
                    val argb = sourcePixels[rowOff + x]
                    val r = ((argb ushr 16) and 0xFF) / 255f
                    val g = ((argb ushr 8) and 0xFF) / 255f
                    val b = (argb and 0xFF) / 255f
                    rowR[x] = r
                    rowG[x] = g
                    rowB[x] = b
                    val rawM = subjectMask.sampleBilinear(x / maxX, ny)
                    val targetM = if (invertForBackground) 1f - rawM else rawM
                    val luma = workingColorSpace.lumaR * r +
                        workingColorSpace.lumaG * g +
                        workingColorSpace.lumaB * b
                    rowMask[x] = (targetM * valid.luminanceRange.evaluate(luma)).coerceIn(0f, 1f)
                }

                for (x in 0 until width) {
                    var sumW = 0f
                    var sumR = 0f
                    var sumG = 0f
                    var sumB = 0f
                    for (dx in -blurRadius..blurRadius) {
                        val sx = (x + dx).coerceIn(0, width - 1)
                        val w = gaussWeights[dx + blurRadius] * rowMask[sx]
                        if (w > 0f) {
                            sumW += w
                            sumR += rowR[sx] * w
                            sumG += rowG[sx] * w
                            sumB += rowB[sx] * w
                        }
                    }
                    val idx = rowOff + x
                    blurNormW[idx] = sumW
                    blurNormR[idx] = sumR
                    blurNormG[idx] = sumG
                    blurNormB[idx] = sumB
                }
            }
        } else {
            blurNormR = EMPTY_FLOAT
            blurNormG = EMPTY_FLOAT
            blurNormB = EMPTY_FLOAT
            blurNormW = EMPTY_FLOAT
            gaussWeights = EMPTY_FLOAT
        }

        val scratchRgb = FloatArray(3)
        val scratchWeights = FloatArray(3)
        val blurBlendStrength = if (blurRadius > 0) {
            (valid.adjustments.blurAmount / 12f).coerceIn(0.08f, 1f)
        } else {
            0f
        }

        // Pass 2: vertical normalized blur completion + selective tonal/color blend for interior rows
        for (row in 0 until interiorRows) {
            val readY = interiorStartRow + row
            val globalY = (globalStartRow + row).coerceIn(0, fullImageHeight - 1)
            val ny = globalY / maxY
            val srcRowOff = readY * width
            val dstRowOff = row * width

            for (x in 0 until width) {
                val argb = sourcePixels[srcRowOff + x]
                val alphaMask = argb and 0xFF000000.toInt()
                val origR = ((argb ushr 16) and 0xFF) / 255f
                val origG = ((argb ushr 8) and 0xFF) / 255f
                val origB = (argb and 0xFF) / 255f

                val rawMask = subjectMask.sampleBilinear(x / maxX, ny)
                val targetMask = if (invertForBackground) 1f - rawMask else rawMask
                val yLuma = workingColorSpace.lumaR * origR +
                    workingColorSpace.lumaG * origG +
                    workingColorSpace.lumaB * origB
                val weight = (targetMask * valid.luminanceRange.evaluate(yLuma)).coerceIn(0f, 1f)

                if (weight <= 1e-4f) {
                    destinationPixels[dstRowOff + x] = argb
                    continue
                }

                var workR = origR
                var workG = origG
                var workB = origB

                if (blurRadius > 0) {
                    var sumW = 0f
                    var sumR = 0f
                    var sumG = 0f
                    var sumB = 0f
                    for (dy in -blurRadius..blurRadius) {
                        val sy = (readY + dy).coerceIn(0, readRows - 1)
                        val gWeight = gaussWeights[dy + blurRadius]
                        val idx = sy * width + x
                        sumW += blurNormW[idx] * gWeight
                        sumR += blurNormR[idx] * gWeight
                        sumG += blurNormG[idx] * gWeight
                        sumB += blurNormB[idx] * gWeight
                    }
                    if (sumW > 1e-4f) {
                        val bR = (sumR / sumW).coerceIn(0f, 1f)
                        val bG = (sumG / sumW).coerceIn(0f, 1f)
                        val bB = (sumB / sumW).coerceIn(0f, 1f)
                        val bw = (weight * blurBlendStrength).coerceIn(0f, 1f)
                        workR = origR + (bR - origR) * bw
                        workG = origG + (bG - origG) * bw
                        workB = origB + (bB - origB) * bw
                    }
                }

                if (localCompiled != null && !localCompiled.isIdentity) {
                    AdjustmentMath.processRgb(
                        srgbR = workR,
                        srgbG = workG,
                        srgbB = workB,
                        compiled = localCompiled,
                        outRgb = scratchRgb,
                        scratchWeights = scratchWeights,
                    )
                    workR += (scratchRgb[0] - workR) * weight
                    workG += (scratchRgb[1] - workG) * weight
                    workB += (scratchRgb[2] - workB) * weight
                }

                val outR = OutputQuantizer.quantizeChannel(workR, 0f)
                val outG = OutputQuantizer.quantizeChannel(workG, 0f)
                val outB = OutputQuantizer.quantizeChannel(workB, 0f)
                destinationPixels[dstRowOff + x] = alphaMask or (outR shl 16) or (outG shl 8) or outB
            }
        }
    }

    private val EMPTY_FLOAT = FloatArray(0)
}
