package com.craftexpress.app.ui.editor

import android.view.HapticFeedbackConstants
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.craftexpress.app.R
import com.craftexpress.app.editing.geometry.AspectRatioPreset
import com.craftexpress.app.editing.geometry.GeometryAdjustments
import com.craftexpress.app.editing.geometry.GeometryMath
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Darkroom crop & geometry controls: single-Canvas haptic ruler dial (`-45°..+45°`),
 * vertical/horizontal perspective sliders, aspect ratio presets with orientation swap,
 * and atomic rotate/flip/reset actions.
 */
@Composable
fun CropControlPanel(
    geometry: GeometryAdjustments,
    onPreviewStraighten: (Float) -> Unit,
    onPreviewPerspective: (vertical: Float, horizontal: Float) -> Unit,
    onCommitGeometryGesture: () -> Unit,
    onStraightenScrubChanged: (Boolean) -> Unit,
    onSelectAspectRatio: (AspectRatioPreset) -> Unit,
    onToggleAspectOrientation: () -> Unit,
    onRotateCounterClockwise: () -> Unit,
    onRotateClockwise: () -> Unit,
    onFlipHorizontal: () -> Unit,
    onFlipVertical: () -> Unit,
    onResetCrop: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val valid = geometry.validated()

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = 8.dp, bottom = 4.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 172.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            // Straighten readout & Reset Crop
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = stringResource(id = R.string.editor_crop_straighten),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = formatDegrees(valid.straightenDegrees),
                        style = MaterialTheme.typography.labelMedium.copy(
                            fontFeatureSettings = "tnum",
                        ),
                        color = if (valid.straightenDegrees != 0f) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    TextButton(
                        onClick = onResetCrop,
                        enabled = !valid.isIdentity,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                    ) {
                        Text(
                            text = stringResource(id = R.string.editor_crop_reset),
                            style = MaterialTheme.typography.labelMedium,
                        )
                    }
                }
            }

            // Single-Canvas horizontal tick-mark ruler dial (-45°..+45°) with integer 1° CLOCK_TICK haptics
            StraightenRulerDial(
                degrees = valid.straightenDegrees,
                onPreviewStraighten = onPreviewStraighten,
                onCommitGesture = onCommitGeometryGesture,
                onScrubChanged = onStraightenScrubChanged,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(42.dp)
                    .testTag("crop_straighten_dial"),
            )

            // Vertical & Horizontal Perspective / Skew sliders
            PerspectiveSliderRow(
                label = stringResource(id = R.string.editor_crop_vertical_perspective),
                value = valid.verticalPerspective,
                onValueChange = { nextV ->
                    onPreviewPerspective(nextV, valid.horizontalPerspective)
                },
                onValueChangeFinished = onCommitGeometryGesture,
                modifier = Modifier.testTag("crop_vertical_perspective_slider"),
            )
            PerspectiveSliderRow(
                label = stringResource(id = R.string.editor_crop_horizontal_perspective),
                value = valid.horizontalPerspective,
                onValueChange = { nextH ->
                    onPreviewPerspective(valid.verticalPerspective, nextH)
                },
                onValueChangeFinished = onCommitGeometryGesture,
                modifier = Modifier.testTag("crop_horizontal_perspective_slider"),
            )
        }

        // Aspect ratio selector + orientation swap
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LazyRow(
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(
                    items = AspectRatioPreset.entries,
                    key = { it.key },
                ) { preset ->
                    val isSelected = valid.aspectRatioPreset == preset
                    val label = aspectPresetLabel(preset, isSelected && valid.aspectRatioInverted)
                    val bg = if (isSelected) {
                        MaterialTheme.colorScheme.surfaceContainerHigh
                    } else {
                        Color.Transparent
                    }
                    val fg = if (isSelected) {
                        MaterialTheme.colorScheme.onSurface
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    }
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelMedium,
                        color = fg,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(bg)
                            .clickable { onSelectAspectRatio(preset) }
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                    )
                }
            }

            if (valid.aspectRatioPreset.supportsOrientationFlip) {
                IconButton(
                    onClick = onToggleAspectOrientation,
                    modifier = Modifier.padding(end = 8.dp),
                ) {
                    Icon(
                        painter = painterResource(id = R.drawable.ic_swap_orientation),
                        contentDescription = stringResource(id = R.string.editor_crop_swap_orientation),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }

        // Rotate 90° CCW/CW & Flip H/V quick actions
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 2.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CropQuickActionButton(
                iconRes = R.drawable.ic_rotate_left,
                contentDescription = stringResource(id = R.string.editor_crop_rotate_left),
                active = false,
                onClick = onRotateCounterClockwise,
            )
            CropQuickActionButton(
                iconRes = R.drawable.ic_rotate_right,
                contentDescription = stringResource(id = R.string.editor_crop_rotate_right),
                active = false,
                onClick = onRotateClockwise,
            )
            CropQuickActionButton(
                iconRes = R.drawable.ic_flip_horizontal,
                contentDescription = stringResource(id = R.string.editor_crop_flip_horizontal),
                active = valid.flipHorizontal,
                onClick = onFlipHorizontal,
            )
            CropQuickActionButton(
                iconRes = R.drawable.ic_flip_vertical,
                contentDescription = stringResource(id = R.string.editor_crop_flip_vertical),
                active = valid.flipVertical,
                onClick = onFlipVertical,
            )
        }
    }
}

/**
 * High-performance single-Canvas horizontal ruler dial (`-45°..+45°`).
 * All 91 tick marks and degree numerals are drawn directly onto Canvas without LazyRow children,
 * and integer-degree crossings trigger lightweight `CLOCK_TICK` (stronger at 0°).
 */
@Composable
private fun StraightenRulerDial(
    degrees: Float,
    onPreviewStraighten: (Float) -> Unit,
    onCommitGesture: () -> Unit,
    onScrubChanged: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val view = LocalView.current
    val textMeasurer = rememberTextMeasurer()
    val labelColor = MaterialTheme.colorScheme.onSurfaceVariant
    val labelTextStyle = remember(labelColor) {
        TextStyle(
            color = labelColor.copy(alpha = 0.72f),
            fontSize = 9.sp,
            fontFeatureSettings = "tnum",
        )
    }
    val degreeLabels = remember(labelTextStyle) {
        listOf(-45, -30, -15, 0, 15, 30, 45).associateWith { deg ->
            textMeasurer.measure(text = "${deg}°", style = labelTextStyle)
        }
    }
    val tickColor = MaterialTheme.colorScheme.onSurfaceVariant
    val needleColor = MaterialTheme.colorScheme.primary
    val needlePath = remember { Path() }

    val latestDegrees by rememberUpdatedState(degrees)
    var dragAccumulatedDeg by remember { mutableFloatStateOf(degrees) }
    var lastHapticIntDeg by remember { mutableIntStateOf(degrees.roundToInt()) }

    Box(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .clipToBounds()
            .pointerInput(Unit) {
                detectTapGestures(
                    onDoubleTap = {
                        view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                        lastHapticIntDeg = 0
                        onPreviewStraighten(0f)
                        onCommitGesture()
                    },
                )
            }
            .pointerInput(Unit) {
                val pxPerDegree = 7.dp.toPx().coerceAtLeast(1f)
                detectHorizontalDragGestures(
                    onDragStart = {
                        dragAccumulatedDeg = latestDegrees
                        lastHapticIntDeg = latestDegrees.roundToInt()
                        onScrubChanged(true)
                    },
                    onHorizontalDrag = { change, dragAmount ->
                        change.consume()
                        dragAccumulatedDeg = (dragAccumulatedDeg - dragAmount / pxPerDegree).coerceIn(
                            GeometryAdjustments.MIN_STRAIGHTEN_DEGREES,
                            GeometryAdjustments.MAX_STRAIGHTEN_DEGREES,
                        )
                        val quantized = GeometryMath.quantizeStraightenDegrees(dragAccumulatedDeg)
                        val newIntDeg = quantized.roundToInt()
                        if (newIntDeg != lastHapticIntDeg) {
                            val hapticConst = if (newIntDeg == 0) {
                                HapticFeedbackConstants.LONG_PRESS
                            } else {
                                HapticFeedbackConstants.CLOCK_TICK
                            }
                            view.performHapticFeedback(hapticConst)
                            lastHapticIntDeg = newIntDeg
                        }
                        onPreviewStraighten(dragAccumulatedDeg)
                    },
                    onDragEnd = {
                        onScrubChanged(false)
                        onCommitGesture()
                    },
                    onDragCancel = {
                        onScrubChanged(false)
                        onCommitGesture()
                    },
                )
            },
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            if (w <= 1f || h <= 1f) return@Canvas

            val centerX = w * 0.5f
            val pxPerDegree = 7.dp.toPx()
            val baselineY = h * 0.84f
            val minorTopY = h * 0.62f
            val majorTopY = h * 0.44f
            val zeroTopY = h * 0.34f
            val strokeThin = 1.dp.toPx()
            val strokeMajor = 1.5.dp.toPx()

            for (deg in -45..45) {
                val x = centerX + (deg - degrees) * pxPerDegree
                if (x < -16f || x > w + 16f) continue
                val isZero = deg == 0
                val isMajor = deg % 5 == 0
                val topY = when {
                    isZero -> zeroTopY
                    isMajor -> majorTopY
                    else -> minorTopY
                }
                drawLine(
                    color = if (isZero) needleColor else tickColor.copy(alpha = if (isMajor) 0.72f else 0.34f),
                    start = Offset(x, topY),
                    end = Offset(x, baselineY),
                    strokeWidth = if (isZero || isMajor) strokeMajor else strokeThin,
                    cap = StrokeCap.Round,
                )
                val labelLayout = degreeLabels[deg]
                if (labelLayout != null) {
                    drawText(
                        textLayoutResult = labelLayout,
                        topLeft = Offset(
                            x = x - labelLayout.size.width * 0.5f,
                            y = 3.dp.toPx(),
                        ),
                    )
                }
            }

            // Centered needle indicator
            val needleStroke = 2.dp.toPx()
            drawLine(
                color = needleColor,
                start = Offset(centerX, h * 0.20f),
                end = Offset(centerX, h * 0.94f),
                strokeWidth = needleStroke,
                cap = StrokeCap.Round,
            )
            needlePath.reset()
            val triHalf = 4.dp.toPx()
            needlePath.moveTo(centerX, h * 0.22f)
            needlePath.lineTo(centerX - triHalf, 2.dp.toPx())
            needlePath.lineTo(centerX + triHalf, 2.dp.toPx())
            needlePath.close()
            drawPath(path = needlePath, color = needleColor)
            drawLine(
                color = tickColor.copy(alpha = 0.25f),
                start = Offset(0f, baselineY + 1.dp.toPx()),
                end = Offset(w, baselineY + 1.dp.toPx()),
                strokeWidth = 0.75.dp.toPx(),
            )
        }
    }
}

@Composable
private fun PerspectiveSliderRow(
    label: String,
    value: Float,
    onValueChange: (Float) -> Unit,
    onValueChangeFinished: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(68.dp),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Slider(
            value = value.coerceIn(GeometryAdjustments.MIN_PERSPECTIVE, GeometryAdjustments.MAX_PERSPECTIVE),
            onValueChange = onValueChange,
            onValueChangeFinished = onValueChangeFinished,
            valueRange = GeometryAdjustments.MIN_PERSPECTIVE..GeometryAdjustments.MAX_PERSPECTIVE,
            colors = SliderDefaults.colors(
                thumbColor = MaterialTheme.colorScheme.primary,
                activeTrackColor = MaterialTheme.colorScheme.primary,
                inactiveTrackColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            ),
            modifier = Modifier
                .weight(1f)
                .height(26.dp),
        )
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text = formatDegrees(value),
            style = MaterialTheme.typography.labelSmall.copy(
                fontFeatureSettings = "tnum",
            ),
            color = if (value != 0f) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
            modifier = Modifier.width(42.dp),
            maxLines = 1,
        )
    }
}

@Composable
private fun CropQuickActionButton(
    iconRes: Int,
    contentDescription: String,
    active: Boolean,
    onClick: () -> Unit,
) {
    val bg = if (active) {
        MaterialTheme.colorScheme.surfaceContainerHigh
    } else {
        Color.Transparent
    }
    val tint = if (active) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }

    IconButton(
        onClick = onClick,
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(bg),
    ) {
        Icon(
            painter = painterResource(id = iconRes),
            contentDescription = contentDescription,
            tint = tint,
            modifier = Modifier.size(20.dp),
        )
    }
}

@Composable
private fun aspectPresetLabel(
    preset: AspectRatioPreset,
    inverted: Boolean,
): String = when (preset) {
    AspectRatioPreset.FREE -> stringResource(id = R.string.editor_crop_aspect_free)
    AspectRatioPreset.ORIGINAL -> stringResource(id = R.string.editor_crop_aspect_original)
    AspectRatioPreset.SQUARE -> "1:1"
    else -> {
        val w = preset.ratioWidth!!
        val h = preset.ratioHeight!!
        if (inverted) "$h:$w" else "$w:$h"
    }
}

private fun formatDegrees(degrees: Float): String =
    when {
        degrees > 0f -> String.format(Locale.US, "+%.1f°", degrees)
        degrees < 0f -> String.format(Locale.US, "%.1f°", degrees)
        else -> "0.0°"
    }
