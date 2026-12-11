package com.craftexpress.app.editing.effects

import androidx.compose.runtime.Immutable

/**
 * Immutable Presence (Texture, Clarity, Dehaze) and Film FX (Vignette, Grain, Glow) adjustments.
 */
@Immutable
data class EffectsAdjustments(
    val texture: Float = DEFAULT_PRESENCE,
    val clarity: Float = DEFAULT_PRESENCE,
    val dehaze: Float = DEFAULT_PRESENCE,
    val vignetteAmount: Float = DEFAULT_VIGNETTE_AMOUNT,
    val vignetteMidpoint: Float = DEFAULT_VIGNETTE_MIDPOINT,
    val vignetteFeather: Float = DEFAULT_VIGNETTE_FEATHER,
    val grainAmount: Float = DEFAULT_GRAIN_AMOUNT,
    val grainSize: Float = DEFAULT_GRAIN_SIZE,
    val glowAmount: Float = DEFAULT_GLOW_AMOUNT,
    val glowRadius: Float = DEFAULT_GLOW_RADIUS,
) {
    val hasPresenceChanges: Boolean
        get() = texture != 0f || clarity != 0f || dehaze != 0f

    val hasDehaze: Boolean
        get() = dehaze != 0f

    val hasClarity: Boolean
        get() = clarity != 0f

    val hasTexture: Boolean
        get() = texture != 0f

    val hasVignette: Boolean
        get() = vignetteAmount != 0f

    val hasGrain: Boolean
        get() = grainAmount > 0f

    val hasGlow: Boolean
        get() = glowAmount > 0f

    val hasFilmFxChanges: Boolean
        get() = hasVignette || hasGrain || hasGlow

    val hasSpatialEffects: Boolean
        get() = hasPresenceChanges || hasGlow

    val hasFinishingEffects: Boolean
        get() = hasVignette || hasGrain

    val isIdentity: Boolean
        get() = !hasPresenceChanges && !hasFilmFxChanges

    fun resetPresence(): EffectsAdjustments = copy(
        texture = DEFAULT_PRESENCE,
        clarity = DEFAULT_PRESENCE,
        dehaze = DEFAULT_PRESENCE,
    )

    fun resetFilmFx(): EffectsAdjustments = copy(
        vignetteAmount = DEFAULT_VIGNETTE_AMOUNT,
        vignetteMidpoint = DEFAULT_VIGNETTE_MIDPOINT,
        vignetteFeather = DEFAULT_VIGNETTE_FEATHER,
        grainAmount = DEFAULT_GRAIN_AMOUNT,
        grainSize = DEFAULT_GRAIN_SIZE,
        glowAmount = DEFAULT_GLOW_AMOUNT,
        glowRadius = DEFAULT_GLOW_RADIUS,
    )

    fun validated(): EffectsAdjustments = EffectsAdjustments(
        texture = clampRange(texture, MIN_SIGNED, MAX_SIGNED, DEFAULT_PRESENCE),
        clarity = clampRange(clarity, MIN_SIGNED, MAX_SIGNED, DEFAULT_PRESENCE),
        dehaze = clampRange(dehaze, MIN_SIGNED, MAX_SIGNED, DEFAULT_PRESENCE),
        vignetteAmount = clampRange(vignetteAmount, MIN_SIGNED, MAX_SIGNED, DEFAULT_VIGNETTE_AMOUNT),
        vignetteMidpoint = clampRange(vignetteMidpoint, MIN_UNSIGNED, MAX_UNSIGNED, DEFAULT_VIGNETTE_MIDPOINT),
        vignetteFeather = clampRange(vignetteFeather, MIN_UNSIGNED, MAX_UNSIGNED, DEFAULT_VIGNETTE_FEATHER),
        grainAmount = clampRange(grainAmount, MIN_UNSIGNED, MAX_UNSIGNED, DEFAULT_GRAIN_AMOUNT),
        grainSize = clampRange(grainSize, MIN_UNSIGNED, MAX_UNSIGNED, DEFAULT_GRAIN_SIZE),
        glowAmount = clampRange(glowAmount, MIN_UNSIGNED, MAX_UNSIGNED, DEFAULT_GLOW_AMOUNT),
        glowRadius = clampRange(glowRadius, MIN_UNSIGNED, MAX_UNSIGNED, DEFAULT_GLOW_RADIUS),
    )

    companion object {
        const val MIN_SIGNED = -100f
        const val MAX_SIGNED = 100f
        const val MIN_UNSIGNED = 0f
        const val MAX_UNSIGNED = 100f

        const val DEFAULT_PRESENCE = 0f
        const val DEFAULT_VIGNETTE_AMOUNT = 0f
        const val DEFAULT_VIGNETTE_MIDPOINT = 50f
        const val DEFAULT_VIGNETTE_FEATHER = 50f
        const val DEFAULT_GRAIN_AMOUNT = 0f
        const val DEFAULT_GRAIN_SIZE = 25f
        const val DEFAULT_GLOW_AMOUNT = 0f
        const val DEFAULT_GLOW_RADIUS = 50f

        val Default = EffectsAdjustments()

        private fun clampRange(
            value: Float,
            min: Float,
            max: Float,
            fallback: Float,
        ): Float {
            if (!value.isFinite()) return fallback
            val clamped = value.coerceIn(min, max)
            return if (clamped == 0f) 0f else clamped
        }
    }
}
