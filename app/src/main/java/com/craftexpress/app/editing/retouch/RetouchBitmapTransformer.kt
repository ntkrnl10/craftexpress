package com.craftexpress.app.editing.retouch

import android.graphics.Bitmap
import com.craftexpress.app.editing.color.AndroidColorSpaceBridge
import com.craftexpress.app.editing.color.WorkingColorSpace

/**
 * Applies [RetouchAdjustments] to an Android [Bitmap] while preserving its
 * [WorkingColorSpace] natively (Display P3 / sRGB via [AndroidColorSpaceBridge]).
 */
object RetouchBitmapTransformer {

    fun transform(
        source: Bitmap,
        retouch: RetouchAdjustments,
        workingColorSpace: WorkingColorSpace,
    ): Bitmap {
        val valid = retouch.validated()
        if (valid.isDefault) return source

        val width = source.width
        val height = source.height
        if (width <= 0 || height <= 0) return source

        val pixels = IntArray(width * height)
        AndroidColorSpaceBridge.readNativeArgbPixels(source, pixels)
        RetouchProcessor.applyToArgbPixels(pixels, width, height, valid)

        val output = AndroidColorSpaceBridge.createTaggedBitmap(
            width = width,
            height = height,
            workingColorSpace = workingColorSpace,
        )
        AndroidColorSpaceBridge.writeNativeArgbPixels(output, pixels)
        return output
    }
}
