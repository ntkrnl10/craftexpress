package com.craftexpress.app.editing.masking

import kotlin.math.exp
import kotlin.math.roundToInt

/**
 * Lightweight edge-aware joint-bilateral mask refiner operating strictly on bounded preview guides
 * (`<= 384 px` long edge) so coarse neural or saliency segmentation snaps cleanly onto luminance
 * edges (hair, silhouettes, shoulders) without blocky artifacts or 4 GB heap pressure.
 */
object MaskEdgeRefiner {

    fun refine(
        coarseMask: SoftMaskBuffer,
        guideArgb: IntArray,
        guideWidth: Int,
        guideHeight: Int,
        feather: Float,
    ): SoftMaskBuffer {
        if (guideWidth <= 2 || guideHeight <= 2 || guideArgb.size < guideWidth * guideHeight) {
            return coarseMask
        }

        val validFeather = (if (feather.isFinite()) feather else MaskingAdjustments.DEFAULT_FEATHER)
            .coerceIn(0f, 1f)
        val total = guideWidth * guideHeight

        // Project coarse probability onto guide dimensions first via bilinear sampling.
        val projected = FloatArray(total)
        val luma = FloatArray(total)
        val maxX = (guideWidth - 1).coerceAtLeast(1).toFloat()
        val maxY = (guideHeight - 1).coerceAtLeast(1).toFloat()
        for (y in 0 until guideHeight) {
            val ny = y / maxY
            val rowOff = y * guideWidth
            for (x in 0 until guideWidth) {
                val idx = rowOff + x
                val argb = guideArgb[idx]
                val r = ((argb ushr 16) and 0xFF) / 255f
                val g = ((argb ushr 8) and 0xFF) / 255f
                val b = (argb and 0xFF) / 255f
                luma[idx] = 0.299f * r + 0.587f * g + 0.114f * b
                projected[idx] = coarseMask.sampleBilinear(x / maxX, ny)
            }
        }

        val step = if (validFeather >= 0.45f) 2 else 1
        val radius = 1 + (validFeather * 2f).roundToInt().coerceIn(0, 2)
        val spatialSigma = 1.1f + validFeather * 1.4f
        val rangeSigma = 0.08f + validFeather * 0.10f
        val invTwoSpatialSq = 1f / (2f * spatialSigma * spatialSigma)
        val invTwoRangeSq = 1f / (2f * rangeSigma * rangeSigma)

        val outBytes = ByteArray(total)
        for (y in 0 until guideHeight) {
            val rowOff = y * guideWidth
            for (x in 0 until guideWidth) {
                val idx = rowOff + x
                val centerY = luma[idx]
                var sumW = 0f
                var sumAlpha = 0f

                var ky = -radius
                while (ky <= radius) {
                    val sy = (y + ky * step).coerceIn(0, guideHeight - 1)
                    val sRow = sy * guideWidth
                    val dy = (ky * step).toFloat()
                    var kx = -radius
                    while (kx <= radius) {
                        val sx = (x + kx * step).coerceIn(0, guideWidth - 1)
                        val sIdx = sRow + sx
                        val dx = (kx * step).toFloat()
                        val dl = luma[sIdx] - centerY
                        val spatialW = exp(-(dx * dx + dy * dy) * invTwoSpatialSq)
                        val rangeW = exp(-(dl * dl) * invTwoRangeSq)
                        val w = spatialW * rangeW
                        sumW += w
                        sumAlpha += projected[sIdx] * w
                        kx++
                    }
                    ky++
                }

                val refined = if (sumW > 1e-6f) (sumAlpha / sumW) else projected[idx]
                // Contrast-sharpen interior vs exterior slightly around 0.5 while honoring feather softness.
                val contrastGain = 1.15f + (1f - validFeather) * 0.65f
                val crisp = (0.5f + (refined - 0.5f) * contrastGain).coerceIn(0f, 1f)
                outBytes[idx] = (crisp * 255f).roundToInt().coerceIn(0, 255).toByte()
            }
        }
        return SoftMaskBuffer(guideWidth, guideHeight, outBytes)
    }
}
