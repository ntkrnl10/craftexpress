package com.craftexpress.app.editing.geometry

import androidx.compose.runtime.Immutable
import kotlin.math.abs

/**
 * Normalized crop rectangle in `[0f, 1f]` coordinates relative to the oriented base canvas
 * (after 90-degree rotation and flips).
 */
@Immutable
data class CropRect(
    val left: Float = 0f,
    val top: Float = 0f,
    val right: Float = 1f,
    val bottom: Float = 1f,
) {
    val width: Float get() = right - left
    val height: Float get() = bottom - top
    val centerX: Float get() = (left + right) * 0.5f
    val centerY: Float get() = (top + bottom) * 0.5f
    val isFull: Boolean get() = left == 0f && top == 0f && right == 1f && bottom == 1f

    fun validated(): CropRect {
        if (!left.isFinite() || !top.isFinite() || !right.isFinite() || !bottom.isFinite()) {
            return Full
        }
        var l = left.coerceIn(0f, 1f)
        var t = top.coerceIn(0f, 1f)
        var r = right.coerceIn(0f, 1f)
        var b = bottom.coerceIn(0f, 1f)

        if (r < l) {
            val tmp = l
            l = r
            r = tmp
        }
        if (b < t) {
            val tmp = t
            t = b
            b = tmp
        }

        if (r - l < MIN_SIZE) {
            val mid = ((l + r) * 0.5f).coerceIn(MIN_SIZE * 0.5f, 1f - MIN_SIZE * 0.5f)
            l = (mid - MIN_SIZE * 0.5f).coerceIn(0f, 1f - MIN_SIZE)
            r = (l + MIN_SIZE).coerceIn(MIN_SIZE, 1f)
        }
        if (b - t < MIN_SIZE) {
            val mid = ((t + b) * 0.5f).coerceIn(MIN_SIZE * 0.5f, 1f - MIN_SIZE * 0.5f)
            t = (mid - MIN_SIZE * 0.5f).coerceIn(0f, 1f - MIN_SIZE)
            b = (t + MIN_SIZE).coerceIn(MIN_SIZE, 1f)
        }

        l = snapEdge(l)
        t = snapEdge(t)
        r = snapEdge(r)
        b = snapEdge(b)

        return CropRect(
            left = l,
            top = t,
            right = r,
            bottom = b,
        )
    }

    private fun snapEdge(value: Float): Float {
        if (abs(value) < EDGE_SNAP_EPS) return 0f
        if (abs(1f - value) < EDGE_SNAP_EPS) return 1f
        return value
    }

    companion object {
        const val MIN_SIZE = 0.05f
        private const val EDGE_SNAP_EPS = 1e-5f
        val Full = CropRect(0f, 0f, 1f, 1f)
    }
}
