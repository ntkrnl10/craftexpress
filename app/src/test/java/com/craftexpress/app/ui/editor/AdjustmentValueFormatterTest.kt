package com.craftexpress.app.ui.editor

import com.craftexpress.app.editing.model.AdjustmentParameter
import com.craftexpress.app.editing.model.EditAdjustments
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AdjustmentValueFormatterTest {

    @Test
    fun exposureQuantizesToFiveHundredthsAndFormatsWithSignAndUnit() {
        assertEquals(0f, AdjustmentValueFormatter.quantizeSliderValue(AdjustmentParameter.EXPOSURE, -0.01f), 0f)
        assertEquals(1.25f, AdjustmentValueFormatter.quantizeSliderValue(AdjustmentParameter.EXPOSURE, 1.24f), 0f)
        assertEquals(-0.50f, AdjustmentValueFormatter.quantizeSliderValue(AdjustmentParameter.EXPOSURE, -0.51f), 0f)

        assertEquals("0.00 EV", AdjustmentValueFormatter.formatValue(AdjustmentParameter.EXPOSURE, 0f))
        assertEquals("+1.25 EV", AdjustmentValueFormatter.formatValue(AdjustmentParameter.EXPOSURE, 1.25f))
        assertEquals("-0.50 EV", AdjustmentValueFormatter.formatValue(AdjustmentParameter.EXPOSURE, -0.5f))
    }

    @Test
    fun standardAdjustmentsQuantizeToIntegersAndFormatCleanly() {
        assertEquals(24f, AdjustmentValueFormatter.quantizeSliderValue(AdjustmentParameter.CONTRAST, 24.4f), 0f)
        assertEquals(-18f, AdjustmentValueFormatter.quantizeSliderValue(AdjustmentParameter.SHADOWS, -18.2f), 0f)

        assertEquals("0", AdjustmentValueFormatter.formatValue(AdjustmentParameter.CONTRAST, 0f))
        assertEquals("+24", AdjustmentValueFormatter.formatValue(AdjustmentParameter.CONTRAST, 24.4f))
        assertEquals("-18", AdjustmentValueFormatter.formatValue(AdjustmentParameter.SHADOWS, -18.2f))
    }

    @Test
    fun categoriesPartitionAllAdjustmentParametersWithoutOverlap() {
        val light = AdjustmentCategory.LIGHT.parameters
        val color = AdjustmentCategory.COLOR.parameters
        val combined = light + color

        assertEquals(AdjustmentParameter.entries.size, combined.size)
        assertEquals(AdjustmentParameter.entries.toSet(), combined.toSet())

        val lightEdited = EditAdjustments(exposure = 0.5f)
        assertTrue(AdjustmentCategory.LIGHT.hasModifiedParameters(lightEdited))
        assertFalse(AdjustmentCategory.COLOR.hasModifiedParameters(lightEdited))

        assertEquals(AdjustmentCategory.COLOR, AdjustmentCategory.categoryFor(AdjustmentParameter.VIBRANCE))
    }
}
