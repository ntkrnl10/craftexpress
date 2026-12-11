package com.craftexpress.app.editing.vision

import androidx.compose.runtime.Immutable

enum class VisionToneMapper(val key: String) {
    NONE("none"),
    AGX_NEUTRAL("agx_neutral"),
    AGX_PUNCH("agx_punch"),
    FILMIC_SOFT("filmic_soft"),
    ;

    companion object {
        fun fromKey(key: String?): VisionToneMapper {
            val clean = key?.trim() ?: return NONE
            return entries.firstOrNull { it.key.equals(clean, ignoreCase = true) } ?: NONE
        }
    }
}

enum class VisionLookProfile(val key: String) {
    NONE("none"),
    CINE_WARM("cine_warm"),
    COOL_TEAL("cool_teal"),
    CHROME_VIVID("chrome_vivid"),
    SILVER_BW("silver_bw"),
    ;

    companion object {
        fun fromKey(key: String?): VisionLookProfile {
            val clean = key?.trim() ?: return NONE
            return entries.firstOrNull { it.key.equals(clean, ignoreCase = true) } ?: NONE
        }
    }
}

/**
 * Compact perceptual OkLab mean and standard-deviation statistics extracted from a
 * user-selected reference photograph. Never stores any bitmap or file path.
 */
@Immutable
data class ReferenceColorStats(
    val meanL: Float,
    val stdL: Float,
    val meanA: Float,
    val stdA: Float,
    val meanB: Float,
    val stdB: Float,
    val label: String = "",
) {
    fun validated(): ReferenceColorStats = ReferenceColorStats(
        meanL = clampFinite(meanL, 0f, 1f, 0.5f),
        stdL = clampFinite(stdL, MIN_STD, 1f, 0.15f),
        meanA = clampFinite(meanA, -MAX_AB, MAX_AB, 0f),
        stdA = clampFinite(stdA, MIN_STD, MAX_AB, 0.05f),
        meanB = clampFinite(meanB, -MAX_AB, MAX_AB, 0f),
        stdB = clampFinite(stdB, MIN_STD, MAX_AB, 0.05f),
        label = sanitizeLabel(label),
    )

    companion object {
        const val MIN_STD = 0.001f
        const val MAX_AB = 0.5f
        const val MAX_LABEL_LENGTH = 48

        fun sanitizeLabel(raw: String): String =
            raw.trim()
                .replace(Regex("\\s+"), " ")
                .take(MAX_LABEL_LENGTH)

        private fun clampFinite(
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

/**
 * Standardized, physically-inspired linear-light filmic color-grading and tone-mapping
 * adjustments for Harmonix™ VISION.
 */
@Immutable
data class HarmonixVisionAdjustments(
    val toneMapper: VisionToneMapper = VisionToneMapper.NONE,
    val lookProfile: VisionLookProfile = VisionLookProfile.NONE,
    val lookStrength: Float = DEFAULT_LOOK_STRENGTH,
    val highlightRollOff: Float = DEFAULT_HIGHLIGHT_ROLL_OFF,
    val halationIntensity: Float = DEFAULT_HALATION_INTENSITY,
    val halationThreshold: Float = DEFAULT_HALATION_THRESHOLD,
    val halationRadius: Float = DEFAULT_HALATION_RADIUS,
    val referenceMatch: ReferenceColorStats? = null,
    val referenceMatchStrength: Float = DEFAULT_REFERENCE_MATCH_STRENGTH,
    val customLutId: String? = null,
    val customLutName: String? = null,
    val customLutStrength: Float = DEFAULT_LUT_STRENGTH,
) {
    val hasToneMapping: Boolean
        get() = toneMapper != VisionToneMapper.NONE || highlightRollOff > 0f

    val hasLookProfile: Boolean
        get() = lookProfile != VisionLookProfile.NONE && lookStrength > 0f

    val hasHalation: Boolean
        get() = halationIntensity > 0f

    val hasReferenceMatch: Boolean
        get() = referenceMatch != null && referenceMatchStrength > 0f

    val hasCustomLut: Boolean
        get() = !customLutId.isNullOrBlank() && customLutStrength > 0f

    val hasActiveProcessing: Boolean
        get() = hasToneMapping || hasLookProfile || hasHalation || hasReferenceMatch || hasCustomLut

    val isDefault: Boolean
        get() = toneMapper == VisionToneMapper.NONE &&
            lookProfile == VisionLookProfile.NONE &&
            lookStrength == DEFAULT_LOOK_STRENGTH &&
            highlightRollOff == DEFAULT_HIGHLIGHT_ROLL_OFF &&
            halationIntensity == DEFAULT_HALATION_INTENSITY &&
            halationThreshold == DEFAULT_HALATION_THRESHOLD &&
            halationRadius == DEFAULT_HALATION_RADIUS &&
            referenceMatch == null &&
            referenceMatchStrength == DEFAULT_REFERENCE_MATCH_STRENGTH &&
            customLutId == null &&
            customLutName == null &&
            customLutStrength == DEFAULT_LUT_STRENGTH

    fun validated(): HarmonixVisionAdjustments = HarmonixVisionAdjustments(
        toneMapper = toneMapper,
        lookProfile = lookProfile,
        lookStrength = clampRange(lookStrength, MIN_PERCENT, MAX_PERCENT, DEFAULT_LOOK_STRENGTH),
        highlightRollOff = clampRange(highlightRollOff, MIN_PERCENT, MAX_PERCENT, DEFAULT_HIGHLIGHT_ROLL_OFF),
        halationIntensity = clampRange(halationIntensity, MIN_PERCENT, MAX_PERCENT, DEFAULT_HALATION_INTENSITY),
        halationThreshold = clampRange(
            halationThreshold,
            MIN_HALATION_THRESHOLD,
            MAX_HALATION_THRESHOLD,
            DEFAULT_HALATION_THRESHOLD,
        ),
        halationRadius = clampRange(
            halationRadius,
            MIN_HALATION_RADIUS,
            MAX_HALATION_RADIUS,
            DEFAULT_HALATION_RADIUS,
        ),
        referenceMatch = referenceMatch?.validated(),
        referenceMatchStrength = clampRange(
            referenceMatchStrength,
            MIN_PERCENT,
            MAX_PERCENT,
            DEFAULT_REFERENCE_MATCH_STRENGTH,
        ),
        customLutId = customLutId?.trim()?.takeIf { it.isNotEmpty() },
        customLutName = customLutName?.let { ReferenceColorStats.sanitizeLabel(it) }?.takeIf { it.isNotEmpty() },
        customLutStrength = clampRange(
            customLutStrength,
            MIN_PERCENT,
            MAX_PERCENT,
            DEFAULT_LUT_STRENGTH,
        ),
    )

    companion object {
        const val MIN_PERCENT = 0f
        const val MAX_PERCENT = 100f
        const val MIN_HALATION_THRESHOLD = 0.50f
        const val MAX_HALATION_THRESHOLD = 0.98f
        const val MIN_HALATION_RADIUS = 5f
        const val MAX_HALATION_RADIUS = 100f

        const val DEFAULT_LOOK_STRENGTH = 100f
        const val DEFAULT_HIGHLIGHT_ROLL_OFF = 0f
        const val DEFAULT_HALATION_INTENSITY = 0f
        const val DEFAULT_HALATION_THRESHOLD = 0.80f
        const val DEFAULT_HALATION_RADIUS = 25f
        const val DEFAULT_REFERENCE_MATCH_STRENGTH = 0f
        const val DEFAULT_LUT_STRENGTH = 100f

        val Default = HarmonixVisionAdjustments()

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
