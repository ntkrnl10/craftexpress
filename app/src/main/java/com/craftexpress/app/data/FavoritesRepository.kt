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

interface FavoritesRepository {
    val favoriteIds: StateFlow<Set<String>>
    suspend fun loadFavorites()
    suspend fun toggleFavorite(photoId: String): Boolean
    suspend fun setFavorite(photoId: String, isFavorite: Boolean)
    fun isFavorite(photoId: String): Boolean
}

class InMemoryFavoritesRepository(
    initialFavorites: Set<String> = emptySet(),
) : FavoritesRepository {
    private val _favoriteIds = MutableStateFlow(initialFavorites)
    override val favoriteIds: StateFlow<Set<String>> = _favoriteIds.asStateFlow()

    override suspend fun loadFavorites() = Unit

    override suspend fun toggleFavorite(photoId: String): Boolean {
        val current = _favoriteIds.value
        val nextValue = photoId !in current
        _favoriteIds.value = if (nextValue) current + photoId else current - photoId
        return nextValue
    }

    override suspend fun setFavorite(photoId: String, isFavorite: Boolean) {
        val current = _favoriteIds.value
        _favoriteIds.value = if (isFavorite) current + photoId else current - photoId
    }

    override fun isFavorite(photoId: String): Boolean = photoId in _favoriteIds.value
}

/**
 * Local atomic-JSON repository for favorited photo IDs so toggling Favorite is
 * instantaneous, 100% offline, and never prompts scoped-storage write confirmations.
 */
class LocalFavoritesRepository(
    private val storageFile: File,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    preloadSync: Boolean = true,
) : FavoritesRepository {

    private val mutex = Mutex()
    private val _favoriteIds = MutableStateFlow(
        if (preloadSync) runCatching { readFromDisk() }.getOrDefault(emptySet()) else emptySet(),
    )
    override val favoriteIds: StateFlow<Set<String>> = _favoriteIds.asStateFlow()

    override suspend fun loadFavorites() {
        val loaded = withContext(ioDispatcher) {
            mutex.withLock {
                runCatching { readFromDisk() }.getOrDefault(emptySet())
            }
        }
        _favoriteIds.value = loaded
    }

    override suspend fun toggleFavorite(photoId: String): Boolean {
        if (photoId.isBlank()) return false
        return withContext(ioDispatcher) {
            mutex.withLock {
                val current = _favoriteIds.value
                val nextValue = photoId !in current
                val updated = if (nextValue) current + photoId else current - photoId
                writeAtomically(updated)
                _favoriteIds.value = updated
                nextValue
            }
        }
    }

    override suspend fun setFavorite(photoId: String, isFavorite: Boolean) {
        if (photoId.isBlank()) return
        withContext(ioDispatcher) {
            mutex.withLock {
                val current = _favoriteIds.value
                val alreadyMatches = (photoId in current) == isFavorite
                if (alreadyMatches) return@withLock
                val updated = if (isFavorite) current + photoId else current - photoId
                writeAtomically(updated)
                _favoriteIds.value = updated
            }
        }
    }

    override fun isFavorite(photoId: String): Boolean = photoId in _favoriteIds.value

    private fun readFromDisk(): Set<String> {
        if (!storageFile.exists()) return emptySet()
        val raw = storageFile.readText(Charsets.UTF_8)
        if (raw.isBlank()) return emptySet()
        val root = SimpleJson.parseObject(raw)
        val array = root[KEY_FAVORITES] as? List<*> ?: return emptySet()
        return buildSet(array.size) {
            for (item in array) {
                val id = (item as? String)?.trim()
                if (!id.isNullOrBlank()) add(id)
            }
        }
    }

    private fun writeAtomically(ids: Set<String>) {
        val payload = buildString {
            append('{')
            append('"').append(KEY_VERSION).append("\":").append(SCHEMA_VERSION).append(',')
            append('"').append(KEY_FAVORITES).append("\":[")
            ids.sorted().forEachIndexed { index, id ->
                if (index > 0) append(',')
                append('"').append(SimpleJson.escape(id)).append('"')
            }
            append("]}")
        }
        SimpleJson.writeTextAtomically(storageFile, payload)
    }

    private companion object {
        const val SCHEMA_VERSION = 1
        const val KEY_VERSION = "version"
        const val KEY_FAVORITES = "favorites"
    }
}
