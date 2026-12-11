package com.craftexpress.app.editing.grading

import androidx.compose.runtime.Immutable

/**
 * Immutable 3-way Color Grading state (Shadows, Midtones, Highlights + Blending & Balance).
 */
@Immutable
data class ColorGradingAdjustments(
    val shadows: ColorWheelAdjustment = ColorWheelAdjustment.Default,
    val midtones: ColorWheelAdjustment = ColorWheelAdjustment.Default,
    val highlights: ColorWheelAdjustment = ColorWheelAdjustment.Default,
    val blending: Float = DEFAULT_BLENDING,
    val balance: Float = DEFAULT_BALANCE,
) {
    val isIdentity: Boolean
        get() = shadows.isIdentity && midtones.isIdentity && highlights.isIdentity

    operator fun get(zone: ColorGradingZone): ColorWheelAdjustment = when (zone) {
        ColorGradingZone.SHADOWS -> shadows
        ColorGradingZone.MIDTONES -> midtones
        ColorGradingZone.HIGHLIGHTS -> highlights
    }

    fun withZone(
        zone: ColorGradingZone,
        adjustment: ColorWheelAdjustment,
    ): ColorGradingAdjustments {
        val valid = adjustment.validated()
        return when (zone) {
            ColorGradingZone.SHADOWS -> copy(shadows = valid)
            ColorGradingZone.MIDTONES -> copy(midtones = valid)
            ColorGradingZone.HIGHLIGHTS -> copy(highlights = valid)
        }
    }

    fun resetZone(zone: ColorGradingZone): ColorGradingAdjustments =
        withZone(zone, ColorWheelAdjustment.Default)

    fun withBlending(blending: Float): ColorGradingAdjustments =
        copy(blending = clampBlending(blending))

    fun withBalance(balance: Float): ColorGradingAdjustments =
        copy(balance = clampBalance(balance))

    fun validated(): ColorGradingAdjustments = ColorGradingAdjustments(
        shadows = shadows.validated(),
        midtones = midtones.validated(),
        highlights = highlights.validated(),
        blending = clampBlending(blending),
        balance = clampBalance(balance),
    )

    companion object {
        const val MIN_BLENDING = 0f
        const val MAX_BLENDING = 100f
        const val DEFAULT_BLENDING = 50f
        const val MIN_BALANCE = -100f
        const val MAX_BALANCE = 100f
        const val DEFAULT_BALANCE = 0f

        val Default = ColorGradingAdjustments()

        fun clampBlending(value: Float): Float {
            if (!value.isFinite()) return DEFAULT_BLENDING
            val clamped = value.coerceIn(MIN_BLENDING, MAX_BLENDING)
            return if (clamped == 0f) 0f else clamped
        }

        fun clampBalance(value: Float): Float {
            if (!value.isFinite()) return DEFAULT_BALANCE
            val clamped = value.coerceIn(MIN_BALANCE, MAX_BALANCE)
            return if (clamped == 0f) 0f else clamped
        }
    }
}
