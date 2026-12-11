package com.craftexpress.app.editing.curve

/**
 * Supported tone curve channels: composite master RGB plus individual R, G, B channels.
 */
enum class ToneCurveChannel(val key: String) {
    RGB("rgb"),
    RED("red"),
    GREEN("green"),
    BLUE("blue"),
    ;

    companion object {
        private val byKey: Map<String, ToneCurveChannel> = entries.associateBy { it.key }

        fun fromKey(key: String?): ToneCurveChannel? = byKey[key]
    }
}
