package com.craftexpress.app.editing.masking

import android.graphics.Bitmap
import com.craftexpress.app.editing.color.AndroidColorSpaceBridge
import com.craftexpress.app.editing.color.WorkingColorSpace
import com.craftexpress.app.editing.face.DetectedFace
import com.craftexpress.app.editing.face.FaceReshapeAdjustments
import com.craftexpress.app.editing.face.FaceReshapeProcessor
import com.craftexpress.app.editing.retouch.RetouchAdjustments
import com.craftexpress.app.editing.retouch.RetouchProcessor

/**
 * Renders local CPU layers ([RetouchAdjustments] + [FaceReshapeAdjustments] + [MaskingAdjustments])
 * on the bounded preview bitmap while preserving native wide-gamut Display P3 / sRGB pixel values
 * so AGSL GPU shaders can composite global Light/Color/Curves/Detail/FX cleanly on top at 60fps.
 */
object MaskingBitmapTransformer {

    fun transformLocalLayers(
        source: Bitmap,
        retouch: RetouchAdjustments,
        masking: MaskingAdjustments,
        subjectMask: SoftMaskBuffer?,
        workingColorSpace: WorkingColorSpace,
        faceReshape: FaceReshapeAdjustments = FaceReshapeAdjustments.Default,
        detectedFaces: List<DetectedFace> = emptyList(),
    ): Bitmap {
        val validRetouch = retouch.validated()
        val validFace = faceReshape.validated()
        val validMasking = masking.validated()
        val selectedFace = if (validFace.hasActiveWarp && detectedFaces.isNotEmpty()) {
            detectedFaces.getOrNull(validFace.faceIndex) ?: detectedFaces.firstOrNull()
        } else {
            null
        }
        val applyRetouch = !validRetouch.isDefault
        val applyFaceReshape = validFace.hasActiveWarp && selectedFace != null
        val applyMasking = validMasking.hasActiveEffect && subjectMask != null
        if (!applyRetouch && !applyFaceReshape && !applyMasking) return source

        val width = source.width
        val height = source.height
        if (width <= 0 || height <= 0) return source

        var working = IntArray(width * height)
        AndroidColorSpaceBridge.readNativeArgbPixels(source, working)

        if (applyRetouch) {
            RetouchProcessor.applyToArgbPixels(working, width, height, validRetouch)
        }
        if (applyFaceReshape) {
            val reshaped = IntArray(width * height)
            FaceReshapeProcessor.applyToArgbPixels(
                source = working,
                destination = reshaped,
                width = width,
                height = height,
                faceReshape = validFace,
                face = selectedFace,
            )
            working = reshaped
        }
        if (applyMasking) {
            val maskedOut = IntArray(width * height)
            MaskingProcessor.applyToArgbPixels(
                source = working,
                destination = maskedOut,
                width = width,
                height = height,
                masking = validMasking,
                subjectMask = subjectMask!!,
                workingColorSpace = workingColorSpace,
            )
            working = maskedOut
        }

        val output = AndroidColorSpaceBridge.createTaggedBitmap(
            width = width,
            height = height,
            workingColorSpace = workingColorSpace,
        )
        AndroidColorSpaceBridge.writeNativeArgbPixels(output, working)
        return output
    }
}
