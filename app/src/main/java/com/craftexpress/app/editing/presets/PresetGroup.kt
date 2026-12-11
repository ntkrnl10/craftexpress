package com.craftexpress.app.editing.presets

/**
 * Selectable non-geometry adjustment groups stored inside a [PhotoPreset].
 *
 * Geometry (Crop, Rotate, Straighten, Flip) is intentionally excluded so applying
 * a look never overwrites the user's framing.
 */
enum class PresetGroup(val key: String) {
    LIGHT("light"),
    COLOR("color"),
    CURVE("curve"),
    HSL("hsl"),
    GRADING("grading"),
    DETAIL("detail"),
    EFFECTS("effects"),
    VISION("vision"),
    OPTICS("optics"),
    ;

    companion object {
        val DEFAULT_INCLUDED_GROUPS: Set<PresetGroup> = setOf(
            LIGHT,
            COLOR,
            CURVE,
            HSL,
            GRADING,
            DETAIL,
            EFFECTS,
            VISION,
        )

        fun fromKey(key: String?): PresetGroup? {
            val clean = key?.trim() ?: return null
            return entries.firstOrNull { it.key.equals(clean, ignoreCase = true) }
        }
    }
}
