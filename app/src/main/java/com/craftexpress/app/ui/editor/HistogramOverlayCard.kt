package com.craftexpress.app.ui.editor

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.craftexpress.app.editing.pipeline.HistogramData

private val HistogramCardBg = Color(0xAA111112)
private val ShadowTriangleColor = Color(0xFF2979FF)
private val HighlightTriangleColor = Color(0xFFFF3B30)

/**
 * Floating translucent RGB + Luminance histogram card with interactive corner clipping toggles.
 * Draws all curves inside a single [Canvas] using remembered [Path] instances (zero GC per frame).
 */
@Composable
fun HistogramOverlayCard(
    histogramData: HistogramData?,
    showShadowClipping: Boolean,
    showHighlightClipping: Boolean,
    onToggleShadowClipping: () -> Unit,
    onToggleHighlightClipping: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val redPath = remember { Path() }
    val greenPath = remember { Path() }
    val bluePath = remember { Path() }
    val lumaPath = remember { Path() }

    Column(
        modifier = modifier
            .width(176.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(HistogramCardBg)
            .padding(horizontal = 8.dp, vertical = 6.dp)
            .testTag("editor_histogram_card"),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ClippingTriangleToggle(
                isHighlight = false,
                isActive = showShadowClipping,
                hasClipping = histogramData?.hasShadowClipping == true,
                label = "Shadow clipping",
                onClick = onToggleShadowClipping,
                modifier = Modifier.testTag("histogram_shadow_clip_toggle"),
            )
            Text(
                text = "RGB",
                color = Color.White.copy(alpha = 0.7f),
                fontSize = 9.sp,
                letterSpacing = 1.sp,
            )
            ClippingTriangleToggle(
                isHighlight = true,
                isActive = showHighlightClipping,
                hasClipping = histogramData?.hasHighlightClipping == true,
                label = "Highlight clipping",
                onClick = onToggleHighlightClipping,
                modifier = Modifier.testTag("histogram_highlight_clip_toggle"),
            )
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(54.dp)
                .padding(top = 2.dp),
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val w = size.width
                val h = size.height
                if (w <= 1f || h <= 1f) return@Canvas

                // Subtle quarter grid lines
                val gridColor = Color.White.copy(alpha = 0.12f)
                val gridStroke = 0.75.dp.toPx()
                for (i in 1..3) {
                    val x = w * (i / 4f)
                    drawLine(gridColor, Offset(x, 0f), Offset(x, h), strokeWidth = gridStroke)
                }

                val data = histogramData ?: return@Canvas
                buildFilledCurvePath(redPath, data.red, w, h)
                drawPath(redPath, color = Color(0x66FF453A), style = Fill)

                buildFilledCurvePath(greenPath, data.green, w, h)
                drawPath(greenPath, color = Color(0x6630D158), style = Fill)

                buildFilledCurvePath(bluePath, data.blue, w, h)
                drawPath(bluePath, color = Color(0x660A84FF), style = Fill)

                buildStrokeCurvePath(lumaPath, data.luma, w, h)
                drawPath(
                    lumaPath,
                    color = Color.White.copy(alpha = 0.88f),
                    style = Stroke(width = 1.25.dp.toPx()),
                )
            }
        }
    }
}

@Composable
private fun ClippingTriangleToggle(
    isHighlight: Boolean,
    isActive: Boolean,
    hasClipping: Boolean,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val activeColor = if (isHighlight) HighlightTriangleColor else ShadowTriangleColor
    val triPath = remember { Path() }
    Box(
        modifier = modifier
            .size(22.dp)
            .clip(RoundedCornerShape(6.dp))
            .background(
                if (isActive) activeColor.copy(alpha = 0.22f) else Color.Transparent,
            )
            .clickable(onClick = onClick)
            .semantics { contentDescription = label }
            .padding(4.dp),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            triPath.reset()
            val w = size.width
            val h = size.height
            triPath.moveTo(w * 0.5f, 0f)
            triPath.lineTo(w, h)
            triPath.lineTo(0f, h)
            triPath.close()

            when {
                isActive -> {
                    drawPath(triPath, color = activeColor, style = Fill)
                    drawPath(triPath, color = Color.White.copy(alpha = 0.9f), style = Stroke(width = 1.dp.toPx()))
                }
                hasClipping -> {
                    drawPath(triPath, color = activeColor, style = Fill)
                }
                else -> {
                    drawPath(
                        triPath,
                        color = Color.White.copy(alpha = 0.45f),
                        style = Stroke(width = 1.dp.toPx()),
                    )
                }
            }
        }
    }
}

private fun buildFilledCurvePath(
    path: Path,
    bins: FloatArray,
    width: Float,
    height: Float,
) {
    path.reset()
    path.moveTo(0f, height)
    if (bins.isEmpty()) {
        path.lineTo(width, height)
        path.close()
        return
    }
    val stepX = width / (bins.size - 1).coerceAtLeast(1)
    for (i in bins.indices) {
        val x = i * stepX
        val y = height - (bins[i].coerceIn(0f, 1f) * height)
        path.lineTo(x, y)
    }
    path.lineTo(width, height)
    path.close()
}

private fun buildStrokeCurvePath(
    path: Path,
    bins: FloatArray,
    width: Float,
    height: Float,
) {
    path.reset()
    if (bins.isEmpty()) return
    val stepX = width / (bins.size - 1).coerceAtLeast(1)
    path.moveTo(0f, height - (bins[0].coerceIn(0f, 1f) * height))
    for (i in 1 until bins.size) {
        val x = i * stepX
        val y = height - (bins[i].coerceIn(0f, 1f) * height)
        path.lineTo(x, y)
    }
}
