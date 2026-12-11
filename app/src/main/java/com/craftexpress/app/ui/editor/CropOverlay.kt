package com.craftexpress.app.ui.editor

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.craftexpress.app.editing.geometry.CropRect
import com.craftexpress.app.editing.geometry.GeometryAdjustments
import com.craftexpress.app.editing.geometry.GeometryMath
import com.craftexpress.app.editing.geometry.GeometryMath.CropHandle
import kotlin.math.hypot
import kotlin.math.min

/**
 * Interactive Lightroom-style crop overlay displaying the straightened image canvas,
 * dimmed outer mask, crisp corner/edge handles, and rule-of-thirds guides during gestures.
 */
@Composable
fun CropOverlay(
    sourceWidth: Int,
    sourceHeight: Int,
    geometry: GeometryAdjustments,
    isScrubbingStraighten: Boolean,
    onBeginGesture: () -> Unit,
    onPreviewCropRect: (CropRect) -> Unit,
    onCommitGesture: () -> Unit,
    modifier: Modifier = Modifier,
    imageContent: @Composable (Modifier) -> Unit,
) {
    if (sourceWidth <= 0 || sourceHeight <= 0) return

    val valid = geometry.validated()
    val quarterTurns = valid.normalizedQuarterTurns
    val (baseW, baseH) = GeometryMath.baseDimensions(sourceWidth, sourceHeight, quarterTurns)
    val crop = GeometryMath.constrainCropToRotatedBounds(
        crop = valid.cropRect,
        baseWidth = baseW,
        baseHeight = baseH,
        straightenDegrees = valid.straightenDegrees,
    )
    val lockedAspectRatio = valid.aspectRatioPreset.resolveAspectRatio(
        baseWidth = baseW,
        baseHeight = baseH,
        inverted = valid.aspectRatioInverted,
    )

    val sourceFlipX = if (quarterTurns % 2 == 1) valid.flipVertical else valid.flipHorizontal
    val sourceFlipY = if (quarterTurns % 2 == 1) valid.flipHorizontal else valid.flipVertical
    val scaleXSign = if (sourceFlipX) -1f else 1f
    val scaleYSign = if (sourceFlipY) -1f else 1f
    val totalRotationDegrees = valid.rotationDegrees.toFloat() + valid.straightenDegrees

    var activeHandle by remember { mutableStateOf<CropHandle?>(null) }
    val latestCrop by rememberUpdatedState(crop)
    val latestStraighten by rememberUpdatedState(valid.straightenDegrees)
    val latestAspect by rememberUpdatedState(lockedAspectRatio)

    BoxWithConstraints(
        modifier = modifier.clipToBounds(),
        contentAlignment = Alignment.Center,
    ) {
        val density = LocalDensity.current
        val maxW = constraints.maxWidth.toFloat().coerceAtLeast(1f)
        val maxH = constraints.maxHeight.toFloat().coerceAtLeast(1f)
        val handleInset = with(density) { 20.dp.toPx() }
        val cornerHitRadius = with(density) { 32.dp.toPx() }
        val edgeHitThreshold = with(density) { 24.dp.toPx() }

        val availW = (maxW - handleInset * 2f).coerceAtLeast(1f)
        val availH = (maxH - handleInset * 2f).coerceAtLeast(1f)
        val baseAspect = baseW.toFloat() / baseH.toFloat()
        val fitScale = min(availW / baseAspect, availH)
        val basePxW = (baseAspect * fitScale).coerceAtLeast(1f)
        val basePxH = fitScale.coerceAtLeast(1f)

        val baseLeft = (maxW - basePxW) * 0.5f
        val baseTop = (maxH - basePxH) * 0.5f

        val drawPxW = if (quarterTurns % 2 == 1) basePxH else basePxW
        val drawPxH = if (quarterTurns % 2 == 1) basePxW else basePxH
        val drawWDp = with(density) { drawPxW.toDp() }
        val drawHDp = with(density) { drawPxH.toDp() }

        val cropL = baseLeft + crop.left * basePxW
        val cropT = baseTop + crop.top * basePxH
        val cropR = baseLeft + crop.right * basePxW
        val cropB = baseTop + crop.bottom * basePxH

        Box(
            modifier = Modifier
                .requiredSize(drawWDp, drawHDp)
                .graphicsLayer {
                    scaleX = scaleXSign
                    scaleY = scaleYSign
                    rotationZ = totalRotationDegrees
                },
        ) {
            imageContent(Modifier.fillMaxSize())
        }

        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(baseW, baseH, baseLeft, baseTop, basePxW, basePxH) {
                    var startCrop = CropRect.Full
                    var totalDrag = Offset.Zero

                    detectDragGestures(
                        onDragStart = { startOffset ->
                            val cur = latestCrop
                            val curL = baseLeft + cur.left * basePxW
                            val curT = baseTop + cur.top * basePxH
                            val curR = baseLeft + cur.right * basePxW
                            val curB = baseTop + cur.bottom * basePxH

                            val hit = hitTestCropHandle(
                                touch = startOffset,
                                left = curL,
                                top = curT,
                                right = curR,
                                bottom = curB,
                                cornerRadius = cornerHitRadius,
                                edgeThreshold = edgeHitThreshold,
                            )
                            activeHandle = hit
                            if (hit != null) {
                                startCrop = cur
                                totalDrag = Offset.Zero
                                onBeginGesture()
                            }
                        },
                        onDrag = { change, dragAmount ->
                            val handle = activeHandle ?: return@detectDragGestures
                            change.consume()
                            totalDrag += dragAmount
                            val updated = GeometryMath.dragCropHandle(
                                initial = startCrop,
                                handle = handle,
                                deltaNormX = totalDrag.x / basePxW,
                                deltaNormY = totalDrag.y / basePxH,
                                baseWidth = baseW,
                                baseHeight = baseH,
                                straightenDegrees = latestStraighten,
                                lockedAspectRatio = latestAspect,
                            )
                            onPreviewCropRect(updated)
                        },
                        onDragEnd = {
                            if (activeHandle != null) {
                                activeHandle = null
                                onCommitGesture()
                            }
                        },
                        onDragCancel = {
                            if (activeHandle != null) {
                                activeHandle = null
                                onCommitGesture()
                            }
                        },
                    )
                },
        ) {
            val maskColor = Color.Black.copy(alpha = 0.64f)
            // Outer darkened crop mask (4 bands around crop window)
            drawRect(
                color = maskColor,
                topLeft = Offset.Zero,
                size = Size(size.width, cropT.coerceAtLeast(0f)),
            )
            drawRect(
                color = maskColor,
                topLeft = Offset(0f, cropB),
                size = Size(size.width, (size.height - cropB).coerceAtLeast(0f)),
            )
            val midH = (cropB - cropT).coerceAtLeast(0f)
            drawRect(
                color = maskColor,
                topLeft = Offset(0f, cropT),
                size = Size(cropL.coerceAtLeast(0f), midH),
            )
            drawRect(
                color = maskColor,
                topLeft = Offset(cropR, cropT),
                size = Size((size.width - cropR).coerceAtLeast(0f), midH),
            )

            val cropW = (cropR - cropL).coerceAtLeast(0f)
            val cropH = (cropB - cropT).coerceAtLeast(0f)

            // Rule-of-thirds grid while actively dragging or straightening
            if (activeHandle != null || isScrubbingStraighten) {
                val guideColor = Color.White.copy(alpha = 0.48f)
                val guideStroke = 1.dp.toPx()
                for (i in 1..2) {
                    val x = cropL + cropW * (i / 3f)
                    drawLine(
                        color = guideColor,
                        start = Offset(x, cropT),
                        end = Offset(x, cropB),
                        strokeWidth = guideStroke,
                    )
                    val y = cropT + cropH * (i / 3f)
                    drawLine(
                        color = guideColor,
                        start = Offset(cropL, y),
                        end = Offset(cropR, y),
                        strokeWidth = guideStroke,
                    )
                }
            }

            // Crisp border
            val borderStroke = 1.25.dp.toPx()
            drawRect(
                color = Color.White.copy(alpha = 0.9f),
                topLeft = Offset(cropL, cropT),
                size = Size(cropW, cropH),
                style = androidx.compose.ui.graphics.drawscope.Stroke(width = borderStroke),
            )

            // Corner L-brackets and edge midpoint bars
            val cornerLen = min(18.dp.toPx(), min(cropW, cropH) * 0.35f)
            val handleStroke = 2.75.dp.toPx()
            val handleColor = Color.White

            // Top-left corner
            drawLine(handleColor, Offset(cropL, cropT), Offset(cropL + cornerLen, cropT), handleStroke)
            drawLine(handleColor, Offset(cropL, cropT), Offset(cropL, cropT + cornerLen), handleStroke)
            // Top-right corner
            drawLine(handleColor, Offset(cropR - cornerLen, cropT), Offset(cropR, cropT), handleStroke)
            drawLine(handleColor, Offset(cropR, cropT), Offset(cropR, cropT + cornerLen), handleStroke)
            // Bottom-left corner
            drawLine(handleColor, Offset(cropL, cropB - cornerLen), Offset(cropL, cropB), handleStroke)
            drawLine(handleColor, Offset(cropL, cropB), Offset(cropL + cornerLen, cropB), handleStroke)
            // Bottom-right corner
            drawLine(handleColor, Offset(cropR - cornerLen, cropB), Offset(cropR, cropB), handleStroke)
            drawLine(handleColor, Offset(cropR, cropB - cornerLen), Offset(cropR, cropB), handleStroke)

            // Edge midpoint handles
            val barHalf = min(10.dp.toPx(), min(cropW, cropH) * 0.2f)
            val edgeStroke = 2.25.dp.toPx()
            val midX = (cropL + cropR) * 0.5f
            val midY = (cropT + cropB) * 0.5f
            drawLine(handleColor, Offset(midX - barHalf, cropT), Offset(midX + barHalf, cropT), edgeStroke)
            drawLine(handleColor, Offset(midX - barHalf, cropB), Offset(midX + barHalf, cropB), edgeStroke)
            drawLine(handleColor, Offset(cropL, midY - barHalf), Offset(cropL, midY + barHalf), edgeStroke)
            drawLine(handleColor, Offset(cropR, midY - barHalf), Offset(cropR, midY + barHalf), edgeStroke)
        }
    }
}

private fun hitTestCropHandle(
    touch: Offset,
    left: Float,
    top: Float,
    right: Float,
    bottom: Float,
    cornerRadius: Float,
    edgeThreshold: Float,
): CropHandle? {
    val corners = listOf(
        CropHandle.TOP_LEFT to Offset(left, top),
        CropHandle.TOP_RIGHT to Offset(right, top),
        CropHandle.BOTTOM_LEFT to Offset(left, bottom),
        CropHandle.BOTTOM_RIGHT to Offset(right, bottom),
    )
    var bestCorner: CropHandle? = null
    var bestCornerDist = Float.MAX_VALUE
    for ((handle, point) in corners) {
        val dist = hypot(touch.x - point.x, touch.y - point.y)
        if (dist <= cornerRadius && dist < bestCornerDist) {
            bestCornerDist = dist
            bestCorner = handle
        }
    }
    if (bestCorner != null) return bestCorner

    val withinXRange = touch.x in (left - edgeThreshold)..(right + edgeThreshold)
    val withinYRange = touch.y in (top - edgeThreshold)..(bottom + edgeThreshold)
    if (withinXRange && kotlin.math.abs(touch.y - top) <= edgeThreshold) return CropHandle.TOP
    if (withinXRange && kotlin.math.abs(touch.y - bottom) <= edgeThreshold) return CropHandle.BOTTOM
    if (withinYRange && kotlin.math.abs(touch.x - left) <= edgeThreshold) return CropHandle.LEFT
    if (withinYRange && kotlin.math.abs(touch.x - right) <= edgeThreshold) return CropHandle.RIGHT

    if (touch.x in left..right && touch.y in top..bottom) {
        return CropHandle.MOVE
    }
    return null
}
