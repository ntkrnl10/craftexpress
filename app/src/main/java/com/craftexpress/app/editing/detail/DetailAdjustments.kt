package com.craftexpress.app.editing.detail

import androidx.compose.runtime.Immutable

/**
 * Immutable photographic Detail adjustments covering luminance sharpening and noise reduction.
 */
@Immutable
data class DetailAdjustments(
    val sharpening: Float = DEFAULT_SHARPENING,
    val sharpeningRadius: Float = DEFAULT_SHARPENING_RADIUS,
    val sharpeningMasking: Float = DEFAULT_SHARPENING_MASKING,
    val luminanceNoiseReduction: Float = DEFAULT_LUMINANCE_NR,
    val colorNoiseReduction: Float = DEFAULT_COLOR_NR,
) {
    val hasSharpening: Boolean
        get() = sharpening > 0f

    val hasNoiseReduction: Boolean
        get() = luminanceNoiseReduction > 0f || colorNoiseReduction > 0f

    val isIdentity: Boolean
        get() = !hasSharpening && !hasNoiseReduction

    fun validated(): DetailAdjustments = DetailAdjustments(
        sharpening = clampRange(sharpening, MIN_SHARPENING, MAX_SHARPENING, DEFAULT_SHARPENING),
        sharpeningRadius = clampRange(
            sharpeningRadius,
            MIN_SHARPENING_RADIUS,
            MAX_SHARPENING_RADIUS,
            DEFAULT_SHARPENING_RADIUS,
        ),
        sharpeningMasking = clampRange(
            sharpeningMasking,
            MIN_SHARPENING_MASKING,
            MAX_SHARPENING_MASKING,
            DEFAULT_SHARPENING_MASKING,
        ),
        luminanceNoiseReduction = clampRange(
            luminanceNoiseReduction,
            MIN_NOISE_REDUCTION,
            MAX_NOISE_REDUCTION,
            DEFAULT_LUMINANCE_NR,
        ),
        colorNoiseReduction = clampRange(
            colorNoiseReduction,
            MIN_NOISE_REDUCTION,
            MAX_NOISE_REDUCTION,
            DEFAULT_COLOR_NR,
        ),
    )

    companion object {
        const val MIN_SHARPENING = 0f
        const val MAX_SHARPENING = 100f
        const val DEFAULT_SHARPENING = 0f

        const val MIN_SHARPENING_RADIUS = 0.5f
        const val MAX_SHARPENING_RADIUS = 3.0f
        const val DEFAULT_SHARPENING_RADIUS = 1.0f

        const val MIN_SHARPENING_MASKING = 0f
        const val MAX_SHARPENING_MASKING = 100f
        const val DEFAULT_SHARPENING_MASKING = 0f

        const val MIN_NOISE_REDUCTION = 0f
        const val MAX_NOISE_REDUCTION = 100f
        const val DEFAULT_LUMINANCE_NR = 0f
        const val DEFAULT_COLOR_NR = 0f

        val Default = DetailAdjustments()

        private fun clampRange(
            value: Float,
            min: Float,
            max: Float,
            fallback: Float,
        ): Float {
            if (!value.isFinite()) return fallback
            val clamped = value.coerceIn(min, max)
            return if (clamped == 0f) 0f else clamped
        }
    }
}
