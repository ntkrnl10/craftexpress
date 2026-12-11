package com.craftexpress.app

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.ColorSpace
import android.os.Build
import androidx.core.net.toUri
import androidx.exifinterface.media.ExifInterface
import androidx.test.platform.app.InstrumentationRegistry
import com.craftexpress.app.editing.color.AndroidColorSpaceBridge
import com.craftexpress.app.editing.color.SourceColorSpace
import com.craftexpress.app.editing.color.WorkingColorSpace
import com.craftexpress.app.editing.export.ExportExifMetadataWriter
import com.craftexpress.app.editing.export.ExportSettings
import com.craftexpress.app.editing.model.EditAdjustments
import com.craftexpress.app.editing.pipeline.PhotoEditingEngine
import com.craftexpress.app.editing.pipeline.SourceImageDecoder
import com.craftexpress.app.editing.pipeline.WorkingImage
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ColorManagementInstrumentedTest {

    @Test
    fun classifiesNamedAndCustomIccStyleRgbProfilesAccurately() {
        assertEquals(
            SourceColorSpace.SRGB,
            AndroidColorSpaceBridge.classify(ColorSpace.get(ColorSpace.Named.SRGB)),
        )
        assertEquals(
            SourceColorSpace.DISPLAY_P3,
            AndroidColorSpaceBridge.classify(ColorSpace.get(ColorSpace.Named.DISPLAY_P3)),
        )
        assertEquals(
            SourceColorSpace.ADOBE_RGB,
            AndroidColorSpaceBridge.classify(ColorSpace.get(ColorSpace.Named.ADOBE_RGB)),
        )
        assertEquals(
            SourceColorSpace.BT_2020,
            AndroidColorSpaceBridge.classify(ColorSpace.get(ColorSpace.Named.BT2020)),
        )
        assertEquals(
            SourceColorSpace.UNKNOWN,
            AndroidColorSpaceBridge.classify(null),
        )

        // Custom Rgb instance (simulating ICC profile decoded from camera JPEG)
        val iccLikeP3 = ColorSpace.Rgb(
            "Camera Display P3",
            floatArrayOf(0.6805f, 0.3195f, 0.2652f, 0.6898f, 0.1501f, 0.0602f),
            floatArrayOf(0.3127f, 0.3290f),
            ColorSpace.Rgb.TransferParameters(1.0 / 1.055, 0.055 / 1.055, 1.0 / 12.92, 0.04045, 2.4),
        )
        assertEquals(SourceColorSpace.DISPLAY_P3, AndroidColorSpaceBridge.classify(iccLikeP3))
    }

    @Test
    fun photoEditingEnginePreservesDisplayP3ColorSpaceOnCpuRender() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val engine = PhotoEditingEngine(SourceImageDecoder(context))

        val sourceBitmap = AndroidColorSpaceBridge.createTaggedBitmap(
            width = 16,
            height = 16,
            workingColorSpace = WorkingColorSpace.DISPLAY_P3,
        )
        // Write saturated P3 primary red (outside sRGB gamut!) natively into Display P3 storage
        val p3PureRed = Color.rgb(255, 0, 0)
        AndroidColorSpaceBridge.writeNativeArgbPixels(sourceBitmap, IntArray(16 * 16) { p3PureRed })
        val working = WorkingImage(
            bitmap = sourceBitmap,
            sourceWidth = 16,
            sourceHeight = 16,
            sourceColorSpace = SourceColorSpace.DISPLAY_P3,
            workingColorSpace = WorkingColorSpace.DISPLAY_P3,
        )

        val identityRendered = engine.renderBitmap(
            source = working,
            adjustments = EditAdjustments.Default,
        )
        val identityPixels = IntArray(16 * 16)
        AndroidColorSpaceBridge.readNativeArgbPixels(identityRendered, identityPixels)
        assertEquals(p3PureRed, identityPixels[0])
        identityRendered.recycle()

        val rendered = engine.renderBitmap(
            source = working,
            adjustments = EditAdjustments(exposure = 0.5f),
        )
        assertEquals(
            SourceColorSpace.DISPLAY_P3,
            AndroidColorSpaceBridge.classify(rendered.colorSpace),
        )
        rendered.recycle()
        sourceBitmap.recycle()
    }

    @Test
    fun colorimetricConversionUpdatesPixelValuesInsteadOfRelabeling() {
        val p3Bitmap = AndroidColorSpaceBridge.createTaggedBitmap(
            width = 4,
            height = 4,
            workingColorSpace = WorkingColorSpace.DISPLAY_P3,
        )
        // Native Display P3 reddish orange shifts toward higher sRGB R and lower G when mapped to sRGB
        val p3Pixel = Color.rgb(200, 40, 30)
        AndroidColorSpaceBridge.writeNativeArgbPixels(p3Bitmap, IntArray(4 * 4) { p3Pixel })

        val srgbBitmap = AndroidColorSpaceBridge.convertBitmapColorSpaceIfNeeded(
            source = p3Bitmap,
            target = WorkingColorSpace.SRGB,
        )
        assertEquals(
            SourceColorSpace.SRGB,
            AndroidColorSpaceBridge.classify(srgbBitmap.colorSpace),
        )
        val converted = srgbBitmap.getPixel(0, 0)
        assertNotEquals(p3Pixel, converted)
        assertTrue(Color.red(converted) > 200)
        assertTrue(Color.green(converted) < 40)
        srgbBitmap.recycle()
        p3Bitmap.recycle()
    }

    @Test
    fun exportMetadataWriterTagsColorSpaceAndRoundTripsFormats() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val tempSource = File.createTempFile("ce_src_", ".jpg", context.cacheDir)
        val tempJpeg = File.createTempFile("ce_out_", ".jpg", context.cacheDir)
        val tempPng = File.createTempFile("ce_out_", ".png", context.cacheDir)
        val tempWebp = File.createTempFile("ce_out_", ".webp", context.cacheDir)

        try {
            val p3Bitmap = AndroidColorSpaceBridge.createTaggedBitmap(
                width = 8,
                height = 8,
                workingColorSpace = WorkingColorSpace.DISPLAY_P3,
            )
            p3Bitmap.eraseColor(Color.rgb(180, 60, 40))

            tempSource.outputStream().use { p3Bitmap.compress(Bitmap.CompressFormat.JPEG, 95, it) }
            tempJpeg.outputStream().use { p3Bitmap.compress(Bitmap.CompressFormat.JPEG, 95, it) }
            tempPng.outputStream().use { p3Bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            val webpFmt = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                Bitmap.CompressFormat.WEBP_LOSSY
            } else {
                @Suppress("DEPRECATION")
                Bitmap.CompressFormat.WEBP
            }
            tempWebp.outputStream().use { p3Bitmap.compress(webpFmt, 92, it) }
            p3Bitmap.recycle()

            assertTrue(
                ExportExifMetadataWriter.writeMetadata(
                    context = context,
                    sourceUri = tempSource.toUri(),
                    targetFile = tempJpeg,
                    width = 8,
                    height = 8,
                    settings = ExportSettings(),
                    outputWorkingColorSpace = WorkingColorSpace.DISPLAY_P3,
                ),
            )
            assertEquals(
                "65535",
                ExifInterface(tempJpeg).getAttribute(ExifInterface.TAG_COLOR_SPACE),
            )

            assertTrue(
                ExportExifMetadataWriter.writeMetadata(
                    context = context,
                    sourceUri = tempSource.toUri(),
                    targetFile = tempPng,
                    width = 8,
                    height = 8,
                    settings = ExportSettings(),
                    outputWorkingColorSpace = WorkingColorSpace.SRGB,
                ),
            )
            assertEquals(
                "1",
                ExifInterface(tempPng).getAttribute(ExifInterface.TAG_COLOR_SPACE),
            )

            val decodedJpeg = BitmapFactory.decodeFile(tempJpeg.absolutePath)
            assertNotNull(decodedJpeg)
            assertEquals(
                SourceColorSpace.DISPLAY_P3,
                AndroidColorSpaceBridge.classify(decodedJpeg.colorSpace),
            )
            decodedJpeg.recycle()

            assertTrue(tempWebp.length() > 0L)
        } finally {
            tempSource.delete()
            tempJpeg.delete()
            tempPng.delete()
            tempWebp.delete()
        }
    }
}
