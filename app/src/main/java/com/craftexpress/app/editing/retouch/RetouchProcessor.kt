package com.craftexpress.app.editing.retouch

import com.craftexpress.app.editing.detail.DetailMath
import com.craftexpress.app.editing.pipeline.OutputQuantizer
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Pure Kotlin, deterministic, non-generative pixel retouching processor.
 *
 * Operates strictly in local source-image coordinates with zero network access, zero ML/NPU calls,
 * and tight bounding-box scratch buffers suitable for 4 GB RAM devices.
 */
object RetouchProcessor {

    private const val BOUNDARY_TAP_COUNT = 24
    private const val MAX_SMOOTH_TAP_RADIUS = 10

    fun applyToArgbPixels(
        pixels: IntArray,
        width: Int,
        height: Int,
        retouch: RetouchAdjustments,
    ) {
        if (width <= 0 || height <= 0 || pixels.size < width * height) return
        val valid = retouch.validated()
        if (valid.isDefault) return

        for (spot in valid.healSpots) {
            applyHealSpot(pixels, width, height, spot)
        }
        for (spot in valid.redEyeSpots) {
            applyRedEyeSpot(pixels, width, height, spot)
        }
        for (stroke in valid.smoothStrokes) {
            applySmoothStroke(pixels, width, height, stroke)
        }
    }

    /**
     * Seamless frequency-matched circular heal spot:
     * 1. Snapshots the source circular bounding box before writing so overlapping source/target
     *    regions cannot read partially modified pixels.
     * 2. Matches perimeter mean color AND perimeter linear luminance/color slopes so healing across
     *    lighting or sky gradients preserves low-frequency target illumination.
     */
    private fun applyHealSpot(
        pixels: IntArray,
        width: Int,
        height: Int,
        spot: BlemishHealSpot,
    ) {
        val minDim = min(width, height).toFloat()
        val rPx = (spot.radius * minDim).coerceAtLeast(2f)
        val rInt = ceil(rPx).toInt()
        val maxX = (width - 1).coerceAtLeast(0)
        val maxY = (height - 1).coerceAtLeast(0)

        val tx = spot.target.x * maxX
        val ty = spot.target.y * maxY
        val sx = spot.source.x * maxX
        val sy = spot.source.y * maxY

        // Snapshot source patch square so overlapping source & target regions stay clean.
        val patchSide = rInt * 2 + 1
        val patch = IntArray(patchSide * patchSide)
        val sxRound = sx.roundToInt()
        val syRound = sy.roundToInt()
        for (py in -rInt..rInt) {
            val imgY = (syRound + py).coerceIn(0, maxY)
            val rowOffset = imgY * width
            val patchRow = (py + rInt) * patchSide
            for (px in -rInt..rInt) {
                val imgX = (sxRound + px).coerceIn(0, maxX)
                patch[patchRow + px + rInt] = pixels[rowOffset + imgX]
            }
        }

        // Measure 24-tap ring perimeter means and orthogonal linear slopes for seamless blending.
        val tMean = FloatArray(3)
        val sMean = FloatArray(3)
        val ringAnglesCos = FloatArray(BOUNDARY_TAP_COUNT)
        val ringAnglesSin = FloatArray(BOUNDARY_TAP_COUNT)
        val tSamplesR = FloatArray(BOUNDARY_TAP_COUNT)
        val tSamplesG = FloatArray(BOUNDARY_TAP_COUNT)
        val tSamplesB = FloatArray(BOUNDARY_TAP_COUNT)
        val sSamplesR = FloatArray(BOUNDARY_TAP_COUNT)
        val sSamplesG = FloatArray(BOUNDARY_TAP_COUNT)
        val sSamplesB = FloatArray(BOUNDARY_TAP_COUNT)

        val ringDist = max(rPx, 2f)
        val twoPi = (2.0 * PI).toFloat()
        for (i in 0 until BOUNDARY_TAP_COUNT) {
            val theta = twoPi * i / BOUNDARY_TAP_COUNT
            val ct = cos(theta)
            val st = sin(theta)
            ringAnglesCos[i] = ct
            ringAnglesSin[i] = st

            val trPx = sampleBilinearRgb(pixels, width, height, tx + ct * ringDist, ty + st * ringDist)
            val srPx = sampleBilinearRgb(pixels, width, height, sx + ct * ringDist, sy + st * ringDist)
            tSamplesR[i] = trPx[0]
            tSamplesG[i] = trPx[1]
            tSamplesB[i] = trPx[2]
            sSamplesR[i] = srPx[0]
            sSamplesG[i] = srPx[1]
            sSamplesB[i] = srPx[2]

            tMean[0] += trPx[0]
            tMean[1] += trPx[1]
            tMean[2] += trPx[2]
            sMean[0] += srPx[0]
            sMean[1] += srPx[1]
            sMean[2] += srPx[2]
        }

        val invCount = 1f / BOUNDARY_TAP_COUNT
        for (c in 0..2) {
            tMean[c] *= invCount
            sMean[c] *= invCount
        }

        val slopeScale = 2f * invCount
        var diffMeanR = tMean[0] - sMean[0]
        var diffMeanG = tMean[1] - sMean[1]
        var diffMeanB = tMean[2] - sMean[2]
        var diffSlopeXr = 0f
        var diffSlopeYr = 0f
        var diffSlopeXg = 0f
        var diffSlopeYg = 0f
        var diffSlopeXb = 0f
        var diffSlopeYb = 0f

        for (i in 0 until BOUNDARY_TAP_COUNT) {
            val ct = ringAnglesCos[i]
            val st = ringAnglesSin[i]
            val dr = (tSamplesR[i] - tMean[0]) - (sSamplesR[i] - sMean[0])
            val dg = (tSamplesG[i] - tMean[1]) - (sSamplesG[i] - sMean[1])
            val db = (tSamplesB[i] - tMean[2]) - (sSamplesB[i] - sMean[2])
            diffSlopeXr += dr * ct
            diffSlopeYr += dr * st
            diffSlopeXg += dg * ct
            diffSlopeYg += dg * st
            diffSlopeXb += db * ct
            diffSlopeYb += db * st
        }
        diffSlopeXr *= slopeScale
        diffSlopeYr *= slopeScale
        diffSlopeXg *= slopeScale
        diffSlopeYg *= slopeScale
        diffSlopeXb *= slopeScale
        diffSlopeYb *= slopeScale

        val startX = floor(tx - rPx).toInt().coerceIn(0, maxX)
        val endX = ceil(tx + rPx).toInt().coerceIn(0, maxX)
        val startY = floor(ty - rPx).toInt().coerceIn(0, maxY)
        val endY = ceil(ty + rPx).toInt().coerceIn(0, maxY)
        val invR = 1f / rPx

        for (y in startY..endY) {
            val dy = y - ty
            val patchLocalY = dy.roundToInt().coerceIn(-rInt, rInt) + rInt
            val patchRow = patchLocalY * patchSide
            val rowOffset = y * width
            for (x in startX..endX) {
                val dx = x - tx
                val dist = sqrt(dx * dx + dy * dy)
                if (dist > rPx) continue

                val maskWeight = smoothFeatherMask(dist * invR, spot.feather) * spot.opacity
                if (maskWeight <= 0f) continue

                val patchLocalX = dx.roundToInt().coerceIn(-rInt, rInt) + rInt
                val srcArgb = patch[patchRow + patchLocalX]
                val dstArgb = pixels[rowOffset + x]

                val nx = dx * invR
                val ny = dy * invR

                val sr = ((srcArgb ushr 16) and 0xFF).toFloat()
                val sg = ((srcArgb ushr 8) and 0xFF).toFloat()
                val sb = (srcArgb and 0xFF).toFloat()

                val healedR = (sr + diffMeanR + diffSlopeXr * nx + diffSlopeYr * ny).coerceIn(0f, 255f)
                val healedG = (sg + diffMeanG + diffSlopeXg * nx + diffSlopeYg * ny).coerceIn(0f, 255f)
                val healedB = (sb + diffMeanB + diffSlopeXb * nx + diffSlopeYb * ny).coerceIn(0f, 255f)

                val tr = ((dstArgb ushr 16) and 0xFF).toFloat()
                val tg = ((dstArgb ushr 8) and 0xFF).toFloat()
                val tb = (dstArgb and 0xFF).toFloat()

                val outR = OutputQuantizer.quantizeChannel((tr + (healedR - tr) * maskWeight) / 255f, 0f)
                val outG = OutputQuantizer.quantizeChannel((tg + (healedG - tg) * maskWeight) / 255f, 0f)
                val outB = OutputQuantizer.quantizeChannel((tb + (healedB - tb) * maskWeight) / 255f, 0f)
                val alpha = dstArgb and 0xFF000000.toInt()
                pixels[rowOffset + x] = alpha or (outR shl 16) or (outG shl 8) or outB
            }
        }
    }

    /**
     * Catchlight-preserving Red-Eye pupil correction.
     * Targets strong red chromatic dominance (`R > max(G, B) * 1.35f && R > 0.18f`) while leaving
     * neutral bright specular catchlights and natural sclera/iris tones untouched.
     */
    private fun applyRedEyeSpot(
        pixels: IntArray,
        width: Int,
        height: Int,
        spot: RedEyeSpot,
    ) {
        if (spot.darken <= 0f) return
        val minDim = min(width, height).toFloat()
        val rPx = (spot.radius * minDim).coerceAtLeast(2f)
        val maxX = (width - 1).coerceAtLeast(0)
        val maxY = (height - 1).coerceAtLeast(0)
        val cx = spot.center.x * maxX
        val cy = spot.center.y * maxY
        val invR = 1f / rPx

        val startX = floor(cx - rPx).toInt().coerceIn(0, maxX)
        val endX = ceil(cx + rPx).toInt().coerceIn(0, maxX)
        val startY = floor(cy - rPx).toInt().coerceIn(0, maxY)
        val endY = ceil(cy + rPx).toInt().coerceIn(0, maxY)

        for (y in startY..endY) {
            val dy = y - cy
            val rowOffset = y * width
            for (x in startX..endX) {
                val dx = x - cx
                val dist = sqrt(dx * dx + dy * dy)
                if (dist > rPx) continue

                val argb = pixels[rowOffset + x]
                val r = ((argb ushr 16) and 0xFF) / 255f
                val g = ((argb ushr 8) and 0xFF) / 255f
                val b = (argb and 0xFF) / 255f

                val otherMax = max(g, b)
                if (r <= otherMax * 1.35f || r <= 0.18f) continue

                val spatialWeight = smoothFeatherMask(dist * invR, 0.45f)
                if (spatialWeight <= 0f) continue

                val ratio = r / max(otherMax, 0.001f)
                val rednessWeight = ((ratio - 1.35f) / 0.65f).coerceIn(0f, 1f)
                val neutralMin = min(g, b)
                val catchlightGuard = (1f - ((neutralMin - 0.62f) / 0.20f).coerceIn(0f, 1f))
                val blendWeight = (spatialWeight * rednessWeight * catchlightGuard).coerceIn(0f, 1f)
                if (blendWeight <= 0f) continue

                val baseNeutral = (0.35f * g + 0.65f * b).coerceAtMost(otherMax)
                val targetLuma = baseNeutral * (1f - 0.78f * spot.darken)

                val outR = OutputQuantizer.quantizeChannel(r + (targetLuma - r) * blendWeight, 0f)
                val outG = OutputQuantizer.quantizeChannel(g + (targetLuma - g) * blendWeight, 0f)
                val outB = OutputQuantizer.quantizeChannel(b + (targetLuma - b) * blendWeight, 0f)
                val alpha = argb and 0xFF000000.toInt()
                pixels[rowOffset + x] = alpha or (outR shl 16) or (outG shl 8) or outB
            }
        }
    }

    /**
     * Local edge-preserving 13-tap bilateral Skin Smooth brush operating strictly inside a tight
     * bounding box using a rolling ring buffer of un-modified source rows (minimal extra RAM).
     */
    private fun applySmoothStroke(
        pixels: IntArray,
        width: Int,
        height: Int,
        stroke: SkinSmoothStroke,
    ) {
        if (stroke.amount <= 0f || stroke.points.isEmpty()) return
        val maxX = (width - 1).coerceAtLeast(0)
        val maxY = (height - 1).coerceAtLeast(0)
        val minDim = min(width, height).toFloat()
        val rPx = (stroke.radius * minDim).coerceAtLeast(2f)

        val ptCount = stroke.points.size
        val pxArr = FloatArray(ptCount)
        val pyArr = FloatArray(ptCount)
        var bbMinX = Float.POSITIVE_INFINITY
        var bbMinY = Float.POSITIVE_INFINITY
        var bbMaxX = Float.NEGATIVE_INFINITY
        var bbMaxY = Float.NEGATIVE_INFINITY
        for (i in 0 until ptCount) {
            val x = stroke.points[i].x * maxX
            val y = stroke.points[i].y * maxY
            pxArr[i] = x
            pyArr[i] = y
            if (x < bbMinX) bbMinX = x
            if (y < bbMinY) bbMinY = y
            if (x > bbMaxX) bbMaxX = x
            if (y > bbMaxY) bbMaxY = y
        }

        val startX = floor(bbMinX - rPx).toInt().coerceIn(0, maxX)
        val endX = ceil(bbMaxX + rPx).toInt().coerceIn(0, maxX)
        val startY = floor(bbMinY - rPx).toInt().coerceIn(0, maxY)
        val endY = ceil(bbMaxY + rPx).toInt().coerceIn(0, maxY)
        if (endX < startX || endY < startY) return

        val resScale = DetailMath.computeResolutionScale(width, height)
        val s1 = (1.25f * resScale).roundToInt().coerceIn(1, MAX_SMOOTH_TAP_RADIUS / 2)
        val s2 = (2.5f * resScale).roundToInt().coerceIn(s1 + 1, MAX_SMOOTH_TAP_RADIUS)

        val haloLeft = (startX - s2).coerceIn(0, maxX)
        val haloRight = (endX + s2).coerceIn(0, maxX)
        val haloWidth = haloRight - haloLeft + 1
        val ringHeight = s2 * 2 + 1
        val ringBuffer = Array(ringHeight) { IntArray(haloWidth) }

        fun loadRowIntoRing(imgY: Int) {
            val clampedY = imgY.coerceIn(0, maxY)
            val ringSlot = Math.floorMod(imgY, ringHeight)
            System.arraycopy(
                pixels,
                clampedY * width + haloLeft,
                ringBuffer[ringSlot],
                0,
                haloWidth,
            )
        }

        for (y in (startY - s2)..(startY + s2)) {
            loadRowIntoRing(y)
        }

        val rangeSigma = 0.08f + 0.06f * stroke.amount
        val invTwoSigmaSq = 1f / (2f * rangeSigma * rangeSigma)
        val invR = 1f / rPx
        val outRow = IntArray(endX - startX + 1)

        // 13 symmetric offsets matching spatial footprint around each pixel inside the brush mask.
        val tapDx = intArrayOf(0, -s1, s1, 0, 0, -s1, s1, -s1, s1, -s2, s2, 0, 0)
        val tapDy = intArrayOf(0, 0, 0, -s1, s1, -s1, -s1, s1, s1, 0, 0, -s2, s2)
        val tapSpatial = floatArrayOf(
            1.0f,
            0.78f, 0.78f, 0.78f, 0.78f,
            0.60f, 0.60f, 0.60f, 0.60f,
            0.40f, 0.40f, 0.40f, 0.40f,
        )

        for (y in startY..endY) {
            val centerRingRow = ringBuffer[Math.floorMod(y, ringHeight)]
            for (x in startX..endX) {
                val dist = distanceToStrokePolyline(x.toFloat(), y.toFloat(), pxArr, pyArr)
                if (dist > rPx) {
                    outRow[x - startX] = centerRingRow[x - haloLeft]
                    continue
                }

                val maskWeight = smoothFeatherMask(dist * invR, stroke.feather) * stroke.amount
                if (maskWeight <= 0f) {
                    outRow[x - startX] = centerRingRow[x - haloLeft]
                    continue
                }

                val centerArgb = centerRingRow[x - haloLeft]
                val cr = ((centerArgb ushr 16) and 0xFF) / 255f
                val cg = ((centerArgb ushr 8) and 0xFF) / 255f
                val cb = (centerArgb and 0xFF) / 255f
                val cLuma = 0.299f * cr + 0.587f * cg + 0.114f * cb

                var sumW = 0f
                var sumR = 0f
                var sumG = 0f
                var sumB = 0f

                for (t in 0 until 13) {
                    val sampleY = y + tapDy[t]
                    val sampleRow = ringBuffer[Math.floorMod(sampleY, ringHeight)]
                    val sampleLocalX = (x + tapDx[t] - haloLeft).coerceIn(0, haloWidth - 1)
                    val sArgb = sampleRow[sampleLocalX]
                    val sr = ((sArgb ushr 16) and 0xFF) / 255f
                    val sg = ((sArgb ushr 8) and 0xFF) / 255f
                    val sb = (sArgb and 0xFF) / 255f
                    val sLuma = 0.299f * sr + 0.587f * sg + 0.114f * sb
                    val dl = sLuma - cLuma
                    val rangeWeight = exp(-(dl * dl) * invTwoSigmaSq)
                    val w = tapSpatial[t] * rangeWeight
                    sumW += w
                    sumR += sr * w
                    sumG += sg * w
                    sumB += sb * w
                }

                val invW = if (sumW > 1e-5f) 1f / sumW else 1f
                val smoothR = sumR * invW
                val smoothG = sumG * invW
                val smoothB = sumB * invW

                val outR = OutputQuantizer.quantizeChannel(cr + (smoothR - cr) * maskWeight, 0f)
                val outG = OutputQuantizer.quantizeChannel(cg + (smoothG - cg) * maskWeight, 0f)
                val outB = OutputQuantizer.quantizeChannel(cb + (smoothB - cb) * maskWeight, 0f)
                val alpha = centerArgb and 0xFF000000.toInt()
                outRow[x - startX] = alpha or (outR shl 16) or (outG shl 8) or outB
            }

            System.arraycopy(outRow, 0, pixels, y * width + startX, outRow.size)
            if (y < endY) {
                loadRowIntoRing(y + 1 + s2)
            }
        }
    }

    private fun smoothFeatherMask(
        normalizedDist: Float,
        feather: Float,
    ): Float {
        if (normalizedDist >= 1f) return 0f
        if (normalizedDist <= 0f) return 1f
        val innerStart = (1f - feather.coerceIn(0f, 1f)).coerceIn(0f, 0.99f)
        if (normalizedDist <= innerStart) return 1f
        val t = ((normalizedDist - innerStart) / (1f - innerStart)).coerceIn(0f, 1f)
        // Smooth cubic Hermite falloff: 1 at innerStart -> 0 at boundary 1.
        return 1f - (t * t * (3f - 2f * t))
    }

    private fun distanceToStrokePolyline(
        px: Float,
        py: Float,
        xs: FloatArray,
        ys: FloatArray,
    ): Float {
        if (xs.size == 1) {
            val dx = px - xs[0]
            val dy = py - ys[0]
            return sqrt(dx * dx + dy * dy)
        }
        var bestSq = Float.POSITIVE_INFINITY
        for (i in 0 until xs.size - 1) {
            val ax = xs[i]
            val ay = ys[i]
            val bx = xs[i + 1]
            val by = ys[i + 1]
            val abx = bx - ax
            val aby = by - ay
            val abLenSq = abx * abx + aby * aby
            val t = if (abLenSq <= 1e-6f) {
                0f
            } else {
                (((px - ax) * abx + (py - ay) * aby) / abLenSq).coerceIn(0f, 1f)
            }
            val projX = ax + t * abx
            val projY = ay + t * aby
            val dx = px - projX
            val dy = py - projY
            val distSq = dx * dx + dy * dy
            if (distSq < bestSq) {
                bestSq = distSq
            }
        }
        return sqrt(bestSq)
    }

    private fun sampleBilinearRgb(
        pixels: IntArray,
        width: Int,
        height: Int,
        fx: Float,
        fy: Float,
    ): FloatArray {
        val maxX = width - 1
        val maxY = height - 1
        val cx = fx.coerceIn(0f, maxX.toFloat())
        val cy = fy.coerceIn(0f, maxY.toFloat())
        val x0 = floor(cx).toInt().coerceIn(0, maxX)
        val y0 = floor(cy).toInt().coerceIn(0, maxY)
        val x1 = (x0 + 1).coerceIn(0, maxX)
        val y1 = (y0 + 1).coerceIn(0, maxY)
        val tx = cx - x0
        val ty = cy - y0

        val c00 = pixels[y0 * width + x0]
        val c10 = pixels[y0 * width + x1]
        val c01 = pixels[y1 * width + x0]
        val c11 = pixels[y1 * width + x1]

        val out = FloatArray(3)
        for (shiftIndex in 0..2) {
            val shift = (2 - shiftIndex) * 8
            val v00 = ((c00 ushr shift) and 0xFF).toFloat()
            val v10 = ((c10 ushr shift) and 0xFF).toFloat()
            val v01 = ((c01 ushr shift) and 0xFF).toFloat()
            val v11 = ((c11 ushr shift) and 0xFF).toFloat()
            val top = v00 + (v10 - v00) * tx
            val bottom = v01 + (v11 - v01) * tx
            out[shiftIndex] = top + (bottom - top) * ty
        }
        return out
    }
}
