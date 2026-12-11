package com.craftexpress.app.ui.editor

import android.graphics.Bitmap
import android.graphics.RenderEffect
import androidx.lifecycle.SavedStateHandle
import com.craftexpress.app.data.PhotoLibraryRepository
import com.craftexpress.app.data.model.ImportResult
import com.craftexpress.app.data.model.LibraryPhoto
import com.craftexpress.app.data.model.PhotoExifDetails
import com.craftexpress.app.editing.color.SourceColorSpace
import com.craftexpress.app.editing.color.WorkingColorSpace
import com.craftexpress.app.editing.curve.ToneCurveChannel
import com.craftexpress.app.editing.depth.BokehApertureShape
import com.craftexpress.app.editing.depth.DepthMapBuffer
import com.craftexpress.app.editing.detail.DetailAdjustments
import com.craftexpress.app.editing.effects.EffectsAdjustments
import com.craftexpress.app.editing.export.ExportOutcome
import com.craftexpress.app.editing.export.ExportPipeline
import com.craftexpress.app.editing.export.ExportProgress
import com.craftexpress.app.editing.export.ExportSettings
import com.craftexpress.app.editing.face.DetectedFace
import com.craftexpress.app.editing.face.FaceReshapeAdjustments
import com.craftexpress.app.editing.face.NoOpFaceLandmarkEngine
import com.craftexpress.app.editing.geometry.AspectRatioPreset
import com.craftexpress.app.editing.geometry.CropRect
import com.craftexpress.app.editing.grading.ColorGradingZone
import com.craftexpress.app.editing.hsl.HslColorBand
import com.craftexpress.app.editing.ai.AutoEnhanceAnalyzer
import com.craftexpress.app.editing.ai.InteractiveObjectMaskEngine
import com.craftexpress.app.editing.ai.SubjectMaskEngine
import com.craftexpress.app.editing.ai.SubjectMaskResult
import com.craftexpress.app.editing.masking.LocalMaskAdjustments
import com.craftexpress.app.editing.masking.MaskPromptPoint
import com.craftexpress.app.editing.masking.MaskSourceMode
import com.craftexpress.app.editing.masking.MaskStrokeMode
import com.craftexpress.app.editing.masking.MaskTarget
import com.craftexpress.app.editing.masking.MaskingAdjustments
import com.craftexpress.app.editing.masking.SoftMaskBuffer
import com.craftexpress.app.editing.model.AdjustmentParameter
import com.craftexpress.app.editing.model.EditAdjustments
import com.craftexpress.app.editing.model.EditingSession
import com.craftexpress.app.editing.optics.LensProfileCategory
import com.craftexpress.app.editing.optics.OpticsAdjustments
import com.craftexpress.app.editing.persistence.LocalEditSessionRepository
import com.craftexpress.app.editing.pipeline.EditingPipeline
import com.craftexpress.app.editing.presets.BuiltInPresets
import com.craftexpress.app.editing.presets.LocalPresetRepository
import com.craftexpress.app.editing.presets.PresetGroup
import com.craftexpress.app.editing.retouch.NormalizedPoint
import com.craftexpress.app.editing.retouch.RetouchTool
import com.craftexpress.app.editing.vision.HarmonixVisionAdjustments
import com.craftexpress.app.editing.vision.ReferenceColorStats
import com.craftexpress.app.editing.vision.VisionLookProfile
import com.craftexpress.app.editing.vision.VisionToneMapper
import com.craftexpress.app.editing.pipeline.EditorSourceResult
import com.craftexpress.app.editing.pipeline.ImageProcessingError
import com.craftexpress.app.editing.pipeline.RenderBackend
import com.craftexpress.app.editing.pipeline.RenderSession
import com.craftexpress.app.editing.pipeline.WorkingSourceHandle
import com.craftexpress.app.ui.theme.InMemoryThemeSettingsRepository
import com.craftexpress.app.ui.theme.ThemeSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class PhotoEditorViewModelTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun loadsPersistedSessionAndFallsBackToCpuBackendWhenGpuProbeFails() = runTest(testDispatcher) {
        val photo = samplePhoto("photo-1")
        val libraryRepo = FakeLibraryRepo(listOf(photo))
        val sessionRepo = LocalEditSessionRepository(tempFolder.newFolder("s1"), testDispatcher)
        sessionRepo.saveSession(
            EditingSession(
                photoId = "photo-1",
                adjustments = EditAdjustments(exposure = 1.25f, vibrance = 30f),
                updatedAtEpochMs = 100L,
            ),
        )
        val pipeline = FakeEditingPipeline(
            preferredBackend = RenderBackend.GPU_AGSL,
            gpuSupportedAtRuntime = false,
        )

        val viewModel = PhotoEditorViewModel(
            photoId = "photo-1",
            photoLibraryRepository = libraryRepo,
            editSessionRepository = sessionRepo,
            editingPipeline = pipeline,
            exportPipeline = NoOpExportPipeline(),
        )

        val job = launch { viewModel.uiState.collect {} }
        advanceUntilIdle()

        val state = viewModel.uiState.value as PhotoEditorUiState.Ready
        assertEquals("IMG_001.jpg", state.photoName)
        assertEquals(RenderBackend.CPU_FLOAT, state.activeBackend)
        assertEquals(1.25f, state.adjustments.exposure, 0f)
        assertEquals(30f, state.adjustments.vibrance, 0f)
        assertTrue(state.hasAdjustments)
        assertFalse(state.canUndo)
        assertEquals(1, pipeline.cpuRenders.size)
        job.cancel()
    }

    @Test
    fun decodeErrorSurfacesErrorStateAndRecoversOnRetry() = runTest(testDispatcher) {
        val photo = samplePhoto("photo-2")
        val libraryRepo = FakeLibraryRepo(listOf(photo))
        val sessionRepo = LocalEditSessionRepository(tempFolder.newFolder("s2"), testDispatcher)
        val pipeline = FakeEditingPipeline(
            sourceError = ImageProcessingError.UNSUPPORTED_FORMAT,
        )

        val viewModel = PhotoEditorViewModel(
            photoId = "photo-2",
            photoLibraryRepository = libraryRepo,
            editSessionRepository = sessionRepo,
            editingPipeline = pipeline,
            exportPipeline = NoOpExportPipeline(),
        )

        val job = launch { viewModel.uiState.collect {} }
        advanceUntilIdle()

        assertEquals(
            PhotoEditorUiState.Error(ImageProcessingError.UNSUPPORTED_FORMAT),
            viewModel.uiState.value,
        )

        pipeline.sourceError = null
        viewModel.onRetry()
        advanceUntilIdle()

        assertTrue(viewModel.uiState.value is PhotoEditorUiState.Ready)
        job.cancel()
    }

    @Test
    fun sliderGestureCreatesSingleHistoryEntryAndPersistsAutomatically() = runTest(testDispatcher) {
        val photo = samplePhoto("photo-3")
        val libraryRepo = FakeLibraryRepo(listOf(photo))
        val sessionRepo = LocalEditSessionRepository(tempFolder.newFolder("s3"), testDispatcher)
        val pipeline = FakeEditingPipeline()

        val viewModel = PhotoEditorViewModel(
            photoId = "photo-3",
            photoLibraryRepository = libraryRepo,
            editSessionRepository = sessionRepo,
            editingPipeline = pipeline,
            exportPipeline = NoOpExportPipeline(),
        )

        val job = launch { viewModel.uiState.collect {} }
        advanceUntilIdle()

        viewModel.onSliderPreview(AdjustmentParameter.EXPOSURE, 0.25f)
        viewModel.onSliderPreview(AdjustmentParameter.EXPOSURE, 0.75f)
        viewModel.onSliderPreview(AdjustmentParameter.EXPOSURE, 1.52f)
        advanceUntilIdle()

        var state = viewModel.uiState.value as PhotoEditorUiState.Ready
        assertEquals(1.50f, state.adjustments.exposure, 0f)
        assertFalse(state.canUndo)

        viewModel.onSliderCommit()
        advanceUntilIdle()

        state = viewModel.uiState.value as PhotoEditorUiState.Ready
        assertTrue(state.canUndo)
        assertEquals(1.50f, sessionRepo.getSession("photo-3")?.adjustments?.exposure ?: -1f, 0f)

        // Single undo reverts the entire drag gesture back to 0.
        viewModel.onUndo()
        advanceUntilIdle()

        state = viewModel.uiState.value as PhotoEditorUiState.Ready
        assertEquals(0f, state.adjustments.exposure, 0f)
        assertTrue(state.canRedo)
        assertNull(sessionRepo.getSession("photo-3"))

        viewModel.onRedo()
        advanceUntilIdle()

        state = viewModel.uiState.value as PhotoEditorUiState.Ready
        assertEquals(1.50f, state.adjustments.exposure, 0f)
        assertEquals(1.50f, sessionRepo.getSession("photo-3")?.adjustments?.exposure ?: -1f, 0f)
        job.cancel()
    }

    @Test
    fun resetParameterResetAllAndCompareWorkAndPersist() = runTest(testDispatcher) {
        val photo = samplePhoto("photo-4")
        val libraryRepo = FakeLibraryRepo(listOf(photo))
        val sessionRepo = LocalEditSessionRepository(tempFolder.newFolder("s4"), testDispatcher)
        val pipeline = FakeEditingPipeline()

        val viewModel = PhotoEditorViewModel(
            photoId = "photo-4",
            photoLibraryRepository = libraryRepo,
            editSessionRepository = sessionRepo,
            editingPipeline = pipeline,
            exportPipeline = NoOpExportPipeline(),
        )

        val job = launch { viewModel.uiState.collect {} }
        advanceUntilIdle()

        viewModel.onSelectCategory(AdjustmentCategory.COLOR)
        viewModel.onSliderPreview(AdjustmentParameter.TEMPERATURE, 28f)
        viewModel.onSliderCommit()
        viewModel.onSelectParameter(AdjustmentParameter.CONTRAST)
        viewModel.onSliderPreview(AdjustmentParameter.CONTRAST, 40f)
        viewModel.onSliderCommit()
        advanceUntilIdle()

        var state = viewModel.uiState.value as PhotoEditorUiState.Ready
        assertEquals(AdjustmentCategory.LIGHT, state.selectedCategory)
        assertEquals(AdjustmentParameter.CONTRAST, state.selectedParameter)

        viewModel.onResetParameter(AdjustmentParameter.CONTRAST)
        advanceUntilIdle()

        state = viewModel.uiState.value as PhotoEditorUiState.Ready
        assertEquals(0f, state.adjustments.contrast, 0f)
        assertEquals(28f, state.adjustments.temperature, 0f)

        var emittedMessage: EditorMessage? = null
        val msgJob = launch { emittedMessage = viewModel.messages.first() }

        viewModel.onResetAll()
        advanceUntilIdle()

        state = viewModel.uiState.value as PhotoEditorUiState.Ready
        assertFalse(state.hasAdjustments)
        assertEquals(EditorMessage.ResetAllPerformed, emittedMessage)
        assertNull(sessionRepo.getSession("photo-4"))

        // Compare hold and toggle
        viewModel.onSetHoldCompare(true)
        advanceUntilIdle()
        assertTrue((viewModel.uiState.value as PhotoEditorUiState.Ready).isComparingOriginal)
        viewModel.onSetHoldCompare(false)
        viewModel.onToggleCompare()
        advanceUntilIdle()
        assertTrue((viewModel.uiState.value as PhotoEditorUiState.Ready).isComparingOriginal)

        msgJob.cancel()
        job.cancel()
    }

    @Test
    fun cropAndStraightenGesturesCommitSingleEntryAvoidCpuRerenderAndPreserveLightOnResetCrop() = runTest(testDispatcher) {
        val photo = samplePhoto("photo-crop")
        val libraryRepo = FakeLibraryRepo(listOf(photo))
        val sessionRepo = LocalEditSessionRepository(tempFolder.newFolder("s-crop"), testDispatcher)
        val pipeline = FakeEditingPipeline(preferredBackend = RenderBackend.CPU_FLOAT)

        val viewModel = PhotoEditorViewModel(
            photoId = "photo-crop",
            photoLibraryRepository = libraryRepo,
            editSessionRepository = sessionRepo,
            editingPipeline = pipeline,
            exportPipeline = NoOpExportPipeline(),
        )

        val job = launch { viewModel.uiState.collect {} }
        advanceUntilIdle()

        viewModel.onSliderPreview(AdjustmentParameter.EXPOSURE, 0.8f)
        viewModel.onSliderCommit()
        advanceUntilIdle()
        assertEquals(1, pipeline.cpuRenders.size)

        // Switching to Crop keeps selectedParameter valid and triggers no extra CPU render
        viewModel.onSelectCategory(AdjustmentCategory.CROP)
        viewModel.onBeginGeometryGesture()
        viewModel.onPreviewStraighten(15f)
        viewModel.onPreviewStraighten(20f)
        viewModel.onPreviewStraighten(0f) // scrubbing back to 0 restores full crop
        viewModel.onPreviewStraighten(10f)
        viewModel.onCommitGeometryGesture()
        advanceUntilIdle()

        var state = viewModel.uiState.value as PhotoEditorUiState.Ready
        assertEquals(AdjustmentCategory.CROP, state.selectedCategory)
        assertEquals(10f, state.adjustments.geometry.straightenDegrees, 0f)
        assertEquals(1, pipeline.cpuRenders.size) // geometry edits do not trigger CPU tonal renders

        viewModel.onRotateClockwise()
        viewModel.onFlipHorizontal()
        viewModel.onSelectAspectRatio(AspectRatioPreset.SQUARE)
        advanceUntilIdle()

        state = viewModel.uiState.value as PhotoEditorUiState.Ready
        assertEquals(AspectRatioPreset.SQUARE, state.adjustments.geometry.aspectRatioPreset)

        // Reset Crop preserves Light adjustment
        viewModel.onResetCrop()
        advanceUntilIdle()
        state = viewModel.uiState.value as PhotoEditorUiState.Ready
        assertFalse(state.adjustments.hasGeometryChanges)
        assertEquals(0.8f, state.adjustments.exposure, 0f)

        // Undo restores crop state
        viewModel.onUndo()
        advanceUntilIdle()
        state = viewModel.uiState.value as PhotoEditorUiState.Ready
        assertTrue(state.adjustments.hasGeometryChanges)
        assertTrue(state.adjustments.geometry.flipHorizontal)

        // Reset All resets both geometry and tonal edits
        viewModel.onResetAll()
        advanceUntilIdle()
        state = viewModel.uiState.value as PhotoEditorUiState.Ready
        assertTrue(state.adjustments.isDefault)
        job.cancel()
    }

    @Test
    fun toneCurveAndHslGesturesCommitSingleEntryAndSupportGranularReset() = runTest(testDispatcher) {
        val photo = samplePhoto("photo-7b")
        val libraryRepo = FakeLibraryRepo(listOf(photo))
        val sessionRepo = LocalEditSessionRepository(tempFolder.newFolder("s-7b"), testDispatcher)
        val pipeline = FakeEditingPipeline(preferredBackend = RenderBackend.CPU_FLOAT)

        val viewModel = PhotoEditorViewModel(
            photoId = "photo-7b",
            photoLibraryRepository = libraryRepo,
            editSessionRepository = sessionRepo,
            editingPipeline = pipeline,
            exportPipeline = NoOpExportPipeline(),
        )

        val job = launch { viewModel.uiState.collect {} }
        advanceUntilIdle()

        viewModel.onSelectCategory(AdjustmentCategory.CURVE)
        viewModel.onSelectCurveChannel(ToneCurveChannel.RGB)
        val addedIdx = viewModel.onAddCurvePoint(0.5f, 0.6f)
        assertEquals(1, addedIdx)
        viewModel.onBeginCurveGesture()
        val beforeDrag = (viewModel.uiState.value as PhotoEditorUiState.Ready).adjustments.toneCurves
        viewModel.onPreviewToneCurves(beforeDrag.movePoint(ToneCurveChannel.RGB, addedIdx, 0.5f, 0.7f))
        viewModel.onPreviewToneCurves(beforeDrag.movePoint(ToneCurveChannel.RGB, addedIdx, 0.5f, 0.78f))
        viewModel.onCommitCurveGesture()
        advanceUntilIdle()

        viewModel.onSelectCategory(AdjustmentCategory.HSL)
        viewModel.onSelectHslBand(HslColorBand.ORANGE)
        viewModel.onPreviewHslBand(hue = 12f, saturation = 25f, luminance = 5f)
        viewModel.onPreviewHslBand(hue = 16f, saturation = 30f, luminance = 8f)
        viewModel.onCommitHslGesture()
        advanceUntilIdle()

        var state = viewModel.uiState.value as PhotoEditorUiState.Ready
        assertEquals(0.78f, state.adjustments.toneCurves.rgb[1].y, 1e-4f)
        assertEquals(16f, state.adjustments.hsl.orange.hue, 0f)
        assertTrue(state.canUndo)

        // Single undo reverts entire HSL band scrub gesture
        viewModel.onUndo()
        advanceUntilIdle()
        state = viewModel.uiState.value as PhotoEditorUiState.Ready
        assertTrue(state.adjustments.hsl.orange.isDefault)
        assertTrue(state.adjustments.hasToneCurveChanges)

        // Reset channel restores RGB while keeping other state intact
        viewModel.onResetCurveChannel()
        advanceUntilIdle()
        state = viewModel.uiState.value as PhotoEditorUiState.Ready
        assertFalse(state.adjustments.hasToneCurveChanges)
        job.cancel()
    }

    @Test
    fun colorGradingAndDetailGesturesCommitSingleEntryAndSupportGranularReset() = runTest(testDispatcher) {
        val photo = samplePhoto("photo-7c")
        val libraryRepo = FakeLibraryRepo(listOf(photo))
        val sessionRepo = LocalEditSessionRepository(tempFolder.newFolder("s-7c"), testDispatcher)
        val pipeline = FakeEditingPipeline(preferredBackend = RenderBackend.CPU_FLOAT)

        val viewModel = PhotoEditorViewModel(
            photoId = "photo-7c",
            photoLibraryRepository = libraryRepo,
            editSessionRepository = sessionRepo,
            editingPipeline = pipeline,
            exportPipeline = NoOpExportPipeline(),
        )

        val job = launch { viewModel.uiState.collect {} }
        advanceUntilIdle()

        viewModel.onSelectCategory(AdjustmentCategory.GRADING)
        viewModel.onSelectGradingZone(ColorGradingZone.SHADOWS)
        viewModel.onPreviewGradingWheel(hue = 215f, saturation = 30f)
        viewModel.onPreviewGradingWheel(hue = 225f, saturation = 45f)
        viewModel.onCommitGradingGesture()
        advanceUntilIdle()

        viewModel.onSelectCategory(AdjustmentCategory.DETAIL)
        viewModel.onPreviewDetail(DetailAdjustments(sharpening = 35f, luminanceNoiseReduction = 20f))
        viewModel.onPreviewDetail(DetailAdjustments(sharpening = 60f, luminanceNoiseReduction = 25f))
        viewModel.onCommitDetailGesture()
        advanceUntilIdle()

        var state = viewModel.uiState.value as PhotoEditorUiState.Ready
        assertEquals(45f, state.adjustments.colorGrading.shadows.saturation, 0f)
        assertEquals(60f, state.adjustments.detail.sharpening, 0f)
        assertTrue(state.canUndo)

        // Single undo reverts entire Detail drag gesture while preserving Color Grading
        viewModel.onUndo()
        advanceUntilIdle()
        state = viewModel.uiState.value as PhotoEditorUiState.Ready
        assertFalse(state.adjustments.hasDetailChanges)
        assertTrue(state.adjustments.hasColorGradingChanges)

        // Reset zone clears Shadows wheel cleanly
        viewModel.onResetGradingZone()
        advanceUntilIdle()
        state = viewModel.uiState.value as PhotoEditorUiState.Ready
        assertFalse(state.adjustments.hasColorGradingChanges)
        assertNull(sessionRepo.getSession("photo-7c"))
        job.cancel()
    }

    @Test
    fun effectsGesturesCommitSingleEntryAndSupportPresenceAndFilmFxResets() = runTest(testDispatcher) {
        val photo = samplePhoto("photo-8a")
        val libraryRepo = FakeLibraryRepo(listOf(photo))
        val sessionRepo = LocalEditSessionRepository(tempFolder.newFolder("s-8a"), testDispatcher)
        val pipeline = FakeEditingPipeline(preferredBackend = RenderBackend.CPU_FLOAT)

        val viewModel = PhotoEditorViewModel(
            photoId = "photo-8a",
            photoLibraryRepository = libraryRepo,
            editSessionRepository = sessionRepo,
            editingPipeline = pipeline,
            exportPipeline = NoOpExportPipeline(),
        )

        val job = launch { viewModel.uiState.collect {} }
        advanceUntilIdle()

        viewModel.onSelectCategory(AdjustmentCategory.EFFECTS)
        viewModel.onPreviewEffects(EffectsAdjustments(texture = 20f, clarity = 10f))
        viewModel.onPreviewEffects(EffectsAdjustments(texture = 45f, clarity = 30f, vignetteAmount = -50f))
        viewModel.onCommitEffectsGesture()
        advanceUntilIdle()

        var state = viewModel.uiState.value as PhotoEditorUiState.Ready
        assertEquals(45f, state.adjustments.effects.texture, 0f)
        assertEquals(-50f, state.adjustments.effects.vignetteAmount, 0f)
        assertTrue(state.canUndo)

        // Single undo reverts entire Effects scrub gesture
        viewModel.onUndo()
        advanceUntilIdle()
        state = viewModel.uiState.value as PhotoEditorUiState.Ready
        assertFalse(state.adjustments.hasEffectsChanges)

        // Redo restores Effects, then Reset Presence preserves Film FX
        viewModel.onRedo()
        viewModel.onResetPresence()
        advanceUntilIdle()
        state = viewModel.uiState.value as PhotoEditorUiState.Ready
        assertFalse(state.adjustments.effects.hasPresenceChanges)
        assertTrue(state.adjustments.effects.hasVignette)

        viewModel.onResetAll()
        advanceUntilIdle()
        assertNull(sessionRepo.getSession("photo-8a"))
        job.cancel()
    }

    @Test
    fun opticsTogglesAutoPopulateFromExifPreserveCustomSlidersAndSupportUndoReset() = runTest(testDispatcher) {
        val photo = samplePhoto("photo-8b")
        val libraryRepo = FakeLibraryRepo(
            initialPhotos = listOf(photo),
            exifDetails = PhotoExifDetails(
                displayName = photo.displayName,
                dimensions = "4032 × 3024",
                fileSize = null,
                mimeType = "image/jpeg",
                dateTaken = null,
                camera = null,
                focalLength = "16 mm",
                aperture = null,
                exposureTime = null,
                iso = null,
                focalLengthMm = 16.0,
                focalLength35mm = 16,
                lensModel = "Ultra-wide 16mm",
            ),
        )
        val sessionRepo = LocalEditSessionRepository(tempFolder.newFolder("s-8b"), testDispatcher)
        val pipeline = FakeEditingPipeline(preferredBackend = RenderBackend.CPU_FLOAT)

        val viewModel = PhotoEditorViewModel(
            photoId = "photo-8b",
            photoLibraryRepository = libraryRepo,
            editSessionRepository = sessionRepo,
            editingPipeline = pipeline,
            exportPipeline = NoOpExportPipeline(),
        )

        val job = launch { viewModel.uiState.collect {} }
        advanceUntilIdle()

        var state = viewModel.uiState.value as PhotoEditorUiState.Ready
        assertEquals(LensProfileCategory.ULTRA_WIDE, state.detectedLensProfile?.category)

        viewModel.onSelectCategory(AdjustmentCategory.OPTICS)
        viewModel.onToggleLensCorrection(true)
        advanceUntilIdle()

        state = viewModel.uiState.value as PhotoEditorUiState.Ready
        assertTrue(state.adjustments.optics.enableLensCorrection)
        assertEquals(22f, state.adjustments.optics.distortion, 0f)
        assertEquals(24f, state.adjustments.optics.lensVignette, 0f)

        // Custom slider gesture commits cleanly
        viewModel.onPreviewOptics(state.adjustments.optics.copy(distortion = 48f))
        viewModel.onCommitOpticsGesture()
        advanceUntilIdle()

        // Toggling off then back on preserves user's custom 48f distortion instead of overwriting with EXIF defaults
        viewModel.onToggleLensCorrection(false)
        viewModel.onToggleLensCorrection(true)
        advanceUntilIdle()
        state = viewModel.uiState.value as PhotoEditorUiState.Ready
        assertEquals(48f, state.adjustments.optics.distortion, 0f)

        viewModel.onToggleChromaticAberration(true)
        advanceUntilIdle()
        state = viewModel.uiState.value as PhotoEditorUiState.Ready
        assertTrue(state.adjustments.optics.removeChromaticAberration)

        // Undo reverts CA toggle cleanly
        viewModel.onUndo()
        advanceUntilIdle()
        state = viewModel.uiState.value as PhotoEditorUiState.Ready
        assertFalse(state.adjustments.optics.removeChromaticAberration)

        viewModel.onResetOptics()
        advanceUntilIdle()
        assertEquals(OpticsAdjustments.Default, (viewModel.uiState.value as PhotoEditorUiState.Ready).adjustments.optics)
        assertNull(sessionRepo.getSession("photo-8b"))
        job.cancel()
    }

    @Test
    fun presetApplicationAmountScrubAndUserPresetCrudWorkWithSingleStepUndo() = runTest(testDispatcher) {
        val photo = samplePhoto("photo-8c")
        val libraryRepo = FakeLibraryRepo(listOf(photo))
        val sessionRepo = LocalEditSessionRepository(tempFolder.newFolder("s-8c"), testDispatcher)
        val presetRepo = LocalPresetRepository(tempFolder.newFolder("p-8c"), testDispatcher)
        val pipeline = FakeEditingPipeline(preferredBackend = RenderBackend.CPU_FLOAT)

        val viewModel = PhotoEditorViewModel(
            photoId = "photo-8c",
            photoLibraryRepository = libraryRepo,
            editSessionRepository = sessionRepo,
            editingPipeline = pipeline,
            exportPipeline = NoOpExportPipeline(),
            presetRepository = presetRepo,
        )

        val job = launch { viewModel.uiState.collect {} }
        advanceUntilIdle()

        // Establish initial crop + exposure before applying preset
        viewModel.onRotateClockwise()
        viewModel.onSliderPreview(AdjustmentParameter.EXPOSURE, 0.5f)
        viewModel.onSliderCommit()
        advanceUntilIdle()

        val warmFilm = BuiltInPresets.all.first { it.id == "builtin_warm_film" }
        viewModel.onSelectCategory(AdjustmentCategory.PRESETS)
        viewModel.onSelectPreset(warmFilm)
        advanceUntilIdle()

        var state = viewModel.uiState.value as PhotoEditorUiState.Ready
        assertEquals(warmFilm.id, state.activePresetId)
        assertEquals(100f, state.activePresetAmount, 0f)
        assertEquals(1, state.adjustments.geometry.normalizedQuarterTurns)
        assertEquals(warmFilm.adjustments.temperature, state.adjustments.temperature, 0f)

        // Amount drag commits one undoable entry
        viewModel.onPreviewPresetAmount(60f)
        viewModel.onPreviewPresetAmount(50f)
        viewModel.onCommitPresetAmount()
        advanceUntilIdle()

        state = viewModel.uiState.value as PhotoEditorUiState.Ready
        assertEquals(50f, state.activePresetAmount, 0f)
        assertEquals(warmFilm.adjustments.temperature * 0.5f, state.adjustments.temperature, 1e-4f)

        // Undo 1x returns to 100%, Undo 2x returns to pre-preset exposure + preserved crop
        viewModel.onUndo()
        advanceUntilIdle()
        state = viewModel.uiState.value as PhotoEditorUiState.Ready
        assertEquals(warmFilm.adjustments.temperature, state.adjustments.temperature, 0f)

        viewModel.onUndo()
        advanceUntilIdle()
        state = viewModel.uiState.value as PhotoEditorUiState.Ready
        assertEquals(0.5f, state.adjustments.exposure, 0f)
        assertEquals(1, state.adjustments.geometry.normalizedQuarterTurns)

        // Create, rename, and delete user preset updates UI state
        viewModel.onCreateUserPreset("Evening Look", setOf(PresetGroup.LIGHT, PresetGroup.COLOR))
        advanceUntilIdle()
        state = viewModel.uiState.value as PhotoEditorUiState.Ready
        val created = state.presets.firstOrNull { !it.isBuiltIn && it.name == "Evening Look" }
        assertTrue(created != null)

        viewModel.onRenameUserPreset(created!!.id, "Evening Warmth")
        advanceUntilIdle()
        state = viewModel.uiState.value as PhotoEditorUiState.Ready
        assertTrue(state.presets.any { it.id == created.id && it.name == "Evening Warmth" })

        viewModel.onDeleteUserPreset(created.id)
        advanceUntilIdle()
        state = viewModel.uiState.value as PhotoEditorUiState.Ready
        assertFalse(state.presets.any { it.id == created.id })

        // Invalid import JSON emits PresetImportFailed cleanly without crashing
        val emittedMessages = mutableListOf<EditorMessage>()
        val msgJob = launch { viewModel.messages.collect { emittedMessages += it } }
        viewModel.onImportPresetJson("{broken-json")
        advanceUntilIdle()
        assertTrue(EditorMessage.PresetImportFailed in emittedMessages)

        msgJob.cancel()
        job.cancel()
    }

    @Test
    fun retouchToolsAddUndoResetAndPersistNonDestructively() = runTest(testDispatcher) {
        val photo = samplePhoto("photo-8d")
        val libraryRepo = FakeLibraryRepo(listOf(photo))
        val sessionDir = tempFolder.newFolder("s-8d")
        val sessionRepo = LocalEditSessionRepository(sessionDir, testDispatcher)
        val pipeline = FakeEditingPipeline(preferredBackend = RenderBackend.CPU_FLOAT)

        val viewModel = PhotoEditorViewModel(
            photoId = "photo-8d",
            photoLibraryRepository = libraryRepo,
            editSessionRepository = sessionRepo,
            editingPipeline = pipeline,
            exportPipeline = NoOpExportPipeline(),
        )

        val job = launch { viewModel.uiState.collect {} }
        advanceUntilIdle()

        viewModel.onSelectCategory(AdjustmentCategory.RETOUCH)
        viewModel.onSelectRetouchTool(RetouchTool.HEAL)
        viewModel.onAddHealSpot(NormalizedPoint(0.45f, 0.50f))
        advanceUntilIdle()

        var state = viewModel.uiState.value as PhotoEditorUiState.Ready
        assertEquals(1, state.adjustments.retouch.healSpots.size)
        assertTrue(state.adjustments.hasRetouchChanges)
        assertTrue(state.canUndo)

        val spotId = state.adjustments.retouch.healSpots.single().id
        viewModel.onBeginRetouchGesture()
        viewModel.onPreviewMoveHealPin(spotId, isSource = true, point = NormalizedPoint(0.65f, 0.55f))
        viewModel.onPreviewMoveHealPin(spotId, isSource = true, point = NormalizedPoint(0.72f, 0.60f))
        viewModel.onCommitRetouchGesture()
        advanceUntilIdle()

        state = viewModel.uiState.value as PhotoEditorUiState.Ready
        assertEquals(0.72f, state.adjustments.retouch.healSpots.single().source.x, 1e-4f)

        viewModel.onSelectRetouchTool(RetouchTool.RED_EYE)
        viewModel.onAddRedEyeSpot(NormalizedPoint(0.32f, 0.30f))
        advanceUntilIdle()

        viewModel.onSelectRetouchTool(RetouchTool.SMOOTH)
        viewModel.onAddSmoothStroke(
            listOf(
                NormalizedPoint(0.30f, 0.60f),
                NormalizedPoint(0.3005f, 0.6005f),
                NormalizedPoint(0.45f, 0.65f),
            ),
        )
        advanceUntilIdle()

        state = viewModel.uiState.value as PhotoEditorUiState.Ready
        assertEquals(1, state.adjustments.retouch.healSpots.size)
        assertEquals(1, state.adjustments.retouch.redEyeSpots.size)
        assertEquals(1, state.adjustments.retouch.smoothStrokes.size)
        assertEquals(2, state.adjustments.retouch.smoothStrokes.single().points.size)

        // Undo stroke removes only last smooth stroke cleanly
        viewModel.onUndoLastRetouchForActiveTool()
        advanceUntilIdle()
        state = viewModel.uiState.value as PhotoEditorUiState.Ready
        assertEquals(0, state.adjustments.retouch.smoothStrokes.size)
        assertEquals(1, state.adjustments.retouch.healSpots.size)

        // Verify persisted on disk
        val reloaded = sessionRepo.getSession("photo-8d")
        assertEquals(state.adjustments.retouch, reloaded?.adjustments?.retouch)

        viewModel.onResetRetouch()
        advanceUntilIdle()
        state = viewModel.uiState.value as PhotoEditorUiState.Ready
        assertTrue(state.adjustments.retouch.isDefault)
        job.cancel()
    }

    @Test
    fun autoEnhanceCommitsSingleUndoEntryAndMaskingSupportsTargetSlidersAndReset() = runTest(testDispatcher) {
        val photo = samplePhoto("photo-8e")
        val libraryRepo = FakeLibraryRepo(listOf(photo))
        val sessionDir = tempFolder.newFolder("s-8e")
        val sessionRepo = LocalEditSessionRepository(sessionDir, testDispatcher)
        val pipeline = FakeEditingPipeline(preferredBackend = RenderBackend.CPU_FLOAT)
        val darkPixels = IntArray(48 * 48) { (0xFF shl 24) or (32 shl 16) or (30 shl 8) or 30 }

        val viewModel = PhotoEditorViewModel(
            photoId = "photo-8e",
            photoLibraryRepository = libraryRepo,
            editSessionRepository = sessionRepo,
            editingPipeline = pipeline,
            exportPipeline = NoOpExportPipeline(),
            autoEnhanceEvaluator = { handle, base, mask ->
                AutoEnhanceAnalyzer.analyzePixels(
                    pixels = darkPixels,
                    width = 48,
                    height = 48,
                    baseAdjustments = base,
                    subjectMask = mask,
                    workingColorSpace = handle.workingColorSpace,
                )
            },
            computeDispatcher = testDispatcher,
        )

        val job = launch { viewModel.uiState.collect {} }
        advanceUntilIdle()

        // Seed an initial manual edit to verify Auto Enhance Undo restores exact prior sliders
        viewModel.onSliderPreview(AdjustmentParameter.CONTRAST, 12f)
        viewModel.onSliderCommit()
        advanceUntilIdle()
        val beforeAuto = (viewModel.uiState.value as PhotoEditorUiState.Ready).adjustments

        viewModel.onRunAutoEnhance()
        advanceUntilIdle()
        var state = viewModel.uiState.value as PhotoEditorUiState.Ready
        assertTrue("Expected positive exposure after Auto Enhance", state.adjustments.exposure > 0.25f)
        assertTrue(state.canUndo)

        // Single Undo restores exact pre-Auto adjustments cleanly
        viewModel.onUndo()
        advanceUntilIdle()
        state = viewModel.uiState.value as PhotoEditorUiState.Ready
        assertEquals(beforeAuto, state.adjustments)

        // Masking flow: select category, switch target, scrub sliders, toggle overlay, reset
        viewModel.onSelectCategory(AdjustmentCategory.MASKING)
        viewModel.onSelectMaskTarget(MaskTarget.BACKGROUND)
        advanceUntilIdle()

        viewModel.onPreviewMasking(
            MaskingAdjustments(
                enabled = true,
                target = MaskTarget.BACKGROUND,
                adjustments = LocalMaskAdjustments(exposure = -0.5f, blurAmount = 45f),
            ),
        )
        viewModel.onCommitMaskingGesture()
        viewModel.onToggleMaskOverlay()
        advanceUntilIdle()

        state = viewModel.uiState.value as PhotoEditorUiState.Ready
        assertEquals(MaskTarget.BACKGROUND, state.adjustments.masking.target)
        assertEquals(-0.5f, state.adjustments.masking.adjustments.exposure, 0f)
        assertEquals(45f, state.adjustments.masking.adjustments.blurAmount, 0f)
        assertTrue(state.showMaskOverlay)

        val persisted = sessionRepo.getSession("photo-8e")
        assertEquals(state.adjustments.masking, persisted?.adjustments?.masking)

        viewModel.onResetMasking()
        advanceUntilIdle()
        state = viewModel.uiState.value as PhotoEditorUiState.Ready
        assertTrue(state.adjustments.masking.isDefault)
        assertFalse(state.showMaskOverlay)
        job.cancel()
    }

    @Test
    fun autoStrengthSliderManualBrushZeroInferenceObjectPointsAndFaceReshapeFlowWorkEndToEnd() = runTest(testDispatcher) {
        val photo = samplePhoto("photo-8e2")
        val libraryRepo = FakeLibraryRepo(listOf(photo))
        val sessionDir = tempFolder.newFolder("s-8e2")
        val sessionRepo = LocalEditSessionRepository(sessionDir, testDispatcher)
        val pipeline = FakeEditingPipeline(preferredBackend = RenderBackend.CPU_FLOAT)
        val darkPixels = IntArray(48 * 48) { (0xFF shl 24) or (34 shl 16) or (32 shl 8) or 30 }

        var subjectCalls = 0
        val countingSubjectEngine = object : SubjectMaskEngine {
            override suspend fun computeSubjectMask(bitmap: Bitmap): SubjectMaskResult {
                subjectCalls++
                throw AssertionError("computeSubjectMask must not run when bitmap is null or brush mode")
            }

            override fun computeSubjectMaskFromPixels(pixels: IntArray, width: Int, height: Int): SubjectMaskResult {
                subjectCalls++
                throw AssertionError("computeSubjectMaskFromPixels must not run in brush mode")
            }

            override fun release() {}
        }
        val countingInteractiveEngine = object : InteractiveObjectMaskEngine {
            override val accelerator = com.craftexpress.app.editing.ai.InferenceAccelerator.CPU_SALIENCY_FALLBACK
            override val backendLabel = "Spy Interactive"
            override suspend fun segmentByPoints(
                bitmap: Bitmap,
                promptPoints: List<MaskPromptPoint>,
                feather: Float,
            ): SubjectMaskResult {
                subjectCalls++
                throw AssertionError("segmentByPoints must not run in brush mode")
            }
        }
        val syntheticFace = DetectedFace.syntheticTestFace()
        val viewModel = PhotoEditorViewModel(
            photoId = "photo-8e2",
            photoLibraryRepository = libraryRepo,
            editSessionRepository = sessionRepo,
            editingPipeline = pipeline,
            exportPipeline = NoOpExportPipeline(),
            subjectMaskEngine = countingSubjectEngine,
            interactiveObjectMaskEngine = countingInteractiveEngine,
            faceLandmarkEngine = NoOpFaceLandmarkEngine(listOf(syntheticFace)),
            autoEnhanceEvaluator = { handle, base, mask ->
                AutoEnhanceAnalyzer.analyzePixels(
                    pixels = darkPixels,
                    width = 48,
                    height = 48,
                    baseAdjustments = base,
                    subjectMask = mask,
                    workingColorSpace = handle.workingColorSpace,
                )
            },
            computeDispatcher = testDispatcher,
        )

        val job = launch { viewModel.uiState.collect {} }
        advanceUntilIdle()

        // 1. Auto Enhance + Auto Strength interpolation
        viewModel.onRunAutoEnhance()
        advanceUntilIdle()
        var state = viewModel.uiState.value as PhotoEditorUiState.Ready
        assertTrue(state.isAutoStrengthVisible)
        assertEquals(100f, state.autoStrengthPercent, 0f)
        val fullEv = state.adjustments.exposure
        assertTrue(fullEv > 0.25f)

        viewModel.onPreviewAutoStrength(50f)
        viewModel.onCommitAutoStrength()
        advanceUntilIdle()
        state = viewModel.uiState.value as PhotoEditorUiState.Ready
        assertEquals(50f, state.autoStrengthPercent, 0f)
        assertTrue(state.adjustments.exposure > 0.05f && state.adjustments.exposure < fullEv)

        // Manual edit hides Auto Strength bar
        viewModel.onSliderPreview(AdjustmentParameter.CONTRAST, 15f)
        viewModel.onSliderCommit()
        advanceUntilIdle()
        state = viewModel.uiState.value as PhotoEditorUiState.Ready
        assertFalse(state.isAutoStrengthVisible)

        // 2. Manual Brush & Object Tap state transitions (zero AI inference in Manual Brush)
        viewModel.onSelectCategory(AdjustmentCategory.MASKING)
        viewModel.onSelectMaskSourceMode(MaskSourceMode.MANUAL_BRUSH)
        viewModel.onSelectMaskBrushMode(MaskStrokeMode.ADD)
        viewModel.onCommitMaskStroke(listOf(NormalizedPoint(0.2f, 0.2f), NormalizedPoint(0.4f, 0.3f)))
        advanceUntilIdle()
        state = viewModel.uiState.value as PhotoEditorUiState.Ready
        assertEquals(MaskSourceMode.MANUAL_BRUSH, state.adjustments.masking.sourceMode)
        assertEquals(1, state.adjustments.masking.refinementStrokes.size)
        assertEquals(0, subjectCalls)

        viewModel.onSelectMaskSourceMode(MaskSourceMode.OBJECT_TAP)
        viewModel.onSetObjectTapPositive(true)
        viewModel.onAddMaskPromptPoint(0.5f, 0.5f)
        viewModel.onSetObjectTapPositive(false)
        viewModel.onAddMaskPromptPoint(0.85f, 0.15f)
        advanceUntilIdle()
        state = viewModel.uiState.value as PhotoEditorUiState.Ready
        assertEquals(2, state.adjustments.masking.promptPoints.size)
        assertTrue(state.adjustments.masking.promptPoints.first().positive)
        assertFalse(state.adjustments.masking.promptPoints.last().positive)

        // 3. Face Reshape preview, commit, and reset
        viewModel.onSelectCategory(AdjustmentCategory.FACE)
        viewModel.onPreviewFaceReshape(FaceReshapeAdjustments(eyeSize = 40f, noseSlim = 30f))
        viewModel.onCommitFaceReshapeGesture()
        advanceUntilIdle()
        state = viewModel.uiState.value as PhotoEditorUiState.Ready
        assertEquals(40f, state.adjustments.faceReshape.eyeSize, 0f)
        assertEquals(30f, state.adjustments.faceReshape.noseSlim, 0f)

        viewModel.onResetFaceReshape()
        advanceUntilIdle()
        state = viewModel.uiState.value as PhotoEditorUiState.Ready
        assertTrue(state.adjustments.faceReshape.isDefault)
        job.cancel()
    }

    @Test
    fun harmonixVisionControlsReferenceMatchAndResetCommitSingleUndoableEntries() = runTest(testDispatcher) {
        val photo = samplePhoto("photo-vision")
        val libraryRepo = FakeLibraryRepo(listOf(photo))
        val sessionRepo = LocalEditSessionRepository(tempFolder.newFolder("s-vision"), testDispatcher)
        val extractedStats = ReferenceColorStats(
            meanL = 0.60f,
            stdL = 0.14f,
            meanA = 0.03f,
            stdA = 0.04f,
            meanB = 0.07f,
            stdB = 0.05f,
            label = "GoldenHour.jpg",
        )
        val viewModel = PhotoEditorViewModel(
            photoId = "photo-vision",
            photoLibraryRepository = libraryRepo,
            editSessionRepository = sessionRepo,
            editingPipeline = FakeEditingPipeline(),
            exportPipeline = NoOpExportPipeline(),
            referenceColorExtractor = { extractedStats },
        )

        val job = launch { viewModel.uiState.collect {} }
        advanceUntilIdle()

        viewModel.onSelectCategory(AdjustmentCategory.VISION)
        viewModel.onSelectVisionToneMapper(VisionToneMapper.AGX_PUNCH)
        advanceUntilIdle()
        var state = viewModel.uiState.value as PhotoEditorUiState.Ready
        assertEquals(VisionToneMapper.AGX_PUNCH, state.adjustments.vision.toneMapper)
        assertTrue(state.canUndo)

        viewModel.onSelectVisionLookProfile(VisionLookProfile.CINE_WARM)
        advanceUntilIdle()
        state = viewModel.uiState.value as PhotoEditorUiState.Ready
        assertEquals(VisionLookProfile.CINE_WARM, state.adjustments.vision.lookProfile)

        // Multiple preview updates during a single slider drag commit exactly ONE undo entry
        val beforeHalation = state.adjustments
        viewModel.onPreviewVision(state.adjustments.vision.copy(halationIntensity = 25f))
        viewModel.onPreviewVision(state.adjustments.vision.copy(halationIntensity = 60f, halationRadius = 40f))
        viewModel.onCommitVisionGesture()
        advanceUntilIdle()
        state = viewModel.uiState.value as PhotoEditorUiState.Ready
        assertEquals(60f, state.adjustments.vision.halationIntensity, 0f)
        assertEquals(40f, state.adjustments.vision.halationRadius, 0f)

        viewModel.onUndo()
        advanceUntilIdle()
        state = viewModel.uiState.value as PhotoEditorUiState.Ready
        assertEquals(beforeHalation, state.adjustments)

        // Reference photo URI extraction applies stats cleanly
        viewModel.onPickReferencePhotoUri("content://media/ref-1")
        advanceUntilIdle()
        state = viewModel.uiState.value as PhotoEditorUiState.Ready
        assertEquals(extractedStats, state.adjustments.vision.referenceMatch)
        assertEquals(75f, state.adjustments.vision.referenceMatchStrength, 0f)

        // Reset Vision restores defaults in a single undoable step
        viewModel.onResetVision()
        advanceUntilIdle()
        state = viewModel.uiState.value as PhotoEditorUiState.Ready
        assertTrue(state.adjustments.vision.isDefault)

        viewModel.onUndo()
        advanceUntilIdle()
        state = viewModel.uiState.value as PhotoEditorUiState.Ready
        assertEquals(extractedStats, state.adjustments.vision.referenceMatch)
        job.cancel()
    }

    @Test
    fun lensBlurControlsTapToFocusOverlayToggleAndResetFollowUndoSemantics() = runTest(testDispatcher) {
        val libraryRepo = FakeLibraryRepo(listOf(samplePhoto("photo-lens")))
        val sessionRepo = LocalEditSessionRepository(tempFolder.newFolder("lens-blur-sessions"), testDispatcher)
        val viewModel = PhotoEditorViewModel(
            photoId = "photo-lens",
            photoLibraryRepository = libraryRepo,
            editSessionRepository = sessionRepo,
            editingPipeline = FakeEditingPipeline(),
            exportPipeline = NoOpExportPipeline(),
        )

        val job = launch { viewModel.uiState.collect {} }
        advanceUntilIdle()

        viewModel.onSelectCategory(AdjustmentCategory.LENS_BLUR)
        advanceUntilIdle()

        // Multiple preview calls during slider drag commit one single undo entry
        var state = viewModel.uiState.value as PhotoEditorUiState.Ready
        viewModel.onPreviewLensBlur(state.adjustments.lensBlur.copy(blurAmount = 30f))
        viewModel.onPreviewLensBlur(
            state.adjustments.lensBlur.copy(
                blurAmount = 65f,
                focalDepth = 0.80f,
                focusRange = 30f,
                bokehBoost = 45f,
            ),
        )
        viewModel.onCommitLensBlurGesture()
        advanceUntilIdle()
        state = viewModel.uiState.value as PhotoEditorUiState.Ready
        assertEquals(65f, state.adjustments.lensBlur.blurAmount, 0f)
        assertEquals(0.80f, state.adjustments.lensBlur.focalDepth, 0f)
        assertEquals(30f, state.adjustments.lensBlur.focusRange, 0f)
        assertEquals(45f, state.adjustments.lensBlur.bokehBoost, 0f)
        assertTrue(state.canUndo)

        viewModel.onSelectBokehApertureShape(BokehApertureShape.HEXAGONAL)
        advanceUntilIdle()
        state = viewModel.uiState.value as PhotoEditorUiState.Ready
        assertEquals(BokehApertureShape.HEXAGONAL, state.adjustments.lensBlur.apertureShape)

        viewModel.onTapLensBlurFocusPoint(0.25f, 0.75f)
        advanceUntilIdle()
        state = viewModel.uiState.value as PhotoEditorUiState.Ready
        assertEquals(0.25f, state.adjustments.lensBlur.focusPointX!!, 0f)
        assertEquals(0.75f, state.adjustments.lensBlur.focusPointY!!, 0f)

        // Toggling depth overlay creates ZERO undo entries and leaves adjustments untouched
        val beforeOverlay = state.adjustments
        viewModel.onToggleDepthMapOverlay()
        advanceUntilIdle()
        state = viewModel.uiState.value as PhotoEditorUiState.Ready
        assertTrue(state.showDepthMapOverlay)
        assertEquals(beforeOverlay, state.adjustments)

        viewModel.onToggleDepthMapOverlay()
        advanceUntilIdle()
        state = viewModel.uiState.value as PhotoEditorUiState.Ready
        assertFalse(state.showDepthMapOverlay)

        // Reset restores default in a single undoable step
        viewModel.onResetLensBlur()
        advanceUntilIdle()
        state = viewModel.uiState.value as PhotoEditorUiState.Ready
        assertTrue(state.adjustments.lensBlur.isDefault)

        viewModel.onUndo()
        advanceUntilIdle()
        state = viewModel.uiState.value as PhotoEditorUiState.Ready
        assertEquals(beforeOverlay, state.adjustments)

        // Undo tap-to-focus -> aperture shape -> slider drag
        viewModel.onUndo()
        viewModel.onUndo()
        viewModel.onUndo()
        advanceUntilIdle()
        state = viewModel.uiState.value as PhotoEditorUiState.Ready
        assertFalse(state.canUndo)
        assertTrue(state.adjustments.lensBlur.isDefault)
        job.cancel()
    }

    @Test
    fun recoversAfterProcessDeathViaLibraryReloadAndSavedStateHandleUri() = runTest(testDispatcher) {
        val photo = samplePhoto("afk-1")
        val editRepo = LocalEditSessionRepository(tempFolder.newFolder("edits_afk"), testDispatcher)
        editRepo.saveSession(
            EditingSession(
                photoId = photo.id,
                adjustments = EditAdjustments(exposure = 0.45f),
                updatedAtEpochMs = 100L,
            ),
        )

        // Case 1: Repository starts empty after process death; loadLibrary() restores collection.
        val reloadRepo = FakeLibraryRepo(
            initialPhotos = emptyList(),
            onLoadLibrary = { listOf(photo) },
        )
        val handle1 = SavedStateHandle()
        val vm1 = PhotoEditorViewModel(
            photoId = photo.id,
            photoLibraryRepository = reloadRepo,
            editSessionRepository = editRepo,
            editingPipeline = FakeEditingPipeline(),
            exportPipeline = NoOpExportPipeline(),
            presetRepository = LocalPresetRepository(tempFolder.newFolder("presets_afk1")),
            computeDispatcher = testDispatcher,
            savedStateHandle = handle1,
        )
        val job1 = backgroundScope.launch { vm1.uiState.collect {} }
        advanceUntilIdle()

        val ready1 = vm1.uiState.value as PhotoEditorUiState.Ready
        assertEquals(photo.displayName, ready1.photoName)
        assertEquals(0.45f, ready1.adjustments.exposure, 1e-4f)
        assertEquals(photo.uri, handle1.get<String>("editor_photo_uri"))

        // Host ON_STOP / ON_START pause & resume cycle stays healthy
        vm1.onHostStopped()
        vm1.onHostStarted()
        advanceUntilIdle()
        assertTrue(vm1.uiState.value is PhotoEditorUiState.Ready)
        job1.cancel()

        // Case 2: Library remains empty even after loadLibrary(), SavedStateHandle URI recovers editor.
        val emptyRepo = FakeLibraryRepo(initialPhotos = emptyList())
        val handle2 = SavedStateHandle(
            mapOf(
                "editor_photo_id" to photo.id,
                "editor_photo_uri" to photo.uri,
                "editor_photo_name" to "RecoveredAFK.jpg",
            ),
        )
        val vm2 = PhotoEditorViewModel(
            photoId = photo.id,
            photoLibraryRepository = emptyRepo,
            editSessionRepository = editRepo,
            editingPipeline = FakeEditingPipeline(),
            exportPipeline = NoOpExportPipeline(),
            presetRepository = LocalPresetRepository(tempFolder.newFolder("presets_afk2")),
            computeDispatcher = testDispatcher,
            savedStateHandle = handle2,
        )
        val job2 = backgroundScope.launch { vm2.uiState.collect {} }
        advanceUntilIdle()

        val ready2 = vm2.uiState.value as PhotoEditorUiState.Ready
        assertEquals("RecoveredAFK.jpg", ready2.photoName)
        assertEquals(0.45f, ready2.adjustments.exposure, 1e-4f)
        job2.cancel()
    }

    @Test
    fun autoSaveDraftsPreferenceControlsAutomaticSessionPersistence() = runTest(testDispatcher) {
        val photo = samplePhoto("photo-autosave")
        val libraryRepo = FakeLibraryRepo(listOf(photo))
        val sessionRepo = LocalEditSessionRepository(tempFolder.newFolder("s_autosave"), testDispatcher)
        val settingsRepo = InMemoryThemeSettingsRepository(
            ThemeSettings(autoSaveDraftsEnabled = false),
        )

        val vm = PhotoEditorViewModel(
            photoId = photo.id,
            photoLibraryRepository = libraryRepo,
            editSessionRepository = sessionRepo,
            editingPipeline = FakeEditingPipeline(),
            exportPipeline = NoOpExportPipeline(),
            presetRepository = LocalPresetRepository(tempFolder.newFolder("presets_autosave")),
            computeDispatcher = testDispatcher,
            themeSettingsRepository = settingsRepo,
        )
        val job = backgroundScope.launch { vm.uiState.collect {} }
        advanceUntilIdle()

        vm.onSliderPreview(AdjustmentParameter.EXPOSURE, 0.8f)
        vm.onSliderCommit()
        advanceUntilIdle()

        assertNull(sessionRepo.getSession(photo.id))

        settingsRepo.setAutoSaveDraftsEnabled(true)
        vm.onSliderPreview(AdjustmentParameter.EXPOSURE, 1.1f)
        vm.onSliderCommit()
        advanceUntilIdle()

        val persisted = sessionRepo.getSession(photo.id)
        assertEquals(1.1f, persisted?.adjustments?.exposure ?: 0f, 1e-4f)
        job.cancel()
    }

    private fun samplePhoto(id: String) = LibraryPhoto(
        id = id,
        uri = "content://media/$id",
        displayName = "IMG_001.jpg",
        mimeType = "image/jpeg",
        width = 4032,
        height = 3024,
        sizeBytes = 2_500_000L,
        dateTakenEpochMs = null,
        dateAddedEpochMs = 1_750_000_000_000L,
    )

    private class FakeLibraryRepo(
        initialPhotos: List<LibraryPhoto>,
        private val exifDetails: PhotoExifDetails? = null,
        private val onLoadLibrary: (() -> List<LibraryPhoto>)? = null,
    ) : PhotoLibraryRepository {
        private val _photos = MutableStateFlow(initialPhotos)
        override val photos: StateFlow<List<LibraryPhoto>> = _photos.asStateFlow()
        override suspend fun loadLibrary() {
            onLoadLibrary?.invoke()?.let { _photos.value = it }
        }
        override suspend fun importPhotos(uriStrings: List<String>) = ImportResult(0, 0, 0)
        override suspend fun registerExportedPhoto(
            uriString: String,
            displayName: String,
            mimeType: String,
            width: Int,
            height: Int,
            sizeBytes: Long?,
            dateTakenEpochMs: Long?,
            sourcePhotoId: String,
        ): LibraryPhoto = LibraryPhoto(
            id = "export-1",
            uri = uriString,
            displayName = displayName,
            mimeType = mimeType,
            width = width,
            height = height,
            sizeBytes = sizeBytes,
            dateTakenEpochMs = dateTakenEpochMs,
            dateAddedEpochMs = 1_800_000_000_000L,
            isExportedCopy = true,
            sourcePhotoId = sourcePhotoId,
        )
        override suspend fun removePhoto(photoId: String): LibraryPhoto? = null
        override suspend fun restorePhoto(photo: LibraryPhoto) {}
        override suspend fun readPhotoDetails(photo: LibraryPhoto): PhotoExifDetails =
            exifDetails ?: PhotoExifDetails(photo.displayName, null, null, null, null, null, null, null, null, null)
        override suspend fun isPhotoReadable(uriString: String): Boolean = true
    }

    private class FakeEditingPipeline(
        private val preferredBackend: RenderBackend = RenderBackend.CPU_FLOAT,
        private val gpuSupportedAtRuntime: Boolean = false,
        var sourceError: ImageProcessingError? = null,
    ) : EditingPipeline {
        val cpuRenders = mutableListOf<EditAdjustments>()

        override fun preferredPreviewBackend(): RenderBackend = preferredBackend

        override suspend fun loadEditorSource(uriString: String, maxEdgePx: Int): EditorSourceResult {
            val err = sourceError
            return if (err != null) {
                EditorSourceResult.Failure(err)
            } else {
                EditorSourceResult.Success(
                    object : WorkingSourceHandle {
                        override val bitmap: Bitmap? = null
                        override val sourceWidth: Int = 1600
                        override val sourceHeight: Int = 1200
                        override val sourceColorSpace: SourceColorSpace = SourceColorSpace.DISPLAY_P3
                        override val workingColorSpace: WorkingColorSpace = WorkingColorSpace.DISPLAY_P3
                        override fun release() {}
                    },
                )
            }
        }

        override fun createGpuPreviewEffect(
            adjustments: EditAdjustments,
            workingColorSpace: WorkingColorSpace,
            renderWidthPx: Int,
            renderHeightPx: Int,
        ): RenderEffect? {
            if (!gpuSupportedAtRuntime) return null
            return null
        }

        override fun createRenderSession(source: WorkingSourceHandle): RenderSession {
            return object : RenderSession {
                override suspend fun render(
                    adjustments: EditAdjustments,
                    subjectMask: SoftMaskBuffer?,
                    detectedFaces: List<DetectedFace>,
                    depthMap: DepthMapBuffer?,
                    interactiveDraft: Boolean,
                ): Bitmap? {
                    cpuRenders += adjustments
                    return null
                }

                override fun release() {}
            }
        }
    }

    private class NoOpExportPipeline : ExportPipeline {
        override suspend fun export(
            sourceUri: String,
            sourceDisplayName: String,
            adjustments: EditAdjustments,
            settings: ExportSettings,
            onProgress: (ExportProgress) -> Unit,
        ): ExportOutcome = ExportOutcome.Cancelled
    }
}
