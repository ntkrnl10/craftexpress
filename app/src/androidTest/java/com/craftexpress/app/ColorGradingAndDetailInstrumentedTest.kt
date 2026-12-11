package com.craftexpress.app

import android.graphics.Bitmap
import android.graphics.Color
import android.os.Build
import androidx.test.platform.app.InstrumentationRegistry
import com.craftexpress.app.editing.color.AndroidColorSpaceBridge
import com.craftexpress.app.editing.color.SourceColorSpace
import com.craftexpress.app.editing.color.WorkingColorSpace
import com.craftexpress.app.editing.detail.DetailAdjustments
import com.craftexpress.app.editing.export.StripPixelEditProcessor
import com.craftexpress.app.editing.grading.ColorGradingAdjustments
import com.craftexpress.app.editing.grading.ColorWheelAdjustment
import com.craftexpress.app.editing.model.EditAdjustments
import com.craftexpress.app.editing.pipeline.AgslAdjustmentShader
import com.craftexpress.app.editing.pipeline.PhotoEditingEngine
import com.craftexpress.app.editing.pipeline.SourceImageDecoder
import com.craftexpress.app.editing.pipeline.WorkingImage
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ColorGradingAndDetailInstrumentedTest {

    @Test
    fun colorGradingAndDetailCpuAndStripRenderPreserveDisplayP3AndStayBitExact() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val engine = PhotoEditingEngine(SourceImageDecoder(context))

        val width = 32
        val height = 32
        val sourceBitmap = AndroidColorSpaceBridge.createTaggedBitmap(
            width = width,
            height = height,
            workingColorSpace = WorkingColorSpace.DISPLAY_P3,
        )
        val rawPixels = IntArray(width * height) { i ->
            val x = i % width
            val y = i / width
            val r = (40 + x * 6).coerceIn(0, 255)
            val g = (80 + ((x + y) % 3) * 20).coerceIn(0, 255)
            val b = (110 + y * 4).coerceIn(0, 255)
            Color.rgb(r, g, b)
        }
        AndroidColorSpaceBridge.writeNativeArgbPixels(sourceBitmap, rawPixels)

        val adjustments = EditAdjustments(
            exposure = 0.25f,
            colorGrading = ColorGradingAdjustments(
                shadows = ColorWheelAdjustment(hue = 220f, saturation = 45f, luminance = -12f),
                highlights = ColorWheelAdjustment(hue = 40f, saturation = 35f, luminance = 10f),
                blending = 60f,
                balance = -15f,
            ),
            detail = DetailAdjustments(
                sharpening = 45f,
                sharpeningRadius = 1.4f,
                sharpeningMasking = 30f,
                luminanceNoiseReduction = 35f,
                colorNoiseReduction = 45f,
            ),
        )

        val rendered = engine.renderBitmap(
            source = WorkingImage(
                bitmap = sourceBitmap,
                sourceWidth = width,
                sourceHeight = height,
                sourceColorSpace = SourceColorSpace.DISPLAY_P3,
                workingColorSpace = WorkingColorSpace.DISPLAY_P3,
            ),
            adjustments = adjustments,
        )

        assertEquals(
            SourceColorSpace.DISPLAY_P3,
            AndroidColorSpaceBridge.classify(rendered.colorSpace),
        )

        val expectedPixels = IntArray(width * height)
        AndroidColorSpaceBridge.readNativeArgbPixels(rendered, expectedPixels)

        val workBitmap = sourceBitmap.copy(Bitmap.Config.ARGB_8888, true)
        val rowBufferPixels = IntArray(width * height)
        AndroidColorSpaceBridge.withNativePixelAccess(workBitmap) {
            StripPixelEditProcessor.processPixelsByStrips(
                width = width,
                height = height,
                stripHeight = 5,
                adjustments = adjustments,
                workingColorSpace = WorkingColorSpace.DISPLAY_P3,
                readStrip = { y, rows, buf -> workBitmap.getPixels(buf, 0, width, 0, y, width, rows) },
                writeStrip = { y, rows, buf -> workBitmap.setPixels(buf, 0, width, 0, y, width, rows) },
            )
        }
        AndroidColorSpaceBridge.readNativeArgbPixels(workBitmap, rowBufferPixels)

        assertArrayEquals(expectedPixels, rowBufferPixels)

        workBitmap.recycle()
        rendered.recycle()
        sourceBitmap.recycle()
    }

    @Test
    fun agslShaderCompilesColorGradingAndChainedDetailEffectsOnApi33Plus() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return

        val gradingOnly = EditAdjustments(
            colorGrading = ColorGradingAdjustments(
                midtones = ColorWheelAdjustment(hue = 150f, saturation = 40f, luminance = 10f),
            ),
        )
        val detailOnly = EditAdjustments(
            detail = DetailAdjustments(
                sharpening = 60f,
                sharpeningRadius = 1.8f,
                sharpeningMasking = 40f,
                luminanceNoiseReduction = 50f,
                colorNoiseReduction = 50f,
            ),
        )
        val combined = EditAdjustments(
            exposure = 0.5f,
            colorGrading = gradingOnly.colorGrading,
            detail = detailOnly.detail,
        )

        assertNotNull(AgslAdjustmentShader.createRenderEffect(gradingOnly, WorkingColorSpace.DISPLAY_P3))
        assertNotNull(AgslAdjustmentShader.createRenderEffect(detailOnly, WorkingColorSpace.SRGB))
        assertNotNull(AgslAdjustmentShader.createRenderEffect(combined, WorkingColorSpace.DISPLAY_P3))
        assertTrue(AgslAdjustmentShader.isSupported())
    }
}
