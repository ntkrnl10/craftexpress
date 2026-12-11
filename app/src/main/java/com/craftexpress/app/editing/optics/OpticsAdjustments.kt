package com.craftexpress.app.editing.optics

import androidx.compose.runtime.Immutable

/**
 * Non-destructive optical correction settings (MS8B).
 *
 * Optics runs in uncropped optical coordinates before MS7A geometry (Crop / Rotate /
 * Straighten / Flip) and before MS6–MS8A tonal, color, spatial, and finishing stages.
 */
@Immutable
data class OpticsAdjustments(
    val removeChromaticAberration: Boolean = false,
    val defringeAmount: Float = DEFAULT_DEFRINGE_AMOUNT,
    val enableLensCorrection: Boolean = false,
    val distortion: Float = DEFAULT_DISTORTION,
    val lensVignette: Float = DEFAULT_LENS_VIGNETTE,
) {
    val hasChromaticAberration: Boolean
        get() = removeChromaticAberration

    val hasActiveDefringe: Boolean
        get() = removeChromaticAberration && defringeAmount > 0f

    val hasDistortion: Boolean
        get() = enableLensCorrection && distortion != 0f

    val hasLensVignette: Boolean
        get() = enableLensCorrection && lensVignette != 0f

    val hasLensCorrection: Boolean
        get() = hasDistortion || hasLensVignette

    val isIdentity: Boolean
        get() = !hasChromaticAberration && !hasLensCorrection

    fun validated(): OpticsAdjustments = OpticsAdjustments(
        removeChromaticAberration = removeChromaticAberration,
        defringeAmount = clampFinite(defringeAmount, MIN_DEFRINGE, MAX_DEFRINGE, DEFAULT_DEFRINGE_AMOUNT),
        enableLensCorrection = enableLensCorrection,
        distortion = clampFinite(distortion, MIN_SIGNED, MAX_SIGNED, DEFAULT_DISTORTION),
        lensVignette = clampFinite(lensVignette, MIN_SIGNED, MAX_SIGNED, DEFAULT_LENS_VIGNETTE),
    )

    companion object {
        const val MIN_DEFRINGE = 0f
        const val MAX_DEFRINGE = 100f
        const val DEFAULT_DEFRINGE_AMOUNT = 50f

        const val MIN_SIGNED = -100f
        const val MAX_SIGNED = 100f
        const val DEFAULT_DISTORTION = 0f
        const val DEFAULT_LENS_VIGNETTE = 0f

        val Default = OpticsAdjustments()

        private fun clampFinite(value: Float, min: Float, max: Float, fallback: Float): Float {
            if (!value.isFinite()) return fallback
            return value.coerceIn(min, max)
        }
    }
}
