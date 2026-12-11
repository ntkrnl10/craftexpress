package com.craftexpress.app.editing.retouch

import com.craftexpress.app.editing.color.WorkingColorSpace
import com.craftexpress.app.editing.export.StripPixelEditProcessor
import com.craftexpress.app.editing.model.EditAdjustments
import com.craftexpress.app.editing.pipeline.CpuPixelEditProcessor
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.sqrt

class RetouchProcessorTest {

    @Test
    fun identityRetouchLeavesPixelsBitExact() {
        val pixels = IntArray(64 * 64) { i ->
            val r = (i * 13) and 0xFF
            val g = (i * 29) and 0xFF
            val b = (i * 53) and 0xFF
            (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        }
        val expected = pixels.copyOf()
        RetouchProcessor.applyToArgbPixels(pixels, 64, 64, RetouchAdjustments.Default)
        assertArrayEquals(expected, pixels)
    }

    @Test
    fun blemishHealPreservesSpatialGradientAndRemovesSpot() {
        val width = 120
        val height = 120
        val pixels = IntArray(width * height)
        for (y in 0 until height) {
            for (x in 0 until width) {
                val base = (70 + (x * 110) / width + (y * 40) / height).coerceIn(0, 255)
                pixels[y * width + x] = (0xFF shl 24) or (base shl 16) or (base shl 8) or base
            }
        }

        // Paint a dark blemish at center (60, 60) radius ~4px
        val bx = 60
        val by = 60
        val blemishExpectedBg = ((pixels[by * width + bx] ushr 16) and 0xFF)
        for (y in (by - 4)..(by + 4)) {
            for (x in (bx - 4)..(bx + 4)) {
                if (hypot((x - bx).toDouble(), (y - by).toDouble()) <= 4.0) {
                    pixels[y * width + x] = (0xFF shl 24) or (35 shl 16) or (30 shl 8) or 30
                }
            }
        }

        val healed = pixels.copyOf()
        val target = NormalizedPoint(bx.toFloat() / (width - 1), by.toFloat() / (height - 1))
        val source = NormalizedPoint(0.28f, 0.28f)
        RetouchProcessor.applyToArgbPixels(
            pixels = healed,
            width = width,
            height = height,
            retouch = RetouchAdjustments(
                healSpots = listOf(
                    BlemishHealSpot(
                        id = "h1",
                        target = target,
                        source = source,
                        radius = 0.06f,
                        feather = 0.6f,
                        opacity = 1.0f,
                    ),
                ),
            ),
        )

        val healedCenterR = ((healed[by * width + bx] ushr 16) and 0xFF)
        assertTrue(
            "Healed blemish ($healedCenterR) should closely match interpolated local background ($blemishExpectedBg)",
            abs(healedCenterR - blemishExpectedBg) <= 12,
        )
        // Corner untouched pixels remain bit-exact
        assertEquals(pixels[0], healed[0])
        assertEquals(pixels[pixels.lastIndex], healed[pixels.lastIndex])
    }

    @Test
    fun sourceFinderPrefersSmoothLowVarianceRegion() {
        val width = 100
        val height = 100
        val pixels = IntArray(width * height) {
            (0xFF shl 24) or (165 shl 16) or (135 shl 8) or 115
        }
        // Put high-frequency checkerboard noise on right half near (70, 50)
        for (y in 20..80) {
            for (x in 55..95) {
                val c = if (((x + y) and 1) == 0) 235 else 45
                pixels[y * width + x] = (0xFF shl 24) or (c shl 16) or (c shl 8) or c
            }
        }
        val target = NormalizedPoint(0.50f, 0.50f)
        val picked = BlemishSourceFinder.findBestSource(
            pixels = pixels,
            width = width,
            height = height,
            target = target,
            radius = 0.05f,
        )
        assertTrue("Expected smooth left-side patch (<0.52), picked x=${picked.x}", picked.x <= 0.52f)
    }

    @Test
    fun redEyeDarkensRedPupilWhilePreservingWhiteCatchlight() {
        val width = 80
        val height = 80
        val pixels = IntArray(width * height) {
            (0xFF shl 24) or (180 shl 16) or (155 shl 8) or 140
        }
        val cx = 40
        val cy = 40
        for (y in (cy - 5)..(cy + 5)) {
            for (x in (cx - 5)..(cx + 5)) {
                if (hypot((x - cx).toDouble(), (y - cy).toDouble()) <= 5.0) {
                    pixels[y * width + x] = (0xFF shl 24) or (225 shl 16) or (30 shl 8) or 35
                }
            }
        }
        // Crisp white specular catchlight inside the pupil
        val catchX = cx + 2
        val catchY = cy - 2
        val catchPixel = (0xFF shl 24) or (252 shl 16) or (250 shl 8) or 250
        pixels[catchY * width + catchX] = catchPixel

        RetouchProcessor.applyToArgbPixels(
            pixels = pixels,
            width = width,
            height = height,
            retouch = RetouchAdjustments(
                redEyeSpots = listOf(
                    RedEyeSpot(
                        id = "re1",
                        center = NormalizedPoint(cx.toFloat() / (width - 1), cy.toFloat() / (height - 1)),
                        radius = 0.12f,
                        darken = 0.85f,
                    ),
                ),
            ),
        )

        val fixedCenter = pixels[cy * width + cx]
        val r = (fixedCenter ushr 16) and 0xFF
        val g = (fixedCenter ushr 8) and 0xFF
        val b = fixedCenter and 0xFF
        assertTrue("Red pupil should be significantly darkened (got r=$r)", r < 90)
        assertTrue("Red dominance should be removed (r=$r, g=$g, b=$b)", r <= g + 25)
        assertEquals("White specular catchlight must remain preserved", catchPixel, pixels[catchY * width + catchX])
    }

    @Test
    fun skinSmoothReducesNoisePreservesSharpEdgeAndLeavesOutsideBitExact() {
        val width = 120
        val height = 120
        val original = IntArray(width * height)
        for (y in 0 until height) {
            for (x in 0 until width) {
                val edgeStep = if (y >= 80) 40 else 180
                val noise = if (y in 20..65 && x in 20..90) {
                    if (((x * 3 + y * 5) and 1) == 0) 20 else -20
                } else {
                    0
                }
                val v = (edgeStep + noise).coerceIn(0, 255)
                original[y * width + x] = (0xFF shl 24) or (v shl 16) or (v shl 8) or v
            }
        }

        val smoothed = original.copyOf()
        RetouchProcessor.applyToArgbPixels(
            pixels = smoothed,
            width = width,
            height = height,
            retouch = RetouchAdjustments(
                smoothStrokes = listOf(
                    SkinSmoothStroke(
                        id = "sm1",
                        points = listOf(
                            NormalizedPoint(0.28f, 0.35f),
                            NormalizedPoint(0.62f, 0.35f),
                        ),
                        radius = 0.12f,
                        amount = 0.90f,
                        feather = 0.65f,
                    ),
                ),
            ),
        )

        fun patchStdDev(buf: IntArray, x0: Int, y0: Int, x1: Int, y1: Int): Double {
            var sum = 0.0
            var count = 0
            for (y in y0..y1) {
                for (x in x0..x1) {
                    sum += ((buf[y * width + x] ushr 16) and 0xFF)
                    count++
                }
            }
            val mean = sum / count
            var sq = 0.0
            for (y in y0..y1) {
                for (x in x0..x1) {
                    val d = ((buf[y * width + x] ushr 16) and 0xFF) - mean
                    sq += d * d
                }
            }
            return sqrt(sq / count)
        }

        val beforeStd = patchStdDev(original, 40, 35, 70, 50)
        val afterStd = patchStdDev(smoothed, 40, 35, 70, 50)
        assertTrue("Skin smooth should reduce noise std-dev ($beforeStd -> $afterStd)", afterStd < beforeStd * 0.72)

        // Pixels outside stroke bounding box stay bit-exact
        assertEquals(original[0], smoothed[0])
        assertEquals(original[119 * width + 119], smoothed[119 * width + 119])
        assertEquals(original[95 * width + 60], smoothed[95 * width + 60])
    }

    @Test
    fun cpuAndStripProcessorProduceExactParityForRetouchAndTonalPipeline() = runTest {
        val width = 96
        val height = 96
        val source = IntArray(width * height) { idx ->
            val x = idx % width
            val y = idx / width
            val r = (90 + (x * 90) / width).coerceIn(0, 255)
            val g = (80 + (y * 80) / height).coerceIn(0, 255)
            val b = (75 + ((x + y) * 60) / (width + height)).coerceIn(0, 255)
            (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        }
        val adjustments = EditAdjustments(
            exposure = 0.35f,
            contrast = 12f,
            retouch = RetouchAdjustments(
                healSpots = listOf(
                    BlemishHealSpot(
                        id = "h1",
                        target = NormalizedPoint(0.45f, 0.45f),
                        source = NormalizedPoint(0.25f, 0.25f),
                        radius = 0.05f,
                    ),
                ),
                redEyeSpots = listOf(
                    RedEyeSpot(
                        id = "re1",
                        center = NormalizedPoint(0.7f, 0.3f),
                        radius = 0.04f,
                    ),
                ),
                smoothStrokes = listOf(
                    SkinSmoothStroke(
                        id = "sm1",
                        points = listOf(
                            NormalizedPoint(0.2f, 0.75f),
                            NormalizedPoint(0.6f, 0.75f),
                        ),
                        radius = 0.06f,
                        amount = 0.5f,
                    ),
                ),
            ),
        )

        val cpuOut = IntArray(width * height)
        CpuPixelEditProcessor.processArgbBufferParallel(
            source = source,
            destination = cpuOut,
            width = width,
            height = height,
            adjustments = adjustments,
            workingColorSpace = WorkingColorSpace.DISPLAY_P3,
        )

        val stripOut = IntArray(width * height)
        StripPixelEditProcessor.processPixelsByStrips(
            width = width,
            height = height,
            adjustments = adjustments,
            stripHeight = 16,
            workingColorSpace = WorkingColorSpace.DISPLAY_P3,
            readStrip = { y, rows, buf ->
                System.arraycopy(source, y * width, buf, 0, rows * width)
            },
            writeStrip = { y, rows, buf ->
                System.arraycopy(buf, 0, stripOut, y * width, rows * width)
            },
        )

        assertArrayEquals(cpuOut, stripOut)
    }
}
