package com.craftexpress.app.editing.pipeline

import com.craftexpress.app.editing.color.WorkingColorSpace
import com.craftexpress.app.editing.curve.CurvePoint
import com.craftexpress.app.editing.curve.ToneCurveAdjustments
import com.craftexpress.app.editing.detail.DetailAdjustments
import com.craftexpress.app.editing.grading.ColorGradingAdjustments
import com.craftexpress.app.editing.grading.ColorWheelAdjustment
import com.craftexpress.app.editing.hsl.HslAdjustments
import com.craftexpress.app.editing.hsl.HslBandAdjustment
import com.craftexpress.app.editing.model.AdjustmentParameter
import com.craftexpress.app.editing.model.EditAdjustments
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AdjustmentMathTest {

    @Test
    fun defaultAdjustmentsPreservePixelsExactlyIncludingAlpha() {
        val source = intArrayOf(
            argb(255, 0, 0, 0),
            argb(128, 64, 128, 192),
            argb(255, 255, 255, 255),
            argb(0, 12, 34, 56),
        )
        val originalCopy = source.copyOf()
        val destination = IntArray(source.size)

        CpuPixelEditProcessor.processArgbBuffer(source, destination, EditAdjustments.Default)

        assertArrayEquals(originalCopy, source)
        assertArrayEquals(source, destination)
    }

    @Test
    fun nonDestructiveRenderingIsReproducibleAndLeavesSourceUntouched() {
        val source = intArrayOf(
            argb(255, 40, 80, 120),
            argb(255, 180, 140, 90),
            argb(200, 220, 220, 220),
        )
        val originalSnapshot = source.copyOf()
        val configA = EditAdjustments(exposure = 0.75f, contrast = 20f, vibrance = 30f)
        val configB = EditAdjustments(exposure = -1.5f, saturation = -80f, temperature = 45f)

        val outA1 = IntArray(source.size)
        val outB = IntArray(source.size)
        val outA2 = IntArray(source.size)

        CpuPixelEditProcessor.processArgbBuffer(source, outA1, configA)
        CpuPixelEditProcessor.processArgbBuffer(source, outB, configB)
        CpuPixelEditProcessor.processArgbBuffer(source, outA2, configA)

        assertArrayEquals(originalSnapshot, source)
        assertArrayEquals(outA1, outA2)
    }

    @Test
    fun exposureDoublesAndHalvesLinearLuminance() {
        val midGray = 0.5f
        val baseLinear = AdjustmentMath.srgbToLinear(midGray)

        val plusOneOut = processSingle(midGray, midGray, midGray, EditAdjustments(exposure = 1f))
        val minusOneOut = processSingle(midGray, midGray, midGray, EditAdjustments(exposure = -1f))

        assertEquals(baseLinear * 2f, AdjustmentMath.srgbToLinear(plusOneOut[0]), 0.005f)
        assertEquals(baseLinear * 0.5f, AdjustmentMath.srgbToLinear(minusOneOut[0]), 0.005f)
    }

    @Test
    fun brightnessLiftsAndDarkensMidtonesWhileAnchoringEndpoints() {
        val liftedMid = processSingle(0.5f, 0.5f, 0.5f, EditAdjustments(brightness = 60f))
        val darkenedMid = processSingle(0.5f, 0.5f, 0.5f, EditAdjustments(brightness = -60f))
        val blackOut = processSingle(0f, 0f, 0f, EditAdjustments(brightness = 80f))
        val whiteOut = processSingle(1f, 1f, 1f, EditAdjustments(brightness = -80f))

        assertTrue(liftedMid[0] > 0.5f)
        assertTrue(darkenedMid[0] < 0.5f)
        assertEquals(0f, blackOut[0], 1e-4f)
        assertEquals(1f, whiteOut[0], 1e-4f)
    }

    @Test
    fun contrastExpandsOrCompressesToneSeparationAroundMidpoint() {
        val highContrast = EditAdjustments(contrast = 75f)
        val lowContrast = EditAdjustments(contrast = -75f)

        val darkHigh = processSingle(0.25f, 0.25f, 0.25f, highContrast)[0]
        val brightHigh = processSingle(0.75f, 0.75f, 0.75f, highContrast)[0]
        val darkLow = processSingle(0.25f, 0.25f, 0.25f, lowContrast)[0]
        val brightLow = processSingle(0.75f, 0.75f, 0.75f, lowContrast)[0]

        assertTrue(darkHigh < 0.25f)
        assertTrue(brightHigh > 0.75f)
        assertTrue(darkLow > 0.25f)
        assertTrue(brightLow < 0.75f)
    }

    @Test
    fun highlightsAndWhitesTargetUpperTonesMoreThanShadows() {
        val hiReduce = EditAdjustments(highlights = -80f)
        val shadowPixel = processSingle(0.15f, 0.15f, 0.15f, hiReduce)[0]
        val highlightPixel = processSingle(0.88f, 0.88f, 0.88f, hiReduce)[0]

        assertEquals(0.15f, shadowPixel, 0.005f)
        assertTrue(highlightPixel < 0.75f)

        val whitesBoost = EditAdjustments(whites = 80f)
        val midtoneAfterWhites = processSingle(0.35f, 0.35f, 0.35f, whitesBoost)[0]
        val nearWhiteAfterWhites = processSingle(0.85f, 0.85f, 0.85f, whitesBoost)[0]

        assertEquals(0.35f, midtoneAfterWhites, 0.005f)
        assertTrue(nearWhiteAfterWhites > 0.90f)
    }

    @Test
    fun shadowsAndBlacksTargetLowerTonesMoreThanHighlights() {
        val shadowLift = EditAdjustments(shadows = 80f)
        val darkAfterShadowLift = processSingle(0.18f, 0.18f, 0.18f, shadowLift)[0]
        val brightAfterShadowLift = processSingle(0.85f, 0.85f, 0.85f, shadowLift)[0]

        assertTrue(darkAfterShadowLift > 0.30f)
        assertEquals(0.85f, brightAfterShadowLift, 0.005f)

        val blackLift = EditAdjustments(blacks = 80f)
        val nearBlackAfterLift = processSingle(0.05f, 0.05f, 0.05f, blackLift)[0]
        val midAfterBlackLift = processSingle(0.55f, 0.55f, 0.55f, blackLift)[0]

        assertTrue(nearBlackAfterLift > 0.18f)
        assertEquals(0.55f, midAfterBlackLift, 0.005f)
    }

    @Test
    fun temperatureAndTintShiftExpectedColorAxes() {
        val warm = processSingle(0.5f, 0.5f, 0.5f, EditAdjustments(temperature = 70f))
        val cool = processSingle(0.5f, 0.5f, 0.5f, EditAdjustments(temperature = -70f))
        assertTrue(warm[0] > warm[2])
        assertTrue(cool[2] > cool[0])

        val magentaTint = processSingle(0.5f, 0.5f, 0.5f, EditAdjustments(tint = 70f))
        val greenTint = processSingle(0.5f, 0.5f, 0.5f, EditAdjustments(tint = -70f))
        assertTrue(magentaTint[0] > magentaTint[1] && magentaTint[2] > magentaTint[1])
        assertTrue(greenTint[1] > greenTint[0] && greenTint[1] > greenTint[2])
    }

    @Test
    fun saturationDesaturatesCompletelyAtMinus100AndBoostsChromaPositive() {
        val grayOut = processSingle(0.8f, 0.35f, 0.2f, EditAdjustments(saturation = -100f))
        assertEquals(grayOut[0], grayOut[1], 1e-4f)
        assertEquals(grayOut[1], grayOut[2], 1e-4f)

        val baseChroma = 0.65f - 0.35f
        val boosted = processSingle(0.65f, 0.45f, 0.35f, EditAdjustments(saturation = 60f))
        val boostedChroma = boosted.max() - boosted.min()
        assertTrue(boostedChroma > baseChroma)
    }

    @Test
    fun vibranceBoostsMutedColorsMoreThanAlreadySaturatedColors() {
        val vib = EditAdjustments(vibrance = 80f)

        val mutedIn = floatArrayOf(0.55f, 0.48f, 0.45f)
        val mutedOut = processSingle(mutedIn[0], mutedIn[1], mutedIn[2], vib)
        val mutedGain = (mutedOut.max() - mutedOut.min()) / (mutedIn.max() - mutedIn.min())

        val vividIn = floatArrayOf(0.90f, 0.15f, 0.15f)
        val vividOut = processSingle(vividIn[0], vividIn[1], vividIn[2], vib)
        val vividGain = (vividOut.max() - vividOut.min()) / (vividIn.max() - vividIn.min())

        assertTrue(mutedGain > vividGain)
    }

    @Test
    fun agslShaderSourceDeclaresUniformForEveryAdjustmentParameter() {
        val source = AgslAdjustmentShader.AGSL_SOURCE
        for (param in AdjustmentParameter.entries) {
            val expectedUniform = "u" + param.key.replaceFirstChar { it.uppercaseChar() }
            assertTrue("Missing AGSL uniform $expectedUniform", source.contains(expectedUniform))
        }
        assertTrue("Missing AGSL uniform uLumaWeights", source.contains("uLumaWeights"))
        assertTrue("Missing AGSL uniform uAllowExtendedRange", source.contains("uAllowExtendedRange"))
        assertTrue("Missing AGSL uniform uCurveLut", source.contains("uCurveLut"))
        assertTrue("Missing AGSL uniform uHasCurves", source.contains("uHasCurves"))
        assertTrue("Missing AGSL uniform uHasHsl", source.contains("uHasHsl"))
        assertTrue("Missing AGSL uniform uHslHue0", source.contains("uHslHue0"))
        assertTrue("Missing AGSL uniform uHslSat1", source.contains("uHslSat1"))
        assertTrue("Missing AGSL uniform uHslLum1", source.contains("uHslLum1"))
        assertTrue("Missing AGSL uniform uHasColorGrading", source.contains("uHasColorGrading"))
        assertTrue("Missing AGSL uniform uGradeShadowTint", source.contains("uGradeShadowTint"))
        assertTrue("Missing AGSL uniform uGradeBlendBalance", source.contains("uGradeBlendBalance"))
        assertTrue("Missing AGSL NR uniform uLuminanceNr", AgslAdjustmentShader.AGSL_NR_SOURCE.contains("uLuminanceNr"))
        assertTrue("Missing AGSL Sharpen uniform uSharpening", AgslAdjustmentShader.AGSL_SHARPEN_SOURCE.contains("uSharpening"))
    }

    @Test
    fun colorGradingRunsBeforeGlobalSaturationAndDetailFlagsCompiledState() {
        // Color grading tints mid-gray blue; full desaturation (-100) running after removes that tint back to neutral gray.
        val adjustments = EditAdjustments(
            colorGrading = ColorGradingAdjustments(
                midtones = ColorWheelAdjustment(hue = 240f, saturation = 100f),
            ),
            saturation = -100f,
        )
        val compiled = AdjustmentMath.compile(adjustments, WorkingColorSpace.SRGB)
        assertTrue(compiled.hasColorGrading)
        assertFalse(compiled.hasDetail)
        assertFalse(compiled.isIdentity)

        val out = FloatArray(3)
        AdjustmentMath.processRgb(0.5f, 0.5f, 0.5f, compiled, out)
        assertEquals(out[0], out[1], 1e-4f)
        assertEquals(out[1], out[2], 1e-4f)

        val detailOnly = EditAdjustments(detail = DetailAdjustments(sharpening = 50f))
        assertTrue(detailOnly.hasTonalOrColorChanges)
        assertFalse(detailOnly.hasPointPixelChanges)
        val compiledDetail = AdjustmentMath.compile(detailOnly)
        assertFalse(compiledDetail.isIdentity)
        assertFalse(compiledDetail.hasPointChanges)
        assertTrue(compiledDetail.hasDetail)
    }

    @Test
    fun toneCurveAndHslStagesExecuteInsideCanonicalPipelineAcrossWorkingSpaces() {
        val adjustments = EditAdjustments(
            toneCurves = ToneCurveAdjustments(
                rgb = listOf(CurvePoint(0f, 0.05f), CurvePoint(0.5f, 0.65f), CurvePoint(1f, 0.95f)),
            ),
            hsl = HslAdjustments(
                blue = HslBandAdjustment(saturation = -60f, luminance = -40f),
            ),
        )
        assertTrue(adjustments.hasTonalOrColorChanges)

        val srgbCompiled = AdjustmentMath.compile(adjustments, WorkingColorSpace.SRGB)
        val p3Compiled = AdjustmentMath.compile(adjustments, WorkingColorSpace.DISPLAY_P3)

        val outSrgb = FloatArray(3)
        val outP3 = FloatArray(3)
        AdjustmentMath.processRgb(0.2f, 0.4f, 0.85f, srgbCompiled, outSrgb)
        AdjustmentMath.processRgb(0.2f, 0.4f, 0.85f, p3Compiled, outP3)

        // Curves + negative blue luminance/saturation visibly alter blue test pixel
        assertTrue(outSrgb[2] < 0.85f)
        assertTrue(outP3[2] < 0.85f)
    }

    @Test
    fun displayP3WorkingColorSpaceUsesP3LuminanceWeightsForDesaturation() {
        val outSrgb = FloatArray(3)
        val outP3 = FloatArray(3)
        val srgbCompiled = AdjustmentMath.compile(
            adjustments = EditAdjustments(saturation = -100f),
            workingColorSpace = WorkingColorSpace.SRGB,
        )
        val p3Compiled = AdjustmentMath.compile(
            adjustments = EditAdjustments(saturation = -100f),
            workingColorSpace = WorkingColorSpace.DISPLAY_P3,
        )

        AdjustmentMath.processRgb(1f, 0f, 0f, srgbCompiled, outSrgb)
        AdjustmentMath.processRgb(1f, 0f, 0f, p3Compiled, outP3)

        assertEquals(WorkingColorSpace.SRGB.lumaR, outSrgb[0], 1e-4f)
        assertEquals(WorkingColorSpace.DISPLAY_P3.lumaR, outP3[0], 1e-4f)
        assertTrue(outP3[0] > outSrgb[0])
    }

    private fun processSingle(
        r: Float,
        g: Float,
        b: Float,
        adjustments: EditAdjustments,
    ): FloatArray {
        val compiled = AdjustmentMath.compile(adjustments)
        val out = FloatArray(3)
        AdjustmentMath.processRgb(r, g, b, compiled, out)
        return out
    }

    private fun argb(a: Int, r: Int, g: Int, b: Int): Int =
        (a shl 24) or (r shl 16) or (g shl 8) or b
}
