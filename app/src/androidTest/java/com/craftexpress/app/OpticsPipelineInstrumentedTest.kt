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
import com.craftexpress.app.editing.optics.OpticsAdjustments
import com.craftexpress.app.editing.optics.OpticsBitmapTransformer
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

class OpticsPipelineInstrumentedTest {

    @Test
    fun opticsBitmapTransformCpuAndStripPreserveDisplayP3AndZeroBlackCorners() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val engine = PhotoEditingEngine(SourceImageDecoder(context))

        val width = 40
        val height = 32
        val sourceBitmap = AndroidColorSpaceBridge.createTaggedBitmap(
            width = width,
            height = height,
            workingColorSpace = WorkingColorSpace.DISPLAY_P3,
        )
        val rawPixels = IntArray(width * height) { i ->
            val x = i % width
            val y = i / width
            val r = (70 + x * 4).coerceIn(0, 255)
            val g = if (x == width / 2) 35 else (95 + y * 3).coerceIn(0, 255)
            val b = if (x == width / 2) 235 else (110 + ((x + y) % 5) * 14).coerceIn(0, 255)
            Color.rgb(r, g, b)
        }
        AndroidColorSpaceBridge.writeNativeArgbPixels(sourceBitmap, rawPixels)

        val opticsOnly = OpticsAdjustments(
            removeChromaticAberration = true,
            defringeAmount = 75f,
            enableLensCorrection = true,
            distortion = 85f,
            lensVignette = 40f,
        )
        val transformed = OpticsBitmapTransformer.transformBitmap(
            source = sourceBitmap,
            optics = opticsOnly,
            workingColorSpace = WorkingColorSpace.DISPLAY_P3,
        )
        assertEquals(
            SourceColorSpace.DISPLAY_P3,
            AndroidColorSpaceBridge.classify(transformed.colorSpace),
        )
        val transformedPixels = IntArray(width * height)
        AndroidColorSpaceBridge.readNativeArgbPixels(transformed, transformedPixels)
        // Check all 4 corners remain opaque and non-black
        for (cornerIdx in intArrayOf(0, width - 1, (height - 1) * width, width * height - 1)) {
            val px = transformedPixels[cornerIdx]
            assertEquals(255, Color.alpha(px))
            assertTrue(Color.red(px) > 30 && Color.green(px) > 30 && Color.blue(px) > 30)
        }
        transformed.recycle()

        val combined = EditAdjustments(
            exposure = 0.15f,
            optics = opticsOnly,
            detail = DetailAdjustments(
                sharpening = 30f,
                luminanceNoiseReduction = 20f,
            ),
            effects = EffectsAdjustments(
                texture = 25f,
                clarity = 20f,
                vignetteAmount = -30f,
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
            adjustments = combined,
        )
        val expectedPixels = IntArray(width * height)
        AndroidColorSpaceBridge.readNativeArgbPixels(rendered, expectedPixels)

        val workBitmap = sourceBitmap.copy(Bitmap.Config.ARGB_8888, true)
        val stripPixels = IntArray(width * height)
        AndroidColorSpaceBridge.withNativePixelAccess(workBitmap) {
            StripPixelEditProcessor.processPixelsByStrips(
                width = width,
                height = height,
                stripHeight = 5,
                adjustments = combined,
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
    fun agslCompilesOpticsPassesAndFullMs8bChainOnApi33Plus() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return

        val caOnly = EditAdjustments(
            optics = OpticsAdjustments(removeChromaticAberration = true, defringeAmount = 65f),
        )
        val lensOnly = EditAdjustments(
            optics = OpticsAdjustments(
                enableLensCorrection = true,
                distortion = -55f,
                lensVignette = 45f,
            ),
        )
        val fullCombined = EditAdjustments(
            exposure = 0.3f,
            optics = OpticsAdjustments(
                removeChromaticAberration = true,
                defringeAmount = 80f,
                enableLensCorrection = true,
                distortion = 60f,
                lensVignette = 30f,
            ),
            geometry = GeometryAdjustments(
                rotationQuarterTurns = 1,
                straightenDegrees = 3f,
                cropRect = CropRect(0.1f, 0.1f, 0.9f, 0.9f),
            ),
            detail = DetailAdjustments(
                sharpening = 45f,
                sharpeningRadius = 1.5f,
                luminanceNoiseReduction = 25f,
            ),
            effects = EffectsAdjustments(
                texture = 30f,
                clarity = 25f,
                dehaze = 20f,
                vignetteAmount = -40f,
                grainAmount = 20f,
                glowAmount = 30f,
            ),
        )

        assertNotNull(AgslAdjustmentShader.createRenderEffect(caOnly, WorkingColorSpace.SRGB, 1200, 900))
        assertNotNull(AgslAdjustmentShader.createRenderEffect(lensOnly, WorkingColorSpace.DISPLAY_P3, 1200, 900))
        assertNotNull(AgslAdjustmentShader.createRenderEffect(fullCombined, WorkingColorSpace.DISPLAY_P3, 1600, 1200))
        assertTrue(AgslAdjustmentShader.isSupported())
    }
}
