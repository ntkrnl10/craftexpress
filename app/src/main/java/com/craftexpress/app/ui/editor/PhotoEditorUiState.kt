package com.craftexpress.app.ui.editor

import android.graphics.Bitmap
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import com.craftexpress.app.editing.ai.InferenceAccelerator
import com.craftexpress.app.editing.color.DynamicRangeType
import com.craftexpress.app.editing.color.SourceColorSpace
import com.craftexpress.app.editing.color.WorkingColorSpace
import com.craftexpress.app.editing.curve.ToneCurveChannel
import com.craftexpress.app.editing.face.DetectedFace
import com.craftexpress.app.editing.frame.ExifFrameCaption
import com.craftexpress.app.editing.frame.ExifFrameFormatter
import com.craftexpress.app.editing.grading.ColorGradingZone
import com.craftexpress.app.editing.hsl.HslColorBand
import com.craftexpress.app.editing.masking.MaskRefinementStroke
import com.craftexpress.app.editing.masking.MaskStrokeMode
import com.craftexpress.app.editing.model.AdjustmentParameter
import com.craftexpress.app.editing.model.EditAdjustments
import com.craftexpress.app.editing.optics.OpticsLensProfile
import com.craftexpress.app.editing.pipeline.HistogramData
import com.craftexpress.app.editing.pipeline.ImageProcessingError
import com.craftexpress.app.editing.pipeline.RenderBackend
import com.craftexpress.app.editing.presets.PhotoPreset
import com.craftexpress.app.editing.retouch.BlemishHealSpot
import com.craftexpress.app.editing.retouch.RedEyeSpot
import com.craftexpress.app.editing.retouch.RetouchTool
import com.craftexpress.app.editing.retouch.SkinSmoothStroke

@Stable
data class PreviewFrame(
    val bitmap: Bitmap,
    val revision: Long,
)

@Stable
sealed interface PhotoEditorUiState {
    data object Loading : PhotoEditorUiState

    @Immutable
    data class Error(val error: ImageProcessingError) : PhotoEditorUiState

    @Stable
    data class Ready(
        val photoName: String,
        val sourceBitmap: Bitmap?,
        val cpuPreviewFrame: PreviewFrame?,
        val retouchedPreviewFrame: PreviewFrame? = null,
        val activeBackend: RenderBackend,
        val adjustments: EditAdjustments,
        val selectedCategory: AdjustmentCategory,
        val selectedParameter: AdjustmentParameter,
        val selectedCurveChannel: ToneCurveChannel = ToneCurveChannel.RGB,
        val selectedHslBand: HslColorBand = HslColorBand.RED,
        val selectedGradingZone: ColorGradingZone = ColorGradingZone.SHADOWS,
        val canUndo: Boolean,
        val canRedo: Boolean,
        val hasAdjustments: Boolean,
        val isComparingOriginal: Boolean,
        val isRenderingCpu: Boolean,
        val sourceColorSpace: SourceColorSpace = SourceColorSpace.UNKNOWN,
        val workingColorSpace: WorkingColorSpace = WorkingColorSpace.SRGB,
        val isRawDng: Boolean = false,
        val dynamicRange: DynamicRangeType = DynamicRangeType.SDR_8BIT,
        val sourceWidth: Int = 0,
        val sourceHeight: Int = 0,
        val detectedLensProfile: OpticsLensProfile? = null,
        val presets: List<PhotoPreset> = emptyList(),
        val activePresetId: String? = null,
        val activePresetAmount: Float = 100f,
        val presetThumbnails: Map<String, Bitmap> = emptyMap(),
        val selectedRetouchTool: RetouchTool = RetouchTool.HEAL,
        val healSize: Float = BlemishHealSpot.DEFAULT_RADIUS,
        val healFeather: Float = BlemishHealSpot.DEFAULT_FEATHER,
        val healOpacity: Float = BlemishHealSpot.DEFAULT_OPACITY,
        val redEyeSize: Float = RedEyeSpot.DEFAULT_RADIUS,
        val redEyeDarken: Float = RedEyeSpot.DEFAULT_DARKEN,
        val smoothSize: Float = SkinSmoothStroke.DEFAULT_RADIUS,
        val smoothAmount: Float = SkinSmoothStroke.DEFAULT_AMOUNT,
        val smoothFeather: Float = SkinSmoothStroke.DEFAULT_FEATHER,
        val showRetouchPins: Boolean = true,
        val isAnalyzingAutoEnhance: Boolean = false,
        val autoStrengthPercent: Float = 100f,
        val isAutoStrengthVisible: Boolean = false,
        val isComputingMask: Boolean = false,
        val showMaskOverlay: Boolean = false,
        val maskOverlayBitmap: Bitmap? = null,
        val activeAccelerator: InferenceAccelerator? = null,
        val maskBrushMode: MaskStrokeMode = MaskStrokeMode.ADD,
        val maskBrushSize: Float = MaskRefinementStroke.DEFAULT_RADIUS,
        val objectTapPositive: Boolean = true,
        val detectedFaces: List<DetectedFace> = emptyList(),
        val isDetectingFaces: Boolean = false,
        val faceDetectionStatus: String? = null,
        val faceBackendLabel: String? = null,
        val isAnalyzingReferenceMatch: Boolean = false,
        val isEstimatingDepth: Boolean = false,
        val showDepthMapOverlay: Boolean = false,
        val depthOverlayBitmap: Bitmap? = null,
        val depthBackendLabel: String? = null,
        val perspectivePreviewFrame: PreviewFrame? = null,
        val showHistogram: Boolean = false,
        val showShadowClipping: Boolean = false,
        val showHighlightClipping: Boolean = false,
        val histogramData: HistogramData? = null,
        val clippingOverlayFrame: PreviewFrame? = null,
        val exifFrameCaption: ExifFrameCaption = ExifFrameCaption(
            cameraTitle = null,
            specsLine = null,
            combinedLine = ExifFrameFormatter.DEFAULT_FALLBACK_CAPTION,
        ),
        val watermarkLogoBitmap: Bitmap? = null,
        val exportState: ExportUiState = ExportUiState.Hidden,
    ) : PhotoEditorUiState
}

@Immutable
sealed interface EditorMessage {
    data object ResetAllPerformed : EditorMessage
    data object SaveFailed : EditorMessage
    data object ExportCancelled : EditorMessage
    @Immutable
    data class PresetSaved(val name: String) : EditorMessage
    @Immutable
    data class PresetRenamed(val name: String) : EditorMessage
    @Immutable
    data class PresetDeleted(val name: String) : EditorMessage
    @Immutable
    data class PresetImported(val name: String) : EditorMessage
    data object PresetImportFailed : EditorMessage
    @Immutable
    data class PresetExported(val name: String) : EditorMessage
    data object PresetExportFailed : EditorMessage
    data object PresetOperationFailed : EditorMessage
    @Immutable
    data class AutoEnhanceApplied(val usedSubjectMask: Boolean) : EditorMessage
    data object AutoEnhanceUnavailable : EditorMessage
    data object ReferenceMatchFailed : EditorMessage
    @Immutable
    data class CubeLutImported(val name: String) : EditorMessage
    data object CubeLutImportFailed : EditorMessage
    @Immutable
    data class CubeLutExported(val name: String) : EditorMessage
    data object CubeLutExportFailed : EditorMessage
    data object WatermarkLogoImportFailed : EditorMessage
    data object PhotoAccessExpired : EditorMessage
}
