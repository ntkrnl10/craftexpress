package com.craftexpress.app

import android.graphics.Bitmap
import android.graphics.Color
import android.os.Build
import androidx.core.net.toUri
import androidx.exifinterface.media.ExifInterface
import androidx.test.platform.app.InstrumentationRegistry
import com.craftexpress.app.editing.color.AndroidColorSpaceBridge
import com.craftexpress.app.editing.color.SourceColorSpace
import com.craftexpress.app.editing.color.WorkingColorSpace
import com.craftexpress.app.editing.export.ExportExifMetadataWriter
import com.craftexpress.app.editing.export.ExportSettings
import com.craftexpress.app.editing.export.StripPixelEditProcessor
import com.craftexpress.app.editing.geometry.AspectRatioPreset
import com.craftexpress.app.editing.geometry.CropRect
import com.craftexpress.app.editing.geometry.GeometryAdjustments
import com.craftexpress.app.editing.geometry.GeometryBitmapTransformer
import com.craftexpress.app.editing.geometry.GeometryMath
import com.craftexpress.app.editing.model.EditAdjustments
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class GeometryPipelineInstrumentedTest {

    @Test
    fun identityGeometryReturnsSourceBitmapUntouched() {
        val source = AndroidColorSpaceBridge.createTaggedBitmap(
            width = 16,
            height = 12,
            workingColorSpace = WorkingColorSpace.DISPLAY_P3,
        )
        source.eraseColor(Color.rgb(180, 90, 40))

        val out = GeometryBitmapTransformer.transformBitmap(
            source = source,
            fullSourceWidth = 16,
            fullSourceHeight = 12,
            geometry = GeometryAdjustments.Default,
            outputWidth = 16,
            outputHeight = 12,
            workingColorSpace = WorkingColorSpace.DISPLAY_P3,
        )
        assertSame(source, out)
        source.recycle()
    }

    @Test
    fun rotateFlipStraightenAndCropPreserveColorSpaceWithZeroEmptyCorners() {
        val srcW = 120
        val srcH = 80
        val source = AndroidColorSpaceBridge.createTaggedBitmap(
            width = srcW,
            height = srcH,
            workingColorSpace = WorkingColorSpace.DISPLAY_P3,
        )
        source.eraseColor(Color.rgb(140, 190, 80))

        val geo = GeometryAdjustments(
            rotationQuarterTurns = 1,
            flipHorizontal = true,
            straightenDegrees = 14f,
            cropRect = CropRect.Full,
            aspectRatioPreset = AspectRatioPreset.ORIGINAL,
        )
        val (outW, outH) = GeometryMath.computeOutputDimensions(srcW, srcH, geo)
        assertTrue(outW < outH) // rotated 90° from landscape 120x80 to portrait

        val transformed = GeometryBitmapTransformer.transformBitmap(
            source = source,
            fullSourceWidth = srcW,
            fullSourceHeight = srcH,
            geometry = geo,
            outputWidth = outW,
            outputHeight = outH,
            workingColorSpace = WorkingColorSpace.DISPLAY_P3,
        )

        assertEquals(outW, transformed.width)
        assertEquals(outH, transformed.height)
        assertEquals(
            SourceColorSpace.DISPLAY_P3,
            AndroidColorSpaceBridge.classify(transformed.colorSpace),
        )

        // All 4 corners must remain fully opaque (no black/transparent triangles)
        val corners = listOf(
            transformed.getPixel(0, 0),
            transformed.getPixel(outW - 1, 0),
            transformed.getPixel(0, outH - 1),
            transformed.getPixel(outW - 1, outH - 1),
        )
        for (pixel in corners) {
            assertEquals(255, Color.alpha(pixel))
            assertTrue(Color.green(pixel) > 100)
        }

        transformed.recycle()
        source.recycle()
    }

    @Test
    fun exportWithGeometryAndP3ColorSpaceWritesCorrectDimensionsAndExifTags() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val tempSrc = File.createTempFile("ce_geo_src_", ".jpg", context.cacheDir)
        val tempOut = File.createTempFile("ce_geo_out_", ".jpg", context.cacheDir)
        try {
            val src = AndroidColorSpaceBridge.createTaggedBitmap(
                width = 80,
                height = 60,
                workingColorSpace = WorkingColorSpace.DISPLAY_P3,
            )
            src.eraseColor(Color.rgb(180, 70, 50))
            tempSrc.outputStream().use { src.compress(Bitmap.CompressFormat.JPEG, 95, it) }

            val geo = GeometryAdjustments(
                rotationQuarterTurns = 1,
                straightenDegrees = 10f,
                cropRect = CropRect(0.2f, 0.2f, 0.8f, 0.8f),
            )
            val (outW, outH) = GeometryMath.computeOutputDimensions(80, 60, geo)
            val cropped = GeometryBitmapTransformer.transformBitmap(
                source = src,
                fullSourceWidth = 80,
                fullSourceHeight = 60,
                geometry = geo,
                outputWidth = outW,
                outputHeight = outH,
                workingColorSpace = WorkingColorSpace.DISPLAY_P3,
            )
            src.recycle()

            StripPixelEditProcessor.processPixelsByStrips(
                width = outW,
                height = outH,
                adjustments = EditAdjustments(exposure = 0.5f, geometry = geo),
                workingColorSpace = WorkingColorSpace.DISPLAY_P3,
                readStrip = { y, rows, buf -> cropped.getPixels(buf, 0, outW, 0, y, outW, rows) },
                writeStrip = { y, rows, buf -> cropped.setPixels(buf, 0, outW, 0, y, outW, rows) },
            )
            tempOut.outputStream().use { cropped.compress(Bitmap.CompressFormat.JPEG, 95, it) }
            cropped.recycle()

            assertTrue(
                ExportExifMetadataWriter.writeMetadata(
                    context = context,
                    sourceUri = tempSrc.toUri(),
                    targetFile = tempOut,
                    width = outW,
                    height = outH,
                    settings = ExportSettings(),
                    outputWorkingColorSpace = WorkingColorSpace.DISPLAY_P3,
                ),
            )
            val exif = ExifInterface(tempOut)
            assertEquals("65535", exif.getAttribute(ExifInterface.TAG_COLOR_SPACE))
            assertEquals(
                ExifInterface.ORIENTATION_NORMAL,
                exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, -1),
            )
            assertEquals(outW, exif.getAttributeInt(ExifInterface.TAG_IMAGE_WIDTH, -1))
            assertEquals(outH, exif.getAttributeInt(ExifInterface.TAG_IMAGE_LENGTH, -1))
            assertTrue(Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
        } finally {
            tempSrc.delete()
            tempOut.delete()
        }
    }
}
