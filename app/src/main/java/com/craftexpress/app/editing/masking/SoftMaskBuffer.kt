package com.craftexpress.app.editing.masking

import android.graphics.Bitmap
import com.craftexpress.app.editing.geometry.GeometryAdjustments
import com.craftexpress.app.editing.geometry.GeometryMath
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Bounded-memory single-channel confidence mask (`0..255` unsigned bytes per pixel,
 * constrained to `<= 384 px` long edge so RAM stays `< 150 KB` on 4 GB devices).
 */
class SoftMaskBuffer(
    val width: Int,
    val height: Int,
    val alpha: ByteArray,
) {
    init {
        require(width > 0 && height > 0) { "Mask dimensions must be positive ($width x $height)" }
        require(alpha.size >= width * height) {
            "Mask byte buffer (${alpha.size}) smaller than $width x $height"
        }
    }

    fun alphaAt(x: Int, y: Int): Float {
        val cx = x.coerceIn(0, width - 1)
        val cy = y.coerceIn(0, height - 1)
        return (alpha[cy * width + cx].toInt() and 0xFF) / 255f
    }

    /**
     * Bilinearly samples the normalized mask value in `[0f, 1f]` at `[normX, normY]` in `[0f, 1f]²`.
     */
    fun sampleBilinear(normX: Float, normY: Float): Float {
        val maxX = width - 1
        val maxY = height - 1
        if (maxX == 0 && maxY == 0) {
            return (alpha[0].toInt() and 0xFF) / 255f
        }
        val fx = normX.coerceIn(0f, 1f) * maxX
        val fy = normY.coerceIn(0f, 1f) * maxY
        val x0 = floor(fx).toInt().coerceIn(0, maxX)
        val y0 = floor(fy).toInt().coerceIn(0, maxY)
        val x1 = (x0 + 1).coerceIn(0, maxX)
        val y1 = (y0 + 1).coerceIn(0, maxY)
        val tx = fx - x0
        val ty = fy - y0

        val v00 = (alpha[y0 * width + x0].toInt() and 0xFF)
        val v10 = (alpha[y0 * width + x1].toInt() and 0xFF)
        val v01 = (alpha[y1 * width + x0].toInt() and 0xFF)
        val v11 = (alpha[y1 * width + x1].toInt() and 0xFF)

        val top = v00 + (v10 - v00) * tx
        val bottom = v01 + (v11 - v01) * tx
        return ((top + (bottom - top) * ty) / 255f).coerceIn(0f, 1f)
    }

    fun coverage(threshold: Float = 0.5f): Float {
        val cut = (threshold.coerceIn(0f, 1f) * 255f).roundToInt()
        var foregroundCount = 0
        val total = width * height
        for (i in 0 until total) {
            if ((alpha[i].toInt() and 0xFF) >= cut) {
                foregroundCount++
            }
        }
        return foregroundCount.toFloat() / total.toFloat()
    }

    /**
     * Warps this source-space mask into post-[geometry] output space using inverse mapping so
     * full-resolution strip export aligns with crops, flips, rotations, and straighten without
     * allocating a full-resolution mask array.
     */
    fun transformWithGeometry(
        fullSourceWidth: Int,
        fullSourceHeight: Int,
        geometry: GeometryAdjustments,
        outputWidth: Int,
        outputHeight: Int,
    ): SoftMaskBuffer {
        val valid = geometry.validated()
        if (valid.isIdentity || fullSourceWidth <= 0 || fullSourceHeight <= 0 || outputWidth <= 0 || outputHeight <= 0) {
            return this
        }

        val scale = MAX_EDGE_PX.toFloat() / max(outputWidth, outputHeight).toFloat()
        val dstW = if (scale < 1f) (outputWidth * scale).roundToInt().coerceAtLeast(1) else outputWidth
        val dstH = if (scale < 1f) (outputHeight * scale).roundToInt().coerceAtLeast(1) else outputHeight
        val boundedW = dstW.coerceAtMost(MAX_EDGE_PX)
        val boundedH = dstH.coerceAtMost(MAX_EDGE_PX)

        val quarterTurns = valid.normalizedQuarterTurns
        val (baseW, baseH) = GeometryMath.baseDimensions(fullSourceWidth, fullSourceHeight, quarterTurns)
        val crop = GeometryMath.constrainCropToRotatedBounds(
            crop = valid.cropRect,
            baseWidth = baseW,
            baseHeight = baseH,
            straightenDegrees = valid.straightenDegrees,
        )
        val theta = valid.straightenDegrees * PI.toFloat() / 180f
        val cosT = cos(theta)
        val sinT = sin(theta)

        val warped = ByteArray(boundedW * boundedH)
        val maxDstX = (boundedW - 1).coerceAtLeast(1).toFloat()
        val maxDstY = (boundedH - 1).coerceAtLeast(1).toFloat()
        val srcWFloat = fullSourceWidth.toFloat()
        val srcHFloat = fullSourceHeight.toFloat()

        for (y in 0 until boundedH) {
            val ny = y.toFloat() / maxDstY
            val baseY = (crop.top + ny * crop.height - 0.5f) * baseH
            val rowOff = y * boundedW
            for (x in 0 until boundedW) {
                val nx = x.toFloat() / maxDstX
                val baseX = (crop.left + nx * crop.width - 0.5f) * baseW

                // 1. Inverse straighten
                val u = baseX * cosT + baseY * sinT
                val v = -baseX * sinT + baseY * cosT
                // 2. Inverse flip
                val uf = if (valid.flipHorizontal) -u else u
                val vf = if (valid.flipVertical) -v else v
                // 3. Inverse 90-deg CW rotation
                val sxCentered: Float
                val syCentered: Float
                when (quarterTurns) {
                    0 -> {
                        sxCentered = uf
                        syCentered = vf
                    }
                    1 -> {
                        sxCentered = vf
                        syCentered = -uf
                    }
                    2 -> {
                        sxCentered = -uf
                        syCentered = -vf
                    }
                    else -> {
                        sxCentered = -vf
                        syCentered = uf
                    }
                }
                val normSx = ((sxCentered + srcWFloat * 0.5f) / srcWFloat).coerceIn(0f, 1f)
                val normSy = ((syCentered + srcHFloat * 0.5f) / srcHFloat).coerceIn(0f, 1f)
                val sampled = sampleBilinear(normSx, normSy)
                warped[rowOff + x] = (sampled * 255f).roundToInt().coerceIn(0, 255).toByte()
            }
        }
        return SoftMaskBuffer(boundedW, boundedH, warped)
    }

    /**
     * Builds a compact red-rubylith preview bitmap highlighting the targeted mask region.
     */
    fun toRubylithOverlayBitmap(target: MaskTarget): Bitmap {
        val pixels = IntArray(width * height)
        val total = width * height
        for (i in 0 until total) {
            val raw = (alpha[i].toInt() and 0xFF) / 255f
            val weight = if (target == MaskTarget.BACKGROUND) 1f - raw else raw
            val overlayAlpha = (weight * 140f).roundToInt().coerceIn(0, 255)
            pixels[i] = (overlayAlpha shl 24) or (229 shl 16) or (57 shl 8) or 53
        }
        return Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is SoftMaskBuffer) return false
        return width == other.width && height == other.height && alpha.contentEquals(other.alpha)
    }

    override fun hashCode(): Int {
        var result = width
        result = 31 * result + height
        result = 31 * result + alpha.contentHashCode()
        return result
    }

    companion object {
        const val MAX_EDGE_PX: Int = 384

        fun createEmpty(width: Int, height: Int): SoftMaskBuffer {
            val w = width.coerceAtLeast(1)
            val h = height.coerceAtLeast(1)
            return SoftMaskBuffer(w, h, ByteArray(w * h))
        }

        fun computeBoundedDimensions(sourceWidth: Int, sourceHeight: Int, maxEdge: Int = MAX_EDGE_PX): Pair<Int, Int> {
            if (sourceWidth <= 0 || sourceHeight <= 0) return 1 to 1
            val currentMax = max(sourceWidth, sourceHeight)
            if (currentMax <= maxEdge) return sourceWidth to sourceHeight
            val scale = maxEdge.toFloat() / currentMax.toFloat()
            val w = min(maxEdge, (sourceWidth * scale).roundToInt().coerceAtLeast(1))
            val h = min(maxEdge, (sourceHeight * scale).roundToInt().coerceAtLeast(1))
            return w to h
        }
    }
}
