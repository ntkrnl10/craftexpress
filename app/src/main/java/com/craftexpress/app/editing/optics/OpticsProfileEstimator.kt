package com.craftexpress.app.editing.optics

import androidx.compose.runtime.Immutable
import com.craftexpress.app.data.model.PhotoExifDetails
import kotlin.math.roundToInt

enum class LensProfileCategory {
    ULTRA_WIDE,
    WIDE,
    STANDARD,
    TELEPHOTO,
    GENERIC_FALLBACK,
}

@Immutable
data class OpticsLensProfile(
    val category: LensProfileCategory,
    val suggestedDistortion: Float,
    val suggestedLensVignette: Float,
    val focalLength35mm: Int? = null,
    val focalLengthMm: Double? = null,
    val lensModel: String? = null,
    val isFromExif: Boolean = false,
)

/**
 * Offline EXIF-assisted optical correction initializer.
 *
 * Uses local EXIF focal length / lens model metadata when available to populate safe,
 * conservative starting distortion and lens-vignette compensation values, falling
 * back to a neutral generic profile when EXIF metadata is absent.
 */
object OpticsProfileEstimator {

    fun estimate(details: PhotoExifDetails?): OpticsLensProfile =
        estimate(
            focalLength35mm = details?.focalLength35mm,
            focalLengthMm = details?.focalLengthMm,
            lensModel = details?.lensModel,
        )

    fun estimate(
        focalLength35mm: Int? = null,
        focalLengthMm: Double? = null,
        lensModel: String? = null,
    ): OpticsLensProfile {
        val valid35mm = focalLength35mm?.takeIf { it > 0 }
        val validPhysical = focalLengthMm?.takeIf { it.isFinite() && it > 0.0 }
        val cleanModel = lensModel?.trim()?.takeIf { it.isNotBlank() }

        val effective35mm = valid35mm ?: inferEffective35mmFromPhysical(validPhysical)
        val category = when {
            effective35mm != null -> when {
                effective35mm <= 20 -> LensProfileCategory.ULTRA_WIDE
                effective35mm <= 34 -> LensProfileCategory.WIDE
                effective35mm <= 69 -> LensProfileCategory.STANDARD
                else -> LensProfileCategory.TELEPHOTO
            }
            cleanModel != null -> inferCategoryFromLensModel(cleanModel)
            else -> LensProfileCategory.GENERIC_FALLBACK
        }

        val (distortion, vignette) = when (category) {
            LensProfileCategory.ULTRA_WIDE -> 22f to 24f
            LensProfileCategory.WIDE -> 12f to 16f
            LensProfileCategory.STANDARD -> 4f to 10f
            LensProfileCategory.TELEPHOTO -> -6f to 12f
            LensProfileCategory.GENERIC_FALLBACK -> 8f to 12f
        }

        return OpticsLensProfile(
            category = category,
            suggestedDistortion = distortion,
            suggestedLensVignette = vignette,
            focalLength35mm = valid35mm ?: effective35mm,
            focalLengthMm = validPhysical,
            lensModel = cleanModel,
            isFromExif = category != LensProfileCategory.GENERIC_FALLBACK,
        )
    }

    private fun inferEffective35mmFromPhysical(focalLengthMm: Double?): Int? {
        if (focalLengthMm == null) return null
        // Smartphone ultra-wide lenses commonly report physical focal lengths around 1.4–2.9mm,
        // and main wide smartphone sensors around 4.0–8.5mm.
        return when {
            focalLengthMm < 3.0 -> 16
            focalLengthMm < 8.5 -> 26
            else -> focalLengthMm.roundToInt().coerceAtLeast(1)
        }
    }

    private fun inferCategoryFromLensModel(lensModel: String): LensProfileCategory {
        val lower = lensModel.lowercase()
        return when {
            "ultra" in lower || "fisheye" in lower -> LensProfileCategory.ULTRA_WIDE
            "tele" in lower || "periscope" in lower -> LensProfileCategory.TELEPHOTO
            "wide" in lower -> LensProfileCategory.WIDE
            else -> LensProfileCategory.GENERIC_FALLBACK
        }
    }
}
