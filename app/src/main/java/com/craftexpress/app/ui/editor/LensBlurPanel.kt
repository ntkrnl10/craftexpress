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
import com.craftexpress.app.editing.depth.BokehApertureShape
import com.craftexpress.app.editing.depth.LensBlurAdjustments
import kotlin.math.roundToInt

/**
 * Darkroom Optical Depth Lens Blur panel for Circle of Confusion bokeh,
 * focal plane selection, focus range, specular bokeh boost, and depth map preview.
 */
@Composable
fun LensBlurPanel(
    lensBlur: LensBlurAdjustments,
    isEstimatingDepth: Boolean,
    showDepthMapOverlay: Boolean,
    depthBackendLabel: String?,
    onPreviewLensBlur: (LensBlurAdjustments) -> Unit,
    onCommitLensBlur: () -> Unit,
    onSelectApertureShape: (BokehApertureShape) -> Unit,
    onToggleDepthMapOverlay: () -> Unit,
    onResetLensBlur: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val valid = lensBlur.validated()

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 6.dp)
            .testTag("lens_blur_panel"),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(id = R.string.editor_category_lens_blur),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (isEstimatingDepth) {
                        CircularProgressIndicator(
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(12.dp),
                        )
                        Text(
                            text = stringResource(id = R.string.editor_lens_blur_estimating),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else {
                        val hintText = if (depthBackendLabel != null) {
                            "${stringResource(id = R.string.editor_lens_blur_tap_hint)} • $depthBackendLabel"
                        } else {
                            stringResource(id = R.string.editor_lens_blur_tap_hint)
                        }
                        Text(
                            text = hintText,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                FilterChip(
                    selected = showDepthMapOverlay,
                    onClick = onToggleDepthMapOverlay,
                    enabled = !isEstimatingDepth,
                    label = {
                        Text(
                            text = stringResource(id = R.string.editor_lens_blur_depth_map),
                            style = MaterialTheme.typography.labelSmall,
                        )
                    },
                    modifier = Modifier.testTag("lens_blur_depth_map_toggle"),
                )
                TextButton(
                    onClick = onResetLensBlur,
                    enabled = !valid.isDefault,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                    modifier = Modifier.testTag("lens_blur_reset_button"),
                ) {
                    Text(
                        text = stringResource(id = R.string.editor_lens_blur_reset),
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
            }
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 220.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            LensBlurSliderRow(
                label = stringResource(id = R.string.editor_lens_blur_blur_amount),
                value = valid.blurAmount,
                valueText = valid.blurAmount.roundToInt().toString(),
                valueRange = LensBlurAdjustments.MIN_PERCENT..LensBlurAdjustments.MAX_PERCENT,
                onValueChange = { value ->
                    onPreviewLensBlur(valid.copy(blurAmount = value))
                },
                onValueChangeFinished = onCommitLensBlur,
                sliderTag = "lens_blur_blur_amount_slider",
            )

            LensBlurSliderRow(
                label = stringResource(id = R.string.editor_lens_blur_focal_plane),
                value = valid.focalDepth * 100f,
                valueText = (valid.focalDepth * 100f).roundToInt().toString(),
                valueRange = LensBlurAdjustments.MIN_PERCENT..LensBlurAdjustments.MAX_PERCENT,
                onValueChange = { value ->
                    onPreviewLensBlur(
                        valid.copy(
                            focalDepth = (value / 100f).coerceIn(
                                LensBlurAdjustments.MIN_DEPTH,
                                LensBlurAdjustments.MAX_DEPTH,
                            ),
                            focusPointX = null,
                            focusPointY = null,
                        ),
                    )
                },
                onValueChangeFinished = onCommitLensBlur,
                sliderTag = "lens_blur_focal_plane_slider",
            )

            LensBlurSliderRow(
                label = stringResource(id = R.string.editor_lens_blur_focus_range),
                value = valid.focusRange,
                valueText = valid.focusRange.roundToInt().toString(),
                valueRange = LensBlurAdjustments.MIN_PERCENT..LensBlurAdjustments.MAX_PERCENT,
                onValueChange = { value ->
                    onPreviewLensBlur(valid.copy(focusRange = value))
                },
                onValueChangeFinished = onCommitLensBlur,
                sliderTag = "lens_blur_focus_range_slider",
            )

            LensBlurSliderRow(
                label = stringResource(id = R.string.editor_lens_blur_bokeh_boost),
                value = valid.bokehBoost,
                valueText = valid.bokehBoost.roundToInt().toString(),
                valueRange = LensBlurAdjustments.MIN_PERCENT..LensBlurAdjustments.MAX_PERCENT,
                onValueChange = { value ->
                    onPreviewLensBlur(valid.copy(bokehBoost = value))
                },
                onValueChangeFinished = onCommitLensBlur,
                sliderTag = "lens_blur_bokeh_boost_slider",
            )

            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = stringResource(id = R.string.editor_lens_blur_aperture_shape),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                items(BokehApertureShape.entries) { shape ->
                    FilterChip(
                        selected = valid.apertureShape == shape,
                        onClick = { onSelectApertureShape(shape) },
                        label = {
                            Text(
                                text = stringResource(id = apertureShapeLabelRes(shape)),
                                style = MaterialTheme.typography.labelSmall,
                            )
                        },
                        modifier = Modifier.testTag(apertureShapeTestTag(shape)),
                    )
                }
            }
        }
    }
}

@Composable
private fun LensBlurSliderRow(
    label: String,
    value: Float,
    valueText: String,
    valueRange: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit,
    onValueChangeFinished: () -> Unit,
    sliderTag: String,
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
            colors = SliderDefaults.colors(
                thumbColor = MaterialTheme.colorScheme.primary,
                activeTrackColor = MaterialTheme.colorScheme.primary,
                inactiveTrackColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            ),
            modifier = Modifier
                .weight(1f)
                .height(28.dp)
                .testTag(sliderTag),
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

private fun apertureShapeLabelRes(shape: BokehApertureShape): Int = when (shape) {
    BokehApertureShape.CIRCULAR -> R.string.editor_lens_blur_aperture_circular
    BokehApertureShape.HEXAGONAL -> R.string.editor_lens_blur_aperture_hexagonal
    BokehApertureShape.OCTAGONAL -> R.string.editor_lens_blur_aperture_octagonal
}

private fun apertureShapeTestTag(shape: BokehApertureShape): String = when (shape) {
    BokehApertureShape.CIRCULAR -> "lens_blur_aperture_circular"
    BokehApertureShape.HEXAGONAL -> "lens_blur_aperture_hexagonal"
    BokehApertureShape.OCTAGONAL -> "lens_blur_aperture_octagonal"
}
