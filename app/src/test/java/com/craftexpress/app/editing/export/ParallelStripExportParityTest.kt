package com.craftexpress.app.editing.export

import com.craftexpress.app.editing.color.WorkingColorSpace
import com.craftexpress.app.editing.depth.BokehApertureShape
import com.craftexpress.app.editing.depth.DepthMapBuffer
import com.craftexpress.app.editing.depth.LensBlurAdjustments
import com.craftexpress.app.editing.detail.DetailAdjustments
import com.craftexpress.app.editing.effects.EffectsAdjustments
import com.craftexpress.app.editing.geometry.CropRect
import com.craftexpress.app.editing.geometry.GeometryAdjustments
import com.craftexpress.app.editing.masking.LocalMaskAdjustments
import com.craftexpress.app.editing.masking.MaskingAdjustments
import com.craftexpress.app.editing.masking.SoftMaskBuffer
import com.craftexpress.app.editing.model.EditAdjustments
import com.craftexpress.app.editing.optics.OpticsAdjustments
import com.craftexpress.app.editing.pipeline.CpuPixelEditProcessor
import com.craftexpress.app.editing.pipeline.OutputQuantizer
import com.craftexpress.app.editing.retouch.BlemishHealSpot
import com.craftexpress.app.editing.retouch.NormalizedPoint
import com.craftexpress.app.editing.retouch.RetouchAdjustments
import com.craftexpress.app.editing.vision.HarmonixVisionAdjustments
import com.craftexpress.app.editing.vision.VisionLookProfile
import com.craftexpress.app.editing.vision.VisionToneMapper
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ParallelStripExportParityTest {

    @Test
    fun parallelWorkers3MatchesSingleWorkerAndFullBufferBitExactWithZeroSeams() = runTest {
        val width = 67
        val height = 53
        val source = IntArray(width * height) { idx ->
            val x = idx % width
            val y = idx / width
            val a = (200 + (idx * 7) % 56) and 0xFF
            val base = if (x < width / 2) 60 else 190
            val r = (base + ((x * 13 + y * 5) % 41) - 20).coerceIn(0, 255)
            val g = (base + ((x * 7 + y * 11) % 33) - 16).coerceIn(0, 255)
            val b = (base + ((x * 3 + y * 17) % 37) - 18).coerceIn(0, 255)
            (a shl 24) or (r shl 16) or (g shl 8) or b
        }

        val maskBytes = ByteArray(width * height) { i ->
            if ((i % width) < width / 2) 220.toByte() else 20.toByte()
        }
        val subjectMask = SoftMaskBuffer(width, height, maskBytes)
        val depthMap = DepthMapBuffer(
            width = 24,
            height = 20,
            depth = FloatArray(24 * 20) { i ->
                ((i % 24) / 23f * 0.7f + (i / 24) / 19f * 0.3f).coerceIn(0f, 1f)
            },
        )

        val adjustments = EditAdjustments(
            exposure = 0.25f,
            contrast = 14f,
            geometry = GeometryAdjustments(cropRect = CropRect(0.05f, 0.05f, 0.95f, 0.95f)),
            retouch = RetouchAdjustments(
                healSpots = listOf(BlemishHealSpot("h1", NormalizedPoint(0.45f, 0.45f), NormalizedPoint(0.20f, 0.20f))),
            ),
            optics = OpticsAdjustments(enableLensCorrection = true, distortion = 8f, lensVignette = 12f),
            masking = MaskingAdjustments(
                enabled = true,
                adjustments = LocalMaskAdjustments(exposure = -0.35f, saturation = 20f),
            ),
            detail = DetailAdjustments(
                sharpening = 60f,
                sharpeningRadius = 1.6f,
                luminanceNoiseReduction = 40f,
                colorNoiseReduction = 35f,
            ),
            effects = EffectsAdjustments(
                texture = 18f,
                clarity = 24f,
                dehaze = 20f,
                glowAmount = 22f,
                grainAmount = 35f,
                grainSize = 30f,
                vignetteAmount = -20f,
            ),
            lensBlur = LensBlurAdjustments(
                blurAmount = 65f,
                focalDepth = 0.70f,
                focusRange = 20f,
                bokehBoost = 45f,
                apertureShape = BokehApertureShape.CIRCULAR,
            ),
            vision = HarmonixVisionAdjustments(
                toneMapper = VisionToneMapper.AGX_PUNCH,
                lookProfile = VisionLookProfile.CINE_WARM,
                lookStrength = 80f,
                halationIntensity = 40f,
                halationRadius = 30f,
            ),
        )

        val fullBufferExpected = IntArray(source.size)
        CpuPixelEditProcessor.processArgbBuffer(
            source = source,
            destination = fullBufferExpected,
            width = width,
            height = height,
            adjustments = adjustments,
            workingColorSpace = WorkingColorSpace.SRGB,
            quantizationMode = OutputQuantizer.QuantizationMode.TPDF_ACHROMATIC,
            applyCropFrameToFinishing = false,
            subjectMask = subjectMask,
            depthMap = depthMap,
        )

        val singleWorkerOut = source.copyOf()
        StripPixelEditProcessor.processPixelsByStrips(
            width = width,
            height = height,
            stripHeight = 7,
            adjustments = adjustments,
            workingColorSpace = WorkingColorSpace.SRGB,
            quantizationMode = OutputQuantizer.QuantizationMode.TPDF_ACHROMATIC,
            readStrip = { y, rows, buffer ->
                System.arraycopy(singleWorkerOut, y * width, buffer, 0, rows * width)
            },
            writeStrip = { y, rows, buffer ->
                System.arraycopy(buffer, 0, singleWorkerOut, y * width, rows * width)
            },
            dispatcher = Dispatchers.Default,
            subjectMask = subjectMask,
            depthMap = depthMap,
            maxWorkers = 1,
        )
        assertArrayEquals(fullBufferExpected, singleWorkerOut)

        val parallelWorkers3Out = source.copyOf()
        StripPixelEditProcessor.processPixelsByStrips(
            width = width,
            height = height,
            stripHeight = 7,
            adjustments = adjustments,
            workingColorSpace = WorkingColorSpace.SRGB,
            quantizationMode = OutputQuantizer.QuantizationMode.TPDF_ACHROMATIC,
            readStrip = { y, rows, buffer ->
                System.arraycopy(parallelWorkers3Out, y * width, buffer, 0, rows * width)
            },
            writeStrip = { y, rows, buffer ->
                System.arraycopy(buffer, 0, parallelWorkers3Out, y * width, rows * width)
            },
            dispatcher = Dispatchers.Default,
            subjectMask = subjectMask,
            depthMap = depthMap,
            maxWorkers = 3,
        )
        assertArrayEquals(singleWorkerOut, parallelWorkers3Out)
        assertArrayEquals(fullBufferExpected, parallelWorkers3Out)
    }

    @Test
    fun stripBufferPoolReusesArraysAndLeaksZeroOnCompletionAndCancellation() = runTest {
        val width = 48
        val height = 72
        val source = IntArray(width * height) { i -> (0xFF shl 24) or ((i * 19) and 0xFFFFFF) }
        val pool = StripBufferPool(maxRetainedPerBucket = 6)

        val complexAdj = EditAdjustments(
            exposure = 0.3f,
            detail = DetailAdjustments(sharpening = 50f),
            effects = EffectsAdjustments(clarity = 20f, grainAmount = 25f),
            vision = HarmonixVisionAdjustments(toneMapper = VisionToneMapper.AGX_NEUTRAL, halationIntensity = 30f),
        )

        val out = source.copyOf()
        StripPixelEditProcessor.processPixelsByStrips(
            width = width,
            height = height,
            stripHeight = 8,
            adjustments = complexAdj,
            readStrip = { y, rows, buf -> System.arraycopy(out, y * width, buf, 0, rows * width) },
            writeStrip = { y, rows, buf -> System.arraycopy(buf, 0, out, y * width, rows * width) },
            dispatcher = Dispatchers.Default,
            maxWorkers = 3,
            bufferPool = pool,
        )

        assertTrue("Expected buffer reuse (> 0) across strips, got ${pool.reuseCount}", pool.reuseCount > 0)
        assertEquals(0, pool.inFlightCount)
        assertEquals(0, pool.retainedCount)

        // Verify mid-export cancellation leaks zero buffers
        var cancelledCaught = false
        val outCancel = source.copyOf()
        val job = launch {
            try {
                var stripsWritten = 0
                StripPixelEditProcessor.processPixelsByStrips(
                    width = width,
                    height = height,
                    stripHeight = 8,
                    adjustments = complexAdj,
                    readStrip = { y, rows, buf -> System.arraycopy(outCancel, y * width, buf, 0, rows * width) },
                    writeStrip = { y, rows, buf ->
                        stripsWritten++
                        if (stripsWritten >= 2) {
                            throw CancellationException("Simulated cancel")
                        }
                        System.arraycopy(buf, 0, outCancel, y * width, rows * width)
                    },
                    dispatcher = Dispatchers.Default,
                    maxWorkers = 3,
                    bufferPool = pool,
                )
            } catch (_: CancellationException) {
                cancelledCaught = true
            }
        }
        job.join()

        assertTrue(cancelledCaught)
        assertEquals(0, pool.inFlightCount)
        assertEquals(0, pool.retainedCount)
    }
}
