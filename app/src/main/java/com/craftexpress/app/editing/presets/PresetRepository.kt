package com.craftexpress.app.editing.presets

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.UUID

interface PresetRepository {
    val presets: StateFlow<List<PhotoPreset>>
    suspend fun loadAllPresets(): List<PhotoPreset>
    suspend fun savePreset(preset: PhotoPreset): PhotoPreset
    suspend fun renamePreset(presetId: String, newName: String): PhotoPreset
    suspend fun deletePreset(presetId: String)
    suspend fun importPresetJson(rawJson: String): PhotoPreset
    fun exportPresetJson(preset: PhotoPreset): String
}

class InMemoryPresetRepository(
    initialUserPresets: List<PhotoPreset> = emptyList(),
) : PresetRepository {

    private val userPresets = initialUserPresets.toMutableList()
    private val _presets = MutableStateFlow(BuiltInPresets.all + userPresets)
    override val presets: StateFlow<List<PhotoPreset>> = _presets.asStateFlow()

    override suspend fun loadAllPresets(): List<PhotoPreset> {
        val all = BuiltInPresets.all + userPresets.sortedByDescending { it.updatedAtEpochMs }
        _presets.value = all
        return all
    }

    override suspend fun savePreset(preset: PhotoPreset): PhotoPreset {
        if (preset.isBuiltIn || preset.id in BuiltInPresets.builtInIds) {
            throw PresetStorageException("Built-in presets cannot be modified")
        }
        val clean = preset.validated()
        val idx = userPresets.indexOfFirst { it.id == clean.id }
        if (idx >= 0) {
            userPresets[idx] = clean
        } else {
            userPresets.add(0, clean)
        }
        loadAllPresets()
        return clean
    }

    override suspend fun renamePreset(presetId: String, newName: String): PhotoPreset {
        if (presetId in BuiltInPresets.builtInIds) {
            throw PresetStorageException("Built-in presets cannot be renamed")
        }
        val existing = userPresets.firstOrNull { it.id == presetId }
            ?: throw PresetStorageException("Preset '$presetId' not found")
        val cleanName = PhotoPreset.sanitizeName(newName)
        if (cleanName.isBlank()) {
            throw PresetStorageException("Preset name must not be blank")
        }
        val updated = existing.copy(
            name = cleanName,
            updatedAtEpochMs = System.currentTimeMillis(),
        ).validated()
        return savePreset(updated)
    }

    override suspend fun deletePreset(presetId: String) {
        if (presetId in BuiltInPresets.builtInIds) {
            throw PresetStorageException("Built-in presets cannot be deleted")
        }
        userPresets.removeAll { it.id == presetId }
        loadAllPresets()
    }

    override suspend fun importPresetJson(rawJson: String): PhotoPreset {
        val parsed = PresetSerializer.deserialize(rawJson)
        val existingIds = (_presets.value.mapTo(HashSet()) { it.id })
        val resolvedId = if (
            parsed.id in existingIds ||
            parsed.id in BuiltInPresets.builtInIds ||
            parsed.id.startsWith("builtin_")
        ) {
            UUID.randomUUID().toString()
        } else {
            parsed.id
        }
        val existingNames = _presets.value.map { it.name.lowercase() }.toSet()
        val resolvedName = resolveUniquePresetName(parsed.name, existingNames)
        val now = System.currentTimeMillis()
        val finalPreset = parsed.copy(
            id = resolvedId,
            name = resolvedName,
            isBuiltIn = false,
            createdAtEpochMs = if (parsed.createdAtEpochMs > 0L) parsed.createdAtEpochMs else now,
            updatedAtEpochMs = now,
        )
        return savePreset(finalPreset)
    }

    override fun exportPresetJson(preset: PhotoPreset): String =
        PresetSerializer.serialize(preset)
}

internal fun resolveUniquePresetName(
    desiredName: String,
    existingLowerNames: Set<String>,
): String {
    val cleanBase = PhotoPreset.sanitizeName(desiredName).ifEmpty { "Imported Preset" }
    if (cleanBase.lowercase() !in existingLowerNames) {
        return cleanBase
    }
    var suffixIndex = 2
    while (true) {
        val suffix = " ($suffixIndex)"
        val trimmedBase = cleanBase
            .take((PhotoPreset.MAX_NAME_LENGTH - suffix.length).coerceAtLeast(1))
            .trimEnd()
        val candidate = "$trimmedBase$suffix"
        if (candidate.lowercase() !in existingLowerNames) {
            return candidate
        }
        suffixIndex++
    }
}
