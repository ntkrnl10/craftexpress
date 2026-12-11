package com.craftexpress.app.editing.presets

import androidx.compose.runtime.Immutable
import com.craftexpress.app.editing.depth.LensBlurAdjustments
import com.craftexpress.app.editing.face.FaceReshapeAdjustments
import com.craftexpress.app.editing.geometry.GeometryAdjustments
import com.craftexpress.app.editing.masking.MaskingAdjustments
import com.craftexpress.app.editing.model.EditAdjustments
import com.craftexpress.app.editing.retouch.RetouchAdjustments

/**
 * Immutable non-destructive photographic preset.
 */
@Immutable
data class PhotoPreset(
    val id: String,
    val name: String,
    val isBuiltIn: Boolean,
    val includedGroups: Set<PresetGroup> = PresetGroup.DEFAULT_INCLUDED_GROUPS,
    val adjustments: EditAdjustments,
    val createdAtEpochMs: Long = 0L,
    val updatedAtEpochMs: Long = createdAtEpochMs,
) {
    fun validated(): PhotoPreset {
        val cleanId = id.trim()
        require(cleanId.isNotEmpty()) { "Preset id must not be blank" }
        val cleanName = sanitizeName(name)
        require(cleanName.isNotEmpty()) { "Preset name must not be blank" }
        val cleanGroups = includedGroups.ifEmpty { PresetGroup.DEFAULT_INCLUDED_GROUPS }
        val cleanAdjustments = adjustments.validated().copy(
            geometry = GeometryAdjustments.Default,
            retouch = RetouchAdjustments.Default,
            faceReshape = FaceReshapeAdjustments.Default,
            masking = MaskingAdjustments.Default,
            lensBlur = LensBlurAdjustments.Default,
        )
        val safeCreated = createdAtEpochMs.coerceAtLeast(0L)
        val safeUpdated = updatedAtEpochMs.coerceAtLeast(safeCreated)
        return PhotoPreset(
            id = cleanId,
            name = cleanName,
            isBuiltIn = isBuiltIn,
            includedGroups = cleanGroups,
            adjustments = cleanAdjustments,
            createdAtEpochMs = safeCreated,
            updatedAtEpochMs = safeUpdated,
        )
    }

    companion object {
        const val CURRENT_SCHEMA_VERSION = 1
        const val MAX_NAME_LENGTH = 48
        const val EXPORT_EXTENSION = ".craftpreset.json"

        fun sanitizeName(raw: String): String =
            raw.trim()
                .replace(Regex("\\s+"), " ")
                .take(MAX_NAME_LENGTH)

        fun suggestedExportFileName(name: String): String {
            val cleanBase = sanitizeName(name)
                .replace(Regex("[^A-Za-z0-9_-]+"), "_")
                .trim('_')
                .ifEmpty { "CraftExpress_Preset" }
            return "$cleanBase$EXPORT_EXTENSION"
        }
    }
}
