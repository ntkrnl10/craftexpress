package com.craftexpress.app.ui.editor

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import com.craftexpress.app.editing.watermark.WatermarkAdjustments
import com.craftexpress.app.editing.watermark.WatermarkColorPreset
import com.craftexpress.app.editing.watermark.WatermarkLayoutMath
import com.craftexpress.app.editing.watermark.WatermarkMode
import com.craftexpress.app.editing.watermark.WatermarkTextStyle
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Zero-cost Compose Canvas + `graphicsLayer` watermark overlay drawn inside photo bounds.
 * Adjusting sliders (`sizePercent`, `opacityPercent`, `marginPercent`) updates purely in UI
 * without re-running the CPU or GPU pixel pipeline.
 */
@Composable
fun WatermarkOverlay(
    watermark: WatermarkAdjustments,
    logoBitmap: Bitmap?,
    modifier: Modifier = Modifier,
) {
    val valid = watermark.validated()
    if (!valid.hasActiveWatermark) return

    val opacity = (valid.opacityPercent / 100f).coerceIn(0f, 1f)
    val logoImage = remember(logoBitmap) {
        logoBitmap?.takeIf { !it.isRecycled }?.asImageBitmap()
    }
    val textMeasurer = rememberTextMeasurer()
    val accentColor = MaterialTheme.colorScheme.primary
    val textColor = when (valid.colorPreset) {
        WatermarkColorPreset.WHITE -> Color.White
        WatermarkColorPreset.BLACK -> Color(0xFF141416)
        WatermarkColorPreset.ACCENT -> accentColor
    }
    val shadowColor = if (valid.colorPreset == WatermarkColorPreset.BLACK) {
        Color.White.copy(alpha = 0.45f)
    } else {
        Color.Black.copy(alpha = 0.45f)
    }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .graphicsLayer {
                alpha = opacity
            },
        contentAlignment = Alignment.TopStart,
    ) {
        val density = LocalDensity.current
        val containerW = constraints.maxWidth.toFloat().coerceAtLeast(1f)
        val containerH = constraints.maxHeight.toFloat().coerceAtLeast(1f)
        val shortEdge = min(containerW, containerH)

        when (valid.mode) {
            WatermarkMode.NONE -> Unit
            WatermarkMode.TEXT -> {
                val cleanText = valid.text.trim()
                if (cleanText.isNotEmpty()) {
                    val fontSizeSp = with(density) {
                        (shortEdge * (valid.sizePercent / 100f) * 0.28f)
                            .coerceIn(7f, containerW * 0.25f)
                            .toSp()
                    }
                    val style = TextStyle(
                        color = textColor,
                        fontSize = fontSizeSp,
                        fontWeight = when (valid.textStyle) {
                            WatermarkTextStyle.BOLD, WatermarkTextStyle.MONOSPACE -> FontWeight.Bold
                            else -> FontWeight.Normal
                        },
                        fontStyle = if (valid.textStyle == WatermarkTextStyle.ITALIC) FontStyle.Italic else FontStyle.Normal,
                        fontFamily = if (valid.textStyle == WatermarkTextStyle.MONOSPACE) FontFamily.Monospace else FontFamily.SansSerif,
                        shadow = Shadow(
                            color = shadowColor,
                            offset = Offset(0f, 2f),
                            blurRadius = 4f,
                        ),
                    )
                    val maxTextW = (containerW * (1f - 2f * (valid.marginPercent / 100f)))
                        .roundToInt()
                        .coerceAtLeast(16)
                    val measured = textMeasurer.measure(
                        text = cleanText,
                        style = style,
                        maxLines = 1,
                        constraints = androidx.compose.ui.unit.Constraints(maxWidth = maxTextW),
                    )
                    val box = WatermarkLayoutMath.computeAnchorRect(
                        containerW = containerW,
                        containerH = containerH,
                        contentW = measured.size.width.toFloat().coerceAtLeast(1f),
                        contentH = measured.size.height.toFloat().coerceAtLeast(1f),
                        anchor = valid.anchor,
                        marginPercent = valid.marginPercent,
                    )
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        drawText(
                            textLayoutResult = measured,
                            topLeft = Offset(box.left, box.top),
                        )
                    }
                }
            }
            WatermarkMode.LOGO -> {
                if (logoImage != null) {
                    val logoRatio = logoImage.width.toFloat().coerceAtLeast(1f) /
                        logoImage.height.toFloat().coerceAtLeast(1f)
                    val targetW = (shortEdge * (valid.sizePercent / 100f)).coerceIn(8f, containerW * 0.85f)
                    val targetH = (targetW / logoRatio).coerceIn(8f, containerH * 0.85f)
                    val finalW = targetH * logoRatio
                    val box = WatermarkLayoutMath.computeAnchorRect(
                        containerW = containerW,
                        containerH = containerH,
                        contentW = finalW,
                        contentH = targetH,
                        anchor = valid.anchor,
                        marginPercent = valid.marginPercent,
                    )
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        drawImage(
                            image = logoImage,
                            dstOffset = IntOffset(box.left.roundToInt(), box.top.roundToInt()),
                            dstSize = IntSize(box.width.roundToInt().coerceAtLeast(1), box.height.roundToInt().coerceAtLeast(1)),
                        )
                    }
                }
            }
        }
    }
}
