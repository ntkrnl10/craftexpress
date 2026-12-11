package com.craftexpress.app.ui.editor

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.graphics.RenderEffect
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.craftexpress.app.R
import com.craftexpress.app.editing.color.DisplayColorCapability
import com.craftexpress.app.editing.curve.ToneCurveAdjustments
import com.craftexpress.app.editing.curve.ToneCurveChannel
import com.craftexpress.app.editing.depth.BokehApertureShape
import com.craftexpress.app.editing.depth.LensBlurAdjustments
import com.craftexpress.app.editing.detail.DetailAdjustments
import com.craftexpress.app.editing.effects.EffectsAdjustments
import com.craftexpress.app.editing.export.ExportColorSpace
import com.craftexpress.app.editing.export.ExportDynamicRange
import com.craftexpress.app.editing.export.ExportFormat
import com.craftexpress.app.editing.face.FaceReshapeAdjustments
import com.craftexpress.app.editing.frame.PhotoFrameStyle
import com.craftexpress.app.editing.geometry.AspectRatioPreset
import com.craftexpress.app.editing.geometry.CropRect
import com.craftexpress.app.editing.grading.ColorGradingZone
import com.craftexpress.app.editing.hsl.HslColorBand
import com.craftexpress.app.editing.masking.MaskSourceMode
import com.craftexpress.app.editing.masking.MaskStrokeMode
import com.craftexpress.app.editing.masking.MaskTarget
import com.craftexpress.app.editing.masking.MaskingAdjustments
import com.craftexpress.app.editing.model.AdjustmentParameter
import com.craftexpress.app.editing.model.EditAdjustments
import com.craftexpress.app.editing.optics.OpticsAdjustments
import com.craftexpress.app.editing.pipeline.ImageProcessingError
import com.craftexpress.app.editing.pipeline.RenderBackend
import com.craftexpress.app.editing.presets.PhotoPreset
import com.craftexpress.app.editing.presets.PresetGroup
import com.craftexpress.app.editing.retouch.NormalizedPoint
import com.craftexpress.app.editing.retouch.RetouchTool
import com.craftexpress.app.editing.vision.HarmonixVisionAdjustments
import com.craftexpress.app.editing.vision.VisionLookProfile
import com.craftexpress.app.editing.vision.VisionToneMapper
import com.craftexpress.app.editing.watermark.WatermarkAdjustments
import com.craftexpress.app.editing.watermark.WatermarkLogoCache
import com.craftexpress.app.ui.theme.bounceClick
import com.craftexpress.app.ui.theme.bounceScale
import com.kyant.backdrop.backdrops.LayerBackdrop
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.effects.vibrancy
import com.kyant.backdrop.highlight.Highlight
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.math.abs
import kotlin.math.roundToInt

@Composable
fun PhotoEditorScreen(
    viewModel: PhotoEditorViewModel,
    onNavigateBack: () -> Unit,
    modifier: Modifier = Modifier,
    newFloatingBarEnabled: Boolean = true,
    hardwareAccelerationEnabled: Boolean = true,
    isTransitioning: Boolean = false,
    isExternalEdit: Boolean = false,
    onReturnExternalEditResult: (String, String) -> Unit = { _, _ -> },
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val currentResources by rememberUpdatedState(LocalResources.current)
    val context = LocalContext.current
    val hostActivity = remember(context) { context.findEditorActivity() }
    val isHdrActive = (uiState as? PhotoEditorUiState.Ready)?.dynamicRange?.isHdr == true
    DisposableEffect(hostActivity, isHdrActive) {
        if (hostActivity != null) {
            DisplayColorCapability.applyHdrHeadroom(hostActivity, isHdrActive)
        }
        onDispose {
            if (hostActivity != null) {
                DisplayColorCapability.restoreDefaultWindowColorMode(hostActivity)
            }
        }
    }
    val coroutineScope = rememberCoroutineScope()
    var pendingExportPreset by remember { mutableStateOf<PhotoPreset?>(null) }

    val exportPresetLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        val preset = pendingExportPreset
        pendingExportPreset = null
        if (uri == null || preset == null) return@rememberLauncherForActivityResult
        coroutineScope.launch {
            val success = withContext(Dispatchers.IO) {
                runCatching {
                    val payload = viewModel.exportPresetJson(preset)
                    context.contentResolver.openOutputStream(uri)?.use { stream ->
                        stream.write(payload.toByteArray(Charsets.UTF_8))
                    } ?: error("Unable to open output stream")
                }.isSuccess
            }
            viewModel.onReportPresetExportResult(preset.name, success)
        }
    }

    val importPresetLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        coroutineScope.launch {
            val rawJson = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        readBoundedUtf8Text(input, maxBytes = 256 * 1024)
                    }
                }.getOrNull()
            }
            if (rawJson != null) {
                viewModel.onImportPresetJson(rawJson)
            } else {
                viewModel.onImportPresetJson("")
            }
        }
    }

    val pickReferenceLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia(),
    ) { uri ->
        if (uri != null) {
            viewModel.onPickReferencePhotoUri(uri.toString())
        }
    }

    val importCubeLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        coroutineScope.launch {
            val loaded = withContext(Dispatchers.IO) {
                val fileName = queryOpenableDisplayName(context, uri) ?: "Custom LUT"
                val rawText = runCatching {
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        readBoundedUtf8Text(input, maxBytes = 8 * 1024 * 1024)
                    }
                }.getOrNull()
                if (rawText != null) fileName to rawText else null
            }
            if (loaded != null) {
                viewModel.onImportCubeLutText(loaded.first, loaded.second)
            } else {
                viewModel.onImportCubeLutText("LUT", "")
            }
        }
    }

    val exportCubeLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/octet-stream"),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        coroutineScope.launch {
            val fileName = withContext(Dispatchers.IO) {
                queryOpenableDisplayName(context, uri) ?: "CraftExpress_Look.cube"
            }
            val payload = runCatching { viewModel.exportCubeLutString() }.getOrNull()
            val success = if (payload != null) {
                withContext(Dispatchers.IO) {
                    runCatching {
                        context.contentResolver.openOutputStream(uri)?.use { stream ->
                            stream.write(payload.toByteArray(Charsets.UTF_8))
                        } ?: error("Unable to open output stream")
                    }.isSuccess
                }
            } else {
                false
            }
            viewModel.onReportCubeExportResult(fileName, success)
        }
    }

    val pickWatermarkLogoLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        coroutineScope.launch {
            val name = withContext(Dispatchers.IO) {
                queryOpenableDisplayName(context, uri)
            }
            val importedFile = WatermarkLogoCache.importLogoFromUri(
                context = context,
                uri = uri,
                storageDir = File(context.filesDir, "watermarks"),
            )
            viewModel.onImportWatermarkLogoResult(
                logoPath = importedFile?.absolutePath,
                logoName = name,
            )
        }
    }

    LifecycleStartEffect(viewModel) {
        viewModel.onHostStarted()
        onStopOrDispose {
            viewModel.onHostStopped()
        }
    }

    LaunchedEffect(viewModel) {
        viewModel.messages.collect { message ->
            val text = when (message) {
                EditorMessage.ResetAllPerformed ->
                    currentResources.getString(R.string.editor_reset_all_snackbar)
                EditorMessage.SaveFailed ->
                    currentResources.getString(R.string.editor_save_failed)
                EditorMessage.ExportCancelled ->
                    currentResources.getString(R.string.editor_export_cancelled)
                is EditorMessage.PresetSaved ->
                    currentResources.getString(R.string.editor_preset_saved_snackbar, message.name)
                is EditorMessage.PresetRenamed ->
                    currentResources.getString(R.string.editor_preset_renamed_snackbar, message.name)
                is EditorMessage.PresetDeleted ->
                    currentResources.getString(R.string.editor_preset_deleted_snackbar, message.name)
                is EditorMessage.PresetImported ->
                    currentResources.getString(R.string.editor_preset_imported_snackbar, message.name)
                EditorMessage.PresetImportFailed ->
                    currentResources.getString(R.string.editor_preset_import_failed_snackbar)
                is EditorMessage.PresetExported ->
                    currentResources.getString(R.string.editor_preset_exported_snackbar, message.name)
                EditorMessage.PresetExportFailed ->
                    currentResources.getString(R.string.editor_preset_export_failed_snackbar)
                EditorMessage.PresetOperationFailed ->
                    currentResources.getString(R.string.editor_preset_operation_failed_snackbar)
                is EditorMessage.AutoEnhanceApplied ->
                    currentResources.getString(
                        if (message.usedSubjectMask) {
                            R.string.editor_auto_enhance_subject_applied
                        } else {
                            R.string.editor_auto_enhance_scene_applied
                        },
                    )
                EditorMessage.AutoEnhanceUnavailable ->
                    currentResources.getString(R.string.editor_auto_enhance_unavailable)
                EditorMessage.ReferenceMatchFailed ->
                    currentResources.getString(R.string.editor_vision_reference_failed)
                is EditorMessage.CubeLutImported ->
                    currentResources.getString(R.string.editor_vision_lut_imported, message.name)
                EditorMessage.CubeLutImportFailed ->
                    currentResources.getString(R.string.editor_vision_lut_import_failed)
                is EditorMessage.CubeLutExported ->
                    currentResources.getString(R.string.editor_vision_lut_exported, message.name)
                EditorMessage.CubeLutExportFailed ->
                    currentResources.getString(R.string.editor_vision_lut_export_failed)
                EditorMessage.WatermarkLogoImportFailed ->
                    currentResources.getString(R.string.editor_watermark_logo_failed)
                EditorMessage.PhotoAccessExpired ->
                    currentResources.getString(R.string.editor_photo_access_expired)
            }
            snackbarHostState.showSnackbar(
                message = text,
                duration = SnackbarDuration.Short,
            )
            if (message == EditorMessage.PhotoAccessExpired) {
                onNavigateBack()
            }
        }
    }

    val createGpuEffectStable = remember(viewModel) {
        { adj: EditAdjustments -> viewModel.createGpuRenderEffect(adj) }
    }
    val onExportPresetStable = remember(exportPresetLauncher) {
        { preset: PhotoPreset ->
            pendingExportPreset = preset
            exportPresetLauncher.launch(PhotoPreset.suggestedExportFileName(preset.name))
        }
    }
    val onImportPresetStable = remember(importPresetLauncher) {
        { importPresetLauncher.launch(arrayOf("application/json", "*/*")) }
    }
    val onPickVisionReferenceStable = remember(pickReferenceLauncher) {
        {
            pickReferenceLauncher.launch(
                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
            )
        }
    }
    val onImportCubeStable = remember(importCubeLauncher) {
        { importCubeLauncher.launch(arrayOf("*/*")) }
    }
    val onExportCubeStable = remember(exportCubeLauncher) {
        { exportCubeLauncher.launch("CraftExpress_Look.cube") }
    }
    val onPickWatermarkLogoStable = remember(pickWatermarkLogoLauncher) {
        { pickWatermarkLogoLauncher.launch(arrayOf("image/png", "image/*")) }
    }

    PhotoEditorContent(
        uiState = uiState,
        snackbarHostState = snackbarHostState,
        createGpuEffect = createGpuEffectStable,
        createGpuEffectWithSize = viewModel::createGpuRenderEffect,
        onNavigateBack = onNavigateBack,
        onRetry = viewModel::onRetry,
        onSelectCategory = viewModel::onSelectCategory,
        onSelectParameter = viewModel::onSelectParameter,
        onSliderPreview = viewModel::onSliderPreview,
        onSliderCommit = viewModel::onSliderCommit,
        onResetParameter = viewModel::onResetParameter,
        onResetAll = viewModel::onResetAll,
        onUndo = viewModel::onUndo,
        onRedo = viewModel::onRedo,
        onToggleCompare = viewModel::onToggleCompare,
        onHoldCompareChanged = viewModel::onSetHoldCompare,
        onBeginGeometryGesture = viewModel::onBeginGeometryGesture,
        onPreviewCropRect = viewModel::onPreviewCropRect,
        onPreviewStraighten = viewModel::onPreviewStraighten,
        onPreviewPerspective = viewModel::onPreviewPerspective,
        onCommitGeometryGesture = viewModel::onCommitGeometryGesture,
        onRotateClockwise = viewModel::onRotateClockwise,
        onRotateCounterClockwise = viewModel::onRotateCounterClockwise,
        onFlipHorizontal = viewModel::onFlipHorizontal,
        onFlipVertical = viewModel::onFlipVertical,
        onSelectAspectRatio = viewModel::onSelectAspectRatio,
        onToggleAspectOrientation = viewModel::onToggleAspectOrientation,
        onResetCrop = viewModel::onResetCrop,
        onSelectCurveChannel = viewModel::onSelectCurveChannel,
        onBeginCurveGesture = viewModel::onBeginCurveGesture,
        onPreviewToneCurves = viewModel::onPreviewToneCurves,
        onCommitCurveGesture = viewModel::onCommitCurveGesture,
        onAddCurvePoint = viewModel::onAddCurvePoint,
        onRemoveCurvePoint = viewModel::onRemoveCurvePoint,
        onResetCurveChannel = viewModel::onResetCurveChannel,
        onResetAllCurves = viewModel::onResetAllCurves,
        onSelectHslBand = viewModel::onSelectHslBand,
        onPreviewHslBand = viewModel::onPreviewHslBand,
        onCommitHslGesture = viewModel::onCommitHslGesture,
        onResetHslBand = viewModel::onResetHslBand,
        onResetAllHsl = viewModel::onResetAllHsl,
        onSelectGradingZone = viewModel::onSelectGradingZone,
        onPreviewGradingWheel = viewModel::onPreviewGradingWheel,
        onPreviewGradingLuminance = viewModel::onPreviewGradingLuminance,
        onPreviewGradingBlending = viewModel::onPreviewGradingBlending,
        onPreviewGradingBalance = viewModel::onPreviewGradingBalance,
        onCommitGradingGesture = viewModel::onCommitGradingGesture,
        onResetGradingZone = viewModel::onResetGradingZone,
        onResetAllGrading = viewModel::onResetAllGrading,
        onPreviewDetail = viewModel::onPreviewDetail,
        onCommitDetailGesture = viewModel::onCommitDetailGesture,
        onResetDetail = viewModel::onResetDetail,
        onPreviewEffects = viewModel::onPreviewEffects,
        onCommitEffectsGesture = viewModel::onCommitEffectsGesture,
        onResetPresence = viewModel::onResetPresence,
        onResetFilmFx = viewModel::onResetFilmFx,
        onResetEffects = viewModel::onResetEffects,
        onToggleChromaticAberration = viewModel::onToggleChromaticAberration,
        onToggleLensCorrection = viewModel::onToggleLensCorrection,
        onPreviewOptics = viewModel::onPreviewOptics,
        onCommitOpticsGesture = viewModel::onCommitOpticsGesture,
        onResetOptics = viewModel::onResetOptics,
        onSelectPreset = viewModel::onSelectPreset,
        onPreviewPresetAmount = viewModel::onPreviewPresetAmount,
        onCommitPresetAmount = viewModel::onCommitPresetAmount,
        onCreatePreset = viewModel::onCreateUserPreset,
        onRenamePreset = viewModel::onRenameUserPreset,
        onDeletePreset = viewModel::onDeleteUserPreset,
        onExportPreset = onExportPresetStable,
        onImportPresetClick = onImportPresetStable,
        onSelectRetouchTool = viewModel::onSelectRetouchTool,
        onUpdateRetouchSize = viewModel::onUpdateRetouchSize,
        onUpdateRetouchFeather = viewModel::onUpdateRetouchFeather,
        onUpdateRetouchSecondary = viewModel::onUpdateRetouchSecondary,
        onToggleShowRetouchPins = viewModel::onToggleShowRetouchPins,
        onAddHealSpot = viewModel::onAddHealSpot,
        onBeginRetouchGesture = viewModel::onBeginRetouchGesture,
        onPreviewMoveHealPin = viewModel::onPreviewMoveHealPin,
        onCommitRetouchGesture = viewModel::onCommitRetouchGesture,
        onAddRedEyeSpot = viewModel::onAddRedEyeSpot,
        onAddSmoothStroke = viewModel::onAddSmoothStroke,
        onUndoLastRetouchForTool = viewModel::onUndoLastRetouchForActiveTool,
        onResetRetouch = viewModel::onResetRetouch,
        onRunAutoEnhance = viewModel::onRunAutoEnhance,
        onPreviewAutoStrength = viewModel::onPreviewAutoStrength,
        onCommitAutoStrength = viewModel::onCommitAutoStrength,
        onSelectMaskTarget = viewModel::onSelectMaskTarget,
        onSelectMaskSourceMode = viewModel::onSelectMaskSourceMode,
        onSetObjectTapPositive = viewModel::onSetObjectTapPositive,
        onAddMaskPromptPoint = viewModel::onAddMaskPromptPoint,
        onClearMaskPromptPoints = viewModel::onClearMaskPromptPoints,
        onSelectMaskBrushMode = viewModel::onSelectMaskBrushMode,
        onMaskBrushSizeChange = viewModel::onMaskBrushSizeChange,
        onCommitMaskStroke = viewModel::onCommitMaskStroke,
        onUndoLastMaskStroke = viewModel::onUndoLastMaskStroke,
        onClearMaskStrokes = viewModel::onClearMaskStrokes,
        onPreviewMasking = viewModel::onPreviewMasking,
        onCommitMasking = viewModel::onCommitMaskingGesture,
        onToggleMaskOverlay = viewModel::onToggleMaskOverlay,
        onResetMasking = viewModel::onResetMasking,
        onSelectFaceIndex = viewModel::onSelectFaceIndex,
        onPreviewFaceReshape = viewModel::onPreviewFaceReshape,
        onCommitFaceReshape = viewModel::onCommitFaceReshapeGesture,
        onResetFaceReshape = viewModel::onResetFaceReshape,
        onSelectVisionToneMapper = viewModel::onSelectVisionToneMapper,
        onSelectVisionLookProfile = viewModel::onSelectVisionLookProfile,
        onPreviewVision = viewModel::onPreviewVision,
        onCommitVision = viewModel::onCommitVisionGesture,
        onPickVisionReference = onPickVisionReferenceStable,
        onClearVisionReference = viewModel::onClearReferenceMatch,
        onImportCubeLut = onImportCubeStable,
        onClearCubeLut = viewModel::onClearCustomLut,
        onExportCubeLut = onExportCubeStable,
        onResetVision = viewModel::onResetVision,
        onPreviewLensBlur = viewModel::onPreviewLensBlur,
        onCommitLensBlur = viewModel::onCommitLensBlurGesture,
        onSelectBokehApertureShape = viewModel::onSelectBokehApertureShape,
        onTapLensBlurFocusPoint = viewModel::onTapLensBlurFocusPoint,
        onToggleDepthMapOverlay = viewModel::onToggleDepthMapOverlay,
        onResetLensBlur = viewModel::onResetLensBlur,
        onToggleHistogram = viewModel::onToggleHistogram,
        onToggleShadowClipping = viewModel::onToggleShadowClipping,
        onToggleHighlightClipping = viewModel::onToggleHighlightClipping,
        onSelectFrameStyle = viewModel::onSelectFrameStyle,
        onToggleFrameMetadata = viewModel::onToggleFrameMetadata,
        onResetFrame = viewModel::onResetFrame,
        onApplyWatermark = viewModel::onApplyWatermark,
        onPreviewWatermark = viewModel::onPreviewWatermark,
        onCommitWatermark = viewModel::onCommitWatermarkGesture,
        onPickWatermarkLogo = onPickWatermarkLogoStable,
        onResetWatermark = viewModel::onResetWatermark,
        onOpenExport = viewModel::onOpenExportSheet,
        onDismissExport = viewModel::onDismissExportSheet,
        onUpdateExportFormat = viewModel::onUpdateExportFormat,
        onUpdateExportQuality = viewModel::onUpdateExportQuality,
        onSelectOriginalResolution = viewModel::onSelectOriginalResolution,
        onSelectLongEdgeResolution = viewModel::onSelectLongEdgeResolution,
        onSelectCustomResolutionMode = viewModel::onSelectCustomResolutionMode,
        onUpdateCustomWidth = viewModel::onUpdateCustomWidth,
        onUpdateCustomHeight = viewModel::onUpdateCustomHeight,
        onUpdateExportColorSpace = viewModel::onUpdateExportColorSpace,
        onUpdateExportDynamicRange = viewModel::onUpdateExportDynamicRange,
        onUpdateIncludeMetadata = viewModel::onUpdateIncludeMetadata,
        onUpdateIncludeLocation = viewModel::onUpdateIncludeLocation,
        onStartExport = viewModel::onStartExport,
        onCancelExport = viewModel::onCancelExport,
        isExternalEdit = isExternalEdit,
        onReturnExternalEditResult = onReturnExternalEditResult,
        newFloatingBarEnabled = newFloatingBarEnabled,
        hardwareAccelerationEnabled = hardwareAccelerationEnabled,
        isTransitioning = isTransitioning,
        modifier = modifier,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PhotoEditorContent(
    uiState: PhotoEditorUiState,
    snackbarHostState: SnackbarHostState,
    createGpuEffect: (EditAdjustments) -> RenderEffect?,
    onNavigateBack: () -> Unit,
    onRetry: () -> Unit,
    onSelectCategory: (AdjustmentCategory) -> Unit,
    onSelectParameter: (AdjustmentParameter) -> Unit,
    onSliderPreview: (AdjustmentParameter, Float) -> Unit,
    onSliderCommit: () -> Unit,
    onResetParameter: (AdjustmentParameter) -> Unit,
    onResetAll: () -> Unit,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    onToggleCompare: () -> Unit,
    onHoldCompareChanged: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    onBeginGeometryGesture: () -> Unit = {},
    onPreviewCropRect: (CropRect) -> Unit = {},
    onPreviewStraighten: (Float) -> Unit = {},
    onPreviewPerspective: (Float, Float) -> Unit = { _, _ -> },
    onCommitGeometryGesture: () -> Unit = {},
    onRotateClockwise: () -> Unit = {},
    onRotateCounterClockwise: () -> Unit = {},
    onFlipHorizontal: () -> Unit = {},
    onFlipVertical: () -> Unit = {},
    onSelectAspectRatio: (AspectRatioPreset) -> Unit = {},
    onToggleAspectOrientation: () -> Unit = {},
    onResetCrop: () -> Unit = {},
    onSelectCurveChannel: (ToneCurveChannel) -> Unit = {},
    onBeginCurveGesture: () -> Unit = {},
    onPreviewToneCurves: (ToneCurveAdjustments) -> Unit = {},
    onCommitCurveGesture: () -> Unit = {},
    onAddCurvePoint: (Float, Float) -> Int = { _, _ -> 0 },
    onRemoveCurvePoint: (Int) -> Unit = {},
    onResetCurveChannel: () -> Unit = {},
    onResetAllCurves: () -> Unit = {},
    onSelectHslBand: (HslColorBand) -> Unit = {},
    onPreviewHslBand: (Float, Float, Float) -> Unit = { _, _, _ -> },
    onCommitHslGesture: () -> Unit = {},
    onResetHslBand: () -> Unit = {},
    onResetAllHsl: () -> Unit = {},
    onSelectGradingZone: (ColorGradingZone) -> Unit = {},
    onPreviewGradingWheel: (Float, Float) -> Unit = { _, _ -> },
    onPreviewGradingLuminance: (Float) -> Unit = {},
    onPreviewGradingBlending: (Float) -> Unit = {},
    onPreviewGradingBalance: (Float) -> Unit = {},
    onCommitGradingGesture: () -> Unit = {},
    onResetGradingZone: () -> Unit = {},
    onResetAllGrading: () -> Unit = {},
    onPreviewDetail: (DetailAdjustments) -> Unit = {},
    onCommitDetailGesture: () -> Unit = {},
    onResetDetail: () -> Unit = {},
    onPreviewEffects: (EffectsAdjustments) -> Unit = {},
    onCommitEffectsGesture: () -> Unit = {},
    onResetPresence: () -> Unit = {},
    onResetFilmFx: () -> Unit = {},
    onResetEffects: () -> Unit = {},
    onToggleChromaticAberration: (Boolean) -> Unit = {},
    onToggleLensCorrection: (Boolean) -> Unit = {},
    onPreviewOptics: (OpticsAdjustments) -> Unit = {},
    onCommitOpticsGesture: () -> Unit = {},
    onResetOptics: () -> Unit = {},
    onSelectPreset: (PhotoPreset) -> Unit = {},
    onPreviewPresetAmount: (Float) -> Unit = {},
    onCommitPresetAmount: () -> Unit = {},
    onCreatePreset: (String, Set<PresetGroup>) -> Unit = { _, _ -> },
    onRenamePreset: (String, String) -> Unit = { _, _ -> },
    onDeletePreset: (String) -> Unit = {},
    onExportPreset: (PhotoPreset) -> Unit = {},
    onImportPresetClick: () -> Unit = {},
    onSelectRetouchTool: (RetouchTool) -> Unit = {},
    onUpdateRetouchSize: (Float) -> Unit = {},
    onUpdateRetouchFeather: (Float) -> Unit = {},
    onUpdateRetouchSecondary: (Float) -> Unit = {},
    onToggleShowRetouchPins: () -> Unit = {},
    onAddHealSpot: (NormalizedPoint) -> Unit = {},
    onBeginRetouchGesture: () -> Unit = {},
    onPreviewMoveHealPin: (String, Boolean, NormalizedPoint) -> Unit = { _, _, _ -> },
    onCommitRetouchGesture: () -> Unit = {},
    onAddRedEyeSpot: (NormalizedPoint) -> Unit = {},
    onAddSmoothStroke: (List<NormalizedPoint>) -> Unit = {},
    onUndoLastRetouchForTool: () -> Unit = {},
    onResetRetouch: () -> Unit = {},
    onRunAutoEnhance: () -> Unit = {},
    onPreviewAutoStrength: (Float) -> Unit = {},
    onCommitAutoStrength: () -> Unit = {},
    onSelectMaskTarget: (MaskTarget) -> Unit = {},
    onSelectMaskSourceMode: (MaskSourceMode) -> Unit = {},
    onSetObjectTapPositive: (Boolean) -> Unit = {},
    onAddMaskPromptPoint: (Float, Float) -> Unit = { _, _ -> },
    onClearMaskPromptPoints: () -> Unit = {},
    onSelectMaskBrushMode: (MaskStrokeMode) -> Unit = {},
    onMaskBrushSizeChange: (Float) -> Unit = {},
    onCommitMaskStroke: (List<NormalizedPoint>) -> Unit = {},
    onUndoLastMaskStroke: () -> Unit = {},
    onClearMaskStrokes: () -> Unit = {},
    onPreviewMasking: (MaskingAdjustments) -> Unit = {},
    onCommitMasking: () -> Unit = {},
    onToggleMaskOverlay: () -> Unit = {},
    onResetMasking: () -> Unit = {},
    onSelectFaceIndex: (Int) -> Unit = {},
    onPreviewFaceReshape: (FaceReshapeAdjustments) -> Unit = {},
    onCommitFaceReshape: () -> Unit = {},
    onResetFaceReshape: () -> Unit = {},
    onSelectVisionToneMapper: (VisionToneMapper) -> Unit = {},
    onSelectVisionLookProfile: (VisionLookProfile) -> Unit = {},
    onPreviewVision: (HarmonixVisionAdjustments) -> Unit = {},
    onCommitVision: () -> Unit = {},
    onPickVisionReference: () -> Unit = {},
    onClearVisionReference: () -> Unit = {},
    onImportCubeLut: () -> Unit = {},
    onClearCubeLut: () -> Unit = {},
    onExportCubeLut: () -> Unit = {},
    onResetVision: () -> Unit = {},
    onPreviewLensBlur: (LensBlurAdjustments) -> Unit = {},
    onCommitLensBlur: () -> Unit = {},
    onSelectBokehApertureShape: (BokehApertureShape) -> Unit = {},
    onTapLensBlurFocusPoint: (Float, Float) -> Unit = { _, _ -> },
    onToggleDepthMapOverlay: () -> Unit = {},
    onResetLensBlur: () -> Unit = {},
    onToggleHistogram: () -> Unit = {},
    onToggleShadowClipping: () -> Unit = {},
    onToggleHighlightClipping: () -> Unit = {},
    onSelectFrameStyle: (PhotoFrameStyle) -> Unit = {},
    onToggleFrameMetadata: (Boolean) -> Unit = {},
    onResetFrame: () -> Unit = {},
    onApplyWatermark: (WatermarkAdjustments) -> Unit = {},
    onPreviewWatermark: (WatermarkAdjustments) -> Unit = {},
    onCommitWatermark: () -> Unit = {},
    onPickWatermarkLogo: () -> Unit = {},
    onResetWatermark: () -> Unit = {},
    createGpuEffectWithSize: (EditAdjustments, Int, Int) -> RenderEffect? = { adj, _, _ ->
        createGpuEffect(adj)
    },
    onOpenExport: () -> Unit = {},
    onDismissExport: () -> Unit = {},
    onUpdateExportFormat: (ExportFormat) -> Unit = {},
    onUpdateExportQuality: (Int) -> Unit = {},
    onSelectOriginalResolution: () -> Unit = {},
    onSelectLongEdgeResolution: (Int) -> Unit = {},
    onSelectCustomResolutionMode: () -> Unit = {},
    onUpdateCustomWidth: (String) -> Unit = {},
    onUpdateCustomHeight: (String) -> Unit = {},
    onUpdateExportColorSpace: (ExportColorSpace) -> Unit = {},
    onUpdateExportDynamicRange: (ExportDynamicRange) -> Unit = {},
    onUpdateIncludeMetadata: (Boolean) -> Unit = {},
    onUpdateIncludeLocation: (Boolean) -> Unit = {},
    onStartExport: () -> Unit = {},
    onCancelExport: () -> Unit = {},
    isExternalEdit: Boolean = false,
    onReturnExternalEditResult: (String, String) -> Unit = { _, _ -> },
    newFloatingBarEnabled: Boolean = true,
    hardwareAccelerationEnabled: Boolean = true,
    isTransitioning: Boolean = false,
) {
    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets.safeDrawing,
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        topBar = {
            val readyState = uiState as? PhotoEditorUiState.Ready
            EditorTopBar(
                photoName = readyState?.photoName,
                showActions = readyState != null,
                canUndo = readyState?.canUndo == true,
                canRedo = readyState?.canRedo == true,
                isComparingOriginal = readyState?.isComparingOriginal == true,
                showHistogram = readyState?.showHistogram == true,
                hasAdjustments = readyState?.hasAdjustments == true,
                onNavigateBack = onNavigateBack,
                onUndo = onUndo,
                onRedo = onRedo,
                onToggleCompare = onToggleCompare,
                onToggleHistogram = onToggleHistogram,
                onResetAll = onResetAll,
                onOpenExport = onOpenExport,
            )
        },
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            when (uiState) {
                PhotoEditorUiState.Loading -> EditorLoadingState()
                is PhotoEditorUiState.Error -> EditorErrorState(
                    error = uiState.error,
                    onRetry = onRetry,
                )
                is PhotoEditorUiState.Ready -> {
                    var isScrubbingStraighten by remember { mutableStateOf(false) }
                    val onStraightenScrubChanged = remember { { scrubbing: Boolean -> isScrubbingStraighten = scrubbing } }

                    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                        val isLandscapeWide = maxWidth >= 600.dp && maxWidth > maxHeight
                        if (isLandscapeWide) {
                            Row(modifier = Modifier.fillMaxSize()) {
                                EditorPreviewCanvas(
                                    state = uiState,
                                    isScrubbingStraighten = isScrubbingStraighten,
                                    createGpuEffect = createGpuEffectWithSize,
                                    onHoldCompareChanged = onHoldCompareChanged,
                                    onBeginGeometryGesture = onBeginGeometryGesture,
                                    onPreviewCropRect = onPreviewCropRect,
                                    onCommitGeometryGesture = onCommitGeometryGesture,
                                    onAddHealSpot = onAddHealSpot,
                                    onBeginRetouchGesture = onBeginRetouchGesture,
                                    onPreviewMoveHealPin = onPreviewMoveHealPin,
                                    onCommitRetouchGesture = onCommitRetouchGesture,
                                    onAddRedEyeSpot = onAddRedEyeSpot,
                                    onAddSmoothStroke = onAddSmoothStroke,
                                    onAddMaskPromptPoint = onAddMaskPromptPoint,
                                    onCommitMaskStroke = onCommitMaskStroke,
                                    onTapLensBlurFocusPoint = onTapLensBlurFocusPoint,
                                    onToggleShadowClipping = onToggleShadowClipping,
                                    onToggleHighlightClipping = onToggleHighlightClipping,
                                    modifier = Modifier
                                        .weight(1.35f)
                                        .fillMaxHeight(),
                                )
                                VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                                EditorControlPanel(
                                    state = uiState,
                                    onSelectCategory = onSelectCategory,
                                    onSelectParameter = onSelectParameter,
                                    onSliderPreview = onSliderPreview,
                                    onSliderCommit = onSliderCommit,
                                    onResetParameter = onResetParameter,
                                    onPreviewStraighten = onPreviewStraighten,
                                    onPreviewPerspective = onPreviewPerspective,
                                    onCommitGeometryGesture = onCommitGeometryGesture,
                                    onStraightenScrubChanged = onStraightenScrubChanged,
                                    onSelectAspectRatio = onSelectAspectRatio,
                                    onToggleAspectOrientation = onToggleAspectOrientation,
                                    onRotateCounterClockwise = onRotateCounterClockwise,
                                    onRotateClockwise = onRotateClockwise,
                                    onFlipHorizontal = onFlipHorizontal,
                                    onFlipVertical = onFlipVertical,
                                    onResetCrop = onResetCrop,
                                    onSelectCurveChannel = onSelectCurveChannel,
                                    onBeginCurveGesture = onBeginCurveGesture,
                                    onPreviewToneCurves = onPreviewToneCurves,
                                    onCommitCurveGesture = onCommitCurveGesture,
                                    onAddCurvePoint = onAddCurvePoint,
                                    onRemoveCurvePoint = onRemoveCurvePoint,
                                    onResetCurveChannel = onResetCurveChannel,
                                    onResetAllCurves = onResetAllCurves,
                                    onSelectHslBand = onSelectHslBand,
                                    onPreviewHslBand = onPreviewHslBand,
                                    onCommitHslGesture = onCommitHslGesture,
                                    onResetHslBand = onResetHslBand,
                                    onResetAllHsl = onResetAllHsl,
                                    onSelectGradingZone = onSelectGradingZone,
                                    onPreviewGradingWheel = onPreviewGradingWheel,
                                    onPreviewGradingLuminance = onPreviewGradingLuminance,
                                    onPreviewGradingBlending = onPreviewGradingBlending,
                                    onPreviewGradingBalance = onPreviewGradingBalance,
                                    onCommitGradingGesture = onCommitGradingGesture,
                                    onResetGradingZone = onResetGradingZone,
                                    onResetAllGrading = onResetAllGrading,
                                    onPreviewDetail = onPreviewDetail,
                                    onCommitDetailGesture = onCommitDetailGesture,
                                    onResetDetail = onResetDetail,
                                    onPreviewEffects = onPreviewEffects,
                                    onCommitEffectsGesture = onCommitEffectsGesture,
                                    onResetPresence = onResetPresence,
                                    onResetFilmFx = onResetFilmFx,
                                    onResetEffects = onResetEffects,
                                    onToggleChromaticAberration = onToggleChromaticAberration,
                                    onToggleLensCorrection = onToggleLensCorrection,
                                    onPreviewOptics = onPreviewOptics,
                                    onCommitOpticsGesture = onCommitOpticsGesture,
                                    onResetOptics = onResetOptics,
                                    onSelectPreset = onSelectPreset,
                                    onPreviewPresetAmount = onPreviewPresetAmount,
                                    onCommitPresetAmount = onCommitPresetAmount,
                                    onCreatePreset = onCreatePreset,
                                    onRenamePreset = onRenamePreset,
                                    onDeletePreset = onDeletePreset,
                                    onExportPreset = onExportPreset,
                                    onImportPresetClick = onImportPresetClick,
                                    onSelectRetouchTool = onSelectRetouchTool,
                                    onUpdateRetouchSize = onUpdateRetouchSize,
                                    onUpdateRetouchFeather = onUpdateRetouchFeather,
                                    onUpdateRetouchSecondary = onUpdateRetouchSecondary,
                                    onToggleShowRetouchPins = onToggleShowRetouchPins,
                                    onUndoLastRetouchForTool = onUndoLastRetouchForTool,
                                    onResetRetouch = onResetRetouch,
                                    onRunAutoEnhance = onRunAutoEnhance,
                                    onPreviewAutoStrength = onPreviewAutoStrength,
                                    onCommitAutoStrength = onCommitAutoStrength,
                                    onSelectMaskTarget = onSelectMaskTarget,
                                    onSelectMaskSourceMode = onSelectMaskSourceMode,
                                    onSetObjectTapPositive = onSetObjectTapPositive,
                                    onClearMaskPromptPoints = onClearMaskPromptPoints,
                                    onSelectMaskBrushMode = onSelectMaskBrushMode,
                                    onMaskBrushSizeChange = onMaskBrushSizeChange,
                                    onUndoLastMaskStroke = onUndoLastMaskStroke,
                                    onClearMaskStrokes = onClearMaskStrokes,
                                    onPreviewMasking = onPreviewMasking,
                                    onCommitMasking = onCommitMasking,
                                    onToggleMaskOverlay = onToggleMaskOverlay,
                                    onResetMasking = onResetMasking,
                                    onSelectFaceIndex = onSelectFaceIndex,
                                    onPreviewFaceReshape = onPreviewFaceReshape,
                                    onCommitFaceReshape = onCommitFaceReshape,
                                    onResetFaceReshape = onResetFaceReshape,
                                    onSelectVisionToneMapper = onSelectVisionToneMapper,
                                    onSelectVisionLookProfile = onSelectVisionLookProfile,
                                    onPreviewVision = onPreviewVision,
                                    onCommitVision = onCommitVision,
                                    onPickVisionReference = onPickVisionReference,
                                    onClearVisionReference = onClearVisionReference,
                                    onImportCubeLut = onImportCubeLut,
                                    onClearCubeLut = onClearCubeLut,
                                    onExportCubeLut = onExportCubeLut,
                                    onResetVision = onResetVision,
                                    onPreviewLensBlur = onPreviewLensBlur,
                                    onCommitLensBlur = onCommitLensBlur,
                                    onSelectBokehApertureShape = onSelectBokehApertureShape,
                                    onToggleDepthMapOverlay = onToggleDepthMapOverlay,
                                    onResetLensBlur = onResetLensBlur,
                                    onSelectFrameStyle = onSelectFrameStyle,
                                    onToggleFrameMetadata = onToggleFrameMetadata,
                                    onResetFrame = onResetFrame,
                                    onApplyWatermark = onApplyWatermark,
                                    onPreviewWatermark = onPreviewWatermark,
                                    onCommitWatermark = onCommitWatermark,
                                    onPickWatermarkLogo = onPickWatermarkLogo,
                                    onResetWatermark = onResetWatermark,
                                    isLandscapeWide = true,
                                    newFloatingBarEnabled = newFloatingBarEnabled,
                                    hardwareAccelerationEnabled = hardwareAccelerationEnabled,
                                    isTransitioning = isTransitioning,
                                    modifier = Modifier
                                        .width(336.dp)
                                        .fillMaxHeight(),
                                )
                            }
                        } else {
                            Column(modifier = Modifier.fillMaxSize()) {
                                EditorPreviewCanvas(
                                    state = uiState,
                                    isScrubbingStraighten = isScrubbingStraighten,
                                    createGpuEffect = createGpuEffectWithSize,
                                    onHoldCompareChanged = onHoldCompareChanged,
                                    onBeginGeometryGesture = onBeginGeometryGesture,
                                    onPreviewCropRect = onPreviewCropRect,
                                    onCommitGeometryGesture = onCommitGeometryGesture,
                                    onAddHealSpot = onAddHealSpot,
                                    onBeginRetouchGesture = onBeginRetouchGesture,
                                    onPreviewMoveHealPin = onPreviewMoveHealPin,
                                    onCommitRetouchGesture = onCommitRetouchGesture,
                                    onAddRedEyeSpot = onAddRedEyeSpot,
                                    onAddSmoothStroke = onAddSmoothStroke,
                                    onAddMaskPromptPoint = onAddMaskPromptPoint,
                                    onCommitMaskStroke = onCommitMaskStroke,
                                    onTapLensBlurFocusPoint = onTapLensBlurFocusPoint,
                                    onToggleShadowClipping = onToggleShadowClipping,
                                    onToggleHighlightClipping = onToggleHighlightClipping,
                                    modifier = Modifier
                                        .weight(1f)
                                        .fillMaxWidth(),
                                )
                                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                                EditorControlPanel(
                                    state = uiState,
                                    onSelectCategory = onSelectCategory,
                                    onSelectParameter = onSelectParameter,
                                    onSliderPreview = onSliderPreview,
                                    onSliderCommit = onSliderCommit,
                                    onResetParameter = onResetParameter,
                                    onPreviewStraighten = onPreviewStraighten,
                                    onPreviewPerspective = onPreviewPerspective,
                                    onCommitGeometryGesture = onCommitGeometryGesture,
                                    onStraightenScrubChanged = onStraightenScrubChanged,
                                    onSelectAspectRatio = onSelectAspectRatio,
                                    onToggleAspectOrientation = onToggleAspectOrientation,
                                    onRotateCounterClockwise = onRotateCounterClockwise,
                                    onRotateClockwise = onRotateClockwise,
                                    onFlipHorizontal = onFlipHorizontal,
                                    onFlipVertical = onFlipVertical,
                                    onResetCrop = onResetCrop,
                                    onSelectCurveChannel = onSelectCurveChannel,
                                    onBeginCurveGesture = onBeginCurveGesture,
                                    onPreviewToneCurves = onPreviewToneCurves,
                                    onCommitCurveGesture = onCommitCurveGesture,
                                    onAddCurvePoint = onAddCurvePoint,
                                    onRemoveCurvePoint = onRemoveCurvePoint,
                                    onResetCurveChannel = onResetCurveChannel,
                                    onResetAllCurves = onResetAllCurves,
                                    onSelectHslBand = onSelectHslBand,
                                    onPreviewHslBand = onPreviewHslBand,
                                    onCommitHslGesture = onCommitHslGesture,
                                    onResetHslBand = onResetHslBand,
                                    onResetAllHsl = onResetAllHsl,
                                    onSelectGradingZone = onSelectGradingZone,
                                    onPreviewGradingWheel = onPreviewGradingWheel,
                                    onPreviewGradingLuminance = onPreviewGradingLuminance,
                                    onPreviewGradingBlending = onPreviewGradingBlending,
                                    onPreviewGradingBalance = onPreviewGradingBalance,
                                    onCommitGradingGesture = onCommitGradingGesture,
                                    onResetGradingZone = onResetGradingZone,
                                    onResetAllGrading = onResetAllGrading,
                                    onPreviewDetail = onPreviewDetail,
                                    onCommitDetailGesture = onCommitDetailGesture,
                                    onResetDetail = onResetDetail,
                                    onPreviewEffects = onPreviewEffects,
                                    onCommitEffectsGesture = onCommitEffectsGesture,
                                    onResetPresence = onResetPresence,
                                    onResetFilmFx = onResetFilmFx,
                                    onResetEffects = onResetEffects,
                                    onToggleChromaticAberration = onToggleChromaticAberration,
                                    onToggleLensCorrection = onToggleLensCorrection,
                                    onPreviewOptics = onPreviewOptics,
                                    onCommitOpticsGesture = onCommitOpticsGesture,
                                    onResetOptics = onResetOptics,
                                    onSelectPreset = onSelectPreset,
                                    onPreviewPresetAmount = onPreviewPresetAmount,
                                    onCommitPresetAmount = onCommitPresetAmount,
                                    onCreatePreset = onCreatePreset,
                                    onRenamePreset = onRenamePreset,
                                    onDeletePreset = onDeletePreset,
                                    onExportPreset = onExportPreset,
                                    onImportPresetClick = onImportPresetClick,
                                    onSelectRetouchTool = onSelectRetouchTool,
                                    onUpdateRetouchSize = onUpdateRetouchSize,
                                    onUpdateRetouchFeather = onUpdateRetouchFeather,
                                    onUpdateRetouchSecondary = onUpdateRetouchSecondary,
                                    onToggleShowRetouchPins = onToggleShowRetouchPins,
                                    onUndoLastRetouchForTool = onUndoLastRetouchForTool,
                                    onResetRetouch = onResetRetouch,
                                    onRunAutoEnhance = onRunAutoEnhance,
                                    onPreviewAutoStrength = onPreviewAutoStrength,
                                    onCommitAutoStrength = onCommitAutoStrength,
                                    onSelectMaskTarget = onSelectMaskTarget,
                                    onSelectMaskSourceMode = onSelectMaskSourceMode,
                                    onSetObjectTapPositive = onSetObjectTapPositive,
                                    onClearMaskPromptPoints = onClearMaskPromptPoints,
                                    onSelectMaskBrushMode = onSelectMaskBrushMode,
                                    onMaskBrushSizeChange = onMaskBrushSizeChange,
                                    onUndoLastMaskStroke = onUndoLastMaskStroke,
                                    onClearMaskStrokes = onClearMaskStrokes,
                                    onPreviewMasking = onPreviewMasking,
                                    onCommitMasking = onCommitMasking,
                                    onToggleMaskOverlay = onToggleMaskOverlay,
                                    onResetMasking = onResetMasking,
                                    onSelectFaceIndex = onSelectFaceIndex,
                                    onPreviewFaceReshape = onPreviewFaceReshape,
                                    onCommitFaceReshape = onCommitFaceReshape,
                                    onResetFaceReshape = onResetFaceReshape,
                                    onSelectVisionToneMapper = onSelectVisionToneMapper,
                                    onSelectVisionLookProfile = onSelectVisionLookProfile,
                                    onPreviewVision = onPreviewVision,
                                    onCommitVision = onCommitVision,
                                    onPickVisionReference = onPickVisionReference,
                                    onClearVisionReference = onClearVisionReference,
                                    onImportCubeLut = onImportCubeLut,
                                    onClearCubeLut = onClearCubeLut,
                                    onExportCubeLut = onExportCubeLut,
                                    onResetVision = onResetVision,
                                    onPreviewLensBlur = onPreviewLensBlur,
                                    onCommitLensBlur = onCommitLensBlur,
                                    onSelectBokehApertureShape = onSelectBokehApertureShape,
                                    onToggleDepthMapOverlay = onToggleDepthMapOverlay,
                                    onResetLensBlur = onResetLensBlur,
                                    onSelectFrameStyle = onSelectFrameStyle,
                                    onToggleFrameMetadata = onToggleFrameMetadata,
                                    onResetFrame = onResetFrame,
                                    onApplyWatermark = onApplyWatermark,
                                    onPreviewWatermark = onPreviewWatermark,
                                    onCommitWatermark = onCommitWatermark,
                                    onPickWatermarkLogo = onPickWatermarkLogo,
                                    onResetWatermark = onResetWatermark,
                                    isLandscapeWide = false,
                                    newFloatingBarEnabled = newFloatingBarEnabled,
                                    hardwareAccelerationEnabled = hardwareAccelerationEnabled,
                                    isTransitioning = isTransitioning,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                        }
                    }

                    ExportBottomSheet(
                        exportState = uiState.exportState,
                        onDismiss = onDismissExport,
                        onUpdateFormat = onUpdateExportFormat,
                        onUpdateQuality = onUpdateExportQuality,
                        onSelectOriginalResolution = onSelectOriginalResolution,
                        onSelectLongEdgeResolution = onSelectLongEdgeResolution,
                        onSelectCustomResolutionMode = onSelectCustomResolutionMode,
                        onUpdateCustomWidth = onUpdateCustomWidth,
                        onUpdateCustomHeight = onUpdateCustomHeight,
                        onUpdateColorSpace = onUpdateExportColorSpace,
                        onUpdateDynamicRange = onUpdateExportDynamicRange,
                        onUpdateIncludeMetadata = onUpdateIncludeMetadata,
                        onUpdateIncludeLocation = onUpdateIncludeLocation,
                        onStartExport = onStartExport,
                        onCancelExport = onCancelExport,
                        isExternalEdit = isExternalEdit,
                        onReturnExternalEditResult = { result ->
                            result.externalResultUri?.let { uri ->
                                val mime = if (result.dynamicRange == ExportDynamicRange.HDR_10BIT) {
                                    "image/heic"
                                } else {
                                    result.format.mimeType
                                }
                                onReturnExternalEditResult(uri, mime)
                            }
                        },
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun EditorTopBar(
    photoName: String?,
    showActions: Boolean,
    canUndo: Boolean,
    canRedo: Boolean,
    isComparingOriginal: Boolean,
    showHistogram: Boolean,
    hasAdjustments: Boolean,
    onNavigateBack: () -> Unit,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    onToggleCompare: () -> Unit,
    onToggleHistogram: () -> Unit,
    onResetAll: () -> Unit,
    onOpenExport: () -> Unit,
) {
    TopAppBar(
        colors = TopAppBarDefaults.topAppBarColors(
            containerColor = MaterialTheme.colorScheme.background,
            titleContentColor = MaterialTheme.colorScheme.onBackground,
            navigationIconContentColor = MaterialTheme.colorScheme.onBackground,
            actionIconContentColor = MaterialTheme.colorScheme.onBackground,
        ),
        navigationIcon = {
            val backInteraction = remember { MutableInteractionSource() }
            IconButton(
                onClick = onNavigateBack,
                interactionSource = backInteraction,
                modifier = Modifier.bounceScale(backInteraction),
            ) {
                Icon(
                    painter = painterResource(id = R.drawable.ic_arrow_back),
                    contentDescription = stringResource(id = R.string.editor_back_content_description),
                )
            }
        },
        title = {
            if (showActions && photoName != null) {
                Text(
                    text = photoName,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        },
        actions = {
            if (showActions) {
                val undoInteraction = remember { MutableInteractionSource() }
                IconButton(
                    onClick = onUndo,
                    enabled = canUndo,
                    interactionSource = undoInteraction,
                    modifier = Modifier.bounceScale(undoInteraction, enabled = canUndo),
                ) {
                    Icon(
                        painter = painterResource(id = R.drawable.ic_undo),
                        contentDescription = stringResource(id = R.string.editor_undo_content_description),
                        tint = actionTint(enabled = canUndo),
                    )
                }
                val redoInteraction = remember { MutableInteractionSource() }
                IconButton(
                    onClick = onRedo,
                    enabled = canRedo,
                    interactionSource = redoInteraction,
                    modifier = Modifier.bounceScale(redoInteraction, enabled = canRedo),
                ) {
                    Icon(
                        painter = painterResource(id = R.drawable.ic_redo),
                        contentDescription = stringResource(id = R.string.editor_redo_content_description),
                        tint = actionTint(enabled = canRedo),
                    )
                }
                val histogramInteraction = remember { MutableInteractionSource() }
                IconButton(
                    onClick = onToggleHistogram,
                    interactionSource = histogramInteraction,
                    modifier = Modifier
                        .bounceScale(histogramInteraction)
                        .testTag("editor_histogram_toggle"),
                ) {
                    Icon(
                        painter = painterResource(id = R.drawable.ic_histogram),
                        contentDescription = stringResource(id = R.string.editor_histogram_content_description),
                        tint = if (showHistogram) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onBackground
                        },
                    )
                }
                val compareInteraction = remember { MutableInteractionSource() }
                IconButton(
                    onClick = onToggleCompare,
                    interactionSource = compareInteraction,
                    modifier = Modifier.bounceScale(compareInteraction),
                ) {
                    Icon(
                        painter = painterResource(id = R.drawable.ic_compare),
                        contentDescription = stringResource(id = R.string.editor_compare_content_description),
                        tint = if (isComparingOriginal) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onBackground
                        },
                    )
                }
                val resetInteraction = remember { MutableInteractionSource() }
                IconButton(
                    onClick = onResetAll,
                    enabled = hasAdjustments,
                    interactionSource = resetInteraction,
                    modifier = Modifier.bounceScale(resetInteraction, enabled = hasAdjustments),
                ) {
                    Icon(
                        painter = painterResource(id = R.drawable.ic_reset),
                        contentDescription = stringResource(id = R.string.editor_reset_all_content_description),
                        tint = actionTint(enabled = hasAdjustments),
                    )
                }
                val exportInteraction = remember { MutableInteractionSource() }
                IconButton(
                    onClick = onOpenExport,
                    interactionSource = exportInteraction,
                    modifier = Modifier.bounceScale(exportInteraction),
                ) {
                    Icon(
                        painter = painterResource(id = R.drawable.ic_export),
                        contentDescription = stringResource(id = R.string.editor_export_content_description),
                        tint = MaterialTheme.colorScheme.onBackground,
                    )
                }
            }
        },
    )
}

@Composable
private fun actionTint(enabled: Boolean): Color =
    if (enabled) {
        MaterialTheme.colorScheme.onBackground
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.38f)
    }

@Composable
private fun EditorLoadingState() {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        CircularProgressIndicator(
            modifier = Modifier.size(28.dp),
            strokeWidth = 2.dp,
            color = MaterialTheme.colorScheme.primary,
        )
        Spacer(modifier = Modifier.height(16.dp))
        Text(
            text = stringResource(id = R.string.editor_loading),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun EditorErrorState(
    error: ImageProcessingError,
    onRetry: () -> Unit,
) {
    val detailRes = when (error) {
        ImageProcessingError.SOURCE_UNREADABLE -> R.string.editor_error_unreadable
        ImageProcessingError.UNSUPPORTED_FORMAT -> R.string.editor_error_unsupported
        ImageProcessingError.DECODE_FAILED -> R.string.editor_error_decode
        ImageProcessingError.OUT_OF_MEMORY -> R.string.editor_error_memory
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(
            painter = painterResource(id = R.drawable.ic_broken_image),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(36.dp),
        )
        Spacer(modifier = Modifier.height(16.dp))
        Text(
            text = stringResource(id = R.string.editor_error_title),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onBackground,
            textAlign = TextAlign.Center,
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = stringResource(id = detailRes),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.widthIn(max = 300.dp),
        )
        Spacer(modifier = Modifier.height(20.dp))
        OutlinedButton(
            onClick = onRetry,
            shape = RoundedCornerShape(8.dp),
        ) {
            Text(
                text = stringResource(id = R.string.editor_retry),
                style = MaterialTheme.typography.labelMedium,
            )
        }
    }
}

@Composable
private fun EditorPreviewCanvas(
    state: PhotoEditorUiState.Ready,
    isScrubbingStraighten: Boolean,
    createGpuEffect: (EditAdjustments, Int, Int) -> RenderEffect?,
    onHoldCompareChanged: (Boolean) -> Unit,
    onBeginGeometryGesture: () -> Unit,
    onPreviewCropRect: (CropRect) -> Unit,
    onCommitGeometryGesture: () -> Unit,
    onAddHealSpot: (NormalizedPoint) -> Unit,
    onBeginRetouchGesture: () -> Unit,
    onPreviewMoveHealPin: (String, Boolean, NormalizedPoint) -> Unit,
    onCommitRetouchGesture: () -> Unit,
    onAddRedEyeSpot: (NormalizedPoint) -> Unit,
    onAddSmoothStroke: (List<NormalizedPoint>) -> Unit,
    onAddMaskPromptPoint: (Float, Float) -> Unit,
    onCommitMaskStroke: (List<NormalizedPoint>) -> Unit,
    onTapLensBlurFocusPoint: (Float, Float) -> Unit,
    onToggleShadowClipping: () -> Unit,
    onToggleHighlightClipping: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val showOriginal = state.isComparingOriginal
    val hasTonalEdits = state.adjustments.hasTonalOrColorChanges
    val hasCpuGlobalEdits = state.adjustments.hasVisionChanges || state.adjustments.hasLensBlurChanges
    val hasLocalLayerEdits = state.adjustments.hasRetouchChanges ||
        state.adjustments.hasFaceReshapeChanges ||
        state.adjustments.hasMaskingChanges
    val hasPerspective = state.adjustments.geometry.hasPerspective
    var renderSize by remember { mutableStateOf(IntSize.Zero) }
    var viewportSize by remember { mutableStateOf(IntSize.Zero) }
    // Read zoomScale / panOffset exclusively inside graphicsLayer & derivedStateOf for zero-recomp 60 FPS gestures.
    val zoomScale = remember { mutableFloatStateOf(1f) }
    val panOffset = remember { mutableStateOf(Offset.Zero) }
    val isPaintingStrokeRef = remember { booleanArrayOf(false) }

    val showResetZoom by remember {
        derivedStateOf { zoomScale.floatValue > 1.05f }
    }

    LaunchedEffect(state.selectedCategory) {
        isPaintingStrokeRef[0] = false
        if (state.selectedCategory == AdjustmentCategory.CROP) {
            zoomScale.floatValue = 1f
            panOffset.value = Offset.Zero
        }
    }

    val displayBitmap = remember(
        state.sourceBitmap,
        state.cpuPreviewFrame,
        state.retouchedPreviewFrame,
        state.perspectivePreviewFrame,
        showOriginal,
        hasTonalEdits,
        hasCpuGlobalEdits,
        hasLocalLayerEdits,
        hasPerspective,
        state.activeBackend,
    ) {
        when {
            showOriginal -> state.sourceBitmap
            hasPerspective && state.perspectivePreviewFrame != null -> state.perspectivePreviewFrame.bitmap
            hasCpuGlobalEdits -> state.cpuPreviewFrame?.bitmap ?: state.sourceBitmap
            state.activeBackend == RenderBackend.CPU_FLOAT ->
                if (hasTonalEdits || hasLocalLayerEdits) {
                    state.cpuPreviewFrame?.bitmap ?: state.sourceBitmap
                } else {
                    state.sourceBitmap
                }
            hasLocalLayerEdits -> state.retouchedPreviewFrame?.bitmap ?: state.sourceBitmap
            else -> state.sourceBitmap
        }
    }

    val safeDisplayBitmap = displayBitmap?.takeIf { !it.isRecycled }
    val imageBitmap = remember(
        safeDisplayBitmap,
        state.cpuPreviewFrame?.revision,
        state.retouchedPreviewFrame?.revision,
        state.perspectivePreviewFrame?.revision,
        showOriginal,
        hasTonalEdits,
        hasCpuGlobalEdits,
        hasLocalLayerEdits,
        hasPerspective,
    ) {
        safeDisplayBitmap?.asImageBitmap()
    }
    val maskOverlayImage = remember(state.maskOverlayBitmap) {
        state.maskOverlayBitmap?.takeIf { !it.isRecycled }?.asImageBitmap()
    }
    val depthOverlayImage = remember(state.depthOverlayBitmap) {
        state.depthOverlayBitmap?.takeIf { !it.isRecycled }?.asImageBitmap()
    }
    val clippingOverlayImage = remember(state.clippingOverlayFrame, state.clippingOverlayFrame?.revision) {
        state.clippingOverlayFrame?.bitmap?.takeIf { !it.isRecycled }?.asImageBitmap()
    }

    val composeRenderEffect = remember(
        state.adjustments,
        state.workingColorSpace,
        showOriginal,
        hasTonalEdits,
        hasCpuGlobalEdits,
        state.activeBackend,
        renderSize,
    ) {
        if (
            !showOriginal &&
            hasTonalEdits &&
            !hasCpuGlobalEdits &&
            state.activeBackend == RenderBackend.GPU_AGSL &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
        ) {
            createGpuEffect(
                state.adjustments,
                renderSize.width,
                renderSize.height,
            )?.asComposeRenderEffect()
        } else {
            null
        }
    }

    val previewSrcW = safeDisplayBitmap?.width ?: state.sourceWidth
    val previewSrcH = safeDisplayBitmap?.height ?: state.sourceHeight
    val isCropMode = state.selectedCategory == AdjustmentCategory.CROP
    val isRetouchMode = state.selectedCategory == AdjustmentCategory.RETOUCH
    val isMaskingMode = state.selectedCategory == AdjustmentCategory.MASKING
    val isLensBlurMode = state.selectedCategory == AdjustmentCategory.LENS_BLUR
    val isOverlayPaintingMode = isRetouchMode || isMaskingMode
    val canDoubleTapAndCompare = !isCropMode && !isOverlayPaintingMode && !isLensBlurMode

    val zoomPanAndCompareModifier = if (!isCropMode) {
        Modifier.pointerInput(isOverlayPaintingMode, isLensBlurMode) {
            var lastTapTimeMs = 0L
            var lastTapPos = Offset.Zero
            val doubleTapTimeout = viewConfiguration.doubleTapTimeoutMillis
            val touchSlop = viewConfiguration.touchSlop
            val doubleTapSlop = 32.dp.toPx()

            fun clampPan(rawPan: Offset, zoom: Float): Offset {
                if (zoom <= 1.01f) return Offset.Zero
                val boundW = (renderSize.width.takeIf { it > 0 } ?: viewportSize.width).toFloat()
                val boundH = (renderSize.height.takeIf { it > 0 } ?: viewportSize.height).toFloat()
                val maxPanX = (boundW * (zoom - 1f) * 0.5f).coerceAtLeast(0f)
                val maxPanY = (boundH * (zoom - 1f) * 0.5f).coerceAtLeast(0f)
                return Offset(
                    x = rawPan.x.coerceIn(-maxPanX, maxPanX),
                    y = rawPan.y.coerceIn(-maxPanY, maxPanY),
                )
            }

            awaitEachGesture {
                val firstDown = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                val startPos = firstDown.position
                val startTime = firstDown.uptimeMillis
                var holdCompareActive = false
                var movedBeyondSlop = false
                var multiTouchUsed = false

                // Wait briefly for long-press compare only in non-overlay modes while unzoomed
                if (canDoubleTapAndCompare && zoomScale.floatValue <= 1.02f) {
                    var releasedEarly = false
                    var releaseUptimeMs = startTime
                    var eventToConsume: androidx.compose.ui.input.pointer.PointerEvent? = null
                    val timedOut = withTimeoutOrNull(260L) {
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            val pressedCount = event.changes.count { it.pressed }
                            if (pressedCount == 0) {
                                releasedEarly = true
                                releaseUptimeMs = event.changes.firstOrNull()?.uptimeMillis ?: startTime
                                eventToConsume = event
                                return@withTimeoutOrNull false
                            }
                            if (pressedCount >= 2) {
                                multiTouchUsed = true
                                return@withTimeoutOrNull false
                            }
                            val ch = event.changes.firstOrNull { it.id == firstDown.id } ?: event.changes.first()
                            if ((ch.position - startPos).getDistance() > touchSlop) {
                                movedBeyondSlop = true
                                return@withTimeoutOrNull false
                            }
                        }
                        @Suppress("UNREACHABLE_CODE")
                        false
                    }
                    if (timedOut == null) {
                        holdCompareActive = true
                        onHoldCompareChanged(true)
                    } else if (releasedEarly) {
                        val isDoubleTap = (releaseUptimeMs - lastTapTimeMs) <= doubleTapTimeout &&
                            (startPos - lastTapPos).getDistance() <= doubleTapSlop
                        if (isDoubleTap) {
                            val currentZoom = zoomScale.floatValue
                            if (currentZoom > 1.15f) {
                                zoomScale.floatValue = 1f
                                panOffset.value = Offset.Zero
                            } else {
                                val nextZoom = 2.5f
                                zoomScale.floatValue = nextZoom
                                val cx = viewportSize.width * 0.5f
                                val cy = viewportSize.height * 0.5f
                                val focusShift = Offset(
                                    x = (cx - startPos.x) * (nextZoom - 1f),
                                    y = (cy - startPos.y) * (nextZoom - 1f),
                                )
                                panOffset.value = clampPan(focusShift, nextZoom)
                            }
                            eventToConsume?.changes?.forEach { it.consume() }
                            lastTapTimeMs = 0L
                        } else {
                            lastTapTimeMs = releaseUptimeMs
                            lastTapPos = startPos
                        }
                        return@awaitEachGesture
                    }
                }

                try {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val pressedCount = event.changes.count { it.pressed }
                        if (pressedCount == 0) {
                            if (canDoubleTapAndCompare && !movedBeyondSlop && !multiTouchUsed && !holdCompareActive) {
                                val upTime = event.changes.firstOrNull()?.uptimeMillis ?: startTime
                                val isDoubleTap = (upTime - lastTapTimeMs) <= doubleTapTimeout &&
                                    (startPos - lastTapPos).getDistance() <= doubleTapSlop
                                if (isDoubleTap) {
                                    val nextZoom = if (zoomScale.floatValue > 1.15f) 1f else 2.5f
                                    zoomScale.floatValue = nextZoom
                                    panOffset.value = if (nextZoom <= 1.02f) {
                                        Offset.Zero
                                    } else {
                                        val cx = viewportSize.width * 0.5f
                                        val cy = viewportSize.height * 0.5f
                                        clampPan(
                                            Offset((cx - startPos.x) * (nextZoom - 1f), (cy - startPos.y) * (nextZoom - 1f)),
                                            nextZoom,
                                        )
                                    }
                                    event.changes.forEach { it.consume() }
                                    lastTapTimeMs = 0L
                                } else {
                                    lastTapTimeMs = upTime
                                    lastTapPos = startPos
                                }
                            }
                            break
                        }

                        if (!isPaintingStrokeRef[0]) {
                            if (pressedCount >= 2) {
                                multiTouchUsed = true
                                if (holdCompareActive) {
                                    holdCompareActive = false
                                    onHoldCompareChanged(false)
                                }
                                val zoomChange = event.calculateZoom()
                                val panChange = event.calculatePan()
                                val nextZoom = (zoomScale.floatValue * zoomChange).coerceIn(1f, 6f)
                                zoomScale.floatValue = nextZoom
                                panOffset.value = clampPan(panOffset.value + panChange, nextZoom)
                                event.changes.forEach { it.consume() }
                            } else if (!isOverlayPaintingMode && !isLensBlurMode) {
                                val ch = event.changes.firstOrNull { it.id == firstDown.id } ?: event.changes.first()
                                if ((ch.position - startPos).getDistance() > touchSlop) {
                                    movedBeyondSlop = true
                                }
                                if (movedBeyondSlop && zoomScale.floatValue > 1.02f) {
                                    if (holdCompareActive) {
                                        holdCompareActive = false
                                        onHoldCompareChanged(false)
                                    }
                                    val delta = ch.position - ch.previousPosition
                                    panOffset.value = clampPan(panOffset.value + delta, zoomScale.floatValue)
                                    ch.consume()
                                }
                            }
                        }
                    }
                } finally {
                    if (holdCompareActive) {
                        onHoldCompareChanged(false)
                    }
                }
            }
        }
    } else {
        Modifier
    }

    Box(
        modifier = modifier
            .background(MaterialTheme.colorScheme.background)
            .padding(8.dp)
            .clipToBounds()
            .onSizeChanged { viewportSize = it }
            .then(zoomPanAndCompareModifier),
        contentAlignment = Alignment.Center,
    ) {
        if (imageBitmap != null) {
            when {
                showOriginal -> {
                    Image(
                        bitmap = imageBitmap,
                        contentDescription = state.photoName,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                val z = zoomScale.floatValue
                                scaleX = z
                                scaleY = z
                                translationX = panOffset.value.x
                                translationY = panOffset.value.y
                            },
                    )
                }
                isCropMode -> {
                    CropOverlay(
                        sourceWidth = previewSrcW,
                        sourceHeight = previewSrcH,
                        geometry = state.adjustments.geometry,
                        isScrubbingStraighten = isScrubbingStraighten,
                        onBeginGesture = onBeginGeometryGesture,
                        onPreviewCropRect = onPreviewCropRect,
                        onCommitGesture = onCommitGeometryGesture,
                        modifier = Modifier.fillMaxSize(),
                    ) { imgModifier ->
                        Image(
                            bitmap = imageBitmap,
                            contentDescription = state.photoName,
                            contentScale = ContentScale.FillBounds,
                            modifier = imgModifier
                                .onSizeChanged { renderSize = it }
                                .graphicsLayer {
                                    renderEffect = composeRenderEffect
                                },
                        )
                    }
                }
                else -> {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                val z = zoomScale.floatValue
                                scaleX = z
                                scaleY = z
                                translationX = panOffset.value.x
                                translationY = panOffset.value.y
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        val clippingActive = !showOriginal &&
                            state.showHistogram &&
                            (state.showShadowClipping || state.showHighlightClipping) &&
                            clippingOverlayImage != null

                        PhotoFramePreviewWrapper(
                            sourceWidth = previewSrcW,
                            sourceHeight = previewSrcH,
                            geometry = state.adjustments.geometry,
                            frame = state.adjustments.frame,
                            caption = state.exifFrameCaption,
                            modifier = Modifier.fillMaxSize(),
                        ) { framedSlotModifier ->
                            CroppedImagePreview(
                                sourceWidth = previewSrcW,
                                sourceHeight = previewSrcH,
                                geometry = state.adjustments.geometry,
                                viewportOverlay = {
                                    if (!showOriginal && state.adjustments.hasWatermarkChanges) {
                                        WatermarkOverlay(
                                            watermark = state.adjustments.watermark,
                                            logoBitmap = state.watermarkLogoBitmap,
                                            modifier = Modifier.fillMaxSize(),
                                        )
                                    }
                                },
                                modifier = framedSlotModifier,
                            ) { imgModifier ->
                                val imageContent: @Composable () -> Unit = {
                                    Box(modifier = Modifier.fillMaxSize()) {
                                        Image(
                                            bitmap = imageBitmap,
                                            contentDescription = state.photoName,
                                            contentScale = ContentScale.Fit,
                                            modifier = Modifier
                                                .fillMaxSize()
                                                .onSizeChanged { renderSize = it }
                                                .graphicsLayer {
                                                    renderEffect = composeRenderEffect
                                                },
                                        )
                                        if (clippingActive && clippingOverlayImage != null) {
                                            Image(
                                                bitmap = clippingOverlayImage,
                                                contentDescription = null,
                                                contentScale = ContentScale.FillBounds,
                                                modifier = Modifier.fillMaxSize(),
                                            )
                                        }
                                    }
                                }
                                if (isRetouchMode) {
                                    RetouchOverlay(
                                        retouch = state.adjustments.retouch,
                                        selectedTool = state.selectedRetouchTool,
                                        smoothRadius = state.smoothSize,
                                        showPins = state.showRetouchPins,
                                        onAddHealSpot = onAddHealSpot,
                                        onBeginRetouchGesture = onBeginRetouchGesture,
                                        onPreviewMoveHealPin = onPreviewMoveHealPin,
                                        onCommitRetouchGesture = onCommitRetouchGesture,
                                        onAddRedEyeSpot = onAddRedEyeSpot,
                                        onAddSmoothStroke = onAddSmoothStroke,
                                        onStrokeActiveChanged = { active -> isPaintingStrokeRef[0] = active },
                                        modifier = imgModifier,
                                        content = imageContent,
                                    )
                                } else if (isMaskingMode) {
                                    MaskingOverlay(
                                        masking = state.adjustments.masking,
                                        brushMode = state.maskBrushMode,
                                        brushRadius = state.maskBrushSize,
                                        objectTapPositive = state.objectTapPositive,
                                        onAddPromptPoint = onAddMaskPromptPoint,
                                        onCommitBrushStroke = onCommitMaskStroke,
                                        onStrokeActiveChanged = { active -> isPaintingStrokeRef[0] = active },
                                        modifier = imgModifier,
                                    ) {
                                        Box(modifier = Modifier.fillMaxSize()) {
                                            imageContent()
                                            if (state.showMaskOverlay && maskOverlayImage != null) {
                                                Image(
                                                    bitmap = maskOverlayImage,
                                                    contentDescription = null,
                                                    contentScale = ContentScale.FillBounds,
                                                    modifier = Modifier.fillMaxSize(),
                                                )
                                            }
                                        }
                                    }
                                } else if (isLensBlurMode) {
                                    Box(
                                        modifier = imgModifier.pointerInput(Unit) {
                                            detectTapGestures { offset ->
                                                if (size.width > 0 && size.height > 0) {
                                                    val nx = (offset.x / size.width.toFloat()).coerceIn(0f, 1f)
                                                    val ny = (offset.y / size.height.toFloat()).coerceIn(0f, 1f)
                                                    onTapLensBlurFocusPoint(nx, ny)
                                                }
                                            }
                                        },
                                    ) {
                                        imageContent()
                                        if (state.showDepthMapOverlay && depthOverlayImage != null && !showOriginal) {
                                            Image(
                                                bitmap = depthOverlayImage,
                                                contentDescription = null,
                                                contentScale = ContentScale.FillBounds,
                                                modifier = Modifier.fillMaxSize(),
                                            )
                                        }
                                        val fx = state.adjustments.lensBlur.focusPointX
                                        val fy = state.adjustments.lensBlur.focusPointY
                                        if (fx != null && fy != null && !showOriginal) {
                                            Canvas(modifier = Modifier.fillMaxSize()) {
                                                val center = Offset(
                                                    x = fx.coerceIn(0f, 1f) * size.width,
                                                    y = fy.coerceIn(0f, 1f) * size.height,
                                                )
                                                val ringRadius = 18.dp.toPx()
                                                drawCircle(
                                                    color = Color.Black.copy(alpha = 0.55f),
                                                    radius = ringRadius + 1.dp.toPx(),
                                                    center = center,
                                                    style = Stroke(width = 3.dp.toPx()),
                                                )
                                                drawCircle(
                                                    color = Color.White,
                                                    radius = ringRadius,
                                                    center = center,
                                                    style = Stroke(width = 1.75.dp.toPx()),
                                                )
                                                drawCircle(
                                                    color = Color.White,
                                                    radius = 2.5.dp.toPx(),
                                                    center = center,
                                                )
                                            }
                                        }
                                    }
                                } else {
                                    Box(modifier = imgModifier) {
                                        imageContent()
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        if (state.showHistogram) {
            HistogramOverlayCard(
                histogramData = state.histogramData,
                showShadowClipping = state.showShadowClipping,
                showHighlightClipping = state.showHighlightClipping,
                onToggleShadowClipping = onToggleShadowClipping,
                onToggleHighlightClipping = onToggleHighlightClipping,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(6.dp)
                    .zIndex(2f),
            )
        }

        val resetZoomAlpha by animateFloatAsState(
            targetValue = if (showResetZoom) 1f else 0f,
            animationSpec = tween(durationMillis = 160, easing = FastOutSlowInEasing),
            label = "editorResetZoomAlpha",
        )
        if (resetZoomAlpha > 0.01f) {
            FilledTonalButton(
                onClick = {
                    if (showResetZoom) {
                        zoomScale.floatValue = 1f
                        panOffset.value = Offset.Zero
                    }
                },
                enabled = showResetZoom,
                colors = ButtonDefaults.filledTonalButtonColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.88f),
                ),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(8.dp)
                    .zIndex(2f)
                    .graphicsLayer { alpha = resetZoomAlpha },
            ) {
                Text(
                    text = stringResource(id = R.string.editor_retouch_reset_zoom),
                    style = MaterialTheme.typography.labelSmall,
                )
            }
        }

        val originalBadgeAlpha by animateFloatAsState(
            targetValue = if (state.isComparingOriginal) 1f else 0f,
            animationSpec = tween(durationMillis = 160, easing = FastOutSlowInEasing),
            label = "editorOriginalBadgeAlpha",
        )
        if (originalBadgeAlpha > 0.01f) {
            Text(
                text = stringResource(id = R.string.editor_original_badge),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onBackground,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 8.dp)
                    .graphicsLayer {
                        alpha = originalBadgeAlpha
                        translationY = -8.dp.toPx() * (1f - originalBadgeAlpha)
                    }
                    .clip(RoundedCornerShape(6.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.88f))
                    .padding(horizontal = 10.dp, vertical = 4.dp),
            )
        }
    }
}

@Composable
private fun EditorControlPanel(
    state: PhotoEditorUiState.Ready,
    onSelectCategory: (AdjustmentCategory) -> Unit,
    onSelectParameter: (AdjustmentParameter) -> Unit,
    onSliderPreview: (AdjustmentParameter, Float) -> Unit,
    onSliderCommit: () -> Unit,
    onResetParameter: (AdjustmentParameter) -> Unit,
    onPreviewStraighten: (Float) -> Unit,
    onPreviewPerspective: (Float, Float) -> Unit,
    onCommitGeometryGesture: () -> Unit,
    onStraightenScrubChanged: (Boolean) -> Unit,
    onSelectAspectRatio: (AspectRatioPreset) -> Unit,
    onToggleAspectOrientation: () -> Unit,
    onRotateCounterClockwise: () -> Unit,
    onRotateClockwise: () -> Unit,
    onFlipHorizontal: () -> Unit,
    onFlipVertical: () -> Unit,
    onResetCrop: () -> Unit,
    onSelectCurveChannel: (ToneCurveChannel) -> Unit,
    onBeginCurveGesture: () -> Unit,
    onPreviewToneCurves: (ToneCurveAdjustments) -> Unit,
    onCommitCurveGesture: () -> Unit,
    onAddCurvePoint: (Float, Float) -> Int,
    onRemoveCurvePoint: (Int) -> Unit,
    onResetCurveChannel: () -> Unit,
    onResetAllCurves: () -> Unit,
    onSelectHslBand: (HslColorBand) -> Unit,
    onPreviewHslBand: (Float, Float, Float) -> Unit,
    onCommitHslGesture: () -> Unit,
    onResetHslBand: () -> Unit,
    onResetAllHsl: () -> Unit,
    onSelectGradingZone: (ColorGradingZone) -> Unit,
    onPreviewGradingWheel: (Float, Float) -> Unit,
    onPreviewGradingLuminance: (Float) -> Unit,
    onPreviewGradingBlending: (Float) -> Unit,
    onPreviewGradingBalance: (Float) -> Unit,
    onCommitGradingGesture: () -> Unit,
    onResetGradingZone: () -> Unit,
    onResetAllGrading: () -> Unit,
    onPreviewDetail: (DetailAdjustments) -> Unit,
    onCommitDetailGesture: () -> Unit,
    onResetDetail: () -> Unit,
    onPreviewEffects: (EffectsAdjustments) -> Unit,
    onCommitEffectsGesture: () -> Unit,
    onResetPresence: () -> Unit,
    onResetFilmFx: () -> Unit,
    onResetEffects: () -> Unit,
    onToggleChromaticAberration: (Boolean) -> Unit,
    onToggleLensCorrection: (Boolean) -> Unit,
    onPreviewOptics: (OpticsAdjustments) -> Unit,
    onCommitOpticsGesture: () -> Unit,
    onResetOptics: () -> Unit,
    onSelectPreset: (PhotoPreset) -> Unit,
    onPreviewPresetAmount: (Float) -> Unit,
    onCommitPresetAmount: () -> Unit,
    onCreatePreset: (String, Set<PresetGroup>) -> Unit,
    onRenamePreset: (String, String) -> Unit,
    onDeletePreset: (String) -> Unit,
    onExportPreset: (PhotoPreset) -> Unit,
    onImportPresetClick: () -> Unit,
    onSelectRetouchTool: (RetouchTool) -> Unit,
    onUpdateRetouchSize: (Float) -> Unit,
    onUpdateRetouchFeather: (Float) -> Unit,
    onUpdateRetouchSecondary: (Float) -> Unit,
    onToggleShowRetouchPins: () -> Unit,
    onUndoLastRetouchForTool: () -> Unit,
    onResetRetouch: () -> Unit,
    onRunAutoEnhance: () -> Unit,
    onPreviewAutoStrength: (Float) -> Unit,
    onCommitAutoStrength: () -> Unit,
    onSelectMaskTarget: (MaskTarget) -> Unit,
    onSelectMaskSourceMode: (MaskSourceMode) -> Unit,
    onSetObjectTapPositive: (Boolean) -> Unit,
    onClearMaskPromptPoints: () -> Unit,
    onSelectMaskBrushMode: (MaskStrokeMode) -> Unit,
    onMaskBrushSizeChange: (Float) -> Unit,
    onUndoLastMaskStroke: () -> Unit,
    onClearMaskStrokes: () -> Unit,
    onPreviewMasking: (MaskingAdjustments) -> Unit,
    onCommitMasking: () -> Unit,
    onToggleMaskOverlay: () -> Unit,
    onResetMasking: () -> Unit,
    onSelectFaceIndex: (Int) -> Unit,
    onPreviewFaceReshape: (FaceReshapeAdjustments) -> Unit,
    onCommitFaceReshape: () -> Unit,
    onResetFaceReshape: () -> Unit,
    onSelectVisionToneMapper: (VisionToneMapper) -> Unit,
    onSelectVisionLookProfile: (VisionLookProfile) -> Unit,
    onPreviewVision: (HarmonixVisionAdjustments) -> Unit,
    onCommitVision: () -> Unit,
    onPickVisionReference: () -> Unit,
    onClearVisionReference: () -> Unit,
    onImportCubeLut: () -> Unit,
    onClearCubeLut: () -> Unit,
    onExportCubeLut: () -> Unit,
    onResetVision: () -> Unit,
    onPreviewLensBlur: (LensBlurAdjustments) -> Unit,
    onCommitLensBlur: () -> Unit,
    onSelectBokehApertureShape: (BokehApertureShape) -> Unit,
    onToggleDepthMapOverlay: () -> Unit,
    onResetLensBlur: () -> Unit,
    onSelectFrameStyle: (PhotoFrameStyle) -> Unit,
    onToggleFrameMetadata: (Boolean) -> Unit,
    onResetFrame: () -> Unit,
    onApplyWatermark: (WatermarkAdjustments) -> Unit,
    onPreviewWatermark: (WatermarkAdjustments) -> Unit,
    onCommitWatermark: () -> Unit,
    onPickWatermarkLogo: () -> Unit,
    onResetWatermark: () -> Unit,
    isLandscapeWide: Boolean,
    newFloatingBarEnabled: Boolean = true,
    hardwareAccelerationEnabled: Boolean = true,
    isTransitioning: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val modifiedCategoryMask = remember(state.adjustments) {
        computeModifiedCategoryMask(state.adjustments)
    }
    val density = LocalDensity.current
    val slideOffsetPx = remember(density) { with(density) { 6.dp.toPx() } }
    val silkyEaseOut = remember { CubicBezierEasing(0.22f, 1.0f, 0.36f, 1.0f) }
    val panelEnterProgress = remember { Animatable(1f) }
    val panelScrollState = rememberScrollState()
    LaunchedEffect(state.selectedCategory) {
        panelScrollState.scrollTo(0)
        panelEnterProgress.snapTo(0f)
        panelEnterProgress.animateTo(
            targetValue = 1f,
            animationSpec = tween(durationMillis = 200, easing = silkyEaseOut),
        )
    }

    @Composable
    fun ColumnScope.ToolPanelContent(extraBottomClearanceDp: androidx.compose.ui.unit.Dp) {
        val scrollAreaModifier = if (isLandscapeWide) {
            Modifier
                .weight(1f, fill = true)
                .fillMaxWidth()
                .verticalScroll(panelScrollState)
        } else {
            Modifier
                .fillMaxWidth()
                .heightIn(max = 248.dp + extraBottomClearanceDp)
                .animateContentSize(
                    animationSpec = tween(durationMillis = 240, easing = silkyEaseOut),
                )
                .verticalScroll(panelScrollState)
        }
        Column(
            modifier = scrollAreaModifier,
            verticalArrangement = if (isLandscapeWide) Arrangement.Bottom else Arrangement.Top,
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = if (isLandscapeWide) 0.dp else 4.dp)
                    .graphicsLayer {
                        val p = panelEnterProgress.value
                        alpha = 0.15f + 0.85f * p
                        translationY = (1f - p) * slideOffsetPx
                    },
            ) {
                when (state.selectedCategory) {
                AdjustmentCategory.CROP -> {
                    CropControlPanel(
                        geometry = state.adjustments.geometry,
                        onPreviewStraighten = onPreviewStraighten,
                        onPreviewPerspective = onPreviewPerspective,
                        onCommitGeometryGesture = onCommitGeometryGesture,
                        onStraightenScrubChanged = onStraightenScrubChanged,
                        onSelectAspectRatio = onSelectAspectRatio,
                        onToggleAspectOrientation = onToggleAspectOrientation,
                        onRotateCounterClockwise = onRotateCounterClockwise,
                        onRotateClockwise = onRotateClockwise,
                        onFlipHorizontal = onFlipHorizontal,
                        onFlipVertical = onFlipVertical,
                        onResetCrop = onResetCrop,
                    )
                }
                AdjustmentCategory.FRAME -> {
                    PhotoFramePanel(
                        frame = state.adjustments.frame,
                        caption = state.exifFrameCaption,
                        onSelectStyle = onSelectFrameStyle,
                        onToggleMetadata = onToggleFrameMetadata,
                        onResetFrame = onResetFrame,
                    )
                }
                AdjustmentCategory.WATERMARK -> {
                    WatermarkPanel(
                        watermark = state.adjustments.watermark,
                        onApplyWatermark = onApplyWatermark,
                        onPreviewWatermark = onPreviewWatermark,
                        onCommitWatermark = onCommitWatermark,
                        onPickLogoClick = onPickWatermarkLogo,
                        onResetWatermark = onResetWatermark,
                    )
                }
                AdjustmentCategory.CURVE -> {
                    ToneCurvePanel(
                        toneCurves = state.adjustments.toneCurves,
                        selectedChannel = state.selectedCurveChannel,
                        onSelectChannel = onSelectCurveChannel,
                        onBeginCurveGesture = onBeginCurveGesture,
                        onPreviewToneCurves = onPreviewToneCurves,
                        onCommitCurveGesture = onCommitCurveGesture,
                        onAddCurvePoint = onAddCurvePoint,
                        onRemoveCurvePoint = onRemoveCurvePoint,
                        onResetChannel = onResetCurveChannel,
                        onResetAllCurves = onResetAllCurves,
                    )
                }
                AdjustmentCategory.HSL -> {
                    HslMixerPanel(
                        hsl = state.adjustments.hsl,
                        selectedBand = state.selectedHslBand,
                        onSelectBand = onSelectHslBand,
                        onPreviewBand = onPreviewHslBand,
                        onCommitGesture = onCommitHslGesture,
                        onResetBand = onResetHslBand,
                        onResetAllHsl = onResetAllHsl,
                    )
                }
                AdjustmentCategory.GRADING -> {
                    ColorGradingPanel(
                        grading = state.adjustments.colorGrading,
                        selectedZone = state.selectedGradingZone,
                        onSelectZone = onSelectGradingZone,
                        onPreviewWheel = onPreviewGradingWheel,
                        onPreviewLuminance = onPreviewGradingLuminance,
                        onPreviewBlending = onPreviewGradingBlending,
                        onPreviewBalance = onPreviewGradingBalance,
                        onCommitGesture = onCommitGradingGesture,
                        onResetZone = onResetGradingZone,
                        onResetAllGrading = onResetAllGrading,
                    )
                }
                AdjustmentCategory.DETAIL -> {
                    DetailPanel(
                        detail = state.adjustments.detail,
                        onPreviewDetail = onPreviewDetail,
                        onCommitGesture = onCommitDetailGesture,
                        onResetDetail = onResetDetail,
                    )
                }
                AdjustmentCategory.EFFECTS -> {
                    EffectsPanel(
                        effects = state.adjustments.effects,
                        onPreviewEffects = onPreviewEffects,
                        onCommitGesture = onCommitEffectsGesture,
                        onResetPresence = onResetPresence,
                        onResetFilmFx = onResetFilmFx,
                        onResetAllEffects = onResetEffects,
                    )
                }
                AdjustmentCategory.VISION -> {
                    HarmonixVisionPanel(
                        vision = state.adjustments.vision,
                        isAnalyzingReference = state.isAnalyzingReferenceMatch,
                        onSelectToneMapper = onSelectVisionToneMapper,
                        onSelectLookProfile = onSelectVisionLookProfile,
                        onPreviewVision = onPreviewVision,
                        onCommitVision = onCommitVision,
                        onPickReferenceClick = onPickVisionReference,
                        onClearReference = onClearVisionReference,
                        onImportCubeClick = onImportCubeLut,
                        onClearCubeLut = onClearCubeLut,
                        onExportCubeClick = onExportCubeLut,
                        onResetVision = onResetVision,
                    )
                }
                AdjustmentCategory.LENS_BLUR -> {
                    LensBlurPanel(
                        lensBlur = state.adjustments.lensBlur,
                        isEstimatingDepth = state.isEstimatingDepth,
                        showDepthMapOverlay = state.showDepthMapOverlay,
                        depthBackendLabel = state.depthBackendLabel,
                        onPreviewLensBlur = onPreviewLensBlur,
                        onCommitLensBlur = onCommitLensBlur,
                        onSelectApertureShape = onSelectBokehApertureShape,
                        onToggleDepthMapOverlay = onToggleDepthMapOverlay,
                        onResetLensBlur = onResetLensBlur,
                    )
                }
                AdjustmentCategory.OPTICS -> {
                    OpticsPanel(
                        optics = state.adjustments.optics,
                        detectedProfile = state.detectedLensProfile,
                        onToggleChromaticAberration = onToggleChromaticAberration,
                        onToggleLensCorrection = onToggleLensCorrection,
                        onPreviewOptics = onPreviewOptics,
                        onCommitGesture = onCommitOpticsGesture,
                        onResetOptics = onResetOptics,
                    )
                }
                AdjustmentCategory.PRESETS -> {
                    PresetsPanel(
                        presets = state.presets,
                        activePresetId = state.activePresetId,
                        activePresetAmount = state.activePresetAmount,
                        thumbnails = state.presetThumbnails,
                        onSelectPreset = onSelectPreset,
                        onPreviewAmount = onPreviewPresetAmount,
                        onCommitAmount = onCommitPresetAmount,
                        onCreatePreset = onCreatePreset,
                        onRenamePreset = onRenamePreset,
                        onDeletePreset = onDeletePreset,
                        onExportPreset = onExportPreset,
                        onImportPresetClick = onImportPresetClick,
                    )
                }
                AdjustmentCategory.MASKING -> {
                    MaskingPanel(
                        masking = state.adjustments.masking,
                        showMaskOverlay = state.showMaskOverlay,
                        isComputingMask = state.isComputingMask,
                        activeAccelerator = state.activeAccelerator,
                        onSelectTarget = onSelectMaskTarget,
                        onPreviewMasking = onPreviewMasking,
                        onCommitMasking = onCommitMasking,
                        onToggleOverlay = onToggleMaskOverlay,
                        onResetMasking = onResetMasking,
                        brushMode = state.maskBrushMode,
                        brushSize = state.maskBrushSize,
                        objectTapPositive = state.objectTapPositive,
                        onSelectSourceMode = onSelectMaskSourceMode,
                        onSetObjectTapPositive = onSetObjectTapPositive,
                        onClearPromptPoints = onClearMaskPromptPoints,
                        onSelectBrushMode = onSelectMaskBrushMode,
                        onBrushSizeChange = onMaskBrushSizeChange,
                        onUndoLastStroke = onUndoLastMaskStroke,
                        onClearStrokes = onClearMaskStrokes,
                    )
                }
                AdjustmentCategory.FACE -> {
                    FaceReshapePanel(
                        faceReshape = state.adjustments.faceReshape,
                        detectedFaces = state.detectedFaces,
                        isDetectingFaces = state.isDetectingFaces,
                        backendLabel = state.faceBackendLabel,
                        onSelectFaceIndex = onSelectFaceIndex,
                        onPreviewFaceReshape = onPreviewFaceReshape,
                        onCommitFaceReshape = onCommitFaceReshape,
                        onResetFaceReshape = onResetFaceReshape,
                    )
                }
                AdjustmentCategory.RETOUCH -> {
                    RetouchPanel(
                        retouch = state.adjustments.retouch,
                        selectedTool = state.selectedRetouchTool,
                        healSize = state.healSize,
                        healFeather = state.healFeather,
                        healOpacity = state.healOpacity,
                        redEyeSize = state.redEyeSize,
                        redEyeDarken = state.redEyeDarken,
                        smoothSize = state.smoothSize,
                        smoothAmount = state.smoothAmount,
                        smoothFeather = state.smoothFeather,
                        showPins = state.showRetouchPins,
                        onSelectTool = onSelectRetouchTool,
                        onUpdateSize = onUpdateRetouchSize,
                        onUpdateFeather = onUpdateRetouchFeather,
                        onUpdateSecondary = onUpdateRetouchSecondary,
                        onToggleShowPins = onToggleShowRetouchPins,
                        onUndoLastForTool = onUndoLastRetouchForTool,
                        onResetRetouch = onResetRetouch,
                    )
                }
                AdjustmentCategory.LIGHT,
                AdjustmentCategory.COLOR,
                -> {
                    LightColorSliderPanel(
                        category = state.selectedCategory,
                        adjustments = state.adjustments,
                        activeParam = state.selectedParameter,
                        isAnalyzingAutoEnhance = state.isAnalyzingAutoEnhance,
                        isAutoStrengthVisible = state.isAutoStrengthVisible,
                        autoStrengthPercent = state.autoStrengthPercent,
                        onSelectParameter = onSelectParameter,
                        onSliderPreview = onSliderPreview,
                        onSliderCommit = onSliderCommit,
                        onResetParameter = onResetParameter,
                        onRunAutoEnhance = onRunAutoEnhance,
                        onPreviewAutoStrength = onPreviewAutoStrength,
                        onCommitAutoStrength = onCommitAutoStrength,
                    )
                }
                }
            }
            if (extraBottomClearanceDp > 0.dp) {
                Spacer(modifier = Modifier.height(extraBottomClearanceDp))
            }
        }
    }

    if (newFloatingBarEnabled) {
        var isFirstFrameSettled by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) {
            withFrameNanos { }
            isFirstFrameSettled = true
        }
        val useLiquidBackdrop = isFirstFrameSettled &&
            hardwareAccelerationEnabled &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
        val editorBackdrop = if (useLiquidBackdrop) rememberLayerBackdrop() else null

        Box(
            modifier = modifier.background(MaterialTheme.colorScheme.surface),
        ) {
            Column(
                modifier = (if (isLandscapeWide) Modifier.fillMaxSize() else Modifier.fillMaxWidth())
                    .graphicsLayer { clip = true }
                    .then(
                        if (editorBackdrop != null) {
                            Modifier.layerBackdrop(editorBackdrop)
                        } else {
                            Modifier
                        },
                    ),
                verticalArrangement = if (isLandscapeWide) Arrangement.Bottom else Arrangement.Top,
            ) {
                if (state.isRenderingCpu) {
                    LinearProgressIndicator(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(2.dp),
                        color = MaterialTheme.colorScheme.primary,
                        trackColor = MaterialTheme.colorScheme.surfaceContainer,
                    )
                }
                ToolPanelContent(extraBottomClearanceDp = 76.dp)
            }

            EditorCategoryBottomBar(
                selectedCategory = state.selectedCategory,
                modifiedCategoryMask = modifiedCategoryMask,
                onSelectCategory = onSelectCategory,
                newFloatingBarEnabled = true,
                backdrop = editorBackdrop,
                isTransitioning = isTransitioning,
                modifier = Modifier.align(Alignment.BottomCenter),
            )
        }
    } else {
        Column(
            modifier = modifier
                .background(MaterialTheme.colorScheme.surface),
            verticalArrangement = if (isLandscapeWide) Arrangement.Bottom else Arrangement.Top,
        ) {
            if (state.isRenderingCpu) {
                LinearProgressIndicator(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(2.dp),
                    color = MaterialTheme.colorScheme.primary,
                    trackColor = MaterialTheme.colorScheme.surfaceContainer,
                )
            }
            ToolPanelContent(extraBottomClearanceDp = 0.dp)
            Spacer(modifier = Modifier.height(6.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            EditorCategoryBottomBar(
                selectedCategory = state.selectedCategory,
                modifiedCategoryMask = modifiedCategoryMask,
                onSelectCategory = onSelectCategory,
                newFloatingBarEnabled = false,
                backdrop = null,
                isTransitioning = isTransitioning,
            )
        }
    }
}

@Composable
private fun LightColorSliderPanel(
    category: AdjustmentCategory,
    adjustments: EditAdjustments,
    activeParam: AdjustmentParameter,
    isAnalyzingAutoEnhance: Boolean,
    isAutoStrengthVisible: Boolean,
    autoStrengthPercent: Float,
    onSelectParameter: (AdjustmentParameter) -> Unit,
    onSliderPreview: (AdjustmentParameter, Float) -> Unit,
    onSliderCommit: () -> Unit,
    onResetParameter: (AdjustmentParameter) -> Unit,
    onRunAutoEnhance: () -> Unit,
    onPreviewAutoStrength: (Float) -> Unit,
    onCommitAutoStrength: () -> Unit,
) {
    val activeValue = adjustments[activeParam]
    val modifiedParamMask = computeModifiedParameterMask(category.parameters, adjustments)

    Column(modifier = Modifier.fillMaxWidth()) {
        ActiveAdjustmentSliderSection(
            activeParam = activeParam,
            activeValue = activeValue,
            isAnalyzingAutoEnhance = isAnalyzingAutoEnhance,
            isAutoStrengthVisible = isAutoStrengthVisible,
            autoStrengthPercent = autoStrengthPercent,
            onSliderPreview = onSliderPreview,
            onSliderCommit = onSliderCommit,
            onResetParameter = onResetParameter,
            onRunAutoEnhance = onRunAutoEnhance,
            onPreviewAutoStrength = onPreviewAutoStrength,
            onCommitAutoStrength = onCommitAutoStrength,
        )
        ParameterSelectorStrip(
            parameters = category.parameters,
            activeParam = activeParam,
            modifiedParamMask = modifiedParamMask,
            onSelectParameter = onSelectParameter,
        )
    }
}

private fun computeModifiedParameterMask(
    parameters: List<AdjustmentParameter>,
    adjustments: EditAdjustments,
): Int {
    var mask = 0
    for (i in parameters.indices) {
        val param = parameters[i]
        if (adjustments[param] != param.defaultValue) {
            mask = mask or (1 shl i)
        }
    }
    return mask
}

@Composable
private fun ActiveAdjustmentSliderSection(
    activeParam: AdjustmentParameter,
    activeValue: Float,
    isAnalyzingAutoEnhance: Boolean,
    isAutoStrengthVisible: Boolean,
    autoStrengthPercent: Float,
    onSliderPreview: (AdjustmentParameter, Float) -> Unit,
    onSliderCommit: () -> Unit,
    onResetParameter: (AdjustmentParameter) -> Unit,
    onRunAutoEnhance: () -> Unit,
    onPreviewAutoStrength: (Float) -> Unit,
    onCommitAutoStrength: () -> Unit,
) {
    val haptics = LocalHapticFeedback.current
    val currentActiveValue by rememberUpdatedState(activeValue)
    var lastQuantizedForHaptics by remember(activeParam) {
        mutableFloatStateOf(AdjustmentValueFormatter.quantizeSliderValue(activeParam, activeValue))
    }
    val onResetActiveParam = remember(activeParam, onResetParameter) {
        { onResetParameter(activeParam) }
    }
    val onSliderValueChange = remember(activeParam, onSliderPreview, haptics) {
        { rawValue: Float ->
            val quantized = AdjustmentValueFormatter.quantizeSliderValue(activeParam, rawValue)
            if (lastQuantizedForHaptics != 0f && quantized == 0f) {
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            }
            lastQuantizedForHaptics = quantized
            onSliderPreview(activeParam, rawValue)
        }
    }
    val onSliderValueChangeFinished = remember(activeParam, onSliderCommit) {
        {
            lastQuantizedForHaptics = currentActiveValue
            onSliderCommit()
        }
    }

    // Active adjustment readout + slider
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp)
            .padding(top = 12.dp, bottom = 8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = stringResource(id = parameterLabelRes(activeParam)),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(
                    onClick = onRunAutoEnhance,
                    enabled = !isAnalyzingAutoEnhance,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                    modifier = Modifier.testTag("editor_auto_enhance_button"),
                ) {
                    if (isAnalyzingAutoEnhance) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(14.dp),
                            strokeWidth = 2.dp,
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                    } else {
                        Icon(
                            painter = painterResource(id = R.drawable.ic_auto_enhance),
                            contentDescription = null,
                            modifier = Modifier.size(14.dp),
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                    }
                    Text(
                        text = stringResource(id = R.string.editor_auto_enhance_action),
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
                Text(
                    text = AdjustmentValueFormatter.formatValue(activeParam, activeValue),
                    style = MaterialTheme.typography.labelMedium,
                    color = if (activeValue != activeParam.defaultValue) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                )
                Spacer(modifier = Modifier.width(8.dp))
                TextButton(
                    onClick = onResetActiveParam,
                    enabled = activeValue != activeParam.defaultValue,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                ) {
                    Text(
                        text = stringResource(id = R.string.editor_reset_parameter),
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
            }
        }

        Box(
            modifier = Modifier.fillMaxWidth(),
            contentAlignment = Alignment.Center,
        ) {
            val centerTickColor = MaterialTheme.colorScheme.outline
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(24.dp)
                    .padding(horizontal = 10.dp),
            ) {
                val centerX = size.width / 2f
                drawLine(
                    color = centerTickColor,
                    start = Offset(centerX, size.height * 0.25f),
                    end = Offset(centerX, size.height * 0.75f),
                    strokeWidth = 1.5.dp.toPx(),
                )
            }

            Slider(
                value = activeValue,
                onValueChange = onSliderValueChange,
                onValueChangeFinished = onSliderValueChangeFinished,
                valueRange = activeParam.minValue..activeParam.maxValue,
                colors = SliderDefaults.colors(
                    thumbColor = MaterialTheme.colorScheme.onBackground,
                    activeTrackColor = MaterialTheme.colorScheme.primary,
                    inactiveTrackColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                ),
                modifier = Modifier.fillMaxWidth(),
            )
        }

        if (isAutoStrengthVisible) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(id = R.string.editor_auto_strength_label),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.width(86.dp),
                    maxLines = 1,
                )
                Slider(
                    value = autoStrengthPercent.coerceIn(0f, 100f),
                    onValueChange = onPreviewAutoStrength,
                    onValueChangeFinished = onCommitAutoStrength,
                    valueRange = 0f..100f,
                    colors = SliderDefaults.colors(
                        thumbColor = MaterialTheme.colorScheme.primary,
                        activeTrackColor = MaterialTheme.colorScheme.primary,
                        inactiveTrackColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .height(28.dp)
                        .testTag("auto_strength_slider"),
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "${autoStrengthPercent.roundToInt()}%",
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontFeatureSettings = "tnum",
                    ),
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.width(40.dp),
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun ParameterSelectorStrip(
    parameters: List<AdjustmentParameter>,
    activeParam: AdjustmentParameter,
    modifiedParamMask: Int,
    onSelectParameter: (AdjustmentParameter) -> Unit,
) {
    LazyRow(
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(
            items = parameters,
            key = { it.key },
            contentType = { "parameter_chip" },
        ) { parameter ->
            val idx = parameters.indexOf(parameter)
            val isSelected = parameter == activeParam
            val isModified = idx >= 0 && (modifiedParamMask and (1 shl idx)) != 0
            val onChipClick = remember(parameter, onSelectParameter) {
                { onSelectParameter(parameter) }
            }
            ParameterChip(
                label = stringResource(id = parameterLabelRes(parameter)),
                selected = isSelected,
                modified = isModified,
                onClick = onChipClick,
            )
        }
    }
}

@Composable
private fun EditorCategoryBottomBar(
    selectedCategory: AdjustmentCategory,
    modifiedCategoryMask: Int,
    onSelectCategory: (AdjustmentCategory) -> Unit,
    newFloatingBarEnabled: Boolean = true,
    backdrop: LayerBackdrop? = null,
    isTransitioning: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val rimBrush = remember {
        Brush.verticalGradient(
            colors = listOf(
                Color.White.copy(alpha = 0.18f),
                Color.White.copy(alpha = 0.04f),
            ),
        )
    }
    val darkroomBackdropTint = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.54f)
    val activePillBaseColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.36f)
    val isTransitioningState = rememberUpdatedState(isTransitioning)
    val barPillShapeProvider = remember { { RoundedCornerShape(28.dp) } }
    val activePillShapeProvider = remember { { RoundedCornerShape(22.dp) } }
    val barBackdropEffects: com.kyant.backdrop.BackdropEffectScope.() -> Unit = remember {
        {
            vibrancy()
            blur(10.dp.toPx())
            if (!isTransitioningState.value) {
                lens(
                    refractionHeight = 8.dp.toPx(),
                    refractionAmount = 14.dp.toPx(),
                )
            }
        }
    }
    val barOnDrawSurface: androidx.compose.ui.graphics.drawscope.DrawScope.() -> Unit = remember(
        darkroomBackdropTint,
    ) {
        { drawRect(darkroomBackdropTint) }
    }

    val listState = rememberLazyListState()
    val density = LocalDensity.current
    val startPaddingPx = remember(density) { with(density) { 8.dp.roundToPx() } }
    val itemSpacingPx = remember(density) { with(density) { 2.dp.roundToPx() } }
    val defaultTabWidthPx = remember(density) { with(density) { 64.dp.roundToPx() } }
    val measuredTabWidths = remember { mutableStateMapOf<AdjustmentCategory, Int>() }
    var barWidthPx by remember { mutableIntStateOf(0) }
    var pressedCategory by remember { mutableStateOf<AdjustmentCategory?>(null) }

    fun widthFor(category: AdjustmentCategory): Float =
        (measuredTabWidths[category] ?: defaultTabWidthPx).toFloat()

    fun contentXFor(category: AdjustmentCategory): Float {
        var x = startPaddingPx
        val targetOrdinal = category.ordinal
        for (i in 0 until targetOrdinal) {
            val cat = AdjustmentCategory.entries[i]
            x += (measuredTabWidths[cat] ?: defaultTabWidthPx) + itemSpacingPx
        }
        return x.toFloat()
    }

    fun liveScrollOffsetPx(): Float {
        val layoutInfo = listState.layoutInfo
        val firstVis = layoutInfo.visibleItemsInfo.firstOrNull() ?: return 0f
        val firstVisScreenX = (firstVis.offset - layoutInfo.viewportStartOffset).toFloat()
        val firstVisContentX = contentXFor(AdjustmentCategory.entries[firstVis.index])
        return firstVisContentX - firstVisScreenX
    }

    val indicatorContentXAnim = remember { Animatable(startPaddingPx.toFloat()) }
    val indicatorWidthAnim = remember { Animatable(defaultTabWidthPx.toFloat()) }
    var hasInitializedIndicator by remember { mutableStateOf(false) }

    // Scroll to active tab & launch spring glide ONLY when selectedCategory changes (never restarted by scroll frames).
    LaunchedEffect(selectedCategory) {
        pressedCategory = null
        val targetIdx = selectedCategory.ordinal
        val layoutInfo = listState.layoutInfo
        val itemInfo = layoutInfo.visibleItemsInfo.firstOrNull { it.index == targetIdx }
        val needsScroll = itemInfo == null ||
            itemInfo.offset < 0 ||
            itemInfo.offset + itemInfo.size > layoutInfo.viewportEndOffset - layoutInfo.afterContentPadding
        if (needsScroll) {
            launch { listState.animateScrollToItem(targetIdx) }
        }

        val targetX = contentXFor(selectedCategory)
        val targetW = widthFor(selectedCategory)
        if (!hasInitializedIndicator) {
            hasInitializedIndicator = true
            indicatorContentXAnim.snapTo(targetX)
            indicatorWidthAnim.snapTo(targetW)
        } else {
            launch {
                indicatorContentXAnim.animateTo(
                    targetValue = targetX,
                    animationSpec = spring(dampingRatio = 0.68f, stiffness = 310f),
                )
            }
            launch {
                indicatorWidthAnim.animateTo(
                    targetValue = targetW,
                    animationSpec = spring(dampingRatio = 0.68f, stiffness = 310f),
                )
            }
        }
    }

    // Refine bounds cleanly when any preceding tab's measured width resolves without touching scroll frames.
    val selectedTargetBounds by remember(selectedCategory) {
        derivedStateOf { contentXFor(selectedCategory) to widthFor(selectedCategory) }
    }
    LaunchedEffect(selectedCategory, selectedTargetBounds) {
        val (targetX, targetW) = selectedTargetBounds
        if (!hasInitializedIndicator) {
            hasInitializedIndicator = true
            indicatorContentXAnim.snapTo(targetX)
            indicatorWidthAnim.snapTo(targetW)
        } else {
            if (abs(indicatorContentXAnim.value - targetX) > 1f) {
                launch {
                    indicatorContentXAnim.animateTo(
                        targetValue = targetX,
                        animationSpec = spring(dampingRatio = 0.68f, stiffness = 310f),
                    )
                }
            }
            if (abs(indicatorWidthAnim.value - targetW) > 1f) {
                launch {
                    indicatorWidthAnim.animateTo(
                        targetValue = targetW,
                        animationSpec = spring(dampingRatio = 0.68f, stiffness = 310f),
                    )
                }
            }
        }
    }

    val dropletPressState = animateFloatAsState(
        targetValue = if (newFloatingBarEnabled && pressedCategory != null) 1f else 0f,
        animationSpec = spring(dampingRatio = 0.60f, stiffness = 320f),
        label = "editorDropletPress",
    )

    val pillLayerBlock: androidx.compose.ui.graphics.GraphicsLayerScope.() -> Unit = remember {
        {
            val p = dropletPressState.value
            val speedFrac = (abs(indicatorContentXAnim.velocity) / 2200f).coerceIn(0f, 1f)
            val w = indicatorWidthAnim.value.coerceAtLeast(1f)
            val screenX = indicatorContentXAnim.value - liveScrollOffsetPx()
            val visAlpha = if (barWidthPx > 0) {
                val overlap = (minOf(screenX + w, barWidthPx.toFloat()) - maxOf(screenX, 0f)).coerceAtLeast(0f)
                (overlap / (w * 0.45f).coerceAtLeast(1f)).coerceIn(0f, 1f)
            } else {
                1f
            }
            scaleX = ((1f + 0.06f * p) * (1f + 0.03f * speedFrac)).coerceAtMost(1.08f)
            scaleY = ((1f + 0.08f * p) * (1f - 0.02f * speedFrac)).coerceAtMost(1.08f)
            alpha = if (hasInitializedIndicator) visAlpha else 0f
        }
    }
    val pillEffects: com.kyant.backdrop.BackdropEffectScope.() -> Unit = remember {
        {
            val p = dropletPressState.value
            vibrancy()
            blur((3.dp + 3.dp * p).toPx())
            if (!isTransitioningState.value) {
                lens(
                    refractionHeight = (7.dp + 7.dp * p).toPx(),
                    refractionAmount = (12.dp + 18.dp * p).toPx(),
                    depthEffect = p > 0.05f,
                    chromaticAberration = p > 0.15f,
                )
            }
        }
    }
    val pillHighlight: () -> Highlight? = remember {
        {
            val p = dropletPressState.value
            Highlight.Default.copy(
                width = 0.75.dp + 0.75.dp * p,
                alpha = (0.30f + 0.50f * p).coerceIn(0f, 1f),
            )
        }
    }
    val pillOnDrawSurface: androidx.compose.ui.graphics.drawscope.DrawScope.() -> Unit = remember(
        activePillBaseColor,
    ) {
        {
            val p = dropletPressState.value
            drawRect(activePillBaseColor.copy(alpha = (0.38f + 0.14f * p).coerceIn(0f, 1f)))
            drawRect(
                brush = Brush.verticalGradient(
                    colors = listOf(
                        Color.White.copy(alpha = (0.12f + 0.24f * p).coerceIn(0f, 1f)),
                        Color.Transparent,
                    ),
                    startY = 0f,
                    endY = size.height * 0.6f,
                ),
            )
        }
    }

    val categoryRow: @Composable (useFloatingGlass: Boolean) -> Unit = { useFloatingGlass ->
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(56.dp)
                .onSizeChanged { barWidthPx = it.width },
            contentAlignment = Alignment.CenterStart,
        ) {
            val pillPlacementModifier = Modifier
                .padding(vertical = 5.dp)
                .fillMaxHeight()
                .layout { measurable, constraints ->
                    val w = indicatorWidthAnim.value.roundToInt().coerceAtLeast(1)
                    val screenX = (indicatorContentXAnim.value - liveScrollOffsetPx()).roundToInt()
                    val placeable = measurable.measure(constraints.copy(minWidth = w, maxWidth = w))
                    layout(w, placeable.height) {
                        placeable.place(screenX, 0)
                    }
                }

            if (useFloatingGlass && backdrop != null && !isTransitioning) {
                Box(
                    modifier = pillPlacementModifier.drawBackdrop(
                        backdrop = backdrop,
                        shape = activePillShapeProvider,
                        shadow = null,
                        layerBlock = pillLayerBlock,
                        effects = pillEffects,
                        highlight = pillHighlight,
                        onDrawSurface = pillOnDrawSurface,
                    ),
                )
            } else {
                Box(
                    modifier = pillPlacementModifier
                        .graphicsLayer {
                            val p = dropletPressState.value
                            val speedFrac = (abs(indicatorContentXAnim.velocity) / 2200f).coerceIn(0f, 1f)
                            val w = indicatorWidthAnim.value.coerceAtLeast(1f)
                            val screenX = indicatorContentXAnim.value - liveScrollOffsetPx()
                            val visAlpha = if (barWidthPx > 0) {
                                val overlap = (minOf(screenX + w, barWidthPx.toFloat()) - maxOf(screenX, 0f)).coerceAtLeast(0f)
                                (overlap / (w * 0.45f).coerceAtLeast(1f)).coerceIn(0f, 1f)
                            } else {
                                1f
                            }
                            scaleX = if (useFloatingGlass) ((1f + 0.06f * p) * (1f + 0.03f * speedFrac)).coerceAtMost(1.08f) else (1f + 0.03f * speedFrac)
                            scaleY = if (useFloatingGlass) ((1f + 0.08f * p) * (1f - 0.02f * speedFrac)).coerceAtMost(1.08f) else (1f - 0.02f * speedFrac)
                            alpha = if (hasInitializedIndicator) visAlpha else 0f
                        }
                        .drawBehind {
                            val p = dropletPressState.value
                            val corner = (size.height / 2f).coerceAtMost(22.dp.toPx())
                            drawRoundRect(
                                color = activePillBaseColor.copy(
                                    alpha = (activePillBaseColor.alpha + if (useFloatingGlass) 0.16f * p else 0f),
                                ),
                                cornerRadius = CornerRadius(corner, corner),
                            )
                            if (useFloatingGlass) {
                                val strokePx = (1.dp + 0.5.dp * p).toPx()
                                val halfStroke = strokePx * 0.5f
                                drawRoundRect(
                                    brush = Brush.verticalGradient(
                                        colors = listOf(
                                            Color.White.copy(alpha = 0.20f + 0.45f * p),
                                            Color.White.copy(alpha = 0.06f * p),
                                        ),
                                    ),
                                    topLeft = Offset(halfStroke, halfStroke),
                                    size = Size(
                                        (size.width - strokePx).coerceAtLeast(0f),
                                        (size.height - strokePx).coerceAtLeast(0f),
                                    ),
                                    cornerRadius = CornerRadius(corner, corner),
                                    style = Stroke(width = strokePx),
                                )
                            }
                        },
                )
            }

            LazyRow(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                items(
                    items = AdjustmentCategory.entries,
                    key = { it.name },
                    contentType = { "category_tab" },
                ) { category ->
                    val isSelected = category == selectedCategory
                    val hasModified = (modifiedCategoryMask and (1 shl category.ordinal)) != 0
                    val onTabClick = remember(category, onSelectCategory) {
                        { onSelectCategory(category) }
                    }
                    val onTabPressedChanged = remember(category) {
                        { pressed: Boolean ->
                            pressedCategory = when {
                                pressed -> category
                                pressedCategory == category -> null
                                else -> pressedCategory
                            }
                        }
                    }
                    CategoryTabItem(
                        label = stringResource(id = categoryLabelRes(category)),
                        iconRes = categoryIconRes(category),
                        selected = isSelected,
                        modified = hasModified,
                        onClick = onTabClick,
                        onPressedChanged = onTabPressedChanged,
                        useFloatingGlass = useFloatingGlass,
                        isItemPressed = pressedCategory == category,
                        modifier = Modifier
                            .widthIn(min = 60.dp)
                            .fillMaxHeight()
                            .onSizeChanged { size ->
                                if (size.width > 0 && measuredTabWidths[category] != size.width) {
                                    measuredTabWidths[category] = size.width
                                }
                            }
                            .testTag("editor_category_${category.name.lowercase(java.util.Locale.US)}"),
                    )
                }
            }
        }
    }

    if (!newFloatingBarEnabled) {
        Surface(
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 0.dp,
            modifier = modifier
                .fillMaxWidth()
                .testTag("editor_category_bar"),
        ) {
            categoryRow(false)
        }
    } else {
        Box(
            modifier = modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
        ) {
            // Strictly clipped container keeps sliding/pressed glass lens inside the bar pane.
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(56.dp)
                    .clip(RoundedCornerShape(28.dp))
                    .testTag("editor_category_bar"),
            ) {
                if (backdrop != null) {
                    Box(
                        modifier = Modifier
                            .matchParentSize()
                            .drawBackdrop(
                                backdrop = backdrop,
                                shape = barPillShapeProvider,
                                effects = barBackdropEffects,
                                shadow = null,
                                onDrawSurface = barOnDrawSurface,
                            ),
                    )
                } else {
                    Surface(
                        shape = RoundedCornerShape(28.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.90f),
                        tonalElevation = 0.dp,
                        shadowElevation = 0.dp,
                        border = BorderStroke(1.dp, rimBrush),
                        modifier = Modifier.matchParentSize(),
                    ) {}
                }
                categoryRow(true)
                if (backdrop != null) {
                    Spacer(
                        modifier = Modifier
                            .matchParentSize()
                            .drawBehind {
                                val radius = 28.dp.toPx().coerceAtMost(size.height / 2f)
                                val strokePx = 1.dp.toPx()
                                val halfStroke = strokePx * 0.5f
                                drawRoundRect(
                                    brush = rimBrush,
                                    topLeft = Offset(halfStroke, halfStroke),
                                    size = Size(
                                        (size.width - strokePx).coerceAtLeast(0f),
                                        (size.height - strokePx).coerceAtLeast(0f),
                                    ),
                                    cornerRadius = CornerRadius(radius, radius),
                                    style = Stroke(width = strokePx),
                                )
                            },
                    )
                }
            }
        }
    }
}

private fun computeModifiedCategoryMask(adjustments: EditAdjustments): Int {
    var mask = 0
    AdjustmentCategory.entries.forEach { category ->
        if (category.hasModifiedParameters(adjustments)) {
            mask = mask or (1 shl category.ordinal)
        }
    }
    return mask
}

@Composable
private fun ParameterChip(
    label: String,
    selected: Boolean,
    modified: Boolean,
    onClick: () -> Unit,
) {
    val containerColor = if (selected) {
        MaterialTheme.colorScheme.surfaceContainerHigh
    } else {
        Color.Transparent
    }
    val textColor = if (selected) {
        MaterialTheme.colorScheme.onSurface
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }

    Column(
        modifier = Modifier
            .bounceClick(pressedScale = 0.95f, onClick = onClick)
            .clip(RoundedCornerShape(8.dp))
            .background(containerColor)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = textColor,
        )
        Spacer(modifier = Modifier.height(4.dp))
        Box(
            modifier = Modifier
                .size(4.dp)
                .clip(CircleShape)
                .background(
                    if (modified) MaterialTheme.colorScheme.primary else Color.Transparent,
                ),
        )
    }
}

@Composable
private fun CategoryTabItem(
    label: String,
    iconRes: Int,
    selected: Boolean,
    modified: Boolean,
    onClick: () -> Unit,
    onPressedChanged: (Boolean) -> Unit = {},
    useFloatingGlass: Boolean = false,
    isItemPressed: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val contentColor = if (selected) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }
    val itemPressState = animateFloatAsState(
        targetValue = if (useFloatingGlass && isItemPressed) 1f else 0f,
        animationSpec = spring(
            dampingRatio = 0.60f,
            stiffness = 320f,
        ),
        label = "editorTabContentLift",
    )
    val interactionSource = remember { MutableInteractionSource() }
    val contentLiftModifier = if (useFloatingGlass) {
        Modifier.graphicsLayer {
            val s = 1f + 0.05f * itemPressState.value
            scaleX = s
            scaleY = s
        }
    } else {
        Modifier.bounceScale(interactionSource = interactionSource, pressedScale = 0.94f)
    }

    Box(
        modifier = modifier
            .pointerInput(useFloatingGlass) {
                if (!useFloatingGlass) return@pointerInput
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    onPressedChanged(true)
                    val startX = down.position.x
                    val startY = down.position.y
                    try {
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            val activeChange = event.changes.firstOrNull { it.id == down.id }
                            if (activeChange == null || !activeChange.pressed) break
                            val dx = abs(activeChange.position.x - startX)
                            val dy = abs(activeChange.position.y - startY)
                            if (dx > viewConfiguration.touchSlop || dy > viewConfiguration.touchSlop) {
                                // Release droplet immediately when scrolling horizontally in LazyRow
                                break
                            }
                        }
                    } finally {
                        onPressedChanged(false)
                    }
                }
            }
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {

        Column(
            modifier = contentLiftModifier.padding(horizontal = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Box(contentAlignment = Alignment.TopEnd) {
                Icon(
                    painter = painterResource(id = iconRes),
                    contentDescription = null,
                    tint = contentColor,
                    modifier = Modifier.size(18.dp),
                )
                if (modified) {
                    Box(
                        modifier = Modifier
                            .size(4.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primary),
                    )
                }
            }
            Spacer(modifier = Modifier.height(3.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = contentColor,
                maxLines = 1,
            )
        }
    }
}

private fun categoryLabelRes(category: AdjustmentCategory): Int = when (category) {
    AdjustmentCategory.LIGHT -> R.string.editor_category_light
    AdjustmentCategory.COLOR -> R.string.editor_category_color
    AdjustmentCategory.CURVE -> R.string.editor_category_curve
    AdjustmentCategory.HSL -> R.string.editor_category_hsl
    AdjustmentCategory.GRADING -> R.string.editor_category_grading
    AdjustmentCategory.DETAIL -> R.string.editor_category_detail
    AdjustmentCategory.EFFECTS -> R.string.editor_category_effects
    AdjustmentCategory.VISION -> R.string.editor_category_vision
    AdjustmentCategory.LENS_BLUR -> R.string.editor_category_lens_blur
    AdjustmentCategory.OPTICS -> R.string.editor_category_optics
    AdjustmentCategory.PRESETS -> R.string.editor_category_presets
    AdjustmentCategory.MASKING -> R.string.editor_category_masking
    AdjustmentCategory.FACE -> R.string.editor_category_face
    AdjustmentCategory.RETOUCH -> R.string.editor_category_retouch
    AdjustmentCategory.CROP -> R.string.editor_category_crop
    AdjustmentCategory.FRAME -> R.string.editor_category_frame
    AdjustmentCategory.WATERMARK -> R.string.editor_category_watermark
}

private fun categoryIconRes(category: AdjustmentCategory): Int = when (category) {
    AdjustmentCategory.LIGHT -> R.drawable.ic_light
    AdjustmentCategory.COLOR -> R.drawable.ic_color
    AdjustmentCategory.CURVE -> R.drawable.ic_curve
    AdjustmentCategory.HSL -> R.drawable.ic_hsl
    AdjustmentCategory.GRADING -> R.drawable.ic_grading
    AdjustmentCategory.DETAIL -> R.drawable.ic_detail
    AdjustmentCategory.EFFECTS -> R.drawable.ic_effects
    AdjustmentCategory.VISION -> R.drawable.ic_harmonix_vision
    AdjustmentCategory.LENS_BLUR -> R.drawable.ic_lens_blur
    AdjustmentCategory.OPTICS -> R.drawable.ic_optics
    AdjustmentCategory.PRESETS -> R.drawable.ic_presets
    AdjustmentCategory.MASKING -> R.drawable.ic_masking
    AdjustmentCategory.FACE -> R.drawable.ic_face_reshape
    AdjustmentCategory.RETOUCH -> R.drawable.ic_retouch
    AdjustmentCategory.CROP -> R.drawable.ic_crop
    AdjustmentCategory.FRAME -> R.drawable.ic_frame
    AdjustmentCategory.WATERMARK -> R.drawable.ic_watermark
}

private fun queryOpenableDisplayName(
    context: android.content.Context,
    uri: android.net.Uri,
): String? {
    return runCatching {
        context.contentResolver.query(
            uri,
            arrayOf(android.provider.OpenableColumns.DISPLAY_NAME),
            null,
            null,
            null,
        )?.use { cursor ->
            if (!cursor.moveToFirst()) return@use null
            val idx = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
            if (idx >= 0 && !cursor.isNull(idx)) cursor.getString(idx) else null
        }
    }.getOrNull() ?: uri.lastPathSegment?.substringAfterLast('/')
}

private fun readBoundedUtf8Text(
    input: java.io.InputStream,
    maxBytes: Int,
): String? {
    val out = ByteArrayOutputStream()
    val buf = ByteArray(4096)
    var total = 0
    while (true) {
        val read = input.read(buf)
        if (read <= 0) break
        total += read
        if (total > maxBytes) return null
        out.write(buf, 0, read)
    }
    return out.toByteArray().toString(Charsets.UTF_8)
}

private fun parameterLabelRes(parameter: AdjustmentParameter): Int = when (parameter) {
    AdjustmentParameter.EXPOSURE -> R.string.editor_param_exposure
    AdjustmentParameter.BRIGHTNESS -> R.string.editor_param_brightness
    AdjustmentParameter.CONTRAST -> R.string.editor_param_contrast
    AdjustmentParameter.HIGHLIGHTS -> R.string.editor_param_highlights
    AdjustmentParameter.SHADOWS -> R.string.editor_param_shadows
    AdjustmentParameter.WHITES -> R.string.editor_param_whites
    AdjustmentParameter.BLACKS -> R.string.editor_param_blacks
    AdjustmentParameter.TEMPERATURE -> R.string.editor_param_temperature
    AdjustmentParameter.TINT -> R.string.editor_param_tint
    AdjustmentParameter.SATURATION -> R.string.editor_param_saturation
    AdjustmentParameter.VIBRANCE -> R.string.editor_param_vibrance
}

private tailrec fun Context.findEditorActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findEditorActivity()
    else -> null
}
