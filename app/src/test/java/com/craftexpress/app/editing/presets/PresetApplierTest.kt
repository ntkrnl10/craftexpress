package com.craftexpress.app.editing.presets

import com.craftexpress.app.editing.curve.CurvePoint
import com.craftexpress.app.editing.curve.ToneCurveAdjustments
import com.craftexpress.app.editing.curve.ToneCurveChannel
import com.craftexpress.app.editing.depth.BokehApertureShape
import com.craftexpress.app.editing.depth.LensBlurAdjustments
import com.craftexpress.app.editing.detail.DetailAdjustments
import com.craftexpress.app.editing.effects.EffectsAdjustments
import com.craftexpress.app.editing.face.FaceReshapeAdjustments
import com.craftexpress.app.editing.geometry.AspectRatioPreset
import com.craftexpress.app.editing.geometry.CropRect
import com.craftexpress.app.editing.geometry.GeometryAdjustments
import com.craftexpress.app.editing.grading.ColorGradingAdjustments
import com.craftexpress.app.editing.grading.ColorWheelAdjustment
import com.craftexpress.app.editing.hsl.HslAdjustments
import com.craftexpress.app.editing.hsl.HslBandAdjustment
import com.craftexpress.app.editing.masking.LocalMaskAdjustments
import com.craftexpress.app.editing.masking.MaskTarget
import com.craftexpress.app.editing.masking.MaskingAdjustments
import com.craftexpress.app.editing.model.EditAdjustments
import com.craftexpress.app.editing.optics.OpticsAdjustments
import com.craftexpress.app.editing.retouch.BlemishHealSpot
import com.craftexpress.app.editing.retouch.NormalizedPoint
import com.craftexpress.app.editing.retouch.RetouchAdjustments
import com.craftexpress.app.editing.vision.HarmonixVisionAdjustments
import com.craftexpress.app.editing.vision.ReferenceColorStats
import com.craftexpress.app.editing.vision.VisionLookProfile
import com.craftexpress.app.editing.vision.VisionToneMapper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PresetApplierTest {

    @Test
    fun builtInPresetsAreValidReadOnlyAndHaveUniqueIdsAndNames() {
        assertTrue(BuiltInPresets.all.size in 6..8)
        val ids = BuiltInPresets.all.map { it.id }.toSet()
        val names = BuiltInPresets.all.map { it.name.lowercase() }.toSet()
        assertEquals(BuiltInPresets.all.size, ids.size)
        assertEquals(BuiltInPresets.all.size, names.size)
        for (preset in BuiltInPresets.all) {
            assertTrue(preset.isBuiltIn)
            assertEquals(GeometryAdjustments.Default, preset.adjustments.geometry)
            assertEquals(OpticsAdjustments.Default, preset.adjustments.optics)
        }
    }

    @Test
    fun applyPreservesGeometryUnconditionallyAndRespectsIncludedGroups() {
        val baseGeometry = GeometryAdjustments(
            rotationQuarterTurns = 1,
            straightenDegrees = -4.5f,
            flipHorizontal = true,
            cropRect = CropRect(0.12f, 0.15f, 0.88f, 0.85f),
            aspectRatioPreset = AspectRatioPreset.FOUR_BY_FIVE,
        )
        val baseOptics = OpticsAdjustments(
            removeChromaticAberration = true,
            defringeAmount = 65f,
            enableLensCorrection = true,
            distortion = 18f,
            lensVignette = 20f,
        )
        val base = EditAdjustments(
            exposure = 0.8f,
            saturation = 22f,
            geometry = baseGeometry,
            detail = DetailAdjustments(sharpening = 55f, luminanceNoiseReduction = 30f),
            optics = baseOptics,
        )

        val selectivePreset = PhotoPreset(
            id = "p-selective",
            name = "Color Only",
            isBuiltIn = false,
            includedGroups = setOf(PresetGroup.COLOR, PresetGroup.GRADING),
            adjustments = EditAdjustments(
                exposure = -1.5f, // outside includedGroups -> ignored!
                temperature = 30f,
                saturation = -40f,
                colorGrading = ColorGradingAdjustments(
                    highlights = ColorWheelAdjustment(hue = 45f, saturation = 30f, luminance = 5f),
                ),
                detail = DetailAdjustments(sharpening = 95f), // outside includedGroups -> ignored!
            ),
        )

        val applied = PresetApplier.apply(base, selectivePreset, amountPercent = 100f)

        // Geometry & non-included groups preserved identically
        assertEquals(baseGeometry, applied.geometry)
        assertEquals(baseOptics, applied.optics)
        assertEquals(0.8f, applied.exposure, 0f)
        assertEquals(55f, applied.detail.sharpening, 0f)
        assertEquals(30f, applied.detail.luminanceNoiseReduction, 0f)

        // Included groups replaced by preset targets
        assertEquals(30f, applied.temperature, 0f)
        assertEquals(-40f, applied.saturation, 0f)
        assertEquals(30f, applied.colorGrading.highlights.saturation, 0f)
    }

    @Test
    fun amountBlendingInterpolatesCleanlyAtZeroFiftyAndOneHundredPercent() {
        val base = EditAdjustments(
            geometry = GeometryAdjustments(rotationQuarterTurns = 2),
            optics = OpticsAdjustments(distortion = 10f), // non-included -> kept at all amounts
        )
        val preset = PhotoPreset(
            id = "p-blend",
            name = "Blend Test",
            isBuiltIn = false,
            includedGroups = setOf(
                PresetGroup.LIGHT,
                PresetGroup.COLOR,
                PresetGroup.CURVE,
                PresetGroup.HSL,
                PresetGroup.GRADING,
                PresetGroup.DETAIL,
                PresetGroup.EFFECTS,
            ),
            adjustments = EditAdjustments(
                exposure = 1.0f,
                contrast = 40f,
                temperature = -20f,
                toneCurves = ToneCurveAdjustments(
                    rgb = listOf(CurvePoint(0f, 0f), CurvePoint(0.5f, 0.70f), CurvePoint(1f, 1f)),
                ),
                hsl = HslAdjustments(red = HslBandAdjustment(hue = 20f, saturation = -40f, luminance = 10f)),
                colorGrading = ColorGradingAdjustments(
                    shadows = ColorWheelAdjustment(hue = 210f, saturation = 40f, luminance = -10f),
                    blending = 80f,
                    balance = 20f,
                ),
                detail = DetailAdjustments(sharpening = 60f, sharpeningRadius = 2.0f),
                effects = EffectsAdjustments(clarity = 50f, grainAmount = 40f, grainSize = 45f),
            ),
        )

        val atZero = PresetApplier.apply(base, preset, amountPercent = 0f)
        assertEquals(2, atZero.geometry.normalizedQuarterTurns)
        assertEquals(0f, atZero.exposure, 1e-5f)
        assertEquals(0f, atZero.contrast, 1e-5f)
        assertTrue(atZero.toneCurves.isChannelIdentity(ToneCurveChannel.RGB))
        assertEquals(0f, atZero.hsl.red.saturation, 1e-5f)
        assertEquals(0f, atZero.colorGrading.shadows.saturation, 1e-5f)
        assertEquals(0f, atZero.detail.sharpening, 1e-5f)
        assertEquals(1.0f, atZero.detail.sharpeningRadius, 1e-5f)
        assertEquals(0f, atZero.effects.clarity, 1e-5f)

        val atFifty = PresetApplier.apply(base, preset, amountPercent = 50f)
        assertEquals(0.5f, atFifty.exposure, 1e-4f)
        assertEquals(20f, atFifty.contrast, 1e-4f)
        assertEquals(-10f, atFifty.temperature, 1e-4f)
        assertEquals(0.60f, atFifty.toneCurves.rgb[1].y, 1e-4f) // halfway between 0.50 and 0.70
        assertEquals(10f, atFifty.hsl.red.hue, 1e-4f)
        assertEquals(20f, atFifty.colorGrading.shadows.saturation, 1e-4f)
        assertEquals(65f, atFifty.colorGrading.blending, 1e-4f)
        assertEquals(30f, atFifty.detail.sharpening, 1e-4f)
        assertEquals(1.5f, atFifty.detail.sharpeningRadius, 1e-4f)
        assertEquals(25f, atFifty.effects.clarity, 1e-4f)
        assertEquals(20f, atFifty.effects.grainAmount, 1e-4f)
        assertEquals(35f, atFifty.effects.grainSize, 1e-4f)

        val atHundred = PresetApplier.apply(base, preset, amountPercent = 100f)
        assertEquals(1.0f, atHundred.exposure, 1e-5f)
        assertEquals(0.70f, atHundred.toneCurves.rgb[1].y, 1e-5f)
        assertEquals(60f, atHundred.detail.sharpening, 1e-5f)
    }

    @Test
    fun opticsGroupThresholdAndExtractForGroupsAreSafe() {
        val presetWithOptics = PhotoPreset(
            id = "p-opt",
            name = "Optics Included",
            isBuiltIn = false,
            includedGroups = setOf(PresetGroup.OPTICS),
            adjustments = EditAdjustments(
                optics = OpticsAdjustments(
                    removeChromaticAberration = true,
                    defringeAmount = 80f,
                    enableLensCorrection = true,
                    distortion = 30f,
                ),
            ),
        )
        val belowThreshold = PresetApplier.apply(EditAdjustments.Default, presetWithOptics, amountPercent = 40f)
        assertFalse(belowThreshold.optics.removeChromaticAberration)
        assertFalse(belowThreshold.optics.enableLensCorrection)

        val atHalf = PresetApplier.apply(EditAdjustments.Default, presetWithOptics, amountPercent = 50f)
        assertTrue(atHalf.optics.removeChromaticAberration)
        assertTrue(atHalf.optics.enableLensCorrection)
        assertEquals(15f, atHalf.optics.distortion, 1e-4f)

        val fullEdits = EditAdjustments(
            exposure = 1.1f,
            temperature = -15f,
            geometry = GeometryAdjustments(cropRect = CropRect(0.2f, 0.2f, 0.8f, 0.8f)),
            optics = OpticsAdjustments(removeChromaticAberration = true),
        )
        val extracted = PresetApplier.extractForGroups(fullEdits, setOf(PresetGroup.LIGHT))
        assertEquals(1.1f, extracted.exposure, 0f)
        assertEquals(0f, extracted.temperature, 0f)
        assertEquals(GeometryAdjustments.Default, extracted.geometry)
        assertEquals(OpticsAdjustments.Default, extracted.optics)
    }

    @Test
    fun applyAndExtractPreserveRetouchUnconditionally() {
        val baseRetouch = RetouchAdjustments(
            healSpots = listOf(
                BlemishHealSpot(
                    id = "base-h1",
                    target = NormalizedPoint(0.4f, 0.4f),
                    source = NormalizedPoint(0.55f, 0.4f),
                ),
            ),
        )
        val base = EditAdjustments(
            retouch = baseRetouch,
            geometry = GeometryAdjustments(rotationQuarterTurns = 1),
        )
        val preset = BuiltInPresets.all.first()
        val applied = PresetApplier.apply(base, preset, amountPercent = 85f)
        assertEquals(baseRetouch, applied.retouch)

        val extracted = PresetApplier.extractForGroups(
            source = applied,
            includedGroups = PresetGroup.entries.toSet(),
        )
        assertEquals(RetouchAdjustments.Default, extracted.retouch)
    }

    @Test
    fun applyAndExtractPreserveMaskingUnconditionally() {
        val baseMasking = MaskingAdjustments(
            enabled = true,
            target = MaskTarget.BACKGROUND,
            adjustments = LocalMaskAdjustments(exposure = -0.6f, blurAmount = 50f),
        )
        val base = EditAdjustments(masking = baseMasking)
        val preset = BuiltInPresets.all.first()
        val applied = PresetApplier.apply(base, preset, amountPercent = 100f)
        assertEquals(baseMasking, applied.masking)

        val extracted = PresetApplier.extractForGroups(
            source = applied,
            includedGroups = PresetGroup.entries.toSet(),
        )
        assertEquals(MaskingAdjustments.Default, extracted.masking)
    }

    @Test
    fun applyAndExtractPreserveFaceReshapeUnconditionally() {
        val baseFace = FaceReshapeAdjustments(
            eyeSize = 30f,
            noseSlim = 45f,
            jawSlim = 20f,
            lipFullness = 15f,
            faceIndex = 1,
        )
        val base = EditAdjustments(faceReshape = baseFace)
        val preset = BuiltInPresets.all.first()
        val applied = PresetApplier.apply(base, preset, amountPercent = 100f)
        assertEquals(baseFace, applied.faceReshape)

        val extracted = PresetApplier.extractForGroups(
            source = applied,
            includedGroups = PresetGroup.entries.toSet(),
        )
        assertEquals(FaceReshapeAdjustments.Default, extracted.faceReshape)
    }

    @Test
    fun applyAndExtractIncludeVisionLookAndReferenceStatsWhilePreservingLocalLayers() {
        val baseGeometry = GeometryAdjustments(rotationQuarterTurns = 1)
        val baseFace = FaceReshapeAdjustments(eyeSize = 25f)
        val base = EditAdjustments(
            geometry = baseGeometry,
            faceReshape = baseFace,
        )

        val refStats = ReferenceColorStats(
            meanL = 0.55f,
            stdL = 0.14f,
            meanA = 0.03f,
            stdA = 0.04f,
            meanB = 0.05f,
            stdB = 0.05f,
            label = "CineRef",
        )
        val visionPreset = PhotoPreset(
            id = "p-vision",
            name = "AgX Cine",
            isBuiltIn = false,
            includedGroups = setOf(PresetGroup.VISION),
            adjustments = EditAdjustments(
                vision = HarmonixVisionAdjustments(
                    toneMapper = VisionToneMapper.AGX_PUNCH,
                    lookProfile = VisionLookProfile.CINE_WARM,
                    lookStrength = 80f,
                    highlightRollOff = 40f,
                    halationIntensity = 60f,
                    halationThreshold = 0.76f,
                    halationRadius = 45f,
                    referenceMatch = refStats,
                    referenceMatchStrength = 80f,
                ),
            ),
        )

        val atFifty = PresetApplier.apply(base, visionPreset, amountPercent = 50f)
        assertEquals(baseGeometry, atFifty.geometry)
        assertEquals(baseFace, atFifty.faceReshape)
        assertEquals(VisionToneMapper.AGX_PUNCH, atFifty.vision.toneMapper)
        assertEquals(VisionLookProfile.CINE_WARM, atFifty.vision.lookProfile)
        assertEquals(40f, atFifty.vision.lookStrength, 1e-4f)
        assertEquals(20f, atFifty.vision.highlightRollOff, 1e-4f)
        assertEquals(30f, atFifty.vision.halationIntensity, 1e-4f)
        assertEquals(refStats, atFifty.vision.referenceMatch)
        assertEquals(40f, atFifty.vision.referenceMatchStrength, 1e-4f)

        val extracted = PresetApplier.extractForGroups(atFifty, setOf(PresetGroup.VISION))
        assertEquals(atFifty.vision, extracted.vision)
        assertEquals(GeometryAdjustments.Default, extracted.geometry)
        assertEquals(FaceReshapeAdjustments.Default, extracted.faceReshape)
    }

    @Test
    fun applyAndExtractPreserveLensBlurUnconditionally() {
        val baseLensBlur = LensBlurAdjustments(
            blurAmount = 70f,
            focalDepth = 0.82f,
            focusPointX = 0.45f,
            focusPointY = 0.30f,
            focusRange = 30f,
            bokehBoost = 50f,
            apertureShape = BokehApertureShape.HEXAGONAL,
        )
        val base = EditAdjustments(lensBlur = baseLensBlur)
        val preset = BuiltInPresets.all.first()
        val applied = PresetApplier.apply(base, preset, amountPercent = 100f)
        assertEquals(baseLensBlur, applied.lensBlur)

        val extracted = PresetApplier.extractForGroups(
            source = applied,
            includedGroups = PresetGroup.entries.toSet(),
        )
        assertEquals(LensBlurAdjustments.Default, extracted.lensBlur)
    }
}
