package com.craftexpress.app.editing.export

import com.craftexpress.app.editing.color.WorkingColorSpace
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import kotlin.math.abs

class LinearDngWriterTest {

    @Test
    fun writeSingleStripSrgbDngEmitsValidDng14TagsAndRoundTripsPixels() {
        val width = 8
        val height = 4
        val sourceArgb = IntArray(width * height) { i ->
            val r = ((i * 8) and 0xFF)
            val g = ((255 - i * 7) and 0xFF)
            val b = (((i * 13) + 40) and 0xFF)
            (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        }

        val baos = ByteArrayOutputStream()
        LinearDngWriter.writeFromArgbStrips(
            output = baos,
            width = width,
            height = height,
            workingColorSpace = WorkingColorSpace.SRGB,
            metadata = LinearDngMetadata(
                make = "Fujifilm",
                model = "X-A2",
                dateTime = "2026:12:09 16:00:00",
            ),
            readArgbStrip = { startY, rowCount, outArgb ->
                System.arraycopy(sourceArgb, startY * width, outArgb, 0, rowCount * width)
            },
        )

        val dngBytes = baos.toByteArray()
        assertEquals('I'.code.toByte(), dngBytes[0])
        assertEquals('I'.code.toByte(), dngBytes[1])
        assertEquals(42.toByte(), dngBytes[2])

        val header = LinearDngWriter.readHeader(ByteArrayInputStream(dngBytes))
        assertNotNull(header)
        header!!
        assertEquals(width, header.width)
        assertEquals(height, header.height)
        assertEquals(3, header.samplesPerPixel)
        assertArrayEquals(intArrayOf(16, 16, 16), header.bitsPerSample)
        assertEquals(1, header.compression)
        assertEquals(34892, header.photometricInterpretation)
        assertEquals(1, header.stripOffsets.size)
        assertEquals(width * height * 6, header.stripByteCounts[0])
        assertArrayEquals(intArrayOf(1, 4, 0, 0), header.dngVersion)
        assertEquals("CraftExpress Harmonix VISION", header.uniqueCameraModel)
        assertEquals("Fujifilm", header.make)
        assertEquals("X-A2", header.model)
        assertEquals("2026:12:09 16:00:00", header.dateTime)
        assertEquals("CraftExpress", header.software)
        assertEquals(WorkingColorSpace.SRGB, header.workingColorSpace)
        assertArrayEquals(intArrayOf(10_000, 10_000, 10_000), header.asShotNeutralNum)
        assertTrue((header.colorMatrix1Num?.get(0) ?: 0) > 30_000)

        val decoded = LinearDngWriter.decodeToArgb(
            openStream = { ByteArrayInputStream(dngBytes) },
            maxEdgePx = 1600,
        )
        assertNotNull(decoded)
        decoded!!
        assertEquals(width, decoded.width)
        assertEquals(height, decoded.height)
        assertEquals(WorkingColorSpace.SRGB, decoded.workingColorSpace)
        for (i in sourceArgb.indices) {
            val expected = sourceArgb[i]
            val actual = decoded.argbPixels[i]
            assertTrue(abs(((expected ushr 16) and 0xFF) - ((actual ushr 16) and 0xFF)) <= 1)
            assertTrue(abs(((expected ushr 8) and 0xFF) - ((actual ushr 8) and 0xFF)) <= 1)
            assertTrue(abs((expected and 0xFF) - (actual and 0xFF)) <= 1)
        }
    }

    @Test
    fun writeMultiStripDisplayP3DngPreservesColorMatrixAndSubsampledDecode() {
        val width = 400
        val height = 160 // 400 * 160 * 6 = 384 KB -> splits cleanly into 2 strips (rowsPerStrip = 109)
        val expectedRowsPerStrip = LinearDngWriter.computeRowsPerStrip(width, height)
        assertTrue(expectedRowsPerStrip < height)

        val baos = ByteArrayOutputStream()
        LinearDngWriter.writeLinearRgbFloat(
            output = baos,
            width = width,
            height = height,
            workingColorSpace = WorkingColorSpace.DISPLAY_P3,
        ) { startY, rowCount, outLinear ->
            for (r in 0 until rowCount) {
                val y = startY + r
                val fy = y.toFloat() / (height - 1).toFloat()
                for (x in 0 until width) {
                    val fx = x.toFloat() / (width - 1).toFloat()
                    val idx = (r * width + x) * 3
                    outLinear[idx] = fx
                    outLinear[idx + 1] = fy
                    outLinear[idx + 2] = 0.25f
                }
            }
        }

        val dngBytes = baos.toByteArray()
        val header = LinearDngWriter.readHeader(ByteArrayInputStream(dngBytes))!!
        assertEquals(WorkingColorSpace.DISPLAY_P3, header.workingColorSpace)
        assertEquals(2, header.stripOffsets.size)
        assertEquals(2, header.stripByteCounts.size)
        assertTrue(header.stripOffsets[1] == header.stripOffsets[0] + header.stripByteCounts[0])

        val subsampled = LinearDngWriter.decodeToArgb(
            openStream = { ByteArrayInputStream(dngBytes) },
            maxEdgePx = 200,
        )!!
        assertEquals(200, subsampled.width)
        assertEquals(80, subsampled.height)
        assertEquals(width, subsampled.sourceWidth)
        assertEquals(height, subsampled.sourceHeight)
        assertEquals(WorkingColorSpace.DISPLAY_P3, subsampled.workingColorSpace)
    }

    @Test
    fun estimateFileSizeAndExportSettingsValidationEnforceLinearDngContract() {
        assertEquals(4000L * 3000L * 6L + 8192L, LinearDngWriter.estimateFileSizeBytes(4000, 3000))

        val validated = ExportSettings(
            format = ExportFormat.DNG,
            dynamicRange = ExportDynamicRange.ULTRA_HDR,
            quality = 50,
        ).validated()
        assertEquals(ExportFormat.DNG, validated.format)
        assertEquals(ExportDynamicRange.SDR_8BIT, validated.dynamicRange)
    }
}
