package com.craftexpress.app.data.model

import androidx.compose.runtime.Immutable

@Immutable
data class ImportResult(
    val importedCount: Int,
    val duplicateCount: Int,
    val failedCount: Int,
)
