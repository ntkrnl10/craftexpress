package com.craftexpress.app.editing.ai

import com.craftexpress.app.editing.color.WorkingColorSpace
import com.craftexpress.app.editing.geometry.CropRect
import com.craftexpress.app.editing.geometry.GeometryAdjustments
import com.craftexpress.app.editing.masking.LocalMaskAdjustments
import com.craftexpress.app.editing.masking.MaskTarget
import com.craftexpress.app.editing.masking.MaskingAdjustments
import com.craftexpress.app.editing.masking.SoftMaskBuffer
import com.craftexpress.app.editing.model.AdjustmentParameter
import com.craftexpress.app.editing.model.EditAdjustments
import com.craftexpress.app.editing.optics.OpticsAdjustments
import com.craftexpress.app.editing.retouch.RedEyeSpot
import com.craftexpress.app.editing.retouch.NormalizedPoint
import com.craftexpress.app.editing.retouch.RetouchAdjustments
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoEnhanceAnalyzerTest {

    @Test
    fun underexposedFrameProducesPositiveExposureAndShadowLiftWithoutTouchingNonTonalFields() {
        val width = 80
        val height = 80
        val darkPixels = IntArray(width * height) {
            (0xFF shl 24) or (34 shl 16) or (32 shl 8) or 30
        }
        val base = EditAdjustments(
            geometry = GeometryAdjustments(
                rotationQuarterTurns = 1,
                cropRect = CropRect(0.1f, 0.1f, 0.9f, 0.9f),
            ),
            optics = OpticsAdjustments(removeChromaticAberration = true),
            retouch = RetouchAdjustments(
                redEyeSpots = listOf(RedEyeSpot("r1", NormalizedPoint(0.5f, 0.5f))),
            ),
            masking = MaskingAdjustments(
                enabled = true,
                target = MaskTarget.BACKGROUND,
                adjustments = LocalMaskAdjustments(blurAmount = 35f),
            ),
        )

        val outcome = AutoEnhanceAnalyzer.analyzePixels(
            pixels = darkPixels,
            width = width,
            height = height,
            baseAdjustments = base,
            workingColorSpace = WorkingColorSpace.DISPLAY_P3,
        )

        assertTrue("Expected positive exposure lift, got ${outcome.adjustments.exposure}", outcome.adjustments.exposure > 0.25f)
        assertTrue("Expected non-negative shadow lift, got ${outcome.adjustments.shadows}", outcome.adjustments.shadows >= 10f)
        assertEquals(base.geometry, outcome.adjustments.geometry)
        assertEquals(base.optics, outcome.adjustments.optics)
        assertEquals(base.retouch, outcome.adjustments.retouch)
        assertEquals(base.masking, outcome.adjustments.masking)
        for (param in AdjustmentParameter.entries) {
            val v = outcome.adjustments[param]
            assertTrue("$param=$v out of bounds", v in param.minValue..param.maxValue)
        }
    }

    @Test
    fun overexposedFramePullsExposureAndHighlightsDown() {
        val width = 80
        val height = 80
        val brightPixels = IntArray(width * height) {
            (0xFF shl 24) or (246 shl 16) or (244 shl 8) or 240
        }

        val outcome = AutoEnhanceAnalyzer.analyzePixels(
            pixels = brightPixels,
            width = width,
            height = height,
            baseAdjustments = EditAdjustments.Default,
        )

        assertTrue("Expected negative exposure, got ${outcome.adjustments.exposure}", outcome.adjustments.exposure < -0.25f)
        assertTrue("Expected highlight recovery, got ${outcome.adjustments.highlights}", outcome.adjustments.highlights < -10f)
    }

    @Test
    fun strongBlueAndYellowCastsShiftTemperatureInCorrectiveDirection() {
        val width = 64
        val height = 64
        val coolCast = IntArray(width * height) {
            (0xFF shl 24) or (115 shl 16) or (135 shl 8) or 190
        }
        val warmCast = IntArray(width * height) {
            (0xFF shl 24) or (185 shl 16) or (155 shl 8) or 100
        }

        val fixedCool = AutoEnhanceAnalyzer.analyzePixels(coolCast, width, height, EditAdjustments.Default)
        val fixedWarm = AutoEnhanceAnalyzer.analyzePixels(warmCast, width, height, EditAdjustments.Default)

        assertTrue("Cool blue cast should warm temperature (> 5), got ${fixedCool.adjustments.temperature}", fixedCool.adjustments.temperature > 5f)
        assertTrue("Warm yellow cast should cool temperature (< -5), got ${fixedWarm.adjustments.temperature}", fixedWarm.adjustments.temperature < -5f)
    }

    @Test
    fun backlitSubjectMaskDrivesSubjectShadowLiftAndStrengthBlendingWorks() {
        val width = 80
        val height = 80
        val pixels = IntArray(width * height)
        val maskBytes = ByteArray(width * height)
        for (y in 0 until height) {
            for (x in 0 until width) {
                val isSubject = x in 24..56 && y in 16..64
                if (isSubject) {
                    pixels[y * width + x] = (0xFF shl 24) or (38 shl 16) or (34 shl 8) or 32
                    maskBytes[y * width + x] = 255.toByte()
                } else {
                    pixels[y * width + x] = (0xFF shl 24) or (235 shl 16) or (235 shl 8) or 230
                    maskBytes[y * width + x] = 0
                }
            }
        }
        val mask = SoftMaskBuffer(width, height, maskBytes)

        val full = AutoEnhanceAnalyzer.analyzePixels(
            pixels = pixels,
            width = width,
            height = height,
            baseAdjustments = EditAdjustments.Default,
            subjectMask = mask,
            strengthPercent = 100f,
        )
        val half = AutoEnhanceAnalyzer.analyzePixels(
            pixels = pixels,
            width = width,
            height = height,
            baseAdjustments = EditAdjustments.Default,
            subjectMask = mask,
            strengthPercent = 50f,
        )

        assertTrue(full.usedSubjectMask)
        assertTrue("Backlit subject should trigger shadow recovery", full.adjustments.shadows >= 20f)
        assertTrue("Backlit bright background should trigger highlight recovery", full.adjustments.highlights <= -15f)
        assertTrue(half.adjustments.shadows <= full.adjustments.shadows)
    }

    @Test
    fun brightOutdoorGuardrailsSkinAttenuationAndInterpolateBehaveAsSpecified() {
        val w = 80
        val h = 80
        // Bright outdoor sky/pavement frame (p98 > 0.90, p50 > 0.56)
        val outdoorPixels = IntArray(w * h) { idx ->
            val y = idx / w
            if (y < 40) {
                (0xFF shl 24) or (240 shl 16) or (242 shl 8) or 248
            } else {
                (0xFF shl 24) or (155 shl 16) or (155 shl 8) or 150
            }
        }
        val outdoor = AutoEnhanceAnalyzer.analyzePixels(outdoorPixels, w, h, EditAdjustments.Default)
        assertTrue("Bright outdoor exposure should not lift above 0 EV, got ${outdoor.adjustments.exposure}", outdoor.adjustments.exposure <= 0f)
        assertTrue("Bright outdoor highlights should pull down <= -24, got ${outdoor.adjustments.highlights}", outdoor.adjustments.highlights <= -24f)

        // Saturated portrait skin-tone frame
        val skinPixels = IntArray(w * h) {
            (0xFF shl 24) or (215 shl 16) or (130 shl 8) or 90
        }
        val portrait = AutoEnhanceAnalyzer.analyzePixels(skinPixels, w, h, EditAdjustments.Default)
        assertTrue("Skin-tone portrait vibrance should remain restrained <= 10, got ${portrait.adjustments.vibrance}", portrait.adjustments.vibrance <= 10f)
        assertTrue("Skin-tone portrait saturation must not boost orange cast <= 0, got ${portrait.adjustments.saturation}", portrait.adjustments.saturation <= 0f)

        // AutoEnhanceAnalyzer.interpolate scales cleanly between 0% and 100% without touching non-tonal groups
        val preAuto = EditAdjustments(
            exposure = 0.2f,
            contrast = 10f,
            geometry = GeometryAdjustments(rotationQuarterTurns = 1),
        )
        val fullTarget = EditAdjustments(
            exposure = 1.0f,
            contrast = 30f,
            shadows = 40f,
            geometry = GeometryAdjustments(rotationQuarterTurns = 1),
        )
        val atZero = AutoEnhanceAnalyzer.interpolate(preAuto, fullTarget, 0f)
        val atMid = AutoEnhanceAnalyzer.interpolate(preAuto, fullTarget, 50f)
        val atFull = AutoEnhanceAnalyzer.interpolate(preAuto, fullTarget, 100f)

        assertEquals(preAuto, atZero)
        assertEquals(0.6f, atMid.exposure, 0.05f)
        assertEquals(20f, atMid.contrast, 1f)
        assertEquals(20f, atMid.shadows, 1f)
        assertEquals(1.0f, atFull.exposure, 0f)
        assertEquals(preAuto.geometry, atMid.geometry)
    }
}
