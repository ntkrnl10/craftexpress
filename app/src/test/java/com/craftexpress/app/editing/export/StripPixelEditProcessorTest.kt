package com.craftexpress.app.editing.export

import com.craftexpress.app.editing.detail.DetailAdjustments
import com.craftexpress.app.editing.effects.EffectsAdjustments
import com.craftexpress.app.editing.grading.ColorGradingAdjustments
import com.craftexpress.app.editing.grading.ColorWheelAdjustment
import com.craftexpress.app.editing.model.EditAdjustments
import com.craftexpress.app.editing.optics.OpticsAdjustments
import com.craftexpress.app.editing.pipeline.CpuPixelEditProcessor
import com.craftexpress.app.editing.pipeline.OutputQuantizer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StripPixelEditProcessorTest {

    @Test
    fun stripProcessingMatchesFullBufferProcessingBitForBitIncludingAlpha() = runTest {
        val width = 53
        val height = 37
        val source = IntArray(width * height) { index ->
            val a = (index * 17) and 0xFF
            val r = (index * 31) and 0xFF
            val g = (index * 47 + 40) and 0xFF
            val b = (index * 13 + 90) and 0xFF
            (a shl 24) or (r shl 16) or (g shl 8) or b
        }
        val adjustments = EditAdjustments(
            exposure = 0.85f,
            brightness = 12f,
            contrast = 25f,
            highlights = -35f,
            shadows = 28f,
            whites = 15f,
            blacks = -10f,
            temperature = 20f,
            tint = -8f,
            saturation = 18f,
            vibrance = 24f,
        )

        val expected = IntArray(source.size)
        CpuPixelEditProcessor.processArgbBuffer(source, expected, adjustments)

        val actual = IntArray(source.size)
        StripPixelEditProcessor.processPixelsByStrips(
            width = width,
            height = height,
            stripHeight = 7, // intentionally non-divisible by height
            adjustments = adjustments,
            readStrip = { y, rows, buffer ->
                System.arraycopy(source, y * width, buffer, 0, rows * width)
            },
            writeStrip = { y, rows, buffer ->
                System.arraycopy(buffer, 0, actual, y * width, rows * width)
            },
            dispatcher = Dispatchers.Unconfined,
        )

        assertArrayEquals(expected, actual)
    }

    @Test
    fun largeImageUsesBoundedStripBufferAndReportsMonotonicProgress() = runTest {
        val width = 2048
        val height = 1536
        val source = IntArray(width * height) { 0xFF806040.toInt() }
        val destination = IntArray(width * height)
        var maxObservedStripBufferSize = 0
        val progressValues = mutableListOf<Float>()

        StripPixelEditProcessor.processPixelsByStrips(
            width = width,
            height = height,
            stripHeight = 64,
            adjustments = EditAdjustments(exposure = 0.5f, contrast = 15f),
            readStrip = { y, rows, buffer ->
                maxObservedStripBufferSize = maxOf(maxObservedStripBufferSize, buffer.size)
                System.arraycopy(source, y * width, buffer, 0, rows * width)
            },
            writeStrip = { y, rows, buffer ->
                System.arraycopy(buffer, 0, destination, y * width, rows * width)
            },
            onProgress = { progressValues += it },
            dispatcher = Dispatchers.Unconfined,
        )

        assertEquals(width * 64, maxObservedStripBufferSize)
        assertTrue(progressValues.size == height / 64)
        assertEquals(1.0f, progressValues.last(), 1e-4f)
        for (i in 1 until progressValues.size) {
            assertTrue(progressValues[i] > progressValues[i - 1])
        }
    }

    @Test
    fun displayP3LuminanceWeightsDifferFromSrgbWhenDesaturating() = runTest {
        val pixelSrgb = intArrayOf(0xFFFF0000.toInt())
        val pixelP3 = intArrayOf(0xFFFF0000.toInt())

        StripPixelEditProcessor.processPixelsByStrips(
            width = 1,
            height = 1,
            adjustments = EditAdjustments(saturation = -100f),
            useDisplayP3Luminance = false,
            readStrip = { _, _, buf -> buf[0] = pixelSrgb[0] },
            writeStrip = { _, _, buf -> pixelSrgb[0] = buf[0] },
            dispatcher = Dispatchers.Unconfined,
        )
        StripPixelEditProcessor.processPixelsByStrips(
            width = 1,
            height = 1,
            adjustments = EditAdjustments(saturation = -100f),
            useDisplayP3Luminance = true,
            readStrip = { _, _, buf -> buf[0] = pixelP3[0] },
            writeStrip = { _, _, buf -> pixelP3[0] = buf[0] },
            dispatcher = Dispatchers.Unconfined,
        )

        // Both produce neutral gray (R==G==B), with P3 red carrying slightly higher luminance weight (0.22897 vs 0.2126).
        val srgbGray = pixelSrgb[0] and 0xFF
        val p3Gray = pixelP3[0] and 0xFF
        assertTrue(p3Gray > srgbGray)
    }

    @Test
    fun cancellationStopsStripProcessingImmediately() = runTest {
        var stripsWritten = 0
        var cancelled = false
        try {
            coroutineScope {
                StripPixelEditProcessor.processPixelsByStrips(
                    width = 100,
                    height = 400,
                    stripHeight = 50,
                    adjustments = EditAdjustments(exposure = 1.0f),
                    readStrip = { _, rows, buf ->
                        buf.fill(0xFF445566.toInt(), 0, rows * 100)
                    },
                    writeStrip = { _, _, _ ->
                        stripsWritten++
                        if (stripsWritten == 2) {
                            this@coroutineScope.cancel()
                        }
                    },
                    dispatcher = Dispatchers.Unconfined,
                )
            }
        } catch (_: CancellationException) {
            cancelled = true
        }

        assertTrue(cancelled)
        assertEquals(2, stripsWritten)
        assertFalse(stripsWritten == 8)
    }

    @Test
    fun spatialDetailStripProcessingMatchesFullBufferInPlaceEvenWhenStripHeightIsSmallerThanHalo() = runTest {
        val width = 41
        val height = 29
        val source = IntArray(width * height) { index ->
            val x = index % width
            val y = index / width
            val a = (200 + (index * 11) % 56) and 0xFF
            val base = if (x < width / 2) 60 else 185
            val r = (base + ((x * 7 + y * 13) % 35) - 17).coerceIn(0, 255)
            val g = (base + ((x * 11 + y * 5) % 29) - 14).coerceIn(0, 255)
            val b = (base + ((x * 3 + y * 17) % 39) - 19).coerceIn(0, 255)
            (a shl 24) or (r shl 16) or (g shl 8) or b
        }

        val adjustments = EditAdjustments(
            exposure = 0.25f,
            colorGrading = ColorGradingAdjustments(
                shadows = ColorWheelAdjustment(hue = 220f, saturation = 40f, luminance = -10f),
                highlights = ColorWheelAdjustment(hue = 45f, saturation = 30f, luminance = 12f),
            ),
            detail = DetailAdjustments(
                sharpening = 70f,
                sharpeningRadius = 1.8f,
                sharpeningMasking = 25f,
                luminanceNoiseReduction = 45f,
                colorNoiseReduction = 60f,
            ),
        )

        val expected = IntArray(source.size)
        CpuPixelEditProcessor.processArgbBuffer(
            source = source,
            destination = expected,
            width = width,
            height = height,
            adjustments = adjustments,
            quantizationMode = OutputQuantizer.QuantizationMode.TPDF_ACHROMATIC,
        )

        // Intentionally mutate inPlace in strips of height 3 (< total halo!) to mirror PhotoExportEngine's single Bitmap
        val inPlace = source.copyOf()
        StripPixelEditProcessor.processPixelsByStrips(
            width = width,
            height = height,
            stripHeight = 3,
            adjustments = adjustments,
            quantizationMode = OutputQuantizer.QuantizationMode.TPDF_ACHROMATIC,
            readStrip = { y, rows, buffer ->
                System.arraycopy(inPlace, y * width, buffer, 0, rows * width)
            },
            writeStrip = { y, rows, buffer ->
                System.arraycopy(buffer, 0, inPlace, y * width, rows * width)
            },
            dispatcher = Dispatchers.Unconfined,
        )

        assertArrayEquals(expected, inPlace)
    }

    @Test
    fun combinedDetailAndEffectsStripProcessingMatchesFullBufferInPlaceEvenBelowHalo() = runTest {
        val width = 47
        val height = 37
        val source = IntArray(width * height) { index ->
            val x = index % width
            val y = index / width
            val a = (180 + (index * 13) % 76) and 0xFF
            val base = if (x < width / 2) 55 else 195
            val r = (base + ((x * 11 + y * 7) % 41) - 20).coerceIn(0, 255)
            val g = (base + ((x * 5 + y * 13) % 33) - 16).coerceIn(0, 255)
            val b = (base + ((x * 17 + y * 3) % 37) - 18).coerceIn(0, 255)
            (a shl 24) or (r shl 16) or (g shl 8) or b
        }

        val adjustments = EditAdjustments(
            exposure = 0.15f,
            detail = DetailAdjustments(
                sharpening = 50f,
                sharpeningRadius = 1.5f,
                sharpeningMasking = 25f,
                luminanceNoiseReduction = 30f,
                colorNoiseReduction = 40f,
            ),
            effects = EffectsAdjustments(
                texture = 45f,
                clarity = 55f,
                dehaze = 35f,
                vignetteAmount = -60f,
                vignetteMidpoint = 50f,
                vignetteFeather = 45f,
                grainAmount = 40f,
                grainSize = 35f,
                glowAmount = 55f,
                glowRadius = 60f,
            ),
        )

        val expected = IntArray(source.size)
        CpuPixelEditProcessor.processArgbBuffer(
            source = source,
            destination = expected,
            width = width,
            height = height,
            adjustments = adjustments,
            quantizationMode = OutputQuantizer.QuantizationMode.TPDF_ACHROMATIC,
        )

        val inPlace = source.copyOf()
        StripPixelEditProcessor.processPixelsByStrips(
            width = width,
            height = height,
            stripHeight = 5,
            adjustments = adjustments,
            quantizationMode = OutputQuantizer.QuantizationMode.TPDF_ACHROMATIC,
            readStrip = { y, rows, buffer ->
                System.arraycopy(inPlace, y * width, buffer, 0, rows * width)
            },
            writeStrip = { y, rows, buffer ->
                System.arraycopy(buffer, 0, inPlace, y * width, rows * width)
            },
            dispatcher = Dispatchers.Unconfined,
        )

        assertArrayEquals(expected, inPlace)
    }

    @Test
    fun combinedOpticsDetailAndEffectsStripProcessingMatchesFullBufferBitForBit() = runTest {
        val width = 45
        val height = 35
        val source = IntArray(width * height) { index ->
            val x = index % width
            val y = index / width
            val a = (200 + (index * 11) % 56) and 0xFF
            val base = if (x < width / 2) 50 else 200
            val r = (base + ((x * 9 + y * 7) % 35) - 17).coerceIn(0, 255)
            val g = (base + ((x * 5 + y * 11) % 29) - 14).coerceIn(0, 255)
            val b = (base + ((x * 13 + y * 3) % 39) - 19).coerceIn(0, 255)
            (a shl 24) or (r shl 16) or (g shl 8) or b
        }

        val adjustments = EditAdjustments(
            exposure = 0.2f,
            optics = OpticsAdjustments(
                removeChromaticAberration = true,
                defringeAmount = 65f,
                enableLensCorrection = true,
                distortion = 35f,
                lensVignette = 25f,
            ),
            detail = DetailAdjustments(
                sharpening = 40f,
                sharpeningRadius = 1.4f,
                luminanceNoiseReduction = 25f,
            ),
            effects = EffectsAdjustments(
                texture = 30f,
                clarity = 25f,
                vignetteAmount = -40f,
                grainAmount = 25f,
            ),
        )

        val expected = IntArray(source.size)
        CpuPixelEditProcessor.processArgbBuffer(
            source = source,
            destination = expected,
            width = width,
            height = height,
            adjustments = adjustments,
            quantizationMode = OutputQuantizer.QuantizationMode.TPDF_ACHROMATIC,
        )

        val inPlace = source.copyOf()
        StripPixelEditProcessor.processPixelsByStrips(
            width = width,
            height = height,
            stripHeight = 5,
            adjustments = adjustments,
            quantizationMode = OutputQuantizer.QuantizationMode.TPDF_ACHROMATIC,
            readStrip = { y, rows, buffer ->
                System.arraycopy(inPlace, y * width, buffer, 0, rows * width)
            },
            writeStrip = { y, rows, buffer ->
                System.arraycopy(buffer, 0, inPlace, y * width, rows * width)
            },
            dispatcher = Dispatchers.Unconfined,
        )

        assertArrayEquals(expected, inPlace)
    }
}
