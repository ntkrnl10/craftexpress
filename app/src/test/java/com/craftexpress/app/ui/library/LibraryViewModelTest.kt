package com.craftexpress.app.ui.library

import com.craftexpress.app.data.PhotoLibraryRepository
import com.craftexpress.app.data.model.ImportResult
import com.craftexpress.app.data.model.LibraryPhoto
import com.craftexpress.app.data.model.PhotoExifDetails
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class LibraryViewModelTest {

    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun initialLoadWithNoPhotos_transitionsToEmpty() = runTest(testDispatcher) {
        val repository = FakePhotoLibraryRepository()
        val viewModel = LibraryViewModel(repository)

        val collectJob = launch { viewModel.uiState.collect {} }
        advanceUntilIdle()

        assertEquals(LibraryScreenState.Empty, viewModel.uiState.value)
        collectJob.cancel()
    }

    @Test
    fun initialLoadWithExistingPhotos_transitionsToContent() = runTest(testDispatcher) {
        val existing = samplePhoto(id = "1", uri = "content://media/1")
        val repository = FakePhotoLibraryRepository(initialDiskPhotos = listOf(existing))
        val viewModel = LibraryViewModel(repository)

        val collectJob = launch { viewModel.uiState.collect {} }
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertTrue(state is LibraryScreenState.Content)
        state as LibraryScreenState.Content
        assertEquals(listOf(existing), state.photos)
        assertEquals(GridDensity.Comfortable, state.gridDensity)
        collectJob.cancel()
    }

    @Test
    fun loadFailure_transitionsToErrorAndRecoversOnRetry() = runTest(testDispatcher) {
        val repository = FakePhotoLibraryRepository(shouldFailLoad = true)
        val viewModel = LibraryViewModel(repository)

        val collectJob = launch { viewModel.uiState.collect {} }
        advanceUntilIdle()

        val errorState = viewModel.uiState.value
        assertTrue(errorState is LibraryScreenState.Error)

        repository.shouldFailLoad = false
        viewModel.onRetryLoad()
        advanceUntilIdle()

        assertEquals(LibraryScreenState.Empty, viewModel.uiState.value)
        collectJob.cancel()
    }

    @Test
    fun pickerCancelled_leavesStateUntouchedWithoutMessage() = runTest(testDispatcher) {
        val repository = FakePhotoLibraryRepository()
        val viewModel = LibraryViewModel(repository)
        val emittedMessages = mutableListOf<LibraryMessage>()

        val stateJob = launch { viewModel.uiState.collect {} }
        val messageJob = launch { viewModel.messages.collect { emittedMessages += it } }
        advanceUntilIdle()

        viewModel.onPhotosPicked(emptyList())
        advanceUntilIdle()

        assertEquals(LibraryScreenState.Empty, viewModel.uiState.value)
        assertTrue(emittedMessages.isEmpty())
        stateJob.cancel()
        messageJob.cancel()
    }

    @Test
    fun importPhotos_reportsAddedDuplicatesAndFailures() = runTest(testDispatcher) {
        val existing = samplePhoto(id = "1", uri = "content://media/1")
        val repository = FakePhotoLibraryRepository(
            initialDiskPhotos = listOf(existing),
            failingUris = setOf("content://media/broken"),
        )
        val viewModel = LibraryViewModel(repository)

        val stateJob = launch { viewModel.uiState.collect {} }
        advanceUntilIdle()

        var message: LibraryMessage? = null
        val messageJob = launch {
            message = viewModel.messages.first()
        }

        viewModel.onPhotosPicked(
            listOf(
                "content://media/1",
                "content://media/2",
                "content://media/broken",
            ),
        )
        advanceUntilIdle()

        val state = viewModel.uiState.value as LibraryScreenState.Content
        assertEquals(2, state.photos.size)
        assertEquals(
            LibraryMessage.ImportSummary(
                ImportResult(importedCount = 1, duplicateCount = 1, failedCount = 1),
            ),
            message,
        )

        stateJob.cancel()
        messageJob.cancel()
    }

    @Test
    fun toggleGridDensity_switchesBetweenComfortableAndCompact() = runTest(testDispatcher) {
        val repository = FakePhotoLibraryRepository(
            initialDiskPhotos = listOf(samplePhoto(id = "1", uri = "content://media/1")),
        )
        val viewModel = LibraryViewModel(repository)

        val stateJob = launch { viewModel.uiState.collect {} }
        advanceUntilIdle()

        assertEquals(
            GridDensity.Comfortable,
            (viewModel.uiState.value as LibraryScreenState.Content).gridDensity,
        )

        viewModel.onToggleGridDensity()
        advanceUntilIdle()

        assertEquals(
            GridDensity.Compact,
            (viewModel.uiState.value as LibraryScreenState.Content).gridDensity,
        )
        stateJob.cancel()
    }

    @Test
    fun undoRemove_restoresRemovedPhoto() = runTest(testDispatcher) {
        val photo = samplePhoto(id = "1", uri = "content://media/1")
        val repository = FakePhotoLibraryRepository(initialDiskPhotos = listOf(photo))
        val viewModel = LibraryViewModel(repository)

        val stateJob = launch { viewModel.uiState.collect {} }
        advanceUntilIdle()

        val removed = repository.removePhoto(photo.id)
        advanceUntilIdle()
        assertEquals(LibraryScreenState.Empty, viewModel.uiState.value)

        viewModel.onUndoRemove(removed!!)
        advanceUntilIdle()

        val restored = viewModel.uiState.value as LibraryScreenState.Content
        assertEquals(listOf(photo), restored.photos)
        stateJob.cancel()
    }

    private fun samplePhoto(id: String, uri: String) = LibraryPhoto(
        id = id,
        uri = uri,
        displayName = "IMG_$id.jpg",
        mimeType = "image/jpeg",
        width = 4032,
        height = 3024,
        sizeBytes = 2_400_000L,
        dateTakenEpochMs = 1_700_000_000_000L,
        dateAddedEpochMs = 1_700_000_000_000L,
    )

    private class FakePhotoLibraryRepository(
        private val initialDiskPhotos: List<LibraryPhoto> = emptyList(),
        var shouldFailLoad: Boolean = false,
        private val failingUris: Set<String> = emptySet(),
    ) : PhotoLibraryRepository {

        private val _photos = MutableStateFlow<List<LibraryPhoto>>(emptyList())
        override val photos: StateFlow<List<LibraryPhoto>> = _photos.asStateFlow()

        override suspend fun loadLibrary() {
            if (shouldFailLoad) {
                throw IllegalStateException("Corrupted local index")
            }
            _photos.value = initialDiskPhotos
        }

        override suspend fun importPhotos(uriStrings: List<String>): ImportResult {
            val current = _photos.value.toMutableList()
            val seen = current.mapTo(HashSet()) { it.uri }
            var imported = 0
            var duplicates = 0
            var failed = 0

            uriStrings.forEachIndexed { index, uri ->
                when {
                    !seen.add(uri) -> duplicates++
                    uri in failingUris -> {
                        seen.remove(uri)
                        failed++
                    }
                    else -> {
                        current.add(
                            0,
                            LibraryPhoto(
                                id = "imported-$index",
                                uri = uri,
                                displayName = "IMG_$index.jpg",
                                mimeType = "image/jpeg",
                                width = 4000,
                                height = 3000,
                                sizeBytes = 1_500_000L,
                                dateTakenEpochMs = null,
                                dateAddedEpochMs = 1_700_000_000_000L + index,
                            ),
                        )
                        imported++
                    }
                }
            }
            _photos.value = current
            return ImportResult(importedCount = imported, duplicateCount = duplicates, failedCount = failed)
        }

        override suspend fun registerExportedPhoto(
            uriString: String,
            displayName: String,
            mimeType: String,
            width: Int,
            height: Int,
            sizeBytes: Long?,
            dateTakenEpochMs: Long?,
            sourcePhotoId: String,
        ): LibraryPhoto {
            val existing = _photos.value.firstOrNull { it.uri == uriString }
            if (existing != null) return existing
            val exported = LibraryPhoto(
                id = "export-${_photos.value.size}",
                uri = uriString,
                displayName = displayName,
                mimeType = mimeType,
                width = width,
                height = height,
                sizeBytes = sizeBytes,
                dateTakenEpochMs = dateTakenEpochMs,
                dateAddedEpochMs = 1_800_000_000_000L,
                isExportedCopy = true,
                sourcePhotoId = sourcePhotoId,
            )
            _photos.value = listOf(exported) + _photos.value
            return exported
        }

        override suspend fun removePhoto(photoId: String): LibraryPhoto? {
            val target = _photos.value.firstOrNull { it.id == photoId } ?: return null
            _photos.value = _photos.value.filterNot { it.id == photoId }
            return target
        }

        override suspend fun restorePhoto(photo: LibraryPhoto) {
            _photos.value = (_photos.value + photo).sortedByDescending { it.dateAddedEpochMs }
        }

        override suspend fun readPhotoDetails(photo: LibraryPhoto): PhotoExifDetails {
            return PhotoExifDetails(
                displayName = photo.displayName,
                dimensions = "4000 × 3000",
                fileSize = "1.4 MB",
                mimeType = photo.mimeType,
                dateTaken = null,
                camera = null,
                focalLength = null,
                aperture = null,
                exposureTime = null,
                iso = null,
            )
        }

        override suspend fun isPhotoReadable(uriString: String): Boolean = uriString !in failingUris
    }
}
