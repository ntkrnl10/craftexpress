package com.craftexpress.app.ui.editor

import android.graphics.Bitmap
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.craftexpress.app.R
import com.craftexpress.app.editing.presets.PhotoPreset
import com.craftexpress.app.editing.presets.PresetGroup
import kotlin.math.roundToInt

private enum class PresetFilter {
    ALL,
    BUILT_IN,
    USER,
}

/**
 * Darkroom Presets panel: curated built-in looks, user-saved presets with live tiny
 * thumbnail previews, Amount strength blending slider, Save/Rename/Delete dialogs,
 * and SAF JSON import/export triggers.
 */
@Composable
fun PresetsPanel(
    presets: List<PhotoPreset>,
    activePresetId: String?,
    activePresetAmount: Float,
    thumbnails: Map<String, Bitmap>,
    onSelectPreset: (PhotoPreset) -> Unit,
    onPreviewAmount: (Float) -> Unit,
    onCommitAmount: () -> Unit,
    onCreatePreset: (name: String, includedGroups: Set<PresetGroup>) -> Unit,
    onRenamePreset: (presetId: String, newName: String) -> Unit,
    onDeletePreset: (presetId: String) -> Unit,
    onExportPreset: (PhotoPreset) -> Unit,
    onImportPresetClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var activeFilter by rememberSaveable { mutableStateOf(PresetFilter.ALL) }
    var showCreateDialog by rememberSaveable { mutableStateOf(false) }
    var renameTargetId by rememberSaveable { mutableStateOf<String?>(null) }
    var deleteTargetId by rememberSaveable { mutableStateOf<String?>(null) }

    val filteredPresets = remember(presets, activeFilter) {
        when (activeFilter) {
            PresetFilter.ALL -> presets
            PresetFilter.BUILT_IN -> presets.filter { it.isBuiltIn }
            PresetFilter.USER -> presets.filter { !it.isBuiltIn }
        }
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = stringResource(id = R.string.editor_presets_title),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )

            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(
                    onClick = onImportPresetClick,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                    modifier = Modifier.testTag("presets_import_button"),
                ) {
                    Text(
                        text = stringResource(id = R.string.editor_presets_import),
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
                TextButton(
                    onClick = { showCreateDialog = true },
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                    modifier = Modifier.testTag("presets_save_button"),
                ) {
                    Text(
                        text = stringResource(id = R.string.editor_presets_save),
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            PresetFilterChip(
                label = stringResource(id = R.string.editor_presets_filter_all),
                selected = activeFilter == PresetFilter.ALL,
                onClick = { activeFilter = PresetFilter.ALL },
            )
            PresetFilterChip(
                label = stringResource(id = R.string.editor_presets_filter_builtin),
                selected = activeFilter == PresetFilter.BUILT_IN,
                onClick = { activeFilter = PresetFilter.BUILT_IN },
            )
            PresetFilterChip(
                label = stringResource(id = R.string.editor_presets_filter_user),
                selected = activeFilter == PresetFilter.USER,
                onClick = { activeFilter = PresetFilter.USER },
            )
        }

        if (activePresetId != null) {
            Spacer(modifier = Modifier.height(6.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = stringResource(id = R.string.editor_presets_amount),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = "${activePresetAmount.roundToInt()}%",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            Slider(
                value = activePresetAmount.coerceIn(0f, 100f),
                onValueChange = onPreviewAmount,
                onValueChangeFinished = onCommitAmount,
                valueRange = 0f..100f,
                colors = SliderDefaults.colors(
                    thumbColor = MaterialTheme.colorScheme.onBackground,
                    activeTrackColor = MaterialTheme.colorScheme.primary,
                    inactiveTrackColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(28.dp),
            )
        }

        Spacer(modifier = Modifier.height(8.dp))

        if (filteredPresets.isEmpty() && activeFilter == PresetFilter.USER) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(82.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainer),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = stringResource(id = R.string.editor_presets_empty_user),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
            }
        } else {
            LazyRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("presets_card_list"),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(
                    items = filteredPresets,
                    key = { it.id },
                ) { preset ->
                    PresetCard(
                        preset = preset,
                        selected = preset.id == activePresetId,
                        thumbnail = thumbnails[preset.id],
                        onClick = { onSelectPreset(preset) },
                        onRenameClick = { renameTargetId = preset.id },
                        onExportClick = { onExportPreset(preset) },
                        onDeleteClick = { deleteTargetId = preset.id },
                    )
                }
            }
        }
    }

    if (showCreateDialog) {
        SavePresetDialog(
            onDismiss = { showCreateDialog = false },
            onConfirm = { name, groups ->
                showCreateDialog = false
                onCreatePreset(name, groups)
            },
        )
    }

    val renameTarget = renameTargetId?.let { id -> presets.firstOrNull { it.id == id } }
    if (renameTarget != null && !renameTarget.isBuiltIn) {
        RenamePresetDialog(
            currentName = renameTarget.name,
            onDismiss = { renameTargetId = null },
            onConfirm = { newName ->
                renameTargetId = null
                onRenamePreset(renameTarget.id, newName)
            },
        )
    }

    val deleteTarget = deleteTargetId?.let { id -> presets.firstOrNull { it.id == id } }
    if (deleteTarget != null && !deleteTarget.isBuiltIn) {
        AlertDialog(
            onDismissRequest = { deleteTargetId = null },
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            title = {
                Text(
                    text = stringResource(id = R.string.editor_presets_delete_dialog_title),
                    style = MaterialTheme.typography.titleMedium,
                )
            },
            text = {
                Text(
                    text = stringResource(id = R.string.editor_presets_delete_dialog_body, deleteTarget.name),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        deleteTargetId = null
                        onDeletePreset(deleteTarget.id)
                    },
                ) {
                    Text(
                        text = stringResource(id = R.string.editor_presets_confirm_delete),
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { deleteTargetId = null }) {
                    Text(text = stringResource(id = R.string.editor_presets_cancel))
                }
            },
        )
    }
}

@Composable
private fun PresetFilterChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val bg = if (selected) MaterialTheme.colorScheme.surfaceContainerHigh else Color.Transparent
    val borderColor = if (selected) MaterialTheme.colorScheme.outlineVariant else Color.Transparent
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(bg)
            .border(1.dp, borderColor, RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 5.dp),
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
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PresetCard(
    preset: PhotoPreset,
    selected: Boolean,
    thumbnail: Bitmap?,
    onClick: () -> Unit,
    onRenameClick: () -> Unit,
    onExportClick: () -> Unit,
    onDeleteClick: () -> Unit,
) {
    var menuExpanded by remember { mutableStateOf(false) }
    val borderColor = if (selected) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.outlineVariant
    }

    Column(
        modifier = Modifier
            .width(84.dp)
            .combinedClickable(
                onClick = onClick,
                onLongClick = { menuExpanded = true },
            ),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(64.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(MaterialTheme.colorScheme.surfaceContainer)
                .border(
                    width = if (selected) 2.dp else 1.dp,
                    color = borderColor,
                    shape = RoundedCornerShape(8.dp),
                ),
            contentAlignment = Alignment.Center,
        ) {
            if (thumbnail != null && !thumbnail.isRecycled) {
                val imageBitmap = remember(thumbnail) { thumbnail.asImageBitmap() }
                Image(
                    bitmap = imageBitmap,
                    contentDescription = preset.name,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                Text(
                    text = preset.name.take(2).uppercase(),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            if (!preset.isBuiltIn) {
                val optionsDescription = stringResource(id = R.string.editor_presets_more_options)
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(3.dp)
                        .size(20.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(MaterialTheme.colorScheme.background.copy(alpha = 0.72f))
                        .semantics { contentDescription = optionsDescription }
                        .clickable { menuExpanded = true },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "⋮",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onBackground,
                    )
                }
            }

            DropdownMenu(
                expanded = menuExpanded,
                onDismissRequest = { menuExpanded = false },
            ) {
                if (!preset.isBuiltIn) {
                    DropdownMenuItem(
                        text = { Text(stringResource(id = R.string.editor_presets_menu_rename)) },
                        onClick = {
                            menuExpanded = false
                            onRenameClick()
                        },
                    )
                }
                DropdownMenuItem(
                    text = { Text(stringResource(id = R.string.editor_presets_menu_export)) },
                    onClick = {
                        menuExpanded = false
                        onExportClick()
                    },
                )
                if (!preset.isBuiltIn) {
                    DropdownMenuItem(
                        text = {
                            Text(
                                text = stringResource(id = R.string.editor_presets_menu_delete),
                                color = MaterialTheme.colorScheme.error,
                            )
                        },
                        onClick = {
                            menuExpanded = false
                            onDeleteClick()
                        },
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(4.dp))

        Text(
            text = preset.name,
            style = MaterialTheme.typography.labelSmall,
            color = if (selected) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SavePresetDialog(
    onDismiss: () -> Unit,
    onConfirm: (name: String, includedGroups: Set<PresetGroup>) -> Unit,
) {
    var nameText by rememberSaveable { mutableStateOf("") }
    var selectedGroups by remember { mutableStateOf(PresetGroup.DEFAULT_INCLUDED_GROUPS) }
    val canSave = PhotoPreset.sanitizeName(nameText).isNotBlank() && selectedGroups.isNotEmpty()

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        title = {
            Text(
                text = stringResource(id = R.string.editor_presets_save_dialog_title),
                style = MaterialTheme.typography.titleMedium,
            )
        },
        text = {
            Column(modifier = Modifier.fillMaxWidth()) {
                OutlinedTextField(
                    value = nameText,
                    onValueChange = { updated ->
                        nameText = updated.take(PhotoPreset.MAX_NAME_LENGTH)
                    },
                    singleLine = true,
                    label = { Text(stringResource(id = R.string.editor_presets_name_label)) },
                    placeholder = { Text(stringResource(id = R.string.editor_presets_name_hint)) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("presets_save_name_input"),
                )
                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    text = stringResource(id = R.string.editor_presets_groups_label),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(modifier = Modifier.height(6.dp))
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    for (group in PresetGroup.entries) {
                        val checked = group in selectedGroups
                        FilterChip(
                            selected = checked,
                            onClick = {
                                if (!checked || selectedGroups.size > 1) {
                                    selectedGroups = if (checked) {
                                        selectedGroups - group
                                    } else {
                                        selectedGroups + group
                                    }
                                }
                            },
                            label = {
                                Text(
                                    text = stringResource(id = presetGroupLabelRes(group)),
                                    style = MaterialTheme.typography.labelSmall,
                                )
                            },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.2f),
                                selectedLabelColor = MaterialTheme.colorScheme.primary,
                            ),
                        )
                    }
                }
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = stringResource(id = R.string.editor_presets_geometry_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(nameText, selectedGroups) },
                enabled = canSave,
            ) {
                Text(text = stringResource(id = R.string.editor_presets_confirm_save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(text = stringResource(id = R.string.editor_presets_cancel))
            }
        },
    )
}

@Composable
private fun RenamePresetDialog(
    currentName: String,
    onDismiss: () -> Unit,
    onConfirm: (newName: String) -> Unit,
) {
    var nameText by rememberSaveable(currentName) { mutableStateOf(currentName) }
    val canConfirm = PhotoPreset.sanitizeName(nameText).isNotBlank()

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        title = {
            Text(
                text = stringResource(id = R.string.editor_presets_rename_dialog_title),
                style = MaterialTheme.typography.titleMedium,
            )
        },
        text = {
            OutlinedTextField(
                value = nameText,
                onValueChange = { updated ->
                    nameText = updated.take(PhotoPreset.MAX_NAME_LENGTH)
                },
                singleLine = true,
                label = { Text(stringResource(id = R.string.editor_presets_name_label)) },
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(nameText) },
                enabled = canConfirm,
            ) {
                Text(text = stringResource(id = R.string.editor_presets_confirm_rename))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(text = stringResource(id = R.string.editor_presets_cancel))
            }
        },
    )
}

private fun presetGroupLabelRes(group: PresetGroup): Int = when (group) {
    PresetGroup.LIGHT -> R.string.editor_preset_group_light
    PresetGroup.COLOR -> R.string.editor_preset_group_color
    PresetGroup.CURVE -> R.string.editor_preset_group_curve
    PresetGroup.HSL -> R.string.editor_preset_group_hsl
    PresetGroup.GRADING -> R.string.editor_preset_group_grading
    PresetGroup.DETAIL -> R.string.editor_preset_group_detail
    PresetGroup.EFFECTS -> R.string.editor_preset_group_effects
    PresetGroup.VISION -> R.string.editor_preset_group_vision
    PresetGroup.OPTICS -> R.string.editor_preset_group_optics
}
