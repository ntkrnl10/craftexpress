package com.craftexpress.app.editing.retouch

import android.graphics.Bitmap
import com.craftexpress.app.editing.color.AndroidColorSpaceBridge
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Deterministic, local non-generative source patch finder for Blemish Heal.
 *
 * Searches concentric rings around the user's tapped [target] point and picks the
 * in-bounds patch that best balances smooth interior texture with low boundary mismatch.
 */
object BlemishSourceFinder {

    private const val ANGLE_COUNT = 12
    private val RING_MULTIPLIERS = floatArrayOf(1.85f, 2.45f)

    fun findBestSource(
        pixels: IntArray,
        width: Int,
        height: Int,
        target: NormalizedPoint,
        radius: Float,
    ): NormalizedPoint {
        val validTarget = target.validated()
        if (width <= 2 || height <= 2 || pixels.size < width * height) {
            return fallbackOffsetTarget(validTarget, radius)
        }

        val minDim = min(width, height).toFloat()
        val validRadius = radius.coerceIn(BlemishHealSpot.MIN_RADIUS, BlemishHealSpot.MAX_RADIUS)
        val radiusPx = (validRadius * minDim).coerceAtLeast(2f)
        val rInt = radiusPx.roundToInt().coerceAtLeast(2)

        val targetCx = validTarget.x * (width - 1).coerceAtLeast(1)
        val targetCy = validTarget.y * (height - 1).coerceAtLeast(1)
        val targetBorderMean = sampleRingMeanLuma(pixels, width, height, targetCx, targetCy, radiusPx)

        var bestScore = Float.POSITIVE_INFINITY
        var bestX = Float.NaN
        var bestY = Float.NaN

        val twoPi = (2.0 * PI).toFloat()
        for (ringMul in RING_MULTIPLIERS) {
            val distance = ringMul * radiusPx
            for (angleIdx in 0 until ANGLE_COUNT) {
                val theta = twoPi * angleIdx / ANGLE_COUNT
                val candCx = targetCx + cos(theta) * distance
                val candCy = targetCy + sin(theta) * distance

                if (candCx - rInt < 0f || candCx + rInt > width - 1f ||
                    candCy - rInt < 0f || candCy + rInt > height - 1f
                ) {
                    continue
                }

                val candBorderMean = sampleRingMeanLuma(pixels, width, height, candCx, candCy, radiusPx)
                val interiorVariance = samplePatchLumaVariance(pixels, width, height, candCx, candCy, rInt)
                val boundaryMismatch = abs(candBorderMean - targetBorderMean)
                val score = boundaryMismatch * 1.4f + interiorVariance

                if (score < bestScore) {
                    bestScore = score
                    bestX = candCx
                    bestY = candCy
                }
            }
        }

        if (!bestX.isFinite() || !bestY.isFinite()) {
            return fallbackOffsetTarget(validTarget, validRadius)
        }

        val maxW = (width - 1).coerceAtLeast(1).toFloat()
        val maxH = (height - 1).coerceAtLeast(1).toFloat()
        return NormalizedPoint(
            x = bestX / maxW,
            y = bestY / maxH,
        ).validated()
    }

    /**
     * Bounded-memory [Bitmap] overload that reads only the local search window instead of
     * allocating a full-image `IntArray`.
     */
    fun findBestSource(
        bitmap: Bitmap,
        target: NormalizedPoint,
        radius: Float,
    ): NormalizedPoint {
        val validTarget = target.validated()
        val width = bitmap.width
        val height = bitmap.height
        if (width <= 2 || height <= 2) {
            return fallbackOffsetTarget(validTarget, radius)
        }

        val minDim = min(width, height).toFloat()
        val validRadius = radius.coerceIn(BlemishHealSpot.MIN_RADIUS, BlemishHealSpot.MAX_RADIUS)
        val radiusPx = (validRadius * minDim).coerceAtLeast(2f)
        val reachPx = ceil((RING_MULTIPLIERS.last() + 1f) * radiusPx).toInt() + 2

        val targetCx = (validTarget.x * (width - 1)).roundToInt()
        val targetCy = (validTarget.y * (height - 1)).roundToInt()

        val cropLeft = (targetCx - reachPx).coerceIn(0, width - 1)
        val cropTop = (targetCy - reachPx).coerceIn(0, height - 1)
        val cropRight = (targetCx + reachPx).coerceIn(cropLeft, width - 1)
        val cropBottom = (targetCy + reachPx).coerceIn(cropTop, height - 1)

        val cropW = cropRight - cropLeft + 1
        val cropH = cropBottom - cropTop + 1
        if (cropW <= 2 || cropH <= 2) {
            return fallbackOffsetTarget(validTarget, validRadius)
        }

        val region = IntArray(cropW * cropH)
        AndroidColorSpaceBridge.withNativePixelAccess(bitmap) {
            bitmap.getPixels(region, 0, cropW, cropLeft, cropTop, cropW, cropH)
        }

        val localTargetX = ((targetCx - cropLeft).toFloat() / (cropW - 1).coerceAtLeast(1)).coerceIn(0f, 1f)
        val localTargetY = ((targetCy - cropTop).toFloat() / (cropH - 1).coerceAtLeast(1)).coerceIn(0f, 1f)
        val localRadius = (radiusPx / min(cropW, cropH).coerceAtLeast(1)).coerceIn(
            BlemishHealSpot.MIN_RADIUS,
            BlemishHealSpot.MAX_RADIUS,
        )

        val localSource = findBestSource(
            pixels = region,
            width = cropW,
            height = cropH,
            target = NormalizedPoint(localTargetX, localTargetY),
            radius = localRadius,
        )

        val globalSourceX = (cropLeft + localSource.x * (cropW - 1)) / (width - 1).coerceAtLeast(1)
        val globalSourceY = (cropTop + localSource.y * (cropH - 1)) / (height - 1).coerceAtLeast(1)
        return NormalizedPoint(globalSourceX, globalSourceY).validated()
    }

    private fun fallbackOffsetTarget(
        target: NormalizedPoint,
        radius: Float,
    ): NormalizedPoint {
        val offset = (radius.coerceIn(BlemishHealSpot.MIN_RADIUS, BlemishHealSpot.MAX_RADIUS) * 2.1f)
        val nextX = if (target.x + offset <= 0.96f) target.x + offset else (target.x - offset).coerceAtLeast(0.04f)
        val nextY = if (target.y + offset <= 0.96f) target.y + offset else (target.y - offset).coerceAtLeast(0.04f)
        return NormalizedPoint(nextX, nextY).validated()
    }

    private fun sampleRingMeanLuma(
        pixels: IntArray,
        width: Int,
        height: Int,
        cx: Float,
        cy: Float,
        radiusPx: Float,
    ): Float {
        val taps = 16
        val twoPi = (2.0 * PI).toFloat()
        var sum = 0f
        for (i in 0 until taps) {
            val angle = twoPi * i / taps
            val px = (cx + cos(angle) * radiusPx).roundToInt().coerceIn(0, width - 1)
            val py = (cy + sin(angle) * radiusPx).roundToInt().coerceIn(0, height - 1)
            sum += pixelLuma(pixels[py * width + px])
        }
        return sum / taps
    }

    private fun samplePatchLumaVariance(
        pixels: IntArray,
        width: Int,
        height: Int,
        cx: Float,
        cy: Float,
        rInt: Int,
    ): Float {
        val step = (rInt / 3).coerceAtLeast(1)
        val startX = floor(cx - rInt).toInt().coerceIn(0, width - 1)
        val endX = ceil(cx + rInt).toInt().coerceIn(0, width - 1)
        val startY = floor(cy - rInt).toInt().coerceIn(0, height - 1)
        val endY = ceil(cy + rInt).toInt().coerceIn(0, height - 1)
        val rSq = (rInt * rInt).toFloat()

        var count = 0
        var mean = 0f
        var m2 = 0f

        var y = startY
        while (y <= endY) {
            val dy = y - cy
            var x = startX
            while (x <= endX) {
                val dx = x - cx
                if (dx * dx + dy * dy <= rSq) {
                    val v = pixelLuma(pixels[y * width + x])
                    count++
                    val delta = v - mean
                    mean += delta / count
                    m2 += delta * (v - mean)
                }
                x += step
            }
            y += step
        }
        return if (count > 1) m2 / count else 0f
    }

    private fun pixelLuma(argb: Int): Float {
        val r = ((argb ushr 16) and 0xFF) / 255f
        val g = ((argb ushr 8) and 0xFF) / 255f
        val b = (argb and 0xFF) / 255f
        return 0.299f * r + 0.587f * g + 0.114f * b
    }
}
