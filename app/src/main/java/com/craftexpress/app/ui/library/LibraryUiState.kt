package com.craftexpress.app.ui.library

import androidx.compose.runtime.Immutable
import com.craftexpress.app.data.PhotoAlbum
import com.craftexpress.app.data.PhotoFilter
import com.craftexpress.app.data.PhotoSortOrder
import com.craftexpress.app.data.model.ImportResult
import com.craftexpress.app.data.model.LibraryPhoto
import com.craftexpress.app.editing.persistence.DraftThumbnailInfo

@Immutable
enum class LibraryTab {
    PHOTOS,
    ALBUMS,
    EXPORTED,
}

@Immutable
sealed interface LibraryScreenState {
    data object Loading : LibraryScreenState

    data object Empty : LibraryScreenState

    @Immutable
    data class Error(val message: String) : LibraryScreenState

    @Immutable
    data class Content(
        val photos: List<LibraryPhoto>,
        val gridDensity: GridDensity,
        val isImporting: Boolean,
        val selectedTab: LibraryTab = LibraryTab.PHOTOS,
        val selectedFilter: PhotoFilter = PhotoFilter.ALL,
        val sortOrder: PhotoSortOrder = PhotoSortOrder.DATE_TAKEN_DESC,
        val favoriteIds: Set<String> = emptySet(),
        val editedPhotoIds: Set<String> = emptySet(),
        val albums: List<PhotoAlbum> = emptyList(),
        val selectedAlbumId: String? = null,
        val exportedPhotos: List<LibraryPhoto> = emptyList(),
        val allLibraryCount: Int = photos.size,
        val draftThumbnails: Map<String, DraftThumbnailInfo> = emptyMap(),
    ) : LibraryScreenState {
        val selectedAlbum: PhotoAlbum?
            get() = selectedAlbumId?.let { id -> albums.firstOrNull { it.id == id } }
    }
}

@Immutable
sealed interface LibraryMessage {
    @Immutable
    data class ImportSummary(val result: ImportResult) : LibraryMessage
    @Immutable
    data class PhotoRemoved(val photo: LibraryPhoto) : LibraryMessage
    data object ImportFailed : LibraryMessage
}
