package com.craftexpress.app.editing.grading

import com.craftexpress.app.editing.color.WorkingColorSpace
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.pow

/**
 * Pure-Kotlin 3-way Color Grading mathematics matching CraftExpress's AGSL shader stage.
 */
object ColorGradingMath {

    private const val MAX_TINT_STRENGTH = 0.30f
    private const val MAX_LUMA_SHIFT = 0.22f

    class CompiledColorGrading(
        adjustments: ColorGradingAdjustments,
        workingColorSpace: WorkingColorSpace,
    ) {
        val lumaR: Float = workingColorSpace.lumaR
        val lumaG: Float = workingColorSpace.lumaG
        val lumaB: Float = workingColorSpace.lumaB
        val isIdentity: Boolean

        val shadowTintR: Float
        val shadowTintG: Float
        val shadowTintB: Float
        val midtoneTintR: Float
        val midtoneTintG: Float
        val midtoneTintB: Float
        val highlightTintR: Float
        val highlightTintG: Float
        val highlightTintB: Float

        val shadowLum: Float
        val midtoneLum: Float
        val highlightLum: Float

        val blending: Float
        val balance: Float

        init {
            val valid = adjustments.validated()
            isIdentity = valid.isIdentity
            blending = valid.blending
            balance = valid.balance

            val sTint = computeTintVector(valid.shadows, lumaR, lumaG, lumaB)
            shadowTintR = sTint[0]
            shadowTintG = sTint[1]
            shadowTintB = sTint[2]
            shadowLum = (valid.shadows.luminance / 100f) * MAX_LUMA_SHIFT

            val mTint = computeTintVector(valid.midtones, lumaR, lumaG, lumaB)
            midtoneTintR = mTint[0]
            midtoneTintG = mTint[1]
            midtoneTintB = mTint[2]
            midtoneLum = (valid.midtones.luminance / 100f) * MAX_LUMA_SHIFT

            val hTint = computeTintVector(valid.highlights, lumaR, lumaG, lumaB)
            highlightTintR = hTint[0]
            highlightTintG = hTint[1]
            highlightTintB = hTint[2]
            highlightLum = (valid.highlights.luminance / 100f) * MAX_LUMA_SHIFT
        }
    }

    fun compile(
        adjustments: ColorGradingAdjustments,
        workingColorSpace: WorkingColorSpace = WorkingColorSpace.SRGB,
    ): CompiledColorGrading = CompiledColorGrading(adjustments, workingColorSpace)

    fun computeZoneWeights(
        luma: Float,
        blending: Float,
        balance: Float,
        outWeights: FloatArray,
    ) {
        val y = luma.coerceIn(0f, 1f)
        val balanceNorm = (balance / 100f).coerceIn(-1f, 1f)
        val yb = when {
            y <= 0f -> 0f
            y >= 1f -> 1f
            else -> y.pow(2f.pow(-balanceNorm))
        }

        val blendNorm = (blending / 100f).coerceIn(0f, 1f)
        val shadowCore = 0.15f * (1f - blendNorm)
        val shadowEnd = 0.25f + 0.35f * blendNorm
        val highlightStart = 0.75f - 0.35f * blendNorm
        val highlightCore = 1f - 0.15f * (1f - blendNorm)

        val wS = 1f - smoothstep(shadowCore, shadowEnd, yb)
        val wH = smoothstep(highlightStart, highlightCore, yb)
        val midBase = (4f * yb * (1f - yb)).coerceIn(0f, 1f)
        val midPower = 1.6f - 0.9f * blendNorm
        val wM = if (midBase <= 0f) 0f else midBase.pow(midPower)

        val sum = max(wS + wM + wH, 1e-5f)
        outWeights[0] = wS / sum
        outWeights[1] = wM / sum
        outWeights[2] = wH / sum
    }

    fun applyColorGrading(
        rIn: Float,
        gIn: Float,
        bIn: Float,
        compiled: CompiledColorGrading,
        allowExtendedRange: Boolean,
        outRgb: FloatArray,
        scratchWeights: FloatArray,
    ) {
        if (compiled.isIdentity) {
            outRgb[0] = rIn
            outRgb[1] = gIn
            outRgb[2] = bIn
            return
        }

        val baseR = rIn.coerceIn(0f, 1f)
        val baseG = gIn.coerceIn(0f, 1f)
        val baseB = bIn.coerceIn(0f, 1f)
        val extR = rIn - baseR
        val extG = gIn - baseG
        val extB = bIn - baseB

        val y = compiled.lumaR * baseR + compiled.lumaG * baseG + compiled.lumaB * baseB
        computeZoneWeights(y, compiled.blending, compiled.balance, scratchWeights)
        val wS = scratchWeights[0]
        val wM = scratchWeights[1]
        val wH = scratchWeights[2]

        val tintR = wS * compiled.shadowTintR + wM * compiled.midtoneTintR + wH * compiled.highlightTintR
        val tintG = wS * compiled.shadowTintG + wM * compiled.midtoneTintG + wH * compiled.highlightTintG
        val tintB = wS * compiled.shadowTintB + wM * compiled.midtoneTintB + wH * compiled.highlightTintB

        val lumDelta = wS * compiled.shadowLum + wM * compiled.midtoneLum + wH * compiled.highlightLum
        val lumBell = smoothstep(0f, 0.04f, y) * (1f - smoothstep(0.96f, 1f, y))
        val tintEnv = 0.25f + 0.75f * (4f * y * (1f - y)).coerceIn(0f, 1f)

        var gR = baseR + lumDelta * lumBell + tintR * tintEnv
        var gG = baseG + lumDelta * lumBell + tintG * tintEnv
        var gB = baseB + lumDelta * lumBell + tintB * tintEnv

        if (!allowExtendedRange) {
            gR = gR.coerceIn(0f, 1f)
            gG = gG.coerceIn(0f, 1f)
            gB = gB.coerceIn(0f, 1f)
        }

        outRgb[0] = gR + extR
        outRgb[1] = gG + extG
        outRgb[2] = gB + extB
    }

    private fun computeTintVector(
        wheel: ColorWheelAdjustment,
        lumaR: Float,
        lumaG: Float,
        lumaB: Float,
    ): FloatArray {
        if (wheel.saturation <= 0f) return floatArrayOf(0f, 0f, 0f)

        val hp = (((wheel.hue % 360f) + 360f) % 360f) / 60f
        val x = 1f - abs((hp % 2f) - 1f)
        val hr: Float
        val hg: Float
        val hb: Float
        when {
            hp < 1f -> {
                hr = 1f
                hg = x
                hb = 0f
            }
            hp < 2f -> {
                hr = x
                hg = 1f
                hb = 0f
            }
            hp < 3f -> {
                hr = 0f
                hg = 1f
                hb = x
            }
            hp < 4f -> {
                hr = 0f
                hg = x
                hb = 1f
            }
            hp < 5f -> {
                hr = x
                hg = 0f
                hb = 1f
            }
            else -> {
                hr = 1f
                hg = 0f
                hb = x
            }
        }

        val hueLuma = lumaR * hr + lumaG * hg + lumaB * hb
        val scale = (wheel.saturation / 100f).coerceIn(0f, 1f) * MAX_TINT_STRENGTH
        return floatArrayOf(
            (hr - hueLuma) * scale,
            (hg - hueLuma) * scale,
            (hb - hueLuma) * scale,
        )
    }

    private fun smoothstep(edge0: Float, edge1: Float, x: Float): Float {
        if (edge1 <= edge0) return if (x < edge0) 0f else 1f
        val t = ((x - edge0) / (edge1 - edge0)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }
}
