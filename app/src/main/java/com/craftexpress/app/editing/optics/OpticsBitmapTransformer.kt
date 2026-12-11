package com.craftexpress.app.editing.optics

import android.graphics.Bitmap
import com.craftexpress.app.editing.color.AndroidColorSpaceBridge
import com.craftexpress.app.editing.color.WorkingColorSpace
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers

/**
 * Applies MS8B [OpticsAdjustments] to an uncropped EXIF-oriented [Bitmap] in bounded
 * scanline strips while strictly preserving [WorkingColorSpace] via native pixel access.
 */
object OpticsBitmapTransformer {

    suspend fun transformBitmap(
        source: Bitmap,
        optics: OpticsAdjustments,
        workingColorSpace: WorkingColorSpace,
        dispatcher: CoroutineDispatcher = Dispatchers.Default,
    ): Bitmap {
        val valid = optics.validated()
        if (valid.isIdentity) return source

        val width = source.width
        val height = source.height
        val output = AndroidColorSpaceBridge.createTaggedBitmap(
            width = width,
            height = height,
            workingColorSpace = workingColorSpace,
        )

        AndroidColorSpaceBridge.withNativePixelAccess(source) {
            AndroidColorSpaceBridge.withNativePixelAccess(output) {
                OpticsMath.processOpticsByStrips(
                    width = width,
                    height = height,
                    optics = valid,
                    workingColorSpace = workingColorSpace,
                    readSourceRows = { startRow, rowCount, buffer ->
                        source.getPixels(buffer, 0, width, 0, startRow, width, rowCount)
                    },
                    writeOutputRows = { startRow, rowCount, buffer ->
                        output.setPixels(buffer, 0, width, 0, startRow, width, rowCount)
                    },
                    dispatcher = dispatcher,
                )
            }
        }

        return output
    }
}
