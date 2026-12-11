package com.craftexpress.app.ui.editor

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.craftexpress.app.R
import com.craftexpress.app.editing.hsl.HslAdjustments
import com.craftexpress.app.editing.hsl.HslBandAdjustment
import com.craftexpress.app.editing.hsl.HslColorBand
import kotlin.math.roundToInt

/**
 * 8-band HSL Color Mixer panel with hue swatches and Hue / Saturation / Luminance sliders.
 */
@Composable
fun HslMixerPanel(
    hsl: HslAdjustments,
    selectedBand: HslColorBand,
    onSelectBand: (HslColorBand) -> Unit,
    onPreviewBand: (hue: Float, saturation: Float, luminance: Float) -> Unit,
    onCommitGesture: () -> Unit,
    onResetBand: () -> Unit,
    onResetAllHsl: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val valid = hsl.validated()
    val bandAdj = valid[selectedBand]

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 8.dp),
    ) {
        // Active band header + reset actions
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = stringResource(id = bandLabelRes(selectedBand)),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(
                    onClick = onResetBand,
                    enabled = !bandAdj.isDefault,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                ) {
                    Text(
                        text = stringResource(id = R.string.editor_hsl_reset_band),
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
                if (!valid.isIdentity && bandAdj.isDefault) {
                    TextButton(
                        onClick = onResetAllHsl,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                    ) {
                        Text(
                            text = stringResource(id = R.string.editor_hsl_reset_all),
                            style = MaterialTheme.typography.labelMedium,
                        )
                    }
                }
            }
        }

        // 8 color swatches
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            HslColorBand.entries.forEach { band ->
                val isSelected = band == selectedBand
                val isModified = !valid[band].isDefault
                val label = stringResource(id = bandLabelRes(band))
                HslSwatchItem(
                    color = bandSwatchColor(band),
                    contentLabel = label,
                    selected = isSelected,
                    modified = isModified,
                    onClick = { onSelectBand(band) },
                )
            }
        }

        Spacer(modifier = Modifier.height(4.dp))

        HslParameterSlider(
            label = stringResource(id = R.string.editor_hsl_hue),
            value = bandAdj.hue,
            bandKey = "${selectedBand.key}_hue",
            onValuePreview = { newHue ->
                onPreviewBand(newHue, bandAdj.saturation, bandAdj.luminance)
            },
            onValueCommit = onCommitGesture,
        )
        HslParameterSlider(
            label = stringResource(id = R.string.editor_hsl_saturation),
            value = bandAdj.saturation,
            bandKey = "${selectedBand.key}_sat",
            onValuePreview = { newSat ->
                onPreviewBand(bandAdj.hue, newSat, bandAdj.luminance)
            },
            onValueCommit = onCommitGesture,
        )
        HslParameterSlider(
            label = stringResource(id = R.string.editor_hsl_luminance),
            value = bandAdj.luminance,
            bandKey = "${selectedBand.key}_lum",
            onValuePreview = { newLum ->
                onPreviewBand(bandAdj.hue, bandAdj.saturation, newLum)
            },
            onValueCommit = onCommitGesture,
        )
    }
}

@Composable
private fun HslSwatchItem(
    color: Color,
    contentLabel: String,
    selected: Boolean,
    modified: Boolean,
    onClick: () -> Unit,
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .semantics { contentDescription = contentLabel }
            .clickable(onClick = onClick)
            .padding(horizontal = 2.dp, vertical = 2.dp),
    ) {
        Box(
            modifier = Modifier
                .size(26.dp)
                .clip(CircleShape)
                .then(
                    if (selected) {
                        Modifier.border(2.dp, Color.White, CircleShape)
                    } else {
                        Modifier.border(1.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape)
                    },
                )
                .padding(3.dp)
                .clip(CircleShape)
                .background(color),
        )
        Spacer(modifier = Modifier.height(3.dp))
        Box(
            modifier = Modifier
                .size(4.dp)
                .clip(CircleShape)
                .background(
                    if (modified) MaterialTheme.colorScheme.primary else Color.Transparent,
                ),
        )
    }
}

@Composable
private fun HslParameterSlider(
    label: String,
    value: Float,
    bandKey: String,
    onValuePreview: (Float) -> Unit,
    onValueCommit: () -> Unit,
) {
    val haptics = LocalHapticFeedback.current
    var lastQuantized by remember(bandKey) { mutableFloatStateOf(value.roundToInt().toFloat()) }
    val centerTickColor = MaterialTheme.colorScheme.outline

    Column(modifier = Modifier.fillMaxWidth()) {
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
                text = formatSignedInt(value),
                style = MaterialTheme.typography.labelMedium,
                color = if (value != 0f) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(30.dp),
            contentAlignment = Alignment.Center,
        ) {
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
            Slider(
                value = value,
                onValueChange = { raw ->
                    val quantized = raw.roundToInt().toFloat()
                    if (lastQuantized != 0f && quantized == 0f) {
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    }
                    lastQuantized = quantized
                    onValuePreview(quantized)
                },
                onValueChangeFinished = {
                    lastQuantized = value.roundToInt().toFloat()
                    onValueCommit()
                },
                valueRange = HslBandAdjustment.MIN_VALUE..HslBandAdjustment.MAX_VALUE,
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

private fun formatSignedInt(value: Float): String {
    val intVal = value.roundToInt()
    return when {
        intVal > 0 -> "+$intVal"
        else -> intVal.toString()
    }
}

private fun bandLabelRes(band: HslColorBand): Int = when (band) {
    HslColorBand.RED -> R.string.editor_hsl_band_red
    HslColorBand.ORANGE -> R.string.editor_hsl_band_orange
    HslColorBand.YELLOW -> R.string.editor_hsl_band_yellow
    HslColorBand.GREEN -> R.string.editor_hsl_band_green
    HslColorBand.AQUA -> R.string.editor_hsl_band_aqua
    HslColorBand.BLUE -> R.string.editor_hsl_band_blue
    HslColorBand.PURPLE -> R.string.editor_hsl_band_purple
    HslColorBand.MAGENTA -> R.string.editor_hsl_band_magenta
}

private fun bandSwatchColor(band: HslColorBand): Color = when (band) {
    HslColorBand.RED -> Color(0xFFD64C4C)
    HslColorBand.ORANGE -> Color(0xFFE08B43)
    HslColorBand.YELLOW -> Color(0xFFD8BF45)
    HslColorBand.GREEN -> Color(0xFF56B36B)
    HslColorBand.AQUA -> Color(0xFF47B3B8)
    HslColorBand.BLUE -> Color(0xFF4D80D6)
    HslColorBand.PURPLE -> Color(0xFF8C5FD6)
    HslColorBand.MAGENTA -> Color(0xFFD154A6)
}
