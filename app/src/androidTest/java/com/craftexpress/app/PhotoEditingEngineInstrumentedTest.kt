package com.craftexpress.app

import android.graphics.Bitmap
import android.graphics.Color
import androidx.core.graphics.createBitmap
import androidx.test.platform.app.InstrumentationRegistry
import com.craftexpress.app.editing.model.EditAdjustments
import com.craftexpress.app.editing.pipeline.PhotoEditingEngine
import com.craftexpress.app.editing.pipeline.SourceImageDecoder
import com.craftexpress.app.editing.pipeline.WorkingImage
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PhotoEditingEngineInstrumentedTest {

    @Test
    fun renderBitmapAppliesAdjustmentsNonDestructively() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val engine = PhotoEditingEngine(SourceImageDecoder(context))

        val sourceBitmap = createBitmap(4, 4, Bitmap.Config.ARGB_8888)
        val originalColor = Color.rgb(180, 90, 60)
        sourceBitmap.eraseColor(originalColor)
        val working = WorkingImage(
            bitmap = sourceBitmap,
            sourceWidth = 4,
            sourceHeight = 4,
        )

        val rendered = engine.renderBitmap(
            source = working,
            adjustments = EditAdjustments(saturation = -100f, exposure = 0.5f),
        )

        // Original working bitmap remains completely untouched.
        assertEquals(originalColor, sourceBitmap.getPixel(0, 0))

        val outPixel = rendered.getPixel(0, 0)
        assertNotEquals(originalColor, outPixel)
        assertEquals(Color.red(outPixel), Color.green(outPixel))
        assertEquals(Color.green(outPixel), Color.blue(outPixel))
        assertTrue(Color.red(outPixel) > 0)
    }
}
