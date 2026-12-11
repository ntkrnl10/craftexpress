package com.craftexpress.app.editing.pipeline

import androidx.compose.runtime.Immutable

/**
 * Normalized 256-bin RGB + Luminance histogram snapshot plus clipping flags.
 */
@Immutable
data class HistogramData(
    val red: FloatArray,
    val green: FloatArray,
    val blue: FloatArray,
    val luma: FloatArray,
    val hasShadowClipping: Boolean,
    val hasHighlightClipping: Boolean,
    val revision: Long = 0L,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is HistogramData) return false
        return revision == other.revision &&
            hasShadowClipping == other.hasShadowClipping &&
            hasHighlightClipping == other.hasHighlightClipping &&
            red.contentEquals(other.red) &&
            green.contentEquals(other.green) &&
            blue.contentEquals(other.blue) &&
            luma.contentEquals(other.luma)
    }

    override fun hashCode(): Int {
        var result = revision.hashCode()
        result = 31 * result + hasShadowClipping.hashCode()
        result = 31 * result + hasHighlightClipping.hashCode()
        result = 31 * result + red.contentHashCode()
        result = 31 * result + green.contentHashCode()
        result = 31 * result + blue.contentHashCode()
        result = 31 * result + luma.contentHashCode()
        return result
    }
}

/**
 * Zero-GC RGB & Luma histogram + clipping analyzer.
 *
 * Pre-allocates reusable 256-bin `IntArray` accumulators and writes normalized output
 * cleanly with zero per-pixel object allocations during 60 FPS preview updates.
 */
class HistogramAnalyzer {

    private val redBins = IntArray(BIN_COUNT)
    private val greenBins = IntArray(BIN_COUNT)
    private val blueBins = IntArray(BIN_COUNT)
    private val lumaBins = IntArray(BIN_COUNT)

    var analyzeCallCount: Int = 0
        private set

    fun analyzeArgbPixels(
        pixels: IntArray,
        width: Int,
        height: Int,
        stride: Int = 2,
        revision: Long = 0L,
    ): HistogramData {
        analyzeCallCount += 1
        redBins.fill(0)
        greenBins.fill(0)
        blueBins.fill(0)
        lumaBins.fill(0)

        val redOut = FloatArray(BIN_COUNT)
        val greenOut = FloatArray(BIN_COUNT)
        val blueOut = FloatArray(BIN_COUNT)
        val lumaOut = FloatArray(BIN_COUNT)

        if (width <= 0 || height <= 0 || pixels.size < width * height) {
            return HistogramData(
                red = redOut,
                green = greenOut,
                blue = blueOut,
                luma = lumaOut,
                hasShadowClipping = false,
                hasHighlightClipping = false,
                revision = revision,
            )
        }

        val step = stride.coerceAtLeast(1)
        var shadowClip = false
        var highlightClip = false

        var y = 0
        while (y < height) {
            val rowOffset = y * width
            var x = 0
            while (x < width) {
                val argb = pixels[rowOffset + x]
                val r = (argb ushr 16) and 0xFF
                val g = (argb ushr 8) and 0xFF
                val b = argb and 0xFF
                val luma = ((77 * r + 150 * g + 29 * b) ushr 8).coerceIn(0, 255)

                redBins[r] += 1
                greenBins[g] += 1
                blueBins[b] += 1
                lumaBins[luma] += 1

                if (!shadowClip && r <= SHADOW_CLIP_THRESHOLD && g <= SHADOW_CLIP_THRESHOLD && b <= SHADOW_CLIP_THRESHOLD) {
                    shadowClip = true
                }
                if (!highlightClip && r >= HIGHLIGHT_CLIP_THRESHOLD && g >= HIGHLIGHT_CLIP_THRESHOLD && b >= HIGHLIGHT_CLIP_THRESHOLD) {
                    highlightClip = true
                }
                x += step
            }
            y += step
        }

        // Normalize against interior bins (1..254) so clipped spikes at 0 or 255 don't flatten the curve;
        // fall back to full range if all samples sit in extreme shadow/highlight bins.
        var interiorPeak = 0
        for (i in 1 until 255) {
            if (redBins[i] > interiorPeak) interiorPeak = redBins[i]
            if (greenBins[i] > interiorPeak) interiorPeak = greenBins[i]
            if (blueBins[i] > interiorPeak) interiorPeak = blueBins[i]
            if (lumaBins[i] > interiorPeak) interiorPeak = lumaBins[i]
        }
        val peak = if (interiorPeak > 0) {
            interiorPeak
        } else {
            maxOf(
                redBins[0],
                greenBins[0],
                blueBins[0],
                lumaBins[0],
                redBins[255],
                greenBins[255],
                blueBins[255],
                lumaBins[255],
            )
        }

        if (peak > 0) {
            val invPeak = 1f / peak.toFloat()
            for (i in 0 until BIN_COUNT) {
                redOut[i] = (redBins[i] * invPeak).coerceIn(0f, 1f)
                greenOut[i] = (greenBins[i] * invPeak).coerceIn(0f, 1f)
                blueOut[i] = (blueBins[i] * invPeak).coerceIn(0f, 1f)
                lumaOut[i] = (lumaBins[i] * invPeak).coerceIn(0f, 1f)
            }
        }

        return HistogramData(
            red = redOut,
            green = greenOut,
            blue = blueOut,
            luma = lumaOut,
            hasShadowClipping = shadowClip,
            hasHighlightClipping = highlightClip,
            revision = revision,
        )
    }

    companion object {
        const val BIN_COUNT = 256
        const val SHADOW_CLIP_THRESHOLD = 2
        const val HIGHLIGHT_CLIP_THRESHOLD = 253
        const val SHADOW_OVERLAY_ARGB = 0xCC2979FF.toInt()
        const val HIGHLIGHT_OVERLAY_ARGB = 0xCCFF3B30.toInt()

        /**
         * Populates a pooled ARGB clipping mask buffer matching [srcPixels].
         * Purely for preview inspection; never baked into exports.
         */
        fun fillClippingOverlayPixels(
            srcPixels: IntArray,
            dstMaskPixels: IntArray,
            count: Int,
            showShadowClipping: Boolean,
            showHighlightClipping: Boolean,
        ) {
            val safeCount = minOf(count, srcPixels.size, dstMaskPixels.size)
            for (i in 0 until safeCount) {
                val argb = srcPixels[i]
                val r = (argb ushr 16) and 0xFF
                val g = (argb ushr 8) and 0xFF
                val b = argb and 0xFF
                dstMaskPixels[i] = when {
                    showHighlightClipping &&
                        r >= HIGHLIGHT_CLIP_THRESHOLD &&
                        g >= HIGHLIGHT_CLIP_THRESHOLD &&
                        b >= HIGHLIGHT_CLIP_THRESHOLD -> HIGHLIGHT_OVERLAY_ARGB
                    showShadowClipping &&
                        r <= SHADOW_CLIP_THRESHOLD &&
                        g <= SHADOW_CLIP_THRESHOLD &&
                        b <= SHADOW_CLIP_THRESHOLD -> SHADOW_OVERLAY_ARGB
                    else -> 0
                }
            }
        }
    }
}
