package com.craftexpress.app.ui.editor

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.craftexpress.app.R
import com.craftexpress.app.editing.curve.CurvePoint
import com.craftexpress.app.editing.curve.ToneCurveAdjustments
import com.craftexpress.app.editing.curve.ToneCurveChannel
import com.craftexpress.app.editing.curve.ToneCurveMath
import kotlin.math.hypot

/**
 * Interactive darkroom tone-curve editor supporting Master RGB and individual R, G, B channels
 * via Fritsch–Carlson monotone cubic splines.
 */
@Composable
fun ToneCurvePanel(
    toneCurves: ToneCurveAdjustments,
    selectedChannel: ToneCurveChannel,
    onSelectChannel: (ToneCurveChannel) -> Unit,
    onBeginCurveGesture: () -> Unit,
    onPreviewToneCurves: (ToneCurveAdjustments) -> Unit,
    onCommitCurveGesture: () -> Unit,
    onAddCurvePoint: (Float, Float) -> Int,
    onRemoveCurvePoint: (Int) -> Unit,
    onResetChannel: () -> Unit,
    onResetAllCurves: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val validCurves = toneCurves.validated()
    val activePoints = validCurves[selectedChannel]
    var selectedPointIndex by remember(selectedChannel) { mutableIntStateOf(0) }
    val clampedSelectedIdx = selectedPointIndex.coerceIn(0, activePoints.lastIndex)
    val canDeleteSelected = clampedSelectedIdx in 1 until activePoints.lastIndex

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        // Channel chips + Remove / Reset controls
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                ToneCurveChannel.entries.forEach { channel ->
                    val selected = channel == selectedChannel
                    val modified = !validCurves.isChannelIdentity(channel)
                    CurveChannelChip(
                        channel = channel,
                        selected = selected,
                        modified = modified,
                        onClick = { onSelectChannel(channel) },
                    )
                }
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                if (canDeleteSelected) {
                    TextButton(
                        onClick = {
                            onRemoveCurvePoint(clampedSelectedIdx)
                            selectedPointIndex = (clampedSelectedIdx - 1).coerceAtLeast(0)
                        },
                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp),
                    ) {
                        Text(
                            text = stringResource(id = R.string.editor_curve_remove_point),
                            style = MaterialTheme.typography.labelMedium,
                        )
                    }
                }
                TextButton(
                    onClick = {
                        onResetChannel()
                        selectedPointIndex = 0
                    },
                    enabled = !validCurves.isChannelIdentity(selectedChannel),
                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp),
                ) {
                    Text(
                        text = stringResource(id = R.string.editor_curve_reset_channel),
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
                if (!validCurves.isIdentity && validCurves.isChannelIdentity(selectedChannel)) {
                    TextButton(
                        onClick = {
                            onResetAllCurves()
                            selectedPointIndex = 0
                        },
                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp),
                    ) {
                        Text(
                            text = stringResource(id = R.string.editor_curve_reset_all),
                            style = MaterialTheme.typography.labelMedium,
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(6.dp))

        // Spline Canvas
        ToneCurveCanvas(
            curves = validCurves,
            selectedChannel = selectedChannel,
            selectedPointIndex = clampedSelectedIdx,
            onSelectPointIndex = { selectedPointIndex = it },
            onBeginGesture = onBeginCurveGesture,
            onPreviewCurves = onPreviewToneCurves,
            onCommitGesture = onCommitCurveGesture,
            onAddPoint = onAddCurvePoint,
            onRemovePoint = onRemoveCurvePoint,
            modifier = Modifier
                .fillMaxWidth()
                .height(152.dp),
        )
    }
}

@Composable
private fun ToneCurveCanvas(
    curves: ToneCurveAdjustments,
    selectedChannel: ToneCurveChannel,
    selectedPointIndex: Int,
    onSelectPointIndex: (Int) -> Unit,
    onBeginGesture: () -> Unit,
    onPreviewCurves: (ToneCurveAdjustments) -> Unit,
    onCommitGesture: () -> Unit,
    onAddPoint: (Float, Float) -> Int,
    onRemovePoint: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val hitRadiusPx = with(density) { 26.dp.toPx() }
    val canvasPadPx = with(density) { 10.dp.toPx() }
    val latestCurves by rememberUpdatedState(curves)
    val latestChannel by rememberUpdatedState(selectedChannel)

    val gridColor = MaterialTheme.colorScheme.outlineVariant
    val diagColor = Color.White.copy(alpha = 0.16f)
    val surfaceColor = MaterialTheme.colorScheme.background
    val borderColor = MaterialTheme.colorScheme.outlineVariant

    Box(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(surfaceColor)
            .border(1.dp, borderColor, RoundedCornerShape(8.dp)),
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(selectedChannel) {
                    var dragIndex = -1

                    detectDragGestures(
                        onDragStart = { startOffset ->
                            val plotW = (size.width - canvasPadPx * 2f).coerceAtLeast(1f)
                            val plotH = (size.height - canvasPadPx * 2f).coerceAtLeast(1f)
                            val points = latestCurves[latestChannel]
                            val hit = findHitPointIndex(
                                touch = startOffset,
                                points = points,
                                padPx = canvasPadPx,
                                plotW = plotW,
                                plotH = plotH,
                                maxRadiusPx = hitRadiusPx,
                            )
                            dragIndex = hit
                            if (hit >= 0) {
                                onSelectPointIndex(hit)
                                onBeginGesture()
                            }
                        },
                        onDrag = { change, _ ->
                            if (dragIndex < 0) return@detectDragGestures
                            change.consume()
                            val plotW = (size.width - canvasPadPx * 2f).coerceAtLeast(1f)
                            val plotH = (size.height - canvasPadPx * 2f).coerceAtLeast(1f)
                            val nx = ((change.position.x - canvasPadPx) / plotW).coerceIn(0f, 1f)
                            val ny = (1f - (change.position.y - canvasPadPx) / plotH).coerceIn(0f, 1f)
                            onPreviewCurves(latestCurves.movePoint(latestChannel, dragIndex, nx, ny))
                        },
                        onDragEnd = {
                            if (dragIndex >= 0) {
                                dragIndex = -1
                                onCommitGesture()
                            }
                        },
                        onDragCancel = {
                            if (dragIndex >= 0) {
                                dragIndex = -1
                                onCommitGesture()
                            }
                        },
                    )
                }
                .pointerInput(selectedChannel) {
                    detectTapGestures(
                        onTap = { tapOffset ->
                            val plotW = (size.width - canvasPadPx * 2f).coerceAtLeast(1f)
                            val plotH = (size.height - canvasPadPx * 2f).coerceAtLeast(1f)
                            val points = latestCurves[latestChannel]
                            val hit = findHitPointIndex(
                                touch = tapOffset,
                                points = points,
                                padPx = canvasPadPx,
                                plotW = plotW,
                                plotH = plotH,
                                maxRadiusPx = hitRadiusPx,
                            )
                            if (hit >= 0) {
                                onSelectPointIndex(hit)
                            } else {
                                val nx = ((tapOffset.x - canvasPadPx) / plotW).coerceIn(0f, 1f)
                                val ny = (1f - (tapOffset.y - canvasPadPx) / plotH).coerceIn(0f, 1f)
                                val insertedIdx = onAddPoint(nx, ny)
                                onSelectPointIndex(insertedIdx)
                            }
                        },
                        onDoubleTap = { tapOffset ->
                            val plotW = (size.width - canvasPadPx * 2f).coerceAtLeast(1f)
                            val plotH = (size.height - canvasPadPx * 2f).coerceAtLeast(1f)
                            val points = latestCurves[latestChannel]
                            val hit = findHitPointIndex(
                                touch = tapOffset,
                                points = points,
                                padPx = canvasPadPx,
                                plotW = plotW,
                                plotH = plotH,
                                maxRadiusPx = hitRadiusPx,
                            )
                            if (hit >= 0) {
                                onRemovePoint(hit)
                                onSelectPointIndex((hit - 1).coerceAtLeast(0))
                            }
                        },
                    )
                },
        ) {
            val plotW = (size.width - canvasPadPx * 2f).coerceAtLeast(1f)
            val plotH = (size.height - canvasPadPx * 2f).coerceAtLeast(1f)
            fun toScreen(x: Float, y: Float): Offset = Offset(
                x = canvasPadPx + x * plotW,
                y = canvasPadPx + (1f - y) * plotH,
            )

            // 4x4 grid lines
            val gridStroke = 1.dp.toPx()
            for (step in 1..3) {
                val frac = step * 0.25f
                drawLine(
                    color = gridColor.copy(alpha = 0.45f),
                    start = toScreen(frac, 0f),
                    end = toScreen(frac, 1f),
                    strokeWidth = gridStroke,
                )
                drawLine(
                    color = gridColor.copy(alpha = 0.45f),
                    start = toScreen(0f, frac),
                    end = toScreen(1f, frac),
                    strokeWidth = gridStroke,
                )
            }

            // Diagonal identity line
            drawLine(
                color = diagColor,
                start = toScreen(0f, 0f),
                end = toScreen(1f, 1f),
                strokeWidth = 1.dp.toPx(),
            )

            // Secondary modified curves subtly in background
            for (other in ToneCurveChannel.entries) {
                if (other == selectedChannel || curves.isChannelIdentity(other)) continue
                val compiled = ToneCurveMath.compileChannel(curves[other])
                val path = buildSplinePath(compiled, plotW, plotH, canvasPadPx)
                drawPath(
                    path = path,
                    color = curveChannelColor(other).copy(alpha = 0.30f),
                    style = Stroke(width = 1.25.dp.toPx()),
                )
            }

            // Active spline
            val activeCompiled = ToneCurveMath.compileChannel(curves[selectedChannel])
            val activeColor = curveChannelColor(selectedChannel)
            val activePath = buildSplinePath(activeCompiled, plotW, plotH, canvasPadPx)
            drawPath(
                path = activePath,
                color = activeColor,
                style = Stroke(width = 2.dp.toPx()),
            )

            // Control points
            val activePoints = curves[selectedChannel]
            val dotRadius = 4.5.dp.toPx()
            val ringRadius = 8.5.dp.toPx()
            activePoints.forEachIndexed { index, pt ->
                val center = toScreen(pt.x, pt.y)
                drawCircle(
                    color = surfaceColor,
                    radius = dotRadius + 1.dp.toPx(),
                    center = center,
                )
                drawCircle(
                    color = activeColor,
                    radius = dotRadius,
                    center = center,
                )
                if (index == selectedPointIndex) {
                    drawCircle(
                        color = activeColor,
                        radius = ringRadius,
                        center = center,
                        style = Stroke(width = 1.5.dp.toPx()),
                    )
                }
            }
        }
    }
}

private fun buildSplinePath(
    compiled: ToneCurveMath.CompiledChannelCurve,
    plotW: Float,
    plotH: Float,
    padPx: Float,
): Path {
    val samples = 128
    val path = Path()
    for (i in 0..samples) {
        val x = i / samples.toFloat()
        val y = ToneCurveMath.evaluate(compiled, x)
        val sx = padPx + x * plotW
        val sy = padPx + (1f - y) * plotH
        if (i == 0) path.moveTo(sx, sy) else path.lineTo(sx, sy)
    }
    return path
}

private fun findHitPointIndex(
    touch: Offset,
    points: List<CurvePoint>,
    padPx: Float,
    plotW: Float,
    plotH: Float,
    maxRadiusPx: Float,
): Int {
    var bestIdx = -1
    var bestDist = Float.MAX_VALUE
    for (i in points.indices) {
        val px = padPx + points[i].x * plotW
        val py = padPx + (1f - points[i].y) * plotH
        val dist = hypot(touch.x - px, touch.y - py)
        if (dist <= maxRadiusPx && dist < bestDist) {
            bestDist = dist
            bestIdx = i
        }
    }
    return bestIdx
}

@Composable
private fun CurveChannelChip(
    channel: ToneCurveChannel,
    selected: Boolean,
    modified: Boolean,
    onClick: () -> Unit,
) {
    val labelRes = when (channel) {
        ToneCurveChannel.RGB -> R.string.editor_curve_channel_rgb
        ToneCurveChannel.RED -> R.string.editor_curve_channel_red
        ToneCurveChannel.GREEN -> R.string.editor_curve_channel_green
        ToneCurveChannel.BLUE -> R.string.editor_curve_channel_blue
    }
    val accent = curveChannelColor(channel)
    val bg = if (selected) {
        MaterialTheme.colorScheme.surfaceContainerHigh
    } else {
        Color.Transparent
    }
    val fg = if (selected) {
        MaterialTheme.colorScheme.onSurface
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }

    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(bg)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(6.dp)
                .clip(CircleShape)
                .background(accent),
        )
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text = stringResource(id = labelRes),
            style = MaterialTheme.typography.labelMedium,
            color = fg,
        )
        if (modified) {
            Spacer(modifier = Modifier.width(4.dp))
            Box(
                modifier = Modifier
                    .size(4.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primary),
            )
        }
    }
}

private fun curveChannelColor(channel: ToneCurveChannel): Color = when (channel) {
    ToneCurveChannel.RGB -> Color(0xFFEDEDED)
    ToneCurveChannel.RED -> Color(0xFFE06B6B)
    ToneCurveChannel.GREEN -> Color(0xFF6BC482)
    ToneCurveChannel.BLUE -> Color(0xFF6BA5E7)
}
