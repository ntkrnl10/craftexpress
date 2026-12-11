package com.craftexpress.app.ui.editor

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.unit.dp
import com.craftexpress.app.editing.retouch.NormalizedPoint
import com.craftexpress.app.editing.retouch.RetouchAdjustments
import com.craftexpress.app.editing.retouch.RetouchTool
import kotlin.math.hypot
import kotlin.math.min

/**
 * Interactive source-normalized retouch overlay rendered inside [CroppedImagePreview]'s uncropped
 * coordinate box so Compose's hardware `graphicsLayer` aligns retouch pins & touch coordinates
 * accurately with rotated, flipped, straightened, or cropped photographs.
 *
 * Single-finger taps/drags are handled here while multi-finger pinch/pan events cancel any active
 * retouch gesture cleanly and let the parent zoom container consume them.
 */
@Composable
fun RetouchOverlay(
    retouch: RetouchAdjustments,
    selectedTool: RetouchTool,
    smoothRadius: Float,
    showPins: Boolean,
    onAddHealSpot: (NormalizedPoint) -> Unit,
    onBeginRetouchGesture: () -> Unit,
    onPreviewMoveHealPin: (spotId: String, isSource: Boolean, point: NormalizedPoint) -> Unit,
    onCommitRetouchGesture: () -> Unit,
    onAddRedEyeSpot: (NormalizedPoint) -> Unit,
    onAddSmoothStroke: (List<NormalizedPoint>) -> Unit,
    modifier: Modifier = Modifier,
    onStrokeActiveChanged: (Boolean) -> Unit = {},
    content: @Composable () -> Unit,
) {
    val activeToolState by rememberUpdatedState(selectedTool)
    val retouchState by rememberUpdatedState(retouch)
    val touchSlop = LocalViewConfiguration.current.touchSlop
    val activeStrokePoints = remember { mutableStateListOf<NormalizedPoint>() }
    var isDrawingSmooth by remember { mutableStateOf(false) }

    Box(modifier = modifier) {
        content()

        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(Unit) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val w = size.width.toFloat().coerceAtLeast(1f)
                        val h = size.height.toFloat().coerceAtLeast(1f)
                        val tool = activeToolState

                        val downNormalized = NormalizedPoint(
                            x = down.position.x / w,
                            y = down.position.y / h,
                        ).validated()

                        var draggedPinSpotId: String? = null
                        var draggedPinIsSource = false
                        var movedBeyondSlop = false

                        if (tool == RetouchTool.HEAL) {
                            val hitPx = 28.dp.toPx()
                            for (spot in retouchState.healSpots.asReversed()) {
                                val srcOffset = Offset(spot.source.x * w, spot.source.y * h)
                                if ((down.position - srcOffset).getDistance() <= hitPx) {
                                    draggedPinSpotId = spot.id
                                    draggedPinIsSource = true
                                    break
                                }
                                val tgtOffset = Offset(spot.target.x * w, spot.target.y * h)
                                if ((down.position - tgtOffset).getDistance() <= hitPx) {
                                    draggedPinSpotId = spot.id
                                    draggedPinIsSource = false
                                    break
                                }
                            }
                            if (draggedPinSpotId != null) {
                                onBeginRetouchGesture()
                            }
                        } else if (tool == RetouchTool.SMOOTH) {
                            activeStrokePoints.clear()
                            activeStrokePoints.add(downNormalized)
                            isDrawingSmooth = true
                        }

                        var cancelledByMultiTouch = false
                        var notifiedStrokeActive = false
                        while (true) {
                            val event = awaitPointerEvent()
                            val activeCount = event.changes.count { it.pressed }
                            if ((activeCount >= 2 && !notifiedStrokeActive) || event.changes.any { it.isConsumed }) {
                                cancelledByMultiTouch = true
                                break
                            }
                            val change = event.changes.firstOrNull { it.id == down.id }
                                ?: event.changes.firstOrNull()
                                ?: break
                            if (!change.pressed) {
                                change.consume()
                                break
                            }
                            if ((change.position - down.position).getDistance() > touchSlop) {
                                movedBeyondSlop = true
                                if (!notifiedStrokeActive && (draggedPinSpotId != null || tool == RetouchTool.SMOOTH)) {
                                    notifiedStrokeActive = true
                                    onStrokeActiveChanged(true)
                                }
                            }
                            val currentNorm = NormalizedPoint(
                                x = change.position.x / w,
                                y = change.position.y / h,
                            ).validated()

                            if (draggedPinSpotId != null) {
                                change.consume()
                                onPreviewMoveHealPin(draggedPinSpotId, draggedPinIsSource, currentNorm)
                            } else if (tool == RetouchTool.SMOOTH) {
                                change.consume()
                                val last = activeStrokePoints.lastOrNull()
                                if (last == null ||
                                    hypot(currentNorm.x - last.x, currentNorm.y - last.y) >= 0.002f
                                ) {
                                    activeStrokePoints.add(currentNorm)
                                }
                            }
                        }

                        if (notifiedStrokeActive) {
                            onStrokeActiveChanged(false)
                        }

                        if (cancelledByMultiTouch) {
                            if (draggedPinSpotId != null) {
                                onCommitRetouchGesture()
                            }
                            activeStrokePoints.clear()
                            isDrawingSmooth = false
                            return@awaitEachGesture
                        }

                        when (tool) {
                            RetouchTool.HEAL -> {
                                if (draggedPinSpotId != null) {
                                    onCommitRetouchGesture()
                                } else if (!movedBeyondSlop) {
                                    onAddHealSpot(downNormalized)
                                }
                            }
                            RetouchTool.RED_EYE -> {
                                if (!movedBeyondSlop) {
                                    onAddRedEyeSpot(downNormalized)
                                }
                            }
                            RetouchTool.SMOOTH -> {
                                val finished = activeStrokePoints.toList()
                                activeStrokePoints.clear()
                                isDrawingSmooth = false
                                if (finished.isNotEmpty()) {
                                    onAddSmoothStroke(finished)
                                }
                            }
                        }
                    }
                },
        ) {
            val w = size.width
            val h = size.height
            val minDim = min(w, h)
            val dashEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx()), 0f)

            if (showPins) {
                for (spot in retouch.healSpots) {
                    val tCenter = Offset(spot.target.x * w, spot.target.y * h)
                    val sCenter = Offset(spot.source.x * w, spot.source.y * h)
                    val radiusPx = (spot.radius * minDim).coerceAtLeast(6.dp.toPx())

                    drawLine(
                        color = Color.White.copy(alpha = 0.85f),
                        start = tCenter,
                        end = sCenter,
                        strokeWidth = 1.25.dp.toPx(),
                        pathEffect = dashEffect,
                    )
                    drawCircle(
                        color = Color(0xFF4DD0E1),
                        radius = radiusPx,
                        center = sCenter,
                        style = Stroke(width = 1.5.dp.toPx(), pathEffect = dashEffect),
                    )
                    drawCircle(
                        color = Color(0xFF4DD0E1),
                        radius = 4.dp.toPx(),
                        center = sCenter,
                    )
                    drawCircle(
                        color = Color.White.copy(alpha = 0.92f),
                        radius = radiusPx,
                        center = tCenter,
                        style = Stroke(width = 1.75.dp.toPx()),
                    )
                }

                for (spot in retouch.redEyeSpots) {
                    val center = Offset(spot.center.x * w, spot.center.y * h)
                    val radiusPx = (spot.radius * minDim).coerceAtLeast(5.dp.toPx())
                    drawCircle(
                        color = Color(0xFFFF8A65),
                        radius = radiusPx,
                        center = center,
                        style = Stroke(width = 1.75.dp.toPx()),
                    )
                    drawCircle(
                        color = Color.White.copy(alpha = 0.85f),
                        radius = 2.5.dp.toPx(),
                        center = center,
                    )
                }

                for (stroke in retouch.smoothStrokes) {
                    if (stroke.points.isEmpty()) continue
                    if (stroke.points.size == 1) {
                        val pt = stroke.points.first()
                        drawCircle(
                            color = Color.White.copy(alpha = 0.24f),
                            radius = (stroke.radius * minDim).coerceAtLeast(6.dp.toPx()),
                            center = Offset(pt.x * w, pt.y * h),
                            style = Stroke(width = 1.dp.toPx()),
                        )
                    } else {
                        val path = Path().apply {
                            val p0 = stroke.points.first()
                            moveTo(p0.x * w, p0.y * h)
                            for (i in 1 until stroke.points.size) {
                                val p = stroke.points[i]
                                lineTo(p.x * w, p.y * h)
                            }
                        }
                        drawPath(
                            path = path,
                            color = Color.White.copy(alpha = 0.25f),
                            style = Stroke(
                                width = 2.dp.toPx(),
                                cap = StrokeCap.Round,
                                join = StrokeJoin.Round,
                            ),
                        )
                    }
                }
            }

            if (isDrawingSmooth && activeStrokePoints.isNotEmpty()) {
                val strokeWidthPx = (smoothRadius * minDim * 2f).coerceAtLeast(10.dp.toPx())
                if (activeStrokePoints.size == 1) {
                    val pt = activeStrokePoints.first()
                    drawCircle(
                        color = Color(0x664DD0E1),
                        radius = strokeWidthPx * 0.5f,
                        center = Offset(pt.x * w, pt.y * h),
                    )
                } else {
                    val activePath = Path().apply {
                        val p0 = activeStrokePoints.first()
                        moveTo(p0.x * w, p0.y * h)
                        for (i in 1 until activeStrokePoints.size) {
                            val p = activeStrokePoints[i]
                            lineTo(p.x * w, p.y * h)
                        }
                    }
                    drawPath(
                        path = activePath,
                        color = Color(0x554DD0E1),
                        style = Stroke(
                            width = strokeWidthPx,
                            cap = StrokeCap.Round,
                            join = StrokeJoin.Round,
                        ),
                    )
                }
            }
        }
    }
}
