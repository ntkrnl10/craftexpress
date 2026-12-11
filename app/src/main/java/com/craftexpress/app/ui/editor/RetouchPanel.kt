package com.craftexpress.app.ui.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.craftexpress.app.R
import com.craftexpress.app.editing.retouch.BlemishHealSpot
import com.craftexpress.app.editing.retouch.RedEyeSpot
import com.craftexpress.app.editing.retouch.RetouchAdjustments
import com.craftexpress.app.editing.retouch.RetouchTool
import com.craftexpress.app.editing.retouch.SkinSmoothStroke
import kotlin.math.roundToInt

/**
 * Non-generative Retouch control panel: Heal, Red-Eye, and Skin Smooth Brush tools.
 */
@Composable
fun RetouchPanel(
    retouch: RetouchAdjustments,
    selectedTool: RetouchTool,
    healSize: Float,
    healFeather: Float,
    healOpacity: Float,
    redEyeSize: Float,
    redEyeDarken: Float,
    smoothSize: Float,
    smoothAmount: Float,
    smoothFeather: Float,
    showPins: Boolean,
    onSelectTool: (RetouchTool) -> Unit,
    onUpdateSize: (Float) -> Unit,
    onUpdateFeather: (Float) -> Unit,
    onUpdateSecondary: (Float) -> Unit,
    onToggleShowPins: () -> Unit,
    onUndoLastForTool: () -> Unit,
    onResetRetouch: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val activeToolHasItems = when (selectedTool) {
        RetouchTool.HEAL -> retouch.healSpots.isNotEmpty()
        RetouchTool.RED_EYE -> retouch.redEyeSpots.isNotEmpty()
        RetouchTool.SMOOTH -> retouch.smoothStrokes.isNotEmpty()
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 6.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = stringResource(id = R.string.editor_retouch_title),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                FilterChip(
                    selected = showPins,
                    onClick = onToggleShowPins,
                    label = {
                        Text(
                            text = stringResource(id = R.string.editor_retouch_show_pins),
                            style = MaterialTheme.typography.labelSmall,
                        )
                    },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                        selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    ),
                    modifier = Modifier.height(28.dp),
                )
                TextButton(
                    onClick = onUndoLastForTool,
                    enabled = activeToolHasItems,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                ) {
                    Text(
                        text = stringResource(id = R.string.editor_retouch_undo_spot),
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
                TextButton(
                    onClick = onResetRetouch,
                    enabled = !retouch.isDefault,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                ) {
                    Text(
                        text = stringResource(id = R.string.editor_retouch_reset),
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(4.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            RetouchToolChip(
                label = stringResource(id = R.string.editor_retouch_tool_heal),
                count = retouch.healSpots.size,
                selected = selectedTool == RetouchTool.HEAL,
                onClick = { onSelectTool(RetouchTool.HEAL) },
                modifier = Modifier.weight(1f),
            )
            RetouchToolChip(
                label = stringResource(id = R.string.editor_retouch_tool_redeye),
                count = retouch.redEyeSpots.size,
                selected = selectedTool == RetouchTool.RED_EYE,
                onClick = { onSelectTool(RetouchTool.RED_EYE) },
                modifier = Modifier.weight(1f),
            )
            RetouchToolChip(
                label = stringResource(id = R.string.editor_retouch_tool_smooth),
                count = retouch.smoothStrokes.size,
                selected = selectedTool == RetouchTool.SMOOTH,
                onClick = { onSelectTool(RetouchTool.SMOOTH) },
                modifier = Modifier.weight(1f),
            )
        }

        Spacer(modifier = Modifier.height(6.dp))

        val hintRes = when (selectedTool) {
            RetouchTool.HEAL -> R.string.editor_retouch_hint_heal
            RetouchTool.RED_EYE -> R.string.editor_retouch_hint_redeye
            RetouchTool.SMOOTH -> R.string.editor_retouch_hint_smooth
        }
        Text(
            text = stringResource(id = hintRes),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
        )

        Spacer(modifier = Modifier.height(4.dp))

        when (selectedTool) {
            RetouchTool.HEAL -> {
                RetouchSliderRow(
                    label = stringResource(id = R.string.editor_retouch_size),
                    value = healSize,
                    valueRange = BlemishHealSpot.MIN_RADIUS..BlemishHealSpot.MAX_RADIUS,
                    valueText = "${(healSize * 100f).roundToInt()}%",
                    onValueChange = onUpdateSize,
                )
                RetouchSliderRow(
                    label = stringResource(id = R.string.editor_retouch_feather),
                    value = healFeather,
                    valueRange = 0f..1f,
                    valueText = "${(healFeather * 100f).roundToInt()}%",
                    onValueChange = onUpdateFeather,
                )
                RetouchSliderRow(
                    label = stringResource(id = R.string.editor_retouch_opacity),
                    value = healOpacity,
                    valueRange = 0.05f..1f,
                    valueText = "${(healOpacity * 100f).roundToInt()}%",
                    onValueChange = onUpdateSecondary,
                )
            }
            RetouchTool.RED_EYE -> {
                RetouchSliderRow(
                    label = stringResource(id = R.string.editor_retouch_size),
                    value = redEyeSize,
                    valueRange = RedEyeSpot.MIN_RADIUS..RedEyeSpot.MAX_RADIUS,
                    valueText = "${(redEyeSize * 100f).roundToInt()}%",
                    onValueChange = onUpdateSize,
                )
                RetouchSliderRow(
                    label = stringResource(id = R.string.editor_retouch_darken),
                    value = redEyeDarken,
                    valueRange = 0.05f..1f,
                    valueText = "${(redEyeDarken * 100f).roundToInt()}%",
                    onValueChange = onUpdateSecondary,
                )
            }
            RetouchTool.SMOOTH -> {
                RetouchSliderRow(
                    label = stringResource(id = R.string.editor_retouch_size),
                    value = smoothSize,
                    valueRange = SkinSmoothStroke.MIN_RADIUS..SkinSmoothStroke.MAX_RADIUS,
                    valueText = "${(smoothSize * 100f).roundToInt()}%",
                    onValueChange = onUpdateSize,
                )
                RetouchSliderRow(
                    label = stringResource(id = R.string.editor_retouch_amount),
                    value = smoothAmount,
                    valueRange = 0.05f..1f,
                    valueText = "${(smoothAmount * 100f).roundToInt()}%",
                    onValueChange = onUpdateSecondary,
                )
                RetouchSliderRow(
                    label = stringResource(id = R.string.editor_retouch_feather),
                    value = smoothFeather,
                    valueRange = 0f..1f,
                    valueText = "${(smoothFeather * 100f).roundToInt()}%",
                    onValueChange = onUpdateFeather,
                )
            }
        }
    }
}

@Composable
private fun RetouchToolChip(
    label: String,
    count: Int,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val containerColor = if (selected) {
        MaterialTheme.colorScheme.surfaceContainerHigh
    } else {
        Color.Transparent
    }
    val textColor = if (selected) {
        MaterialTheme.colorScheme.onSurface
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }
    val badgeText = if (count > 0) "$label ($count)" else label

    Row(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(containerColor)
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = badgeText,
            style = MaterialTheme.typography.labelMedium,
            color = textColor,
            maxLines = 1,
        )
    }
}

@Composable
private fun RetouchSliderRow(
    label: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    valueText: String,
    onValueChange: (Float) -> Unit,
) {
    val haptics = LocalHapticFeedback.current
    var lastBucket by remember(label) { mutableFloatStateOf((value * 20f).roundToInt().toFloat()) }

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(64.dp),
            maxLines = 1,
        )
        Slider(
            value = value.coerceIn(valueRange.start, valueRange.endInclusive),
            onValueChange = { next ->
                val bucket = (next * 20f).roundToInt().toFloat()
                if (bucket != lastBucket) {
                    lastBucket = bucket
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                }
                onValueChange(next)
            },
            valueRange = valueRange,
            colors = SliderDefaults.colors(
                thumbColor = MaterialTheme.colorScheme.primary,
                activeTrackColor = MaterialTheme.colorScheme.primary,
                inactiveTrackColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            ),
            modifier = Modifier
                .weight(1f)
                .height(30.dp),
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = valueText,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.width(40.dp),
            maxLines = 1,
        )
    }
}
