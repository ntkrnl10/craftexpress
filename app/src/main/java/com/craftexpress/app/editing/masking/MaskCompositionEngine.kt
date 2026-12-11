package com.craftexpress.app.editing.masking

import android.graphics.Bitmap
import androidx.core.graphics.scale
import com.craftexpress.app.editing.ai.InferenceAccelerator
import com.craftexpress.app.editing.ai.InteractiveObjectMaskEngine
import com.craftexpress.app.editing.ai.SubjectMaskEngine
import com.craftexpress.app.editing.color.AndroidColorSpaceBridge
import com.craftexpress.app.editing.face.DetectedFace
import com.craftexpress.app.editing.face.FaceLandmarkEngine
import com.craftexpress.app.editing.face.FaceDetectionResult

/**
 * Result of composing a [SoftMaskBuffer] across MS8E-1 Auto Subject and MS8E-2 Object Tap,
 * Manual Brush, and Face Skin modes with morphological cleanup, edge refinement, and Add/Erase strokes.
 */
data class ComposedMaskOutcome(
    val mask: SoftMaskBuffer,
    val accelerator: InferenceAccelerator,
    val backendLabel: String,
    val detectedFaces: List<DetectedFace> = emptyList(),
)

/**
 * Unified non-destructive mask composition pipeline shared between preview rendering and
 * full-resolution strip export.
 */
object MaskCompositionEngine {

    suspend fun composeMask(
        previewBitmap: Bitmap,
        masking: MaskingAdjustments,
        subjectMaskEngine: SubjectMaskEngine,
        interactiveObjectMaskEngine: InteractiveObjectMaskEngine,
        faceLandmarkEngine: FaceLandmarkEngine,
        selectedFaceIndex: Int = 0,
        cachedFaces: List<DetectedFace>? = null,
    ): ComposedMaskOutcome {
        val valid = masking.validated()
        val (gw, gh) = SoftMaskBuffer.computeBoundedDimensions(
            previewBitmap.width,
            previewBitmap.height,
        )

        var accelerator = InferenceAccelerator.CPU_XNNPACK
        var backendLabel = "Manual Brush"
        var resolvedFaces = cachedFaces.orEmpty()

        val rawBaseMask: SoftMaskBuffer = when (valid.sourceMode) {
            MaskSourceMode.MANUAL_BRUSH -> {
                // Zero neural/ML inference for pure Manual Brush mode.
                SoftMaskBuffer.createEmpty(gw, gh)
            }

            MaskSourceMode.OBJECT_TAP -> {
                if (valid.promptPoints.none { it.positive }) {
                    backendLabel = interactiveObjectMaskEngine.backendLabel
                    accelerator = interactiveObjectMaskEngine.accelerator
                    SoftMaskBuffer.createEmpty(gw, gh)
                } else {
                    val res = interactiveObjectMaskEngine.segmentByPoints(
                        bitmap = previewBitmap,
                        promptPoints = valid.promptPoints,
                        feather = valid.feather,
                    )
                    accelerator = res.accelerator
                    backendLabel = interactiveObjectMaskEngine.backendLabel
                    MaskCleanupProcessor.cleanupAiMask(res.mask)
                }
            }

            MaskSourceMode.FACE_SKIN -> {
                val faces = if (cachedFaces != null) {
                    cachedFaces
                } else {
                    when (val det = faceLandmarkEngine.detectFaces(previewBitmap)) {
                        is FaceDetectionResult.Success -> {
                            accelerator = det.accelerator
                            backendLabel = det.backendLabel
                            det.faces
                        }
                        is FaceDetectionResult.Unavailable -> emptyList()
                    }
                }
                resolvedFaces = faces
                val face = faces.getOrNull(selectedFaceIndex) ?: faces.firstOrNull()
                if (face != null) {
                    face.rasterizeFaceSkinMask(gw, gh)
                } else {
                    SoftMaskBuffer.createEmpty(gw, gh)
                }
            }

            MaskSourceMode.AUTO_SUBJECT -> {
                val res = subjectMaskEngine.computeSubjectMask(previewBitmap)
                accelerator = res.accelerator
                backendLabel = res.accelerator.label
                MaskCleanupProcessor.cleanupAiMask(res.mask)
            }
        }

        // Edge-refine neural/color/face base masks via luminance guide before compositing explicit brush strokes.
        val edgeRefinedBase = if (valid.sourceMode == MaskSourceMode.MANUAL_BRUSH) {
            rawBaseMask
        } else {
            val guideBitmap = if (previewBitmap.width == gw && previewBitmap.height == gh) {
                previewBitmap
            } else {
                previewBitmap.scale(gw, gh)
            }
            val guidePixels = IntArray(gw * gh)
            try {
                AndroidColorSpaceBridge.withNativePixelAccess(guideBitmap) {
                    guideBitmap.getPixels(guidePixels, 0, gw, 0, 0, gw, gh)
                }
            } finally {
                if (guideBitmap !== previewBitmap && !guideBitmap.isRecycled) {
                    guideBitmap.recycle()
                }
            }
            MaskEdgeRefiner.refine(
                coarseMask = rawBaseMask,
                guideArgb = guidePixels,
                guideWidth = gw,
                guideHeight = gh,
                feather = valid.feather,
            )
        }

        val finalMask = MaskCleanupProcessor.applyRefinementStrokes(
            baseMask = edgeRefinedBase,
            strokes = valid.refinementStrokes,
        )

        return ComposedMaskOutcome(
            mask = finalMask,
            accelerator = accelerator,
            backendLabel = backendLabel,
            detectedFaces = resolvedFaces,
        )
    }
}
