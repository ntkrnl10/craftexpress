package com.craftexpress.app.data

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

enum class PhotoFilter {
    ALL,
    EDITED,
    FAVORITES,
    DRAFTS,
}

enum class PhotoSortOrder(val key: String) {
    DATE_TAKEN_DESC("date_taken_desc"),
    DATE_TAKEN_ASC("date_taken_asc"),
    DATE_MODIFIED_DESC("date_modified_desc"),
    SIZE_DESC("size_desc"),
    NAME_ASC("name_asc"),
    ;

    companion object {
        fun fromKey(key: String?): PhotoSortOrder {
            val normalized = key?.trim() ?: return DATE_TAKEN_DESC
            return entries.firstOrNull { it.key.equals(normalized, ignoreCase = true) }
                ?: DATE_TAKEN_DESC
        }
    }
}

interface LibraryPreferencesRepository {
    val sortOrder: StateFlow<PhotoSortOrder>
    suspend fun loadPreferences() = Unit
    suspend fun setSortOrder(order: PhotoSortOrder)
}

class InMemoryLibraryPreferencesRepository(
    initialSortOrder: PhotoSortOrder = PhotoSortOrder.DATE_TAKEN_DESC,
) : LibraryPreferencesRepository {
    private val _sortOrder = MutableStateFlow(initialSortOrder)
    override val sortOrder: StateFlow<PhotoSortOrder> = _sortOrder.asStateFlow()

    override suspend fun setSortOrder(order: PhotoSortOrder) {
        _sortOrder.value = order
    }
}

/**
 * Persists user library preferences (such as active sort order) locally via atomic JSON.
 */
class LocalLibraryPreferencesRepository(
    private val storageFile: File,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    preloadSync: Boolean = true,
) : LibraryPreferencesRepository {

    private val mutex = Mutex()
    private val _sortOrder = MutableStateFlow(
        if (preloadSync) {
            runCatching { readFromDisk() }.getOrDefault(PhotoSortOrder.DATE_TAKEN_DESC)
        } else {
            PhotoSortOrder.DATE_TAKEN_DESC
        },
    )
    override val sortOrder: StateFlow<PhotoSortOrder> = _sortOrder.asStateFlow()

    override suspend fun loadPreferences() {
        val loaded = withContext(ioDispatcher) {
            mutex.withLock {
                runCatching { readFromDisk() }.getOrDefault(PhotoSortOrder.DATE_TAKEN_DESC)
            }
        }
        _sortOrder.value = loaded
    }

    override suspend fun setSortOrder(order: PhotoSortOrder) {
        withContext(ioDispatcher) {
            mutex.withLock {
                if (_sortOrder.value == order) return@withLock
                writeAtomically(order)
                _sortOrder.value = order
            }
        }
    }

    private fun readFromDisk(): PhotoSortOrder {
        if (!storageFile.exists()) return PhotoSortOrder.DATE_TAKEN_DESC
        val raw = storageFile.readText(Charsets.UTF_8)
        if (raw.isBlank()) return PhotoSortOrder.DATE_TAKEN_DESC
        val root = SimpleJson.parseObject(raw)
        return PhotoSortOrder.fromKey(root[KEY_SORT_ORDER] as? String)
    }

    private fun writeAtomically(order: PhotoSortOrder) {
        val payload = buildString {
            append('{')
            append('"').append(KEY_VERSION).append("\":").append(SCHEMA_VERSION).append(',')
            append('"').append(KEY_SORT_ORDER).append("\":\"").append(SimpleJson.escape(order.key)).append('"')
            append('}')
        }
        SimpleJson.writeTextAtomically(storageFile, payload)
    }

    private companion object {
        const val SCHEMA_VERSION = 1
        const val KEY_VERSION = "version"
        const val KEY_SORT_ORDER = "sortOrder"
    }
}
