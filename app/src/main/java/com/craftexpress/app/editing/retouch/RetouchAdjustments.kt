package com.craftexpress.app.editing.retouch

import androidx.compose.runtime.Immutable
import kotlin.math.hypot

/**
 * Active non-generative retouch tool in the CraftExpress darkroom.
 */
enum class RetouchTool {
    HEAL,
    RED_EYE,
    SMOOTH,
}

/**
 * Resolution-independent point in normalized `[0f, 1f] x [0f, 1f]` source-image coordinates.
 */
@Immutable
data class NormalizedPoint(
    val x: Float,
    val y: Float,
) {
    fun validated(): NormalizedPoint = NormalizedPoint(
        x = (if (x.isFinite()) x else 0.5f).coerceIn(0f, 1f),
        y = (if (y.isFinite()) y else 0.5f).coerceIn(0f, 1f),
    )

    companion object {
        val Center: NormalizedPoint = NormalizedPoint(0.5f, 0.5f)
    }
}

/**
 * Non-generative frequency-matched circular heal spot.
 *
 * [target] and [source] live in source-image `[0..1]` normalized space; [radius] is relative to
 * `min(imageWidth, imageHeight)`.
 */
@Immutable
data class BlemishHealSpot(
    val id: String,
    val target: NormalizedPoint,
    val source: NormalizedPoint,
    val radius: Float = DEFAULT_RADIUS,
    val feather: Float = DEFAULT_FEATHER,
    val opacity: Float = DEFAULT_OPACITY,
) {
    fun validated(): BlemishHealSpot = BlemishHealSpot(
        id = id.ifBlank { DEFAULT_ID },
        target = target.validated(),
        source = source.validated(),
        radius = (if (radius.isFinite()) radius else DEFAULT_RADIUS).coerceIn(MIN_RADIUS, MAX_RADIUS),
        feather = (if (feather.isFinite()) feather else DEFAULT_FEATHER).coerceIn(0f, 1f),
        opacity = (if (opacity.isFinite()) opacity else DEFAULT_OPACITY).coerceIn(0f, 1f),
    )

    companion object {
        const val DEFAULT_ID: String = "heal-spot"
        const val MIN_RADIUS: Float = 0.005f
        const val MAX_RADIUS: Float = 0.12f
        const val DEFAULT_RADIUS: Float = 0.025f
        const val DEFAULT_FEATHER: Float = 0.60f
        const val DEFAULT_OPACITY: Float = 1.0f
    }
}

/**
 * Non-generative catchlight-preserving red-eye pupil correction spot.
 */
@Immutable
data class RedEyeSpot(
    val id: String,
    val center: NormalizedPoint,
    val radius: Float = DEFAULT_RADIUS,
    val darken: Float = DEFAULT_DARKEN,
) {
    fun validated(): RedEyeSpot = RedEyeSpot(
        id = id.ifBlank { DEFAULT_ID },
        center = center.validated(),
        radius = (if (radius.isFinite()) radius else DEFAULT_RADIUS).coerceIn(MIN_RADIUS, MAX_RADIUS),
        darken = (if (darken.isFinite()) darken else DEFAULT_DARKEN).coerceIn(0f, 1f),
    )

    companion object {
        const val DEFAULT_ID: String = "redeye-spot"
        const val MIN_RADIUS: Float = 0.004f
        const val MAX_RADIUS: Float = 0.08f
        const val DEFAULT_RADIUS: Float = 0.018f
        const val DEFAULT_DARKEN: Float = 0.65f
    }
}

/**
 * Local edge-preserving skin-smoothing brush stroke in normalized source-image space.
 */
@Immutable
data class SkinSmoothStroke(
    val id: String,
    val points: List<NormalizedPoint>,
    val radius: Float = DEFAULT_RADIUS,
    val amount: Float = DEFAULT_AMOUNT,
    val feather: Float = DEFAULT_FEATHER,
) {
    fun validated(): SkinSmoothStroke {
        val validPoints = points.map { it.validated() }
        val simplified = simplifyPoints(validPoints)
        val nonEmptyPoints = simplified.ifEmpty { listOf(NormalizedPoint.Center) }
        return SkinSmoothStroke(
            id = id.ifBlank { DEFAULT_ID },
            points = nonEmptyPoints.take(MAX_POINTS_PER_STROKE),
            radius = (if (radius.isFinite()) radius else DEFAULT_RADIUS).coerceIn(MIN_RADIUS, MAX_RADIUS),
            amount = (if (amount.isFinite()) amount else DEFAULT_AMOUNT).coerceIn(0f, 1f),
            feather = (if (feather.isFinite()) feather else DEFAULT_FEATHER).coerceIn(0f, 1f),
        )
    }

    companion object {
        const val DEFAULT_ID: String = "smooth-stroke"
        const val MIN_RADIUS: Float = 0.008f
        const val MAX_RADIUS: Float = 0.14f
        const val DEFAULT_RADIUS: Float = 0.04f
        const val DEFAULT_AMOUNT: Float = 0.45f
        const val DEFAULT_FEATHER: Float = 0.70f
        const val DEFAULT_MIN_POINT_SPACING: Float = 0.003f
        const val MAX_POINTS_PER_STROKE: Int = 256

        /**
         * Drops redundant intermediate stroke samples closer than [minDistance] while always
         * preserving the first and last sample points.
         */
        fun simplifyPoints(
            points: List<NormalizedPoint>,
            minDistance: Float = DEFAULT_MIN_POINT_SPACING,
        ): List<NormalizedPoint> {
            if (points.size <= 2) return points
            val threshold = minDistance.coerceAtLeast(0f)
            val result = ArrayList<NormalizedPoint>(points.size)
            var lastKept = points.first()
            result.add(lastKept)
            for (index in 1 until points.lastIndex) {
                val candidate = points[index]
                if (hypot(candidate.x - lastKept.x, candidate.y - lastKept.y) >= threshold) {
                    result.add(candidate)
                    lastKept = candidate
                }
            }
            result.add(points.last())
            return result
        }
    }
}

/**
 * Container of all non-destructive retouch operations for an edit session.
 *
 * Coordinates are resolution-independent (`[0f, 1f]`) in the un-cropped source image domain so
 * live preview and full-resolution strip export produce matching edits.
 */
@Immutable
data class RetouchAdjustments(
    val healSpots: List<BlemishHealSpot> = emptyList(),
    val redEyeSpots: List<RedEyeSpot> = emptyList(),
    val smoothStrokes: List<SkinSmoothStroke> = emptyList(),
) {
    val isDefault: Boolean
        get() = healSpots.isEmpty() && redEyeSpots.isEmpty() && smoothStrokes.isEmpty()

    val totalItemCount: Int
        get() = healSpots.size + redEyeSpots.size + smoothStrokes.size

    fun validated(): RetouchAdjustments = RetouchAdjustments(
        healSpots = healSpots.take(MAX_HEAL_SPOTS).map { it.validated() },
        redEyeSpots = redEyeSpots.take(MAX_RED_EYE_SPOTS).map { it.validated() },
        smoothStrokes = smoothStrokes.take(MAX_SMOOTH_STROKES).map { it.validated() },
    )

    fun removeLastForTool(tool: RetouchTool): RetouchAdjustments = when (tool) {
        RetouchTool.HEAL -> if (healSpots.isEmpty()) this else copy(healSpots = healSpots.dropLast(1))
        RetouchTool.RED_EYE -> if (redEyeSpots.isEmpty()) this else copy(redEyeSpots = redEyeSpots.dropLast(1))
        RetouchTool.SMOOTH -> if (smoothStrokes.isEmpty()) this else copy(smoothStrokes = smoothStrokes.dropLast(1))
    }

    companion object {
        const val MAX_HEAL_SPOTS: Int = 128
        const val MAX_RED_EYE_SPOTS: Int = 32
        const val MAX_SMOOTH_STROKES: Int = 64

        val Default: RetouchAdjustments = RetouchAdjustments()
    }
}
