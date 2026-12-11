package com.craftexpress.app.editing.color

import com.craftexpress.app.editing.export.ExportColorSpace

/**
 * Bounded editing and export working color spaces supported directly by the
 * CraftExpress pixel pipeline.
 */
enum class WorkingColorSpace(
    val lumaR: Float,
    val lumaG: Float,
    val lumaB: Float,
    val displayLabel: String,
) {
    SRGB(
        lumaR = 0.2126f,
        lumaG = 0.7152f,
        lumaB = 0.0722f,
        displayLabel = "sRGB",
    ),
    DISPLAY_P3(
        lumaR = 0.22897f,
        lumaG = 0.69174f,
        lumaB = 0.07929f,
        displayLabel = "Display P3",
    ),
    ;

    fun toExportColorSpace(): ExportColorSpace =
        when (this) {
            SRGB -> ExportColorSpace.SRGB
            DISPLAY_P3 -> ExportColorSpace.DISPLAY_P3
        }
}
