package com.craftexpress.app.editing.hsl

import androidx.compose.runtime.Immutable

/**
 * Hue, Saturation, and Luminance offsets in `[-100f, +100f]` for a single [HslColorBand].
 */
@Immutable
data class HslBandAdjustment(
    val hue: Float = 0f,
    val saturation: Float = 0f,
    val luminance: Float = 0f,
) {
    val isDefault: Boolean
        get() = hue == 0f && saturation == 0f && luminance == 0f

    fun validated(): HslBandAdjustment = HslBandAdjustment(
        hue = clampValue(hue),
        saturation = clampValue(saturation),
        luminance = clampValue(luminance),
    )

    companion object {
        const val MIN_VALUE = -100f
        const val MAX_VALUE = 100f
        val Default = HslBandAdjustment()

        fun clampValue(value: Float): Float {
            if (!value.isFinite()) return 0f
            val clamped = value.coerceIn(MIN_VALUE, MAX_VALUE)
            return if (clamped == 0f) 0f else clamped
        }
    }
}
