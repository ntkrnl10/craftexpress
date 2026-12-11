package com.craftexpress.app.editing.face

import androidx.compose.runtime.Immutable
import com.craftexpress.app.editing.masking.SoftMaskBuffer
import com.craftexpress.app.editing.retouch.NormalizedPoint
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Normalized landmark summary for a single detected human face in source-image coordinates (`0f..1f`).
 */
@Immutable
data class DetectedFace(
    val index: Int,
    val boundsLeft: Float,
    val boundsTop: Float,
    val boundsRight: Float,
    val boundsBottom: Float,
    val leftEyeCenter: NormalizedPoint,
    val leftEyeRadius: Float,
    val rightEyeCenter: NormalizedPoint,
    val rightEyeRadius: Float,
    val noseBridge: NormalizedPoint,
    val noseTip: NormalizedPoint,
    val noseLeftWing: NormalizedPoint,
    val noseRightWing: NormalizedPoint,
    val mouthCenter: NormalizedPoint,
    val mouthLeftCorner: NormalizedPoint,
    val mouthRightCorner: NormalizedPoint,
    val mouthUpperLip: NormalizedPoint,
    val mouthLowerLip: NormalizedPoint,
    val leftJawContour: List<NormalizedPoint>,
    val rightJawContour: List<NormalizedPoint>,
    val chinTip: NormalizedPoint,
    val faceOvalContour: List<NormalizedPoint>,
) {
    /**
     * Rasterizes a smooth skin mask covering [faceOvalContour] while gently attenuating eyes
     * and mouth interior for portrait skin/tone local masking (`MaskSourceMode.FACE_SKIN`).
     */
    fun rasterizeFaceSkinMask(width: Int, height: Int): SoftMaskBuffer {
        if (width <= 0 || height <= 0 || faceOvalContour.size < 3) {
            return SoftMaskBuffer.createEmpty(width.coerceAtLeast(1), height.coerceAtLeast(1))
        }
        val polyX = FloatArray(faceOvalContour.size) { faceOvalContour[it].x * width }
        val polyY = FloatArray(faceOvalContour.size) { faceOvalContour[it].y * height }

        val minX = polyX.min().toInt().coerceIn(0, width - 1)
        val maxX = kotlin.math.ceil(polyX.max()).toInt().coerceIn(0, width - 1)
        val minY = polyY.min().toInt().coerceIn(0, height - 1)
        val maxY = kotlin.math.ceil(polyY.max()).toInt().coerceIn(0, height - 1)

        val lEyeCx = leftEyeCenter.x * width
        val lEyeCy = leftEyeCenter.y * height
        val lEyeR = (leftEyeRadius * minOf(width, height) * 1.15f).coerceAtLeast(2f)

        val rEyeCx = rightEyeCenter.x * width
        val rEyeCy = rightEyeCenter.y * height
        val rEyeR = (rightEyeRadius * minOf(width, height) * 1.15f).coerceAtLeast(2f)

        val mouthCx = mouthCenter.x * width
        val mouthCy = mouthCenter.y * height
        val mouthRx = (hypot(
            (mouthRightCorner.x - mouthLeftCorner.x) * width,
            (mouthRightCorner.y - mouthLeftCorner.y) * height,
        ) * 0.45f).coerceAtLeast(3f)
        val mouthRy = (hypot(
            (mouthLowerLip.x - mouthUpperLip.x) * width,
            (mouthLowerLip.y - mouthUpperLip.y) * height,
        ) * 0.42f).coerceAtLeast(2f)

        val ovalRx = ((boundsRight - boundsLeft) * width * 0.5f).coerceAtLeast(4f)
        val ovalRy = ((boundsBottom - boundsTop) * height * 0.5f).coerceAtLeast(4f)
        val ovalCx = ((boundsLeft + boundsRight) * 0.5f) * width
        val ovalCy = ((boundsTop + boundsBottom) * 0.5f) * height

        val alpha = ByteArray(width * height)
        for (y in minY..maxY) {
            val py = y + 0.5f
            val rowOff = y * width
            for (x in minX..maxX) {
                val px = x + 0.5f
                if (!pointInPolygon(px, py, polyX, polyY)) continue

                // Smooth falloff near oval perimeter so boundary is natural before bilateral refinement.
                val ellipD = sqrt(
                    ((px - ovalCx) / ovalRx) * ((px - ovalCx) / ovalRx) +
                        ((py - ovalCy) / ovalRy) * ((py - ovalCy) / ovalRy),
                )
                var weight = when {
                    ellipD >= 1.05f -> 0.35f
                    ellipD > 0.78f -> {
                        val t = ((ellipD - 0.78f) / (1.05f - 0.78f)).coerceIn(0f, 1f)
                        1f - 0.55f * (t * t * (3f - 2f * t))
                    }
                    else -> 1f
                }

                // Softly exclude eye pupils/sclera and inner mouth cavity
                val lEyeD = hypot(px - lEyeCx, py - lEyeCy) / lEyeR
                if (lEyeD < 1f) {
                    val keep = lEyeD * lEyeD
                    weight *= (0.15f + 0.85f * keep)
                }
                val rEyeD = hypot(px - rEyeCx, py - rEyeCy) / rEyeR
                if (rEyeD < 1f) {
                    val keep = rEyeD * rEyeD
                    weight *= (0.15f + 0.85f * keep)
                }
                val mouthD = hypot((px - mouthCx) / mouthRx, (py - mouthCy) / mouthRy)
                if (mouthD < 1f) {
                    val keep = mouthD * mouthD
                    weight *= (0.20f + 0.80f * keep)
                }

                alpha[rowOff + x] = (weight.coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255).toByte()
            }
        }
        return SoftMaskBuffer(width, height, alpha)
    }

    private fun pointInPolygon(x: Float, y: Float, polyX: FloatArray, polyY: FloatArray): Boolean {
        var inside = false
        var j = polyX.size - 1
        for (i in polyX.indices) {
            val xi = polyX[i]
            val yi = polyY[i]
            val xj = polyX[j]
            val yj = polyY[j]
            val intersects = ((yi > y) != (yj > y)) &&
                (x < (xj - xi) * (y - yi) / ((yj - yi).let { if (abs(it) < 1e-6f) 1e-6f else it }) + xi)
            if (intersects) inside = !inside
            j = i
        }
        return inside
    }

    companion object {
        /**
         * Builds a symmetric, anatomically plausible normalized [DetectedFace] for deterministic
         * unit tests and instrumented fallback tests.
         */
        fun syntheticTestFace(
            centerX: Float = 0.5f,
            centerY: Float = 0.45f,
            faceWidth: Float = 0.34f,
            faceHeight: Float = 0.44f,
            index: Int = 0,
        ): DetectedFace {
            val halfW = faceWidth * 0.5f
            val halfH = faceHeight * 0.5f
            val left = (centerX - halfW).coerceIn(0f, 1f)
            val right = (centerX + halfW).coerceIn(0f, 1f)
            val top = (centerY - halfH).coerceIn(0f, 1f)
            val bottom = (centerY + halfH).coerceIn(0f, 1f)

            val eyeY = (centerY - halfH * 0.22f).coerceIn(0f, 1f)
            val eyeDx = halfW * 0.40f
            val eyeR = (halfW * 0.19f).coerceAtLeast(0.015f)

            val noseBridge = NormalizedPoint(centerX, (centerY - halfH * 0.20f).coerceIn(0f, 1f))
            val noseTip = NormalizedPoint(centerX, (centerY + halfH * 0.14f).coerceIn(0f, 1f))
            val noseLeftWing = NormalizedPoint((centerX - halfW * 0.20f).coerceIn(0f, 1f), (centerY + halfH * 0.16f).coerceIn(0f, 1f))
            val noseRightWing = NormalizedPoint((centerX + halfW * 0.20f).coerceIn(0f, 1f), (centerY + halfH * 0.16f).coerceIn(0f, 1f))

            val mouthY = (centerY + halfH * 0.44f).coerceIn(0f, 1f)
            val mouthCenter = NormalizedPoint(centerX, mouthY)
            val mouthLeft = NormalizedPoint((centerX - halfW * 0.32f).coerceIn(0f, 1f), mouthY)
            val mouthRight = NormalizedPoint((centerX + halfW * 0.32f).coerceIn(0f, 1f), mouthY)
            val mouthUpper = NormalizedPoint(centerX, (mouthY - halfH * 0.08f).coerceIn(0f, 1f))
            val mouthLower = NormalizedPoint(centerX, (mouthY + halfH * 0.10f).coerceIn(0f, 1f))

            val chin = NormalizedPoint(centerX, bottom)
            val leftJaw = listOf(
                NormalizedPoint((centerX - halfW * 0.96f).coerceIn(0f, 1f), (centerY + halfH * 0.05f).coerceIn(0f, 1f)),
                NormalizedPoint((centerX - halfW * 0.90f).coerceIn(0f, 1f), (centerY + halfH * 0.34f).coerceIn(0f, 1f)),
                NormalizedPoint((centerX - halfW * 0.72f).coerceIn(0f, 1f), (centerY + halfH * 0.62f).coerceIn(0f, 1f)),
                NormalizedPoint((centerX - halfW * 0.44f).coerceIn(0f, 1f), (centerY + halfH * 0.84f).coerceIn(0f, 1f)),
                NormalizedPoint((centerX - halfW * 0.18f).coerceIn(0f, 1f), (centerY + halfH * 0.96f).coerceIn(0f, 1f)),
            )
            val rightJaw = listOf(
                NormalizedPoint((centerX + halfW * 0.96f).coerceIn(0f, 1f), (centerY + halfH * 0.05f).coerceIn(0f, 1f)),
                NormalizedPoint((centerX + halfW * 0.90f).coerceIn(0f, 1f), (centerY + halfH * 0.34f).coerceIn(0f, 1f)),
                NormalizedPoint((centerX + halfW * 0.72f).coerceIn(0f, 1f), (centerY + halfH * 0.62f).coerceIn(0f, 1f)),
                NormalizedPoint((centerX + halfW * 0.44f).coerceIn(0f, 1f), (centerY + halfH * 0.84f).coerceIn(0f, 1f)),
                NormalizedPoint((centerX + halfW * 0.18f).coerceIn(0f, 1f), (centerY + halfH * 0.96f).coerceIn(0f, 1f)),
            )

            val oval = List(24) { i ->
                val theta = (2.0 * Math.PI * i / 24.0)
                NormalizedPoint(
                    x = (centerX + halfW * cos(theta).toFloat()).coerceIn(0f, 1f),
                    y = (centerY + halfH * sin(theta).toFloat()).coerceIn(0f, 1f),
                )
            }

            return DetectedFace(
                index = index,
                boundsLeft = left,
                boundsTop = top,
                boundsRight = right,
                boundsBottom = bottom,
                leftEyeCenter = NormalizedPoint((centerX - eyeDx).coerceIn(0f, 1f), eyeY),
                leftEyeRadius = eyeR,
                rightEyeCenter = NormalizedPoint((centerX + eyeDx).coerceIn(0f, 1f), eyeY),
                rightEyeRadius = eyeR,
                noseBridge = noseBridge,
                noseTip = noseTip,
                noseLeftWing = noseLeftWing,
                noseRightWing = noseRightWing,
                mouthCenter = mouthCenter,
                mouthLeftCorner = mouthLeft,
                mouthRightCorner = mouthRight,
                mouthUpperLip = mouthUpper,
                mouthLowerLip = mouthLower,
                leftJawContour = leftJaw,
                rightJawContour = rightJaw,
                chinTip = chin,
                faceOvalContour = oval,
            )
        }
    }
}
