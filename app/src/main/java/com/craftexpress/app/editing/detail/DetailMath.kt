package com.craftexpress.app.editing.detail

import com.craftexpress.app.editing.color.WorkingColorSpace
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Pure-Kotlin spatial Detail filters (edge-preserving luminance + chroma NR and
 * masked luminance unsharp masking) matching CraftExpress's AGSL shader passes.
 */
object DetailMath {

    const val REFERENCE_LONG_EDGE_PX = 1600f
    const val MIN_RESOLUTION_SCALE = 1.0f
    const val MAX_RESOLUTION_SCALE = 3.0f

    private val NR_OFFSET_X = floatArrayOf(
        0f, 1f, -1f, 0f, 0f, 1f, -1f, 1f, -1f, 2f, -2f, 0f, 0f,
    )
    private val NR_OFFSET_Y = floatArrayOf(
        0f, 0f, 0f, 1f, -1f, 1f, 1f, -1f, -1f, 0f, 0f, 2f, -2f,
    )
    private val NR_SPATIAL_WEIGHTS = floatArrayOf(
        4.0f, 2.0f, 2.0f, 2.0f, 2.0f, 1.5f, 1.5f, 1.5f, 1.5f, 1.0f, 1.0f, 1.0f, 1.0f,
    )

    fun computeResolutionScale(
        width: Int,
        height: Int,
    ): Float = (max(width, height).toFloat() / REFERENCE_LONG_EDGE_PX)
        .coerceIn(MIN_RESOLUTION_SCALE, MAX_RESOLUTION_SCALE)

    fun computeNrStepPx(resolutionScale: Float): Float =
        resolutionScale.coerceIn(MIN_RESOLUTION_SCALE, MAX_RESOLUTION_SCALE)

    fun computeSharpenStepPx(
        detail: DetailAdjustments,
        resolutionScale: Float,
    ): Float = detail.validated().sharpeningRadius *
        resolutionScale.coerceIn(MIN_RESOLUTION_SCALE, MAX_RESOLUTION_SCALE)

    fun computeNrHaloRows(
        detail: DetailAdjustments,
        resolutionScale: Float,
    ): Int = if (detail.hasNoiseReduction) ceil(2f * computeNrStepPx(resolutionScale)).toInt() else 0

    fun computeSharpenHaloRows(
        detail: DetailAdjustments,
        resolutionScale: Float,
    ): Int = if (detail.hasSharpening) ceil(computeSharpenStepPx(detail, resolutionScale)).toInt() else 0

    fun computeTotalHaloRows(
        detail: DetailAdjustments,
        resolutionScale: Float,
    ): Int = computeNrHaloRows(detail, resolutionScale) + computeSharpenHaloRows(detail, resolutionScale)

    fun applyNoiseReductionRows(
        srcRgb: FloatArray,
        dstRgb: FloatArray,
        width: Int,
        height: Int,
        startRow: Int,
        endRowExclusive: Int,
        detail: DetailAdjustments,
        workingColorSpace: WorkingColorSpace,
        resolutionScale: Float,
    ) {
        val valid = detail.validated()
        val lumaNorm = valid.luminanceNoiseReduction / 100f
        val chromaNorm = valid.colorNoiseReduction / 100f
        if (lumaNorm <= 0f && chromaNorm <= 0f) return

        val step = computeNrStepPx(resolutionScale)
        val lumaR = workingColorSpace.lumaR
        val lumaG = workingColorSpace.lumaG
        val lumaB = workingColorSpace.lumaB

        val sigmaL = 0.015f + 0.145f * lumaNorm
        val inv2SigmaL2 = 0.5f / (sigmaL * sigmaL)
        val lumaMix = lumaNorm * 0.88f

        val sigmaEdge = 0.12f + 0.18f * chromaNorm
        val inv2SigmaEdge2 = 0.5f / (sigmaEdge * sigmaEdge)
        val chromaMix = chromaNorm * 0.95f

        val tapRgb = FloatArray(3)
        val safeStart = startRow.coerceIn(0, height)
        val safeEnd = endRowExclusive.coerceIn(safeStart, height)

        for (y in safeStart until safeEnd) {
            val rowOffset = y * width
            for (x in 0 until width) {
                val centerBase = (rowOffset + x) * 3
                val rC = srcRgb[centerBase]
                val gC = srcRgb[centerBase + 1]
                val bC = srcRgb[centerBase + 2]
                val yC = lumaR * rC + lumaG * gC + lumaB * bC

                var sumY = 0f
                var sumWL = 0f
                var sumCR = 0f
                var sumCG = 0f
                var sumCB = 0f
                var sumWC = 0f

                for (t in NR_SPATIAL_WEIGHTS.indices) {
                    val ox = NR_OFFSET_X[t]
                    val oy = NR_OFFSET_Y[t]
                    val spatialW = NR_SPATIAL_WEIGHTS[t]

                    val rK: Float
                    val gK: Float
                    val bK: Float
                    if (ox == 0f && oy == 0f) {
                        rK = rC
                        gK = gC
                        bK = bC
                    } else {
                        sampleBilinear(
                            buf = srcRgb,
                            width = width,
                            height = height,
                            fx = x + ox * step,
                            fy = y + oy * step,
                            outRgb = tapRgb,
                        )
                        rK = tapRgb[0]
                        gK = tapRgb[1]
                        bK = tapRgb[2]
                    }

                    val yK = lumaR * rK + lumaG * gK + lumaB * bK
                    val dY = yK - yC
                    val dY2 = dY * dY

                    if (lumaNorm > 0f) {
                        val wL = spatialW * exp(-dY2 * inv2SigmaL2)
                        sumY += wL * yK
                        sumWL += wL
                    }
                    if (chromaNorm > 0f) {
                        val wC = spatialW * exp(-dY2 * inv2SigmaEdge2)
                        sumCR += wC * (rK - yK)
                        sumCG += wC * (gK - yK)
                        sumCB += wC * (bK - yK)
                        sumWC += wC
                    }
                }

                val outY = if (lumaNorm > 0f && sumWL > 1e-6f) {
                    yC + ((sumY / sumWL) - yC) * lumaMix
                } else {
                    yC
                }

                val crC = rC - yC
                val cgC = gC - yC
                val cbC = bC - yC
                val outCR: Float
                val outCG: Float
                val outCB: Float
                if (chromaNorm > 0f && sumWC > 1e-6f) {
                    outCR = crC + ((sumCR / sumWC) - crC) * chromaMix
                    outCG = cgC + ((sumCG / sumWC) - cgC) * chromaMix
                    outCB = cbC + ((sumCB / sumWC) - cbC) * chromaMix
                } else {
                    outCR = crC
                    outCG = cgC
                    outCB = cbC
                }

                dstRgb[centerBase] = outY + outCR
                dstRgb[centerBase + 1] = outY + outCG
                dstRgb[centerBase + 2] = outY + outCB
            }
        }
    }

    fun applySharpeningRows(
        srcRgb: FloatArray,
        dstRgb: FloatArray,
        width: Int,
        height: Int,
        startRow: Int,
        endRowExclusive: Int,
        detail: DetailAdjustments,
        workingColorSpace: WorkingColorSpace,
        resolutionScale: Float,
    ) {
        val valid = detail.validated()
        if (!valid.hasSharpening) return

        val step = computeSharpenStepPx(valid, resolutionScale)
        val amount = (valid.sharpening / 100f) * 1.85f
        val maskingNorm = valid.sharpeningMasking / 100f
        val lumaR = workingColorSpace.lumaR
        val lumaG = workingColorSpace.lumaG
        val lumaB = workingColorSpace.lumaB

        val tapRgb = FloatArray(3)
        val safeStart = startRow.coerceIn(0, height)
        val safeEnd = endRowExclusive.coerceIn(safeStart, height)

        for (y in safeStart until safeEnd) {
            val rowOffset = y * width
            val fyMinus = y - step
            val fyCenter = y.toFloat()
            val fyPlus = y + step

            for (x in 0 until width) {
                val centerBase = (rowOffset + x) * 3
                val rC = srcRgb[centerBase]
                val gC = srcRgb[centerBase + 1]
                val bC = srcRgb[centerBase + 2]
                val y11 = lumaR * rC + lumaG * gC + lumaB * bC

                val fxMinus = x - step
                val fxCenter = x.toFloat()
                val fxPlus = x + step

                val y00 = sampleLuma(srcRgb, width, height, fxMinus, fyMinus, lumaR, lumaG, lumaB, tapRgb)
                val y10 = sampleLuma(srcRgb, width, height, fxCenter, fyMinus, lumaR, lumaG, lumaB, tapRgb)
                val y20 = sampleLuma(srcRgb, width, height, fxPlus, fyMinus, lumaR, lumaG, lumaB, tapRgb)

                val y01 = sampleLuma(srcRgb, width, height, fxMinus, fyCenter, lumaR, lumaG, lumaB, tapRgb)
                val y21 = sampleLuma(srcRgb, width, height, fxPlus, fyCenter, lumaR, lumaG, lumaB, tapRgb)

                val y02 = sampleLuma(srcRgb, width, height, fxMinus, fyPlus, lumaR, lumaG, lumaB, tapRgb)
                val y12 = sampleLuma(srcRgb, width, height, fxCenter, fyPlus, lumaR, lumaG, lumaB, tapRgb)
                val y22 = sampleLuma(srcRgb, width, height, fxPlus, fyPlus, lumaR, lumaG, lumaB, tapRgb)

                val yBlur = (4f * y11 + 2f * (y01 + y21 + y10 + y12) + (y00 + y20 + y02 + y22)) * INV_16
                val highPass = y11 - yBlur

                val edgeMask = if (maskingNorm <= 0f) {
                    1f
                } else {
                    val gx = ((y20 + 2f * y21 + y22) - (y00 + 2f * y01 + y02)) * 0.25f
                    val gy = ((y02 + 2f * y12 + y22) - (y00 + 2f * y10 + y20)) * 0.25f
                    val edgeMag = sqrt(gx * gx + gy * gy)
                    val threshold = maskingNorm * 0.22f
                    val softWidth = max(threshold * 0.5f, 0.02f)
                    smoothstep(threshold - softWidth, threshold + softWidth, edgeMag)
                }

                val deltaY = (highPass * amount * edgeMask).coerceIn(-0.35f, 0.35f)
                dstRgb[centerBase] = rC + deltaY
                dstRgb[centerBase + 1] = gC + deltaY
                dstRgb[centerBase + 2] = bC + deltaY
            }
        }
    }

    private fun sampleLuma(
        buf: FloatArray,
        width: Int,
        height: Int,
        fx: Float,
        fy: Float,
        lumaR: Float,
        lumaG: Float,
        lumaB: Float,
        tapRgb: FloatArray,
    ): Float {
        sampleBilinear(buf, width, height, fx, fy, tapRgb)
        return lumaR * tapRgb[0] + lumaG * tapRgb[1] + lumaB * tapRgb[2]
    }

    private fun sampleBilinear(
        buf: FloatArray,
        width: Int,
        height: Int,
        fx: Float,
        fy: Float,
        outRgb: FloatArray,
    ) {
        val cx = fx.coerceIn(0f, (width - 1).toFloat())
        val cy = fy.coerceIn(0f, (height - 1).toFloat())
        val x0 = floor(cx).toInt()
        val y0 = floor(cy).toInt()
        val tx = cx - x0
        val ty = cy - y0

        if (tx == 0f && ty == 0f) {
            val base = (y0 * width + x0) * 3
            outRgb[0] = buf[base]
            outRgb[1] = buf[base + 1]
            outRgb[2] = buf[base + 2]
            return
        }

        val x1 = if (x0 + 1 < width) x0 + 1 else x0
        val y1 = if (y0 + 1 < height) y0 + 1 else y0

        val b00 = (y0 * width + x0) * 3
        val b10 = (y0 * width + x1) * 3
        val b01 = (y1 * width + x0) * 3
        val b11 = (y1 * width + x1) * 3

        val w00 = (1f - tx) * (1f - ty)
        val w10 = tx * (1f - ty)
        val w01 = (1f - tx) * ty
        val w11 = tx * ty

        outRgb[0] = buf[b00] * w00 + buf[b10] * w10 + buf[b01] * w01 + buf[b11] * w11
        outRgb[1] = buf[b00 + 1] * w00 + buf[b10 + 1] * w10 + buf[b01 + 1] * w01 + buf[b11 + 1] * w11
        outRgb[2] = buf[b00 + 2] * w00 + buf[b10 + 2] * w10 + buf[b01 + 2] * w01 + buf[b11 + 2] * w11
    }

    private fun smoothstep(edge0: Float, edge1: Float, x: Float): Float {
        if (edge1 <= edge0) return if (x < edge0) 0f else 1f
        val t = ((x - edge0) / (edge1 - edge0)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    private const val INV_16 = 1f / 16f
}
