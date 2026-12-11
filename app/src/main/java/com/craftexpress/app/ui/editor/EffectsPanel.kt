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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.craftexpress.app.R
import com.craftexpress.app.editing.effects.EffectsAdjustments
import kotlin.math.roundToInt

private enum class EffectsSection {
    PRESENCE,
    FILM_FX,
}

private enum class FilmFxSubTool {
    VIGNETTE,
    GRAIN,
    GLOW,
}

/**
 * Presence (Texture, Clarity, Dehaze) & Film FX (Vignette, Grain, Glow) darkroom panel.
 */
@Composable
fun EffectsPanel(
    effects: EffectsAdjustments,
    onPreviewEffects: (EffectsAdjustments) -> Unit,
    onCommitGesture: () -> Unit,
    onResetPresence: () -> Unit,
    onResetFilmFx: () -> Unit,
    onResetAllEffects: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val valid = effects.validated()
    var activeSection by rememberSaveable { mutableStateOf(EffectsSection.PRESENCE) }
    var activeFilmTool by rememberSaveable { mutableStateOf(FilmFxSubTool.VIGNETTE) }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 8.dp),
    ) {
        // Presence / Film FX tabs + Reset / Reset all
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                EffectsSectionChip(
                    label = stringResource(id = R.string.editor_effects_tab_presence),
                    selected = activeSection == EffectsSection.PRESENCE,
                    modified = valid.hasPresenceChanges,
                    onClick = { activeSection = EffectsSection.PRESENCE },
                )
                EffectsSectionChip(
                    label = stringResource(id = R.string.editor_effects_tab_film_fx),
                    selected = activeSection == EffectsSection.FILM_FX,
                    modified = valid.hasFilmFxChanges,
                    onClick = { activeSection = EffectsSection.FILM_FX },
                )
            }

            val sectionModified = when (activeSection) {
                EffectsSection.PRESENCE -> valid.hasPresenceChanges
                EffectsSection.FILM_FX -> valid.hasFilmFxChanges
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(
                    onClick = {
                        when (activeSection) {
                            EffectsSection.PRESENCE -> onResetPresence()
                            EffectsSection.FILM_FX -> onResetFilmFx()
                        }
                    },
                    enabled = sectionModified,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                ) {
                    Text(
                        text = stringResource(id = R.string.editor_effects_reset),
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
                if (!valid.isIdentity && !sectionModified) {
                    TextButton(
                        onClick = onResetAllEffects,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                    ) {
                        Text(
                            text = stringResource(id = R.string.editor_effects_reset_all),
                            style = MaterialTheme.typography.labelMedium,
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(6.dp))

        when (activeSection) {
            EffectsSection.PRESENCE -> {
                EffectsSliderRow(
                    label = stringResource(id = R.string.editor_effects_texture),
                    value = valid.texture,
                    formattedValue = formatSignedInt(valid.texture),
                    valueRange = EffectsAdjustments.MIN_SIGNED..EffectsAdjustments.MAX_SIGNED,
                    sliderKey = "effects_texture",
                    hasCenterTick = true,
                    isModified = valid.texture != 0f,
                    onValuePreview = { onPreviewEffects(valid.copy(texture = it.roundToInt().toFloat())) },
                    onValueCommit = onCommitGesture,
                )
                EffectsSliderRow(
                    label = stringResource(id = R.string.editor_effects_clarity),
                    value = valid.clarity,
                    formattedValue = formatSignedInt(valid.clarity),
                    valueRange = EffectsAdjustments.MIN_SIGNED..EffectsAdjustments.MAX_SIGNED,
                    sliderKey = "effects_clarity",
                    hasCenterTick = true,
                    isModified = valid.clarity != 0f,
                    onValuePreview = { onPreviewEffects(valid.copy(clarity = it.roundToInt().toFloat())) },
                    onValueCommit = onCommitGesture,
                )
                EffectsSliderRow(
                    label = stringResource(id = R.string.editor_effects_dehaze),
                    value = valid.dehaze,
                    formattedValue = formatSignedInt(valid.dehaze),
                    valueRange = EffectsAdjustments.MIN_SIGNED..EffectsAdjustments.MAX_SIGNED,
                    sliderKey = "effects_dehaze",
                    hasCenterTick = true,
                    isModified = valid.dehaze != 0f,
                    onValuePreview = { onPreviewEffects(valid.copy(dehaze = it.roundToInt().toFloat())) },
                    onValueCommit = onCommitGesture,
                )
            }
            EffectsSection.FILM_FX -> {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    EffectsSectionChip(
                        label = stringResource(id = R.string.editor_effects_fx_vignette),
                        selected = activeFilmTool == FilmFxSubTool.VIGNETTE,
                        modified = valid.hasVignette,
                        onClick = { activeFilmTool = FilmFxSubTool.VIGNETTE },
                    )
                    EffectsSectionChip(
                        label = stringResource(id = R.string.editor_effects_fx_grain),
                        selected = activeFilmTool == FilmFxSubTool.GRAIN,
                        modified = valid.hasGrain,
                        onClick = { activeFilmTool = FilmFxSubTool.GRAIN },
                    )
                    EffectsSectionChip(
                        label = stringResource(id = R.string.editor_effects_fx_glow),
                        selected = activeFilmTool == FilmFxSubTool.GLOW,
                        modified = valid.hasGlow,
                        onClick = { activeFilmTool = FilmFxSubTool.GLOW },
                    )
                }

                Spacer(modifier = Modifier.height(6.dp))

                when (activeFilmTool) {
                    FilmFxSubTool.VIGNETTE -> {
                        EffectsSliderRow(
                            label = stringResource(id = R.string.editor_effects_amount),
                            value = valid.vignetteAmount,
                            formattedValue = formatSignedInt(valid.vignetteAmount),
                            valueRange = EffectsAdjustments.MIN_SIGNED..EffectsAdjustments.MAX_SIGNED,
                            sliderKey = "effects_vignette_amount",
                            hasCenterTick = true,
                            isModified = valid.vignetteAmount != 0f,
                            onValuePreview = {
                                onPreviewEffects(valid.copy(vignetteAmount = it.roundToInt().toFloat()))
                            },
                            onValueCommit = onCommitGesture,
                        )
                        EffectsSliderRow(
                            label = stringResource(id = R.string.editor_effects_midpoint),
                            value = valid.vignetteMidpoint,
                            formattedValue = valid.vignetteMidpoint.roundToInt().toString(),
                            valueRange = EffectsAdjustments.MIN_UNSIGNED..EffectsAdjustments.MAX_UNSIGNED,
                            sliderKey = "effects_vignette_midpoint",
                            hasCenterTick = false,
                            isModified = valid.vignetteMidpoint != EffectsAdjustments.DEFAULT_VIGNETTE_MIDPOINT,
                            onValuePreview = {
                                onPreviewEffects(valid.copy(vignetteMidpoint = it.roundToInt().toFloat()))
                            },
                            onValueCommit = onCommitGesture,
                        )
                        EffectsSliderRow(
                            label = stringResource(id = R.string.editor_effects_feather),
                            value = valid.vignetteFeather,
                            formattedValue = valid.vignetteFeather.roundToInt().toString(),
                            valueRange = EffectsAdjustments.MIN_UNSIGNED..EffectsAdjustments.MAX_UNSIGNED,
                            sliderKey = "effects_vignette_feather",
                            hasCenterTick = false,
                            isModified = valid.vignetteFeather != EffectsAdjustments.DEFAULT_VIGNETTE_FEATHER,
                            onValuePreview = {
                                onPreviewEffects(valid.copy(vignetteFeather = it.roundToInt().toFloat()))
                            },
                            onValueCommit = onCommitGesture,
                        )
                    }
                    FilmFxSubTool.GRAIN -> {
                        EffectsSliderRow(
                            label = stringResource(id = R.string.editor_effects_amount),
                            value = valid.grainAmount,
                            formattedValue = valid.grainAmount.roundToInt().toString(),
                            valueRange = EffectsAdjustments.MIN_UNSIGNED..EffectsAdjustments.MAX_UNSIGNED,
                            sliderKey = "effects_grain_amount",
                            hasCenterTick = false,
                            isModified = valid.grainAmount > 0f,
                            onValuePreview = {
                                onPreviewEffects(valid.copy(grainAmount = it.roundToInt().toFloat()))
                            },
                            onValueCommit = onCommitGesture,
                        )
                        EffectsSliderRow(
                            label = stringResource(id = R.string.editor_effects_size),
                            value = valid.grainSize,
                            formattedValue = valid.grainSize.roundToInt().toString(),
                            valueRange = EffectsAdjustments.MIN_UNSIGNED..EffectsAdjustments.MAX_UNSIGNED,
                            sliderKey = "effects_grain_size",
                            hasCenterTick = false,
                            isModified = valid.grainSize != EffectsAdjustments.DEFAULT_GRAIN_SIZE,
                            onValuePreview = {
                                onPreviewEffects(valid.copy(grainSize = it.roundToInt().toFloat()))
                            },
                            onValueCommit = onCommitGesture,
                        )
                    }
                    FilmFxSubTool.GLOW -> {
                        EffectsSliderRow(
                            label = stringResource(id = R.string.editor_effects_amount),
                            value = valid.glowAmount,
                            formattedValue = valid.glowAmount.roundToInt().toString(),
                            valueRange = EffectsAdjustments.MIN_UNSIGNED..EffectsAdjustments.MAX_UNSIGNED,
                            sliderKey = "effects_glow_amount",
                            hasCenterTick = false,
                            isModified = valid.glowAmount > 0f,
                            onValuePreview = {
                                onPreviewEffects(valid.copy(glowAmount = it.roundToInt().toFloat()))
                            },
                            onValueCommit = onCommitGesture,
                        )
                        EffectsSliderRow(
                            label = stringResource(id = R.string.editor_effects_radius),
                            value = valid.glowRadius,
                            formattedValue = valid.glowRadius.roundToInt().toString(),
                            valueRange = EffectsAdjustments.MIN_UNSIGNED..EffectsAdjustments.MAX_UNSIGNED,
                            sliderKey = "effects_glow_radius",
                            hasCenterTick = false,
                            isModified = valid.glowRadius != EffectsAdjustments.DEFAULT_GLOW_RADIUS,
                            onValuePreview = {
                                onPreviewEffects(valid.copy(glowRadius = it.roundToInt().toFloat()))
                            },
                            onValueCommit = onCommitGesture,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun EffectsSectionChip(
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
private fun EffectsSliderRow(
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

private fun formatSignedInt(value: Float): String {
    val intVal = value.roundToInt()
    return if (intVal > 0) "+$intVal" else intVal.toString()
}
