package com.craftexpress.app.editing.presets

import com.craftexpress.app.editing.curve.CurvePoint
import com.craftexpress.app.editing.curve.ToneCurveAdjustments
import com.craftexpress.app.editing.detail.DetailAdjustments
import com.craftexpress.app.editing.effects.EffectsAdjustments
import com.craftexpress.app.editing.geometry.GeometryAdjustments
import com.craftexpress.app.editing.grading.ColorGradingAdjustments
import com.craftexpress.app.editing.grading.ColorWheelAdjustment
import com.craftexpress.app.editing.hsl.HslAdjustments
import com.craftexpress.app.editing.hsl.HslBandAdjustment
import com.craftexpress.app.editing.model.EditAdjustments
import com.craftexpress.app.editing.optics.OpticsAdjustments
import com.craftexpress.app.editing.vision.HarmonixVisionAdjustments
import com.craftexpress.app.editing.vision.ReferenceColorStats
import com.craftexpress.app.editing.vision.VisionLookProfile
import com.craftexpress.app.editing.vision.VisionToneMapper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PresetSerializerAndRepositoryTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun serializerRoundTripsAllNonGeometryGroupsAndClampsInvalidBounds() {
        val original = PhotoPreset(
            id = "user-preset-1",
            name = "Warm Cinema Pro",
            isBuiltIn = false,
            includedGroups = setOf(
                PresetGroup.LIGHT,
                PresetGroup.COLOR,
                PresetGroup.CURVE,
                PresetGroup.HSL,
                PresetGroup.GRADING,
                PresetGroup.DETAIL,
                PresetGroup.EFFECTS,
                PresetGroup.VISION,
                PresetGroup.OPTICS,
            ),
            adjustments = EditAdjustments(
                exposure = 0.45f,
                contrast = 20f,
                temperature = 25f,
                geometry = GeometryAdjustments(rotationQuarterTurns = 1), // stripped on validate
                toneCurves = ToneCurveAdjustments(
                    rgb = listOf(CurvePoint(0f, 0.05f), CurvePoint(0.5f, 0.55f), CurvePoint(1f, 0.95f)),
                ),
                hsl = HslAdjustments(orange = HslBandAdjustment(hue = -5f, saturation = 12f, luminance = 4f)),
                colorGrading = ColorGradingAdjustments(
                    shadows = ColorWheelAdjustment(hue = 210f, saturation = 25f, luminance = -5f),
                ),
                detail = DetailAdjustments(sharpening = 35f, luminanceNoiseReduction = 18f),
                effects = EffectsAdjustments(clarity = 15f, grainAmount = 22f, vignetteAmount = -20f),
                optics = OpticsAdjustments(removeChromaticAberration = true, defringeAmount = 70f),
                vision = HarmonixVisionAdjustments(
                    toneMapper = VisionToneMapper.AGX_NEUTRAL,
                    lookProfile = VisionLookProfile.COOL_TEAL,
                    lookStrength = 65f,
                    highlightRollOff = 30f,
                    halationIntensity = 45f,
                    referenceMatch = ReferenceColorStats(0.55f, 0.12f, -0.02f, 0.03f, -0.04f, 0.04f, "Teal"),
                    referenceMatchStrength = 50f,
                ),
            ),
            createdAtEpochMs = 1_750_000_000_000L,
            updatedAtEpochMs = 1_750_000_123_000L,
        ).validated()

        val json = PresetSerializer.serialize(original)
        val restored = PresetSerializer.deserialize(json)
        assertEquals(original, restored)
        assertEquals(GeometryAdjustments.Default, restored.adjustments.geometry)

        val outOfBoundsJson = """
            {"schemaVersion":1,"id":"clamp-1","name":"  Clamped   Look  ","includedGroups":["light","optics"],"adjustments":{"exposure":99.0,"saturation":500.0},"optics":{"removeChromaticAberration":true,"defringeAmount":300.0,"enableLensCorrection":true,"distortion":-350.0,"lensVignette":250.0}}
        """.trimIndent()
        val clamped = PresetSerializer.deserialize(outOfBoundsJson)
        assertEquals("Clamped Look", clamped.name)
        assertEquals(5.0f, clamped.adjustments.exposure, 0f)
        assertEquals(100.0f, clamped.adjustments.saturation, 0f)
        assertEquals(100.0f, clamped.adjustments.optics.defringeAmount, 0f)
        assertEquals(-100.0f, clamped.adjustments.optics.distortion, 0f)
    }

    @Test
    fun serializerRejectsMalformedOrInvalidPresetPayloadsWithPresetStorageException() {
        val badPayloads = listOf(
            "",
            "{not-json",
            """{"schemaVersion":99,"name":"Future","adjustments":{}}""",
            """{"schemaVersion":1,"adjustments":{"exposure":0.2}}""",
            """{"schemaVersion":1,"name":"   ","adjustments":{"exposure":0.2}}""",
            """{"schemaVersion":1,"name":"No Adj","includedGroups":["light"]}""",
            """{"schemaVersion":1,"name":"Empty Groups","includedGroups":[],"adjustments":{}}""",
        )

        for (payload in badPayloads) {
            var threw = false
            try {
                PresetSerializer.deserialize(payload)
            } catch (_: PresetStorageException) {
                threw = true
            }
            assertTrue("Expected PresetStorageException for payload: $payload", threw)
        }
    }

    @Test
    fun repositorySupportsSaveRenameDeleteProtectsBuiltInsAndDeduplicatesImports() = runTest {
        val dir = tempFolder.newFolder("presets")
        val repo = LocalPresetRepository(dir, Dispatchers.Unconfined)

        val initial = repo.loadAllPresets()
        assertEquals(BuiltInPresets.all.size, initial.size)

        val userPreset = PhotoPreset(
            id = "custom-1",
            name = "Street Contrast",
            isBuiltIn = false,
            includedGroups = setOf(PresetGroup.LIGHT, PresetGroup.EFFECTS),
            adjustments = EditAdjustments(contrast = 32f, effects = EffectsAdjustments(clarity = 28f)),
            createdAtEpochMs = 1_000L,
            updatedAtEpochMs = 1_000L,
        )
        repo.savePreset(userPreset)

        // Survives fresh repository instance
        val reloaded = LocalPresetRepository(dir, Dispatchers.Unconfined).loadAllPresets()
        assertTrue(reloaded.any { it.id == "custom-1" && it.name == "Street Contrast" })

        // Rename works cleanly
        val renamed = repo.renamePreset("custom-1", "Street Punch")
        assertEquals("Street Punch", renamed.name)

        // Built-in presets cannot be deleted or renamed
        var deleteRejected = false
        try {
            repo.deletePreset(BuiltInPresets.all.first().id)
        } catch (_: PresetStorageException) {
            deleteRejected = true
        }
        assertTrue(deleteRejected)

        var renameRejected = false
        try {
            repo.renamePreset(BuiltInPresets.all.first().id, "Hacked")
        } catch (_: PresetStorageException) {
            renameRejected = true
        }
        assertTrue(renameRejected)

        // Importing built-in exported JSON gets a fresh UUID and unique "(2)" name
        val exportedBuiltIn = repo.exportPresetJson(BuiltInPresets.all.first())
        val importedBuiltInCopy = repo.importPresetJson(exportedBuiltIn)
        assertFalse(importedBuiltInCopy.isBuiltIn)
        assertFalse(importedBuiltInCopy.id == BuiltInPresets.all.first().id)
        assertEquals("${BuiltInPresets.all.first().name} (2)", importedBuiltInCopy.name)

        // Importing a second copy gets "(3)"
        val secondCopy = repo.importPresetJson(exportedBuiltIn)
        assertEquals("${BuiltInPresets.all.first().name} (3)", secondCopy.name)

        // Delete removes user preset cleanly
        repo.deletePreset("custom-1")
        assertFalse(repo.loadAllPresets().any { it.id == "custom-1" })
    }
}
