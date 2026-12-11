package com.craftexpress.app.editing.persistence

import com.craftexpress.app.editing.curve.CurvePoint
import com.craftexpress.app.editing.curve.ToneCurveAdjustments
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
import com.craftexpress.app.editing.masking.LuminanceRangeMask
import com.craftexpress.app.editing.masking.MaskPromptPoint
import com.craftexpress.app.editing.masking.MaskRefinementStroke
import com.craftexpress.app.editing.masking.MaskSourceMode
import com.craftexpress.app.editing.masking.MaskTarget
import com.craftexpress.app.editing.masking.MaskingAdjustments
import com.craftexpress.app.editing.model.AdjustmentParameter
import com.craftexpress.app.editing.model.EditAdjustments
import com.craftexpress.app.editing.model.EditingSession
import com.craftexpress.app.editing.optics.OpticsAdjustments
import com.craftexpress.app.editing.retouch.BlemishHealSpot
import com.craftexpress.app.editing.retouch.NormalizedPoint
import com.craftexpress.app.editing.retouch.RedEyeSpot
import com.craftexpress.app.editing.retouch.RetouchAdjustments
import com.craftexpress.app.editing.retouch.SkinSmoothStroke
import com.craftexpress.app.editing.state.EditSessionController
import com.craftexpress.app.editing.vision.HarmonixVisionAdjustments
import com.craftexpress.app.editing.vision.ReferenceColorStats
import com.craftexpress.app.editing.vision.VisionLookProfile
import com.craftexpress.app.editing.vision.VisionToneMapper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class LocalEditSessionRepositoryTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun saveAndLoadRoundTripsAllAdjustmentValuesForPhotoId() = runTest {
        val dir = tempFolder.newFolder("sessions")
        val repository = LocalEditSessionRepository(dir, Dispatchers.Unconfined)
        val session = EditingSession(
            photoId = "photo/123:abc",
            adjustments = EditAdjustments(
                exposure = 1.25f,
                brightness = -12f,
                contrast = 34f,
                highlights = -50f,
                shadows = 42f,
                whites = 18f,
                blacks = -22f,
                temperature = 28f,
                tint = -6f,
                saturation = 14f,
                vibrance = 36f,
            ),
            updatedAtEpochMs = 1_750_000_000_000L,
        )

        repository.saveSession(session)

        val loaded = repository.getSession("photo/123:abc")
        assertEquals(session, loaded)
        assertEquals(setOf("photo/123:abc"), repository.getEditedPhotoIds())

        val leftoverTempFiles = dir.listFiles { f -> f.name.endsWith(".tmp") } ?: emptyArray()
        assertEquals(0, leftoverTempFiles.size)
    }

    @Test
    fun savingDefaultAdjustmentsRemovesPersistedSession() = runTest {
        val dir = tempFolder.newFolder("sessions-default")
        val repository = LocalEditSessionRepository(dir, Dispatchers.Unconfined)

        repository.saveSession(
            EditingSession(
                photoId = "photo-1",
                adjustments = EditAdjustments(exposure = 0.5f),
                updatedAtEpochMs = 100L,
            ),
        )
        assertEquals(setOf("photo-1"), repository.getEditedPhotoIds())

        repository.saveSession(
            EditingSession(
                photoId = "photo-1",
                adjustments = EditAdjustments.Default,
                updatedAtEpochMs = 200L,
            ),
        )

        assertNull(repository.getSession("photo-1"))
        assertTrue(repository.getEditedPhotoIds().isEmpty())
    }

    @Test
    fun corruptedSessionFileThrowsStorageException() = runTest {
        val dir = tempFolder.newFolder("sessions-corrupt")
        val repository = LocalEditSessionRepository(dir, Dispatchers.Unconfined)
        repository.saveSession(
            EditingSession(
                photoId = "photo-corrupt",
                adjustments = EditAdjustments(contrast = 15f),
            ),
        )

        val sessionFile = dir.listFiles()?.single() ?: error("Expected session file")
        File(dir, sessionFile.name).writeText("{not valid json", Charsets.UTF_8)

        var threwStorageException = false
        try {
            repository.getSession("photo-corrupt")
        } catch (_: EditSessionStorageException) {
            threwStorageException = true
        }
        assertTrue(threwStorageException)
    }

    @Test
    fun controllerPersistsAndRestoresAcrossInstances() = runTest {
        val dir = tempFolder.newFolder("sessions-controller")
        val repository = LocalEditSessionRepository(dir, Dispatchers.Unconfined)

        val firstController = EditSessionController(repository)
        firstController.loadSession("photo-42")
        firstController.beginGesture()
        firstController.previewAdjustment(AdjustmentParameter.EXPOSURE, 0.8f)
        firstController.previewAdjustment(AdjustmentParameter.EXPOSURE, 1.4f)
        firstController.commitGesture()
        firstController.applyAdjustment(AdjustmentParameter.SATURATION, -25f)
        assertTrue(firstController.state.value.hasUnsavedChanges)

        firstController.saveSession(nowEpochMs = 5_000L)
        assertFalse(firstController.state.value.hasUnsavedChanges)

        val secondController = EditSessionController(repository)
        secondController.loadSession("photo-42")
        val restored = secondController.state.value
        assertEquals(1.4f, restored.current.exposure, 0f)
        assertEquals(-25f, restored.current.saturation, 0f)
        assertFalse(restored.hasUnsavedChanges)
        assertFalse(restored.canUndo)
    }

    @Test
    fun loadsLegacySessionWithoutGeometryAndRoundTripsGeometryWithClamping() = runTest {
        val dir = tempFolder.newFolder("sessions-ms7a")
        val repository = LocalEditSessionRepository(dir, Dispatchers.Unconfined)

        // Legacy MS3-MS6 payload without "geometry" field
        val legacyJson = """
            {"schemaVersion":1,"photoId":"legacy-1","updatedAtEpochMs":1234,"adjustments":{"exposure":0.75,"contrast":18.0}}
        """.trimIndent()
        val legacySession = EditSessionSerializer.deserialize(legacyJson)
        assertEquals(0.75f, legacySession.adjustments.exposure, 0f)
        assertEquals(18.0f, legacySession.adjustments.contrast, 0f)
        assertEquals(GeometryAdjustments.Default, legacySession.adjustments.geometry)

        // Geometry-only session persists cleanly (isDefault == false)
        val geometryOnly = EditingSession(
            photoId = "geo-1",
            adjustments = EditAdjustments(
                geometry = GeometryAdjustments(
                    rotationQuarterTurns = 3,
                    straightenDegrees = -6.5f,
                    flipHorizontal = true,
                    cropRect = CropRect(0.15f, 0.2f, 0.85f, 0.9f),
                    aspectRatioPreset = AspectRatioPreset.FOUR_BY_FIVE,
                    aspectRatioInverted = true,
                ),
            ),
            updatedAtEpochMs = 999L,
        )
        repository.saveSession(geometryOnly)
        assertEquals(geometryOnly, repository.getSession("geo-1"))

        // Malformed/out-of-bounds geometry values clamp cleanly instead of failing
        val malformedJson = """
            {"schemaVersion":1,"photoId":"bad-geo","updatedAtEpochMs":5,"adjustments":{"exposure":0.0},"geometry":{"rotationQuarterTurns":9,"straightenDegrees":120.0,"flipHorizontal":true,"flipVertical":false,"cropLeft":-0.5,"cropTop":0.8,"cropRight":1.4,"cropBottom":0.79,"aspectRatioPreset":"unknown_ratio","aspectRatioInverted":true}}
        """.trimIndent()
        val sanitized = EditSessionSerializer.deserialize(malformedJson)
        assertEquals(1, sanitized.adjustments.geometry.normalizedQuarterTurns)
        assertEquals(GeometryAdjustments.MAX_STRAIGHTEN_DEGREES, sanitized.adjustments.geometry.straightenDegrees, 0f)
        assertEquals(AspectRatioPreset.FREE, sanitized.adjustments.geometry.aspectRatioPreset)
        assertTrue(sanitized.adjustments.geometry.cropRect.left >= 0f)
        assertTrue(sanitized.adjustments.geometry.cropRect.right <= 1f)
        assertTrue(sanitized.adjustments.geometry.cropRect.height >= CropRect.MIN_SIZE - 1e-5f)
        assertEquals(ToneCurveAdjustments.Default, sanitized.adjustments.toneCurves)
        assertEquals(HslAdjustments.Default, sanitized.adjustments.hsl)
    }

    @Test
    fun roundTripsMs7bToneCurvesAndHslAndClampsMalformedPayloads() = runTest {
        val dir = tempFolder.newFolder("sessions-ms7b")
        val repository = LocalEditSessionRepository(dir, Dispatchers.Unconfined)

        val fullSession = EditingSession(
            photoId = "ms7b-1",
            adjustments = EditAdjustments(
                exposure = 0.4f,
                geometry = GeometryAdjustments(rotationQuarterTurns = 2),
                toneCurves = ToneCurveAdjustments(
                    rgb = listOf(CurvePoint(0f, 0.04f), CurvePoint(0.5f, 0.62f), CurvePoint(1f, 0.96f)),
                    blue = listOf(CurvePoint(0f, 0f), CurvePoint(0.75f, 0.85f), CurvePoint(1f, 1f)),
                ),
                hsl = HslAdjustments(
                    orange = HslBandAdjustment(hue = -12f, saturation = 18f, luminance = 10f),
                    blue = HslBandAdjustment(hue = 24f, saturation = -35f, luminance = -20f),
                ),
            ),
            updatedAtEpochMs = 42_000L,
        )

        repository.saveSession(fullSession)
        assertEquals(fullSession, repository.getSession("ms7b-1"))

        val malformedPayload = """
            {"schemaVersion":1,"photoId":"bad-7b","updatedAtEpochMs":10,"adjustments":{"exposure":0.0},"toneCurves":{"rgb":[[-0.5,1.5],[0.5,0.4],[1.2,-0.1]]},"hsl":{"red":{"h":250.0,"s":-300.0,"l":42.0}}}
        """.trimIndent()
        val parsed = EditSessionSerializer.deserialize(malformedPayload)
        assertEquals(0f, parsed.adjustments.toneCurves.rgb.first().x, 0f)
        assertEquals(1f, parsed.adjustments.toneCurves.rgb.first().y, 0f)
        assertEquals(1f, parsed.adjustments.toneCurves.rgb.last().x, 0f)
        assertEquals(0f, parsed.adjustments.toneCurves.rgb.last().y, 0f)
        assertEquals(100f, parsed.adjustments.hsl.red.hue, 0f)
        assertEquals(-100f, parsed.adjustments.hsl.red.saturation, 0f)
        assertEquals(42f, parsed.adjustments.hsl.red.luminance, 0f)

        // Resetting back to all-default deletes persisted session
        repository.saveSession(EditingSession(photoId = "ms7b-1", adjustments = EditAdjustments.Default))
        assertNull(repository.getSession("ms7b-1"))
    }

    @Test
    fun loadsLegacyMs7bSessionAndRoundTripsMs7cColorGradingAndDetailWithClamping() = runTest {
        val dir = tempFolder.newFolder("sessions-ms7c")
        val repository = LocalEditSessionRepository(dir, Dispatchers.Unconfined)

        // Legacy MS7B JSON without "colorGrading" or "detail"
        val legacy7bJson = """
            {"schemaVersion":1,"photoId":"legacy-7b","updatedAtEpochMs":500,"adjustments":{"exposure":0.5},"hsl":{"orange":{"h":10.0,"s":20.0,"l":-5.0}}}
        """.trimIndent()
        val legacySession = EditSessionSerializer.deserialize(legacy7bJson)
        assertEquals(ColorGradingAdjustments.Default, legacySession.adjustments.colorGrading)
        assertEquals(DetailAdjustments.Default, legacySession.adjustments.detail)
        assertEquals(10f, legacySession.adjustments.hsl.orange.hue, 0f)

        val ms7cSession = EditingSession(
            photoId = "ms7c-1",
            adjustments = EditAdjustments(
                colorGrading = ColorGradingAdjustments(
                    shadows = ColorWheelAdjustment(hue = 215f, saturation = 42f, luminance = -15f),
                    highlights = ColorWheelAdjustment(hue = 38f, saturation = 28f, luminance = 12f),
                    blending = 68f,
                    balance = -22f,
                ),
                detail = DetailAdjustments(
                    sharpening = 55f,
                    sharpeningRadius = 1.6f,
                    sharpeningMasking = 35f,
                    luminanceNoiseReduction = 25f,
                    colorNoiseReduction = 40f,
                ),
            ),
            updatedAtEpochMs = 88_000L,
        )
        repository.saveSession(ms7cSession)
        assertEquals(ms7cSession, repository.getSession("ms7c-1"))

        val malformedPayload = """
            {"schemaVersion":1,"photoId":"bad-7c","updatedAtEpochMs":10,"adjustments":{"exposure":0.0},"colorGrading":{"shadows":{"h":750.0,"s":200.0,"l":-250.0},"blending":180.0,"balance":-180.0},"detail":{"sharpening":200.0,"sharpeningRadius":12.0,"sharpeningMasking":-40.0,"luminanceNoiseReduction":140.0,"colorNoiseReduction":-10.0}}
        """.trimIndent()
        val sanitized = EditSessionSerializer.deserialize(malformedPayload)
        assertEquals(30f, sanitized.adjustments.colorGrading.shadows.hue, 0f)
        assertEquals(100f, sanitized.adjustments.colorGrading.shadows.saturation, 0f)
        assertEquals(-100f, sanitized.adjustments.colorGrading.shadows.luminance, 0f)
        assertEquals(100f, sanitized.adjustments.colorGrading.blending, 0f)
        assertEquals(-100f, sanitized.adjustments.colorGrading.balance, 0f)
        assertEquals(100f, sanitized.adjustments.detail.sharpening, 0f)
        assertEquals(3.0f, sanitized.adjustments.detail.sharpeningRadius, 0f)
        assertEquals(0f, sanitized.adjustments.detail.sharpeningMasking, 0f)
        assertEquals(100f, sanitized.adjustments.detail.luminanceNoiseReduction, 0f)
        assertEquals(0f, sanitized.adjustments.detail.colorNoiseReduction, 0f)

        repository.saveSession(EditingSession(photoId = "ms7c-1", adjustments = EditAdjustments.Default))
        assertNull(repository.getSession("ms7c-1"))
    }

    @Test
    fun loadsLegacyMs7cSessionAndRoundTripsMs8aEffectsWithClamping() = runTest {
        val dir = tempFolder.newFolder("sessions-ms8a")
        val repository = LocalEditSessionRepository(dir, Dispatchers.Unconfined)

        // Legacy MS7C JSON without "effects"
        val legacy7cJson = """
            {"schemaVersion":1,"photoId":"legacy-7c","updatedAtEpochMs":500,"adjustments":{"exposure":0.35},"detail":{"sharpening":45.0,"sharpeningRadius":1.4,"sharpeningMasking":20.0,"luminanceNoiseReduction":15.0,"colorNoiseReduction":10.0}}
        """.trimIndent()
        val legacySession = EditSessionSerializer.deserialize(legacy7cJson)
        assertEquals(EffectsAdjustments.Default, legacySession.adjustments.effects)
        assertEquals(45f, legacySession.adjustments.detail.sharpening, 0f)

        val ms8aSession = EditingSession(
            photoId = "ms8a-1",
            adjustments = EditAdjustments(
                effects = EffectsAdjustments(
                    texture = 42f,
                    clarity = -25f,
                    dehaze = 35f,
                    vignetteAmount = -55f,
                    vignetteMidpoint = 62f,
                    vignetteFeather = 48f,
                    grainAmount = 28f,
                    grainSize = 40f,
                    glowAmount = 32f,
                    glowRadius = 70f,
                ),
            ),
            updatedAtEpochMs = 99_000L,
        )
        repository.saveSession(ms8aSession)
        assertEquals(ms8aSession, repository.getSession("ms8a-1"))

        val malformedPayload = """
            {"schemaVersion":1,"photoId":"bad-8a","updatedAtEpochMs":10,"adjustments":{"exposure":0.0},"effects":{"texture":250.0,"clarity":-250.0,"dehaze":180.0,"vignetteAmount":-190.0,"vignetteMidpoint":160.0,"vignetteFeather":-20.0,"grainAmount":130.0,"grainSize":-5.0,"glowAmount":120.0,"glowRadius":150.0}}
        """.trimIndent()
        val sanitized = EditSessionSerializer.deserialize(malformedPayload)
        assertEquals(100f, sanitized.adjustments.effects.texture, 0f)
        assertEquals(-100f, sanitized.adjustments.effects.clarity, 0f)
        assertEquals(100f, sanitized.adjustments.effects.dehaze, 0f)
        assertEquals(-100f, sanitized.adjustments.effects.vignetteAmount, 0f)
        assertEquals(100f, sanitized.adjustments.effects.vignetteMidpoint, 0f)
        assertEquals(0f, sanitized.adjustments.effects.vignetteFeather, 0f)
        assertEquals(100f, sanitized.adjustments.effects.grainAmount, 0f)
        assertEquals(0f, sanitized.adjustments.effects.grainSize, 0f)
        assertEquals(100f, sanitized.adjustments.effects.glowAmount, 0f)
        assertEquals(100f, sanitized.adjustments.effects.glowRadius, 0f)

        repository.saveSession(EditingSession(photoId = "ms8a-1", adjustments = EditAdjustments.Default))
        assertNull(repository.getSession("ms8a-1"))
    }

    @Test
    fun loadsLegacyMs8aSessionAndRoundTripsMs8bOpticsWithClamping() = runTest {
        val dir = tempFolder.newFolder("sessions-ms8b")
        val repository = LocalEditSessionRepository(dir, Dispatchers.Unconfined)

        // Legacy MS8A JSON without "optics"
        val legacy8aJson = """
            {"schemaVersion":1,"photoId":"legacy-8a","updatedAtEpochMs":777,"adjustments":{"exposure":0.25},"effects":{"texture":30.0}}
        """.trimIndent()
        val legacySession = EditSessionSerializer.deserialize(legacy8aJson)
        assertEquals(OpticsAdjustments.Default, legacySession.adjustments.optics)
        assertEquals(30f, legacySession.adjustments.effects.texture, 0f)

        val ms8bSession = EditingSession(
            photoId = "ms8b-1",
            adjustments = EditAdjustments(
                optics = OpticsAdjustments(
                    removeChromaticAberration = true,
                    defringeAmount = 75f,
                    enableLensCorrection = true,
                    distortion = -28f,
                    lensVignette = 40f,
                ),
            ),
            updatedAtEpochMs = 101_000L,
        )
        repository.saveSession(ms8bSession)
        assertEquals(ms8bSession, repository.getSession("ms8b-1"))

        val malformedPayload = """
            {"schemaVersion":1,"photoId":"bad-8b","updatedAtEpochMs":10,"adjustments":{"exposure":0.0},"optics":{"removeChromaticAberration":true,"defringeAmount":180.0,"enableLensCorrection":true,"distortion":-250.0,"lensVignette":250.0}}
        """.trimIndent()
        val sanitized = EditSessionSerializer.deserialize(malformedPayload)
        assertTrue(sanitized.adjustments.optics.removeChromaticAberration)
        assertEquals(100f, sanitized.adjustments.optics.defringeAmount, 0f)
        assertTrue(sanitized.adjustments.optics.enableLensCorrection)
        assertEquals(-100f, sanitized.adjustments.optics.distortion, 0f)
        assertEquals(100f, sanitized.adjustments.optics.lensVignette, 0f)

        repository.saveSession(EditingSession(photoId = "ms8b-1", adjustments = EditAdjustments.Default))
        assertNull(repository.getSession("ms8b-1"))
    }

    @Test
    fun loadsLegacyMs8bSessionAndRoundTripsMs8dRetouchWithClamping() = runTest {
        val dir = tempFolder.newFolder("sessions-ms8d")
        val repository = LocalEditSessionRepository(dir, Dispatchers.Unconfined)

        // Legacy MS8B/8C JSON without "retouch"
        val legacy8bJson = """
            {"schemaVersion":1,"photoId":"legacy-8b","updatedAtEpochMs":888,"adjustments":{"exposure":0.3},"optics":{"removeChromaticAberration":true,"defringeAmount":50.0,"enableLensCorrection":false,"distortion":0.0,"lensVignette":0.0}}
        """.trimIndent()
        val legacySession = EditSessionSerializer.deserialize(legacy8bJson)
        assertEquals(RetouchAdjustments.Default, legacySession.adjustments.retouch)
        assertTrue(legacySession.adjustments.optics.removeChromaticAberration)

        val ms8dSession = EditingSession(
            photoId = "ms8d-1",
            adjustments = EditAdjustments(
                retouch = RetouchAdjustments(
                    healSpots = listOf(
                        BlemishHealSpot(
                            id = "h-1",
                            target = NormalizedPoint(0.42f, 0.36f),
                            source = NormalizedPoint(0.55f, 0.39f),
                            radius = 0.03f,
                            feather = 0.65f,
                            opacity = 0.9f,
                        ),
                    ),
                    redEyeSpots = listOf(
                        RedEyeSpot(
                            id = "re-1",
                            center = NormalizedPoint(0.31f, 0.28f),
                            radius = 0.02f,
                            darken = 0.7f,
                        ),
                    ),
                    smoothStrokes = listOf(
                        SkinSmoothStroke(
                            id = "sm-1",
                            points = listOf(NormalizedPoint(0.4f, 0.5f), NormalizedPoint(0.5f, 0.55f)),
                            radius = 0.045f,
                            amount = 0.5f,
                            feather = 0.7f,
                        ),
                    ),
                ),
            ),
            updatedAtEpochMs = 202_000L,
        )
        repository.saveSession(ms8dSession)
        assertEquals(ms8dSession, repository.getSession("ms8d-1"))

        val malformedPayload = """
            {"schemaVersion":1,"photoId":"bad-8d","updatedAtEpochMs":10,"adjustments":{"exposure":0.0},"retouch":{"healSpots":[{"id":"h","targetX":1.8,"targetY":-0.3,"sourceX":0.5,"sourceY":0.5,"radius":5.0,"feather":2.0,"opacity":-1.0}],"redEyeSpots":[{"id":"r","centerX":-0.2,"centerY":1.4,"radius":0.0,"darken":3.0}],"smoothStrokes":[{"id":"s","radius":9.0,"amount":2.5,"feather":-0.5,"points":[{"x":0.2,"y":0.2},{"x":1.5,"y":-0.4}]}]}}
        """.trimIndent()
        val sanitized = EditSessionSerializer.deserialize(malformedPayload)
        val spot = sanitized.adjustments.retouch.healSpots.single()
        assertEquals(1f, spot.target.x, 0f)
        assertEquals(0f, spot.target.y, 0f)
        assertEquals(BlemishHealSpot.MAX_RADIUS, spot.radius, 0f)
        assertEquals(1f, spot.feather, 0f)
        assertEquals(0f, spot.opacity, 0f)

        val redEye = sanitized.adjustments.retouch.redEyeSpots.single()
        assertEquals(0f, redEye.center.x, 0f)
        assertEquals(1f, redEye.center.y, 0f)
        assertEquals(RedEyeSpot.MIN_RADIUS, redEye.radius, 0f)
        assertEquals(1f, redEye.darken, 0f)

        val stroke = sanitized.adjustments.retouch.smoothStrokes.single()
        assertEquals(SkinSmoothStroke.MAX_RADIUS, stroke.radius, 0f)
        assertEquals(1f, stroke.amount, 0f)
        assertEquals(0f, stroke.feather, 0f)
        assertEquals(1f, stroke.points.last().x, 0f)
        assertEquals(0f, stroke.points.last().y, 0f)

        repository.saveSession(EditingSession(photoId = "ms8d-1", adjustments = EditAdjustments.Default))
        assertNull(repository.getSession("ms8d-1"))
    }

    @Test
    fun loadsLegacyMs8dSessionAndRoundTripsMs8eMaskingWithClamping() = runTest {
        val dir = tempFolder.newFolder("sessions-ms8e")
        val repository = LocalEditSessionRepository(dir, Dispatchers.Unconfined)

        // Legacy MS8D JSON without "masking"
        val legacy8dJson = """
            {"schemaVersion":1,"photoId":"legacy-8d","updatedAtEpochMs":999,"adjustments":{"exposure":0.2}}
        """.trimIndent()
        val legacySession = EditSessionSerializer.deserialize(legacy8dJson)
        assertEquals(MaskingAdjustments.Default, legacySession.adjustments.masking)

        val ms8eSession = EditingSession(
            photoId = "ms8e-1",
            adjustments = EditAdjustments(
                masking = MaskingAdjustments(
                    enabled = true,
                    target = MaskTarget.BACKGROUND,
                    feather = 0.40f,
                    luminanceRange = LuminanceRangeMask(
                        enabled = true,
                        minLuma = 0.2f,
                        maxLuma = 0.85f,
                        feather = 0.12f,
                    ),
                    adjustments = LocalMaskAdjustments(
                        exposure = -0.55f,
                        contrast = 15f,
                        highlights = -25f,
                        shadows = 10f,
                        temperature = -12f,
                        saturation = -35f,
                        blurAmount = 60f,
                    ),
                ),
            ),
            updatedAtEpochMs = 303_000L,
        )
        repository.saveSession(ms8eSession)
        assertEquals(ms8eSession, repository.getSession("ms8e-1"))

        val malformedPayload = """
            {"schemaVersion":1,"photoId":"bad-8e","updatedAtEpochMs":10,"adjustments":{"exposure":0.0},"masking":{"enabled":true,"target":"invalid","feather":4.0,"luminanceRange":{"enabled":true,"minLuma":0.9,"maxLuma":0.2,"feather":2.0},"adjustments":{"exposure":9.0,"contrast":-250.0,"highlights":150.0,"shadows":-150.0,"temperature":180.0,"saturation":-180.0,"blurAmount":200.0}}}
        """.trimIndent()
        val sanitized = EditSessionSerializer.deserialize(malformedPayload).adjustments.masking
        assertEquals(MaskTarget.SUBJECT, sanitized.target)
        assertEquals(1f, sanitized.feather, 0f)
        assertTrue(sanitized.luminanceRange.minLuma <= sanitized.luminanceRange.maxLuma)
        assertEquals(LuminanceRangeMask.MAX_FEATHER, sanitized.luminanceRange.feather, 0f)
        assertEquals(LocalMaskAdjustments.MAX_EXPOSURE, sanitized.adjustments.exposure, 0f)
        assertEquals(-100f, sanitized.adjustments.contrast, 0f)
        assertEquals(100f, sanitized.adjustments.blurAmount, 0f)

        repository.saveSession(EditingSession(photoId = "ms8e-1", adjustments = EditAdjustments.Default))
        assertNull(repository.getSession("ms8e-1"))
    }

    @Test
    fun loadsLegacyMs8e1SessionAndRoundTripsMs8e2MaskModesAndFaceReshapeWithClamping() = runTest {
        val dir = tempFolder.newFolder("sessions-ms8e2")
        val repository = LocalEditSessionRepository(dir, Dispatchers.Unconfined)

        // Legacy MS8E-1 JSON without "sourceMode", "promptPoints", "refinementStrokes", or "faceReshape"
        val legacy8e1Json = """
            {"schemaVersion":1,"photoId":"legacy-8e1","updatedAtEpochMs":1001,"adjustments":{"exposure":0.1},"masking":{"enabled":true,"target":"background","feather":0.3,"luminanceRange":{"enabled":false,"minLuma":0.0,"maxLuma":1.0,"feather":0.15},"adjustments":{"exposure":-0.4,"contrast":0.0,"highlights":0.0,"shadows":0.0,"temperature":0.0,"saturation":0.0,"blurAmount":25.0}}}
        """.trimIndent()
        val legacySession = EditSessionSerializer.deserialize(legacy8e1Json)
        assertEquals(MaskSourceMode.AUTO_SUBJECT, legacySession.adjustments.masking.sourceMode)
        assertTrue(legacySession.adjustments.masking.promptPoints.isEmpty())
        assertTrue(legacySession.adjustments.masking.refinementStrokes.isEmpty())
        assertEquals(FaceReshapeAdjustments.Default, legacySession.adjustments.faceReshape)

        val ms8e2Session = EditingSession(
            photoId = "ms8e2-1",
            adjustments = EditAdjustments(
                faceReshape = FaceReshapeAdjustments(
                    eyeSize = 32f,
                    noseSlim = 48f,
                    jawSlim = 25f,
                    lipFullness = -18f,
                    faceIndex = 1,
                ),
                masking = MaskingAdjustments(
                    enabled = true,
                    target = MaskTarget.SUBJECT,
                    sourceMode = MaskSourceMode.OBJECT_TAP,
                    promptPoints = listOf(
                        MaskPromptPoint(x = 0.42f, y = 0.53f, positive = true),
                        MaskPromptPoint(x = 0.81f, y = 0.24f, positive = false),
                    ),
                    refinementStrokes = listOf(
                        MaskRefinementStroke(
                            id = "mr-1",
                            points = listOf(NormalizedPoint(0.2f, 0.3f), NormalizedPoint(0.35f, 0.45f)),
                            radius = 0.05f,
                            feather = 0.4f,
                            erase = false,
                        ),
                    ),
                    feather = 0.35f,
                    adjustments = LocalMaskAdjustments(exposure = 0.4f, blurAmount = 20f),
                ),
            ),
            updatedAtEpochMs = 404_000L,
        )
        repository.saveSession(ms8e2Session)
        assertEquals(ms8e2Session, repository.getSession("ms8e2-1"))

        val malformedPayload = """
            {"schemaVersion":1,"photoId":"bad-8e2","updatedAtEpochMs":10,"adjustments":{"exposure":0.0},"faceReshape":{"eyeSize":400.0,"noseSlim":-300.0,"jawSlim":50.0,"lipFullness":120.0,"faceIndex":-2},"masking":{"enabled":true,"sourceMode":"manual_brush","promptPoints":[{"x":1.9,"y":-0.4,"positive":false}],"refinementStrokes":[{"id":"s","radius":9.0,"feather":2.5,"erase":true,"points":[{"x":-0.5,"y":1.5}]}]}}
        """.trimIndent()
        val sanitized = EditSessionSerializer.deserialize(malformedPayload).adjustments
        assertEquals(100f, sanitized.faceReshape.eyeSize, 0f)
        assertEquals(-100f, sanitized.faceReshape.noseSlim, 0f)
        assertEquals(100f, sanitized.faceReshape.lipFullness, 0f)
        assertEquals(0, sanitized.faceReshape.faceIndex)
        assertEquals(MaskSourceMode.MANUAL_BRUSH, sanitized.masking.sourceMode)
        assertEquals(1f, sanitized.masking.promptPoints.single().x, 0f)
        assertEquals(0f, sanitized.masking.promptPoints.single().y, 0f)
        assertEquals(MaskRefinementStroke.MAX_RADIUS, sanitized.masking.refinementStrokes.single().radius, 0f)
        assertEquals(1f, sanitized.masking.refinementStrokes.single().feather, 0f)
        assertTrue(sanitized.masking.refinementStrokes.single().erase)

        repository.saveSession(EditingSession(photoId = "ms8e2-1", adjustments = EditAdjustments.Default))
        assertNull(repository.getSession("ms8e2-1"))
    }

    @Test
    fun loadsLegacyMs8e2SessionAndRoundTripsMs8fVisionWithReferenceStatsAndClamping() = runTest {
        val dir = tempFolder.newFolder("sessions-ms8f")
        val repository = LocalEditSessionRepository(dir, Dispatchers.Unconfined)

        // Legacy MS8E-2 JSON without "vision" loads cleanly as HarmonixVisionAdjustments.Default
        val legacy8e2Json = """
            {"schemaVersion":1,"photoId":"legacy-8e2","updatedAtEpochMs":1002,"adjustments":{"exposure":0.2},"faceReshape":{"eyeSize":20.0,"noseSlim":0.0,"jawSlim":0.0,"lipFullness":0.0,"faceIndex":0}}
        """.trimIndent()
        val legacySession = EditSessionSerializer.deserialize(legacy8e2Json)
        assertEquals(HarmonixVisionAdjustments.Default, legacySession.adjustments.vision)
        assertEquals(20f, legacySession.adjustments.faceReshape.eyeSize, 0f)

        val ms8fSession = EditingSession(
            photoId = "ms8f-1",
            adjustments = EditAdjustments(
                vision = HarmonixVisionAdjustments(
                    toneMapper = VisionToneMapper.AGX_PUNCH,
                    lookProfile = VisionLookProfile.CINE_WARM,
                    lookStrength = 75f,
                    highlightRollOff = 40f,
                    halationIntensity = 55f,
                    halationThreshold = 0.78f,
                    halationRadius = 32f,
                    referenceMatch = ReferenceColorStats(
                        meanL = 0.58f,
                        stdL = 0.14f,
                        meanA = 0.03f,
                        stdA = 0.04f,
                        meanB = 0.06f,
                        stdB = 0.05f,
                        label = "FilmRef.jpg",
                    ),
                    referenceMatchStrength = 65f,
                ),
            ),
            updatedAtEpochMs = 505_000L,
        )
        repository.saveSession(ms8fSession)
        assertEquals(ms8fSession, repository.getSession("ms8f-1"))

        val malformedPayload = """
            {"schemaVersion":1,"photoId":"bad-8f","updatedAtEpochMs":10,"adjustments":{"exposure":0.0},"vision":{"toneMapper":"agx_neutral","lookProfile":"silver_bw","lookStrength":250.0,"highlightRollOff":-25.0,"halationIntensity":180.0,"halationThreshold":1.8,"halationRadius":1.0,"referenceMatchStrength":120.0,"referenceMatch":{"meanL":2.5,"stdL":0.0,"meanA":-2.0,"stdA":5.0,"meanB":2.0,"stdB":-1.0,"label":"   Too   Much   Space   "}}}
        """.trimIndent()
        val sanitized = EditSessionSerializer.deserialize(malformedPayload).adjustments.vision
        assertEquals(VisionToneMapper.AGX_NEUTRAL, sanitized.toneMapper)
        assertEquals(VisionLookProfile.SILVER_BW, sanitized.lookProfile)
        assertEquals(100f, sanitized.lookStrength, 0f)
        assertEquals(0f, sanitized.highlightRollOff, 0f)
        assertEquals(100f, sanitized.halationIntensity, 0f)
        assertEquals(HarmonixVisionAdjustments.MAX_HALATION_THRESHOLD, sanitized.halationThreshold, 0f)
        assertEquals(HarmonixVisionAdjustments.MIN_HALATION_RADIUS, sanitized.halationRadius, 0f)
        assertEquals(100f, sanitized.referenceMatchStrength, 0f)
        val ref = sanitized.referenceMatch!!
        assertEquals(1f, ref.meanL, 0f)
        assertEquals(ReferenceColorStats.MIN_STD, ref.stdL, 0f)
        assertEquals(-ReferenceColorStats.MAX_AB, ref.meanA, 0f)
        assertEquals(ReferenceColorStats.MAX_AB, ref.stdA, 0f)
        assertEquals("Too Much Space", ref.label)

        repository.saveSession(EditingSession(photoId = "ms8f-1", adjustments = EditAdjustments.Default))
        assertNull(repository.getSession("ms8f-1"))
    }

    @Test
    fun loadsLegacyMs8fSessionAndRoundTripsMs8gLensBlurWithClamping() = runTest {
        val dir = tempFolder.newFolder("sessions-ms8g")
        val repository = LocalEditSessionRepository(dir, Dispatchers.Unconfined)

        // Legacy MS8F JSON without "lensBlur" loads cleanly as LensBlurAdjustments.Default
        val legacy8fJson = """
            {"schemaVersion":1,"photoId":"legacy-8f","updatedAtEpochMs":1003,"adjustments":{"exposure":0.2},"vision":{"toneMapper":"agx_neutral","lookProfile":"none","lookStrength":100.0,"highlightRollOff":0.0,"halationIntensity":0.0,"halationThreshold":0.8,"halationRadius":25.0,"referenceMatchStrength":0.0}}
        """.trimIndent()
        val legacySession = EditSessionSerializer.deserialize(legacy8fJson)
        assertEquals(LensBlurAdjustments.Default, legacySession.adjustments.lensBlur)

        val ms8gSession = EditingSession(
            photoId = "ms8g-1",
            adjustments = EditAdjustments(
                lensBlur = LensBlurAdjustments(
                    blurAmount = 65f,
                    focalDepth = 0.72f,
                    focusPointX = 0.35f,
                    focusPointY = 0.42f,
                    focusRange = 28f,
                    bokehBoost = 55f,
                    apertureShape = BokehApertureShape.OCTAGONAL,
                ),
            ),
            updatedAtEpochMs = 606_000L,
        )
        repository.saveSession(ms8gSession)
        assertEquals(ms8gSession, repository.getSession("ms8g-1"))

        val malformedPayload = """
            {"schemaVersion":1,"photoId":"bad-8g","updatedAtEpochMs":10,"adjustments":{"exposure":0.0},"lensBlur":{"blurAmount":250.0,"focalDepth":-0.4,"focusPointX":1.8,"focusRange":150.0,"bokehBoost":-12.0,"apertureShape":"hexagonal"}}
        """.trimIndent()
        val sanitized = EditSessionSerializer.deserialize(malformedPayload).adjustments.lensBlur
        assertEquals(100f, sanitized.blurAmount, 0f)
        assertEquals(0f, sanitized.focalDepth, 0f)
        // Missing focusPointY strips unpaired focusPointX
        assertNull(sanitized.focusPointX)
        assertNull(sanitized.focusPointY)
        assertEquals(100f, sanitized.focusRange, 0f)
        assertEquals(0f, sanitized.bokehBoost, 0f)
        assertEquals(BokehApertureShape.HEXAGONAL, sanitized.apertureShape)

        repository.saveSession(EditingSession(photoId = "ms8g-1", adjustments = EditAdjustments.Default))
        assertNull(repository.getSession("ms8g-1"))
    }
}
