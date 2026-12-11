package com.craftexpress.app.editing.ai

import android.graphics.Bitmap
import androidx.core.graphics.scale
import com.craftexpress.app.editing.color.AndroidColorSpaceBridge
import com.craftexpress.app.editing.masking.MaskEdgeRefiner
import com.craftexpress.app.editing.masking.MaskingAdjustments
import com.craftexpress.app.editing.masking.SoftMaskBuffer
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Hardware accelerator actually backing [SubjectMaskEngine] inference on this device.
 */
enum class InferenceAccelerator(val label: String) {
    NPU_NNAPI("NPU (NNAPI)"),
    GPU("GPU Delegate"),
    CPU_XNNPACK("CPU (XNNPACK)"),
    CPU_SALIENCY_FALLBACK("CPU Saliency"),
}

/**
 * Bounded subject confidence matte along with the accelerator that produced it.
 */
data class SubjectMaskResult(
    val mask: SoftMaskBuffer,
    val accelerator: InferenceAccelerator,
    val subjectCoverage: Float,
)

/**
 * Strictly offline, non-generative on-device subject segmentation interface.
 */
interface SubjectMaskEngine {
    suspend fun computeSubjectMask(bitmap: Bitmap): SubjectMaskResult

    fun computeSubjectMaskFromPixels(
        pixels: IntArray,
        width: Int,
        height: Int,
    ): SubjectMaskResult

    fun release()
}

/**
 * Deterministic, dependency-free CPU saliency engine used in pure JVM tests and as a guaranteed
 * safe fallback when native ML delegate initialization or asset loading is unavailable.
 */
class SaliencySubjectMaskEngine : SubjectMaskEngine {

    override suspend fun computeSubjectMask(bitmap: Bitmap): SubjectMaskResult {
        val (scaledW, scaledH) = SoftMaskBuffer.computeBoundedDimensions(
            bitmap.width,
            bitmap.height,
            maxEdge = GUIDE_MAX_EDGE_PX,
        )
        val guideBitmap = if (bitmap.width == scaledW && bitmap.height == scaledH) {
            bitmap
        } else {
            bitmap.scale(scaledW, scaledH)
        }
        val pixels = IntArray(scaledW * scaledH)
        try {
            AndroidColorSpaceBridge.withNativePixelAccess(guideBitmap) {
                guideBitmap.getPixels(pixels, 0, scaledW, 0, 0, scaledW, scaledH)
            }
        } finally {
            if (guideBitmap !== bitmap && !guideBitmap.isRecycled) {
                guideBitmap.recycle()
            }
        }
        return computeSubjectMaskFromPixels(pixels, scaledW, scaledH)
    }

    override fun computeSubjectMaskFromPixels(
        pixels: IntArray,
        width: Int,
        height: Int,
    ): SubjectMaskResult {
        if (width <= 0 || height <= 0 || pixels.size < width * height) {
            return SubjectMaskResult(
                mask = SoftMaskBuffer(1, 1, byteArrayOf(0)),
                accelerator = InferenceAccelerator.CPU_SALIENCY_FALLBACK,
                subjectCoverage = 0f,
            )
        }

        // Compute average border color so center objects contrasting with border stand out cleanly.
        var borderR = 0f
        var borderG = 0f
        var borderB = 0f
        var borderCount = 0
        for (x in 0 until width) {
            val top = pixels[x]
            val bottom = pixels[(height - 1) * width + x]
            borderR += ((top ushr 16) and 0xFF) + ((bottom ushr 16) and 0xFF)
            borderG += ((top ushr 8) and 0xFF) + ((bottom ushr 8) and 0xFF)
            borderB += (top and 0xFF) + (bottom and 0xFF)
            borderCount += 2
        }
        for (y in 0 until height) {
            val left = pixels[y * width]
            val right = pixels[y * width + (width - 1)]
            borderR += ((left ushr 16) and 0xFF) + ((right ushr 16) and 0xFF)
            borderG += ((left ushr 8) and 0xFF) + ((right ushr 8) and 0xFF)
            borderB += (left and 0xFF) + (right and 0xFF)
            borderCount += 2
        }
        val invBorder = 1f / (borderCount.coerceAtLeast(1) * 255f)
        borderR *= invBorder
        borderG *= invBorder
        borderB *= invBorder

        val total = width * height
        val rawScores = FloatArray(total)
        val maxX = (width - 1).coerceAtLeast(1).toFloat()
        val maxY = (height - 1).coerceAtLeast(1).toFloat()
        var minScore = Float.POSITIVE_INFINITY
        var maxScore = Float.NEGATIVE_INFINITY

        for (y in 0 until height) {
            val ny = (y / maxY) * 2f - 1f
            val yM1 = (y - 1).coerceIn(0, height - 1)
            val yP1 = (y + 1).coerceIn(0, height - 1)
            val rowOff = y * width
            for (x in 0 until width) {
                val nx = (x / maxX) * 2f - 1f
                val idx = rowOff + x
                val argb = pixels[idx]
                val r = ((argb ushr 16) and 0xFF) / 255f
                val g = ((argb ushr 8) and 0xFF) / 255f
                val b = (argb and 0xFF) / 255f

                val distSq = nx * nx * 0.9f + ny * ny * 0.7f
                val centerPrior = exp(-distSq * 1.45f)

                val dr = r - borderR
                val dg = g - borderG
                val db = b - borderB
                val colorContrast = sqrt(dr * dr + dg * dg + db * db).coerceAtMost(1f)

                val xM1 = (x - 1).coerceIn(0, width - 1)
                val xP1 = (x + 1).coerceIn(0, width - 1)
                val lumaL = luma(pixels[rowOff + xM1])
                val lumaR = luma(pixels[rowOff + xP1])
                val lumaT = luma(pixels[yM1 * width + x])
                val lumaB = luma(pixels[yP1 * width + x])
                val edgeEnergy = (abs(lumaR - lumaL) + abs(lumaB - lumaT)).coerceAtMost(1f)

                val score = colorContrast * 0.55f + centerPrior * 0.35f + edgeEnergy * 0.25f
                rawScores[idx] = score
                if (score < minScore) minScore = score
                if (score > maxScore) maxScore = score
            }
        }

        val span = (maxScore - minScore).coerceAtLeast(1e-4f)
        val coarseBytes = ByteArray(total)
        for (i in 0 until total) {
            val norm = ((rawScores[i] - minScore) / span).coerceIn(0f, 1f)
            // Soft threshold around 0.48
            val prob = ((norm - 0.36f) / 0.32f).coerceIn(0f, 1f)
            coarseBytes[i] = (prob * 255f).roundToInt().coerceIn(0, 255).toByte()
        }

        val coarse = SoftMaskBuffer(width, height, coarseBytes)
        val refined = MaskEdgeRefiner.refine(
            coarseMask = coarse,
            guideArgb = pixels,
            guideWidth = width,
            guideHeight = height,
            feather = MaskingAdjustments.DEFAULT_FEATHER,
        )
        return SubjectMaskResult(
            mask = refined,
            accelerator = InferenceAccelerator.CPU_SALIENCY_FALLBACK,
            subjectCoverage = refined.coverage(),
        )
    }

    override fun release() {
        // Stateless fallback holds no native memory.
    }

    private fun luma(argb: Int): Float {
        val r = ((argb ushr 16) and 0xFF) / 255f
        val g = ((argb ushr 8) and 0xFF) / 255f
        val b = (argb and 0xFF) / 255f
        return 0.299f * r + 0.587f * g + 0.114f * b
    }

    private companion object {
        const val GUIDE_MAX_EDGE_PX = 256
    }
}
