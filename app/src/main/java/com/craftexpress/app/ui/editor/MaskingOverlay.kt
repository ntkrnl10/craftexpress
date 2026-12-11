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
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.unit.dp
import com.craftexpress.app.editing.masking.MaskSourceMode
import com.craftexpress.app.editing.masking.MaskStrokeMode
import com.craftexpress.app.editing.masking.MaskingAdjustments
import com.craftexpress.app.editing.retouch.NormalizedPoint
import kotlin.math.hypot
import kotlin.math.min

/**
 * Interactive source-normalized masking overlay for [MaskSourceMode.OBJECT_TAP] (`+` / `-`
 * prompt pins) and brush painting / refinement strokes (`MANUAL_BRUSH` or stroke refinement).
 *
 * Single-finger taps/strokes are captured here while multi-finger pinch/pan events cancel any
 * partial stroke cleanly and pass through to the parent zoom container.
 */
@Composable
fun MaskingOverlay(
    masking: MaskingAdjustments,
    brushMode: MaskStrokeMode,
    brushRadius: Float,
    objectTapPositive: Boolean,
    onAddPromptPoint: (Float, Float) -> Unit,
    onCommitBrushStroke: (List<NormalizedPoint>) -> Unit,
    modifier: Modifier = Modifier,
    onStrokeActiveChanged: (Boolean) -> Unit = {},
    content: @Composable () -> Unit,
) {
    val maskingState by rememberUpdatedState(masking)
    val brushModeState by rememberUpdatedState(brushMode)
    val brushRadiusState by rememberUpdatedState(brushRadius)
    val touchSlop = LocalViewConfiguration.current.touchSlop
    val activeStrokePoints = remember { mutableStateListOf<NormalizedPoint>() }
    var isBrushing by remember { mutableStateOf(false) }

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
                        val mode = maskingState.sourceMode
                        val downNorm = NormalizedPoint(
                            x = down.position.x / w,
                            y = down.position.y / h,
                        ).validated()

                        val tapMode = mode == MaskSourceMode.OBJECT_TAP
                        var movedBeyondSlop = false
                        var cancelledByMultiTouch = false
                        var notifiedStrokeActive = false

                        if (!tapMode || mode == MaskSourceMode.MANUAL_BRUSH) {
                            activeStrokePoints.clear()
                            activeStrokePoints.add(downNorm)
                            isBrushing = true
                        }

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
                                if (tapMode && !isBrushing) {
                                    // Dragging in Object mode falls back cleanly to a refinement brush stroke.
                                    activeStrokePoints.clear()
                                    activeStrokePoints.add(downNorm)
                                    isBrushing = true
                                }
                                if (isBrushing && !notifiedStrokeActive) {
                                    notifiedStrokeActive = true
                                    onStrokeActiveChanged(true)
                                }
                            }
                            if (isBrushing) {
                                change.consume()
                                val currentNorm = NormalizedPoint(
                                    x = change.position.x / w,
                                    y = change.position.y / h,
                                ).validated()
                                val last = activeStrokePoints.lastOrNull()
                                if (last == null || hypot(currentNorm.x - last.x, currentNorm.y - last.y) >= 0.002f) {
                                    activeStrokePoints.add(currentNorm)
                                }
                            }
                        }

                        if (notifiedStrokeActive) {
                            onStrokeActiveChanged(false)
                        }

                        if (cancelledByMultiTouch) {
                            activeStrokePoints.clear()
                            isBrushing = false
                            return@awaitEachGesture
                        }

                        if (tapMode && !movedBeyondSlop) {
                            activeStrokePoints.clear()
                            isBrushing = false
                            onAddPromptPoint(downNorm.x, downNorm.y)
                        } else {
                            val finished = activeStrokePoints.toList()
                            activeStrokePoints.clear()
                            isBrushing = false
                            if (finished.isNotEmpty()) {
                                onCommitBrushStroke(finished)
                            }
                        }
                    }
                },
        ) {
            val w = size.width
            val h = size.height
            val minDim = min(w, h)

            // Draw active interactive tap prompt pins (`+` green, `-` coral-red)
            if (masking.sourceMode == MaskSourceMode.OBJECT_TAP) {
                for (pt in masking.promptPoints) {
                    val c = Offset(pt.x * w, pt.y * h)
                    val pinColor = if (pt.positive) Color(0xFF4CAF50) else Color(0xFFE53935)
                    val pinR = 9.dp.toPx()
                    drawCircle(
                        color = Color.White,
                        radius = pinR + 1.5.dp.toPx(),
                        center = c,
                    )
                    drawCircle(
                        color = pinColor,
                        radius = pinR,
                        center = c,
                    )
                    val arm = 4.dp.toPx()
                    drawLine(
                        color = Color.White,
                        start = Offset(c.x - arm, c.y),
                        end = Offset(c.x + arm, c.y),
                        strokeWidth = 2.dp.toPx(),
                        cap = StrokeCap.Round,
                    )
                    if (pt.positive) {
                        drawLine(
                            color = Color.White,
                            start = Offset(c.x, c.y - arm),
                            end = Offset(c.x, c.y + arm),
                            strokeWidth = 2.dp.toPx(),
                            cap = StrokeCap.Round,
                        )
                    }
                }
            }

            // Draw live active stroke preview
            if (isBrushing && activeStrokePoints.isNotEmpty()) {
                val strokeWidthPx = (brushRadiusState * minDim * 2f).coerceAtLeast(6.dp.toPx())
                val previewColor = if (brushModeState == MaskStrokeMode.ERASE) {
                    Color.White.copy(alpha = 0.72f)
                } else {
                    Color(0xFFE53935).copy(alpha = 0.55f)
                }
                if (activeStrokePoints.size == 1) {
                    val p = activeStrokePoints.first()
                    drawCircle(
                        color = previewColor,
                        radius = strokeWidthPx * 0.5f,
                        center = Offset(p.x * w, p.y * h),
                    )
                } else {
                    val path = Path().apply {
                        val first = activeStrokePoints.first()
                        moveTo(first.x * w, first.y * h)
                        for (i in 1 until activeStrokePoints.size) {
                            val pt = activeStrokePoints[i]
                            lineTo(pt.x * w, pt.y * h)
                        }
                    }
                    drawPath(
                        path = path,
                        color = previewColor,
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
