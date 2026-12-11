package com.craftexpress.app.editing.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EditAdjustmentsTest {

    @Test
    fun defaultsAreZeroAndReportNoChanges() {
        val defaults = EditAdjustments.Default

        assertTrue(defaults.isDefault)
        assertFalse(defaults.hasChanges)
        assertTrue(defaults.modifiedParameters().isEmpty())
        for (parameter in AdjustmentParameter.entries) {
            assertEquals(0f, defaults[parameter], 0f)
            assertEquals(0f, parameter.defaultValue, 0f)
        }
    }

    @Test
    fun parameterValidationAcceptsBoundsAndRejectsOutOfRangeOrNonFinite() {
        assertTrue(AdjustmentParameter.EXPOSURE.isValid(0f))
        assertTrue(AdjustmentParameter.EXPOSURE.isValid(-5f))
        assertTrue(AdjustmentParameter.EXPOSURE.isValid(5f))
        assertFalse(AdjustmentParameter.EXPOSURE.isValid(-5.1f))
        assertFalse(AdjustmentParameter.EXPOSURE.isValid(5.1f))
        assertFalse(AdjustmentParameter.EXPOSURE.isValid(Float.NaN))
        assertFalse(AdjustmentParameter.EXPOSURE.isValid(Float.POSITIVE_INFINITY))

        assertTrue(AdjustmentParameter.SATURATION.isValid(-100f))
        assertTrue(AdjustmentParameter.SATURATION.isValid(100f))
        assertFalse(AdjustmentParameter.SATURATION.isValid(-101f))
        assertFalse(AdjustmentParameter.SATURATION.isValid(101f))
    }

    @Test
    fun clampingNormalizesOutOfBoundsNaNAndNegativeZero() {
        assertEquals(5f, AdjustmentParameter.EXPOSURE.clamp(12f), 0f)
        assertEquals(-5f, AdjustmentParameter.EXPOSURE.clamp(-12f), 0f)
        assertEquals(0f, AdjustmentParameter.EXPOSURE.clamp(Float.NaN), 0f)
        assertEquals(100f, AdjustmentParameter.CONTRAST.clamp(Float.POSITIVE_INFINITY), 0f)
        assertEquals(-100f, AdjustmentParameter.CONTRAST.clamp(Float.NEGATIVE_INFINITY), 0f)

        val negativeZeroClamped = AdjustmentParameter.BRIGHTNESS.clamp(-0.0f)
        assertEquals(0, java.lang.Float.floatToRawIntBits(negativeZeroClamped))
    }

    @Test
    fun updatingAndResettingSingleParameterPreservesOthers() {
        val edited = EditAdjustments.Default
            .withValue(AdjustmentParameter.EXPOSURE, 1.5f)
            .withValue(AdjustmentParameter.CONTRAST, 25f)
            .withValue(AdjustmentParameter.SATURATION, -40f)

        assertFalse(edited.isDefault)
        assertTrue(edited.hasChanges)
        assertEquals(
            setOf(
                AdjustmentParameter.EXPOSURE,
                AdjustmentParameter.CONTRAST,
                AdjustmentParameter.SATURATION,
            ),
            edited.modifiedParameters(),
        )

        val afterSingleReset = edited.resetParameter(AdjustmentParameter.CONTRAST)
        assertEquals(1.5f, afterSingleReset.exposure, 0f)
        assertEquals(0f, afterSingleReset.contrast, 0f)
        assertEquals(-40f, afterSingleReset.saturation, 0f)
    }

    @Test
    fun mapRoundTripAndLookupByKeyPreserveValues() {
        val original = EditAdjustments(
            exposure = -1.25f,
            brightness = 14f,
            contrast = 32f,
            highlights = -45f,
            shadows = 38f,
            whites = 12f,
            blacks = -18f,
            temperature = 22f,
            tint = -9f,
            saturation = 15f,
            vibrance = 28f,
        )

        val restored = EditAdjustments.fromMap(original.toMap())
        assertEquals(original, restored)
        assertEquals(AdjustmentParameter.EXPOSURE, AdjustmentParameter.fromKey("exposure"))
        assertNull(AdjustmentParameter.fromKey("unknown_param"))
    }
}
