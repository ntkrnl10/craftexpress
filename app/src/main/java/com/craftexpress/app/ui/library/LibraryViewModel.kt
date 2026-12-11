package com.craftexpress.app.ui.library

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.craftexpress.app.data.FavoritesRepository
import com.craftexpress.app.data.InMemoryFavoritesRepository
import com.craftexpress.app.data.InMemoryLibraryPreferencesRepository
import com.craftexpress.app.data.LibraryOrganizer
import com.craftexpress.app.data.LibraryPreferencesRepository
import com.craftexpress.app.data.PhotoFilter
import com.craftexpress.app.data.PhotoLibraryRepository
import com.craftexpress.app.data.PhotoSortOrder
import com.craftexpress.app.data.model.LibraryPhoto
import com.craftexpress.app.editing.persistence.DraftThumbnailInfo
import com.craftexpress.app.editing.persistence.DraftThumbnailStore
import com.craftexpress.app.editing.persistence.EditSessionRepository
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class LibraryViewModel(
    private val repository: PhotoLibraryRepository,
    private val editSessionRepository: EditSessionRepository? = null,
    private val favoritesRepository: FavoritesRepository = InMemoryFavoritesRepository(),
    private val preferencesRepository: LibraryPreferencesRepository = InMemoryLibraryPreferencesRepository(),
    private val draftThumbnailStore: DraftThumbnailStore? = null,
) : ViewModel() {

    private val isLoading = MutableStateFlow(true)
    private val loadError = MutableStateFlow<String?>(null)
    private val isImporting = MutableStateFlow(false)
    private val gridDensity = MutableStateFlow(GridDensity.Comfortable)
    private val _selectedTab = MutableStateFlow(LibraryTab.PHOTOS)
    val selectedTab: StateFlow<LibraryTab> = _selectedTab.asStateFlow()
    private val selectedFilter = MutableStateFlow(PhotoFilter.ALL)
    private val selectedAlbumId = MutableStateFlow<String?>(null)
    private val editedPhotoIds = MutableStateFlow<Set<String>>(emptySet())
    private val draftThumbnails = MutableStateFlow<Map<String, DraftThumbnailInfo>>(emptyMap())

    private var currentViewerPhotoIds: List<String> = emptyList()

    fun currentViewerPhotoIdsSnapshot(): List<String> = currentViewerPhotoIds

    private val _messages = MutableSharedFlow<LibraryMessage>(extraBufferCapacity = 4)
    val messages: SharedFlow<LibraryMessage> = _messages.asSharedFlow()

    private val controlsState = combine(
        gridDensity,
        isImporting,
        _selectedTab,
        selectedFilter,
        selectedAlbumId,
    ) { density, importing, tab, filter, albumId ->
        ControlSnapshot(
            gridDensity = density,
            isImporting = importing,
            selectedTab = tab,
            selectedFilter = filter,
            selectedAlbumId = albumId,
        )
    }

    private val organizationMetaState = combine(
        favoritesRepository.favoriteIds,
        preferencesRepository.sortOrder,
        editedPhotoIds,
        draftThumbnails,
    ) { favorites, sortOrder, editedIds, thumbs ->
        OrganizationSnapshot(
            favoriteIds = favorites,
            sortOrder = sortOrder,
            editedPhotoIds = editedIds,
            draftThumbnails = thumbs,
        )
    }

    val uiState: StateFlow<LibraryScreenState> = combine(
        repository.photos,
        isLoading,
        loadError,
        controlsState,
        organizationMetaState,
    ) { photos, loading, error, controls, org ->
        when {
            loading -> LibraryScreenState.Loading
            error != null -> LibraryScreenState.Error(error)
            photos.isEmpty() -> LibraryScreenState.Empty
            else -> {
                val filteredPhotos = LibraryOrganizer.filterAndSort(
                    photos = photos,
                    filter = controls.selectedFilter,
                    sortOrder = org.sortOrder,
                    favoriteIds = org.favoriteIds,
                    editedPhotoIds = org.editedPhotoIds,
                )
                val albums = LibraryOrganizer.groupIntoAlbums(
                    photos = photos,
                    sortOrder = org.sortOrder,
                )
                val exportedPhotos = LibraryOrganizer.filterExported(
                    photos = photos,
                    sortOrder = org.sortOrder,
                )
                val validAlbumId = controls.selectedAlbumId?.takeIf { id ->
                    albums.any { it.id == id }
                }
                LibraryScreenState.Content(
                    photos = filteredPhotos,
                    gridDensity = controls.gridDensity,
                    isImporting = controls.isImporting,
                    selectedTab = controls.selectedTab,
                    selectedFilter = controls.selectedFilter,
                    sortOrder = org.sortOrder,
                    favoriteIds = org.favoriteIds,
                    editedPhotoIds = org.editedPhotoIds,
                    albums = albums,
                    selectedAlbumId = validAlbumId,
                    exportedPhotos = exportedPhotos,
                    allLibraryCount = photos.size,
                    draftThumbnails = org.draftThumbnails,
                )
            }
        }
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = LibraryScreenState.Loading,
    )

    init {
        loadLibrary()
    }

    fun onRetryLoad() {
        loadLibrary()
    }

    fun refreshEditedIds() {
        val sessionRepo = editSessionRepository ?: return
        viewModelScope.launch {
            val ids = runCatching { sessionRepo.getEditedPhotoIds() }
                .getOrDefault(emptySet())
            editedPhotoIds.value = ids
            val store = draftThumbnailStore
            if (store != null) {
                runCatching { store.pruneOrphans(ids) }
                draftThumbnails.value = runCatching { store.getAllThumbnails() }
                    .getOrDefault(emptyMap())
            }
        }
    }

    fun onSelectTab(tab: LibraryTab) {
        _selectedTab.value = tab
        if (tab != LibraryTab.ALBUMS) {
            selectedAlbumId.value = null
        }
    }

    fun onSelectFilter(filter: PhotoFilter) {
        selectedFilter.value = filter
    }

    fun onSelectSortOrder(order: PhotoSortOrder) {
        viewModelScope.launch {
            runCatching { preferencesRepository.setSortOrder(order) }
        }
    }

    fun onOpenAlbum(albumId: String) {
        selectedAlbumId.value = albumId
    }

    fun onCloseAlbum() {
        selectedAlbumId.value = null
    }

    fun onToggleFavorite(photoId: String) {
        viewModelScope.launch {
            runCatching { favoritesRepository.toggleFavorite(photoId) }
        }
    }

    fun setActiveViewerPhotoIds(ids: List<String>) {
        currentViewerPhotoIds = ids
    }

    fun onPhotosPicked(uriStrings: List<String>) {
        // User cancelled the Photo Picker; keep current state quiet with no error or snackbar.
        if (uriStrings.isEmpty()) return
        if (isImporting.value) return

        viewModelScope.launch {
            isImporting.value = true
            try {
                val result = repository.importPhotos(uriStrings)
                loadError.value = null
                _messages.emit(LibraryMessage.ImportSummary(result))
            } catch (_: Exception) {
                _messages.emit(LibraryMessage.ImportFailed)
            } finally {
                isImporting.value = false
            }
        }
    }

    fun onToggleGridDensity() {
        gridDensity.value = when (gridDensity.value) {
            GridDensity.Comfortable -> GridDensity.Compact
            GridDensity.Compact -> GridDensity.Comfortable
        }
    }

    fun onPhotoRemoved(photo: LibraryPhoto) {
        viewModelScope.launch {
            _messages.emit(LibraryMessage.PhotoRemoved(photo))
        }
    }

    fun onUndoRemove(photo: LibraryPhoto) {
        viewModelScope.launch {
            runCatching {
                repository.restorePhoto(photo)
                refreshEditedIds()
            }
        }
    }

    private fun loadLibrary() {
        viewModelScope.launch {
            isLoading.value = true
            loadError.value = null
            try {
                coroutineScope {
                    val libraryJob = async { repository.loadLibrary() }
                    val favoritesJob = async { runCatching { favoritesRepository.loadFavorites() } }
                    val prefsJob = async { runCatching { preferencesRepository.loadPreferences() } }
                    val editedJob = async {
                        runCatching { editSessionRepository?.getEditedPhotoIds().orEmpty() }
                            .getOrDefault(emptySet())
                    }
                    val thumbsJob = async {
                        runCatching { draftThumbnailStore?.getAllThumbnails().orEmpty() }
                            .getOrDefault(emptyMap())
                    }
                    favoritesJob.await()
                    prefsJob.await()
                    val ids = editedJob.await()
                    editedPhotoIds.value = ids
                    draftThumbnails.value = thumbsJob.await()
                    if (draftThumbnailStore != null) {
                        runCatching { draftThumbnailStore.pruneOrphans(ids) }
                    }
                    libraryJob.await()
                }
            } catch (e: Exception) {
                loadError.value = e.message?.takeIf { it.isNotBlank() } ?: ""
            } finally {
                isLoading.value = false
            }
        }
    }

    private data class ControlSnapshot(
        val gridDensity: GridDensity,
        val isImporting: Boolean,
        val selectedTab: LibraryTab,
        val selectedFilter: PhotoFilter,
        val selectedAlbumId: String?,
    )

    private data class OrganizationSnapshot(
        val favoriteIds: Set<String>,
        val sortOrder: PhotoSortOrder,
        val editedPhotoIds: Set<String>,
        val draftThumbnails: Map<String, DraftThumbnailInfo>,
    )

    class Factory(
        private val repository: PhotoLibraryRepository,
        private val editSessionRepository: EditSessionRepository? = null,
        private val favoritesRepository: FavoritesRepository = InMemoryFavoritesRepository(),
        private val preferencesRepository: LibraryPreferencesRepository = InMemoryLibraryPreferencesRepository(),
        private val draftThumbnailStore: DraftThumbnailStore? = null,
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            if (modelClass.isAssignableFrom(LibraryViewModel::class.java)) {
                return LibraryViewModel(
                    repository = repository,
                    editSessionRepository = editSessionRepository,
                    favoritesRepository = favoritesRepository,
                    preferencesRepository = preferencesRepository,
                    draftThumbnailStore = draftThumbnailStore,
                ) as T
            }
            throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
        }
    }
}
