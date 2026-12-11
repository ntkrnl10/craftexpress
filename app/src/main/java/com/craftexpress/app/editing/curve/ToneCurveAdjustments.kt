package com.craftexpress.app.editing.curve

import androidx.compose.runtime.Immutable
import kotlin.math.abs

/**
 * Immutable non-destructive tone curve control points for Master RGB and individual R, G, B channels.
 */
@Immutable
data class ToneCurveAdjustments(
    val rgb: List<CurvePoint> = IdentityPoints,
    val red: List<CurvePoint> = IdentityPoints,
    val green: List<CurvePoint> = IdentityPoints,
    val blue: List<CurvePoint> = IdentityPoints,
) {
    val isIdentity: Boolean
        get() = isIdentityPoints(rgb) &&
            isIdentityPoints(red) &&
            isIdentityPoints(green) &&
            isIdentityPoints(blue)

    operator fun get(channel: ToneCurveChannel): List<CurvePoint> = when (channel) {
        ToneCurveChannel.RGB -> rgb
        ToneCurveChannel.RED -> red
        ToneCurveChannel.GREEN -> green
        ToneCurveChannel.BLUE -> blue
    }

    fun isChannelIdentity(channel: ToneCurveChannel): Boolean = isIdentityPoints(get(channel))

    fun withChannel(
        channel: ToneCurveChannel,
        points: List<CurvePoint>,
    ): ToneCurveAdjustments {
        val normalized = normalizePoints(points)
        return when (channel) {
            ToneCurveChannel.RGB -> copy(rgb = normalized)
            ToneCurveChannel.RED -> copy(red = normalized)
            ToneCurveChannel.GREEN -> copy(green = normalized)
            ToneCurveChannel.BLUE -> copy(blue = normalized)
        }
    }

    fun resetChannel(channel: ToneCurveChannel): ToneCurveAdjustments =
        withChannel(channel, IdentityPoints)

    fun validated(): ToneCurveAdjustments = ToneCurveAdjustments(
        rgb = normalizePoints(rgb),
        red = normalizePoints(red),
        green = normalizePoints(green),
        blue = normalizePoints(blue),
    )

    /**
     * Inserts a new control point at `(x, y)` into [channel] (up to [MAX_POINTS_PER_CHANNEL]),
     * or returns the nearest existing point index if within [MIN_POINT_SPACING] horizontally.
     */
    fun addPoint(
        channel: ToneCurveChannel,
        x: Float,
        y: Float,
    ): Pair<ToneCurveAdjustments, Int> {
        val current = normalizePoints(get(channel))
        val candidate = CurvePoint(x, y).validated()

        // Snap to existing point if too close horizontally
        var nearestIdx = -1
        var nearestDist = Float.MAX_VALUE
        for (i in current.indices) {
            val d = abs(current[i].x - candidate.x)
            if (d < MIN_POINT_SPACING && d < nearestDist) {
                nearestDist = d
                nearestIdx = i
            }
        }
        if (nearestIdx >= 0) {
            return withChannel(channel, current) to nearestIdx
        }
        if (current.size >= MAX_POINTS_PER_CHANNEL) {
            var closest = 0
            var minD = Float.MAX_VALUE
            for (i in current.indices) {
                val d = abs(current[i].x - candidate.x)
                if (d < minD) {
                    minD = d
                    closest = i
                }
            }
            return withChannel(channel, current) to closest
        }

        val updatedList = (current + candidate).sortedBy { it.x }
        val normalized = normalizePoints(updatedList)
        val insertedIdx = normalized.indices.minByOrNull { abs(normalized[it].x - candidate.x) } ?: 0
        return withChannel(channel, normalized) to insertedIdx
    }

    fun movePoint(
        channel: ToneCurveChannel,
        index: Int,
        targetX: Float,
        targetY: Float,
    ): ToneCurveAdjustments {
        val current = normalizePoints(get(channel))
        if (index !in current.indices) return this

        val minX = if (index == 0) {
            0f
        } else {
            (current[index - 1].x + MIN_POINT_SPACING).coerceAtMost(1f)
        }
        val maxX = if (index == current.lastIndex) {
            1f
        } else {
            (current[index + 1].x - MIN_POINT_SPACING).coerceAtLeast(minX)
        }

        val safeX = if (!targetX.isFinite()) current[index].x else targetX.coerceIn(minX, maxX)
        val safeY = if (!targetY.isFinite()) current[index].y else targetY.coerceIn(0f, 1f)

        val updated = current.toMutableList()
        updated[index] = CurvePoint(safeX, safeY).validated()
        return withChannel(channel, updated)
    }

    fun removePoint(
        channel: ToneCurveChannel,
        index: Int,
    ): ToneCurveAdjustments {
        val current = normalizePoints(get(channel))
        if (index !in current.indices) return this
        if (index == 0 || index == current.lastIndex) {
            val updated = current.toMutableList()
            updated[index] = if (index == 0) CurvePoint(0f, 0f) else CurvePoint(1f, 1f)
            return withChannel(channel, updated)
        }
        if (current.size <= 2) return this
        val updated = current.toMutableList().apply { removeAt(index) }
        return withChannel(channel, updated)
    }

    companion object {
        const val MAX_POINTS_PER_CHANNEL = 16
        const val MIN_POINT_SPACING = 0.02f
        val IdentityPoints: List<CurvePoint> = listOf(CurvePoint(0f, 0f), CurvePoint(1f, 1f))
        val Default = ToneCurveAdjustments()

        private fun isIdentityPoints(points: List<CurvePoint>): Boolean {
            if (points.size != 2) return false
            val p0 = points[0]
            val p1 = points[1]
            return p0.x == 0f && p0.y == 0f && p1.x == 1f && p1.y == 1f
        }

        fun normalizePoints(rawPoints: List<CurvePoint>): List<CurvePoint> {
            val cleaned = rawPoints
                .filter { it.x.isFinite() && it.y.isFinite() }
                .map { it.validated() }
                .sortedBy { it.x }

            if (cleaned.isEmpty()) return IdentityPoints
            if (cleaned.size == 1) {
                val p = cleaned[0]
                return when {
                    p.x <= MIN_POINT_SPACING -> listOf(p, CurvePoint(1f, 1f))
                    p.x >= 1f - MIN_POINT_SPACING -> listOf(CurvePoint(0f, 0f), p)
                    else -> listOf(CurvePoint(0f, 0f), p, CurvePoint(1f, 1f))
                }
            }

            // Enforce strictly increasing x >= MIN_POINT_SPACING, capping at MAX_POINTS_PER_CHANNEL
            val spaced = ArrayList<CurvePoint>(cleaned.size.coerceAtMost(MAX_POINTS_PER_CHANNEL))
            spaced += cleaned.first()
            for (i in 1 until cleaned.lastIndex) {
                val pt = cleaned[i]
                val maxAllowedForLast = (cleaned.last().x - MIN_POINT_SPACING)
                if (pt.x - spaced.last().x >= MIN_POINT_SPACING &&
                    pt.x <= maxAllowedForLast &&
                    spaced.size < MAX_POINTS_PER_CHANNEL - 1
                ) {
                    spaced += pt
                }
            }
            val last = cleaned.last()
            if (last.x - spaced.last().x >= MIN_POINT_SPACING) {
                spaced += last
            } else if (spaced.size >= 2) {
                spaced[spaced.lastIndex] = last
            } else {
                val fixedFirstX = (last.x - MIN_POINT_SPACING).coerceAtLeast(0f)
                val fixedLastX = (fixedFirstX + MIN_POINT_SPACING).coerceAtMost(1f)
                spaced[0] = spaced[0].copy(x = fixedFirstX).validated()
                spaced += last.copy(x = fixedLastX).validated()
            }

            return if (spaced.size < 2) IdentityPoints else spaced
        }
    }
}
