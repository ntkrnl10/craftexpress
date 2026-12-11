package com.craftexpress.app.editing.model

data class EditingSession(
    val photoId: String,
    val adjustments: EditAdjustments = EditAdjustments.Default,
    val updatedAtEpochMs: Long = 0L,
    val schemaVersion: Int = CURRENT_SCHEMA_VERSION,
) {
    val hasEdits: Boolean
        get() = adjustments.hasChanges

    companion object {
        const val CURRENT_SCHEMA_VERSION = 1
    }
}
