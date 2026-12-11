package com.craftexpress.app.editing.hsl

/**
 * Eight photographic color bands around the 360-degree hue wheel used by the HSL Color Mixer.
 */
enum class HslColorBand(
    val key: String,
    val centerDegrees: Float,
) {
    RED(key = "red", centerDegrees = 0f),
    ORANGE(key = "orange", centerDegrees = 30f),
    YELLOW(key = "yellow", centerDegrees = 60f),
    GREEN(key = "green", centerDegrees = 120f),
    AQUA(key = "aqua", centerDegrees = 180f),
    BLUE(key = "blue", centerDegrees = 240f),
    PURPLE(key = "purple", centerDegrees = 280f),
    MAGENTA(key = "magenta", centerDegrees = 320f),
    ;

    companion object {
        private val byKey: Map<String, HslColorBand> = entries.associateBy { it.key }

        fun fromKey(key: String?): HslColorBand? = byKey[key]
    }
}
