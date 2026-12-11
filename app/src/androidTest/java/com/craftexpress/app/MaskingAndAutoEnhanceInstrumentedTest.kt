package com.craftexpress.app

import android.graphics.Bitmap
import android.graphics.Color
import androidx.test.platform.app.InstrumentationRegistry
import com.craftexpress.app.editing.ai.AutoEnhanceAnalyzer
import com.craftexpress.app.editing.ai.InteractiveObjectMaskEngine
import com.craftexpress.app.editing.ai.LiteRtSubjectMaskEngine
import com.craftexpress.app.editing.ai.MediaPipeInteractiveObjectMaskEngine
import com.craftexpress.app.editing.ai.SubjectMaskEngine
import com.craftexpress.app.editing.ai.SubjectMaskResult
import com.craftexpress.app.editing.color.AndroidColorSpaceBridge
import com.craftexpress.app.editing.color.SourceColorSpace
import com.craftexpress.app.editing.color.WorkingColorSpace
import com.craftexpress.app.editing.face.DetectedFace
import com.craftexpress.app.editing.face.FaceDetectionResult
import com.craftexpress.app.editing.face.FaceReshapeAdjustments
import com.craftexpress.app.editing.face.FaceReshapeBitmapTransformer
import com.craftexpress.app.editing.face.MediaPipeFaceLandmarkEngine
import com.craftexpress.app.editing.face.NoOpFaceLandmarkEngine
import com.craftexpress.app.editing.masking.LocalMaskAdjustments
import com.craftexpress.app.editing.masking.MaskCompositionEngine
import com.craftexpress.app.editing.masking.MaskPromptPoint
import com.craftexpress.app.editing.masking.MaskRefinementStroke
import com.craftexpress.app.editing.masking.MaskSourceMode
import com.craftexpress.app.editing.masking.MaskTarget
import com.craftexpress.app.editing.masking.MaskingAdjustments
import com.craftexpress.app.editing.masking.MaskingBitmapTransformer
import com.craftexpress.app.editing.model.EditAdjustments
import com.craftexpress.app.editing.retouch.NormalizedPoint
import com.craftexpress.app.editing.retouch.RetouchAdjustments
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MaskingAndAutoEnhanceInstrumentedTest {

    @Test
    fun bundledDeepLabModelRunsViaLiteRtAndMaskingPreservesDisplayP3() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val engine = LiteRtSubjectMaskEngine(context)

        val width = 128
        val height = 128
        val p3Bitmap = AndroidColorSpaceBridge.createTaggedBitmap(
            width = width,
            height = height,
            workingColorSpace = WorkingColorSpace.DISPLAY_P3,
        )
        val pixels = IntArray(width * height) { idx ->
            val x = idx % width
            val y = idx / width
            val isPortraitSilhouette = x in 40..88 && y in 20..120
            if (isPortraitSilhouette) {
                Color.rgb(175, 130, 110)
            } else {
                Color.rgb(35, 65, 120)
            }
        }
        AndroidColorSpaceBridge.writeNativeArgbPixels(p3Bitmap, pixels)

        val maskResult = engine.computeSubjectMask(p3Bitmap)
        assertTrue(maskResult.mask.width in 1..384)
        assertTrue(maskResult.mask.height in 1..384)
        assertTrue(maskResult.subjectCoverage in 0.01f..0.99f)

        val maskedBitmap = MaskingBitmapTransformer.transformLocalLayers(
            source = p3Bitmap,
            retouch = RetouchAdjustments.Default,
            masking = MaskingAdjustments(
                enabled = true,
                target = MaskTarget.BACKGROUND,
                adjustments = LocalMaskAdjustments(
                    exposure = -0.6f,
                    saturation = -40f,
                    blurAmount = 35f,
                ),
            ),
            subjectMask = maskResult.mask,
            workingColorSpace = WorkingColorSpace.DISPLAY_P3,
        )
        assertEquals(
            SourceColorSpace.DISPLAY_P3,
            AndroidColorSpaceBridge.classify(maskedBitmap.colorSpace),
        )

        val autoOutcome = AutoEnhanceAnalyzer.analyzeBitmap(
            bitmap = p3Bitmap,
            baseAdjustments = EditAdjustments.Default,
            subjectMask = maskResult.mask,
            workingColorSpace = WorkingColorSpace.DISPLAY_P3,
        )
        assertTrue(autoOutcome.adjustments.hasTonalOrColorChanges)

        engine.release()
        if (maskedBitmap !== p3Bitmap && !maskedBitmap.isRecycled) maskedBitmap.recycle()
        if (!p3Bitmap.isRecycled) p3Bitmap.recycle()
    }

    @Test
    fun bundledMagicTouchManualBrushZeroInferenceAndFaceReshapePreserveDisplayP3() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val interactiveEngine = MediaPipeInteractiveObjectMaskEngine(context)
        val faceEngine = MediaPipeFaceLandmarkEngine(context)

        val w = 128
        val h = 128
        val p3Bitmap = AndroidColorSpaceBridge.createTaggedBitmap(
            width = w,
            height = h,
            workingColorSpace = WorkingColorSpace.DISPLAY_P3,
        )
        val pixels = IntArray(w * h) { idx ->
            val x = idx % w
            val y = idx / w
            if (x in 36..92 && y in 36..92) {
                Color.rgb(210, 80, 60)
            } else {
                Color.rgb(40, 75, 115)
            }
        }
        AndroidColorSpaceBridge.writeNativeArgbPixels(p3Bitmap, pixels)

        // 1. Offline bundled MediaPipe interactive segmentation runs and stays bounded <= 384 px
        val objResult = interactiveEngine.segmentByPoints(
            bitmap = p3Bitmap,
            promptPoints = listOf(MaskPromptPoint(x = 0.5f, y = 0.5f, positive = true)),
        )
        assertTrue(objResult.mask.width in 1..384)
        assertTrue(objResult.mask.height in 1..384)
        val centerAlpha = objResult.mask.alphaAt(w / 2, h / 2)
        val cornerAlpha = objResult.mask.alphaAt(0, 0)
        assertTrue(
            "Expected center alpha > 0.35f (center=$centerAlpha, corner=$cornerAlpha, cov=${objResult.subjectCoverage}, acc=${objResult.accelerator})",
            centerAlpha > 0.35f,
        )

        // 2. Manual Brush mode guarantees zero ML inference on any neural/interactive engine
        val spySubject = object : SubjectMaskEngine {
            override suspend fun computeSubjectMask(bitmap: Bitmap): SubjectMaskResult {
                throw AssertionError("SubjectMaskEngine must never be called in MANUAL_BRUSH mode")
            }

            override fun computeSubjectMaskFromPixels(pixels: IntArray, width: Int, height: Int): SubjectMaskResult {
                throw AssertionError("SubjectMaskEngine must never be called in MANUAL_BRUSH mode")
            }

            override fun release() {}
        }
        val spyInteractive = object : InteractiveObjectMaskEngine {
            override val accelerator = com.craftexpress.app.editing.ai.InferenceAccelerator.CPU_SALIENCY_FALLBACK
            override val backendLabel = "Spy"
            override suspend fun segmentByPoints(
                bitmap: Bitmap,
                promptPoints: List<MaskPromptPoint>,
                feather: Float,
            ): SubjectMaskResult {
                throw AssertionError("InteractiveObjectMaskEngine must never be called in MANUAL_BRUSH mode")
            }
        }
        val brushComposed = MaskCompositionEngine.composeMask(
            previewBitmap = p3Bitmap,
            masking = MaskingAdjustments(
                enabled = true,
                sourceMode = MaskSourceMode.MANUAL_BRUSH,
                refinementStrokes = listOf(
                    MaskRefinementStroke(
                        id = "b1",
                        points = listOf(NormalizedPoint(0.25f, 0.25f), NormalizedPoint(0.5f, 0.5f)),
                        radius = 0.1f,
                    ),
                ),
            ),
            subjectMaskEngine = spySubject,
            interactiveObjectMaskEngine = spyInteractive,
            faceLandmarkEngine = NoOpFaceLandmarkEngine(),
        )
        assertTrue(brushComposed.mask.alphaAt(w / 2, h / 2) > 0.8f)

        // 3. Offline MediaPipe FaceLandmarker initializes cleanly without crash + FaceReshape preserves Display P3
        val faceResult = faceEngine.detectFaces(p3Bitmap)
        assertTrue(faceResult is FaceDetectionResult.Success)

        val syntheticFace = DetectedFace.syntheticTestFace()
        val reshaped = FaceReshapeBitmapTransformer.transform(
            source = p3Bitmap,
            faceReshape = FaceReshapeAdjustments(eyeSize = 60f, jawSlim = 40f),
            faces = listOf(syntheticFace),
            workingColorSpace = WorkingColorSpace.DISPLAY_P3,
        )
        assertEquals(
            SourceColorSpace.DISPLAY_P3,
            AndroidColorSpaceBridge.classify(reshaped.colorSpace),
        )

        interactiveEngine.releaseResources()
        faceEngine.releaseResources()
        if (reshaped !== p3Bitmap && !reshaped.isRecycled) reshaped.recycle()
        if (!p3Bitmap.isRecycled) p3Bitmap.recycle()
    }
}
