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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.craftexpress.app.R
import com.craftexpress.app.editing.grading.ColorGradingAdjustments
import com.craftexpress.app.editing.grading.ColorGradingZone
import com.craftexpress.app.editing.grading.ColorWheelAdjustment
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Interactive 3-way Color Grading panel (Shadows, Midtones, Highlights wheels + Blending & Balance).
 */
@Composable
fun ColorGradingPanel(
    grading: ColorGradingAdjustments,
    selectedZone: ColorGradingZone,
    onSelectZone: (ColorGradingZone) -> Unit,
    onPreviewWheel: (hue: Float, saturation: Float) -> Unit,
    onPreviewLuminance: (Float) -> Unit,
    onPreviewBlending: (Float) -> Unit,
    onPreviewBalance: (Float) -> Unit,
    onCommitGesture: () -> Unit,
    onResetZone: () -> Unit,
    onResetAllGrading: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val valid = grading.validated()
    val wheel = valid[selectedZone]

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp),
    ) {
        // Zone selector chips + Reset / Reset all
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                ColorGradingZone.entries.forEach { zone ->
                    GradingZoneChip(
                        zone = zone,
                        selected = zone == selectedZone,
                        modified = !valid[zone].isIdentity,
                        onClick = { onSelectZone(zone) },
                    )
                }
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(
                    onClick = onResetZone,
                    enabled = !wheel.isIdentity,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                ) {
                    Text(
                        text = stringResource(id = R.string.editor_grading_reset_zone),
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
                if (!valid.isIdentity && wheel.isIdentity) {
                    TextButton(
                        onClick = onResetAllGrading,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                    ) {
                        Text(
                            text = stringResource(id = R.string.editor_grading_reset_all),
                            style = MaterialTheme.typography.labelMedium,
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(6.dp))

        // Color wheel + active zone readouts and Luminance slider
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            GradingColorWheel(
                hue = wheel.hue,
                saturation = wheel.saturation,
                zoneKey = selectedZone.key,
                onPreviewWheel = onPreviewWheel,
                onCommitGesture = onCommitGesture,
                modifier = Modifier.size(120.dp),
            )

            Spacer(modifier = Modifier.width(14.dp))

            Column(modifier = Modifier.weight(1f)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column {
                        Text(
                            text = stringResource(id = R.string.editor_grading_hue),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            text = "${wheel.hue.roundToInt()}°",
                            style = MaterialTheme.typography.labelMedium,
                            color = if (wheel.saturation > 0f) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                        )
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text(
                            text = stringResource(id = R.string.editor_grading_sat),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            text = "${wheel.saturation.roundToInt()}%",
                            style = MaterialTheme.typography.labelMedium,
                            color = if (wheel.saturation > 0f) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                        )
                    }
                }

                Spacer(modifier = Modifier.height(6.dp))

                GradingSliderRow(
                    label = stringResource(id = R.string.editor_grading_luminance),
                    value = wheel.luminance,
                    formattedValue = formatSignedValue(wheel.luminance),
                    valueRange = ColorWheelAdjustment.MIN_LUMINANCE..ColorWheelAdjustment.MAX_LUMINANCE,
                    sliderKey = "${selectedZone.key}_lum",
                    hasCenterTick = true,
                    isModified = wheel.luminance != 0f,
                    onValuePreview = { onPreviewLuminance(it.roundToInt().toFloat()) },
                    onValueCommit = onCommitGesture,
                )
            }
        }

        Spacer(modifier = Modifier.height(4.dp))

        // Global Blending & Balance sliders
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            GradingSliderRow(
                label = stringResource(id = R.string.editor_grading_blending),
                value = valid.blending,
                formattedValue = valid.blending.roundToInt().toString(),
                valueRange = ColorGradingAdjustments.MIN_BLENDING..ColorGradingAdjustments.MAX_BLENDING,
                sliderKey = "grading_blending",
                hasCenterTick = false,
                isModified = valid.blending != ColorGradingAdjustments.DEFAULT_BLENDING,
                onValuePreview = { onPreviewBlending(it.roundToInt().toFloat()) },
                onValueCommit = onCommitGesture,
                modifier = Modifier.weight(1f),
            )
            GradingSliderRow(
                label = stringResource(id = R.string.editor_grading_balance),
                value = valid.balance,
                formattedValue = formatSignedValue(valid.balance),
                valueRange = ColorGradingAdjustments.MIN_BALANCE..ColorGradingAdjustments.MAX_BALANCE,
                sliderKey = "grading_balance",
                hasCenterTick = true,
                isModified = valid.balance != ColorGradingAdjustments.DEFAULT_BALANCE,
                onValuePreview = { onPreviewBalance(it.roundToInt().toFloat()) },
                onValueCommit = onCommitGesture,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun GradingColorWheel(
    hue: Float,
    saturation: Float,
    zoneKey: String,
    onPreviewWheel: (hue: Float, saturation: Float) -> Unit,
    onCommitGesture: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val currentOnPreview by rememberUpdatedState(onPreviewWheel)
    val currentOnCommit by rememberUpdatedState(onCommitGesture)
    val wheelDescription = stringResource(id = R.string.editor_grading_wheel_description)
    val borderColor = MaterialTheme.colorScheme.outlineVariant

    val sweepColors = remember {
        listOf(
            Color(0xFFB55858), // 0 deg Red
            Color(0xFFB3A452), // 60 deg Yellow
            Color(0xFF579E68), // 120 deg Green
            Color(0xFF4B9BA0), // 180 deg Cyan
            Color(0xFF5476B5), // 240 deg Blue
            Color(0xFFA85993), // 300 deg Magenta
            Color(0xFFB55858), // 360 deg Red
        )
    }

    Box(
        modifier = modifier
            .semantics { contentDescription = wheelDescription }
            .clip(CircleShape)
            .pointerInput(zoneKey) {
                fun updateFromOffset(offset: Offset) {
                    val centerX = size.width / 2f
                    val centerY = size.height / 2f
                    val radiusPx = (minOf(size.width, size.height) / 2f - 8.dp.toPx()).coerceAtLeast(1f)
                    val dx = offset.x - centerX
                    val dy = offset.y - centerY
                    val dist = hypot(dx, dy)
                    val sat = ((dist / radiusPx).coerceIn(0f, 1f) * 100f)
                    val angleDeg = (((atan2(dy.toDouble(), dx.toDouble()) * 180.0 / PI).toFloat() % 360f) + 360f) % 360f
                    if (sat < 1.5f) {
                        currentOnPreview(0f, 0f)
                    } else {
                        currentOnPreview(angleDeg, sat)
                    }
                }

                detectDragGestures(
                    onDragStart = { pos -> updateFromOffset(pos) },
                    onDrag = { change, _ ->
                        change.consume()
                        updateFromOffset(change.position)
                    },
                    onDragEnd = { currentOnCommit() },
                    onDragCancel = { currentOnCommit() },
                )
            }
            .pointerInput(zoneKey) {
                detectTapGestures(
                    onTap = { pos ->
                        val centerX = size.width / 2f
                        val centerY = size.height / 2f
                        val radiusPx = (minOf(size.width, size.height) / 2f - 8.dp.toPx()).coerceAtLeast(1f)
                        val dx = pos.x - centerX
                        val dy = pos.y - centerY
                        val dist = hypot(dx, dy)
                        val sat = ((dist / radiusPx).coerceIn(0f, 1f) * 100f)
                        val angleDeg = (((atan2(dy.toDouble(), dx.toDouble()) * 180.0 / PI).toFloat() % 360f) + 360f) % 360f
                        if (sat < 1.5f) {
                            currentOnPreview(0f, 0f)
                        } else {
                            currentOnPreview(angleDeg, sat)
                        }
                        currentOnCommit()
                    },
                    onDoubleTap = {
                        currentOnPreview(0f, 0f)
                        currentOnCommit()
                    },
                )
            },
    ) {
        Canvas(modifier = Modifier.matchParentSize()) {
            val center = Offset(size.width / 2f, size.height / 2f)
            val radius = (minOf(size.width, size.height) / 2f - 8.dp.toPx()).coerceAtLeast(1f)

            drawCircle(
                brush = Brush.sweepGradient(colors = sweepColors, center = center),
                radius = radius,
                center = center,
            )
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        Color(0xFF24262A),
                        Color(0xFF24262A).copy(alpha = 0.72f),
                        Color.Transparent,
                    ),
                    center = center,
                    radius = radius,
                ),
                radius = radius,
                center = center,
            )
            drawCircle(
                color = borderColor,
                radius = radius,
                center = center,
                style = Stroke(width = 1.dp.toPx()),
            )
            drawCircle(
                color = Color(0xFF8C9096),
                radius = 2.dp.toPx(),
                center = center,
            )

            val rad = Math.toRadians(hue.toDouble())
            val satFrac = (saturation / 100f).coerceIn(0f, 1f)
            val puckOffset = Offset(
                x = center.x + (cos(rad) * radius * satFrac).toFloat(),
                y = center.y + (sin(rad) * radius * satFrac).toFloat(),
            )
            if (satFrac > 0.01f) {
                drawLine(
                    color = Color.White.copy(alpha = 0.45f),
                    start = center,
                    end = puckOffset,
                    strokeWidth = 1.25.dp.toPx(),
                )
            }
            drawCircle(
                color = Color(0xFF111112),
                radius = 6.dp.toPx(),
                center = puckOffset,
            )
            drawCircle(
                color = Color.White,
                radius = 6.dp.toPx(),
                center = puckOffset,
                style = Stroke(width = 2.dp.toPx()),
            )
        }
    }
}

@Composable
private fun GradingZoneChip(
    zone: ColorGradingZone,
    selected: Boolean,
    modified: Boolean,
    onClick: () -> Unit,
) {
    val labelRes = when (zone) {
        ColorGradingZone.SHADOWS -> R.string.editor_grading_shadows
        ColorGradingZone.MIDTONES -> R.string.editor_grading_midtones
        ColorGradingZone.HIGHLIGHTS -> R.string.editor_grading_highlights
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(
                if (selected) MaterialTheme.colorScheme.surfaceContainerHigh else Color.Transparent,
            )
            .border(
                width = 1.dp,
                color = if (selected) MaterialTheme.colorScheme.outlineVariant else Color.Transparent,
                shape = RoundedCornerShape(8.dp),
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
    ) {
        Text(
            text = stringResource(id = labelRes),
            style = MaterialTheme.typography.labelMedium,
            color = if (selected) {
                MaterialTheme.colorScheme.onSurface
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
        )
        if (modified) {
            Spacer(modifier = Modifier.width(5.dp))
            Box(
                modifier = Modifier
                    .size(4.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primary),
            )
        }
    }
}

@Composable
private fun GradingSliderRow(
    label: String,
    value: Float,
    formattedValue: String,
    valueRange: ClosedFloatingPointRange<Float>,
    sliderKey: String,
    hasCenterTick: Boolean,
    isModified: Boolean,
    onValuePreview: (Float) -> Unit,
    onValueCommit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptics = LocalHapticFeedback.current
    var lastQuantized by remember(sliderKey) { mutableFloatStateOf(value.roundToInt().toFloat()) }
    val centerTickColor = MaterialTheme.colorScheme.outline

    Column(modifier = modifier) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = formattedValue,
                style = MaterialTheme.typography.labelMedium,
                color = if (isModified) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(28.dp),
            contentAlignment = Alignment.Center,
        ) {
            if (hasCenterTick) {
                Canvas(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(20.dp)
                        .padding(horizontal = 10.dp),
                ) {
                    val centerX = size.width / 2f
                    drawLine(
                        color = centerTickColor,
                        start = Offset(centerX, size.height * 0.25f),
                        end = Offset(centerX, size.height * 0.75f),
                        strokeWidth = 1.5.dp.toPx(),
                    )
                }
            }

            Slider(
                value = value,
                onValueChange = { raw ->
                    val quantized = raw.roundToInt().toFloat()
                    if (hasCenterTick && lastQuantized != 0f && quantized == 0f) {
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    }
                    lastQuantized = quantized
                    onValuePreview(quantized)
                },
                onValueChangeFinished = {
                    lastQuantized = value.roundToInt().toFloat()
                    onValueCommit()
                },
                valueRange = valueRange,
                colors = SliderDefaults.colors(
                    thumbColor = MaterialTheme.colorScheme.onBackground,
                    activeTrackColor = MaterialTheme.colorScheme.primary,
                    inactiveTrackColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                ),
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

private fun formatSignedValue(value: Float): String {
    val intVal = value.roundToInt()
    return if (intVal > 0) "+$intVal" else intVal.toString()
}
