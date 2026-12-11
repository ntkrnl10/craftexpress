package com.craftexpress.app.ui.detail

import android.graphics.Bitmap
import androidx.compose.runtime.Stable
import com.craftexpress.app.data.model.LibraryPhoto
import com.craftexpress.app.data.model.PhotoExifDetails
import com.craftexpress.app.editing.color.WorkingColorSpace
import com.craftexpress.app.editing.model.EditAdjustments

@Stable
sealed interface PhotoDetailUiState {
    data object Loading : PhotoDetailUiState

    data object NotFound : PhotoDetailUiState

    @Stable
    data class Ready(
        val photo: LibraryPhoto,
        val details: PhotoExifDetails?,
        val isReadable: Boolean,
        val isCheckingAvailability: Boolean = false,
        val savedAdjustments: EditAdjustments = EditAdjustments.Default,
        val editedPreviewBitmap: Bitmap? = null,
        val workingColorSpace: WorkingColorSpace = WorkingColorSpace.SRGB,
        val collection: List<LibraryPhoto> = listOf(photo),
        val currentIndex: Int = 0,
        val isFavorite: Boolean = false,
    ) : PhotoDetailUiState
}
