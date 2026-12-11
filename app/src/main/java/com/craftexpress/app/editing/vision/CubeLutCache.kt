package com.craftexpress.app.editing.vision

import java.io.File

/**
 * Bounded LRU RAM cache holding at most [maxEntries] parsed [CubeLut] instances to protect 4 GB RAM devices.
 */
class CubeLutCache(
    private val maxEntries: Int = DEFAULT_MAX_ENTRIES,
) {
    init {
        require(maxEntries > 0) { "maxEntries must be positive" }
    }

    private val lock = Any()
    private val entries = object : LinkedHashMap<String, CubeLut>(maxEntries + 1, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CubeLut>?): Boolean =
            size > maxEntries
    }

    val size: Int
        get() = synchronized(lock) { entries.size }

    fun get(id: String): CubeLut? = synchronized(lock) { entries[id] }

    fun put(id: String, lut: CubeLut) {
        synchronized(lock) {
            entries[id] = lut
        }
    }

    fun remove(id: String) {
        synchronized(lock) {
            entries.remove(id)
        }
    }

    fun clear() {
        synchronized(lock) {
            entries.clear()
        }
    }

    companion object {
        const val DEFAULT_MAX_ENTRIES = 3
    }
}

/**
 * Process-wide 3D LUT storage + bounded LRU RAM cache registry shared by Editor preview and Strip Export.
 */
object CubeLutRegistry {
    private val cache = CubeLutCache(CubeLutCache.DEFAULT_MAX_ENTRIES)
    @Volatile
    private var storageDir: File? = null

    fun configureStorageDir(dir: File) {
        storageDir = dir
    }

    fun importCubeText(
        lutId: String,
        displayName: String,
        rawCubeText: String,
    ): CubeLut {
        val parsed = CubeLutParser.parse(rawCubeText, fallbackTitle = displayName)
        storageDir?.let { dir ->
            runCatching {
                if (!dir.exists()) dir.mkdirs()
                File(dir, "$lutId.cube").writeText(rawCubeText, Charsets.UTF_8)
            }
        }
        cache.put(lutId, parsed)
        return parsed
    }

    fun putInMemory(lutId: String, lut: CubeLut) {
        cache.put(lutId, lut)
    }

    fun resolve(lutId: String?): CubeLut? {
        val cleanId = lutId?.takeIf { it.isNotBlank() } ?: return null
        cache.get(cleanId)?.let { return it }
        val dir = storageDir ?: return null
        val file = File(dir, "$cleanId.cube")
        if (!file.exists()) return null
        val loaded = runCatching {
            file.bufferedReader(Charsets.UTF_8).use { reader ->
                CubeLutParser.parse(reader, fallbackTitle = cleanId)
            }
        }.getOrNull() ?: return null
        cache.put(cleanId, loaded)
        return loaded
    }

    fun trim() {
        cache.clear()
    }
}
