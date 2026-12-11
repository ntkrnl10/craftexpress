package com.craftexpress.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PhotoMetadataFormatterTest {

    @Test
    fun formatDimensions_formatsValidPositiveDimensions() {
        assertEquals("4032 × 3024", PhotoMetadataFormatter.formatDimensions(4032, 3024))
        assertNull(PhotoMetadataFormatter.formatDimensions(null, 3024))
        assertNull(PhotoMetadataFormatter.formatDimensions(0, 3024))
        assertNull(PhotoMetadataFormatter.formatDimensions(4032, -1))
    }

    @Test
    fun formatFileSize_formatsBytesKbMbGb() {
        assertEquals("512 B", PhotoMetadataFormatter.formatFileSize(512L))
        assertEquals("842 KB", PhotoMetadataFormatter.formatFileSize(842L * 1024L))
        assertEquals("3.5 MB", PhotoMetadataFormatter.formatFileSize((3.5 * 1024 * 1024).toLong()))
        assertNull(PhotoMetadataFormatter.formatFileSize(0L))
        assertNull(PhotoMetadataFormatter.formatFileSize(null))
    }

    @Test
    fun formatAperture_formatsWholeAndFractionalStops() {
        assertEquals("f/1.8", PhotoMetadataFormatter.formatAperture(1.8))
        assertEquals("f/2.8", PhotoMetadataFormatter.formatAperture(2.8))
        assertEquals("f/4", PhotoMetadataFormatter.formatAperture(4.0))
        assertNull(PhotoMetadataFormatter.formatAperture(0.0))
        assertNull(PhotoMetadataFormatter.formatAperture(null))
    }

    @Test
    fun formatExposureTime_formatsFractionsAndLongExposures() {
        assertEquals("1/250 s", PhotoMetadataFormatter.formatExposureTime(0.004))
        assertEquals("1/30 s", PhotoMetadataFormatter.formatExposureTime(1.0 / 30.0))
        assertEquals("0.5 s", PhotoMetadataFormatter.formatExposureTime(0.5))
        assertEquals("2 s", PhotoMetadataFormatter.formatExposureTime(2.0))
        assertNull(PhotoMetadataFormatter.formatExposureTime(-0.1))
    }

    @Test
    fun formatFocalLengthAndIso_formatsCleanly() {
        assertEquals("24 mm", PhotoMetadataFormatter.formatFocalLength(24.0))
        assertEquals("24.5 mm", PhotoMetadataFormatter.formatFocalLength(24.5))
        assertEquals("ISO 400", PhotoMetadataFormatter.formatIso(400))
        assertNull(PhotoMetadataFormatter.formatIso(0))
    }

    @Test
    fun formatCameraName_avoidsDuplicatingMakePrefix() {
        assertEquals(
            "Google Pixel 9 Pro",
            PhotoMetadataFormatter.formatCameraName("Google", "Pixel 9 Pro"),
        )
        assertEquals(
            "Sony ILCE-7M4",
            PhotoMetadataFormatter.formatCameraName("Sony", "Sony ILCE-7M4"),
        )
        assertEquals("X100VI", PhotoMetadataFormatter.formatCameraName(null, "X100VI"))
        assertNull(PhotoMetadataFormatter.formatCameraName(" ", null))
    }
}
