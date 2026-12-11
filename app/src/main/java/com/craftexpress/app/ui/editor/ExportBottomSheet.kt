package com.craftexpress.app.ui.editor

import android.content.Intent
import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import com.craftexpress.app.R
import com.craftexpress.app.data.PhotoMetadataFormatter
import com.craftexpress.app.editing.color.ColorSpacePolicy
import com.craftexpress.app.editing.export.ExportColorSpace
import com.craftexpress.app.editing.export.ExportDimensionCalculator
import com.craftexpress.app.editing.export.ExportDynamicRange
import com.craftexpress.app.editing.export.ExportError
import com.craftexpress.app.editing.export.ExportFormat
import com.craftexpress.app.editing.export.ExportProgress
import com.craftexpress.app.editing.export.ExportResolution
import com.craftexpress.app.editing.export.ExportResult
import com.craftexpress.app.editing.export.ExportSettings
import com.craftexpress.app.editing.export.ExportStage
import com.craftexpress.app.editing.export.LinearDngWriter
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExportBottomSheet(
    exportState: ExportUiState,
    onDismiss: () -> Unit,
    onUpdateFormat: (ExportFormat) -> Unit,
    onUpdateQuality: (Int) -> Unit,
    onSelectOriginalResolution: () -> Unit,
    onSelectLongEdgeResolution: (Int) -> Unit,
    onSelectCustomResolutionMode: () -> Unit,
    onUpdateCustomWidth: (String) -> Unit,
    onUpdateCustomHeight: (String) -> Unit,
    onUpdateColorSpace: (ExportColorSpace) -> Unit,
    onUpdateIncludeMetadata: (Boolean) -> Unit,
    onUpdateIncludeLocation: (Boolean) -> Unit,
    onStartExport: () -> Unit,
    onCancelExport: () -> Unit,
    onUpdateDynamicRange: (ExportDynamicRange) -> Unit = {},
    isExternalEdit: Boolean = false,
    onReturnExternalEditResult: (ExportResult) -> Unit = {},
) {
    if (exportState is ExportUiState.Hidden) return

    ModalBottomSheet(
        onDismissRequest = {
            if (exportState !is ExportUiState.Exporting) {
                onDismiss()
            }
        },
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        contentColor = MaterialTheme.colorScheme.onSurface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(horizontal = 24.dp)
                .padding(bottom = 24.dp),
        ) {
            when (exportState) {
                ExportUiState.Hidden -> Unit
                is ExportUiState.Configuring -> ExportConfiguringContent(
                    state = exportState,
                    onUpdateFormat = onUpdateFormat,
                    onUpdateQuality = onUpdateQuality,
                    onSelectOriginalResolution = onSelectOriginalResolution,
                    onSelectLongEdgeResolution = onSelectLongEdgeResolution,
                    onSelectCustomResolutionMode = onSelectCustomResolutionMode,
                    onUpdateCustomWidth = onUpdateCustomWidth,
                    onUpdateCustomHeight = onUpdateCustomHeight,
                    onUpdateColorSpace = onUpdateColorSpace,
                    onUpdateDynamicRange = onUpdateDynamicRange,
                    onUpdateIncludeMetadata = onUpdateIncludeMetadata,
                    onUpdateIncludeLocation = onUpdateIncludeLocation,
                    onStartExport = onStartExport,
                    onDismiss = onDismiss,
                )
                is ExportUiState.Exporting -> ExportProgressContent(
                    progress = exportState.progress,
                    onCancel = onCancelExport,
                )
                is ExportUiState.Completed -> ExportCompletedContent(
                    result = exportState.result,
                    isExternalEdit = isExternalEdit,
                    onReturnExternalEditResult = { onReturnExternalEditResult(exportState.result) },
                    onDone = onDismiss,
                )
                is ExportUiState.Failed -> ExportFailedContent(
                    error = exportState.error,
                    onRetry = onStartExport,
                    onClose = onDismiss,
                )
            }
        }
    }
}

@Composable
private fun ExportConfiguringContent(
    state: ExportUiState.Configuring,
    onUpdateFormat: (ExportFormat) -> Unit,
    onUpdateQuality: (Int) -> Unit,
    onSelectOriginalResolution: () -> Unit,
    onSelectLongEdgeResolution: (Int) -> Unit,
    onSelectCustomResolutionMode: () -> Unit,
    onUpdateCustomWidth: (String) -> Unit,
    onUpdateCustomHeight: (String) -> Unit,
    onUpdateColorSpace: (ExportColorSpace) -> Unit,
    onUpdateDynamicRange: (ExportDynamicRange) -> Unit,
    onUpdateIncludeMetadata: (Boolean) -> Unit,
    onUpdateIncludeLocation: (Boolean) -> Unit,
    onStartExport: () -> Unit,
    onDismiss: () -> Unit,
) {
    val settings = state.settings
    val longEdge2048 = ExportDimensionCalculator.scaleForLongEdge(state.sourceWidth, state.sourceHeight, 2048)
    val longEdge1080 = ExportDimensionCalculator.scaleForLongEdge(state.sourceWidth, state.sourceHeight, 1080)
    val resolvedOutputDims = ExportDimensionCalculator.resolveOutputDimensions(
        sourceWidth = state.sourceWidth,
        sourceHeight = state.sourceHeight,
        resolution = settings.resolution,
    )

    Text(
        text = stringResource(id = R.string.export_sheet_title),
        style = MaterialTheme.typography.titleMedium,
        color = MaterialTheme.colorScheme.onSurface,
    )
    Spacer(modifier = Modifier.height(16.dp))

    // Format selector
    SectionLabel(text = stringResource(id = R.string.export_label_format))
    Spacer(modifier = Modifier.height(8.dp))
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        val formatLocked = settings.dynamicRange != ExportDynamicRange.SDR_8BIT
        ExportFormat.entries.forEach { format ->
            val enabled = when (settings.dynamicRange) {
                ExportDynamicRange.SDR_8BIT -> true
                ExportDynamicRange.ULTRA_HDR -> format == ExportFormat.JPEG
                ExportDynamicRange.HDR_10BIT -> false
            }
            ChoicePill(
                label = if (settings.dynamicRange == ExportDynamicRange.HDR_10BIT && format == ExportFormat.JPEG) {
                    "HEIC"
                } else {
                    format.name
                },
                selected = if (formatLocked) format == ExportFormat.JPEG else settings.format == format,
                enabled = enabled,
                onClick = { onUpdateFormat(format) },
                modifier = Modifier.weight(1f),
            )
        }
    }

    Spacer(modifier = Modifier.height(16.dp))

    // Quality / Linear DNG estimate
    if (settings.format == ExportFormat.DNG) {
        val estimatedDngBytes = LinearDngWriter.estimateFileSizeBytes(
            width = resolvedOutputDims.first,
            height = resolvedOutputDims.second,
        )
        val estimatedSizeText = PhotoMetadataFormatter.formatFileSize(estimatedDngBytes) ?: ""
        Text(
            text = stringResource(id = R.string.export_dng_note, estimatedSizeText),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(modifier = Modifier.height(8.dp))
    } else if (settings.format.supportsQuality) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SectionLabel(text = stringResource(id = R.string.export_label_quality))
            Text(
                text = "${settings.quality}%",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
            )
        }
        Slider(
            value = settings.quality.toFloat(),
            onValueChange = { onUpdateQuality(it.roundToInt()) },
            valueRange = ExportSettings.MIN_QUALITY.toFloat()..ExportSettings.MAX_QUALITY.toFloat(),
            colors = SliderDefaults.colors(
                thumbColor = MaterialTheme.colorScheme.onBackground,
                activeTrackColor = MaterialTheme.colorScheme.primary,
                inactiveTrackColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            ),
        )
    } else {
        Text(
            text = stringResource(id = R.string.export_lossless_note),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(modifier = Modifier.height(8.dp))
    }

    Spacer(modifier = Modifier.height(12.dp))

    // Resolution
    SectionLabel(text = stringResource(id = R.string.export_label_resolution))
    Spacer(modifier = Modifier.height(8.dp))
    val isOriginal = settings.resolution is ExportResolution.Original
    val is2048 = settings.resolution == ExportResolution.Custom(longEdge2048.first, longEdge2048.second) &&
        !isOriginal && (state.sourceWidth > 2048 || state.sourceHeight > 2048)
    val is1080 = settings.resolution == ExportResolution.Custom(longEdge1080.first, longEdge1080.second) &&
        !isOriginal && (state.sourceWidth > 1080 || state.sourceHeight > 1080)
    val isCustom = !isOriginal && !is2048 && !is1080

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        ChoicePill(
            label = stringResource(
                id = R.string.export_resolution_original,
                state.sourceWidth,
                state.sourceHeight,
            ),
            selected = isOriginal,
            onClick = onSelectOriginalResolution,
            modifier = Modifier.fillMaxWidth(),
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (state.sourceWidth > 2048 || state.sourceHeight > 2048) {
                ChoicePill(
                    label = stringResource(id = R.string.export_resolution_2048),
                    selected = is2048,
                    onClick = { onSelectLongEdgeResolution(2048) },
                    modifier = Modifier.weight(1f),
                )
            }
            if (state.sourceWidth > 1080 || state.sourceHeight > 1080) {
                ChoicePill(
                    label = stringResource(id = R.string.export_resolution_1080),
                    selected = is1080,
                    onClick = { onSelectLongEdgeResolution(1080) },
                    modifier = Modifier.weight(1f),
                )
            }
            ChoicePill(
                label = stringResource(id = R.string.export_resolution_custom),
                selected = isCustom,
                onClick = onSelectCustomResolutionMode,
                modifier = Modifier.weight(1f),
            )
        }
    }

    if (settings.resolution is ExportResolution.Custom) {
        Spacer(modifier = Modifier.height(10.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            OutlinedTextField(
                value = state.customWidthText,
                onValueChange = onUpdateCustomWidth,
                label = { Text(text = stringResource(id = R.string.export_custom_width)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.weight(1f),
            )
            OutlinedTextField(
                value = state.customHeightText,
                onValueChange = onUpdateCustomHeight,
                label = { Text(text = stringResource(id = R.string.export_custom_height)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.weight(1f),
            )
        }
    }

    Spacer(modifier = Modifier.height(16.dp))

    // Color Space
    SectionLabel(text = stringResource(id = R.string.export_label_color_space))
    Spacer(modifier = Modifier.height(8.dp))
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        ExportColorSpace.entries.forEach { space ->
            val labelRes = when (space) {
                ExportColorSpace.PRESERVE_SOURCE -> R.string.export_color_space_source
                ExportColorSpace.SRGB -> R.string.export_color_space_srgb
                ExportColorSpace.DISPLAY_P3 -> R.string.export_color_space_p3
            }
            ChoicePill(
                label = stringResource(id = labelRes),
                selected = settings.colorSpace == space,
                onClick = { onUpdateColorSpace(space) },
                modifier = Modifier.weight(1f),
            )
        }
    }
    val colorDecision = ColorSpacePolicy.resolveExportColorDecision(
        source = state.sourceColorSpace,
        requested = settings.colorSpace,
        format = settings.format,
        apiLevel = Build.VERSION.SDK_INT,
    )
    Spacer(modifier = Modifier.height(6.dp))
    Text(
        text = stringResource(
            id = if (colorDecision.requiresColorConversion) {
                R.string.export_color_space_converting
            } else {
                R.string.export_color_space_status
            },
            state.sourceColorSpace.displayLabel,
            colorDecision.targetWorkingColorSpace.displayLabel,
        ),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    if (colorDecision.hasWebpLegacyIccCaveat) {
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = stringResource(id = R.string.export_color_space_webp_legacy_warning),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }

    Spacer(modifier = Modifier.height(16.dp))

    // Dynamic Range selector (SDR / Ultra HDR Gainmap / 10-bit HDR HEIC)
    SectionLabel(text = stringResource(id = R.string.export_label_dynamic_range))
    Spacer(modifier = Modifier.height(8.dp))
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        ExportDynamicRange.entries.forEach { range ->
            val enabled = if (settings.format == ExportFormat.DNG) {
                range == ExportDynamicRange.SDR_8BIT
            } else {
                when (range) {
                    ExportDynamicRange.SDR_8BIT -> true
                    ExportDynamicRange.ULTRA_HDR -> state.ultraHdrSupported
                    ExportDynamicRange.HDR_10BIT -> state.hdr10BitSupported
                }
            }
            val labelRes = when (range) {
                ExportDynamicRange.SDR_8BIT -> R.string.export_dynamic_range_sdr
                ExportDynamicRange.ULTRA_HDR -> R.string.export_dynamic_range_ultra_hdr
                ExportDynamicRange.HDR_10BIT -> R.string.export_dynamic_range_hdr10
            }
            ChoicePill(
                label = stringResource(id = labelRes),
                selected = settings.dynamicRange == range,
                enabled = enabled,
                onClick = { onUpdateDynamicRange(range) },
                modifier = Modifier.weight(1f),
            )
        }
    }
    val rangeNoteRes = when {
        settings.format == ExportFormat.DNG -> R.string.export_dng_dynamic_range_note
        settings.dynamicRange == ExportDynamicRange.ULTRA_HDR -> R.string.export_dynamic_range_ultra_hdr_note
        settings.dynamicRange == ExportDynamicRange.HDR_10BIT -> R.string.export_dynamic_range_hdr10_note
        !state.ultraHdrSupported -> R.string.export_dynamic_range_ultra_hdr_unavailable
        !state.hdr10BitSupported -> R.string.export_dynamic_range_hdr10_unavailable
        else -> null
    }
    if (rangeNoteRes != null) {
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = stringResource(id = rangeNoteRes),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }

    Spacer(modifier = Modifier.height(16.dp))
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    Spacer(modifier = Modifier.height(8.dp))

    // Metadata & Privacy toggles
    ToggleRow(
        title = stringResource(id = R.string.export_label_metadata),
        subtitle = stringResource(id = R.string.export_label_metadata_summary),
        checked = settings.includeMetadata,
        enabled = true,
        onCheckedChange = onUpdateIncludeMetadata,
    )
    ToggleRow(
        title = stringResource(id = R.string.export_label_location),
        subtitle = stringResource(id = R.string.export_label_location_summary),
        checked = settings.includeLocationMetadata,
        enabled = settings.includeMetadata,
        onCheckedChange = onUpdateIncludeLocation,
    )

    Spacer(modifier = Modifier.height(16.dp))
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.End,
    ) {
        TextButton(onClick = onDismiss) {
            Text(text = stringResource(id = R.string.export_action_cancel))
        }
        Spacer(modifier = Modifier.width(8.dp))
        Button(
            onClick = onStartExport,
            shape = RoundedCornerShape(8.dp),
        ) {
            Text(text = stringResource(id = R.string.export_action_start))
        }
    }
}

@Composable
private fun ExportProgressContent(
    progress: ExportProgress,
    onCancel: () -> Unit,
) {
    val stageTextRes = when (progress.stage) {
        ExportStage.DECODING -> R.string.export_stage_decoding
        ExportStage.PROCESSING -> R.string.export_stage_processing
        ExportStage.ENCODING -> R.string.export_stage_encoding
        ExportStage.WRITING_METADATA -> R.string.export_stage_metadata
        ExportStage.SAVING -> R.string.export_stage_saving
    }
    val percent = (progress.fraction.coerceIn(0f, 1f) * 100f).roundToInt()

    Text(
        text = stringResource(id = R.string.export_sheet_title),
        style = MaterialTheme.typography.titleMedium,
    )
    Spacer(modifier = Modifier.height(16.dp))
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = stringResource(id = stageTextRes),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = "$percent%",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.primary,
        )
    }
    Spacer(modifier = Modifier.height(10.dp))
    LinearProgressIndicator(
        progress = { progress.fraction.coerceIn(0f, 1f) },
        modifier = Modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.primary,
        trackColor = MaterialTheme.colorScheme.surfaceContainerHigh,
    )
    Spacer(modifier = Modifier.height(20.dp))
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.End,
    ) {
        TextButton(onClick = onCancel) {
            Text(text = stringResource(id = R.string.export_action_cancel))
        }
    }
}

@Composable
private fun ExportCompletedContent(
    result: ExportResult,
    isExternalEdit: Boolean,
    onReturnExternalEditResult: () -> Unit,
    onDone: () -> Unit,
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val sizeText = PhotoMetadataFormatter.formatFileSize(result.sizeBytes)
    val dimsText = "${result.width} × ${result.height}"
    val colorSpaceLabel = when (result.outputColorSpace) {
        ExportColorSpace.DISPLAY_P3 -> stringResource(id = R.string.export_color_space_p3)
        ExportColorSpace.SRGB, ExportColorSpace.PRESERVE_SOURCE ->
            stringResource(id = R.string.export_color_space_srgb)
    }
    val formatLabel = if (result.dynamicRange == ExportDynamicRange.HDR_10BIT) {
        "HEIC"
    } else {
        result.format.name
    }
    val rangeTag = result.dynamicRange.takeIf { it != ExportDynamicRange.SDR_8BIT }?.label
    val summaryDetails = listOfNotNull(formatLabel, rangeTag, dimsText, sizeText, colorSpaceLabel)
        .joinToString(" · ")

    Text(
        text = stringResource(id = R.string.export_completed_title),
        style = MaterialTheme.typography.titleMedium,
    )
    Spacer(modifier = Modifier.height(6.dp))
    Text(
        text = stringResource(id = R.string.export_completed_summary),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Spacer(modifier = Modifier.height(12.dp))
    Text(
        text = result.displayName,
        style = MaterialTheme.typography.titleSmall,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
    Spacer(modifier = Modifier.height(4.dp))
    Text(
        text = summaryDetails,
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    if (result.wasColorConverted) {
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = stringResource(
                id = R.string.export_completed_converted_note,
                result.sourceColorSpace.displayLabel,
            ),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    if (result.hasIccEmbeddingCaveat) {
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = stringResource(id = R.string.export_color_space_webp_legacy_warning),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    Spacer(modifier = Modifier.height(20.dp))
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.End,
    ) {
        OutlinedButton(
            onClick = {
                val shareUri = result.exportedUri.toUri()
                val sendIntent = Intent(Intent.ACTION_SEND).apply {
                    type = if (result.dynamicRange == ExportDynamicRange.HDR_10BIT) {
                        "image/heic"
                    } else {
                        result.format.mimeType
                    }
                    putExtra(Intent.EXTRA_STREAM, shareUri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                val chooser = Intent.createChooser(
                    sendIntent,
                    resources.getString(R.string.export_share_chooser_title),
                )
                context.startActivity(chooser)
            },
            shape = RoundedCornerShape(8.dp),
        ) {
            Icon(
                painter = painterResource(id = R.drawable.ic_share),
                contentDescription = null,
                modifier = Modifier.size(16.dp),
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(text = stringResource(id = R.string.export_action_share))
        }
        Spacer(modifier = Modifier.width(10.dp))
        if (isExternalEdit && result.externalResultUri != null) {
            Button(
                onClick = onReturnExternalEditResult,
                shape = RoundedCornerShape(8.dp),
            ) {
                Text(text = stringResource(id = R.string.export_action_return_to_app))
            }
        } else {
            Button(
                onClick = onDone,
                shape = RoundedCornerShape(8.dp),
            ) {
                Text(text = stringResource(id = R.string.export_action_done))
            }
        }
    }
}

@Composable
private fun ExportFailedContent(
    error: ExportError,
    onRetry: () -> Unit,
    onClose: () -> Unit,
) {
    val detailRes = when (error) {
        ExportError.SOURCE_UNREADABLE -> R.string.export_error_unreadable
        ExportError.UNSUPPORTED_FORMAT -> R.string.export_error_unsupported
        ExportError.DECODE_FAILED -> R.string.export_error_decode
        ExportError.OUT_OF_MEMORY -> R.string.export_error_memory
        ExportError.ENCODE_FAILED -> R.string.export_error_encode
        ExportError.STORAGE_FAILED -> R.string.export_error_storage
    }

    Text(
        text = stringResource(id = R.string.export_error_title),
        style = MaterialTheme.typography.titleMedium,
        color = MaterialTheme.colorScheme.error,
    )
    Spacer(modifier = Modifier.height(8.dp))
    Text(
        text = stringResource(id = detailRes),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Spacer(modifier = Modifier.height(20.dp))
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.End,
    ) {
        TextButton(onClick = onClose) {
            Text(text = stringResource(id = R.string.export_action_close))
        }
        Spacer(modifier = Modifier.width(8.dp))
        OutlinedButton(
            onClick = onRetry,
            shape = RoundedCornerShape(8.dp),
        ) {
            Text(text = stringResource(id = R.string.editor_retry))
        }
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun ChoicePill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val bg = if (selected) {
        MaterialTheme.colorScheme.primaryContainer
    } else {
        MaterialTheme.colorScheme.surfaceContainerHigh
    }
    val baseFg = if (selected) {
        MaterialTheme.colorScheme.onPrimaryContainer
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }
    val fg = if (enabled) baseFg else baseFg.copy(alpha = 0.40f)

    Text(
        text = label,
        style = MaterialTheme.typography.labelMedium,
        color = fg,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(if (enabled) bg else bg.copy(alpha = 0.55f))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
    )
}

@Composable
private fun ToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    enabled: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(end = 16.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                color = if (enabled) {
                    MaterialTheme.colorScheme.onSurface
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                },
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(
                    alpha = if (enabled) 1f else 0.5f,
                ),
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            enabled = enabled,
        )
    }
}
