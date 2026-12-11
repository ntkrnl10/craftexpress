package com.craftexpress.app.ui.editor

import com.craftexpress.app.editing.model.AdjustmentParameter
import java.util.Locale
import kotlin.math.roundToInt

object AdjustmentValueFormatter {

    fun quantizeSliderValue(parameter: AdjustmentParameter, rawValue: Float): Float {
        val clamped = parameter.clamp(rawValue)
        val quantized = if (parameter == AdjustmentParameter.EXPOSURE) {
            (clamped * 20f).roundToInt() / 20f
        } else {
            clamped.roundToInt().toFloat()
        }
        return if (quantized == 0f) 0f else quantized
    }

    fun formatValue(parameter: AdjustmentParameter, value: Float): String {
        val normalized = quantizeSliderValue(parameter, value)
        return if (parameter == AdjustmentParameter.EXPOSURE) {
            when {
                normalized > 0f -> String.format(Locale.US, "+%.2f EV", normalized)
                normalized < 0f -> String.format(Locale.US, "%.2f EV", normalized)
                else -> "0.00 EV"
            }
        } else {
            val intValue = normalized.roundToInt()
            when {
                intValue > 0 -> "+$intValue"
                intValue < 0 -> "$intValue"
                else -> "0"
            }
        }
    }
}
