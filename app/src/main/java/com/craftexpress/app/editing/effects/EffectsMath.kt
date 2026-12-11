package com.craftexpress.app.editing.effects

import com.craftexpress.app.editing.color.WorkingColorSpace
import com.craftexpress.app.editing.geometry.GeometryAdjustments
import com.craftexpress.app.editing.geometry.GeometryMath
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Pure-Kotlin Presence (Dehaze, Clarity, Texture) and Film FX (Glow, Vignette, Grain)
 * mathematics matching CraftExpress's AGSL shader stages bit-for-bit and strip-for-strip.
 */
object EffectsMath {

    data class CropFrameTransform(
        val r0x: Float,
        val r0y: Float,
        val r0z: Float,
        val r1x: Float,
        val r1y: Float,
        val r1z: Float,
        val frameAspect: Float,
    ) {
        companion object {
            fun identity(width: Int, height: Int): CropFrameTransform {
                val safeW = max(width, 1).toFloat()
                val safeH = max(height, 1).toFloat()
                return CropFrameTransform(
                    r0x = 1f,
                    r0y = 0f,
                    r0z = 0f,
                    r1x = 0f,
                    r1y = 1f,
                    r1z = 0f,
                    frameAspect = (safeW / safeH).coerceAtLeast(1e-3f),
                )
            }
        }
    }

    private const val INV_16 = 1f / 16f
    private const val INV_22 = 1f / 22f
    private const val INV_SQRT_2 = 0.70710677f

    private val GLOW_OFFSET_X = floatArrayOf(
        0f, 1f, -1f, 0f, 0f, 1f, -1f, 1f, -1f, 2f, -2f, 0f, 0f,
    )
    private val GLOW_OFFSET_Y = floatArrayOf(
        0f, 0f, 0f, 1f, -1f, 1f, 1f, -1f, -1f, 0f, 0f, 2f, -2f,
    )
    private val GLOW_WEIGHTS = floatArrayOf(
        4.0f, 2.0f, 2.0f, 2.0f, 2.0f, 1.5f, 1.5f, 1.5f, 1.5f, 1.0f, 1.0f, 1.0f, 1.0f,
    )

    fun computeDehazeStepPx(resolutionScale: Float): Float = 3.0f * resolutionScale

    fun computeClarityStepPx(resolutionScale: Float): Float = 4.0f * resolutionScale

    fun computeTextureStepPx(resolutionScale: Float): Float = 1.25f * resolutionScale

    fun computeGlowStepPx(
        effects: EffectsAdjustments,
        resolutionScale: Float,
    ): Float = (1.5f + (effects.validated().glowRadius / 100f) * 2.5f) * resolutionScale

    fun computeDehazeHaloRows(
        effects: EffectsAdjustments,
        resolutionScale: Float,
    ): Int = if (effects.hasDehaze) ceil(computeDehazeStepPx(resolutionScale)).toInt() else 0

    fun computeClarityHaloRows(
        effects: EffectsAdjustments,
        resolutionScale: Float,
    ): Int = if (effects.hasClarity) ceil(computeClarityStepPx(resolutionScale)).toInt() else 0

    fun computeTextureHaloRows(
        effects: EffectsAdjustments,
        resolutionScale: Float,
    ): Int = if (effects.hasTexture) ceil(computeTextureStepPx(resolutionScale)).toInt() else 0

    fun computeGlowHaloRows(
        effects: EffectsAdjustments,
        resolutionScale: Float,
    ): Int = if (effects.hasGlow) ceil(2f * computeGlowStepPx(effects, resolutionScale)).toInt() else 0

    fun computeTotalHaloRows(
        effects: EffectsAdjustments,
        resolutionScale: Float,
    ): Int = computeDehazeHaloRows(effects, resolutionScale) +
        computeClarityHaloRows(effects, resolutionScale) +
        computeTextureHaloRows(effects, resolutionScale) +
        computeGlowHaloRows(effects, resolutionScale)

    /**
     * Computes a 2x3 affine matrix mapping uncropped normalized source coordinates `(u, v) in [0,1]^2`
     * into the active rotated/flipped/straightened/cropped frame coordinates `(cu, cv) in [0,1]^2`.
     */
    fun computeCropFrameTransform(
        sourceWidth: Int,
        sourceHeight: Int,
        geometry: GeometryAdjustments,
    ): CropFrameTransform {
        if (sourceWidth <= 0 || sourceHeight <= 0) {
            return CropFrameTransform.identity(1, 1)
        }
        val valid = geometry.validated()
        if (valid.isIdentity) {
            return CropFrameTransform.identity(sourceWidth, sourceHeight)
        }

        val quarterTurns = valid.normalizedQuarterTurns
        val (baseW, baseH) = GeometryMath.baseDimensions(sourceWidth, sourceHeight, quarterTurns)
        val crop = GeometryMath.constrainCropToRotatedBounds(
            crop = valid.cropRect,
            baseWidth = baseW,
            baseHeight = baseH,
            straightenDegrees = valid.straightenDegrees,
        )
        val frameAspect = ((crop.width * baseW.toFloat()) / (crop.height * baseH.toFloat()))
            .coerceAtLeast(1e-3f)

        val theta = valid.straightenDegrees * PI.toFloat() / 180f
        val cosT = cos(theta)
        val sinT = sin(theta)
        val flipXSign = if (valid.flipHorizontal) -1f else 1f
        val flipYSign = if (valid.flipVertical) -1f else 1f
        val cropW = crop.width.coerceAtLeast(1e-4f)
        val cropH = crop.height.coerceAtLeast(1e-4f)
        val srcWf = sourceWidth.toFloat()
        val srcHf = sourceHeight.toFloat()
        val baseWf = baseW.toFloat()
        val baseHf = baseH.toFloat()

        fun mapPoint(u: Float, v: Float): Pair<Float, Float> {
            val px = (u - 0.5f) * srcWf
            val py = (v - 0.5f) * srcHf
            val qx: Float
            val qy: Float
            when (quarterTurns) {
                1 -> {
                    qx = -py
                    qy = px
                }
                2 -> {
                    qx = -px
                    qy = -py
                }
                3 -> {
                    qx = py
                    qy = -px
                }
                else -> {
                    qx = px
                    qy = py
                }
            }
            val fx = qx * flipXSign
            val fy = qy * flipYSign
            val rx = fx * cosT - fy * sinT
            val ry = fx * sinT + fy * cosT
            val bu = rx / baseWf + 0.5f
            val bv = ry / baseHf + 0.5f
            val cu = (bu - crop.left) / cropW
            val cv = (bv - crop.top) / cropH
            return cu to cv
        }

        val (oU, oV) = mapPoint(0f, 0f)
        val (xU, xV) = mapPoint(1f, 0f)
        val (yU, yV) = mapPoint(0f, 1f)
        return CropFrameTransform(
            r0x = xU - oU,
            r0y = yU - oU,
            r0z = oU,
            r1x = xV - oV,
            r1y = yV - oV,
            r1z = oV,
            frameAspect = frameAspect,
        )
    }

    fun applyDehazeRows(
        srcRgb: FloatArray,
        dstRgb: FloatArray,
        width: Int,
        height: Int,
        startRow: Int,
        endRowExclusive: Int,
        effects: EffectsAdjustments,
        workingColorSpace: WorkingColorSpace,
        resolutionScale: Float,
    ) {
        val valid = effects.validated()
        if (!valid.hasDehaze) return

        val dehazeNorm = valid.dehaze / 100f
        val step = computeDehazeStepPx(resolutionScale)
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
                val baseIdx = (rowOffset + x) * 3
                val rRaw = srcRgb[baseIdx]
                val gRaw = srcRgb[baseIdx + 1]
                val bRaw = srcRgb[baseIdx + 2]

                val rC = rRaw.coerceIn(0f, 1f)
                val gC = gRaw.coerceIn(0f, 1f)
                val bC = bRaw.coerceIn(0f, 1f)
                val extR = rRaw - rC
                val extG = gRaw - gC
                val extB = bRaw - bC

                val fxMinus = x - step
                val fxCenter = x.toFloat()
                val fxPlus = x + step

                val d00 = sampleDarkChannel(srcRgb, width, height, fxMinus, fyMinus, tapRgb)
                val d10 = sampleDarkChannel(srcRgb, width, height, fxCenter, fyMinus, tapRgb)
                val d20 = sampleDarkChannel(srcRgb, width, height, fxPlus, fyMinus, tapRgb)
                val d01 = sampleDarkChannel(srcRgb, width, height, fxMinus, fyCenter, tapRgb)
                val d11 = min(rC, min(gC, bC))
                val d21 = sampleDarkChannel(srcRgb, width, height, fxPlus, fyCenter, tapRgb)
                val d02 = sampleDarkChannel(srcRgb, width, height, fxMinus, fyPlus, tapRgb)
                val d12 = sampleDarkChannel(srcRgb, width, height, fxCenter, fyPlus, tapRgb)
                val d22 = sampleDarkChannel(srcRgb, width, height, fxPlus, fyPlus, tapRgb)

                val avgDark = (4f * d11 + 2f * (d01 + d21 + d10 + d12) + (d00 + d20 + d02 + d22)) * INV_16
                val minDark = min(
                    min(min(d00, d10), min(d20, d01)),
                    min(min(d11, d21), min(d02, min(d12, d22))),
                )
                val localDark = 0.55f * avgDark + 0.45f * minDark

                var outR: Float
                var outG: Float
                var outB: Float

                if (dehazeNorm > 0f) {
                    val airlight = 0.96f
                    val t = (1f - dehazeNorm * 0.68f * (localDark / airlight)).coerceIn(0.25f, 1f)
                    val invT = 1f / t
                    val resR = (rC - airlight) * invT + airlight
                    val resG = (gC - airlight) * invT + airlight
                    val resB = (bC - airlight) * invT + airlight

                    val lumC = lumaR * rC + lumaG * gC + lumaB * bC
                    val shadowGuard = smoothstep(0f, 0.12f, lumC)
                    val blend = 0.15f + 0.85f * shadowGuard

                    outR = rC + (resR - rC) * blend
                    outG = gC + (resG - gC) * blend
                    outB = bC + (resB - bC) * blend

                    val satBoost = 1f + dehazeNorm * 0.16f * (1f - t)
                    val outLuma = lumaR * outR + lumaG * outG + lumaB * outB
                    outR = (outLuma + (outR - outLuma) * satBoost).coerceIn(0f, 1f)
                    outG = (outLuma + (outG - outLuma) * satBoost).coerceIn(0f, 1f)
                    outB = (outLuma + (outB - outLuma) * satBoost).coerceIn(0f, 1f)
                } else {
                    val mist = (-dehazeNorm) * 0.45f * (0.65f + 0.35f * localDark)
                    outR = rC + (0.92f - rC) * mist
                    outG = gC + (0.92f - gC) * mist
                    outB = bC + (0.92f - bC) * mist
                }

                dstRgb[baseIdx] = outR + extR
                dstRgb[baseIdx + 1] = outG + extG
                dstRgb[baseIdx + 2] = outB + extB
            }
        }
    }

    fun applyClarityRows(
        srcRgb: FloatArray,
        dstRgb: FloatArray,
        width: Int,
        height: Int,
        startRow: Int,
        endRowExclusive: Int,
        effects: EffectsAdjustments,
        workingColorSpace: WorkingColorSpace,
        resolutionScale: Float,
    ) {
        val valid = effects.validated()
        if (!valid.hasClarity) return

        val clarityNorm = valid.clarity / 100f
        val step = computeClarityStepPx(resolutionScale)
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
                val baseIdx = (rowOffset + x) * 3
                val rRaw = srcRgb[baseIdx]
                val gRaw = srcRgb[baseIdx + 1]
                val bRaw = srcRgb[baseIdx + 2]

                val rC = rRaw.coerceIn(0f, 1f)
                val gC = gRaw.coerceIn(0f, 1f)
                val bC = bRaw.coerceIn(0f, 1f)
                val extR = rRaw - rC
                val extG = gRaw - gC
                val extB = bRaw - bC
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
                val midWeight = (4f * y11 * (1f - y11)).coerceIn(0f, 1f)
                val deltaY = ((y11 - yBlur) * clarityNorm * 1.15f * midWeight).coerceIn(-0.28f, 0.28f)

                var outR = rC + deltaY
                var outG = gC + deltaY
                var outB = bC + deltaY

                if (clarityNorm > 0f) {
                    val chromaBoost = 1f + clarityNorm * 0.08f * midWeight
                    val newY = lumaR * outR + lumaG * outG + lumaB * outB
                    outR = newY + (outR - newY) * chromaBoost
                    outG = newY + (outG - newY) * chromaBoost
                    outB = newY + (outB - newY) * chromaBoost
                }

                dstRgb[baseIdx] = outR + extR
                dstRgb[baseIdx + 1] = outG + extG
                dstRgb[baseIdx + 2] = outB + extB
            }
        }
    }

    fun applyTextureRows(
        srcRgb: FloatArray,
        dstRgb: FloatArray,
        width: Int,
        height: Int,
        startRow: Int,
        endRowExclusive: Int,
        effects: EffectsAdjustments,
        workingColorSpace: WorkingColorSpace,
        resolutionScale: Float,
    ) {
        val valid = effects.validated()
        if (!valid.hasTexture) return

        val textureNorm = valid.texture / 100f
        val step = computeTextureStepPx(resolutionScale)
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
                val baseIdx = (rowOffset + x) * 3
                val rRaw = srcRgb[baseIdx]
                val gRaw = srcRgb[baseIdx + 1]
                val bRaw = srcRgb[baseIdx + 2]
                val y11 = lumaR * rRaw + lumaG * gRaw + lumaB * bRaw

                val fxMinus = x - step
                val fxCenter = x.toFloat()
                val fxPlus = x + step

                val y00 = sampleRawLuma(srcRgb, width, height, fxMinus, fyMinus, lumaR, lumaG, lumaB, tapRgb)
                val y10 = sampleRawLuma(srcRgb, width, height, fxCenter, fyMinus, lumaR, lumaG, lumaB, tapRgb)
                val y20 = sampleRawLuma(srcRgb, width, height, fxPlus, fyMinus, lumaR, lumaG, lumaB, tapRgb)
                val y01 = sampleRawLuma(srcRgb, width, height, fxMinus, fyCenter, lumaR, lumaG, lumaB, tapRgb)
                val y21 = sampleRawLuma(srcRgb, width, height, fxPlus, fyCenter, lumaR, lumaG, lumaB, tapRgb)
                val y02 = sampleRawLuma(srcRgb, width, height, fxMinus, fyPlus, lumaR, lumaG, lumaB, tapRgb)
                val y12 = sampleRawLuma(srcRgb, width, height, fxCenter, fyPlus, lumaR, lumaG, lumaB, tapRgb)
                val y22 = sampleRawLuma(srcRgb, width, height, fxPlus, fyPlus, lumaR, lumaG, lumaB, tapRgb)

                val yBlur = (4f * y11 + 2f * (y01 + y21 + y10 + y12) + (y00 + y20 + y02 + y22)) * INV_16
                val highPass = y11 - yBlur
                val edgeGuard = 1f / (1f + abs(highPass) * 6f)
                val deltaY = (highPass * textureNorm * 1.20f * edgeGuard).coerceIn(-0.22f, 0.22f)

                dstRgb[baseIdx] = rRaw + deltaY
                dstRgb[baseIdx + 1] = gRaw + deltaY
                dstRgb[baseIdx + 2] = bRaw + deltaY
            }
        }
    }

    fun applyGlowRows(
        srcRgb: FloatArray,
        dstRgb: FloatArray,
        width: Int,
        height: Int,
        startRow: Int,
        endRowExclusive: Int,
        effects: EffectsAdjustments,
        workingColorSpace: WorkingColorSpace,
        resolutionScale: Float,
    ) {
        val valid = effects.validated()
        if (!valid.hasGlow) return

        val step = computeGlowStepPx(valid, resolutionScale)
        val strength = (valid.glowAmount / 100f) * 0.72f
        val lumaR = workingColorSpace.lumaR
        val lumaG = workingColorSpace.lumaG
        val lumaB = workingColorSpace.lumaB
        val tapRgb = FloatArray(3)

        val safeStart = startRow.coerceIn(0, height)
        val safeEnd = endRowExclusive.coerceIn(safeStart, height)

        for (y in safeStart until safeEnd) {
            val rowOffset = y * width
            for (x in 0 until width) {
                val baseIdx = (rowOffset + x) * 3
                val rRaw = srcRgb[baseIdx]
                val gRaw = srcRgb[baseIdx + 1]
                val bRaw = srcRgb[baseIdx + 2]

                val rC = rRaw.coerceIn(0f, 1f)
                val gC = gRaw.coerceIn(0f, 1f)
                val bC = bRaw.coerceIn(0f, 1f)
                val extR = rRaw - rC
                val extG = gRaw - gC
                val extB = bRaw - bC

                var sumR = 0f
                var sumG = 0f
                var sumB = 0f

                for (t in GLOW_WEIGHTS.indices) {
                    val ox = GLOW_OFFSET_X[t]
                    val oy = GLOW_OFFSET_Y[t]
                    val w = GLOW_WEIGHTS[t]

                    val rK: Float
                    val gK: Float
                    val bK: Float
                    if (ox == 0f && oy == 0f) {
                        rK = rC
                        gK = gC
                        bK = bC
                    } else {
                        sampleBilinear(srcRgb, width, height, x + ox * step, y + oy * step, tapRgb)
                        rK = tapRgb[0].coerceIn(0f, 1f)
                        gK = tapRgb[1].coerceIn(0f, 1f)
                        bK = tapRgb[2].coerceIn(0f, 1f)
                    }

                    val yK = lumaR * rK + lumaG * gK + lumaB * bK
                    val hiW = smoothstep(0.52f, 0.92f, yK) * w
                    sumR += rK * hiW
                    sumG += gK * hiW
                    sumB += bK * hiW
                }

                val bR = (sumR * INV_22 * strength).coerceIn(0f, 0.95f)
                val bG = (sumG * INV_22 * strength).coerceIn(0f, 0.95f)
                val bB = (sumB * INV_22 * strength).coerceIn(0f, 0.95f)

                dstRgb[baseIdx] = (1f - (1f - rC) * (1f - bR)) + extR
                dstRgb[baseIdx + 1] = (1f - (1f - gC) * (1f - bG)) + extG
                dstRgb[baseIdx + 2] = (1f - (1f - bC) * (1f - bB)) + extB
            }
        }
    }

    fun applyFinishingRows(
        rgb: FloatArray,
        width: Int,
        readRows: Int,
        interiorStartRow: Int,
        interiorRows: Int,
        globalStartRow: Int,
        fullImageHeight: Int,
        effects: EffectsAdjustments,
        workingColorSpace: WorkingColorSpace,
        cropTransform: CropFrameTransform,
    ) {
        val valid = effects.validated()
        if (!valid.hasFinishingEffects) return

        val hasVignette = valid.hasVignette
        val hasGrain = valid.hasGrain
        val vignetteAmt = valid.vignetteAmount / 100f
        val midpoint = 0.15f + (valid.vignetteMidpoint / 100f) * 0.75f
        val feather = 0.08f + (valid.vignetteFeather / 100f) * 0.65f
        val inner = max(midpoint - feather * 0.5f, 0f)
        val outer = max(min(midpoint + feather * 0.5f, 1.35f), inner + 0.01f)

        val grainFreq = 950f + (valid.grainSize / 100f) * (220f - 950f)
        val grainStrength = (valid.grainAmount / 100f) * 0.18f
        val aspect = cropTransform.frameAspect.coerceAtLeast(1e-3f)
        val scaleGx = grainFreq * if (aspect >= 1f) 1f else aspect
        val scaleGy = grainFreq * if (aspect >= 1f) (1f / aspect) else 1f

        val lumaR = workingColorSpace.lumaR
        val lumaG = workingColorSpace.lumaG
        val lumaB = workingColorSpace.lumaB
        val safeFullH = max(fullImageHeight, 1).toFloat()
        val safeW = max(width, 1).toFloat()

        val safeOutEnd = min(interiorRows, readRows - interiorStartRow).coerceAtLeast(0)
        for (outRow in 0 until safeOutEnd) {
            val localRow = interiorStartRow + outRow
            val rowOffset = localRow * width
            val v = (globalStartRow + outRow + 0.5f) / safeFullH

            for (x in 0 until width) {
                val baseIdx = (rowOffset + x) * 3
                var r = rgb[baseIdx]
                var g = rgb[baseIdx + 1]
                var b = rgb[baseIdx + 2]

                val u = (x + 0.5f) / safeW
                val cu = cropTransform.r0x * u + cropTransform.r0y * v + cropTransform.r0z
                val cv = cropTransform.r1x * u + cropTransform.r1y * v + cropTransform.r1z

                if (hasVignette) {
                    val dx = cu * 2f - 1f
                    val dy = cv * 2f - 1f
                    val dist = sqrt(dx * dx + dy * dy) * INV_SQRT_2
                    val mask = smoothstep(inner, outer, dist)

                    if (vignetteAmt < 0f) {
                        val gain = 2f.pow(vignetteAmt * 2.1f * mask)
                        r *= gain
                        g *= gain
                        b *= gain
                    } else {
                        val lift = vignetteAmt * 0.42f * mask
                        val extR = r - r.coerceIn(0f, 1f)
                        val extG = g - g.coerceIn(0f, 1f)
                        val extB = b - b.coerceIn(0f, 1f)
                        val br = r.coerceIn(0f, 1f)
                        val bg = g.coerceIn(0f, 1f)
                        val bb = b.coerceIn(0f, 1f)
                        r = br + (1f - br) * lift + extR
                        g = bg + (1f - bg) * lift + extG
                        b = bb + (1f - bb) * lift + extB
                    }
                }

                if (hasGrain) {
                    val gx = cu * scaleGx
                    val gy = cv * scaleGy
                    val n = 0.72f * valueNoise(gx, gy) +
                        0.28f * valueNoise(gx * 2.03f + 17.3f, gy * 2.03f + 31.7f) - 0.5f
                    val br = r.coerceIn(0f, 1f)
                    val bg = g.coerceIn(0f, 1f)
                    val bb = b.coerceIn(0f, 1f)
                    val y = lumaR * br + lumaG * bg + lumaB * bb
                    val lumaWeight = 0.25f + 0.75f * (4f * y * (1f - y)).coerceIn(0f, 1f)
                    val delta = n * grainStrength * lumaWeight
                    r += delta
                    g += delta
                    b += delta
                }

                rgb[baseIdx] = r
                rgb[baseIdx + 1] = g
                rgb[baseIdx + 2] = b
            }
        }
    }

    private fun sampleDarkChannel(
        buf: FloatArray,
        width: Int,
        height: Int,
        fx: Float,
        fy: Float,
        tapRgb: FloatArray,
    ): Float {
        sampleBilinear(buf, width, height, fx, fy, tapRgb)
        val r = tapRgb[0].coerceIn(0f, 1f)
        val g = tapRgb[1].coerceIn(0f, 1f)
        val b = tapRgb[2].coerceIn(0f, 1f)
        return min(r, min(g, b))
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
        val r = tapRgb[0].coerceIn(0f, 1f)
        val g = tapRgb[1].coerceIn(0f, 1f)
        val b = tapRgb[2].coerceIn(0f, 1f)
        return lumaR * r + lumaG * g + lumaB * b
    }

    private fun sampleRawLuma(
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

    private fun valueNoise(px: Float, py: Float): Float {
        val ix = floor(px)
        val iy = floor(py)
        val fx = px - ix
        val fy = py - iy
        val ux = fx * fx * (3f - 2f * fx)
        val uy = fy * fy * (3f - 2f * fy)

        val n00 = hash12(ix, iy)
        val n10 = hash12(ix + 1f, iy)
        val n01 = hash12(ix, iy + 1f)
        val n11 = hash12(ix + 1f, iy + 1f)

        val nx0 = n00 + (n10 - n00) * ux
        val nx1 = n01 + (n11 - n01) * ux
        return nx0 + (nx1 - nx0) * uy
    }

    private fun hash12(px: Float, py: Float): Float {
        var p3x = fract(px * 0.1031f)
        var p3y = fract(py * 0.1031f)
        var p3z = fract(px * 0.1031f)
        val dotVal = p3x * (p3y + 33.33f) + p3y * (p3z + 33.33f) + p3z * (p3x + 33.33f)
        p3x += dotVal
        p3y += dotVal
        p3z += dotVal
        return fract((p3x + p3y) * p3z)
    }

    private fun fract(x: Float): Float = x - floor(x)

    private fun smoothstep(edge0: Float, edge1: Float, x: Float): Float {
        if (edge1 <= edge0) return if (x < edge0) 0f else 1f
        val t = ((x - edge0) / (edge1 - edge0)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }
}
