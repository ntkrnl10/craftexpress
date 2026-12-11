package com.craftexpress.app.editing.hsl

import androidx.compose.runtime.Immutable

/**
 * Immutable 8-band HSL / Color Mixer adjustments.
 */
@Immutable
data class HslAdjustments(
    val red: HslBandAdjustment = HslBandAdjustment.Default,
    val orange: HslBandAdjustment = HslBandAdjustment.Default,
    val yellow: HslBandAdjustment = HslBandAdjustment.Default,
    val green: HslBandAdjustment = HslBandAdjustment.Default,
    val aqua: HslBandAdjustment = HslBandAdjustment.Default,
    val blue: HslBandAdjustment = HslBandAdjustment.Default,
    val purple: HslBandAdjustment = HslBandAdjustment.Default,
    val magenta: HslBandAdjustment = HslBandAdjustment.Default,
) {
    val isIdentity: Boolean
        get() = red.isDefault &&
            orange.isDefault &&
            yellow.isDefault &&
            green.isDefault &&
            aqua.isDefault &&
            blue.isDefault &&
            purple.isDefault &&
            magenta.isDefault

    operator fun get(band: HslColorBand): HslBandAdjustment = when (band) {
        HslColorBand.RED -> red
        HslColorBand.ORANGE -> orange
        HslColorBand.YELLOW -> yellow
        HslColorBand.GREEN -> green
        HslColorBand.AQUA -> aqua
        HslColorBand.BLUE -> blue
        HslColorBand.PURPLE -> purple
        HslColorBand.MAGENTA -> magenta
    }

    fun withBand(
        band: HslColorBand,
        adjustment: HslBandAdjustment,
    ): HslAdjustments {
        val valid = adjustment.validated()
        return when (band) {
            HslColorBand.RED -> copy(red = valid)
            HslColorBand.ORANGE -> copy(orange = valid)
            HslColorBand.YELLOW -> copy(yellow = valid)
            HslColorBand.GREEN -> copy(green = valid)
            HslColorBand.AQUA -> copy(aqua = valid)
            HslColorBand.BLUE -> copy(blue = valid)
            HslColorBand.PURPLE -> copy(purple = valid)
            HslColorBand.MAGENTA -> copy(magenta = valid)
        }
    }

    fun resetBand(band: HslColorBand): HslAdjustments =
        withBand(band, HslBandAdjustment.Default)

    fun validated(): HslAdjustments = HslAdjustments(
        red = red.validated(),
        orange = orange.validated(),
        yellow = yellow.validated(),
        green = green.validated(),
        aqua = aqua.validated(),
        blue = blue.validated(),
        purple = purple.validated(),
        magenta = magenta.validated(),
    )

    companion object {
        val Default = HslAdjustments()
    }
}
