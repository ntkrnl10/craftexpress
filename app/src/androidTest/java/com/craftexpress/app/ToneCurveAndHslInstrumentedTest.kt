package com.craftexpress.app

import android.graphics.Color
import android.os.Build
import androidx.test.platform.app.InstrumentationRegistry
import com.craftexpress.app.editing.color.AndroidColorSpaceBridge
import com.craftexpress.app.editing.color.SourceColorSpace
import com.craftexpress.app.editing.color.WorkingColorSpace
import com.craftexpress.app.editing.curve.CurvePoint
import com.craftexpress.app.editing.curve.ToneCurveAdjustments
import com.craftexpress.app.editing.export.StripPixelEditProcessor
import com.craftexpress.app.editing.hsl.HslAdjustments
import com.craftexpress.app.editing.hsl.HslBandAdjustment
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

class ToneCurveAndHslInstrumentedTest {

    @Test
    fun toneCurveAndHslCpuAndStripRenderPreserveDisplayP3ColorSpace() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val engine = PhotoEditingEngine(SourceImageDecoder(context))

        val sourceBitmap = AndroidColorSpaceBridge.createTaggedBitmap(
            width = 16,
            height = 16,
            workingColorSpace = WorkingColorSpace.DISPLAY_P3,
        )
        val rawP3Pixels = IntArray(16 * 16) { Color.rgb(60, 110, 210) }
        AndroidColorSpaceBridge.writeNativeArgbPixels(sourceBitmap, rawP3Pixels)

        val adjustments = EditAdjustments(
            toneCurves = ToneCurveAdjustments(
                rgb = listOf(CurvePoint(0f, 0f), CurvePoint(0.5f, 0.65f), CurvePoint(1f, 1f)),
            ),
            hsl = HslAdjustments(
                blue = HslBandAdjustment(hue = -25f, saturation = 20f, luminance = 15f),
            ),
        )

        val rendered = engine.renderBitmap(
            source = WorkingImage(
                bitmap = sourceBitmap,
                sourceWidth = 16,
                sourceHeight = 16,
                sourceColorSpace = SourceColorSpace.DISPLAY_P3,
                workingColorSpace = WorkingColorSpace.DISPLAY_P3,
            ),
            adjustments = adjustments,
        )

        assertEquals(
            SourceColorSpace.DISPLAY_P3,
            AndroidColorSpaceBridge.classify(rendered.colorSpace),
        )

        val stripOut = rawP3Pixels.copyOf()
        StripPixelEditProcessor.processPixelsByStrips(
            width = 16,
            height = 16,
            adjustments = adjustments,
            workingColorSpace = WorkingColorSpace.DISPLAY_P3,
            readStrip = { y, rows, buf -> System.arraycopy(stripOut, y * 16, buf, 0, rows * 16) },
            writeStrip = { y, rows, buf -> System.arraycopy(buf, 0, stripOut, y * 16, rows * 16) },
        )

        val renderedPixels = IntArray(16 * 16)
        AndroidColorSpaceBridge.readNativeArgbPixels(rendered, renderedPixels)
        assertArrayEquals(renderedPixels, stripOut)

        rendered.recycle()
        sourceBitmap.recycle()
    }

    @Test
    fun agslShaderBuildsLutBufferAndCompilesSafelyOnApi33Plus() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return

        val adjustments = EditAdjustments(
            toneCurves = ToneCurveAdjustments(
                rgb = listOf(CurvePoint(0f, 0.05f), CurvePoint(0.5f, 0.70f), CurvePoint(1f, 0.95f)),
                red = listOf(CurvePoint(0f, 0f), CurvePoint(0.5f, 0.58f), CurvePoint(1f, 1f)),
            ),
            hsl = HslAdjustments(
                red = HslBandAdjustment(hue = 20f, saturation = 30f, luminance = -10f),
                magenta = HslBandAdjustment(hue = -15f, saturation = 10f, luminance = 15f),
            ),
        )

        val p3Effect = AgslAdjustmentShader.createRenderEffect(adjustments, WorkingColorSpace.DISPLAY_P3)
        val srgbEffect = AgslAdjustmentShader.createRenderEffect(adjustments, WorkingColorSpace.SRGB)
        assertNotNull(p3Effect)
        assertNotNull(srgbEffect)
        assertTrue(AgslAdjustmentShader.isSupported())
    }
}
