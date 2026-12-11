package com.craftexpress.app.editing.state

import com.craftexpress.app.editing.curve.CurvePoint
import com.craftexpress.app.editing.curve.ToneCurveAdjustments
import com.craftexpress.app.editing.curve.ToneCurveChannel
import com.craftexpress.app.editing.detail.DetailAdjustments
import com.craftexpress.app.editing.effects.EffectsAdjustments
import com.craftexpress.app.editing.face.FaceReshapeAdjustments
import com.craftexpress.app.editing.geometry.CropRect
import com.craftexpress.app.editing.geometry.GeometryAdjustments
import com.craftexpress.app.editing.grading.ColorGradingAdjustments
import com.craftexpress.app.editing.grading.ColorGradingZone
import com.craftexpress.app.editing.grading.ColorWheelAdjustment
import com.craftexpress.app.editing.hsl.HslAdjustments
import com.craftexpress.app.editing.hsl.HslBandAdjustment
import com.craftexpress.app.editing.hsl.HslColorBand
import com.craftexpress.app.editing.masking.LocalMaskAdjustments
import com.craftexpress.app.editing.masking.MaskTarget
import com.craftexpress.app.editing.masking.MaskingAdjustments
import com.craftexpress.app.editing.model.AdjustmentParameter
import com.craftexpress.app.editing.model.EditAdjustments
import com.craftexpress.app.editing.optics.OpticsAdjustments
import com.craftexpress.app.editing.presets.BuiltInPresets
import com.craftexpress.app.editing.presets.PresetApplier
import com.craftexpress.app.editing.retouch.BlemishHealSpot
import com.craftexpress.app.editing.retouch.NormalizedPoint
import com.craftexpress.app.editing.retouch.RetouchAdjustments
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EditHistoryStateTest {

    @Test
    fun initialStateHasNoChangesOrHistory() {
        val state = EditHistoryState(photoId = "photo-1")

        assertTrue(state.isDefault)
        assertFalse(state.hasAdjustments)
        assertFalse(state.hasUnsavedChanges)
        assertFalse(state.canUndo)
        assertFalse(state.canRedo)
    }

    @Test
    fun previewUpdatesCurrentWithoutPushingHistoryUntilCommitted() {
        val initial = EditHistoryState(photoId = "photo-1")
        val snapshot = initial.current

        val preview1 = initial.previewAdjustment(AdjustmentParameter.EXPOSURE, 0.5f)
        val preview2 = preview1.previewAdjustment(AdjustmentParameter.EXPOSURE, 1.25f)

        assertEquals(1.25f, preview2.current.exposure, 0f)
        assertFalse(preview2.canUndo)
        assertTrue(preview2.hasUnsavedChanges)

        val committed = preview2.commitPreview(snapshot)
        assertTrue(committed.canUndo)
        assertEquals(1, committed.undoStack.size)
        assertEquals(EditAdjustments.Default, committed.undo().current)
    }

    @Test
    fun commitPreviewIsNoOpWhenFinalValueMatchesSnapshot() {
        val initial = EditHistoryState(photoId = "photo-1")
        val snapshot = initial.current

        val unchanged = initial
            .previewAdjustment(AdjustmentParameter.CONTRAST, 30f)
            .previewAdjustment(AdjustmentParameter.CONTRAST, 0f)
            .commitPreview(snapshot)

        assertFalse(unchanged.canUndo)
        assertTrue(unchanged.isDefault)
    }

    @Test
    fun undoRedoAndNewBranchAfterUndoBehaveDeterministically() {
        val step1 = EditHistoryState(photoId = "photo-1")
            .applyAdjustment(AdjustmentParameter.EXPOSURE, 1.0f)
        val step2 = step1.applyAdjustment(AdjustmentParameter.CONTRAST, 25f)
        val step3 = step2.applyAdjustment(AdjustmentParameter.SATURATION, 15f)

        assertTrue(step3.canUndo)
        assertFalse(step3.canRedo)

        val afterUndo1 = step3.undo()
        assertEquals(25f, afterUndo1.current.contrast, 0f)
        assertEquals(0f, afterUndo1.current.saturation, 0f)
        assertTrue(afterUndo1.canRedo)

        val afterUndo2 = afterUndo1.undo()
        assertEquals(1.0f, afterUndo2.current.exposure, 0f)
        assertEquals(0f, afterUndo2.current.contrast, 0f)

        val afterRedo = afterUndo2.redo()
        assertEquals(25f, afterRedo.current.contrast, 0f)

        val branched = afterRedo.applyAdjustment(AdjustmentParameter.TEMPERATURE, 12f)
        assertFalse(branched.canRedo)
        assertEquals(12f, branched.current.temperature, 0f)
    }

    @Test
    fun resetParameterAndResetAllAreUndoable() {
        val edited = EditHistoryState(photoId = "photo-1")
            .applyAdjustment(AdjustmentParameter.EXPOSURE, 1.5f)
            .applyAdjustment(AdjustmentParameter.VIBRANCE, 35f)

        val singleReset = edited.resetParameter(AdjustmentParameter.EXPOSURE)
        assertEquals(0f, singleReset.current.exposure, 0f)
        assertEquals(35f, singleReset.current.vibrance, 0f)

        val fullReset = singleReset.resetAll()
        assertTrue(fullReset.isDefault)
        assertTrue(fullReset.canUndo)

        val undoneReset = fullReset.undo()
        assertEquals(35f, undoneReset.current.vibrance, 0f)
    }

    @Test
    fun resetGeometryPreservesTonalAdjustmentsWhileResetAllClearsBoth() {
        val edited = EditHistoryState(photoId = "photo-geo")
            .applyAdjustment(AdjustmentParameter.EXPOSURE, 1.25f)
            .applyGeometry(
                GeometryAdjustments(
                    rotationQuarterTurns = 1,
                    straightenDegrees = 5f,
                    cropRect = CropRect(0.1f, 0.1f, 0.9f, 0.9f),
                ),
            )

        val resetCropOnly = edited.resetGeometry()
        assertEquals(1.25f, resetCropOnly.current.exposure, 0f)
        assertEquals(GeometryAdjustments.Default, resetCropOnly.current.geometry)
        assertTrue(resetCropOnly.canUndo)
        assertEquals(1, resetCropOnly.undo().current.geometry.normalizedQuarterTurns)

        val resetEverything = edited.resetAll()
        assertTrue(resetEverything.isDefault)
        assertEquals(0f, resetEverything.current.exposure, 0f)
        assertEquals(GeometryAdjustments.Default, resetEverything.current.geometry)
    }

    @Test
    fun curveAndHslHistorySupportsPreviewCommitAndGranularResets() {
        val curves = ToneCurveAdjustments(
            rgb = listOf(CurvePoint(0f, 0f), CurvePoint(0.5f, 0.65f), CurvePoint(1f, 1f)),
            red = listOf(CurvePoint(0f, 0f), CurvePoint(0.5f, 0.4f), CurvePoint(1f, 1f)),
        )
        val hsl = HslAdjustments(
            orange = HslBandAdjustment(hue = 15f, saturation = 20f, luminance = 5f),
            blue = HslBandAdjustment(saturation = -30f),
        )

        val initial = EditHistoryState(photoId = "photo-7b")
        val afterGesture = initial
            .previewToneCurves(curves)
            .commitPreview(initial.current)
            .applyHsl(hsl)

        assertTrue(afterGesture.current.hasToneCurveChanges)
        assertTrue(afterGesture.current.hasHslChanges)

        val resetRgbOnly = afterGesture.resetToneCurveChannel(ToneCurveChannel.RGB)
        assertTrue(resetRgbOnly.current.toneCurves.isChannelIdentity(ToneCurveChannel.RGB))
        assertFalse(resetRgbOnly.current.toneCurves.isChannelIdentity(ToneCurveChannel.RED))
        assertTrue(resetRgbOnly.current.hasHslChanges)

        val resetOrangeOnly = resetRgbOnly.resetHslBand(HslColorBand.ORANGE)
        assertTrue(resetOrangeOnly.current.hsl.orange.isDefault)
        assertEquals(-30f, resetOrangeOnly.current.hsl.blue.saturation, 0f)

        val clearedAll = resetOrangeOnly.resetAll()
        assertTrue(clearedAll.isDefault)
        assertTrue(clearedAll.canUndo)
    }

    @Test
    fun colorGradingAndDetailHistorySupportPreviewCommitAndGranularResets() {
        val grading = ColorGradingAdjustments(
            shadows = ColorWheelAdjustment(hue = 210f, saturation = 35f, luminance = -8f),
            highlights = ColorWheelAdjustment(hue = 40f, saturation = 25f, luminance = 10f),
        )
        val detail = DetailAdjustments(
            sharpening = 55f,
            sharpeningRadius = 1.5f,
            luminanceNoiseReduction = 30f,
        )

        val initial = EditHistoryState(photoId = "photo-7c")
        val afterGestures = initial
            .previewColorGrading(grading)
            .commitPreview(initial.current)
            .applyDetail(detail)

        assertTrue(afterGestures.current.hasColorGradingChanges)
        assertTrue(afterGestures.current.hasDetailChanges)

        val resetShadowsOnly = afterGestures.resetColorGradingZone(ColorGradingZone.SHADOWS)
        assertTrue(resetShadowsOnly.current.colorGrading.shadows.isIdentity)
        assertFalse(resetShadowsOnly.current.colorGrading.highlights.isIdentity)
        assertTrue(resetShadowsOnly.current.hasDetailChanges)

        val resetDetailOnly = resetShadowsOnly.resetDetail()
        assertFalse(resetDetailOnly.current.hasDetailChanges)
        assertTrue(resetDetailOnly.current.hasColorGradingChanges)

        val resetAll = resetDetailOnly.resetAll()
        assertTrue(resetAll.isDefault)
        assertTrue(resetAll.canUndo)
    }

    @Test
    fun effectsHistorySupportsPreviewCommitAndPresenceVsFilmFxResets() {
        val effects = EffectsAdjustments(
            texture = 35f,
            clarity = 20f,
            vignetteAmount = -45f,
            grainAmount = 30f,
        )
        val initial = EditHistoryState(photoId = "photo-8a")
        val committed = initial
            .previewEffects(effects)
            .commitPreview(initial.current)

        assertTrue(committed.current.hasEffectsChanges)
        assertEquals(1, committed.undoStack.size)

        val resetPresenceOnly = committed.resetPresence()
        assertFalse(resetPresenceOnly.current.effects.hasPresenceChanges)
        assertTrue(resetPresenceOnly.current.effects.hasFilmFxChanges)

        val resetFilmFxToo = resetPresenceOnly.resetFilmFx()
        assertFalse(resetFilmFxToo.current.hasEffectsChanges)
        assertTrue(resetFilmFxToo.isDefault)
        assertEquals(3, resetFilmFxToo.undoStack.size)
    }

    @Test
    fun opticsHistorySupportsApplyPreviewCommitAndResetOptics() {
        val initial = EditHistoryState(photoId = "photo-8b")
        val toggledCa = initial.applyOptics(OpticsAdjustments(removeChromaticAberration = true))
        assertTrue(toggledCa.current.hasOpticsChanges)
        assertEquals(1, toggledCa.undoStack.size)

        val afterSlider = toggledCa
            .previewOptics(OpticsAdjustments(removeChromaticAberration = true, enableLensCorrection = true, distortion = 35f))
            .commitPreview(toggledCa.current)
        assertEquals(2, afterSlider.undoStack.size)
        assertEquals(35f, afterSlider.current.optics.distortion, 0f)

        val resetOptics = afterSlider.resetOptics()
        assertEquals(OpticsAdjustments.Default, resetOptics.current.optics)
        assertTrue(resetOptics.isDefault)
        assertEquals(3, resetOptics.undoStack.size)
    }

    @Test
    fun applyingPresetAndScrubbingAmountCommitSingleUndoableHistoryEntries() {
        val baseGeo = GeometryAdjustments(
            rotationQuarterTurns = 1,
            cropRect = CropRect(0.1f, 0.1f, 0.9f, 0.9f),
        )
        val initial = EditHistoryState(
            photoId = "photo-8c",
            current = EditAdjustments(exposure = 0.25f, geometry = baseGeo),
        )
        val warmFilm = BuiltInPresets.all.first { it.id == "builtin_warm_film" }
        val fullApplied = PresetApplier.apply(initial.current, warmFilm, 100f)

        val afterTap = initial.applyAdjustments(fullApplied)
        assertEquals(1, afterTap.undoStack.size)
        assertEquals(baseGeo, afterTap.current.geometry)
        assertEquals(warmFilm.adjustments.temperature, afterTap.current.temperature, 0f)

        // Undo reverts the entire preset in one step while keeping base edits
        val undone = afterTap.undo()
        assertEquals(0.25f, undone.current.exposure, 0f)
        assertEquals(0f, undone.current.temperature, 0f)
        assertEquals(baseGeo, undone.current.geometry)

        // Scrubbing Amount commits once on commitPreview
        val snapshot = afterTap.current
        val halfApplied = PresetApplier.apply(initial.current, warmFilm, 50f)
        val afterScrub = afterTap
            .previewAdjustments(PresetApplier.apply(initial.current, warmFilm, 75f))
            .previewAdjustments(halfApplied)
            .commitPreview(snapshot)
        assertEquals(2, afterScrub.undoStack.size)
        assertEquals(warmFilm.adjustments.temperature * 0.5f, afterScrub.current.temperature, 1e-4f)
    }

    @Test
    fun retouchHistoryCommitsSingleEntryPerSpotOrPinMoveAndSupportsReset() {
        val initial = EditHistoryState(photoId = "photo-8d")
        val spot = BlemishHealSpot(
            id = "h1",
            target = NormalizedPoint(0.5f, 0.5f),
            source = NormalizedPoint(0.6f, 0.5f),
        )
        val added = initial.applyRetouch(RetouchAdjustments(healSpots = listOf(spot)))
        assertEquals(1, added.undoStack.size)
        assertTrue(added.current.hasRetouchChanges)

        // Pin drag previews live and commits one history entry
        val moved1 = RetouchAdjustments(healSpots = listOf(spot.copy(source = NormalizedPoint(0.65f, 0.52f))))
        val moved2 = RetouchAdjustments(healSpots = listOf(spot.copy(source = NormalizedPoint(0.70f, 0.55f))))
        val afterMove = added
            .previewRetouch(moved1)
            .previewRetouch(moved2)
            .commitPreview(added.current)
        assertEquals(2, afterMove.undoStack.size)
        assertEquals(0.70f, afterMove.current.retouch.healSpots.single().source.x, 0f)

        val undoneMove = afterMove.undo()
        assertEquals(0.6f, undoneMove.current.retouch.healSpots.single().source.x, 0f)

        val reset = afterMove.resetRetouch()
        assertTrue(reset.current.retouch.isDefault)
        assertTrue(reset.canUndo)
    }

    @Test
    fun maskingHistorySupportsPreviewCommitTargetSwitchAndReset() {
        val initial = EditHistoryState(photoId = "photo-8e")
        val initialMask = MaskingAdjustments(
            enabled = true,
            target = MaskTarget.BACKGROUND,
            adjustments = LocalMaskAdjustments(blurAmount = 40f),
        )
        val afterTarget = initial.applyMasking(initialMask)
        assertEquals(1, afterTarget.undoStack.size)
        assertTrue(afterTarget.current.hasMaskingChanges)

        val afterSlider = afterTarget
            .previewMasking(initialMask.copy(adjustments = LocalMaskAdjustments(blurAmount = 60f, exposure = -0.4f)))
            .previewMasking(initialMask.copy(adjustments = LocalMaskAdjustments(blurAmount = 75f, exposure = -0.6f)))
            .commitPreview(afterTarget.current)
        assertEquals(2, afterSlider.undoStack.size)
        assertEquals(75f, afterSlider.current.masking.adjustments.blurAmount, 0f)

        val resetMask = afterSlider.resetMasking()
        assertTrue(resetMask.current.masking.isDefault)
        assertTrue(resetMask.canUndo)
    }

    @Test
    fun faceReshapeHistorySupportsPreviewCommitUndoRedoAndReset() {
        val initial = EditHistoryState(photoId = "photo-8e2")
        val afterEyebrows = initial
            .previewFaceReshape(FaceReshapeAdjustments(eyeSize = 20f))
            .previewFaceReshape(FaceReshapeAdjustments(eyeSize = 40f, noseSlim = 25f))
            .commitPreview(initial.current)

        assertEquals(1, afterEyebrows.undoStack.size)
        assertEquals(40f, afterEyebrows.current.faceReshape.eyeSize, 0f)
        assertEquals(25f, afterEyebrows.current.faceReshape.noseSlim, 0f)

        val undone = afterEyebrows.undo()
        assertTrue(undone.current.faceReshape.isDefault)
        assertTrue(undone.canRedo)

        val redone = undone.redo()
        assertEquals(40f, redone.current.faceReshape.eyeSize, 0f)

        val reset = redone.resetFaceReshape()
        assertTrue(reset.current.faceReshape.isDefault)
        assertTrue(reset.canUndo)
    }

    @Test
    fun historySizeIsBoundedByMaxHistorySize() {
        var state = EditHistoryState(photoId = "photo-1", maxHistorySize = 3)
        for (i in 1..5) {
            state = state.applyAdjustment(AdjustmentParameter.BRIGHTNESS, i * 10f)
        }

        assertEquals(3, state.undoStack.size)
        assertEquals(20f, state.undo().undo().undo().current.brightness, 0f)
    }
}
