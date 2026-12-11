package com.craftexpress.app.editing.grading

import com.craftexpress.app.editing.color.WorkingColorSpace
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class ColorGradingMathTest {

    @Test
    fun identityBypassEvenWithNonZeroHueAndDefaultBlending() {
        val grading = ColorGradingAdjustments(
            shadows = ColorWheelAdjustment(hue = 210f, saturation = 0f, luminance = 0f),
            midtones = ColorWheelAdjustment(hue = 45f, saturation = 0f, luminance = 0f),
            highlights = ColorWheelAdjustment(hue = 120f, saturation = 0f, luminance = 0f),
            blending = 80f,
            balance = 25f,
        )
        assertTrue(grading.isIdentity)

        val compiled = ColorGradingMath.compile(grading, WorkingColorSpace.DISPLAY_P3)
        assertTrue(compiled.isIdentity)

        val outRgb = FloatArray(3)
        val weights = FloatArray(3)
        ColorGradingMath.applyColorGrading(
            rIn = 0.62f,
            gIn = 0.41f,
            bIn = 0.78f,
            compiled = compiled,
            allowExtendedRange = true,
            outRgb = outRgb,
            scratchWeights = weights,
        )
        assertEquals(0.62f, outRgb[0], 0f)
        assertEquals(0.41f, outRgb[1], 0f)
        assertEquals(0.78f, outRgb[2], 0f)
    }

    @Test
    fun zoneIsolationAppliesTintAndLuminanceSeparatelyAtLowBlending() {
        val weights = FloatArray(3)
        val shadowOnly = ColorGradingAdjustments(
            shadows = ColorWheelAdjustment(hue = 240f, saturation = 100f, luminance = 0f),
            blending = 0f,
            balance = 0f,
        )
        assertFalse(shadowOnly.isIdentity)
        val compiled = ColorGradingMath.compile(shadowOnly, WorkingColorSpace.SRGB)

        val darkOut = FloatArray(3)
        ColorGradingMath.applyColorGrading(0.10f, 0.10f, 0.10f, compiled, false, darkOut, weights)
        val brightOut = FloatArray(3)
        ColorGradingMath.applyColorGrading(0.90f, 0.90f, 0.90f, compiled, false, brightOut, weights)

        // Blue shadows push B > R on dark tone, leaving bright highlight untouched
        assertTrue(darkOut[2] > darkOut[0])
        assertEquals(0.90f, brightOut[0], 1e-5f)
        assertEquals(0.90f, brightOut[2], 1e-5f)

        val midOnly = ColorGradingAdjustments(
            midtones = ColorWheelAdjustment(hue = 0f, saturation = 100f, luminance = 0f),
            blending = 0f,
        )
        val midOut = FloatArray(3)
        ColorGradingMath.applyColorGrading(
            0.50f,
            0.50f,
            0.50f,
            ColorGradingMath.compile(midOnly),
            false,
            midOut,
            weights,
        )
        assertTrue(midOut[0] > midOut[2])

        val highOnly = ColorGradingAdjustments(
            highlights = ColorWheelAdjustment(hue = 120f, saturation = 100f, luminance = 0f),
            blending = 0f,
        )
        val hiDarkOut = FloatArray(3)
        val hiBrightOut = FloatArray(3)
        val compiledHi = ColorGradingMath.compile(highOnly)
        ColorGradingMath.applyColorGrading(0.10f, 0.10f, 0.10f, compiledHi, false, hiDarkOut, weights)
        ColorGradingMath.applyColorGrading(0.88f, 0.88f, 0.88f, compiledHi, false, hiBrightOut, weights)
        assertTrue(hiBrightOut[1] > hiBrightOut[0])
        assertEquals(0.10f, hiDarkOut[1], 1e-5f)
    }

    @Test
    fun blendingAndBalanceControlNormalizedZoneWeights() {
        val lowBlend = FloatArray(3)
        val highBlend = FloatArray(3)
        ColorGradingMath.computeZoneWeights(0.20f, blending = 0f, balance = 0f, outWeights = lowBlend)
        ColorGradingMath.computeZoneWeights(0.20f, blending = 100f, balance = 0f, outWeights = highBlend)

        assertEquals(1f, lowBlend.sum(), 1e-5f)
        assertEquals(1f, highBlend.sum(), 1e-5f)
        // High blending softens transitions by pulling more midtone overlap at luma=0.20
        assertTrue(highBlend[1] > lowBlend[1])

        val negBalance = FloatArray(3)
        val posBalance = FloatArray(3)
        ColorGradingMath.computeZoneWeights(0.50f, blending = 50f, balance = -100f, outWeights = negBalance)
        ColorGradingMath.computeZoneWeights(0.50f, blending = 50f, balance = 100f, outWeights = posBalance)

        // Negative balance emphasizes shadows more at mid-luma; positive emphasizes highlights more
        assertTrue(negBalance[0] > posBalance[0])
        assertTrue(posBalance[2] > negBalance[2])
    }

    @Test
    fun extendedDisplayP3HeadroomIsPreserved() {
        val grading = ColorGradingAdjustments(
            midtones = ColorWheelAdjustment(hue = 30f, saturation = 60f, luminance = 25f),
        )
        val compiled = ColorGradingMath.compile(grading, WorkingColorSpace.DISPLAY_P3)
        val outRgb = FloatArray(3)
        val weights = FloatArray(3)

        ColorGradingMath.applyColorGrading(
            rIn = 1.20f,
            gIn = 0.50f,
            bIn = -0.10f,
            compiled = compiled,
            allowExtendedRange = true,
            outRgb = outRgb,
            scratchWeights = weights,
        )

        assertTrue(outRgb[0] > 1.05f)
        assertTrue(abs(outRgb[2] - (-0.10f)) < 0.35f)
        assertTrue(outRgb[2] < 0f)
    }
}
