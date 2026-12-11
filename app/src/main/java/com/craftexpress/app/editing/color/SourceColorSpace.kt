package com.craftexpress.app.editing.color

/**
 * Classification of the color space attached to an input photograph.
 *
 * Distinct from [WorkingColorSpace] so wide-gamut profiles such as Adobe RGB or
 * BT.2020 are identified accurately rather than silently mislabeled as Display P3.
 */
enum class SourceColorSpace(
    val displayLabel: String,
    val isWideGamut: Boolean,
) {
    SRGB(
        displayLabel = "sRGB",
        isWideGamut = false,
    ),
    DISPLAY_P3(
        displayLabel = "Display P3",
        isWideGamut = true,
    ),
    ADOBE_RGB(
        displayLabel = "Adobe RGB",
        isWideGamut = true,
    ),
    BT_2020(
        displayLabel = "BT.2020",
        isWideGamut = true,
    ),
    OTHER_WIDE_GAMUT(
        displayLabel = "Wide gamut",
        isWideGamut = true,
    ),
    UNKNOWN(
        displayLabel = "Unknown (sRGB)",
        isWideGamut = false,
    ),
}
