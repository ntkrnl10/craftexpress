package com.craftexpress.app.ui.editor

import android.graphics.Bitmap
import android.graphics.RenderEffect
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.CreationExtras
import com.craftexpress.app.data.PhotoLibraryRepository
import com.craftexpress.app.data.model.LibraryPhoto
import com.craftexpress.app.editing.ai.AutoEnhanceAnalyzer
import com.craftexpress.app.editing.ai.ColorGuidedInteractiveMaskEngine
import com.craftexpress.app.editing.ai.InferenceAccelerator
import com.craftexpress.app.editing.ai.InteractiveObjectMaskEngine
import com.craftexpress.app.editing.ai.SaliencySubjectMaskEngine
import com.craftexpress.app.editing.ai.SubjectMaskEngine
import com.craftexpress.app.editing.color.AndroidColorSpaceBridge
import com.craftexpress.app.editing.color.DynamicRangeType
import com.craftexpress.app.editing.color.WorkingColorSpace
import com.craftexpress.app.editing.depth.BokehApertureShape
import com.craftexpress.app.editing.depth.DepthEstimationEngine
import com.craftexpress.app.editing.depth.DepthMapBuffer
import com.craftexpress.app.editing.depth.HeuristicDepthEstimationEngine
import com.craftexpress.app.editing.depth.LensBlurAdjustments
import com.craftexpress.app.editing.face.DetectedFace
import com.craftexpress.app.editing.face.FaceDetectionResult
import com.craftexpress.app.editing.face.FaceLandmarkEngine
import com.craftexpress.app.editing.face.FaceReshapeAdjustments
import com.craftexpress.app.editing.face.NoOpFaceLandmarkEngine
import com.craftexpress.app.editing.frame.ExifFrameCaption
import com.craftexpress.app.editing.frame.ExifFrameFormatter
import com.craftexpress.app.editing.frame.PhotoFrameAdjustments
import com.craftexpress.app.editing.frame.PhotoFrameStyle
import com.craftexpress.app.editing.masking.MaskCompositionEngine
import com.craftexpress.app.editing.masking.MaskPromptPoint
import com.craftexpress.app.editing.masking.MaskRefinementStroke
import com.craftexpress.app.editing.masking.MaskSourceMode
import com.craftexpress.app.editing.masking.MaskStrokeMode
import com.craftexpress.app.editing.masking.MaskTarget
import com.craftexpress.app.editing.masking.MaskingAdjustments
import com.craftexpress.app.editing.masking.MaskingBitmapTransformer
import com.craftexpress.app.editing.masking.SoftMaskBuffer
import com.craftexpress.app.editing.curve.ToneCurveAdjustments
import com.craftexpress.app.editing.curve.ToneCurveChannel
import com.craftexpress.app.editing.detail.DetailAdjustments
import com.craftexpress.app.editing.effects.EffectsAdjustments
import com.craftexpress.app.editing.export.ExportColorSpace
import com.craftexpress.app.editing.export.ExportDimensionCalculator
import com.craftexpress.app.editing.export.ExportDynamicRange
import com.craftexpress.app.editing.export.ExportFormat
import com.craftexpress.app.editing.export.ExportOutcome
import com.craftexpress.app.editing.export.ExportPipeline
import com.craftexpress.app.editing.export.ExportProgress
import com.craftexpress.app.editing.export.ExportResolution
import com.craftexpress.app.editing.export.ExportSettings
import com.craftexpress.app.editing.export.ExportStage
import com.craftexpress.app.editing.export.Hdr10BitHeicEncoder
import com.craftexpress.app.editing.export.HdrExportCapability
import com.craftexpress.app.editing.export.UltraHdrGainmapProcessor
import com.craftexpress.app.editing.geometry.AspectRatioPreset
import com.craftexpress.app.editing.geometry.CropRect
import com.craftexpress.app.editing.geometry.GeometryAdjustments
import com.craftexpress.app.editing.geometry.GeometryBitmapTransformer
import com.craftexpress.app.editing.geometry.GeometryMath
import com.craftexpress.app.editing.grading.ColorGradingZone
import com.craftexpress.app.editing.hsl.HslBandAdjustment
import com.craftexpress.app.editing.hsl.HslColorBand
import com.craftexpress.app.editing.model.AdjustmentParameter
import com.craftexpress.app.editing.model.EditAdjustments
import com.craftexpress.app.editing.optics.OpticsAdjustments
import com.craftexpress.app.editing.optics.OpticsLensProfile
import com.craftexpress.app.editing.optics.OpticsProfileEstimator
import com.craftexpress.app.editing.persistence.DraftRecipeHasher
import com.craftexpress.app.editing.persistence.DraftThumbnailStore
import com.craftexpress.app.editing.persistence.EditSessionRepository
import com.craftexpress.app.editing.persistence.LocalDraftThumbnailStore
import com.craftexpress.app.editing.persistence.NoOpDraftThumbnailStore
import com.craftexpress.app.editing.pipeline.CpuPixelEditProcessor
import com.craftexpress.app.editing.pipeline.EditingPipeline
import com.craftexpress.app.editing.pipeline.EditorSourceResult
import com.craftexpress.app.editing.pipeline.HistogramAnalyzer
import com.craftexpress.app.editing.pipeline.HistogramData
import com.craftexpress.app.editing.pipeline.ImageProcessingError
import com.craftexpress.app.editing.pipeline.PhotoEditingEngine
import com.craftexpress.app.editing.pipeline.PreviewBufferPool
import com.craftexpress.app.editing.pipeline.RenderBackend
import com.craftexpress.app.editing.pipeline.RenderSession
import com.craftexpress.app.editing.pipeline.WorkingSourceHandle
import com.craftexpress.app.editing.presets.InMemoryPresetRepository
import com.craftexpress.app.editing.presets.PhotoPreset
import com.craftexpress.app.editing.presets.PresetApplier
import com.craftexpress.app.editing.presets.PresetGroup
import com.craftexpress.app.editing.presets.PresetRepository
import com.craftexpress.app.editing.presets.PresetStorageException
import com.craftexpress.app.editing.presets.PresetThumbnailGenerator
import com.craftexpress.app.editing.retouch.BlemishHealSpot
import com.craftexpress.app.editing.retouch.BlemishSourceFinder
import com.craftexpress.app.editing.retouch.NormalizedPoint
import com.craftexpress.app.editing.retouch.RedEyeSpot
import com.craftexpress.app.editing.retouch.RetouchBitmapTransformer
import com.craftexpress.app.editing.retouch.RetouchTool
import com.craftexpress.app.editing.retouch.SkinSmoothStroke
import com.craftexpress.app.editing.state.EditSessionController
import com.craftexpress.app.editing.vision.CubeLutExporter
import com.craftexpress.app.editing.vision.CubeLutRegistry
import com.craftexpress.app.editing.vision.HarmonixVisionAdjustments
import com.craftexpress.app.editing.vision.ReferenceColorStats
import com.craftexpress.app.editing.vision.VisionLookProfile
import com.craftexpress.app.editing.vision.VisionToneMapper
import com.craftexpress.app.editing.watermark.WatermarkAdjustments
import com.craftexpress.app.editing.watermark.WatermarkLogoCache
import com.craftexpress.app.editing.watermark.WatermarkRenderer
import com.craftexpress.app.ui.theme.ThemeSettingsRepository
import kotlin.math.roundToInt
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.FileNotFoundException
import java.util.concurrent.atomic.AtomicLong

class PhotoEditorViewModel(
    private val photoId: String,
    private val photoLibraryRepository: PhotoLibraryRepository,
    editSessionRepository: EditSessionRepository,
    private val editingPipeline: EditingPipeline,
    private val exportPipeline: ExportPipeline,
    private val presetRepository: PresetRepository = InMemoryPresetRepository(),
    private val subjectMaskEngine: SubjectMaskEngine = SaliencySubjectMaskEngine(),
    private val interactiveObjectMaskEngine: InteractiveObjectMaskEngine = ColorGuidedInteractiveMaskEngine(),
    private val faceLandmarkEngine: FaceLandmarkEngine = NoOpFaceLandmarkEngine(),
    private val depthEstimationEngine: DepthEstimationEngine = HeuristicDepthEstimationEngine(subjectMaskEngine),
    private val autoEnhanceEvaluator: (WorkingSourceHandle, EditAdjustments, SoftMaskBuffer?) -> AutoEnhanceAnalyzer.AnalysisOutcome? = { handle, base, mask ->
        handle.bitmap?.let { bmp ->
            AutoEnhanceAnalyzer.analyzeBitmap(
                bitmap = bmp,
                baseAdjustments = base,
                subjectMask = mask,
                workingColorSpace = handle.workingColorSpace,
            )
        }
    },
    private val computeDispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val referenceColorExtractor: suspend (String) -> ReferenceColorStats? = { null },
    private val draftThumbnailStore: DraftThumbnailStore = NoOpDraftThumbnailStore(),
    private val backgroundScope: CoroutineScope? = null,
    private val themeSettingsRepository: ThemeSettingsRepository? = null,
    private val savedStateHandle: SavedStateHandle = SavedStateHandle(),
    private val isExternalEdit: Boolean = false,
    private val previewMaxEdgePx: Int = EDITOR_PREVIEW_MAX_EDGE,
    private val hdrExportCapability: HdrExportCapability = HdrExportCapability(
        ultraHdrSupported = UltraHdrGainmapProcessor.isSupported(),
        hdr10BitHeicSupported = Hdr10BitHeicEncoder.is10BitHeicSupported(),
    ),
) : ViewModel() {

    private val sessionController = EditSessionController(
        repository = editSessionRepository,
        initialPhotoId = photoId,
    )

    private val saveMutex = Mutex()
    private val maskMutex = Mutex()
    private val thumbnailGenerator = PresetThumbnailGenerator()
    private var currentPhoto: LibraryPhoto? = null
    private var workingSource: WorkingSourceHandle? = null
    private var renderSession: RenderSession? = null
    private var cpuRenderJob: Job? = null
    private var retouchRenderJob: Job? = null
    private var maskComputeJob: Job? = null
    private var faceDetectJob: Job? = null
    private var depthEstimateJob: Job? = null
    private var autoEnhanceJob: Job? = null
    private var referenceMatchJob: Job? = null
    private var thumbnailJob: Job? = null
    private var exportJob: Job? = null
    private var perspectiveRenderJob: Job? = null
    private var histogramJob: Job? = null
    private var renderLoopsPaused = false
    private var previewRevision = 0L
    private var retouchRevision = 0L
    private var perspectiveRevision = 0L
    private var histogramRevision = 0L
    private var clippingRevision = 0L
    private val cpuRenderGeneration = AtomicLong(0L)
    private val bufferPool: PreviewBufferPool =
        (editingPipeline as? PhotoEditingEngine)?.previewBufferPool ?: PreviewBufferPool()
    private val histogramAnalyzer = HistogramAnalyzer()
    private var perspectiveBitmaps: PreviewBufferPool.DoubleBufferedBitmapPair? = null
    private var clippingBitmaps: PreviewBufferPool.DoubleBufferedBitmapPair? = null
    private var cachedSampledSourceKey: WorkingSourceHandle? = null
    private var cachedSampledSourcePixels: IntArray? = null
    private var cachedSampledWidth: Int = 0
    private var cachedSampledHeight: Int = 0
    private var cachedMaskCompositionKey: MaskCompositionKey? = null
    private val refinedSubjectMaskFlow = MutableStateFlow<SoftMaskBuffer?>(null)
    private val isAnalyzingAutoEnhance = MutableStateFlow(false)
    private val autoStrengthPercentFlow = MutableStateFlow(100f)
    private val isAutoStrengthVisibleFlow = MutableStateFlow(false)
    private var preAutoSnapshot: EditAdjustments? = null
    private var autoFullTarget: EditAdjustments? = null
    private val isComputingMask = MutableStateFlow(false)
    private val showMaskOverlayFlow = MutableStateFlow(false)
    private val maskOverlayBitmapFlow = MutableStateFlow<Bitmap?>(null)
    private val activeAcceleratorFlow = MutableStateFlow<InferenceAccelerator?>(null)
    private val maskBrushModeFlow = MutableStateFlow(MaskStrokeMode.ADD)
    private val maskBrushSizeFlow = MutableStateFlow(MaskRefinementStroke.DEFAULT_RADIUS)
    private val objectTapPositiveFlow = MutableStateFlow(true)
    private val detectedFacesFlow = MutableStateFlow<List<DetectedFace>>(emptyList())
    private val isDetectingFacesFlow = MutableStateFlow(false)
    private val faceBackendLabelFlow = MutableStateFlow<String?>(null)
    private val isAnalyzingReferenceMatchFlow = MutableStateFlow(false)
    private val faceMutex = Mutex()
    private var facesLoaded = false
    private val depthMutex = Mutex()
    private var depthLoaded = false
    private val depthMapFlow = MutableStateFlow<DepthMapBuffer?>(null)
    private val isEstimatingDepthFlow = MutableStateFlow(false)
    private val showDepthMapOverlayFlow = MutableStateFlow(false)
    private val depthOverlayBitmapFlow = MutableStateFlow<Bitmap?>(null)
    private val depthBackendLabelFlow = MutableStateFlow<String?>(null)
    private val perspectivePreviewFrame = MutableStateFlow<PreviewFrame?>(null)
    private val showHistogramFlow = MutableStateFlow(false)
    private val showShadowClippingFlow = MutableStateFlow(false)
    private val showHighlightClippingFlow = MutableStateFlow(false)
    private val histogramDataFlow = MutableStateFlow<HistogramData?>(null)
    private val clippingOverlayFrameFlow = MutableStateFlow<PreviewFrame?>(null)
    private val exifFrameCaptionFlow = MutableStateFlow(
        ExifFrameCaption(
            cameraTitle = null,
            specsLine = null,
            combinedLine = ExifFrameFormatter.DEFAULT_FALLBACK_CAPTION,
        ),
    )
    private val watermarkLogoBitmapFlow = MutableStateFlow<Bitmap?>(null)
    private var watermarkLogoJob: Job? = null

    private val sourceState = MutableStateFlow<SourceLoadState>(SourceLoadState.Loading)
    private val cpuPreviewFrame = MutableStateFlow<PreviewFrame?>(null)
    private val retouchedPreviewFrame = MutableStateFlow<PreviewFrame?>(null)
    private val isRenderingCpu = MutableStateFlow(false)
    private val selectedCategory = MutableStateFlow(AdjustmentCategory.LIGHT)
    private val selectedParameter = MutableStateFlow(AdjustmentParameter.EXPOSURE)
    private val selectedCurveChannel = MutableStateFlow(ToneCurveChannel.RGB)
    private val selectedHslBand = MutableStateFlow(HslColorBand.RED)
    private val selectedGradingZone = MutableStateFlow(ColorGradingZone.SHADOWS)
    private val detectedLensProfile = MutableStateFlow<OpticsLensProfile?>(null)
    private val retouchToolState = MutableStateFlow(RetouchToolUiState())
    private val activePresetId = MutableStateFlow<String?>(null)
    private val activePresetAmount = MutableStateFlow(100f)
    private val presetThumbnails = MutableStateFlow<Map<String, Bitmap>>(emptyMap())
    private var activePresetBaseAdjustments: EditAdjustments? = null
    private val isHoldComparing = MutableStateFlow(false)
    private val isToggleComparing = MutableStateFlow(false)
    private val exportUiState = MutableStateFlow<ExportUiState>(ExportUiState.Hidden)
    private var lastExportSettings = ExportSettings()
    private var lastExportSourceDimensions: Pair<Int, Int>? = null

    private val _messages = MutableSharedFlow<EditorMessage>(extraBufferCapacity = 8)
    val messages: SharedFlow<EditorMessage> = _messages.asSharedFlow()

    private val subSelectionState = combine(
        selectedCurveChannel,
        selectedHslBand,
        selectedGradingZone,
        detectedLensProfile,
        retouchToolState,
    ) { curveChannel, hslBand, gradingZone, lensProfile, retouchTools ->
        SubSelectionState(
            selectedCurveChannel = curveChannel,
            selectedHslBand = hslBand,
            selectedGradingZone = gradingZone,
            detectedLensProfile = lensProfile,
            retouchTools = retouchTools,
        )
    }

    private val presetUiState = combine(
        presetRepository.presets,
        activePresetId,
        activePresetAmount,
        presetThumbnails,
    ) { presets, activeId, amount, thumbnails ->
        PresetUiState(
            presets = presets,
            activePresetId = activeId,
            activePresetAmount = amount,
            thumbnails = thumbnails,
        )
    }

    private val controlState = combine(
        selectedCategory,
        selectedParameter,
        subSelectionState,
        combine(isHoldComparing, isToggleComparing) { hold, toggle -> hold || toggle },
        combine(exportUiState, presetUiState) { exportState, presetState -> exportState to presetState },
    ) { category, parameter, subSelection, comparingOriginal, exportAndPresets ->
        EditorControlState(
            selectedCategory = category,
            selectedParameter = parameter,
            selectedCurveChannel = subSelection.selectedCurveChannel,
            selectedHslBand = subSelection.selectedHslBand,
            selectedGradingZone = subSelection.selectedGradingZone,
            detectedLensProfile = subSelection.detectedLensProfile,
            retouchTools = subSelection.retouchTools,
            isComparingOriginal = comparingOriginal,
            exportState = exportAndPresets.first,
            presetState = exportAndPresets.second,
        )
    }

    private val autoStrengthAndBrushUiState = combine(
        autoStrengthPercentFlow,
        isAutoStrengthVisibleFlow,
        maskBrushModeFlow,
        maskBrushSizeFlow,
        objectTapPositiveFlow,
    ) { autoStrength, showAutoStrength, brushMode, brushSize, tapPositive ->
        AutoAndBrushUiState(
            autoStrengthPercent = autoStrength,
            isAutoStrengthVisible = showAutoStrength,
            maskBrushMode = brushMode,
            maskBrushSize = brushSize,
            objectTapPositive = tapPositive,
        )
    }

    private val faceUiState = combine(
        detectedFacesFlow,
        isDetectingFacesFlow,
        faceBackendLabelFlow,
        isAnalyzingReferenceMatchFlow,
    ) { faces, detecting, backendLabel, analyzingRef ->
        FaceUiState(
            detectedFaces = faces,
            isDetectingFaces = detecting,
            faceBackendLabel = backendLabel,
            isAnalyzingReferenceMatch = analyzingRef,
        )
    }

    private val depthUiState = combine(
        isEstimatingDepthFlow,
        showDepthMapOverlayFlow,
        depthOverlayBitmapFlow,
        depthBackendLabelFlow,
    ) { estimating, showOverlay, overlayBitmap, backendLabel ->
        DepthUiState(
            isEstimatingDepth = estimating,
            showDepthMapOverlay = showOverlay,
            depthOverlayBitmap = overlayBitmap,
            depthBackendLabel = backendLabel,
        )
    }

    private val faceAndDepthUiState = combine(
        faceUiState,
        depthUiState,
    ) { face, depth ->
        face to depth
    }

    private val maskAndAutoUiState = combine(
        isAnalyzingAutoEnhance,
        isComputingMask,
        showMaskOverlayFlow,
        maskOverlayBitmapFlow,
        activeAcceleratorFlow,
    ) { analyzingAuto, computingMask, showOverlay, overlayBitmap, accelerator ->
        MaskAndAutoUiState(
            isAnalyzingAutoEnhance = analyzingAuto,
            isComputingMask = computingMask,
            showMaskOverlay = showOverlay,
            maskOverlayBitmap = overlayBitmap,
            activeAccelerator = accelerator,
        )
    }

    private val previewFramesState = combine(
        cpuPreviewFrame,
        retouchedPreviewFrame,
        maskAndAutoUiState,
        autoStrengthAndBrushUiState,
        faceAndDepthUiState,
    ) { cpu, retouched, maskAuto, autoAndBrush, (face, depth) ->
        PreviewAndToolComposite(
            cpuFrame = cpu,
            retouchedFrame = retouched,
            maskAuto = maskAuto,
            autoAndBrush = autoAndBrush,
            face = face,
            depth = depth,
        )
    }

    private val histogramAndClippingState = combine(
        showHistogramFlow,
        showShadowClippingFlow,
        showHighlightClippingFlow,
        histogramDataFlow,
        clippingOverlayFrameFlow,
    ) { showHist, showShadow, showHighlight, histData, clipFrame ->
        HistogramAndClippingUiState(
            showHistogram = showHist,
            showShadowClipping = showShadow,
            showHighlightClipping = showHighlight,
            histogramData = histData,
            clippingOverlayFrame = clipFrame,
        )
    }

    private val proUiExtrasState = combine(
        perspectivePreviewFrame,
        histogramAndClippingState,
        exifFrameCaptionFlow,
        watermarkLogoBitmapFlow,
        isRenderingCpu,
    ) { perspectiveFrame, histAndClip, exifCaption, wmLogo, renderingCpu ->
        ProExtrasUiComposite(
            perspectivePreviewFrame = perspectiveFrame,
            histogramAndClipping = histAndClip,
            exifFrameCaption = exifCaption,
            watermarkLogoBitmap = wmLogo,
            isRenderingCpu = renderingCpu,
        )
    }

    val uiState: StateFlow<PhotoEditorUiState> = combine(
        sourceState,
        sessionController.state,
        controlState,
        previewFramesState,
        proUiExtrasState,
    ) { source, history, controls, composite, proExtras ->
        when (source) {
            SourceLoadState.Loading -> PhotoEditorUiState.Loading
            is SourceLoadState.Error -> PhotoEditorUiState.Error(source.error)
            is SourceLoadState.Ready -> PhotoEditorUiState.Ready(
                photoName = source.photoName,
                sourceBitmap = source.sourceHandle.bitmap,
                cpuPreviewFrame = composite.cpuFrame,
                retouchedPreviewFrame = composite.retouchedFrame,
                activeBackend = source.activeBackend,
                adjustments = history.current,
                selectedCategory = controls.selectedCategory,
                selectedParameter = controls.selectedParameter,
                selectedCurveChannel = controls.selectedCurveChannel,
                selectedHslBand = controls.selectedHslBand,
                selectedGradingZone = controls.selectedGradingZone,
                canUndo = history.canUndo,
                canRedo = history.canRedo,
                hasAdjustments = history.hasAdjustments,
                isComparingOriginal = controls.isComparingOriginal,
                isRenderingCpu = proExtras.isRenderingCpu,
                sourceColorSpace = source.sourceHandle.sourceColorSpace,
                workingColorSpace = source.sourceHandle.workingColorSpace,
                isRawDng = source.sourceHandle.isRawDng,
                dynamicRange = source.sourceHandle.dynamicRange,
                sourceWidth = source.sourceHandle.sourceWidth,
                sourceHeight = source.sourceHandle.sourceHeight,
                detectedLensProfile = controls.detectedLensProfile,
                presets = controls.presetState.presets,
                activePresetId = controls.presetState.activePresetId,
                activePresetAmount = controls.presetState.activePresetAmount,
                presetThumbnails = controls.presetState.thumbnails,
                selectedRetouchTool = controls.retouchTools.selectedTool,
                healSize = controls.retouchTools.healSize,
                healFeather = controls.retouchTools.healFeather,
                healOpacity = controls.retouchTools.healOpacity,
                redEyeSize = controls.retouchTools.redEyeSize,
                redEyeDarken = controls.retouchTools.redEyeDarken,
                smoothSize = controls.retouchTools.smoothSize,
                smoothAmount = controls.retouchTools.smoothAmount,
                smoothFeather = controls.retouchTools.smoothFeather,
                showRetouchPins = controls.retouchTools.showPins,
                isAnalyzingAutoEnhance = composite.maskAuto.isAnalyzingAutoEnhance,
                autoStrengthPercent = composite.autoAndBrush.autoStrengthPercent,
                isAutoStrengthVisible = composite.autoAndBrush.isAutoStrengthVisible,
                isComputingMask = composite.maskAuto.isComputingMask,
                showMaskOverlay = composite.maskAuto.showMaskOverlay,
                maskOverlayBitmap = composite.maskAuto.maskOverlayBitmap,
                activeAccelerator = composite.maskAuto.activeAccelerator,
                maskBrushMode = composite.autoAndBrush.maskBrushMode,
                maskBrushSize = composite.autoAndBrush.maskBrushSize,
                objectTapPositive = composite.autoAndBrush.objectTapPositive,
                detectedFaces = composite.face.detectedFaces,
                isDetectingFaces = composite.face.isDetectingFaces,
                faceBackendLabel = composite.face.faceBackendLabel,
                isAnalyzingReferenceMatch = composite.face.isAnalyzingReferenceMatch,
                isEstimatingDepth = composite.depth.isEstimatingDepth,
                showDepthMapOverlay = composite.depth.showDepthMapOverlay,
                depthOverlayBitmap = composite.depth.depthOverlayBitmap,
                depthBackendLabel = composite.depth.depthBackendLabel,
                perspectivePreviewFrame = proExtras.perspectivePreviewFrame,
                showHistogram = proExtras.histogramAndClipping.showHistogram,
                showShadowClipping = proExtras.histogramAndClipping.showShadowClipping,
                showHighlightClipping = proExtras.histogramAndClipping.showHighlightClipping,
                histogramData = proExtras.histogramAndClipping.histogramData,
                clippingOverlayFrame = proExtras.histogramAndClipping.clippingOverlayFrame,
                exifFrameCaption = proExtras.exifFrameCaption,
                watermarkLogoBitmap = proExtras.watermarkLogoBitmap,
                exportState = controls.exportState,
            )
        }
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = PhotoEditorUiState.Loading,
    )

    init {
        loadEditor()
    }

    fun onRetry() {
        loadEditor()
    }

    fun onSelectCategory(category: AdjustmentCategory) {
        selectedCategory.value = category
        if (category.parameters.isNotEmpty() && selectedParameter.value !in category.parameters) {
            selectedParameter.value = category.parameters.first()
        }
        if (category == AdjustmentCategory.PRESETS) {
            refreshPresetThumbnailsIfVisible()
        } else {
            thumbnailJob?.cancel()
            thumbnailJob = null
        }
        if (category == AdjustmentCategory.MASKING) {
            requestSubjectMaskIfNeeded()
        }
        if (category == AdjustmentCategory.FACE ||
            (category == AdjustmentCategory.MASKING &&
                sessionController.state.value.current.masking.sourceMode == MaskSourceMode.FACE_SKIN)
        ) {
            requestFacesDetectedIfNeeded()
        }
        if (category == AdjustmentCategory.LENS_BLUR) {
            requestDepthMapIfNeeded()
        }
    }

    fun onSelectParameter(parameter: AdjustmentParameter) {
        selectedParameter.value = parameter
        val owningCategory = AdjustmentCategory.categoryFor(parameter)
        if (selectedCategory.value != owningCategory) {
            selectedCategory.value = owningCategory
            thumbnailJob?.cancel()
            thumbnailJob = null
        }
    }

    fun onSliderPreview(parameter: AdjustmentParameter, rawValue: Float) {
        clearActivePresetSelection()
        clearAutoStrengthState()
        val quantized = AdjustmentValueFormatter.quantizeSliderValue(parameter, rawValue)
        sessionController.beginGesture()
        sessionController.previewAdjustment(parameter, quantized)
    }

    fun onSliderCommit() {
        sessionController.commitGesture()
        persistIfNeeded()
    }

    fun onResetParameter(parameter: AdjustmentParameter) {
        clearActivePresetSelection()
        clearAutoStrengthState()
        sessionController.resetParameter(parameter)
        persistIfNeeded()
    }

    fun onResetAll() {
        clearActivePresetSelection()
        clearAutoStrengthState()
        showMaskOverlayFlow.value = false
        maskOverlayBitmapFlow.value = null
        showDepthMapOverlayFlow.value = false
        depthOverlayBitmapFlow.value = null
        watermarkLogoBitmapFlow.value = null
        if (!sessionController.state.value.hasAdjustments) return
        sessionController.resetAll()
        viewModelScope.launch {
            _messages.emit(EditorMessage.ResetAllPerformed)
        }
        persistIfNeeded()
        val scope = backgroundScope ?: viewModelScope
        scope.launch {
            runCatching { draftThumbnailStore.deleteThumbnail(photoId) }
        }
    }

    fun onUndo() {
        clearActivePresetSelection()
        clearAutoStrengthState()
        sessionController.undo()
        requestSubjectMaskIfNeeded()
        persistIfNeeded()
    }

    fun onRedo() {
        clearActivePresetSelection()
        clearAutoStrengthState()
        sessionController.redo()
        requestSubjectMaskIfNeeded()
        persistIfNeeded()
    }

    fun onSetHoldCompare(comparing: Boolean) {
        isHoldComparing.value = comparing
    }

    fun onToggleCompare() {
        isToggleComparing.value = !isToggleComparing.value
    }

    fun onBeginGeometryGesture() {
        sessionController.beginGesture()
    }

    fun onPreviewCropRect(cropRect: CropRect) {
        sessionController.beginGesture()
        val currentGeo = sessionController.state.value.current.geometry
        sessionController.previewGeometry(currentGeo.copy(cropRect = cropRect))
    }

    fun onPreviewStraighten(rawDegrees: Float) {
        val ready = sourceState.value as? SourceLoadState.Ready ?: return
        sessionController.beginGesture()
        val baseGeo = sessionController.activeGestureSnapshot?.geometry
            ?: sessionController.state.value.current.geometry
        val (srcW, srcH) = effectiveSourceDimensions(ready.sourceHandle)
        val updatedGeo = GeometryMath.applyStraighten(
            baseGeometry = baseGeo,
            degrees = rawDegrees,
            sourceWidth = srcW,
            sourceHeight = srcH,
        )
        sessionController.previewGeometry(updatedGeo)
    }

    fun onPreviewPerspective(
        verticalPerspective: Float,
        horizontalPerspective: Float,
    ) {
        if (sourceState.value !is SourceLoadState.Ready) return
        sessionController.beginGesture()
        val baseGeo = sessionController.activeGestureSnapshot?.geometry
            ?: sessionController.state.value.current.geometry
        val updatedGeo = GeometryMath.applyPerspective(
            baseGeometry = baseGeo,
            verticalPerspective = verticalPerspective,
            horizontalPerspective = horizontalPerspective,
        )
        sessionController.previewGeometry(updatedGeo)
    }

    fun onCommitGeometryGesture() {
        sessionController.commitGesture()
        persistIfNeeded()
    }

    fun onRotateClockwise() {
        val currentGeo = sessionController.state.value.current.geometry
        sessionController.applyGeometry(GeometryMath.rotateClockwise(currentGeo))
        persistIfNeeded()
    }

    fun onRotateCounterClockwise() {
        val currentGeo = sessionController.state.value.current.geometry
        sessionController.applyGeometry(GeometryMath.rotateCounterClockwise(currentGeo))
        persistIfNeeded()
    }

    fun onFlipHorizontal() {
        val currentGeo = sessionController.state.value.current.geometry
        sessionController.applyGeometry(GeometryMath.toggleFlipHorizontal(currentGeo))
        persistIfNeeded()
    }

    fun onFlipVertical() {
        val currentGeo = sessionController.state.value.current.geometry
        sessionController.applyGeometry(GeometryMath.toggleFlipVertical(currentGeo))
        persistIfNeeded()
    }

    fun onSelectAspectRatio(preset: AspectRatioPreset) {
        val ready = sourceState.value as? SourceLoadState.Ready ?: return
        val currentGeo = sessionController.state.value.current.geometry
        val inverted = if (currentGeo.aspectRatioPreset == preset && preset.supportsOrientationFlip) {
            !currentGeo.aspectRatioInverted
        } else {
            false
        }
        val (srcW, srcH) = effectiveSourceDimensions(ready.sourceHandle)
        val updatedGeo = GeometryMath.applyAspectRatio(
            geometry = currentGeo,
            preset = preset,
            inverted = inverted,
            sourceWidth = srcW,
            sourceHeight = srcH,
        )
        sessionController.applyGeometry(updatedGeo)
        persistIfNeeded()
    }

    fun onToggleAspectOrientation() {
        val ready = sourceState.value as? SourceLoadState.Ready ?: return
        val currentGeo = sessionController.state.value.current.geometry
        if (!currentGeo.aspectRatioPreset.supportsOrientationFlip) return
        val (srcW, srcH) = effectiveSourceDimensions(ready.sourceHandle)
        val updatedGeo = GeometryMath.applyAspectRatio(
            geometry = currentGeo,
            preset = currentGeo.aspectRatioPreset,
            inverted = !currentGeo.aspectRatioInverted,
            sourceWidth = srcW,
            sourceHeight = srcH,
        )
        sessionController.applyGeometry(updatedGeo)
        persistIfNeeded()
    }

    fun onResetCrop() {
        if (!sessionController.state.value.current.hasGeometryChanges) return
        sessionController.resetGeometry()
        persistIfNeeded()
    }

    fun onSelectCurveChannel(channel: ToneCurveChannel) {
        selectedCurveChannel.value = channel
    }

    fun onBeginCurveGesture() {
        sessionController.beginGesture()
    }

    fun onPreviewToneCurves(curves: ToneCurveAdjustments) {
        clearActivePresetSelection()
        sessionController.beginGesture()
        sessionController.previewToneCurves(curves)
    }

    fun onCommitCurveGesture() {
        sessionController.commitGesture()
        persistIfNeeded()
    }

    fun onAddCurvePoint(x: Float, y: Float): Int {
        clearActivePresetSelection()
        val channel = selectedCurveChannel.value
        val currentCurves = sessionController.state.value.current.toneCurves
        val (updatedCurves, pointIndex) = currentCurves.addPoint(channel, x, y)
        if (updatedCurves != currentCurves) {
            sessionController.applyToneCurves(updatedCurves)
            persistIfNeeded()
        }
        return pointIndex
    }

    fun onRemoveCurvePoint(index: Int) {
        clearActivePresetSelection()
        val channel = selectedCurveChannel.value
        val currentCurves = sessionController.state.value.current.toneCurves
        val updatedCurves = currentCurves.removePoint(channel, index)
        if (updatedCurves != currentCurves) {
            sessionController.applyToneCurves(updatedCurves)
            persistIfNeeded()
        }
    }

    fun onResetCurveChannel() {
        clearActivePresetSelection()
        val channel = selectedCurveChannel.value
        val currentCurves = sessionController.state.value.current.toneCurves
        if (currentCurves.isChannelIdentity(channel)) return
        sessionController.resetToneCurveChannel(channel)
        persistIfNeeded()
    }

    fun onResetAllCurves() {
        clearActivePresetSelection()
        if (!sessionController.state.value.current.hasToneCurveChanges) return
        sessionController.resetToneCurves()
        persistIfNeeded()
    }

    fun onSelectHslBand(band: HslColorBand) {
        selectedHslBand.value = band
    }

    fun onPreviewHslBand(
        hue: Float,
        saturation: Float,
        luminance: Float,
    ) {
        clearActivePresetSelection()
        val band = selectedHslBand.value
        sessionController.beginGesture()
        val updated = sessionController.state.value.current.hsl.withBand(
            band = band,
            adjustment = HslBandAdjustment(
                hue = hue,
                saturation = saturation,
                luminance = luminance,
            ),
        )
        sessionController.previewHsl(updated)
    }

    fun onCommitHslGesture() {
        sessionController.commitGesture()
        persistIfNeeded()
    }

    fun onResetHslBand() {
        clearActivePresetSelection()
        val band = selectedHslBand.value
        if (sessionController.state.value.current.hsl[band].isDefault) return
        sessionController.resetHslBand(band)
        persistIfNeeded()
    }

    fun onResetAllHsl() {
        clearActivePresetSelection()
        if (!sessionController.state.value.current.hasHslChanges) return
        sessionController.resetHsl()
        persistIfNeeded()
    }

    fun onSelectGradingZone(zone: ColorGradingZone) {
        selectedGradingZone.value = zone
    }

    fun onPreviewGradingWheel(hue: Float, saturation: Float) {
        clearActivePresetSelection()
        val zone = selectedGradingZone.value
        sessionController.beginGesture()
        val currentGrading = sessionController.state.value.current.colorGrading
        val updatedWheel = currentGrading[zone].copy(hue = hue, saturation = saturation)
        sessionController.previewColorGrading(currentGrading.withZone(zone, updatedWheel))
    }

    fun onPreviewGradingLuminance(luminance: Float) {
        clearActivePresetSelection()
        val zone = selectedGradingZone.value
        sessionController.beginGesture()
        val currentGrading = sessionController.state.value.current.colorGrading
        val updatedWheel = currentGrading[zone].copy(luminance = luminance)
        sessionController.previewColorGrading(currentGrading.withZone(zone, updatedWheel))
    }

    fun onPreviewGradingBlending(blending: Float) {
        clearActivePresetSelection()
        sessionController.beginGesture()
        val currentGrading = sessionController.state.value.current.colorGrading
        sessionController.previewColorGrading(currentGrading.withBlending(blending))
    }

    fun onPreviewGradingBalance(balance: Float) {
        clearActivePresetSelection()
        sessionController.beginGesture()
        val currentGrading = sessionController.state.value.current.colorGrading
        sessionController.previewColorGrading(currentGrading.withBalance(balance))
    }

    fun onCommitGradingGesture() {
        sessionController.commitGesture()
        persistIfNeeded()
    }

    fun onResetGradingZone() {
        clearActivePresetSelection()
        val zone = selectedGradingZone.value
        if (sessionController.state.value.current.colorGrading[zone].isIdentity) return
        sessionController.resetColorGradingZone(zone)
        persistIfNeeded()
    }

    fun onResetAllGrading() {
        clearActivePresetSelection()
        if (!sessionController.state.value.current.hasColorGradingChanges) return
        sessionController.resetColorGrading()
        persistIfNeeded()
    }

    fun onPreviewDetail(detail: DetailAdjustments) {
        clearActivePresetSelection()
        sessionController.beginGesture()
        sessionController.previewDetail(detail)
    }

    fun onCommitDetailGesture() {
        sessionController.commitGesture()
        persistIfNeeded()
    }

    fun onResetDetail() {
        clearActivePresetSelection()
        if (!sessionController.state.value.current.hasDetailChanges) return
        sessionController.resetDetail()
        persistIfNeeded()
    }

    fun onPreviewEffects(effects: EffectsAdjustments) {
        clearActivePresetSelection()
        sessionController.beginGesture()
        sessionController.previewEffects(effects)
    }

    fun onCommitEffectsGesture() {
        sessionController.commitGesture()
        persistIfNeeded()
    }

    fun onResetPresence() {
        clearActivePresetSelection()
        if (!sessionController.state.value.current.effects.hasPresenceChanges) return
        sessionController.resetPresence()
        persistIfNeeded()
    }

    fun onResetFilmFx() {
        clearActivePresetSelection()
        if (!sessionController.state.value.current.effects.hasFilmFxChanges) return
        sessionController.resetFilmFx()
        persistIfNeeded()
    }

    fun onResetEffects() {
        clearActivePresetSelection()
        if (!sessionController.state.value.current.hasEffectsChanges) return
        sessionController.resetEffects()
        persistIfNeeded()
    }

    fun onToggleChromaticAberration(enabled: Boolean) {
        clearActivePresetSelection()
        val current = sessionController.state.value.current.optics
        if (current.removeChromaticAberration == enabled) return
        sessionController.applyOptics(current.copy(removeChromaticAberration = enabled))
        persistIfNeeded()
    }

    fun onToggleLensCorrection(enabled: Boolean) {
        clearActivePresetSelection()
        val current = sessionController.state.value.current.optics
        if (current.enableLensCorrection == enabled) return
        val updated = if (enabled && current.distortion == 0f && current.lensVignette == 0f) {
            val profile = detectedLensProfile.value ?: OpticsProfileEstimator.estimate(details = null)
            current.copy(
                enableLensCorrection = true,
                distortion = profile.suggestedDistortion,
                lensVignette = profile.suggestedLensVignette,
            )
        } else {
            current.copy(enableLensCorrection = enabled)
        }
        sessionController.applyOptics(updated)
        persistIfNeeded()
    }

    fun onPreviewOptics(optics: OpticsAdjustments) {
        clearActivePresetSelection()
        sessionController.beginGesture()
        sessionController.previewOptics(optics)
    }

    fun onCommitOpticsGesture() {
        sessionController.commitGesture()
        persistIfNeeded()
    }

    fun onResetOptics() {
        clearActivePresetSelection()
        if (sessionController.state.value.current.optics == OpticsAdjustments.Default) return
        sessionController.resetOptics()
        persistIfNeeded()
    }

    fun onSelectPreset(preset: PhotoPreset) {
        clearAutoStrengthState()
        val base = activePresetBaseAdjustments ?: sessionController.state.value.current
        val applied = PresetApplier.apply(
            base = base,
            preset = preset,
            amountPercent = 100f,
        )
        activePresetBaseAdjustments = base
        activePresetId.value = preset.id
        activePresetAmount.value = 100f
        sessionController.applyAdjustments(applied)
        persistIfNeeded()
    }

    fun onPreviewPresetAmount(rawAmount: Float) {
        val presetId = activePresetId.value ?: return
        val preset = presetRepository.presets.value.firstOrNull { it.id == presetId } ?: return
        val base = activePresetBaseAdjustments ?: sessionController.state.value.current.also {
            activePresetBaseAdjustments = it
        }
        val quantized = rawAmount.roundToInt().toFloat().coerceIn(0f, 100f)
        sessionController.beginGesture()
        activePresetAmount.value = quantized
        sessionController.previewAdjustments(
            PresetApplier.apply(
                base = base,
                preset = preset,
                amountPercent = quantized,
            ),
        )
    }

    fun onCommitPresetAmount() {
        sessionController.commitGesture()
        persistIfNeeded()
    }

    fun onCreateUserPreset(
        name: String,
        includedGroups: Set<PresetGroup>,
    ) {
        val cleanName = PhotoPreset.sanitizeName(name)
        if (cleanName.isBlank()) {
            viewModelScope.launch {
                _messages.emit(EditorMessage.PresetOperationFailed)
            }
            return
        }
        val currentAdjustments = sessionController.state.value.current
        val extracted = PresetApplier.extractForGroups(
            source = currentAdjustments,
            includedGroups = includedGroups,
        )
        val now = System.currentTimeMillis()
        val preset = PhotoPreset(
            id = UUID.randomUUID().toString(),
            name = cleanName,
            isBuiltIn = false,
            includedGroups = includedGroups.ifEmpty { PresetGroup.DEFAULT_INCLUDED_GROUPS },
            adjustments = extracted,
            createdAtEpochMs = now,
            updatedAtEpochMs = now,
        )
        viewModelScope.launch {
            try {
                val saved = presetRepository.savePreset(preset)
                refreshPresetThumbnailsIfVisible()
                _messages.emit(EditorMessage.PresetSaved(saved.name))
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                _messages.emit(EditorMessage.PresetOperationFailed)
            }
        }
    }

    fun onRenameUserPreset(
        presetId: String,
        newName: String,
    ) {
        viewModelScope.launch {
            try {
                val renamed = presetRepository.renamePreset(presetId, newName)
                refreshPresetThumbnailsIfVisible()
                _messages.emit(EditorMessage.PresetRenamed(renamed.name))
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                _messages.emit(EditorMessage.PresetOperationFailed)
            }
        }
    }

    fun onDeleteUserPreset(presetId: String) {
        val targetName = presetRepository.presets.value.firstOrNull { it.id == presetId }?.name ?: ""
        viewModelScope.launch {
            try {
                presetRepository.deletePreset(presetId)
                if (activePresetId.value == presetId) {
                    clearActivePresetSelection()
                }
                refreshPresetThumbnailsIfVisible()
                _messages.emit(EditorMessage.PresetDeleted(targetName))
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                _messages.emit(EditorMessage.PresetOperationFailed)
            }
        }
    }

    fun onImportPresetJson(rawJson: String) {
        viewModelScope.launch {
            try {
                val imported = presetRepository.importPresetJson(rawJson)
                refreshPresetThumbnailsIfVisible()
                _messages.emit(EditorMessage.PresetImported(imported.name))
            } catch (e: CancellationException) {
                throw e
            } catch (_: PresetStorageException) {
                _messages.emit(EditorMessage.PresetImportFailed)
            } catch (_: Exception) {
                _messages.emit(EditorMessage.PresetImportFailed)
            }
        }
    }

    fun exportPresetJson(preset: PhotoPreset): String =
        presetRepository.exportPresetJson(preset)

    fun onReportPresetExportResult(
        presetName: String,
        success: Boolean,
    ) {
        viewModelScope.launch {
            _messages.emit(
                if (success) EditorMessage.PresetExported(presetName) else EditorMessage.PresetExportFailed,
            )
        }
    }

    fun onSelectRetouchTool(tool: RetouchTool) {
        retouchToolState.value = retouchToolState.value.copy(selectedTool = tool)
    }

    fun onUpdateRetouchSize(value: Float) {
        val current = retouchToolState.value
        retouchToolState.value = when (current.selectedTool) {
            RetouchTool.HEAL -> current.copy(
                healSize = value.coerceIn(BlemishHealSpot.MIN_RADIUS, BlemishHealSpot.MAX_RADIUS),
            )
            RetouchTool.RED_EYE -> current.copy(
                redEyeSize = value.coerceIn(RedEyeSpot.MIN_RADIUS, RedEyeSpot.MAX_RADIUS),
            )
            RetouchTool.SMOOTH -> current.copy(
                smoothSize = value.coerceIn(SkinSmoothStroke.MIN_RADIUS, SkinSmoothStroke.MAX_RADIUS),
            )
        }
    }

    fun onUpdateRetouchFeather(value: Float) {
        val current = retouchToolState.value
        val clamped = value.coerceIn(0f, 1f)
        retouchToolState.value = when (current.selectedTool) {
            RetouchTool.HEAL -> current.copy(healFeather = clamped)
            RetouchTool.SMOOTH -> current.copy(smoothFeather = clamped)
            RetouchTool.RED_EYE -> current
        }
    }

    fun onUpdateRetouchSecondary(value: Float) {
        val current = retouchToolState.value
        val clamped = value.coerceIn(0.05f, 1f)
        retouchToolState.value = when (current.selectedTool) {
            RetouchTool.HEAL -> current.copy(healOpacity = clamped)
            RetouchTool.RED_EYE -> current.copy(redEyeDarken = clamped)
            RetouchTool.SMOOTH -> current.copy(smoothAmount = clamped)
        }
    }

    fun onToggleShowRetouchPins() {
        retouchToolState.value = retouchToolState.value.copy(
            showPins = !retouchToolState.value.showPins,
        )
    }

    fun onAddHealSpot(target: NormalizedPoint) {
        clearActivePresetSelection()
        val tools = retouchToolState.value
        val radius = tools.healSize
        val sourceBitmap = (sourceState.value as? SourceLoadState.Ready)?.sourceHandle?.bitmap
        val resolvedSource = if (sourceBitmap != null) {
            BlemishSourceFinder.findBestSource(sourceBitmap, target, radius)
        } else {
            BlemishSourceFinder.findBestSource(IntArray(0), 0, 0, target, radius)
        }
        val spot = BlemishHealSpot(
            id = "heal-${UUID.randomUUID()}",
            target = target.validated(),
            source = resolvedSource,
            radius = radius,
            feather = tools.healFeather,
            opacity = tools.healOpacity,
        )
        val currentRetouch = sessionController.state.value.current.retouch
        sessionController.applyRetouch(
            currentRetouch.copy(healSpots = currentRetouch.healSpots + spot),
        )
        persistIfNeeded()
    }

    fun onBeginRetouchGesture() {
        clearActivePresetSelection()
        sessionController.beginGesture()
    }

    fun onPreviewMoveHealPin(
        spotId: String,
        isSource: Boolean,
        point: NormalizedPoint,
    ) {
        val validPoint = point.validated()
        val currentRetouch = sessionController.state.value.current.retouch
        val updatedSpots = currentRetouch.healSpots.map { spot ->
            if (spot.id != spotId) {
                spot
            } else if (isSource) {
                spot.copy(source = validPoint)
            } else {
                spot.copy(target = validPoint)
            }
        }
        sessionController.beginGesture()
        sessionController.previewRetouch(currentRetouch.copy(healSpots = updatedSpots))
    }

    fun onCommitRetouchGesture() {
        sessionController.commitGesture()
        persistIfNeeded()
    }

    fun onAddRedEyeSpot(center: NormalizedPoint) {
        clearActivePresetSelection()
        val tools = retouchToolState.value
        val spot = RedEyeSpot(
            id = "redeye-${UUID.randomUUID()}",
            center = center.validated(),
            radius = tools.redEyeSize,
            darken = tools.redEyeDarken,
        )
        val currentRetouch = sessionController.state.value.current.retouch
        sessionController.applyRetouch(
            currentRetouch.copy(redEyeSpots = currentRetouch.redEyeSpots + spot),
        )
        persistIfNeeded()
    }

    fun onAddSmoothStroke(points: List<NormalizedPoint>) {
        if (points.isEmpty()) return
        clearActivePresetSelection()
        val tools = retouchToolState.value
        val stroke = SkinSmoothStroke(
            id = "smooth-${UUID.randomUUID()}",
            points = points,
            radius = tools.smoothSize,
            amount = tools.smoothAmount,
            feather = tools.smoothFeather,
        )
        val currentRetouch = sessionController.state.value.current.retouch
        sessionController.applyRetouch(
            currentRetouch.copy(smoothStrokes = currentRetouch.smoothStrokes + stroke),
        )
        persistIfNeeded()
    }

    fun onUndoLastRetouchForActiveTool() {
        val tool = retouchToolState.value.selectedTool
        val currentRetouch = sessionController.state.value.current.retouch
        val updated = currentRetouch.removeLastForTool(tool)
        if (updated != currentRetouch) {
            clearActivePresetSelection()
            sessionController.applyRetouch(updated)
            persistIfNeeded()
        }
    }

    fun onResetRetouch() {
        if (sessionController.state.value.current.retouch.isDefault) return
        clearActivePresetSelection()
        sessionController.resetRetouch()
        persistIfNeeded()
    }

    fun onRunAutoEnhance() {
        if (isAnalyzingAutoEnhance.value) return
        val ready = sourceState.value as? SourceLoadState.Ready
        if (ready == null) {
            viewModelScope.launch {
                _messages.emit(EditorMessage.AutoEnhanceUnavailable)
            }
            return
        }

        autoEnhanceJob?.cancel()
        autoEnhanceJob = viewModelScope.launch {
            isAnalyzingAutoEnhance.value = true
            try {
                val baseAdjustments = sessionController.state.value.current
                val mask = ensureSubjectMaskLocked(baseAdjustments.masking)
                val outcome = withContext(computeDispatcher) {
                    autoEnhanceEvaluator(ready.sourceHandle, baseAdjustments, mask)
                }
                if (outcome == null) {
                    _messages.emit(EditorMessage.AutoEnhanceUnavailable)
                } else {
                    clearActivePresetSelection()
                    preAutoSnapshot = baseAdjustments
                    autoFullTarget = outcome.adjustments
                    autoStrengthPercentFlow.value = 100f
                    isAutoStrengthVisibleFlow.value = true
                    sessionController.applyAdjustments(outcome.adjustments)
                    persistIfNeeded()
                    _messages.emit(EditorMessage.AutoEnhanceApplied(usedSubjectMask = outcome.usedSubjectMask))
                }
            } finally {
                isAnalyzingAutoEnhance.value = false
            }
        }
    }

    fun onPreviewAutoStrength(strengthPercent: Float) {
        val pre = preAutoSnapshot ?: return
        val full = autoFullTarget ?: return
        val clamped = strengthPercent.roundToInt().toFloat().coerceIn(0f, 100f)
        autoStrengthPercentFlow.value = clamped
        sessionController.beginGesture()
        sessionController.previewAdjustments(
            AutoEnhanceAnalyzer.interpolate(
                preAuto = pre,
                autoTarget = full,
                strengthPercent = clamped,
            ),
        )
    }

    fun onCommitAutoStrength() {
        sessionController.commitGesture()
        persistIfNeeded()
    }

    fun onSelectMaskTarget(target: MaskTarget) {
        val currentMasking = sessionController.state.value.current.masking
        if (currentMasking.target == target && currentMasking.enabled) return
        clearActivePresetSelection()
        val updated = currentMasking.copy(enabled = true, target = target)
        sessionController.applyMasking(updated)
        requestSubjectMaskIfNeeded(updated)
        updateMaskOverlayBitmap()
        persistIfNeeded()
    }

    fun onSelectMaskSourceMode(mode: MaskSourceMode) {
        val currentMasking = sessionController.state.value.current.masking
        if (currentMasking.sourceMode == mode && currentMasking.enabled) return
        clearActivePresetSelection()
        val updated = currentMasking.copy(enabled = true, sourceMode = mode)
        sessionController.applyMasking(updated)
        if (mode == MaskSourceMode.FACE_SKIN) {
            requestFacesDetectedIfNeeded()
        }
        requestSubjectMaskIfNeeded(updated)
        persistIfNeeded()
    }

    fun onSetObjectTapPositive(positive: Boolean) {
        objectTapPositiveFlow.value = positive
    }

    fun onAddMaskPromptPoint(x: Float, y: Float) {
        val currentMasking = sessionController.state.value.current.masking
        clearActivePresetSelection()
        val pt = MaskPromptPoint(
            x = x,
            y = y,
            positive = objectTapPositiveFlow.value,
        ).validated()
        val updated = currentMasking.copy(
            enabled = true,
            sourceMode = MaskSourceMode.OBJECT_TAP,
            promptPoints = (currentMasking.promptPoints + pt).takeLast(MaskingAdjustments.MAX_PROMPT_POINTS),
        )
        if (updated.adjustments.isDefault) {
            showMaskOverlayFlow.value = true
        }
        sessionController.applyMasking(updated)
        requestSubjectMaskIfNeeded(updated)
        persistIfNeeded()
    }

    fun onClearMaskPromptPoints() {
        val currentMasking = sessionController.state.value.current.masking
        if (currentMasking.promptPoints.isEmpty()) return
        clearActivePresetSelection()
        val updated = currentMasking.copy(promptPoints = emptyList())
        sessionController.applyMasking(updated)
        requestSubjectMaskIfNeeded(updated)
        persistIfNeeded()
    }

    fun onSelectMaskBrushMode(mode: MaskStrokeMode) {
        maskBrushModeFlow.value = mode
    }

    fun onMaskBrushSizeChange(radius: Float) {
        maskBrushSizeFlow.value = radius.coerceIn(
            MaskRefinementStroke.MIN_RADIUS,
            MaskRefinementStroke.MAX_RADIUS,
        )
    }

    fun onCommitMaskStroke(points: List<NormalizedPoint>) {
        if (points.isEmpty()) return
        val currentMasking = sessionController.state.value.current.masking
        clearActivePresetSelection()
        val stroke = MaskRefinementStroke(
            id = "mask-${UUID.randomUUID()}",
            points = points,
            radius = maskBrushSizeFlow.value,
            feather = MaskRefinementStroke.DEFAULT_FEATHER,
            erase = maskBrushModeFlow.value == MaskStrokeMode.ERASE,
        ).validated()
        val updated = currentMasking.copy(
            enabled = true,
            refinementStrokes = (currentMasking.refinementStrokes + stroke)
                .takeLast(MaskRefinementStroke.MAX_STROKES),
        )
        if (updated.adjustments.isDefault) {
            showMaskOverlayFlow.value = true
        }
        sessionController.applyMasking(updated)
        requestSubjectMaskIfNeeded(updated)
        persistIfNeeded()
    }

    fun onUndoLastMaskStroke() {
        val currentMasking = sessionController.state.value.current.masking
        if (currentMasking.refinementStrokes.isEmpty()) return
        clearActivePresetSelection()
        val updated = currentMasking.copy(
            refinementStrokes = currentMasking.refinementStrokes.dropLast(1),
        )
        sessionController.applyMasking(updated)
        requestSubjectMaskIfNeeded(updated)
        persistIfNeeded()
    }

    fun onClearMaskStrokes() {
        val currentMasking = sessionController.state.value.current.masking
        if (currentMasking.refinementStrokes.isEmpty()) return
        clearActivePresetSelection()
        val updated = currentMasking.copy(refinementStrokes = emptyList())
        sessionController.applyMasking(updated)
        requestSubjectMaskIfNeeded(updated)
        persistIfNeeded()
    }

    fun onPreviewMasking(masking: MaskingAdjustments) {
        clearActivePresetSelection()
        val previous = sessionController.state.value.current.masking
        sessionController.beginGesture()
        sessionController.previewMasking(masking)
        if (masking.feather != previous.feather) {
            requestSubjectMaskIfNeeded(masking)
        }
    }

    fun onCommitMaskingGesture() {
        sessionController.commitGesture()
        persistIfNeeded()
    }

    fun onToggleMaskOverlay() {
        showMaskOverlayFlow.value = !showMaskOverlayFlow.value
        if (showMaskOverlayFlow.value) {
            requestSubjectMaskIfNeeded()
            updateMaskOverlayBitmap()
        } else {
            maskOverlayBitmapFlow.value = null
        }
    }

    fun onResetMasking() {
        clearActivePresetSelection()
        showMaskOverlayFlow.value = false
        maskOverlayBitmapFlow.value = null
        if (sessionController.state.value.current.masking.isDefault) return
        sessionController.resetMasking()
        requestSubjectMaskIfNeeded(MaskingAdjustments.Default)
        persistIfNeeded()
    }

    fun onSelectFaceIndex(index: Int) {
        val currentFace = sessionController.state.value.current.faceReshape
        val validIndex = index.coerceIn(0, (detectedFacesFlow.value.size - 1).coerceAtLeast(0))
        if (currentFace.faceIndex == validIndex) return
        clearActivePresetSelection()
        sessionController.applyFaceReshape(currentFace.copy(faceIndex = validIndex))
        if (sessionController.state.value.current.masking.sourceMode == MaskSourceMode.FACE_SKIN) {
            requestSubjectMaskIfNeeded()
        }
        persistIfNeeded()
    }

    fun onPreviewFaceReshape(faceReshape: FaceReshapeAdjustments) {
        clearActivePresetSelection()
        sessionController.beginGesture()
        sessionController.previewFaceReshape(faceReshape)
    }

    fun onCommitFaceReshapeGesture() {
        sessionController.commitGesture()
        persistIfNeeded()
    }

    fun onResetFaceReshape() {
        if (sessionController.state.value.current.faceReshape.isDefault) return
        clearActivePresetSelection()
        sessionController.resetFaceReshape()
        persistIfNeeded()
    }

    fun onSelectVisionToneMapper(toneMapper: VisionToneMapper) {
        val currentVision = sessionController.state.value.current.vision
        if (currentVision.toneMapper == toneMapper) return
        clearActivePresetSelection()
        sessionController.applyVision(currentVision.copy(toneMapper = toneMapper))
        persistIfNeeded()
    }

    fun onSelectVisionLookProfile(lookProfile: VisionLookProfile) {
        val currentVision = sessionController.state.value.current.vision
        if (currentVision.lookProfile == lookProfile) return
        clearActivePresetSelection()
        sessionController.applyVision(currentVision.copy(lookProfile = lookProfile))
        persistIfNeeded()
    }

    fun onPreviewVision(vision: HarmonixVisionAdjustments) {
        clearActivePresetSelection()
        sessionController.beginGesture()
        sessionController.previewVision(vision)
    }

    fun onCommitVisionGesture() {
        sessionController.commitGesture()
        persistIfNeeded()
    }

    fun onPickReferencePhotoUri(uriString: String) {
        if (uriString.isBlank()) return
        referenceMatchJob?.cancel()
        referenceMatchJob = viewModelScope.launch {
            isAnalyzingReferenceMatchFlow.value = true
            try {
                val stats = runCatching { referenceColorExtractor(uriString) }.getOrNull()
                if (stats != null) {
                    onApplyReferenceColorStats(stats)
                } else {
                    _messages.emit(EditorMessage.ReferenceMatchFailed)
                }
            } finally {
                isAnalyzingReferenceMatchFlow.value = false
            }
        }
    }

    fun onApplyReferenceColorStats(stats: ReferenceColorStats) {
        clearActivePresetSelection()
        val currentVision = sessionController.state.value.current.vision
        val nextStrength = if (currentVision.referenceMatchStrength > 0f) {
            currentVision.referenceMatchStrength
        } else {
            75f
        }
        sessionController.applyVision(
            currentVision.copy(
                referenceMatch = stats.validated(),
                referenceMatchStrength = nextStrength,
            ),
        )
        persistIfNeeded()
    }

    fun onClearReferenceMatch() {
        val currentVision = sessionController.state.value.current.vision
        if (currentVision.referenceMatch == null && currentVision.referenceMatchStrength == 0f) return
        clearActivePresetSelection()
        sessionController.applyVision(
            currentVision.copy(
                referenceMatch = null,
                referenceMatchStrength = HarmonixVisionAdjustments.DEFAULT_REFERENCE_MATCH_STRENGTH,
            ),
        )
        persistIfNeeded()
    }

    fun onResetVision() {
        if (sessionController.state.value.current.vision.isDefault) return
        clearActivePresetSelection()
        sessionController.resetVision()
        persistIfNeeded()
    }

    fun onPreviewLensBlur(lensBlur: LensBlurAdjustments) {
        clearActivePresetSelection()
        sessionController.beginGesture()
        sessionController.previewLensBlur(lensBlur)
        val depthMap = depthMapFlow.value
        if (showDepthMapOverlayFlow.value && depthMap != null) {
            updateDepthOverlayBitmap(depthMap, lensBlur.validated())
        }
        if (lensBlur.validated().hasActiveProcessing) {
            requestDepthMapIfNeeded()
        }
    }

    fun onCommitLensBlurGesture() {
        sessionController.commitGesture()
        persistIfNeeded()
    }

    fun onSelectBokehApertureShape(shape: BokehApertureShape) {
        val current = sessionController.state.value.current.lensBlur
        if (current.apertureShape == shape) return
        clearActivePresetSelection()
        sessionController.applyLensBlur(current.copy(apertureShape = shape))
        persistIfNeeded()
    }

    fun onTapLensBlurFocusPoint(normX: Float, normY: Float) {
        val clampedX = normX.coerceIn(0f, 1f)
        val clampedY = normY.coerceIn(0f, 1f)
        viewModelScope.launch {
            val depthMap = depthMapFlow.value ?: ensureDepthMapEstimatedLocked()
            val current = sessionController.state.value.current.lensBlur
            val sampledDepth = depthMap?.sampleBilinear(clampedX, clampedY) ?: current.focalDepth
            val nextBlur = if (current.blurAmount > 0f) current.blurAmount else DEFAULT_TAP_BLUR_AMOUNT
            val updated = current.copy(
                blurAmount = nextBlur,
                focalDepth = sampledDepth,
                focusPointX = clampedX,
                focusPointY = clampedY,
            )
            clearActivePresetSelection()
            sessionController.applyLensBlur(updated)
            if (showDepthMapOverlayFlow.value && depthMap != null) {
                updateDepthOverlayBitmap(depthMap, updated.validated())
            }
            persistIfNeeded()
        }
    }

    fun onToggleDepthMapOverlay() {
        if (showDepthMapOverlayFlow.value) {
            showDepthMapOverlayFlow.value = false
            depthOverlayBitmapFlow.value = null
            return
        }
        showDepthMapOverlayFlow.value = true
        val existingDepth = depthMapFlow.value
        if (existingDepth != null) {
            updateDepthOverlayBitmap(existingDepth, sessionController.state.value.current.lensBlur)
        } else {
            viewModelScope.launch {
                val estimated = ensureDepthMapEstimatedLocked()
                if (showDepthMapOverlayFlow.value && estimated != null) {
                    updateDepthOverlayBitmap(estimated, sessionController.state.value.current.lensBlur)
                }
            }
        }
    }

    fun onResetLensBlur() {
        if (sessionController.state.value.current.lensBlur.isDefault) return
        clearActivePresetSelection()
        sessionController.resetLensBlur()
        val existingDepth = depthMapFlow.value
        if (showDepthMapOverlayFlow.value && existingDepth != null) {
            updateDepthOverlayBitmap(existingDepth, LensBlurAdjustments.Default)
        }
        persistIfNeeded()
    }

    fun onToggleHistogram() {
        val next = !showHistogramFlow.value
        showHistogramFlow.value = next
        if (!next) {
            histogramDataFlow.value = null
            clippingOverlayFrameFlow.value = null
        }
    }

    fun onToggleShadowClipping() {
        val next = !showShadowClippingFlow.value
        showShadowClippingFlow.value = next
        if (!next && !showHighlightClippingFlow.value) {
            clippingOverlayFrameFlow.value = null
        }
    }

    fun onToggleHighlightClipping() {
        val next = !showHighlightClippingFlow.value
        showHighlightClippingFlow.value = next
        if (!next && !showShadowClippingFlow.value) {
            clippingOverlayFrameFlow.value = null
        }
    }

    fun onSelectFrameStyle(style: PhotoFrameStyle) {
        val current = sessionController.state.value.current.frame
        if (current.style == style) return
        sessionController.applyFrame(current.copy(style = style))
        persistIfNeeded()
    }

    fun onToggleFrameMetadata(showMetadata: Boolean) {
        val current = sessionController.state.value.current.frame
        if (current.showMetadata == showMetadata) return
        sessionController.applyFrame(current.copy(showMetadata = showMetadata))
        persistIfNeeded()
    }

    fun onResetFrame() {
        if (sessionController.state.value.current.frame.isDefault) return
        sessionController.resetFrame()
        persistIfNeeded()
    }

    fun onImportCubeLutText(
        displayName: String,
        rawCubeText: String,
    ) {
        viewModelScope.launch {
            val lutId = "lut_${UUID.randomUUID()}"
            val cleanName = displayName.substringBeforeLast('.').ifBlank { "Custom LUT" }
            val imported = withContext(Dispatchers.IO) {
                runCatching {
                    CubeLutRegistry.importCubeText(
                        lutId = lutId,
                        displayName = cleanName,
                        rawCubeText = rawCubeText,
                    )
                }.getOrNull()
            }
            if (imported == null) {
                _messages.emit(EditorMessage.CubeLutImportFailed)
                return@launch
            }
            val currentVision = sessionController.state.value.current.vision
            val resolvedName = imported.title.takeIf { it.isNotBlank() && it != "Custom LUT" } ?: cleanName
            sessionController.applyVision(
                currentVision.copy(
                    customLutId = lutId,
                    customLutName = resolvedName,
                    customLutStrength = if (currentVision.customLutId == null) {
                        HarmonixVisionAdjustments.DEFAULT_LUT_STRENGTH
                    } else {
                        currentVision.customLutStrength
                    },
                ),
            )
            persistIfNeeded()
            _messages.emit(EditorMessage.CubeLutImported(resolvedName))
        }
    }

    fun onClearCustomLut() {
        val currentVision = sessionController.state.value.current.vision
        if (currentVision.customLutId == null) return
        sessionController.applyVision(
            currentVision.copy(
                customLutId = null,
                customLutName = null,
            ),
        )
        persistIfNeeded()
    }

    suspend fun exportCubeLutString(): String = withContext(computeDispatcher) {
        val currentAdj = sessionController.state.value.current
        val workingColorSpace = (sourceState.value as? SourceLoadState.Ready)
            ?.sourceHandle
            ?.workingColorSpace
            ?: WorkingColorSpace.SRGB
        val title = (currentPhoto?.displayName?.substringBeforeLast('.') ?: "CraftExpress") + " Look"
        CubeLutExporter.exportToString(
            adjustments = currentAdj,
            title = title,
            size = com.craftexpress.app.editing.vision.CubeLut.DEFAULT_EXPORT_LUT_SIZE,
            workingColorSpace = workingColorSpace,
        )
    }

    fun onReportCubeExportResult(
        fileName: String,
        success: Boolean,
    ) {
        viewModelScope.launch {
            _messages.emit(
                if (success) {
                    EditorMessage.CubeLutExported(fileName)
                } else {
                    EditorMessage.CubeLutExportFailed
                },
            )
        }
    }

    fun onPreviewWatermark(watermark: WatermarkAdjustments) {
        sessionController.beginGesture()
        sessionController.previewWatermark(watermark)
    }

    fun onCommitWatermarkGesture() {
        sessionController.commitGesture()
        persistIfNeeded()
    }

    fun onApplyWatermark(watermark: WatermarkAdjustments) {
        sessionController.applyWatermark(watermark)
        refreshWatermarkLogoPreviewIfNeeded(watermark.logoPath)
        persistIfNeeded()
    }

    fun onImportWatermarkLogoResult(
        logoPath: String?,
        logoName: String?,
    ) {
        if (logoPath == null) {
            viewModelScope.launch { _messages.emit(EditorMessage.WatermarkLogoImportFailed) }
            return
        }
        val currentWm = sessionController.state.value.current.watermark
        val updated = currentWm.copy(
            mode = com.craftexpress.app.editing.watermark.WatermarkMode.LOGO,
            logoPath = logoPath,
            logoName = logoName ?: "Logo.png",
        )
        sessionController.applyWatermark(updated)
        refreshWatermarkLogoPreviewIfNeeded(logoPath)
        persistIfNeeded()
    }

    fun onResetWatermark() {
        watermarkLogoBitmapFlow.value = null
        if (sessionController.state.value.current.watermark.isDefault) return
        sessionController.resetWatermark()
        persistIfNeeded()
    }

    private fun refreshWatermarkLogoPreviewIfNeeded(logoPath: String?) {
        watermarkLogoJob?.cancel()
        if (logoPath.isNullOrBlank()) {
            watermarkLogoBitmapFlow.value = null
            return
        }
        watermarkLogoJob = viewModelScope.launch {
            watermarkLogoBitmapFlow.value = runCatching {
                WatermarkLogoCache.loadPreviewBitmap(logoPath)
            }.getOrNull()
        }
    }

    fun onOpenExportSheet() {
        val ready = sourceState.value as? SourceLoadState.Ready ?: return
        val (srcW, srcH) = effectiveSourceDimensions(ready.sourceHandle)
        val geometry = sessionController.state.value.current.geometry
        val (croppedW, croppedH) = GeometryMath.computeOutputDimensions(srcW, srcH, geometry)
        val effectiveW = croppedW.coerceAtLeast(1)
        val effectiveH = croppedH.coerceAtLeast(1)
        val sameSourceDims = lastExportSourceDimensions == (effectiveW to effectiveH)
        val defaultDynamicRange = if (!sameSourceDims &&
            ready.sourceHandle.dynamicRange == DynamicRangeType.ULTRA_HDR_GAINMAP &&
            hdrExportCapability.ultraHdrSupported
        ) {
            ExportDynamicRange.ULTRA_HDR
        } else if (!sameSourceDims) {
            ExportDynamicRange.SDR_8BIT
        } else {
            lastExportSettings.dynamicRange
        }
        val settingsToUse = if (sameSourceDims) {
            lastExportSettings
        } else {
            lastExportSettings.copy(
                resolution = ExportResolution.Original,
                dynamicRange = defaultDynamicRange,
                format = if (defaultDynamicRange == ExportDynamicRange.ULTRA_HDR) {
                    ExportFormat.JPEG
                } else {
                    lastExportSettings.format
                },
            )
        }
        lastExportSourceDimensions = effectiveW to effectiveH
        lastExportSettings = settingsToUse
        val resolvedDims = ExportDimensionCalculator.resolveOutputDimensions(
            sourceWidth = effectiveW,
            sourceHeight = effectiveH,
            resolution = settingsToUse.resolution,
        )
        exportUiState.value = ExportUiState.Configuring(
            settings = settingsToUse,
            sourceWidth = effectiveW,
            sourceHeight = effectiveH,
            customWidthText = resolvedDims.first.toString(),
            customHeightText = resolvedDims.second.toString(),
            sourceColorSpace = ready.sourceHandle.sourceColorSpace,
            workingColorSpace = ready.sourceHandle.workingColorSpace,
            sourceDynamicRange = ready.sourceHandle.dynamicRange,
            ultraHdrSupported = hdrExportCapability.ultraHdrSupported,
            hdr10BitSupported = hdrExportCapability.hdr10BitHeicSupported,
        )
    }

    fun onDismissExportSheet() {
        if (exportUiState.value is ExportUiState.Exporting) return
        exportUiState.value = ExportUiState.Hidden
    }

    fun onUpdateExportFormat(format: ExportFormat) {
        updateConfiguring { state ->
            val nextDynamicRange = if (format == ExportFormat.DNG) {
                ExportDynamicRange.SDR_8BIT
            } else {
                state.settings.dynamicRange
            }
            state.copy(
                settings = state.settings.copy(
                    format = format,
                    dynamicRange = nextDynamicRange,
                ),
            )
        }
    }

    fun onUpdateExportDynamicRange(dynamicRange: ExportDynamicRange) {
        updateConfiguring { state ->
            if (state.settings.format == ExportFormat.DNG && dynamicRange != ExportDynamicRange.SDR_8BIT) {
                return@updateConfiguring state
            }
            val allowed = when (dynamicRange) {
                ExportDynamicRange.SDR_8BIT -> true
                ExportDynamicRange.ULTRA_HDR -> state.ultraHdrSupported
                ExportDynamicRange.HDR_10BIT -> state.hdr10BitSupported
            }
            if (!allowed) return@updateConfiguring state
            val nextFormat = if (dynamicRange == ExportDynamicRange.ULTRA_HDR) {
                ExportFormat.JPEG
            } else {
                state.settings.format
            }
            state.copy(
                settings = state.settings.copy(
                    dynamicRange = dynamicRange,
                    format = nextFormat,
                ),
            )
        }
    }

    fun onUpdateExportQuality(quality: Int) {
        updateConfiguring { state ->
            state.copy(
                settings = state.settings.copy(
                    quality = quality.coerceIn(ExportSettings.MIN_QUALITY, ExportSettings.MAX_QUALITY),
                ),
            )
        }
    }

    fun onSelectOriginalResolution() {
        updateConfiguring { state ->
            state.copy(
                settings = state.settings.copy(resolution = ExportResolution.Original),
                customWidthText = state.sourceWidth.toString(),
                customHeightText = state.sourceHeight.toString(),
            )
        }
    }

    fun onSelectLongEdgeResolution(longEdgePx: Int) {
        updateConfiguring { state ->
            val (w, h) = ExportDimensionCalculator.scaleForLongEdge(
                sourceWidth = state.sourceWidth,
                sourceHeight = state.sourceHeight,
                longEdgePx = longEdgePx,
            )
            state.copy(
                settings = state.settings.copy(resolution = ExportResolution.Custom(w, h)),
                customWidthText = w.toString(),
                customHeightText = h.toString(),
            )
        }
    }

    fun onSelectCustomResolutionMode() {
        updateConfiguring { state ->
            val currentDims = ExportDimensionCalculator.resolveOutputDimensions(
                sourceWidth = state.sourceWidth,
                sourceHeight = state.sourceHeight,
                resolution = state.settings.resolution,
            )
            state.copy(
                settings = state.settings.copy(
                    resolution = ExportResolution.Custom(currentDims.first, currentDims.second),
                ),
                customWidthText = currentDims.first.toString(),
                customHeightText = currentDims.second.toString(),
            )
        }
    }

    fun onUpdateCustomWidth(widthText: String) {
        val digitsOnly = widthText.filter { it.isDigit() }.take(5)
        updateConfiguring { state ->
            val parsedW = digitsOnly.toIntOrNull()
            if (parsedW != null && parsedW > 0) {
                val clampedW = parsedW.coerceIn(
                    ExportDimensionCalculator.MIN_DIMENSION_PX,
                    ExportDimensionCalculator.MAX_DIMENSION_PX,
                )
                val lockedH = ExportDimensionCalculator.heightForWidth(
                    sourceWidth = state.sourceWidth,
                    sourceHeight = state.sourceHeight,
                    targetWidth = clampedW,
                )
                state.copy(
                    settings = state.settings.copy(
                        resolution = ExportResolution.Custom(clampedW, lockedH),
                    ),
                    customWidthText = digitsOnly,
                    customHeightText = lockedH.toString(),
                )
            } else {
                state.copy(customWidthText = digitsOnly)
            }
        }
    }

    fun onUpdateCustomHeight(heightText: String) {
        val digitsOnly = heightText.filter { it.isDigit() }.take(5)
        updateConfiguring { state ->
            val parsedH = digitsOnly.toIntOrNull()
            if (parsedH != null && parsedH > 0) {
                val clampedH = parsedH.coerceIn(
                    ExportDimensionCalculator.MIN_DIMENSION_PX,
                    ExportDimensionCalculator.MAX_DIMENSION_PX,
                )
                val lockedW = ExportDimensionCalculator.widthForHeight(
                    sourceWidth = state.sourceWidth,
                    sourceHeight = state.sourceHeight,
                    targetHeight = clampedH,
                )
                state.copy(
                    settings = state.settings.copy(
                        resolution = ExportResolution.Custom(lockedW, clampedH),
                    ),
                    customWidthText = lockedW.toString(),
                    customHeightText = digitsOnly,
                )
            } else {
                state.copy(customHeightText = digitsOnly)
            }
        }
    }

    fun onUpdateExportColorSpace(colorSpace: ExportColorSpace) {
        updateConfiguring { state ->
            state.copy(settings = state.settings.copy(colorSpace = colorSpace))
        }
    }

    fun onUpdateIncludeMetadata(include: Boolean) {
        updateConfiguring { state ->
            state.copy(
                settings = state.settings.copy(
                    includeMetadata = include,
                    includeLocationMetadata = if (include) state.settings.includeLocationMetadata else false,
                ),
            )
        }
    }

    fun onUpdateIncludeLocation(include: Boolean) {
        updateConfiguring { state ->
            state.copy(
                settings = state.settings.copy(
                    includeLocationMetadata = state.settings.includeMetadata && include,
                ),
            )
        }
    }

    fun onStartExport() {
        val photo = currentPhoto ?: return
        val configuring = exportUiState.value as? ExportUiState.Configuring
        val baseSettings = configuring?.settings ?: lastExportSettings
        val settings = baseSettings.copy(
            createExternalResultUri = isExternalEdit,
        ).validated()
        lastExportSettings = settings
        val adjustments = sessionController.state.value.current

        exportJob?.cancel()
        exportJob = viewModelScope.launch {
            if (isAutoSaveDraftsEnabled() && sessionController.state.value.hasUnsavedChanges) {
                saveMutex.withLock {
                    if (isAutoSaveDraftsEnabled() && sessionController.state.value.hasUnsavedChanges) {
                        runCatching {
                            withContext(NonCancellable) {
                                sessionController.saveSession()
                            }
                        }
                    }
                }
            }

            exportUiState.value = ExportUiState.Exporting(
                ExportProgress(stage = ExportStage.DECODING, fraction = 0f),
            )

            try {
                when (
                    val outcome = exportPipeline.export(
                        sourceUri = photo.uri,
                        sourceDisplayName = photo.displayName,
                        adjustments = adjustments,
                        settings = settings,
                        onProgress = { progress ->
                            exportUiState.value = ExportUiState.Exporting(progress)
                        },
                    )
                ) {
                    is ExportOutcome.Success -> {
                        runCatching {
                            withContext(NonCancellable) {
                                val exportedMime = if (outcome.result.dynamicRange == ExportDynamicRange.HDR_10BIT) {
                                    "image/heic"
                                } else {
                                    outcome.result.format.mimeType
                                }
                                val exportedRange = when (outcome.result.dynamicRange) {
                                    ExportDynamicRange.ULTRA_HDR -> DynamicRangeType.ULTRA_HDR_GAINMAP
                                    ExportDynamicRange.HDR_10BIT -> DynamicRangeType.HDR_10BIT
                                    ExportDynamicRange.SDR_8BIT -> DynamicRangeType.SDR_8BIT
                                }
                                photoLibraryRepository.registerExportedPhoto(
                                    uriString = outcome.result.exportedUri,
                                    displayName = outcome.result.displayName,
                                    mimeType = exportedMime,
                                    width = outcome.result.width,
                                    height = outcome.result.height,
                                    sizeBytes = outcome.result.sizeBytes,
                                    dateTakenEpochMs = outcome.result.dateTakenEpochMs,
                                    sourcePhotoId = photo.id,
                                    dynamicRange = exportedRange,
                                )
                            }
                        }
                        exportUiState.value = ExportUiState.Completed(outcome.result)
                    }
                    is ExportOutcome.Failure -> {
                        exportUiState.value = ExportUiState.Failed(outcome.error)
                    }
                    ExportOutcome.Cancelled -> {
                        exportUiState.value = ExportUiState.Hidden
                        _messages.emit(EditorMessage.ExportCancelled)
                    }
                }
            } catch (_: CancellationException) {
                exportUiState.value = ExportUiState.Hidden
                _messages.emit(EditorMessage.ExportCancelled)
            }
        }
    }

    fun onCancelExport() {
        exportJob?.cancel()
        exportJob = null
        exportUiState.value = ExportUiState.Hidden
        viewModelScope.launch {
            _messages.emit(EditorMessage.ExportCancelled)
        }
    }

    fun createGpuRenderEffect(
        adjustments: EditAdjustments,
        renderWidthPx: Int = 0,
        renderHeightPx: Int = 0,
    ): RenderEffect? {
        val ready = sourceState.value as? SourceLoadState.Ready ?: return null
        if (ready.activeBackend != RenderBackend.GPU_AGSL) return null
        return editingPipeline.createGpuPreviewEffect(
            adjustments = adjustments,
            workingColorSpace = ready.sourceHandle.workingColorSpace,
            renderWidthPx = renderWidthPx,
            renderHeightPx = renderHeightPx,
        )
    }

    override fun onCleared() {
        exportJob?.cancel()
        releaseResources()
    }

    private fun updateConfiguring(transform: (ExportUiState.Configuring) -> ExportUiState.Configuring) {
        val current = exportUiState.value as? ExportUiState.Configuring ?: return
        val updated = transform(current)
        lastExportSettings = updated.settings
        exportUiState.value = updated
    }

    private fun loadEditor() {
        viewModelScope.launch {
            releaseResources()
            sourceState.value = SourceLoadState.Loading

            var photo = photoLibraryRepository.photos.value.firstOrNull { it.id == photoId }
            if (photo == null) {
                runCatching { photoLibraryRepository.loadLibrary() }
                photo = photoLibraryRepository.photos.value.firstOrNull { it.id == photoId }
            }
            if (photo == null) {
                val restoredUri = savedStateHandle.get<String>(KEY_PHOTO_URI)?.takeIf { it.isNotBlank() }
                if (restoredUri != null) {
                    photo = LibraryPhoto(
                        id = photoId,
                        uri = restoredUri,
                        displayName = savedStateHandle.get<String>(KEY_PHOTO_NAME) ?: FALLBACK_PHOTO_NAME,
                        mimeType = null,
                        width = null,
                        height = null,
                        sizeBytes = null,
                        dateTakenEpochMs = null,
                        dateAddedEpochMs = 0L,
                    )
                }
            }
            if (photo == null) {
                sourceState.value = SourceLoadState.Error(ImageProcessingError.SOURCE_UNREADABLE)
                return@launch
            }
            currentPhoto = photo
            savedStateHandle[KEY_PHOTO_ID] = photo.id
            savedStateHandle[KEY_PHOTO_URI] = photo.uri
            savedStateHandle[KEY_PHOTO_NAME] = photo.displayName
            detectedLensProfile.value = null
            viewModelScope.launch {
                val details = runCatching { photoLibraryRepository.readPhotoDetails(photo) }.getOrNull()
                detectedLensProfile.value = OpticsProfileEstimator.estimate(details)
                exifFrameCaptionFlow.value = ExifFrameFormatter.format(details)
            }
            viewModelScope.launch {
                runCatching { presetRepository.loadAllPresets() }
                refreshPresetThumbnailsIfVisible()
            }

            runCatching {
                sessionController.loadSession(photoId)
            }

            val loadResult = try {
                editingPipeline.loadEditorSource(photo.uri, previewMaxEdgePx)
            } catch (e: SecurityException) {
                _messages.tryEmit(EditorMessage.PhotoAccessExpired)
                EditorSourceResult.Failure(ImageProcessingError.SOURCE_UNREADABLE, e.message)
            } catch (e: FileNotFoundException) {
                _messages.tryEmit(EditorMessage.PhotoAccessExpired)
                EditorSourceResult.Failure(ImageProcessingError.SOURCE_UNREADABLE, e.message)
            }

            when (loadResult) {
                is EditorSourceResult.Failure -> {
                    sourceState.value = SourceLoadState.Error(loadResult.error)
                }
                is EditorSourceResult.Success -> {
                    val decoded = loadResult.source
                    workingSource = decoded
                    renderLoopsPaused = false
                    val backend = resolveBackend(decoded.workingColorSpace)

                    sourceState.value = SourceLoadState.Ready(
                        photoName = photo.displayName,
                        sourceHandle = decoded,
                        activeBackend = backend,
                    )
                    refreshPresetThumbnailsIfVisible()

                    val currentSessionAdj = sessionController.state.value.current
                    refreshWatermarkLogoPreviewIfNeeded(currentSessionAdj.watermark.logoPath)
                    if (currentSessionAdj.hasFaceReshapeChanges ||
                        (currentSessionAdj.hasMaskingChanges &&
                            currentSessionAdj.masking.sourceMode == MaskSourceMode.FACE_SKIN)
                    ) {
                        requestFacesDetectedIfNeeded()
                    }
                    if (currentSessionAdj.hasMaskingChanges) {
                        requestSubjectMaskIfNeeded(currentSessionAdj.masking)
                    }
                    if (currentSessionAdj.hasLensBlurChanges) {
                        requestDepthMapIfNeeded()
                    }

                    if (backend == RenderBackend.CPU_FLOAT) {
                        startCpuRenderLoop(decoded, backend)
                    } else {
                        startRetouchRenderLoop(decoded)
                        startVisionCpuRenderLoop(decoded, backend)
                    }
                    startPerspectiveRenderLoop(decoded)
                    startHistogramLoop(decoded, backend)
                }
            }
        }
    }

    fun onHostStarted() {
        val ready = sourceState.value as? SourceLoadState.Ready ?: return
        val sourceBitmap = ready.sourceHandle.bitmap
        if (sourceBitmap == null || sourceBitmap.isRecycled) {
            loadEditor()
            return
        }
        val resolvedBackend = resolveBackend(ready.sourceHandle.workingColorSpace)
        val backendChanged = resolvedBackend != ready.activeBackend
        if (backendChanged) {
            sourceState.value = ready.copy(activeBackend = resolvedBackend)
            cpuRenderJob?.cancel()
            cpuRenderJob = null
            retouchRenderJob?.cancel()
            retouchRenderJob = null
            cpuPreviewFrame.value = null
            retouchedPreviewFrame.value = null
        }
        if (renderLoopsPaused || backendChanged) {
            renderLoopsPaused = false
            if (resolvedBackend == RenderBackend.CPU_FLOAT) {
                startCpuRenderLoop(ready.sourceHandle, resolvedBackend)
            } else {
                startRetouchRenderLoop(ready.sourceHandle)
                startVisionCpuRenderLoop(ready.sourceHandle, resolvedBackend)
            }
            startPerspectiveRenderLoop(ready.sourceHandle)
            startHistogramLoop(ready.sourceHandle, resolvedBackend)
            refreshPresetThumbnailsIfVisible()
        }
    }

    fun onHostStopped() {
        if (sourceState.value !is SourceLoadState.Ready) return
        renderLoopsPaused = true
        cpuRenderJob?.cancel()
        cpuRenderJob = null
        retouchRenderJob?.cancel()
        retouchRenderJob = null
        perspectiveRenderJob?.cancel()
        perspectiveRenderJob = null
        histogramJob?.cancel()
        histogramJob = null
        maskComputeJob?.cancel()
        maskComputeJob = null
        faceDetectJob?.cancel()
        faceDetectJob = null
        depthEstimateJob?.cancel()
        depthEstimateJob = null
        autoEnhanceJob?.cancel()
        autoEnhanceJob = null
        referenceMatchJob?.cancel()
        referenceMatchJob = null
        thumbnailJob?.cancel()
        thumbnailJob = null

        isRenderingCpu.value = false
        isComputingMask.value = false
        isDetectingFacesFlow.value = false
        isEstimatingDepthFlow.value = false
        isAnalyzingAutoEnhance.value = false
        isAnalyzingReferenceMatchFlow.value = false

        presetThumbnails.value = emptyMap()
        thumbnailGenerator.clear()
        renderSession?.trimIntermediateCaches()
        perspectivePreviewFrame.value = null
        clippingOverlayFrameFlow.value = null
        bufferPool.releaseBitmapPair(perspectiveBitmaps)
        perspectiveBitmaps = null
        bufferPool.releaseBitmapPair(clippingBitmaps)
        clippingBitmaps = null
        bufferPool.returnIntArray(cachedSampledSourcePixels)
        cachedSampledSourcePixels = null
        cachedSampledSourceKey = null
        subjectMaskEngine.release()
        interactiveObjectMaskEngine.releaseResources()
        faceLandmarkEngine.releaseResources()
        depthEstimationEngine.release()
    }

    private fun resolveBackend(workingColorSpace: WorkingColorSpace): RenderBackend {
        if (editingPipeline.preferredPreviewBackend() != RenderBackend.GPU_AGSL) {
            return RenderBackend.CPU_FLOAT
        }
        val probe = editingPipeline.createGpuPreviewEffect(
            adjustments = EditAdjustments(exposure = 0.05f),
            workingColorSpace = workingColorSpace,
        )
        return if (probe != null) RenderBackend.GPU_AGSL else RenderBackend.CPU_FLOAT
    }

    private fun startCpuRenderLoop(
        decoded: WorkingSourceHandle,
        backend: RenderBackend,
    ) {
        val session = renderSession ?: editingPipeline.createRenderSession(decoded).also {
            renderSession = it
        }

        cpuRenderJob?.cancel()
        cpuRenderJob = viewModelScope.launch {
            combine(
                sessionController.state
                    .map { state ->
                        if (state.current.effects.hasFinishingEffects) {
                            state.current.withoutOverlays()
                        } else {
                            state.current.tonalAndColorOnly()
                        }
                    }
                    .distinctUntilChanged(),
                refinedSubjectMaskFlow,
                detectedFacesFlow,
                depthMapFlow,
                sessionController.isGestureActive,
            ) { adjustments, mask, faces, depthMap, isInteracting ->
                CpuRenderInput(adjustments, mask, faces, depthMap, isInteracting)
            }
                .collectLatest { (adjustments, mask, faces, depthMap, isInteracting) ->
                    val generation = cpuRenderGeneration.incrementAndGet()
                    val needsLensBlur = adjustments.hasLensBlurChanges && depthMap != null
                    if (!adjustments.hasTonalOrColorChanges &&
                        !adjustments.hasRetouchChanges &&
                        !adjustments.hasFaceReshapeChanges &&
                        !adjustments.hasMaskingChanges &&
                        !needsLensBlur
                    ) {
                        cpuPreviewFrame.value = null
                        isRenderingCpu.value = false
                    } else {
                        val useDraft = isInteracting && shouldUseInteractiveDraft(adjustments, backend)
                        isRenderingCpu.value = true
                        try {
                            val rendered = session.render(
                                adjustments = adjustments,
                                subjectMask = mask,
                                detectedFaces = faces,
                                depthMap = depthMap,
                                interactiveDraft = useDraft,
                            )
                            if (rendered != null && generation == cpuRenderGeneration.get()) {
                                previewRevision += 1L
                                cpuPreviewFrame.value = PreviewFrame(
                                    bitmap = rendered,
                                    revision = previewRevision,
                                )
                            }
                        } finally {
                            if (generation == cpuRenderGeneration.get()) {
                                isRenderingCpu.value = false
                            }
                        }
                    }
                }
        }
    }

    private fun startRetouchRenderLoop(decoded: WorkingSourceHandle) {
        val baseBitmap = decoded.bitmap ?: return
        val workingColorSpace = decoded.workingColorSpace
        retouchRenderJob?.cancel()
        retouchRenderJob = viewModelScope.launch {
            combine(
                sessionController.state
                    .map {
                        LocalStateKey(
                            retouch = it.current.retouch,
                            faceReshape = it.current.faceReshape,
                            masking = it.current.masking,
                            hasVision = it.current.hasVisionChanges,
                            hasLensBlur = it.current.hasLensBlurChanges,
                        )
                    }
                    .distinctUntilChanged(),
                refinedSubjectMaskFlow,
                detectedFacesFlow,
            ) { localKey, mask, faces ->
                LocalRenderInput(
                    retouch = localKey.retouch,
                    faceReshape = localKey.faceReshape,
                    masking = localKey.masking,
                    hasVision = localKey.hasVision,
                    hasLensBlur = localKey.hasLensBlur,
                    mask = mask,
                    faces = faces,
                )
            }
                .collectLatest { input ->
                    val needsMaskLayer = input.masking.hasActiveEffect && input.mask != null
                    val needsFaceLayer = input.faceReshape.hasActiveWarp && input.faces.isNotEmpty()
                    if (input.hasVision ||
                        input.hasLensBlur ||
                        (input.retouch.isDefault && !needsFaceLayer && !needsMaskLayer)
                    ) {
                        retouchedPreviewFrame.value = null
                    } else {
                        isRenderingCpu.value = true
                        try {
                            val rendered = withContext(computeDispatcher) {
                                MaskingBitmapTransformer.transformLocalLayers(
                                    source = baseBitmap,
                                    retouch = input.retouch,
                                    masking = input.masking,
                                    subjectMask = input.mask,
                                    workingColorSpace = workingColorSpace,
                                    faceReshape = input.faceReshape,
                                    detectedFaces = input.faces,
                                )
                            }
                            retouchRevision += 1L
                            retouchedPreviewFrame.value = PreviewFrame(
                                bitmap = rendered,
                                revision = retouchRevision,
                            )
                        } finally {
                            isRenderingCpu.value = false
                        }
                    }
                }
        }
    }

    private fun startVisionCpuRenderLoop(
        decoded: WorkingSourceHandle,
        backend: RenderBackend,
    ) {
        cpuRenderJob?.cancel()
        cpuRenderJob = viewModelScope.launch {
            combine(
                sessionController.state
                    .map { state ->
                        if (state.current.effects.hasFinishingEffects) {
                            state.current.withoutOverlays()
                        } else {
                            state.current.tonalAndColorOnly()
                        }
                    }
                    .distinctUntilChanged(),
                refinedSubjectMaskFlow,
                detectedFacesFlow,
                depthMapFlow,
                sessionController.isGestureActive,
            ) { adjustments, mask, faces, depthMap, isInteracting ->
                CpuRenderInput(adjustments, mask, faces, depthMap, isInteracting)
            }
                .collectLatest { (adjustments, mask, faces, depthMap, isInteracting) ->
                    val generation = cpuRenderGeneration.incrementAndGet()
                    val needsLensBlur = adjustments.hasLensBlurChanges && depthMap != null
                    if (!adjustments.hasVisionChanges && !needsLensBlur) {
                        cpuPreviewFrame.value = null
                        isRenderingCpu.value = false
                    } else {
                        val useDraft = isInteracting && shouldUseInteractiveDraft(adjustments, backend)
                        val session = renderSession ?: editingPipeline.createRenderSession(decoded).also {
                            renderSession = it
                        }
                        isRenderingCpu.value = true
                        try {
                            val rendered = session.render(
                                adjustments = adjustments,
                                subjectMask = mask,
                                detectedFaces = faces,
                                depthMap = depthMap,
                                interactiveDraft = useDraft,
                            )
                            if (rendered != null && generation == cpuRenderGeneration.get()) {
                                previewRevision += 1L
                                cpuPreviewFrame.value = PreviewFrame(
                                    bitmap = rendered,
                                    revision = previewRevision,
                                )
                            }
                        } finally {
                            if (generation == cpuRenderGeneration.get()) {
                                isRenderingCpu.value = false
                            }
                        }
                    }
                }
        }
    }

    private fun startPerspectiveRenderLoop(decoded: WorkingSourceHandle) {
        val workingColorSpace = decoded.workingColorSpace
        perspectiveRenderJob?.cancel()
        perspectiveRenderJob = viewModelScope.launch {
            combine(
                sessionController.state
                    .map { state ->
                        val g = state.current.geometry.validated()
                        PerspectiveStateKey(
                            hasPerspective = g.hasPerspective,
                            verticalPerspective = g.verticalPerspective,
                            horizontalPerspective = g.horizontalPerspective,
                            quarterTurns = g.normalizedQuarterTurns,
                            flipHorizontal = g.flipHorizontal,
                            flipVertical = g.flipVertical,
                        )
                    }
                    .distinctUntilChanged(),
                cpuPreviewFrame,
                retouchedPreviewFrame,
                combine(isHoldComparing, isToggleComparing) { hold, toggle -> hold || toggle },
            ) { key, cpuFrame, retouchedFrame, comparing ->
                PerspectiveRenderInput(key, cpuFrame, retouchedFrame, comparing)
            }
                .collectLatest { (key, cpuFrame, retouchedFrame, comparing) ->
                    val baseBitmap = cpuFrame?.bitmap ?: retouchedFrame?.bitmap ?: decoded.bitmap
                    if (!key.hasPerspective || comparing || baseBitmap == null || baseBitmap.isRecycled) {
                        perspectivePreviewFrame.value = null
                        return@collectLatest
                    }
                    val rendered = withContext(computeDispatcher) {
                        val existingPair = perspectiveBitmaps
                        val pair = if (
                            existingPair != null &&
                            existingPair.width == baseBitmap.width &&
                            existingPair.height == baseBitmap.height &&
                            existingPair.workingColorSpace == workingColorSpace
                        ) {
                            existingPair
                        } else {
                            bufferPool.releaseBitmapPair(existingPair)
                            bufferPool.acquireBitmapPair(
                                width = baseBitmap.width,
                                height = baseBitmap.height,
                                workingColorSpace = workingColorSpace,
                            ).also { perspectiveBitmaps = it }
                        }
                        GeometryBitmapTransformer.renderPerspectiveToPooledBitmap(
                            source = baseBitmap,
                            geometry = GeometryAdjustments(
                                rotationQuarterTurns = key.quarterTurns,
                                flipHorizontal = key.flipHorizontal,
                                flipVertical = key.flipVertical,
                                verticalPerspective = key.verticalPerspective,
                                horizontalPerspective = key.horizontalPerspective,
                            ),
                            targetPair = pair,
                        )
                    }
                    perspectiveRevision += 1L
                    perspectivePreviewFrame.value = PreviewFrame(
                        bitmap = rendered,
                        revision = perspectiveRevision,
                    )
                }
        }
    }

    private fun startHistogramLoop(
        decoded: WorkingSourceHandle,
        backend: RenderBackend,
    ) {
        val workingColorSpace = decoded.workingColorSpace
        histogramJob?.cancel()
        histogramJob = viewModelScope.launch {
            showHistogramFlow.collectLatest { enabled ->
                if (!enabled) {
                    histogramDataFlow.value = null
                    clippingOverlayFrameFlow.value = null
                    return@collectLatest
                }
                combine(
                    sessionController.state
                        .map { it.current.tonalAndColorOnly() }
                        .distinctUntilChanged(),
                    cpuPreviewFrame,
                    retouchedPreviewFrame,
                    sessionController.isGestureActive,
                    combine(showShadowClippingFlow, showHighlightClippingFlow) { s, h -> s to h },
                ) { adjustments, cpuFrame, retouchedFrame, isInteracting, (showShadow, showHighlight) ->
                    HistogramRenderInput(
                        adjustments = adjustments,
                        cpuFrame = cpuFrame,
                        retouchedFrame = retouchedFrame,
                        isInteracting = isInteracting,
                        showShadowClipping = showShadow,
                        showHighlightClipping = showHighlight,
                    )
                }.collectLatest { input ->
                    val srcBitmap = input.cpuFrame?.bitmap
                        ?: input.retouchedFrame?.bitmap
                        ?: decoded.bitmap
                    if (srcBitmap == null || srcBitmap.isRecycled) {
                        histogramDataFlow.value = null
                        clippingOverlayFrameFlow.value = null
                        return@collectLatest
                    }

                    val (sampleW, sampleH) = SoftMaskBuffer.computeBoundedDimensions(
                        srcBitmap.width,
                        srcBitmap.height,
                        maxEdge = HISTOGRAM_SAMPLE_MAX_EDGE,
                    )
                    val sampleCount = sampleW * sampleH
                    val applyGpuFallbackTonal = backend == RenderBackend.GPU_AGSL &&
                        input.cpuFrame == null &&
                        input.adjustments.hasTonalOrColorChanges &&
                        !input.adjustments.hasVisionChanges &&
                        !input.adjustments.hasLensBlurChanges
                    val stride = if (input.isInteracting) {
                        HISTOGRAM_SCRUB_STRIDE
                    } else {
                        HISTOGRAM_SETTLE_STRIDE
                    }

                    if (srcBitmap.isRecycled || srcBitmap.width <= 0 || srcBitmap.height <= 0) {
                        return@collectLatest
                    }
                    val result = withContext(computeDispatcher) {
                        if (srcBitmap.isRecycled) return@withContext null
                        val samplePixels = bufferPool.borrowIntArray(sampleCount)
                        var processedPixels: IntArray? = null
                        var clipPixels: IntArray? = null
                        var rowScratch: IntArray? = null
                        try {
                            if (input.cpuFrame != null || input.retouchedFrame != null || !applyGpuFallbackTonal) {
                                rowScratch = bufferPool.borrowIntArray(srcBitmap.width)
                                downsampleBitmapIntoBuffer(
                                    bitmap = srcBitmap,
                                    dstWidth = sampleW,
                                    dstHeight = sampleH,
                                    dstPixels = samplePixels,
                                    rowScratch = rowScratch,
                                )
                            } else {
                                val baseSample = ensureSampledSourcePixels(
                                    handle = decoded,
                                    bitmap = srcBitmap,
                                    dstWidth = sampleW,
                                    dstHeight = sampleH,
                                ) ?: return@withContext null
                                System.arraycopy(baseSample, 0, samplePixels, 0, sampleCount)
                            }

                            val analyzedPixels = if (applyGpuFallbackTonal) {
                                val dst = bufferPool.borrowIntArray(sampleCount).also { processedPixels = it }
                                CpuPixelEditProcessor.processArgbBufferParallel(
                                    source = samplePixels,
                                    destination = dst,
                                    width = sampleW,
                                    height = sampleH,
                                    adjustments = input.adjustments,
                                    dispatcher = computeDispatcher,
                                    workingColorSpace = workingColorSpace,
                                )
                                dst
                            } else {
                                samplePixels
                            }

                            histogramRevision += 1L
                            val hist = histogramAnalyzer.analyzeArgbPixels(
                                pixels = analyzedPixels,
                                width = sampleW,
                                height = sampleH,
                                stride = stride,
                                revision = histogramRevision,
                            )

                            val clipBitmap = if (input.showShadowClipping || input.showHighlightClipping) {
                                val maskBuf = bufferPool.borrowIntArray(sampleCount).also { clipPixels = it }
                                HistogramAnalyzer.fillClippingOverlayPixels(
                                    srcPixels = analyzedPixels,
                                    dstMaskPixels = maskBuf,
                                    count = sampleCount,
                                    showShadowClipping = input.showShadowClipping,
                                    showHighlightClipping = input.showHighlightClipping,
                                )
                                val existingClipPair = clippingBitmaps
                                val clipPair = if (
                                    existingClipPair != null &&
                                    existingClipPair.width == sampleW &&
                                    existingClipPair.height == sampleH &&
                                    existingClipPair.workingColorSpace == workingColorSpace
                                ) {
                                    existingClipPair
                                } else {
                                    bufferPool.releaseBitmapPair(existingClipPair)
                                    bufferPool.acquireBitmapPair(
                                        width = sampleW,
                                        height = sampleH,
                                        workingColorSpace = workingColorSpace,
                                    ).also { clippingBitmaps = it }
                                }
                                val target = clipPair.nextWriteTarget()
                                AndroidColorSpaceBridge.writeNativeArgbPixels(target, maskBuf)
                                target
                            } else {
                                null
                            }

                            hist to clipBitmap
                        } finally {
                            bufferPool.returnIntArray(rowScratch)
                            bufferPool.returnIntArray(samplePixels)
                            bufferPool.returnIntArray(processedPixels)
                            bufferPool.returnIntArray(clipPixels)
                        }
                    }

                    if (result != null) {
                        histogramDataFlow.value = result.first
                        val clipBmp = result.second
                        clippingOverlayFrameFlow.value = if (clipBmp != null) {
                            clippingRevision += 1L
                            PreviewFrame(bitmap = clipBmp, revision = clippingRevision)
                        } else {
                            null
                        }
                    }
                }
            }
        }
    }

    private fun ensureSampledSourcePixels(
        handle: WorkingSourceHandle,
        bitmap: Bitmap,
        dstWidth: Int,
        dstHeight: Int,
    ): IntArray? {
        if (bitmap.isRecycled || bitmap.width <= 0 || bitmap.height <= 0) return null
        val needed = dstWidth * dstHeight
        val existing = cachedSampledSourcePixels
        if (cachedSampledSourceKey === handle &&
            cachedSampledWidth == dstWidth &&
            cachedSampledHeight == dstHeight &&
            existing != null &&
            existing.size >= needed
        ) {
            return existing
        }
        bufferPool.returnIntArray(existing)
        val newBuf = bufferPool.borrowIntArray(needed)
        val rowScratch = bufferPool.borrowIntArray(bitmap.width)
        try {
            downsampleBitmapIntoBuffer(bitmap, dstWidth, dstHeight, newBuf, rowScratch)
        } finally {
            bufferPool.returnIntArray(rowScratch)
        }
        cachedSampledSourceKey = handle
        cachedSampledSourcePixels = newBuf
        cachedSampledWidth = dstWidth
        cachedSampledHeight = dstHeight
        return newBuf
    }

    private fun downsampleBitmapIntoBuffer(
        bitmap: Bitmap,
        dstWidth: Int,
        dstHeight: Int,
        dstPixels: IntArray,
        rowScratch: IntArray,
    ) {
        if (bitmap.isRecycled || bitmap.width <= 0 || bitmap.height <= 0) return
        val srcW = bitmap.width
        val srcH = bitmap.height
        for (dy in 0 until dstHeight) {
            val sy = ((dy.toLong() * srcH) / dstHeight).toInt().coerceIn(0, srcH - 1)
            bitmap.getPixels(rowScratch, 0, srcW, 0, sy, srcW, 1)
            val dstRowOffset = dy * dstWidth
            for (dx in 0 until dstWidth) {
                val sx = ((dx.toLong() * srcW) / dstWidth).toInt().coerceIn(0, srcW - 1)
                dstPixels[dstRowOffset + dx] = rowScratch[sx]
            }
        }
    }

    private fun shouldUseInteractiveDraft(
        adjustments: EditAdjustments,
        backend: RenderBackend,
    ): Boolean = backend == RenderBackend.CPU_FLOAT ||
        adjustments.hasLensBlurChanges ||
        adjustments.vision.hasHalation ||
        adjustments.hasDetailChanges ||
        adjustments.effects.hasPresenceChanges ||
        adjustments.effects.hasGlow ||
        adjustments.hasFaceReshapeChanges ||
        adjustments.hasRetouchChanges ||
        adjustments.hasMaskingChanges

    private fun requestDepthMapIfNeeded() {
        val ready = sourceState.value as? SourceLoadState.Ready
        if (ready?.sourceHandle?.bitmap == null) return
        if (depthLoaded) return
        depthEstimateJob?.cancel()
        depthEstimateJob = viewModelScope.launch {
            ensureDepthMapEstimatedLocked()
        }
    }

    private suspend fun ensureDepthMapEstimatedLocked(): DepthMapBuffer? = depthMutex.withLock {
        if (depthLoaded) return depthMapFlow.value
        val ready = sourceState.value as? SourceLoadState.Ready ?: return null
        val baseBitmap = ready.sourceHandle.bitmap ?: return null
        if (baseBitmap.isRecycled) return null
        isEstimatingDepthFlow.value = true
        try {
            val result = withContext(computeDispatcher) {
                depthEstimationEngine.estimateDepth(baseBitmap)
            }
            depthLoaded = true
            depthMapFlow.value = result.depthMap
            depthBackendLabelFlow.value = result.backendLabel
            if (showDepthMapOverlayFlow.value) {
                updateDepthOverlayBitmap(result.depthMap, sessionController.state.value.current.lensBlur)
            }
            result.depthMap
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            null
        } finally {
            isEstimatingDepthFlow.value = false
        }
    }

    private fun updateDepthOverlayBitmap(
        depthMap: DepthMapBuffer,
        lensBlur: LensBlurAdjustments,
    ) {
        val valid = lensBlur.validated()
        depthOverlayBitmapFlow.value = depthMap.toVisualizationBitmap(
            focalDepth = valid.focalDepth,
            focusRange = valid.focusRange,
        )
    }

    private fun requestFacesDetectedIfNeeded() {
        val ready = sourceState.value as? SourceLoadState.Ready
        if (ready?.sourceHandle?.bitmap == null) return
        if (facesLoaded) return
        faceDetectJob?.cancel()
        faceDetectJob = viewModelScope.launch {
            ensureFacesDetectedLocked()
        }
    }

    private suspend fun ensureFacesDetectedLocked(): List<DetectedFace> = faceMutex.withLock {
        if (facesLoaded) return detectedFacesFlow.value
        val ready = sourceState.value as? SourceLoadState.Ready ?: return emptyList()
        val baseBitmap = ready.sourceHandle.bitmap ?: return emptyList()
        isDetectingFacesFlow.value = true
        try {
            when (val res = faceLandmarkEngine.detectFaces(baseBitmap)) {
                is FaceDetectionResult.Success -> {
                    facesLoaded = true
                    detectedFacesFlow.value = res.faces
                    faceBackendLabelFlow.value = res.backendLabel
                    if (sessionController.state.value.current.masking.sourceMode == MaskSourceMode.FACE_SKIN) {
                        requestSubjectMaskIfNeeded()
                    }
                    res.faces
                }
                is FaceDetectionResult.Unavailable -> {
                    facesLoaded = true
                    detectedFacesFlow.value = emptyList()
                    faceBackendLabelFlow.value = null
                    emptyList()
                }
            }
        } finally {
            isDetectingFacesFlow.value = false
        }
    }

    private fun requestSubjectMaskIfNeeded(
        masking: MaskingAdjustments = sessionController.state.value.current.masking,
    ) {
        val ready = sourceState.value as? SourceLoadState.Ready
        if (ready?.sourceHandle?.bitmap == null) return
        maskComputeJob?.cancel()
        maskComputeJob = viewModelScope.launch {
            ensureSubjectMaskLocked(masking)
            if (showMaskOverlayFlow.value) {
                updateMaskOverlayBitmap()
            }
        }
    }

    private suspend fun ensureSubjectMaskLocked(
        masking: MaskingAdjustments = sessionController.state.value.current.masking,
    ): SoftMaskBuffer? = maskMutex.withLock {
        val ready = sourceState.value as? SourceLoadState.Ready ?: return null
        val baseBitmap = ready.sourceHandle.bitmap ?: return null
        val valid = masking.validated()
        val faceIdx = sessionController.state.value.current.faceReshape.faceIndex
        val key = MaskCompositionKey(
            sourceMode = valid.sourceMode,
            promptPoints = valid.promptPoints,
            refinementStrokes = valid.refinementStrokes,
            feather = valid.feather,
            selectedFaceIndex = if (valid.sourceMode == MaskSourceMode.FACE_SKIN) faceIdx else 0,
            faceCount = detectedFacesFlow.value.size,
        )
        if (cachedMaskCompositionKey == key && refinedSubjectMaskFlow.value != null) {
            return refinedSubjectMaskFlow.value
        }

        val showsSpinner = valid.sourceMode != MaskSourceMode.MANUAL_BRUSH
        if (showsSpinner) {
            isComputingMask.value = true
        }
        val composed = try {
            val existingFaces = detectedFacesFlow.value.takeIf { facesLoaded }
            withContext(computeDispatcher) {
                MaskCompositionEngine.composeMask(
                    previewBitmap = baseBitmap,
                    masking = valid,
                    subjectMaskEngine = subjectMaskEngine,
                    interactiveObjectMaskEngine = interactiveObjectMaskEngine,
                    faceLandmarkEngine = faceLandmarkEngine,
                    selectedFaceIndex = faceIdx,
                    cachedFaces = existingFaces,
                )
            }
        } finally {
            if (showsSpinner) {
                isComputingMask.value = false
            }
        }

        if (composed.detectedFaces.isNotEmpty() && !facesLoaded) {
            facesLoaded = true
            detectedFacesFlow.value = composed.detectedFaces
            faceBackendLabelFlow.value = composed.backendLabel
        }
        activeAcceleratorFlow.value = when (valid.sourceMode) {
            MaskSourceMode.AUTO_SUBJECT,
            MaskSourceMode.OBJECT_TAP,
            MaskSourceMode.FACE_SKIN -> composed.accelerator
            MaskSourceMode.MANUAL_BRUSH -> null
        }

        cachedMaskCompositionKey = key
        refinedSubjectMaskFlow.value = composed.mask
        return composed.mask
    }

    private fun updateMaskOverlayBitmap() {
        val mask = refinedSubjectMaskFlow.value ?: return
        val target = sessionController.state.value.current.masking.target
        maskOverlayBitmapFlow.value = mask.toRubylithOverlayBitmap(target)
    }

    private fun isAutoSaveDraftsEnabled(): Boolean =
        themeSettingsRepository?.settings?.value?.autoSaveDraftsEnabled ?: true

    private fun persistIfNeeded() {
        if (!isAutoSaveDraftsEnabled()) return
        if (!sessionController.state.value.hasUnsavedChanges) return
        viewModelScope.launch {
            var savedAdjustments: EditAdjustments? = null
            saveMutex.withLock {
                if (!sessionController.state.value.hasUnsavedChanges) return@withLock
                val snapshotToSave = sessionController.state.value.current
                val savedOk = runCatching {
                    withContext(NonCancellable) {
                        sessionController.saveSession()
                    }
                }.isSuccess
                if (!savedOk) {
                    _messages.emit(EditorMessage.SaveFailed)
                } else {
                    savedAdjustments = snapshotToSave
                }
            }
            val committed = savedAdjustments ?: return@launch
            scheduleDraftThumbnailSync(committed)
        }
    }

    private fun scheduleDraftThumbnailSync(adjustments: EditAdjustments) {
        val targetPhotoId = photoId
        val ready = sourceState.value as? SourceLoadState.Ready
        val srcBitmap = ready?.sourceHandle?.bitmap?.takeIf { !it.isRecycled }
        val workingSpace = ready?.sourceHandle?.workingColorSpace ?: WorkingColorSpace.SRGB
        val masks = refinedSubjectMaskFlow.value
        val faces = detectedFacesFlow.value
        val depthMap = depthMapFlow.value
        val scope = backgroundScope ?: viewModelScope

        if (adjustments.isDefault) {
            scope.launch(computeDispatcher) {
                runCatching { draftThumbnailStore.deleteThumbnail(targetPhotoId) }
            }
            return
        }

        if (srcBitmap == null) return
        val (thumbW, thumbH) = SoftMaskBuffer.computeBoundedDimensions(
            srcBitmap.width,
            srcBitmap.height,
            maxEdge = LocalDraftThumbnailStore.THUMBNAIL_MAX_EDGE_PX,
        )
        val thumbCount = thumbW * thumbH
        val basePixels = IntArray(thumbCount)
        val rowScratch = IntArray(srcBitmap.width)
        downsampleBitmapIntoBuffer(srcBitmap, thumbW, thumbH, basePixels, rowScratch)

        scope.launch(computeDispatcher) {
            runCatching {
                val recipeHash = DraftRecipeHasher.computeHash(adjustments)
                val destPixels = if (adjustments.tonalAndColorOnly().hasTonalOrColorChanges ||
                    adjustments.hasRetouchChanges ||
                    adjustments.hasMaskingChanges ||
                    adjustments.hasFaceReshapeChanges ||
                    adjustments.hasOpticsChanges
                ) {
                    IntArray(thumbCount).also { dst ->
                        CpuPixelEditProcessor.processArgbBufferParallel(
                            source = basePixels,
                            destination = dst,
                            width = thumbW,
                            height = thumbH,
                            adjustments = adjustments.withoutOverlays().resetGeometry(),
                            dispatcher = computeDispatcher,
                            workingColorSpace = workingSpace,
                            subjectMask = masks,
                            detectedFaces = faces,
                            depthMap = depthMap,
                        )
                    }
                } else {
                    basePixels
                }

                var thumbBitmap = AndroidColorSpaceBridge.createTaggedBitmap(thumbW, thumbH, workingSpace)
                AndroidColorSpaceBridge.writeNativeArgbPixels(thumbBitmap, destPixels)

                if (adjustments.hasGeometryChanges) {
                    val (outW, outH) = GeometryMath.computeOutputDimensions(thumbW, thumbH, adjustments.geometry)
                    val (boundedOutW, boundedOutH) = SoftMaskBuffer.computeBoundedDimensions(
                        outW,
                        outH,
                        maxEdge = LocalDraftThumbnailStore.THUMBNAIL_MAX_EDGE_PX,
                    )
                    val geoBitmap = GeometryBitmapTransformer.transformBitmap(
                        source = thumbBitmap,
                        fullSourceWidth = thumbW,
                        fullSourceHeight = thumbH,
                        geometry = adjustments.geometry,
                        outputWidth = boundedOutW,
                        outputHeight = boundedOutH,
                        workingColorSpace = workingSpace,
                    )
                    if (geoBitmap !== thumbBitmap) {
                        thumbBitmap.recycle()
                        thumbBitmap = geoBitmap
                    }
                }

                if (adjustments.hasWatermarkChanges) {
                    val wmLogo = if (adjustments.watermark.mode == com.craftexpress.app.editing.watermark.WatermarkMode.LOGO) {
                        WatermarkLogoCache.loadPreviewBitmap(adjustments.watermark.logoPath)
                    } else {
                        null
                    }
                    WatermarkRenderer.drawOntoBitmap(
                        target = thumbBitmap,
                        watermark = adjustments.watermark,
                        logoBitmap = wmLogo,
                    )
                }

                try {
                    draftThumbnailStore.saveThumbnail(
                        photoId = targetPhotoId,
                        recipeHash = recipeHash,
                        bitmap = thumbBitmap,
                    )
                } finally {
                    if (!thumbBitmap.isRecycled) {
                        thumbBitmap.recycle()
                    }
                }
            }
        }
    }

    private fun effectiveSourceDimensions(handle: WorkingSourceHandle): Pair<Int, Int> {
        val w = handle.sourceWidth.takeIf { it > 0 } ?: handle.bitmap?.width ?: 1
        val h = handle.sourceHeight.takeIf { it > 0 } ?: handle.bitmap?.height ?: 1
        return w to h
    }

    private fun clearAutoStrengthState() {
        preAutoSnapshot = null
        autoFullTarget = null
        autoStrengthPercentFlow.value = 100f
        isAutoStrengthVisibleFlow.value = false
    }

    private fun clearActivePresetSelection() {
        activePresetBaseAdjustments = null
        activePresetId.value = null
        activePresetAmount.value = 100f
    }

    private fun refreshPresetThumbnailsIfVisible() {
        if (selectedCategory.value != AdjustmentCategory.PRESETS) return
        val ready = sourceState.value as? SourceLoadState.Ready ?: return
        val srcBitmap = ready.sourceHandle.bitmap ?: return
        val photoKey = currentPhoto?.uri ?: ready.photoName
        val presetsList = presetRepository.presets.value

        thumbnailJob?.cancel()
        presetThumbnails.value = thumbnailGenerator.getCachedThumbnails(photoKey, presetsList)
        thumbnailJob = viewModelScope.launch {
            for (preset in presetsList) {
                val thumb = runCatching {
                    thumbnailGenerator.renderThumbnail(photoKey, srcBitmap, preset)
                }.getOrNull()
                if (thumb != null) {
                    val currentMap = presetThumbnails.value
                    if (currentMap[preset.id] !== thumb) {
                        presetThumbnails.value = currentMap + (preset.id to thumb)
                    }
                }
            }
        }
    }

    private fun releaseResources() {
        clearActivePresetSelection()
        thumbnailJob?.cancel()
        thumbnailJob = null
        presetThumbnails.value = emptyMap()
        thumbnailGenerator.clear()

        cpuRenderJob?.cancel()
        cpuRenderJob = null
        cpuPreviewFrame.value = null
        retouchRenderJob?.cancel()
        retouchRenderJob = null
        retouchedPreviewFrame.value = null
        perspectiveRenderJob?.cancel()
        perspectiveRenderJob = null
        perspectivePreviewFrame.value = null
        histogramJob?.cancel()
        histogramJob = null
        histogramDataFlow.value = null
        clippingOverlayFrameFlow.value = null
        bufferPool.releaseBitmapPair(perspectiveBitmaps)
        perspectiveBitmaps = null
        bufferPool.releaseBitmapPair(clippingBitmaps)
        clippingBitmaps = null
        bufferPool.returnIntArray(cachedSampledSourcePixels)
        cachedSampledSourcePixels = null
        cachedSampledSourceKey = null
        maskComputeJob?.cancel()
        maskComputeJob = null
        faceDetectJob?.cancel()
        faceDetectJob = null
        depthEstimateJob?.cancel()
        depthEstimateJob = null
        autoEnhanceJob?.cancel()
        autoEnhanceJob = null
        referenceMatchJob?.cancel()
        referenceMatchJob = null
        watermarkLogoJob?.cancel()
        watermarkLogoJob = null
        watermarkLogoBitmapFlow.value = null
        isAnalyzingReferenceMatchFlow.value = false
        clearAutoStrengthState()
        cachedMaskCompositionKey = null
        facesLoaded = false
        detectedFacesFlow.value = emptyList()
        isDetectingFacesFlow.value = false
        faceBackendLabelFlow.value = null
        depthLoaded = false
        depthMapFlow.value = null
        isEstimatingDepthFlow.value = false
        showDepthMapOverlayFlow.value = false
        depthOverlayBitmapFlow.value = null
        depthBackendLabelFlow.value = null
        refinedSubjectMaskFlow.value = null
        showMaskOverlayFlow.value = false
        maskOverlayBitmapFlow.value = null
        isAnalyzingAutoEnhance.value = false
        isComputingMask.value = false
        isRenderingCpu.value = false
        subjectMaskEngine.release()
        interactiveObjectMaskEngine.releaseResources()
        faceLandmarkEngine.releaseResources()
        depthEstimationEngine.release()

        renderSession?.release()
        renderSession = null

        workingSource?.release()
        workingSource = null
        renderLoopsPaused = false
    }

    private sealed interface SourceLoadState {
        data object Loading : SourceLoadState
        data class Error(val error: ImageProcessingError) : SourceLoadState
        data class Ready(
            val photoName: String,
            val sourceHandle: WorkingSourceHandle,
            val activeBackend: RenderBackend,
        ) : SourceLoadState
    }

    private data class HistogramAndClippingUiState(
        val showHistogram: Boolean,
        val showShadowClipping: Boolean,
        val showHighlightClipping: Boolean,
        val histogramData: HistogramData?,
        val clippingOverlayFrame: PreviewFrame?,
    )

    private data class ProExtrasUiComposite(
        val perspectivePreviewFrame: PreviewFrame?,
        val histogramAndClipping: HistogramAndClippingUiState,
        val exifFrameCaption: ExifFrameCaption,
        val watermarkLogoBitmap: Bitmap?,
        val isRenderingCpu: Boolean,
    )

    private data class PerspectiveStateKey(
        val hasPerspective: Boolean,
        val verticalPerspective: Float,
        val horizontalPerspective: Float,
        val quarterTurns: Int,
        val flipHorizontal: Boolean,
        val flipVertical: Boolean,
    )

    private data class PerspectiveRenderInput(
        val key: PerspectiveStateKey,
        val cpuFrame: PreviewFrame?,
        val retouchedFrame: PreviewFrame?,
        val isComparing: Boolean,
    )

    private data class HistogramRenderInput(
        val adjustments: EditAdjustments,
        val cpuFrame: PreviewFrame?,
        val retouchedFrame: PreviewFrame?,
        val isInteracting: Boolean,
        val showShadowClipping: Boolean,
        val showHighlightClipping: Boolean,
    )

    private data class MaskCompositionKey(
        val sourceMode: MaskSourceMode,
        val promptPoints: List<MaskPromptPoint>,
        val refinementStrokes: List<MaskRefinementStroke>,
        val feather: Float,
        val selectedFaceIndex: Int,
        val faceCount: Int,
    )

    private data class CpuRenderInput(
        val adjustments: EditAdjustments,
        val mask: SoftMaskBuffer?,
        val faces: List<DetectedFace>,
        val depthMap: DepthMapBuffer?,
        val isInteracting: Boolean = false,
    )

    private data class LocalStateKey(
        val retouch: com.craftexpress.app.editing.retouch.RetouchAdjustments,
        val faceReshape: FaceReshapeAdjustments,
        val masking: MaskingAdjustments,
        val hasVision: Boolean,
        val hasLensBlur: Boolean,
    )

    private data class LocalRenderInput(
        val retouch: com.craftexpress.app.editing.retouch.RetouchAdjustments,
        val faceReshape: FaceReshapeAdjustments,
        val masking: MaskingAdjustments,
        val hasVision: Boolean,
        val hasLensBlur: Boolean,
        val mask: SoftMaskBuffer?,
        val faces: List<DetectedFace>,
    )

    private data class AutoAndBrushUiState(
        val autoStrengthPercent: Float,
        val isAutoStrengthVisible: Boolean,
        val maskBrushMode: MaskStrokeMode,
        val maskBrushSize: Float,
        val objectTapPositive: Boolean,
    )

    private data class FaceUiState(
        val detectedFaces: List<DetectedFace>,
        val isDetectingFaces: Boolean,
        val faceBackendLabel: String?,
        val isAnalyzingReferenceMatch: Boolean,
    )

    private data class DepthUiState(
        val isEstimatingDepth: Boolean,
        val showDepthMapOverlay: Boolean,
        val depthOverlayBitmap: Bitmap?,
        val depthBackendLabel: String?,
    )

    private data class PreviewAndToolComposite(
        val cpuFrame: PreviewFrame?,
        val retouchedFrame: PreviewFrame?,
        val maskAuto: MaskAndAutoUiState,
        val autoAndBrush: AutoAndBrushUiState,
        val face: FaceUiState,
        val depth: DepthUiState,
    )

    private data class MaskAndAutoUiState(
        val isAnalyzingAutoEnhance: Boolean,
        val isComputingMask: Boolean,
        val showMaskOverlay: Boolean,
        val maskOverlayBitmap: Bitmap?,
        val activeAccelerator: InferenceAccelerator?,
    )

    private data class RetouchToolUiState(
        val selectedTool: RetouchTool = RetouchTool.HEAL,
        val healSize: Float = BlemishHealSpot.DEFAULT_RADIUS,
        val healFeather: Float = BlemishHealSpot.DEFAULT_FEATHER,
        val healOpacity: Float = BlemishHealSpot.DEFAULT_OPACITY,
        val redEyeSize: Float = RedEyeSpot.DEFAULT_RADIUS,
        val redEyeDarken: Float = RedEyeSpot.DEFAULT_DARKEN,
        val smoothSize: Float = SkinSmoothStroke.DEFAULT_RADIUS,
        val smoothAmount: Float = SkinSmoothStroke.DEFAULT_AMOUNT,
        val smoothFeather: Float = SkinSmoothStroke.DEFAULT_FEATHER,
        val showPins: Boolean = true,
    )

    private data class SubSelectionState(
        val selectedCurveChannel: ToneCurveChannel,
        val selectedHslBand: HslColorBand,
        val selectedGradingZone: ColorGradingZone,
        val detectedLensProfile: OpticsLensProfile?,
        val retouchTools: RetouchToolUiState,
    )

    private data class PresetUiState(
        val presets: List<PhotoPreset>,
        val activePresetId: String?,
        val activePresetAmount: Float,
        val thumbnails: Map<String, Bitmap>,
    )

    private data class EditorControlState(
        val selectedCategory: AdjustmentCategory,
        val selectedParameter: AdjustmentParameter,
        val selectedCurveChannel: ToneCurveChannel,
        val selectedHslBand: HslColorBand,
        val selectedGradingZone: ColorGradingZone,
        val detectedLensProfile: OpticsLensProfile?,
        val retouchTools: RetouchToolUiState,
        val isComparingOriginal: Boolean,
        val exportState: ExportUiState,
        val presetState: PresetUiState,
    )

    class Factory(
        private val photoId: String,
        private val photoLibraryRepository: PhotoLibraryRepository,
        private val editSessionRepository: EditSessionRepository,
        private val editingPipeline: EditingPipeline,
        private val exportPipeline: ExportPipeline,
        private val presetRepository: PresetRepository = InMemoryPresetRepository(),
        private val subjectMaskEngine: SubjectMaskEngine = SaliencySubjectMaskEngine(),
        private val interactiveObjectMaskEngine: InteractiveObjectMaskEngine = ColorGuidedInteractiveMaskEngine(),
        private val faceLandmarkEngine: FaceLandmarkEngine = NoOpFaceLandmarkEngine(),
        private val depthEstimationEngine: DepthEstimationEngine = HeuristicDepthEstimationEngine(subjectMaskEngine),
        private val referenceColorExtractor: suspend (String) -> ReferenceColorStats? = { null },
        private val draftThumbnailStore: DraftThumbnailStore = NoOpDraftThumbnailStore(),
        private val backgroundScope: CoroutineScope? = null,
        private val themeSettingsRepository: ThemeSettingsRepository? = null,
        private val isExternalEdit: Boolean = false,
        private val previewMaxEdgePx: Int = EDITOR_PREVIEW_MAX_EDGE,
        private val hdrExportCapability: HdrExportCapability = HdrExportCapability(
            ultraHdrSupported = UltraHdrGainmapProcessor.isSupported(),
            hdr10BitHeicSupported = Hdr10BitHeicEncoder.is10BitHeicSupported(),
        ),
    ) : ViewModelProvider.Factory {
        override fun <T : ViewModel> create(modelClass: Class<T>, extras: CreationExtras): T {
            if (modelClass.isAssignableFrom(PhotoEditorViewModel::class.java)) {
                @Suppress("UNCHECKED_CAST")
                return PhotoEditorViewModel(
                    photoId = photoId,
                    photoLibraryRepository = photoLibraryRepository,
                    editSessionRepository = editSessionRepository,
                    editingPipeline = editingPipeline,
                    exportPipeline = exportPipeline,
                    presetRepository = presetRepository,
                    subjectMaskEngine = subjectMaskEngine,
                    interactiveObjectMaskEngine = interactiveObjectMaskEngine,
                    faceLandmarkEngine = faceLandmarkEngine,
                    depthEstimationEngine = depthEstimationEngine,
                    referenceColorExtractor = referenceColorExtractor,
                    draftThumbnailStore = draftThumbnailStore,
                    backgroundScope = backgroundScope,
                    themeSettingsRepository = themeSettingsRepository,
                    savedStateHandle = extras.createSavedStateHandle(),
                    isExternalEdit = isExternalEdit,
                    previewMaxEdgePx = previewMaxEdgePx,
                    hdrExportCapability = hdrExportCapability,
                ) as T
            }
            throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
        }

        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            if (modelClass.isAssignableFrom(PhotoEditorViewModel::class.java)) {
                return PhotoEditorViewModel(
                    photoId = photoId,
                    photoLibraryRepository = photoLibraryRepository,
                    editSessionRepository = editSessionRepository,
                    editingPipeline = editingPipeline,
                    exportPipeline = exportPipeline,
                    presetRepository = presetRepository,
                    subjectMaskEngine = subjectMaskEngine,
                    interactiveObjectMaskEngine = interactiveObjectMaskEngine,
                    faceLandmarkEngine = faceLandmarkEngine,
                    depthEstimationEngine = depthEstimationEngine,
                    referenceColorExtractor = referenceColorExtractor,
                    draftThumbnailStore = draftThumbnailStore,
                    backgroundScope = backgroundScope,
                    themeSettingsRepository = themeSettingsRepository,
                    isExternalEdit = isExternalEdit,
                    previewMaxEdgePx = previewMaxEdgePx,
                    hdrExportCapability = hdrExportCapability,
                ) as T
            }
            throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
        }
    }

    companion object {
        const val EDITOR_PREVIEW_MAX_EDGE = 1600
        const val DEFAULT_TAP_BLUR_AMOUNT = 35f
        const val HISTOGRAM_SAMPLE_MAX_EDGE = 360
        const val HISTOGRAM_SCRUB_STRIDE = 4
        const val HISTOGRAM_SETTLE_STRIDE = 2
        private const val KEY_PHOTO_ID = "editor_photo_id"
        private const val KEY_PHOTO_URI = "editor_photo_uri"
        private const val KEY_PHOTO_NAME = "editor_photo_name"
        private const val FALLBACK_PHOTO_NAME = "Photo"
    }
}
