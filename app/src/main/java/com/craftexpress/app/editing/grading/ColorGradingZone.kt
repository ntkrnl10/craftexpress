package com.craftexpress.app.editing.grading

/**
 * Three tonal zones used by 3-way Color Grading.
 */
enum class ColorGradingZone(val key: String) {
    SHADOWS(key = "shadows"),
    MIDTONES(key = "midtones"),
    HIGHLIGHTS(key = "highlights"),
    ;

    companion object {
        private val byKey: Map<String, ColorGradingZone> = entries.associateBy { it.key }

        fun fromKey(key: String?): ColorGradingZone? = byKey[key]
    }
}
