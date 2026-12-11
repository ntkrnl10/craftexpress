package com.craftexpress.app

import android.graphics.Bitmap
import android.graphics.Color
import android.os.Build
import androidx.test.platform.app.InstrumentationRegistry
import com.craftexpress.app.editing.color.AndroidColorSpaceBridge
import com.craftexpress.app.editing.color.SourceColorSpace
import com.craftexpress.app.editing.color.WorkingColorSpace
import com.craftexpress.app.editing.detail.DetailAdjustments
import com.craftexpress.app.editing.effects.EffectsAdjustments
import com.craftexpress.app.editing.export.StripPixelEditProcessor
import com.craftexpress.app.editing.geometry.CropRect
import com.craftexpress.app.editing.geometry.GeometryAdjustments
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

class EffectsPipelineInstrumentedTest {

    @Test
    fun effectsCpuAndStripRenderPreserveDisplayP3AndStayBitExact() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val engine = PhotoEditingEngine(SourceImageDecoder(context))

        val width = 36
        val height = 30
        val sourceBitmap = AndroidColorSpaceBridge.createTaggedBitmap(
            width = width,
            height = height,
            workingColorSpace = WorkingColorSpace.DISPLAY_P3,
        )
        val rawPixels = IntArray(width * height) { i ->
            val x = i % width
            val y = i / width
            val r = (55 + x * 5).coerceIn(0, 255)
            val g = (85 + ((x * 3 + y * 5) % 4) * 18).coerceIn(0, 255)
            val b = (115 + y * 4).coerceIn(0, 255)
            Color.rgb(r, g, b)
        }
        AndroidColorSpaceBridge.writeNativeArgbPixels(sourceBitmap, rawPixels)

        val adjustments = EditAdjustments(
            exposure = 0.2f,
            detail = DetailAdjustments(
                sharpening = 35f,
                luminanceNoiseReduction = 20f,
            ),
            effects = EffectsAdjustments(
                texture = 40f,
                clarity = 35f,
                dehaze = 25f,
                vignetteAmount = -50f,
                vignetteMidpoint = 55f,
                vignetteFeather = 45f,
                grainAmount = 30f,
                grainSize = 40f,
                glowAmount = 45f,
                glowRadius = 60f,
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
        val stripPixels = IntArray(width * height)
        AndroidColorSpaceBridge.withNativePixelAccess(workBitmap) {
            StripPixelEditProcessor.processPixelsByStrips(
                width = width,
                height = height,
                stripHeight = 6,
                adjustments = adjustments,
                workingColorSpace = WorkingColorSpace.DISPLAY_P3,
                readStrip = { y, rows, buf -> workBitmap.getPixels(buf, 0, width, 0, y, width, rows) },
                writeStrip = { y, rows, buf -> workBitmap.setPixels(buf, 0, width, 0, y, width, rows) },
            )
        }
        AndroidColorSpaceBridge.readNativeArgbPixels(workBitmap, stripPixels)

        assertArrayEquals(expectedPixels, stripPixels)

        workBitmap.recycle()
        rendered.recycle()
        sourceBitmap.recycle()
    }

    @Test
    fun agslCompilesAllEffectsPassesWithCropAndDisplayP3OnApi33Plus() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return

        val presenceOnly = EditAdjustments(
            effects = EffectsAdjustments(texture = 45f, clarity = 30f, dehaze = -25f),
        )
        val filmFxOnly = EditAdjustments(
            geometry = GeometryAdjustments(
                rotationQuarterTurns = 1,
                straightenDegrees = -4f,
                cropRect = CropRect(0.15f, 0.2f, 0.85f, 0.9f),
            ),
            effects = EffectsAdjustments(
                vignetteAmount = -65f,
                vignetteMidpoint = 45f,
                vignetteFeather = 60f,
                grainAmount = 40f,
                grainSize = 55f,
                glowAmount = 50f,
                glowRadius = 65f,
            ),
        )
        val fullCombined = EditAdjustments(
            exposure = 0.4f,
            contrast = 20f,
            detail = DetailAdjustments(
                sharpening = 50f,
                sharpeningRadius = 1.5f,
                sharpeningMasking = 30f,
                luminanceNoiseReduction = 25f,
                colorNoiseReduction = 35f,
            ),
            effects = EffectsAdjustments(
                texture = 35f,
                clarity = 40f,
                dehaze = 30f,
                vignetteAmount = -45f,
                grainAmount = 25f,
                glowAmount = 35f,
            ),
        )

        assertNotNull(AgslAdjustmentShader.createRenderEffect(presenceOnly, WorkingColorSpace.SRGB, 1200, 900))
        assertNotNull(AgslAdjustmentShader.createRenderEffect(filmFxOnly, WorkingColorSpace.DISPLAY_P3, 1200, 900))
        assertNotNull(AgslAdjustmentShader.createRenderEffect(fullCombined, WorkingColorSpace.DISPLAY_P3, 1600, 1200))
        assertTrue(AgslAdjustmentShader.isSupported())
    }
}
