package com.craftexpress.app.editing.curve

import androidx.compose.runtime.Immutable

/**
 * Normalized control point for a tone curve channel in `[0f, 1f]` input/output space.
 */
@Immutable
data class CurvePoint(
    val x: Float,
    val y: Float,
) {
    fun validated(): CurvePoint {
        val nx = if (!x.isFinite()) 0f else x.coerceIn(0f, 1f)
        val ny = if (!y.isFinite()) 0f else y.coerceIn(0f, 1f)
        return CurvePoint(
            x = if (nx == 0f) 0f else nx,
            y = if (ny == 0f) 0f else ny,
        )
    }
}
