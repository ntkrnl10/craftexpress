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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import com.craftexpress.app.editing.vision.HarmonixVisionAdjustments
import com.craftexpress.app.editing.vision.VisionLookProfile
import com.craftexpress.app.editing.vision.VisionToneMapper
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Darkroom Harmonix™ VISION panel for linear-light AgX/Filmic tone mapping,
 * Look Profiles, Optical Halation, and Offline OkLab Reference Color Match.
 */
@Composable
fun HarmonixVisionPanel(
    vision: HarmonixVisionAdjustments,
    isAnalyzingReference: Boolean,
    onSelectToneMapper: (VisionToneMapper) -> Unit,
    onSelectLookProfile: (VisionLookProfile) -> Unit,
    onPreviewVision: (HarmonixVisionAdjustments) -> Unit,
    onCommitVision: () -> Unit,
    onPickReferenceClick: () -> Unit,
    onClearReference: () -> Unit,
    onImportCubeClick: () -> Unit = {},
    onClearCubeLut: () -> Unit = {},
    onExportCubeClick: () -> Unit = {},
    onResetVision: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val valid = vision.validated()

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 6.dp)
            .testTag("harmonix_vision_panel"),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = stringResource(id = R.string.editor_vision_title),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
            TextButton(
                onClick = onResetVision,
                enabled = !valid.isDefault,
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                modifier = Modifier.testTag("vision_reset_button"),
            ) {
                Text(
                    text = stringResource(id = R.string.editor_vision_reset),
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
            // Tone Mapper pills + Highlight Roll-Off
            VisionSectionTitle(text = stringResource(id = R.string.editor_vision_tone_mapper_label))
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                items(VisionToneMapper.entries, key = { it.key }) { mapper ->
                    FilterChip(
                        selected = valid.toneMapper == mapper,
                        onClick = { onSelectToneMapper(mapper) },
                        label = {
                            Text(
                                text = stringResource(id = toneMapperLabelRes(mapper)),
                                style = MaterialTheme.typography.labelSmall,
                            )
                        },
                        modifier = Modifier
                            .height(30.dp)
                            .testTag("vision_tone_${mapper.key}"),
                    )
                }
            }
            VisionSliderRow(
                label = stringResource(id = R.string.editor_vision_highlight_rolloff),
                value = valid.highlightRollOff,
                valueText = "${valid.highlightRollOff.roundToInt()}%",
                valueRange = HarmonixVisionAdjustments.MIN_PERCENT..HarmonixVisionAdjustments.MAX_PERCENT,
                onValueChange = { next ->
                    onPreviewVision(valid.copy(highlightRollOff = next.roundToInt().toFloat()))
                },
                onValueChangeFinished = onCommitVision,
            )

            // Look Profile pills + Look Strength
            VisionSectionTitle(text = stringResource(id = R.string.editor_vision_look_profile_label))
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                items(VisionLookProfile.entries, key = { it.key }) { profile ->
                    FilterChip(
                        selected = valid.lookProfile == profile,
                        onClick = { onSelectLookProfile(profile) },
                        label = {
                            Text(
                                text = stringResource(id = lookProfileLabelRes(profile)),
                                style = MaterialTheme.typography.labelSmall,
                            )
                        },
                        modifier = Modifier
                            .height(30.dp)
                            .testTag("vision_look_${profile.key}"),
                    )
                }
            }
            VisionSliderRow(
                label = stringResource(id = R.string.editor_vision_look_strength),
                value = valid.lookStrength,
                valueText = "${valid.lookStrength.roundToInt()}%",
                valueRange = HarmonixVisionAdjustments.MIN_PERCENT..HarmonixVisionAdjustments.MAX_PERCENT,
                onValueChange = { next ->
                    onPreviewVision(valid.copy(lookStrength = next.roundToInt().toFloat()))
                },
                onValueChangeFinished = onCommitVision,
            )

            // Optical Halation section
            VisionSectionTitle(text = stringResource(id = R.string.editor_vision_halation_label))
            VisionSliderRow(
                label = stringResource(id = R.string.editor_vision_halation_intensity),
                value = valid.halationIntensity,
                valueText = "${valid.halationIntensity.roundToInt()}%",
                valueRange = HarmonixVisionAdjustments.MIN_PERCENT..HarmonixVisionAdjustments.MAX_PERCENT,
                onValueChange = { next ->
                    onPreviewVision(valid.copy(halationIntensity = next.roundToInt().toFloat()))
                },
                onValueChangeFinished = onCommitVision,
            )
            VisionSliderRow(
                label = stringResource(id = R.string.editor_vision_halation_threshold),
                value = valid.halationThreshold,
                valueText = String.format(Locale.US, "%.2f", valid.halationThreshold),
                valueRange = HarmonixVisionAdjustments.MIN_HALATION_THRESHOLD..HarmonixVisionAdjustments.MAX_HALATION_THRESHOLD,
                onValueChange = { next ->
                    val quantized = (next * 100f).roundToInt() / 100f
                    onPreviewVision(valid.copy(halationThreshold = quantized))
                },
                onValueChangeFinished = onCommitVision,
            )
            VisionSliderRow(
                label = stringResource(id = R.string.editor_vision_halation_radius),
                value = valid.halationRadius,
                valueText = "${valid.halationRadius.roundToInt()}",
                valueRange = HarmonixVisionAdjustments.MIN_HALATION_RADIUS..HarmonixVisionAdjustments.MAX_HALATION_RADIUS,
                onValueChange = { next ->
                    onPreviewVision(valid.copy(halationRadius = next.roundToInt().toFloat()))
                },
                onValueChangeFinished = onCommitVision,
            )

            // Offline Reference Color Match section
            VisionSectionTitle(text = stringResource(id = R.string.editor_vision_color_match_label))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(
                    onClick = onPickReferenceClick,
                    enabled = !isAnalyzingReference,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                    modifier = Modifier
                        .height(32.dp)
                        .testTag("vision_pick_reference_button"),
                ) {
                    if (isAnalyzingReference) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(14.dp),
                            strokeWidth = 2.dp,
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = stringResource(id = R.string.editor_vision_analyzing_reference),
                            style = MaterialTheme.typography.labelSmall,
                        )
                    } else {
                        Text(
                            text = stringResource(id = R.string.editor_vision_pick_reference),
                            style = MaterialTheme.typography.labelSmall,
                        )
                    }
                }

                val activeRef = valid.referenceMatch
                if (activeRef != null) {
                    val refTitle = activeRef.label.ifBlank { "Reference" }
                    Text(
                        text = stringResource(id = R.string.editor_vision_reference_active, refTitle),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("vision_reference_badge"),
                    )
                    TextButton(
                        onClick = onClearReference,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                        modifier = Modifier
                            .height(30.dp)
                            .testTag("vision_clear_reference_button"),
                    ) {
                        Text(
                            text = stringResource(id = R.string.editor_vision_clear_reference),
                            style = MaterialTheme.typography.labelSmall,
                        )
                    }
                }
            }
            VisionSliderRow(
                label = stringResource(id = R.string.editor_vision_reference_strength),
                value = valid.referenceMatchStrength,
                valueText = "${valid.referenceMatchStrength.roundToInt()}%",
                valueRange = HarmonixVisionAdjustments.MIN_PERCENT..HarmonixVisionAdjustments.MAX_PERCENT,
                enabled = valid.referenceMatch != null,
                onValueChange = { next ->
                    onPreviewVision(valid.copy(referenceMatchStrength = next.roundToInt().toFloat()))
                },
                onValueChangeFinished = onCommitVision,
            )

            // 3D LUT (.cube) Import / Strength / Export section
            VisionSectionTitle(text = stringResource(id = R.string.editor_vision_lut_label))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(
                    onClick = onImportCubeClick,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    modifier = Modifier
                        .height(32.dp)
                        .testTag("vision_import_cube_button"),
                ) {
                    Text(
                        text = stringResource(id = R.string.editor_vision_lut_import),
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
                OutlinedButton(
                    onClick = onExportCubeClick,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    modifier = Modifier
                        .height(32.dp)
                        .testTag("vision_export_cube_button"),
                ) {
                    Text(
                        text = stringResource(id = R.string.editor_vision_lut_export),
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
                if (valid.customLutId != null) {
                    val lutLabel = valid.customLutName ?: "3D LUT"
                    Text(
                        text = stringResource(id = R.string.editor_vision_lut_active, lutLabel),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(
                        onClick = onClearCubeLut,
                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp),
                        modifier = Modifier
                            .height(30.dp)
                            .testTag("vision_clear_cube_button"),
                    ) {
                        Text(
                            text = stringResource(id = R.string.editor_vision_lut_clear),
                            style = MaterialTheme.typography.labelSmall,
                        )
                    }
                }
            }
            VisionSliderRow(
                label = stringResource(id = R.string.editor_vision_lut_strength),
                value = valid.customLutStrength,
                valueText = "${valid.customLutStrength.roundToInt()}%",
                valueRange = HarmonixVisionAdjustments.MIN_PERCENT..HarmonixVisionAdjustments.MAX_PERCENT,
                enabled = valid.customLutId != null,
                onValueChange = { next ->
                    onPreviewVision(valid.copy(customLutStrength = next.roundToInt().toFloat()))
                },
                onValueChangeFinished = onCommitVision,
            )
        }
    }
}

@Composable
private fun VisionSectionTitle(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.padding(top = 4.dp),
    )
}

@Composable
private fun VisionSliderRow(
    label: String,
    value: Float,
    valueText: String,
    valueRange: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit,
    onValueChangeFinished: () -> Unit,
    enabled: Boolean = true,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(104.dp),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Slider(
            value = value.coerceIn(valueRange.start, valueRange.endInclusive),
            onValueChange = onValueChange,
            onValueChangeFinished = onValueChangeFinished,
            valueRange = valueRange,
            enabled = enabled,
            colors = SliderDefaults.colors(
                thumbColor = MaterialTheme.colorScheme.primary,
                activeTrackColor = MaterialTheme.colorScheme.primary,
                inactiveTrackColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            ),
            modifier = Modifier
                .weight(1f)
                .height(28.dp),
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

private fun toneMapperLabelRes(mapper: VisionToneMapper): Int = when (mapper) {
    VisionToneMapper.NONE -> R.string.editor_vision_tone_none
    VisionToneMapper.AGX_NEUTRAL -> R.string.editor_vision_tone_agx
    VisionToneMapper.AGX_PUNCH -> R.string.editor_vision_tone_agx_punch
    VisionToneMapper.FILMIC_SOFT -> R.string.editor_vision_tone_filmic
}

private fun lookProfileLabelRes(profile: VisionLookProfile): Int = when (profile) {
    VisionLookProfile.NONE -> R.string.editor_vision_look_none
    VisionLookProfile.CINE_WARM -> R.string.editor_vision_look_cine_warm
    VisionLookProfile.COOL_TEAL -> R.string.editor_vision_look_cool_teal
    VisionLookProfile.CHROME_VIVID -> R.string.editor_vision_look_chrome
    VisionLookProfile.SILVER_BW -> R.string.editor_vision_look_silver_bw
}
