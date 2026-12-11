package com.craftexpress.app.editing.pipeline

import android.graphics.Bitmap
import android.graphics.RenderEffect
import com.craftexpress.app.data.PhotoLibraryRepository
import com.craftexpress.app.data.model.ImportResult
import com.craftexpress.app.data.model.LibraryPhoto
import com.craftexpress.app.data.model.PhotoExifDetails
import com.craftexpress.app.editing.color.SourceColorSpace
import com.craftexpress.app.editing.color.WorkingColorSpace
import com.craftexpress.app.editing.depth.BokehApertureShape
import com.craftexpress.app.editing.depth.DepthMapBuffer
import com.craftexpress.app.editing.depth.LensBlurAdjustments
import com.craftexpress.app.editing.detail.DetailAdjustments
import com.craftexpress.app.editing.effects.EffectsAdjustments
import com.craftexpress.app.editing.export.ExportOutcome
import com.craftexpress.app.editing.export.ExportPipeline
import com.craftexpress.app.editing.export.ExportProgress
import com.craftexpress.app.editing.export.ExportSettings
import com.craftexpress.app.editing.face.DetectedFace
import com.craftexpress.app.editing.face.FaceReshapeAdjustments
import com.craftexpress.app.editing.geometry.CropRect
import com.craftexpress.app.editing.geometry.GeometryAdjustments
import com.craftexpress.app.editing.masking.LocalMaskAdjustments
import com.craftexpress.app.editing.masking.MaskingAdjustments
import com.craftexpress.app.editing.masking.SoftMaskBuffer
import com.craftexpress.app.editing.model.EditAdjustments
import com.craftexpress.app.editing.optics.OpticsAdjustments
import com.craftexpress.app.editing.persistence.LocalEditSessionRepository
import com.craftexpress.app.editing.retouch.BlemishHealSpot
import com.craftexpress.app.editing.retouch.NormalizedPoint
import com.craftexpress.app.editing.retouch.RetouchAdjustments
import com.craftexpress.app.editing.vision.HarmonixVisionAdjustments
import com.craftexpress.app.editing.vision.VisionLookProfile
import com.craftexpress.app.editing.vision.VisionToneMapper
import com.craftexpress.app.ui.editor.AdjustmentCategory
import com.craftexpress.app.ui.editor.PhotoEditorViewModel
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class StageCacheAndInteractivePreviewTest {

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
    fun stageCChangesReuseCachedStageBAndMatchUncachedBitExact() = runTest(testDispatcher) {
        val width = 40
        val height = 30
        val source = samplePixels(width, height)
        val mask = sampleMask(width, height)
        val depthMap = sampleDepth(width, height)

        val baseAdjustments = EditAdjustments(
            exposure = 0.25f,
            contrast = 12f,
            geometry = GeometryAdjustments(cropRect = CropRect(0.05f, 0.05f, 0.95f, 0.95f)),
            retouch = RetouchAdjustments(
                healSpots = listOf(BlemishHealSpot("h1", NormalizedPoint(0.5f, 0.5f), NormalizedPoint(0.25f, 0.25f))),
            ),
            optics = OpticsAdjustments(enableLensCorrection = true, distortion = 8f, lensVignette = 15f),
            masking = MaskingAdjustments(
                enabled = true,
                adjustments = LocalMaskAdjustments(exposure = -0.3f, saturation = 15f),
            ),
            detail = DetailAdjustments(sharpening = 45f, luminanceNoiseReduction = 25f),
            effects = EffectsAdjustments(clarity = 20f, dehaze = 15f, grainAmount = 25f, vignetteAmount = -18f),
            lensBlur = LensBlurAdjustments(blurAmount = 55f, focalDepth = 0.75f, apertureShape = BokehApertureShape.HEXAGONAL),
            vision = HarmonixVisionAdjustments(
                toneMapper = VisionToneMapper.AGX_NEUTRAL,
                lookProfile = VisionLookProfile.CINE_WARM,
                lookStrength = 70f,
                halationIntensity = 35f,
            ),
        )

        val engine = StagedCpuRenderEngine(
            sourcePixels = source,
            width = width,
            height = height,
            workingColorSpace = WorkingColorSpace.SRGB,
            applyCropFrameToFinishing = true,
            computeDispatcher = Dispatchers.Unconfined,
        )

        val stagedOut = IntArray(width * height)
        engine.render(
            adjustments = baseAdjustments,
            destinationPixels = stagedOut,
            subjectMask = mask,
            depthMap = depthMap,
            quantizationMode = OutputQuantizer.QuantizationMode.TPDF_ACHROMATIC,
        )
        assertEquals(1, engine.stats.stageACount)
        assertEquals(1, engine.stats.stageBMaskCount)
        assertEquals(1, engine.stats.stageBSpatialCount)
        assertEquals(1, engine.stats.stageCCount)

        val uncachedExpected = IntArray(width * height)
        CpuPixelEditProcessor.processArgbBuffer(
            source = source,
            destination = uncachedExpected,
            width = width,
            height = height,
            adjustments = baseAdjustments,
            workingColorSpace = WorkingColorSpace.SRGB,
            applyCropFrameToFinishing = true,
            subjectMask = mask,
            depthMap = depthMap,
            quantizationMode = OutputQuantizer.QuantizationMode.TPDF_ACHROMATIC,
        )
        assertArrayEquals(uncachedExpected, stagedOut)

        // Modify only Stage C parameters (Harmonix VISION + Grain + Vignette): Stage A & B MUST NOT re-run
        val stageCModified = baseAdjustments.copy(
            effects = baseAdjustments.effects.copy(grainAmount = 45f, vignetteAmount = -30f),
            vision = baseAdjustments.vision.copy(
                toneMapper = VisionToneMapper.AGX_PUNCH,
                lookProfile = VisionLookProfile.CHROME_VIVID,
                lookStrength = 85f,
                halationIntensity = 50f,
                highlightRollOff = 40f,
            ),
        )
        engine.render(
            adjustments = stageCModified,
            destinationPixels = stagedOut,
            subjectMask = mask,
            depthMap = depthMap,
            quantizationMode = OutputQuantizer.QuantizationMode.TPDF_ACHROMATIC,
        )
        assertEquals(1, engine.stats.stageACount)
        assertEquals(1, engine.stats.stageBMaskCount)
        assertEquals(1, engine.stats.stageBSpatialCount)
        assertEquals(2, engine.stats.stageCCount)

        CpuPixelEditProcessor.processArgbBuffer(
            source = source,
            destination = uncachedExpected,
            width = width,
            height = height,
            adjustments = stageCModified,
            workingColorSpace = WorkingColorSpace.SRGB,
            applyCropFrameToFinishing = true,
            subjectMask = mask,
            depthMap = depthMap,
            quantizationMode = OutputQuantizer.QuantizationMode.TPDF_ACHROMATIC,
        )
        assertArrayEquals(uncachedExpected, stagedOut)

        // Modify Stage B (Lens Blur): Stage A & Masking stay cached, Stage B Spatial re-runs once
        val stageBModified = stageCModified.copy(
            lensBlur = stageCModified.lensBlur.copy(focalDepth = 0.25f, blurAmount = 75f),
        )
        engine.render(
            adjustments = stageBModified,
            destinationPixels = stagedOut,
            subjectMask = mask,
            depthMap = depthMap,
            quantizationMode = OutputQuantizer.QuantizationMode.TPDF_ACHROMATIC,
        )
        assertEquals(1, engine.stats.stageACount)
        assertEquals(1, engine.stats.stageBMaskCount)
        assertEquals(2, engine.stats.stageBSpatialCount)
        assertEquals(3, engine.stats.stageCCount)

        CpuPixelEditProcessor.processArgbBuffer(
            source = source,
            destination = uncachedExpected,
            width = width,
            height = height,
            adjustments = stageBModified,
            workingColorSpace = WorkingColorSpace.SRGB,
            applyCropFrameToFinishing = true,
            subjectMask = mask,
            depthMap = depthMap,
            quantizationMode = OutputQuantizer.QuantizationMode.TPDF_ACHROMATIC,
        )
        assertArrayEquals(uncachedExpected, stagedOut)

        engine.release()
    }

    @Test
    fun interactiveDraftThenCommitCancelsStaleWorkAndSettlesAtFullResolution() = runTest(testDispatcher) {
        val draftFlags = mutableListOf<Boolean>()
        var cancelledDraftCount = 0
        val stallDraftGate = CompletableDeferred<Unit>()
        val spyPipeline = object : EditingPipeline {
            override fun preferredPreviewBackend(): RenderBackend = RenderBackend.CPU_FLOAT

            override suspend fun loadEditorSource(uriString: String, maxEdgePx: Int): EditorSourceResult {
                return EditorSourceResult.Success(
                    object : WorkingSourceHandle {
                        override val bitmap: Bitmap? = null
                        override val sourceWidth: Int = 1600
                        override val sourceHeight: Int = 1200
                        override val sourceColorSpace: SourceColorSpace = SourceColorSpace.SRGB
                        override val workingColorSpace: WorkingColorSpace = WorkingColorSpace.SRGB
                        override fun release() {}
                    },
                )
            }

            override fun createGpuPreviewEffect(
                adjustments: EditAdjustments,
                workingColorSpace: WorkingColorSpace,
                renderWidthPx: Int,
                renderHeightPx: Int,
            ): RenderEffect? = null

            override fun createRenderSession(source: WorkingSourceHandle): RenderSession {
                return object : RenderSession {
                    override suspend fun render(
                        adjustments: EditAdjustments,
                        subjectMask: SoftMaskBuffer?,
                        detectedFaces: List<DetectedFace>,
                        depthMap: DepthMapBuffer?,
                        interactiveDraft: Boolean,
                    ): Bitmap? {
                        draftFlags += interactiveDraft
                        if (interactiveDraft) {
                            try {
                                stallDraftGate.await()
                            } catch (ce: kotlinx.coroutines.CancellationException) {
                                cancelledDraftCount++
                                throw ce
                            }
                        }
                        return null
                    }

                    override fun release() {}
                }
            }
        }

        val viewModel = PhotoEditorViewModel(
            photoId = "photo-1",
            photoLibraryRepository = SinglePhotoRepo(samplePhoto("photo-1")),
            editSessionRepository = LocalEditSessionRepository(tempFolder.newFolder("s-draft"), testDispatcher),
            editingPipeline = spyPipeline,
            exportPipeline = object : ExportPipeline {
                override suspend fun export(
                    sourceUri: String,
                    sourceDisplayName: String,
                    adjustments: EditAdjustments,
                    settings: ExportSettings,
                    onProgress: (ExportProgress) -> Unit,
                ): ExportOutcome = ExportOutcome.Cancelled
            },
        )

        val job = launch { viewModel.uiState.collect {} }
        advanceUntilIdle()

        viewModel.onSelectCategory(AdjustmentCategory.VISION)
        // Simulate active heavy slider drag -> starts an interactiveDraft render
        viewModel.onPreviewVision(HarmonixVisionAdjustments(toneMapper = VisionToneMapper.AGX_PUNCH, halationIntensity = 40f))
        testScheduler.runCurrent()

        assertTrue("Expected interactiveDraft = true during active drag, got $draftFlags", draftFlags.contains(true))

        // Commit before draft completes -> collectLatest cancels stalled draft and settles at interactiveDraft = false
        viewModel.onCommitVisionGesture()
        advanceUntilIdle()

        assertTrue("Expected stalled interactive draft render to be cancelled on commit", cancelledDraftCount >= 1)
        assertFalse("Expected final settled render to have interactiveDraft = false", draftFlags.last())
        job.cancel()
    }

    private fun samplePixels(width: Int, height: Int): IntArray = IntArray(width * height) { i ->
        val x = i % width
        val y = i / width
        val r = ((x * 9 + y * 5) % 256)
        val g = ((x * 3 + y * 11) % 256)
        val b = ((x * 7 + y * 13) % 256)
        (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }

    private fun sampleMask(width: Int, height: Int): SoftMaskBuffer {
        val bytes = ByteArray(width * height) { i ->
            if ((i % width) < width / 2) 220.toByte() else 25.toByte()
        }
        return SoftMaskBuffer(width, height, bytes)
    }

    private fun sampleDepth(width: Int, height: Int): DepthMapBuffer {
        val depth = FloatArray(width * height) { i ->
            ((i % width).toFloat() / (width - 1).coerceAtLeast(1)).coerceIn(0f, 1f)
        }
        return DepthMapBuffer(width, height, depth)
    }

    private fun samplePhoto(id: String) = LibraryPhoto(
        id = id,
        uri = "content://media/$id",
        displayName = "IMG_$id.jpg",
        mimeType = "image/jpeg",
        width = 1600,
        height = 1200,
        sizeBytes = 1_500_000L,
        dateTakenEpochMs = null,
        dateAddedEpochMs = 1_750_000_000_000L,
    )

    private class SinglePhotoRepo(photo: LibraryPhoto) : PhotoLibraryRepository {
        private val _photos = MutableStateFlow(listOf(photo))
        override val photos: StateFlow<List<LibraryPhoto>> = _photos.asStateFlow()
        override suspend fun loadLibrary() {}
        override suspend fun importPhotos(uriStrings: List<String>): ImportResult = ImportResult(0, 0, 0)
        override suspend fun registerExportedPhoto(
            uriString: String,
            displayName: String,
            mimeType: String,
            width: Int,
            height: Int,
            sizeBytes: Long?,
            dateTakenEpochMs: Long?,
            sourcePhotoId: String,
        ): LibraryPhoto = _photos.value.first()
        override suspend fun removePhoto(photoId: String): LibraryPhoto? = null
        override suspend fun restorePhoto(photo: LibraryPhoto) {}
        override suspend fun readPhotoDetails(photo: LibraryPhoto): PhotoExifDetails =
            PhotoExifDetails(photo.displayName, null, null, null, null, null, null, null, null, null)
        override suspend fun isPhotoReadable(uriString: String): Boolean = true
    }

    @Test
    fun evictingIntermediateCachesForcesCleanRecalculationWithBitExactParity() = runTest {
        val width = 28
        val height = 24
        val source = IntArray(width * height) { i ->
            val x = i % width
            val y = i / width
            (0xFF shl 24) or (((x * 9) and 0xFF) shl 16) or (((y * 10) and 0xFF) shl 8) or (((x + y) * 5) and 0xFF)
        }
        val adj = EditAdjustments(
            exposure = 0.25f,
            optics = OpticsAdjustments(enableLensCorrection = true, distortion = 8f),
            detail = DetailAdjustments(sharpening = 35f),
            effects = EffectsAdjustments(clarity = 20f, grainAmount = 25f),
        )
        val engine = StagedCpuRenderEngine(
            sourcePixels = source,
            width = width,
            height = height,
            computeDispatcher = Dispatchers.Unconfined,
        )
        val firstOut = IntArray(width * height)
        engine.render(adjustments = adj, destinationPixels = firstOut)
        val countsBeforeEvict = engine.stats
        assertEquals(1, countsBeforeEvict.stageACount)
        assertEquals(1, countsBeforeEvict.stageBSpatialCount)
        assertEquals(1, countsBeforeEvict.stageCCount)

        engine.evictIntermediateCaches()

        val secondOut = IntArray(width * height)
        engine.render(adjustments = adj, destinationPixels = secondOut)
        assertArrayEquals(firstOut, secondOut)
        assertEquals(countsBeforeEvict.stageACount + 1, engine.stats.stageACount)
        assertEquals(countsBeforeEvict.stageBSpatialCount + 1, engine.stats.stageBSpatialCount)
        assertEquals(countsBeforeEvict.stageCCount + 1, engine.stats.stageCCount)
    }

    @Test
    fun previewBufferPoolReusesArraysAcrossCyclesAndTrimsCleanly() {
        val pool = PreviewBufferPool()

        val firstInt = pool.borrowIntArray(4096)
        val firstFloat = pool.borrowFloatArray(12288)
        assertEquals(1, pool.intAllocations)
        assertEquals(1, pool.floatAllocations)
        assertEquals(0, pool.intReuses)
        assertEquals(0, pool.floatReuses)

        pool.returnIntArray(firstInt)
        pool.returnFloatArray(firstFloat)
        assertEquals(2, pool.retainedArrayCount)

        val secondInt = pool.borrowIntArray(4096)
        val secondFloat = pool.borrowFloatArray(12288)
        assertTrue(firstInt === secondInt)
        assertTrue(firstFloat === secondFloat)
        assertEquals(1, pool.intAllocations)
        assertEquals(1, pool.floatAllocations)
        assertEquals(1, pool.intReuses)
        assertEquals(1, pool.floatReuses)

        pool.returnIntArray(secondInt)
        pool.returnFloatArray(secondFloat)
        pool.trim()
        assertEquals(0, pool.retainedArrayCount)
    }
}
