package com.craftexpress.app.editing.model

enum class AdjustmentParameter(
    val key: String,
    val defaultValue: Float,
    val minValue: Float,
    val maxValue: Float,
) {
    EXPOSURE(key = "exposure", defaultValue = 0f, minValue = -5.0f, maxValue = 5.0f),
    BRIGHTNESS(key = "brightness", defaultValue = 0f, minValue = -100f, maxValue = 100f),
    CONTRAST(key = "contrast", defaultValue = 0f, minValue = -100f, maxValue = 100f),
    HIGHLIGHTS(key = "highlights", defaultValue = 0f, minValue = -100f, maxValue = 100f),
    SHADOWS(key = "shadows", defaultValue = 0f, minValue = -100f, maxValue = 100f),
    WHITES(key = "whites", defaultValue = 0f, minValue = -100f, maxValue = 100f),
    BLACKS(key = "blacks", defaultValue = 0f, minValue = -100f, maxValue = 100f),
    TEMPERATURE(key = "temperature", defaultValue = 0f, minValue = -100f, maxValue = 100f),
    TINT(key = "tint", defaultValue = 0f, minValue = -100f, maxValue = 100f),
    SATURATION(key = "saturation", defaultValue = 0f, minValue = -100f, maxValue = 100f),
    VIBRANCE(key = "vibrance", defaultValue = 0f, minValue = -100f, maxValue = 100f),
    ;

    fun isValid(value: Float): Boolean = value.isFinite() && value in minValue..maxValue

    fun clamp(value: Float): Float {
        if (value.isNaN()) return defaultValue
        val clamped = value.coerceIn(minValue, maxValue)
        return if (clamped == 0f) 0f else clamped
    }

    companion object {
        private val byKey: Map<String, AdjustmentParameter> = entries.associateBy { it.key }

        fun fromKey(key: String): AdjustmentParameter? = byKey[key]
    }
}
