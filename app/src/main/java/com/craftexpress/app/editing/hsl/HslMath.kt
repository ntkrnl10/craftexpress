package com.craftexpress.app.editing.hsl

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min

/**
 * Pure-Kotlin 8-band HSL / Color Mixer math matching CraftExpress's AGSL shader stage.
 *
 * Uses a C1-continuous raised-cosine partition of unity around the 360-degree hue wheel
 * with smooth low-chroma attenuation to keep neutral grays clean.
 */
object HslMath {

    private const val CHROMA_FLOOR = 0.015f
    private const val CHROMA_CEIL = 0.08f
    private const val MAX_HUE_SHIFT_DEGREES = 30f
    private const val MAX_LUM_SHIFT = 0.30f

    fun computeBandWeights(
        hueDegrees: Float,
        outWeights: FloatArray,
    ) {
        outWeights.fill(0f)
        val h = ((hueDegrees % 360f) + 360f) % 360f
        val bands = HslColorBand.entries
        val count = bands.size

        for (i in 0 until count) {
            val start = bands[i].centerDegrees
            val nextIdx = (i + 1) % count
            val end = if (nextIdx == 0) 360f else bands[nextIdx].centerDegrees
            if (h >= start && h < end) {
                val t = ((h - start) / (end - start)).coerceIn(0f, 1f)
                val wNext = 0.5f - 0.5f * cos(PI.toFloat() * t)
                val wCurr = 1f - wNext
                outWeights[i] = wCurr
                outWeights[nextIdx] = wNext
                return
            }
        }
        outWeights[0] = 1f
    }

    fun applyHsl(
        rIn: Float,
        gIn: Float,
        bIn: Float,
        hsl: HslAdjustments,
        outRgb: FloatArray,
    ) {
        if (hsl.isIdentity) {
            outRgb[0] = rIn
            outRgb[1] = gIn
            outRgb[2] = bIn
            return
        }

        val r = rIn.coerceIn(0f, 1f)
        val g = gIn.coerceIn(0f, 1f)
        val b = bIn.coerceIn(0f, 1f)
        val extR = rIn - r
        val extG = gIn - g
        val extB = bIn - b

        val maxC = max(r, max(g, b))
        val minC = min(r, min(g, b))
        val delta = maxC - minC
        val chromaMask = smoothstep(CHROMA_FLOOR, CHROMA_CEIL, delta)
        if (chromaMask <= 1e-5f) {
            outRgb[0] = rIn
            outRgb[1] = gIn
            outRgb[2] = bIn
            return
        }

        val lum = (maxC + minC) * 0.5f
        val sat = if (delta <= 1e-6f) {
            0f
        } else {
            val denom = (1f - abs(2f * lum - 1f)).coerceAtLeast(1e-5f)
            (delta / denom).coerceIn(0f, 1f)
        }

        var hue = when (maxC) {
            r -> 60f * (((g - b) / delta) % 6f)
            g -> 60f * (((b - r) / delta) + 2f)
            else -> 60f * (((r - g) / delta) + 4f)
        }
        if (hue < 0f) hue += 360f

        val (idx0, idx1, w0, w1) = bandInterpolation(hue)
        val band0 = hsl[HslColorBand.entries[idx0]]
        val band1 = hsl[HslColorBand.entries[idx1]]

        val hueNorm = (band0.hue * w0 + band1.hue * w1) / 100f
        val satNorm = (band0.saturation * w0 + band1.saturation * w1) / 100f
        val lumNorm = (band0.luminance * w0 + band1.luminance * w1) / 100f

        val newHue = ((hue + hueNorm * MAX_HUE_SHIFT_DEGREES * chromaMask) % 360f + 360f) % 360f
        val newSat = (sat * (1f + satNorm * chromaMask)).coerceIn(0f, 1f)
        val lumBell = (4f * lum * (1f - lum)).coerceIn(0f, 1f) * chromaMask
        val newLum = (lum + lumNorm * MAX_LUM_SHIFT * lumBell).coerceIn(0f, 1f)

        hslToRgb(newHue, newSat, newLum, outRgb)
        outRgb[0] += extR
        outRgb[1] += extG
        outRgb[2] += extB
    }

    private data class BandWeightPair(
        val idx0: Int,
        val idx1: Int,
        val w0: Float,
        val w1: Float,
    )

    private fun bandInterpolation(hueDegrees: Float): BandWeightPair {
        val h = ((hueDegrees % 360f) + 360f) % 360f
        val bands = HslColorBand.entries
        val count = bands.size
        for (i in 0 until count) {
            val start = bands[i].centerDegrees
            val nextIdx = (i + 1) % count
            val end = if (nextIdx == 0) 360f else bands[nextIdx].centerDegrees
            if (h >= start && h < end) {
                val t = ((h - start) / (end - start)).coerceIn(0f, 1f)
                val wNext = 0.5f - 0.5f * cos(PI.toFloat() * t)
                return BandWeightPair(i, nextIdx, 1f - wNext, wNext)
            }
        }
        return BandWeightPair(0, 1, 1f, 0f)
    }

    private fun hslToRgb(
        hue: Float,
        sat: Float,
        lum: Float,
        outRgb: FloatArray,
    ) {
        if (sat <= 1e-6f) {
            outRgb[0] = lum
            outRgb[1] = lum
            outRgb[2] = lum
            return
        }
        val c = (1f - abs(2f * lum - 1f)) * sat
        val hp = ((hue % 360f) + 360f) % 360f / 60f
        val x = c * (1f - abs((hp % 2f) - 1f))
        val m = lum - c * 0.5f

        val r1: Float
        val g1: Float
        val b1: Float
        when {
            hp < 1f -> { r1 = c; g1 = x; b1 = 0f }
            hp < 2f -> { r1 = x; g1 = c; b1 = 0f }
            hp < 3f -> { r1 = 0f; g1 = c; b1 = x }
            hp < 4f -> { r1 = 0f; g1 = x; b1 = c }
            hp < 5f -> { r1 = x; g1 = 0f; b1 = c }
            else -> { r1 = c; g1 = 0f; b1 = x }
        }
        outRgb[0] = r1 + m
        outRgb[1] = g1 + m
        outRgb[2] = b1 + m
    }

    private fun smoothstep(edge0: Float, edge1: Float, x: Float): Float {
        val t = ((x - edge0) / (edge1 - edge0)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }
}
