package com.craftexpress.app.ui.editor

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.craftexpress.app.R
import com.craftexpress.app.editing.optics.LensProfileCategory
import com.craftexpress.app.editing.optics.OpticsAdjustments
import com.craftexpress.app.editing.optics.OpticsLensProfile
import kotlin.math.roundToInt

/**
 * Optics darkroom panel providing Remove Chromatic Aberration (+ Defringe) and
 * Enable Lens Correction (+ Distortion & Lens Vignette with optional EXIF profile estimation).
 */
@Composable
fun OpticsPanel(
    optics: OpticsAdjustments,
    detectedProfile: OpticsLensProfile?,
    onToggleChromaticAberration: (Boolean) -> Unit,
    onToggleLensCorrection: (Boolean) -> Unit,
    onPreviewOptics: (OpticsAdjustments) -> Unit,
    onCommitGesture: () -> Unit,
    onResetOptics: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val valid = optics.validated()
    val hasAnyOpticsSetting = !valid.isIdentity || valid.removeChromaticAberration || valid.enableLensCorrection

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = stringResource(id = R.string.editor_optics_title),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )

            TextButton(
                onClick = onResetOptics,
                enabled = hasAnyOpticsSetting,
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
            ) {
                Text(
                    text = stringResource(id = R.string.editor_optics_reset),
                    style = MaterialTheme.typography.labelMedium,
                )
            }
        }

        Spacer(modifier = Modifier.height(4.dp))

        OpticsToggleRow(
            label = stringResource(id = R.string.editor_optics_remove_ca),
            checked = valid.removeChromaticAberration,
            switchTestTag = "optics_ca_switch",
            onCheckedChange = onToggleChromaticAberration,
        )

        if (valid.removeChromaticAberration) {
            OpticsSliderRow(
                label = stringResource(id = R.string.editor_optics_defringe),
                value = valid.defringeAmount,
                formattedValue = valid.defringeAmount.roundToInt().toString(),
                valueRange = OpticsAdjustments.MIN_DEFRINGE..OpticsAdjustments.MAX_DEFRINGE,
                sliderKey = "optics_defringe",
                hasCenterTick = false,
                isModified = valid.defringeAmount != OpticsAdjustments.DEFAULT_DEFRINGE_AMOUNT,
                onValuePreview = { raw ->
                    onPreviewOptics(valid.copy(defringeAmount = raw.roundToInt().toFloat()))
                },
                onValueCommit = onCommitGesture,
            )
        }

        Spacer(modifier = Modifier.height(4.dp))

        OpticsToggleRow(
            label = stringResource(id = R.string.editor_optics_enable_lens_correction),
            checked = valid.enableLensCorrection,
            switchTestTag = "optics_lens_switch",
            onCheckedChange = onToggleLensCorrection,
        )

        if (valid.enableLensCorrection) {
            val caption = formatProfileCaption(detectedProfile)
            if (caption != null) {
                Text(
                    text = caption,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 4.dp),
                )
            }

            OpticsSliderRow(
                label = stringResource(id = R.string.editor_optics_distortion),
                value = valid.distortion,
                formattedValue = formatSignedInt(valid.distortion),
                valueRange = OpticsAdjustments.MIN_SIGNED..OpticsAdjustments.MAX_SIGNED,
                sliderKey = "optics_distortion",
                hasCenterTick = true,
                isModified = valid.distortion != 0f,
                onValuePreview = { raw ->
                    onPreviewOptics(valid.copy(distortion = raw.roundToInt().toFloat()))
                },
                onValueCommit = onCommitGesture,
            )

            OpticsSliderRow(
                label = stringResource(id = R.string.editor_optics_lens_vignette),
                value = valid.lensVignette,
                formattedValue = formatSignedInt(valid.lensVignette),
                valueRange = OpticsAdjustments.MIN_SIGNED..OpticsAdjustments.MAX_SIGNED,
                sliderKey = "optics_lens_vignette",
                hasCenterTick = true,
                isModified = valid.lensVignette != 0f,
                onValuePreview = { raw ->
                    onPreviewOptics(valid.copy(lensVignette = raw.roundToInt().toFloat()))
                },
                onValueCommit = onCommitGesture,
            )
        }
    }
}

@Composable
private fun OpticsToggleRow(
    label: String,
    checked: Boolean,
    switchTestTag: String,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = if (checked) {
                MaterialTheme.colorScheme.onSurface
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
            modifier = Modifier
                .weight(1f)
                .padding(end = 12.dp),
        )

        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = MaterialTheme.colorScheme.onPrimary,
                checkedTrackColor = MaterialTheme.colorScheme.primary,
                uncheckedThumbColor = MaterialTheme.colorScheme.outline,
                uncheckedTrackColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            ),
            modifier = Modifier.testTag(switchTestTag),
        )
    }
}

@Composable
private fun OpticsSliderRow(
    label: String,
    value: Float,
    formattedValue: String,
    valueRange: ClosedFloatingPointRange<Float>,
    sliderKey: String,
    hasCenterTick: Boolean,
    isModified: Boolean,
    onValuePreview: (Float) -> Unit,
    onValueCommit: () -> Unit,
) {
    val haptics = LocalHapticFeedback.current
    var lastQuantized by remember(sliderKey) { mutableFloatStateOf(value.roundToInt().toFloat()) }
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
                    onValuePreview(raw)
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

@Composable
private fun formatProfileCaption(profile: OpticsLensProfile?): String? {
    if (profile == null) return null
    if (!profile.isFromExif) {
        return stringResource(id = R.string.editor_optics_profile_generic)
    }
    val categoryLabel = when (profile.category) {
        LensProfileCategory.ULTRA_WIDE -> stringResource(id = R.string.editor_optics_profile_ultra_wide)
        LensProfileCategory.WIDE -> stringResource(id = R.string.editor_optics_profile_wide)
        LensProfileCategory.STANDARD -> stringResource(id = R.string.editor_optics_profile_standard)
        LensProfileCategory.TELEPHOTO -> stringResource(id = R.string.editor_optics_profile_telephoto)
        LensProfileCategory.GENERIC_FALLBACK -> return stringResource(id = R.string.editor_optics_profile_generic)
    }
    val detailParts = buildList {
        profile.focalLength35mm?.let { add("${it}mm eq") }
        profile.lensModel?.let { add(it) }
        add(categoryLabel)
    }
    return stringResource(id = R.string.editor_optics_profile_exif, detailParts.joinToString(" · "))
}

private fun formatSignedInt(value: Float): String {
    val intVal = value.roundToInt()
    return if (intVal > 0) "+$intVal" else intVal.toString()
}
