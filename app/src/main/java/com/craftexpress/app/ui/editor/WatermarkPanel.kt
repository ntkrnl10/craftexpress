package com.craftexpress.app.ui.editor

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.craftexpress.app.R
import com.craftexpress.app.editing.watermark.WatermarkAdjustments
import com.craftexpress.app.editing.watermark.WatermarkAnchor
import com.craftexpress.app.editing.watermark.WatermarkColorPreset
import com.craftexpress.app.editing.watermark.WatermarkMode
import com.craftexpress.app.editing.watermark.WatermarkTextStyle
import kotlin.math.roundToInt

/**
 * Darkroom Watermark controls supporting Text and transparent PNG Logo modes,
 * 5-point anchoring, and 0ms preview updates.
 */
@Composable
fun WatermarkPanel(
    watermark: WatermarkAdjustments,
    onApplyWatermark: (WatermarkAdjustments) -> Unit,
    onPreviewWatermark: (WatermarkAdjustments) -> Unit,
    onCommitWatermark: () -> Unit,
    onPickLogoClick: () -> Unit,
    onResetWatermark: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val valid = watermark.validated()

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 6.dp)
            .testTag("editor_watermark_panel"),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = stringResource(id = R.string.editor_watermark_title),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
            TextButton(
                onClick = onResetWatermark,
                enabled = !valid.isDefault,
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                modifier = Modifier.testTag("watermark_reset_button"),
            ) {
                Text(
                    text = stringResource(id = R.string.editor_watermark_reset),
                    style = MaterialTheme.typography.labelMedium,
                )
            }
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 220.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                items(WatermarkMode.entries, key = { it.key }) { mode ->
                    FilterChip(
                        selected = valid.mode == mode,
                        onClick = { onApplyWatermark(valid.copy(mode = mode)) },
                        label = {
                            Text(
                                text = stringResource(id = watermarkModeLabelRes(mode)),
                                style = MaterialTheme.typography.labelSmall,
                            )
                        },
                        modifier = Modifier
                            .height(30.dp)
                            .testTag("watermark_mode_${mode.key}"),
                    )
                }
            }

            if (valid.mode == WatermarkMode.TEXT) {
                OutlinedTextField(
                    value = valid.text,
                    onValueChange = { next ->
                        onPreviewWatermark(valid.copy(text = next.take(WatermarkAdjustments.MAX_TEXT_LENGTH)))
                    },
                    singleLine = true,
                    placeholder = {
                        Text(
                            text = stringResource(id = R.string.editor_watermark_text_hint),
                            style = MaterialTheme.typography.bodySmall,
                        )
                    },
                    textStyle = MaterialTheme.typography.bodySmall,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("watermark_text_input"),
                )

                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    items(WatermarkTextStyle.entries, key = { it.key }) { style ->
                        FilterChip(
                            selected = valid.textStyle == style,
                            onClick = { onApplyWatermark(valid.copy(textStyle = style)) },
                            label = {
                                Text(
                                    text = stringResource(id = watermarkStyleLabelRes(style)),
                                    style = MaterialTheme.typography.labelSmall,
                                )
                            },
                            modifier = Modifier.height(28.dp),
                        )
                    }
                    items(WatermarkColorPreset.entries, key = { it.key }) { colorPreset ->
                        FilterChip(
                            selected = valid.colorPreset == colorPreset,
                            onClick = { onApplyWatermark(valid.copy(colorPreset = colorPreset)) },
                            label = {
                                Text(
                                    text = stringResource(id = watermarkColorLabelRes(colorPreset)),
                                    style = MaterialTheme.typography.labelSmall,
                                )
                            },
                            modifier = Modifier.height(28.dp),
                        )
                    }
                }
            } else if (valid.mode == WatermarkMode.LOGO) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedButton(
                        onClick = onPickLogoClick,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                        modifier = Modifier
                            .height(32.dp)
                            .testTag("watermark_pick_logo_button"),
                    ) {
                        Text(
                            text = stringResource(id = R.string.editor_watermark_pick_logo),
                            style = MaterialTheme.typography.labelSmall,
                        )
                    }
                    Text(
                        text = valid.logoName ?: stringResource(id = R.string.editor_watermark_no_logo),
                        style = MaterialTheme.typography.labelSmall,
                        color = if (valid.logoPath != null) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                }
            }

            if (valid.mode != WatermarkMode.NONE) {
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    items(WatermarkAnchor.entries, key = { it.key }) { anchor ->
                        FilterChip(
                            selected = valid.anchor == anchor,
                            onClick = { onApplyWatermark(valid.copy(anchor = anchor)) },
                            label = {
                                Text(
                                    text = stringResource(id = watermarkAnchorLabelRes(anchor)),
                                    style = MaterialTheme.typography.labelSmall,
                                )
                            },
                            modifier = Modifier
                                .height(28.dp)
                                .testTag("watermark_anchor_${anchor.key}"),
                        )
                    }
                }

                WatermarkSliderRow(
                    label = stringResource(id = R.string.editor_watermark_size),
                    value = valid.sizePercent,
                    valueText = "${valid.sizePercent.roundToInt()}%",
                    valueRange = WatermarkAdjustments.MIN_SIZE_PERCENT..WatermarkAdjustments.MAX_SIZE_PERCENT,
                    onValueChange = { next ->
                        onPreviewWatermark(valid.copy(sizePercent = next.roundToInt().toFloat()))
                    },
                    onValueChangeFinished = onCommitWatermark,
                )
                WatermarkSliderRow(
                    label = stringResource(id = R.string.editor_watermark_opacity),
                    value = valid.opacityPercent,
                    valueText = "${valid.opacityPercent.roundToInt()}%",
                    valueRange = 0f..100f,
                    onValueChange = { next ->
                        onPreviewWatermark(valid.copy(opacityPercent = next.roundToInt().toFloat()))
                    },
                    onValueChangeFinished = onCommitWatermark,
                )
                WatermarkSliderRow(
                    label = stringResource(id = R.string.editor_watermark_margin),
                    value = valid.marginPercent,
                    valueText = "${valid.marginPercent.roundToInt()}%",
                    valueRange = WatermarkAdjustments.MIN_MARGIN_PERCENT..WatermarkAdjustments.MAX_MARGIN_PERCENT,
                    onValueChange = { next ->
                        onPreviewWatermark(valid.copy(marginPercent = next.roundToInt().toFloat()))
                    },
                    onValueChangeFinished = onCommitWatermark,
                )
            }
        }
    }
}

@Composable
private fun WatermarkSliderRow(
    label: String,
    value: Float,
    valueText: String,
    valueRange: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit,
    onValueChangeFinished: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(72.dp),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Slider(
            value = value.coerceIn(valueRange.start, valueRange.endInclusive),
            onValueChange = onValueChange,
            onValueChangeFinished = onValueChangeFinished,
            valueRange = valueRange,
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
            text = valueText,
            style = MaterialTheme.typography.labelSmall.copy(
                fontFeatureSettings = "tnum",
            ),
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.width(38.dp),
            maxLines = 1,
        )
    }
}

private fun watermarkModeLabelRes(mode: WatermarkMode): Int = when (mode) {
    WatermarkMode.NONE -> R.string.editor_watermark_mode_none
    WatermarkMode.TEXT -> R.string.editor_watermark_mode_text
    WatermarkMode.LOGO -> R.string.editor_watermark_mode_logo
}

private fun watermarkAnchorLabelRes(anchor: WatermarkAnchor): Int = when (anchor) {
    WatermarkAnchor.TOP_LEFT -> R.string.editor_watermark_anchor_tl
    WatermarkAnchor.TOP_RIGHT -> R.string.editor_watermark_anchor_tr
    WatermarkAnchor.CENTER -> R.string.editor_watermark_anchor_center
    WatermarkAnchor.BOTTOM_LEFT -> R.string.editor_watermark_anchor_bl
    WatermarkAnchor.BOTTOM_RIGHT -> R.string.editor_watermark_anchor_br
}

private fun watermarkStyleLabelRes(style: WatermarkTextStyle): Int = when (style) {
    WatermarkTextStyle.REGULAR -> R.string.editor_watermark_style_regular
    WatermarkTextStyle.BOLD -> R.string.editor_watermark_style_bold
    WatermarkTextStyle.ITALIC -> R.string.editor_watermark_style_italic
    WatermarkTextStyle.MONOSPACE -> R.string.editor_watermark_style_mono
}

private fun watermarkColorLabelRes(color: WatermarkColorPreset): Int = when (color) {
    WatermarkColorPreset.WHITE -> R.string.editor_watermark_color_white
    WatermarkColorPreset.BLACK -> R.string.editor_watermark_color_black
    WatermarkColorPreset.ACCENT -> R.string.editor_watermark_color_accent
}
