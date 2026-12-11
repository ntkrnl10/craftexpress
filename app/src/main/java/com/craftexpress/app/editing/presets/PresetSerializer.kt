package com.craftexpress.app.editing.presets

import com.craftexpress.app.editing.persistence.EditSessionSerializer
import java.util.UUID

class PresetStorageException(
    message: String,
    cause: Throwable? = null,
) : RuntimeException(message, cause)

/**
 * Versioned pure-Kotlin JSON serializer for [PhotoPreset].
 */
object PresetSerializer {

    fun serialize(preset: PhotoPreset): String {
        val clean = try {
            preset.validated()
        } catch (e: IllegalArgumentException) {
            throw PresetStorageException("Invalid preset cannot be serialized", e)
        }
        val orderedGroups = PresetGroup.entries.filter { it in clean.includedGroups }

        return buildString {
            append('{')
            append("\"schemaVersion\":").append(PhotoPreset.CURRENT_SCHEMA_VERSION).append(',')
            append("\"id\":\"").append(EditSessionSerializer.escapeJson(clean.id)).append("\",")
            append("\"name\":\"").append(EditSessionSerializer.escapeJson(clean.name)).append("\",")
            append("\"includedGroups\":[")
            orderedGroups.forEachIndexed { index, group ->
                if (index > 0) append(',')
                append('"').append(group.key).append('"')
            }
            append("],")
            append("\"createdAtEpochMs\":").append(clean.createdAtEpochMs).append(',')
            append("\"updatedAtEpochMs\":").append(clean.updatedAtEpochMs).append(',')
            EditSessionSerializer.appendAdjustmentsFields(
                sb = this,
                validated = clean.adjustments,
                includeGeometry = false,
            )
            append('}')
        }
    }

    fun deserialize(json: String): PhotoPreset {
        if (json.isBlank()) {
            throw PresetStorageException("Preset JSON is empty")
        }
        try {
            val root = EditSessionSerializer.readJsonObject(json)
            val rawVersion = root["schemaVersion"]
            if (rawVersion != null) {
                val version = (rawVersion as? Number)?.toInt()
                    ?: throw IllegalArgumentException("Invalid schemaVersion")
                if (version <= 0 || version > PhotoPreset.CURRENT_SCHEMA_VERSION) {
                    throw IllegalArgumentException("Unsupported preset schemaVersion: $version")
                }
            }

            val rawName = root["name"] as? String
                ?: throw IllegalArgumentException("Missing preset name")
            val cleanName = PhotoPreset.sanitizeName(rawName)
            if (cleanName.isBlank()) {
                throw IllegalArgumentException("Preset name must not be blank")
            }

            val id = (root["id"] as? String)?.trim()?.takeIf { it.isNotEmpty() }
                ?: UUID.randomUUID().toString()

            val includedGroups = parseIncludedGroups(root["includedGroups"])
            val createdAt = (root["createdAtEpochMs"] as? Number)?.toLong()?.coerceAtLeast(0L) ?: 0L
            val updatedAt = (root["updatedAtEpochMs"] as? Number)?.toLong()?.coerceAtLeast(createdAt)
                ?: createdAt

            val adjustments = EditSessionSerializer.parseAdjustmentsFields(
                root = root,
                includeGeometry = false,
            )

            return PhotoPreset(
                id = id,
                name = cleanName,
                isBuiltIn = false,
                includedGroups = includedGroups,
                adjustments = adjustments,
                createdAtEpochMs = createdAt,
                updatedAtEpochMs = updatedAt,
            ).validated()
        } catch (e: PresetStorageException) {
            throw e
        } catch (e: Exception) {
            throw PresetStorageException("Failed to parse preset JSON: ${e.message}", e)
        }
    }

    private fun parseIncludedGroups(raw: Any?): Set<PresetGroup> {
        if (raw == null) return PresetGroup.DEFAULT_INCLUDED_GROUPS
        val list = raw as? List<*>
            ?: throw IllegalArgumentException("includedGroups must be an array")
        val groups = LinkedHashSet<PresetGroup>(list.size)
        for (entry in list) {
            val key = entry as? String
                ?: throw IllegalArgumentException("Invalid group entry in includedGroups")
            val parsed = PresetGroup.fromKey(key)
            if (parsed != null) {
                groups += parsed
            }
        }
        if (groups.isEmpty()) {
            throw IllegalArgumentException("includedGroups must contain at least one valid group")
        }
        return groups
    }
}
