package com.craftexpress.app.ui.editor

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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.craftexpress.app.R
import com.craftexpress.app.editing.detail.DetailAdjustments
import java.util.Locale
import kotlin.math.roundToInt

private enum class DetailSection {
    SHARPENING,
    NOISE_REDUCTION,
}

/**
 * Photographic Detail panel with Sharpening (Amount, Radius, Masking) and
 * Noise Reduction (Luminance NR, Color NR) controls.
 */
@Composable
fun DetailPanel(
    detail: DetailAdjustments,
    onPreviewDetail: (DetailAdjustments) -> Unit,
    onCommitGesture: () -> Unit,
    onResetDetail: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val valid = detail.validated()
    var activeSection by rememberSaveable { mutableStateOf(DetailSection.SHARPENING) }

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
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DetailSectionChip(
                    label = stringResource(id = R.string.editor_detail_tab_sharpening),
                    selected = activeSection == DetailSection.SHARPENING,
                    modified = valid.hasSharpening,
                    onClick = { activeSection = DetailSection.SHARPENING },
                )
                DetailSectionChip(
                    label = stringResource(id = R.string.editor_detail_tab_noise_reduction),
                    selected = activeSection == DetailSection.NOISE_REDUCTION,
                    modified = valid.hasNoiseReduction,
                    onClick = { activeSection = DetailSection.NOISE_REDUCTION },
                )
            }

            TextButton(
                onClick = onResetDetail,
                enabled = !valid.isIdentity,
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
            ) {
                Text(
                    text = stringResource(id = R.string.editor_detail_reset),
                    style = MaterialTheme.typography.labelMedium,
                )
            }
        }

        Spacer(modifier = Modifier.height(6.dp))

        when (activeSection) {
            DetailSection.SHARPENING -> {
                DetailSliderRow(
                    label = stringResource(id = R.string.editor_detail_sharpening),
                    value = valid.sharpening,
                    formattedValue = valid.sharpening.roundToInt().toString(),
                    valueRange = DetailAdjustments.MIN_SHARPENING..DetailAdjustments.MAX_SHARPENING,
                    isModified = valid.sharpening > 0f,
                    onValuePreview = { raw ->
                        onPreviewDetail(valid.copy(sharpening = raw.roundToInt().toFloat()))
                    },
                    onValueCommit = onCommitGesture,
                )
                DetailSliderRow(
                    label = stringResource(id = R.string.editor_detail_radius),
                    value = valid.sharpeningRadius,
                    formattedValue = String.format(Locale.US, "%.1f px", valid.sharpeningRadius),
                    valueRange = DetailAdjustments.MIN_SHARPENING_RADIUS..DetailAdjustments.MAX_SHARPENING_RADIUS,
                    isModified = valid.sharpeningRadius != DetailAdjustments.DEFAULT_SHARPENING_RADIUS,
                    onValuePreview = { raw ->
                        val quantized = ((raw * 10f).roundToInt() / 10f)
                        onPreviewDetail(valid.copy(sharpeningRadius = quantized))
                    },
                    onValueCommit = onCommitGesture,
                )
                DetailSliderRow(
                    label = stringResource(id = R.string.editor_detail_masking),
                    value = valid.sharpeningMasking,
                    formattedValue = valid.sharpeningMasking.roundToInt().toString(),
                    valueRange = DetailAdjustments.MIN_SHARPENING_MASKING..DetailAdjustments.MAX_SHARPENING_MASKING,
                    isModified = valid.sharpeningMasking > 0f,
                    onValuePreview = { raw ->
                        onPreviewDetail(valid.copy(sharpeningMasking = raw.roundToInt().toFloat()))
                    },
                    onValueCommit = onCommitGesture,
                )
            }
            DetailSection.NOISE_REDUCTION -> {
                DetailSliderRow(
                    label = stringResource(id = R.string.editor_detail_luminance_nr),
                    value = valid.luminanceNoiseReduction,
                    formattedValue = valid.luminanceNoiseReduction.roundToInt().toString(),
                    valueRange = DetailAdjustments.MIN_NOISE_REDUCTION..DetailAdjustments.MAX_NOISE_REDUCTION,
                    isModified = valid.luminanceNoiseReduction > 0f,
                    onValuePreview = { raw ->
                        onPreviewDetail(valid.copy(luminanceNoiseReduction = raw.roundToInt().toFloat()))
                    },
                    onValueCommit = onCommitGesture,
                )
                DetailSliderRow(
                    label = stringResource(id = R.string.editor_detail_color_nr),
                    value = valid.colorNoiseReduction,
                    formattedValue = valid.colorNoiseReduction.roundToInt().toString(),
                    valueRange = DetailAdjustments.MIN_NOISE_REDUCTION..DetailAdjustments.MAX_NOISE_REDUCTION,
                    isModified = valid.colorNoiseReduction > 0f,
                    onValuePreview = { raw ->
                        onPreviewDetail(valid.copy(colorNoiseReduction = raw.roundToInt().toFloat()))
                    },
                    onValueCommit = onCommitGesture,
                )
            }
        }
    }
}

@Composable
private fun DetailSectionChip(
    label: String,
    selected: Boolean,
    modified: Boolean,
    onClick: () -> Unit,
) {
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
            .padding(horizontal = 12.dp, vertical = 6.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = if (selected) {
                MaterialTheme.colorScheme.onSurface
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
        )
        if (modified) {
            Spacer(modifier = Modifier.width(6.dp))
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
private fun DetailSliderRow(
    label: String,
    value: Float,
    formattedValue: String,
    valueRange: ClosedFloatingPointRange<Float>,
    isModified: Boolean,
    onValuePreview: (Float) -> Unit,
    onValueCommit: () -> Unit,
) {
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

        Slider(
            value = value,
            onValueChange = onValuePreview,
            onValueChangeFinished = onValueCommit,
            valueRange = valueRange,
            colors = SliderDefaults.colors(
                thumbColor = MaterialTheme.colorScheme.onBackground,
                activeTrackColor = MaterialTheme.colorScheme.primary,
                inactiveTrackColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            ),
            modifier = Modifier
                .fillMaxWidth()
                .height(30.dp),
        )
    }
}
