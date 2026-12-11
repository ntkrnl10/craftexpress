package com.craftexpress.app.editing.export

import androidx.exifinterface.media.ExifInterface
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ExifTagPolicyTest {

    @Test
    fun disablesAllTagsWhenIncludeMetadataIsFalse() {
        assertTrue(ExifTagPolicy.tagsToCopy(includeMetadata = false, includeLocationMetadata = false).isEmpty())
        assertTrue(ExifTagPolicy.tagsToCopy(includeMetadata = false, includeLocationMetadata = true).isEmpty())
    }

    @Test
    fun includesCameraLensAndCaptureTagsWithoutGpsByDefault() {
        val tags = ExifTagPolicy.tagsToCopy(includeMetadata = true, includeLocationMetadata = false)

        assertTrue(ExifInterface.TAG_MAKE in tags)
        assertTrue(ExifInterface.TAG_MODEL in tags)
        assertTrue(ExifInterface.TAG_LENS_MODEL in tags)
        assertTrue(ExifInterface.TAG_DATETIME_ORIGINAL in tags)
        assertTrue(ExifInterface.TAG_F_NUMBER in tags)
        assertTrue(ExifInterface.TAG_EXPOSURE_TIME in tags)
        assertTrue(ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY in tags)

        for (gpsTag in ExifTagPolicy.GPS_TAGS) {
            assertFalse("Unexpected GPS tag $gpsTag", gpsTag in tags)
        }
    }

    @Test
    fun includesGpsTagsOnlyWhenExplicitlyEnabled() {
        val tags = ExifTagPolicy.tagsToCopy(includeMetadata = true, includeLocationMetadata = true)

        assertTrue(ExifInterface.TAG_GPS_LATITUDE in tags)
        assertTrue(ExifInterface.TAG_GPS_LONGITUDE in tags)
        assertTrue(ExifInterface.TAG_MAKE in tags)
    }

    @Test
    fun excludesSourceColorSpaceTagFromVerbatimCopyPolicy() {
        val tags = ExifTagPolicy.tagsToCopy(includeMetadata = true, includeLocationMetadata = true)
        assertFalse(ExifInterface.TAG_COLOR_SPACE in tags)
    }
}
