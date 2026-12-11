package com.craftexpress.app

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.os.Build
import androidx.core.graphics.createBitmap
import com.craftexpress.app.editing.export.StripPixelEditProcessor
import com.craftexpress.app.editing.model.EditAdjustments
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream

class PhotoExportPipelineInstrumentedTest {

    @Test
    fun stripProcessingAndFormatCompressionPreserveDimensionsAlphaAndUntouchedSource() = runBlocking {
        val width = 32
        val height = 24
        val source = createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val originalColor = Color.argb(128, 200, 90, 50)
        source.eraseColor(originalColor)
        val sourceBefore = IntArray(width * height)
        source.getPixels(sourceBefore, 0, width, 0, 0, width, height)

        val workBitmap = source.copy(Bitmap.Config.ARGB_8888, true)
        StripPixelEditProcessor.processPixelsByStrips(
            width = width,
            height = height,
            stripHeight = 8,
            adjustments = EditAdjustments(saturation = -100f),
            readStrip = { y, rows, buffer ->
                workBitmap.getPixels(buffer, 0, width, 0, y, width, rows)
            },
            writeStrip = { y, rows, buffer ->
                workBitmap.setPixels(buffer, 0, width, 0, y, width, rows)
            },
        )

        // Source remains untouched bit-for-bit across premultiplied storage.
        val sourceAfter = IntArray(width * height)
        source.getPixels(sourceAfter, 0, width, 0, 0, width, height)
        assertArrayEquals(sourceBefore, sourceAfter)
        assertEquals(128, Color.alpha(sourceAfter[0]))

        // Alpha preserved in PNG.
        val pngBytes = ByteArrayOutputStream().use { out ->
            assertTrue(workBitmap.compress(Bitmap.CompressFormat.PNG, 100, out))
            out.toByteArray()
        }
        val decodedPng = BitmapFactory.decodeByteArray(pngBytes, 0, pngBytes.size)
        assertEquals(width, decodedPng.width)
        assertEquals(height, decodedPng.height)
        assertEquals(128, Color.alpha(decodedPng.getPixel(0, 0)))

        // JPEG & WebP encode cleanly.
        val jpgBytes = ByteArrayOutputStream().use { out ->
            assertTrue(workBitmap.compress(Bitmap.CompressFormat.JPEG, 92, out))
            out.toByteArray()
        }
        assertTrue(jpgBytes.isNotEmpty())

        val webpFormat = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Bitmap.CompressFormat.WEBP_LOSSY
        } else {
            @Suppress("DEPRECATION")
            Bitmap.CompressFormat.WEBP
        }
        val webpBytes = ByteArrayOutputStream().use { out ->
            assertTrue(workBitmap.compress(webpFormat, 90, out))
            out.toByteArray()
        }
        assertTrue(webpBytes.isNotEmpty())
    }
}
