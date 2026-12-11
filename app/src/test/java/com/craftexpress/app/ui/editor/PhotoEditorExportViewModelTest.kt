package com.craftexpress.app.ui.editor

import android.graphics.Bitmap
import android.graphics.RenderEffect
import com.craftexpress.app.data.PhotoLibraryRepository
import com.craftexpress.app.data.model.ImportResult
import com.craftexpress.app.data.model.LibraryPhoto
import com.craftexpress.app.data.model.PhotoExifDetails
import com.craftexpress.app.editing.color.DynamicRangeType
import com.craftexpress.app.editing.color.SourceColorSpace
import com.craftexpress.app.editing.color.WorkingColorSpace
import com.craftexpress.app.editing.depth.DepthMapBuffer
import com.craftexpress.app.editing.export.ExportColorSpace
import com.craftexpress.app.editing.export.ExportDynamicRange
import com.craftexpress.app.editing.export.ExportError
import com.craftexpress.app.editing.export.ExportFormat
import com.craftexpress.app.editing.export.ExportOutcome
import com.craftexpress.app.editing.export.ExportPipeline
import com.craftexpress.app.editing.export.ExportProgress
import com.craftexpress.app.editing.export.ExportResolution
import com.craftexpress.app.editing.export.ExportResult
import com.craftexpress.app.editing.export.ExportSettings
import com.craftexpress.app.editing.export.ExportStage
import com.craftexpress.app.editing.export.HdrExportCapability
import com.craftexpress.app.editing.face.DetectedFace
import com.craftexpress.app.editing.geometry.AspectRatioPreset
import com.craftexpress.app.editing.masking.SoftMaskBuffer
import com.craftexpress.app.editing.model.AdjustmentParameter
import com.craftexpress.app.editing.model.EditAdjustments
import com.craftexpress.app.editing.persistence.LocalEditSessionRepository
import com.craftexpress.app.editing.pipeline.EditingPipeline
import com.craftexpress.app.editing.pipeline.EditorSourceResult
import com.craftexpress.app.editing.pipeline.RenderBackend
import com.craftexpress.app.editing.pipeline.RenderSession
import com.craftexpress.app.editing.pipeline.WorkingSourceHandle
import kotlinx.coroutines.CompletableDeferred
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
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class PhotoEditorExportViewModelTest {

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
    fun exportWorkflowUsesOriginalSourceUpdatesLibraryAndPreventsDuplicates() = runTest(testDispatcher) {
        val photo = samplePhoto("photo-1", width = 4032, height = 3024)
        val libraryRepo = FakeLibraryRepo(listOf(photo))
        val sessionRepo = LocalEditSessionRepository(tempFolder.newFolder("e1"), testDispatcher)
        val exportPipeline = FakeExportPipeline()

        val viewModel = PhotoEditorViewModel(
            photoId = "photo-1",
            photoLibraryRepository = libraryRepo,
            editSessionRepository = sessionRepo,
            editingPipeline = FakeEditingPipeline(sourceWidth = 1600, sourceHeight = 1200),
            exportPipeline = exportPipeline,
        )

        val job = launch { viewModel.uiState.collect {} }
        advanceUntilIdle()

        viewModel.onSliderPreview(AdjustmentParameter.EXPOSURE, 1.25f)
        viewModel.onSliderCommit()
        viewModel.onOpenExportSheet()
        advanceUntilIdle()

        val configuring = (viewModel.uiState.value as PhotoEditorUiState.Ready).exportState as ExportUiState.Configuring
        assertEquals(1600, configuring.sourceWidth)
        assertEquals(ExportResolution.Original, configuring.settings.resolution)
        assertEquals(SourceColorSpace.DISPLAY_P3, configuring.sourceColorSpace)
        assertEquals(WorkingColorSpace.DISPLAY_P3, configuring.workingColorSpace)

        viewModel.onUpdateExportFormat(ExportFormat.WEBP)
        viewModel.onUpdateExportQuality(95)
        viewModel.onUpdateExportColorSpace(ExportColorSpace.DISPLAY_P3)
        viewModel.onStartExport()
        advanceUntilIdle()

        val completed = (viewModel.uiState.value as PhotoEditorUiState.Ready).exportState as ExportUiState.Completed
        assertEquals("IMG_001_CraftExpress.webp", completed.result.displayName)
        assertEquals("content://media/photo-1", exportPipeline.lastSourceUri)
        assertEquals(1.25f, exportPipeline.lastAdjustments?.exposure ?: -1f, 0f)
        assertEquals(ExportFormat.WEBP, exportPipeline.lastSettings?.format)

        // Library now holds original + exported copy
        assertEquals(2, libraryRepo.photos.value.size)
        val exportedEntry = libraryRepo.photos.value.first { it.isExportedCopy }
        assertEquals("photo-1", exportedEntry.sourcePhotoId)

        // Re-registering same URI does not duplicate
        viewModel.onStartExport()
        advanceUntilIdle()
        assertEquals(2, libraryRepo.photos.value.size)
        job.cancel()
    }

    @Test
    fun cancellingInFlightExportResetsSheetAndEmitsCancelledMessage() = runTest(testDispatcher) {
        val photo = samplePhoto("photo-2", width = 4000, height = 3000)
        val libraryRepo = FakeLibraryRepo(listOf(photo))
        val sessionRepo = LocalEditSessionRepository(tempFolder.newFolder("e2"), testDispatcher)
        val gate = CompletableDeferred<ExportOutcome>()
        val exportPipeline = FakeExportPipeline(deferredOutcome = gate)

        val viewModel = PhotoEditorViewModel(
            photoId = "photo-2",
            photoLibraryRepository = libraryRepo,
            editSessionRepository = sessionRepo,
            editingPipeline = FakeEditingPipeline(sourceWidth = 4000, sourceHeight = 3000),
            exportPipeline = exportPipeline,
        )

        val stateJob = launch { viewModel.uiState.collect {} }
        var message: EditorMessage? = null
        val msgJob = launch { message = viewModel.messages.first() }
        advanceUntilIdle()

        viewModel.onOpenExportSheet()
        viewModel.onStartExport()
        advanceUntilIdle()

        assertTrue((viewModel.uiState.value as PhotoEditorUiState.Ready).exportState is ExportUiState.Exporting)

        viewModel.onCancelExport()
        advanceUntilIdle()

        assertEquals(ExportUiState.Hidden, (viewModel.uiState.value as PhotoEditorUiState.Ready).exportState)
        assertEquals(EditorMessage.ExportCancelled, message)
        assertEquals(1, libraryRepo.photos.value.size)

        msgJob.cancel()
        stateJob.cancel()
    }

    @Test
    fun exportFailureSurfacesFailedStateAndCustomWidthLocksAspectRatio() = runTest(testDispatcher) {
        val photo = samplePhoto("photo-3", width = 4000, height = 3000)
        val libraryRepo = FakeLibraryRepo(listOf(photo))
        val sessionRepo = LocalEditSessionRepository(tempFolder.newFolder("e3"), testDispatcher)
        val exportPipeline = FakeExportPipeline(
            immediateOutcome = ExportOutcome.Failure(ExportError.STORAGE_FAILED),
        )

        val viewModel = PhotoEditorViewModel(
            photoId = "photo-3",
            photoLibraryRepository = libraryRepo,
            editSessionRepository = sessionRepo,
            editingPipeline = FakeEditingPipeline(sourceWidth = 4000, sourceHeight = 3000),
            exportPipeline = exportPipeline,
        )

        val stateJob = launch { viewModel.uiState.collect {} }
        advanceUntilIdle()

        viewModel.onOpenExportSheet()
        viewModel.onSelectCustomResolutionMode()
        viewModel.onUpdateCustomWidth("2000")
        advanceUntilIdle()

        val configuring = (viewModel.uiState.value as PhotoEditorUiState.Ready).exportState as ExportUiState.Configuring
        assertEquals(ExportResolution.Custom(2000, 1500), configuring.settings.resolution)
        assertEquals("1500", configuring.customHeightText)

        viewModel.onStartExport()
        advanceUntilIdle()

        assertEquals(
            ExportUiState.Failed(ExportError.STORAGE_FAILED),
            (viewModel.uiState.value as PhotoEditorUiState.Ready).exportState,
        )
        stateJob.cancel()
    }

    @Test
    fun exportSheetDisplaysCroppedAndRotatedDimensionsInsteadOfUncroppedSource() = runTest(testDispatcher) {
        val photo = samplePhoto("photo-4", width = 4000, height = 3000)
        val libraryRepo = FakeLibraryRepo(listOf(photo))
        val sessionRepo = LocalEditSessionRepository(tempFolder.newFolder("e4"), testDispatcher)

        val viewModel = PhotoEditorViewModel(
            photoId = "photo-4",
            photoLibraryRepository = libraryRepo,
            editSessionRepository = sessionRepo,
            editingPipeline = FakeEditingPipeline(sourceWidth = 4000, sourceHeight = 3000),
            exportPipeline = FakeExportPipeline(),
        )

        val stateJob = launch { viewModel.uiState.collect {} }
        advanceUntilIdle()

        viewModel.onRotateClockwise()
        viewModel.onSelectAspectRatio(AspectRatioPreset.SQUARE)
        viewModel.onOpenExportSheet()
        advanceUntilIdle()

        val configuring = (viewModel.uiState.value as PhotoEditorUiState.Ready).exportState as ExportUiState.Configuring
        assertEquals(3000, configuring.sourceWidth)
        assertEquals(3000, configuring.sourceHeight)
        stateJob.cancel()
    }

    @Test
    fun ultraHdrSourceDefaultsToUltraHdrWhenSupportedAndFallsBackWhenUnsupported() = runTest(testDispatcher) {
        val photo = samplePhoto("photo-5", width = 4000, height = 3000)
        val libraryRepo = FakeLibraryRepo(listOf(photo))
        val supportedVm = PhotoEditorViewModel(
            photoId = "photo-5",
            photoLibraryRepository = libraryRepo,
            editSessionRepository = LocalEditSessionRepository(tempFolder.newFolder("e5"), testDispatcher),
            editingPipeline = FakeEditingPipeline(4000, 3000, dynamicRange = DynamicRangeType.ULTRA_HDR_GAINMAP),
            exportPipeline = FakeExportPipeline(),
            hdrExportCapability = HdrExportCapability(ultraHdrSupported = true, hdr10BitHeicSupported = false),
        )
        val job1 = launch { supportedVm.uiState.collect {} }
        advanceUntilIdle()
        supportedVm.onOpenExportSheet()
        advanceUntilIdle()
        val cfg1 = (supportedVm.uiState.value as PhotoEditorUiState.Ready).exportState as ExportUiState.Configuring
        assertEquals(ExportDynamicRange.ULTRA_HDR, cfg1.settings.dynamicRange)
        assertEquals(ExportFormat.JPEG, cfg1.settings.format)
        job1.cancel()

        val unsupportedVm = PhotoEditorViewModel(
            photoId = "photo-5",
            photoLibraryRepository = libraryRepo,
            editSessionRepository = LocalEditSessionRepository(tempFolder.newFolder("e6"), testDispatcher),
            editingPipeline = FakeEditingPipeline(4000, 3000, dynamicRange = DynamicRangeType.ULTRA_HDR_GAINMAP),
            exportPipeline = FakeExportPipeline(),
            hdrExportCapability = HdrExportCapability(ultraHdrSupported = false, hdr10BitHeicSupported = false),
        )
        val job2 = launch { unsupportedVm.uiState.collect {} }
        advanceUntilIdle()
        unsupportedVm.onOpenExportSheet()
        advanceUntilIdle()
        val cfg2 = (unsupportedVm.uiState.value as PhotoEditorUiState.Ready).exportState as ExportUiState.Configuring
        assertEquals(ExportDynamicRange.SDR_8BIT, cfg2.settings.dynamicRange)
        job2.cancel()
    }

    @Test
    fun externalEditModeSetsCreateExternalResultUriAndDynamicRangeSelectionUpdatesSettings() = runTest(testDispatcher) {
        val photo = samplePhoto("photo-6", width = 2000, height = 1500)
        val libraryRepo = FakeLibraryRepo(listOf(photo))
        val exportPipeline = FakeExportPipeline()
        val vm = PhotoEditorViewModel(
            photoId = "photo-6",
            photoLibraryRepository = libraryRepo,
            editSessionRepository = LocalEditSessionRepository(tempFolder.newFolder("e7"), testDispatcher),
            editingPipeline = FakeEditingPipeline(2000, 1500),
            exportPipeline = exportPipeline,
            isExternalEdit = true,
            hdrExportCapability = HdrExportCapability(ultraHdrSupported = true, hdr10BitHeicSupported = true),
        )
        val job = launch { vm.uiState.collect {} }
        advanceUntilIdle()

        vm.onOpenExportSheet()
        vm.onUpdateExportDynamicRange(ExportDynamicRange.HDR_10BIT)
        advanceUntilIdle()
        val configuring = (vm.uiState.value as PhotoEditorUiState.Ready).exportState as ExportUiState.Configuring
        assertEquals(ExportDynamicRange.HDR_10BIT, configuring.settings.dynamicRange)

        vm.onStartExport()
        advanceUntilIdle()
        assertEquals(true, exportPipeline.lastSettings?.createExternalResultUri)
        assertEquals(ExportDynamicRange.HDR_10BIT, exportPipeline.lastSettings?.dynamicRange)
        job.cancel()
    }

    private fun samplePhoto(id: String, width: Int, height: Int) = LibraryPhoto(
        id = id,
        uri = "content://media/$id",
        displayName = "IMG_001.jpg",
        mimeType = "image/jpeg",
        width = width,
        height = height,
        sizeBytes = 3_200_000L,
        dateTakenEpochMs = null,
        dateAddedEpochMs = 1_750_000_000_000L,
    )

    private class FakeLibraryRepo(
        initialPhotos: List<LibraryPhoto>,
    ) : PhotoLibraryRepository {
        private val _photos = MutableStateFlow(initialPhotos)
        override val photos: StateFlow<List<LibraryPhoto>> = _photos.asStateFlow()
        override suspend fun loadLibrary() {}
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
        ): LibraryPhoto {
            val existing = _photos.value.firstOrNull { it.uri == uriString }
            if (existing != null) return existing
            val exported = LibraryPhoto(
                id = "export-${_photos.value.size}",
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
            _photos.value = listOf(exported) + _photos.value
            return exported
        }

        override suspend fun removePhoto(photoId: String): LibraryPhoto? = null
        override suspend fun restorePhoto(photo: LibraryPhoto) {}
        override suspend fun readPhotoDetails(photo: LibraryPhoto): PhotoExifDetails =
            PhotoExifDetails(photo.displayName, null, null, null, null, null, null, null, null, null)
        override suspend fun isPhotoReadable(uriString: String): Boolean = true
    }

    private class FakeEditingPipeline(
        private val sourceWidth: Int,
        private val sourceHeight: Int,
        private val dynamicRange: DynamicRangeType = DynamicRangeType.SDR_8BIT,
    ) : EditingPipeline {
        override fun preferredPreviewBackend(): RenderBackend = RenderBackend.CPU_FLOAT

        override suspend fun loadEditorSource(uriString: String, maxEdgePx: Int): EditorSourceResult {
            return EditorSourceResult.Success(
                object : WorkingSourceHandle {
                    override val bitmap: Bitmap? = null
                    override val sourceWidth: Int = this@FakeEditingPipeline.sourceWidth
                    override val sourceHeight: Int = this@FakeEditingPipeline.sourceHeight
                    override val sourceColorSpace: SourceColorSpace = SourceColorSpace.DISPLAY_P3
                    override val workingColorSpace: WorkingColorSpace = WorkingColorSpace.DISPLAY_P3
                    override val dynamicRange: DynamicRangeType = this@FakeEditingPipeline.dynamicRange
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
                ): Bitmap? = null
                override fun release() {}
            }
        }
    }

    private class FakeExportPipeline(
        private val immediateOutcome: ExportOutcome? = null,
        private val deferredOutcome: CompletableDeferred<ExportOutcome>? = null,
    ) : ExportPipeline {
        var lastSourceUri: String? = null
        var lastAdjustments: EditAdjustments? = null
        var lastSettings: ExportSettings? = null

        override suspend fun export(
            sourceUri: String,
            sourceDisplayName: String,
            adjustments: EditAdjustments,
            settings: ExportSettings,
            onProgress: (ExportProgress) -> Unit,
        ): ExportOutcome {
            lastSourceUri = sourceUri
            lastAdjustments = adjustments
            lastSettings = settings
            onProgress(ExportProgress(ExportStage.PROCESSING, 0.5f))

            if (deferredOutcome != null) {
                return deferredOutcome.await()
            }
            if (immediateOutcome != null) {
                return immediateOutcome
            }
            return ExportOutcome.Success(
                ExportResult(
                    exportedUri = "content://media/external/images/99",
                    displayName = "IMG_001_CraftExpress.${settings.format.extension}",
                    format = settings.format,
                    width = 4032,
                    height = 3024,
                    sizeBytes = 1_234_567L,
                    outputColorSpace = settings.colorSpace,
                    metadataPreserved = settings.includeMetadata,
                    locationIncluded = settings.includeLocationMetadata,
                ),
            )
        }
    }
}
