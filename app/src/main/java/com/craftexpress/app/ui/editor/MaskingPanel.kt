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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.craftexpress.app.R
import com.craftexpress.app.editing.ai.InferenceAccelerator
import com.craftexpress.app.editing.masking.LocalMaskAdjustments
import com.craftexpress.app.editing.masking.MaskRefinementStroke
import com.craftexpress.app.editing.masking.MaskSourceMode
import com.craftexpress.app.editing.masking.MaskStrokeMode
import com.craftexpress.app.editing.masking.MaskTarget
import com.craftexpress.app.editing.masking.MaskingAdjustments
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Darkroom Subject / Background Masking panel with selective tone/color, halo-free blur,
 * edge feather refinement, red-rubylith mask inspection toggle, and luminance range gating.
 */
@Composable
fun MaskingPanel(
    masking: MaskingAdjustments,
    showMaskOverlay: Boolean,
    isComputingMask: Boolean,
    activeAccelerator: InferenceAccelerator?,
    onSelectTarget: (MaskTarget) -> Unit,
    onPreviewMasking: (MaskingAdjustments) -> Unit,
    onCommitMasking: () -> Unit,
    onToggleOverlay: () -> Unit,
    onResetMasking: () -> Unit,
    modifier: Modifier = Modifier,
    brushMode: MaskStrokeMode = MaskStrokeMode.ADD,
    brushSize: Float = MaskRefinementStroke.DEFAULT_RADIUS,
    objectTapPositive: Boolean = true,
    onSelectSourceMode: (MaskSourceMode) -> Unit = {},
    onSetObjectTapPositive: (Boolean) -> Unit = {},
    onClearPromptPoints: () -> Unit = {},
    onSelectBrushMode: (MaskStrokeMode) -> Unit = {},
    onBrushSizeChange: (Float) -> Unit = {},
    onUndoLastStroke: () -> Unit = {},
    onClearStrokes: () -> Unit = {},
) {
    val valid = masking.validated()
    val local = valid.adjustments
    val luma = valid.luminanceRange

    fun updateLocal(transform: (LocalMaskAdjustments) -> LocalMaskAdjustments) {
        onPreviewMasking(
            valid.copy(
                enabled = true,
                adjustments = transform(local),
            ),
        )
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
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = stringResource(id = R.string.editor_masking_title),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                if (activeAccelerator != null) {
                    Text(
                        text = activeAccelerator.label,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                FilterChip(
                    selected = showMaskOverlay,
                    onClick = onToggleOverlay,
                    label = {
                        Text(
                            text = stringResource(id = R.string.editor_masking_overlay),
                            style = MaterialTheme.typography.labelSmall,
                        )
                    },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = MaterialTheme.colorScheme.errorContainer,
                        selectedLabelColor = MaterialTheme.colorScheme.onErrorContainer,
                    ),
                    modifier = Modifier
                        .height(28.dp)
                        .testTag("masking_overlay_toggle"),
                )
                TextButton(
                    onClick = onResetMasking,
                    enabled = !valid.isDefault,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                ) {
                    Text(
                        text = stringResource(id = R.string.editor_masking_reset),
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
            }
        }

        if (isComputingMask) {
            Spacer(modifier = Modifier.height(4.dp))
            LinearProgressIndicator(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(2.dp),
                color = MaterialTheme.colorScheme.primary,
                trackColor = MaterialTheme.colorScheme.surfaceContainer,
            )
            Text(
                text = stringResource(id = R.string.editor_masking_detecting),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 2.dp),
            )
        }

        Spacer(modifier = Modifier.height(6.dp))

        // Source mode row: Auto / Object / Brush / Face
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            MaskSourceMode.entries.forEach { mode ->
                val labelRes = when (mode) {
                    MaskSourceMode.AUTO_SUBJECT -> R.string.editor_masking_source_auto
                    MaskSourceMode.OBJECT_TAP -> R.string.editor_masking_source_object
                    MaskSourceMode.MANUAL_BRUSH -> R.string.editor_masking_source_brush
                    MaskSourceMode.FACE_SKIN -> R.string.editor_masking_source_face
                }
                MaskTargetChip(
                    label = stringResource(id = labelRes),
                    selected = valid.sourceMode == mode,
                    onClick = { onSelectSourceMode(mode) },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("mask_mode_${mode.key}"),
                )
            }
        }

        if (valid.sourceMode == MaskSourceMode.OBJECT_TAP) {
            Spacer(modifier = Modifier.height(4.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                FilterChip(
                    selected = objectTapPositive,
                    onClick = { onSetObjectTapPositive(true) },
                    label = {
                        Text(
                            text = stringResource(id = R.string.editor_masking_tap_include),
                            style = MaterialTheme.typography.labelSmall,
                        )
                    },
                    modifier = Modifier.height(28.dp),
                )
                FilterChip(
                    selected = !objectTapPositive,
                    onClick = { onSetObjectTapPositive(false) },
                    label = {
                        Text(
                            text = stringResource(id = R.string.editor_masking_tap_exclude),
                            style = MaterialTheme.typography.labelSmall,
                        )
                    },
                    modifier = Modifier.height(28.dp),
                )
                Spacer(modifier = Modifier.weight(1f))
                TextButton(
                    onClick = onClearPromptPoints,
                    enabled = valid.promptPoints.isNotEmpty(),
                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp),
                ) {
                    Text(
                        text = stringResource(id = R.string.editor_masking_clear_points),
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
            }
            Text(
                text = stringResource(id = R.string.editor_masking_hint_object),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else if (valid.sourceMode == MaskSourceMode.MANUAL_BRUSH) {
            Text(
                text = stringResource(id = R.string.editor_masking_hint_brush),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp),
            )
        }

        Spacer(modifier = Modifier.height(6.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            MaskTargetChip(
                label = stringResource(id = R.string.editor_masking_target_subject),
                selected = valid.target == MaskTarget.SUBJECT,
                onClick = { onSelectTarget(MaskTarget.SUBJECT) },
                modifier = Modifier.weight(1f),
            )
            MaskTargetChip(
                label = stringResource(id = R.string.editor_masking_target_background),
                selected = valid.target == MaskTarget.BACKGROUND,
                onClick = { onSelectTarget(MaskTarget.BACKGROUND) },
                modifier = Modifier.weight(1f),
            )
        }

        Spacer(modifier = Modifier.height(6.dp))

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 176.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            // Brush Add/Erase & stroke management controls (usable standalone in Brush mode or for refining any mask)
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                FilterChip(
                    selected = brushMode == MaskStrokeMode.ADD,
                    onClick = { onSelectBrushMode(MaskStrokeMode.ADD) },
                    label = {
                        Text(
                            text = stringResource(id = R.string.editor_masking_brush_add),
                            style = MaterialTheme.typography.labelSmall,
                        )
                    },
                    modifier = Modifier
                        .height(28.dp)
                        .testTag("mask_brush_add_chip"),
                )
                FilterChip(
                    selected = brushMode == MaskStrokeMode.ERASE,
                    onClick = { onSelectBrushMode(MaskStrokeMode.ERASE) },
                    label = {
                        Text(
                            text = stringResource(id = R.string.editor_masking_brush_erase),
                            style = MaterialTheme.typography.labelSmall,
                        )
                    },
                    modifier = Modifier
                        .height(28.dp)
                        .testTag("mask_brush_erase_chip"),
                )
                Spacer(modifier = Modifier.weight(1f))
                TextButton(
                    onClick = onUndoLastStroke,
                    enabled = valid.refinementStrokes.isNotEmpty(),
                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp),
                ) {
                    Text(
                        text = stringResource(id = R.string.editor_masking_undo_stroke),
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
                TextButton(
                    onClick = onClearStrokes,
                    enabled = valid.refinementStrokes.isNotEmpty(),
                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp),
                ) {
                    Text(
                        text = stringResource(id = R.string.editor_masking_clear_brush),
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
            }
            MaskSliderRow(
                label = stringResource(id = R.string.editor_masking_brush_size),
                value = brushSize,
                valueRange = MaskRefinementStroke.MIN_RADIUS..MaskRefinementStroke.MAX_RADIUS,
                valueText = "${(brushSize * 1000f).roundToInt()}",
                onPreview = onBrushSizeChange,
                onCommit = {},
            )
            MaskSliderRow(
                label = stringResource(id = R.string.editor_masking_exposure),
                value = local.exposure,
                valueRange = LocalMaskAdjustments.MIN_EXPOSURE..LocalMaskAdjustments.MAX_EXPOSURE,
                valueText = String.format(Locale.US, "%+.2f", local.exposure),
                onPreview = { v -> updateLocal { it.copy(exposure = (v * 20f).roundToInt() / 20f) } },
                onCommit = onCommitMasking,
            )
            MaskSliderRow(
                label = stringResource(id = R.string.editor_masking_contrast),
                value = local.contrast,
                valueRange = LocalMaskAdjustments.MIN_PERCENT..LocalMaskAdjustments.MAX_PERCENT,
                valueText = "${local.contrast.roundToInt()}",
                onPreview = { v -> updateLocal { it.copy(contrast = v.roundToInt().toFloat()) } },
                onCommit = onCommitMasking,
            )
            MaskSliderRow(
                label = stringResource(id = R.string.editor_masking_highlights),
                value = local.highlights,
                valueRange = LocalMaskAdjustments.MIN_PERCENT..LocalMaskAdjustments.MAX_PERCENT,
                valueText = "${local.highlights.roundToInt()}",
                onPreview = { v -> updateLocal { it.copy(highlights = v.roundToInt().toFloat()) } },
                onCommit = onCommitMasking,
            )
            MaskSliderRow(
                label = stringResource(id = R.string.editor_masking_shadows),
                value = local.shadows,
                valueRange = LocalMaskAdjustments.MIN_PERCENT..LocalMaskAdjustments.MAX_PERCENT,
                valueText = "${local.shadows.roundToInt()}",
                onPreview = { v -> updateLocal { it.copy(shadows = v.roundToInt().toFloat()) } },
                onCommit = onCommitMasking,
            )
            MaskSliderRow(
                label = stringResource(id = R.string.editor_masking_temp),
                value = local.temperature,
                valueRange = LocalMaskAdjustments.MIN_PERCENT..LocalMaskAdjustments.MAX_PERCENT,
                valueText = "${local.temperature.roundToInt()}",
                onPreview = { v -> updateLocal { it.copy(temperature = v.roundToInt().toFloat()) } },
                onCommit = onCommitMasking,
            )
            MaskSliderRow(
                label = stringResource(id = R.string.editor_masking_saturation),
                value = local.saturation,
                valueRange = LocalMaskAdjustments.MIN_PERCENT..LocalMaskAdjustments.MAX_PERCENT,
                valueText = "${local.saturation.roundToInt()}",
                onPreview = { v -> updateLocal { it.copy(saturation = v.roundToInt().toFloat()) } },
                onCommit = onCommitMasking,
            )
            MaskSliderRow(
                label = stringResource(id = R.string.editor_masking_blur),
                value = local.blurAmount,
                valueRange = 0f..LocalMaskAdjustments.MAX_PERCENT,
                valueText = "${local.blurAmount.roundToInt()}",
                onPreview = { v -> updateLocal { it.copy(blurAmount = v.roundToInt().toFloat()) } },
                onCommit = onCommitMasking,
            )
            MaskSliderRow(
                label = stringResource(id = R.string.editor_masking_edge_feather),
                value = valid.feather,
                valueRange = 0f..1f,
                valueText = "${(valid.feather * 100f).roundToInt()}%",
                onPreview = { v -> onPreviewMasking(valid.copy(feather = (v * 20f).roundToInt() / 20f)) },
                onCommit = onCommitMasking,
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = stringResource(id = R.string.editor_masking_luma_range),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Switch(
                    checked = luma.enabled,
                    onCheckedChange = { checked ->
                        onPreviewMasking(
                            valid.copy(
                                enabled = true,
                                luminanceRange = luma.copy(enabled = checked),
                            ),
                        )
                        onCommitMasking()
                    },
                    colors = SwitchDefaults.colors(
                        checkedTrackColor = MaterialTheme.colorScheme.primary,
                    ),
                )
            }

            if (luma.enabled) {
                MaskSliderRow(
                    label = stringResource(id = R.string.editor_masking_luma_min),
                    value = luma.minLuma,
                    valueRange = 0f..1f,
                    valueText = "${(luma.minLuma * 100f).roundToInt()}%",
                    onPreview = { v ->
                        val clamped = v.coerceIn(0f, luma.maxLuma)
                        onPreviewMasking(
                            valid.copy(
                                enabled = true,
                                luminanceRange = luma.copy(minLuma = (clamped * 100f).roundToInt() / 100f),
                            ),
                        )
                    },
                    onCommit = onCommitMasking,
                )
                MaskSliderRow(
                    label = stringResource(id = R.string.editor_masking_luma_max),
                    value = luma.maxLuma,
                    valueRange = 0f..1f,
                    valueText = "${(luma.maxLuma * 100f).roundToInt()}%",
                    onPreview = { v ->
                        val clamped = v.coerceIn(luma.minLuma, 1f)
                        onPreviewMasking(
                            valid.copy(
                                enabled = true,
                                luminanceRange = luma.copy(maxLuma = (clamped * 100f).roundToInt() / 100f),
                            ),
                        )
                    },
                    onCommit = onCommitMasking,
                )
                MaskSliderRow(
                    label = stringResource(id = R.string.editor_masking_luma_feather),
                    value = luma.feather,
                    valueRange = 0.01f..0.5f,
                    valueText = "${(luma.feather * 100f).roundToInt()}%",
                    onPreview = { v ->
                        onPreviewMasking(
                            valid.copy(
                                enabled = true,
                                luminanceRange = luma.copy(feather = (v * 100f).roundToInt() / 100f),
                            ),
                        )
                    },
                    onCommit = onCommitMasking,
                )
            }
        }
    }
}

@Composable
private fun MaskTargetChip(
    label: String,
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

    Row(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(containerColor)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = textColor,
            maxLines = 1,
        )
    }
}

@Composable
private fun MaskSliderRow(
    label: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    valueText: String,
    onPreview: (Float) -> Unit,
    onCommit: () -> Unit,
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
            modifier = Modifier.width(86.dp),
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
                onPreview(next)
            },
            onValueChangeFinished = onCommit,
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
            style = MaterialTheme.typography.labelSmall.copy(
                fontFeatureSettings = "tnum",
            ),
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.width(42.dp),
            maxLines = 1,
        )
    }
}
