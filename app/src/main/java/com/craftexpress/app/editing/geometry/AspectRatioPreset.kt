package com.craftexpress.app.editing.geometry

/**
 * Supported crop aspect ratio presets aligned with standard photography workflows.
 */
enum class AspectRatioPreset(
    val key: String,
    val ratioWidth: Int?,
    val ratioHeight: Int?,
    val supportsOrientationFlip: Boolean,
) {
    FREE(key = "free", ratioWidth = null, ratioHeight = null, supportsOrientationFlip = false),
    ORIGINAL(key = "original", ratioWidth = null, ratioHeight = null, supportsOrientationFlip = true),
    SQUARE(key = "1:1", ratioWidth = 1, ratioHeight = 1, supportsOrientationFlip = false),
    FOUR_BY_FIVE(key = "4:5", ratioWidth = 4, ratioHeight = 5, supportsOrientationFlip = true),
    THREE_BY_TWO(key = "3:2", ratioWidth = 3, ratioHeight = 2, supportsOrientationFlip = true),
    FOUR_BY_THREE(key = "4:3", ratioWidth = 4, ratioHeight = 3, supportsOrientationFlip = true),
    SIXTEEN_BY_NINE(key = "16:9", ratioWidth = 16, ratioHeight = 9, supportsOrientationFlip = true),
    ;

    fun resolveAspectRatio(
        baseWidth: Int,
        baseHeight: Int,
        inverted: Boolean,
    ): Float? {
        require(baseWidth > 0 && baseHeight > 0) { "Base dimensions must be positive" }
        return when (this) {
            FREE -> null
            ORIGINAL -> {
                val baseRatio = baseWidth.toFloat() / baseHeight.toFloat()
                if (inverted) 1f / baseRatio else baseRatio
            }
            else -> {
                val fixed = ratioWidth!!.toFloat() / ratioHeight!!.toFloat()
                if (inverted && supportsOrientationFlip) 1f / fixed else fixed
            }
        }
    }

    companion object {
        private val byKey: Map<String, AspectRatioPreset> = entries.associateBy { it.key }

        fun fromKey(key: String?): AspectRatioPreset = byKey[key] ?: FREE
    }
}
