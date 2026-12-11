package com.craftexpress.app.editing.depth

import android.graphics.Bitmap
import com.craftexpress.app.editing.geometry.GeometryAdjustments
import com.craftexpress.app.editing.geometry.GeometryMath
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Bounded-memory normalized monocular depth map (`0f` = farthest background, `1f` = nearest
 * foreground) constrained to `<= 256 px` long edge for 4 GB RAM safety.
 */
class DepthMapBuffer(
    val width: Int,
    val height: Int,
    val depth: FloatArray,
) {
    init {
        require(width > 0 && height > 0) { "Depth dimensions must be positive ($width x $height)" }
        require(depth.size >= width * height) {
            "Depth buffer (${depth.size}) smaller than $width x $height"
        }
    }

    fun depthAt(x: Int, y: Int): Float {
        val cx = x.coerceIn(0, width - 1)
        val cy = y.coerceIn(0, height - 1)
        return depth[cy * width + cx].coerceIn(0f, 1f)
    }

    fun sampleBilinear(normX: Float, normY: Float): Float {
        val maxX = width - 1
        val maxY = height - 1
        if (maxX == 0 && maxY == 0) {
            return depth[0].coerceIn(0f, 1f)
        }
        val fx = normX.coerceIn(0f, 1f) * maxX
        val fy = normY.coerceIn(0f, 1f) * maxY
        val x0 = floor(fx).toInt().coerceIn(0, maxX)
        val y0 = floor(fy).toInt().coerceIn(0, maxY)
        val x1 = (x0 + 1).coerceIn(0, maxX)
        val y1 = (y0 + 1).coerceIn(0, maxY)
        val tx = fx - x0
        val ty = fy - y0

        val v00 = depth[y0 * width + x0]
        val v10 = depth[y0 * width + x1]
        val v01 = depth[y1 * width + x0]
        val v11 = depth[y1 * width + x1]

        val top = v00 + (v10 - v00) * tx
        val bottom = v01 + (v11 - v01) * tx
        return (top + (bottom - top) * ty).coerceIn(0f, 1f)
    }

    /**
     * Lightweight joint-bilateral luminance-guided refinement snapping coarse depth boundaries
     * onto luminance edges without halos.
     */
    fun refineWithGuide(
        guideArgb: IntArray,
        guideWidth: Int,
        guideHeight: Int,
    ): DepthMapBuffer {
        if (guideWidth <= 2 || guideHeight <= 2 || guideArgb.size < guideWidth * guideHeight) {
            return this
        }
        val total = guideWidth * guideHeight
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
                projected[idx] = sampleBilinear(x / maxX, ny)
            }
        }

        val radius = 2
        val spatialSigma = 1.6f
        val rangeSigma = 0.08f
        val invTwoSpatialSq = 1f / (2f * spatialSigma * spatialSigma)
        val invTwoRangeSq = 1f / (2f * rangeSigma * rangeSigma)

        val refined = FloatArray(total)
        for (y in 0 until guideHeight) {
            val rowOff = y * guideWidth
            for (x in 0 until guideWidth) {
                val idx = rowOff + x
                val centerY = luma[idx]
                var sumW = 0f
                var sumD = 0f

                for (ky in -radius..radius) {
                    val sy = (y + ky).coerceIn(0, guideHeight - 1)
                    val sRow = sy * guideWidth
                    val dy = ky.toFloat()
                    for (kx in -radius..radius) {
                        val sx = (x + kx).coerceIn(0, guideWidth - 1)
                        val sIdx = sRow + sx
                        val dx = kx.toFloat()
                        val dl = luma[sIdx] - centerY
                        val w = exp(-(dx * dx + dy * dy) * invTwoSpatialSq - (dl * dl) * invTwoRangeSq)
                        sumW += w
                        sumD += projected[sIdx] * w
                    }
                }
                refined[idx] = (if (sumW > 1e-6f) sumD / sumW else projected[idx]).coerceIn(0f, 1f)
            }
        }
        return DepthMapBuffer(guideWidth, guideHeight, refined)
    }

    /**
     * Inverse-maps this source-space depth map into post-[geometry] output coordinates so
     * full-resolution exports align cleanly with crop, rotate, flip, and straighten.
     */
    fun transformWithGeometry(
        fullSourceWidth: Int,
        fullSourceHeight: Int,
        geometry: GeometryAdjustments,
        outputWidth: Int,
        outputHeight: Int,
    ): DepthMapBuffer {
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

        val warped = FloatArray(boundedW * boundedH)
        val maxDstX = (boundedW - 1).coerceAtLeast(1).toFloat()
        val maxDstY = (boundedH - 1).coerceAtLeast(1).toFloat()
        val srcWf = fullSourceWidth.toFloat()
        val srcHf = fullSourceHeight.toFloat()

        for (y in 0 until boundedH) {
            val ny = y.toFloat() / maxDstY
            val baseY = (crop.top + ny * crop.height - 0.5f) * baseH
            val rowOff = y * boundedW
            for (x in 0 until boundedW) {
                val nx = x.toFloat() / maxDstX
                val baseX = (crop.left + nx * crop.width - 0.5f) * baseW

                val u = baseX * cosT + baseY * sinT
                val v = -baseX * sinT + baseY * cosT
                val uf = if (valid.flipHorizontal) -u else u
                val vf = if (valid.flipVertical) -v else v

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
                val normSx = ((sxCentered + srcWf * 0.5f) / srcWf).coerceIn(0f, 1f)
                val normSy = ((syCentered + srcHf * 0.5f) / srcHf).coerceIn(0f, 1f)
                warped[rowOff + x] = sampleBilinear(normSx, normSy)
            }
        }
        return DepthMapBuffer(boundedW, boundedH, warped)
    }

    /**
     * Builds a UI-only depth & focus-band preview overlay highlighting near/far planes and the
     * active in-focus band around [focalDepth].
     */
    fun toVisualizationBitmap(
        focalDepth: Float,
        focusRange: Float,
    ): Bitmap {
        val total = width * height
        val pixels = IntArray(total)
        val validFocal = focalDepth.coerceIn(0f, 1f)
        val halfBand = OpticalDepthBlurProcessor.computeFocusHalfBand(focusRange).coerceAtLeast(0.025f)

        for (i in 0 until total) {
            val d = depth[i].coerceIn(0f, 1f)
            // Far (0) -> deep navy, Mid (0.5) -> muted violet/slate, Near (1) -> warm cream-amber
            val baseR: Float
            val baseG: Float
            val baseB: Float
            if (d < 0.5f) {
                val t = d * 2f
                baseR = 22f + t * 105f
                baseG = 34f + t * 62f
                baseB = 64f + t * 56f
            } else {
                val t = (d - 0.5f) * 2f
                baseR = 127f + t * 123f
                baseG = 96f + t * 124f
                baseB = 120f + t * 56f
            }

            val bandDist = abs(d - validFocal)
            val bandWeight = (1f - (bandDist / halfBand)).coerceIn(0f, 1f)
            val smoothBand = bandWeight * bandWeight * (3f - 2f * bandWeight)
            val r = (baseR + (41f - baseR) * smoothBand * 0.78f).roundToInt().coerceIn(0, 255)
            val g = (baseG + (227f - baseG) * smoothBand * 0.78f).roundToInt().coerceIn(0, 255)
            val b = (baseB + (198f - baseB) * smoothBand * 0.78f).roundToInt().coerceIn(0, 255)

            pixels[i] = (204 shl 24) or (r shl 16) or (g shl 8) or b
        }
        return Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is DepthMapBuffer) return false
        return width == other.width && height == other.height && depth.contentEquals(other.depth)
    }

    override fun hashCode(): Int {
        var result = width
        result = 31 * result + height
        result = 31 * result + depth.contentHashCode()
        return result
    }

    companion object {
        const val MAX_EDGE_PX: Int = 256

        fun computeBoundedDimensions(
            sourceWidth: Int,
            sourceHeight: Int,
            maxEdge: Int = MAX_EDGE_PX,
        ): Pair<Int, Int> {
            if (sourceWidth <= 0 || sourceHeight <= 0) return 1 to 1
            val currentMax = max(sourceWidth, sourceHeight)
            if (currentMax <= maxEdge) return sourceWidth to sourceHeight
            val scale = maxEdge.toFloat() / currentMax.toFloat()
            val w = min(maxEdge, (sourceWidth * scale).roundToInt().coerceAtLeast(1))
            val h = min(maxEdge, (sourceHeight * scale).roundToInt().coerceAtLeast(1))
            return w to h
        }

        fun createUniform(width: Int, height: Int, depthValue: Float): DepthMapBuffer {
            val w = width.coerceAtLeast(1)
            val h = height.coerceAtLeast(1)
            val v = depthValue.coerceIn(0f, 1f)
            return DepthMapBuffer(w, h, FloatArray(w * h) { v })
        }
    }
}
