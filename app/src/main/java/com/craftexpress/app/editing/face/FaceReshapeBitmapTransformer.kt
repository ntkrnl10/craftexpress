package com.craftexpress.app.editing.face

import android.graphics.Bitmap
import com.craftexpress.app.editing.color.AndroidColorSpaceBridge
import com.craftexpress.app.editing.color.WorkingColorSpace

/**
 * Bitmap wrapper for [FaceReshapeProcessor] that reads and writes native pixels preserving
 * wide-gamut Display P3 or sRGB color spaces across preview and full-resolution export.
 */
object FaceReshapeBitmapTransformer {

    fun transform(
        source: Bitmap,
        faceReshape: FaceReshapeAdjustments,
        faces: List<DetectedFace>,
        workingColorSpace: WorkingColorSpace = AndroidColorSpaceBridge.toWorkingColorSpaceOrDefault(source.colorSpace),
    ): Bitmap {
        val valid = faceReshape.validated()
        if (!valid.hasActiveWarp || faces.isEmpty()) return source

        val selectedFace = faces.getOrNull(valid.faceIndex) ?: faces.firstOrNull() ?: return source
        val w = source.width
        val h = source.height
        if (w <= 0 || h <= 0) return source

        val srcPixels = IntArray(w * h)
        AndroidColorSpaceBridge.readNativeArgbPixels(source, srcPixels)
        val dstPixels = IntArray(w * h)

        FaceReshapeProcessor.applyToArgbPixels(
            source = srcPixels,
            destination = dstPixels,
            width = w,
            height = h,
            faceReshape = valid,
            face = selectedFace,
        )

        val output = AndroidColorSpaceBridge.createTaggedBitmap(
            width = w,
            height = h,
            workingColorSpace = workingColorSpace,
        )
        AndroidColorSpaceBridge.writeNativeArgbPixels(output, dstPixels)
        return output
    }
}
