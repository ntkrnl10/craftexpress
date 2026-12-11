package com.craftexpress.app.editing.frame

import androidx.compose.runtime.Immutable

enum class PhotoFrameStyle(val key: String) {
    NONE("none"),
    CLASSIC_WHITE("classic_white"),
    POLAROID("polaroid"),
    FUJIFILM_EXIF("fujifilm_exif"),
    ;

    companion object {
        fun fromKey(key: String?): PhotoFrameStyle {
            val clean = key?.trim() ?: return NONE
            return entries.firstOrNull { it.key.equals(clean, ignoreCase = true) } ?: NONE
        }
    }
}

/**
 * Non-destructive border / EXIF frame configuration applied as a zero-cost wrapper in preview
 * and baked at full resolution during export.
 */
@Immutable
data class PhotoFrameAdjustments(
    val style: PhotoFrameStyle = PhotoFrameStyle.NONE,
    val showMetadata: Boolean = true,
) {
    val hasActiveFrame: Boolean
        get() = style != PhotoFrameStyle.NONE

    val isDefault: Boolean
        get() = style == PhotoFrameStyle.NONE && showMetadata

    fun validated(): PhotoFrameAdjustments = this

    companion object {
        val Default = PhotoFrameAdjustments()
    }
}
