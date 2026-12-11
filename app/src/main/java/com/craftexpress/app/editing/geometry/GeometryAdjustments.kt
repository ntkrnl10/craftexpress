package com.craftexpress.app.editing.geometry

import androidx.compose.runtime.Immutable

/**
 * Immutable non-destructive geometry state applied on top of the EXIF-oriented source.
 *
 * Canonical transform order:
 * 1. 90-degree rotation ([rotationQuarterTurns] * 90° CW)
 * 2. Mirror flip ([flipHorizontal], [flipVertical])
 * 3. Free straighten ([straightenDegrees] around canvas center)
 * 4. Normalized crop ([cropRect] inscribed within rotated source bounds)
 * 5. Projective skew ([verticalPerspective], [horizontalPerspective] in -45..+45)
 */
@Immutable
data class GeometryAdjustments(
    val rotationQuarterTurns: Int = 0,
    val straightenDegrees: Float = 0f,
    val flipHorizontal: Boolean = false,
    val flipVertical: Boolean = false,
    val cropRect: CropRect = CropRect.Full,
    val aspectRatioPreset: AspectRatioPreset = AspectRatioPreset.FREE,
    val aspectRatioInverted: Boolean = false,
    val verticalPerspective: Float = 0f,
    val horizontalPerspective: Float = 0f,
) {
    val normalizedQuarterTurns: Int
        get() = ((rotationQuarterTurns % 4) + 4) % 4

    val rotationDegrees: Int
        get() = normalizedQuarterTurns * 90

    val hasPerspective: Boolean
        get() = verticalPerspective != 0f || horizontalPerspective != 0f

    val isIdentity: Boolean
        get() = normalizedQuarterTurns == 0 &&
            straightenDegrees == 0f &&
            !flipHorizontal &&
            !flipVertical &&
            cropRect == CropRect.Full &&
            verticalPerspective == 0f &&
            horizontalPerspective == 0f

    fun validated(): GeometryAdjustments {
        val normTurns = normalizedQuarterTurns
        val normAngle = clampFinite(straightenDegrees, MIN_STRAIGHTEN_DEGREES, MAX_STRAIGHTEN_DEGREES)
        val normCrop = cropRect.validated()
        val normInverted = if (aspectRatioPreset.supportsOrientationFlip) aspectRatioInverted else false
        val normVertPersp = clampFinite(verticalPerspective, MIN_PERSPECTIVE, MAX_PERSPECTIVE)
        val normHorizPersp = clampFinite(horizontalPerspective, MIN_PERSPECTIVE, MAX_PERSPECTIVE)
        return GeometryAdjustments(
            rotationQuarterTurns = normTurns,
            straightenDegrees = normAngle,
            flipHorizontal = flipHorizontal,
            flipVertical = flipVertical,
            cropRect = normCrop,
            aspectRatioPreset = aspectRatioPreset,
            aspectRatioInverted = normInverted,
            verticalPerspective = normVertPersp,
            horizontalPerspective = normHorizPersp,
        )
    }

    companion object {
        const val MIN_STRAIGHTEN_DEGREES = -45f
        const val MAX_STRAIGHTEN_DEGREES = 45f
        const val MIN_PERSPECTIVE = -45f
        const val MAX_PERSPECTIVE = 45f
        val Default = GeometryAdjustments()

        private fun clampFinite(value: Float, min: Float, max: Float): Float {
            if (!value.isFinite()) return 0f
            val clamped = value.coerceIn(min, max)
            return if (clamped == 0f) 0f else clamped
        }
    }
}
