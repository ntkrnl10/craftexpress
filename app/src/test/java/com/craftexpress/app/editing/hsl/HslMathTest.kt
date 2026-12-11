package com.craftexpress.app.editing.hsl

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class HslMathTest {

    @Test
    fun bandWeightsSumToOneAndWrapSmoothlyBetweenMagentaAndRed() {
        val weights = FloatArray(HslColorBand.entries.size)
        for (deg in 0 until 360) {
            HslMath.computeBandWeights(deg.toFloat(), weights)
            val sum = weights.sum()
            assertEquals("Partition of unity failed at ${deg}°", 1f, sum, 1e-5f)
        }

        // At Red center (0° and 360°), weight[RED] == 1.0
        HslMath.computeBandWeights(0f, weights)
        assertEquals(1f, weights[HslColorBand.RED.ordinal], 1e-5f)
        HslMath.computeBandWeights(360f, weights)
        assertEquals(1f, weights[HslColorBand.RED.ordinal], 1e-5f)

        // Wraparound continuity: 359° and 1° are symmetric neighbors around Red
        HslMath.computeBandWeights(359f, weights)
        val wRedBefore = weights[HslColorBand.RED.ordinal]
        val wMagBefore = weights[HslColorBand.MAGENTA.ordinal]
        assertTrue(wRedBefore > 0.99f && wMagBefore > 0f && wMagBefore < 0.01f)
    }

    @Test
    fun selectiveBandAdjustmentsTargetMatchingColorsWithoutMutatingNeutralOrOppositeHues() {
        val redBoost = HslAdjustments(
            red = HslBandAdjustment(hue = 50f, saturation = 40f, luminance = 30f),
        )
        val out = FloatArray(3)

        // Neutral gray pixels (black, mid-gray, near-white) remain untouched
        for (level in listOf(0f, 0.25f, 0.5f, 0.85f, 1f)) {
            HslMath.applyHsl(level, level, level, redBoost, out)
            assertEquals(level, out[0], 1e-6f)
            assertEquals(level, out[1], 1e-6f)
            assertEquals(level, out[2], 1e-6f)
        }

        // Pure Blue (240°) has zero Red band weight -> untouched when only Red is modified
        HslMath.applyHsl(0.10f, 0.25f, 0.85f, redBoost, out)
        assertEquals(0.10f, out[0], 1e-5f)
        assertEquals(0.25f, out[1], 1e-5f)
        assertEquals(0.85f, out[2], 1e-5f)

        // Saturated Red shifts hue noticeably toward Orange (+G increases)
        HslMath.applyHsl(0.85f, 0.15f, 0.15f, redBoost, out)
        assertTrue("Expected positive hue shift on red to raise green channel", out[1] > 0.20f)
    }

    @Test
    fun identityHslLeavesArbitraryExtendedRgbUntouched() {
        val out = FloatArray(3)
        HslMath.applyHsl(1.08f, -0.12f, 0.45f, HslAdjustments.Default, out)
        assertEquals(1.08f, out[0], 0f)
        assertEquals(-0.12f, out[1], 0f)
        assertEquals(0.45f, out[2], 0f)
        assertTrue(abs(HslAdjustments.Default.red.hue) == 0f)
    }
}
