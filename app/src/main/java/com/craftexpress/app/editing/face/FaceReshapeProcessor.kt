package com.craftexpress.app.editing.face

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Resolution-independent, strictly non-generative local C1-continuous displacement warp processor
 * for portrait adjustments ([FaceReshapeAdjustments]).
 *
 * All warps operate solely within the padded face bounding box via inverse bilinear sampling; pixels
 * outside the face region remain bit-exact, and `0f` sliders produce an exact identity copy.
 */
object FaceReshapeProcessor {

    fun applyToArgbPixels(
        source: IntArray,
        destination: IntArray,
        width: Int,
        height: Int,
        faceReshape: FaceReshapeAdjustments,
        face: DetectedFace?,
    ) {
        if (width <= 0 || height <= 0) return
        val total = width * height
        require(source.size >= total && destination.size >= total) {
            "Buffers too small for $width x $height"
        }

        val valid = faceReshape.validated()
        if (!valid.hasActiveWarp || face == null) {
            System.arraycopy(source, 0, destination, 0, total)
            return
        }

        if (source !== destination) {
            System.arraycopy(source, 0, destination, 0, total)
        }

        val srcCopy = if (source === destination) source.copyOf() else source
        val maxX = (width - 1).coerceAtLeast(1).toFloat()
        val maxY = (height - 1).coerceAtLeast(1).toFloat()
        val minDim = min(width, height).toFloat().coerceAtLeast(1f)

        val faceW = ((face.boundsRight - face.boundsLeft) * maxX).coerceAtLeast(8f)
        val faceH = ((face.boundsBottom - face.boundsTop) * maxY).coerceAtLeast(8f)
        val padX = faceW * 0.16f
        val padY = faceH * 0.14f

        val roiMinX = floor(face.boundsLeft * maxX - padX).toInt().coerceIn(0, width - 1)
        val roiMaxX = ceil(face.boundsRight * maxX + padX).toInt().coerceIn(0, width - 1)
        val roiMinY = floor(face.boundsTop * maxY - padY).toInt().coerceIn(0, height - 1)
        val roiMaxY = ceil(face.boundsBottom * maxY + padY).toInt().coerceIn(0, height - 1)

        // Precompute pixel-space anchors for fast inner-loop warp evaluation
        val eyeScaleStrength = (valid.eyeSize / 100f) * 0.24f
        val lEyeX = face.leftEyeCenter.x * maxX
        val lEyeY = face.leftEyeCenter.y * maxY
        val lEyeR = (face.leftEyeRadius * minDim * 2.25f).coerceAtLeast(4f)
        val rEyeX = face.rightEyeCenter.x * maxX
        val rEyeY = face.rightEyeCenter.y * maxY
        val rEyeR = (face.rightEyeRadius * minDim * 2.25f).coerceAtLeast(4f)

        val noseStrength = (valid.noseSlim / 100f) * 0.28f
        val lWingX = face.noseLeftWing.x * maxX
        val lWingY = face.noseLeftWing.y * maxY
        val rWingX = face.noseRightWing.x * maxX
        val rWingY = face.noseRightWing.y * maxY
        val noseTipX = face.noseTip.x * maxX
        val noseTipY = face.noseTip.y * maxY
        val noseBridgeX = face.noseBridge.x * maxX
        val noseBridgeY = face.noseBridge.y * maxY
        val noseMidX = (lWingX + rWingX + noseTipX) / 3f
        val noseMidY = (lWingY + rWingY + noseTipY) / 3f
        val noseWingR = (hypot(rWingX - lWingX, rWingY - lWingY) * 1.15f).coerceAtLeast(5f)

        // Nose lateral unit axis pointing right across bridge
        val bridgeDx = noseTipX - noseBridgeX
        val bridgeDy = noseTipY - noseBridgeY
        val bridgeLen = hypot(bridgeDx, bridgeDy).coerceAtLeast(1f)
        val noseAxisX = bridgeDx / bridgeLen
        val noseAxisY = bridgeDy / bridgeLen
        val nosePerpX = -noseAxisY
        val nosePerpY = noseAxisX

        val jawStrength = (valid.jawSlim / 100f) * 0.16f
        val faceCenterX = (noseBridgeX + face.mouthCenter.x * maxX) * 0.5f
        val faceCenterY = (noseBridgeY + face.chinTip.y * maxY) * 0.5f
        val jawInfluenceR = (faceW * 0.26f).coerceAtLeast(6f)
        val leftJawX = FloatArray(face.leftJawContour.size) { face.leftJawContour[it].x * maxX }
        val leftJawY = FloatArray(face.leftJawContour.size) { face.leftJawContour[it].y * maxY }
        val rightJawX = FloatArray(face.rightJawContour.size) { face.rightJawContour[it].x * maxX }
        val rightJawY = FloatArray(face.rightJawContour.size) { face.rightJawContour[it].y * maxY }

        val lipStrength = (valid.lipFullness / 100f) * 0.26f
        val mouthCx = face.mouthCenter.x * maxX
        val mouthCy = face.mouthCenter.y * maxY
        val mLeftX = face.mouthLeftCorner.x * maxX
        val mLeftY = face.mouthLeftCorner.y * maxY
        val mRightX = face.mouthRightCorner.x * maxX
        val mRightY = face.mouthRightCorner.y * maxY
        val mDx = mRightX - mLeftX
        val mDy = mRightY - mLeftY
        val mouthWidth = hypot(mDx, mDy).coerceAtLeast(6f)
        val mouthAxisX = mDx / mouthWidth
        val mouthAxisY = mDy / mouthWidth
        val mouthUpX = -mouthAxisY
        val mouthUpY = mouthAxisX
        val lipRx = mouthWidth * 0.62f
        val lipRy = max(
            hypot(
                (face.mouthLowerLip.x - face.mouthUpperLip.x) * maxX,
                (face.mouthLowerLip.y - face.mouthUpperLip.y) * maxY,
            ) * 1.15f,
            mouthWidth * 0.26f,
        )

        for (y in roiMinY..roiMaxY) {
            val rowOff = y * width
            val fy = y.toFloat()
            for (x in roiMinX..roiMaxX) {
                val fx = x.toFloat()
                var srcX = fx
                var srcY = fy

                // 1. Eye size: C1 radial scaling around left & right eyes
                if (eyeScaleStrength != 0f) {
                    val lDx = fx - lEyeX
                    val lDy = fy - lEyeY
                    val lDistSq = lDx * lDx + lDy * lDy
                    if (lDistSq < lEyeR * lEyeR) {
                        val u = 1f - lDistSq / (lEyeR * lEyeR)
                        val k = eyeScaleStrength * u * u
                        srcX -= lDx * k
                        srcY -= lDy * k
                    }
                    val rDx = fx - rEyeX
                    val rDy = fy - rEyeY
                    val rDistSq = rDx * rDx + rDy * rDy
                    if (rDistSq < rEyeR * rEyeR) {
                        val u = 1f - rDistSq / (rEyeR * rEyeR)
                        val k = eyeScaleStrength * u * u
                        srcX -= rDx * k
                        srcY -= rDy * k
                    }
                }

                // 2. Nose slim: squeeze/widen nose wings along lateral nose axis
                if (noseStrength != 0f) {
                    val lDx = fx - lWingX
                    val lDy = fy - lWingY
                    val lDist = hypot(lDx, lDy)
                    if (lDist < noseWingR) {
                        val u = 1f - (lDist / noseWingR)
                        val falloff = u * u * (3f - 2f * u)
                        val toCenterX = noseMidX - lWingX
                        val toCenterY = noseMidY - lWingY
                        val dirLen = hypot(toCenterX, toCenterY).coerceAtLeast(1f)
                        val lateralComp = (toCenterX / dirLen) * nosePerpX + (toCenterY / dirLen) * nosePerpY
                        // Positive noseStrength slims -> destination pixel samples slightly outward along -lateral
                        val disp = noseStrength * falloff * noseWingR * 0.45f
                        srcX -= (if (lateralComp >= 0f) nosePerpX else -nosePerpX) * disp
                        srcY -= (if (lateralComp >= 0f) nosePerpY else -nosePerpY) * disp
                    }

                    val rDx = fx - rWingX
                    val rDy = fy - rWingY
                    val rDist = hypot(rDx, rDy)
                    if (rDist < noseWingR) {
                        val u = 1f - (rDist / noseWingR)
                        val falloff = u * u * (3f - 2f * u)
                        val toCenterX = noseMidX - rWingX
                        val toCenterY = noseMidY - rWingY
                        val dirLen = hypot(toCenterX, toCenterY).coerceAtLeast(1f)
                        val lateralComp = (toCenterX / dirLen) * nosePerpX + (toCenterY / dirLen) * nosePerpY
                        val disp = noseStrength * falloff * noseWingR * 0.45f
                        srcX -= (if (lateralComp >= 0f) nosePerpX else -nosePerpX) * disp
                        srcY -= (if (lateralComp >= 0f) nosePerpY else -nosePerpY) * disp
                    }
                }

                // 3. Jaw slim: pull lower-cheek / jawline contours smoothly toward lower face midline
                if (jawStrength != 0f) {
                    var bestJawDist = jawInfluenceR
                    var pullDirX = 0f
                    var pullDirY = 0f

                    fun scanJaw(jx: FloatArray, jy: FloatArray) {
                        for (i in jx.indices) {
                            val d = hypot(fx - jx[i], fy - jy[i])
                            if (d < bestJawDist) {
                                bestJawDist = d
                                val tx = faceCenterX - jx[i]
                                val ty = (faceCenterY - jy[i]) * 0.25f
                                val tl = hypot(tx, ty).coerceAtLeast(1f)
                                pullDirX = tx / tl
                                pullDirY = ty / tl
                            }
                        }
                    }
                    scanJaw(leftJawX, leftJawY)
                    scanJaw(rightJawX, rightJawY)

                    if (bestJawDist < jawInfluenceR) {
                        val u = 1f - (bestJawDist / jawInfluenceR)
                        val w = u * u * (3f - 2f * u)
                        val disp = jawStrength * w * jawInfluenceR * 0.42f
                        srcX -= pullDirX * disp
                        srcY -= pullDirY * disp
                    }
                }

                // 4. Lip fullness: expand or contract vertical lip thickness around mouth axis
                if (lipStrength != 0f) {
                    val mDxPx = fx - mouthCx
                    val mDyPx = fy - mouthCy
                    val uAxis = (mDxPx * mouthAxisX + mDyPx * mouthAxisY) / lipRx
                    val vAxis = (mDxPx * mouthUpX + mDyPx * mouthUpY) / lipRy
                    val ellipR = sqrt(uAxis * uAxis + vAxis * vAxis)
                    if (ellipR < 1f) {
                        val falloff = (1f - ellipR * ellipR)
                        val weight = falloff * falloff
                        val dyLocal = mDxPx * mouthUpX + mDyPx * mouthUpY
                        val shift = lipStrength * weight * dyLocal
                        srcX -= mouthUpX * shift
                        srcY -= mouthUpY * shift
                    }
                }

                if (srcX != fx || srcY != fy) {
                    destination[rowOff + x] = sampleBilinearArgb(srcCopy, width, height, srcX, srcY)
                }
            }
        }
    }

    private fun sampleBilinearArgb(
        pixels: IntArray,
        width: Int,
        height: Int,
        fx: Float,
        fy: Float,
    ): Int {
        val cx = fx.coerceIn(0f, (width - 1).toFloat())
        val cy = fy.coerceIn(0f, (height - 1).toFloat())
        val x0 = floor(cx).toInt().coerceIn(0, width - 1)
        val y0 = floor(cy).toInt().coerceIn(0, height - 1)
        val x1 = (x0 + 1).coerceIn(0, width - 1)
        val y1 = (y0 + 1).coerceIn(0, height - 1)
        val tx = cx - x0
        val ty = cy - y0

        val c00 = pixels[y0 * width + x0]
        val c10 = pixels[y0 * width + x1]
        val c01 = pixels[y1 * width + x0]
        val c11 = pixels[y1 * width + x1]

        fun lerpCh(shift: Int): Int {
            val v00 = (c00 ushr shift) and 0xFF
            val v10 = (c10 ushr shift) and 0xFF
            val v01 = (c01 ushr shift) and 0xFF
            val v11 = (c11 ushr shift) and 0xFF
            val top = v00 + (v10 - v00) * tx
            val bot = v01 + (v11 - v01) * tx
            return (top + (bot - top) * ty).roundToInt().coerceIn(0, 255)
        }

        val a = lerpCh(24)
        val r = lerpCh(16)
        val g = lerpCh(8)
        val b = lerpCh(0)
        return (a shl 24) or (r shl 16) or (g shl 8) or b
    }
}
