package com.craftexpress.app.ui.editor

import androidx.compose.runtime.Immutable
import com.craftexpress.app.editing.color.DynamicRangeType
import com.craftexpress.app.editing.color.SourceColorSpace
import com.craftexpress.app.editing.color.WorkingColorSpace
import com.craftexpress.app.editing.export.ExportError
import com.craftexpress.app.editing.export.ExportProgress
import com.craftexpress.app.editing.export.ExportResult
import com.craftexpress.app.editing.export.ExportSettings

@Immutable
sealed interface ExportUiState {
    data object Hidden : ExportUiState

    @Immutable
    data class Configuring(
        val settings: ExportSettings,
        val sourceWidth: Int,
        val sourceHeight: Int,
        val customWidthText: String,
        val customHeightText: String,
        val sourceColorSpace: SourceColorSpace = SourceColorSpace.UNKNOWN,
        val workingColorSpace: WorkingColorSpace = WorkingColorSpace.SRGB,
        val sourceDynamicRange: DynamicRangeType = DynamicRangeType.SDR_8BIT,
        val ultraHdrSupported: Boolean = false,
        val hdr10BitSupported: Boolean = false,
    ) : ExportUiState

    @Immutable
    data class Exporting(
        val progress: ExportProgress,
    ) : ExportUiState

    @Immutable
    data class Completed(
        val result: ExportResult,
    ) : ExportUiState

    @Immutable
    data class Failed(
        val error: ExportError,
    ) : ExportUiState
}
