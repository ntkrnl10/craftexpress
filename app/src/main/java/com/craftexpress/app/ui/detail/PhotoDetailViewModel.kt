package com.craftexpress.app.ui.detail

import android.graphics.Bitmap
import android.graphics.RenderEffect
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.CreationExtras
import com.craftexpress.app.data.FavoritesRepository
import com.craftexpress.app.data.InMemoryFavoritesRepository
import com.craftexpress.app.data.PhotoLibraryRepository
import com.craftexpress.app.data.model.LibraryPhoto
import com.craftexpress.app.editing.ai.ColorGuidedInteractiveMaskEngine
import com.craftexpress.app.editing.ai.InteractiveObjectMaskEngine
import com.craftexpress.app.editing.ai.SaliencySubjectMaskEngine
import com.craftexpress.app.editing.ai.SubjectMaskEngine
import com.craftexpress.app.editing.color.ColorSpacePolicy
import com.craftexpress.app.editing.color.WorkingColorSpace
import com.craftexpress.app.editing.depth.DepthEstimationEngine
import com.craftexpress.app.editing.depth.DepthMapBuffer
import com.craftexpress.app.editing.depth.HeuristicDepthEstimationEngine
import com.craftexpress.app.editing.face.DetectedFace
import com.craftexpress.app.editing.face.FaceDetectionResult
import com.craftexpress.app.editing.face.FaceLandmarkEngine
import com.craftexpress.app.editing.face.NoOpFaceLandmarkEngine
import com.craftexpress.app.editing.masking.MaskCompositionEngine
import com.craftexpress.app.editing.masking.MaskSourceMode
import com.craftexpress.app.editing.model.EditAdjustments
import com.craftexpress.app.editing.persistence.EditSessionRepository
import com.craftexpress.app.editing.pipeline.EditingPipeline
import com.craftexpress.app.editing.pipeline.EditorSourceResult
import com.craftexpress.app.editing.pipeline.RenderBackend
import com.craftexpress.app.editing.pipeline.WorkingSourceHandle
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.FileNotFoundException

class PhotoDetailViewModel(
    private val photoId: String,
    private val repository: PhotoLibraryRepository,
    private val editSessionRepository: EditSessionRepository,
    private val editingPipeline: EditingPipeline,
    private val subjectMaskEngine: SubjectMaskEngine = SaliencySubjectMaskEngine(),
    private val interactiveObjectMaskEngine: InteractiveObjectMaskEngine = ColorGuidedInteractiveMaskEngine(),
    private val faceLandmarkEngine: FaceLandmarkEngine = NoOpFaceLandmarkEngine(),
    private val depthEstimationEngine: DepthEstimationEngine = HeuristicDepthEstimationEngine(subjectMaskEngine),
    private val favoritesRepository: FavoritesRepository = InMemoryFavoritesRepository(),
    private val collectionPhotoIds: List<String> = emptyList(),
    private val savedStateHandle: SavedStateHandle = SavedStateHandle(),
) : ViewModel() {

    private val _uiState = MutableStateFlow<PhotoDetailUiState>(PhotoDetailUiState.Loading)
    val uiState: StateFlow<PhotoDetailUiState> = _uiState.asStateFlow()

    private var activePhotoId: String = photoId
    private var cpuWorkingSource: WorkingSourceHandle? = null
    private var cachedDetectedFaces: List<DetectedFace>? = null
    private var cachedDepthMap: DepthMapBuffer? = null
    private var cpuPreviewBitmap: Bitmap? = null
    private var activeLoadJob: Job? = null
    private var refreshJob: Job? = null

    init {
        observeFavorites()
        loadInitialCollection()
    }

    private fun observeFavorites() {
        viewModelScope.launch {
            favoritesRepository.favoriteIds.collect { favIds ->
                val current = _uiState.value
                if (current is PhotoDetailUiState.Ready) {
                    val nextFav = current.photo.id in favIds
                    if (current.isFavorite != nextFav) {
                        _uiState.value = current.copy(isFavorite = nextFav)
                    }
                }
            }
        }
    }

    fun onPageSettled(index: Int) {
        val current = _uiState.value as? PhotoDetailUiState.Ready ?: return
        if (index !in current.collection.indices) return
        val targetPhoto = current.collection[index]
        if (targetPhoto.id == activePhotoId && current.currentIndex == index) return

        activeLoadJob?.cancel()
        refreshJob?.cancel()
        releaseCpuPreviewResources()
        activePhotoId = targetPhoto.id
        persistActivePhotoState(targetPhoto)

        _uiState.value = current.copy(
            photo = targetPhoto,
            currentIndex = index,
            isFavorite = targetPhoto.id in favoritesRepository.favoriteIds.value,
            details = null,
            isReadable = false,
            isCheckingAvailability = true,
            savedAdjustments = EditAdjustments.Default,
            editedPreviewBitmap = null,
            workingColorSpace = WorkingColorSpace.SRGB,
        )

        activeLoadJob = viewModelScope.launch {
            loadPhotoDetailsAndEdits(targetPhoto)
        }
    }

    fun onToggleFavorite() {
        val targetId = (_uiState.value as? PhotoDetailUiState.Ready)?.photo?.id ?: activePhotoId
        viewModelScope.launch {
            runCatching { favoritesRepository.toggleFavorite(targetId) }
        }
    }

    fun refreshEdits() {
        val current = _uiState.value as? PhotoDetailUiState.Ready ?: return
        refreshJob?.cancel()
        refreshJob = viewModelScope.launch {
            val readable = safeIsPhotoReadable(current.photo.uri)
            if (!readable) {
                val latest = _uiState.value as? PhotoDetailUiState.Ready ?: return@launch
                if (latest.photo.id == current.photo.id) {
                    _uiState.value = latest.copy(
                        isReadable = false,
                        isCheckingAvailability = false,
                        editedPreviewBitmap = null,
                    )
                }
                releaseCpuPreviewResources()
                return@launch
            }
            val savedAdjustments = loadSavedAdjustments(current.photo.id)
            val needsCpuRender = needsCpuRender(savedAdjustments)
            if (current.isReadable &&
                savedAdjustments == current.savedAdjustments &&
                (!needsCpuRender || current.editedPreviewBitmap?.let { !it.isRecycled } == true)
            ) {
                return@launch
            }
            applySavedAdjustments(current.photo, savedAdjustments)
        }
    }

    fun onHostStopped() {
        activeLoadJob?.cancel()
        activeLoadJob = null
        refreshJob?.cancel()
        refreshJob = null
        cachedDetectedFaces = null
        cachedDepthMap = null
        cpuWorkingSource?.release()
        cpuWorkingSource = null
        subjectMaskEngine.release()
        interactiveObjectMaskEngine.releaseResources()
        faceLandmarkEngine.releaseResources()
        depthEstimationEngine.release()
    }

    fun createGpuPreviewEffect(
        adjustments: EditAdjustments,
        renderWidthPx: Int = 0,
        renderHeightPx: Int = 0,
    ): RenderEffect? {
        val workingColorSpace = (_uiState.value as? PhotoDetailUiState.Ready)?.workingColorSpace
            ?: WorkingColorSpace.SRGB
        return editingPipeline.createGpuPreviewEffect(
            adjustments = adjustments,
            workingColorSpace = workingColorSpace,
            renderWidthPx = renderWidthPx,
            renderHeightPx = renderHeightPx,
        )
    }

    fun removeFromLibrary(onRemoved: (LibraryPhoto) -> Unit) {
        val targetId = (_uiState.value as? PhotoDetailUiState.Ready)?.photo?.id ?: activePhotoId
        viewModelScope.launch {
            val removed = repository.removePhoto(targetId)
            if (removed != null) {
                runCatching { editSessionRepository.deleteSession(targetId) }
                onRemoved(removed)
            }
        }
    }

    override fun onCleared() {
        activeLoadJob?.cancel()
        refreshJob?.cancel()
        releaseCpuPreviewResources()
    }

    private fun loadInitialCollection() {
        activeLoadJob?.cancel()
        activeLoadJob = viewModelScope.launch {
            runCatching { favoritesRepository.loadFavorites() }
            var allPhotos = repository.photos.value
            if (allPhotos.none { it.id == photoId }) {
                runCatching { repository.loadLibrary() }
                allPhotos = repository.photos.value
            }
            var resolvedCollection = resolveCollection(allPhotos)
            var startIndex = resolvedCollection.indexOfFirst { it.id == photoId }
            if (startIndex < 0) {
                val restoredUri = savedStateHandle.get<String>(KEY_PHOTO_URI)?.takeIf { it.isNotBlank() }
                if (restoredUri != null) {
                    val restoredPhoto = LibraryPhoto(
                        id = photoId,
                        uri = restoredUri,
                        displayName = savedStateHandle.get<String>(KEY_PHOTO_NAME) ?: FALLBACK_PHOTO_NAME,
                        mimeType = null,
                        width = null,
                        height = null,
                        sizeBytes = null,
                        dateTakenEpochMs = null,
                        dateAddedEpochMs = 0L,
                    )
                    resolvedCollection = listOf(restoredPhoto)
                    startIndex = 0
                } else {
                    _uiState.value = PhotoDetailUiState.NotFound
                    return@launch
                }
            }

            val initialPhoto = resolvedCollection[startIndex]
            activePhotoId = initialPhoto.id
            persistActivePhotoState(initialPhoto)
            val initialReadable = safeIsPhotoReadable(initialPhoto.uri)

            _uiState.value = PhotoDetailUiState.Ready(
                photo = initialPhoto,
                details = null,
                isReadable = initialReadable,
                isCheckingAvailability = false,
                savedAdjustments = EditAdjustments.Default,
                collection = resolvedCollection,
                currentIndex = startIndex,
                isFavorite = initialPhoto.id in favoritesRepository.favoriteIds.value,
            )

            loadPhotoDetailsAndEdits(initialPhoto, knownReadable = initialReadable)
        }
    }

    private fun resolveCollection(allPhotos: List<LibraryPhoto>): List<LibraryPhoto> {
        if (collectionPhotoIds.isEmpty()) return allPhotos
        val byId = allPhotos.associateBy { it.id }
        val ordered = collectionPhotoIds.mapNotNull { byId[it] }
        return if (ordered.any { it.id == photoId }) ordered else allPhotos
    }

    private suspend fun loadPhotoDetailsAndEdits(
        targetPhoto: LibraryPhoto,
        knownReadable: Boolean? = null,
    ) {
        val readable = knownReadable ?: safeIsPhotoReadable(targetPhoto.uri)
        val savedAdjustments = loadSavedAdjustments(targetPhoto.id)
        if (activePhotoId != targetPhoto.id) return

        val readyState = _uiState.value as? PhotoDetailUiState.Ready ?: return
        _uiState.value = readyState.copy(
            photo = targetPhoto,
            isReadable = readable,
            isCheckingAvailability = false,
            savedAdjustments = savedAdjustments,
            isFavorite = targetPhoto.id in favoritesRepository.favoriteIds.value,
        )

        if (readable && needsCpuRender(savedAdjustments)) {
            applySavedAdjustments(targetPhoto, savedAdjustments)
        }
        if (activePhotoId != targetPhoto.id || !readable) return

        val details = runCatching { repository.readPhotoDetails(targetPhoto) }.getOrNull()
        val resolvedWorkingSpace = ColorSpacePolicy.resolveWorkingColorSpace(
            details?.sourceColorSpace ?: com.craftexpress.app.editing.color.SourceColorSpace.UNKNOWN,
        )
        val current = _uiState.value
        if (current is PhotoDetailUiState.Ready && current.photo.id == targetPhoto.id) {
            _uiState.value = current.copy(
                details = details,
                workingColorSpace = resolvedWorkingSpace,
            )
        }
    }

    private suspend fun safeIsPhotoReadable(uriString: String): Boolean = try {
        repository.isPhotoReadable(uriString)
    } catch (_: SecurityException) {
        false
    } catch (_: FileNotFoundException) {
        false
    } catch (_: Throwable) {
        false
    }

    private fun persistActivePhotoState(photo: LibraryPhoto) {
        savedStateHandle[KEY_PHOTO_ID] = photo.id
        savedStateHandle[KEY_PHOTO_URI] = photo.uri
        savedStateHandle[KEY_PHOTO_NAME] = photo.displayName
    }

    private fun needsCpuRender(savedAdjustments: EditAdjustments): Boolean =
        savedAdjustments.hasRetouchChanges ||
            savedAdjustments.hasFaceReshapeChanges ||
            savedAdjustments.hasMaskingChanges ||
            savedAdjustments.hasVisionChanges ||
            savedAdjustments.hasLensBlurChanges ||
            (savedAdjustments.hasTonalOrColorChanges && !usesGpuEffect())

    private suspend fun applySavedAdjustments(
        photo: LibraryPhoto,
        savedAdjustments: EditAdjustments,
    ) {
        val current = _uiState.value as? PhotoDetailUiState.Ready ?: return
        if (current.photo.id != photo.id) return

        if (!needsCpuRender(savedAdjustments) || !current.isReadable) {
            _uiState.value = current.copy(
                savedAdjustments = savedAdjustments,
                editedPreviewBitmap = null,
            )
            releaseCpuPreviewResources()
            return
        }

        val source = cpuWorkingSource ?: try {
            when (
                val loaded = editingPipeline.loadEditorSource(photo.uri, DETAIL_PREVIEW_MAX_EDGE)
            ) {
                is EditorSourceResult.Success -> loaded.source.also { cpuWorkingSource = it }
                is EditorSourceResult.Failure -> null
            }
        } catch (_: SecurityException) {
            null
        } catch (_: FileNotFoundException) {
            null
        }

        if (activePhotoId != photo.id) {
            releaseCpuPreviewResources()
            return
        }

        if (source == null) {
            val latest = _uiState.value as? PhotoDetailUiState.Ready ?: return
            if (latest.photo.id == photo.id) {
                _uiState.value = latest.copy(savedAdjustments = savedAdjustments)
            }
            return
        }

        val baseBitmap = source.bitmap
        val needsFaces = savedAdjustments.hasFaceReshapeChanges ||
            (savedAdjustments.hasMaskingChanges &&
                savedAdjustments.masking.sourceMode == MaskSourceMode.FACE_SKIN)
        val detectedFaces = if (needsFaces && baseBitmap != null) {
            cachedDetectedFaces ?: when (val det = faceLandmarkEngine.detectFaces(baseBitmap)) {
                is FaceDetectionResult.Success -> det.faces.also { cachedDetectedFaces = it }
                is FaceDetectionResult.Unavailable -> emptyList()
            }
        } else {
            cachedDetectedFaces.orEmpty()
        }

        val subjectMask = if (savedAdjustments.hasMaskingChanges && baseBitmap != null) {
            MaskCompositionEngine.composeMask(
                previewBitmap = baseBitmap,
                masking = savedAdjustments.masking,
                subjectMaskEngine = subjectMaskEngine,
                interactiveObjectMaskEngine = interactiveObjectMaskEngine,
                faceLandmarkEngine = faceLandmarkEngine,
                selectedFaceIndex = savedAdjustments.faceReshape.faceIndex,
                cachedFaces = detectedFaces.takeIf { it.isNotEmpty() || cachedDetectedFaces != null },
            ).also { composed ->
                if (composed.detectedFaces.isNotEmpty()) {
                    cachedDetectedFaces = composed.detectedFaces
                }
            }.mask
        } else {
            null
        }

        val depthMap = if (savedAdjustments.hasLensBlurChanges && baseBitmap != null) {
            cachedDepthMap ?: depthEstimationEngine.estimateDepth(baseBitmap).depthMap.also {
                cachedDepthMap = it
            }
        } else {
            cachedDepthMap
        }

        val session = editingPipeline.createRenderSession(source)
        val standaloneCopy = try {
            val rendered = session.render(
                adjustments = savedAdjustments,
                subjectMask = subjectMask,
                detectedFaces = cachedDetectedFaces ?: detectedFaces,
                depthMap = depthMap,
            )
            // CpuRenderSession owns its double buffers, so copy to a standalone immutable bitmap before releasing.
            rendered?.copy(Bitmap.Config.ARGB_8888, false)
        } finally {
            session.release()
        }

        if (activePhotoId != photo.id) {
            return
        }

        cpuPreviewBitmap = standaloneCopy

        val latest = _uiState.value as? PhotoDetailUiState.Ready
        if (latest != null && latest.photo.id == photo.id) {
            _uiState.value = latest.copy(
                savedAdjustments = savedAdjustments,
                editedPreviewBitmap = standaloneCopy,
            )
        }
    }

    private fun usesGpuEffect(): Boolean =
        editingPipeline.preferredPreviewBackend() == RenderBackend.GPU_AGSL &&
            editingPipeline.createGpuPreviewEffect(
                adjustments = EditAdjustments(exposure = 0.05f),
                workingColorSpace = WorkingColorSpace.SRGB,
            ) != null

    private suspend fun loadSavedAdjustments(targetPhotoId: String): EditAdjustments =
        runCatching { editSessionRepository.getSession(targetPhotoId)?.adjustments }
            .getOrNull()
            ?: EditAdjustments.Default

    private fun releaseCpuPreviewResources() {
        cachedDetectedFaces = null
        cachedDepthMap = null
        cpuPreviewBitmap = null
        cpuWorkingSource?.release()
        cpuWorkingSource = null
    }

    class Factory(
        private val photoId: String,
        private val repository: PhotoLibraryRepository,
        private val editSessionRepository: EditSessionRepository,
        private val editingPipeline: EditingPipeline,
        private val subjectMaskEngine: SubjectMaskEngine = SaliencySubjectMaskEngine(),
        private val interactiveObjectMaskEngine: InteractiveObjectMaskEngine = ColorGuidedInteractiveMaskEngine(),
        private val faceLandmarkEngine: FaceLandmarkEngine = NoOpFaceLandmarkEngine(),
        private val depthEstimationEngine: DepthEstimationEngine = HeuristicDepthEstimationEngine(subjectMaskEngine),
        private val favoritesRepository: FavoritesRepository = InMemoryFavoritesRepository(),
        private val collectionPhotoIds: List<String> = emptyList(),
    ) : ViewModelProvider.Factory {
        override fun <T : ViewModel> create(modelClass: Class<T>, extras: CreationExtras): T {
            if (modelClass.isAssignableFrom(PhotoDetailViewModel::class.java)) {
                @Suppress("UNCHECKED_CAST")
                return PhotoDetailViewModel(
                    photoId = photoId,
                    repository = repository,
                    editSessionRepository = editSessionRepository,
                    editingPipeline = editingPipeline,
                    subjectMaskEngine = subjectMaskEngine,
                    interactiveObjectMaskEngine = interactiveObjectMaskEngine,
                    faceLandmarkEngine = faceLandmarkEngine,
                    depthEstimationEngine = depthEstimationEngine,
                    favoritesRepository = favoritesRepository,
                    collectionPhotoIds = collectionPhotoIds,
                    savedStateHandle = extras.createSavedStateHandle(),
                ) as T
            }
            throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
        }

        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            if (modelClass.isAssignableFrom(PhotoDetailViewModel::class.java)) {
                return PhotoDetailViewModel(
                    photoId = photoId,
                    repository = repository,
                    editSessionRepository = editSessionRepository,
                    editingPipeline = editingPipeline,
                    subjectMaskEngine = subjectMaskEngine,
                    interactiveObjectMaskEngine = interactiveObjectMaskEngine,
                    faceLandmarkEngine = faceLandmarkEngine,
                    depthEstimationEngine = depthEstimationEngine,
                    favoritesRepository = favoritesRepository,
                    collectionPhotoIds = collectionPhotoIds,
                ) as T
            }
            throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
        }
    }

    private companion object {
        const val DETAIL_PREVIEW_MAX_EDGE = 1600
        const val KEY_PHOTO_ID = "detail_photo_id"
        const val KEY_PHOTO_URI = "detail_photo_uri"
        const val KEY_PHOTO_NAME = "detail_photo_name"
        const val FALLBACK_PHOTO_NAME = "Photo"
    }
}
