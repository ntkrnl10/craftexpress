package com.craftexpress.app.editing.presets

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.UUID

/**
 * Local file-backed [PresetRepository] storing user presets atomically in [storageDir].
 */
class LocalPresetRepository(
    private val storageDir: File,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : PresetRepository {

    private val mutex = Mutex()
    private val _presets = MutableStateFlow(BuiltInPresets.all)
    override val presets: StateFlow<List<PhotoPreset>> = _presets.asStateFlow()

    private var userPresetsCache: MutableList<PhotoPreset>? = null

    override suspend fun loadAllPresets(): List<PhotoPreset> = withContext(ioDispatcher) {
        mutex.withLock {
            val loadedUsers = readUserPresetsLocked()
            userPresetsCache = loadedUsers.toMutableList()
            publishLocked(loadedUsers)
        }
    }

    override suspend fun savePreset(preset: PhotoPreset): PhotoPreset = withContext(ioDispatcher) {
        if (preset.isBuiltIn || preset.id in BuiltInPresets.builtInIds) {
            throw PresetStorageException("Built-in presets cannot be overwritten")
        }
        val clean = try {
            preset.copy(isBuiltIn = false).validated()
        } catch (e: IllegalArgumentException) {
            throw PresetStorageException("Invalid preset data: ${e.message}", e)
        }

        mutex.withLock {
            val currentUsers = ensureLoadedUsersLocked()
            ensureStorageDirLocked()
            writePresetAtomicallyLocked(clean)

            val existingIdx = currentUsers.indexOfFirst { it.id == clean.id }
            if (existingIdx >= 0) {
                currentUsers[existingIdx] = clean
            } else {
                currentUsers.add(clean)
            }
            publishLocked(currentUsers)
            clean
        }
    }

    override suspend fun renamePreset(
        presetId: String,
        newName: String,
    ): PhotoPreset = withContext(ioDispatcher) {
        if (presetId in BuiltInPresets.builtInIds) {
            throw PresetStorageException("Built-in presets cannot be renamed")
        }
        val cleanName = PhotoPreset.sanitizeName(newName)
        if (cleanName.isBlank()) {
            throw PresetStorageException("Preset name must not be blank")
        }

        mutex.withLock {
            val currentUsers = ensureLoadedUsersLocked()
            val idx = currentUsers.indexOfFirst { it.id == presetId }
            if (idx < 0) {
                throw PresetStorageException("Preset '$presetId' not found")
            }
            val updated = currentUsers[idx].copy(
                name = cleanName,
                updatedAtEpochMs = System.currentTimeMillis(),
            ).validated()

            ensureStorageDirLocked()
            writePresetAtomicallyLocked(updated)
            currentUsers[idx] = updated
            publishLocked(currentUsers)
            updated
        }
    }

    override suspend fun deletePreset(presetId: String) {
        if (presetId in BuiltInPresets.builtInIds) {
            throw PresetStorageException("Built-in presets cannot be deleted")
        }
        withContext(ioDispatcher) {
            mutex.withLock {
                val currentUsers = ensureLoadedUsersLocked()
                val file = presetFileFor(presetId)
                if (file.exists() && !file.delete()) {
                    throw PresetStorageException("Failed to delete preset '$presetId'")
                }
                currentUsers.removeAll { it.id == presetId }
                publishLocked(currentUsers)
            }
        }
    }

    override suspend fun importPresetJson(rawJson: String): PhotoPreset = withContext(ioDispatcher) {
        val parsed = PresetSerializer.deserialize(rawJson)
        mutex.withLock {
            val currentUsers = ensureLoadedUsersLocked()
            val existingIds = HashSet<String>(BuiltInPresets.builtInIds.size + currentUsers.size).apply {
                addAll(BuiltInPresets.builtInIds)
                currentUsers.forEach { add(it.id) }
            }
            val resolvedId = if (parsed.id in existingIds || parsed.id.startsWith("builtin_")) {
                UUID.randomUUID().toString()
            } else {
                parsed.id
            }

            val existingLowerNames = HashSet<String>(BuiltInPresets.all.size + currentUsers.size).apply {
                BuiltInPresets.all.forEach { add(it.name.lowercase()) }
                currentUsers.forEach { add(it.name.lowercase()) }
            }
            val resolvedName = resolveUniquePresetName(parsed.name, existingLowerNames)

            val now = System.currentTimeMillis()
            val imported = parsed.copy(
                id = resolvedId,
                name = resolvedName,
                isBuiltIn = false,
                createdAtEpochMs = if (parsed.createdAtEpochMs > 0L) parsed.createdAtEpochMs else now,
                updatedAtEpochMs = now,
            ).validated()

            ensureStorageDirLocked()
            writePresetAtomicallyLocked(imported)
            currentUsers.add(imported)
            publishLocked(currentUsers)
            imported
        }
    }

    override fun exportPresetJson(preset: PhotoPreset): String =
        PresetSerializer.serialize(preset)

    private fun ensureLoadedUsersLocked(): MutableList<PhotoPreset> {
        val existing = userPresetsCache
        if (existing != null) return existing
        val loaded = readUserPresetsLocked().toMutableList()
        userPresetsCache = loaded
        return loaded
    }

    private fun readUserPresetsLocked(): List<PhotoPreset> {
        if (!storageDir.exists()) return emptyList()
        val files = storageDir.listFiles { entry ->
            entry.isFile && entry.name.endsWith(FILE_EXTENSION)
        } ?: return emptyList()

        val result = ArrayList<PhotoPreset>(files.size)
        for (file in files) {
            runCatching {
                val raw = file.readText(Charsets.UTF_8)
                PresetSerializer.deserialize(raw)
            }.getOrNull()?.let { preset ->
                if (preset.id !in BuiltInPresets.builtInIds) {
                    result += preset
                }
            }
        }
        return result.sortedByDescending { it.updatedAtEpochMs }
    }

    private fun publishLocked(userPresets: List<PhotoPreset>): List<PhotoPreset> {
        val sortedUsers = userPresets.sortedByDescending { it.updatedAtEpochMs }
        val combined = BuiltInPresets.all + sortedUsers
        _presets.value = combined
        return combined
    }

    private fun ensureStorageDirLocked() {
        if (!storageDir.exists() && !storageDir.mkdirs()) {
            throw PresetStorageException(
                "Failed to create preset storage directory '${storageDir.absolutePath}'",
            )
        }
    }

    private fun writePresetAtomicallyLocked(preset: PhotoPreset) {
        val file = presetFileFor(preset.id)
        val payload = PresetSerializer.serialize(preset)
        val tempFile = File(storageDir, "${file.name}.tmp")
        try {
            tempFile.writeText(payload, Charsets.UTF_8)
            if (file.exists() && !file.delete()) {
                tempFile.delete()
                throw IOException("Could not replace existing preset file '${file.name}'")
            }
            if (!tempFile.renameTo(file)) {
                file.writeText(payload, Charsets.UTF_8)
                tempFile.delete()
            }
        } catch (e: IOException) {
            tempFile.delete()
            throw PresetStorageException("Failed to save preset '${preset.id}'", e)
        }
    }

    private fun presetFileFor(presetId: String): File =
        File(storageDir, encodeFilename(presetId))

    private fun encodeFilename(id: String): String {
        val bytes = id.toByteArray(Charsets.UTF_8)
        val hex = buildString(bytes.size * 2) {
            for (byte in bytes) {
                val value = byte.toInt() and 0xFF
                append(HEX_CHARS[value ushr 4])
                append(HEX_CHARS[value and 0x0F])
            }
        }
        return "$hex$FILE_EXTENSION"
    }

    private companion object {
        const val FILE_EXTENSION = ".json"
        const val HEX_CHARS = "0123456789abcdef"
    }
}
